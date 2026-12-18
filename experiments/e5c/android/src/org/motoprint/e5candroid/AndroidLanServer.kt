// SPDX-License-Identifier: GPL-3.0-or-later
package org.motoprint.e5candroid

import android.app.PendingIntent
import android.content.Context
import org.motoprint.e5bandroid.AndroidLanQueue
import org.motoprint.e5bandroid.AndroidLanQueueFactory
import org.motoprint.e5c.LanServer
import org.motoprint.e5c.NativeRender
import org.motoprint.e5c.Renderer
import java.io.File
import java.io.IOException
import java.security.MessageDigest
import java.util.zip.ZipInputStream

/** Queue, renderer and server wired together. The Activity is the caller's. */
class AndroidLanServer internal constructor(val queue: AndroidLanQueue, val server: LanServer) : AutoCloseable {
    override fun close() {
        server.close()
        queue.close()
    }
}

/** One per process. Call off the main thread: it extracts assets and opens databases. */
object AndroidLanServerFactory {
    /**
     * [onEvent] and [observe] are for a local record; [wrap] lets the caller measure each render;
     * [jobsPerSession] is how many uploads a session accepts.
     */
    fun create(context: Context, permissionIntent: PendingIntent, jobsPerSession: Int, onEvent: (String) -> Unit = {},
               observe: (RenderStats) -> Unit = {}, wrap: (Renderer) -> Renderer = { it }): AndroidLanServer {
        val app = context.applicationContext
        System.loadLibrary("motoprint")
        check(NativeRender.init(GutenprintData.install(app).path) == 0) { "Gutenprint did not initialise" }
        val queue = AndroidLanQueueFactory.create(app, permissionIntent)
        try {
            val work = File(app.noBackupFilesDir, "e5c-work")
            val renderer = wrap(AndroidRenderer(File(work, "render"), observe))
            return AndroidLanServer(queue, LanServer(queue.queue, renderer, File(work, "uploads"),
                jobsPerSession = jobsPerSession, onEvent = onEvent))
        } catch (e: Exception) {
            queue.close()
            throw e
        }
    }
}

/** Gutenprint reads its XML from files: they are extracted from the APK assets and checked against the manifest. */
internal object GutenprintData {
    fun install(context: Context): File {
        val manifest = context.assets.open("gutenprint/xml-manifest.tsv").use { it.readBytes() }
        val expected = String(manifest, Charsets.UTF_8).split('\n').filter { it.isNotEmpty() }
            .associate { it.substringBefore('\t') to it.substringAfter('\t') }
        val directory = File(context.noBackupFilesDir, "gutenprint-" + sha256(manifest).take(16))
        if (expected.all { (name, hash) -> File(directory, name).let { it.isFile && sha256(it.readBytes()) == hash } }) return directory
        directory.deleteRecursively()
        val pending = HashMap(expected)
        ZipInputStream(context.assets.open("gutenprint/xml.zip")).use { zip ->
            while (true) {
                val entry = zip.nextEntry ?: break
                // Only the names of the manifest are written, so no entry can leave the directory.
                val hash = pending.remove(entry.name) ?: throw IOException("unexpected asset entry")
                if (entry.name.startsWith("/") || entry.name.split('/').contains("..")) throw IOException("unsafe asset name")
                val data = zip.readBytes()
                if (sha256(data) != hash) throw IOException("asset does not match the manifest")
                val file = File(directory, entry.name)
                file.parentFile!!.mkdirs()
                file.writeBytes(data)
            }
        }
        if (pending.isNotEmpty()) throw IOException("assets incomplete")
        return directory
    }

    private fun sha256(data: ByteArray) = MessageDigest.getInstance("SHA-256").digest(data).joinToString("") { "%02x".format(it.toInt() and 255) }
}
