// SPDX-License-Identifier: GPL-3.0-or-later
package org.motoprint.e2d1

import org.motoprint.e2c1.*

/** Adapter around the same E2-C1 fake; sleep injected for reproducible host tests. */
class ProfiledFake(val profile: String, private val delay: (Long) -> Unit, private val onOpen: () -> Unit, private val onFirstWrite: () -> Unit, private val onClose: () -> Unit): UsbTransport {
    private val desc = DeviceDescriptor(0x04b8, 0x005e, 0, listOf(InterfaceDescriptor(0, 0, 7, 1, 2, listOf(Endpoint(4, 2, 64)))))
    val fake = FakeUsbTransport(desc)
    var writes = 0; private set
    override val physical = false
    override fun connected() = fake.connected()
    override fun open() { onOpen(); fake.open() }
    override fun write(buffer: ByteArray, offset: Int, length: Int, timeoutMs: Int): Int {
        if (writes == 0) onFirstWrite()
        writes++; delay(250)
        if (profile == "ERROR_EN_ESCRITURA" && writes == 4) return -1
        if (profile == "DESCONEXION" && writes == 4) { fake.isConnected = false; throw TransportException(ErrorCode.DISCONNECTED, "Desconexión simulada") }
        val n = if (profile == "PARCIAL_LENTO") minOf(8192, length) else length
        return fake.write(buffer, offset, n, timeoutMs)
    }
    override fun close() { try { fake.close() } finally { onClose() } }
}
