// SPDX-License-Identifier: GPL-3.0-or-later
package org.motoprint.e2c2a

import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbDeviceConnection
import android.hardware.usb.UsbEndpoint
import android.hardware.usb.UsbInterface
import android.hardware.usb.UsbManager
import org.motoprint.e2c1.*

/** Compiled separately: deliberately not part of the E2-C2A diagnostic APK. */
class AndroidUsbOperations(private val manager: UsbManager, private val device: UsbDevice): UsbOperations {
    private var connection: UsbDeviceConnection? = null
    private var selected: UsbInterface? = null
    private var endpoint: UsbEndpoint? = null
    override fun connected() = manager.deviceList.values.any { it.deviceName == device.deviceName && it.deviceId == device.deviceId && it.vendorId == device.vendorId && it.productId == device.productId }
    override fun configurationCount() = device.configurationCount
    override fun descriptor(): DeviceDescriptor {
        val cfg = device.getConfiguration(0)
        val interfaces = (0 until cfg.interfaceCount).map { cfg.getInterface(it) }
        val result = DeviceDescriptor(device.vendorId, device.productId, device.deviceClass, interfaces.map { i -> InterfaceDescriptor(i.id, i.alternateSetting, i.interfaceClass, i.interfaceSubclass, i.interfaceProtocol, (0 until i.endpointCount).map { j -> i.getEndpoint(j).let { Endpoint(it.address, it.type, it.maxPacketSize) } }) })
        if (UsbDeviceSelector.matches(result)) {
            selected = interfaces.single { i -> i.id == 0 && i.alternateSetting == 0 && i.interfaceClass == 7 && i.interfaceSubclass == 1 && i.interfaceProtocol == 2 && (0 until i.endpointCount).count { j -> i.getEndpoint(j).let { it.address == 4 && it.type == 2 && it.maxPacketSize == 64 } } == 1 }
            endpoint = (0 until selected!!.endpointCount).map { selected!!.getEndpoint(it) }.single { it.address == 4 && it.type == 2 && it.maxPacketSize == 64 }
        }
        return result
    }
    override fun permitted() = manager.hasPermission(device)
    override fun open(): Boolean { connection = manager.openDevice(device); return connection != null }
    override fun claim(force: Boolean): Boolean { require(!force); return connection!!.claimInterface(selected!!, false) }
    override fun write(buffer: ByteArray, offset: Int, length: Int, timeoutMs: Int) = connection!!.bulkTransfer(endpoint!!, buffer, offset, length, timeoutMs)
    override fun release() = connection!!.releaseInterface(selected!!)
    override fun close() { try { connection?.close() } finally { connection = null; selected = null; endpoint = null } }
}
