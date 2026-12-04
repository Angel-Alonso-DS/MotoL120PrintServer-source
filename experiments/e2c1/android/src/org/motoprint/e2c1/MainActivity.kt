// SPDX-License-Identifier: GPL-3.0-or-later
package org.motoprint.e2c1

import android.app.Activity
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView

class MainActivity : Activity() {
    private lateinit var status: TextView
    private var uri: Uri? = null
    private val controller by lazy { TransferController(cacheDir) }
    private var cancellation: Cancellation? = null
    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        status = TextView(this).apply { setPadding(16, 16, 16, 16); text = "Solo simulación. Seleccione el patrón E1-B; no hay acceso USB físico en esta APK." }
        val layout = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        fun button(text: String, run: () -> Unit) { layout.addView(Button(this).apply { this.text = text; setOnClickListener { run() } }) }
        button("Seleccionar archivo E1-B") {
            @Suppress("DEPRECATION") startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("*/*"), 1)
        }
        button("Simular transferencia") { simulate() }
        button("Cancelar simulación") { cancellation?.cancel() }
        layout.addView(status); setContentView(ScrollView(this).apply { addView(layout) })
    }
    @Deprecated("Android 7 compatible")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == 1 && resultCode == RESULT_OK) { uri = data?.data; status.text = "Archivo seleccionado; listo para simular validación de tamaño y SHA-256 E1-B." }
    }
    private fun simulate() {
        val selected = uri ?: run { status.text = "Seleccione primero un archivo."; return }
        if (cancellation != null) { status.text = "Simulación ya en curso."; return }
        val token = Cancellation(); cancellation = token
        val source = object : PrintJobSource {
            override val metadata = JobMetadata(1674316, "75ffab7b9ae9d990d1d108f6c8ca5d1ba1a87aa6afd7dcfde6236736cbad355e")
            override fun open() = contentResolver.openInputStream(selected) ?: error("Archivo no disponible")
        }
        val descriptor = DeviceDescriptor(0x04b8, 0x005e, 0, listOf(InterfaceDescriptor(0, 0, 7, 1, 2, listOf(Endpoint(4, 2, 64)))))
        status.text = "Simulación en curso; ningún dispositivo USB será abierto."
        Thread {
            val result = controller.run(source, FakeUsbTransport(descriptor), 5000, token)
            runOnUiThread { cancellation = null; status.text = "SIMULACIÓN: $result\nNingún dato se envió a USB." }
        }.start()
    }
}
