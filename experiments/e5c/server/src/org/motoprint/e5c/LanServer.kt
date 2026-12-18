// SPDX-License-Identifier: GPL-3.0-or-later
package org.motoprint.e5c

import org.motoprint.e5b.LanQueueAuthority
import org.motoprint.e5b.LanQueueAuthority.RunStatus
import org.motoprint.e5b.LanQueueAuthority.Upload
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.io.InputStream
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.SocketTimeoutException
import java.util.UUID
import java.util.concurrent.Executors
import java.util.concurrent.Semaphore
import kotlin.concurrent.thread

/**
 * Minimal HTTP/1.1 server for paired browsers: one page, pairing by code, image upload and job status. No TLS.
 * It listens, on every interface, only between [openSession] and [closeSession]. One background thread renders,
 * hands the PRN to the queue and sends the queue, so rendering and sending never overlap. It is woken by each
 * upload and each [acknowledge]. Pending renders and the status of jobs live in memory and are lost with the process.
 */
class LanServer(
    private val queue: LanQueueAuthority,
    private val renderer: Renderer,
    private val workDir: File,
    private val port: Int = PORT,
    private val timeouts: Timeouts = Timeouts(),
    private val pairing: PairingCode = PairingCode(),
    /** False only in tests that drive [LanQueueAuthority.runNext] themselves. */
    private val autoSend: Boolean = true,
    /** Uploads a session accepts; a render that fails or is cancelled gives its place back. */
    private val jobsPerSession: Int = Int.MAX_VALUE,
    /** Progress for a local record; never carries tokens or codes. Called from several threads. */
    private val onEvent: (String) -> Unit = {},
) : AutoCloseable {
    companion object {
        const val PORT = 8620
        const val MAX_IMAGE_BYTES = 20 * 1024 * 1024
        const val MAX_CONNECTIONS = 2
        private const val MAX_HISTORY = 100
        private const val COOKIE = "mp_token"
        private val TOKEN = Regex("[a-f0-9]{64}")
        private val JOB_QUERY = Regex("job=([a-f0-9-]{36})")
        private val BYTES_QUERY = Regex("bytes=([0-9]{1,12})")
        private const val SESSION_TAKEN = "Esta sesión ya tiene un trabajo; detén la sesión e inicia otra"
        private const val NOT_PAIRED = "Este navegador no está emparejado: pulsa «Emparejar» en el teléfono y escribe el código"
    }
    data class Timeouts(val headerMs: Int = 10_000, val bodyIdleMs: Int = 30_000, val lingerMs: Long = 250)

    private class Job(val clientId: String) {
        @Volatile var state = "RENDERING"
        @Volatile var reason: String? = null
        @Volatile var queueJob: String? = null
    }
    private class Response(val status: Int, val body: ByteArray, val type: String = "text/plain; charset=utf-8",
                           val extra: List<String> = emptyList(), val unread: Boolean = false)

    private val lock = Any()          // session, listener, jobs and reservations
    private val handOver = Any()      // a finished render enters the queue, or a session changes: never both
    private val jobs = LinkedHashMap<String, Job>()
    private var listener: ServerSocket? = null
    private var accepting: Thread? = null
    private var sessionId: String? = null
    private var generation = 0
    private var reserved = 0          // uploads admitted and not yet in the queue
    private var taken = 0             // of jobsPerSession: admitted by this session and not given back
    private var rendering: RenderCancel? = null // of the render in progress
    private val connections = HashSet<Socket>()
    private val slots = Semaphore(MAX_CONNECTIONS)
    private val renders = Executors.newSingleThreadExecutor { r -> Thread(r, "render").apply { isDaemon = true } }

    init {
        require(jobsPerSession > 0) { "a session accepts at least one job" }
        check(workDir.isDirectory || workDir.mkdirs()) { "work directory unavailable" }
        workDir.listFiles()?.forEach { if (it.name.startsWith("upload-")) it.delete() } // left by a dead process
    }

    /** The port listened on, 0 when closed. */
    val boundPort: Int get() = synchronized(lock) { listener?.localPort ?: 0 }

    /**
     * A person's action: opens a queue session and listens. Null when the queue refuses, which leaves things as they
     * were, or when the port cannot be bound.
     */
    fun openSession(): LanQueueAuthority.Session? {
        synchronized(handOver) {
            val session = queue.openSession() ?: return null
            stopListening()
            val server = ServerSocket()
            try { server.reuseAddress = true; server.bind(InetSocketAddress(port), 4) }
            catch (e: IOException) { server.close(); queue.closeSession(); return null }
            synchronized(lock) {
                listener = server; sessionId = session.sessionId
                accepting = thread(isDaemon = true, name = "accept") { accept(server) }
            }
            note("SESSION_OPEN session=${session.sessionId} device=${session.deviceKey} port=${server.localPort}")
            wake()
            return session
        }
    }

    /**
     * A person's action: stops listening, voids the uploads that have not reached the queue, cancels the render in
     * progress and closes the queue session. A job being sent finishes; nothing is sent after it. It does not wait
     * for that job or for the render to stop.
     */
    fun closeSession() {
        synchronized(handOver) {
            val wasOpen = stopListening()
            val voided = queue.closeSession()
            if (wasOpen) note("SESSION_CLOSED voided_queued=$voided")
        }
    }

    private fun stopListening(): Boolean {
        val renders = mutableListOf<String>()
        var wasOpen = false
        val acceptor = synchronized(lock) {
            wasOpen = listener != null
            listener?.close(); listener = null; sessionId = null; generation++
            taken = 0
            rendering?.cancel()
            jobs.forEach { (id, job) -> if (job.state == "RENDERING") { job.state = "VOID"; renders.add(id) } }
            accepting.also { accepting = null }
        }
        // close() returns while the port is still held: it is free once the accepting thread has left accept().
        acceptor?.join(5_000)
        synchronized(lock) { connections.forEach { try { it.close() } catch (_: IOException) {} } }
        pairing.cancel()
        renders.forEach { note("VOID upload=$it before reaching the queue") }
        return wasOpen
    }

    /** A person's action on the phone: the code to type in the browser. Null when no session is open. */
    fun startPairing(): String? = synchronized(lock) { if (listener == null) null else pairing.start() }

    /** False once the code was used, voided or expired. */
    val pairingActive: Boolean get() = pairing.active

    /** A person reviewed an uncertain job: the queue may continue. */
    fun acknowledge(jobId: String): Boolean {
        val done = queue.acknowledge(jobId)
        if (done) { note("ACKNOWLEDGED job=$jobId"); wake() }
        return done
    }

    /** What never reached the queue: uploads being rendered, failed or voided, newest last. */
    fun unqueued(): List<Pair<String, String>> = synchronized(lock) {
        jobs.filter { it.value.queueJob == null }.map { (id, job) -> id to (job.state + (job.reason?.let { ": $it" } ?: "")) }
    }

    private fun note(text: String) { try { onEvent(text) } catch (_: Exception) {} }

    override fun close() { closeSession(); renders.shutdown() }

    /* ---- worker ---- */

    private fun wake() {
        val current = synchronized(lock) { if (listener == null) return; generation }
        renders.execute { drain(current) }
    }

    /** Sends the queue, oldest first, until it is empty or needs a person. Worker thread only. */
    private fun drain(current: Int) {
        while (autoSend && synchronized(lock) { current == generation && listener != null }) {
            val run = queue.runNext()
            if (run.status == RunStatus.IDLE) return
            val error = run.jobId?.let { id -> try { queue.result(id)?.error } catch (e: Exception) { null } }
            note("RUN job=${run.jobId} status=${run.status} opens=${run.opens} writes=${run.writes} accepted=${run.accepted}" +
                (error?.let { " error=$it" } ?: ""))
            if (run.status != RunStatus.COMPLETED && run.status != RunStatus.REJECTED) return
        }
    }

    /* ---- connections ---- */

    private fun accept(server: ServerSocket) {
        while (!server.isClosed) {
            val socket = try { server.accept() } catch (e: IOException) { if (!server.isClosed) Thread.sleep(50); continue }
            if (!slots.tryAcquire()) { finish(socket, Response(503, "busy".toByteArray(), unread = true)); continue }
            synchronized(lock) { connections.add(socket) }
            thread(isDaemon = true, name = "http") { serve(socket) }
        }
    }

    private fun serve(socket: Socket) {
        var response: Response? = null
        try {
            response = try {
                val head = Http.readHead(socket, socket.getInputStream(), timeouts.headerMs)
                if (head == null) null else route(socket, head)
            } catch (e: HttpError) {
                Response(e.status, e.reason.toByteArray(), extra = listOfNotNull(e.allow?.let { "Allow: $it" }), unread = true)
            } catch (e: IOException) { null }
              catch (e: Exception) { Response(503, "unavailable".toByteArray(), unread = true) }
        } finally {
            // Freed before answering: a client that has its answer can connect again at once.
            slots.release()
            if (response != null) finish(socket, response) else try { socket.close() } catch (_: IOException) {}
            synchronized(lock) { connections.remove(socket) }
        }
    }

    private fun finish(socket: Socket, r: Response) {
        try {
            val head = StringBuilder("HTTP/1.1 ${r.status} ${phrase(r.status)}\r\nContent-Type: ${r.type}\r\n" +
                "Content-Length: ${r.body.size}\r\nConnection: close\r\nCache-Control: no-store\r\nX-Content-Type-Options: nosniff\r\n")
            r.extra.forEach { head.append(it).append("\r\n") }
            head.append("\r\n")
            socket.getOutputStream().apply { write(head.toString().toByteArray(Charsets.US_ASCII)); write(r.body); flush() }
            socket.shutdownOutput()
            // The body was not read: closing at once would reset the connection before the peer has the answer.
            if (r.unread && timeouts.lingerMs > 0) Thread.sleep(timeouts.lingerMs)
        } catch (_: IOException) {
        } finally { try { socket.close() } catch (_: IOException) {} }
    }

    private fun phrase(status: Int) = when (status) {
        200 -> "OK"; 202 -> "Accepted"; 400 -> "Bad Request"; 401 -> "Unauthorized"; 403 -> "Forbidden"; 404 -> "Not Found"
        405 -> "Method Not Allowed"; 408 -> "Request Timeout"; 409 -> "Conflict"; 411 -> "Length Required"
        413 -> "Content Too Large"; 415 -> "Unsupported Media Type"; 429 -> "Too Many Requests"; 431 -> "Request Header Fields Too Large"
        503 -> "Service Unavailable"; 505 -> "HTTP Version Not Supported"; else -> "Error"
    }

    /* ---- routes ---- */

    private fun route(socket: Socket, head: RequestHead): Response {
        val method = when (head.path) {
            "/", "/status", "/precheck" -> "GET"
            "/pair", "/upload" -> "POST"
            else -> throw HttpError(404, "not found")
        }
        if (head.method != method) throw HttpError(405, "method not allowed", method)
        if (head.header("transfer-encoding") != null) throw HttpError(400, "transfer-encoding refused")
        val length = head.header("content-length")?.let {
            if (!it.matches(Regex("[0-9]{1,12}"))) throw HttpError(400, "invalid content-length")
            it.toLong()
        }
        // Only the IPv4 address the phone shows is accepted, which leaves no room for a rebinding DNS name.
        val expected = "${socket.localAddress.hostAddress}:${socket.localPort}"
        val host = head.header("host") ?: throw HttpError(400, "host required")
        if (host != expected) throw HttpError(403, "use the address shown on the phone")
        // The address of the client, for the failure count: not the Origin header.
        val peer: String = socket.inetAddress?.hostAddress ?: throw HttpError(400, "unknown peer")
        val declaredOrigin: String? = head.header("origin")
        val ownOrigin = "http://$host"
        val ownHeader = head.header("x-motoprint") == "1"
        if (method == "GET") {
            if (length != null && length != 0L) throw HttpError(400, "unexpected body")
            if (head.path == "/") return Response(200, Page.HTML.toByteArray(Charsets.UTF_8), "text/html; charset=utf-8",
                listOf("Content-Security-Policy: ${Page.POLICY}", "Referrer-Policy: no-referrer"))
            // Browsers usually omit Origin on a same-origin GET: it is optional here, but never a foreign one.
            if (!ownHeader || (declaredOrigin != null && declaredOrigin != ownOrigin)) throw HttpError(403, "cross-origin request refused")
            return if (head.path == "/status") status(peer, head) else precheck(peer, head)
        }
        if (!ownHeader || declaredOrigin != ownOrigin) throw HttpError(403, "cross-origin request refused")
        return if (head.path == "/pair") pair(socket, peer, length) else upload(socket, peer, head, length)
    }

    private fun token(head: RequestHead): String? = head.header("cookie")?.split(';')?.map { it.trim() }
        ?.firstOrNull { it.startsWith("$COOKIE=") }?.substring(COOKIE.length + 1)

    /** The queue's precheck for this cookie; a cookie that is not a client's counts towards the origin's block. */
    private fun admission(peer: String, token: String?): LanQueueAuthority.Precheck {
        if (token == null) throw HttpError(401, "not paired")
        val check = queue.precheck(peer, if (token.matches(TOKEN)) token else null)
        when (check.status) {
            Upload.UNAUTHENTICATED -> { queue.authenticationFailed(peer); throw HttpError(401, "not paired") }
            Upload.ORIGIN_BLOCKED -> throw HttpError(429, "too many failures")
            Upload.UNAVAILABLE -> throw HttpError(503, "unavailable")
            else -> return check
        }
    }

    /** Why an upload of [bytes] would be refused now, for the person at the browser. It reserves nothing. */
    private fun precheck(peer: String, head: RequestHead): Response {
        val bytes = head.query?.let { BYTES_QUERY.matchEntire(it)?.groupValues?.get(1)?.toLong() ?: throw HttpError(400, "invalid query") }
        fun answer(ok: Boolean, reason: String): Response {
            if (!ok) note("PRECHECK_REFUSED address=$peer reason=$reason")
            return Response(200, "{\"ok\":$ok,\"motivo\":\"$reason\"}".toByteArray(Charsets.UTF_8), "application/json; charset=utf-8")
        }
        val token = token(head) ?: return answer(false, NOT_PAIRED)
        val check = queue.precheck(peer, if (token.matches(TOKEN)) token else null)
        val current: String?
        val pending: Int
        val full: Boolean
        synchronized(lock) { current = sessionId; pending = reserved; full = taken >= jobsPerSession }
        return when {
            check.status == Upload.UNAUTHENTICATED && check.revoked ->
                answer(false, "Este navegador fue revocado: vuelve a emparejarlo desde el teléfono")
            check.status == Upload.UNAUTHENTICATED -> { queue.authenticationFailed(peer); answer(false, NOT_PAIRED) }
            check.status == Upload.ORIGIN_BLOCKED ->
                answer(false, "Demasiados intentos fallidos desde este equipo: hace falta detener e iniciar la sesión en el teléfono")
            check.status == Upload.UNAVAILABLE -> answer(false, "La cola no está disponible: revisa el teléfono")
            check.status == Upload.NO_SESSION || check.sessionId != current -> answer(false, "No hay una sesión abierta en el teléfono")
            check.status == Upload.QUEUE_STOPPED ->
                answer(false, "La cola está detenida: falta revisar en el teléfono el trabajo ${check.stoppedJob?.take(8)}")
            full -> answer(false, SESSION_TAKEN)
            check.status == Upload.QUEUE_FULL || check.freeSlots - pending <= 0 ->
                answer(false, "La cola está llena (máximo ${LanQueueAuthority.MAX_QUEUE} trabajos): espera a que avance")
            bytes != null && bytes > MAX_IMAGE_BYTES ->
                answer(false, "La imagen es demasiado grande: el máximo es ${MAX_IMAGE_BYTES / (1024 * 1024)} MiB")
            else -> answer(true, "Listo para enviar (máximo ${MAX_IMAGE_BYTES / (1024 * 1024)} MiB por imagen)")
        }
    }

    private fun readBody(socket: Socket, input: InputStream, buffer: ByteArray, wanted: Int): Int {
        socket.soTimeout = timeouts.bodyIdleMs
        val n = try { input.read(buffer, 0, wanted) } catch (e: SocketTimeoutException) { throw HttpError(408, "body timeout") }
        if (n <= 0) throw HttpError(400, "incomplete body")
        return n
    }

    private fun pair(socket: Socket, peer: String, length: Long?): Response {
        if (length == null) throw HttpError(411, "content-length required")
        if (length !in 1..16) throw HttpError(400, "invalid code")
        val body = ByteArray(length.toInt())
        var read = 0
        val buffer = ByteArray(body.size)
        while (read < body.size) {
            val n = readBody(socket, socket.getInputStream(), buffer, body.size - read)
            System.arraycopy(buffer, 0, body, read, n); read += n
        }
        if (!pairing.attempt(String(body, Charsets.US_ASCII))) throw HttpError(403, "invalid code")
        val client = queue.pair("navegador $peer")
        note("PAIRED client=${client.clientId} address=$peer")
        return Response(200, "paired".toByteArray(),
            extra = listOf("Set-Cookie: $COOKIE=${client.token}; HttpOnly; SameSite=Strict; Path=/; Max-Age=31536000"))
    }

    /** Everything that can be refused is refused before one byte of the body is read. */
    private fun upload(socket: Socket, peer: String, head: RequestHead, length: Long?): Response {
        val token = token(head)
        val check = admission(peer, token)
        val current: Int
        synchronized(lock) {
            when {
                check.status == Upload.NO_SESSION || check.sessionId != sessionId -> throw HttpError(409, "no open session")
                check.status == Upload.QUEUE_STOPPED -> throw HttpError(409, "queue stopped")
                taken >= jobsPerSession -> throw HttpError(409, SESSION_TAKEN)
                check.status == Upload.QUEUE_FULL || check.freeSlots - reserved <= 0 -> throw HttpError(429, "queue full")
            }
            if (length == null) throw HttpError(411, "content-length required")
            if (length > MAX_IMAGE_BYTES) throw HttpError(413, "image too large")
            if (length < 1) throw HttpError(400, "empty body")
            // Taken before the body is read: two uploads at once cannot both be accepted.
            reserved++
            taken++
            current = generation
        }
        val id = UUID.randomUUID().toString()
        val image = File(workDir, "upload-$id.img")
        var queued = false
        try {
            if (head.header("expect")?.lowercase() == "100-continue")
                socket.getOutputStream().apply { write("HTTP/1.1 100 Continue\r\n\r\n".toByteArray()); flush() }
            val start = ByteArray(8)
            var received = 0L
            FileOutputStream(image).use { out ->
                val input = socket.getInputStream()
                val buffer = ByteArray(65_536)
                while (received < length!!) {
                    val n = readBody(socket, input, buffer, minOf(buffer.size.toLong(), length - received).toInt())
                    if (received < start.size) System.arraycopy(buffer, 0, start, received.toInt(), minOf(n, start.size - received.toInt()))
                    out.write(buffer, 0, n); received += n
                }
            }
            if (!ImageFormat.isJpeg(start, received) && !ImageFormat.isPng(start, received)) throw HttpError(415, "not a JPEG or PNG")
            synchronized(lock) {
                if (current != generation) throw HttpError(409, "session closed")
                remember(id, Job(check.clientId!!))
                note("UPLOAD upload=$id client=${check.clientId} bytes=$received")
                renders.execute { render(id, image, peer, token!!, current); drain(current) }
                queued = true
            }
        } finally {
            if (!queued) { image.delete(); synchronized(lock) { reserved--; giveBack(current) } }
        }
        return Response(202, "{\"job\":\"$id\"}".toByteArray(), "application/json")
    }

    /** An upload of session [of] came to nothing; a later session's count is not its business. Holds [lock]. */
    private fun giveBack(of: Int) { if (of == generation) taken-- }

    private fun remember(id: String, job: Job) {
        val oldest = jobs.entries.iterator()
        while (jobs.size >= MAX_HISTORY && oldest.hasNext()) if (oldest.next().value.state != "RENDERING") oldest.remove()
        jobs[id] = job
    }

    private fun status(peer: String, head: RequestHead): Response {
        val check = admission(peer, token(head))
        val id = head.query?.let { JOB_QUERY.matchEntire(it) }?.groupValues?.get(1) ?: throw HttpError(400, "job required")
        // Another client's job is indistinguishable from an unknown one.
        val job = synchronized(lock) { jobs[id] }?.takeIf { it.clientId == check.clientId } ?: throw HttpError(404, "unknown job")
        val state = job.queueJob?.let { queue.result(it)?.state } ?: job.state
        val reason = job.reason?.let { ",\"reason\":\"$it\"" } ?: ""
        return Response(200, "{\"job\":\"$id\",\"state\":\"$state\"$reason}".toByteArray(), "application/json")
    }

    /* ---- render ---- */

    private fun render(id: String, image: File, peer: String, token: String, current: Int) {
        val prn = File(workDir, "upload-$id.prn")
        val job = synchronized(lock) { jobs[id] }
        var queueJob: String? = null
        var failure: String? = null
        val cancel = RenderCancel()
        try {
            synchronized(lock) {
                if (current != generation) return
                rendering = cancel
            }
            note("RENDER upload=$id")
            renderer.render(image, prn, LanQueueAuthority.MAX_JOB_BYTES, cancel)
            val length = prn.length()
            if (length !in 1..LanQueueAuthority.MAX_JOB_BYTES.toLong()) failure = "el PRN está vacío o es demasiado grande"
            else synchronized(handOver) {
                if (synchronized(lock) { current != generation }) return
                val result = FileInputStream(prn).use { queue.enqueue(peer, token, length, it) }
                if (result.status == Upload.ACCEPTED) queueJob = result.jobId else failure = "la cola lo rechazó (${result.status})"
            }
        } catch (e: RenderException) { failure = e.message ?: "imagen no admitida"
        } catch (e: Exception) { failure = "error al preparar la imagen"
        } catch (e: OutOfMemoryError) { failure = "memoria insuficiente"
        } finally {
            // Files and reservation go before the outcome is visible.
            image.delete(); prn.delete()
            synchronized(lock) {
                rendering = null
                reserved--
                if (queueJob == null) giveBack(current)
                if (job != null && queueJob != null) { job.queueJob = queueJob; job.state = "QUEUED" }
                else if (job != null && job.state == "RENDERING" && failure != null) {
                    job.reason = failure.filter { it >= ' ' && it != '"' && it != '\\' }.take(200)
                    job.state = "FAILED"
                }
            }
            if (queueJob != null) note("QUEUED upload=$id job=$queueJob")
            else if (cancel.cancelled) note("RENDER_CANCELLED upload=$id")
            else if (failure != null) note("FAILED upload=$id reason=$failure")
        }
    }
}
