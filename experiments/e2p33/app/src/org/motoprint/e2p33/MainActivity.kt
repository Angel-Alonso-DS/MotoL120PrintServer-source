// SPDX-License-Identifier: GPL-3.0-or-later
package org.motoprint.e2p33

import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.util.Log
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import org.motoprint.e2p31.Authority
import org.motoprint.e2p3android.AndroidStores
import java.util.concurrent.Executors
import java.util.concurrent.CountDownLatch
import java.util.concurrent.ConcurrentHashMap
import java.util.UUID
import java.util.concurrent.CyclicBarrier
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.Collections

class MainActivity : Activity() {
    companion object {
        private val storeInitLock=Any()
        private val worker = Executors.newCachedThreadPool()
        private val active = ConcurrentHashMap.newKeySet<String>()
        private val lifecycleLock=Any()
        private var recreateOwner: String? = null
        private var recreateGate: CountDownLatch? = null
        private var recreatePaused = false
    }
    private val activityInstance = UUID.randomUUID().toString()
    private var eligibleGate: CountDownLatch? = null
    private lateinit var output: TextView
    private val size = 1674316
    private val hash = "75ffab7b9ae9d990d1d108f6c8ca5d1ba1a87aa6afd7dcfde6236736cbad355e"
    private val binding get() = Authority.Binding("reference", "job-reference", size, hash, "SIMULATED", "FAKE", Authority.Mode.SIMULATED)
    private fun post(message: String) { runOnUiThread { output.text = message } }
    private fun logFailure(operation:String, e:Exception) {
        val component=e.stackTrace.firstOrNull { it.className.startsWith("org.motoprint.") }?.className ?: "desconocido"
        val sanitized=IllegalStateException("tipo=${e.javaClass.simpleName}; mensaje omitido")
        sanitized.stackTrace=e.stackTrace
        Log.e("E2P33", "operacion=$operation componente=$component", sanitized)
    }
    private fun task(operation:String, body: () -> String) { worker.execute { try { post(body()) } catch (e: Exception) { logFailure(operation,e); post("BLOQUEADO [$operation]: ${e.javaClass.simpleName}: ${e.message}") } } }
    private fun <T> stores(create: Boolean, suffix: String = "", action: (AndroidStores) -> T): T {
        val opened = synchronized(storeInitLock) {
            val a = getDatabasePath("e2p3-authority$suffix.db").exists()
            val c = getDatabasePath("e2p3-custody$suffix.db").exists()
            check(a == c) { "bases incompletas; no se reinicializan" }
            if (!a) check(create) { "primero importe el PRN" }
            val scenario=if(suffix.isEmpty()) "reference" else suffix.removePrefix("_")
            val hasEvidence=getDatabasePath("e2p33-events-$scenario.db").exists()
            check(a || !hasEvidence) { "Storage: evidencia sin bases del escenario" }
            val s=AndroidStores(this,suffix)
            try {
                val decision=ScenarioPolicy.storage(s.authority.inspectLayout(),s.custody.inspectLayout(),hasEvidence,create)
                check(decision!="BLOCK") { "Storage: esquemas incoherentes o inicialización no autorizada" }
                if (decision=="INITIALIZE") { s.authority.initializeEmpty(); s.custody.initializeEmpty() }
                if (hasEvidence) Evidence.verifyExisting(this,scenario)
                val authorityIdentity=s.authority.inspectIdentity(); val snapshotIdentity=s.custody.inspectIdentity()
                check(authorityIdentity==snapshotIdentity) { "Storage: autorización y snapshot inconsistentes" }
                val authorityState=authorityIdentity?.let { s.authority.result(it.authorization)?.terminal }
                check(ScenarioPolicy.evidenceCoherent(authorityState,hasEvidence)) { "Storage: evidencia y estado de autorización inconsistentes" }
                if(snapshotIdentity!=null) check(s.custody.load(snapshotIdentity.authorization,snapshotIdentity.length,snapshotIdentity.sha256)!=null) { "Storage: snapshot ausente" }
                s
            }
            catch(e: Exception) { s.close(); throw e }
        }
        return opened.use { action(it) }
    }
    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        val column = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(20,20,20,20) }
        fun button(title: String, block: () -> Unit) { column.addView(Button(this).apply { text = title; setOnClickListener { block() } }) }
        column.addView(TextView(this).apply { text = "DIAGNÓSTICO SIMULADO — SIN USB NI IMPRESIÓN" })
        button("Importar PRN") { startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT).apply { addCategory(Intent.CATEGORY_OPENABLE); type="*/*" }, 10) }
        button("Verificar snapshot") { task("verificar_snapshot") { stores(false) { s -> val snap=s.custody.load(binding.authorization,size,hash); check(snap != null) { "snapshot ausente" }; "SNAPSHOT_VERIFICADO\nlongitud=$size\nsha256=$hash" } } }
        button("Confirmar y ejecutar simulación") {
            AlertDialog.Builder(this).setMessage("¿Ejecutar una única transferencia simulada del PRN verificado?")
                .setNegativeButton("Cancelar",null).setPositiveButton("Confirmar") { _,_ -> task("simulacion_referencia") { stores(false) { s ->
                    Evidence(this,"reference").use { evidence ->
                        val observer=object:Authority.FakeOpenObserver {
                            override fun beforeOpen() = evidence.record("FAKE_OPEN_ATTEMPT")
                            override fun afterOpen() = evidence.record("FAKE_OPEN_CONFIRMED")
                        }
                        val r=s.authority.runStoredSimulationObserved(binding,s.custody,observer)
                        "resultado=${r.status}\naperturas_fake=${r.opens}\nllamadas=${r.writes}\naceptados=${r.accepted}\n"+describe(s)+"\n"+evidence.read()
                    }
                } } }.show()
        }
        button("Consultar resultado durable") { task("consulta_referencia") { stores(false) { s -> Evidence(this,"reference").use { e -> e.record("CONSULT"); describe(s)+"\n"+e.read() } } } }
        button("Pausa tras RESERVED") { checkpoint("reserved", false) }
        button("Pausa tras STARTED") { checkpoint("started", true) }
        button("Consultar pausa RESERVED") { consult("reserved") }
        button("Consultar pausa STARTED") { consult("started") }
        button("Duplicado secuencial") { runDuplicate("sequential",false) }
        button("Duplicado concurrente") { runDuplicate("concurrent",true) }
        button("Recreación durante transferencia") { runRecreation() }
        button("Continuar tras recreación") { continueRecreated() }
        button("Consultar duplicado secuencial") { consult("sequential") }
        button("Consultar duplicado concurrente") { consult("concurrent") }
        button("Consultar recreación") { consult("recreate") }
        output=TextView(this).apply { setTextIsSelectable(true); text="Seleccione una acción." }; column.addView(output)
        setContentView(ScrollView(this).apply { addView(column) })
        val app=applicationContext
        val newActivity=activityInstance
        // Capture eligibility at onCreate, not later when this worker happens to run.
        eligibleGate = synchronized(lifecycleLock) {
            ScenarioPolicy.capture(recreatePaused,recreateOwner,newActivity,recreateGate)
        }
        worker.execute {
            for(id in listOf("sequential","concurrent","recreate")) {
                if (app.getDatabasePath("e2p33-events-$id.db").exists()) try {
                    Evidence(app,id).use { it.record("ACTIVITY_CREATED:$newActivity") }
                } catch (e: Exception) { logFailure("activity_event_$id",e) }
            }
        }
    }
    private fun continueRecreated() {
        val candidate=eligibleGate
        if (candidate == null) { post("No hay una pausa elegible para esta Activity."); return }
        worker.execute {
            synchronized(lifecycleLock) {
                if (!ScenarioPolicy.mayRelease(recreatePaused,recreateOwner,activityInstance,recreateGate,candidate)) {
                    post("No hay una pausa elegible para esta Activity."); return@execute
                }
                try {
                    Evidence(applicationContext,"recreate").use { it.record("RECREATION_CONFIRMED:$activityInstance") }
                    recreatePaused=false; candidate.countDown(); post("Recreación confirmada; transferencia continuando.")
                } catch(e:Exception) { logFailure("continuar_recreacion",e); post("EVIDENCIA BLOQUEADA: ${e.javaClass.simpleName}") }
            }
        }
    }
    private fun scenarioBinding(id: String) = Authority.Binding("scenario_$id","job_$id",size,hash,"SIMULATED","FAKE",Authority.Mode.SIMULATED)
    private fun checkpoint(id: String, afterStart: Boolean) {
        worker.execute {
            try {
                val bytes=stores(false) { s -> (s.custody.load(binding.authorization,size,hash) ?: error("importe PRN primero")).open().use { it.readBytes() } }
                stores(true,"_$id") { s ->
                    val scenario=scenarioBinding(id)
                    val inserted=s.custody.store(scenario.authorization,bytes.inputStream(),size,hash)
                    if (!inserted) { post("$id: escenario ya preparado o consumido; consulte su estado"); return@stores }
                    check(s.authority.issueStoredSimulation(scenario,s.custody)) { "autorización no confirmada" }
                    Evidence(this,id).use { evidence ->
                        val result=s.authority.pauseStoredSimulation(scenario,s.custody,afterStart,{ state ->
                            evidence.record("CHECKPOINT_$state")
                            post("CHECKPOINT=$state\nEVIDENCIA_CONFIRMADA\n"+evidence.read())
                        }, CountDownLatch(1))
                        post("$id: $result")
                    }
                }
            } catch(e: Exception) { logFailure("checkpoint_$id",e); post("$id BLOQUEADO: ${e.javaClass.simpleName}: ${e.message}") }
        }
    }
    private fun consult(id: String) { task("consulta_$id") { stores(false,"_$id") { s ->
        val r=s.authority.result(scenarioBinding(id).authorization)
        Evidence(this,id).use { evidence -> evidence.record("CONSULT"); "estado=${r?.terminal ?: "AUSENTE"}\nllamadas=${r?.calls ?: "NULL"}\nofrecidos=${r?.readBytes ?: "NULL"}\naceptados=${r?.acceptedBytes ?: "NULL"}\n"+evidence.read() }
    } } }
    private fun prepareScenario(id: String): Boolean {
        val bytes=stores(false) { s -> (s.custody.load(binding.authorization,size,hash) ?: error("importe PRN primero")).open().use { it.readBytes() } }
        return stores(true,"_$id") { s ->
            val b=scenarioBinding(id)
            if (!s.custody.store(b.authorization,bytes.inputStream(),size,hash)) return@stores false
            check(s.authority.issueStoredSimulation(b,s.custody))
            Evidence(this,id).use { it.record("ACTIVITY_CREATED:$activityInstance"); it.record("SCENARIO_PREPARED") }
            true
        }
    }
    private fun executeScenario(id: String, attempt: Int, barrier: CyclicBarrier? = null, pause: Boolean = false): Authority.IntegratedResult {
        Evidence(this,id).use { evidence ->
            evidence.record("ATTEMPT_$attempt")
            barrier?.await(30,TimeUnit.SECONDS)
            val firstWrite=AtomicBoolean(true)
            val observer=object:Authority.FakeOpenObserver {
                override fun beforeOpen() = evidence.record("FAKE_OPEN_ATTEMPT")
                override fun afterOpen() = evidence.record("FAKE_OPEN_CONFIRMED")
                override fun afterWrite(accepted: Int) {
                    if (pause && firstWrite.compareAndSet(true,false)) {
                        evidence.record("FAKE_WRITE_PAUSED:$accepted")
                        val gate=synchronized(lifecycleLock) { recreatePaused=true; recreateGate ?: error("gate ausente") }
                        post("TRANSFERENCIA PAUSADA: puede recrear la Activity manualmente.\n"+evidence.read())
                        gate.await()
                        evidence.record("FAKE_WRITE_RESUMED")
                    }
                }
            }
            val r=stores(false,"_$id") { s -> s.authority.runStoredSimulationObserved(scenarioBinding(id),s.custody,observer) }
            evidence.record("RESULT_$attempt:${r.status}:opens=${r.opens}:writes=${r.writes}:accepted=${r.accepted}")
            return r
        }
    }
    private fun runDuplicate(id: String, concurrent: Boolean) {
        if (!active.add(id)) { post("$id: escenario en curso"); return }
        worker.execute {
            try {
                if (!prepareScenario(id)) { post("$id: escenario ya consumido; consulte evidencia"); return@execute }
                if (!concurrent) {
                    val first=executeScenario(id,1); val second=executeScenario(id,2)
                    post("$id: primero=${first.status}, segundo=${second.status}; consulte evidencia")
                } else {
                    val barrier=CyclicBarrier(2); val done=CountDownLatch(2)
                    val outcomes=Collections.synchronizedList(mutableListOf<String>())
                    for (n in 1..2) worker.execute {
                        try { outcomes.add(executeScenario(id,n,barrier).status) }
                        catch(e:Exception) { logFailure("duplicado_${id}_$n",e); outcomes.add("BLOCKED"); try { Evidence(this,id).use { it.record("ATTEMPT_$n:BLOCKED:${e.javaClass.simpleName}") } } catch (log:Exception) { logFailure("evidencia_$id",log) } }
                        finally { done.countDown() }
                    }
                    done.await()
                    val classification=ScenarioPolicy.concurrent(outcomes.toList())
                    Evidence(this,id).use { it.record("CONCURRENCY_RESULT:$classification:${outcomes.joinToString(",")}") }
                    post("$id: $classification ${outcomes.joinToString(",")}; consulte evidencia")
                }
            } catch(e:Exception) { logFailure("duplicado_$id",e); post("$id BLOQUEADO: ${e.javaClass.simpleName}: ${e.message}") }
            finally { active.remove(id) }
        }
    }
    private fun runRecreation() {
        val id="recreate"
        if (!active.add(id)) { post("$id: escenario en curso"); return }
        val owner=activityInstance
        worker.execute {
            try {
                if (!prepareScenario(id)) { post("$id: escenario ya consumido; consulte evidencia"); return@execute }
                synchronized(lifecycleLock) { recreateOwner=owner; recreateGate=CountDownLatch(1); recreatePaused=false }
                val result=executeScenario(id,1,pause=true)
                post("$id: resultado=${result.status}; consulte evidencia")
            } catch(e:Exception) { logFailure("recreacion",e); post("$id BLOQUEADO: ${e.javaClass.simpleName}: ${e.message}") }
            finally { synchronized(lifecycleLock) { recreateOwner=null; recreateGate=null; recreatePaused=false }; active.remove(id) }
        }
    }
    private fun describe(s: AndroidStores): String {
        val r=s.authority.result(binding.authorization) ?: return "estado=AUSENTE\nlongitud=$size\nsha256=$hash"
        return "estado=${r.terminal}\nlongitud=$size\nsha256=$hash\nllamadas=${r.calls ?: "NULL"}\nofrecidos=${r.readBytes ?: "NULL"}\naceptados=${r.acceptedBytes ?: "NULL"}\ntransferencia=${r.transfer ?: "NULL"}\nlimpieza=${r.cleanup ?: "NULL"}\nerror=${r.error ?: "NULL"}"
    }
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode,resultCode,data)
        if (requestCode != 10 || resultCode != RESULT_OK) return
        val uri: Uri = data?.data ?: return
        task("importar_prn") { stores(true) { s ->
            val stream=contentResolver.openInputStream(uri) ?: error("documento inaccesible")
            val inserted=s.custody.store(binding.authorization,stream,size,hash)
            check(s.custody.load(binding.authorization,size,hash)!=null) { "snapshot ausente" }
            val issued=s.authority.issueStoredSimulation(binding,s.custody)
            if (!issued) check(s.authority.result(binding.authorization)!=null) { "autorización no confirmada" }
            "IMPORTACIÓN VERIFICADA\nnuevo=$inserted\nlongitud=$size\nsha256=$hash\n"+describe(s)
        } }
    }
    override fun onDestroy() { super.onDestroy() }
}
