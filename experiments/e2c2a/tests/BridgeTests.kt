// SPDX-License-Identifier: GPL-3.0-or-later
package org.motoprint.e2c2a

import org.motoprint.e2c1.*
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.security.MessageDigest
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

private class Ops(var d: DeviceDescriptor): UsbOperations {
    var attached = true; var permission = true; var openOk = true; var claimOk = true; var releaseOk = true; var throwClaim = false; var throwRelease = false; var configs = 1
    var opens = 0; var claims = 0; var releases = 0; var closes = 0; var writes = 0
    var sequence = mutableListOf<Int>(); val output = ByteArrayOutputStream()
    override fun connected() = attached
    override fun descriptor() = d
    override fun configurationCount() = configs
    override fun permitted() = permission
    override fun open(): Boolean { opens++; return openOk }
    override fun claim(force: Boolean): Boolean { check(!force); claims++; if (throwClaim) error("claim exception"); return claimOk }
    override fun write(buffer: ByteArray, offset: Int, length: Int, timeoutMs: Int): Int {
        check(length in 1..16384 && timeoutMs > 0); writes++
        val n = if (sequence.isEmpty()) length else sequence.removeAt(0)
        if (n > 0 && n <= length) output.write(buffer, offset, n)
        return n
    }
    override fun release(): Boolean { releases++; if (throwRelease) error("release exception"); return releaseOk }
    override fun close() { closes++ }
}
fun main(args: Array<String>) {
    val dir = File(args[0]); val data = File(args[1]).readBytes()
    val hash = MessageDigest.getInstance("SHA-256").digest(data).joinToString("") { "%02x".format(it.toInt() and 255) }
    check(data.size == 1674316 && hash == "75ffab7b9ae9d990d1d108f6c8ca5d1ba1a87aa6afd7dcfde6236736cbad355e")
    fun source(bytes: ByteArray = data, digest: String = hash) = object : PrintJobSource { override val metadata = JobMetadata(data.size.toLong(), digest); override fun open() = ByteArrayInputStream(bytes) }
    val ep = Endpoint(4, 2, 64); val intf = InterfaceDescriptor(0, 0, 7, 1, 2, listOf(ep))
    val d = DeviceDescriptor(0x04b8, 0x005e, 0, listOf(intf))
    fun run(o: Ops, src: PrintJobSource = source(), cancel: Cancellation = Cancellation(), progress: (Long, Long) -> Unit = { _, _ -> }) = TransferController(dir).run(src, PhysicalUsbTransport(o), 100, cancel, progress)
    fun reject(o: Ops, code: ErrorCode) { val r = run(o); check(r.error == code && o.writes == 0) { r } }
    reject(Ops(d.copy(vendor = 1)), ErrorCode.DEVICE); reject(Ops(d.copy(product = 1)), ErrorCode.DEVICE)
    reject(Ops(d).apply { configs = 2 }, ErrorCode.DEVICE)
    reject(Ops(d.copy(interfaces = listOf(intf.copy(id = 1)))), ErrorCode.DEVICE)
    reject(Ops(d.copy(interfaces = listOf(intf.copy(endpoints = listOf(ep.copy(address = 0x83)))))), ErrorCode.DEVICE)
    reject(Ops(d).apply { permission = false }, ErrorCode.PERMISSION)
    reject(Ops(d).apply { openOk = false }, ErrorCode.OPEN)
    Ops(d).apply { claimOk = false; reject(this, ErrorCode.CLAIM); check(opens == 1 && releases == 0 && closes == 1) }
    Ops(d).apply { throwClaim = true; val r = run(this); check(!r.success && closes == 1 && releases == 0 && writes == 0) }
    for (partial in listOf(false, true)) Ops(d).apply {
        if (partial) sequence.addAll(listOf(7, 13, 100))
        val r = run(this); check(r.success && r.bytes == data.size.toLong() && output.toByteArray().contentEquals(data)); check(opens == 1 && claims == 1 && releases == 1 && closes == 1)
        println("PASS puente completo=$partial bytes=${r.bytes} calls=${r.calls} liberación=$releases cierre=$closes")
    }
    Ops(d).apply { sequence.add(0); val r = run(this); check(r.error == ErrorCode.TIMEOUT && r.physicalOutcomeUncertain && writes == 1 && releases == 1 && closes == 1) }
    Ops(d).apply { sequence.addAll(listOf(7, -1)); val r = run(this); check(r.error == ErrorCode.WRITE && r.bytes == 7L && r.physicalOutcomeUncertain && writes == 2 && opens == 1 && releases == 1 && closes == 1) }
    Ops(d).apply { val r = run(this, progress = { _, _ -> attached = false }); check(r.error == ErrorCode.DISCONNECTED && r.physicalOutcomeUncertain && writes == 1 && releases == 1 && closes == 1) }
    Ops(d).apply { val c = Cancellation(); val r = run(this, cancel = c, progress = { _, _ -> c.cancel() }); check(r.error == ErrorCode.CANCELLED && r.physicalOutcomeUncertain && writes == 1 && releases == 1 && closes == 1) }
    Ops(d).apply { releaseOk = false; val r = run(this); check(r.error == ErrorCode.CLEANUP && r.physicalOutcomeUncertain && closes == 1) }
    Ops(d).apply { throwRelease = true; val r = run(this); check(r.error == ErrorCode.CLEANUP && r.physicalOutcomeUncertain && closes == 1) }
    Ops(d).apply { val r = run(this, source(data.copyOf(data.size - 1))); check(r.error == ErrorCode.INVALID_JOB && opens == 0) }
    Ops(d).apply { val r = run(this, source(digest = "0".repeat(64))); check(r.error == ErrorCode.INVALID_JOB && opens == 0) }
    val entered = CountDownLatch(1); val resume = CountDownLatch(1); val o = Ops(d)
    val src = object : PrintJobSource { override val metadata = JobMetadata(data.size.toLong(), hash); override fun open(): ByteArrayInputStream { entered.countDown(); check(resume.await(5, TimeUnit.SECONDS)); return ByteArrayInputStream(data) } }
    var first: TransferResult? = null; val thread = Thread { first = run(o, src) }; thread.start(); check(entered.await(5, TimeUnit.SECONDS))
    check(run(Ops(d)).error == ErrorCode.BUSY); resume.countDown(); thread.join(); check(first!!.success)
    val locked = PhysicalUsbTransport(Ops(d)); val denied = PhysicalUsbTransport(Ops(d)); locked.open()
    try { try { denied.open(); error("Se permitió segundo backend") } catch (e: TransportException) { check(e.code == ErrorCode.BUSY) } }
    finally { denied.close(); locked.close() }
    check(dir.listFiles()!!.isEmpty())
    println("PASS selector, configuración, permiso, open/claim, parciales, timeout, negativo, desconexión, cancelación, concurrencia, cierre, integridad, sin reintento")
}
