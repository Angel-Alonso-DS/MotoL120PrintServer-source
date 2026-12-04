// SPDX-License-Identifier: GPL-3.0-or-later
package org.motoprint.e1b

import android.app.Activity
import android.os.Bundle
import android.os.Debug
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import java.io.File
import java.io.FileOutputStream
import java.security.MessageDigest
import java.util.zip.ZipInputStream
import java.util.concurrent.atomic.AtomicBoolean

class MainActivity : Activity() {
    companion object { private val busy = AtomicBoolean(false) }
    private external fun nativeInitialize(path: String): String
    private external fun nativeGenerate(pattern: String, output: String): String
    private lateinit var display: TextView
    private lateinit var button: Button
    private var nativeLoaded = false
    private val patternHash = "354c67972425dfc690da99d4f534b56f048c04fc73be3aeb506bc1d9fa4adb69"

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        display = TextView(this).apply { text = "E1-B listo. Los resultados quedan en almacenamiento privado."; setPadding(16, 16, 16, 16) }
        button = Button(this).apply { text = "Ejecutar diagnóstico"; setOnClickListener { startDiagnostics() } }
        val layout = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; addView(button); addView(ScrollView(this@MainActivity).apply { addView(this@MainActivity.display) }) }
        setContentView(layout)
        try { System.loadLibrary("gutenprint"); System.loadLibrary("e1b"); nativeLoaded = true }
        catch (e: Throwable) { display.text = "Carga nativa falló: $e"; button.isEnabled = false }
    }

    private fun sha(bytes: ByteArray) = MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it.toInt() and 255) }
    private fun sha(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().buffered().use { stream ->
            val buffer = ByteArray(32768)
            while (true) { val n = stream.read(buffer); if (n < 0) break; digest.update(buffer, 0, n) }
        }
        return digest.digest().joinToString("") { "%02x".format(it.toInt() and 255) }
    }
    private fun prepareXml(): File {
        val manifest = assets.open("xml-manifest.tsv").use { it.readBytes() }
        check(sha(manifest) == BuildData.XML_MANIFEST_SHA256) { "Manifiesto XML alterado" }
        val expected = linkedMapOf<String, String>()
        manifest.toString(Charsets.UTF_8).lineSequence().filter { it.isNotBlank() }.forEach {
            val fields = it.split('\t'); check(fields.size == 2 && fields[1].matches(Regex("[0-9a-f]{64}")))
            check(expected.put(fields[0], fields[1]) == null) { "Ruta XML duplicada" }
        }
        check(expected.isNotEmpty()) { "Manifiesto XML vacío" }
        val root = File(filesDir, "gutenprint-5.3.5-xml")
        if (root.exists()) {
            check(root.isDirectory)
            val actual = root.walkTopDown().filter { it.isFile }.map { it.relativeTo(root).invariantSeparatorsPath }.toSet()
            check(actual == expected.keys && expected.all { (name, hash) ->
                val f = File(root, name)
                f.canonicalPath.startsWith(root.canonicalPath + File.separator) && f.isFile && sha(f) == hash
            }) { "XML privados no coinciden con manifiesto" }
            return root
        }
        val stage = File(filesDir, "xml-staging-${System.nanoTime()}")
        check(stage.mkdir()) { "No se pudo crear directorio XML temporal" }
        try {
            val seen = mutableSetOf<String>()
            ZipInputStream(assets.open("xml.zip")).use { zip ->
                while (true) {
                    val entry = zip.nextEntry ?: break
                    check(!entry.isDirectory && expected.containsKey(entry.name) && seen.add(entry.name)) { "Entrada XML inesperada" }
                    val dest = File(stage, entry.name)
                    check(dest.canonicalPath.startsWith(stage.canonicalPath + File.separator)) { "Ruta XML inválida" }
                    check(dest.parentFile!!.isDirectory || dest.parentFile!!.mkdirs())
                    FileOutputStream(dest).use { output -> zip.copyTo(output) }
                    check(sha(dest) == expected[entry.name]) { "Hash XML inválido: ${entry.name}" }
                    zip.closeEntry()
                }
            }
            check(seen == expected.keys) { "Faltan archivos XML" }
            check(stage.renameTo(root)) { "No se pudo finalizar XML" }
            return root
        } finally { if (stage.exists()) stage.deleteRecursively() }
    }
    private fun preparePattern(): File {
        val bytes = assets.open("l120.pattern").use { it.readBytes() }
        check(sha(bytes) == patternHash) { "Patrón E0 alterado" }
        return File(filesDir, "e0-l120.pattern").apply { writeBytes(bytes) }
    }
    private fun startDiagnostics() {
        if (!nativeLoaded || !busy.compareAndSet(false, true)) return
        button.isEnabled = false
        display.text = "Preparando recursos y ejecutando dos trabajos locales…"
        Thread {
            val report = StringBuilder()
            try {
                val root = prepareXml(); val pattern = preparePattern()
                val initial = nativeInitialize(root.absolutePath)
                report.append("XML verificados: ").append(root.name).append('\n').append(initial).append('\n')
                check(initial.startsWith("init=0 driver=escp2-l120")) { "Inicialización o registro falló" }
                for (number in 1..2) {
                    val tmp = File(filesDir, "e1b-$number.tmp")
                    val target = File(filesDir, "e1b-$number.prn")
                    if (tmp.exists()) check(tmp.delete())
                    val before = Debug.getNativeHeapAllocatedSize()
                    val result = nativeGenerate(pattern.absolutePath, tmp.absolutePath)
                    val after = Debug.getNativeHeapAllocatedSize()
                    report.append("Ejecución $number: ").append(result).append(" native_heap_before=").append(before).append(" native_heap_after=").append(after).append('\n')
                    check(result.startsWith("rc=0 io=0 ") && tmp.isFile && tmp.length() > 0) { "Generación falló" }
                    val reported = Regex("(?:^| )bytes=([0-9]+)").find(result)?.groupValues?.get(1)?.toLongOrNull()
                    check(reported == tmp.length()) { "Conteo de salida inconsistente" }
                    val hash = sha(tmp); val bytes = tmp.length()
                    if (target.exists()) check(target.delete())
                    check(tmp.renameTo(target)) { "No se pudo finalizar archivo" }
                    report.append("archivo=").append(target.name).append(" bytes=").append(bytes).append(" sha256=").append(hash).append('\n')
                }
                report.append("Resultados locales; no se transmitió nada.")
            } catch (e: Throwable) { report.append("ERROR: ").append(e.toString()) }
            busy.set(false)
            runOnUiThread { display.text = report.toString(); button.isEnabled = true }
        }.start()
    }
}
