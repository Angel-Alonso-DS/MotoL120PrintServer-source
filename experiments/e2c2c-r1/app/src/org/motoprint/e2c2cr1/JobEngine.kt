// SPDX-License-Identifier: GPL-3.0-or-later
package org.motoprint.e2c2cr1

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbManager
import android.net.Uri
import android.os.Build
import android.os.SystemClock
import org.motoprint.e2c1.*
import org.motoprint.e2c2a.*
import java.io.File
import java.security.MessageDigest
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID

/** Process-local owner. Only application context is retained; no Activity, View or callback. */
class JobEngine private constructor(context: Context) {
    companion object {
        const val SIZE = 1_674_316L
        const val HASH = "75ffab7b9ae9d990d1d108f6c8ca5d1ba1a87aa6afd7dcfde6236736cbad355e"
        @Volatile private var instance: JobEngine? = null
        fun get(context: Context): JobEngine = instance ?: synchronized(this) { instance ?: JobEngine(context.applicationContext).also { instance = it } }
    }
    private val app = context.applicationContext
    val usb = app.getSystemService(Context.USB_SERVICE) as UsbManager
    private val prefs = app.getSharedPreferences("one-shot", Context.MODE_PRIVATE)
    private val jobFile get() = File(app.filesDir, "e1b.prn")
    private val reportFile get() = File(app.filesDir, "informe.txt")
    @Volatile private var running = false
    @Volatile private var importing = false
    @Volatile private var token: Cancellation? = null
    @Volatile private var recoveryFailure = false
    @Volatile private var disconnected = false
    @Volatile private var activeDevice: UsbDevice? = null
    private val store = object : ReservationStore {
        override fun reserved() = prefs.getBoolean("used", false)
        override fun reserve(jobId: String) = synchronized(this@JobEngine) {
            if (reserved()) false else prefs.edit().putBoolean("used", true).putString("job", jobId).putString("state", "CONFIRMADO").commit()
        }
    }
    private val gate = OneShot(store)
    private val detach = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            if (intent?.action != UsbManager.ACTION_USB_DEVICE_DETACHED || !running) return
            @Suppress("DEPRECATION") val detached = intent.getParcelableExtra<UsbDevice>(UsbManager.EXTRA_DEVICE)
            val active = activeDevice
            if (cancelForDetach(active?.deviceName, active?.deviceId, detached?.deviceName, detached?.deviceId)) {
                disconnected = true; token?.cancel()
                log(if (detached == null || active == null) "Desconexión USB sin identidad comprobable; cancelación preventiva" else "Desconexión del dispositivo objetivo; cancelación solicitada")
            } else log("Desconexión USB de otro dispositivo; trabajo sin cambios")
        }
    }
    init {
        val previous = prefs.getString("state", "SIN_TRABAJO") ?: "SIN_TRABAJO"
        val recovered = recoverState(previous, false)
        if (recovered != previous) {
            if (!prefs.edit().putString("state", recovered).putString("error", "PROCESO_INTERRUMPIDO").commit()) { recoveryFailure = true; log("Error persistiendo recuperación; no se reintenta") }
            log("Recuperación: resultado físico incierto; últimos aceptados=${prefs.getLong("accepted", 0)} llamadas=${prefs.getInt("calls", 0)}; no se reintenta")
        }
        val f = IntentFilter(UsbManager.ACTION_USB_DEVICE_DETACHED)
        if (Build.VERSION.SDK_INT >= 33) app.registerReceiver(detach, f, Context.RECEIVER_NOT_EXPORTED) else @Suppress("DEPRECATION") app.registerReceiver(detach, f)
    }
    private fun now() = SimpleDateFormat("yyyy-MM-dd HH:mm:ss Z", Locale.ROOT).format(Date())
    fun log(message: String) { try { synchronized(this) { reportFile.appendText("${now()} $message\n", Charsets.UTF_8) } } catch (_: Exception) { } }
    fun report() = try { synchronized(this) { if (reportFile.exists()) reportFile.readText(Charsets.UTF_8) else "" } } catch (e: Exception) { "Informe no disponible: ${e.javaClass.simpleName}" }
    fun display(): String = "Estado=${if (recoveryFailure) "INTERRUMPIDO_RESULTADO_INCIERTO (persistencia falló)" else prefs.getString("state", "SIN_TRABAJO")} trabajo=${prefs.getString("job", "-")} leídos=${prefs.getLong("read", 0)} aceptados=${prefs.getLong("accepted", 0)}/$SIZE llamadas=${prefs.getInt("calls", 0)} error=${prefs.getString("error", "-")} activo=$running reserva=${store.reserved()}\n\n" + report()
    fun isBusy() = running || importing
    fun reserved() = store.reserved()
    fun jobPresent() = jobFile.isFile
    fun cancel() { token?.cancel(); log("Cancelación solicitada por usuario") }
    fun target(verbose: Boolean): UsbDevice? {
        val matches = usb.deviceList.values.filter { it.vendorId == 0x04b8 && it.productId == 0x005e }
        if (matches.size != 1) { if (verbose) log("Se requiere una única Epson 04B8:005E; encontradas=${matches.size}"); return null }
        val d = matches.single()
        if ((d.deviceClass != 0 && d.deviceClass != 7) || d.configurationCount != 1) { if (verbose) log("Clase o número de configuraciones incorrecto"); return null }
        val cfg = d.getConfiguration(0)
        if (cfg.id != 1) { if (verbose) log("Configuración id incorrecto=${cfg.id}"); return null }
        val matching = (0 until cfg.interfaceCount).map { cfg.getInterface(it) }.filter { i -> i.id == 0 && i.alternateSetting == 0 && i.interfaceClass == 7 && i.interfaceSubclass == 1 && i.interfaceProtocol == 2 && (0 until i.endpointCount).count { j -> i.getEndpoint(j).let { it.address == 4 && it.type == 2 && it.maxPacketSize == 64 } } == 1 }
        if (matching.size != 1) { if (verbose) log("Interfaz o endpoint incorrecto/ambiguo"); return null }
        if (verbose) log("Epson 04B8:005E config única id=1 interfaz=0 alterna=0 clase=7/1/2 OUT=04 BULK/64 permiso=${usb.hasPermission(d)}; estado activo no expuesto")
        return d
    }
    private fun digest(file: File): Pair<Long, String> {
        val md = MessageDigest.getInstance("SHA-256"); var count = 0L
        file.inputStream().use { input -> val b = ByteArray(16384); while (true) { val n = input.read(b); if (n == -1) break; check(n > 0); count += n; check(count <= SIZE); md.update(b, 0, n) } }
        return Pair(count, md.digest().joinToString("") { "%02x".format(Locale.ROOT, it.toInt() and 255) })
    }
    @Synchronized fun importFile(uri: Uri) {
        if (isBusy() || reserved()) { log("Ocupado o intento consumido"); return }
        importing = true; log("Importación solicitada")
        val worker = Thread {
            var temp: File? = null
            try {
                val t = File.createTempFile("import-", ".tmp", app.filesDir); temp = t; var count = 0L
                (app.contentResolver.openInputStream(uri) ?: error("Fuente no disponible")).use { input -> t.outputStream().use { out -> val b = ByteArray(16384); while (true) { val n = input.read(b); if (n == -1) break; check(n > 0); count += n; check(count <= SIZE); out.write(b, 0, n) } } }
                check(digest(t) == Pair(SIZE, HASH)) { "Longitud o SHA-256 incorrectos" }
                check(t.renameTo(jobFile)) { "No se pudo guardar" }
                check(prefs.edit().putString("state", "PREPARADO").commit()) { "No se pudo guardar estado" }
                log("Trabajo PREPARADO bytes=$SIZE SHA-256=$HASH; sin transmisión")
            } catch (e: Exception) { log("Importación SOURCE: ${e.javaClass.simpleName}: ${e.message}") }
            finally { temp?.delete(); importing = false }
        }
        try { worker.start() } catch (e: Exception) { importing = false; log("No se pudo iniciar importación: ${e.javaClass.simpleName}") }
    }
    /** Called only by the positive button after explicit review. */
    @Synchronized fun confirmAndStart(d: UsbDevice): Boolean {
        if (isBusy() || reserved()) return false
        val current = target(false) ?: return false
        if (d.deviceId != current.deviceId || d.deviceName != current.deviceName || !usb.hasPermission(current) || !jobFile.isFile) return false
        val job = UUID.randomUUID().toString()
        if (!gate.confirm(job)) { log("No se pudo persistir reserva; envío bloqueado"); return false }
        val c = Cancellation(); token = c; activeDevice = current; disconnected = false; running = true
        log("Trabajo=$job CONFIRMADO inicio=${now()} versión=0.2-e2c2c-r1 patrón=$SIZE SHA-256=$HASH timeout=5000ms")
        val started = try { gate.execute(job) { Thread { transfer(job, current, c) }.start() } } catch (e: Exception) {
            prefs.edit().putString("state", "TRANSFERENCIA_FALLIDA").putString("error", "WORKER_START:${e.javaClass.simpleName}").commit()
            log("No se pudo iniciar worker: ${e.javaClass.simpleName}; no se reintenta")
            false
        }
        if (!started) { running = false; token = null; activeDevice = null; log("Reserva no ejecutada; no reintentar") }
        return started
    }
    private fun <T> usbCall(code: ErrorCode, name: String, action: () -> T): T = try { action() } catch (e: SecurityException) { throw TransportException(ErrorCode.PERMISSION, "$name: ${e.javaClass.simpleName}: ${e.message}") } catch (e: TransportException) { throw e } catch (e: Exception) { throw TransportException(code, "$name: ${e.javaClass.simpleName}: ${e.message}") }
    private fun transfer(job: String, device: UsbDevice, c: Cancellation) {
        try {
            val apkHash = run { val md = MessageDigest.getInstance("SHA-256"); File(app.applicationInfo.sourceDir).inputStream().use { input -> val b = ByteArray(16384); while (true) { val n = input.read(b); if (n < 0) break; check(n > 0); md.update(b, 0, n) } }; md.digest().joinToString("") { "%02x".format(Locale.ROOT, it.toInt() and 255) } }
            log("Trabajo=$job APK_SHA256=$apkHash")
            val source = object : PrintJobSource { override val metadata = JobMetadata(SIZE, HASH); override fun open() = jobFile.inputStream() }
            val android = AndroidUsbOperations(usb, device)
            var calls = 0; var checkpointBytes = 0L; var checkpointTime = SystemClock.elapsedRealtime()
            val logged = object : UsbOperations by android {
                private var started = false
                override fun connected() = usbCall(ErrorCode.DISCONNECTED, "connected") { android.connected() }
                override fun descriptor() = usbCall(ErrorCode.DEVICE, "descriptor") { android.descriptor() }
                override fun configurationCount() = usbCall(ErrorCode.DEVICE, "configuration") { if (device.configurationCount == 1 && device.getConfiguration(0).id == 1) 1 else 0 }
                override fun permitted() = usbCall(ErrorCode.PERMISSION, "permission") { android.permitted() }
                override fun open() = usbCall(ErrorCode.OPEN, "openDevice") { android.open().also { log("openDevice=$it") } }
                override fun claim(force: Boolean) = usbCall(ErrorCode.CLAIM, "claim") { android.claim(force).also { log("claimInterface(force=false)=$it") } }
                override fun write(buffer: ByteArray, offset: Int, length: Int, timeoutMs: Int): Int {
                    if (!started) { if (!prefs.edit().putString("state", "TRANSFERENCIA_INICIADA").commit()) throw TransportException(ErrorCode.WRITE, "PERSISTENCIA: estado inicial no guardado; sin enviar") ; started = true; log("TRANSFERENCIA_INICIADA; resultado físico puede ser incierto") }
                    calls++; return usbCall(ErrorCode.WRITE, "bulk OUT") { android.write(buffer, offset, length, timeoutMs) }
                }
                override fun release(): Boolean = try { android.release().also { log("releaseInterface=$it") } } catch (e: Exception) { log("releaseInterface falló: ${e.javaClass.simpleName}: ${e.message}"); throw e }
                override fun close() { try { android.close(); log("close ejecutado") } catch (e: Exception) { log("close falló: ${e.javaClass.simpleName}: ${e.message}"); throw e } }
            }
            val result = TransferController(app.cacheDir).run(source, PhysicalUsbTransport(logged), 5000, c) { accepted, total ->
                val time = SystemClock.elapsedRealtime()
                if (accepted - checkpointBytes >= 65536 || time - checkpointTime >= 2000 || accepted == total) {
                    if (!prefs.edit().putLong("accepted", accepted).putInt("calls", calls).commit()) throw TransportException(ErrorCode.WRITE, "PERSISTENCIA: progreso no guardado")
                    checkpointBytes = accepted; checkpointTime = time
                }
            }
            val state = if (result.success) "TRANSFERENCIA_COMPLETADA_IMPRESION_NO_CONFIRMADA" else if (result.physicalOutcomeUncertain) "TRANSFERENCIA_FALLIDA_RESULTADO_INCIERTO" else "TRANSFERENCIA_FALLIDA"
            val resultCategory = if (disconnected && result.error == ErrorCode.CANCELLED) "DISCONNECTED_NOTIFICACION_USB" else category(result.error, result.detail)
            val saved = prefs.edit().putString("state", state).putLong("read", result.bytesRead).putLong("accepted", result.bytes).putInt("calls", result.calls).putString("error", "$resultCategory:${result.error}:${result.detail}").commit()
            if (!saved) log("No se pudo persistir estado final; considerar incierto")
            log("Trabajo=$job estado=$state fin=${now()} categoría=$resultCategory resultado=$result; impresión no confirmada")
        } catch (e: Exception) {
            prefs.edit().putString("state", "TRANSFERENCIA_FALLIDA_RESULTADO_INCIERTO").putString("error", "INDETERMINADO:${e.javaClass.simpleName}:${e.message}").commit()
            log("Trabajo=$job excepción=${e.javaClass.simpleName}: ${e.message}; resultado físico incierto")
        } finally { token = null; activeDevice = null; running = false }
    }
    fun observe(): Boolean {
        if (running || prefs.getString("state", "") != "TRANSFERENCIA_COMPLETADA_IMPRESION_NO_CONFIRMADA") return false
        val ok = prefs.edit().putString("state", "PAGINA_OBSERVADA_USUARIO").commit(); if (ok) log("Página observada por usuario; calidad no evaluada"); return ok
    }
}
