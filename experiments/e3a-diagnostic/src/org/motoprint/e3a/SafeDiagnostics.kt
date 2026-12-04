// SPDX-License-Identifier: GPL-3.0-or-later
package org.motoprint.e3a

import org.motoprint.persistence.Schema
import org.motoprint.persistence.SqlDriver
import java.util.concurrent.atomic.AtomicBoolean

/** No database or filesystem operations are performed from the corruption callback. */
class CorruptionSignal {
    private val flagged = AtomicBoolean(false)
    fun mark() { flagged.set(true) }
    fun check() { check(!flagged.get()) { "SQLite reportó corrupción; base conservada y bloqueada" } }
    fun isMarked() = flagged.get()
}

/** Metadata only: never reads user rows or pattern BLOBs. Values are bounded and escaped. */
object SafeDiagnostics {
    fun exceptionTypes(e: Throwable): String {
        val result = mutableListOf<String>(); var current: Throwable? = e
        while (current != null && result.size < 8) { result.add(current.javaClass.name); current = current.cause }
        return result.joinToString(" -> ")
    }
    fun inventory(db: SqlDriver): String = db.transaction { tx ->
        val user = (tx.one("PRAGMA user_version")?.get(0) as? Number)?.toLong() ?: error("user_version ausente")
        val schema = (tx.one("PRAGMA schema_version")?.get(0) as? Number)?.toLong() ?: error("schema_version ausente")
        val names = mutableListOf<String>()
        for (index in 0..128) {
            val row = tx.one("SELECT name FROM sqlite_master ORDER BY name LIMIT 1 OFFSET ?", listOf(index)) ?: break
            if (index == 128) { names.add("<truncado>"); break }
            val raw = row[0] as? String ?: error("nombre de objeto inválido")
            names.add(raw.take(120).map { if (it.isLetterOrDigit() || it == '_' || it == '-') it else '?' }.joinToString(""))
        }
        "schema_expected=${Schema.VERSION} schema_version=$schema user_version=$user objects=[${names.joinToString(",")}]"
    }
}

interface DiagnosticFailureSource { val lastFailure: Throwable? }

/** Propagates a callback even if Android reports success after corruption. */
class GuardedDriver(private val inner: SqlDriver, private val signal: CorruptionSignal): SqlDriver, DiagnosticFailureSource {
    override var lastFailure: Throwable? = null
        private set
    override fun <T> transaction(block: (org.motoprint.persistence.SqlTx) -> T): T {
        return try { signal.check(); inner.transaction(block).also { signal.check() } }
        catch (e: Exception) { lastFailure = e; throw e }
    }
}
