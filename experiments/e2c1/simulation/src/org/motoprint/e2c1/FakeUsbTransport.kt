// SPDX-License-Identifier: GPL-3.0-or-later
package org.motoprint.e2c1

import java.io.ByteArrayOutputStream
class FakeUsbTransport(val device: DeviceDescriptor, var permission: Boolean = true, var openOk: Boolean = true, var claimOk: Boolean = true, val scripted: MutableList<Int> = mutableListOf()): UsbTransport {
    override val physical = false
    var isConnected = true; var opened = 0; var claimed = 0; var released = 0; var closed = 0; var writes = 0
    private var handle = false; private var held = false
    val output = ByteArrayOutputStream()
    override fun connected() = isConnected
    override fun open() {
        if (!connected()) throw TransportException(ErrorCode.DISCONNECTED, "Desconectado")
        if (!UsbDeviceSelector.matches(device)) throw TransportException(ErrorCode.DEVICE, "Descriptor no compatible")
        if (!permission) throw TransportException(ErrorCode.PERMISSION, "Permiso denegado")
        if (!openOk) throw TransportException(ErrorCode.OPEN, "open falló")
        opened++; handle = true
        if (!claimOk) throw TransportException(ErrorCode.CLAIM, "claim falló")
        claimed++; held = true
    }
    override fun write(buffer: ByteArray, offset: Int, length: Int, timeoutMs: Int): Int {
        check(held && length <= 16384 && timeoutMs > 0); writes++
        val n = if (scripted.isEmpty()) length else scripted.removeAt(0)
        if (n > 0 && n <= length) output.write(buffer, offset, n)
        return n
    }
    override fun close() { if (held) { released++; held = false }; if (handle) { closed++; handle = false } }
}
