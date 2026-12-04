// SPDX-License-Identifier: GPL-3.0-or-later
package org.motoprint.persistence

import java.io.ByteArrayInputStream
import java.io.InputStream
import java.security.MessageDigest

const val MAX_PATTERN_BYTES = 1_674_316
const val CHUNK_BYTES = 16_384

enum class LegacyStatus { NONE_CONFIRMED, INCOMPATIBLE, UNKNOWN }
enum class Recovery { EMPTY_EXPLICIT_SIMULATION_PROVISION_REQUIRED, PROVISIONED_NO_GENERATION_BLOCKED, PREPARED_QUARANTINED, INTERRUPTED_UNCERTAIN, TERMINAL_CONSUMED, INVALID_OR_UNKNOWN_BLOCKED, MEMORY_FAILURE_BLOCKED }
enum class MemoryStatus { HEALTHY, BLOCKED, RESULT_UNCERTAIN }
enum class EndState { COMPLETED, UNCERTAIN }
data class Record(val id: String, val state: String, val length: Int, val hash: String, val used: Boolean, val job: String?, val read: Long, val accepted: Long, val calls: Int, val outcome: String?, val error: String?)
class ClosedException(message: String, cause: Throwable? = null): IllegalStateException(message, cause)
class RejectedException(message: String): IllegalStateException(message)

/** The mutable bytes never escape; access is read-only through an InputStream. */
class ValidatedSnapshot private constructor(private val owner: Any, val generation: String, val length: Int, val sha256: String, private val bytes: ByteArray) {
    internal companion object { fun create(owner: Any, generation: String, length: Int, sha256: String, bytes: ByteArray) = ValidatedSnapshot(owner, generation, length, sha256, bytes) }
    internal fun isOwnedBy(candidate: Any): Boolean = owner === candidate
    fun open(): InputStream = ByteArrayInputStream(bytes)
}

