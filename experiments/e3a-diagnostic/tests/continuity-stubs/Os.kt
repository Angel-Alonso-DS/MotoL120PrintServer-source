// SPDX-License-Identifier: GPL-3.0-or-later
package android.system
import java.io.File
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.attribute.BasicFileAttributes
class StructStat(val st_dev: Long, val st_ino: Long, val st_size: Long, val st_mtime: Long, val st_ctime: Long, val st_mode: Int, val st_uid: Int = 0, val st_gid: Int = 0, val st_nlink: Long = 1)
object OsConstants {
    fun S_ISDIR(mode: Int) = mode == 2
    fun S_ISREG(mode: Int) = mode == 1
}
object Os {
    fun lstat(path: String): StructStat {
        val f = File(path); val a = Files.readAttributes(f.toPath(), BasicFileAttributes::class.java, LinkOption.NOFOLLOW_LINKS)
        val mode = if (a.isRegularFile) 1 else if (a.isDirectory) 2 else 3
        return StructStat(1, (a.fileKey()?.hashCode() ?: f.path.hashCode()).toLong(), a.size(), a.lastModifiedTime().toMillis(), a.creationTime().toMillis(), mode)
    }
}
