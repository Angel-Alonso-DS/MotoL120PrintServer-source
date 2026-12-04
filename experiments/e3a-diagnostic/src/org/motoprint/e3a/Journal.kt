// SPDX-License-Identifier: GPL-3.0-or-later
package org.motoprint.e3a

import java.io.File
import java.io.FileOutputStream

/** Append-only app-private diagnostic evidence, never an authority for reservation state. */
class Journal(private val file: File) {
    @Synchronized fun append(message: String) {
        val line = "${System.currentTimeMillis()} $message\n".toByteArray(Charsets.UTF_8)
        FileOutputStream(file, true).use { it.write(line); it.fd.sync() }
    }
    @Synchronized fun copyTo(output: java.io.OutputStream) {
        if (file.exists()) file.inputStream().use { it.copyTo(output) }
    }
}
