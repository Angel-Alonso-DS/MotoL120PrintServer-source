// SPDX-License-Identifier: GPL-3.0-or-later
package org.motoprint.e2p1

import android.app.PendingIntent
import android.content.Context
import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbDeviceConnection
import android.hardware.usb.UsbManager
import org.motoprint.e2c1.*
import org.motoprint.e2c2cr1.recoverState

/** Permission PendingIntent is supplied by the caller; this module registers no receiver. */
class AndroidUsbPort(private val manager: UsbManager, private val permissionIntent: PendingIntent): UsbPermissionPort {
    private fun key(d: UsbDevice) = "${d.deviceName}#${d.deviceId}"
    private fun device(key: String) = manager.deviceList.values.singleOrNull { key(it) == key }
    override fun devices(): List<UsbCandidate> = manager.deviceList.values.map { d ->
        val interfaces = (0 until d.interfaceCount).map { d.getInterface(it) }
        UsbCandidate(key(d), DeviceDescriptor(d.vendorId, d.productId, d.deviceClass,
            interfaces.map { i -> InterfaceDescriptor(i.id, i.alternateSetting, i.interfaceClass, i.interfaceSubclass, i.interfaceProtocol,
                (0 until i.endpointCount).map { j -> i.getEndpoint(j).let { Endpoint(it.address, it.type, it.maxPacketSize) } }) }))
    }
    override fun hasPermission(key: String): Boolean = device(key)?.let { manager.hasPermission(it) } ?: false
    override fun requestPermission(key: String) {
        val d = device(key) ?: throw TransportException(ErrorCode.DISCONNECTED, "device absent")
        manager.requestPermission(d, permissionIntent)
    }
    override fun open(key: String): UsbConnectionPort? {
        val d = device(key) ?: return null
        val c = manager.openDevice(d) ?: return null
        return AndroidConnection(d, c)
    }
    private class AndroidConnection(private val device: UsbDevice, private val connection: UsbDeviceConnection): UsbConnectionPort {
        override fun claim(interfaceIndex: Int, force: Boolean) = connection.claimInterface(device.getInterface(interfaceIndex), force)
        override fun bulkOut(interfaceIndex: Int, endpointIndex: Int, buffer: ByteArray, offset: Int, length: Int, timeoutMs: Int): Int =
            connection.bulkTransfer(device.getInterface(interfaceIndex).getEndpoint(endpointIndex), buffer, offset, length, timeoutMs)
        override fun release(interfaceIndex: Int) = connection.releaseInterface(device.getInterface(interfaceIndex))
        override fun close() = connection.close()
    }
}

/** Process-local serialization only; power-loss and cross-process guarantees remain unproven. */
class AndroidReservation(context: Context): PhysicalReservation {
    companion object { private val lock = Any(); private var failed = false }
    private val prefs = context.applicationContext.getSharedPreferences("e2p1-one-shot", Context.MODE_PRIVATE)
    override fun reserved(): Boolean = synchronized(lock) { failed || prefs.getBoolean("used", false) }
    override fun reserve(jobId: String): Boolean = synchronized(lock) {
        if (failed || prefs.getBoolean("used", false)) false else {
            val ok = prefs.edit().putBoolean("used", true).putString("job", jobId).putString("state", "CONFIRMADO").commit()
            if (!ok) failed = true
            ok
        }
    }
    override fun markTransferAttempt(): Boolean = synchronized(lock) {
        if (failed || !prefs.getBoolean("used", false)) false else {
            val ok = prefs.edit().putString("state", "TRANSFERENCIA_INICIADA").commit(); if (!ok) failed = true; ok
        }
    }
    override fun recordResult(state: String, accepted: Long, calls: Int): Boolean = synchronized(lock) {
        if (failed || !prefs.getBoolean("used", false)) false else {
            val ok = prefs.edit().putString("state", state).putLong("accepted", accepted).putInt("calls", calls).commit(); if (!ok) failed = true; ok
        }
    }
    /** Caller supplies live-worker state; recovery never opens USB or starts work. */
    fun recover(running: Boolean): String = synchronized(lock) {
        val previous = prefs.getString("state", "SIN_ARCHIVO") ?: "SIN_ARCHIVO"
        val recovered = recoverState(previous, running)
        if (previous != recovered && !prefs.edit().putString("state", recovered).commit()) { failed = true; return@synchronized "PERSISTENCIA_INCIERTA" }
        recovered
    }
}
