// SPDX-License-Identifier: GPL-3.0-or-later
package org.motoprint.e2p1

import java.io.ByteArrayInputStream
import java.io.File
import java.security.MessageDigest
import org.motoprint.e2c1.*
import org.motoprint.e2c2cr1.recoverState

private fun requireTest(value: Boolean, message: String) { if (!value) error(message) }
private fun failure(block: () -> Unit): TransportException = try { block(); error("expected failure") } catch (e: TransportException) { e }
private fun good(key: String = "a"): UsbCandidate = UsbCandidate(key, DeviceDescriptor(0x04b8, 0x005e, 0, listOf(InterfaceDescriptor(0,0,7,1,2,listOf(Endpoint(4,2,64))))))
private class FakePort: UsbPermissionPort, UsbConnectionPort {
    var list = listOf(good()); var permitted = true; var opens = 0; var requests = 0; var claims = 0; var releases = 0; var closes = 0; var writes = 0
    var openOk = true; var claimOk = true; var claimSecurity = false; var releaseOk = true; var throwRelease = false; var throwClose = false
    var forceSeen: Boolean? = null; var result: (Int) -> Int = { it }; var afterWrite: () -> Unit = {}
    val output = mutableListOf<Byte>()
    override fun devices() = list
    override fun hasPermission(key: String) = permitted
    override fun requestPermission(key: String) { requests++ }
    override fun open(key: String): UsbConnectionPort? { opens++; return if (openOk) this else null }
    override fun claim(interfaceIndex: Int, force: Boolean): Boolean { claims++; forceSeen = force; if (claimSecurity) throw SecurityException("lost"); return claimOk }
    override fun bulkOut(interfaceIndex: Int, endpointIndex: Int, buffer: ByteArray, offset: Int, length: Int, timeoutMs: Int): Int {
        writes++; val n = result(length); if (n in 1..length) output.addAll(buffer.slice(offset until offset + n)); afterWrite(); return n
    }
    override fun release(interfaceIndex: Int): Boolean { releases++; if (throwRelease) error("release") ; return releaseOk }
    override fun close() { closes++; if (throwClose) error("close") }
}
private class Store: PhysicalReservation {
    var used = false; var failReserve = false; var failMark = false; var failFinal = false; var marks = 0; var state = "NEW"
    @Synchronized override fun reserved() = used
    @Synchronized override fun reserve(jobId: String): Boolean { if (used || failReserve) return false; used=true; state="CONFIRMADO"; return true }
    @Synchronized override fun markTransferAttempt(): Boolean { marks++; if (failMark) return false; state="TRANSFERENCIA_INICIADA"; return true }
    @Synchronized override fun recordResult(state: String, accepted: Long, calls: Int): Boolean { if (failFinal) return false; this.state=state; return true }
}
private val data = ByteArray(40000) { (it % 251).toByte() }
private fun source(bytes: ByteArray = data, hash: String? = null): PrintJobSource = object : PrintJobSource {
    override val metadata = JobMetadata(bytes.size.toLong(), hash ?: MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it.toInt() and 255) })
    override fun open() = ByteArrayInputStream(bytes)
}
private fun selected(p: FakePort) = EpsonSelector.select(p.devices())
private fun transport(p: FakePort) = PhysicalUsbTransport(p, selected(p))
private val dir = File(System.getProperty("java.io.tmpdir"))
private fun runner(s: Store) = PhysicalJobRunner(s, dir, source().metadata)
private fun transfer(p: FakePort, cancel: Cancellation = Cancellation()) = TransferController(dir).run(source(), transport(p), 5000, cancel)

