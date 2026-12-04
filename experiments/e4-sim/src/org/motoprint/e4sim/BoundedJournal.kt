// SPDX-License-Identifier: GPL-3.0-or-later
package org.motoprint.e4sim

import java.io.File
import java.io.OutputStream
import java.io.RandomAccessFile

/** Append-only report; full storage blocks further records, never truncates evidence. */
class BoundedJournal(private val file: File) {
    companion object { const val MAX_REPORT_BYTES = 1024L * 1024 }
    @Synchronized fun append(message: String) {
        val line = "${System.currentTimeMillis()} $message\n".toByteArray(Charsets.UTF_8)
        RandomAccessFile(file, "rw").use { stream ->
            val lock = stream.channel.tryLock() ?: error("Informe en uso")
            try {
                check(line.size.toLong() <= MAX_REPORT_BYTES - stream.length()) { "Límite del informe alcanzado" }
                stream.seek(stream.length()); stream.write(line); stream.fd.sync()
            } finally { lock.release() }
        }
    }
    @Synchronized fun copyTo(output: OutputStream) { if (file.exists()) file.inputStream().use { it.copyTo(output) } }
}
