// SPDX-License-Identifier: GPL-3.0-or-later
package org.motoprint.e2p3

import org.motoprint.persistence.*
import java.security.MessageDigest
import java.util.concurrent.atomic.AtomicBoolean

/** Local simulation only. No USB APIs, transport factory or physical write path. */
class SimulatedCoordinator(private val repository: Repository, private val snapshot: ValidatedSnapshot,
                           private val selection: Selection) {
    data class Selection(val job: String, val device: String, val profile: String, val length: Int, val sha256: String)
    data class Outcome(val state: String, val accepted: Int, val opens: Int, val writes: Int)
    private val consumed = AtomicBoolean(false)

    /** The fake is deliberately closed over here, rather than supplied by callers. */
    fun confirmAndRun(confirmed: Selection, permit: Boolean): Outcome {
        if (!permit || confirmed != selection || selection.length != snapshot.length || selection.sha256 != snapshot.sha256 ||
            selection.device != "SIMULATED_EPSON" || selection.profile != "FAKE_COMPLETE" ||
            !selection.job.matches(Regex("[A-Za-z0-9_-]{1,80}"))) return Outcome("REJECTED", 0, 0, 0)
        if (!consumed.compareAndSet(false, true)) return Outcome("REJECTED", 0, 0, 0)
        var opened = 0; var calls = 0; var accepted = 0
        try {
            val bytes = snapshot.open().use { it.readBytes() }
            val digest = MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it.toInt() and 255) }
            if (bytes.size != selection.length || digest != selection.sha256) return Outcome("REJECTED", 0, 0, 0)
            repository.reserve(snapshot, selection.job)
            repository.markStarted(selection.job)
            // This placeholder only counts fake acceptance; it cannot access a USB transport.
            opened++; calls++; accepted = bytes.size
            repository.checkpoint(selection.job, bytes.size.toLong(), accepted.toLong(), calls)
            repository.finish(selection.job, EndState.COMPLETED, bytes.size.toLong(), accepted.toLong(), calls, null)
            return Outcome("COMPLETED", accepted, opened, calls)
        } catch (_: Exception) {
            return Outcome("BLOCKED_OR_UNCERTAIN", accepted, opened, calls)
        }
    }
}
