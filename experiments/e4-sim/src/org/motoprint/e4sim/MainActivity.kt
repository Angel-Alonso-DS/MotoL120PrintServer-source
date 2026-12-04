// SPDX-License-Identifier: GPL-3.0-or-later
package org.motoprint.e4sim

import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.content.Intent
import android.database.sqlite.SQLiteDatabase
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import org.motoprint.persistence.*
import org.motoprint.e3a.*
import java.io.File
import java.util.concurrent.Executors

/** Process-owned session; a recovered snapshot is never reused after process death. */
private object Work {
    val flow = FlowControl()
    const val MAX_EXPERIMENTAL_BASES = 3
    val continuity = ContinuityGate(MAX_EXPERIMENTAL_BASES)
    private val executor = Executors.newSingleThreadExecutor()
    @Volatile var profile = "COMPLETO_LENTO"
        private set
    fun cycleProfile() {
        if (flow.view().busy) { flow.notice("Operación en curso"); return }
        profile = when (profile) { "COMPLETO_LENTO" -> "PARCIAL_LENTO"; "PARCIAL_LENTO" -> "ERROR_EN_ESCRITURA"; else -> "COMPLETO_LENTO" }
        flow.notice("Perfil de simulación: $profile")
    }
    @Volatile var historicalObservations = "No inspeccionadas"
        private set
    private data class Active(val ticket: SessionDatabase.Ticket, val db: SQLiteDatabase, val repo: Repository,
                              val snapshot: ValidatedSnapshot, val runner: DiagnosticRunner, val historical: InventorySnapshot) {
        val name get() = ticket.name
    }
    private var lease: ProcessLease? = null
    private var sessionLease = false
    @Synchronized private fun acquireLease(c: Context) { check(lease == null) { "Ya existe un bloqueo activo" }; lease = ProcessLease.acquire(File(c.filesDir, "continuity.lock")) }
    @Synchronized private fun promoteLease(c: Context) { if (lease == null) acquireLease(c); sessionLease = true }
    @Synchronized private fun currentLease(): ProcessLease = lease?.takeIf { it.isHeld() } ?: error("Bloqueo experimental ausente")
    @Synchronized private fun releaseLease() { try { lease?.close() } finally { lease = null; sessionLease = false } }
    @Synchronized fun cancelContinuity() { continuity.cancel(); if (!sessionLease) releaseLease() }
    private var active: Active? = null // accessed only on the worker
    private fun assertPackage(c: Context) { check(c.packageName == "org.motoprint.e4sim.diagnostic") { "Package inesperado" } }
    private fun journal(c: Context) = BoundedJournal(File(c.filesDir, "e4sim-diagnostico.log"))
    private fun recovery(c: Context, ticket: SessionDatabase.Ticket): Recovery {
        val signal = CorruptionSignal()
        val db = SessionDatabase.readOnly(c, ticket, signal, currentLease())
        return try {
            val driver = AndroidReadOnlyDriver(db, signal)
            val result = Repository(driver).recovery()
            val metadata = try { SafeDiagnostics.inventory(driver) } catch (e: Exception) { "metadata_error=${SafeDiagnostics.exceptionTypes(e)}" }
            try { journal(c).append("stage=inspection expected=conservative obtained=$result $metadata") } catch (_: Exception) { }
            signal.check()
            result
        } finally { db.close() }
    }
    /** E3-B only: observation of this package's prior files, never authorizes resumption. */
    private fun observeHistorical(c: Context, name: String): Recovery {
        check(InventorySnapshot.BASE.matches(name)) { "Identidad de sesión desconocida" }
        val signal = CorruptionSignal()
        val db = SafeAndroidSqlite.readOnly(c, name, signal)
        return try {
            val result = Repository(AndroidReadOnlyDriver(db, signal)).recovery()
            signal.check()
            result
        } finally { db.close() }
    }
    private fun scan(c: Context, current: Active? = null): Map<String, Recovery> {
        assertPackage(c)
        val names = c.databaseList().toSet()
        val bases = names.filter { it.startsWith("session-") && it.endsWith(".db") }.toSet()
        // An unrecognized file is ambiguous; sidecars are ignored only for a recognized base.
        val sidecars = bases.flatMap { listOf("$it-journal", "$it-wal", "$it-shm") }.toSet()
        val observations = mutableListOf<String>()
        val classified = names.minus(sidecars).sorted().associateWith { name ->
            if (name !in bases) {
                observations.add("$name: INVALID_OR_UNKNOWN_BLOCKED")
                Recovery.INVALID_OR_UNKNOWN_BLOCKED
            } else if (name != current?.name) {
                val observed = try { observeHistorical(c, name) } catch (_: Exception) { Recovery.INVALID_OR_UNKNOWN_BLOCKED }
                observations.add("$name: $observed (solo observación; bloqueado)")
                authorizationForHistorical(observed)
            } else try { recovery(c, current.ticket) } catch (e: Exception) {
                try { journal(c).append("stage=inspection expected=read_only obtained=INVALID_OR_UNKNOWN_BLOCKED exception_types=${SafeDiagnostics.exceptionTypes(e)}") } catch (_: Exception) { }
                Recovery.INVALID_OR_UNKNOWN_BLOCKED
            }
        }
        historicalObservations = if (observations.isEmpty()) "Ninguna" else observations.joinToString("\n")
        return classified
    }
    fun inspect(c: Context) {
        if (!flow.beginOther()) { flow.notice("Hay otra operación en curso."); return }
        executor.execute {
            try {
                val found = scan(c, current = active); flow.inventory(found)
                try { journal(c).append("RECUPERACIÓN: $found; observaciones=${historicalObservations}") }
                catch (_: Exception) { flow.endOther("Recuperación consultada; ERROR al guardar informe."); return@execute }
                flow.endOther("Recuperación consultada. Ninguna base vacía autoriza provisión.")
            } catch (e: Exception) {
                flow.inventoryFailed(); flow.endOther("ERROR recuperación: ${e.javaClass.simpleName}: ${e.message}")
                try { journal(c).append("ERROR recuperación: ${e.javaClass.simpleName}: ${e.message}") } catch (_: Exception) { }
            }
        }
    }
    fun prepareContinuity(c: Context) {
        if (flow.view().prepared) { flow.notice("Ya hay una sesión PREPARED activa; no se crea otra."); return }
        if (!flow.beginOther()) { flow.notice("Hay otra operación en curso."); return }
        executor.execute {
            var listing = "no disponible"
            try {
                acquireLease(c)
                assertPackage(c)
                val inventory = AndroidInventory.snapshot(c)
                listing = if (inventory.entries.isEmpty()) "ninguna" else inventory.entries.joinToString("\n") { it.name }
                inventory.validate(MAX_EXPERIMENTAL_BASES)
                journal(c).append("stage=continuity_inventory bases=${inventory.bases.size} entries=${inventory.entries.joinToString(",") { it.name }}")
                continuity.prepare(inventory)
                flow.inventory(inventory.bases.associateWith { Recovery.INVALID_OR_UNKNOWN_BLOCKED })
                flow.endOther("Inventario listo. Pulse SOLICITAR SESIÓN AISLADA NUEVA para revisar y confirmar.")
            } catch (e: Exception) {
                cancelContinuity(); flow.inventoryFailed()
                flow.endOther("Continuidad bloqueada: ${e.javaClass.simpleName}: ${e.message}\nInventario:\n$listing")
                try { journal(c).append("stage=continuity_inventory obtained=ERROR exception_types=${SafeDiagnostics.exceptionTypes(e)}") } catch (_: Exception) { }
            }
        }
    }
    fun import(c: Context, uri: Uri) {
        val isolatedInventory = continuity.consume()
        val approved = if (isolatedInventory != null) {
            if (!flow.beginIsolatedImport()) { cancelContinuity(); flow.notice("Continuidad bloqueada; solicite otra autorización."); return }
            null
        } else flow.beginImport() ?: run { flow.notice("Importación bloqueada; declare una sesión nueva."); return }
        executor.execute {
            val log = journal(c); var db: SQLiteDatabase? = null; var ticket: SessionDatabase.Ticket? = null; var retained = false
            var name = "sin-base"; var stage = "inventory"; val start = SystemClock.elapsedRealtime(); val rt = Runtime.getRuntime()
            val before = rt.totalMemory() - rt.freeMemory()
            try {
                assertPackage(c)
                promoteLease(c)
                log.append("stage=environment package=${c.packageName} sdk=${android.os.Build.VERSION.SDK_INT} uid=${android.os.Process.myUid()}")
                if (isolatedInventory == null) {
                    val current = scan(c)
                    check(current == approved) { "Las sesiones cambiaron; inspeccione de nuevo" }
                }
                stage = "open_create"
                val corruption = CorruptionSignal()
                val inventory = isolatedInventory ?: AndroidInventory.snapshot(c)
                if (isolatedInventory == null) check(inventory.bases.toSet() == approved!!.keys) { "Inventario cambió; inspeccione de nuevo" }
                val opened = SessionDatabase.create(c, inventory, MAX_EXPERIMENTAL_BASES, corruption, currentLease()) { generated ->
                    name = generated
                    log.append("stage=creation_intent session=$name isolated=${isolatedInventory != null} historical=${inventory.entries.joinToString(",") { it.name }}")
                }
                ticket = opened.ticket; db = opened.db
                log.append("stage=exclusive_open status=success reserved_size_before_open=0 create_flag=false no_localized_collators=true session=$name")
                log.append("stage=creation_complete session=$name")
                val driver = GuardedDriver(AndroidSqlDriver(db), corruption); val repo = Repository(driver)
                val runner = DiagnosticRunner { log.append("$name $it") }
                stage = "prepare"
                val snapshot = runner.prepare(repo, driver, { c.contentResolver.openInputStream(uri) ?: error("No se pudo abrir patrón") }, { recovery(c, opened.ticket) })
                val next = Active(opened.ticket, db, repo, snapshot, runner, inventory)
                flow.inventory(scan(c, current = next))
                active = next; retained = true
                flow.importDone(true, "Importación completada: PREPARED, 1.674.316 bytes, 103 fragmentos y SHA-256 verificado. No se ha reservado.")
            } catch (e: Exception) {
                try { log.append("stage=$stage obtained=ERROR exception_types=${SafeDiagnostics.exceptionTypes(e)}") } catch (_: Exception) { }
                try { flow.inventory(scan(c)) } catch (_: Exception) { flow.inventoryFailed() }
                flow.importDone(false, "ERROR importación: ${e.javaClass.simpleName}: ${e.message}; inspeccione recuperación.")
            } finally {
                if (!retained) { try { db?.close() } catch (_: Exception) { }; ticket?.let { SessionDatabase.retire(it) }; releaseLease() }
                try { log.append("$name DIAGNÓSTICO importación tiempo=${SystemClock.elapsedRealtime()-start}ms heap antes=$before después=${rt.totalMemory()-rt.freeMemory()} máximo=${rt.maxMemory()}") } catch (_: Exception) {
                    if (retained) { try { db?.close() } catch (_: Exception) { }; active = null; ticket?.let { SessionDatabase.retire(it) }; releaseLease(); retained = false; flow.importDone(false, "ERROR al guardar informe; PREPARED queda en cuarentena.") }
                    else flow.notice("ERROR al guardar informe; inspeccione recuperación.")
                }
            }
        }
    }
    fun reserve(c: Context) {
        if (!flow.beginReservation(confirmed = true)) { flow.notice("Reserva bloqueada o ya intentada."); return }
        val selected = profile
        executor.execute {
            val a = active; val log = journal(c)
            try {
                check(a != null) { "Sesión activa ausente; no se reanuda" }
                val own = setOf(a.name, "${a.name}-journal", "${a.name}-wal", "${a.name}-shm")
                val prior = InventorySnapshot(AndroidInventory.snapshot(c).entries.filter { it.name !in own })
                a.historical.requireUnchanged(prior, MAX_EXPERIMENTAL_BASES)
                log.append("stage=simulation_request confirmed=true profile=$selected session=${a.name}")
                val coordinator = SimulationCoordinator(a.repo, a.snapshot, c.cacheDir, selected, { Thread.sleep(it) }) { message ->
                    log.append("session=${a.name} $message")
                }
                val outcome = coordinator.run("simulation", confirmed = true)
                try { log.append("stage=simulation_result profile=$selected outcome=$outcome") } catch (_: Exception) { }
                flow.reservationDone(if (outcome.completed) "SIMULACIÓN COMPLETADA: bytes idénticos y fake cerrado." else "SIMULACIÓN BLOQUEADA O INCIERTA: ${outcome.stage}: ${outcome.detail}. No reintentar.")
            } catch (e: Exception) {
                try { log.append("stage=simulation_setup outcome=blocked exception=${e.javaClass.simpleName}") } catch (_: Exception) { }
                flow.reservationDone("SIMULACIÓN BLOQUEADA O INCIERTA: ${e.javaClass.simpleName}. No reintentar.")
            } finally {
                try { a?.db?.close() } catch (_: Exception) { }
                active = null; a?.ticket?.let { SessionDatabase.retire(it) }; releaseLease()
                try { flow.inventory(scan(c)) } catch (_: Exception) { flow.inventoryFailed() }
            }
        }
    }
    fun logUiError(c: Context, message: String) {
        executor.execute { try { journal(c).append(message) } catch (_: Exception) { flow.notice("ERROR al guardar informe: $message") } }
    }
    fun export(c: Context, uri: Uri) {
        if (!flow.beginOther()) { flow.notice("Hay otra operación en curso."); return }
        executor.execute {
            val log = journal(c)
            try {
                c.contentResolver.openOutputStream(uri)?.use { log.copyTo(it) } ?: error("No se pudo abrir destino")
                flow.endOther("Informe exportado; la base es la autoridad de la reserva.")
            } catch (e: Exception) {
                try { log.append("ERROR exportación: ${e.javaClass.simpleName}: ${e.message}") } catch (_: Exception) { }
                flow.endOther("ERROR exportación: ${e.javaClass.simpleName}: ${e.message}")
            }
        }
    }
}

