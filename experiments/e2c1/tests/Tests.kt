// SPDX-License-Identifier: GPL-3.0-or-later
package org.motoprint.e2c1

import java.io.ByteArrayInputStream
import java.io.File
import java.security.MessageDigest
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

fun main(args: Array<String>) {
    val dir = File(args[0]); val startMem = Runtime.getRuntime().totalMemory() - Runtime.getRuntime().freeMemory(); val started = System.nanoTime()
    val data = ByteArray(1_674_316) { ((it * 31 + 17) and 255).toByte() }
    val sha = MessageDigest.getInstance("SHA-256").digest(data).joinToString("") { "%02x".format(it.toInt() and 255) }
    fun source(bytes: ByteArray = data, meta: JobMetadata = JobMetadata(data.size.toLong(), sha)) = object : PrintJobSource { override val metadata = meta; override fun open() = ByteArrayInputStream(bytes) }
    val ep = Endpoint(4, 2, 64); val intf = InterfaceDescriptor(0, 0, 7, 1, 2, listOf(ep)); val device = DeviceDescriptor(0x04b8, 0x005e, 0, listOf(intf))
    val controller = TransferController(dir)
    fun run(fake: FakeUsbTransport, src: PrintJobSource = source(), cancel: Cancellation = Cancellation(), progress: (Long, Long) -> Unit = { _, _ -> }) = controller.run(src, fake, 100, cancel, progress)
    check(UsbDeviceSelector.matches(device))
    check(!UsbDeviceSelector.matches(device.copy(vendor = 1)) && !UsbDeviceSelector.matches(device.copy(product = 1)))
    check(!UsbDeviceSelector.matches(device.copy(interfaces = emptyList())))
    check(!UsbDeviceSelector.matches(device.copy(interfaces = listOf(intf.copy(endpoints = listOf(ep.copy(address = 0x83)))))))
    fun expect(code: ErrorCode, fake: FakeUsbTransport, src: PrintJobSource = source()) { val r = run(fake, src); check(r.error == code) { "$code: $r" }; check(fake.writes == 0) }
    expect(ErrorCode.DEVICE, FakeUsbTransport(device.copy(vendor = 1)))
    expect(ErrorCode.DEVICE, FakeUsbTransport(device.copy(interfaces = emptyList())))
    expect(ErrorCode.DEVICE, FakeUsbTransport(device.copy(interfaces = listOf(intf.copy(endpoints = listOf(ep.copy(address = 0x83)))))))
    expect(ErrorCode.PERMISSION, FakeUsbTransport(device, permission = false))
    expect(ErrorCode.OPEN, FakeUsbTransport(device, openOk = false))
    FakeUsbTransport(device, claimOk = false).also { expect(ErrorCode.CLAIM, it); check(it.closed == 1 && it.released == 0 && it.opened == 1) }
    FakeUsbTransport(device).also { val r = run(it); check(r.success && r.bytes == data.size.toLong() && it.output.toByteArray().contentEquals(data)); check(it.released == 1 && it.closed == 1); check(it.writes == 103) }
    FakeUsbTransport(device, scripted = mutableListOf(1, 7, 100)).also { val r = run(it); check(r.success && it.output.toByteArray().contentEquals(data)); check(it.released == 1 && it.closed == 1) }
    FakeUsbTransport(device, scripted = mutableListOf(0)).also { val r = run(it); check(r.error == ErrorCode.TIMEOUT && it.writes == 1 && it.closed == 1 && it.released == 1) }
    FakeUsbTransport(device, scripted = mutableListOf(-1)).also { val r = run(it); check(r.error == ErrorCode.WRITE && it.writes == 1 && it.opened == 1 && it.closed == 1) }
    FakeUsbTransport(device).also { f -> val r = run(f, progress = { _, _ -> f.isConnected = false }); check(r.error == ErrorCode.DISCONNECTED && r.bytes > 0 && f.released == 1 && f.closed == 1 && f.writes == 1) }
    FakeUsbTransport(device).also { f -> val c = Cancellation(); val r = run(f, cancel = c, progress = { _, _ -> c.cancel() }); check(r.error == ErrorCode.CANCELLED && r.bytes > 0 && f.released == 1 && f.closed == 1 && f.writes == 1) }
    expect(ErrorCode.INVALID_JOB, FakeUsbTransport(device), source(data.copyOf(data.size - 1)))
    expect(ErrorCode.INVALID_JOB, FakeUsbTransport(device), source(meta = JobMetadata(data.size.toLong(), "0".repeat(64))))
    val simulatedPhysical = object : UsbTransport {
        override val physical = true
        var closes = 0
        override fun connected() = true
        override fun open() {}
        override fun write(buffer: ByteArray, offset: Int, length: Int, timeoutMs: Int) = -1
        override fun close() { closes++ }
    }
    val uncertain = controller.run(source(), simulatedPhysical, 100)
    check(uncertain.error == ErrorCode.WRITE && uncertain.physicalOutcomeUncertain && simulatedPhysical.closes == 1 && uncertain.calls == 1)
    val entered = CountDownLatch(1); val resume = CountDownLatch(1)
    val blocking = object : PrintJobSource { override val metadata = JobMetadata(data.size.toLong(), sha); override fun open(): java.io.InputStream { entered.countDown(); check(resume.await(5, TimeUnit.SECONDS)); return ByteArrayInputStream(data) } }
    var first: TransferResult? = null
    val thread = Thread { first = run(FakeUsbTransport(device), blocking) }; thread.start(); check(entered.await(5, TimeUnit.SECONDS))
    val second = TransferController(dir).run(source(), FakeUsbTransport(device), 100); check(second.error == ErrorCode.BUSY)
    resume.countDown(); thread.join(); check(first!!.success)
    check(dir.listFiles()?.isEmpty() == true)
    val used = Runtime.getRuntime().totalMemory() - Runtime.getRuntime().freeMemory()
    println("PASS: selección, VID/PID, permiso, interfaz, endpoint, open, claim, escritura íntegra/parcial, timeout, negativo, desconexión, cancelación, concurrencia, limpieza, truncado, hash, sin reintento y bytes exactos")
    println("Datos sintéticos: ${data.size} bytes SHA-256=$sha")
    println("Tiempo total host ms=${(System.nanoTime()-started)/1_000_000}; heap usado al inicio=$startMem y final=$used bytes (muestras JVM, no pico)")
}
