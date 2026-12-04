// SPDX-License-Identifier: GPL-3.0-or-later
package org.motoprint.e2p31

import org.motoprint.e2p1.*
import org.motoprint.e2c1.*
import org.motoprint.e2p32.Custody
import org.motoprint.persistence.*
import java.io.ByteArrayInputStream
import java.security.MessageDigest

private class ConfigurablePort(var allowed: Boolean) : UsbPermissionPort {
    var opens=0; var writes=0
    private val descriptor=DeviceDescriptor(0x04b8,0x005e,0,listOf(InterfaceDescriptor(0,0,7,1,2,listOf(Endpoint(4,2,64)))))
    override fun devices()=listOf(UsbCandidate("fixture",descriptor))
    override fun hasPermission(key:String)=allowed
    override fun requestPermission(key:String) { error("not requested") }
    override fun open(key:String): UsbConnectionPort { opens++; return object: UsbConnectionPort {
        override fun claim(interfaceIndex:Int,force:Boolean)=!force
        override fun bulkOut(interfaceIndex:Int,endpointIndex:Int,buffer:ByteArray,offset:Int,length:Int,timeoutMs:Int):Int { writes++; return length }
        override fun release(interfaceIndex:Int)=true
        override fun close() {}
    } }
}
fun main() {
    val bytes=ByteArray(4096) { (it%251).toByte() }
    val hash=MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it.toInt() and 255) }
    JdbcTestDriver().use { original ->
        val repo=Repository(original); repo.provisionNewSimulation(LegacyStatus.NONE_CONFIRMED)
        repo.importGeneration("snapshot",ByteArrayInputStream(bytes),bytes.size,hash); val snapshot=repo.snapshot("snapshot")
        JdbcTestDriver().use { db -> JdbcTestDriver().use { cdb ->
            val authority=Authority(db); authority.initializeEmpty(); val custody=Custody(cdb); custody.initializeEmpty()
            val binding=Authority.Binding("auth","job",bytes.size,hash,"profile","fixture",Authority.Mode.PHYSICAL)
            check(authority.issue(binding,snapshot)); check(custody.store("auth",ByteArrayInputStream(bytes),bytes.size,hash))
            val denied=ConfigurablePort(false); check(authority.runPhysicalWithPortsForTest(binding,custody,denied).opens==0 && denied.opens==0)
            val allowed=ConfigurablePort(true); val result=authority.runPhysicalWithPortsForTest(binding,custody,allowed)
            check(result.status=="COMPLETED" && result.accepted==bytes.size.toLong() && allowed.opens==1 && allowed.writes>0)
            check(authority.runPhysicalWithPortsForTest(binding,custody,allowed).opens==0 && allowed.opens==1)
        } }
    }
    println("Configurable USB mock: denied and permitted PASS")
}
