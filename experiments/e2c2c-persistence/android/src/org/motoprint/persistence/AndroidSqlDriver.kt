// SPDX-License-Identifier: GPL-3.0-or-later
package org.motoprint.persistence

import android.database.Cursor
import android.database.sqlite.SQLiteDatabase

/** Caller supplies a private, dedicated DB. No legacy preferences or USB dependencies. */
class AndroidSqlDriver(private val db: SQLiteDatabase): SqlDriver {
    init { db.setForeignKeyConstraintsEnabled(true) }
    override fun <T> transaction(block: (SqlTx) -> T): T {
        db.beginTransactionNonExclusive()
        try {
            val tx = object : SqlTx {
                override fun exec(sql: String, args: List<Any?>): Int {
                    db.execSQL(sql, args.toTypedArray())
                    return db.rawQuery("SELECT changes()", null).use { c -> check(c.moveToFirst()) { "AndroidSqlDriver: SELECT changes sin resultado" }; c.getInt(0) }
                }
                override fun one(sql: String, args: List<Any?>): List<Any?>? {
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
                    }
                }
            }
            val result = block(tx)
            db.setTransactionSuccessful()
            return result
        } finally { db.endTransaction() }
    }
}
