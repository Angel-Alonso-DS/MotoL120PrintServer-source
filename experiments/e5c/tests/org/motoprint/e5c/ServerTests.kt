// SPDX-License-Identifier: GPL-3.0-or-later
package org.motoprint.e5c

import org.motoprint.e2p4.*
import org.motoprint.e5b.FileCustody
import org.motoprint.e5b.FileOps
import org.motoprint.e5b.LanQueueAuthority
import org.motoprint.e5b.LanQueueAuthority.RunStatus
import org.motoprint.persistence.JdbcTestDriver
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.net.Socket
import java.net.SocketTimeoutException
import java.nio.channels.FileChannel
import java.nio.file.Files
import java.nio.file.StandardOpenOption
import java.security.MessageDigest
import java.util.Base64
import java.util.concurrent.Semaphore
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

private val l120 = UsbDeviceView("/dev/bus/usb/001/002", 1002, 0x04b8, 0x005e, 0,
    listOf(UsbInterfaceView(0, 0, 7, 1, 2, listOf(UsbEndpointView(4, 2, 64)))))

private class Host : UsbHostFacade {
    @Volatile var answer: (Int) -> Int = { it }
    val sent = ByteArrayOutputStream()
    override fun devices() = listOf(l120)
    override fun hasPermission(device: UsbDeviceView) = true
    override fun requestPermission(device: UsbDeviceView): Unit = error("never requested")
    override fun open(device: UsbDeviceView) = object : UsbConnectionFacade {
        override fun claim(interfaceIndex: Int) = true
        override fun bulkOut(interfaceIndex: Int, endpointIndex: Int, buffer: ByteArray, offset: Int, length: Int, timeoutMs: Int): Int {
            val n = answer(length)
            if (n > 0) sent.write(buffer, offset, n)
            return n
        }
        override fun release(interfaceIndex: Int) = true
        override fun close() {}
    }
}

/** A PRN is "PRN:" followed by the image. [gate] holds renders back; [behaviour] replaces the output. */
private class FakeRenderer : Renderer {
    @Volatile var gate: Semaphore? = null
    @Volatile var behaviour: ((File, File) -> Unit)? = null
    @Volatile var cancel: RenderCancel? = null
    override fun render(image: File, prn: File, maxBytes: Int, cancel: RenderCancel) {
        check(maxBytes == 32 * 1024 * 1024)
        this.cancel = cancel
        gate?.let { check(it.tryAcquire(20, TimeUnit.SECONDS)) }
        behaviour?.let { it(image, prn); return }
        prn.writeBytes("PRN:".toByteArray() + image.readBytes())
    }
}

private val jpeg = byteArrayOf(0xff.toByte(), 0xd8.toByte(), 0xff.toByte(), 0xe0.toByte()) + ByteArray(3000) { it.toByte() }
private val png = byteArrayOf(0x89.toByte(), 0x50, 0x4e, 0x47, 0x0d, 0x0a, 0x1a, 0x0a) + ByteArray(2000) { (it * 7).toByte() }

private class Reply(val status: Int, val headers: Map<String, String>, val body: String)

private class Fixture(timeouts: LanServer.Timeouts, autoSend: Boolean, jobsPerSession: Int) : AutoCloseable {
    val root: File = Files.createTempDirectory("e5c-").toFile()
    private val drivers = mutableListOf<JdbcTestDriver>()
    private fun driver(name: String) = JdbcTestDriver("jdbc:sqlite:${File(root, name).absolutePath}").also { drivers.add(it) }
    val host = Host(); val renderer = FakeRenderer()
    val custody = FileCustody(File(root, "prn"), driver("custody.db"), object : FileOps {
        override fun syncDirectory(directory: File) = FileChannel.open(directory.toPath(), StandardOpenOption.READ).use { it.force(true) }
    })
    val queue = LanQueueAuthority(driver("queue.db"), custody, FacadeUsbPort(host))
    var now = 0L
    val work = File(root, "work")
    val events = java.util.concurrent.ConcurrentLinkedQueue<String>()
    val server = LanServer(queue, renderer, work, port = 0, timeouts = timeouts, pairing = PairingCode { now },
        autoSend = autoSend, jobsPerSession = jobsPerSession, onEvent = { events.add(it) })
    init { checkNotNull(server.openSession()) }
    val address get() = "127.0.0.1:${server.boundPort}"
    fun sql(query: String): String = driver("queue.db").transaction { tx -> tx.one(query)?.joinToString("|") { it.toString() } ?: "" }
    fun jobs() = sql("SELECT count(*) FROM jobs").toInt()
    fun temporaries() = work.listFiles()!!.map { it.name }
    override fun close() { server.close(); drivers.forEach { it.close() }; root.deleteRecursively() }

    fun connect() = Socket("127.0.0.1", server.boundPort).apply { soTimeout = 10_000 }

