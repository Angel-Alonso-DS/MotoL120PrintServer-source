// SPDX-License-Identifier: GPL-3.0-or-later
package org.motoprint.e5b

import org.motoprint.e2c1.*
import org.motoprint.e2p4.*
import org.motoprint.e5b.LanQueueAuthority.RunStatus
import org.motoprint.e5b.LanQueueAuthority.Upload
import org.motoprint.persistence.*
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.io.InputStream
import java.nio.channels.FileChannel
import java.nio.file.Files
import java.nio.file.StandardOpenOption
import java.security.MessageDigest
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlin.concurrent.thread

private const val MIB = 1024 * 1024
private fun sha(b: ByteArray) = MessageDigest.getInstance("SHA-256").digest(b).joinToString("") { "%02x".format(it.toInt() and 255) }
private fun job(size: Int, seed: Int = 1) = ByteArray(size) { ((it + seed * 37) % 251).toByte() }
private val l120 = UsbDeviceView("/dev/bus/usb/001/002", 1002, 0x04b8, 0x005e, 0,
    listOf(UsbInterfaceView(0, 0, 7, 1, 2, listOf(UsbEndpointView(4, 2, 64)))))
private val reconnected = l120.copy(deviceName = "/dev/bus/usb/001/003", deviceId = 1003)

/** A process death: not an Exception, so no cleanup code treats it as a failure to recover from. */
private class Crash : Error("injected process death")

private class Host : UsbHostFacade {
    @Volatile var views = listOf(l120)
    @Volatile var permitted = true
    @Volatile var claim = true
    /** Receives the write number of the current connection and the offered length. */
    @Volatile var answer: (Int, Int) -> Int = { _, length -> length }
    val opens = AtomicInteger(); val closes = AtomicInteger(); val live = AtomicInteger(); val maxLive = AtomicInteger()
    val timeouts = mutableSetOf<Int>()
    val sent = mutableListOf<ByteArrayOutputStream>()
    override fun devices() = views
    override fun hasPermission(device: UsbDeviceView) = permitted
    override fun requestPermission(device: UsbDeviceView): Unit = error("the queue never requests permission")
    override fun open(device: UsbDeviceView): UsbConnectionFacade {
        opens.incrementAndGet()
        maxLive.accumulateAndGet(live.incrementAndGet(), ::maxOf)
        val out = ByteArrayOutputStream().also { synchronized(sent) { sent.add(it) } }
        var writes = 0
        return object : UsbConnectionFacade {
            override fun claim(interfaceIndex: Int) = claim
            override fun bulkOut(interfaceIndex: Int, endpointIndex: Int, buffer: ByteArray, offset: Int, length: Int, timeoutMs: Int): Int {
                synchronized(timeouts) { timeouts.add(timeoutMs) }
                val n = answer(++writes, length)
                if (n > 0) out.write(buffer, offset, n)
                return n
            }
            override fun release(interfaceIndex: Int) = true
            override fun close() { closes.incrementAndGet(); live.decrementAndGet() }
        }
    }
}

private class Ops(var fail: (String) -> Unit = {}) : FileOps {
    override fun sync(out: FileOutputStream) { fail("before sync"); super.sync(out); fail("after sync") }
    override fun rename(from: File, to: File): Boolean { fail("before rename"); val ok = super.rename(from, to); fail("after rename"); return ok }
    override fun syncDirectory(directory: File) {
        fail("before directory sync")
        FileChannel.open(directory.toPath(), StandardOpenOption.READ).use { it.force(true) }
        fail("after directory sync")
    }
}

/** Fails the first transaction that runs a statement containing [marker], before or after its commit. */
private class Fault(private val inner: SqlDriver, var marker: String? = null, var after: Boolean = false,
                    var error: () -> Throwable = { IllegalStateException("injected database failure") }) : SqlDriver {
    override fun <T> transaction(block: (SqlTx) -> T): T {
        var selected = false
        val result = inner.transaction { tx ->
            val value = block(object : SqlTx {
                override fun exec(sql: String, args: List<Any?>): Int { if (marker?.let { sql.contains(it) } == true) selected = true; return tx.exec(sql, args) }
                override fun one(sql: String, args: List<Any?>) = tx.one(sql, args)
            })
            if (selected && !after) { marker = null; throw error() }
            value
        }
        if (selected && after) { marker = null; throw error() }
        return result
    }
}

