// SPDX-License-Identifier: GPL-3.0-or-later
package org.motoprint.e5c

import java.io.File
import java.nio.ByteBuffer
import kotlin.concurrent.thread

/** Host check of the JNI layer. Arguments: library, XML directory, RGB file, width, height, output directory. */
fun main(args: Array<String>) {
    System.load(args[0])
    check(NativeRender.init(args[1]) == 0)
    val rgb = args[2]; val width = args[3].toInt(); val height = args[4].toInt()
    val out = File(args[5])
    val max = 32L * 1024 * 1024
    val good = File(out, "jni.prn")
    val result = NativeRender.render(rgb, width, height, 1, good.path, max)
    check(result.code == 0 && result.bytes == good.length() && result.bytes > 0) { "$result" }
    val kept = good.readBytes()
    fun refused(name: String, code: Int, block: (String) -> NativeRender.Result) {
        val target = File(out, "$name.prn")
        val r = block(target.path)
        check(r.code == code && !target.exists() && r.message.isNotEmpty()) { "$name $r" }
    }
    // Codes of render_core.h.
    refused("dimensions", 4) { NativeRender.render(rgb, width, height + 1, 1, it, max) }
    refused("missing", 4) { NativeRender.render("$rgb.absent", width, height, 1, it, max) }
    refused("orientation", 2) { NativeRender.render(rgb, width, height, 9, it, max) }
    refused("nolimit", 2) { NativeRender.render(rgb, width, height, 1, it, 0) }
    refused("limit", 6) { NativeRender.render(rgb, width, height, 6, it, 1000) }
    check(NativeRender.render(rgb, width, height, 1, good.path, max).code == 5 && good.readBytes().contentEquals(kept))
    println("N04 JNI on the host: renders, never overwrites and leaves no output on failure PASS")

    // A vertical camera photo as the phone stores it: 3264x2448, to be shown with orientation 6.
    val large = File(out, "large.rgb")
    large.outputStream().buffered().use { o ->
        val row = ByteArray(3264 * 3)
        for (y in 0 until 2448) { for (x in row.indices) row[x] = (x / 3 + y + (x % 3) * 85).toByte(); o.write(row) }
    }
    val prn = File(out, "large.prn")
    fun timed(cancel: ByteBuffer?): Pair<NativeRender.Result, Long> {
        val started = System.nanoTime()
        val r = NativeRender.render(large.path, 3264, 2448, 6, prn.path, max, cancel)
        return r to (System.nanoTime() - started) / 1_000_000
    }
    val (whole, fullMs) = timed(ByteBuffer.allocateDirect(1))
    check(whole.code == 0) { "$whole" }
    check(prn.delete())
    check(NativeRender.render(large.path, 3264, 2448, 6, prn.path, max, ByteBuffer.allocate(1)).code == 2 && !prn.exists())
    val raised = ByteBuffer.allocateDirect(1).apply { put(0, 1) }
    check(timed(raised).first.code == 4 && !prn.exists())
    val flag = ByteBuffer.allocateDirect(1)
    var raisedAt = 0L
    var written = 0L
    val canceller = thread { Thread.sleep(fullMs / 3); written = prn.length(); raisedAt = System.nanoTime(); flag.put(0, 1) }
    val r = NativeRender.render(large.path, 3264, 2448, 6, prn.path, max, flag)
    val after = (System.nanoTime() - raisedAt) / 1_000_000
    canceller.join()
    check(r.code == 4) { "$r" }
    check(!prn.exists() && written > 0 && after < 2_000) { "$r written=$written after=$after" }
    println("N06 JNI cancel in the middle of a render: full=${fullMs}ms, stopped ${after}ms after the flag, no file PASS")
}
