// SPDX-License-Identifier: GPL-3.0-or-later
package org.motoprint.e3a

import java.io.File
import java.io.RandomAccessFile
import java.nio.channels.FileLock

/** Cooperative OS lock; never locks or opens a historical SQLite file. */
class ProcessLease private constructor(private val path: String, private val file: RandomAccessFile, private val lock: FileLock): AutoCloseable {
    fun isHeld(): Boolean = lock.isValid && file.channel.isOpen
    override fun close() = release(this)
    companion object {
        // On POSIX, closing a second descriptor for the same file may release process locks.
        private val activePaths = mutableMapOf<String, ProcessLease>()
        @Synchronized fun acquire(file: File): ProcessLease {
            val path = file.canonicalPath
            check(path !in activePaths) { "Bloqueo ya adquirido en este proceso" }
            val handle = RandomAccessFile(path, "rw")
            try {
                val lock = handle.channel.tryLock() ?: error("Otro proceso tiene el bloqueo experimental")
                val lease = ProcessLease(path, handle, lock)
                activePaths[path] = lease
                return lease
            } catch (e: Exception) { handle.close(); throw e }
        }
        @Synchronized private fun release(lease: ProcessLease) {
            if (activePaths[lease.path] !== lease) return
            try { try { lease.lock.release() } finally { lease.file.close() } }
            finally { activePaths.remove(lease.path) }
        }
    }
}
