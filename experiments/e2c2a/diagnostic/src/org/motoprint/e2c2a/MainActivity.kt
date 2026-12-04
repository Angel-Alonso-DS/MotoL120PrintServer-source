// SPDX-License-Identifier: GPL-3.0-or-later
package org.motoprint.e2c2a

import android.app.Activity
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbInterface
import android.hardware.usb.UsbManager
import android.os.Build
import android.os.Bundle
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class MainActivity : Activity() {
    private val action = "org.motoprint.e2c2a.USB_PERMISSION"
    private lateinit var usb: UsbManager
    private lateinit var status: TextView
    private val events = ArrayList<String>()
    private var exportText = ""
    private val clock = SimpleDateFormat("yyyy-MM-dd HH:mm:ss Z", Locale.ROOT)
    private fun record(s: String) { events.add("${clock.format(Date())} $s"); render() }
    private fun render() { status.text = "Moto Print E2-C2A — API ${Build.VERSION.SDK_INT}\nSin transferencias de datos.\n\n" + events.joinToString("\n") }
    private val receiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            when (intent?.action) {
                action -> {
                    @Suppress("DEPRECATION") val d = intent.getParcelableExtra<UsbDevice>(UsbManager.EXTRA_DEVICE)
                    val granted = intent.getBooleanExtra(UsbManager.EXTRA_PERMISSION_GRANTED, false)
                    record("Resultado permiso: concedido=$granted; conectado=${d != null && connected(d)}; confirmado=${d != null && usb.hasPermission(d)}")
                }
                UsbManager.ACTION_USB_DEVICE_DETACHED -> record("Desconexión USB notificada; no se reintenta")
            }
        }
    }
    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        usb = getSystemService(Context.USB_SERVICE) as UsbManager
        status = TextView(this).apply { setPadding(16, 12, 16, 16) }
        val layout = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        fun button(label: String, action: () -> Unit) { layout.addView(Button(this).apply { text = label; setOnClickListener { action() } }) }
        button("Identificar y solicitar permiso USB") { request() }
        button("Ejecutar prueba de apertura y liberación") { runTest() }
        button("Exportar informe local") { export() }
        layout.addView(status)
        setContentView(ScrollView(this).apply { addView(layout) })
        record("Sesión iniciada; la prueba requiere acción explícita. No se envían datos.")
    }
    override fun onStart() {
        super.onStart()
        val filter = IntentFilter().apply { addAction(action); addAction(UsbManager.ACTION_USB_DEVICE_DETACHED) }
        if (Build.VERSION.SDK_INT >= 33) registerReceiver(receiver, filter, Context.RECEIVER_NOT_EXPORTED) else @Suppress("DEPRECATION") registerReceiver(receiver, filter)
    }
    override fun onStop() { unregisterReceiver(receiver); super.onStop() }
    private fun connected(d: UsbDevice) = usb.deviceList.values.any { it.deviceName == d.deviceName && it.deviceId == d.deviceId && it.vendorId == d.vendorId && it.productId == d.productId }
    private fun info(d: UsbDevice): DeviceInfo = DeviceInfo(d.vendorId, d.productId, d.deviceClass, (0 until d.interfaceCount).map { i -> d.getInterface(i).let { InterfaceInfo(it.id, it.alternateSetting, it.interfaceClass, it.interfaceSubclass, it.interfaceProtocol) } })
    private fun target(): Pair<UsbDevice, UsbInterface>? {
        val candidates = usb.deviceList.values.filter { it.vendorId == 0x04b8 && it.productId == 0x005e }
        record("Dispositivos VID=04B8 PID=005E: ${candidates.size}")
        if (candidates.size != 1) { record("Se requiere exactamente un dispositivo objetivo conectado"); return null }
        val d = candidates.single()
        if (d.configurationCount != 1) { record("Se requiere una única configuración; encontradas=${d.configurationCount}"); return null }
        val cfg = d.getConfiguration(0)
        record("Configuración única id=${cfg.id}; estado activo no expuesto por esta prueba")
        val descriptor = DeviceInfo(d.vendorId, d.productId, d.deviceClass, (0 until cfg.interfaceCount).map { i -> cfg.getInterface(i).let { InterfaceInfo(it.id, it.alternateSetting, it.interfaceClass, it.interfaceSubclass, it.interfaceProtocol) } })
        record("Clase dispositivo=${descriptor.cls}; interfaces=${descriptor.interfaces}")
        val selected = select(descriptor) ?: run { record("Interfaz Printer bidireccional 0 alterna 0 no identificada de forma inequívoca"); return null }
        val intf = (0 until cfg.interfaceCount).map { cfg.getInterface(it) }.singleOrNull { it.id == selected.id && it.alternateSetting == selected.alternate }
        if (intf == null || (0 until intf.endpointCount).count { intf.getEndpoint(it).let { ep -> ep.address == 4 && ep.type == 2 && ep.maxPacketSize == 64 } } != 1) { record("Endpoint BULK OUT 04/64 ausente o ambiguo"); return null }
        record("Endpoint BULK OUT 04/64 validado sin transferencia")
        return Pair(d, intf)
    }
    private fun request() {
        try {
            val d = target()?.first ?: return
            if (!connected(d)) { record("Dispositivo desconectado"); return }
            if (usb.hasPermission(d)) { record("Permiso USB ya concedido"); return }
            val flags = PendingIntent.FLAG_UPDATE_CURRENT or if (Build.VERSION.SDK_INT >= 31) PendingIntent.FLAG_MUTABLE else 0
            val pending = PendingIntent.getBroadcast(this, d.deviceId, Intent(action).setPackage(packageName), flags)
            record("Solicitando permiso USB oficial")
            usb.requestPermission(d, pending)
        } catch (e: Exception) { record("Error al solicitar permiso: ${e.javaClass.simpleName}: ${e.message}") }
    }
    private fun runTest() {
        record("Inicio de prueba solicitada por usuario")
        try {
            val (d, intf) = target() ?: return
            diagnose(object : Host {
                override fun connected() = this@MainActivity.connected(d)
                override fun permitted() = usb.hasPermission(d)
                override fun open(): Session? {
                    val c = usb.openDevice(d) ?: return null
                    return object : Session {
                        override fun claim() = c.claimInterface(intf, false)
                        override fun release() = c.releaseInterface(intf)
                        override fun close() = c.close()
                    }
                }
            }, ::record)
        } catch (e: Exception) { record("Error de identificación: ${e.javaClass.simpleName}: ${e.message}") }
        finally { record("Fin de prueba") }
    }
    private fun export() {
        exportText = status.text.toString()
        try { @Suppress("DEPRECATION") startActivityForResult(Intent(Intent.ACTION_CREATE_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("text/plain").putExtra(Intent.EXTRA_TITLE, "moto-e2c2a-diagnostico.txt"), 42) }
        catch (e: Exception) { record("Error al abrir exportación: ${e.javaClass.simpleName}") }
    }
    @Deprecated("Android 7 compatible")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == 42 && resultCode == RESULT_OK && data?.data != null) try {
            (contentResolver.openOutputStream(data.data!!, "wt") ?: error("Destino no disponible")).use { it.write(exportText.toByteArray(Charsets.UTF_8)) }
            record("Informe exportado")
        } catch (e: Exception) { record("Error al exportar: ${e.javaClass.simpleName}: ${e.message}") }
    }
}
