// SPDX-License-Identifier: GPL-3.0-or-later
package org.motoprint.e5c

import java.io.IOException
import java.io.InputStream
import java.net.Socket
import java.net.SocketTimeoutException

/** A refusal: answered with [status] and the connection closed. */
internal class HttpError(val status: Int, val reason: String, val allow: String? = null) : IOException(reason)

internal class RequestHead(val method: String, val path: String, val query: String?, private val headers: Map<String, List<String>>) {
    /** Null when absent; a repeated header is refused. */
    fun header(name: String): String? {
        val values = headers[name] ?: return null
        if (values.size != 1) throw HttpError(400, "repeated header")
        return values[0]
    }
}

internal object Http {
    const val MAX_HEAD = 8192
    private val TOKEN = Regex("[!#$%&'*+.^_`|~0-9A-Za-z-]+")

    /**
     * Reads the request line and headers byte by byte, so that not one byte of the body is taken from the socket.
     * The whole head has [timeoutMs]. Null when the peer closes before sending anything.
     */
    fun readHead(socket: Socket, input: InputStream, timeoutMs: Int): RequestHead? {
        val deadline = System.nanoTime() + timeoutMs * 1_000_000L
        val bytes = ByteArray(MAX_HEAD)
        var size = 0
        while (true) {
            val remaining = (deadline - System.nanoTime()) / 1_000_000
            if (remaining <= 0) throw HttpError(408, "header timeout")
            socket.soTimeout = remaining.toInt().coerceAtLeast(1)
            val b = try { input.read() } catch (e: SocketTimeoutException) { throw HttpError(408, "header timeout") }
            if (b == -1) { if (size == 0) return null else throw HttpError(400, "incomplete request") }
            if (size == MAX_HEAD) throw HttpError(431, "request head too large")
            bytes[size++] = b.toByte()
            if (size >= 4 && bytes[size - 4] == CR && bytes[size - 3] == LF && bytes[size - 2] == CR && bytes[size - 1] == LF) break
        }
        return parse(String(bytes, 0, size - 4, Charsets.ISO_8859_1))
    }

    private const val CR = '\r'.code.toByte()
    private const val LF = '\n'.code.toByte()

    fun parse(head: String): RequestHead {
        val lines = head.split("\r\n")
        if (lines.any { line -> line.any { (it < ' ' && it != '\t') || it == '\u007f' } }) throw HttpError(400, "control character")
        val request = lines[0].split(' ')
        if (request.size != 3 || !request[0].matches(TOKEN) || !request[1].startsWith("/") || request[1].any { it <= ' ' || it > '~' })
            throw HttpError(400, "malformed request line")
        if (request[2] != "HTTP/1.1" && request[2] != "HTTP/1.0") throw HttpError(505, "unsupported version")
        val headers = HashMap<String, MutableList<String>>()
        for (line in lines.drop(1)) {
            val colon = line.indexOf(':')
            if (colon < 1 || !line.substring(0, colon).matches(TOKEN)) throw HttpError(400, "malformed header")
            headers.getOrPut(line.substring(0, colon).lowercase()) { mutableListOf() }.add(line.substring(colon + 1).trim(' ', '\t'))
        }
        val target = request[1]
        val question = target.indexOf('?')
        return RequestHead(request[0], if (question < 0) target else target.substring(0, question),
            if (question < 0) null else target.substring(question + 1), headers)
    }
}
