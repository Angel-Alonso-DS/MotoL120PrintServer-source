// SPDX-License-Identifier: GPL-3.0-or-later
package org.motoprint.e2b

private class Fake : Host, Session {
    var connectedValue = true; var permission = true; var openOk = true; var claimOk = true
    var throwClaim = false; var throwRelease = false
    var opens = 0; var claims = 0; var releases = 0; var closes = 0
    override fun connected() = connectedValue
    override fun permitted() = permission
    override fun open(): Session? { opens++; return if (openOk) this else null }
    override fun claim(): Boolean { claims++; if (throwClaim) error("claim"); return claimOk }
    override fun release(): Boolean { releases++; if (throwRelease) error("release"); return true }
    override fun close() { closes++ }
}
fun main() {
    val i = InterfaceInfo(0, 0, 7, 1, 2)
    val d = DeviceInfo(0x04b8, 0x005e, 0, listOf(i))
    check(select(d) == i)
    check(select(d.copy(vendor = 1)) == null && select(d.copy(product = 1)) == null)
    check(select(d.copy(cls = 8)) == null && select(d.copy(interfaces = listOf(i.copy(protocol = 1)))) == null)
    check(select(d.copy(interfaces = listOf(i, i))) == null && select(d.copy(interfaces = listOf(i.copy(id = 1)))) == null)
    fun run(f: Fake): List<String> { val logs = mutableListOf<String>(); diagnose(f, logs::add); return logs }
    Fake().apply { permission = false; check(run(this).any { it.contains("Sin permiso") }); check(opens == 0) }
    Fake().apply { connectedValue = false; check(run(this).any { it.contains("desconectado") }); check(opens == 0) }
    Fake().apply { openOk = false; check(run(this).any { it.contains("null") }); check(closes == 0) }
    Fake().apply { claimOk = false; run(this); check(claims == 1 && releases == 0 && closes == 1) }
    Fake().apply { run(this); check(releases == 1 && closes == 1); run(this); check(opens == 2 && releases == 2 && closes == 2) }
    Fake().apply { throwClaim = true; run(this); check(releases == 0 && closes == 1) }
    Fake().apply { throwRelease = true; run(this); check(releases == 1 && closes == 1) }
    val sessions = mutableListOf<Session>()
    val host = object : Host {
        override fun connected() = true
        override fun permitted() = true
        override fun open(): Session = Fake().also { sessions.add(it) }
    }
    diagnose(host) {}; diagnose(host) {}
    check(sessions.size == 2 && sessions[0] !== sessions[1])
    println("PASS: selección, permiso, desconexión, apertura, reclamación, liberación, excepciones y repetición")
}