fun main() {
    var count=0
    fun test(name: String, block: () -> Unit) { try { block(); count++; println("PASS $name") } catch (e: Throwable) { throw AssertionError(name, e) } }
    test("correct selection") { val p=FakePort(); requireTest(selected(p).candidate.key=="a", "selected") }
    test("absent device") { requireTest(failure { EpsonSelector.select(emptyList()) }.code==ErrorCode.DEVICE,"absent") }
    test("incorrect device") { requireTest(failure { EpsonSelector.select(listOf(good().copy(descriptor=good().descriptor.copy(vendor=1)))) }.code==ErrorCode.DEVICE,"vendor") }
    test("ambiguous devices") { requireTest(failure { EpsonSelector.select(listOf(good(),good("b"))) }.code==ErrorCode.DEVICE,"ambiguous") }
    test("ambiguous identities") { failure { EpsonSelector.select(listOf(good(),good())) } }
    test("incompatible descriptor") { val d=good(); failure { EpsonSelector.select(listOf(d.copy(descriptor=d.descriptor.copy(interfaces=listOf(InterfaceDescriptor(0,0,7,1,1,listOf(Endpoint(4,2,64)))))))) } }
    test("ambiguous interface identity") { val d=good(); val i=d.descriptor.interfaces.single(); failure { EpsonSelector.select(listOf(d.copy(descriptor=d.descriptor.copy(interfaces=listOf(i, i.copy(protocol=1)))))) } }
    test("wrong endpoint") { val d=good(); val i=d.descriptor.interfaces[0].copy(endpoints=listOf(Endpoint(0x84,2,64))); failure { EpsonSelector.select(listOf(d.copy(descriptor=d.descriptor.copy(interfaces=listOf(i))))) } }
    test("extra bulk out endpoint") { val d=good(); val i=d.descriptor.interfaces[0].copy(endpoints=listOf(Endpoint(4,2,64),Endpoint(5,2,64))); failure { EpsonSelector.select(listOf(d.copy(descriptor=d.descriptor.copy(interfaces=listOf(i))))) } }
    test("permission denied") { val p=FakePort();p.permitted=false; val r=transfer(p);requireTest(r.error==ErrorCode.PERMISSION && p.opens==0 && p.requests==0,"permission") }
    test("explicit permission request only") { val p=FakePort();p.requestPermission("a");requireTest(p.requests==1 && p.opens==0,"request") }
    test("permission lost during transfer") { val p=FakePort();p.afterWrite={p.permitted=false};val r=transfer(p);requireTest(r.error==ErrorCode.PERMISSION && r.physicalOutcomeUncertain && p.writes==1 && p.closes==1,"lost") }
    test("open failure") { val p=FakePort();p.openOk=false;val r=transfer(p);requireTest(r.error==ErrorCode.OPEN && p.claims==0 && p.closes==0,"open") }
    test("claim failure closes") { val p=FakePort();p.claimOk=false;val r=transfer(p);requireTest(r.error==ErrorCode.CLAIM && p.forceSeen==false && p.releases==0 && p.closes==1,"claim") }
    test("claim permission loss closes") { val p=FakePort();p.claimSecurity=true;val r=transfer(p);requireTest(r.error==ErrorCode.PERMISSION && p.closes==1 && p.writes==0,"claim permission") }
    test("complete transfer") { val p=FakePort();val r=transfer(p);requireTest(r.success && r.bytes==40000L && r.calls==3 && p.output.toByteArray().contentEquals(data) && p.releases==1 && p.closes==1 && p.forceSeen==false,"full") }
    test("partial transfer") { val p=FakePort();p.result={ minOf(8192,it) };val r=transfer(p);requireTest(r.success && r.bytes==40000L && r.calls==5 && p.output.toByteArray().contentEquals(data),"partial") }
    test("negative return uncertain no retry") { val p=FakePort();p.result={-1};val r=transfer(p);requireTest(r.error==ErrorCode.WRITE && r.physicalOutcomeUncertain && p.writes==1 && p.closes==1,"negative") }
    test("zero timeout uncertain") { val p=FakePort();p.result={0};val r=transfer(p);requireTest(r.error==ErrorCode.TIMEOUT && r.physicalOutcomeUncertain && p.writes==1,"zero") }
    test("invalid oversized return") { val p=FakePort();p.result={it+1};val r=transfer(p);requireTest(r.error==ErrorCode.WRITE && r.physicalOutcomeUncertain && p.writes==1,"oversized") }
    test("disconnect during transfer") { val p=FakePort();p.afterWrite={p.list=emptyList()};val r=transfer(p);requireTest(r.error==ErrorCode.DISCONNECTED && r.physicalOutcomeUncertain && p.writes==1 && p.closes==1,"disconnect") }
    test("cancel before opening") { val p=FakePort();val c=Cancellation();c.cancel();val r=transfer(p,c);requireTest(r.error==ErrorCode.CANCELLED && !r.physicalOutcomeUncertain && p.opens==0,"before") }
    test("cancel during write") { val p=FakePort();val c=Cancellation();p.afterWrite={c.cancel()};val r=transfer(p,c);requireTest(r.error==ErrorCode.CANCELLED && r.physicalOutcomeUncertain && p.writes==1 && p.closes==1,"during") }
    test("release failure still closes") { val p=FakePort();p.releaseOk=false;val r=transfer(p);requireTest(r.error==ErrorCode.CLEANUP && p.releases==1 && p.closes==1 && r.physicalOutcomeUncertain,"release") }
    test("release exception and close exception") { val p=FakePort();p.throwRelease=true;p.throwClose=true;val r=transfer(p);requireTest(r.error==ErrorCode.CLEANUP && p.releases==1 && p.closes==1 && r.physicalOutcomeUncertain,"cleanup") }
    test("close exception") { val p=FakePort();p.throwClose=true;val r=transfer(p);requireTest(r.error==ErrorCode.CLEANUP && p.closes==1,"close") }
    test("diagnostic never writes") { val p=FakePort();OpenOnlyDiagnostic.inspect(p);requireTest(p.writes==0 && p.releases==1 && p.closes==1,"diagnostic") }
    test("diagnostic claim failure closes") { val p=FakePort();p.claimOk=false;failure { OpenOnlyDiagnostic.inspect(p) };requireTest(p.writes==0 && p.closes==1,"diagnostic failure") }
    test("bad hash prevents open") { val p=FakePort();val r=TransferController(dir).run(source(hash="0".repeat(64)),transport(p),5000);requireTest(r.error==ErrorCode.INVALID_JOB && p.opens==0,"hash") }
    test("reservation failure prevents opening") { val p=FakePort();val s=Store();s.failReserve=true;val r=runner(s).run("one",source(),transport(p));requireTest(r.outcome==PhysicalOutcome.NOT_STARTED && p.opens==0 && p.writes==0,"reservation") }
    test("gate rejects duplicates across runners") { val p=FakePort();val s=Store();val first=runner(s).run("one",source(),transport(p));val second=runner(s).run("two",source(),transport(p));requireTest(first.outcome==PhysicalOutcome.USB_ACCEPTED_NOT_PAPER_CONFIRMED && second.outcome==PhysicalOutcome.NOT_STARTED && p.opens==1,"duplicate") }
    test("concurrent runners reserve only once") { val s=Store();val p1=FakePort();val p2=FakePort();val start=java.util.concurrent.CountDownLatch(1);val results=java.util.Collections.synchronizedList(mutableListOf<PhysicalJobResult>());val threads=listOf(p1,p2).mapIndexed { i,p -> Thread { start.await(); results.add(runner(s).run("job$i",source(),transport(p))) }.also { it.start() } };start.countDown();threads.forEach { it.join() };requireTest(results.count { it.outcome==PhysicalOutcome.USB_ACCEPTED_NOT_PAPER_CONFIRMED }==1 && results.count { it.outcome==PhysicalOutcome.NOT_STARTED }==1 && p1.opens+p2.opens==1,"concurrency") }
    test("state failure blocks write") { val p=FakePort();val s=Store();s.failMark=true;val r=runner(s).run("one",source(),transport(p));requireTest(r.outcome==PhysicalOutcome.PHYSICAL_OUTCOME_UNCERTAIN && p.writes==0 && s.used && p.closes==1,"state fail") }
    test("final persistence failure uncertain") { val p=FakePort();val s=Store();s.failFinal=true;val r=runner(s).run("one",source(),transport(p));requireTest(r.outcome==PhysicalOutcome.PHYSICAL_OUTCOME_UNCERTAIN && s.used && p.opens==1,"final fail") }
    test("failure after write uncertain") { val p=FakePort();p.result={-1};val s=Store();val r=runner(s).run("one",source(),transport(p));requireTest(r.outcome==PhysicalOutcome.PHYSICAL_OUTCOME_UNCERTAIN && s.marks==1 && p.writes==1,"uncertain") }
    test("production job identity required") { val p=FakePort();val s=Store();val r=PhysicalJobRunner(s,dir).run("one",source(),transport(p));requireTest(r.outcome==PhysicalOutcome.NOT_STARTED && !s.used && p.opens==0,"identity") }
    test("recovery maps interrupted without restart") { requireTest(recoverState("CONFIRMADO",false)=="INTERRUMPIDO_RESULTADO_INCIERTO" && recoverState("TRANSFERENCIA_INICIADA",false)=="INTERRUMPIDO_RESULTADO_INCIERTO","recovery") }
    println("$count physical host tests OK")
}
