// SPDX-License-Identifier: GPL-3.0-or-later
package org.motoprint.e2p31

import org.motoprint.persistence.SqlDriver
import org.motoprint.persistence.SqlTx
import org.motoprint.persistence.ValidatedSnapshot
import java.security.MessageDigest
import java.util.UUID
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.CountDownLatch
import org.motoprint.e2p32.Custody
import org.motoprint.e2c1.*
import java.io.File

/** Isolated database. No USB imports or caller-supplied execution callbacks. */
class Authority(private val db: SqlDriver) {
    enum class Mode { SIMULATED, PHYSICAL }
    data class Binding(val authorization: String, val job: String, val length: Int, val sha256: String,
                       val profile: String, val device: String, val mode: Mode)
    data class Result(val status: String, val fakeOpens: Int)
    private var blocked = false
    private class Capability(val binding: Binding, val nonce: String) {
        private val used = AtomicBoolean(false)
        fun consume() = used.compareAndSet(false, true)
    }

    private fun <T> transaction(body: (SqlTx) -> T): T {
        check(!blocked) { "authority blocked" }
        return try { db.transaction(body) } catch (t: Throwable) { blocked = true; throw t }
    }
    private fun valid(b: Binding) = listOf(b.authorization, b.job, b.profile, b.device).all {
        it.matches(Regex("[A-Za-z0-9_.:-]{1,120}"))
    } && b.length in 1..1_674_316 && b.sha256.matches(Regex("[a-f0-9]{64}"))
    private fun snapshotMatches(b: Binding, s: ValidatedSnapshot): Boolean {
        if (s.length != b.length || s.sha256 != b.sha256) return false
        val digest = MessageDigest.getInstance("SHA-256"); var count = 0
        s.open().use { input -> val buf = ByteArray(16384); while (true) {
            val n = input.read(buf); if (n == -1) break
            if (n <= 0 || count > b.length - n) return false
            digest.update(buf, 0, n); count += n
        } }
        return count == b.length && digest.digest().joinToString("") { "%02x".format(it.toInt() and 255) } == b.sha256
    }
    private fun args(b: Binding) = listOf(b.authorization, b.job, b.length, b.sha256, b.profile, b.device, b.mode.name)
    private val definitions = listOf(
        "CREATE TABLE p31_meta (id INTEGER PRIMARY KEY CHECK(id=1), version INTEGER NOT NULL CHECK(version=1))",
        "CREATE TABLE authorizations (authorization TEXT PRIMARY KEY, job TEXT NOT NULL UNIQUE, length INTEGER NOT NULL CHECK(length BETWEEN 1 AND 1674316), sha256 TEXT NOT NULL, profile TEXT NOT NULL, device TEXT NOT NULL, mode TEXT NOT NULL CHECK(mode IN ('SIMULATED','PHYSICAL')), state TEXT NOT NULL CHECK(state IN ('AUTHORIZED','RESERVED','STARTED','COMPLETED','UNCERTAIN')), nonce TEXT, CHECK((state='AUTHORIZED' AND nonce IS NULL) OR (state<>'AUTHORIZED' AND nonce IS NOT NULL)))",
        "CREATE UNIQUE INDEX exclusive_execution ON authorizations((1)) WHERE state IN ('RESERVED','STARTED')",
        "CREATE TRIGGER immutable_binding BEFORE UPDATE OF authorization,job,length,sha256,profile,device,mode ON authorizations BEGIN SELECT RAISE(ABORT,'immutable binding'); END",
        "CREATE TRIGGER valid_transition BEFORE UPDATE OF state,nonce ON authorizations WHEN NOT ((OLD.state='AUTHORIZED' AND NEW.state='RESERVED' AND OLD.nonce IS NULL AND NEW.nonce IS NOT NULL) OR (OLD.state='RESERVED' AND NEW.state='STARTED' AND NEW.nonce=OLD.nonce) OR (OLD.state='STARTED' AND NEW.state IN ('COMPLETED','UNCERTAIN') AND NEW.nonce=OLD.nonce)) BEGIN SELECT RAISE(ABORT,'invalid transition'); END",
        "CREATE TRIGGER no_delete BEFORE DELETE ON authorizations BEGIN SELECT RAISE(ABORT,'authorization retained'); END"
    )
    private val objectNames = listOf("p31_meta", "authorizations", "exclusive_execution", "immutable_binding", "valid_transition", "no_delete")
    private val resultDefinition = "CREATE TABLE execution_results (authorization TEXT PRIMARY KEY REFERENCES authorizations(authorization), read_bytes INTEGER, accepted_bytes INTEGER, calls INTEGER, transfer_result TEXT, cleanup_result TEXT, error TEXT, terminal TEXT NOT NULL CHECK(terminal IN ('COMPLETED','UNCERTAIN')))"
    private fun metadataCount(tx: SqlTx): Int {
        val row=tx.one("SELECT type,sql FROM sqlite_master WHERE name=?",listOf("android_metadata")) ?: return 0
        check(row[0]=="table" && row[1]=="CREATE TABLE android_metadata (locale TEXT)") { "Authority: android_metadata incompatible" }
        return 1
    }
    private fun checkDefinitions(tx: SqlTx, version: Int, metadata: Int) {
        check(tx.one("SELECT version FROM p31_meta WHERE id=1")?.get(0).let { (it as? Number)?.toInt() } == 1) { "Authority: metadata de esquema inválida" }
        check((tx.one("SELECT count(*) FROM sqlite_master WHERE name NOT GLOB 'sqlite_*'")!![0] as Number).toInt() == definitions.size + (if (version == 2) 1 else 0) + metadata) { "Authority: objetos de esquema inesperados" }
        definitions.forEachIndexed { i, sql -> check(tx.one("SELECT sql FROM sqlite_master WHERE name=?", listOf(objectNames[i]))?.get(0) == sql) { "Authority: definición incompatible: ${objectNames[i]}" } }
        if (version == 2) check(tx.one("SELECT sql FROM sqlite_master WHERE name='execution_results'")?.get(0) == resultDefinition) { "Authority: tabla de resultados incompatible" }
    }
    @Synchronized fun inspectLayout(): String = transaction { tx ->
        val version=(tx.one("PRAGMA user_version")!![0] as Number).toInt(); val metadata=metadataCount(tx)
        if(version==0) {
            check((tx.one("SELECT count(*) FROM sqlite_master WHERE name NOT GLOB 'sqlite_*'")!![0] as Number).toInt()==metadata) { "Authority: base v0 contiene objetos inesperados" }
            "EMPTY"
        } else {
            check(version==1 || version==2) { "Authority: versión desconocida" }; checkDefinitions(tx,version,metadata); "READY"
        }
    }
    @Synchronized fun inspectIdentity(): Custody.SnapshotIdentity? = transaction { tx ->
        val version=(tx.one("PRAGMA user_version")!![0] as Number).toInt()
        check(version==1 || version==2) { "Authority: versión incompatible" }
        checkDefinitions(tx,version,metadataCount(tx))
        val count=(tx.one("SELECT count(*) FROM authorizations")!![0] as Number).toInt()
        check(count in 0..1) { "Authority: cantidad de autorizaciones incompatible" }
        if(count==0) null else {
            val row=tx.one("SELECT authorization,length,sha256 FROM authorizations") ?: error("Authority: autorización ausente")
            Custody.SnapshotIdentity(row[0] as String,(row[1] as Number).toInt(),row[2] as String)
        }
    }
    private fun schema(tx: SqlTx) {
        val version = (tx.one("PRAGMA user_version")!![0] as Number).toInt()
        check(version == 1 || version == 2) { "Authority: versión incompatible" }
        checkDefinitions(tx,version,metadataCount(tx))
        if (version == 1) { tx.exec(resultDefinition); tx.exec("PRAGMA user_version = 2") }
    }
    /** Only an empty, independently owned database may be initialized. */
    @Synchronized fun initializeEmpty() = transaction { tx ->
        check((tx.one("PRAGMA user_version")!![0] as Number).toInt() == 0) { "Authority: versión no inicializable" }
        check((tx.one("SELECT count(*) FROM sqlite_master WHERE name NOT GLOB 'sqlite_*'")!![0] as Number).toInt() == metadataCount(tx)) { "Authority: objetos previos impiden inicializar" }
        definitions.forEach { tx.exec(it); if (it.startsWith("CREATE TABLE p31_meta")) tx.exec("INSERT INTO p31_meta VALUES(1,1)") }
        tx.exec(resultDefinition)
        tx.exec("PRAGMA user_version = 2")
    }
    @Synchronized fun issue(b: Binding, s: ValidatedSnapshot): Boolean {
        if (!valid(b) || !snapshotMatches(b, s)) return false
        return transaction { tx -> schema(tx)
            tx.exec("INSERT OR IGNORE INTO authorizations(authorization,job,length,sha256,profile,device,mode,state) VALUES(?,?,?,?,?,?,?,'AUTHORIZED')", args(b)) == 1
        }
    }
    /** Issues simulation authorization only after validating the persisted snapshot. */
    @Synchronized fun issueStoredSimulation(b: Binding, custody: Custody): Boolean {
        if (!valid(b) || b.mode != Mode.SIMULATED) return false
        if (try { custody.load(b.authorization,b.length,b.sha256) == null } catch (_: Exception) { true }) return false
        return transaction { tx -> schema(tx)
            tx.exec("INSERT OR IGNORE INTO authorizations(authorization,job,length,sha256,profile,device,mode,state) VALUES(?,?,?,?,?,?,?,'AUTHORIZED')",args(b)) == 1
        }
    }
    /** This is the only execution entry in P3.1: a fixed fake, never a physical transport. */
    @Synchronized fun runSimulation(b: Binding, s: ValidatedSnapshot): Result {
        if (!valid(b) || b.mode != Mode.SIMULATED || !snapshotMatches(b, s)) return Result("REJECTED", 0)
        val nonce = UUID.randomUUID().toString()
        try {
            val reserved = transaction { tx -> schema(tx)
                tx.exec("UPDATE authorizations SET state='RESERVED',nonce=? WHERE authorization=? AND job=? AND length=? AND sha256=? AND profile=? AND device=? AND mode=? AND state='AUTHORIZED' AND NOT EXISTS (SELECT 1 FROM authorizations WHERE state IN ('RESERVED','STARTED'))", listOf(nonce) + args(b)) == 1
            }
            if (!reserved) return Result("REJECTED", 0)
            val started = transaction { tx -> schema(tx)
                tx.exec("UPDATE authorizations SET state='STARTED' WHERE authorization=? AND job=? AND nonce=? AND state='RESERVED'", listOf(b.authorization,b.job,nonce)) == 1
            }
            if (!started) return Result("UNCERTAIN", 0)
            val capability = Capability(b, nonce)
            return executeFake(capability)
        } catch (_: Exception) { return Result("BLOCKED_OR_UNCERTAIN", 0) }
    }
    private fun executeFake(capability: Capability): Result {
        // Placeholder only: access to a future transport must be added here, never exposed to callers.
        check(capability.binding.mode == Mode.SIMULATED && capability.consume())
        val opens = 1
        return try {
            val finished = transaction { tx -> schema(tx)
                tx.exec("UPDATE authorizations SET state='COMPLETED' WHERE authorization=? AND job=? AND nonce=? AND state='STARTED'", listOf(capability.binding.authorization,capability.binding.job,capability.nonce)) == 1
            }
            if (finished) Result("COMPLETED", opens) else Result("UNCERTAIN", opens)
        } catch (_: Exception) { Result("UNCERTAIN", opens) }
    }
    data class IntegratedResult(val status: String, val opens: Int, val writes: Int, val accepted: Long)
    interface FakeOpenObserver { fun beforeOpen(); fun afterOpen(); fun afterWrite(accepted: Int) {} }
    data class DurableResult(val terminal: String, val readBytes: Long?, val acceptedBytes: Long?, val calls: Int?, val transfer: String?, val cleanup: String?, val error: String?)
    @Synchronized fun result(id: String): DurableResult? = transaction { tx ->
        schema(tx)
        val state = tx.one("SELECT state FROM authorizations WHERE authorization=?", listOf(id))?.get(0) as? String ?: return@transaction null
        val row = tx.one("SELECT terminal,read_bytes,accepted_bytes,calls,transfer_result,cleanup_result,error FROM execution_results WHERE authorization=?",listOf(id))
        if (row == null) DurableResult(state,null,null,null,null,null,null)
        else DurableResult(row[0] as String,(row[1] as? Number)?.toLong(),(row[2] as? Number)?.toLong(),(row[3] as? Number)?.toInt(),row[4] as String?,row[5] as String?,row[6] as String?)
    }
    private class CleanupObserver(private val delegate: UsbTransport): UsbTransport by delegate {
        var cleanup = "NOT_ATTEMPTED"
        override fun close() { try { delegate.close(); cleanup = "OK" } catch (e: Exception) { cleanup = "FAILED"; throw e } }
    }
    private fun persistResult(tx: SqlTx, b: Binding, nonce: String, terminal: String, result: TransferResult, cleanup: String): Boolean {
        schema(tx)
        val changed = tx.exec("UPDATE authorizations SET state=? WHERE authorization=? AND job=? AND nonce=? AND state='STARTED'",listOf(terminal,b.authorization,b.job,nonce))
        if (changed != 1) return false
        val transfer = if (result.success || result.error == ErrorCode.CLEANUP) "SUCCESS" else "FAILED"
        val error = if (result.success) null else "${result.error}:${result.detail}"
        check(tx.exec("INSERT INTO execution_results(authorization,read_bytes,accepted_bytes,calls,transfer_result,cleanup_result,error,terminal) VALUES(?,?,?,?,?,?,?,?)", listOf(b.authorization,result.bytesRead,result.bytes,result.calls,transfer,cleanup,error,terminal)) == 1)
        return true
    }
    /** Fixed fake implementations only: callers cannot supply USB ports or transports. */
    @Synchronized fun runStoredSimulation(b: Binding, custody: Custody): IntegratedResult = runStored(b, custody, Mode.SIMULATED)
    @Synchronized fun runStoredSimulationObserved(b: Binding, custody: Custody, observer: FakeOpenObserver): IntegratedResult = runStored(b, custody, Mode.SIMULATED, observer)
    @Synchronized fun runStoredPhysicalMock(b: Binding, custody: Custody): IntegratedResult = runStored(b, custody, Mode.PHYSICAL)
    /** Simulation-only checkpoint. It consumes the authorization and never opens a transport. */
    @Synchronized fun checkpointStoredSimulation(b: Binding, custody: Custody, afterStart: Boolean): String {
        if (!valid(b) || b.mode != Mode.SIMULATED) return "REJECTED"
        try {
            if (custody.load(b.authorization, b.length, b.sha256) == null) return "REJECTED"
            val nonce = UUID.randomUUID().toString()
            val reserved = transaction { tx -> schema(tx)
                tx.exec("UPDATE authorizations SET state='RESERVED',nonce=? WHERE authorization=? AND job=? AND length=? AND sha256=? AND profile=? AND device=? AND mode=? AND state='AUTHORIZED' AND NOT EXISTS (SELECT 1 FROM authorizations WHERE state IN ('RESERVED','STARTED'))", listOf(nonce) + args(b)) == 1
            }
            if (!reserved) return "REJECTED"
            if (!afterStart) return "RESERVED"
            val started = transaction { tx -> schema(tx)
                tx.exec("UPDATE authorizations SET state='STARTED' WHERE authorization=? AND job=? AND nonce=? AND state='RESERVED'", listOf(b.authorization,b.job,nonce)) == 1
            }
            return if (started) "STARTED" else "UNCERTAIN"
        } catch (_: Exception) { return "BLOCKED_OR_UNCERTAIN" }
    }
    /** Test-only lifecycle hook: caller must durably record the committed checkpoint before waiting. */
    fun pauseStoredSimulation(b: Binding, custody: Custody, afterStart: Boolean, recordCheckpoint: (String) -> Unit, resume: CountDownLatch): String {
        val state = checkpointStoredSimulation(b, custody, afterStart)
        if (state != "RESERVED" && state != "STARTED") return state
        return try {
            recordCheckpoint(state)
            resume.await()
            state
        } catch (_: Exception) { "BLOCKED_OR_UNCERTAIN" }
    }
    private fun runStored(b: Binding, custody: Custody, mode: Mode, observer: FakeOpenObserver? = null): IntegratedResult {
        val rejected = IntegratedResult("REJECTED", 0, 0, 0)
        if (!valid(b) || b.mode != mode || (mode == Mode.PHYSICAL && b.device != "mock-epson")) return rejected
        val snapshot = try { custody.load(b.authorization, b.length, b.sha256) } catch (_: Exception) { return rejected } ?: return rejected
        val nonce = UUID.randomUUID().toString()
        try {
            val reserved = transaction { tx -> schema(tx)
                tx.exec("UPDATE authorizations SET state='RESERVED',nonce=? WHERE authorization=? AND job=? AND length=? AND sha256=? AND profile=? AND device=? AND mode=? AND state='AUTHORIZED' AND NOT EXISTS (SELECT 1 FROM authorizations WHERE state IN ('RESERVED','STARTED'))", listOf(nonce) + args(b)) == 1
            }
            if (!reserved) return rejected
            val started = transaction { tx -> schema(tx)
                tx.exec("UPDATE authorizations SET state='STARTED' WHERE authorization=? AND job=? AND nonce=? AND state='RESERVED'", listOf(b.authorization,b.job,nonce)) == 1
            }
            if (!started) return IntegratedResult("UNCERTAIN",0,0,0)
            val cap = Capability(b,nonce)
            check(cap.binding.mode == mode && cap.consume())
            val fake: CountedTransport = if (mode == Mode.SIMULATED) PrivateFake(observer) else PrivatePhysicalBackend(cap.binding.device)
            val source = object : PrintJobSource {
                override val metadata = JobMetadata(snapshot.length.toLong(),snapshot.sha256)
                override fun open() = snapshot.open()
            }
            val observed = CleanupObserver(fake)
            val result = TransferController(File(".")).run(source,observed,5000)
            val terminal = if (result.success) "COMPLETED" else "UNCERTAIN"
            return try {
                val saved = transaction { tx -> persistResult(tx,b,nonce,terminal,result,observed.cleanup) }
                IntegratedResult(if (saved) terminal else "UNCERTAIN",fake.opens,fake.writes,result.bytes)
            } catch (_: Exception) { IntegratedResult("UNCERTAIN",fake.opens,fake.writes,result.bytes) }
        } catch (_: Exception) { return IntegratedResult("BLOCKED_OR_UNCERTAIN",0,0,0) }
    }
    private interface CountedTransport : UsbTransport { val opens: Int; val writes: Int }
    private class PrivateFake(private val observer: FakeOpenObserver? = null) : CountedTransport {
        override val physical = false
        override var opens=0; override var writes=0
        override fun open() { observer?.beforeOpen(); opens++; observer?.afterOpen() }
        override fun connected() = true
        override fun write(buffer: ByteArray, offset: Int, length: Int, timeoutMs: Int): Int { writes++; observer?.afterWrite(length); return length }
        override fun close() {}
    }
    /** E2-P1's open/claim(false)/bulk OUT/release/close sequence, restricted to this fixed mock port.
     * No Android or caller-provided port is reachable from this class. */
    private class PrivatePhysicalBackend(private val device: String) : CountedTransport {
        override val physical = true
        override var opens = 0; override var writes = 0
        private val port = MockUsbPort()
        private var connection: MockUsbPort.Connection? = null
        private var claimed = false
        override fun connected() = port.present && device == "mock-epson"
        override fun open() {
            if (!connected()) throw TransportException(ErrorCode.DISCONNECTED, "device absent")
            val desc = port.descriptor
            val interfaces = desc.interfaces.filter { it.id == 0 && it.alternate == 0 }
            val matching = interfaces.filter { iface ->
                val out = iface.endpoints.filter { it.type == 2 && (it.address and 0x80) == 0 }
                iface.cls == 7 && iface.sub == 1 && iface.protocol == 2 && out.size == 1 && out[0].address == 4 && out[0].maxPacket == 64
            }
            if (desc.vendor != 0x04b8 || desc.product != 0x005e || desc.cls !in listOf(0,7) || interfaces.size != 1 || matching.size != 1)
                throw TransportException(ErrorCode.DEVICE, "descriptor mismatch")
            if (!port.permission) throw TransportException(ErrorCode.PERMISSION, "permission missing")
            opens++; val c = port.open(); connection = c
            if (!c.claim(false)) throw TransportException(ErrorCode.CLAIM, "claim failed")
            claimed = true
        }
        override fun write(buffer: ByteArray, offset: Int, length: Int, timeoutMs: Int): Int {
            require(offset >= 0 && length in 1..TransferController.MAX_WRITE_BYTES && offset <= buffer.size-length && timeoutMs > 0)
            if (!connected()) throw TransportException(ErrorCode.DISCONNECTED, "disconnected")
            if (!port.permission) throw TransportException(ErrorCode.PERMISSION, "permission lost")
            val c = connection ?: throw TransportException(ErrorCode.OPEN, "not open")
            if (!claimed) throw TransportException(ErrorCode.CLAIM, "not claimed")
            writes++
            return c.bulkOut(buffer, offset, length, timeoutMs)
        }
        override fun close() {
            val c = connection ?: return
            var error: Exception? = null
            try { if (claimed && !c.release()) error = IllegalStateException("release failed") }
            catch (e: Exception) { error = e }
            finally {
                try { c.close() } catch (e: Exception) { if (error == null) error = e else error.addSuppressed(e) }
                connection = null; claimed = false
            }
            if (error != null) throw error
        }
        private class MockUsbPort {
            val present = true; val permission = true
            val descriptor = DeviceDescriptor(0x04b8,0x005e,0,listOf(InterfaceDescriptor(0,0,7,1,2,listOf(Endpoint(4,2,64)))))
            fun open() = Connection()
            class Connection {
                fun claim(force: Boolean) = !force
                fun bulkOut(buffer: ByteArray, offset: Int, length: Int, timeoutMs: Int): Int {
                    require(offset >= 0 && length > 0 && offset <= buffer.size-length && timeoutMs > 0)
                    return length
                }
                fun release() = true
                fun close() {}
            }
        }
    }
    /** Observation only; never mutates another instance's active work or grants access. */
    @Synchronized fun inspect(id: String): String = transaction { tx -> schema(tx)
        val state = tx.one("SELECT state FROM authorizations WHERE authorization=?", listOf(id))?.get(0) as? String
        when (state) { null -> "MISSING"; "RESERVED", "STARTED" -> "ACTIVE_OR_INTERRUPTED_UNCERTAIN"; else -> state }
    }
}
