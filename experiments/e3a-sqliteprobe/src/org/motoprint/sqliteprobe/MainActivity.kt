// SPDX-License-Identifier: GPL-3.0-or-later
package org.motoprint.sqliteprobe

import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import org.motoprint.e3a.*
import org.motoprint.persistence.AndroidSqlDriver
import java.io.File
import java.util.UUID
import java.util.concurrent.Executors

private object Work {
    private val worker = Executors.newSingleThreadExecutor()
    @Volatile var status = "Listo; ninguna prueba se ejecuta automáticamente."
        private set
    @Volatile var busy = false
        private set
    private fun journal(c: Context) = Journal(File(c.filesDir, "sqliteprobe.log"))
    @Synchronized private fun submit(action: () -> Unit): Boolean {
        if (busy) return false
        busy = true; status = "Operación en curso"
        worker.execute { try { action() } catch (e: Exception) { status = "ERROR: ${e.javaClass.simpleName}; consulte informe" } finally { busy = false } }
        return true
    }
    fun run(c: Context): Boolean = submit {
        val log = journal(c); val name = probeName(UUID.randomUUID().toString()); var signal = CorruptionSignal()
        var stage = "record_intent"
        try {
            log.append("stage=declaration action=confirmed package=org.motoprint.e3a.sqliteprobe")
            stage = "verify_new_path"
            check(!c.getDatabasePath(name).exists()) { "Nombre existente; bloqueado" }
            stage = "open_create"
            val db = SafeAndroidSqlite.create(c, name, signal)
            try {
                val driver = GuardedDriver(AndroidSqlDriver(db), signal)
                stage = "provision"
                ProbeCore { log.append(it) }.provision(driver)
            } finally { db.close() }
            stage = "open_readonly"
            signal = CorruptionSignal()
            val reopened = SafeAndroidSqlite.readOnly(c, name, signal)
            try {
                stage = "recovery_readonly"
                ProbeCore { log.append(it) }.verifyReopen(AndroidReadOnlyDriver(reopened, signal))
            } finally { reopened.close() }
            log.append("stage=complete result=PASS base=$name")
            status = "PASS: provisión y reapertura verificadas; exporte el informe."
        } catch (e: Exception) {
            try { log.append("stage=$stage result=ERROR exception_types=${SafeDiagnostics.exceptionTypes(e)} corruption=${signal.isMarked()}") } catch (_: Exception) { }
            throw e
        }
    }
    fun export(c: Context, uri: Uri): Boolean = submit {
        try { c.contentResolver.openOutputStream(uri)?.use { journal(c).copyTo(it) } ?: error("Destino no disponible") }
        catch (e: Exception) { try { journal(c).append("stage=export result=ERROR exception_types=${SafeDiagnostics.exceptionTypes(e)}") } catch (_: Exception) { }; throw e }
        status = "Informe exportado."
    }
}

class MainActivity: Activity() {
    private lateinit var display: TextView
    private val handler = Handler(Looper.getMainLooper())
    private val refresh = object: Runnable { override fun run() { display.text = Work.status; handler.postDelayed(this, 1000) } }
    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        display = TextView(this)
        val layout = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(20,20,20,20) }
        layout.addView(Button(this).apply { text = "Iniciar prueba SQLite aislada"; setOnClickListener {
            if (!Work.busy) AlertDialog.Builder(this@MainActivity).setTitle("Crear base experimental nueva")
                .setMessage("Solo se creará una base privada nueva de este probe. Se comprobarán provisión y reapertura; no se importarán patrones ni se reservará nada.")
                .setNegativeButton("Cancelar", null).setPositiveButton("Iniciar") { _, _ -> Work.run(applicationContext) }.show()
        } })
        layout.addView(Button(this).apply { text = "Exportar informe"; setOnClickListener {
            if (!Work.busy) try { startActivityForResult(Intent(Intent.ACTION_CREATE_DOCUMENT).apply { addCategory(Intent.CATEGORY_OPENABLE); type = "text/plain"; putExtra(Intent.EXTRA_TITLE, "sqliteprobe-informe.txt") }, 1) }
            catch (_: Exception) { this@MainActivity.display.text = "No se pudo abrir el selector de informe" }
        } })
        layout.addView(ScrollView(this).apply { addView(this@MainActivity.display) }, LinearLayout.LayoutParams(-1,0,1f)); setContentView(layout)
    }
    override fun onStart() { super.onStart(); handler.post(refresh) }
    override fun onStop() { handler.removeCallbacks(refresh); super.onStop() }
    @Deprecated("Compatible con API 24") override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == 1 && resultCode == RESULT_OK && data?.data != null) Work.export(applicationContext, data.data!!)
    }
}
