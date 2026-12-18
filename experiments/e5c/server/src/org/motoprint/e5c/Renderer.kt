// SPDX-License-Identifier: GPL-3.0-or-later
package org.motoprint.e5c

import java.io.File
import java.io.IOException
import java.nio.ByteBuffer

/** The message is shown to the client that uploaded the image: keep paths and internals out of it. */
class RenderException(message: String) : Exception(message)

/** Set once, from any thread, to abandon a render. A direct buffer, so that native code can read it. */
class RenderCancel {
    val flag: ByteBuffer = ByteBuffer.allocateDirect(1)
    fun cancel() { flag.put(0, 1) }
    val cancelled: Boolean get() = flag.get(0) != 0.toByte()
}

/** What the signature at the start of an image file says it is. */
object ImageFormat {
    private fun begins(start: ByteArray, size: Long, vararg signature: Int) =
        size >= signature.size && start.size >= signature.size && signature.indices.all { start[it] == signature[it].toByte() }
    fun isJpeg(start: ByteArray, size: Long = start.size.toLong()) = begins(start, size, 0xff, 0xd8, 0xff)
    fun isPng(start: ByteArray, size: Long = start.size.toLong()) = begins(start, size, 0x89, 0x50, 0x4e, 0x47, 0x0d, 0x0a, 0x1a, 0x0a)

    /**
     * The EXIF orientation to apply to a file that starts with [start]. Only a JPEG is asked, with [readTag]:
     * anything else is 1, as is a tag that cannot be read or is out of range.
     */
    fun orientation(start: ByteArray, readTag: () -> Int): Int {
        if (!isJpeg(start)) return 1
        val value = try { readTag() } catch (e: IOException) { 1 }
        return if (value in 1..8) value else 1
    }
}

interface Renderer {
    /**
     * Turns a JPEG or PNG file into a PRN of profile L120-LETTER-STANDARD-PHOTO at [prn], which does not exist,
     * of at most [maxBytes]. Called from a single thread. Once [cancel] is set it stops soon, throwing and
     * leaving no file of its own.
     */
    fun render(image: File, prn: File, maxBytes: Int, cancel: RenderCancel)
}
