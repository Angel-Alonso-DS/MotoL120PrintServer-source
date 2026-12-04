// SPDX-License-Identifier: GPL-3.0-or-later
package org.motoprint.e2c2a

import org.motoprint.e2c1.*
import java.util.concurrent.atomic.AtomicBoolean

/** Platform-independent boundary; implementations own their USB handles. */
interface UsbOperations {
    fun connected(): Boolean
    fun descriptor(): DeviceDescriptor
    fun configurationCount(): Int
    fun permitted(): Boolean
    fun open(): Boolean
    fun claim(force: Boolean): Boolean
    fun write(buffer: ByteArray, offset: Int, length: Int, timeoutMs: Int): Int
    fun release(): Boolean
    fun close()
}
class PhysicalUsbTransport(private val ops: UsbOperations): UsbTransport {
    companion object { private val locked = AtomicBoolean(false) }
    override val physical = true
    private var ownsLock = false
    private var opened = false
    private var claimed = false
    override fun connected() = ops.connected()
    override fun open() {
        if (!locked.compareAndSet(false, true)) throw TransportException(ErrorCode.BUSY, "Backend USB ocupado")
        ownsLock = true
        if (!connected()) throw TransportException(ErrorCode.DISCONNECTED, "Dispositivo desconectado")
        if (ops.configurationCount() != 1 || !UsbDeviceSelector.matches(ops.descriptor())) throw TransportException(ErrorCode.DEVICE, "Configuración, interfaz o endpoint inválido")
        if (!ops.permitted()) throw TransportException(ErrorCode.PERMISSION, "Sin permiso USB")
        if (!connected()) throw TransportException(ErrorCode.DISCONNECTED, "Dispositivo desconectado")
        if (!ops.open()) throw TransportException(ErrorCode.OPEN, "openDevice falló")
        opened = true
        if (!ops.claim(false)) throw TransportException(ErrorCode.CLAIM, "claimInterface falló")
        claimed = true
    }
    override fun write(buffer: ByteArray, offset: Int, length: Int, timeoutMs: Int): Int {
        check(claimed); require(offset >= 0 && length in 1..16384 && offset <= buffer.size - length && timeoutMs > 0)
        return ops.write(buffer, offset, length, timeoutMs)
    }
    override fun close() {
        var failure: Exception? = null
        try { if (claimed && !ops.release()) failure = IllegalStateException("releaseInterface devolvió false") }
        catch (e: Exception) { failure = e }
        finally {
            try { if (opened) ops.close() } catch (e: Exception) { if (failure == null) failure = e }
            claimed = false; opened = false
            if (ownsLock) { ownsLock = false; locked.set(false) }
        }
        if (failure != null) throw failure
    }
}
