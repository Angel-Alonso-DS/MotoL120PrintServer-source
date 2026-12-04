// SPDX-License-Identifier: GPL-3.0-or-later
package org.motoprint.e2p1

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

/** No automatic permission request or retry; TransferController owns sequencing. */
class PhysicalUsbTransport(private val port: UsbPermissionPort, private val selected: SelectedUsb): UsbTransport {
    override val physical = true
    private var connection: UsbConnectionPort? = null
    private var claimed = false
    override fun connected(): Boolean = port.devices().any { it == selected.candidate }
    override fun open() {
        if (connection != null) throw TransportException(ErrorCode.OPEN, "already open")
        // Revalidate uniqueness as well as identity immediately before opening.
        if (!connected()) throw TransportException(ErrorCode.DISCONNECTED, "device absent or descriptor changed")
        if (EpsonSelector.select(port.devices()) != selected) throw TransportException(ErrorCode.DEVICE, "selection changed")
        if (!port.hasPermission(selected.candidate.key)) throw TransportException(ErrorCode.PERMISSION, "USB permission missing")
        if (!connected()) throw TransportException(ErrorCode.DISCONNECTED, "device disconnected before open")
        val c = try { port.open(selected.candidate.key) } catch (e: SecurityException) {
            throw TransportException(ErrorCode.PERMISSION, "USB permission lost during open")
        } ?: throw TransportException(ErrorCode.OPEN, "open failed")
        connection = c
        val ok = try { c.claim(selected.interfaceIndex, false) } catch (e: SecurityException) {
            throw TransportException(ErrorCode.PERMISSION, "USB permission lost during claim")
        }
        if (!ok) throw TransportException(ErrorCode.CLAIM, "claim failed")
        claimed = true
    }
    override fun write(buffer: ByteArray, offset: Int, length: Int, timeoutMs: Int): Int {
        require(offset >= 0 && length in 1..TransferController.MAX_WRITE_BYTES && offset <= buffer.size - length && timeoutMs > 0)
        if (!connected()) throw TransportException(ErrorCode.DISCONNECTED, "device disconnected")
        if (!port.hasPermission(selected.candidate.key)) throw TransportException(ErrorCode.PERMISSION, "USB permission lost")
        val c = connection ?: throw TransportException(ErrorCode.OPEN, "not open")
        if (!claimed) throw TransportException(ErrorCode.CLAIM, "not claimed")
        return try { c.bulkOut(selected.interfaceIndex, selected.endpointIndex, buffer, offset, length, timeoutMs) }
        catch (e: SecurityException) { throw TransportException(ErrorCode.PERMISSION, "USB permission lost during write") }
    }
    override fun close() {
        val c = connection ?: return
        var error: Exception? = null
        try { if (claimed && !c.release(selected.interfaceIndex)) error = IllegalStateException("release failed") }
        catch (e: Exception) { error = e }
        finally {
            try { c.close() } catch (e: Exception) { if (error == null) error = e else error.addSuppressed(e) }
            connection = null; claimed = false
        }
        if (error != null) throw error
    }
}

/** No OUT method is exposed by this diagnostic entry point. */
object OpenOnlyDiagnostic {
    fun inspect(port: UsbPermissionPort): SelectedUsb {
        val selected = EpsonSelector.select(port.devices())
        val transport = PhysicalUsbTransport(port, selected)
        try { transport.open() } finally { transport.close() }
        return selected
    }
}