private class Fixture : AutoCloseable {
    val root: File = Files.createTempDirectory("e5b-").toFile()
    val prnDir = File(root, "prn")
    val queueFile = File(root, "queue.db"); private val custodyFile = File(root, "custody.db")
    val host = Host(); val ops = Ops()
    private val drivers = mutableListOf<JdbcTestDriver>()
    fun driver(file: File) = JdbcTestDriver("jdbc:sqlite:${file.absolutePath}").also { drivers.add(it) }
    lateinit var queueDb: Fault; lateinit var custodyDb: Fault
    lateinit var custody: FileCustody
    /** A new instance over the same files: a new process. */
    fun authority(failures: Int = 5): LanQueueAuthority {
        queueDb = Fault(driver(queueFile)); custodyDb = Fault(driver(custodyFile))
        custody = FileCustody(prnDir, custodyDb, ops)
        return LanQueueAuthority(queueDb, custody, FacadeUsbPort(host), maxAuthFailures = failures)
    }
    fun files() = (prnDir.listFiles() ?: emptyArray()).map { it.name }.sorted()
    fun sql(query: String): String = driver(queueFile).transaction { tx -> tx.one(query)?.joinToString("|") { it.toString() } ?: "" }
    fun state(job: String) = sql("SELECT state FROM jobs WHERE job_id='$job'")
    fun jobs() = sql("SELECT count(*) FROM jobs").toInt()
    override fun close() { drivers.forEach { it.close() }; root.deleteRecursively() }
}

private fun LanQueueAuthority.send(token: String?, data: ByteArray, origin: String = "10.0.0.2", length: Long = data.size.toLong()) =
    enqueue(origin, token, length, ByteArrayInputStream(data))
private fun LanQueueAuthority.accept(token: String, data: ByteArray): String =
    send(token, data).also { check(it.status == Upload.ACCEPTED) { "$it" } }.jobId!!
/** Never to be read. */
private object Untouchable : InputStream() { override fun read(): Int = error("the upload was read") }

private var cases = 0
private fun case(name: String, body: (Fixture) -> Unit) { Fixture().use(body); cases++; println("$name PASS") }

