// SPDX-License-Identifier: GPL-3.0-or-later
package org.motoprint.e2p4android

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import org.motoprint.e2p32.Custody
import org.motoprint.persistence.AndroidSqlDriver
import org.motoprint.persistence.SqlDriver

/** Dedicated application-private databases of E2-P4. Initialization stays explicit (initializeEmpty). */
class AndroidPhysicalStores(context: Context) : AutoCloseable {
    private val app = context.applicationContext
    init {
        check(app.getDatabasePath(AUTHORITY).exists() == app.getDatabasePath(CUSTODY).exists()) { "AndroidPhysicalStores: one database of the pair is missing" }
    }
    private val authorityDb: SQLiteDatabase = app.openOrCreateDatabase(AUTHORITY, Context.MODE_PRIVATE, null)
    private val custodyDb: SQLiteDatabase = try { app.openOrCreateDatabase(CUSTODY, Context.MODE_PRIVATE, null) }
        catch (e: Exception) { authorityDb.close(); throw e }
    internal val authorityDriver: SqlDriver = AndroidSqlDriver(authorityDb)
    val custody = Custody(AndroidSqlDriver(custodyDb))
    override fun close() { try { custodyDb.close() } finally { authorityDb.close() } }

    private companion object {
        const val AUTHORITY = "e2p4-authority.db"
        const val CUSTODY = "e2p4-custody.db"
    }
}
