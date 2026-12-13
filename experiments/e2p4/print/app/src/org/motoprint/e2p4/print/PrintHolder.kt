// SPDX-License-Identifier: GPL-3.0-or-later
package org.motoprint.e2p4.print

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Handler
import android.os.Looper
import org.motoprint.e2p4.dryrun.EventLog
import org.motoprint.e2p4android.AndroidPhysicalStores
import org.motoprint.e2p4android.DryRunPhysicalFactory
import org.motoprint.e2p4dryrun.RehearsalController
import java.util.concurrent.Executors

internal const val ACTION_PERMISSION = "org.motoprint.e2p4.print.USB_PERMISSION"

/**
 * Process-wide print session: survives Activity recreation, not process death. Databases and USB work run on one
 * background thread. The public fields are written for the interface thread to read.
 */
internal object PrintHolder {
    class Session(val controller: RehearsalController, val log: EventLog)

    private val config = RehearsalController.Config("e2p4d-print", "e2p4d-print", "IMPRESIÓN REAL: SE ENVIARÁN 1.674.316 BYTES")
    private val worker = Executors.newSingleThreadExecutor()
    private val main = Handler(Looper.getMainLooper())
    private var session: Session? = null // worker thread only
    @Volatile var screen = "Pulse a) para empezar."; private set
    @Volatile var summaryText: String? = null
    @Volatile var available = setOf(RehearsalController.Action.SELECT); private set
    var busy = false; private set // interface thread only
    var listener: (() -> Unit)? = null // interface thread only

    /** Called from the interface thread by a button; a second tap while busy is ignored. */
    fun perform(context: Context, progress: String = "En curso…", block: (Session) -> String) {
        if (busy) return
        busy = true
        screen = progress
        listener?.invoke()
        val app = context.applicationContext
        worker.execute {
            var current: Session? = null
            try {
                current = session ?: open(app).also { session = it }
                screen = block(current)
            } catch (e: Exception) { screen = "BLOQUEADO: ${e.javaClass.simpleName}: ${e.message}\nNo reintentar." }
            current?.let { available = it.controller.available }
            main.post { busy = false; listener?.invoke() }
        }
    }

    private fun open(app: Context): Session {
        val log = EventLog(app, "e2p4d-events.db")
        val stores = AndroidPhysicalStores(app)
        try {
            val flags = PendingIntent.FLAG_UPDATE_CURRENT or (if (Build.VERSION.SDK_INT >= 31) PendingIntent.FLAG_MUTABLE else 0)
            val intent = PendingIntent.getBroadcast(app, 0, Intent(ACTION_PERMISSION).setPackage(app.packageName), flags)
            // Generated at build time in print mode (the DryRun names are the shared composition's).
            val physical = DryRunPhysicalFactory.create(app, stores, intent)
            val controller = RehearsalController(physical.authority, stores.authorityDriver, stores.custody,
                physical.permissions, physical.candidates, log::record, config = config)
            return Session(controller, log)
        } catch (e: Exception) { stores.close(); throw e }
    }
}