    /** Headers for a same-origin POST. */
    fun post(path: String, cookie: String?, length: Long?, vararg extra: String): String {
        val lines = mutableListOf("POST $path HTTP/1.1", "Host: $address", "Origin: http://$address", "X-MotoPrint: 1")
        if (cookie != null) lines.add("Cookie: mp_token=$cookie")
        if (length != null) lines.add("Content-Length: $length")
        lines.addAll(extra)
        return lines.joinToString("\r\n") + "\r\n\r\n"
    }
    /** As the page asks: with its own header and, as browsers do for a same-origin GET, without Origin. */
    fun get(path: String, cookie: String? = null) = "GET $path HTTP/1.1\r\nHost: $address\r\nX-MotoPrint: 1\r\n" +
        (if (cookie != null) "Cookie: mp_token=$cookie\r\n" else "") + "\r\n"

    fun request(head: String, body: ByteArray = ByteArray(0)): Reply = connect().use { s ->
        s.getOutputStream().write(head.toByteArray(Charsets.ISO_8859_1) + body)
        read(s)
    }

    fun upload(token: String, data: ByteArray): Reply = request(post("/upload", token, data.size.toLong()), data)
    fun accepted(token: String, data: ByteArray): String = upload(token, data).let { r ->
        check(r.status == 202) { "${r.status} ${r.body}" }
        Regex("\\{\"job\":\"([a-f0-9-]{36})\"}").matchEntire(r.body)!!.groupValues[1]
    }
    fun status(token: String, job: String) = request(get("/status?job=$job", token))
    fun await(token: String, job: String, state: String): String {
        val until = System.nanoTime() + 20_000_000_000
        var body = ""
        while (System.nanoTime() < until) {
            body = status(token, job).body
            if (body.contains("\"state\":\"$state\"")) return body
            Thread.sleep(20)
        }
        error("never $state: $body")
    }
    fun pairOverHttp(): Reply {
        val code = server.startPairing()!!
        return request(post("/pair", null, 8), code.toByteArray())
    }
    fun token(): String = pairOverHttp().let { r ->
        check(r.status == 200) { "${r.status}" }
        r.headers.getValue("set-cookie").substringAfter("mp_token=").substringBefore(';')
    }
}

/** Reads the whole answer: every response closes the connection. */
private fun read(s: Socket): Reply {
    val out = ByteArrayOutputStream()
    val buffer = ByteArray(8192)
    try { while (true) { val n = s.getInputStream().read(buffer); if (n < 0) break; out.write(buffer, 0, n) } }
    catch (e: IOException) { if (e is SocketTimeoutException || out.size() == 0) throw e }
    val text = out.toString("UTF-8")
    var rest = text
    if (rest.startsWith("HTTP/1.1 100")) rest = rest.substringAfter("\r\n\r\n")
    val head = rest.substringBefore("\r\n\r\n").split("\r\n")
    val headers = head.drop(1).associate { it.substringBefore(": ").lowercase() to it.substringAfter(": ") }
    check(headers["connection"] == "close") { text }
    return Reply(head[0].split(' ')[1].toInt(), headers, rest.substringAfter("\r\n\r\n"))
}

private var cases = 0
/** H01–H11 drive the queue themselves; [autoSend] leaves it to the server's worker. */
private fun case(name: String, timeouts: LanServer.Timeouts = LanServer.Timeouts(lingerMs = 100), autoSend: Boolean = false,
                 jobsPerSession: Int = Int.MAX_VALUE, body: (Fixture) -> Unit) {
    Fixture(timeouts, autoSend, jobsPerSession).use(body); cases++; println("$name PASS")
}

private fun until(what: String, condition: () -> Boolean) {
    val end = System.nanoTime() + 20_000_000_000
    while (!condition()) { check(System.nanoTime() < end) { "never: $what" }; Thread.sleep(10) }
}

/** Only the headers are sent: the refusal must arrive, and the connection close, while the body is still owed. */
private fun Fixture.refusedUnread(head: String, status: Int) {
    val started = System.nanoTime()
    val r = request(head)
    val ms = (System.nanoTime() - started) / 1_000_000
    check(r.status == status) { "$status expected, ${r.status} ${r.body}: $head" }
    check(ms < 3_000) { "$ms ms" }
}

