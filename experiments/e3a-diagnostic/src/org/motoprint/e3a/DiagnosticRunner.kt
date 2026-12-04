// SPDX-License-Identifier: GPL-3.0-or-later
package org.motoprint.e3a

import org.motoprint.persistence.*
import java.io.InputStream
import java.security.MessageDigest

const val E1B_HASH = "75ffab7b9ae9d990d1d108f6c8ca5d1ba1a87aa6afd7dcfde6236736cbad355e"

/** A journal failure never changes the repository or authorizes a retry. */
class DiagnosticRunner(private val record: (String) -> Unit) {
    var journalFailed = false
        private set
    private fun event(s: String) { try { record(s) } catch (_: Exception) { journalFailed = true } }
    fun prepare(repo: Repository, driver: SqlDriver, open: () -> InputStream, recover: () -> Recovery): ValidatedSnapshot {
        var stage = "recovery"
        try {
            val result = repo.recovery()
            val recoveryError = (driver as? DiagnosticFailureSource)?.lastFailure?.let { SafeDiagnostics.exceptionTypes(it) } ?: "none"
            val metadata = try { SafeDiagnostics.inventory(driver) } catch (e: Exception) { "metadata_error=${SafeDiagnostics.exceptionTypes(e)}" }
            event("stage=recovery expected=${Recovery.EMPTY_EXPLICIT_SIMULATION_PROVISION_REQUIRED} obtained=$result recovery_exception_types=$recoveryError $metadata")
            if (result != Recovery.EMPTY_EXPLICIT_SIMULATION_PROVISION_REQUIRED) throw ClosedException("Recuperación inicial: esperado=${Recovery.EMPTY_EXPLICIT_SIMULATION_PROVISION_REQUIRED}, obtenido=$result")
            check(!journalFailed) { "No se aprovisiona sin diagnóstico persistido" }
            stage = "provision"
            event("stage=provision status=begin")
            repo.provisionNewSimulation(LegacyStatus.NONE_CONFIRMED)
            event("stage=provision status=committed DURABLE: provisión experimental confirmada")
            stage = "import"
            event("stage=import status=begin")
            repo.importGeneration("e1b", open(), MAX_PATTERN_BYTES, E1B_HASH)
            event("DURABLE: importación confirmada")
            stage = "validate_recovery"
            val recovered = recover()
            event("stage=validate_recovery expected=${Recovery.PREPARED_QUARANTINED} obtained=$recovered")
            check(recovered == Recovery.PREPARED_QUARANTINED) { "Recuperación de PREPARED: obtenido=$recovered" }
            stage = "snapshot_validation"
            val snapshot = repo.snapshot("e1b")
            val digest = MessageDigest.getInstance("SHA-256")
            var count = 0
            snapshot.open().use { reconstructed -> open().use { original ->
                val a = ByteArray(CHUNK_BYTES); val b = ByteArray(CHUNK_BYTES)
                while (true) {
                    var filled = 0
                    while (filled < a.size) { val n = reconstructed.read(a, filled, a.size - filled); if (n < 0) break; check(n > 0); filled += n }
                    if (filled == 0) break
                    var read = 0
                    while (read < filled) { val n = original.read(b, read, filled - read); check(n > 0) { "Patrón cambió o terminó antes" }; read += n }
                    for (i in 0 until filled) check(a[i] == b[i]) { "Reconstrucción distinta" }
                    digest.update(a, 0, filled); count += filled
                }
                check(original.read() == -1) { "Patrón excedido" }
            } }
            val hash = digest.digest().joinToString("") { "%02x".format(it.toInt() and 255) }
            val chunks = driver.transaction { (it.one("SELECT count(*) FROM chunks WHERE generation_id=?", listOf("e1b"))!![0] as Number).toInt() }
            check(count == MAX_PATTERN_BYTES && hash == E1B_HASH && chunks == (MAX_PATTERN_BYTES + CHUNK_BYTES - 1) / CHUNK_BYTES)
            event("DIAGNÓSTICO: $count bytes; $chunks fragmentos; SHA-256 $hash; reconstrucción idéntica")
            check(!journalFailed) { "No se habilita reserva sin evidencia diagnóstica" }
            return snapshot
        } catch (e: Exception) {
            event("ERROR importación: stage=$stage exception_types=${SafeDiagnostics.exceptionTypes(e)} memoria=${repo.memoryStatus()}")
            throw e
        }
    }
    private var reservationAttempted = false
    @Synchronized fun reserve(repo: Repository, snapshot: ValidatedSnapshot, recover: () -> Recovery) {
        check(!reservationAttempted) { "La prueba de reserva ya fue intentada" }
        reservationAttempted = true
        try {
            check(!journalFailed) { "No se reserva sin evidencia diagnóstica" }
            repo.reserve(snapshot, "simulation")
            event("DURABLE: reserva confirmada")
            check(!journalFailed) { "Reserva consumida; fallo al guardar evidencia" }
            check(recover() == Recovery.INTERRUPTED_UNCERTAIN)
            event("DIAGNÓSTICO PASS: reserva consumida; RESERVED incierto al recuperar; sin reintento automático")
        } catch (e: Exception) {
            event("ERROR reserva: exception_types=${SafeDiagnostics.exceptionTypes(e)} memoria=${repo.memoryStatus()}")
            throw e
        }
    }
}
