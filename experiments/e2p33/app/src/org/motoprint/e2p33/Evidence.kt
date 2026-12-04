// SPDX-License-Identifier: GPL-3.0-or-later
package org.motoprint.e2p33

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.os.Process
import java.util.UUID

/** Append-only event evidence in an application-private database. */
internal class Evidence(context: Context, scenario: String) : AutoCloseable {
    companion object {
        val processInstance = UUID.randomUUID().toString()
        private val ddl=ScenarioPolicy.EVIDENCE_DDL
        fun verifyExisting(context: Context, scenario: String) {
            require(scenario in listOf("reference","reserved","started","sequential","concurrent","recreate"))
            val path=context.applicationContext.getDatabasePath("e2p33-events-$scenario.db")
            check(path.exists()) { "Evidence: base ausente" }
            val database=SQLiteDatabase.openDatabase(path.path,null,SQLiteDatabase.OPEN_READONLY or SQLiteDatabase.NO_LOCALIZED_COLLATORS)
            try {
                val version=database.rawQuery("PRAGMA user_version",null).use { c -> check(c.moveToFirst()) { "Evidence: versión ausente" }; c.getInt(0) }
                val objects=mutableMapOf<String,Pair<String,String?>>()
                database.rawQuery("SELECT name,type,sql FROM sqlite_master WHERE name NOT GLOB 'sqlite_*'",null).use { c ->
                    while(c.moveToNext()) objects[c.getString(0)] = c.getString(1) to if(c.isNull(2)) null else c.getString(2)
                }
                check(ScenarioPolicy.evidenceSchema(version,objects)) { "Evidence: versión o esquema incompatible" }
                database.rawQuery("SELECT count(*) FROM events WHERE scenario<>?",arrayOf(scenario)).use { c -> check(c.moveToFirst() && c.getLong(0)==0L) { "Evidence: escenario incompatible" } }
            } finally { database.close() }
        }
    }
    private val scenarioId = scenario.also { require(it in listOf("reference","reserved","started","sequential","concurrent","recreate")) }
    private val existed=context.applicationContext.getDatabasePath("e2p33-events-$scenarioId.db").exists().also { if(it) verifyExisting(context,scenarioId) }
    private val db = context.applicationContext.openOrCreateDatabase("e2p33-events-$scenarioId.db", Context.MODE_PRIVATE, null)
    init {
        db.execSQL("PRAGMA synchronous=FULL")
        if(!existed) {
            db.beginTransaction()
            try { db.execSQL(ddl); db.execSQL("PRAGMA user_version = 1"); db.setTransactionSuccessful() }
            finally { db.endTransaction() }
        }
    }
    fun record(event: String) {
        db.beginTransaction()
        try {
            db.execSQL("INSERT INTO events(scenario,pid,instance,event) VALUES(?,?,?,?)", arrayOf<Any>(scenarioId, Process.myPid(), processInstance, event))
            db.setTransactionSuccessful()
        } finally { db.endTransaction() }
    }
    fun read(): String {
        val out=StringBuilder("escenario=$scenarioId\npid_actual=${Process.myPid()}\ninstancia_actual=$processInstance\neventos:\n")
        var attempts=0; var confirmed=0
        db.rawQuery("SELECT pid,instance,event FROM events ORDER BY id",null).use { c ->
            if (!c.moveToFirst()) out.append("sin eventos confirmados\n")
            else do { val event=c.getString(2); if(event=="FAKE_OPEN_ATTEMPT") attempts++; if(event=="FAKE_OPEN_CONFIRMED") confirmed++; out.append("pid=${c.getInt(0)} instancia=${c.getString(1)} evento=$event\n") } while(c.moveToNext())
        }
        out.append("intentos_fake_registrados=$attempts\naperturas_fake_confirmadas=$confirmed\n")
        if(attempts != confirmed) out.append("apertura_resultado=INCIERTO\n")
        return out.toString()
    }
    override fun close() = db.close()
}
