// SPDX-License-Identifier: GPL-3.0-or-later
package org.motoprint.e2c2c

import org.motoprint.e2c1.*
import org.motoprint.e2c2a.*
import java.io.ByteArrayOutputStream
import java.io.File
import java.security.MessageDigest

private class Store2 : ReservationStore { private var used = false; override fun reserved() = used; override fun reserve(jobId: String): Boolean { if (used) return false; used = true; return true } }
private class FakeOps : UsbOperations {
    val output = ByteArrayOutputStream(); var opens = 0; var released = 0; var closed = 0
    override fun connected() = true
    override fun configurationCount() = 1
    override fun descriptor() = DeviceDescriptor(0x04b8, 0x005e, 0, listOf(InterfaceDescriptor(0,0,7,1,2,listOf(Endpoint(4,2,64)))))
    override fun permitted() = true
    override fun open(): Boolean { opens++; return true }
    override fun claim(force: Boolean): Boolean { check(!force); return true }
    override fun write(buffer: ByteArray, offset: Int, length: Int, timeoutMs: Int): Int { val n = minOf(10000, length); output.write(buffer, offset, n); return n }
    override fun release(): Boolean { released++; return true }
    override fun close() { closed++ }
}
fun main(args: Array<String>) {
    val file = File(args[0]); val data = file.readBytes(); val dir = File(args[1])
    val expected = "75ffab7b9ae9d990d1d108f6c8ca5d1ba1a87aa6afd7dcfde6236736cbad355e"
    check(data.size == 1674316 && MessageDigest.getInstance("SHA-256").digest(data).joinToString("") { "%02x".format(it.toInt() and 255) } == expected)
    val source = object : PrintJobSource { override val metadata = JobMetadata(1674316, expected); override fun open() = file.inputStream() }
    val gate = OneShot(Store2()); val ops = FakeOps(); var result: TransferResult? = null
    val action = { result = TransferController(dir).run(source, PhysicalUsbTransport(ops), 100) }
    check(!gate.execute("job", action)); check(ops.opens == 0 && ops.output.size() == 0)
    check(gate.confirm("job")); check(gate.execute("job", action)); check(result!!.success && ops.output.toByteArray().contentEquals(data) && ops.released == 1 && ops.closed == 1)
    check(!gate.execute("job", action) && !gate.confirm("again") && ops.opens == 1)
    println("PASS sin confirmación cero aperturas; tras confirmación fake parcial bytes=${ops.output.size()} idénticos, release/close=1; sin reintento")
}