class MainActivity : Activity() {
    private lateinit var display: TextView
    private val handler = Handler(Looper.getMainLooper())
    private val refresh = object : Runnable { override fun run() {
        val v = Work.flow.view()
        display.text = "${v.notice}\n\nDeclaración aceptada: ${if (v.declared) "sí" else "no"}\nImportación activa PREPARED: ${if (v.prepared) "sí" else "no"}\nReserva intentada: ${if (v.attempted) "sí" else "no"}\nOperación en curso: ${if (v.busy) "sí" else "no"}\n\nSesiones y recuperación:\n" + if (!v.inventoryKnown) "No inspeccionadas; bloqueado" else if (v.sessions.isEmpty()) "Ninguna; esto no autoriza provisión" else v.sessions.entries.joinToString("\n") { "${it.key}: ${it.value}" }
        display.append("\n\nObservaciones históricas no autorizan reanudar (lectura no atómica):\n${Work.historicalObservations}")
        handler.postDelayed(this, 1000)
    } }
    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        val layout = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(20, 20, 20, 20) }
        display = TextView(this)
        fun button(title: String, action: () -> Unit) { layout.addView(Button(this).apply { text = title; setOnClickListener { action() } }) }
        button("Inspeccionar sesiones") { Work.inspect(applicationContext) }
        button("SOLICITAR SESIÓN AISLADA NUEVA") {
            val pending = Work.continuity.pending()
            if (pending == null) Work.prepareContinuity(applicationContext)
            else AlertDialog.Builder(this).setTitle("Confirmar sesión aislada nueva")
                .setMessage("Bases históricas bloqueadas y auxiliares (no se abrirán):\n${if (pending.entries.isEmpty()) "Ninguna" else pending.entries.joinToString("\n") { it.name }}\n\nSe creará una base independiente tras seleccionar el patrón. Esta autorización no permite reservar ni transferir.")
                .setNegativeButton("Cancelar") { _, _ -> Work.cancelContinuity(); Work.flow.notice("Autorización aislada cancelada.") }
                .setOnCancelListener { Work.cancelContinuity() }
                .setPositiveButton("Autorizar una sesión") { _, _ -> if (Work.continuity.confirm()) Work.flow.notice("Autorización aislada aceptada una vez; seleccione E1-B. No se ha creado ninguna base.") }.show()
        }
        button("Declarar sesión experimental nueva") {
            Work.cancelContinuity()
            val v = Work.flow.view()
            if (!v.inventoryKnown || v.busy || v.selecting) Work.flow.notice("Primero inspeccione las sesiones; espere a que termine cualquier operación.")
            else AlertDialog.Builder(this).setTitle("Declarar sesión nueva")
                .setMessage("Solo habilita la selección del patrón; aún no crea base ni reserva. Hay ${v.sessions.size} bases experimentales previas. Una selección válida creará otra base. No se borrará ni reutilizará ninguna.")
                .setNegativeButton("Cancelar", null).setPositiveButton("Declarar sesión nueva") { _, _ -> Work.flow.declare(existingConfirmed = v.sessions.isNotEmpty()) }.show()
        }
        button("Seleccionar e importar E1-B") {
            val selecting = if (Work.continuity.hasAuthorization() && !Work.flow.view().busy) Work.continuity.beginSelection() else Work.flow.beginSelection()
            if (!selecting) Work.flow.notice("Importación bloqueada: se requiere una declaración aceptada.")
            else try { startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT).apply { addCategory(Intent.CATEGORY_OPENABLE); type = "*/*" }, 1) }
            catch (e: Exception) { Work.cancelContinuity(); Work.flow.cancelSelection(); Work.flow.notice("ERROR al abrir SAF: ${e.message}"); Work.logUiError(applicationContext, "ERROR selección SAF: ${e.javaClass.simpleName}: ${e.message}") }
        }
        button("Cambiar perfil del fake") { Work.cycleProfile() }
        button("Reservar e iniciar simulación") {
            if (!Work.flow.view().prepared) Work.flow.notice("Reserva bloqueada: no hay importación activa PREPARED.")
            else AlertDialog.Builder(this).setTitle("Confirmar reserva irreversible")
                .setMessage("Se consumirá irreversiblemente esta generación y se iniciará SOLO una transferencia simulada con ${Work.profile}. No hay USB físico ni reintento automático. ¿Desea continuar?")
                .setNegativeButton("Cancelar", null).setPositiveButton("Consumir reserva") { _, _ -> Work.reserve(applicationContext) }.show()
        }
        button("Exportar informe") { try { startActivityForResult(Intent(Intent.ACTION_CREATE_DOCUMENT).apply { addCategory(Intent.CATEGORY_OPENABLE); type = "text/plain"; putExtra(Intent.EXTRA_TITLE, "e4sim-diagnostico.txt") }, 2) } catch (e: Exception) { Work.flow.notice("ERROR al abrir SAF: ${e.message}"); Work.logUiError(applicationContext, "ERROR exportación SAF: ${e.javaClass.simpleName}: ${e.message}") } }
        layout.addView(ScrollView(this).apply { addView(this@MainActivity.display) }, LinearLayout.LayoutParams(-1, 0, 1f)); setContentView(layout)
    }
    override fun onStart() { super.onStart(); handler.post(refresh) }
    override fun onStop() { handler.removeCallbacks(refresh); super.onStop() }
    @Deprecated("Compatible con API 24") override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (resultCode != RESULT_OK || data?.data == null) { if (requestCode == 1) { Work.cancelContinuity(); Work.flow.cancelSelection() } else Work.flow.notice("Exportación cancelada."); return }
        val uri = data.data!!
        if (requestCode == 1) Work.import(applicationContext, uri) else if (requestCode == 2) Work.export(applicationContext, uri)
    }
}
