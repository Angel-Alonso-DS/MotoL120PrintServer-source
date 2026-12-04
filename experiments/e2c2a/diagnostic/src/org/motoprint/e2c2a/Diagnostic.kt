// SPDX-License-Identifier: GPL-3.0-or-later
package org.motoprint.e2c2a

data class InterfaceInfo(val id: Int, val alternate: Int, val cls: Int, val sub: Int, val protocol: Int)
data class DeviceInfo(val vendor: Int, val product: Int, val cls: Int, val interfaces: List<InterfaceInfo>)
fun select(d: DeviceInfo): InterfaceInfo? {
    if (d.vendor != 0x04b8 || d.product != 0x005e || (d.cls != 0 && d.cls != 7)) return null
    return d.interfaces.singleOrNull { it.id == 0 && it.alternate == 0 && it.cls == 7 && it.sub == 1 && it.protocol == 2 }
}
interface Session {
    fun claim(): Boolean
    fun release(): Boolean
    fun close()
}
interface Host {
    fun connected(): Boolean
    fun permitted(): Boolean
    fun open(): Session?
}
fun diagnose(host: Host, log: (String) -> Unit) {
    var connection: Session? = null
    var claimed = false
    try {
        if (!host.connected()) { log("Dispositivo desconectado antes de abrir"); return }
        if (!host.permitted()) { log("Sin permiso USB; no se abrió"); return }
        connection = host.open()
        if (connection == null) { log("openDevice: null (fallo)"); return }
        log("openDevice: conexión abierta")
        if (!host.connected()) { log("Dispositivo desconectado antes de reclamar"); return }
        claimed = connection.claim()
        log("claimInterface(force=false): $claimed")
        if (!host.connected()) log("Dispositivo desconectado durante la prueba")
    } catch (e: Exception) {
        log("Error: ${e.javaClass.simpleName}: ${e.message}")
    } finally {
        if (connection != null) {
            if (claimed) try { log("releaseInterface: ${connection.release()}") } catch (e: Exception) { log("Error al liberar: ${e.javaClass.simpleName}: ${e.message}") }
            try { connection.close(); log("close: ejecutado") } catch (e: Exception) { log("Error al cerrar: ${e.javaClass.simpleName}: ${e.message}") }
        }
    }
}
