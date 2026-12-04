// SPDX-License-Identifier: GPL-3.0-or-later
package org.motoprint.persistence

import java.io.File
import java.security.MessageDigest

/** One isolated host run; heap samples exclude native allocations and are not peak measurements. */
fun main(args: Array<String>) {
    val runtime = Runtime.getRuntime()
    fun used() = runtime.totalMemory() - runtime.freeMemory()
    val file = File(args[0]); check(file.length() == MAX_PATTERN_BYTES.toLong())
    val expected = "75ffab7b9ae9d990d1d108f6c8ca5d1ba1a87aa6afd7dcfde6236736cbad355e"
    JdbcTestDriver().use { db ->
        val repo = Repository(db); repo.provisionNewSimulation(LegacyStatus.NONE_CONFIRMED)
        val before = used()
        repo.importGeneration("probe", file.inputStream(), MAX_PATTERN_BYTES, expected)
        val afterImport = used()
        val snapshot = repo.snapshot("probe")
        val afterSnapshot = used()
        val digest = MessageDigest.getInstance("SHA-256")
        snapshot.open().use { input -> val b = ByteArray(CHUNK_BYTES); while (true) { val n = input.read(b); if (n == -1) break; check(n > 0); digest.update(b, 0, n) } }
        check(digest.digest().joinToString("") { "%02x".format(it.toInt() and 255) } == expected)
        println("MEMORY_PROBE host JVM: snapshot=${snapshot.length} bytes; fragmento_max=$CHUNK_BYTES; heap_antes=$before heap_tras_importar=$afterImport heap_tras_snapshot=$afterSnapshot bytes; muestras, no pico ni SQLite nativo ni Android")
    }
}
