// SPDX-License-Identifier: GPL-3.0-or-later
package org.motoprint.e2p4print

import org.motoprint.e2p32.Custody
import org.motoprint.e2p4.*
import org.motoprint.e2p4dryrun.RehearsalController
import org.motoprint.persistence.JdbcTestDriver
import org.motoprint.persistence.ValidatedSnapshot
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.file.Files
import java.security.MessageDigest

private const val SIZE = 1_674_316 // the real job length; the content is synthetic
private const val CHUNK = 16_384
private const val KEY = "/dev/bus/usb/001/002#1002"
private val prn = ByteArray(SIZE) { (it % 241).toByte() }
private fun sha(b: ByteArray) = MessageDigest.getInstance("SHA-256").digest(b).joinToString("") { "%02x".format(it.toInt() and 255) }
private val hash = sha(prn)
private val l120 = UsbDeviceView("/dev/bus/usb/001/002", 1002, 0x04b8, 0x005e, 0,
    listOf(UsbInterfaceView(0, 0, 7, 1, 2, listOf(UsbEndpointView(4, 2, 64)))))

/** [answer] receives the call number (from 1) and the offered length and returns what bulk OUT returns. */
private class Host : UsbHostFacade {
    var answer: (Int, Int) -> Int = { _, length -> length }
    val timeouts = mutableListOf<Int>()
    val accepted = ByteArrayOutputStream()
    var opens = 0; var releases = 0; var closes = 0
    override fun devices() = listOf(l120)
    override fun hasPermission(device: UsbDeviceView) = true
    override fun requestPermission(device: UsbDeviceView) {}
    override fun open(device: UsbDeviceView): UsbConnectionFacade {
        opens++
        return object : UsbConnectionFacade {
            override fun claim(interfaceIndex: Int) = true
            override fun bulkOut(interfaceIndex: Int, endpointIndex: Int, buffer: ByteArray, offset: Int, length: Int, timeoutMs: Int): Int {
                timeouts.add(timeoutMs)
                val result = answer(timeouts.size, length)
                if (result > 0) accepted.write(buffer, offset, result)
                return result
            }
            override fun release(interfaceIndex: Int): Boolean { releases++; return true }
            override fun close() { closes++ }
        }
    }
}

private fun temp(prefix: String): File = Files.createTempFile(prefix, ".db").toFile().also { it.deleteOnExit() }

private class Fixture : AutoCloseable {
    val host = Host()
    private val authorityFile = temp("p4d-authority-")
    private val drivers = mutableListOf<JdbcTestDriver>()
    fun driver(f: File = authorityFile) = JdbcTestDriver("jdbc:sqlite:${f.absolutePath}").also { drivers.add(it) }
    val custody = Custody(driver(temp("p4d-custody-")))
    fun controller(timeout: Int? = null): RehearsalController {
        val db = driver(); val port = FacadeUsbPort(host); val clock = Clock { 1_000_000_000L }
        val authority = if (timeout == null) PhysicalAuthority(db, port, clock)
            else PhysicalAuthority(db, port, clock, writeTimeoutMs = timeout)
        return RehearsalController(authority, db, custody, UsbPermissionRequester(host), port::devices, {}, SIZE, hash,
            RehearsalController.Config("e2p4d-print", "e2p4d-print", "IMPRESIÓN REAL: SE ENVIARÁN 1.674.316 BYTES"))
    }
    fun rows(sql: String): String = driver().transaction { tx -> tx.one(sql)?.joinToString("|") { it.toString() } ?: "" }
    override fun close() { drivers.forEach { it.close() } }
}

private var cases = 0
private fun case(name: String, body: (Fixture) -> Unit) { Fixture().use(body); cases++; println("$name PASS") }
private fun <T> RehearsalController.Step<T>.ok(): RehearsalController.Step<T> = also { check(it.ok) { it.message } }
private fun RehearsalController.toConsent() = also {
    select().ok(); requestPermission().ok(); prepare(ByteArrayInputStream(prn)).ok()
    check(summary().ok().value!!.text().contains("IMPRESIÓN REAL: SE ENVIARÁN 1.674.316 BYTES"))
    consent(true).ok()
}
/** A failed transfer after [full] complete chunks: uncertain, exact partial count, nothing offered again. */
private fun failsAfter(f: Fixture, full: Int) {
    f.host.answer = { call, length -> if (call > full) -1 else length }
    val c = f.controller(60_000).toConsent()
    val step = c.run()
    val r = step.value!!
    check(r.status == "UNCERTAIN" && r.opens == 1 && r.writes == full + 1 && r.accepted == full.toLong() * CHUNK) { "$r" }
    check(f.host.timeouts.size == full + 1 && f.host.releases == 1 && f.host.closes == 1)
    check(f.host.accepted.toByteArray().contentEquals(prn.copyOf(full * CHUNK)))
    val d = c.durableResult().ok().value!!
    check(d.authorization!!.terminal == "UNCERTAIN" && d.authorization.acceptedBytes == full.toLong() * CHUNK &&
        d.authorization.calls == full + 1 && d.authorization.cleanup == "OK" &&
        d.authorization.error == "WRITE:bulk OUT devolvió -1; causa indeterminada" && d.consentState == "CONSUMED") { "$d" }
    check(RehearsalController.runText(step).startsWith("RESULTADO: UNCERTAIN\naperturas=1\nllamadas=${full + 1}\naceptados=${full * CHUNK}\n"))
    check(c.run().value!!.status == "REJECTED" && f.host.opens == 1 && f.host.timeouts.size == full + 1)
}

