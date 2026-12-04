// SPDX-License-Identifier: GPL-3.0-or-later
package org.motoprint.e4sim

import org.motoprint.persistence.*
import java.io.ByteArrayInputStream
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.atomic.AtomicInteger

private const val HASH = "75ffab7b9ae9d990d1d108f6c8ca5d1ba1a87aa6afd7dcfde6236736cbad355e"
fun main(args: Array<String>) {
    val bytes = File(args[0]).readBytes(); val dir = File(args[1]); check(bytes.size == MAX_PATTERN_BYTES)
    fun prepared(db: JdbcTestDriver): Pair<Repository, ValidatedSnapshot> {
        val repo = Repository(db); repo.provisionNewSimulation(LegacyStatus.NONE_CONFIRMED)
        repo.importGeneration("e1b", ByteArrayInputStream(bytes), bytes.size, HASH)
        return repo to repo.snapshot("e1b")
    }
    var maxHeap = 0L
    for ((profile, expectedCalls, expectedAccepted, expectedFakeWrites) in listOf(
        listOf("COMPLETO_LENTO", 103, 1674316, 103), listOf("PARCIAL_LENTO", 205, 1674316, 205), listOf("ERROR_EN_ESCRITURA", 4, 49152, 3))) {
        JdbcTestDriver().use { db ->
            val (repo, snap) = prepared(db); var openAfterDurableStart = false
            val coordinator = SimulationCoordinator(repo, snap, dir, profile as String, {}) { event ->
                if (event == "stage=fake_open_attempt") { val r = repo.inspect(); openAfterDurableStart = r?.state == "STARTED" && r.used && r.job == "job" }
            }
            val without = coordinator.run("job", false); check(!without.completed && without.openAttempts == 0)
            val outcome = coordinator.run("job", true); maxHeap = maxOf(maxHeap, outcome.heapMaxSampled)
            check(outcome.calls == expectedCalls as Int && outcome.acceptedBytes == (expectedAccepted as Int).toLong())
            check(outcome.offeredHighWater == if (profile == "ERROR_EN_ESCRITURA") 65536L else bytes.size.toLong())
            check(outcome.readBytes == bytes.size.toLong() && outcome.totalBytes == bytes.size.toLong() && outcome.transportWrites == expectedCalls && outcome.fakeWrites == expectedFakeWrites)
            check(outcome.openAttempts == 1 && outcome.opened == 1 && outcome.claimed == 1 && outcome.released == 1 && outcome.closed == 1 && openAfterDurableStart)
            check(outcome.completed == (profile != "ERROR_EN_ESCRITURA"))
            val record = repo.inspect()!!; check(record.used && record.calls == outcome.calls && record.accepted == outcome.acceptedBytes && record.read == outcome.readBytes)
            check(record.state == if (outcome.completed) "COMPLETED" else "UNCERTAIN")
            val again = coordinator.run("job", true); check(!again.completed && again.openAttempts == 0)
        }
    }
    for (stage in listOf("reserve", "start", "checkpoint", "finish")) for (fault in listOf(JdbcTestDriver.Fault.BEFORE_COMMIT, JdbcTestDriver.Fault.AFTER_COMMIT)) {
        JdbcTestDriver().use { db ->
            val (repo, snap) = prepared(db); var injected = false
            val coordinator = SimulationCoordinator(repo, snap, dir, "COMPLETO_LENTO", {})
            val result = coordinator.run("job", true) { current -> if (current == stage && !injected) { db.fault = fault; injected = true } }
            check(injected && !result.completed && repo.memoryStatus() == MemoryStatus.RESULT_UNCERTAIN)
            if (stage == "reserve" || stage == "start") check(result.openAttempts == 0 && result.calls == 0)
            if (stage == "checkpoint" || stage == "finish") {
                check(result.openAttempts == 1 && result.opened == 1 && result.claimed == 1 && result.released == 1 && result.closed == 1)
                val writesExpected = if (stage == "checkpoint") 1 else 103
                check(result.calls == writesExpected && result.transportWrites == writesExpected && result.fakeWrites == writesExpected)
            }
            val recovered = Repository(db).recovery()
            val expected = when {
                stage == "reserve" && fault == JdbcTestDriver.Fault.BEFORE_COMMIT -> Recovery.PREPARED_QUARANTINED
                stage == "finish" && fault == JdbcTestDriver.Fault.AFTER_COMMIT -> Recovery.TERMINAL_CONSUMED
                else -> Recovery.INTERRUPTED_UNCERTAIN
            }
            check(recovered == expected) { "$stage/$fault: $recovered != $expected" }
            check(!coordinator.run("job", true).completed)
        }
    }
    for (at in listOf(52, 103)) for (fault in listOf(JdbcTestDriver.Fault.BEFORE_COMMIT, JdbcTestDriver.Fault.AFTER_COMMIT)) {
        JdbcTestDriver().use { db ->
            val (repo, snap) = prepared(db); var checkpoints = 0
            val c = SimulationCoordinator(repo, snap, dir, "COMPLETO_LENTO", {})
            val result = c.run("job", true) { stage -> if (stage == "checkpoint" && ++checkpoints == at) db.fault = fault }
            check(!result.completed && result.stage == "checkpoint" && result.calls == at && result.transportWrites == at && result.fakeWrites == at && result.openAttempts == 1 && result.opened == 1 && result.released == 1 && result.closed == 1)
            check(Repository(db).recovery() == Recovery.INTERRUPTED_UNCERTAIN && repo.memoryStatus() == MemoryStatus.RESULT_UNCERTAIN)
            check(!c.run("job", true).completed)
        }
    }
    val interruptedFile = File(dir, "interrupted.db")
    JdbcTestDriver("jdbc:sqlite:${interruptedFile.absolutePath}").use { db ->
        val (repo, snap) = prepared(db); var injected = false
        val c = SimulationCoordinator(repo, snap, dir, "COMPLETO_LENTO", {})
        val result = c.run("job", true) { stage -> if (stage == "checkpoint" && !injected) { db.fault = JdbcTestDriver.Fault.BEFORE_COMMIT; injected = true } }
        check(injected && !result.completed && result.openAttempts == 1 && result.closed == 1)
    }
    JdbcTestDriver("jdbc:sqlite:${interruptedFile.absolutePath}").use { db ->
        val fresh = Repository(db); check(fresh.recovery() == Recovery.INTERRUPTED_UNCERTAIN)
        check(runCatching { fresh.snapshot("e1b") }.isFailure)
    }
    JdbcTestDriver().use { db ->
        val (repo, snap) = prepared(db); val coordinator = SimulationCoordinator(repo, snap, dir, "COMPLETO_LENTO", {})
        val go = CountDownLatch(1); val completed = AtomicInteger(0); val opens = AtomicInteger(0)
        val threads = (1..2).map { Thread { go.await(); val r = coordinator.run("job", true); if (r.completed) completed.incrementAndGet(); opens.addAndGet(r.openAttempts) }.apply { start() } }
        go.countDown(); threads.forEach { it.join() }; check(completed.get() == 1 && opens.get() == 1)
    }
    JdbcTestDriver().use { db ->
        val (repo, snap) = prepared(db)
        val coordinators = listOf(SimulationCoordinator(repo, snap, dir, "COMPLETO_LENTO", {}), SimulationCoordinator(repo, snap, dir, "COMPLETO_LENTO", {}))
        val go = CountDownLatch(1); val completed = AtomicInteger(0); val opens = AtomicInteger(0)
        val jobs = coordinators.mapIndexed { i, c -> Thread { go.await(); val r = c.run("job$i", true); if (r.completed) completed.incrementAndGet(); opens.addAndGet(r.openAttempts) }.apply { start() } }
        go.countDown(); jobs.forEach { it.join() }; check(completed.get() == 1 && opens.get() == 1)
    }
    JdbcTestDriver().use { a -> JdbcTestDriver().use { b ->
        val (_, foreign) = prepared(a); val (repo, _) = prepared(b)
        val result = SimulationCoordinator(repo, foreign, dir, "COMPLETO_LENTO", {}).run("job", true)
        check(!result.completed && result.openAttempts == 0 && Repository(b).recovery() == Recovery.PREPARED_QUARANTINED)
    } }
    println("PASS E4-SIM: completo/parcial/error, contadores/cierre/bytes, 8 fallos before/after commit, sin apertura insegura, concurrencia, snapshot ajeno, sin retry")
    println("MEMORY host heap_max_muestreado=$maxHeap bytes (muestras JVM, no pico ni Android)")
}