private fun queueCases() {
    case("Q00 TransferController keeps 1674316 by default and accepts a larger limit when told") { f ->
        class Null : UsbTransport {
            override val physical = false
            override fun open() {}
            override fun write(buffer: ByteArray, offset: Int, length: Int, timeoutMs: Int) = length
            override fun connected() = true
            override fun close() {}
        }
        fun run(c: TransferController, size: Int): TransferResult {
            val data = job(size)
            return c.run(object : PrintJobSource {
                override val metadata = JobMetadata(size.toLong(), sha(data))
                override fun open() = ByteArrayInputStream(data)
            }, Null(), 1000)
        }
        check(TransferController.MAX_JOB_BYTES == 1_674_316)
        check(run(TransferController(f.root), 1_674_316).success)
        check(run(TransferController(f.root), 1_674_317).error == ErrorCode.INVALID_JOB)
        check(run(TransferController(f.root, 2 * MIB), 1_674_317).success)
        check(run(TransferController(f.root, 2 * MIB), 2 * MIB + 1).error == ErrorCode.INVALID_JOB)
    }
    case("Q01 FIFO, one job at a time, also with concurrent threads") { f ->
        val a = f.authority(); val one = a.pair("one"); val two = a.pair("two")
        check(a.openSession()!!.deviceKey == "/dev/bus/usb/001/002#1002")
        val data = (1..4).map { job(40_000 + it, it) }
        val ids = data.take(3).mapIndexed { i, d -> a.accept(if (i == 1) two.token else one.token, d) }
        val entered = CountDownLatch(1); val release = CountDownLatch(1)
        f.host.answer = { write, length -> if (write == 1 && f.host.opens.get() == 1) { entered.countDown(); check(release.await(10, TimeUnit.SECONDS)) }; length }
        var first: LanQueueAuthority.Run? = null
        val worker = thread { first = a.runNext() }
        check(entered.await(10, TimeUnit.SECONDS))
        check(a.runNext().status == RunStatus.BUSY && a.openSession() == null)
        val fourth = a.accept(two.token, data[3]) // uploads are not blocked by the transfer
        release.countDown(); worker.join()
        check(first?.status == RunStatus.COMPLETED && first.jobId == ids[0])
        val done = mutableListOf<String>()
        val threads = (1..8).map { thread { repeat(200) { a.runNext().let { r -> if (r.status == RunStatus.COMPLETED) synchronized(done) { done.add(r.jobId!!) } } } } }
        threads.forEach { it.join() }
        check(done.sorted() == listOf(ids[1], ids[2], fourth).sorted()) { "$done" }
        check(f.host.maxLive.get() == 1 && f.host.opens.get() == 4 && f.host.closes.get() == 4)
        check(f.host.sent.map { sha(it.toByteArray()) } == data.map { sha(it) }) // FIFO by arrival, each once
        check(a.runNext().status == RunStatus.IDLE && f.files().isEmpty())
    }
    case("Q02 absent, wrong or revoked token; blocked origin; revocation is immediate") { f ->
        val a = f.authority(failures = 3); val client = a.pair("phone"); val other = a.pair("laptop")
        check(client.token.matches(Regex("[a-f0-9]{64}")) && client.token != other.token)
        check(f.sql("SELECT count(*) FROM clients WHERE token_sha256='${client.token}' OR label='${client.token}'") == "0")
        check(f.sql("SELECT token_sha256 FROM clients WHERE client_id='${client.clientId}'") == sha(client.token.toByteArray()))
        check(!f.queueFile.readBytes().toString(Charsets.ISO_8859_1).contains(client.token))
        a.openSession()!!
        val wrong = (if (client.token[0] == '0') "1" else "0") + client.token.drop(1)
        for ((i, token) in listOf(null, "", wrong, client.token.dropLast(1), "x".repeat(1000)).withIndex())
            check(a.enqueue("origin$i", token, 10, Untouchable).status == Upload.UNAUTHENTICATED) { "$i" }
        repeat(3) { check(a.enqueue("bad", wrong, 10, Untouchable).status == Upload.UNAUTHENTICATED) }
        check(a.enqueue("bad", client.token, 10, Untouchable).status == Upload.ORIGIN_BLOCKED)
        a.accept(client.token, job(100)) // another origin is not affected
        check(a.openSession() != null)
        check(a.send(client.token, job(100), origin = "bad").status == Upload.ACCEPTED) // next session
        val kept = a.accept(other.token, job(200))
        val mine = a.accept(client.token, job(300))
        check(a.revoke(client.clientId) && !a.revoke(client.clientId))
        check(f.state(mine) == "VOID" && f.state(kept) == "QUEUED" && f.files() == listOf("$kept.prn"))
        check(a.enqueue("10.0.0.9", client.token, 10, Untouchable).status == Upload.UNAUTHENTICATED)
        check(a.runNext().jobId == kept && f.host.opens.get() == 1)

        // Where the token differs does not change the work done: every stored digest is compared, in full.
        val digests = (1..4).map { MessageDigest.getInstance("SHA-256").digest("client$it".toByteArray()) }
        for (presented in listOf(digests[0], digests[3], ByteArray(32))) {
            var compared = 0
            val found = matchingDigest(presented, digests) { x, y -> check(x.size == 32 && y.size == 32); compared++; MessageDigest.isEqual(x, y) }
            check(compared == 4 && found == digests.indexOfFirst { it === presented })
        }
    }
    case("Q03 restart: queued jobs of the previous session are void and their PRN removed") { f ->
        val before = f.authority(); val client = before.pair("phone"); before.openSession()!!
        val ids = listOf(before.accept(client.token, job(100)), before.accept(client.token, job(200)))
        check(f.files().size == 2)
        val a = f.authority()
        check(a.send(client.token, job(10)).status == Upload.NO_SESSION && a.runNext().status == RunStatus.NO_SESSION)
        check(ids.all { f.state(it) == "QUEUED" }) // nothing changes until a session is opened
        a.openSession()!!
        check(ids.all { f.state(it) == "VOID" } && f.files().isEmpty() && a.runNext().status == RunStatus.IDLE)
        check(f.host.opens.get() == 0 && !a.queueStopped())
    }
    for (left in listOf("RESERVED", "STARTED")) case("Q04 $left from a previous session: uncertain, queue stopped, acknowledge resends nothing") { f ->
        val before = f.authority(); val client = before.pair("phone"); before.openSession()!!
        val lost = before.accept(client.token, job(40_000)); val queued = before.accept(client.token, job(100))
        if (left == "RESERVED") {
            f.queueDb.marker = "SET state='STARTED'"
            check(before.runNext().status == RunStatus.UNAVAILABLE)
        } else {
            f.host.answer = { _, _ -> throw Crash() }
            check(runCatching { before.runNext() }.exceptionOrNull() is Crash)
            f.host.answer = { _, length -> length }
        }
        check(f.state(lost) == left && before.send(client.token, job(10)).status == Upload.UNAVAILABLE)
        val opens = f.host.opens.get()
        val a = f.authority(); a.openSession()!!
        check(f.state(lost) == "UNCERTAIN" && f.state(queued) == "VOID" && a.queueStopped())
        check(f.files() == listOf("$lost.prn")) // kept for review
        check(a.enqueue("10.0.0.2", client.token, 10, Untouchable).status == Upload.QUEUE_STOPPED)
        check(a.runNext().status == RunStatus.STOPPED)
        check(!a.acknowledge(queued) && a.acknowledge(lost) && !a.acknowledge(lost))
        check(!a.queueStopped() && f.files().isEmpty() && a.runNext().status == RunStatus.IDLE && f.host.opens.get() == opens)
        check(f.state(lost) == "UNCERTAIN")
        a.accept(client.token, job(10))
        check(a.runNext().status == RunStatus.COMPLETED)
    }
    val causes = listOf<Pair<String, (Host) -> Unit>>(
        "permission lost" to { h -> h.answer = { _, length -> h.permitted = false; length } },
        "disconnection" to { h -> h.answer = { _, length -> h.views = emptyList(); length } },
        "-1 by timeout" to { h -> h.answer = { write, length -> if (write > 1) -1 else length } },
        "exception" to { h -> h.answer = { _, _ -> throw IllegalStateException("bulk exploded") } },
        "claim refused" to { h -> h.claim = false },
    )
    for ((name, break_) in causes) case("Q05 uncertain while sending ($name) stops the queue") { f ->
        val a = f.authority(); val client = a.pair("phone"); a.openSession()!!
        val first = a.accept(client.token, job(40_000)); val second = a.accept(client.token, job(100))
        break_(f.host)
        val r = a.runNext()
        check(r.status == RunStatus.UNCERTAIN && r.jobId == first && r.opens == 1) { "$r" }
        check(a.queueStopped() && f.state(first) == "UNCERTAIN" && f.state(second) == "QUEUED")
        check(a.result(first)!!.let { it.error != null && it.transfer == "FAILED" && it.cleanup == "OK" }) { "${a.result(first)}" }
        check(f.files() == listOf("$first.prn", "$second.prn").sorted())
        check(a.enqueue("10.0.0.2", client.token, 10, Untouchable).status == Upload.QUEUE_STOPPED)
        check(a.runNext().status == RunStatus.STOPPED && f.host.opens.get() == 1)
        f.host.answer = { _, length -> length }; f.host.permitted = true; f.host.claim = true; f.host.views = listOf(l120)
        check(a.acknowledge(first))
        check(a.runNext().let { it.status == RunStatus.COMPLETED && it.jobId == second } && f.host.opens.get() == 2)
    }
    case("Q06 limits: 32 MiB + 1, truncated, longer, empty and full queue leave nothing behind") { f ->
        val a = f.authority(); val client = a.pair("phone"); a.openSession()!!
        val max = LanQueueAuthority.MAX_JOB_BYTES
        check(max == 32 * MIB)
        check(a.enqueue("o", client.token, max + 1L, Untouchable).status == Upload.TOO_LARGE)
        check(a.send(client.token, ByteArray(max + 1), length = max.toLong()).status == Upload.TOO_LARGE)
        check(f.custody.store("direct", ByteArrayInputStream(ByteArray(max + 1))).rejection == FileCustody.Rejection.TOO_LARGE)
        check(a.send(client.token, job(100), length = 101).status == Upload.BAD_UPLOAD) // ends early
        check(a.send(client.token, job(100), length = 99).status == Upload.BAD_UPLOAD)  // longer than declared
        var given = 0
        check(a.enqueue("o", client.token, 100_000, object : InputStream() {
            override fun read() = error("unused")
            override fun read(b: ByteArray, off: Int, len: Int): Int { if (given > 0) throw IOException("connection reset"); given = 500; return 500 }
        }).status == Upload.BAD_UPLOAD)
        check(given == 500) // the failure came after data, from the sender
        check(a.enqueue("o", client.token, 0, Untouchable).status == Upload.BAD_UPLOAD)
        check(a.send(client.token, ByteArray(0), length = 5).status == Upload.BAD_UPLOAD)
        check(f.custody.store("empty", ByteArrayInputStream(ByteArray(0))).rejection == FileCustody.Rejection.EMPTY)
        f.ops.fail = { if (it == "before sync") throw IOException("disk full") }
        check(a.send(client.token, job(100)).status == Upload.UNAVAILABLE) // our failure, not the sender's
        f.ops.fail = {}
        check(f.files().isEmpty() && f.jobs() == 0) { "${f.files()}" }
        a.accept(client.token, ByteArray(max)) // exactly the limit
        repeat(3) { a.accept(client.token, job(10)) }
        // One upload in flight counts: the queue cannot be overfilled by parallel senders.
        val entered = CountDownLatch(1); val release = CountDownLatch(1)
        var fifth: LanQueueAuthority.Enqueued? = null
        val slow = thread { fifth = a.enqueue("o", client.token, 1, object : InputStream() {
            var done = false
            override fun read() = error("unused")
            override fun read(b: ByteArray, off: Int, len: Int): Int { if (done) return -1; entered.countDown(); check(release.await(10, TimeUnit.SECONDS)); done = true; b[off] = 1; return 1 }
        }) }
        check(entered.await(10, TimeUnit.SECONDS))
        check(a.enqueue("o", client.token, 1, Untouchable).status == Upload.QUEUE_FULL)
        release.countDown(); slow.join()
        check(fifth!!.status == Upload.ACCEPTED && f.jobs() == 5)
        check(a.enqueue("o", client.token, 1, Untouchable).status == Upload.QUEUE_FULL)
        check(f.files().size == 5 && f.files().none { it.endsWith(".part") })
    }
    case("Q07 failures around every step of storing leave a coherent state") { _ ->
        val points = listOf("before sync", "after sync", "before rename", "after rename", "before directory sync",
            "after directory sync", "before commit", "after commit")
        var checked = 0
        for (point in points) for (crash in listOf(false, true)) Fixture().use { f ->
            f.authority()
            val failure = { if (crash) Crash() else IOException("injected") }
            if (point.endsWith("commit")) {
                f.custodyDb.marker = "INSERT INTO files"; f.custodyDb.after = point == "after commit"
                f.custodyDb.error = { if (crash) Crash() else IllegalStateException("injected") }
            } else f.ops.fail = { if (it == point) throw failure() }
            check(runCatching { f.custody.store("job-a", ByteArrayInputStream(job(70_000))) }.isFailure) { point }
            f.ops.fail = {}
            val custody = FileCustody(f.prnDir, f.driver(File(f.root, "custody.db")), f.ops) // restart
            custody.reconcile()
            val row = custody.identity("job-a")
            check(f.files() == if (row == null) emptyList() else listOf("job-a.prn")) { "$point crash=$crash: ${f.files()} $row" }
            check(row == null || custody.verify("job-a")) { point }
            check((row != null) == (point == "after commit")) { "$point crash=$crash row=$row" }
            f.authority() // the queue knows no such job: whatever custody kept goes away
            check(f.files().isEmpty() && f.custody.identity("job-a") == null) { point }
            checked++
        }
        check(checked == 16)
        Fixture().use { f ->
            val a = f.authority(); val client = a.pair("phone"); a.openSession()!!
            val lost = a.accept(client.token, job(100))
            check(File(f.prnDir, "$lost.prn").delete())
            File(f.prnDir, "stray.prn").writeText("x"); File(f.prnDir, "half.part").writeText("x")
            f.authority()
            check(f.state(lost) == "VOID" && f.files().isEmpty() && f.custody.identity(lost) == null)
        }
    }
    case("Q08 PRN altered on disk: rejected before reserving, no open") { f ->
        val a = f.authority(); val client = a.pair("phone"); a.openSession()!!
        val damage = listOf<(File) -> Unit>(
            { it.writeBytes(it.readBytes().also { b -> b[b.size / 2] = (b[b.size / 2] + 1).toByte() }) },
            { it.writeBytes(it.readBytes().copyOf(it.length().toInt() - 1)) },
            { it.appendBytes(byteArrayOf(0)) },
            { check(it.delete()) })
        for (alter in damage) {
            val id = a.accept(client.token, job(100_000))
            alter(File(f.prnDir, "$id.prn"))
            val r = a.runNext()
            check(r.status == RunStatus.REJECTED && r.opens == 0) { "$r" }
            check(f.sql("SELECT state,nonce IS NULL FROM jobs WHERE job_id='$id'") == "REJECTED|1" && f.files().isEmpty())
        }
        check(f.host.opens.get() == 0 && !a.queueStopped())
        a.accept(client.token, job(10))
        check(a.runNext().status == RunStatus.COMPLETED)
    }
    case("Q09 a 15 MB job: completed, one open, identical bytes, PRN removed") { f ->
        val a = f.authority(); val client = a.pair("phone"); a.openSession()!!
        val data = job(15_000_000, 7)
        val id = a.accept(client.token, data)
        val r = a.runNext()
        check(r.status == RunStatus.COMPLETED && r.opens == 1 && r.writes == 916 && r.accepted == 15_000_000L) { "$r" }
        check(f.host.opens.get() == 1 && sha(f.host.sent.single().toByteArray()) == sha(data) && f.host.timeouts == setOf(60_000))
        check(a.result(id)!!.let { it.state == "COMPLETED" && it.acceptedBytes == 15_000_000L && it.error == null && it.cleanup == "OK" })
        check(f.files().isEmpty() && f.custody.identity(id) == null)
    }
    case("Q10 another device than the session's: rejected without opening; absent or unpermitted waits") { f ->
        val a = f.authority(); val client = a.pair("phone"); a.openSession()!!
        val id = a.accept(client.token, job(100))
        f.host.views = emptyList()
        check(a.runNext().status == RunStatus.WAITING && f.state(id) == "QUEUED")
        f.host.views = listOf(l120); f.host.permitted = false
        check(a.runNext().status == RunStatus.WAITING && f.state(id) == "QUEUED")
        f.host.permitted = true; f.host.views = listOf(reconnected)
        val r = a.runNext()
        check(r.status == RunStatus.REJECTED && r.opens == 0 && f.state(id) == "REJECTED" && f.host.opens.get() == 0) { "$r" }
        check(f.files().isEmpty() && !a.queueStopped())
        f.host.views = emptyList()
        check(a.openSession() == null)
    }
    case("Q12 schema: forbidden updates, inserts and deletes are refused; incompatible databases too") { f ->
        val a = f.authority(); val client = a.pair("phone"); val s = a.openSession()!!
        val queued = a.accept(client.token, job(100))
        val db = f.driver(f.queueFile)
        fun refused(sql: String) = check(runCatching { db.connection.createStatement().use { it.executeUpdate(sql) } }.isFailure) { sql }
        refused("DELETE FROM jobs"); refused("DELETE FROM clients"); refused("DELETE FROM sessions")
        refused("UPDATE jobs SET sha256='x'"); refused("UPDATE jobs SET device_key='x'"); refused("UPDATE jobs SET seq=9")
        refused("UPDATE jobs SET state='STARTED',nonce='n'"); refused("UPDATE jobs SET state='COMPLETED',nonce='n'")
        refused("UPDATE jobs SET acknowledged=1"); refused("UPDATE clients SET token_sha256='${"0".repeat(64)}'")
        refused("UPDATE sessions SET device_key='x'")
        refused("INSERT INTO sessions VALUES('other','k','OPEN')")
        refused("INSERT INTO jobs SELECT 'j2',client_id,session_id,2,length,sha256,profile,device_key,'COMPLETED','n',0 FROM jobs")
        refused("INSERT INTO jobs SELECT 'j3',client_id,session_id,3,length,sha256,profile,'elsewhere','QUEUED',NULL,0 FROM jobs")
        check(a.runNext().status == RunStatus.COMPLETED)
        refused("UPDATE jobs SET state='QUEUED',nonce=NULL"); refused("UPDATE execution_results SET accepted_bytes=0")
        refused("DELETE FROM execution_results")
        a.revoke(client.clientId); refused("UPDATE clients SET state='ACTIVE'")
        check(f.state(queued) == "COMPLETED" && s.sessionId.isNotEmpty())
        db.connection.createStatement().use { it.execute("DROP TRIGGER job_no_delete") }
        check(runCatching { f.authority() }.isFailure)
    }
    case("Q13 precheck mirrors enqueue and has no effects") { f ->
        val a = f.authority(failures = 2); val client = a.pair("phone")
        fun dump() = f.sql("SELECT (SELECT count(*) FROM jobs),(SELECT count(*) FROM sessions),(SELECT group_concat(state) FROM clients),(SELECT group_concat(state) FROM jobs)") + f.files()
        check(a.precheck("o", client.token).let { it.status == Upload.NO_SESSION && it.clientId == client.clientId })
        val s = a.openSession()!!
        check(a.precheck("o", client.token) == LanQueueAuthority.Precheck(Upload.ACCEPTED, client.clientId, s.sessionId, 5))
        repeat(20) { check(a.precheck("o", "wrong").let { it.status == Upload.UNAUTHENTICATED && it.clientId == null }) }
        check(a.precheck("o", null).status == Upload.UNAUTHENTICATED && a.precheck("o", client.token).status == Upload.ACCEPTED)
        a.authenticationFailed("o"); a.authenticationFailed("o")
        check(a.precheck("o", client.token).status == Upload.ORIGIN_BLOCKED && a.send(client.token, job(1), origin = "o").status == Upload.ORIGIN_BLOCKED)
        val ids = (1..4).map { a.accept(client.token, job(100 + it)) }
        check(a.precheck("p", client.token).freeSlots == 1)
        a.accept(client.token, job(10))
        val before = dump()
        check(a.precheck("p", client.token).let { it.status == Upload.QUEUE_FULL && it.freeSlots == 0 })
        check(dump() == before && f.host.opens.get() == 0)
        f.host.answer = { _, _ -> -1 }
        check(a.runNext().jobId == ids[0])
        check(a.precheck("p", client.token).let { it.status == Upload.QUEUE_STOPPED && it.clientId == client.clientId })
        a.revoke(client.clientId)
        check(a.precheck("p", client.token).let { it.status == Upload.UNAUTHENTICATED && it.clientId == null })
        check(a.precheck("p", client.token).revoked && !a.precheck("p", "wrong").revoked)
    }
    case("Q14 closing the session voids what is queued, lets the job being sent finish and sends nothing else") { f ->
        val a = f.authority(); val client = a.pair("phone")
        check(a.closeSession() == 0)
        val s = a.openSession()!!
        val first = a.accept(client.token, job(40_000)); val second = a.accept(client.token, job(100)); val third = a.accept(client.token, job(200))
        val sending = CountDownLatch(1); val release = CountDownLatch(1)
        f.host.answer = { write, length -> if (write == 1) { sending.countDown(); check(release.await(10, TimeUnit.SECONDS)) }; length }
        var run: LanQueueAuthority.Run? = null
        val worker = thread { run = a.runNext() }
        check(sending.await(10, TimeUnit.SECONDS))
        check(a.closeSession() == 2)
        check(f.state(second) == "VOID" && f.state(third) == "VOID" && f.state(first) == "STARTED")
        check(f.files() == listOf("$first.prn")) { "${f.files()}" }
        check(f.sql("SELECT state FROM sessions WHERE session_id='${s.sessionId}'") == "CLOSED")
        check(a.precheck("o", client.token).status == Upload.NO_SESSION && a.send(client.token, job(1)).status == Upload.NO_SESSION)
        release.countDown(); worker.join(10_000)
        check(run!!.status == RunStatus.COMPLETED && f.state(first) == "COMPLETED" && f.files().isEmpty()) { "$run" }
        check(a.runNext().status == RunStatus.NO_SESSION && f.host.opens.get() == 1)
        check(a.closeSession() == 0)
        // A later session starts empty and works; an uncertain job stays to be reviewed across a close.
        a.openSession()!!
        check(a.runNext().status == RunStatus.IDLE)
        val fourth = a.accept(client.token, job(100))
        f.host.answer = { _, _ -> -1 }
        check(a.runNext().status == RunStatus.UNCERTAIN)
        check(a.closeSession() == 0 && a.queueStopped() && f.state(fourth) == "UNCERTAIN")
        a.openSession()!!
        check(a.precheck("o", client.token).let { it.status == Upload.QUEUE_STOPPED && it.stoppedJob == fourth })
        check(a.recentJobs().map { it.jobId to it.state } == listOf(fourth to "UNCERTAIN", third to "VOID", second to "VOID", first to "COMPLETED"))
        check(a.recentJobs(2).size == 2 && a.recentJobs()[0].error != null)
        check(a.clients() == listOf(LanQueueAuthority.ClientSummary(client.clientId, "phone", true)))
    }
}

fun main() {
    queueCases()
    println("LanQueueAuthority: $cases cases PASS")
}
