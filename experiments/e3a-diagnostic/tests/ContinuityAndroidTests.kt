// SPDX-License-Identifier: GPL-3.0-or-later
package org.motoprint.e3a
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.atomic.AtomicInteger

fun main(args: Array<String>) {
    val root = File(args[0], "continuity-fixture").apply { check(mkdir()) }
    val context = Context(root)
    val lease = ProcessLease.acquire(File(args[0], "android-stub.lock"))
    val oldName = "session-00000000-0000-4000-8000-000000000001.db"
    val old = File(root, oldName); val side = File(root, "$oldName-journal")
    val oldBytes = byteArrayOf(1,2,3); val sideBytes = byteArrayOf(4,5); old.writeBytes(oldBytes); side.writeBytes(sideBytes)
    val expected = AndroidInventory.snapshot(context); expected.validate(3)
    val corruptedSignal = CorruptionSignal(); SQLiteDatabase.simulateCorruption = true
    var newName = ""
    check(runCatching { SessionDatabase.create(context, expected, 3, corruptedSignal, lease) { newName = it } }.isFailure)
    check(corruptedSignal.isMarked() && SQLiteDatabase.lastDb!!.closed)
    check(SQLiteDatabase.pathSeen == File(root, newName).path)
    check(File(root, newName).exists() && old.readBytes().contentEquals(oldBytes) && side.readBytes().contentEquals(sideBytes))
    check(runCatching { SessionDatabase.create(context, expected, 3, CorruptionSignal(), lease) { } }.isFailure)
    SQLiteDatabase.simulateCorruption = false
    val concurrentRoot = File(args[0], "continuity-race").apply { check(mkdir()) }
    val concurrent = Context(concurrentRoot); val baseline = AndroidInventory.snapshot(concurrent)
    val gate = CountDownLatch(1); val success = AtomicInteger(0)
    val jobs = (1..2).map { Thread {
        gate.await()
        if (runCatching { SessionDatabase.create(concurrent, baseline, 3, CorruptionSignal(), lease) { }.db.close() }.isSuccess) success.incrementAndGet()
    }.apply { start() } }
    gate.countDown(); jobs.forEach { it.join() }
    check(success.get() == 1 && concurrentRoot.listFiles()!!.size == 1)
    val crashRoot = File(args[0], "continuity-faults").apply { check(mkdir()) }
    val crashContext = Context(crashRoot); val crashBaseline = AndroidInventory.snapshot(crashContext)
    check(runCatching { SessionDatabase.create(crashContext, crashBaseline, 3, CorruptionSignal(), lease) { error("journal fault") } }.isFailure)
    check(crashRoot.listFiles()!!.isEmpty())
    SQLiteDatabase.failOnOpen = true; var reservedName = ""
    check(runCatching { SessionDatabase.create(crashContext, crashBaseline, 3, CorruptionSignal(), lease) { reservedName = it } }.isFailure)
    SQLiteDatabase.failOnOpen = false
    check(File(crashRoot, reservedName).exists() && crashRoot.listFiles()!!.size == 1)
    val changedRoot = File(args[0], "continuity-changed").apply { check(mkdir()) }
    val changedContext = Context(changedRoot); val historical = File(changedRoot, oldName); historical.writeBytes(byteArrayOf(8))
    val approved = AndroidInventory.snapshot(changedContext); historical.writeBytes(byteArrayOf(8, 9))
    check(runCatching { SessionDatabase.create(changedContext, approved, 3, CorruptionSignal(), lease) { } }.isFailure)
    check(changedRoot.listFiles()!!.size == 1 && historical.readBytes().contentEquals(byteArrayOf(8, 9)))
    val forged = SessionDatabase.Ticket(Any(), oldName, expected.entries.first().dev, expected.entries.first().inode)
    val before = SQLiteDatabase.pathSeen
    check(runCatching { SessionDatabase.readOnly(context, forged, CorruptionSignal(), lease) }.isFailure)
    check(SQLiteDatabase.pathSeen == before && old.readBytes().contentEquals(oldBytes) && side.readBytes().contentEquals(sideBytes))
    lease.close()
    check(runCatching { SessionDatabase.create(concurrent, baseline, 3, CorruptionSignal(), lease) { } }.isFailure)
    println("PASS continuidad host con stubs: exclusividad, corrupción, rutas antiguas rechazadas y archivos conservados")
}
