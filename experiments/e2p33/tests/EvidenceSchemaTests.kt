// SPDX-License-Identifier: GPL-3.0-or-later
package org.motoprint.e2p33
import java.sql.DriverManager

fun main() {
    fun inspect(extraMetadata: String?, extraObject: Boolean = false, version: Int = 1): Boolean {
        DriverManager.getConnection("jdbc:sqlite::memory:").use { db ->
            db.createStatement().use { s ->
                s.execute(ScenarioPolicy.EVIDENCE_DDL)
                if(extraMetadata!=null) s.execute(extraMetadata)
                if(extraObject) s.execute("CREATE TABLE unexpected (x TEXT)")
                s.execute("PRAGMA user_version = $version")
                val objects=mutableMapOf<String,Pair<String,String?>>()
                s.executeQuery("SELECT name,type,sql FROM sqlite_master WHERE name NOT GLOB 'sqlite_*'").use { rs -> while(rs.next()) objects[rs.getString(1)]=rs.getString(2) to rs.getString(3) }
                return ScenarioPolicy.evidenceSchema(version,objects)
            }
        }
    }
    check(inspect(null)); check(inspect("CREATE TABLE android_metadata (locale TEXT)"))
    check(!inspect("CREATE TABLE android_metadata (locale INTEGER)"))
    check(!inspect(null,extraObject=true)); check(!inspect(null,version=9))
    println("Evidence SQLite schema policy PASS")
}
