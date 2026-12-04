// SPDX-License-Identifier: GPL-3.0-or-later
package org.motoprint.e4sim

import org.motoprint.persistence.*
import org.motoprint.e2c1.*
import org.motoprint.e2c2cr2.ProfiledFake
import java.io.File
import java.io.InputStream
import java.security.MessageDigest
import java.util.concurrent.atomic.AtomicBoolean

/** Owns one execution permit. The only transport constructed here is ProfiledFake. */
class SimulationCoordinator(
    private val repo: Repository,
    private val snapshot: ValidatedSnapshot,
    private val tempDir: File,
    private val profile: String,
    private val delay: (Long) -> Unit,
    private val observe: (String) -> Unit = {}
) {
    data class Outcome(val completed: Boolean, val stage: String, val detail: String,
                       val readBytes: Long, val offeredHighWater: Long, val acceptedBytes: Long, val calls: Int, val totalBytes: Long,
                       val openAttempts: Int, val opened: Int, val claimed: Int, val released: Int, val closed: Int,
                       val transportWrites: Int, val fakeWrites: Int, val elapsedMs: Long,
                       val heapBefore: Long, val heapAfter: Long, val heapMaxSampled: Long)
    private val consumed = AtomicBoolean(false)
    private fun event(s: String) { try { observe(s) } catch (_: Exception) { } }

    /** A confirmation is required; the permit is consumed before any durable transition. */
    fun run(job: String, confirmed: Boolean, beforeStage: (String) -> Unit = {}): Outcome {
        val runtime = Runtime.getRuntime(); fun heap() = runtime.totalMemory() - runtime.freeMemory()
        val started = System.nanoTime(); val heapBefore = heap(); var heapMax = heapBefore
        var stage = "confirmation"; var readBytes = 0L; var offeredHighWater = 0L; var accepted = 0L; var calls = 0
        var openAttempts = 0; var fake: ProfiledFake? = null; var checkpointFailure: Exception? = null
        fun result(ok: Boolean, detail: String): Outcome {
            heapMax = maxOf(heapMax, heap())
            return Outcome(ok, stage, detail, readBytes, offeredHighWater, accepted, calls, snapshot.length.toLong(),
                openAttempts, fake?.fake?.opened ?: 0, fake?.fake?.claimed ?: 0, fake?.fake?.released ?: 0, fake?.fake?.closed ?: 0,
                fake?.writes ?: 0, fake?.fake?.writes ?: 0, (System.nanoTime()-started)/1_000_000,
                heapBefore, heap(), heapMax)
        }
        if (!confirmed) return result(false, "CONFIRMACIÓN REQUERIDA")
        if (!consumed.compareAndSet(false, true)) return result(false, "PERMISO CONSUMIDO")
        try {
            require(profile in listOf("COMPLETO_LENTO", "PARCIAL_LENTO", "ERROR_EN_ESCRITURA"))
            stage = "reserve"; beforeStage(stage); repo.reserve(snapshot, job); event("stage=reserved durable=true")
            stage = "start"; beforeStage(stage); repo.markStarted(job); event("stage=started durable=true")
            val source = object: PrintJobSource {
                override val metadata = JobMetadata(snapshot.length.toLong(), snapshot.sha256)
                override fun open(): InputStream {
                    val stream = snapshot.open()
                    return object: InputStream() {
                        override fun read(): Int { val n = stream.read(); if (n >= 0) readBytes++; return n }
                        override fun read(b: ByteArray, off: Int, len: Int): Int {
                            val n = stream.read(b, off, len); if (n > 0) readBytes += n; return n
                        }
                        override fun close() = stream.close()
                    }
                }
            }
            val delegate = ProfiledFake(profile, delay, { openAttempts++; event("stage=fake_open_attempt") }, {}, {})
            fake = delegate
            val observed = object: UsbTransport {
                override val physical = false
                override fun connected() = delegate.connected()
                override fun open() { delegate.open() }
                override fun close() { delegate.close() }
                override fun write(buffer: ByteArray, offset: Int, length: Int, timeoutMs: Int): Int {
                    offeredHighWater = maxOf(offeredHighWater, accepted + length); calls++
                    var returned: Int? = null
                    try {
                        val n = delegate.write(buffer, offset, length, timeoutMs); returned = n
                        if (n in 1..length) accepted += n
                        return n
                    } finally {
                        // Counters describe attempted calls and known positive returns only.
                        heapMax = maxOf(heapMax, heap())
                        stage = "checkpoint"
                        try {
                            beforeStage(stage)
                            repo.checkpoint(job, readBytes, accepted, calls)
                            event("stage=checkpoint source_read=$readBytes offered_high_water=$offeredHighWater accepted=$accepted calls=$calls total=${snapshot.length} return=${returned ?: "exception"}")
                        } catch (e: Exception) { checkpointFailure = e; event("stage=checkpoint outcome=blocked exception=${e.javaClass.simpleName}"); throw e }
                    }
                }
            }
            stage = "transfer"
            val transfer = TransferController(tempDir).run(source, observed, 5000)
            if (checkpointFailure != null) { stage = "checkpoint"; return result(false, "PERSISTENCIA_CHECKPOINT:${checkpointFailure.javaClass.simpleName}") }
            val output = delegate.fake.output.toByteArray()
            val hash = MessageDigest.getInstance("SHA-256").digest(output).joinToString("") { "%02x".format(it.toInt() and 255) }
            val identical = output.size == snapshot.length && snapshot.open().use { input ->
                val buffer = ByteArray(CHUNK_BYTES); var pos = 0; var ok = true
                while (ok) { val n = input.read(buffer); if (n == -1) break; if (n <= 0 || pos + n > output.size) { ok = false; break }; for (i in 0 until n) if (buffer[i] != output[pos+i]) { ok = false; break }; pos += n }
                ok && pos == output.size
            }
            val valid = transfer.success && identical && hash == snapshot.sha256 &&
                delegate.fake.opened == 1 && delegate.fake.claimed == 1 && delegate.fake.released == 1 && delegate.fake.closed == 1 &&
                transfer.bytes == accepted && transfer.calls == calls && transfer.bytesRead == offeredHighWater && readBytes == snapshot.length.toLong()
            stage = "finish"; beforeStage(stage)
            val reason = if (valid) null else "SIMULACION_INCIERTA:${transfer.error ?: "INTEGRIDAD_O_CONTADORES"}"
            repo.finish(job, if (valid) EndState.COMPLETED else EndState.UNCERTAIN, readBytes, accepted, calls, reason)
            event("stage=terminal outcome=${if (valid) "COMPLETED" else "UNCERTAIN"} read=$readBytes accepted=$accepted calls=$calls")
            return result(valid, reason ?: "COMPLETED")
        } catch (e: Exception) {
            event("stage=$stage outcome=blocked exception=${e.javaClass.simpleName}")
            return result(false, "BLOQUEADO:${e.javaClass.simpleName}")
        }
    }
}
