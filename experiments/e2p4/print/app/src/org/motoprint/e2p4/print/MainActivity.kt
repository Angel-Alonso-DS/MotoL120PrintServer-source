// SPDX-License-Identifier: GPL-3.0-or-later
package org.motoprint.e2p4.print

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
import android.view.WindowManager
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import org.motoprint.e2p4dryrun.RehearsalController
import org.motoprint.e2p4dryrun.RehearsalController.Action

/** One button per step. Nothing runs on start or on USB attach. */
class MainActivity : Activity() {
    private val buttons = mutableMapOf<Action, Button>()
    private lateinit var usbStatus: TextView
    private lateinit var output: TextView
    private val render: () -> Unit = {
        buttons.forEach { (action, button) -> button.isEnabled = !PrintHolder.busy && action in PrintHolder.available }
        // A screen timeout must not suspend the phone in the middle of a transfer.
        if (PrintHolder.busy) window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        else window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        output.text = PrintHolder.screen
    }
    /** Only updates what is shown; it never opens a device. */
    private val receiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            if (intent.action == UsbManager.ACTION_USB_DEVICE_DETACHED) usbStatus.text = "USB: se desconectó un dispositivo"
            else if (intent.action == ACTION_PERMISSION) {
                val manager = getSystemService(Context.USB_SERVICE) as UsbManager
                val device = intent.getParcelableExtra<UsbDevice>(UsbManager.EXTRA_DEVICE)
                val granted = device != null && intent.getBooleanExtra(UsbManager.EXTRA_PERMISSION_GRANTED, false) && manager.hasPermission(device)
                usbStatus.text = "Permiso USB: ${if (granted) "CONCEDIDO" else "DENEGADO O NO VERIFICADO"}"
            }
        }
    }

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        val column = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(20, 20, 20, 20) }
        column.addView(TextView(this).apply { text = "E2-P4-D IMPRESIÓN REAL — 1 HOJA CARTA — COLOR — PARADA: APAGAR LA L120"; textSize = 18f })
        fun button(action: Action, title: String, onClick: () -> Unit) {
            val b = Button(this).apply { text = title; isAllCaps = false; setOnClickListener { onClick() } }
            buttons[action] = b; column.addView(b)
        }
        button(Action.SELECT, "a) Seleccionar L120") { PrintHolder.perform(this) { it.controller.select().message } }
        button(Action.PERMISSION, "b) Solicitar permiso USB") { PrintHolder.perform(this) { it.controller.requestPermission().message } }
        button(Action.PREPARE, "c) Verificar PRN y preparar") {
            val app = applicationContext
            PrintHolder.perform(this) { it.controller.prepare(app.assets.open("e1b.prn")).message }
        }
        button(Action.SUMMARY, "d) Mostrar resumen") {
            PrintHolder.perform(this) { s -> s.controller.summary().also { PrintHolder.summaryText = it.value?.text() }.message }
        }
        button(Action.CONSENT, "e) Consentir") {
            AlertDialog.Builder(this).setTitle("¿Consentir la impresión real?").setMessage(PrintHolder.summaryText ?: return@button)
                .setNegativeButton("No") { _, _ -> PrintHolder.perform(this) { it.controller.consent(false).message } }
                .setPositiveButton("Sí, consiento") { _, _ -> PrintHolder.perform(this) { it.controller.consent(true).message } }
                .show()
        }
        button(Action.RUN, "f) Imprimir") {
            PrintHolder.perform(this, "IMPRIMIENDO… no desconecte ni cierre la aplicación. Parada de emergencia: apagar la L120.") {
                RehearsalController.runText(it.controller.run())
            }
        }
        button(Action.RESULT, "g) Consultar resultado durable") {
            PrintHolder.perform(this) { it.controller.durableResult().message + "\n\n" + it.log.read() }
        }
        usbStatus = TextView(this); column.addView(usbStatus)
        output = TextView(this).apply { setTextIsSelectable(true) }; column.addView(output)
        setContentView(ScrollView(this).apply { addView(column) })
    }

    override fun onStart() {
        super.onStart()
        val filter = IntentFilter().apply { addAction(ACTION_PERMISSION); addAction(UsbManager.ACTION_USB_DEVICE_DETACHED) }
        if (Build.VERSION.SDK_INT >= 33) registerReceiver(receiver, filter, Context.RECEIVER_NOT_EXPORTED) else registerReceiver(receiver, filter)
        PrintHolder.listener = render
        render()
    }

    override fun onStop() {
        unregisterReceiver(receiver)
        if (PrintHolder.listener === render) PrintHolder.listener = null
        super.onStop()
    }
}
