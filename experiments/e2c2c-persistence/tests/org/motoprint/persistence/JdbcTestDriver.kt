// SPDX-License-Identifier: GPL-3.0-or-later
package org.motoprint.persistence

import java.sql.Connection
import java.sql.DriverManager

/** Test-only JDBC driver. Fault AFTER_COMMIT deliberately returns an ambiguous result. */
class JdbcTestDriver(url: String = "jdbc:sqlite::memory:"): SqlDriver, AutoCloseable {
    enum class Fault { NONE, BEFORE_BEGIN, BEFORE_COMMIT, AFTER_COMMIT, FATAL_BEFORE_COMMIT, FATAL_AFTER_COMMIT, REJECT_BEFORE_COMMIT, REJECT_AFTER_COMMIT }
    val connection: Connection = DriverManager.getConnection(url)
    var fault = Fault.NONE
    var sqlFault: Pair<Int, Boolean>? = null // statement number, true = after execution
    var beginCount = 0
    init { connection.createStatement().use { it.execute("PRAGMA foreign_keys=ON") } }
    @Synchronized override fun <T> transaction(block: (SqlTx) -> T): T {
        val injected = fault; fault = Fault.NONE
        val injectedSql = sqlFault; sqlFault = null
        if (injected == Fault.BEFORE_BEGIN) error("injected before begin")
        beginCount++; connection.autoCommit = false; var committed = false
        try {
            val tx = object : SqlTx {
                var statements = 0
                fun bind(ps: java.sql.PreparedStatement, args: List<Any?>) {
                    args.forEachIndexed { index, v -> when (v) { null -> ps.setObject(index + 1, null); is ByteArray -> ps.setBytes(index + 1, v); else -> ps.setObject(index + 1, v) } }
                }
                override fun exec(sql: String, args: List<Any?>): Int {
                    statements++
                    if (injectedSql == Pair(statements, false)) error("injected before statement $statements")
                    val updated = connection.prepareStatement(sql).use { ps -> bind(ps, args); ps.executeUpdate() }
                    if (injectedSql == Pair(statements, true)) error("injected after statement $statements")
                    return updated
                }
                override fun one(sql: String, args: List<Any?>): List<Any?>? = connection.prepareStatement(sql).use { ps ->
                    bind(ps, args); ps.executeQuery().use { rs -> if (!rs.next()) null else (1..rs.metaData.columnCount).map { rs.getObject(it) } }
                }
            }
            val result = block(tx)
            if (injected == Fault.BEFORE_COMMIT) error("injected before commit")
            if (injected == Fault.FATAL_BEFORE_COMMIT) throw AssertionError("injected fatal before commit")
            if (injected == Fault.REJECT_BEFORE_COMMIT) throw RejectedException("injected driver before commit")
            connection.commit(); committed = true
            if (injected == Fault.AFTER_COMMIT) error("injected after commit")
            if (injected == Fault.FATAL_AFTER_COMMIT) throw AssertionError("injected fatal after commit")
            if (injected == Fault.REJECT_AFTER_COMMIT) throw RejectedException("injected driver after commit")
            return result
        } catch (e: Throwable) { if (!committed) connection.rollback(); throw e }
        finally { connection.autoCommit = true }
    }
    override fun close() = connection.close()
}
