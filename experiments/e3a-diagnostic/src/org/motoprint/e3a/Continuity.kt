// SPDX-License-Identifier: GPL-3.0-or-later
package org.motoprint.e3a

/** Only file metadata, never opens an historical SQLite database. */
data class InventoryEntry(val name: String, val dev: Long, val inode: Long, val size: Long, val modified: Long, val changed: Long, val regular: Boolean, val mode: Int = 0, val uid: Int = 0, val gid: Int = 0, val links: Long = 1)
data class InventorySnapshot(val entries: List<InventoryEntry>) {
    val bases: List<String> get() = entries.map { it.name }.filter { BASE.matches(it) }.sorted()
    companion object { val BASE = Regex("session-[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}\\.db") }
    fun requireUnchanged(current: InventorySnapshot, maxBases: Int) {
        validate(maxBases); current.validate(maxBases)
        check(this == current) { "Inventario cambió; autorización invalidada" }
    }
    fun validate(maxBases: Int, maxBytes: Long = 64L * 1024 * 1024) {
        check(maxBytes > 0 && entries.all { it.size >= 0 } && entries.fold(0L) { sum, entry -> check(entry.size <= maxBytes - sum) { "Límite de almacenamiento alcanzado" }; sum + entry.size } <= maxBytes) { "Límite de almacenamiento alcanzado" }
        check(maxBases > 0 && entries.size <= 4 * maxBases) { "Inventario fuera de límite" }
        check(entries.all { it.regular && it.links == 1L } && entries.map { it.name }.distinct().size == entries.size && entries.map { it.dev to it.inode }.distinct().size == entries.size) { "Archivo inesperado o identidad duplicada" }
        val allowed = bases.flatMap { listOf(it, "$it-journal", "$it-wal", "$it-shm") }.toSet()
        check(entries.all { it.name in allowed }) { "Objeto o auxiliar no reconocido" }
        check(bases.size < maxBases) { "Límite de sesiones alcanzado" }
    }
}

/** Process-local, one-shot consent; cancellation or process death discards it. */
class ContinuityGate(private val maxBases: Int = 3) {
    private var pending: InventorySnapshot? = null
    private var authorized: InventorySnapshot? = null
    private var selecting = false
    @Synchronized fun prepare(snapshot: InventorySnapshot) { snapshot.validate(maxBases); pending = snapshot; authorized = null; selecting = false }
    @Synchronized fun pending(): InventorySnapshot? = pending
    @Synchronized fun confirm(): Boolean { val p = pending ?: return false; authorized = p; pending = null; return true }
    @Synchronized fun cancel() { pending = null; authorized = null; selecting = false }
    @Synchronized fun beginSelection(): Boolean { if (authorized == null || selecting) return false; selecting = true; return true }
    @Synchronized fun consume(): InventorySnapshot? {
        if (!selecting) return null
        val result = authorized; cancel(); return result
    }
    @Synchronized fun hasAuthorization() = authorized != null
}

/** Reserve a previously absent filename atomically; never truncates or removes a file. */
object ExclusiveFile {
    fun create(file: java.io.File) { check(file.createNewFile()) { "Colisión de identidad; no se reutiliza" } }
}

object StoragePolicy {
    const val MIN_FREE_BYTES = 8L * 1024 * 1024
    fun requireFree(bytes: Long) { check(bytes >= MIN_FREE_BYTES) { "Espacio libre insuficiente" } }
}
