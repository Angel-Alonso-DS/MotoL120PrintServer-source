// SPDX-License-Identifier: GPL-3.0-or-later
package org.motoprint.e5bandroid

import android.app.PendingIntent
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbDeviceConnection
import android.hardware.usb.UsbManager
import android.system.Os
import android.system.OsConstants
import org.motoprint.e2c1.ErrorCode
import org.motoprint.e2c1.TransportException
import org.motoprint.e2p4.*
import org.motoprint.e5b.FileCustody
import org.motoprint.e5b.FileOps
import org.motoprint.e5b.LanQueueAuthority
import org.motoprint.persistence.AndroidSqlDriver
import java.io.File

/** What a caller gets: the queue and the explicit permission request. No port, facade or transport. */
class AndroidLanQueue internal constructor(
    val queue: LanQueueAuthority,
    val permissions: UsbPermissionRequester,
    private val databases: List<SQLiteDatabase>,
) : AutoCloseable {
    override fun close() = databases.forEach { it.close() }
}

/** One per process. PRN files and databases are application-private. */
object AndroidLanQueueFactory {
    private const val QUEUE = "e5b-queue.db"
    private const val CUSTODY = "e5b-custody.db"

    private object AndroidFileOps : FileOps {
        override fun syncDirectory(directory: File) {
            val fd = Os.open(directory.path, OsConstants.O_RDONLY, 0)
            try { Os.fsync(fd) } finally { Os.close(fd) }
        }
    }

    /** [permissionIntent] comes from the caller; this module registers no receiver. */
    fun create(context: Context, permissionIntent: PendingIntent): AndroidLanQueue {
        val app = context.applicationContext
        val host = AndroidUsbHost(app.getSystemService(Context.USB_SERVICE) as UsbManager, permissionIntent)
        val databases = mutableListOf<SQLiteDatabase>()
        try {
            fun open(name: String) = app.openOrCreateDatabase(name, Context.MODE_PRIVATE, null).also { databases.add(it) }
            val custody = FileCustody(File(app.noBackupFilesDir, "e5b-prn"), AndroidSqlDriver(open(CUSTODY)), AndroidFileOps)
            val queue = LanQueueAuthority(AndroidSqlDriver(open(QUEUE)), custody, FacadeUsbPort(host))
            return AndroidLanQueue(queue, UsbPermissionRequester(host), databases)
        } catch (e: Exception) {
            databases.forEach { it.close() }
            throw e
        }
    }
}

/**
 * The only class of the component that calls the USB operations of the platform. Copy of the file-private host of
 * E2-P4's AndroidPhysicalFactory, which cannot be reused without compiling PhysicalAuthority.
 */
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
