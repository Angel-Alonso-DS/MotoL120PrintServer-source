// SPDX-License-Identifier: GPL-3.0-or-later
package org.motoprint.e3a

import android.content.Context
import android.system.Os
import android.system.OsConstants
import java.io.File

/** All paths derive from this package's private databases directory. */
object AndroidInventory {
    private fun root(context: Context): File {
        val dir = context.getDatabasePath("inventory-anchor").parentFile ?: error("Directorio privado ausente")
        val stat = Os.lstat(dir.path)
        check(OsConstants.S_ISDIR(stat.st_mode)) { "Directorio privado inválido" }
        return dir
    }
    fun snapshot(context: Context): InventorySnapshot {
        val dir = root(context); val files = dir.listFiles() ?: error("Inventario inaccesible")
        val entries = files.map { f ->
            val st = Os.lstat(f.path)
            InventoryEntry(f.name, st.st_dev, st.st_ino, st.st_size, st.st_mtime, st.st_ctime, OsConstants.S_ISREG(st.st_mode), st.st_mode, st.st_uid, st.st_gid, st.st_nlink)
        }.toMutableList()
        java.util.Collections.sort(entries, Comparator { a, b -> a.name.compareTo(b.name) })
        return InventorySnapshot(entries)
    }
    data class ReservedFile(val name: String, val dev: Long, val inode: Long)
    @Synchronized fun reserveExclusive(context: Context, name: String, expected: InventorySnapshot, maxBases: Int): ReservedFile {
        expected.validate(maxBases)
        check(InventorySnapshot.BASE.matches(name) && name !in expected.bases) { "Identidad inválida o repetida" }
        expected.requireUnchanged(snapshot(context), maxBases)
        val directory = root(context)
        StoragePolicy.requireFree(directory.usableSpace)
        val path = File(directory, name)
        ExclusiveFile.create(path)
        val after = snapshot(context)
        val reserved = after.entries.singleOrNull { it.name == name }
        check(after.entries.filter { it.name != name } == expected.entries && reserved != null && reserved.regular && reserved.links == 1L && reserved.size == 0L && expected.entries.none { it.dev == reserved.dev && it.inode == reserved.inode }) { "Inventario cambió durante creación" }
        return ReservedFile(name, reserved.dev, reserved.inode)
    }
}
