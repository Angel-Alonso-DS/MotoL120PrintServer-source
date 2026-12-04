// SPDX-License-Identifier: GPL-3.0-or-later
package org.motoprint.e2p3android

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import org.motoprint.persistence.AndroidSqlDriver
import org.motoprint.e2p31.Authority
import org.motoprint.e2p32.Custody

/** Dedicated application-private databases. Initialization and authorization remain explicit. */
class AndroidStores(context: Context, suffix: String = "") : AutoCloseable {
    private val app = context.applicationContext
    init {
        require(suffix.matches(Regex("[a-z0-9_]{0,32}")))
        val authorityExists=app.getDatabasePath("e2p3-authority$suffix.db").exists()
        val custodyExists=app.getDatabasePath("e2p3-custody$suffix.db").exists()
        val scenario=if(suffix.isEmpty()) "reference" else suffix.removePrefix("_")
        val evidenceExists=app.getDatabasePath("e2p33-events-$scenario.db").exists()
        check(authorityExists==custodyExists) { "AndroidStores: falta una base del par" }
        check(authorityExists || !evidenceExists) { "AndroidStores: evidencia sin bases del escenario" }
    }
    private val authorityDb: SQLiteDatabase = app.openOrCreateDatabase("e2p3-authority$suffix.db", Context.MODE_PRIVATE, null)
    private val custodyDb: SQLiteDatabase = try { app.openOrCreateDatabase("e2p3-custody$suffix.db", Context.MODE_PRIVATE, null) }
        catch (e: Exception) { authorityDb.close(); throw e }
    val authority = Authority(AndroidSqlDriver(authorityDb))
    val custody = Custody(AndroidSqlDriver(custodyDb))
    override fun close() { try { custodyDb.close() } finally { authorityDb.close() } }
}