private fun serverCases() {
    case("H01 malformed requests, oversized head, missing length, chunked, unknown method and route") { f ->
        val token = f.token()
        fun status(head: String) = f.request(head).status
        val host = "Host: ${f.address}\r\n"
        check(status("GARBAGE\r\n\r\n") == 400)
        check(status("GET  / HTTP/1.1\r\n$host\r\n") == 400)
        check(status("GET http://x/ HTTP/1.1\r\n$host\r\n") == 400)
        check(status("GET / HTTP/2.0\r\n$host\r\n") == 505)
        check(status("GET / HTTP/1.1\r\n${host}X: a\nY: b\r\n\r\n") == 400)
        check(status("GET / HTTP/1.1\r\n${host}NoColon\r\n\r\n") == 400)
        check(status("GET / HTTP/1.1\r\n${host}X : a\r\n\r\n") == 400)
        check(status("GET / HTTP/1.1\r\n${host} folded\r\n\r\n") == 400)
        check(status("GET / HTTP/1.1\r\n$host$host\r\n") == 400)
        check(status("GET / HTTP/1.1\r\n\r\n") == 400) // no Host
        check(status("GET / HTTP/1.1\r\nHost: evil.example:${f.server.boundPort}\r\n\r\n") == 403)
        check(status("GET / HTTP/1.1\r\n${host}Content-Length: 5\r\n\r\n") == 400)
        fun sized(total: Int): String { val frame = "GET / HTTP/1.1\r\n${host}X: \r\n\r\n"; return frame.replace("X: ", "X: " + "a".repeat(total - frame.length)) }
        check(sized(8192).length == 8192 && status(sized(8192)) == 200)
        check(status(sized(8193)) == 431)
        check(status("GET /" + "a".repeat(9000) + " HTTP/1.1\r\n$host\r\n") == 431)
        check(status(f.post("/upload", token, null)) == 411)
        check(status(f.post("/pair", null, null)) == 411)
        check(status(f.post("/upload", token, null, "Transfer-Encoding: chunked")) == 400)
        check(status(f.post("/upload", token, 10, "Transfer-Encoding: identity")) == 400)
        check(status(f.post("/upload", token, null, "Content-Length: 5", "Content-Length: 5")) == 400)
        for (bad in listOf("-1", "abc", "1e3", "+5", "9999999999999999999", ""))
            check(status(f.post("/upload", token, null, "Content-Length: $bad")) == 400) { bad }
        fun method(m: String, path: String) = f.request("$m $path HTTP/1.1\r\n$host\r\n")
        check(method("PUT", "/").let { it.status == 405 && it.headers["allow"] == "GET" })
        check(method("GET", "/upload").let { it.status == 405 && it.headers["allow"] == "POST" })
        check(method("GET", "/pair").status == 405 && method("POST", "/status").status == 405 && method("HEAD", "/").status == 405)
        check(method("OPTIONS", "/upload").status == 405) // no cross-origin preflight is ever granted
        for (path in listOf("/nope", "/upload/", "/..", "/favicon.ico")) check(method("GET", path).status == 404) { path }
        check(method("DELETE", "/nope").status == 404)
        check(f.jobs() == 0 && f.temporaries().isEmpty())

        val page = method("GET", "/")
        check(page.status == 200 && page.headers.getValue("content-type").startsWith("text/html"))
        for (external in listOf("http://", "https://", " src=", "@import", "url(")) check(!page.body.contains(external)) { external }
        fun hash(tag: String) = "'sha256-" + Base64.getEncoder().encodeToString(MessageDigest.getInstance("SHA-256")
            .digest(page.body.substringAfter("<$tag>").substringBefore("</$tag>").toByteArray())) + "'"
        val policy = page.headers.getValue("content-security-policy")
        check(policy.startsWith("default-src 'none'") && policy.contains("script-src ${hash("script")};") && policy.contains("style-src ${hash("style")};")) { policy }
    }
    case("H02 upload without cookie, revoked, foreign Origin or no own header: refused without reading the body") { f ->
        val token = f.token()
        val length = 10_000_000L
        val good = f.post("/upload", token, length)
        f.refusedUnread(f.post("/upload", null, length), 401)
        f.refusedUnread(f.post("/upload", "0".repeat(64), length), 401)
        f.refusedUnread(f.post("/upload", "not-a-token", length), 401)
        f.refusedUnread(good.replace("Origin: http://${f.address}", "Origin: http://evil.example"), 403)
        f.refusedUnread(good.replace("Origin: http://${f.address}\r\n", ""), 403)
        f.refusedUnread(good.replace("X-MotoPrint: 1\r\n", ""), 403)
        f.refusedUnread(good.replace("X-MotoPrint: 1", "X-MotoPrint: 0"), 403)
        // Control: with everything right the server does wait for the body.
        f.connect().use { s ->
            s.soTimeout = 700
            s.getOutputStream().write(good.toByteArray())
            check(runCatching { s.getInputStream().read() }.exceptionOrNull() is SocketTimeoutException)
        }
        Thread.sleep(300)
        check(f.queue.revoke(f.sql("SELECT client_id FROM clients")))
        f.refusedUnread(good, 401)
        check(f.jobs() == 0 && f.temporaries().isEmpty())
        // Repeated bad cookies block the origin, as repeated bad tokens do in the queue.
        repeat(5) { f.request(f.post("/upload", "1".repeat(64), length)) }
        f.refusedUnread(f.post("/upload", "1".repeat(64), length), 429)
    }
    case("H03 stopped, full, no session or body too large: refused without reading the body") { f ->
        val token = f.token()
        val length = 1000L
        f.refusedUnread(f.post("/upload", token, LanServer.MAX_IMAGE_BYTES + 1L), 413)
        f.refusedUnread(f.post("/upload", token, 0), 400)
        val largest = jpeg.copyOf(LanServer.MAX_IMAGE_BYTES)
        f.await(token, f.accepted(token, largest), "QUEUED")
        check(f.queue.runNext().status == RunStatus.COMPLETED)
        // Four in the queue and one still rendering leave no place for another.
        repeat(4) { check(f.queue.enqueue("direct", token, 3, ByteArrayInputStream(byteArrayOf(1, 2, 3))).status == LanQueueAuthority.Upload.ACCEPTED) }
        f.renderer.gate = Semaphore(0)
        val rendering = f.accepted(token, jpeg)
        f.refusedUnread(f.post("/upload", token, length), 429)
        f.renderer.gate!!.release()
        f.await(token, rendering, "QUEUED")
        f.renderer.gate = null
        f.refusedUnread(f.post("/upload", token, length), 429) // five in the queue
        f.host.answer = { -1 }
        check(f.queue.runNext().status == RunStatus.UNCERTAIN)
        f.refusedUnread(f.post("/upload", token, length), 409)
        // The queue's session replaced behind the server's back: the server's is gone.
        check(f.queue.openSession() != null)
        f.refusedUnread(f.post("/upload", token, length), 409)
        check(f.temporaries().isEmpty())
        val port = f.server.boundPort
        f.server.closeSession()
        check(f.server.boundPort == 0 && f.server.startPairing() == null)
        check(runCatching { Socket("127.0.0.1", port).close() }.isFailure) // nothing listens without a session
        check(f.server.openSession() != null && f.server.boundPort != 0)
    }
    case("H04 pairing: right, expired, reused, five failures, none without the button, cookie attributes") { f ->
        fun attempt(code: String) = f.request(f.post("/pair", null, code.length.toLong()), code.toByteArray())
        fun clients() = f.sql("SELECT count(*) FROM clients").toInt()
        fun other(code: String) = if (code == "00000000") "00000001" else "00000000"
        for (guess in listOf("00000000", "12345678", "")) check(attempt(guess).status in listOf(400, 403))
        check(clients() == 0)

        val code = f.server.startPairing()!!
        check(code.matches(Regex("[0-9]{8}")))
        val paired = attempt(code)
        check(paired.status == 200)
        val cookie = paired.headers.getValue("set-cookie")
        check(cookie.matches(Regex("mp_token=[a-f0-9]{64}; HttpOnly; SameSite=Strict; Path=/; Max-Age=31536000"))) { cookie }
        check(!paired.body.contains(cookie.substring(9, 73)))
        check(attempt(code).status == 403 && clients() == 1) // one use

        val late = f.server.startPairing()!!
        f.now += PairingCode.LIFETIME_NANOS + 1
        check(attempt(late).status == 403)
        val inTime = f.server.startPairing()!!
        f.now += PairingCode.LIFETIME_NANOS
        check(attempt(inTime).status == 200)

        val doomed = f.server.startPairing()!!
        repeat(5) { check(attempt(other(doomed)).status == 403) }
        check(attempt(doomed).status == 403)
        val kept = f.server.startPairing()!!
        repeat(4) { check(attempt(other(kept)).status == 403) }
        // A cross-origin attempt neither pairs nor counts.
        check(f.request(f.post("/pair", null, 8).replace("Origin: http://${f.address}", "Origin: http://evil.example"), kept.toByteArray()).status == 403)
        check(attempt(kept).status == 200 && clients() == 3)

        val cancelled = f.server.startPairing()!!
        f.server.closeSession()
        check(f.server.openSession() != null)
        check(attempt(cancelled).status == 403)
    }
    case("H05 header and body timeouts; a third simultaneous client is refused",
        LanServer.Timeouts(headerMs = 1_500, bodyIdleMs = 1_500, lingerMs = 100)) { f ->
        val token = f.token()
        fun timed(block: () -> Reply): Pair<Reply, Long> { val t = System.nanoTime(); val r = block(); return r to (System.nanoTime() - t) / 1_000_000 }
        // A head that drips stays within one total deadline, not one per byte.
        val (slowHead, headMs) = timed {
            f.connect().use { s ->
                val drip = thread { runCatching { for (c in "GET / HTTP/1.1\r\nX: abcdefghij") { s.getOutputStream().write(c.code); Thread.sleep(200) } } }
                read(s).also { drip.join() }
            }
        }
        check(slowHead.status == 408 && headMs in 1_400..5_000) { "${slowHead.status} $headMs" }
        val (slowBody, bodyMs) = timed { f.request(f.post("/upload", token, 1000), jpeg.copyOf(100)) }
        check(slowBody.status == 408 && bodyMs >= 1_400) { "${slowBody.status} $bodyMs" }
        check(f.temporaries().isEmpty())
        // A body that ends early.
        f.connect().use { s ->
            s.getOutputStream().write(f.post("/upload", token, 1000).toByteArray() + jpeg.copyOf(100))
            s.shutdownOutput()
            check(read(s).status == 400)
        }
        check(f.temporaries().isEmpty() && f.jobs() == 0)

        val first = f.connect(); val second = f.connect()
        first.getOutputStream().write("GET".toByteArray()); second.getOutputStream().write("GET".toByteArray())
        f.connect().use { third -> check(read(third).status == 503) }
        first.close()
        Thread.sleep(300)
        check(f.request(f.get("/")).status == 200)
        second.close()
        // Nothing stayed reserved: the queue still takes five.
        repeat(5) { f.await(token, f.accepted(token, jpeg), "QUEUED") }
        check(f.upload(token, jpeg).status == 429)
    }
    case("H06 pair, upload, 202, RENDERING, QUEUED, COMPLETED with the fake renderer and the mock port") { f ->
        val token = f.token()
        f.renderer.gate = Semaphore(0)
        val job = f.accepted(token, jpeg)
        check(f.status(token, job).let { it.status == 200 && it.body == "{\"job\":\"$job\",\"state\":\"RENDERING\"}" })
        check(f.jobs() == 0)
        f.renderer.gate!!.release()
        f.await(token, job, "QUEUED")
        check(f.queue.runNext().status == RunStatus.COMPLETED)
        f.await(token, job, "COMPLETED")
        check(f.host.sent.toByteArray().contentEquals("PRN:".toByteArray() + jpeg))
        check(f.temporaries().isEmpty() && f.jobs() == 1)
        f.renderer.gate = null
        // PNG, and a client that waits for 100 Continue.
        val second = f.connect().use { s ->
            s.getOutputStream().write(f.post("/upload", token, png.size.toLong(), "Expect: 100-continue").toByteArray())
            val interim = ByteArray(25)
            var n = 0
            while (n < interim.size) n += s.getInputStream().read(interim, n, interim.size - n).also { check(it > 0) }
            check(String(interim) == "HTTP/1.1 100 Continue\r\n\r\n")
            s.getOutputStream().write(png)
            read(s)
        }
        check(second.status == 202)
        f.await(token, second.body.substringAfter(":\"").substringBefore('"'), "QUEUED")
        for (notImage in listOf("GIF89a..........".toByteArray(), byteArrayOf(0xff.toByte(), 0xd8.toByte()), png.copyOf(7)))
            check(f.upload(token, notImage).status == 415)
        check(f.temporaries().isEmpty() && f.jobs() == 2)
        // A new session voids what had not reached the queue.
        f.renderer.gate = Semaphore(0)
        val pending = f.accepted(token, jpeg)
        check(f.server.openSession() != null)
        f.await(token, pending, "VOID")
        f.renderer.gate!!.release()
        f.renderer.gate = null
        f.await(token, f.accepted(token, jpeg), "QUEUED") // renders after the voided one, on the single thread
        f.await(token, pending, "VOID")
        check(f.jobs() == 3 && f.temporaries().isEmpty())
    }
    case("H07 a failed render queues nothing and leaves the state visible") { f ->
        val token = f.token()
        val failures = listOf<Pair<(File, File) -> Unit, String>>(
            { _: File, _: File -> throw RenderException("imagen \"dañada\"") } to "imagen dañada",
            { _: File, prn: File -> prn.writeText("half"); error("decoder exploded at /secret/path") } to "error al preparar la imagen",
            { _: File, _: File -> throw OutOfMemoryError() } to "memoria insuficiente",
            { _: File, prn: File -> prn.writeBytes(ByteArray(0)) } to "el PRN está vacío o es demasiado grande",
            { _: File, prn: File -> prn.writeBytes(ByteArray(32 * 1024 * 1024 + 1)) } to "el PRN está vacío o es demasiado grande",
            { _: File, _: File -> } to "el PRN está vacío o es demasiado grande",
        )
        for ((behaviour, reason) in failures) {
            f.renderer.behaviour = behaviour
            val job = f.accepted(token, jpeg)
            val body = f.await(token, job, "FAILED")
            check(body == "{\"job\":\"$job\",\"state\":\"FAILED\",\"reason\":\"$reason\"}") { body }
            check(f.jobs() == 0 && f.temporaries().isEmpty())
        }
        f.renderer.behaviour = null
        repeat(5) { f.await(token, f.accepted(token, jpeg), "QUEUED") } // no reservation leaked
        check(f.jobs() == 5)
        // Revoked while rendering: nothing is queued for that client.
        repeat(5) { check(f.queue.runNext().status == RunStatus.COMPLETED) }
        f.renderer.gate = Semaphore(0)
        f.accepted(token, jpeg)
        check(f.queue.revoke(f.sql("SELECT client_id FROM clients")))
        f.renderer.gate!!.release()
        val until = System.nanoTime() + 10_000_000_000
        while (f.temporaries().isNotEmpty() && System.nanoTime() < until) Thread.sleep(20)
        check(f.jobs() == 5 && f.temporaries().isEmpty())
    }
    case("H08 status shows nothing of another client") { f ->
        val mine = f.token(); val other = f.token()
        check(mine != other)
        val job = f.accepted(mine, jpeg)
        f.await(mine, job, "QUEUED")
        val foreign = f.status(other, job)
        val unknown = f.status(other, "00000000-0000-0000-0000-000000000000")
        check(foreign.status == 404 && unknown.status == 404 && foreign.body == unknown.body)
        check(f.request(f.get("/status?job=$job")).status == 401)
        check(f.status("0".repeat(64), job).status == 401)
        for (query in listOf("", "?job=", "?job=x", "?job=$job&job=$job", "?id=$job"))
            check(f.request(f.get("/status$query", mine)).status == 400) { query }
        check(f.status(mine, job).status == 200)
        f.queue.revoke(f.sql("SELECT client_id FROM jobs"))
        check(f.status(mine, job).status == 401)
    }
    case("H09 GET /status without Origin works for its client; a foreign Origin or no own header does not") { f ->
        val token = f.token()
        val job = f.accepted(token, jpeg)
        f.await(token, job, "QUEUED")
        val asked = f.get("/status?job=$job", token)
        check(!asked.contains("Origin:"))
        check(f.request(asked).let { it.status == 200 && it.body.contains("\"state\":\"QUEUED\"") })
        fun withOrigin(value: String) = f.request(asked.replace("X-MotoPrint: 1\r\n", "X-MotoPrint: 1\r\nOrigin: $value\r\n")).status
        check(withOrigin("http://${f.address}") == 200)
        for (foreign in listOf("http://evil.example", "null", "", "https://${f.address}")) check(withOrigin(foreign) == 403) { foreign }
        check(f.request(asked.replace("X-MotoPrint: 1\r\n", "")).status == 403)
        // The page sends the header the server asks for.
        check(f.request(f.get("/")).body.contains("fetch('/status?job=' + job, {headers: {'X-MotoPrint': '1'}})"))
    }
    case("H10 POST /pair and /upload without Origin: 403 without reading the body") { f ->
        val token = f.token()
        fun without(head: String) = head.replace("Origin: http://${f.address}\r\n", "").also { check(!it.contains("Origin:")) }
        val code = f.server.startPairing()!!
        repeat(6) { f.refusedUnread(without(f.post("/pair", null, 8)), 403) }
        f.refusedUnread(without(f.post("/upload", token, 10_000_000)), 403)
        check(f.jobs() == 0 && f.temporaries().isEmpty())
        check(f.sql("SELECT count(*) FROM clients") == "1")
        // Those attempts neither used the code nor counted against it.
        check(f.request(f.post("/pair", null, 8), code.toByteArray()).status == 200)
    }
    case("H11 /precheck says in words why an upload would be refused, and changes nothing") { f ->
        val token = f.token()
        fun ask(cookie: String?, query: String = "?bytes=1000"): String {
            val r = f.request(f.get("/precheck$query", cookie))
            check(r.status == 200 && r.headers.getValue("content-type") == "application/json; charset=utf-8") { "${r.status} ${r.body}" }
            return r.body
        }
        fun refused(cookie: String?, words: String, query: String = "?bytes=1000") =
            ask(cookie, query).let { check(it.startsWith("{\"ok\":false,\"motivo\":\"") && it.contains(words)) { it } }
        val ready = "{\"ok\":true,\"motivo\":\"Listo para enviar (máximo 20 MiB por imagen)\"}"
        check(ask(token) == ready && ask(token, "") == ready && ask(token, "?bytes=${LanServer.MAX_IMAGE_BYTES}") == ready)
        refused(null, "no está emparejado")
        refused("0".repeat(64), "no está emparejado")
        refused(token, "máximo es 20 MiB", "?bytes=${LanServer.MAX_IMAGE_BYTES + 1}")
        check(f.request(f.get("/precheck?bytes=x", token)).status == 400)
        val asked = f.get("/precheck", token)
        check(f.request(asked.replace("X-MotoPrint: 1\r\n", "")).status == 403)
        check(f.request(asked.replace("X-MotoPrint: 1\r\n", "X-MotoPrint: 1\r\nOrigin: http://evil.example\r\n")).status == 403)
        check(f.request(asked.replace("GET ", "POST ")).status == 405)
        check(f.jobs() == 0 && f.temporaries().isEmpty())
        repeat(5) { f.await(token, f.accepted(token, jpeg), "QUEUED") }
        refused(token, "cola está llena")
        f.host.answer = { -1 }
        val stuck = f.queue.runNext().jobId!!
        refused(token, "detenida: falta revisar en el teléfono el trabajo ${stuck.take(8)}")
        check(f.server.acknowledge(stuck))
        check(ask(token) == ready)
        f.queue.closeSession()
        refused(token, "No hay una sesión abierta")
        check(f.queue.revoke(f.sql("SELECT client_id FROM clients")))
        repeat(8) { refused(token, "fue revocado") } // a revoked browser asking does not get its address blocked
        repeat(4) { refused("1".repeat(64), "no está emparejado") } // with the unknown cookie above, five
        refused("1".repeat(64), "Demasiados intentos")
        // The page asks before uploading and again after a failure.
        val page = f.request(f.get("/")).body
        check(page.contains("fetch('/precheck?bytes=' + size, {headers: {'X-MotoPrint': '1'}})"))
        check(page.contains("await explain('No se pudo enviar la imagen', file.size)"))
    }
    case("H12 one worker renders and sends: nothing overlaps, acknowledge resumes, nothing is sent after closing",
        autoSend = true) { f ->
        val token = f.token()
        val busy = java.util.concurrent.atomic.AtomicInteger(); val overlaps = java.util.concurrent.atomic.AtomicInteger()
        val writes = java.util.concurrent.atomic.AtomicInteger()
        fun alone(block: () -> Unit) { if (busy.incrementAndGet() != 1) overlaps.incrementAndGet(); try { block() } finally { busy.decrementAndGet() } }
        fun states() = f.sql("SELECT group_concat(state) FROM (SELECT state FROM jobs ORDER BY seq)")
        f.renderer.behaviour = { image, prn -> alone { Thread.sleep(30); prn.writeBytes("PRN:".toByteArray() + image.readBytes()) } }
        f.host.answer = { length -> alone { writes.incrementAndGet(); Thread.sleep(30) }; length }
        val first = (1..4).map { f.accepted(token, jpeg) }
        first.forEach { f.await(token, it, "COMPLETED") }
        check(overlaps.get() == 0 && writes.get() == 4) { "$overlaps $writes" }

        // As the build without transfers: the first write fails, the queue stops and waits for a person.
        f.host.answer = { writes.incrementAndGet(); -1 }
        val stuck = f.accepted(token, jpeg)
        f.await(token, stuck, "UNCERTAIN")
        check(f.upload(token, jpeg).status == 409)
        val waiting = f.queue.enqueue("direct", token, 3, ByteArrayInputStream(byteArrayOf(1, 2, 3)))
        check(waiting.status == LanQueueAuthority.Upload.QUEUE_STOPPED)
        f.host.answer = { length -> writes.incrementAndGet(); length }
        val job = f.sql("SELECT job_id FROM jobs WHERE state='UNCERTAIN'")
        Thread.sleep(200)
        check(writes.get() == 5)
        check(f.server.acknowledge(job) && !f.server.acknowledge(job))
        f.await(token, f.accepted(token, jpeg), "COMPLETED")
        check(writes.get() == 6)

        // Queued before the review, sent because of it.
        val release = Semaphore(0); val sending = Semaphore(0)
        f.host.answer = { sending.release(); check(release.tryAcquire(20, TimeUnit.SECONDS)); -1 }
        f.accepted(token, jpeg)
        check(sending.tryAcquire(20, TimeUnit.SECONDS))
        check(f.queue.enqueue("direct", token, 3, ByteArrayInputStream(byteArrayOf(1, 2, 3))).status == LanQueueAuthority.Upload.ACCEPTED)
        release.release()
        until("stopped") { states().endsWith("UNCERTAIN,QUEUED") }
        f.host.answer = { length -> writes.incrementAndGet(); length }
        check(f.server.acknowledge(f.sql("SELECT job_id FROM jobs WHERE state='UNCERTAIN' AND acknowledged=0")))
        until("resumed") { states().endsWith("UNCERTAIN,COMPLETED") }

        // Closed while a job is being sent: it finishes; what waited, rendered or not, is void.
        f.host.answer = { length -> sending.release(); check(release.tryAcquire(20, TimeUnit.SECONDS)); writes.incrementAndGet(); length }
        val inFlight = f.accepted(token, jpeg)
        check(sending.tryAcquire(20, TimeUnit.SECONDS))
        val unrendered = f.accepted(token, jpeg)
        check(f.queue.enqueue("direct", token, 3, ByteArrayInputStream(byteArrayOf(1, 2, 3))).status == LanQueueAuthority.Upload.ACCEPTED)
        val before = writes.get()
        f.server.closeSession()
        check(states().endsWith("STARTED,VOID")) { states() }
        check(f.server.unqueued().contains(unrendered to "VOID"))
        release.release()
        until("finished") { states().endsWith("COMPLETED,VOID") }
        Thread.sleep(300)
        check(writes.get() == before + 1 && f.jobs() == 10 && f.temporaries().isEmpty()) { "${writes.get()} $before ${f.jobs()} $inFlight" }

        // Closed while rendering: never queued, never sent.
        f.host.answer = { length -> writes.incrementAndGet(); length }
        check(f.server.openSession() != null)
        val rendering = Semaphore(0); val finish = Semaphore(0)
        f.renderer.behaviour = { image, prn -> rendering.release(); check(finish.tryAcquire(20, TimeUnit.SECONDS)); prn.writeBytes(image.readBytes()) }
        val dropped = f.accepted(token, jpeg)
        check(rendering.tryAcquire(20, TimeUnit.SECONDS))
        f.server.closeSession()
        finish.release()
        until("temporaries removed") { f.temporaries().isEmpty() }
        Thread.sleep(200)
        check(f.jobs() == 10 && writes.get() == before + 1 && f.server.unqueued().contains(dropped to "VOID"))
        check(f.events.any { it == "VOID upload=$dropped before reaching the queue" })
        // A new session works again.
        check(f.server.openSession() != null)
        f.renderer.behaviour = null
        f.await(token, f.accepted(token, jpeg), "COMPLETED")
        check(overlaps.get() == 0)
        check(f.events.none { it.contains(token) })
    }
    case("H13 closing the session in the middle of a render aborts it at once: no file, no job", autoSend = true) { f ->
        val token = f.token()
        val started = Semaphore(0); val stopped = Semaphore(0)
        val steps = java.util.concurrent.atomic.AtomicInteger()
        // A long render that writes as it goes, as the native one does, and asks its flag between rows.
        f.renderer.behaviour = { _, prn ->
            prn.outputStream().use { out ->
                val end = System.nanoTime() + 30_000_000_000
                while (System.nanoTime() < end) {
                    if (f.renderer.cancel!!.cancelled) { stopped.release(); throw RenderException("cancelado") }
                    out.write(ByteArray(100)); Thread.sleep(5)
                    if (steps.incrementAndGet() == 20) started.release()
                }
            }
        }
        val upload = f.accepted(token, jpeg)
        check(started.tryAcquire(20, TimeUnit.SECONDS))
        check(!f.renderer.cancel!!.cancelled && f.temporaries().any { it.endsWith(".prn") })
        val before = System.nanoTime()
        f.server.closeSession()
        check(stopped.tryAcquire(3, TimeUnit.SECONDS)) { "the render went on" }
        until("files removed") { f.temporaries().isEmpty() }
        check(System.nanoTime() - before < 3_000_000_000)
        until("logged") { f.events.any { it == "RENDER_CANCELLED upload=$upload" } }
        check(f.jobs() == 0 && f.host.sent.size() == 0 && f.server.unqueued() == listOf(upload to "VOID"))
        check(f.events.none { it.startsWith("FAILED") || it.startsWith("QUEUED") || it.startsWith("RUN") })
        // The next render gets a flag of its own, and replacing a session cancels too.
        f.renderer.behaviour = null
        check(f.server.openSession() != null)
        f.await(token, f.accepted(token, jpeg), "COMPLETED")
        check(!f.renderer.cancel!!.cancelled)
        f.renderer.gate = Semaphore(0)
        f.accepted(token, jpeg)
        until("rendering") { f.renderer.cancel?.cancelled == false && f.events.count { it.startsWith("RENDER upload=") } == 3 }
        check(f.server.openSession() != null)
        check(f.renderer.cancel!!.cancelled)
        f.renderer.gate!!.release()
        f.renderer.gate = null
        f.await(token, f.accepted(token, jpeg), "COMPLETED")
        check(f.jobs() == 2 && f.temporaries().isEmpty())
    }
    case("H14 EXIF orientation is only asked of a file that starts as a JPEG") { _ ->
        val asked = java.util.concurrent.atomic.AtomicInteger()
        fun orientation(start: ByteArray, tag: Int) = ImageFormat.orientation(start) { asked.incrementAndGet(); tag }
        for (other in listOf(png.copyOf(8), ByteArray(0), byteArrayOf(0xff.toByte(), 0xd8.toByte()), "GIF89a..".toByteArray()))
            check(orientation(other, 6) == 1)
        check(asked.get() == 0)
        val start = jpeg.copyOf(8)
        check((1..8).all { orientation(start, it) == it } && asked.get() == 8)
        check(orientation(start, 0) == 1 && orientation(start, 9) == 1)
        check(ImageFormat.orientation(start) { throw IOException("no tag") } == 1)
        check(ImageFormat.isJpeg(jpeg) && ImageFormat.isPng(png) && !ImageFormat.isPng(jpeg) && !ImageFormat.isJpeg(png))
        check(!ImageFormat.isJpeg(start, 2) && !ImageFormat.isPng(png, 7))
    }
    case("H15 one job per session: a second upload is refused unread, in words; a new session accepts one",
        autoSend = true, jobsPerSession = 1) { f ->
        val token = f.token()
        val words = "Esta sesión ya tiene un trabajo; detén la sesión e inicia otra"
        val ready = "{\"ok\":true,\"motivo\":\"Listo para enviar (máximo 20 MiB por imagen)\"}"
        // The queue refuses a new session while the worker is still letting go of a job already shown as COMPLETED.
        fun Fixture.reopen() = until("new session") { server.openSession() != null }
        fun precheck() = f.request(f.get("/precheck?bytes=1000", token)).body
        fun refused() {
            val started = System.nanoTime()
            val r = f.request(f.post("/upload", token, 10_000_000)) // only the headers are sent
            check(r.status == 409 && r.body == words) { "${r.status} ${r.body}" }
            check(System.nanoTime() - started < 3_000_000_000)
            check(precheck() == "{\"ok\":false,\"motivo\":\"$words\"}") { precheck() }
        }
        check(precheck() == ready)
        // What never gets a 202 takes no place.
        check(f.upload(token, "GIF89a..........".toByteArray()).status == 415 && precheck() == ready)
        // While the first is still arriving a second one is refused, and after the 202, while it renders and once printed.
        f.renderer.gate = Semaphore(0)
        val first = f.connect().use { s ->
            s.getOutputStream().write(f.post("/upload", token, jpeg.size.toLong()).toByteArray() + jpeg.copyOf(100))
            until("body arriving") { f.temporaries().isNotEmpty() }
            refused()
            s.getOutputStream().write(jpeg.copyOfRange(100, jpeg.size))
            read(s)
        }
        check(first.status == 202)
        refused()
        f.renderer.gate!!.release()
        until("sent") { f.sql("SELECT group_concat(state) FROM jobs") == "COMPLETED" }
        refused()
        check(f.jobs() == 1 && f.temporaries().isEmpty())
        f.renderer.gate = null
        // A new session accepts one again; a failed render gives its place back.
        f.reopen()
        check(precheck() == ready)
        f.renderer.behaviour = { _, _ -> throw RenderException("imagen dañada") }
        f.await(token, f.accepted(token, jpeg), "FAILED")
        check(precheck() == ready)
        f.renderer.behaviour = null
        f.await(token, f.accepted(token, jpeg), "COMPLETED")
        refused()
        // So does a cancelled one, and a render left over from a closed session frees nothing of the next.
        f.reopen()
        f.renderer.gate = Semaphore(0)
        f.accepted(token, jpeg)
        until("rendering") { f.events.count { it.startsWith("RENDER upload=") } == 4 }
        f.server.closeSession()
        f.reopen()
        val next = f.accepted(token, jpeg)
        f.renderer.gate!!.release()
        until("old render over") { f.events.count { it.startsWith("RENDER upload=") } == 5 }
        refused()
        f.renderer.gate!!.release()
        f.await(token, next, "COMPLETED")
        check(f.jobs() == 3)
    }
}

fun main() {
    serverCases()
    println("LanServer: $cases cases PASS")
}
