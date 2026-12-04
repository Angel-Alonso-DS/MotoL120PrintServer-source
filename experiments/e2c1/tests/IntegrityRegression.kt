// SPDX-License-Identifier: GPL-3.0-or-later
package org.motoprint.e2c1

import java.io.ByteArrayInputStream
import java.io.File
import java.io.InputStream
import java.security.MessageDigest
import java.util.concurrent.CountDownLatch
import java.util.concurrent.atomic.AtomicBoolean

fun main(args: Array<String>) {
    val dir = File(args[0]); val runtime = Runtime.getRuntime()
    val initialHeap = runtime.totalMemory() - runtime.freeMemory()
    var sampledPeak = initialHeap
    fun sample() { sampledPeak = maxOf(sampledPeak, runtime.totalMemory() - runtime.freeMemory()) }
    val data = if (args.size > 1) File(args[1]).readBytes() else ByteArray(1_674_316) { (it * 31 + 17).toByte() }
    fun sha(bytes: ByteArray) = MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it.toInt() and 255) }
    val hash = sha(data)
    if (args.size > 1) check(data.size == 1_674_316 && hash == "75ffab7b9ae9d990d1d108f6c8ca5d1ba1a87aa6afd7dcfde6236736cbad355e")
    val meta = JobMetadata(data.size.toLong(), hash)
    val device = DeviceDescriptor(0x04b8, 0x005e, 0, listOf(InterfaceDescriptor(0, 0, 7, 1, 2, listOf(Endpoint(4, 2, 64)))))
    fun source(bytes: ByteArray = data, m: JobMetadata = meta) = object : PrintJobSource { override val metadata = m; override fun open(): InputStream = ByteArrayInputStream(bytes) }
    fun fake() = FakeUsbTransport(device, scripted = mutableListOf(7, 13, 100))
    fun rejected(src: PrintJobSource, expected: ErrorCode = ErrorCode.INVALID_JOB) {
        val f = fake(); val r = TransferController(dir).run(src, f, 100)
        check(!r.success && r.error == expected && f.opened == 0 && f.writes == 0 && dir.listFiles()!!.isEmpty()) { r }
    }
    rejected(source(data.copyOf(data.size - 1)))
    rejected(source(data.copyOf().apply { this[0] = (this[0].toInt() xor 1).toByte() }))
    rejected(source(m = JobMetadata(data.size.toLong(), "0".repeat(64))))
    rejected(source(m = JobMetadata(TransferController.MAX_JOB_BYTES.toLong() + 1, hash)))
    val noProgress = object : PrintJobSource { override val metadata = meta; override fun open() = object : InputStream() { override fun read() = 0; override fun read(b: ByteArray, off: Int, len: Int) = 0 } }
    rejected(noProgress, ErrorCode.SOURCE)
    println("PASS límite, truncamiento, corrupción, hash incorrecto y lectura sin progreso antes de abrir")

    // Source can retain its read buffer and expose an external backing array.
    val external = data.copyOf(); var retained: ByteArray? = null; var sourceOpens = 0
    val hostileSource = object : PrintJobSource {
        override val metadata = meta
        override fun open(): InputStream {
            sourceOpens++
            return object : ByteArrayInputStream(external) {
                override fun read(b: ByteArray, off: Int, len: Int): Int { retained = b; return super.read(b, off, len) }
            }
        }
    }
    val underlying = fake(); var previous: ByteArray? = null
    val transport = object : UsbTransport by underlying {
        override fun open() { underlying.open(); external.fill(0); retained!!.fill(0) }
        override fun write(buffer: ByteArray, offset: Int, length: Int, timeoutMs: Int): Int {
            previous?.fill(0) // mutate a buffer already returned by a previous call
            check(length <= 16384); val n = underlying.write(buffer, offset, length, timeoutMs); previous = buffer; sample(); return n
        }
    }
    val complete = TransferController(dir).run(hostileSource, transport, 100)
    check(complete.success && complete.bytes == data.size.toLong() && sourceOpens == 1 && underlying.output.toByteArray().contentEquals(data) && underlying.released == 1 && underlying.closed == 1) { complete }
    println("PASS fuente y buffer externo modificados después de validar; salida exacta, parciales, fuente abierta una vez")

    val shared = data.copyOf(); var exposed: ByteArray? = null
    val concurrentSource = object : PrintJobSource {
        override val metadata = meta
        override fun open(): InputStream = object : ByteArrayInputStream(shared) {
            override fun read(b: ByteArray, off: Int, len: Int): Int { exposed = b; return super.read(b, off, len) }
        }
    }
    val concurrentFake = fake(); val running = AtomicBoolean(true); val began = CountDownLatch(1)
    lateinit var attacker: Thread
    val concurrentTransport = object : UsbTransport by concurrentFake {
        override fun open() {
            concurrentFake.open()
            attacker = Thread { began.countDown(); while (running.get()) { shared.fill(1); exposed!!.fill(2) } }
            attacker.start(); began.await()
        }
        override fun close() { running.set(false); attacker.join(); concurrentFake.close() }
    }
    val concurrentResult = TransferController(dir).run(concurrentSource, concurrentTransport, 100)
    check(concurrentResult.success && concurrentFake.output.toByteArray().contentEquals(data) && concurrentFake.released == 1 && concurrentFake.closed == 1) { concurrentResult }
    println("PASS mutaciones concurrentes de fuente y buffer expuesto: bytes exactos")

    // A transport changing its current buffer is a contract violation and is not reported as success.
    val broken = fake()
    val mutating = object : UsbTransport by broken {
        override val physical = true
        override fun write(buffer: ByteArray, offset: Int, length: Int, timeoutMs: Int): Int {
            val n = broken.write(buffer, offset, length, timeoutMs); buffer[offset] = (buffer[offset].toInt() xor 1).toByte(); return n
        }
    }
    val result = TransferController(dir).run(source(), mutating, 100)
    check(!result.success && result.error == ErrorCode.WRITE && result.bytes == 7L && result.calls == 1 && result.physicalOutcomeUncertain && broken.released == 1 && broken.closed == 1) { result }
    println("PASS mutación del buffer dentro de write: fallo e incertidumbre, sin reintento")

    // Modify a disposable on-disk source after validation, before any write.
    val copy = File.createTempFile("e1b-source-", ".fixture", dir.parentFile)
    try {
        copy.writeBytes(data)
        var opens = 0
        val fileSource = object : PrintJobSource { override val metadata = meta; override fun open(): InputStream { opens++; return copy.inputStream() } }
        val f = fake()
        val altering = object : UsbTransport by f { override fun open() { f.open(); copy.writeBytes(byteArrayOf(1, 2, 3)) } }
        val r = TransferController(dir).run(fileSource, altering, 100)
        check(r.success && opens == 1 && f.output.toByteArray().contentEquals(data) && f.released == 1 && f.closed == 1) { r }
        println("PASS archivo original descartable truncado tras validar: salida coincide con snapshot")
        copy.writeBytes(data); opens = 0
        val f2 = fake(); var altered = false
        val r2 = TransferController(dir).run(fileSource, f2, 100, progress = { _, _ -> if (!altered) { copy.writeBytes(byteArrayOf(4)); altered = true } })
        check(r2.success && altered && opens == 1 && f2.output.toByteArray().contentEquals(data) && f2.released == 1 && f2.closed == 1) { r2 }
        println("PASS archivo descartable modificado durante transferencia: salida coincide con snapshot")
    } finally { check(copy.delete()) }
    val f = FakeUsbTransport(device, scripted = mutableListOf(13, -1))
    val physical = object : UsbTransport by f { override val physical = true }
    val failure = TransferController(dir).run(source(), physical, 100)
    check(failure.error == ErrorCode.WRITE && failure.bytes == 13L && failure.calls == 2 && failure.physicalOutcomeUncertain && f.opened == 1 && f.released == 1 && f.closed == 1)
    check(dir.listFiles()!!.isEmpty())
    sample()
    println("PASS fallo parcial: aceptados=${failure.bytes}, llamadas=${failure.calls}, sin reintento, incierto=${failure.physicalOutcomeUncertain}")
    println("PASS snapshot de memoria bytes=${data.size}, sha256=$hash")
    println("Heap JVM host muestreado inicio=$initialHeap máximo_observado=$sampledPeak bytes (no pico real ni medida Android)")
}
