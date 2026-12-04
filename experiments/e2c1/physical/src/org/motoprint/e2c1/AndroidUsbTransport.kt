// SPDX-License-Identifier: GPL-3.0-or-later
package org.motoprint.e2c1

import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbDeviceConnection
import android.hardware.usb.UsbEndpoint
import android.hardware.usb.UsbInterface
import android.hardware.usb.UsbManager

/** Deliberately excluded from the E2-C1 APK. Never instantiated by its app. */
class AndroidUsbTransport(private val manager: UsbManager, private val device: UsbDevice): UsbTransport {
    override val physical = true
    private var connection: UsbDeviceConnection? = null
    private var intf: UsbInterface? = null
    private var endpoint: UsbEndpoint? = null
    private var claimed = false
    override fun connected() = manager.deviceList.values.any { it.deviceName == device.deviceName && it.deviceId == device.deviceId && it.vendorId == device.vendorId && it.productId == device.productId }
    override fun open() {
        if (!connected()) throw TransportException(ErrorCode.DISCONNECTED, "Desconectado")
        val interfaces = (0 until device.interfaceCount).map { device.getInterface(it) }
        val descriptor = DeviceDescriptor(device.vendorId, device.productId, device.deviceClass, interfaces.map { i -> InterfaceDescriptor(i.id, i.alternateSetting, i.interfaceClass, i.interfaceSubclass, i.interfaceProtocol, (0 until i.endpointCount).map { j -> i.getEndpoint(j).let { Endpoint(it.address, it.type, it.maxPacketSize) } }) })
        if (!UsbDeviceSelector.matches(descriptor)) throw TransportException(ErrorCode.DEVICE, "Dispositivo/interfaz/endpoint incorrecto")
        val selected = interfaces.single { i -> i.id == 0 && i.alternateSetting == 0 && i.interfaceClass == 7 && i.interfaceSubclass == 1 && i.interfaceProtocol == 2 && (0 until i.endpointCount).count { j -> i.getEndpoint(j).let { it.address == 4 && it.type == 2 && it.maxPacketSize == 64 } } == 1 }
        val ep = (0 until selected.endpointCount).map { selected.getEndpoint(it) }.single { it.address == 4 && it.type == 2 && it.maxPacketSize == 64 }
        if (!manager.hasPermission(device)) throw TransportException(ErrorCode.PERMISSION, "Sin permiso USB")
        if (!connected()) throw TransportException(ErrorCode.DISCONNECTED, "Desconectado")
        connection = manager.openDevice(device) ?: throw TransportException(ErrorCode.OPEN, "openDevice devolvió null")
        intf = selected
        if (!connection!!.claimInterface(selected, false)) throw TransportException(ErrorCode.CLAIM, "claimInterface devolvió false")
        claimed = true; endpoint = ep
    }
    override fun write(buffer: ByteArray, offset: Int, length: Int, timeoutMs: Int): Int {
        require(length in 1..16384 && timeoutMs > 0)
        return connection!!.bulkTransfer(endpoint!!, buffer, offset, length, timeoutMs)
    }
    override fun close() {
        val c = connection ?: return
        var problem: Exception? = null
        try { if (claimed && !c.releaseInterface(intf)) problem = IllegalStateException("releaseInterface devolvió false") }
        catch (e: Exception) { problem = e }
        finally { try { c.close() } catch (e: Exception) { if (problem == null) problem = e }; connection = null; intf = null; endpoint = null; claimed = false }
        if (problem != null) throw problem
    }
}
