// SPDX-License-Identifier: GPL-3.0-or-later
package org.motoprint.e5c.app

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.os.Process
import java.util.UUID

/** Append-only event evidence in an application-private database (pattern of E2-P4-C). */
internal class EventLog(context: Context, name: String = Variant.EVENTS) {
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

    @Synchronized fun record(event: String) {
        db.beginTransaction()
        try {
            db.execSQL("INSERT INTO events(at_ms,pid,instance,event) VALUES(?,?,?,?)",
                arrayOf<Any>(System.currentTimeMillis(), Process.myPid(), instance, event))
            db.setTransactionSuccessful()
        } finally { db.endTransaction() }
    }
}
