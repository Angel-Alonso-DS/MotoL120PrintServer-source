// SPDX-License-Identifier: GPL-3.0-or-later
package org.motoprint.e2p4dryrun

import org.motoprint.e2c1.*
import org.motoprint.e2p32.Custody
import org.motoprint.e2p4.*
import org.motoprint.persistence.JdbcTestDriver
import java.io.ByteArrayInputStream
import java.io.File
import java.nio.file.Files
import java.security.MessageDigest
import java.util.concurrent.CountDownLatch
import kotlin.concurrent.thread

private const val DRY_RUN = "DRY_RUN: this build contains no bulk transfer"
private const val KEY = "/dev/bus/usb/001/002#1002"
private val prn = ByteArray(40_000) { (it % 239).toByte() }
private fun sha(b: ByteArray) = MessageDigest.getInstance("SHA-256").digest(b).joinToString("") { "%02x".format(it.toInt() and 255) }
private val l120 = UsbDeviceView("/dev/bus/usb/001/002", 1002, 0x04b8, 0x005e, 0,
    listOf(UsbInterfaceView(0, 0, 7, 1, 2, listOf(UsbEndpointView(4, 2, 64)))))
private val reconnected = l120.copy(deviceName = "/dev/bus/usb/001/003", deviceId = 1003)

private class FakeClock(var now: Long = 1_000_000_000L) : Clock { override fun nanoTime() = now }

/** Behaves like the dry-run build: every bulk OUT throws. */
private class DryHost : UsbHostFacade {
    @Volatile var views = listOf(l120)
    var permitted = true
    var requests = 0; var opens = 0; var claims = 0; var bulkAttempts = 0; var releases = 0; var closes = 0
    override fun devices() = views
    override fun hasPermission(device: UsbDeviceView) = permitted
    override fun requestPermission(device: UsbDeviceView) { requests++ }
    override fun open(device: UsbDeviceView): UsbConnectionFacade {
        opens++
        return object : UsbConnectionFacade {
            override fun claim(interfaceIndex: Int): Boolean { claims++; return true }
            override fun bulkOut(interfaceIndex: Int, endpointIndex: Int, buffer: ByteArray, offset: Int, length: Int, timeoutMs: Int): Int {
                bulkAttempts++; throw TransportException(ErrorCode.WRITE, DRY_RUN)
            }
            override fun release(interfaceIndex: Int): Boolean { releases++; return true }
            override fun close() { closes++ }
        }
    }
}

private fun temp(prefix: String): File = Files.createTempFile(prefix, ".db").toFile().also { it.deleteOnExit() }
private fun open(f: File) = JdbcTestDriver("jdbc:sqlite:${f.absolutePath}")

private class Fixture : AutoCloseable {
    val host = DryHost(); val clock = FakeClock(); val events = mutableListOf<String>()
    private val authorityFile = temp("p4c-authority-"); private val custodyFile = temp("p4c-custody-")
    private val drivers = mutableListOf<JdbcTestDriver>()
    private fun driver(f: File) = open(f).also { drivers.add(it) }
    /** A new controller over the same databases: a new process. */
    fun controller(record: (String) -> Unit = { events.add(it) }): RehearsalController {
        val db = driver(authorityFile)
        val port = FacadeUsbPort(host) // one port for the authority and the selection, as in the app
        return RehearsalController(PhysicalAuthority(db, port, clock), db, Custody(driver(custodyFile)),
            UsbPermissionRequester(host), port::devices, record, prn.size, sha(prn))
    }
    fun rows(sql: String): String = open(authorityFile).use { d -> d.transaction { tx -> tx.one(sql)?.joinToString("|") { it.toString() } ?: "" } }
    fun state() = rows("SELECT state,nonce IS NOT NULL FROM authorizations")
    fun consent() = rows("SELECT group_concat(state) FROM consents")
    fun layout() = open(authorityFile).use { PhysicalAuthority(it, FacadeUsbPort(host)).inspectLayout() }
    fun dump() = listOf(authorityFile, custodyFile).map { sha(it.readBytes()) }
    override fun close() { drivers.forEach { it.close() } }
}

private var cases = 0
private fun case(name: String, body: (Fixture) -> Unit) { Fixture().use(body); cases++; println("$name PASS") }
private fun <T> RehearsalController.Step<T>.ok(): RehearsalController.Step<T> = also { check(it.ok) { it.message } }
private fun <T> RehearsalController.Step<T>.no(): RehearsalController.Step<T> = also { check(!it.ok) { it.message } }
private fun RehearsalController.toPrepared() = also { select().ok(); requestPermission().ok(); prepare(ByteArrayInputStream(prn)).ok() }
private fun RehearsalController.toConsent() = also { toPrepared(); summary().ok(); consent(true).ok() }
private fun RehearsalController.rejectedRun() = run().no().value!!.also { check(it.status == "REJECTED" && it.opens == 0) { "$it" } }

