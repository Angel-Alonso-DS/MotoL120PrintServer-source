// SPDX-License-Identifier: GPL-3.0-or-later
package org.motoprint.e5b

import org.motoprint.persistence.SqlDriver
import org.motoprint.persistence.SqlTx
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.io.InputStream
import java.security.MessageDigest

/** The file operations that make a stored PRN durable; only the directory sync is platform specific. */
interface FileOps {
    fun sync(out: FileOutputStream) = out.fd.sync()
    fun rename(from: File, to: File): Boolean = from.renameTo(to)
    /** Makes the rename itself durable. */
    fun syncDirectory(directory: File)
}

internal fun hex(bytes: ByteArray) = bytes.joinToString("") { "%02x".format(it.toInt() and 255) }

/**
 * PRN snapshots as files in a private directory, described by rows of its own database.
 * Storage only: it authorises nothing and reaches no transport. One instance per directory.
 */
class FileCustody(private val directory: File, private val db: SqlDriver, private val ops: FileOps) {
    companion object {
        const val MAX_BYTES = 32 * 1024 * 1024
        private const val BLOCK = 65_536
        private val ID = Regex("[A-Za-z0-9-]{1,64}")
        private const val DDL = "CREATE TABLE files (job TEXT PRIMARY KEY, length INTEGER NOT NULL CHECK(length BETWEEN 1 AND 33554432), sha256 TEXT NOT NULL, name TEXT NOT NULL UNIQUE)"
    }
    data class Identity(val job: String, val length: Int, val sha256: String)
    enum class Rejection { EMPTY, TOO_LARGE, LENGTH_MISMATCH }
    data class Stored(val identity: Identity?, val rejection: Rejection?)
    data class Reconciled(val removedFiles: Int, val jobsWithoutFile: List<String>)

    private var blocked = false
    private val opened = HashSet<String>()

    init {
        check(directory.isDirectory || directory.mkdirs()) { "FileCustody: directory unavailable" }
        transaction { tx ->
            val metadata = if (tx.one("SELECT 1 FROM sqlite_master WHERE type='table' AND name='android_metadata'") != null) 1 else 0
            val objects = (tx.one("SELECT count(*) FROM sqlite_master WHERE name NOT GLOB 'sqlite_*'")!![0] as Number).toInt()
            if ((tx.one("PRAGMA user_version")!![0] as Number).toInt() == 0) {
                check(objects == metadata) { "FileCustody: v0 database has unexpected objects" }
                tx.exec(DDL); tx.exec("PRAGMA user_version = 1")
            } else {
                check((tx.one("PRAGMA user_version")!![0] as Number).toInt() == 1 && objects == 1 + metadata &&
                    tx.one("SELECT sql FROM sqlite_master WHERE name='files'")?.get(0) == DDL) { "FileCustody: incompatible database" }
            }
        }
    }

    @Synchronized private fun <T> transaction(body: (SqlTx) -> T): T {
        check(!blocked) { "FileCustody: blocked by a failed or ambiguous commit" }
        return try { db.transaction(body) } catch (t: Throwable) { blocked = true; throw t }
    }

    private fun final(job: String) = File(directory, "$job.prn")

