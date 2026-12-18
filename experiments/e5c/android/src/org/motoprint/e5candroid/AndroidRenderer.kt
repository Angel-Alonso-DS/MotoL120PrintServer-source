// SPDX-License-Identifier: GPL-3.0-or-later
package org.motoprint.e5candroid

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.BitmapRegionDecoder
import android.graphics.Rect
import android.media.ExifInterface
import android.os.SystemClock
import org.motoprint.e5c.ImageFormat
import org.motoprint.e5c.NativeRender
import org.motoprint.e5c.RenderCancel
import org.motoprint.e5c.RenderException
import org.motoprint.e5c.Renderer
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException

/** What one render took. [code] is the native result, null when the image did not get that far. */
data class RenderStats(val upload: String, val width: Int, val height: Int, val orientation: Int,
                       val decodeMs: Long, val renderMs: Long, val prnBytes: Long, val code: Int?)

/**
 * Decodes an image by strips into a private RGB file, so that the whole bitmap is never in memory, and renders
 * it with the native core according to its EXIF orientation. Needs [NativeRender] loaded and initialised.
 */
class AndroidRenderer(private val workDir: File, private val observe: (RenderStats) -> Unit = {}) : Renderer {
    companion object {
        const val MAX_PIXELS = 50_000_000L
        const val MAX_SIDE = 16_384
        private const val STRIP_BYTES = 8 * 1024 * 1024
    }

    init {
        check(workDir.isDirectory || workDir.mkdirs()) { "work directory unavailable" }
        workDir.listFiles()?.forEach { if (it.name.endsWith(".rgb")) it.delete() } // left by a dead process
    }

    override fun render(image: File, prn: File, maxBytes: Int, cancel: RenderCancel) {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(image.path, bounds)
        val width = bounds.outWidth
        val height = bounds.outHeight
        if (width < 1 || height < 1) throw RenderException("la imagen no se puede leer")
        if (width > MAX_SIDE || height > MAX_SIDE || width.toLong() * height > MAX_PIXELS)
            throw RenderException("imagen de más de 50 megapíxeles")
        val orientation = orientation(image)
        val rgb = File(workDir, "${image.name}.rgb")
        var decodeMs = -1L
        var renderMs = -1L
        var code: Int? = null
        try {
            val started = SystemClock.elapsedRealtime()
            decode(image, rgb, width, height, cancel)
            val decoded = SystemClock.elapsedRealtime()
            decodeMs = decoded - started
            val result = NativeRender.render(rgb.path, width, height, orientation, prn.path, maxBytes.toLong(), cancel.flag)
            renderMs = SystemClock.elapsedRealtime() - decoded
            code = result.code
            if (result.code != 0) throw RenderException("no se pudo generar la impresión (${result.code})")
        } finally {
            rgb.delete()
            observe(RenderStats(image.name, width, height, orientation, decodeMs, renderMs, prn.length(), code))
        }
    }

    /** ExifInterface only sees JPEG files: on Android 7 it logs warnings for a PNG. */
    private fun orientation(image: File): Int {
        val start = ByteArray(8)
        val read = FileInputStream(image).use { it.read(start) }
        return ImageFormat.orientation(start.copyOf(maxOf(0, read))) {
            FileInputStream(image).use { ExifInterface(it).getAttributeInt(ExifInterface.TAG_ORIENTATION, 1) }
        }
    }

    private fun decode(image: File, rgb: File, width: Int, height: Int, cancel: RenderCancel) {
        // Explicitly nullable: the platform may return null, and that must reach the check below.
        val created: BitmapRegionDecoder? = try { BitmapRegionDecoder.newInstance(image.path, false) }
            catch (e: IOException) { throw RenderException("formato de imagen no admitido") }
        val decoder: BitmapRegionDecoder = created ?: throw RenderException("formato de imagen no admitido")
        try {
            val strip = maxOf(1, STRIP_BYTES / (width * 4))
            val options = BitmapFactory.Options().apply { inPreferredConfig = Bitmap.Config.ARGB_8888 }
            val pixels = IntArray(width)
            val row = ByteArray(width * 3)
            FileOutputStream(rgb).buffered(65_536).use { out ->
                var top = 0
                while (top < height) {
                    if (cancel.cancelled) throw RenderException("cancelado")
                    val rows = minOf(strip, height - top)
                    val bitmap = decoder.decodeRegion(Rect(0, top, width, top + rows), options)
                        ?: throw RenderException("la imagen está dañada")
                    try {
                        if (bitmap.width != width || bitmap.height != rows) throw RenderException("la imagen está dañada")
                        for (y in 0 until rows) {
                            bitmap.getPixels(pixels, 0, width, 0, y, width, 1)
                            for (x in 0 until width) {
                                // Transparency over white paper.
                                val p = pixels[x]
                                val alpha = p ushr 24
                                for (c in 0..2) {
                                    val value = (p shr (16 - 8 * c)) and 255
                                    row[3 * x + c] = ((value * alpha + 255 * (255 - alpha) + 127) / 255).toByte()
                                }
                            }
                            out.write(row)
                        }
                    } finally {
                        bitmap.recycle()
                    }
                    top += rows
                }
            }
        } finally {
            decoder.recycle()
        }
    }
}
