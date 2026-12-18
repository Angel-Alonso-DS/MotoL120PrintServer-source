// SPDX-License-Identifier: GPL-3.0-or-later
package org.motoprint.e5c

import java.nio.ByteBuffer

/** JNI of libmotoprint. The caller loads the library first. No platform types: the host tests use it too. */
object NativeRender {
    data class Result(val code: Int, val bytes: Long, val message: String)
    /** 0 on success. [dataDirectory] holds Gutenprint's XML tree. */
    fun init(dataDirectory: String): Int = nativeInit(dataDirectory)
    /**
     * [output] must not exist; it is removed again unless the code is 0. Setting the first byte of [cancel], a
     * direct buffer, from any thread aborts the render.
     */
    fun render(rgb: String, width: Int, height: Int, orientation: Int, output: String, maxBytes: Long,
               cancel: ByteBuffer? = null): Result {
        val parts = nativeRender(rgb, width, height, orientation, output, maxBytes, cancel).split("\n", limit = 3)
        return Result(parts[0].toInt(), parts[1].toLong(), parts.getOrElse(2) { "" }.trim())
    }
    private external fun nativeInit(path: String): Int
    private external fun nativeRender(rgb: String, width: Int, height: Int, orientation: Int, output: String, maxBytes: Long,
                                      cancel: ByteBuffer?): String
}
