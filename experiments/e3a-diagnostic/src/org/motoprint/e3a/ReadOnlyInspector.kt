// SPDX-License-Identifier: GPL-3.0-or-later
package org.motoprint.e3a

import android.database.sqlite.SQLiteDatabase
import android.database.Cursor
import org.motoprint.persistence.SqlDriver
import org.motoprint.persistence.SqlTx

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
