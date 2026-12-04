// SPDX-License-Identifier: GPL-3.0-or-later
package org.motoprint.e2p3android

import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbDeviceConnection
import android.hardware.usb.UsbManager

/** Compiled adapter only: no instance, constructor, factory or runnable entry is exposed. */
internal object IsolatedUsb {
    private class Adapter(private val manager: UsbManager, private val device: UsbDevice) {
        private var connection: UsbDeviceConnection? = null
        private var claimed = false
        private fun open(interfaceIndex: Int) {
            check(manager.hasPermission(device))
            val c = manager.openDevice(device) ?: error("open failed")
            connection = c
            check(c.claimInterface(device.getInterface(interfaceIndex), false))
            claimed = true
        }
        private fun write(interfaceIndex: Int, endpointIndex: Int, bytes: ByteArray, offset: Int, length: Int, timeout: Int): Int {
            check(claimed && manager.hasPermission(device))
            return checkNotNull(connection).bulkTransfer(device.getInterface(interfaceIndex).getEndpoint(endpointIndex), bytes, offset, length, timeout)
        }
        private fun close(interfaceIndex: Int) {
            val c = connection ?: return
            try { if (claimed) check(c.releaseInterface(device.getInterface(interfaceIndex))) }
            finally { c.close(); connection = null; claimed = false }
        }
    }
}
