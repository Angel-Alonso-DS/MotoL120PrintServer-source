// SPDX-License-Identifier: GPL-3.0-or-later
package org.motoprint.e2c2c

import android.app.Activity
import android.app.AlertDialog
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbManager
import android.os.Build
import android.os.Bundle
import android.os.SystemClock
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import org.motoprint.e2c1.*
import org.motoprint.e2c2a.*
import java.io.File
import java.security.MessageDigest
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID

class MainActivity : Activity() {
    companion object {
        private val reservationLock = Any()
        @Volatile private var runningInProcess = false
        @Volatile private var cancellation: Cancellation? = null
    }
    private val expected = "75ffab7b9ae9d990d1d108f6c8ca5d1ba1a87aa6afd7dcfde6236736cbad355e"
    private val size = 1_674_316L
    private val actionPermission = "org.motoprint.e2c2c.USB_PERMISSION"
    private val jobFile get() = File(filesDir, "e1b.prn")
    private val reportFile get() = File(filesDir, "informe.txt")
    private val prefs by lazy { getSharedPreferences("one-shot", MODE_PRIVATE) }
    private val store by lazy { object : ReservationStore {
        override fun reserved() = prefs.getBoolean("used", false)
        override fun reserve(jobId: String) = synchronized(reservationLock) {
            if (reserved()) false else prefs.edit().putBoolean("used", true).putString("job", jobId).putString("state", "CONFIRMADO").commit()
        }
    } }
    private val gate by lazy { OneShot(store) }
    private lateinit var usb: UsbManager
    private lateinit var status: TextView
    @Volatile private var busy = false
    private var exportText = ""
    private val clock = SimpleDateFormat("yyyy-MM-dd HH:mm:ss Z", Locale.ROOT)
    private val receiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            when (intent?.action) {
                actionPermission -> log("Resultado de permiso Android; confirmado al consultar dispositivo: ${target(false)?.let { usb.hasPermission(it) } ?: false}")
                UsbManager.ACTION_USB_DEVICE_DETACHED -> { cancellation?.cancel(); log("Desconexión USB notificada; cancelación solicitada, no reintentar") }
            }
        }
    }
    private fun now() = synchronized(clock) { clock.format(Date()) }
    private fun log(message: String) {
        val line = "${now()} $message\n"
        try { synchronized(this) { reportFile.appendText(line, Charsets.UTF_8) } } catch (_: Exception) { }
        runOnUiThread { status.append(line) }
    }
    private fun persist(state: String): Boolean = prefs.edit().putString("state", state).commit()
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        usb = getSystemService(Context.USB_SERVICE) as UsbManager
        status = TextView(this).apply { setPadding(16, 16, 16, 16) }
        val layout = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        fun button(label: String, action: () -> Unit) { layout.addView(Button(this).apply { text = label; setOnClickListener { action() } }) }
        button("Identificar Epson") { identify() }
        button("Solicitar permiso USB") { permission() }
        button("Importar patrón E1-B") { chooseFile() }
        button("Revisar trabajo y confirmar transmisión única") { review() }
        button("Cancelar operación") { cancellation?.cancel(); log("Cancelación solicitada por usuario") }
        button("Registrar observación de página") { observe() }
        button("Exportar informe") { exportReport() }
        layout.addView(status); setContentView(ScrollView(this).apply { addView(layout) })
        val prior = prefs.getString("state", "SIN_TRABAJO") ?: "SIN_TRABAJO"
        if (!runningInProcess && (prior == "CONFIRMADO" || prior == "TRANSFERENCIA_INICIADA")) {
            persist("INTERRUMPIDO_RESULTADO_INCIERTO")
            log("Proceso anterior interrumpido: resultado físico incierto; reintento bloqueado; última muestra aceptados=${prefs.getLong("accepted", 0)} llamadas=${prefs.getInt("calls", 0)}")
        }
        log("E2-C2C experimental; API ${Build.VERSION.SDK_INT}; estado=${prefs.getString("state", "SIN_TRABAJO")}; reserva=${store.reserved()}")
    }
    override fun onStart() {
        super.onStart(); val f = IntentFilter().apply { addAction(actionPermission); addAction(UsbManager.ACTION_USB_DEVICE_DETACHED) }
        if (Build.VERSION.SDK_INT >= 33) registerReceiver(receiver, f, Context.RECEIVER_NOT_EXPORTED) else @Suppress("DEPRECATION") registerReceiver(receiver, f)
    }
    override fun onStop() { unregisterReceiver(receiver); super.onStop() }
    private fun target(verbose: Boolean): UsbDevice? {
        val matches = usb.deviceList.values.filter { it.vendorId == 0x04b8 && it.productId == 0x005e }
        if (matches.size != 1) { if (verbose) log("Se requiere una única Epson 04B8:005E; encontradas=${matches.size}"); return null }
        val d = matches.single()
        if ((d.deviceClass != 0 && d.deviceClass != 7) || d.configurationCount != 1) { if (verbose) log("Clase o número de configuraciones no compatible"); return null }
        val cfg = d.getConfiguration(0)
        if (cfg.id != 1) { if (verbose) log("ID de configuración inesperado=${cfg.id}"); return null }
        val matching = (0 until cfg.interfaceCount).map { cfg.getInterface(it) }.filter { i ->
            i.id == 0 && i.alternateSetting == 0 && i.interfaceClass == 7 && i.interfaceSubclass == 1 && i.interfaceProtocol == 2 && (0 until i.endpointCount).count { j -> i.getEndpoint(j).let { it.address == 4 && it.type == 2 && it.maxPacketSize == 64 } } == 1
        }
        if (matching.size != 1) { if (verbose) log("Interfaz o endpoint OUT incorrecto/ambiguo"); return null }
        if (verbose) log("Epson VID=04B8 PID=005E configuración id=1 única interfaz=0 alterna=0 clase=7/1/2 endpoint=04 BULK/64; permiso=${usb.hasPermission(d)}. Configuración activa no expuesta.")
        return d
    }
    private fun identify() { try { target(true) } catch (e: Exception) { log("Identificación falló: ${e.javaClass.simpleName}: ${e.message}") } }
    private fun permission() {
        if (busy || store.reserved()) { log("Operación ocupada o ya consumida"); return }
        try {
            val d = target(true) ?: return
            if (usb.hasPermission(d)) { log("Permiso USB ya concedido"); return }
            val flags = PendingIntent.FLAG_UPDATE_CURRENT or if (Build.VERSION.SDK_INT >= 31) PendingIntent.FLAG_MUTABLE else 0
            usb.requestPermission(d, PendingIntent.getBroadcast(this, d.deviceId, Intent(actionPermission).setPackage(packageName), flags))
            log("Permiso USB solicitado; no se inicia transmisión")
        } catch (e: Exception) { log("Permiso falló: ${e.javaClass.simpleName}: ${e.message}") }
    }
    private fun chooseFile() {
        if (busy || store.reserved()) { log("Operación ocupada o ya consumida"); return }
        try { @Suppress("DEPRECATION") startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("*/*"), 1) }
        catch (e: Exception) { log("Selector no disponible: ${e.javaClass.simpleName}") }
    }
    @Deprecated("Android 7 compatible")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (resultCode != RESULT_OK || data?.data == null) return
        if (requestCode == 1) importFile(data.data!!)
        if (requestCode == 2) try {
            writeReport({ contentResolver.openOutputStream(data.data!!, "wt") }, exportText); log("Informe exportado")
        } catch (e: Exception) { log("Exportación falló: ${e.javaClass.simpleName}: ${e.message}") }
    }
    private fun hash(f: File): Pair<Long, String> {
        val digest = MessageDigest.getInstance("SHA-256"); var count = 0L
        f.inputStream().use { input -> val b = ByteArray(16384); while (true) { val n = input.read(b); if (n == -1) break; check(n > 0); count += n; check(count <= size); digest.update(b, 0, n) } }
        return Pair(count, digest.digest().joinToString("") { "%02x".format(Locale.ROOT, it.toInt() and 255) })
    }
    private fun importFile(uri: android.net.Uri) {
        if (busy || store.reserved()) return
        busy = true; log("Importación E1-B solicitada")
        Thread {
            var temp: File? = null
            try {
                val t = File.createTempFile("import-", ".tmp", filesDir); temp = t; var count = 0L
                (contentResolver.openInputStream(uri) ?: error("Fuente no disponible")).use { input -> t.outputStream().use { out ->
                    val b = ByteArray(16384); while (true) { val n = input.read(b); if (n == -1) break; check(n > 0); count += n; check(count <= size); out.write(b, 0, n) }
                } }
                check(hash(t) == Pair(size, expected)) { "Longitud o SHA-256 no coinciden" }
                check(t.renameTo(jobFile)) { "No se pudo guardar" }; check(persist("PREPARADO")) { "No se pudo guardar estado" }
                log("Trabajo PREPARADO bytes=$size SHA-256=$expected; sin apertura ni transmisión USB")
            } catch (e: Exception) { log("Importación rechazada: ${e.javaClass.simpleName}: ${e.message}") }
            finally { temp?.delete(); busy = false }
        }.start()
    }
    private fun review() {
        if (busy || store.reserved()) { log("Ocupado o intento único ya consumido; no se reintenta"); return }
        val device = try { target(true) } catch (e: Exception) { log("Identificación falló: ${e.javaClass.simpleName}"); null } ?: return
        if (!usb.hasPermission(device) || !jobFile.isFile) { log("Falta permiso USB o patrón importado"); return }
        val message = "Una sola transmisión física a Epson 04B8:005E, configuración 1, interfaz 0, endpoint OUT 04. Patrón E1-B: $size bytes, SHA-256 $expected. La transmisión completa no confirma impresión. No habrá reintentos."
        AlertDialog.Builder(this).setTitle("Confirmar transmisión física única").setMessage(message).setNegativeButton("Cancelar", null).setPositiveButton("Confirmo enviar una vez") { _, _ ->
            val current = try { target(true) } catch (_: Exception) { null }
            if (busy || current == null || current.deviceName != device.deviceName || current.deviceId != device.deviceId || !usb.hasPermission(current)) { log("Condiciones USB cambiaron; sin transmisión"); return@setPositiveButton }
            val job = UUID.randomUUID().toString()
            if (!gate.confirm(job)) { log("No se pudo reservar intento único; sin transmisión"); return@setPositiveButton }
            busy = true
            runningInProcess = true
            val token = Cancellation(); cancellation = token
            log("Trabajo=$job CONFIRMADO; inicio=${now()}; versión=0.1-e2c2c-prep patrón=$size SHA-256=$expected timeout_ms=5000")
            gate.execute(job) { Thread { transfer(job, current, token) }.start() }
        }.show()
    }
    private fun transfer(job: String, device: UsbDevice, token: Cancellation) {
        try {
            val apkHash = run { val md = MessageDigest.getInstance("SHA-256"); File(applicationInfo.sourceDir).inputStream().use { input -> val b = ByteArray(16384); while (true) { val n = input.read(b); if (n < 0) break; check(n > 0); md.update(b, 0, n) } }; md.digest().joinToString("") { "%02x".format(Locale.ROOT, it.toInt() and 255) } }
            log("Trabajo=$job APK_SHA256=$apkHash")
            val source = object : PrintJobSource { override val metadata = JobMetadata(size, expected); override fun open() = jobFile.inputStream() }
            val android = AndroidUsbOperations(usb, device)
            var calls = 0
            var checkpointBytes = 0L
            var checkpointTime = SystemClock.elapsedRealtime()
            val logged = object : UsbOperations by android {
                private var started = false
                override fun configurationCount(): Int = if (device.configurationCount == 1 && device.getConfiguration(0).id == 1) 1 else 0
                override fun open(): Boolean { val v = android.open(); log("openDevice=$v"); return v }
                override fun claim(force: Boolean): Boolean { val v = android.claim(force); log("claimInterface(force=false)=$v"); return v }
                override fun write(buffer: ByteArray, offset: Int, length: Int, timeoutMs: Int): Int {
                    if (!started) { check(persist("TRANSFERENCIA_INICIADA")) { "No se pudo guardar estado; envío abortado" }; started = true; log("TRANSFERENCIA_INICIADA; resultado físico puede ser incierto") }
                    calls++
                    return android.write(buffer, offset, length, timeoutMs)
                }
                override fun release(): Boolean { try { val v = android.release(); log("releaseInterface=$v"); return v } catch (e: Exception) { log("releaseInterface falló: ${e.javaClass.simpleName}"); throw e } }
                override fun close() { try { android.close(); log("close ejecutado") } catch (e: Exception) { log("close falló: ${e.javaClass.simpleName}"); throw e } }
            }
            val result = TransferController(cacheDir).run(source, PhysicalUsbTransport(logged), 5000, token) { accepted, total ->
                val time = SystemClock.elapsedRealtime()
                if (accepted - checkpointBytes >= 65536 || time - checkpointTime >= 2000 || accepted == total) {
                    check(prefs.edit().putLong("accepted", accepted).putInt("calls", calls).commit()) { "No se pudo guardar progreso" }
                    checkpointBytes = accepted; checkpointTime = time
                }
                runOnUiThread { status.text = "Trabajo $job: aceptados $accepted / $total bytes. Impresión física no confirmada." }
            }
            val state = if (result.success) "TRANSFERENCIA_COMPLETADA_IMPRESION_NO_CONFIRMADA" else if (result.physicalOutcomeUncertain) "TRANSFERENCIA_FALLIDA_RESULTADO_INCIERTO" else "TRANSFERENCIA_FALLIDA"
            if (!persist(state)) log("No se pudo persistir estado final; conservar resultado y considerar incierto")
            log("Trabajo=$job estado=$state fin=${now()} resultado=$result; transmisión completa no confirma página")
        } catch (e: Exception) { persist("TRANSFERENCIA_FALLIDA_RESULTADO_INCIERTO"); log("Trabajo=$job excepción=${e.javaClass.simpleName}: ${e.message}; resultado físico incierto") }
        finally { cancellation = null; runningInProcess = false; busy = false }
    }
    private fun observe() {
        if (busy || runningInProcess || prefs.getString("state", "") != "TRANSFERENCIA_COMPLETADA_IMPRESION_NO_CONFIRMADA") { log("Observación solo disponible tras transferencia completa") ; return }
        AlertDialog.Builder(this).setTitle("Observación física").setMessage("¿Observaste físicamente una página impresa? Esto registra tu observación, no comprueba calidad ni color.").setNegativeButton("No confirmar", null).setPositiveButton("Sí, observé una página") { _, _ -> if (persist("PAGINA_OBSERVADA_USUARIO")) log("Página observada y confirmada por usuario; calidad no evaluada") }.show()
    }
    private fun exportReport() {
        if (busy || runningInProcess) { log("Espere el resultado antes de exportar"); return }
        try { exportText = if (reportFile.exists()) reportFile.readText(Charsets.UTF_8) else "Sin informe"; @Suppress("DEPRECATION") startActivityForResult(Intent(Intent.ACTION_CREATE_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("text/plain").putExtra(Intent.EXTRA_TITLE, "moto-e2c2c-informe.txt"), 2) }
        catch (e: Exception) { log("Exportación no disponible: ${e.javaClass.simpleName}: ${e.message}") }
    }
}
