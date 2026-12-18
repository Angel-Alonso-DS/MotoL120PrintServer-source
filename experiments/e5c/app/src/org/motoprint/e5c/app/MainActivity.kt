// SPDX-License-Identifier: GPL-3.0-or-later
package org.motoprint.e5c.app

import android.app.Activity
import android.app.AlertDialog
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.WindowManager
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView

/** One screen. Nothing listens until the person starts a session. */
class MainActivity : Activity() {
    private lateinit var status: TextView
    private lateinit var address: TextView
    private lateinit var pairing: TextView
    private lateinit var jobs: LinearLayout
    private lateinit var clients: LinearLayout
    private lateinit var start: Button
    private lateinit var pair: Button
    private lateinit var stop: Button
    private var shownJobs: List<JobRow>? = null
    private var shownClients: List<ClientRow>? = null
    private val ticker = Handler(Looper.getMainLooper())
    private val tick = object : Runnable {
        override fun run() {
            SessionHolder.refresh()
            showCode()
            ticker.postDelayed(this, 1000)
        }
    }
    private val receiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            if (intent.action == UsbManager.ACTION_USB_DEVICE_DETACHED) SessionHolder.usbDetached()
            else if (intent.action == permissionAction(context)) {
                val manager = getSystemService(Context.USB_SERVICE) as UsbManager
                @Suppress("DEPRECATION")
                val device = intent.getParcelableExtra<UsbDevice>(UsbManager.EXTRA_DEVICE)
                val granted = device != null && intent.getBooleanExtra(UsbManager.EXTRA_PERMISSION_GRANTED, false) && manager.hasPermission(device)
                SessionHolder.permissionResult(context, granted)
            }
        }
    }

    /** Keys of the attached Epson L120; the queue's selector checks the descriptor. */
    private fun attachedL120(): List<String> = (getSystemService(Context.USB_SERVICE) as UsbManager).deviceList.values
        .filter { it.vendorId == 0x04b8 && it.productId == 0x005e }.map { "${it.deviceName}#${it.deviceId}" }

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        fun column() = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        fun text(size: Float = 14f, content: String = "") = TextView(this).apply { textSize = size; text = content }
        fun button(title: String, onClick: () -> Unit) = Button(this).apply { text = title; isAllCaps = false; setOnClickListener { onClick() } }

        val screen = column().apply { setPadding(20, 20, 20, 20) }
        // Outside the scroll: always visible.
        screen.addView(text(18f, Variant.HEADER))
        val body = column()
        start = button("Iniciar sesión") { SessionHolder.start(this, attachedL120()) }
        address = text(22f)
        pair = button("Emparejar") { SessionHolder.pair() }
        pairing = text(28f)
        stop = button("Detener sesión") { SessionHolder.stop(this) }
        status = text()
        jobs = column()
        clients = column()
        for (view in listOf(start, address, pair, pairing, stop, status, text(16f, "Trabajos"), jobs, text(16f, "Clientes"), clients)) body.addView(view)
        address.setTextIsSelectable(true)
        screen.addView(ScrollView(this).apply { addView(body) })
        setContentView(screen)
        SessionHolder.prepare(this)
    }

    private fun showCode() {
        val code = SessionHolder.code
        val seconds = (SessionHolder.codeDeadline - SystemClock.elapsedRealtime()) / 1000
        pairing.text = if (code != null && seconds >= 0 && SessionHolder.codeActive) "Código: $code\nquedan $seconds s" else ""
    }

    private fun render() {
        val s = SessionHolder.snapshot
        status.text = s.message
        address.text = s.address ?: ""
        start.isEnabled = s.ready && s.address == null
        pair.isEnabled = s.address != null
        stop.isEnabled = s.address != null
        if (s.address != null || s.sending) window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        else window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        // Rebuilt only on change, so a button is not replaced while it is being pressed.
        if (s.jobs != shownJobs) {
            shownJobs = s.jobs
            jobs.removeAllViews()
            for (row in s.jobs) {
                jobs.addView(TextView(this).apply { text = row.text })
                row.reviewJob?.let { id -> jobs.addView(action("Revisar", "¿Revisaste la impresora? No se reenvía nada.") { SessionHolder.acknowledge(id) }) }
            }
        }
        if (s.clients != shownClients) {
            shownClients = s.clients
            clients.removeAllViews()
            for (row in s.clients) {
                clients.addView(TextView(this).apply { text = row.text })
                row.revokeClient?.let { id -> clients.addView(action("Revocar", "¿Revocar este navegador?") { SessionHolder.revoke(id) }) }
            }
        }
        showCode()
    }

    private fun action(title: String, question: String, confirmed: () -> Unit) = Button(this).apply {
        text = title
        isAllCaps = false
        setOnClickListener {
            AlertDialog.Builder(this@MainActivity).setMessage(question)
                .setNegativeButton("No", null)
                .setPositiveButton("Sí") { _, _ -> confirmed() }
                .show()
        }
    }

    override fun onStart() {
        super.onStart()
        val filter = IntentFilter().apply { addAction(permissionAction(this@MainActivity)); addAction(UsbManager.ACTION_USB_DEVICE_DETACHED) }
        if (Build.VERSION.SDK_INT >= 33) registerReceiver(receiver, filter, Context.RECEIVER_NOT_EXPORTED) else registerReceiver(receiver, filter)
        SessionHolder.listener = { render() }
        render()
        ticker.post(tick)
    }

    override fun onStop() {
        ticker.removeCallbacks(tick)
        unregisterReceiver(receiver)
        SessionHolder.listener = null
        super.onStop()
    }
}
