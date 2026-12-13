// SPDX-License-Identifier: GPL-3.0-or-later
package org.motoprint.e2p4

import org.motoprint.e2c1.*

/** Data views of one enumeration; no platform types. */
data class UsbEndpointView(val address: Int, val type: Int, val maxPacketSize: Int)
data class UsbInterfaceView(val id: Int, val alternateSetting: Int, val interfaceClass: Int, val interfaceSubclass: Int,
                            val interfaceProtocol: Int, val endpoints: List<UsbEndpointView>)
data class UsbDeviceView(val deviceName: String, val deviceId: Int, val vendorId: Int, val productId: Int,
                         val deviceClass: Int, val interfaces: List<UsbInterfaceView>)

/** The platform USB host operations, reduced to what this component needs. */
interface UsbHostFacade {
    fun devices(): List<UsbDeviceView>
    fun hasPermission(device: UsbDeviceView): Boolean
    fun requestPermission(device: UsbDeviceView)
    fun open(device: UsbDeviceView): UsbConnectionFacade?
}
interface UsbConnectionFacade {
    /** Never forces: there is no way to ask the facade to detach another owner. */
    fun claim(interfaceIndex: Int): Boolean
    fun bulkOut(interfaceIndex: Int, endpointIndex: Int, buffer: ByteArray, offset: Int, length: Int, timeoutMs: Int): Int
    fun release(interfaceIndex: Int): Boolean
    fun close()
}

private fun UsbDeviceView.key() = "$deviceName#$deviceId"
private fun UsbDeviceView.candidate() = UsbCandidate(key(), DeviceDescriptor(vendorId, productId, deviceClass, interfaces.map { i ->
    InterfaceDescriptor(i.id, i.alternateSetting, i.interfaceClass, i.interfaceSubclass, i.interfaceProtocol,
        i.endpoints.map { Endpoint(it.address, it.type, it.maxPacketSize) })
}))

private inline fun <T> guard(operation: String, block: () -> T): T =
    try { block() } catch (e: SecurityException) { throw TransportException(ErrorCode.PERMISSION, "USB permission denied during $operation") }

/** UsbPermissionPort over a facade. */
internal class FacadeUsbPort(private val host: UsbHostFacade) : UsbPermissionPort {
    override fun devices(): List<UsbCandidate> {
        val candidates = guard("enumeration") { host.devices() }.map { it.candidate() }
        if (candidates.map { it.key }.toSet().size != candidates.size) throw TransportException(ErrorCode.DEVICE, "duplicate device identity")
        return candidates
    }
    private fun find(key: String): UsbDeviceView? {
        val matches = guard("enumeration") { host.devices() }.filter { it.key() == key }
        if (matches.size > 1) throw TransportException(ErrorCode.DEVICE, "duplicate device identity")
        return matches.singleOrNull()
    }
    private fun require(key: String) = find(key) ?: throw TransportException(ErrorCode.DISCONNECTED, "device absent")
    override fun hasPermission(key: String): Boolean {
        val device = require(key)
        return guard("permission check") { host.hasPermission(device) }
    }
    override fun requestPermission(key: String) {
        val device = require(key)
        guard("permission request") { host.requestPermission(device) }
    }
    override fun open(key: String): UsbConnectionPort? {
        val device = find(key) ?: return null
        val connection = guard("open") { host.open(device) } ?: return null
        return Connection(connection)
    }
    private class Connection(private val facade: UsbConnectionFacade) : UsbConnectionPort {
        override fun claim(interfaceIndex: Int, force: Boolean): Boolean {
            if (force) throw TransportException(ErrorCode.CLAIM, "forced claim refused")
            return guard("claim") { facade.claim(interfaceIndex) }
        }
        override fun bulkOut(interfaceIndex: Int, endpointIndex: Int, buffer: ByteArray, offset: Int, length: Int, timeoutMs: Int): Int =
            guard("bulk OUT") { facade.bulkOut(interfaceIndex, endpointIndex, buffer, offset, length, timeoutMs) }
        override fun release(interfaceIndex: Int): Boolean = guard("release") { facade.release(interfaceIndex) }
        override fun close() = guard("close") { facade.close() }
    }
}

/**
 * Explicit, user-driven permission request, only for the device EpsonSelector picks.
 * It never opens, claims or writes, and PhysicalAuthority never uses it.
 */
class UsbPermissionRequester internal constructor(private val host: UsbHostFacade) {
    enum class Outcome { REQUESTED, ABSENT, AMBIGUOUS, NOT_SELECTED }
    fun request(deviceKey: String): Outcome {
        val devices = guard("enumeration") { host.devices() }
        val matches = devices.filter { it.key() == deviceKey }
        if (matches.isEmpty()) return Outcome.ABSENT
        if (matches.size > 1) return Outcome.AMBIGUOUS
        // EpsonSelector throws when no device, or more than one, qualifies.
        val selected = try { EpsonSelector.select(devices.map { it.candidate() }) }
            catch (e: TransportException) { return Outcome.NOT_SELECTED }
        if (selected.candidate.key != deviceKey) return Outcome.NOT_SELECTED
        guard("permission request") { host.requestPermission(matches.single()) }
        return Outcome.REQUESTED
    }
}
