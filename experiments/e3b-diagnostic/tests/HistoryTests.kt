// SPDX-License-Identifier: GPL-3.0-or-later
package org.motoprint.e3b

import org.motoprint.persistence.*
import org.motoprint.e3a.DiagnosticRunner
import java.io.ByteArrayInputStream
import java.io.File

fun main(args: Array<String>) {
    val pattern = File(args[0]).readBytes(); val dir = File(args[1])
    Recovery.values().forEach { check(authorizationForHistorical(it) == Recovery.INVALID_OR_UNKNOWN_BLOCKED) }
    val preparedFile = File(dir, "prepared.db")
    JdbcTestDriver("jdbc:sqlite:${preparedFile.absolutePath}").use { db ->
        val repo = Repository(db); DiagnosticRunner { }.prepare(repo, db, { ByteArrayInputStream(pattern) }) { Repository(db).recovery() }
        check(Repository(db).recovery() == Recovery.PREPARED_QUARANTINED)
    }
    JdbcTestDriver("jdbc:sqlite:${preparedFile.absolutePath}").use { db ->
        val repo = Repository(db); check(repo.recovery() == Recovery.PREPARED_QUARANTINED)
        check(runCatching { repo.snapshot("e1b") }.isFailure)
    }
    val reservedFile = File(dir, "reserved.db")
    JdbcTestDriver("jdbc:sqlite:${reservedFile.absolutePath}").use { db ->
        val repo = Repository(db); val runner = DiagnosticRunner { }
        val snap = runner.prepare(repo, db, { ByteArrayInputStream(pattern) }) { Repository(db).recovery() }
        runner.reserve(repo, snap) { Repository(db).recovery() }
        check(runCatching { runner.reserve(repo, snap) { Repository(db).recovery() } }.isFailure)
    }
    JdbcTestDriver("jdbc:sqlite:${reservedFile.absolutePath}").use { db ->
        val repo = Repository(db); check(repo.recovery() == Recovery.INTERRUPTED_UNCERTAIN)
        check(runCatching { repo.snapshot("e1b") }.isFailure)
    }
    val report = File(dir, "report.log"); val journal = BoundedJournal(report)
    journal.append("stage=test"); check(report.readText().contains("stage=test"))
    val original = ByteArray(BoundedJournal.MAX_REPORT_BYTES.toInt()) { 65 }; report.writeBytes(original)
    check(runCatching { journal.append("overflow") }.isFailure)
    check(report.readBytes().contentEquals(original))
    val copy = java.io.ByteArrayOutputStream(); journal.copyTo(copy); check(copy.toByteArray().contentEquals(original))
    println("PASS E3-B host: reapertura PREPARED y RESERVED, cuarentena, bloqueo de reanudación y reserva única")
}
