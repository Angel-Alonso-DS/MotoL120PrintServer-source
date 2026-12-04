// SPDX-License-Identifier: GPL-3.0-or-later
package android.content
import android.database.DatabaseErrorHandler
import android.database.sqlite.SQLiteDatabase
import java.io.File
open class Context(private val root: File) {
    companion object { const val MODE_PRIVATE = 0; const val MODE_NO_LOCALIZED_COLLATORS = 16 }
    var flagsSeen = -1
    var simulateCorruption = false
    var lastDb: SQLiteDatabase? = null
    fun getDatabasePath(name: String): File = File(root, name)
    fun openOrCreateDatabase(name: String, mode: Int, ignored: Any?, handler: DatabaseErrorHandler): SQLiteDatabase {
        flagsSeen = mode
        val db = SQLiteDatabase(); lastDb = db
        if (simulateCorruption) handler.onCorruption(db)
        return db
    }
}
