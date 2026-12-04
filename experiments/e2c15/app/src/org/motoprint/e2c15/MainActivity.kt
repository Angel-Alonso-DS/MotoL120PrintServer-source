// SPDX-License-Identifier: GPL-3.0-or-later
package org.motoprint.e2c15

import android.app.Activity
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Debug
import android.os.SystemClock
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import org.motoprint.e2c1.*
import java.io.File
import java.security.MessageDigest
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class MainActivity : Activity() {
    private val expected = "75ffab7b9ae9d990d1d108f6c8ca5d1ba1a87aa6afd7dcfde6236736cbad355e"
    private val length = 1_674_316L
    private val sourceFile get() = File(filesDir, "e1b.prn")
    private val reportFile get() = File(filesDir, "e2c15-informe.txt")
    private lateinit var status: TextView
    private var busy = false
    private var exportText = ""
    private val report = StringBuilder()
    private val clock = SimpleDateFormat("yyyy-MM-dd HH:mm:ss Z", Locale.ROOT)
    private fun log(message: String) {
        runOnUiThread {
            report.append(clock.format(Date())).append(" ").append(message).append('\n')
            try { reportFile.writeText(report.toString(), Charsets.UTF_8) }
            catch (e: Exception) { report.append("Error al guardar informe: ${e.javaClass.simpleName}\n") }
            status.text = report.toString()
        }
    }
    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        status = TextView(this).apply { setPadding(16, 16, 16, 16); textSize = 14f }
        if (reportFile.exists()) try { report.append(reportFile.readText(Charsets.UTF_8)) } catch (_: Exception) { }
        val layout = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        fun button(label: String, f: () -> Unit) { layout.addView(Button(this).apply { text = label; setOnClickListener { f() } }) }
        button("Importar archivo E1-B a almacenamiento privado") { chooseFile() }
        button("Ejecutar simulaciones completa y parcial") { runTrials() }
        button("Exportar informe") { exportReport() }
        layout.addView(status)
        setContentView(ScrollView(this).apply { addView(layout) })
        log("E2-C1.5 solo simulación; Android API ${Build.VERSION.SDK_INT}; no hay backend USB físico. Archivo privado presente=${sourceFile.exists()}")
    }
    private fun chooseFile() {
        if (busy) { log("Operación en curso"); return }
        try { @Suppress("DEPRECATION") startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("*/*"), 11) }
        catch (e: Exception) { log("Selector no disponible: ${e.javaClass.simpleName}: ${e.message}") }
    }
    @Deprecated("Android 7 compatible")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (resultCode != RESULT_OK || data?.data == null) return
        if (requestCode == 11) importFile(data.data!!)
        if (requestCode == 12) try {
            (contentResolver.openOutputStream(data.data!!, "wt") ?: error("Destino no disponible")).use { it.write(exportText.toByteArray(Charsets.UTF_8)) }
            log("Informe exportado al destino elegido")
        } catch (e: Exception) { log("Error al exportar: ${e.javaClass.simpleName}: ${e.message}") }
    }
    private fun importFile(uri: Uri) {
        if (busy) { log("Operación en curso"); return }
        busy = true
        log("Importación solicitada; se validarán longitud y SHA-256")
        Thread {
            var temp: File? = null
            try {
                val target = File.createTempFile("e1b-import-", ".tmp", filesDir)
                temp = target
                val digest = MessageDigest.getInstance("SHA-256")
                var count = 0L
                (contentResolver.openInputStream(uri) ?: error("Archivo no disponible")).use { input -> target.outputStream().use { output ->
                    val buffer = ByteArray(16384)
                    while (true) {
                        val n = input.read(buffer)
                        if (n == -1) break
                        check(n > 0) { "Lectura sin progreso" }
                        count += n; check(count <= length) { "Archivo demasiado largo" }
                        digest.update(buffer, 0, n); output.write(buffer, 0, n)
                    }
                } }
                val hash = hex(digest.digest())
                check(count == length && hash == expected) { "Longitud o SHA-256 incorrecto: bytes=$count hash=$hash" }
                check(target.renameTo(sourceFile)) { "No se pudo guardar el archivo privado" }
                log("Importación verificada: bytes=$count SHA-256=$hash")
            } catch (e: Exception) { log("Importación falló: ${e.javaClass.simpleName}: ${e.message}") }
            finally { temp?.delete(); runOnUiThread { busy = false } }
        }.start()
    }
    private fun runTrials() {
        if (busy) { log("Operación en curso"); return }
        if (!sourceFile.isFile) { log("Importe primero el archivo E1-B"); return }
        busy = true
        log("Inicio solicitado: dos pruebas previstas; se detiene ante el primer error")
        Thread {
            try {
                for (partial in listOf(false, true)) {
                    val r = runTrial(partial)
                    if (!r) { log("Secuencia detenida; no hay reintento automático"); break }
                }
            } catch (e: Exception) { log("Error en la secuencia: ${e.javaClass.simpleName}: ${e.message}") }
            finally { runOnUiThread { busy = false } }
        }.start()
    }
    private fun runTrial(partial: Boolean): Boolean {
        val rt = Runtime.getRuntime()
        fun heap() = rt.totalMemory() - rt.freeMemory()
        var peak = heap(); val initial = peak; val nativeBefore = Debug.getNativeHeapAllocatedSize(); val start = SystemClock.elapsedRealtime()
        val source = object : PrintJobSource {
            override val metadata = JobMetadata(length, expected)
            override fun open() = sourceFile.inputStream()
        }
        val desc = DeviceDescriptor(0x04b8, 0x005e, 0, listOf(InterfaceDescriptor(0, 0, 7, 1, 2, listOf(Endpoint(4, 2, 64)))))
        val fake = FakeUsbTransport(desc, scripted = if (partial) mutableListOf(7, 13, 100) else mutableListOf())
        val result = TransferController(cacheDir).run(source, fake, 5000, progress = { _, _ -> peak = maxOf(peak, heap()) })
        val received = fake.output.toByteArray(); peak = maxOf(peak, heap())
        val receivedHash = hex(MessageDigest.getInstance("SHA-256").digest(received))
        val identical = sourceFile.inputStream().use { input ->
            val buffer = ByteArray(16384); var pos = 0; var equal = true
            while (true) {
                val n = input.read(buffer); if (n < 0) break
                if (n == 0 || pos + n > received.size) { equal = false; break }
                for (i in 0 until n) if (buffer[i] != received[pos + i]) { equal = false; break }
                if (!equal) break
                pos += n
            }
            equal && pos == received.size
        }
        val elapsed = SystemClock.elapsedRealtime() - start
        val success = result.success && result.bytes == length && received.size.toLong() == length && receivedHash == expected && identical && fake.opened == 1 && fake.claimed == 1 && fake.released == 1 && fake.closed == 1
        log("Ensayo=${if (partial) "parcial" else "completo"} éxito=$success resultado=$result salida=${received.size} SHA-256=$receivedHash comparación_byte_a_byte=$identical aperturas=${fake.opened} reclamaciones=${fake.claimed} liberaciones=${fake.released} cierres=${fake.closed} duración_total_ms=$elapsed heap_java_inicio=$initial heap_java_máximo_muestreado=$peak heap_java_final=${heap()} heap_nativo_inicio=$nativeBefore heap_nativo_final=${Debug.getNativeHeapAllocatedSize()}")
        return success
    }
    private fun hex(bytes: ByteArray) = bytes.joinToString("") { "%02x".format(Locale.ROOT, it.toInt() and 255) }
    private fun exportReport() {
        if (busy) { log("Espere a que termine la operación antes de exportar"); return }
        exportText = report.toString()
        try { @Suppress("DEPRECATION") startActivityForResult(Intent(Intent.ACTION_CREATE_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("text/plain").putExtra(Intent.EXTRA_TITLE, "moto-e2c15-informe.txt"), 12) }
        catch (e: Exception) { log("No se pudo abrir exportación: ${e.javaClass.simpleName}: ${e.message}") }
    }
}
