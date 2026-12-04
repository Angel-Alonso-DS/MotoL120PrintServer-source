// SPDX-License-Identifier: GPL-3.0-or-later
package org.motoprint.e3a

import org.motoprint.persistence.*
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File

fun main(args: Array<String>) {
    val pattern = File(args[0]).readBytes(); check(pattern.size == MAX_PATTERN_BYTES)
    fun input() = ByteArrayInputStream(pattern)
    // Dialog cancel does not invoke declare; Activity recreation retains the same process object.
    val flow = FlowControl(); flow.inventory(emptyMap()); val beforeCancel = flow.view()
    check(flow.view() == beforeCancel && !flow.view().declared)
    check(flow.declare(false)); check(flow.view().declared && !flow.view().prepared && !flow.view().busy)
    val recreatedActivityFlow = flow; check(recreatedActivityFlow.view().declared)
    check(flow.beginSelection()); flow.cancelSelection(); check(!flow.view().declared && !flow.view().busy)
    check(flow.declare(false)); check(flow.beginSelection()); check(flow.beginImport() == emptyMap<String, Recovery>())
    flow.importDone(true, "PREPARED"); check(flow.view().prepared && !flow.view().attempted)
    check(!flow.beginReservation(false)); check(flow.beginReservation(true)); check(!flow.beginReservation(true)); flow.reservationDone("consumida"); check(!flow.beginReservation(true))
    val existing = FlowControl(); existing.inventory(mapOf("old" to Recovery.PREPARED_QUARANTINED))
    check(!existing.declare(false)); check(existing.declare(true))
    val unknown = FlowControl(); unknown.inventory(mapOf("old" to Recovery.INVALID_OR_UNKNOWN_BLOCKED)); check(!unknown.declare(true))
    val isolatedFlow = FlowControl(); isolatedFlow.inventory(mapOf("blocked" to Recovery.INVALID_OR_UNKNOWN_BLOCKED))
    check(!isolatedFlow.declare(true) && !isolatedFlow.beginSelection())
    check(isolatedFlow.beginIsolatedImport()); isolatedFlow.importDone(true, "prepared")
    check(!isolatedFlow.beginReservation(false)); check(isolatedFlow.beginReservation(true)); isolatedFlow.reservationDone("consumed")
    check(!isolatedFlow.beginReservation(true))
    val changedInventory = FlowControl(); changedInventory.inventory(emptyMap()); check(changedInventory.declare(false))
    changedInventory.inventory(mapOf("bad" to Recovery.INVALID_OR_UNKNOWN_BLOCKED)); check(!changedInventory.view().declared && !changedInventory.beginSelection())
    val uncertain = FlowControl(); uncertain.inventory(mapOf("old" to Recovery.INTERRUPTED_UNCERTAIN)); check(!uncertain.declare(true))

    val leaseFile = File(args[1], "process.lock")
    ProcessLease.acquire(leaseFile).use {
        check(runCatching { ProcessLease.acquire(leaseFile) }.isFailure)
        val child = ProcessBuilder(File(System.getProperty("java.home"), "bin/java").path, "-cp", System.getProperty("java.class.path"), "org.motoprint.e3a.LeaseChildKt", leaseFile.path).redirectErrorStream(true).start()
        val output = child.inputStream.bufferedReader().readText(); check(child.waitFor() == 0) { output }
    }
    val oldLease = ProcessLease.acquire(leaseFile); oldLease.close()
    ProcessLease.acquire(leaseFile).use {
        oldLease.close() // A stale close must not release the new owner's OS lock.
        val child = ProcessBuilder(File(System.getProperty("java.home"), "bin/java").path, "-cp", System.getProperty("java.class.path"), "org.motoprint.e3a.LeaseChildKt", leaseFile.path).redirectErrorStream(true).start()
        val output = child.inputStream.bufferedReader().readText(); check(child.waitFor() == 0) { output }
    }
    val tooBig = InventorySnapshot(listOf(InventoryEntry("session-00000000-0000-4000-8000-000000000001.db", 1, 1, 64L * 1024 * 1024 + 1, 1, 1, true)))
    check(runCatching { tooBig.validate(3) }.isFailure)
    check(runCatching { StoragePolicy.requireFree(0) }.isFailure)
    StoragePolicy.requireFree(StoragePolicy.MIN_FREE_BYTES)
    val oldName = "session-00000000-0000-4000-8000-000000000001.db"
    val oldEntry = InventoryEntry(oldName, 1, 10, 32, 20, 20, true)
    val sideEntry = InventoryEntry("$oldName-journal", 1, 11, 12, 20, 20, true)
    val historical = InventorySnapshot(listOf(oldEntry, sideEntry)); historical.validate(3)
    val cancelled = ContinuityGate(); cancelled.prepare(historical); cancelled.cancel(); check(!cancelled.confirm() && cancelled.consume() == null)
    val gate = ContinuityGate(); gate.prepare(historical); check(gate.confirm() && gate.beginSelection())
    check(gate.consume() == historical && gate.consume() == null && !gate.beginSelection())
    check(!ContinuityGate().confirm()) // New process has no authorization.
    check(runCatching { historical.requireUnchanged(InventorySnapshot(listOf(oldEntry.copy(size=33), sideEntry)), 3) }.isFailure)
    check(runCatching { InventorySnapshot(listOf(oldEntry, InventoryEntry("unexpected",1,2,1,1,1,true))).validate(3) }.isFailure)
    check(runCatching { InventorySnapshot(listOf(oldEntry, sideEntry.copy(regular=false))).validate(3) }.isFailure)
    check(runCatching { InventorySnapshot(listOf(oldEntry.copy(links=2))).validate(3) }.isFailure)
    val full = InventorySnapshot((1..3).map { InventoryEntry("session-00000000-0000-4000-8000-00000000000$it.db",1,it.toLong(),1,1,1,true) })
    check(runCatching { full.validate(3) }.isFailure)
    val oldFile = File(args[1], oldName); val oldData = byteArrayOf(1,2,3); oldFile.writeBytes(oldData)
    check(runCatching { ExclusiveFile.create(oldFile) }.isFailure && oldFile.readBytes().contentEquals(oldData))
    val reservedFile = File(args[1], "exclusive-sqlite.db"); ExclusiveFile.create(reservedFile)
    JdbcTestDriver("jdbc:sqlite:file:${reservedFile.absolutePath}?mode=rw").use { db ->
        check(Repository(db).recovery() == Recovery.EMPTY_EXPLICIT_SIMULATION_PROVISION_REQUIRED)
        Repository(db).provisionNewSimulation(LegacyStatus.NONE_CONFIRMED)
        check(Repository(db).recovery() == Recovery.PROVISIONED_NO_GENERATION_BLOCKED)
    }
    val missingFile = File(args[1], "missing-sqlite.db")
    check(runCatching { JdbcTestDriver("jdbc:sqlite:file:${missingFile.absolutePath}?mode=rw").close() }.isFailure && !missingFile.exists())
    val race = File(args[1], "exclusive-race.db"); val successes = java.util.concurrent.atomic.AtomicInteger(0)
    val start = java.util.concurrent.CountDownLatch(1)
    val threads = (1..12).map { Thread { start.await(); if (runCatching { ExclusiveFile.create(race) }.isSuccess) successes.incrementAndGet() }.apply { start() } }
    start.countDown(); threads.forEach { it.join() }; check(successes.get() == 1 && oldFile.readBytes().contentEquals(oldData))
    JdbcTestDriver().use { db ->
        val events = mutableListOf<String>(); val repo = Repository(db); val runner = DiagnosticRunner { events.add(it) }
        val snapshot = runner.prepare(repo, db, ::input) { Repository(db).recovery() }
        check(Repository(db).inspect()?.state == "PREPARED" && Repository(db).recovery() == Recovery.PREPARED_QUARANTINED)
        check(runCatching { Repository(db).snapshot("e1b") }.isFailure)
        check(events.none { it.contains("reserva confirmada") })
        check(events.any { it.contains("stage=recovery") && it.contains("user_version=0") && it.contains("expected=EMPTY_EXPLICIT_SIMULATION_PROVISION_REQUIRED") })
        runner.reserve(repo, snapshot) { Repository(db).recovery() }
        check(Repository(db).recovery() == Recovery.INTERRUPTED_UNCERTAIN)
        check(runCatching { runner.reserve(repo, snapshot) { Repository(db).recovery() } }.isFailure)
        check(events.any { it.contains("reserva confirmada") })
    }
    JdbcTestDriver().use { db ->
        val repo = Repository(db); val runner = DiagnosticRunner { if (it.contains("reserva confirmada")) error("disk full") }
        val snapshot = runner.prepare(repo, db, ::input) { Repository(db).recovery() }
        check(runCatching { runner.reserve(repo, snapshot) { Repository(db).recovery() } }.isFailure)
        check(runner.journalFailed && Repository(db).recovery() == Recovery.INTERRUPTED_UNCERTAIN)
        check(Repository(db).inspect()?.state == "RESERVED")
        check(runCatching { runner.reserve(repo, snapshot) { Repository(db).recovery() } }.isFailure)
    }
    for (fault in listOf(JdbcTestDriver.Fault.BEFORE_COMMIT, JdbcTestDriver.Fault.AFTER_COMMIT)) JdbcTestDriver().use { db ->
        val repo = Repository(db); val runner = DiagnosticRunner { }; val snapshot = runner.prepare(repo, db, ::input) { Repository(db).recovery() }
        db.fault = fault
        check(runCatching { runner.reserve(repo, snapshot) { Repository(db).recovery() } }.isFailure)
        check(repo.memoryStatus() == MemoryStatus.RESULT_UNCERTAIN)
        check(Repository(db).recovery() == if (fault == JdbcTestDriver.Fault.AFTER_COMMIT) Recovery.INTERRUPTED_UNCERTAIN else Recovery.PREPARED_QUARANTINED)
        check(runCatching { runner.reserve(repo, snapshot) { Repository(db).recovery() } }.isFailure)
    }
    JdbcTestDriver().use { db ->
        val runner = DiagnosticRunner { error("disk full") }
        check(runCatching { runner.prepare(Repository(db), db, ::input) { Repository(db).recovery() } }.isFailure)
        check(runner.journalFailed && Repository(db).recovery() == Recovery.EMPTY_EXPLICIT_SIMULATION_PROVISION_REQUIRED)
    }
    JdbcTestDriver().use { db ->
        var opens = 0; val changed = pattern.clone().apply { this[0] = (this[0].toInt() xor 1).toByte() }
        check(runCatching { DiagnosticRunner { }.prepare(Repository(db), db, { ByteArrayInputStream(if (opens++ == 0) pattern else changed) }) { Repository(db).recovery() } }.isFailure)
        check(Repository(db).recovery() == Recovery.PREPARED_QUARANTINED)
    }
    JdbcTestDriver().use { db ->
        val events = mutableListOf<String>()
        check(runCatching { DiagnosticRunner { events.add(it) }.prepare(Repository(db), db, { ByteArrayInputStream(pattern, 0, 500) }) { Repository(db).recovery() } }.isFailure)
        check(Repository(db).recovery() == Recovery.PROVISIONED_NO_GENERATION_BLOCKED)
        check(events.any { it.startsWith("ERROR importación:") })
    }
    JdbcTestDriver().use { db ->
        val runner = DiagnosticRunner { if (it.contains("provisión experimental confirmada")) db.fault = JdbcTestDriver.Fault.BEFORE_COMMIT }
        check(runCatching { runner.prepare(Repository(db), db, ::input) { Repository(db).recovery() } }.isFailure)
        check(Repository(db).recovery() == Recovery.PROVISIONED_NO_GENERATION_BLOCKED)
    }
    JdbcTestDriver().use { db ->
        val d = SafeDiagnostics.inventory(db)
        check(d.contains("user_version=0") && d.contains("objects=[]"))
        db.transaction { it.exec("CREATE TABLE android_metadata (locale TEXT)") }
        check(SafeDiagnostics.inventory(db).contains("android_metadata"))
        check(Repository(db).recovery() == Recovery.INVALID_OR_UNKNOWN_BLOCKED)
        check(runCatching { Repository(db).provisionNewSimulation(LegacyStatus.NONE_CONFIRMED) }.isFailure)
    }
    JdbcTestDriver().use { db ->
        db.transaction { it.exec("CREATE TABLE unexpected (v TEXT)") }
        check(Repository(db).recovery() == Recovery.INVALID_OR_UNKNOWN_BLOCKED)
    }
    JdbcTestDriver().use { first -> JdbcTestDriver().use { second ->
        val firstRepo = Repository(first); val runner = DiagnosticRunner { }
        val snap = runner.prepare(firstRepo, first, ::input) { Repository(first).recovery() }
        val other = Repository(second); other.provisionNewSimulation(LegacyStatus.NONE_CONFIRMED)
        check(runCatching { other.reserve(snap, "cross") }.isFailure)
        check(Repository(first).recovery() == Recovery.PREPARED_QUARANTINED)
        check(Repository(second).recovery() == Recovery.PROVISIONED_NO_GENERATION_BLOCKED)
    } }
    val denied = FlowControl(); denied.inventory(mapOf("previous" to Recovery.INVALID_OR_UNKNOWN_BLOCKED))
    check(!denied.declare(true) && !denied.beginSelection())
    JdbcTestDriver().use { oldDb -> JdbcTestDriver().use { newDb ->
        val oldRepo = Repository(oldDb); val oldRunner = DiagnosticRunner { }
        val oldSnap = oldRunner.prepare(oldRepo, oldDb, ::input) { Repository(oldDb).recovery() }
        oldRunner.reserve(oldRepo, oldSnap) { Repository(oldDb).recovery() }
        oldRepo.abortReserved("simulation", "fixture")
        check(Repository(oldDb).recovery() == Recovery.TERMINAL_CONSUMED)
        val newRepo = Repository(newDb); val newRunner = DiagnosticRunner { }
        val newSnap = newRunner.prepare(newRepo, newDb, ::input) { Repository(newDb).recovery() }
        check(runCatching { newRepo.reserve(oldSnap, "cross") }.isFailure)
        check(Repository(oldDb).recovery() == Recovery.TERMINAL_CONSUMED)
        check(Repository(newDb).recovery() == Recovery.PREPARED_QUARANTINED)
        check(newSnap.generation == "e1b")
    } }
    val signal = CorruptionSignal()
    JdbcTestDriver().use { db ->
        val guarded = GuardedDriver(db, signal); signal.mark()
        check(runCatching { guarded.transaction { it.one("PRAGMA user_version") } }.isFailure)
        check(signal.isMarked() && guarded.lastFailure != null)
    }
    val corrupt = File(args[1], "corrupt.db"); val bytes = "not a sqlite database".toByteArray()
    corrupt.writeBytes(bytes)
    check(runCatching { JdbcTestDriver("jdbc:sqlite:${corrupt.absolutePath}").use { db -> db.transaction { it.one("PRAGMA user_version") } } }.isFailure)
    check(corrupt.readBytes().contentEquals(bytes))
    val reopen = File(args[1], "reopen.db")
    JdbcTestDriver("jdbc:sqlite:${reopen.absolutePath}").use { check(Repository(it).recovery() == Recovery.EMPTY_EXPLICIT_SIMULATION_PROVISION_REQUIRED) }
    JdbcTestDriver("jdbc:sqlite:${reopen.absolutePath}").use { check(Repository(it).recovery() == Recovery.EMPTY_EXPLICIT_SIMULATION_PROVISION_REQUIRED) }
    val folder = File(args[1]); val file = File(folder, "journal.log")
    Journal(file).append("DURABLE: test"); val exported = ByteArrayOutputStream(); Journal(file).copyTo(exported)
    check(exported.toString("UTF-8").contains("DURABLE: test"))
    check(runCatching { Journal(folder).append("error") }.isFailure)
    println("PASS flujo host: declaración, cancelación de SAF, estado compartido, importación PREPARED sin reserva, reserva explícita única, recuperación, sesiones existentes y fallos")
}
