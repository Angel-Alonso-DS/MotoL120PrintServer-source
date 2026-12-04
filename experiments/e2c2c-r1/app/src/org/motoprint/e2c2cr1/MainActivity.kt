// SPDX-License-Identifier: GPL-3.0-or-later
package org.motoprint.e2c2cr1

import android.app.Activity
import android.app.AlertDialog
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.hardware.usb.UsbManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView

class MainActivity : Activity() {
    private val permissionAction = "org.motoprint.e2c2cr1.USB_PERMISSION"
    private val engine by lazy { JobEngine.get(applicationContext) }
    private lateinit var status: TextView
    private val handler = Handler(Looper.getMainLooper())
    private var exportText = ""
    private val refresh = object : Runnable { override fun run() { status.text = engine.display(); handler.postDelayed(this, 1000) } }
    private val receiver = object : BroadcastReceiver() { override fun onReceive(context: Context?, intent: Intent?) { if (intent?.action == permissionAction) engine.log("Resultado de permiso recibido; confirmar en revisión; no se transmite") } }
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        status = TextView(this).apply { setPadding(16,16,16,16) }
        val layout = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        fun button(label: String, action: () -> Unit) { layout.addView(Button(this).apply { text = label; setOnClickListener { action() } }) }
        button("Identificar Epson") { try { engine.target(true) } catch (e: Exception) { engine.log("Identificación falló: ${e.javaClass.simpleName}") } }
        button("Solicitar permiso USB") { permission() }
        button("Importar patrón E1-B") { choose() }
        button("Revisar y confirmar transmisión única") { review() }
        button("Cancelar operación") { engine.cancel() }
        button("Registrar observación de página") { observe() }
        button("Exportar informe") { exportReport() }
        layout.addView(status); setContentView(ScrollView(this).apply { addView(layout) })
        status.text = engine.display()
    }
    override fun onStart() {
        super.onStart(); val f = IntentFilter(permissionAction)
        if (Build.VERSION.SDK_INT >= 33) registerReceiver(receiver, f, Context.RECEIVER_NOT_EXPORTED) else @Suppress("DEPRECATION") registerReceiver(receiver, f)
        handler.post(refresh)
    }
    override fun onStop() { handler.removeCallbacks(refresh); unregisterReceiver(receiver); super.onStop() }
    private fun permission() {
        if (engine.isBusy() || engine.reserved()) { engine.log("Ocupado o intento consumido"); return }
        try {
            val d = engine.target(true) ?: return
            if (engine.usb.hasPermission(d)) { engine.log("Permiso USB ya concedido"); return }
            val flags = PendingIntent.FLAG_UPDATE_CURRENT or if (Build.VERSION.SDK_INT >= 31) PendingIntent.FLAG_MUTABLE else 0
            engine.usb.requestPermission(d, PendingIntent.getBroadcast(this, d.deviceId, Intent(permissionAction).setPackage(packageName), flags))
            engine.log("Permiso USB solicitado; no es autorización para imprimir")
        } catch (e: Exception) { engine.log("Permiso falló: ${e.javaClass.simpleName}: ${e.message}") }
    }
    private fun choose() {
        if (engine.isBusy() || engine.reserved()) { engine.log("Ocupado o intento consumido"); return }
        try { @Suppress("DEPRECATION") startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("*/*"), 1) } catch (e: Exception) { engine.log("Selector falló: ${e.javaClass.simpleName}") }
    }
    @Deprecated("Android 7 compatible")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (resultCode != RESULT_OK || data?.data == null) return
        if (requestCode == 1) engine.importFile(data.data!!)
        if (requestCode == 2) try { writeReport({ contentResolver.openOutputStream(data.data!!, "wt") }, exportText); engine.log("Informe exportado") } catch (e: Exception) { engine.log("Exportación falló: ${e.javaClass.simpleName}: ${e.message}") }
    }
    private fun review() {
        if (engine.isBusy() || engine.reserved()) { engine.log("Ocupado o intento consumido"); return }
        val device = try { engine.target(true) } catch (e: Exception) { engine.log("Identificación falló: ${e.javaClass.simpleName}"); null } ?: return
        if (!engine.usb.hasPermission(device) || !engine.jobPresent()) { engine.log("Falta permiso USB o patrón"); return }
        val message = "Una sola transmisión física a Epson 04B8:005E, configuración 1, interfaz 0, endpoint 04. E1-B: ${JobEngine.SIZE} bytes, SHA-256 ${JobEngine.HASH}. USB completo no confirma impresión. Sin reintentos."
        AlertDialog.Builder(this).setTitle("Confirmar transmisión física única").setMessage(message).setNegativeButton("Cancelar", null).setPositiveButton("Confirmo enviar una vez") { _, _ ->
            if (!engine.confirmAndStart(device)) engine.log("No se pudo reservar/iniciar; sin reintento automático")
        }.show()
    }
    private fun observe() {
        if (engine.isBusy()) { engine.log("Operación en curso"); return }
        AlertDialog.Builder(this).setTitle("Observación física").setMessage("¿Observaste físicamente una página? Esto no verifica calidad ni color.").setNegativeButton("No confirmar", null).setPositiveButton("Sí, observé una página") { _, _ -> if (!engine.observe()) engine.log("Observación disponible solo tras transferencia completa") }.show()
    }
    private fun exportReport() {
        if (engine.isBusy()) { engine.log("Espere el resultado antes de exportar"); return }
        exportText = engine.report()
        try { @Suppress("DEPRECATION") startActivityForResult(Intent(Intent.ACTION_CREATE_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("text/plain").putExtra(Intent.EXTRA_TITLE, "moto-e2c2cr1-informe.txt"), 2) } catch (e: Exception) { engine.log("Exportación falló: ${e.javaClass.simpleName}") }
    }
}