/** Stage 1: simulation provisioning only. No transport or app integration. */
class Repository(private val db: SqlDriver) {
    private val owner = Any()
    private var memoryFailure = false
    private var provisionedInSession = false
    private var importedGeneration: String? = null
    private var activeJob: String? = null
    private var reservationAttempted = false
    private var snapshotIssued = false
    private fun ensureHealthy() { if (memoryFailure) throw ClosedException("Repositorio bloqueado por error o commit ambiguo") }
    private fun <T> write(block: (SqlTx) -> T): T {
        ensureHealthy()
        return try { db.transaction(block) } catch (e: Throwable) { memoryFailure = true; if (e is Error) throw e; throw ClosedException("Escritura fallida o ambigua; bloqueado", e) }
    }
    private fun <T> read(block: (SqlTx) -> T): T {
        ensureHealthy()
        return try { db.transaction(block) } catch (e: Throwable) { memoryFailure = true; if (e is Error) throw e; throw ClosedException("Lectura inválida o ambigua; bloqueado", e) }
    }
    private fun version(tx: SqlTx) = (tx.one("PRAGMA user_version")?.get(0) as? Number)?.toInt() ?: error("Versión ausente")
    private fun validId(id: String) = id.matches(Regex("[A-Za-z0-9_-]{1,80}"))
    private fun settings(tx: SqlTx) {
        check(version(tx) == Schema.VERSION) { "Versión desconocida" }
        val objects = (tx.one("SELECT count(*) FROM sqlite_master WHERE name NOT GLOB ?", listOf("sqlite_*"))!![0] as Number).toInt()
        check(objects == Schema.statements.size) { "Objetos de esquema inesperados" }
        listOf("settings", "generations", "chunks").forEachIndexed { i, name ->
            val sql = tx.one("SELECT sql FROM sqlite_master WHERE type=? AND name=?", listOf("table", name))?.get(0) as? String
            check(sql == Schema.statements[i]) { "Esquema inválido para $name" }
        }
        check((tx.one("SELECT count(*) FROM settings")!![0] as Number).toInt() == 1) { "Provisión ambigua" }
        check(tx.one("PRAGMA foreign_key_check") == null) { "Referencias SQLite inválidas" }
        val row = tx.one("SELECT schema_version,mode FROM settings WHERE id=?", listOf(1)) ?: error("Registro de provisión ausente")
        check((row[0] as Number).toLong() == Schema.VERSION.toLong() && row[1] == "SIMULATION_ONLY") { "Provisión inválida" }
    }
    private fun getRecord(tx: SqlTx): Record? {
        val count = (tx.one("SELECT count(*) FROM generations")!![0] as Number).toLong()
        check(count in 0..1) { "Generaciones ambiguas" }
        if (count == 0L) return null
        val r = tx.one("SELECT id,state,expected_len,sha256,used,job_id,read_bytes,accepted,calls,outcome,error FROM generations WHERE slot=?", listOf(1)) ?: error("Generación no válida")
        val used = (r[4] as Number).toLong(); check(used == 0L || used == 1L) { "Reserva inválida" }
        val length = (r[2] as Number).toLong(); check(length in 1..MAX_PATTERN_BYTES.toLong()) { "Longitud inválida" }
        val calls = (r[8] as Number).toLong(); check(calls in 0..Int.MAX_VALUE.toLong()) { "Número de llamadas inválido" }
        return Record(r[0] as String, r[1] as String, length.toInt(), r[3] as String, used == 1L, r[5] as String?, (r[6] as Number).toLong(), (r[7] as Number).toLong(), calls.toInt(), r[9] as String?, r[10] as String?)
    }
    /** Explicit human-selected SIMULATION provisioning; legacy UNKNOWN and INCOMPATIBLE always block. */
    @Synchronized fun provisionNewSimulation(legacy: LegacyStatus) {
        ensureHealthy()
        if (legacy != LegacyStatus.NONE_CONFIRMED) { memoryFailure = true; throw ClosedException("Estado heredado no reconocido o incompatible") }
        write { tx ->
            check(version(tx) == 0) { "No se aprovisiona una base ya existente" }
            val tables = (tx.one("SELECT count(*) FROM sqlite_master WHERE name NOT GLOB ?", listOf("sqlite_*"))!![0] as Number).toLong()
            check(tables == 0L) { "Base no vacía o heredada" }
            Schema.statements.forEach { tx.exec(it) }
            tx.exec("INSERT INTO settings(id,schema_version,mode) VALUES(?,?,?)", listOf(1, Schema.VERSION, "SIMULATION_ONLY"))
            tx.exec("PRAGMA user_version = 1")
        }
        provisionedInSession = true
    }
    @Synchronized fun importGeneration(id: String, input: InputStream, expectedLength: Int, expectedHash: String) {
        ensureHealthy(); if (!provisionedInSession) throw ClosedException("Sin provisión explícita en esta sesión")
        require(validId(id) && expectedLength in 1..MAX_PATTERN_BYTES && expectedHash.matches(Regex("[0-9a-f]{64}")))
        try { input.use { stream -> write { tx ->
            settings(tx); check(getRecord(tx) == null) { "Generación existente: no se reemplaza" }
            tx.exec("INSERT INTO generations(id,slot,state,expected_len,sha256,used) VALUES(?,?,?,?,?,?)", listOf(id, 1, "IMPORTING", expectedLength, expectedHash, 0))
            val digest = MessageDigest.getInstance("SHA-256"); val b = ByteArray(CHUNK_BYTES)
            var remaining = expectedLength; var index = 0
            while (remaining > 0) {
                val target = minOf(CHUNK_BYTES, remaining); var filled = 0
                while (filled < target) { val n = stream.read(b, filled, target - filled); check(n > 0) { "EOF prematuro o lectura sin progreso" }; filled += n }
                digest.update(b, 0, target)
                check(tx.exec("INSERT INTO chunks(generation_id,ordinal,payload) VALUES(?,?,?)", listOf(id, index, b.copyOf(target))) == 1)
                remaining -= target; index++
            }
            check(stream.read() == -1) { "Longitud excedida" }
            val hash = digest.digest().joinToString("") { "%02x".format(it.toInt() and 255) }
            check(hash == expectedHash) { "SHA-256 incorrecto" }
            check(tx.exec("UPDATE generations SET state=? WHERE id=? AND state=? AND used=?", listOf("PREPARED", id, "IMPORTING", 0)) == 1)
        } } } catch (e: Throwable) { memoryFailure = true; if (e is Error) throw e; throw ClosedException("Importación fallida o cierre ambiguo; bloqueado", e) }
        importedGeneration = id
    }
    @Synchronized fun snapshot(id: String): ValidatedSnapshot {
        ensureHealthy(); if (!provisionedInSession || importedGeneration != id) throw ClosedException("PREPARED recuperado bloqueado")
        if (snapshotIssued) throw RejectedException("Snapshot ya emitido en esta sesión")
        val snapshot = read { tx ->
            settings(tx); val rec = getRecord(tx) ?: error("Registro ausente")
            check(rec.id == id && rec.state == "PREPARED" && !rec.used && rec.job == null && rec.length in 1..MAX_PATTERN_BYTES && rec.hash.matches(Regex("[0-9a-f]{64}")))
            val count = (tx.one("SELECT count(*) FROM chunks WHERE generation_id=?", listOf(id))!![0] as Number).toInt()
            val expectedCount = (rec.length + CHUNK_BYTES - 1) / CHUNK_BYTES
            check(count == expectedCount) { "Número de fragmentos incorrecto" }
            val all = ByteArray(rec.length); var pos = 0
            for (idx in 0 until expectedCount) {
                val row = tx.one("SELECT ordinal,payload FROM chunks WHERE generation_id=? AND ordinal=?", listOf(id, idx)) ?: error("Fragmento ausente")
                val ordinal = (row[0] as Number).toInt(); val bytes = row[1] as ByteArray
                val expected = minOf(CHUNK_BYTES, rec.length - pos)
                check(ordinal == idx && bytes.size == expected) { "Fragmento desordenado o incompleto" }
                System.arraycopy(bytes, 0, all, pos, expected); pos += expected
            }
            val hash = MessageDigest.getInstance("SHA-256").digest(all).joinToString("") { "%02x".format(it.toInt() and 255) }
            check(hash == rec.hash) { "SHA-256 de snapshot incorrecto" }
            ValidatedSnapshot.create(owner, id, rec.length, hash, all)
        }
        snapshotIssued = true
        return snapshot
    }
    @Synchronized fun reserve(snapshot: ValidatedSnapshot, job: String) {
        ensureHealthy(); require(validId(job))
        if (!provisionedInSession || importedGeneration != snapshot.generation || !snapshot.isOwnedBy(owner)) throw ClosedException("Snapshot no autorizado por esta sesión")
        reservationAttempted = true
        val reserved = write { tx ->
            settings(tx); val r = getRecord(tx) ?: error("Registro ausente")
            if (!(r.id == snapshot.generation && r.length == snapshot.length && r.hash == snapshot.sha256 && r.state == "PREPARED" && !r.used && r.job == null)) false
            else when (tx.exec("UPDATE generations SET state=?,used=?,job_id=? WHERE id=? AND state=? AND used=?", listOf("RESERVED", 1, job, snapshot.generation, "PREPARED", 0))) {
                0 -> false
                1 -> true
                else -> error("Conteo de reserva inválido")
            }
        }
        if (!reserved) throw RejectedException("Generación ya consumida o no preparada")
        activeJob = job
    }
    private fun requireActive(job: String) { ensureHealthy(); if (activeJob != job) throw ClosedException("Trabajo no autorizado por esta sesión") }
    @Synchronized fun markStarted(job: String) { requireActive(job); write { tx -> settings(tx); check(tx.exec("UPDATE generations SET state=? WHERE job_id=? AND state=? AND used=?", listOf("STARTED", job, "RESERVED", 1)) == 1) } }
    @Synchronized fun checkpoint(job: String, readBytes: Long, accepted: Long, calls: Int) { requireActive(job); write { tx ->
        settings(tx); val r = getRecord(tx) ?: error("Registro ausente")
        check(r.job == job && r.state == "STARTED" && r.used && readBytes in r.read..r.length.toLong() && accepted in r.accepted..readBytes && calls >= r.calls && (accepted == 0L || calls > 0) && (accepted == r.accepted || calls > r.calls))
        check(tx.exec("UPDATE generations SET read_bytes=?,accepted=?,calls=? WHERE job_id=? AND state=? AND used=?", listOf(readBytes, accepted, calls, job, "STARTED", 1)) == 1)
    } }
    @Synchronized fun finish(job: String, result: EndState, readBytes: Long, accepted: Long, calls: Int, error: String?) { requireActive(job); write { tx ->
        settings(tx); val r = getRecord(tx) ?: error("Registro ausente")
        check(r.job == job && r.state == "STARTED" && r.used && readBytes in r.read..r.length.toLong() && accepted in r.accepted..readBytes && calls >= r.calls && (accepted == 0L || calls > 0) && (accepted == r.accepted || calls > r.calls))
        if (result == EndState.COMPLETED) check(readBytes == r.length.toLong() && accepted == r.length.toLong() && calls > 0 && error == null)
        else check(!error.isNullOrBlank()) { "Resultado incierto requiere diagnóstico" }
        check(tx.exec("UPDATE generations SET state=?,read_bytes=?,accepted=?,calls=?,outcome=?,error=? WHERE job_id=? AND state=? AND used=?", listOf(result.name, readBytes, accepted, calls, result.name, error, job, "STARTED", 1)) == 1)
    }; activeJob = null }
    @Synchronized fun abortReserved(job: String, error: String) { requireActive(job); require(error.isNotBlank()); write { tx -> settings(tx); check(tx.exec("UPDATE generations SET state=?,outcome=?,error=? WHERE job_id=? AND state=? AND used=?", listOf("ABORTED", "ABORTED", error, job, "RESERVED", 1)) == 1) }; activeJob = null }
    /** Validated durable record for display; never permits operations or clears a memory latch. */
    @Synchronized fun memoryStatus(): MemoryStatus = if (!memoryFailure) MemoryStatus.HEALTHY else if (reservationAttempted) MemoryStatus.RESULT_UNCERTAIN else MemoryStatus.BLOCKED
    @Synchronized fun inspect(): Record? = read { tx ->
        settings(tx)
        val r = getRecord(tx)
        if (r != null) {
            check(validRecord(r)) { "Registro inválido" }
            if (r.state == "PREPARED") check(validChunks(tx, r)) { "Fragmentos inválidos" }
        }
        r
    }
    @Synchronized fun recovery(): Recovery {
        if (memoryFailure) return Recovery.MEMORY_FAILURE_BLOCKED
        return try { val outcome = db.transaction { tx ->
            check(tx.one("PRAGMA quick_check(1)")?.get(0) == "ok") { "Integridad SQLite inválida" }
            val v = version(tx)
            if (v == 0) {
                val count = (tx.one("SELECT count(*) FROM sqlite_master WHERE name NOT GLOB ?", listOf("sqlite_*"))!![0] as Number).toInt()
                if (count == 0) Recovery.EMPTY_EXPLICIT_SIMULATION_PROVISION_REQUIRED else Recovery.INVALID_OR_UNKNOWN_BLOCKED
            } else {
                settings(tx)
                val r = getRecord(tx)
                when {
                    r == null -> Recovery.PROVISIONED_NO_GENERATION_BLOCKED
                    !validRecord(r) -> Recovery.INVALID_OR_UNKNOWN_BLOCKED
                    r.state == "PREPARED" && !r.used && r.job == null && validChunks(tx, r) -> Recovery.PREPARED_QUARANTINED
                    (r.state == "RESERVED" || r.state == "STARTED") && r.used && r.job != null -> Recovery.INTERRUPTED_UNCERTAIN
                    r.state in listOf("COMPLETED", "UNCERTAIN", "ABORTED") && r.used && r.job != null -> Recovery.TERMINAL_CONSUMED
                    else -> Recovery.INVALID_OR_UNKNOWN_BLOCKED
                }
            }
        }; if (outcome == Recovery.INVALID_OR_UNKNOWN_BLOCKED) memoryFailure = true; outcome
        } catch (e: Throwable) { memoryFailure = true; if (e is Error) throw e; Recovery.INVALID_OR_UNKNOWN_BLOCKED }
    }
    private fun validChunks(tx: SqlTx, r: Record): Boolean {
        val expectedCount = (r.length + CHUNK_BYTES - 1) / CHUNK_BYTES
        if ((tx.one("SELECT count(*) FROM chunks WHERE generation_id=?", listOf(r.id))!![0] as Number).toInt() != expectedCount) return false
        val digest = MessageDigest.getInstance("SHA-256"); var total = 0
        for (i in 0 until expectedCount) {
            val row = tx.one("SELECT ordinal,payload FROM chunks WHERE generation_id=? AND ordinal=?", listOf(r.id, i)) ?: return false
            val blob = row[1] as ByteArray
            if ((row[0] as Number).toInt() != i || blob.size != minOf(CHUNK_BYTES, r.length - total)) return false
            digest.update(blob); total += blob.size
        }
        return digest.digest().joinToString("") { "%02x".format(it.toInt() and 255) } == r.hash
    }
    private fun validRecord(r: Record): Boolean = validId(r.id) && r.length in 1..MAX_PATTERN_BYTES && r.hash.matches(Regex("[0-9a-f]{64}")) && r.read in 0..r.length.toLong() && r.accepted in 0..r.read && r.calls >= 0 && (r.accepted == 0L || r.calls > 0) && (r.job == null || validId(r.job)) && when (r.state) {
        "PREPARED", "IMPORTING" -> !r.used && r.job == null && r.outcome == null && r.error == null && r.read == 0L && r.accepted == 0L && r.calls == 0
        "RESERVED" -> r.used && r.job != null && r.outcome == null && r.error == null && r.read == 0L && r.accepted == 0L && r.calls == 0
        "STARTED" -> r.used && r.job != null && r.outcome == null && r.error == null
        "COMPLETED" -> r.used && r.job != null && r.outcome == "COMPLETED" && r.error == null && r.read == r.length.toLong() && r.accepted == r.length.toLong() && r.calls > 0
        "UNCERTAIN", "ABORTED" -> r.used && r.job != null && r.outcome == r.state && !r.error.isNullOrBlank()
        else -> false
    }
}
