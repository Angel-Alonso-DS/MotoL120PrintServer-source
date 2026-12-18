// SPDX-License-Identifier: GPL-3.0-or-later
package org.motoprint.e5c.app

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.net.wifi.WifiManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import org.motoprint.e2p4.UsbPermissionRequester
import org.motoprint.e5c.PairingCode
import org.motoprint.e5candroid.AndroidLanServer
import org.motoprint.e5candroid.AndroidLanServerFactory
import java.util.concurrent.Executors

/** Each variant is its own package. */
internal fun permissionAction(context: Context) = "${context.packageName}.USB_PERMISSION"

internal data class JobRow(val text: String, val reviewJob: String?)
internal data class ClientRow(val text: String, val revokeClient: String?)
internal data class Snapshot(val message: String = "Preparando…", val address: String? = null, val ready: Boolean = false,
                             val jobs: List<JobRow> = emptyList(), val clients: List<ClientRow> = emptyList(),
                             /** A job is being sent, which may outlast the session. */
                             val sending: Boolean = false)

/**
 * Process-wide session: survives Activity recreation, not process death. The server, the databases and their
 * queries run on one background thread; the public fields are read by the interface thread.
 */
internal object SessionHolder {
    private val control = Executors.newSingleThreadExecutor()
    private val main = Handler(Looper.getMainLooper())
    @Volatile private var lan: AndroidLanServer? = null // written on the control thread
    private var log: EventLog? = null             // set once on the control thread
    private var awaitingPermission = false        // control thread only
    private var address: String? = null           // control thread only
    private var message = "Preparando…"           // control thread only
    @Volatile var snapshot = Snapshot(); private set
    @Volatile var code: String? = null; private set
    @Volatile var codeDeadline = 0L; private set
    var listener: (() -> Unit)? = null            // interface thread only

    /** False once the code was used, voided or expired. */
    val codeActive: Boolean get() = lan?.server?.pairingActive == true

    private fun record(event: String) { log?.record(event) }

    private fun run(block: () -> Unit) {
        control.execute {
            try { block() } catch (e: Throwable) {
                message = "BLOQUEADO: ${e.javaClass.simpleName}: ${e.message}"
                try { record("ERROR ${e.javaClass.name}: ${e.message}") } catch (_: Exception) {}
            }
            publish()
        }
    }

    private fun publish() {
        val current = lan
        var jobs = emptyList<JobRow>()
        var clients = emptyList<ClientRow>()
        var sending = false
        try {
            if (current != null) {
                val labels = current.queue.queue.clients()
                clients = labels.map { c ->
                    ClientRow("${c.clientId.take(8)} ${c.label} — ${if (c.active) "ACTIVO" else "REVOCADO"}", c.clientId.takeIf { c.active })
                }
                val recent = current.queue.queue.recentJobs()
                sending = recent.any { it.state == "RESERVED" || it.state == "STARTED" }
                jobs = current.server.unqueued().asReversed().map { (id, state) -> JobRow("subida ${id.take(8)} — $state", null) } +
                    recent.map { job ->
                        val review = job.state == "UNCERTAIN" && !job.acknowledged
                        val detail = (if (job.acknowledged) " (revisado)" else "") + (job.error?.let { "\n$it" } ?: "")
                        JobRow("trabajo ${job.jobId.take(8)} — ${job.state}$detail", job.jobId.takeIf { review })
                    }
            }
        } catch (e: Exception) { message = "BLOQUEADO: ${e.javaClass.simpleName}: ${e.message}" }
        snapshot = Snapshot(message, address, current != null, jobs, clients, sending)
        main.post { listener?.invoke() }
    }

    fun refresh() = run {}

