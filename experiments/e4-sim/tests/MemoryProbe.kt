// SPDX-License-Identifier: GPL-3.0-or-later
package org.motoprint.e4sim
import org.motoprint.persistence.*
import java.io.ByteArrayInputStream
import java.io.File

fun main(args: Array<String>) {
    val rt = Runtime.getRuntime(); fun heap() = rt.totalMemory() - rt.freeMemory()
    val before = heap(); val data = File(args[0]).readBytes()
    JdbcTestDriver().use { db ->
        val repo = Repository(db); repo.provisionNewSimulation(LegacyStatus.NONE_CONFIRMED)
        repo.importGeneration("e1b", ByteArrayInputStream(data), data.size, "75ffab7b9ae9d990d1d108f6c8ca5d1ba1a87aa6afd7dcfde6236736cbad355e")
        val snapshot = repo.snapshot("e1b"); val afterSnapshot = heap()
        val r = SimulationCoordinator(repo, snapshot, File(args[1]), "COMPLETO_LENTO", {}).run("job", true)
        check(r.completed)
        println("MEMORY E4 host JVM: before=$before after_snapshot=$afterSnapshot fake_heap_before=${r.heapBefore} fake_heap_after=${r.heapAfter} fake_heap_max_sampled=${r.heapMaxSampled} bytes; no pico, no SQLite nativo ni Android")
    }
}
