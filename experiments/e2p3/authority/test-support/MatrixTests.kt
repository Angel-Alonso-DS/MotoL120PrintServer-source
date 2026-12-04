// SPDX-License-Identifier: GPL-3.0-or-later
package org.motoprint.e2p31

import org.motoprint.e2p1.*
import org.motoprint.e2c1.*
import org.motoprint.e2p32.Custody
import org.motoprint.persistence.*
import java.io.ByteArrayInputStream
import java.nio.file.Files
import java.security.MessageDigest

private class MatrixPort(val scenario:String, val cancel:Cancellation): UsbPermissionPort {
    var opened=0; var claims=0; var writes=0; var releases=0; var closes=0; var perms=0; var present=true
    val descriptor get()=DeviceDescriptor(if(scenario=="BAD_DEVICE") 1 else 0x04b8,0x005e,0,listOf(InterfaceDescriptor(0,0,7,1,2,listOf(Endpoint(4,2,64)))))
    override fun devices()=if(present) listOf(UsbCandidate("fixture",descriptor)) else emptyList()
    override fun hasPermission(key:String):Boolean { perms++; return scenario!="DENIED" && !(scenario=="LOST" && perms>=3) }
    override fun requestPermission(key:String) { error("unexpected request") }
    override fun open(key:String):UsbConnectionPort? { opened++; if(scenario=="OPEN") return null; return object:UsbConnectionPort {
        override fun claim(interfaceIndex:Int,force:Boolean):Boolean { claims++; check(!force); return scenario!="CLAIM" }
        override fun bulkOut(interfaceIndex:Int,endpointIndex:Int,buffer:ByteArray,offset:Int,length:Int,timeoutMs:Int):Int {
            writes++
            return when(scenario) {
                "PARTIAL" -> maxOf(1,length/2)
                "PARTIAL_ERROR" -> if(writes==1) length/2 else -1
                "ZERO" -> 0
                "NEGATIVE" -> -1
                "INVALID" -> length+1
                "TIMEOUT" -> throw TransportException(ErrorCode.TIMEOUT,"simulated timeout")
                "DISCONNECT" -> { present=false; length/2 }
                "CANCEL_DURING" -> { cancel.cancel(); length/2 }
                "EXCEPTION" -> throw IllegalStateException("simulated")
                else -> length
            }
        }
        override fun release(interfaceIndex:Int):Boolean { releases++; return scenario!="RELEASE" }
        override fun close() { closes++; if(scenario=="CLOSE") error("simulated close") }
    } }
}
private class TerminalFault(val base:SqlDriver,val after:Boolean,val marker:String="INSERT INTO execution_results"):SqlDriver {
    override fun <T> transaction(block:(SqlTx)->T):T {
        var terminal=false
        val result=base.transaction { t -> block(object:SqlTx {
            override fun exec(sql:String,args:List<Any?>):Int {
                if(sql.contains(marker)) { terminal=true; if(!after) error("before commit") }
                return t.exec(sql,args)
            }
            override fun one(sql:String,args:List<Any?>)=t.one(sql,args)
        }) }
        if(terminal && after) error("after commit")
        return result
    }
}
fun main() {
    val bytes=ByteArray(4096){(it%251).toByte()}; val hash=MessageDigest.getInstance("SHA-256").digest(bytes).joinToString(""){"%02x".format(it.toInt() and 255)}
    val scenarios=listOf("DENIED","LOST","BAD_DEVICE","OPEN","CLAIM","PARTIAL","PARTIAL_ERROR","ZERO","NEGATIVE","INVALID","TIMEOUT","DISCONNECT","CANCEL_BEFORE","CANCEL_DURING","EXCEPTION","RELEASE","CLOSE","TERMINAL_BEFORE","TERMINAL_AFTER","RESERVE_AFTER","START_AFTER")
    for(case in scenarios) {
        val f=Files.createTempFile("e2p3-matrix-", ".db").toFile(); f.deleteOnExit()
        JdbcTestDriver().use { sd -> val repo=Repository(sd); repo.provisionNewSimulation(LegacyStatus.NONE_CONFIRMED); repo.importGeneration("gen",ByteArrayInputStream(bytes),bytes.size,hash); val snap=repo.snapshot("gen")
            JdbcTestDriver("jdbc:sqlite:${f.absolutePath}").use { db -> JdbcTestDriver().use { cdb ->
                val auth=Authority(db); auth.initializeEmpty(); val custody=Custody(cdb); custody.initializeEmpty()
                val b=Authority.Binding("auth","job",bytes.size,hash,"test","fixture",Authority.Mode.PHYSICAL)
                check(auth.issue(b,snap)); check(custody.store("auth",ByteArrayInputStream(bytes),bytes.size,hash))
                val cancel=Cancellation(); if(case=="CANCEL_BEFORE") cancel.cancel(); val port=MatrixPort(case,cancel)
                val subject=when(case){"TERMINAL_BEFORE"->Authority(TerminalFault(db,false));"TERMINAL_AFTER"->Authority(TerminalFault(db,true));"RESERVE_AFTER"->Authority(TerminalFault(db,true,"state='RESERVED'"));"START_AFTER"->Authority(TerminalFault(db,true,"state='STARTED'"));else->auth}
                val result=subject.runPhysicalWithPortsForTest(b,custody,port,cancel)
                val stored=JdbcTestDriver("jdbc:sqlite:${f.absolutePath}").use { Authority(it).result("auth")!! }
                if(case=="CLAIM") check(port.opened==1 && result.opens==1)
                when(case) {
                    "DENIED","BAD_DEVICE" -> { check(result.status=="REJECTED" && port.opened==0 && port.writes==0 && stored.terminal=="AUTHORIZED" && stored.calls==null) }
                    "TERMINAL_BEFORE" -> { check(result.status=="UNCERTAIN" && stored.terminal=="STARTED" && stored.calls==null && stored.acceptedBytes==null) }
                    "TERMINAL_AFTER" -> { check(result.status=="UNCERTAIN" && stored.terminal=="COMPLETED" && stored.acceptedBytes==bytes.size.toLong()) }
                    "RESERVE_AFTER","START_AFTER" -> { check(result.status=="BLOCKED_OR_UNCERTAIN" && stored.terminal in listOf("RESERVED","STARTED") && stored.calls==null && port.opened==0 && port.writes==0) }
                    "PARTIAL" -> { check(result.status=="COMPLETED" && stored.terminal=="COMPLETED" && stored.acceptedBytes==bytes.size.toLong() && port.writes>1) }
                    else -> { check(result.status=="UNCERTAIN" && stored.terminal=="UNCERTAIN") }
                }
                if(case !in listOf("DENIED","BAD_DEVICE","TERMINAL_BEFORE","TERMINAL_AFTER","RESERVE_AFTER","START_AFTER")) {
                    check(stored.calls==if(case=="LOST") 1 else port.writes); check(stored.acceptedBytes==result.accepted)
                    val expectedError=mapOf("LOST" to "PERMISSION", "OPEN" to "OPEN", "CLAIM" to "CLAIM", "PARTIAL_ERROR" to "WRITE", "ZERO" to "TIMEOUT", "NEGATIVE" to "WRITE", "INVALID" to "WRITE", "TIMEOUT" to "TIMEOUT", "DISCONNECT" to "DISCONNECTED", "CANCEL_BEFORE" to "CANCELLED", "CANCEL_DURING" to "CANCELLED", "EXCEPTION" to "SOURCE", "RELEASE" to "CLEANUP", "CLOSE" to "CLEANUP")[case]
                    if(expectedError!=null) check(stored.error?.startsWith("$expectedError:")==true) { "$case: ${stored.error}" }
                    check(stored.transfer == if(case in listOf("PARTIAL","RELEASE","CLOSE")) "SUCCESS" else "FAILED")
                    if((stored.calls ?: 0)>0) check(stored.readBytes==bytes.size.toLong())
                    if(case in listOf("RELEASE","CLOSE")) check(stored.cleanup=="FAILED")
                    if(case=="CANCEL_BEFORE") check(port.opened==0 && port.writes==0 && stored.cleanup=="NOT_ATTEMPTED")
                    if(case=="CLAIM") check(port.releases==0 && port.closes==1)
                    if(case in listOf("PARTIAL_ERROR","DISCONNECT","CANCEL_DURING")) check(stored.acceptedBytes==2048L)
                    if(case !in listOf("OPEN","CANCEL_BEFORE") && port.claims>0 && case!="CLAIM") check(port.releases==1 && port.closes==1)
                }
                val before=port.opened; JdbcTestDriver("jdbc:sqlite:${f.absolutePath}").use { check(Authority(it).runPhysicalWithPortsForTest(b,custody,port,cancel).opens==0 && port.opened==before) }
                println("$case PASS")
            } }
        }
    }
}
