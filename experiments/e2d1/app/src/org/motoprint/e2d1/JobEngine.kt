// SPDX-License-Identifier: GPL-3.0-or-later
package org.motoprint.e2d1

import android.content.Context
import android.net.Uri
import android.os.SystemClock
import org.motoprint.e2c1.*
import org.motoprint.e2c2cr1.OneShot
import org.motoprint.e2c2cr1.ReservationStore
import org.motoprint.e2c2cr1.recoverState
import java.io.File
import java.security.MessageDigest
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID

/** Simulation adaptation of R1 JobEngine; retains only application context. */
class JobEngine private constructor(context: Context) {
    companion object {
        const val SIZE = 1_674_316L
        const val HASH = "75ffab7b9ae9d990d1d108f6c8ca5d1ba1a87aa6afd7dcfde6236736cbad355e"
        @Volatile private var instance: JobEngine? = null
        fun get(c: Context): JobEngine = instance ?: synchronized(this) { instance ?: JobEngine(c.applicationContext).also { instance = it } }
    }
    private val app = context.applicationContext
    private val permission = SimulatedPermission()
    private val prefs = app.getSharedPreferences("one-shot", Context.MODE_PRIVATE)
    private val jobFile get() = File(app.filesDir, "e1b.prn")
    private val reportFile get() = File(app.filesDir, "informe.txt")
    @Volatile private var running = false
    @Volatile private var importing = false
    @Volatile private var token: Cancellation? = null
    @Volatile private var recoveryFailure = false
    private val store = object : ReservationStore {
        override fun reserved() = prefs.getBoolean("used", false)
        override fun reserve(jobId: String) = synchronized(this@JobEngine) {
            if (reserved() || profile() == "PERSISTENCIA_FALLIDA") false
            else prefs.edit().putBoolean("used", true).putString("job", jobId).putString("state", "CONFIRMADO").commit()
        }
    }
    private val gate = OneShot(store)
    init {
        val prior = prefs.getString("state", "SIN_ARCHIVO") ?: "SIN_ARCHIVO"
        val recovered = recoverState(prior, false)
        if (recovered != prior) {
            if (!prefs.edit().putString("state", recovered).putString("error", "PROCESO_INTERRUMPIDO").commit()) recoveryFailure = true
            log("Recuperación tras terminación: resultado simulado incierto; no se reintenta; aceptados=${prefs.getLong("accepted", 0)} llamadas=${prefs.getInt("calls", 0)} duración_muestreada_ms=${prefs.getLong("elapsed", 0)} heap_máximo_muestreado=${prefs.getLong("heapMax", 0)}")
        }
        log("Proceso de SIMULACIÓN iniciado; estado inicial=${if (recoveryFailure) "INTERRUMPIDO_RESULTADO_INCIERTO" else recovered}; fakeRuns=${prefs.getInt("runs", 0)}")
    }
    private fun now() = SimpleDateFormat("yyyy-MM-dd HH:mm:ss Z", Locale.ROOT).format(Date())
    fun log(message: String) { try { synchronized(this) { reportFile.appendText("${now()} $message\n", Charsets.UTF_8) } } catch (_: Exception) { } }
    fun report() = try { synchronized(this) { if (reportFile.exists()) reportFile.readText(Charsets.UTF_8) else "" } } catch (e: Exception) { "Informe no disponible: ${e.javaClass.simpleName}" }
    fun profile() = prefs.getString("profile", "COMPLETO_LENTO") ?: "COMPLETO_LENTO"
    fun reserved() = store.reserved()
    fun permissionGranted() = permission.granted
    @Synchronized fun setPermission(value: Boolean) { if (!isBusy() && !reserved()) { permission.granted = value; log("Permiso SIMULADO=$value; no inicia simulación") } }
    fun isBusy() = running || importing
    fun hasFile() = jobFile.isFile
    fun display(): String = "SOLO SIMULACIÓN — NO USB FÍSICO\nEstado=${if (recoveryFailure) "INTERRUMPIDO_RESULTADO_INCIERTO (persistencia falló)" else prefs.getString("state", "SIN_ARCHIVO")}\nPermiso simulado=${permissionGranted()}\nPerfil=${profile()} trabajo=${prefs.getString("job", "-")} aceptados=${prefs.getLong("accepted", 0)}/$SIZE llamadas=${prefs.getInt("calls", 0)} fakeRuns=${prefs.getInt("runs", 0)} error=${prefs.getString("error", "-")} activo=$running reserva=${reserved()}\n\n" + report()
    fun setProfile(value: String): Boolean {
        if (isBusy() || reserved() || value !in listOf("COMPLETO_LENTO", "PARCIAL_LENTO", "ERROR_EN_ESCRITURA", "DESCONEXION", "PAUSA_TRAS_RESERVA", "PERSISTENCIA_FALLIDA")) return false
        val ok = prefs.edit().putString("profile", value).commit(); if (ok) log("Perfil seleccionado: $value"); return ok
    }
    fun cancel() { token?.cancel(); log("Cancelación de simulación solicitada por usuario") }
    private fun digest(file: File): Pair<Long, String> {
        val md = MessageDigest.getInstance("SHA-256"); var count = 0L
        file.inputStream().use { input -> val b = ByteArray(16384); while (true) { val n = input.read(b); if (n == -1) break; check(n > 0); count += n; check(count <= SIZE); md.update(b, 0, n) } }
        return Pair(count, md.digest().joinToString("") { "%02x".format(Locale.ROOT, it.toInt() and 255) })
    }
    @Synchronized fun importFile(uri: Uri) {
        if (isBusy() || reserved()) { log("Importación bloqueada: ocupado o intento consumido"); return }
        importing = true; log("Importación solicitada")
        val worker = Thread {
            var temp: File? = null
            try {
                val t = File.createTempFile("import-", ".tmp", app.filesDir); temp = t; var count = 0L
                (app.contentResolver.openInputStream(uri) ?: error("Fuente no disponible")).use { input -> t.outputStream().use { out -> val b = ByteArray(16384); while (true) { val n = input.read(b); if (n == -1) break; check(n > 0); count += n; check(count <= SIZE); out.write(b, 0, n) } } }
                check(digest(t) == Pair(SIZE, HASH)) { "Longitud o SHA-256 incorrectos" }
                check(t.renameTo(jobFile)) { "No se pudo guardar" }
                check(prefs.edit().putString("state", "PREPARADO").commit()) { "No se pudo guardar estado" }
                log("PREPARADO bytes=$SIZE SHA-256=$HASH; sin simulación iniciada")
            } catch (e: Exception) { log("Importación SOURCE: ${e.javaClass.simpleName}: ${e.message}") }
            finally { temp?.delete(); importing = false }
        }
        try { worker.start() } catch (e: Exception) { importing = false; log("No se pudo iniciar importación: ${e.javaClass.simpleName}") }
    }
    @Synchronized fun confirmAndStart(): Boolean {
        if (isBusy() || reserved() || !hasFile() || !permission.granted) { log("Inicio bloqueado: permiso simulado denegado u otra precondición"); return false }
        val job = UUID.randomUUID().toString(); val selected = profile()
        if (!gate.confirm(job)) { log("Confirmación no reservada: error de persistencia simulado o real; fakeRuns=${prefs.getInt("runs", 0)}"); return false }
        val c = Cancellation(); token = c; running = true
        log("Trabajo=$job CONFIRMADO antes de crear worker; perfil=$selected; tamaño=$SIZE SHA-256=$HASH")
        val started = try { gate.execute(job) { Thread {
            if (selected == "PAUSA_TRAS_RESERVA") { log("Pausa diagnóstica 30 s tras reserva; fake aún no abierto"); Thread.sleep(30000) }
            simulate(job, selected, c)
        }.start() } } catch (e: Exception) {
            prefs.edit().putString("state", "TRANSFERENCIA_FALLIDA").putString("error", "WORKER_START:${e.javaClass.simpleName}").commit()
            log("Worker no arrancó; no reintentar: ${e.javaClass.simpleName}"); false
        }
        if (!started) { running = false; token = null }
        return started
    }
    private fun simulate(job: String, selected: String, c: Cancellation) {
        val rt = Runtime.getRuntime(); fun heap() = rt.totalMemory() - rt.freeMemory()
        val initialHeap = heap(); var sampledMax = initialHeap; val start = SystemClock.elapsedRealtime()
        try {
            val source = object : PrintJobSource { override val metadata = JobMetadata(SIZE, HASH); override fun open() = jobFile.inputStream() }
            var checkpoint = 0L; var checkpointTime = SystemClock.elapsedRealtime()
            lateinit var wrapper: ProfiledFake
            wrapper = ProfiledFake(selected, { Thread.sleep(it) }, {
                check(prefs.edit().putInt("runs", prefs.getInt("runs", 0) + 1).commit()) { "No se pudo guardar fakeRuns" }
                log("FakeUsbTransport apertura solicitada; fakeRuns=${prefs.getInt("runs", 0)}")
            }, {
                if (!prefs.edit().putString("state", "TRANSFERENCIA_INICIADA").commit()) throw TransportException(ErrorCode.WRITE, "PERSISTENCIA: estado no guardado")
                log("SIMULACIÓN INICIADA")
            }, { log("Fake release=${wrapper.fake.released} close=${wrapper.fake.closed}") })
            val fake = wrapper.fake
            val result = TransferController(app.cacheDir).run(source, wrapper, 5000, c) { accepted, total ->
                sampledMax = maxOf(sampledMax, heap()); val now = SystemClock.elapsedRealtime()
                if (accepted - checkpoint >= 65536 || now - checkpointTime >= 2000 || accepted == total) {
                    if (!prefs.edit().putLong("accepted", accepted).putInt("calls", wrapper.writes).putLong("elapsed", now - start).putLong("heapMax", sampledMax).commit()) throw TransportException(ErrorCode.WRITE, "PERSISTENCIA: progreso no guardado")
                    checkpoint = accepted; checkpointTime = now
                }
            }
            val output = fake.output.toByteArray(); sampledMax = maxOf(sampledMax, heap())
            val outputHash = MessageDigest.getInstance("SHA-256").digest(output).joinToString("") { "%02x".format(Locale.ROOT, it.toInt() and 255) }
            val identical = result.success && output.size.toLong() == SIZE && outputHash == HASH && jobFile.inputStream().use { input ->
                val b = ByteArray(16384); var pos = 0; var equal = true
                while (true) { val n = input.read(b); if (n == -1) break; if (n <= 0 || pos + n > output.size) { equal = false; break }; for (i in 0 until n) if (b[i] != output[pos+i]) { equal = false; break }; if (!equal) break; pos += n }; equal && pos == output.size
            }
            val success = result.success && identical && fake.released == 1 && fake.closed == 1
            val state = if (success) "SIMULACION_COMPLETADA" else if (result.calls > 0) "SIMULACION_FALLIDA_RESULTADO_INCIERTO" else "SIMULACION_FALLIDA"
            val elapsed = SystemClock.elapsedRealtime() - start
            val saved = prefs.edit().putString("state", state).putLong("read", result.bytesRead).putLong("accepted", result.bytes).putInt("calls", result.calls).putLong("elapsed", elapsed).putLong("heapMax", sampledMax).putString("error", "${result.error}:${result.detail}").commit()
            if (!saved) log("No se pudo persistir estado final; considerar incierto")
            log("Trabajo=$job estado=$state resultado=$result bytesSalida=${output.size} SHA-256=$outputHash comparación_byte_a_byte=$identical fakeRuns=${prefs.getInt("runs", 0)} duración_ms=$elapsed heap_inicio=$initialHeap heap_máximo_muestreado=$sampledMax heap_final=${heap()} (muestras, no pico) NO HAY USB FÍSICO")
        } catch (e: Exception) {
            prefs.edit().putString("state", "SIMULACION_FALLIDA_RESULTADO_INCIERTO").putString("error", "${e.javaClass.simpleName}:${e.message}").commit()
            log("Trabajo=$job fallo=${e.javaClass.simpleName}: ${e.message}; sin reintento")
        } finally { token = null; running = false }
    }
}
