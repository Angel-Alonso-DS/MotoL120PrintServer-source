// SPDX-License-Identifier: GPL-3.0-or-later
package org.motoprint.e5c

import java.security.MessageDigest
import java.security.SecureRandom

/** At most one code at a time, made only on request: 8 digits, two minutes, one use, five failures. */
class PairingCode(private val clock: () -> Long = System::nanoTime) {
    companion object {
        const val LIFETIME_NANOS = 120L * 1_000_000_000
        const val MAX_FAILURES = 5
    }
    private val random = SecureRandom()
    private var code: ByteArray? = null
    private var created = 0L
    private var failures = 0

    /** A person's action on the phone; replaces any previous code. */
    @Synchronized fun start(): String {
        val text = random.nextInt(100_000_000).toString().padStart(8, '0')
        code = text.toByteArray(Charsets.US_ASCII); created = clock(); failures = 0
        return text
    }

    @Synchronized fun attempt(candidate: String): Boolean {
        val expected = code ?: return false
        if (clock() - created > LIFETIME_NANOS) { code = null; return false }
        if (MessageDigest.isEqual(expected, candidate.toByteArray(Charsets.UTF_8))) { code = null; return true }
        if (++failures >= MAX_FAILURES) code = null
        return false
    }

    /** Whether a code can still be accepted. */
    val active: Boolean @Synchronized get() = code != null && clock() - created <= LIFETIME_NANOS

    @Synchronized fun cancel() { code = null }
}
