// SPDX-License-Identifier: GPL-3.0-or-later
package org.motoprint.e2d1

import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import org.motoprint.e2c2cr1.writeReport

class MainActivity : Activity() {
    private val engine by lazy { JobEngine.get(applicationContext) }
    private lateinit var status: TextView
    private val handler = Handler(Looper.getMainLooper())
    private var exportText = ""
    private val refresh = object : Runnable { override fun run() { status.text = engine.display(); handler.postDelayed(this, 1000) } }
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        exportText = savedInstanceState?.getString("exportText") ?: ""
        status = TextView(this).apply { setPadding(16,16,16,16) }
        val layout = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        layout.addView(TextView(this).apply { text = "SOLO SIMULACIÓN — SIN USB FÍSICO NI IMPRESIÓN"; textSize = 20f })
        fun button(label: String, action: () -> Unit) { layout.addView(Button(this).apply { text = label; setOnClickListener { action() } }) }
        button("Importar patrón E1-B") { choose() }
        button("Permiso simulado: conceder") { engine.setPermission(true); status.text = engine.display() }
        button("Permiso simulado: denegar") { engine.setPermission(false); status.text = engine.display() }
        button("Configurar fake") { profile() }
        button("Revisar y confirmar simulación única") { review() }
        button("Cancelar simulación") { engine.cancel() }
        button("Exportar informe") { exportReport() }
        layout.addView(status); setContentView(ScrollView(this).apply { addView(layout) })
        engine.log("Activity onCreate; recreada=${savedInstanceState != null}; no inicia fake")
        status.text = engine.display()
    }
    override fun onStart() { super.onStart(); engine.log("Activity onStart / foreground"); handler.post(refresh) }
    override fun onStop() { handler.removeCallbacks(refresh); engine.log("Activity onStop / background o recreación"); super.onStop() }
    override fun onSaveInstanceState(outState: Bundle) { outState.putString("exportText", exportText); super.onSaveInstanceState(outState) }
    private fun choose() {
        if (engine.isBusy() || engine.reserved()) { engine.log("Ocupado o intento consumido"); return }
        try { @Suppress("DEPRECATION") startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("*/*"), 1) } catch (e: Exception) { engine.log("Selector falló: ${e.javaClass.simpleName}") }
    }
    private fun profile() {
        val labels = arrayOf("Completo lento (250 ms por llamada)", "Parcial lento (8192 bytes, 250 ms)", "Error en cuarta llamada", "Desconexión en cuarta llamada", "Pausa 30 s tras reserva", "Fallo de persistencia simulado")
        val values = arrayOf("COMPLETO_LENTO", "PARCIAL_LENTO", "ERROR_EN_ESCRITURA", "DESCONEXION", "PAUSA_TRAS_RESERVA", "PERSISTENCIA_FALLIDA")
        AlertDialog.Builder(this).setTitle("Perfil de FakeUsbTransport").setItems(labels) { _, which -> if (!engine.setProfile(values[which])) engine.log("Perfil no cambiado: ocupado, reserva o error") }.setNegativeButton("Cancelar", null).show()
    }
    private fun review() {
        if (engine.isBusy() || engine.reserved()) { engine.log("Ocupado o intento consumido; no se reintenta"); return }
        if (!engine.permissionGranted()) { engine.log("Permiso simulado denegado; no se reserva ni abre fake"); return }
        if (!engine.hasFile()) { engine.log("Inicio sin archivo: importe primero el patrón E1-B"); return }
        val message = "Simulación única con FakeUsbTransport. Perfil ${engine.profile()}. E1-B: ${JobEngine.SIZE} bytes y SHA-256 ${JobEngine.HASH}. No existe comunicación USB física."
        val dialog = AlertDialog.Builder(this).setTitle("Confirmar solo simulación").setMessage(message)
            .setNegativeButton("Cancelar") { _, _ -> engine.log("Diálogo cancelado; no se reservó ni inició el fake") }
            .setPositiveButton("Confirmo simular una vez") { _, _ -> if (!engine.confirmAndStart()) engine.log("Simulación no iniciada; sin reintento automático") }.create()
        dialog.setOnCancelListener { engine.log("Diálogo descartado; no se reservó ni inició el fake") }
        dialog.show()
    }
    @Deprecated("Android 7 compatible")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (resultCode != RESULT_OK || data?.data == null) return
        if (requestCode == 1) engine.importFile(data.data!!)
        if (requestCode == 2) try { writeReport({ contentResolver.openOutputStream(data.data!!, "wt") }, exportText); engine.log("Informe exportado; archivo contiene eventos hasta apertura del selector") } catch (e: Exception) { engine.log("Exportación falló: ${e.javaClass.simpleName}: ${e.message}") }
    }
    private fun exportReport() {
        if (engine.isBusy()) { engine.log("Espere el resultado antes de exportar"); return }
        exportText = engine.report()
        try { @Suppress("DEPRECATION") startActivityForResult(Intent(Intent.ACTION_CREATE_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("text/plain").putExtra(Intent.EXTRA_TITLE, "moto-e2d1-informe.txt"), 2) } catch (e: Exception) { engine.log("Exportación falló: ${e.javaClass.simpleName}") }
    }
}
