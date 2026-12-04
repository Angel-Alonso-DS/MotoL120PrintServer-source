// SPDX-License-Identifier: GPL-3.0-or-later
package org.motoprint.e2p33

import java.util.concurrent.CountDownLatch

/** Pure policy; callers must hold lifecycleLock while reading or changing gate state. */
internal object ScenarioPolicy {
    const val EVIDENCE_DDL="CREATE TABLE events (id INTEGER PRIMARY KEY AUTOINCREMENT, scenario TEXT NOT NULL, pid INTEGER NOT NULL, instance TEXT NOT NULL, event TEXT NOT NULL)"
    fun evidenceSchema(version:Int, objects:Map<String,Pair<String,String?>>):Boolean {
        if(version !in 0..1) return false
        val remaining=objects.toMutableMap(); val metadata=remaining.remove("android_metadata")
        if(metadata!=null && metadata != ("table" to "CREATE TABLE android_metadata (locale TEXT)")) return false
        return remaining.size==1 && remaining["events"]==("table" to EVIDENCE_DDL)
    }
    fun storage(authority:String, custody:String, evidenceExists:Boolean, create:Boolean):String = when {
        authority == "READY" && custody == "READY" -> "READY"
        authority == "EMPTY" && custody == "EMPTY" && !evidenceExists && create -> "INITIALIZE"
        else -> "BLOCK"
    }
    fun evidenceCoherent(authorityState:String?, evidenceExists:Boolean):Boolean =
        if(evidenceExists) authorityState != null else authorityState == null || authorityState == "AUTHORIZED"
    fun capture(paused:Boolean, owner:String?, activity:String, gate:CountDownLatch?): CountDownLatch? =
        if(paused && owner != null && owner != activity) gate else null
    fun mayRelease(paused:Boolean, owner:String?, activity:String, current:CountDownLatch?, eligible:CountDownLatch?): Boolean =
        paused && owner != null && owner != activity && eligible != null && current === eligible
    fun concurrent(outcomes:List<String>):String =
        if(outcomes.size == 2 && outcomes.count { it=="COMPLETED" }==1 && outcomes.count { it=="REJECTED" }==1) "SUCCESS_AND_REJECTION" else "INCONCLUSIVE"
}
