// SPDX-License-Identifier: GPL-3.0-or-later
package org.motoprint.e5c.app

import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import android.os.Debug
import org.motoprint.e5c.RenderCancel
import org.motoprint.e5c.Renderer
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.concurrent.thread

/** The current battery broadcast, read without registering a receiver. */
internal fun battery(context: Context): String {
    val state = context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED)) ?: return "battery=unknown"
    fun value(name: String) = state.getIntExtra(name, -1)
    val scale = value(BatteryManager.EXTRA_SCALE)
    val percent = if (scale > 0) 100 * value(BatteryManager.EXTRA_LEVEL) / scale else -1
    return "battery_percent=$percent plugged=${value(BatteryManager.EXTRA_PLUGGED)} status=${value(BatteryManager.EXTRA_STATUS)}" +
        " temperature_decidegC=${value(BatteryManager.EXTRA_TEMPERATURE)} millivolts=${value(BatteryManager.EXTRA_VOLTAGE)}"
}

/**
 * Records, for each render, the peak Java and native heap seen by sampling every [PERIOD_MS] (a shorter spike
 * can be missed), the process's peak resident size since it started, and the battery.
 */
internal class MeteredRenderer(private val context: Context, private val inner: Renderer,
                               private val record: (String) -> Unit) : Renderer {
    private companion object { const val PERIOD_MS = 25L }

    override fun render(image: File, prn: File, maxBytes: Int, cancel: RenderCancel) {
        val done = AtomicBoolean(false)
        var java = 0L
        var native = 0L
        fun sample() {
            val runtime = Runtime.getRuntime()
            java = maxOf(java, runtime.totalMemory() - runtime.freeMemory())
            native = maxOf(native, Debug.getNativeHeapAllocatedSize())
        }
        sample()
        val sampler = thread(isDaemon = true, name = "memory") { while (!done.get()) { sample(); Thread.sleep(PERIOD_MS) } }
        try {
            inner.render(image, prn, maxBytes, cancel)
        } finally {
            done.set(true)
            sampler.join()
            sample()
            record("JOB upload=${image.name} java_peak_bytes=$java native_peak_bytes=$native" +
                " process_peak_rss_kb=${peakResident()} ${battery(context)}")
        }
    }

    private fun peakResident(): Long = try {
        File("/proc/self/status").readLines().first { it.startsWith("VmHWM:") }.filter { it.isDigit() }.toLong()
    } catch (e: Exception) { -1 }
}
