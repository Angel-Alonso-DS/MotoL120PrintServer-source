// SPDX-License-Identifier: GPL-3.0-or-later
package org.motoprint.e2p4.dryrun

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.os.Process
import java.util.UUID

/** Append-only event evidence in an application-private database (pattern of E2-P3.3 Evidence). */
internal class EventLog(context: Context, name: String = "e2p4c-events.db") {
    private val instance = UUID.randomUUID().toString()
    private val ddl = "CREATE TABLE events (id INTEGER PRIMARY KEY AUTOINCREMENT, at_ms INTEGER NOT NULL, pid INTEGER NOT NULL, instance TEXT NOT NULL, event TEXT NOT NULL)"
    private val db: SQLiteDatabase = context.openOrCreateDatabase(name, Context.MODE_PRIVATE, null)
    init {
        db.execSQL("PRAGMA synchronous=FULL")
        val version = db.version
        if (version == 0) {
            db.beginTransaction()
            try { db.execSQL(ddl); db.version = 1; db.setTransactionSuccessful() } finally { db.endTransaction() }
        } else {
            check(version == 1) { "registro: versión incompatible" }
            db.rawQuery("SELECT sql FROM sqlite_master WHERE name='events'", null).use { c ->
                check(c.moveToFirst() && c.getString(0) == ddl) { "registro: esquema incompatible" }
            }
        }
    }
    fun record(event: String) {
        db.beginTransaction()
        try {
            db.execSQL("INSERT INTO events(at_ms,pid,instance,event) VALUES(?,?,?,?)",
                arrayOf<Any>(System.currentTimeMillis(), Process.myPid(), instance, event))
            db.setTransactionSuccessful()
        } finally { db.endTransaction() }
    }
    fun read(): String {
        val out = StringBuilder("pid_actual=${Process.myPid()}\ninstancia_actual=$instance\neventos:\n")
        db.rawQuery("SELECT id,at_ms,pid,instance,event FROM events ORDER BY id", null).use { c ->
            while (c.moveToNext()) out.append("${c.getLong(0)} t=${c.getLong(1)} pid=${c.getInt(2)} instancia=${c.getString(3)} ${c.getString(4)}\n")
        }
        return out.toString()
    }
}
