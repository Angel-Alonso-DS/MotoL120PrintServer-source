// SPDX-License-Identifier: GPL-3.0-or-later
package org.motoprint.e3a

import android.content.Context
import android.database.DatabaseErrorHandler
import android.database.sqlite.SQLiteDatabase
import java.util.UUID

/** The only E3-A SQLite opener; tickets exist only for exclusively allocated current-process files. */
object SessionDatabase {
    private val owner = Any()
    class Ticket internal constructor(internal val marker: Any, val name: String, internal val dev: Long, internal val inode: Long) {
        internal var retired = false
    }
    data class Opened(val ticket: Ticket, val db: SQLiteDatabase)
    private fun valid(c: Context, ticket: Ticket) {
        check(ticket.marker === owner && !ticket.retired) { "Sesión ajena o retirada" }
        val entry = AndroidInventory.snapshot(c).entries.singleOrNull { it.name == ticket.name } ?: error("Base activa ausente")
        check(entry.regular && entry.links == 1L && entry.dev == ticket.dev && entry.inode == ticket.inode) { "Identidad activa cambió" }
    }
    fun create(c: Context, expected: InventorySnapshot, max: Int, signal: CorruptionSignal, lease: ProcessLease, before: (String) -> Unit): Opened {
        check(lease.isHeld()) { "Bloqueo entre procesos ausente" }
        val name = "session-${UUID.randomUUID()}.db"
        before(name)
        val file = AndroidInventory.reserveExclusive(c, name, expected, max)
        val ticket = Ticket(owner, file.name, file.dev, file.inode)
        valid(c, ticket)
        val handler = DatabaseErrorHandler { signal.mark() }
        val db = SQLiteDatabase.openDatabase(c.getDatabasePath(ticket.name).path, null, SQLiteDatabase.OPEN_READWRITE or SQLiteDatabase.NO_LOCALIZED_COLLATORS, handler)
        try { signal.check(); valid(c, ticket); return Opened(ticket, db) } catch (e: Exception) { db.close(); ticket.retired = true; throw e }
    }
    fun readOnly(c: Context, ticket: Ticket, signal: CorruptionSignal, lease: ProcessLease): SQLiteDatabase {
        check(lease.isHeld()) { "Bloqueo entre procesos ausente" }
        valid(c, ticket)
        val handler = DatabaseErrorHandler { signal.mark() }
        val db = SQLiteDatabase.openDatabase(c.getDatabasePath(ticket.name).path, null, SQLiteDatabase.OPEN_READONLY or SQLiteDatabase.NO_LOCALIZED_COLLATORS, handler)
        try { signal.check(); valid(c, ticket); return db } catch (e: Exception) { db.close(); throw e }
    }
    fun retire(ticket: Ticket) { check(ticket.marker === owner); ticket.retired = true }
}
