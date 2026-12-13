// SPDX-License-Identifier: GPL-3.0-or-later
package org.motoprint.e2p4dryrun

import org.motoprint.e2p32.Custody
import org.motoprint.e2p4.*
import org.motoprint.persistence.SqlDriver
import org.motoprint.persistence.ValidatedSnapshot
import java.io.ByteArrayInputStream
import java.io.InputStream
import java.security.MessageDigest
import java.util.concurrent.atomic.AtomicBoolean

/**
 * The rehearsal over the E2-P4 authority, one explicit call per step. No retries and no USB operation of its own.
 * [candidates] must be the enumeration of the same port the authority was built with: the key that select() returns
 * is the only one the authorization and the consent ever carry. Opening and writing happen inside PhysicalAuthority.
 */
class RehearsalController(
    private val authority: PhysicalAuthority,
    private val authorityDb: SqlDriver,
    private val custody: Custody,
    private val permissions: UsbPermissionRequester,
    private val candidates: () -> List<UsbCandidate>,
    private val record: (String) -> Unit,
    private val prnLength: Int = PRN_LENGTH,
    private val prnSha256: String = PRN_SHA256,
    private val config: Config = Config(),
) {
    companion object {
        const val PRN_LENGTH = 1_674_316
        const val PRN_SHA256 = "75ffab7b9ae9d990d1d108f6c8ca5d1ba1a87aa6afd7dcfde6236736cbad355e"
        const val AUTHORIZATION = "e2p4c-dryrun"
        const val JOB = "e2p4c-rehearsal"
        const val PROFILE = "L120-LETTER-REFERENCE"
        const val MODE_LABEL = "ENSAYO: 0 BYTES"

        /** What the person reads right after RUN; the durable result is still read back with RESULT. */
        fun runText(step: Step<PhysicalAuthority.IntegratedResult>): String {
            val r = step.value ?: return "NO EJECUTADO O SIN RESULTADO\n${step.message}\nNo reintentar; consulte con g)."
            val advice = when (r.status) {
                "COMPLETED" -> "Todos los bytes fueron aceptados por USB. No prueba el papel: revise la hoja y consulte con g)."
                "REJECTED" -> "Este intento no abrió el dispositivo ni envió datos. Consulte con g)."
                else -> "Resultado físico INCIERTO. NO REINTENTAR. Consulte con g)."
            }
            return "RESULTADO: ${r.status}\naperturas=${r.opens}\nllamadas=${r.writes}\naceptados=${r.accepted}\n$advice" +
                if (step.message.endsWith(LOG_FAILED)) "\n$LOG_FAILED" else ""
        }
        private const val LOG_FAILED = "REGISTRO DEL RESULTADO FALLIDO"
    }
    /** What distinguishes one use of the controller from another; the defaults are E2-P4-C's. */
    data class Config(val authorization: String = AUTHORIZATION, val job: String = JOB, val modeLabel: String = MODE_LABEL)
    enum class Action { SELECT, PERMISSION, PREPARE, SUMMARY, CONSENT, RUN, RESULT }
    data class Step<out T>(val ok: Boolean, val message: String, val value: T? = null)
    data class Summary(val consent: PhysicalAuthority.ConsentSummary, val mode: String) {
        fun text() = "trabajo=${consent.job}\nlongitud=${consent.length}\nsha256=${consent.sha256}\n" +
            "perfil=${consent.profile}\ndispositivo=${consent.deviceKey}\n$mode"
    }
    data class Durable(val authorization: PhysicalAuthority.DurableResult?, val consentState: String?, val consents: Int)

    private val busy = AtomicBoolean(false)
    private var selected: SelectedUsb? = null
    private var permissionRequested = false
    private var binding: PhysicalAuthority.Binding? = null
    private var previousRehearsal = false
    private var shown: Summary? = null
    private var consentId: String? = null
    private var ran = false

    /** Steps whose predecessor succeeded. RUN stays available so that the authority can refuse a second one. */
    @Volatile var available: Set<Action> = setOf(Action.SELECT)
        private set

    private fun next(): Set<Action> = buildSet {
        if (binding == null) add(Action.SELECT)
        if (selected != null && !ran) add(Action.PERMISSION)
        if (permissionRequested && binding == null && !previousRehearsal) add(Action.PREPARE)
        if (binding != null) add(Action.SUMMARY)
        if (shown != null) add(Action.CONSENT)
        if (consentId != null) add(Action.RUN)
        // Read only: also reachable when the databases already hold an earlier rehearsal.
        if (ran || previousRehearsal) add(Action.RESULT)
    }

    private fun <T> step(action: Action, body: () -> Step<T>): Step<T> {
        if (!busy.compareAndSet(false, true)) return Step(false, "OCUPADO: hay otro paso en curso")
        try {
            // Without a durable record of the attempt the step does not run.
            try { record("$action INICIO") } catch (e: Exception) { return Step(false, "REGISTRO NO DISPONIBLE: paso no ejecutado") }
            val result = if (action !in available) Step(false, "FUERA DE ORDEN") else
                try { body() } catch (e: Exception) { Step(false, "ERROR ${e.javaClass.simpleName}: ${e.message}") }
            available = next()
            return try { record("$action ${if (result.ok) "OK" else "NO"}: ${result.message}"); result }
                catch (e: Exception) { result.copy(message = result.message + "\n$LOG_FAILED") }
        } finally { busy.set(false) }
    }

    fun select(): Step<SelectedUsb> = step(Action.SELECT) {
        val previous = selected?.candidate?.key
        selected = null
        val choice = try { EpsonSelector.select(candidates()) }
            catch (e: Exception) { permissionRequested = false; throw e }
        selected = choice
        if (previous != choice.candidate.key) permissionRequested = false
        val d = choice.candidate.descriptor
        Step(true, "clave=${choice.candidate.key}\nvid=%04X pid=%04X clase=%d\n".format(d.vendor, d.product, d.cls) +
            d.interfaces.joinToString("\n") { i ->
                "interfaz=${i.id} alterna=${i.alternate} clase=${i.cls}/${i.sub}/${i.protocol} " +
                    i.endpoints.joinToString(" ") { "[ep=0x%02X tipo=%d paquete=%d]".format(it.address, it.type, it.maxPacket) }
            }, choice)
    }

    fun requestPermission(): Step<UsbPermissionRequester.Outcome> = step(Action.PERMISSION) {
        permissionRequested = false
        val outcome = permissions.request(selected!!.candidate.key)
        permissionRequested = outcome == UsbPermissionRequester.Outcome.REQUESTED
        Step(permissionRequested, "solicitud=$outcome", outcome)
    }

    fun prepare(prn: InputStream): Step<PhysicalAuthority.Binding> = step(Action.PREPARE) {
        prn.use { input ->
            val choice = selected!!
            if (EpsonSelector.select(candidates()) != choice) return@use Step(false, "el dispositivo cambió desde la selección")
            if (authority.inspectLayout() != "EMPTY" || custody.inspectLayout() != "EMPTY") {
                previousRehearsal = true
                return@use Step(false, "las bases no están vacías: cada ensayo usa bases nuevas")
            }
            // Verified before anything is written; one extra byte detects a longer stream.
            val buffer = ByteArray(prnLength + 1); var count = 0
            while (count < buffer.size) {
                val n = input.read(buffer, count, buffer.size - count)
                if (n < 0) break
                check(n > 0) { "lectura sin progreso" }
                count += n
            }
            val bytes = buffer.copyOf(minOf(count, prnLength))
            val hash = MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it.toInt() and 255) }
            if (count != prnLength || hash != prnSha256) return@use Step(false, "PRN rechazado: longitud o SHA-256 distintos")
            val target = PhysicalAuthority.Binding(config.authorization, config.job, prnLength, prnSha256, PROFILE, choice.candidate.key, PhysicalAuthority.Mode.PHYSICAL)
            authority.initializeEmpty(); custody.initializeEmpty()
            check(custody.store(config.authorization, ByteArrayInputStream(bytes), prnLength, prnSha256)) { "custodia no confirmada" }
            // Module-internal factory; issue() hashes the content again.
            check(authority.issue(target, ValidatedSnapshot.create(this, config.job, prnLength, prnSha256, bytes))) { "autorización no confirmada" }
            binding = target
            Step(true, "PRN verificado e importado; autorización emitida para ${target.device}", target)
        }
    }

    fun summary(): Step<Summary> = step(Action.SUMMARY) {
        val b = binding!!
        val summary = Summary(PhysicalAuthority.ConsentSummary(b.job, b.length, b.sha256, b.profile, b.device), config.modeLabel)
        shown = summary
        Step(true, summary.text(), summary)
    }

    fun consent(confirmed: Boolean): Step<PhysicalAuthority.ConsentResult> = step(Action.CONSENT) {
        consentId = null
        val result = authority.recordConsent(binding!!, shown!!.consent, confirmed)
        consentId = result.consentId
        Step(result.status == "RECORDED", "consentimiento=${result.status}", result)
    }

    fun run(): Step<PhysicalAuthority.IntegratedResult> = step(Action.RUN) {
        ran = true
        val r = authority.runPhysical(binding!!, consentId!!, custody)
        Step(r.status == "UNCERTAIN" || r.status == "COMPLETED",
            "estado=${r.status} aperturas=${r.opens} llamadas=${r.writes} aceptados=${r.accepted}", r)
    }

    fun durableResult(): Step<Durable> = step(Action.RESULT) {
        val stored = authority.result(config.authorization)
        val (state, count) = authorityDb.transaction { tx ->
            val row = tx.one("SELECT state FROM consents WHERE authorization=? ORDER BY CASE state WHEN 'CONSUMED' THEN 0 WHEN 'PENDING' THEN 1 ELSE 2 END LIMIT 1", listOf(config.authorization))
            val total = (tx.one("SELECT count(*) FROM consents WHERE authorization=?", listOf(config.authorization))!![0] as Number).toInt()
            (row?.get(0) as String?) to total
        }
        val text = if (stored == null) "sin autorización" else
            "estado=${stored.terminal}\nleidos=${stored.readBytes}\naceptados=${stored.acceptedBytes}\nllamadas=${stored.calls}\n" +
                "transferencia=${stored.transfer}\nlimpieza=${stored.cleanup}\nerror=${stored.error}"
        Step(stored != null, "$text\nconsentimiento=$state (registrados=$count)", Durable(stored, state, count))
    }
}