    /** At the first screen: loads the library, extracts and checks the XML assets and opens the databases. */
    fun prepare(context: Context) {
        val app = context.applicationContext
        run {
            if (lan != null) return@run
            if (log == null) log = EventLog(app)
            record("APP_PREPARE ${battery(app)}")
            val flags = PendingIntent.FLAG_UPDATE_CURRENT or (if (Build.VERSION.SDK_INT >= 31) PendingIntent.FLAG_MUTABLE else 0)
            val intent = PendingIntent.getBroadcast(app, 0, Intent(permissionAction(app)).setPackage(app.packageName), flags)
            lan = AndroidLanServerFactory.create(app, intent, Variant.JOBS_PER_SESSION,
                onEvent = { record(it) },
                observe = { s ->
                    record("RENDERED upload=${s.upload} width=${s.width} height=${s.height} orientation=${s.orientation}" +
                        " decode_ms=${s.decodeMs} render_ms=${s.renderMs} prn_bytes=${s.prnBytes} native_code=${s.code}")
                },
                wrap = { MeteredRenderer(app, it) { line -> record(line) } })
            record("APP_READY")
            message = Variant.READY
        }
    }

    /** [deviceKeys] are the attached Epson L120; the permission request selects with the queue's own selector. */
    fun start(context: Context, deviceKeys: List<String>) {
        val app = context.applicationContext
        run {
            val current = lan ?: return@run
            record("START_REQUESTED l120=${deviceKeys.size} ${battery(app)}")
            if (address != null) { message = "La sesión ya está iniciada."; return@run }
            if (wifiAddress(app) == null) { message = "Sin Wi-Fi: conecta el teléfono a la red."; record("START_REFUSED no wifi"); return@run }
            if (deviceKeys.size != 1) { message = "Se necesita exactamente una L120 conectada (hay ${deviceKeys.size})."; return@run }
            awaitingPermission = true
            val outcome = current.queue.permissions.request(deviceKeys.single())
            record("USB_PERMISSION_REQUEST device=${deviceKeys.single()} outcome=$outcome")
            if (outcome == UsbPermissionRequester.Outcome.REQUESTED) message = "Concede el permiso USB."
            else { awaitingPermission = false; message = "La L120 no se pudo seleccionar: $outcome" }
        }
    }

    fun permissionResult(context: Context, granted: Boolean) {
        val app = context.applicationContext
        run {
            record("USB_PERMISSION granted=$granted")
            if (!awaitingPermission) return@run
            awaitingPermission = false
            if (!granted) { message = "Permiso USB denegado."; return@run }
            val current = lan ?: return@run
            val ip = wifiAddress(app)
            if (ip == null) { message = "Sin Wi-Fi: conecta el teléfono a la red."; return@run }
            if (current.server.openSession() == null) {
                message = "No se pudo abrir la sesión (L120 ausente, envío en curso o puerto ocupado)."
                record("START_FAILED")
                return@run
            }
            address = "http://$ip:${current.server.boundPort}"
            message = "Sesión iniciada."
            record("SERVER_STARTED address=$address ${battery(app)}")
        }
    }

    fun pair() = run {
        val shown = lan?.server?.startPairing()
        code = shown
        codeDeadline = SystemClock.elapsedRealtime() + PairingCode.LIFETIME_NANOS / 1_000_000
        if (shown == null) message = "Inicia la sesión antes de emparejar." else record("PAIRING_CODE_SHOWN")
    }

    fun acknowledge(jobId: String) = run {
        val done = lan?.server?.acknowledge(jobId) == true
        record("REVIEW job=$jobId done=$done")
        message = if (done) "Trabajo revisado: la cola puede continuar." else "Ese trabajo ya no está pendiente."
    }

    fun revoke(clientId: String) = run {
        val done = lan?.queue?.queue?.revoke(clientId) == true
        record("REVOKE client=$clientId done=$done")
        message = if (done) "Cliente revocado." else "Ese cliente ya no está activo."
    }

    fun usbDetached() = run {
        record("USB_DETACHED")
        message = "Se desconectó un dispositivo USB."
    }

    fun stop(context: Context) {
        val app = context.applicationContext
        run {
            val current = lan ?: return@run
            record("STOP_REQUESTED")
            current.server.closeSession()
            address = null
            code = null
            awaitingPermission = false
            message = "Sesión detenida."
            record("SESSION_STOPPED ${battery(app)}")
        }
    }

    private fun wifiAddress(app: Context): String? {
        @Suppress("DEPRECATION")
        val ip = (app.getSystemService(Context.WIFI_SERVICE) as WifiManager).connectionInfo?.ipAddress ?: 0
        return if (ip == 0) null else "${ip and 255}.${ip shr 8 and 255}.${ip shr 16 and 255}.${ip ushr 24}"
    }
}
