// SPDX-License-Identifier: GPL-3.0-or-later
package org.motoprint.e2p3

import org.motoprint.persistence.*
import java.io.ByteArrayInputStream
import java.security.MessageDigest
import java.util.concurrent.CountDownLatch
import java.util.Collections

fun main() {
    val bytes = ByteArray(4096) { (it % 251).toByte() }
    val hash = MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it.toInt() and 255) }
    fun setup(): Triple<JdbcTestDriver, Repository, ValidatedSnapshot> {
        val db = JdbcTestDriver(); val r = Repository(db)
        r.provisionNewSimulation(LegacyStatus.NONE_CONFIRMED)
        r.importGeneration("generation", ByteArrayInputStream(bytes), bytes.size, hash)
        return Triple(db, r, r.snapshot("generation"))
    }
    val sel = SimulatedCoordinator.Selection("job", "SIMULATED_EPSON", "FAKE_COMPLETE", bytes.size, hash)
    run {
        val (db, r, s) = setup(); val c = SimulatedCoordinator(r, s, sel)
        check(c.confirmAndRun(sel.copy(device="other"), true).opens == 0)
        check(c.confirmAndRun(sel.copy(sha256="0".repeat(64)), true).opens == 0)
        check(c.confirmAndRun(sel, false).opens == 0)
        check(c.confirmAndRun(sel, true).state == "COMPLETED")
        check(c.confirmAndRun(sel, true).opens == 0)
        check(r.inspect()!!.accepted == bytes.size.toLong()); db.close()
    }
    run {
        val (db, r, s) = setup(); val c = SimulatedCoordinator(r, s, sel)
        val gate = CountDownLatch(1); val outcomes = Collections.synchronizedList(mutableListOf<SimulatedCoordinator.Outcome>())
        val threads = (1..8).map { Thread { gate.await(); outcomes.add(c.confirmAndRun(sel, true)) }.also { it.start() } }
        gate.countDown(); threads.forEach { it.join() }
        check(outcomes.count { it.state == "COMPLETED" } == 1 && outcomes.sumOf { it.opens } == 1); db.close()
    }
    run {
        val (db, r, s) = setup(); r.reserve(s, "job")
        check(Repository(db).recovery() == Recovery.INTERRUPTED_UNCERTAIN)
        check(SimulatedCoordinator(r, s, sel).confirmAndRun(sel, true).opens == 0); db.close()
    }
    run {
        val (db, r, s) = setup(); r.reserve(s, "job"); r.markStarted("job")
        check(Repository(db).recovery() == Recovery.INTERRUPTED_UNCERTAIN)
        check(SimulatedCoordinator(r, s, sel).confirmAndRun(sel, true).opens == 0); db.close()
    }
    run {
        val (db, r, s) = setup(); db.fault = JdbcTestDriver.Fault.AFTER_COMMIT
        val outcome = SimulatedCoordinator(r, s, sel).confirmAndRun(sel, true)
        check(outcome.opens == 0 && outcome.state == "BLOCKED_OR_UNCERTAIN")
        check(Repository(db).recovery() == Recovery.INTERRUPTED_UNCERTAIN); db.close()
    }
    println("E2-P3 simulation: 5 scenarios PASS")
}
