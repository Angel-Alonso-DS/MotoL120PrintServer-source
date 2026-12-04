// SPDX-License-Identifier: GPL-3.0-or-later
package org.motoprint.e2c1
import java.io.File
import java.security.MessageDigest
fun main(args: Array<String>) {
    val file = File(args[0]); val dir = File(args[1]); val input = file.readBytes()
    val expected = "75ffab7b9ae9d990d1d108f6c8ca5d1ba1a87aa6afd7dcfde6236736cbad355e"
    fun sha(b: ByteArray) = MessageDigest.getInstance("SHA-256").digest(b).joinToString("") { "%02x".format(it.toInt() and 255) }
    check(input.size == 1674316 && sha(input) == expected)
    val source = object : PrintJobSource { override val metadata = JobMetadata(1674316, expected); override fun open() = file.inputStream() }
    val device = DeviceDescriptor(0x04b8, 0x005e, 0, listOf(InterfaceDescriptor(0, 0, 7, 1, 2, listOf(Endpoint(4, 2, 64)))))
    for ((label, fake) in listOf("completa" to FakeUsbTransport(device), "parciales" to FakeUsbTransport(device, scripted = mutableListOf(1, 7, 100, 2000)))) {
        val result = TransferController(dir).run(source, fake, 5000)
        val received = fake.output.toByteArray()
        check(result.success && result.bytes == input.size.toLong() && received.contentEquals(input))
        check(fake.opened == 1 && fake.claimed == 1 && fake.released == 1 && fake.closed == 1 && dir.listFiles()!!.isEmpty())
        println("PASS $label bytes=${received.size} sha256=${sha(received)} calls=${result.calls} elapsedMs=${result.elapsedMs} release=${fake.released} close=${fake.closed}")
    }
}