    /**
     * Streams to a temporary file while hashing, syncs it, renames it and only then records the row.
     * The caller owns [input]. A rejection or an exception leaves no file of this job behind; a process death
     * may leave one, which reconcile() removes.
     */
    fun store(job: String, input: InputStream, maxBytes: Int = MAX_BYTES, expectedLength: Long? = null): Stored {
        require(job.matches(ID) && maxBytes in 1..MAX_BYTES)
        check(identity(job) == null && !final(job).exists()) { "FileCustody: job already stored" }
        val part = File(directory, "$job.part")
        check(part.createNewFile()) { "FileCustody: temporary file already exists" }
        var renamed = false
        try {
            val digest = MessageDigest.getInstance("SHA-256")
            var count = 0L
            val rejection = FileOutputStream(part).use { out ->
                val buffer = ByteArray(BLOCK)
                while (true) {
                    val n = input.read(buffer)
                    if (n == -1) break
                    if (n == 0) throw IOException("input made no progress")
                    count += n
                    if (count > maxBytes) return@use Rejection.TOO_LARGE
                    if (expectedLength != null && count > expectedLength) return@use Rejection.LENGTH_MISMATCH
                    digest.update(buffer, 0, n); out.write(buffer, 0, n)
                }
                val reason = when {
                    expectedLength != null && count != expectedLength -> Rejection.LENGTH_MISMATCH
                    count == 0L -> Rejection.EMPTY
                    else -> null
                }
                if (reason == null) ops.sync(out)
                reason
            }
            if (rejection != null) { part.delete(); return Stored(null, rejection) }
            val target = final(job)
            if (!ops.rename(part, target)) throw IOException("rename failed")
            renamed = true
            ops.syncDirectory(directory)
            val identity = Identity(job, count.toInt(), hex(digest.digest()))
            transaction { tx -> check(tx.exec("INSERT INTO files(job,length,sha256,name) VALUES(?,?,?,?)",
                listOf(job, identity.length, identity.sha256, target.name)) == 1) }
            return Stored(identity, null)
        } catch (e: Exception) {
            part.delete()
            // After an ambiguous commit the row may exist: keep its file, reconcile() and the owner decide.
            if (renamed && !blocked) final(job).delete()
            throw e
        }
    }

    fun identity(job: String): Identity? = transaction { tx ->
        tx.one("SELECT length,sha256 FROM files WHERE job=?", listOf(job))?.let { Identity(job, (it[0] as Number).toInt(), it[1] as String) }
    }

    /** Length and SHA-256 of the file against its row, read in blocks. False when missing, different or unreadable. */
    fun verify(job: String): Boolean {
        val expected = identity(job) ?: return false
        return try {
            FileInputStream(final(job)).use { input ->
                val digest = MessageDigest.getInstance("SHA-256")
                val buffer = ByteArray(BLOCK)
                var count = 0L
                while (true) {
                    val n = input.read(buffer)
                    if (n == -1) break
                    count += n
                    if (n == 0 || count > expected.length) return false
                    digest.update(buffer, 0, n)
                }
                count == expected.length.toLong() && hex(digest.digest()) == expected.sha256
            }
        } catch (e: IOException) { false }
    }

    /** The single stream a job is sent from: a second request in this instance fails. */
    fun openForTransfer(job: String): InputStream {
        check(identity(job) != null) { "FileCustody: unknown job" }
        synchronized(opened) { check(opened.add(job)) { "FileCustody: job already opened for transfer" } }
        return FileInputStream(final(job))
    }

    /** Row first: a death in between leaves a file without row, which reconcile() removes. */
    fun delete(job: String) {
        require(job.matches(ID))
        transaction { tx -> tx.exec("DELETE FROM files WHERE job=?", listOf(job)) }
        final(job).delete()
    }

    /** Job ids with a row, in order; [after] is exclusive. */
    fun next(after: String): String? = transaction { tx -> tx.one("SELECT job FROM files WHERE job>? ORDER BY job LIMIT 1", listOf(after))?.get(0) as String? }

    /** To be called before any upload: removes temporaries, files without row and rows without file. */
    fun reconcile(): Reconciled {
        val missing = mutableListOf<String>()
        var job = next("")
        while (job != null) {
            if (!final(job).isFile) { missing.add(job); delete(job) }
            job = next(job)
        }
        var removed = 0
        for (file in directory.listFiles() ?: throw IOException("FileCustody: directory unreadable")) {
            val orphan = file.name.endsWith(".part") ||
                (file.name.endsWith(".prn") && identity(file.name.removeSuffix(".prn")) == null)
            if (orphan && file.delete()) removed++
        }
        return Reconciled(removed, missing)
    }
}