fun main() {
    case("W01 write timeout: 5000 by default, 60000 when configured") { f ->
        for ((configured, expected) in listOf<Pair<Int?, Int>>(null to 5000, 60_000 to 60_000)) Fixture().use { g ->
            val c = g.controller(configured).toConsent(); c.run().ok()
            check(g.host.timeouts.size == 103 && g.host.timeouts.all { it == expected }) { "$configured: ${g.host.timeouts.toSet()}" }
        }
    }
    case("W02 write timeout out of range does not construct") { f ->
        val port = FacadeUsbPort(f.host); val db = f.driver()
        for (bad in listOf(Int.MIN_VALUE, -1, 0, 999, 120_001, Int.MAX_VALUE))
            check(runCatching { PhysicalAuthority(db, port, writeTimeoutMs = bad) }.exceptionOrNull() is IllegalArgumentException) { "$bad" }
        for (good in listOf(1000, 120_000)) PhysicalAuthority(db, port, writeTimeoutMs = good)
    }
    case("F01 complete print") { f ->
        val c = f.controller(60_000).toConsent()
        val r = c.run().ok().value!!
        check(r.status == "COMPLETED" && r.opens == 1 && r.writes == 103 && r.accepted == SIZE.toLong()) { "$r" }
        check(f.host.opens == 1 && f.host.releases == 1 && f.host.closes == 1 && sha(f.host.accepted.toByteArray()) == hash)
        val d = c.durableResult().ok().value!!
        check(d.authorization!!.terminal == "COMPLETED" && d.authorization.acceptedBytes == SIZE.toLong() &&
            d.authorization.cleanup == "OK" && d.authorization.error == null && d.consentState == "CONSUMED" && d.consents == 1) { "$d" }
        check(f.rows("SELECT authorization,job,state FROM authorizations") == "e2p4d-print|e2p4d-print|COMPLETED")
        val second = c.run().value!!
        check(second.status == "REJECTED" && second.opens == 0 && f.host.opens == 1 && f.host.timeouts.size == 103)
    }
    case("F02 first write times out") { f -> failsAfter(f, 0) }
    case("F03 write fails halfway") { f -> failsAfter(f, 51) }
    case("F03 short write then failure") { f ->
        f.host.answer = { call, length -> when (call) { 1, 2 -> length; 3 -> 100; 4 -> length; else -> -1 } }
        val r = f.controller(60_000).toConsent().run().value!!
        check(r.status == "UNCERTAIN" && r.writes == 5 && r.accepted == 3L * CHUNK + 100) { "$r" }
        check(f.host.accepted.toByteArray().contentEquals(prn.copyOf(3 * CHUNK + 100)))
    }
    case("F04 immediate text of f") { f ->
        val c = f.controller(60_000).toConsent()
        val first = RehearsalController.runText(c.run())
        check(first.startsWith("RESULTADO: COMPLETED\naperturas=1\nllamadas=103\naceptados=1674316\n") && "No prueba el papel" in first) { first }
        val second = RehearsalController.runText(c.run())
        check(second.startsWith("RESULTADO: REJECTED\naperturas=0\nllamadas=0\naceptados=0\n") && "NO REINTENTAR" !in second) { second }
        Fixture().use { g ->
            g.host.answer = { _, _ -> -1 }
            val failed = RehearsalController.runText(g.controller(60_000).toConsent().run())
            check(failed.startsWith("RESULTADO: UNCERTAIN\naperturas=1\nllamadas=1\naceptados=0\n") && "NO REINTENTAR" in failed) { failed }
        }
        val notRun = RehearsalController.runText(f.controller().run())
        check(notRun.startsWith("NO EJECUTADO O SIN RESULTADO\nFUERA DE ORDEN")) { notRun }
    }
    println("Print: $cases cases PASS")
}
