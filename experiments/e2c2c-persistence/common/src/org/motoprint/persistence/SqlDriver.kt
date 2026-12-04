// SPDX-License-Identifier: GPL-3.0-or-later
package org.motoprint.persistence

/** Values are null, String, Long, Int or ByteArray. All data arguments are bound parameters. */
interface SqlTx {
    fun exec(sql: String, args: List<Any?> = emptyList()): Int
    /** Queries used by the repository return at most one row. BLOBs are at most one chunk. */
    fun one(sql: String, args: List<Any?> = emptyList()): List<Any?>?
}
/** On any exception, commit outcome may be unknown; caller must fail closed. */
interface SqlDriver { fun <T> transaction(block: (SqlTx) -> T): T }
