// SPDX-License-Identifier: GPL-3.0-or-later
package org.motoprint.e3a

import android.content.Context
import android.database.DatabaseErrorHandler
import android.database.sqlite.SQLiteDatabase
import org.motoprint.persistence.AndroidSqlDriver
import org.motoprint.persistence.SqlDriver
import org.motoprint.persistence.SqlTx
import android.database.Cursor

/** Explicit handler never closes, deletes, recreates, or modifies any database file. */
private fun handler(signal: CorruptionSignal) = DatabaseErrorHandler { signal.mark() }

object SafeAndroidSqlite {
    fun create(context: Context, name: String, signal: CorruptionSignal): SQLiteDatabase {
        val db = context.openOrCreateDatabase(name, Context.MODE_PRIVATE or Context.MODE_NO_LOCALIZED_COLLATORS, null, handler(signal))
        try { signal.check(); return db } catch (e: Exception) { db.close(); throw e }
    }
    fun readOnly(context: Context, name: String, signal: CorruptionSignal): SQLiteDatabase {
        val flags = SQLiteDatabase.OPEN_READONLY or SQLiteDatabase.NO_LOCALIZED_COLLATORS
        val db = SQLiteDatabase.openDatabase(context.getDatabasePath(name).path, null, flags, handler(signal))
        try { signal.check(); return db } catch (e: Exception) { db.close(); throw e }
    }
}

/** Read-only API; no transaction or query may write. Only used for conservative inspection. */
class AndroidReadOnlyDriver(private val db: SQLiteDatabase, private val signal: CorruptionSignal): SqlDriver {
    override fun <T> transaction(block: (SqlTx) -> T): T {
        signal.check()
        val tx = object: SqlTx {
            override fun exec(sql: String, args: List<Any?>): Int = error("Inspección: escritura prohibida")
            override fun one(sql: String, args: List<Any?>): List<Any?>? {
                check(sql.startsWith("SELECT ") || sql.startsWith("PRAGMA "))
                val binds = args.map { require(it !is ByteArray); it?.toString() }.toTypedArray()
                return db.rawQuery(sql, binds).use { c ->
                    if (!c.moveToFirst()) null else (0 until c.columnCount).map { i ->
                        when (c.getType(i)) {
                            Cursor.FIELD_TYPE_NULL -> null
                            Cursor.FIELD_TYPE_INTEGER -> c.getLong(i)
                            Cursor.FIELD_TYPE_FLOAT -> c.getDouble(i)
                            Cursor.FIELD_TYPE_STRING -> c.getString(i)
                            Cursor.FIELD_TYPE_BLOB -> c.getBlob(i)
                            else -> error("Tipo SQLite desconocido")
                        }
                    }
                }.also { signal.check() }
            }
        }
        return block(tx).also { signal.check() }
    }
}
