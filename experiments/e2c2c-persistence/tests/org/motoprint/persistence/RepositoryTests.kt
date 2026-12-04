// SPDX-License-Identifier: GPL-3.0-or-later
package org.motoprint.persistence

import java.io.ByteArrayInputStream
import java.io.File
import java.io.InputStream
import java.security.MessageDigest
import java.util.concurrent.CountDownLatch
import java.util.concurrent.atomic.AtomicInteger

private fun fails(block: () -> Unit) { try { block(); error("Se esperaba rechazo") } catch (_: ClosedException) { } catch (_: RejectedException) { } catch (_: AssertionError) { } }
private fun hash(bytes: ByteArray) = MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it.toInt() and 255) }
fun main(args: Array<String>) {
    val rt = Runtime.getRuntime(); val startHeap = rt.totalMemory() - rt.freeMemory()
    val data = File(args[0]).readBytes(); val digest = "75ffab7b9ae9d990d1d108f6c8ca5d1ba1a87aa6afd7dcfde6236736cbad355e"
    check(data.size == MAX_PATTERN_BYTES && hash(data) == digest)
    fun provision(db: JdbcTestDriver): Repository = Repository(db).apply { provisionNewSimulation(LegacyStatus.NONE_CONFIRMED) }
    fun imported(db: JdbcTestDriver): Repository = provision(db).apply { importGeneration("generation1", ByteArrayInputStream(data), data.size, digest) }
    fun committed(point: JdbcTestDriver.Fault) = point == JdbcTestDriver.Fault.AFTER_COMMIT || point == JdbcTestDriver.Fault.FATAL_AFTER_COMMIT
    fun expectedCrash(stage: String, point: JdbcTestDriver.Fault): Recovery = when (stage) {
        "provision" -> if (committed(point)) Recovery.PROVISIONED_NO_GENERATION_BLOCKED else Recovery.EMPTY_EXPLICIT_SIMULATION_PROVISION_REQUIRED
        "import" -> if (committed(point)) Recovery.PREPARED_QUARANTINED else Recovery.PROVISIONED_NO_GENERATION_BLOCKED
        "reserve" -> if (committed(point)) Recovery.INTERRUPTED_UNCERTAIN else Recovery.PREPARED_QUARANTINED
        "start", "checkpoint", "abort" -> Recovery.INTERRUPTED_UNCERTAIN
        "finish" -> if (committed(point)) Recovery.TERMINAL_CONSUMED else Recovery.INTERRUPTED_UNCERTAIN
        else -> error(stage)
    }
    JdbcTestDriver().use { db ->
        val repo = Repository(db)
        check(repo.recovery() == Recovery.EMPTY_EXPLICIT_SIMULATION_PROVISION_REQUIRED)
        fails { repo.importGeneration("g", ByteArrayInputStream(data), data.size, digest) }
        repo.provisionNewSimulation(LegacyStatus.NONE_CONFIRMED)
        repo.importGeneration("generation1", ByteArrayInputStream(data), data.size, digest)
        val snap = repo.snapshot("generation1"); check(snap.open().use { it.readBytes() }.contentEquals(data))
        fails { repo.snapshot("generation1") }
        check(repo.memoryStatus() == MemoryStatus.HEALTHY)
        val forged = ValidatedSnapshot.create(Any(), "generation1", data.size, digest, ByteArray(data.size))
        fails { repo.reserve(forged, "forged") }
        val leakedCopy = snap.open().use { it.readBytes() }; leakedCopy[0] = (leakedCopy[0].toInt() xor 1).toByte()
        check(snap.open().use { it.readBytes() }.contentEquals(data))
        val count = db.transaction { (it.one("SELECT count(*) FROM chunks WHERE generation_id=?", listOf("generation1"))!![0] as Number).toInt() }
        check(count == (data.size + CHUNK_BYTES - 1) / CHUNK_BYTES)
        val successes = AtomicInteger(0); val rejection = AtomicInteger(0); val go = CountDownLatch(1)
        val workers = (1..2).map { n -> Thread { go.await(); try { repo.reserve(snap, "job$n"); successes.incrementAndGet() } catch (_: RejectedException) { rejection.incrementAndGet() } }.apply { start() } }
        go.countDown(); workers.forEach { it.join() }; check(successes.get() == 1 && rejection.get() == 1)
        val job = db.transaction { it.one("SELECT job_id FROM generations WHERE slot=?", listOf(1))!![0] as String }
        repo.markStarted(job); repo.checkpoint(job, data.size.toLong(), data.size.toLong(), 103)
        repo.finish(job, EndState.COMPLETED, data.size.toLong(), data.size.toLong(), 103, null)
        check(Repository(db).recovery() == Recovery.TERMINAL_CONSUMED)
        val durable = Repository(db).inspect()!!
        check(durable.state == "COMPLETED" && durable.job == job && durable.accepted == data.size.toLong() && durable.calls == 103 && durable.used)
        fails { repo.reserve(snap, "job3") }
        println("PASS PRN real: ${data.size} bytes, $count fragmentos, snapshot idéntico; dos reservas → una; terminal consumido")
    }
    for (stage in listOf("provision", "import", "reserve", "start", "checkpoint", "finish", "abort")) for (point in listOf(JdbcTestDriver.Fault.BEFORE_BEGIN, JdbcTestDriver.Fault.BEFORE_COMMIT, JdbcTestDriver.Fault.AFTER_COMMIT, JdbcTestDriver.Fault.FATAL_BEFORE_COMMIT, JdbcTestDriver.Fault.FATAL_AFTER_COMMIT)) {
        JdbcTestDriver().use { db ->
            var repo = Repository(db); var snap: ValidatedSnapshot? = null
            if (stage != "provision") repo.provisionNewSimulation(LegacyStatus.NONE_CONFIRMED)
            if (stage !in listOf("provision", "import")) { repo.importGeneration("generation1", ByteArrayInputStream(data), data.size, digest); snap = repo.snapshot("generation1") }
            if (stage in listOf("start", "checkpoint", "finish", "abort")) repo.reserve(snap!!, "job")
            if (stage in listOf("checkpoint", "finish")) repo.markStarted("job")
            db.fault = point
            fails { when (stage) {
                "provision" -> repo.provisionNewSimulation(LegacyStatus.NONE_CONFIRMED)
                "import" -> repo.importGeneration("generation1", ByteArrayInputStream(data), data.size, digest)
                "reserve" -> repo.reserve(snap!!, "job")
                "start" -> repo.markStarted("job")
                "checkpoint" -> repo.checkpoint("job", 100, 100, 1)
                "finish" -> repo.finish("job", EndState.COMPLETED, data.size.toLong(), data.size.toLong(), 103, null)
                "abort" -> repo.abortReserved("job", "cancelado")
            } }
            check(repo.recovery() == Recovery.MEMORY_FAILURE_BLOCKED) { "$stage/$point no bloqueó memoria" }
            check(repo.memoryStatus() == if (stage in listOf("provision", "import")) MemoryStatus.BLOCKED else MemoryStatus.RESULT_UNCERTAIN)
            fails { repo.inspect() }
            val expected = expectedCrash(stage, point); val recovered = Repository(db).recovery()
            if (stage == "abort" && committed(point)) check(recovered == Recovery.TERMINAL_CONSUMED)
            else check(recovered == expected) { "$stage/$point: $recovered != $expected" }
            if (snap != null) fails { Repository(db).reserve(snap, "repeat") }
        }
    }
    println("PASS 35 excepciones y errores fatales antes/después del commit: bloqueo en memoria y recuperación conservadora")
    for (fault in listOf(JdbcTestDriver.Fault.REJECT_BEFORE_COMMIT, JdbcTestDriver.Fault.REJECT_AFTER_COMMIT)) JdbcTestDriver().use { db ->
        val repo = imported(db); val snapshot = repo.snapshot("generation1"); db.fault = fault
        fails { repo.reserve(snapshot, "job") }
        check(repo.memoryStatus() == MemoryStatus.RESULT_UNCERTAIN && repo.recovery() == Recovery.MEMORY_FAILURE_BLOCKED)
        check(Repository(db).recovery() == if (fault == JdbcTestDriver.Fault.REJECT_AFTER_COMMIT) Recovery.INTERRUPTED_UNCERTAIN else Recovery.PREPARED_QUARANTINED)
    }
    println("PASS rechazo emitido por el driver antes/después de commit bloquea; rechazo por reserva ya consumida no bloquea al ganador")
    for (statement in listOf(1, 2, 53, 104, 105)) for (after in listOf(false, true)) JdbcTestDriver().use { db ->
        val repo = provision(db); db.sqlFault = Pair(statement, after)
        fails { repo.importGeneration("generation1", ByteArrayInputStream(data), data.size, digest) }
        check(repo.recovery() == Recovery.MEMORY_FAILURE_BLOCKED && Repository(db).recovery() == Recovery.PROVISIONED_NO_GENERATION_BLOCKED)
    }
    println("PASS 10 fallos antes/después de SQL durante importación: rollback de generación y fragmentos")
    for (kind in listOf("missing", "altered", "reordered", "duplicate")) JdbcTestDriver().use { db ->
        val repo = imported(db)
        when (kind) {
            "missing" -> db.transaction { it.exec("DELETE FROM chunks WHERE generation_id=? AND ordinal=?", listOf("generation1", 1)) }
            "altered" -> db.transaction { tx -> val b = (tx.one("SELECT payload FROM chunks WHERE generation_id=? AND ordinal=?", listOf("generation1", 0))!![0] as ByteArray); b[0] = (b[0].toInt() xor 1).toByte(); tx.exec("UPDATE chunks SET payload=? WHERE generation_id=? AND ordinal=?", listOf(b, "generation1", 0)) }
            "reordered" -> db.transaction { tx -> val a = tx.one("SELECT payload FROM chunks WHERE generation_id=? AND ordinal=?", listOf("generation1", 0))!![0] as ByteArray; val b = tx.one("SELECT payload FROM chunks WHERE generation_id=? AND ordinal=?", listOf("generation1", 1))!![0] as ByteArray; tx.exec("UPDATE chunks SET payload=? WHERE generation_id=? AND ordinal=?", listOf(b, "generation1", 0)); tx.exec("UPDATE chunks SET payload=? WHERE generation_id=? AND ordinal=?", listOf(a, "generation1", 1)) }
            "duplicate" -> { var rejected = false; try { db.transaction { it.exec("INSERT INTO chunks(generation_id,ordinal,payload) VALUES(?,?,?)", listOf("generation1", 0, byteArrayOf(1))) } } catch (_: Exception) { rejected = true }; check(rejected) }
        }
        if (kind == "duplicate") check(Repository(db).recovery() == Recovery.PREPARED_QUARANTINED)
        else { check(Repository(db).recovery() == Recovery.INVALID_OR_UNKNOWN_BLOCKED); fails { repo.snapshot("generation1") } }
    }
    println("PASS fragmentos ausentes, alterados y reordenados detectados; duplicados rechazados por clave primaria")
    for (legacy in listOf(LegacyStatus.UNKNOWN, LegacyStatus.INCOMPATIBLE)) JdbcTestDriver().use { db -> val repo = Repository(db); fails { repo.provisionNewSimulation(legacy) }; check(repo.recovery() == Recovery.MEMORY_FAILURE_BLOCKED); fails { repo.provisionNewSimulation(LegacyStatus.NONE_CONFIRMED) } }
    JdbcTestDriver().use { db -> db.transaction { it.exec("PRAGMA user_version = 99") }; check(Repository(db).recovery() == Recovery.INVALID_OR_UNKNOWN_BLOCKED) }
    JdbcTestDriver().use { db -> db.transaction { it.exec("PRAGMA user_version = 1") }; check(Repository(db).recovery() == Recovery.INVALID_OR_UNKNOWN_BLOCKED) }
    JdbcTestDriver().use { db -> db.transaction { it.exec("CREATE TABLE sqliteXlegacy (id INTEGER)") }; val repo = Repository(db); check(repo.recovery() == Recovery.INVALID_OR_UNKNOWN_BLOCKED); fails { repo.provisionNewSimulation(LegacyStatus.NONE_CONFIRMED) } }
    JdbcTestDriver().use { db -> provision(db); db.transaction { it.exec("DELETE FROM settings WHERE id=?", listOf(1)) }; check(Repository(db).recovery() == Recovery.INVALID_OR_UNKNOWN_BLOCKED) }
    JdbcTestDriver().use { db -> imported(db); db.transaction { it.exec("UPDATE generations SET calls=? WHERE slot=?", listOf(4294967297L, 1)) }; check(Repository(db).recovery() == Recovery.INVALID_OR_UNKNOWN_BLOCKED) }
    JdbcTestDriver().use { db -> imported(db); db.transaction { it.exec("CREATE VIEW unexpected AS SELECT id FROM generations") }; check(Repository(db).recovery() == Recovery.INVALID_OR_UNKNOWN_BLOCKED) }
    JdbcTestDriver().use { db ->
        imported(db)
        db.connection.createStatement().use { it.execute("PRAGMA foreign_keys=OFF") }
        db.transaction { it.exec("INSERT INTO chunks(generation_id,ordinal,payload) VALUES(?,?,?)", listOf("orphan", 0, byteArrayOf(1))) }
        db.connection.createStatement().use { it.execute("PRAGMA foreign_keys=ON") }
        check(Repository(db).recovery() == Recovery.INVALID_OR_UNKNOWN_BLOCKED)
    }
    JdbcTestDriver().use { db ->
        val repo = provision(db)
        val interrupted = object : InputStream() { var count = 0; override fun read(): Int = if (count++ < 100) 1 else throw java.io.IOException("interrupción") }
        fails { repo.importGeneration("broken", interrupted, data.size, digest) }
        check(repo.recovery() == Recovery.MEMORY_FAILURE_BLOCKED && Repository(db).recovery() == Recovery.PROVISIONED_NO_GENERATION_BLOCKED)
    }
    JdbcTestDriver().use { db ->
        val repo = provision(db)
        val closingFailure = object : ByteArrayInputStream(data) { override fun close() { throw java.io.IOException("cierre fallido") } }
        fails { repo.importGeneration("generation1", closingFailure, data.size, digest) }
        check(repo.recovery() == Recovery.MEMORY_FAILURE_BLOCKED && Repository(db).recovery() == Recovery.PREPARED_QUARANTINED)
    }
    JdbcTestDriver().use { db ->
        val repo = imported(db); val snapshot = repo.snapshot("generation1")
        check(Repository(db).recovery() == Recovery.PREPARED_QUARANTINED)
        fails { Repository(db).snapshot("generation1") }
        repo.reserve(snapshot, "job"); check(Repository(db).recovery() == Recovery.INTERRUPTED_UNCERTAIN)
        fails { Repository(db).markStarted("job") }
        fails { Repository(db).abortReserved("job", "no") }
        repo.markStarted("job"); check(Repository(db).recovery() == Recovery.INTERRUPTED_UNCERTAIN)
        fails { Repository(db).finish("job", EndState.COMPLETED, data.size.toLong(), data.size.toLong(), 103, null) }
        repo.finish("job", EndState.UNCERTAIN, 100, 50, 1, "fallo simulado")
        check(Repository(db).recovery() == Recovery.TERMINAL_CONSUMED)
        check(Repository(db).inspect()!!.let { it.state == "UNCERTAIN" && it.accepted == 50L && it.error == "fallo simulado" && it.used })
        fails { repo.reserve(snapshot, "other") }
    }
    JdbcTestDriver().use { db ->
        val repo = imported(db); val snapshot = repo.snapshot("generation1")
        repo.reserve(snapshot, "job"); repo.markStarted("job")
        fails { repo.finish("job", EndState.COMPLETED, 100, 50, 1, null) }
        check(repo.recovery() == Recovery.MEMORY_FAILURE_BLOCKED && Repository(db).recovery() == Recovery.INTERRUPTED_UNCERTAIN)
    }
    JdbcTestDriver().use { db ->
        val repo = imported(db); val snapshot = repo.snapshot("generation1")
        repo.reserve(snapshot, "job"); repo.markStarted("job")
        fails { repo.checkpoint("job", 1, 1, 0) }
        check(repo.recovery() == Recovery.MEMORY_FAILURE_BLOCKED && Repository(db).recovery() == Recovery.INTERRUPTED_UNCERTAIN)
    }
    JdbcTestDriver().use { db ->
        val repo = imported(db); val snapshot = repo.snapshot("generation1")
        repo.reserve(snapshot, "job"); repo.abortReserved("job", "cancelado")
        check(Repository(db).recovery() == Recovery.TERMINAL_CONSUMED && Repository(db).inspect()!!.state == "ABORTED")
        fails { repo.reserve(snapshot, "other") }
    }
    for (stage in listOf("PREPARED", "RESERVED", "STARTED", "COMPLETED")) {
        val file = File(args[1], "reopen-$stage.db"); check(!file.exists())
        JdbcTestDriver("jdbc:sqlite:${file.absolutePath}").use { db ->
            val repo = imported(db); val snapshot = repo.snapshot("generation1")
            if (stage != "PREPARED") repo.reserve(snapshot, "job")
            if (stage == "STARTED" || stage == "COMPLETED") repo.markStarted("job")
            if (stage == "COMPLETED") repo.finish("job", EndState.COMPLETED, data.size.toLong(), data.size.toLong(), 103, null)
        }
        JdbcTestDriver("jdbc:sqlite:${file.absolutePath}").use { db ->
            val repo = Repository(db)
            val expected = when (stage) { "PREPARED" -> Recovery.PREPARED_QUARANTINED; "COMPLETED" -> Recovery.TERMINAL_CONSUMED; else -> Recovery.INTERRUPTED_UNCERTAIN }
            check(repo.recovery() == expected)
            fails { repo.snapshot("generation1") }
            fails { repo.markStarted("job") }
            fails { repo.finish("job", EndState.COMPLETED, data.size.toLong(), data.size.toLong(), 103, null) }
        }
    }
    println("PASS reapertura SQLite en archivo: PREPARED en cuarentena, RESERVED/STARTED inciertos, terminal consumido; sesiones nuevas no avanzan trabajos")
    val sharedFile = File(args[1], "two-connections.db"); check(!sharedFile.exists())
    JdbcTestDriver("jdbc:sqlite:${sharedFile.absolutePath}").use { db1 ->
        val owner = imported(db1); val snapshot = owner.snapshot("generation1")
        JdbcTestDriver("jdbc:sqlite:${sharedFile.absolutePath}").use { db2 ->
            val other = Repository(db2)
            check(other.recovery() == Recovery.PREPARED_QUARANTINED)
            fails { other.reserve(snapshot, "other") }
            owner.reserve(snapshot, "job")
            check(other.recovery() == Recovery.INTERRUPTED_UNCERTAIN)
            fails { other.markStarted("job") }
        }
    }
    println("PASS conexiones independientes: sesión ajena no reserva snapshot ni avanza trabajo")
    val finalHeap = rt.totalMemory() - rt.freeMemory()
    println("PASS vacío y legado bloqueados, versión desconocida/corrupta, interrupción importación, PREPARED en cuarentena, RESERVED/STARTED incierto y terminal consumido")
    println("Tamaño PRN=$MAX_PATTERN_BYTES; chunk máximo=$CHUNK_BYTES; heap JVM muestras inicio=$startHeap final=$finalHeap bytes (no es pico, incluye SQLite JDBC y fixtures)")
}
