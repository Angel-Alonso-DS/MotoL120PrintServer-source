// SPDX-License-Identifier: GPL-3.0-or-later
// Contracts and selector copied from E2-P1 PhysicalUsb.kt without logic changes.
package org.motoprint.e2p4

import org.motoprint.e2c1.*

/** A stable identity and descriptor captured from a single enumeration. */
data class UsbCandidate(val key: String, val descriptor: DeviceDescriptor)
interface UsbPermissionPort {
    fun devices(): List<UsbCandidate>
    fun hasPermission(key: String): Boolean
    /** Explicit user-driven request only; never called by selection, diagnostic or transfer. */
    fun requestPermission(key: String)
    fun open(key: String): UsbConnectionPort?
}
interface UsbConnectionPort {
    fun claim(interfaceIndex: Int, force: Boolean): Boolean
    fun bulkOut(interfaceIndex: Int, endpointIndex: Int, buffer: ByteArray, offset: Int, length: Int, timeoutMs: Int): Int
    fun release(interfaceIndex: Int): Boolean
    fun close()
}
data class SelectedUsb(val candidate: UsbCandidate, val interfaceIndex: Int, val endpointIndex: Int)

object EpsonSelector {
    fun select(devices: List<UsbCandidate>): SelectedUsb {
        val matches = mutableListOf<SelectedUsb>()
        if (devices.map { it.key }.toSet().size != devices.size) throw TransportException(ErrorCode.DEVICE, "duplicate device identity")
        for (d in devices) {
            val desc = d.descriptor
            if (desc.vendor != 0x04b8 || desc.product != 0x005e || desc.cls !in listOf(0, 7)) continue
            if (desc.interfaces.count { it.id == 0 && it.alternate == 0 } > 1)
                throw TransportException(ErrorCode.DEVICE, "ambiguous interface identity")
            for ((i, iface) in desc.interfaces.withIndex()) {
                if (iface.id != 0 || iface.alternate != 0 || iface.cls != 7 || iface.sub != 1 || iface.protocol != 2) continue
                val out = iface.endpoints.withIndex().filter { it.value.type == 2 && (it.value.address and 0x80) == 0 }
                if (out.size == 1 && out[0].value.address == 4 && out[0].value.maxPacket == 64)
                    matches.add(SelectedUsb(d, i, out[0].index))
            }
        }
        if (matches.size != 1) throw TransportException(ErrorCode.DEVICE, "missing or ambiguous Epson descriptor")
        return matches.single()
    }
}
