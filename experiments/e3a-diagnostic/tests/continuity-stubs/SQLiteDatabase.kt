// SPDX-License-Identifier: GPL-3.0-or-later
package android.database.sqlite
import android.database.Cursor
import android.database.DatabaseErrorHandler
class SQLiteDatabase {
    var closed = false
    fun close() { closed = true }
    fun rawQuery(sql: String, args: Array<String?>): Cursor = error("Not used by fixture")
    companion object {
        const val OPEN_READWRITE = 0; const val OPEN_READONLY = 1; const val NO_LOCALIZED_COLLATORS = 16
        var pathSeen = ""; var flagsSeen = -1; var failOnOpen = false; var simulateCorruption = false; var lastDb: SQLiteDatabase? = null
        fun openDatabase(path: String, factory: Any?, flags: Int, handler: DatabaseErrorHandler): SQLiteDatabase {
            flagsSeen = flags; pathSeen = path
            if (failOnOpen) error("fallo de apertura inyectado")
            val db = SQLiteDatabase(); lastDb = db
            if (simulateCorruption) handler.onCorruption(db)
            return db
        }
    }
}
