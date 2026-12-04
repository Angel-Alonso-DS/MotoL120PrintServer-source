// SPDX-License-Identifier: GPL-3.0-or-later
package android.database
import android.database.sqlite.SQLiteDatabase
fun interface DatabaseErrorHandler { fun onCorruption(db: SQLiteDatabase) }
interface Cursor: AutoCloseable {
    companion object { const val FIELD_TYPE_NULL=0; const val FIELD_TYPE_INTEGER=1; const val FIELD_TYPE_FLOAT=2; const val FIELD_TYPE_STRING=3; const val FIELD_TYPE_BLOB=4 }
    val columnCount: Int
    fun moveToFirst(): Boolean
    fun getType(i: Int): Int
    fun getLong(i: Int): Long
    fun getDouble(i: Int): Double
    fun getString(i: Int): String
    fun getBlob(i: Int): ByteArray
}
