// SPDX-License-Identifier: GPL-3.0-or-later
package org.motoprint.e2c1

import java.io.File
import java.io.InputStream
import java.security.MessageDigest
import java.util.concurrent.atomic.AtomicBoolean

data class JobMetadata(val length: Long, val sha256: String)
interface PrintJobSource { val metadata: JobMetadata; fun open(): InputStream }
data class Endpoint(val address: Int, val type: Int, val maxPacket: Int)
data class InterfaceDescriptor(val id: Int, val alternate: Int, val cls: Int, val sub: Int, val protocol: Int, val endpoints: List<Endpoint>)
data class DeviceDescriptor(val vendor: Int, val product: Int, val cls: Int, val interfaces: List<InterfaceDescriptor>)
object UsbDeviceSelector {
    fun matches(d: DeviceDescriptor): Boolean = d.vendor == 0x04b8 && d.product == 0x005e && (d.cls == 0 || d.cls == 7) && d.interfaces.count { i ->
        i.id == 0 && i.alternate == 0 && i.cls == 7 && i.sub == 1 && i.protocol == 2 && i.endpoints.count { it.address == 0x04 && it.type == 2 && it.maxPacket == 64 } == 1
    } == 1
}
enum class ErrorCode { BUSY, CANCELLED, INVALID_JOB, SOURCE, DEVICE, PERMISSION, OPEN, CLAIM, DISCONNECTED, TIMEOUT, WRITE, CLEANUP }
data class TransferResult(val success: Boolean, val error: ErrorCode?, val detail: String, val bytes: Long, val calls: Int, val elapsedMs: Long, val physicalOutcomeUncertain: Boolean, val bytesRead: Long = 0)
class TransportException(val code: ErrorCode, message: String): Exception(message)
interface UsbTransport {
    val physical: Boolean
    fun open()
    fun write(buffer: ByteArray, offset: Int, length: Int, timeoutMs: Int): Int
    fun connected(): Boolean
    fun close()
}
class Cancellation { private val flag = AtomicBoolean(false); fun cancel() { flag.set(true) }; fun cancelled() = flag.get() }
// The file is never reopened after validation. Each write gets its own disposable copy.
class TransferController(@Suppress("UNUSED_PARAMETER") tempDir: File, private val maxJobBytes: Int = MAX_JOB_BYTES) {
    companion object {
        private val active = AtomicBoolean(false)
        const val MAX_JOB_BYTES = 1_674_316
        const val MAX_WRITE_BYTES = 16_384
    }
    fun run(source: PrintJobSource, transport: UsbTransport, timeoutMs: Int, cancel: Cancellation = Cancellation(), progress: (Long, Long) -> Unit = { _, _ -> }): TransferResult {
        val started = System.nanoTime()
        if (!active.compareAndSet(false, true)) return TransferResult(false, ErrorCode.BUSY, "Trabajo en curso", 0, 0, 0, false)
        var bytes = 0L; var bytesRead = 0L; var calls = 0; var code: ErrorCode? = null; var detail = "OK"; var attemptedOpen = false
        fun checkCancelled() { if (cancel.cancelled()) throw TransportException(ErrorCode.CANCELLED, "Cancelado") }
        try {
            require(timeoutMs > 0) { "timeout debe ser positivo" }
            val metadata = source.metadata
            if (metadata.length < 0 || metadata.length > maxJobBytes || !metadata.sha256.matches(Regex("[0-9a-fA-F]{64}"))) throw TransportException(ErrorCode.INVALID_JOB, "Metadatos inválidos o límite excedido")
            // The untrusted source only ever sees staging, never the private snapshot.
            val snapshot = ByteArray(metadata.length.toInt())
            val staging = ByteArray(MAX_WRITE_BYTES)
            var size = 0
            source.open().use { input ->
                while (true) {
                    checkCancelled()
                    val n = input.read(staging, 0, minOf(staging.size, snapshot.size - size + 1))
                    if (n == -1) break
                    if (n == 0) throw TransportException(ErrorCode.SOURCE, "Lectura sin progreso")
                    if (n > snapshot.size - size) throw TransportException(ErrorCode.INVALID_JOB, "Longitud excedida")
                    System.arraycopy(staging, 0, snapshot, size, n)
                    size += n
                }
            }
            if (size != snapshot.size) throw TransportException(ErrorCode.INVALID_JOB, "EOF prematuro: leídos=$size esperados=${metadata.length}")
            val hash = MessageDigest.getInstance("SHA-256").digest(snapshot).joinToString("") { "%02x".format(it.toInt() and 255) }
            if (!hash.equals(metadata.sha256, true)) throw TransportException(ErrorCode.INVALID_JOB, "SHA-256 incorrecto")
            checkCancelled(); attemptedOpen = true; transport.open()
            var position = 0
            while (position < snapshot.size) {
                checkCancelled()
                if (!transport.connected()) throw TransportException(ErrorCode.DISCONNECTED, "USB desconectado")
                val length = minOf(MAX_WRITE_BYTES, snapshot.size - position)
                // A new buffer per call prevents a backend retaining or changing snapshot bytes.
                val chunk = snapshot.copyOfRange(position, position + length)
                bytesRead = maxOf(bytesRead, (position + length).toLong())
                calls++
                val written = transport.write(chunk, 0, length, timeoutMs)
                if (chunk.indices.any { chunk[it] != snapshot[position + it] }) {
                    if (written in 1..length) bytes += written
                    throw TransportException(ErrorCode.WRITE, "El transporte modificó el buffer de escritura")
                }
                if (written == 0) throw TransportException(ErrorCode.TIMEOUT, "Transferencia sin progreso o timeout")
                if (written < 0) throw TransportException(if (!transport.connected()) ErrorCode.DISCONNECTED else ErrorCode.WRITE, "bulk OUT devolvió $written; causa indeterminada")
                if (written > length) throw TransportException(ErrorCode.WRITE, "Longitud devuelta inválida")
                position += written; bytes += written; progress(bytes, metadata.length)
            }
        } catch (e: TransportException) { code = e.code; detail = e.message ?: "Error" }
          catch (e: Exception) { code = ErrorCode.SOURCE; detail = "${e.javaClass.simpleName}: ${e.message}" }
        finally {
            if (attemptedOpen) try { transport.close() } catch (e: Exception) { val msg = "Limpieza falló: ${e.javaClass.simpleName}: ${e.message}"; detail += "; $msg"; if (code == null) code = ErrorCode.CLEANUP }
            active.set(false)
        }
        return TransferResult(code == null, code, detail, bytes, calls, (System.nanoTime() - started) / 1_000_000, transport.physical && code != null && (bytes > 0 || calls > 0), bytesRead)
    }
}