fun main() {
    case("D01 complete rehearsal") { f ->
        val c = f.controller(); val a = RehearsalController.Action.values()
        check(c.available == setOf(a[0]))
        val selectedKey = c.select().ok().value!!.candidate.key
        check(selectedKey == KEY)
        check(c.requestPermission().ok().value == UsbPermissionRequester.Outcome.REQUESTED)
        c.prepare(ByteArrayInputStream(prn)).ok()
        val summary = c.summary().ok().value!!
        check(summary.consent == PhysicalAuthority.ConsentSummary("e2p4c-rehearsal", prn.size, sha(prn), "L120-LETTER-REFERENCE", KEY))
        check(summary.mode == "ENSAYO: 0 BYTES" && summary.text().contains(sha(prn)))
        c.consent(true).ok()
        check(RehearsalController.Action.RESULT !in c.available)
        val r = c.run().ok().value!!
        check(r.status == "UNCERTAIN" && r.opens == 1 && r.writes == 1 && r.accepted == 0L) { "$r" }
        val h = f.host
        check(h.opens == 1 && h.claims == 1 && h.bulkAttempts == 1 && h.releases == 1 && h.closes == 1 && h.requests == 1)
        val d = c.durableResult().ok().value!!
        check(d.authorization!!.terminal == "UNCERTAIN" && d.authorization.acceptedBytes == 0L && d.authorization.calls == 1 &&
            d.authorization.cleanup == "OK" && d.authorization.error == "WRITE:$DRY_RUN" && d.consentState == "CONSUMED" && d.consents == 1) { "$d" }
        check(f.state() == "UNCERTAIN|1" && f.consent() == "CONSUMED")
        check(f.rows("SELECT a.device,c.device_key FROM authorizations a JOIN consents c USING(authorization)") == "$selectedKey|$selectedKey")
        check(f.events.size == 14 && f.events.any { it.startsWith("RUN OK: estado=UNCERTAIN aperturas=1") }) { f.events.joinToString() }
        check(RehearsalController.PRN_LENGTH == 1_674_316 && RehearsalController.PRN_SHA256 == "75ffab7b9ae9d990d1d108f6c8ca5d1ba1a87aa6afd7dcfde6236736cbad355e")
    }
    case("D02 second run") { f ->
        val c = f.controller().toConsent(); c.run().ok(); c.rejectedRun()
        check(f.host.opens == 1 && f.host.bulkAttempts == 1 && f.host.requests == 1 && f.state() == "UNCERTAIN|1")
    }
    case("D03 prepare over non-empty databases") { f ->
        f.controller().toPrepared()
        val before = f.dump()
        val second = f.controller(); second.select().ok(); second.requestPermission().ok()
        second.prepare(ByteArrayInputStream(prn)).no()
        check(f.dump() == before && f.host.opens == 0)
        check(RehearsalController.Action.PREPARE !in second.available && RehearsalController.Action.RUN !in second.available)
        check(second.durableResult().ok().value!!.authorization!!.terminal == "AUTHORIZED")
    }
    for ((label, bytes) in listOf("shorter" to prn.copyOf(prn.size - 1), "longer" to prn.copyOf(prn.size + 1),
            "another hash" to prn.copyOf().also { it[0] = 1 })) case("D04 PRN $label") { f ->
        val c = f.controller(); c.select().ok(); c.requestPermission().ok()
        c.prepare(ByteArrayInputStream(bytes)).no()
        check(RehearsalController.Action.SUMMARY !in c.available && f.layout() == "EMPTY" && f.host.opens == 0)
        c.run().no(); check(f.host.opens == 0)
    }
    case("D05 expired consent") { f ->
        val c = f.controller().toConsent()
        f.clock.now += 120_001L * 1_000_000
        c.rejectedRun()
        check(f.host.opens == 0 && f.state() == "AUTHORIZED|0" && f.consent() == "PENDING")
    }
    case("D06 reconnection between select and run") { f ->
        val before = f.controller(); before.select().ok(); before.requestPermission().ok()
        f.host.views = listOf(reconnected)
        before.prepare(ByteArrayInputStream(prn)).no()
        check(f.layout() == "EMPTY")
        f.host.views = listOf(l120)
        val c = f.controller().toConsent()
        f.host.views = listOf(reconnected)
        c.rejectedRun()
        check(f.host.opens == 0 && f.state() == "AUTHORIZED|0" && f.consent() == "PENDING")
    }
    case("D07 run without permission") { f ->
        val c = f.controller().toConsent()
        f.host.permitted = false
        c.rejectedRun()
        check(f.host.opens == 0 && f.host.requests == 1 && f.state() == "AUTHORIZED|0" && f.consent() == "PENDING")
    }
    case("D09 one step at a time") { f ->
        val entered = CountDownLatch(1); val release = CountDownLatch(1)
        val c = f.controller { if (it == "SELECT INICIO") { entered.countDown(); release.await() } }
        val first = thread { c.select() }
        entered.await()
        check(c.select().message.startsWith("OCUPADO"))
        release.countDown(); first.join()
        check(c.available.contains(RehearsalController.Action.PERMISSION))
    }
    case("D10 steps out of order or without a record") { f ->
        val c = f.controller()
        c.run().no(); c.consent(true).no(); c.durableResult().no(); c.prepare(ByteArrayInputStream(prn)).no()
        check(f.host.opens == 0 && f.host.requests == 0 && f.layout() == "EMPTY")
        var fail = false
        val logged = f.controller { if (fail) error("log down") }
        logged.select().ok(); fail = true
        check(logged.requestPermission().no().message.startsWith("REGISTRO") && f.host.requests == 0)
    }
    println("Rehearsal controller: $cases cases PASS")
}
