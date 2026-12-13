// SPDX-License-Identifier: GPL-3.0-or-later
package org.motoprint.e2p4android

import android.app.PendingIntent
import android.content.Context
import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbDeviceConnection
import android.hardware.usb.UsbManager
import android.os.SystemClock
import org.motoprint.e2c1.ErrorCode
import org.motoprint.e2c1.TransportException
import org.motoprint.e2p4.*

/** What a caller gets: the authority and the explicit permission request. No port, facade or transport. */
class AndroidPhysical internal constructor(val authority: PhysicalAuthority, val permissions: UsbPermissionRequester)

object AndroidPhysicalFactory {
    /** [permissionIntent] comes from the caller; this module registers no receiver. */
    fun create(context: Context, stores: AndroidPhysicalStores, permissionIntent: PendingIntent): AndroidPhysical {
        val manager = context.applicationContext.getSystemService(Context.USB_SERVICE) as UsbManager
        val host = AndroidUsbHost(manager, permissionIntent)
        // elapsedRealtimeNanos keeps advancing in deep sleep, so the consent TTL does too.
        val clock = Clock { SystemClock.elapsedRealtimeNanos() }
        return AndroidPhysical(PhysicalAuthority(stores.authorityDriver, FacadeUsbPort(host), clock), UsbPermissionRequester(host))
    }
}

/** The only class of the component that calls the USB operations of the platform. */
private class AndroidUsbHost(private val manager: UsbManager, private val permissionIntent: PendingIntent) : UsbHostFacade {
    private fun view(d: UsbDevice) = UsbDeviceView(d.deviceName, d.deviceId, d.vendorId, d.productId, d.deviceClass,
        (0 until d.interfaceCount).map { n ->
            val i = d.getInterface(n)
            UsbInterfaceView(i.id, i.alternateSetting, i.interfaceClass, i.interfaceSubclass, i.interfaceProtocol,
                (0 until i.endpointCount).map { e -> i.getEndpoint(e).let { UsbEndpointView(it.address, it.type, it.maxPacketSize) } })
        })
    /** The attached device that still matches the enumerated view exactly. */
    private fun attached(device: UsbDeviceView): UsbDevice? = manager.deviceList.values.singleOrNull { view(it) == device }

    override fun devices(): List<UsbDeviceView> = manager.deviceList.values.map { view(it) }
    override fun hasPermission(device: UsbDeviceView): Boolean {
        val d = attached(device) ?: return false
        return manager.hasPermission(d)
    }
    override fun requestPermission(device: UsbDeviceView) {
        val d = attached(device) ?: throw TransportException(ErrorCode.DISCONNECTED, "device absent")
        manager.requestPermission(d, permissionIntent)
    }
    override fun open(device: UsbDeviceView): UsbConnectionFacade? {
        val d = attached(device) ?: return null
        val c = manager.openDevice(d) ?: return null
        return object : UsbConnectionFacade {
            override fun claim(interfaceIndex: Int) = claimOn(c, d, interfaceIndex)
            override fun bulkOut(interfaceIndex: Int, endpointIndex: Int, buffer: ByteArray, offset: Int, length: Int, timeoutMs: Int) =
                transferOn(c, d, interfaceIndex, endpointIndex, buffer, offset, length, timeoutMs)
            override fun release(interfaceIndex: Int) = releaseOn(c, d, interfaceIndex)
            override fun close() = c.close()
        }
    }
    private fun claimOn(c: UsbDeviceConnection, d: UsbDevice, interfaceIndex: Int): Boolean =
        c.claimInterface(d.getInterface(interfaceIndex), false)
    private fun transferOn(c: UsbDeviceConnection, d: UsbDevice, interfaceIndex: Int, endpointIndex: Int,
                           buffer: ByteArray, offset: Int, length: Int, timeoutMs: Int): Int =
        c.bulkTransfer(d.getInterface(interfaceIndex).getEndpoint(endpointIndex), buffer, offset, length, timeoutMs)
    private fun releaseOn(c: UsbDeviceConnection, d: UsbDevice, interfaceIndex: Int): Boolean =
        c.releaseInterface(d.getInterface(interfaceIndex))
}
