// SPDX-License-Identifier: GPL-3.0-or-later
package org.motoprint.e2a

import android.app.Activity
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbManager
import android.hardware.usb.UsbConstants
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Spinner
import android.widget.TextView
import org.xmlpull.v1.XmlPullParser
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class MainActivity : Activity() {
    private val actionPermission = "org.motoprint.e2a.USB_PERMISSION"
    private val handler = Handler(Looper.getMainLooper())
    private lateinit var usb: UsbManager
    private lateinit var status: TextView
    private lateinit var spinner: Spinner
    private lateinit var permitButton: Button
    private var devices: List<UsbDevice> = emptyList()
    private var signature = ""
    private var hasSnapshot = false
    private var report = "Diagnóstico no realizado."
    private var exportText = ""
    private val events = ArrayList<String>()
    private val reportFile get() = File(filesDir, "usb-diagnostico.txt")
    private var registered = false
    private val clock = SimpleDateFormat("yyyy-MM-dd HH:mm:ss Z", Locale.ROOT)

    private fun event(message: String) {
        events.add("${clock.format(Date())} $message")
        if (events.size > 50) events.removeAt(0)
    }
    private val receiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            when (intent?.action) {
                actionPermission -> {
                    @Suppress("DEPRECATION")
                    val d = intent.getParcelableExtra<UsbDevice>(UsbManager.EXTRA_DEVICE)
                    val granted = intent.getBooleanExtra(UsbManager.EXTRA_PERMISSION_GRANTED, false)
                    val connected = d != null && usb.deviceList.values.any { it.deviceId == d.deviceId }
                    event(if (d != null && granted && connected && hasPermission(d)) "Permiso USB confirmado" else "Permiso USB denegado o no confirmado")
                }
                UsbManager.ACTION_USB_DEVICE_DETACHED -> event("Desconexión USB notificada")
                else -> return
            }
            refresh(force = true)
        }
    }
    private val poll = object : Runnable {
        override fun run() {
            refresh(force = false)
            handler.postDelayed(this, 2000L)
        }
    }
    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        usb = getSystemService(Context.USB_SERVICE) as UsbManager
        status = TextView(this).apply { setPadding(16, 12, 16, 16); textSize = 14f }
        spinner = Spinner(this)
        permitButton = Button(this).apply { text = "Solicitar permiso del dispositivo seleccionado"; setOnClickListener { requestSelected() } }
        val refresh = Button(this).apply { text = "Actualizar diagnóstico"; setOnClickListener { refresh(force = true) } }
        val save = Button(this).apply { text = "Exportar informe a archivo"; setOnClickListener { exportReport() } }
        val share = Button(this).apply { text = "Compartir texto del informe"; setOnClickListener { shareReport() } }
        val controls = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            addView(TextView(this@MainActivity).apply { text = "E2-A — Solo descriptores USB. No se abre el dispositivo ni se envían datos." })
            addView(TextView(this@MainActivity).apply { text = "El permiso permite acceso temporal al dispositivo seleccionado; esta prueba no lo utiliza para abrirlo ni transferir datos." })
            addView(spinner); addView(permitButton); addView(refresh); addView(save); addView(share); addView(status)
        }
        setContentView(ScrollView(this).apply { addView(controls) })
        event("Diagnóstico abierto; no se realizan transferencias")
    }
    override fun onStart() {
        super.onStart()
        val filter = IntentFilter().apply { addAction(actionPermission); addAction(UsbManager.ACTION_USB_DEVICE_DETACHED) }
        if (Build.VERSION.SDK_INT >= 33) registerReceiver(receiver, filter, Context.RECEIVER_NOT_EXPORTED)
        else @Suppress("DEPRECATION") registerReceiver(receiver, filter)
        registered = true
    }
    override fun onResume() { super.onResume(); handler.post(poll) }
    override fun onPause() { handler.removeCallbacks(poll); super.onPause() }
    override fun onStop() { if (registered) { unregisterReceiver(receiver); registered = false }; super.onStop() }

    private fun hasPermission(d: UsbDevice) = try { usb.hasPermission(d) } catch (_: SecurityException) { false }
    private fun requestSelected() {
        val index = spinner.selectedItemPosition
        val d = devices.getOrNull(index)
        if (d == null || usb.deviceList.values.none { it.deviceId == d.deviceId }) {
            event("Selección ya no conectada"); refresh(true); return
        }
        try {
            val flags = PendingIntent.FLAG_UPDATE_CURRENT or if (Build.VERSION.SDK_INT >= 31) PendingIntent.FLAG_MUTABLE else 0
            val pending = PendingIntent.getBroadcast(this, d.deviceId, Intent(actionPermission).setPackage(packageName), flags)
            event("Solicitud de permiso para dispositivo ${index + 1}")
            usb.requestPermission(d, pending)
            refresh(true)
        } catch (e: Exception) { event("No se pudo solicitar permiso: ${e.javaClass.simpleName}"); refresh(true) }
    }
    private fun refresh(force: Boolean) {
        try {
            val found = usb.deviceList.values.sortedBy { it.deviceId }
            val newSignature = found.joinToString("|") { "${it.deviceId}:${it.vendorId}:${it.productId}:${hasPermission(it)}" }
            if (!force && hasSnapshot && newSignature == signature) return
            if (!hasSnapshot) event("Inventario inicial: ${found.size} dispositivo(s)")
            else if (newSignature != signature) {
                val oldIds = devices.map { it.deviceId }.toSet()
                val newIds = found.map { it.deviceId }.toSet()
                if ((newIds - oldIds).isNotEmpty()) event("Conexión detectada: ${(newIds - oldIds).size} dispositivo(s)")
                if ((oldIds - newIds).isNotEmpty()) event("Desconexión detectada: ${(oldIds - newIds).size} dispositivo(s)")
                if (oldIds == newIds) event("Cambio de permiso o atributos de inventario")
            }
            signature = newSignature
            hasSnapshot = true
            devices = found
            val labels = found.mapIndexed { i, d -> "${i + 1}: VID ${hex(d.vendorId, 4)} PID ${hex(d.productId, 4)}" }
            spinner.adapter = ArrayAdapter(this, android.R.layout.simple_spinner_dropdown_item, labels)
            permitButton.isEnabled = found.isNotEmpty()
            report = renderReport(found)
            val tmp = File(filesDir, "usb-diagnostico.tmp")
            tmp.writeText(report, Charsets.UTF_8)
            if (!tmp.renameTo(reportFile)) { tmp.delete(); throw IllegalStateException("No se pudo guardar el informe") }
            status.text = report
        } catch (e: Exception) {
            report = "No se pudo generar o guardar el diagnóstico: ${e.javaClass.simpleName}: ${e.message}"
            status.text = report
        }
    }
    private fun hex(n: Int, width: Int) = "0x%0${width}X".format(Locale.ROOT, n)
    private fun triple(d: UsbDevice) = TripleUsb(d.deviceClass, d.deviceSubclass, d.deviceProtocol)
    private fun renderReport(list: List<UsbDevice>): String {
        val out = StringBuilder()
        out.append("Moto Print E2-A\n")
        out.append("Fecha: ").append(clock.format(Date())).append('\n')
        out.append("USB host anunciado: ").append(packageManager.hasSystemFeature(PackageManager.FEATURE_USB_HOST)).append('\n')
        out.append("Dispositivos enumerados: ").append(list.size).append("\n")
        if (list.isEmpty()) out.append("Inventario vacío: puede no haber dispositivos, estar inactivo OTG o no estar disponible USB host.\n")
        list.forEachIndexed { index, d ->
            out.append("\nDispositivo ").append(index + 1).append(" VID=").append(hex(d.vendorId, 4)).append(" PID=").append(hex(d.productId, 4))
                .append(" clase=").append(hex(d.deviceClass, 2)).append(" subclase=").append(hex(d.deviceSubclass, 2)).append(" protocolo=").append(hex(d.deviceProtocol, 2))
                .append(" permiso=").append(hasPermission(d)).append('\n')
            val interfaces = ArrayList<TripleUsb>()
            if (d.configurationCount > 0) {
                for (ci in 0 until d.configurationCount) {
                    val config = d.getConfiguration(ci)
                    out.append("  Configuración id=").append(config.id).append(" interfaces=").append(config.interfaceCount).append('\n')
                    for (i in 0 until config.interfaceCount) describeInterface(out, config.getInterface(i), interfaces)
                }
            } else {
                out.append("  Configuraciones no expuestas; interfaces directas=").append(d.interfaceCount).append('\n')
                for (i in 0 until d.interfaceCount) describeInterface(out, d.getInterface(i), interfaces)
            }
            describeCandidates(out, Descriptor(d.vendorId, d.productId, triple(d), interfaces))
        }
        out.append("\nEventos de esta sesión:\n")
        events.forEach { out.append("  ").append(it).append('\n') }
        out.append("\nSolo propiedades expuestas por Android; no se han abierto dispositivos ni enviado transferencias.\n")
        return out.toString()
    }
    private fun describeInterface(out: StringBuilder, intf: android.hardware.usb.UsbInterface, interfaces: MutableList<TripleUsb>) {
        interfaces.add(TripleUsb(intf.interfaceClass, intf.interfaceSubclass, intf.interfaceProtocol))
        out.append("    Interfaz id=").append(intf.id).append(" alterna=").append(intf.alternateSetting)
            .append(" clase=").append(hex(intf.interfaceClass, 2)).append(" subclase=").append(hex(intf.interfaceSubclass, 2))
            .append(" protocolo=").append(hex(intf.interfaceProtocol, 2)).append(" endpoints=").append(intf.endpointCount).append('\n')
        for (ei in 0 until intf.endpointCount) {
            val ep = intf.getEndpoint(ei)
            val direction = if (ep.direction == UsbConstants.USB_DIR_IN) "IN" else "OUT"
            val type = when (ep.type) { UsbConstants.USB_ENDPOINT_XFER_CONTROL -> "CONTROL"; UsbConstants.USB_ENDPOINT_XFER_ISOC -> "ISOC"; UsbConstants.USB_ENDPOINT_XFER_BULK -> "BULK"; UsbConstants.USB_ENDPOINT_XFER_INT -> "INTERRUPT"; else -> "DESCONOCIDO" }
            out.append("      Endpoint dirección=").append(hex(ep.address, 2)).append(" (").append(direction).append(") tipo=").append(type)
                .append(" máximo_paquete=").append(ep.maxPacketSize).append(" intervalo=").append(ep.interval).append('\n')
        }
    }

    private fun parseIntAttr(value: String?): Int? {
        if (value == null) return null
        return try { if (value.startsWith("0x", true)) value.substring(2).toInt(16) else value.toInt() } catch (_: NumberFormatException) { null }
    }
    private fun describeCandidates(out: StringBuilder, descriptor: Descriptor) {
        val known = sortedSetOf<String>()
        val unknown = sortedSetOf<String>()
        try {
            @Suppress("DEPRECATION")
            val candidates = packageManager.queryIntentActivities(Intent(UsbManager.ACTION_USB_DEVICE_ATTACHED), PackageManager.GET_META_DATA)
            for (resolve in candidates) {
                val ai = resolve.activityInfo ?: continue
                val packageName = ai.packageName ?: continue
                var matched = false
                var uncertain = false
                try {
                    val parser = ai.loadXmlMetaData(packageManager, UsbManager.ACTION_USB_DEVICE_ATTACHED)
                    if (parser == null) uncertain = true
                    else {
                        try {
                            while (true) {
                                val token = parser.next()
                                if (token == XmlPullParser.END_DOCUMENT) break
                                if (token != XmlPullParser.START_TAG || parser.name != "usb-device") continue
                                var vendor: Int? = null; var product: Int? = null; var cls: Int? = null; var sub: Int? = null; var protocol: Int? = null; var unrecognized = false
                                for (i in 0 until parser.attributeCount) {
                                    val name = parser.getAttributeName(i)
                                    val value = parseIntAttr(parser.getAttributeValue(i))
                                    when (name) {
                                        "vendor-id" -> { vendor = value; if (value == null) unrecognized = true }
                                        "product-id" -> { product = value; if (value == null) unrecognized = true }
                                        "class" -> { cls = value; if (value == null) unrecognized = true }
                                        "subclass" -> { sub = value; if (value == null) unrecognized = true }
                                        "protocol" -> { protocol = value; if (value == null) unrecognized = true }
                                        else -> unrecognized = true
                                    }
                                }
                                when (classifyFilter(UsbFilter(vendor, product, cls, sub, protocol, unrecognized), descriptor)) {
                                    Match.YES -> matched = true
                                    Match.UNKNOWN -> uncertain = true
                                    Match.NO -> Unit
                                }
                            }
                        } finally { parser.close() }
                    }
                } catch (_: Exception) { uncertain = true }
                if (matched) known.add(packageName) else if (uncertain) unknown.add(packageName)
            }
            unknown.removeAll(known)
            out.append("  Apps candidatas con filtro numérico compatible: ").append(known.size).append('\n')
            known.forEach { out.append("    ").append(it).append('\n') }
            out.append("  Apps candidatas no evaluables: ").append(unknown.size).append('\n')
            unknown.forEach { out.append("    ").append(it).append('\n') }
            out.append("  ").append(competition(known.size, unknown.size)).append('\n')
            out.append("  Consulta aproximada: puede omitir apps que enumeran USB sin anunciar filtros.\n")
        } catch (e: Exception) { out.append("  Aplicaciones interesadas: indeterminado (").append(e.javaClass.simpleName).append(")\n") }
    }
    private fun exportReport() {
        exportText = report
        val intent = Intent(Intent.ACTION_CREATE_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("text/plain").putExtra(Intent.EXTRA_TITLE, "moto-e2a-diagnostico.txt")
        try { @Suppress("DEPRECATION") startActivityForResult(intent, 41) }
        catch (e: Exception) { event("Exportación no disponible: ${e.javaClass.simpleName}"); refresh(true) }
    }
    @Deprecated("Android 7 compatible")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == 41 && resultCode == RESULT_OK && data?.data != null) {
            try {
                val stream = contentResolver.openOutputStream(data.data!!, "wt") ?: error("Destino no disponible")
                stream.use { it.write(exportText.toByteArray(Charsets.UTF_8)) }
                event("Informe exportado a destino elegido")
            } catch (e: Exception) { event("Error al exportar: ${e.javaClass.simpleName}") }
            refresh(true)
        }
    }
    private fun shareReport() {
        val send = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, report)
        try { startActivity(Intent.createChooser(send, "Compartir diagnóstico")) }
        catch (e: Exception) { event("No se pudo compartir: ${e.javaClass.simpleName}"); refresh(true) }
    }
}
