// SPDX-License-Identifier: GPL-3.0-or-later
package org.motoprint.sqliteprobe

import org.motoprint.e3a.*
import org.motoprint.persistence.*
import java.io.File

fun main(args: Array<String>) {
    val root = File(args[0])
    val good = probeName("00000000-0000-4000-8000-000000000001")
    check(good == "probe-00000000-0000-4000-8000-000000000001.db")
    for (name in listOf("../e3a", "x/y", "", "/data/data/org.motoprint.e3a.diagnostic")) check(runCatching { probeName(name) }.isFailure)
    val events = mutableListOf<String>(); val path = File(root, good)
    JdbcTestDriver("jdbc:sqlite:${path.absolutePath}").use { db ->
        ProbeCore { events.add(it) }.provision(db)
        check(Repository(db).recovery() == Recovery.PROVISIONED_NO_GENERATION_BLOCKED)
        val count = db.transaction { (it.one("SELECT count(*) FROM generations")!![0] as Number).toInt() }
        check(count == 0)
    }
    JdbcTestDriver("jdbc:sqlite:${path.absolutePath}").use { ProbeCore { events.add(it) }.verifyReopen(it) }
    check(events.any { it.contains("stage=new") && it.contains("user_version=0") && it.contains("objects=[]") })
    check(events.any { it.contains("stage=reopened_read_only") && it.contains("user_version=1") })
    JdbcTestDriver().use { db ->
        db.transaction { it.exec("CREATE TABLE android_metadata (locale TEXT)") }
        check(Repository(db).recovery() == Recovery.INVALID_OR_UNKNOWN_BLOCKED)
        check(runCatching { ProbeCore { }.provision(db) }.isFailure)
    }
    JdbcTestDriver().use { db ->
        db.transaction { it.exec("CREATE TABLE unexpected (v TEXT)") }
        check(runCatching { ProbeCore { }.provision(db) }.isFailure)
    }
    JdbcTestDriver().use { db ->
        db.fault = JdbcTestDriver.Fault.BEFORE_COMMIT
        check(runCatching { ProbeCore { }.provision(db) }.isFailure)
    }
    val signal = CorruptionSignal()
    JdbcTestDriver().use { db ->
        val driver = GuardedDriver(db, signal); signal.mark()
        check(runCatching { driver.transaction { it.one("PRAGMA user_version") } }.isFailure)
        check(signal.isMarked())
    }
    val corrupt = File(root, "fixture-corrupt.db"); val bytes = "not a sqlite database".toByteArray()
    corrupt.writeBytes(bytes)
    check(runCatching { JdbcTestDriver("jdbc:sqlite:${corrupt.absolutePath}").use { it.transaction { tx -> tx.one("PRAGMA user_version") } } }.isFailure)
    check(corrupt.readBytes().contentEquals(bytes))
    val trace = IllegalStateException("private data", IllegalArgumentException("private cause"))
    val formatted = SafeDiagnostics.exceptionTypes(trace)
    check(formatted.contains("IllegalStateException") && formatted.contains("IllegalArgumentException") && !formatted.contains("private"))
    println("PASS probe host: rutas, base nueva, provisión y reapertura JDBC, esquema estricto, errores y conservación de fixture corrupto")
}
