// SPDX-License-Identifier: GPL-3.0-or-later
package org.motoprint.e2p31

import org.motoprint.persistence.*
import org.motoprint.e2p3.SimulatedCoordinator
import org.motoprint.e2p32.Custody
import java.io.ByteArrayInputStream
import java.io.File
import java.security.MessageDigest
import java.util.Collections
import java.util.concurrent.CountDownLatch

private val bytes = ByteArray(4096) { (it % 251).toByte() }
private val hash = MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it.toInt() and 255) }
private fun binding() = Authority.Binding("auth", "job", bytes.size, hash, "profile", "device", Authority.Mode.SIMULATED)
private fun snapshot(): Pair<JdbcTestDriver, ValidatedSnapshot> {
    val d = JdbcTestDriver(); val r = Repository(d); r.provisionNewSimulation(LegacyStatus.NONE_CONFIRMED)
    r.importGeneration("generation", ByteArrayInputStream(bytes), bytes.size, hash)
    return d to r.snapshot("generation")
}
private fun database() = File.createTempFile("p31-", ".db").also { it.deleteOnExit() }
private fun open(file: File) = JdbcTestDriver("jdbc:sqlite:${file.absolutePath}")
private class Inject(private val inner: SqlDriver, private val marker: String, private val after: Boolean) : SqlDriver {
    var enabled = true
    override fun <T> transaction(block: (SqlTx) -> T): T {
        var selected = false
        val result = inner.transaction { tx -> block(object : SqlTx {
            override fun exec(sql: String, args: List<Any?>): Int {
                if (enabled && sql.contains(marker)) { selected = true; if (!after) error("before statement") }
                return tx.exec(sql, args)
            }
            override fun one(sql: String, args: List<Any?>) = tx.one(sql, args)
        }) }
        if (enabled && selected && after) { enabled = false; error("ambiguous commit") }
        return result
    }
}
private class PauseAfterReserve(private val inner: SqlDriver, val reserved: CountDownLatch, val resume: CountDownLatch) : SqlDriver {
    override fun <T> transaction(block: (SqlTx) -> T): T {
        var selected = false
        val result = inner.transaction { tx -> block(object : SqlTx {
            override fun exec(sql: String, args: List<Any?>): Int { if (sql.contains("state='RESERVED'")) selected = true; return tx.exec(sql,args) }
            override fun one(sql: String, args: List<Any?>) = tx.one(sql,args)
        }) }
        if (selected) { reserved.countDown(); resume.await() }
        return result
    }
}
fun main(args: Array<String>) {
    if (args.isNotEmpty()) {
        val (sd, s) = snapshot(); val d = open(File(args[0])); val result = Authority(d).runSimulation(binding(), s)
        println("RESULT=${result.status},${result.fakeOpens}"); d.close(); sd.close(); return
    }
    val (snapDb, s) = snapshot(); val b = binding()
    // Android's legitimate metadata is the only additional object permitted.
    for (metadata in listOf(false,true)) {
        JdbcTestDriver().use { d ->
            if(metadata) d.connection.createStatement().use { it.execute("CREATE TABLE android_metadata (locale TEXT)") }
            val a=Authority(d); check(a.inspectLayout()=="EMPTY"); a.initializeEmpty(); check(a.inspectLayout()=="READY")
        }
        JdbcTestDriver().use { d ->
            if(metadata) d.connection.createStatement().use { it.execute("CREATE TABLE android_metadata (locale TEXT)") }
            val c=Custody(d); check(c.inspectLayout()=="EMPTY"); c.initializeEmpty(); check(c.inspectLayout()=="READY")
        }
    }
    for (schema in listOf("CREATE TABLE android_metadata (locale INTEGER)","CREATE TABLE stray (value TEXT)")) {
        JdbcTestDriver().use { d -> d.connection.createStatement().use { it.execute(schema) }; check(runCatching { Authority(d).inspectLayout() }.isFailure) }
        JdbcTestDriver().use { d -> d.connection.createStatement().use { it.execute(schema) }; check(runCatching { Custody(d).inspectLayout() }.isFailure) }
    }
    run { JdbcTestDriver().use { d -> val a=Authority(d); a.initializeEmpty(); d.connection.createStatement().use { it.execute("DROP INDEX exclusive_execution") }; check(runCatching { Authority(d).inspectLayout() }.isFailure) } }
    run { JdbcTestDriver().use { d -> val c=Custody(d); c.initializeEmpty(); d.connection.createStatement().use { it.execute("ALTER TABLE snapshots ADD COLUMN extra TEXT") }; check(runCatching { Custody(d).inspectLayout() }.isFailure) } }
    run { JdbcTestDriver().use { d -> d.fault=JdbcTestDriver.Fault.BEFORE_COMMIT; check(runCatching { Authority(d).initializeEmpty() }.isFailure); check(Authority(d).inspectLayout()=="EMPTY") } }
    run {
        JdbcTestDriver().use { ad -> JdbcTestDriver().use { cd ->
            val a=Authority(ad); val c=Custody(cd); a.initializeEmpty(); c.initializeEmpty()
            check(a.inspectIdentity()==null && c.inspectIdentity()==null)
            check(c.store(b.authorization,ByteArrayInputStream(bytes),bytes.size,hash))
            check(a.inspectIdentity()!=c.inspectIdentity()) // interrupted import must block
            check(a.issueStoredSimulation(b,c)); check(a.inspectIdentity()==c.inspectIdentity())
            check(a.checkpointStoredSimulation(b,c,false)=="RESERVED")
            val before=a.result(b.authorization); check(a.inspectLayout()=="READY" && c.inspectLayout()=="READY")
            check(a.inspectIdentity()==c.inspectIdentity() && a.result(b.authorization)==before)
        } }
    }
    fun setup(): Pair<File, JdbcTestDriver> { val f = database(); val d = open(f); Authority(d).initializeEmpty(); check(Authority(d).issue(b, s)); return f to d }
    run {
        val (f,d)=setup(); val cd=open(database()); val c=Custody(cd); c.initializeEmpty(); check(c.store(b.authorization,ByteArrayInputStream(bytes),bytes.size,hash))
        check(Authority(d).checkpointStoredSimulation(b,c,false)=="RESERVED")
        open(f).use { reopened -> val a=Authority(reopened); check(a.inspectLayout()=="READY"); check(a.result(b.authorization)!!.terminal=="RESERVED"); check(a.runStoredSimulation(b,c).opens==0) }
        cd.close(); d.close()
    }
    run {
        val (f,d) = setup(); val a = Authority(d)
        check(!a.issue(b,s)); check(!a.issue(b.copy(authorization="other"),s))
        listOf(b.copy(job="other"), b.copy(length=b.length-1), b.copy(sha256="0".repeat(64)), b.copy(profile="x"), b.copy(device="x"), b.copy(mode=Authority.Mode.PHYSICAL)).forEach { check(a.runSimulation(it,s).fakeOpens == 0) }
        check(a.runSimulation(b,s) == Authority.Result("COMPLETED",1)); check(a.runSimulation(b,s).fakeOpens == 0)
        d.close(); open(f).use { check(Authority(it).inspect("auth") == "COMPLETED") }
    }
    run {
        val (f,d1) = setup(); val d2 = open(f); val gate=CountDownLatch(1); val out=Collections.synchronizedList(mutableListOf<Authority.Result>())
        val threads=listOf(d1,d2).map { driver -> Thread { gate.await(); out.add(Authority(driver).runSimulation(b,s)) }.also { it.start() } }
        gate.countDown(); threads.forEach { it.join() }; check(out.size == 2 && out.sumOf { it.fakeOpens } <= 1); check(out.count { it.status == "COMPLETED" } <= 1)
        d1.close(); d2.close()
    }
    for ((marker, expected) in listOf("state='RESERVED'" to "ACTIVE_OR_INTERRUPTED_UNCERTAIN", "state='STARTED'" to "ACTIVE_OR_INTERRUPTED_UNCERTAIN", "state='COMPLETED'" to "COMPLETED")) {
        val (f,d) = setup(); val a = Authority(Inject(d,marker,true)); val result = a.runSimulation(b,s)
        if (marker != "state='COMPLETED'") check(result.fakeOpens == 0) else check(result.fakeOpens == 1 && result.status == "UNCERTAIN")
        open(f).use { other -> val view=Authority(other); check(view.inspect("auth") == expected); check(view.runSimulation(b,s).fakeOpens == 0) }
        d.close()
    }
    run {
        val (f,d) = setup(); val a = Authority(Inject(d,"state='RESERVED'",false)); check(a.runSimulation(b,s).fakeOpens == 0)
        check(a.runSimulation(b,s).fakeOpens == 0)
        open(f).use { check(Authority(it).inspect("auth") == "AUTHORIZED") }; d.close()
    }
    run {
        val (f,d) = setup(); val a = Authority(Inject(d,"state='STARTED'",false)); check(a.runSimulation(b,s).fakeOpens == 0)
        open(f).use { check(Authority(it).inspect("auth") == "ACTIVE_OR_INTERRUPTED_UNCERTAIN") }; d.close()
    }
    run {
        val (f,d) = setup(); val a = Authority(Inject(d,"state='COMPLETED'",false))
        check(a.runSimulation(b,s) == Authority.Result("UNCERTAIN",1))
        open(f).use { other -> val view=Authority(other); check(view.inspect("auth") == "ACTIVE_OR_INTERRUPTED_UNCERTAIN"); check(view.runSimulation(b,s).fakeOpens == 0) }; d.close()
    }
    run {
        val (f,d) = setup(); check(Authority(d).issue(b.copy(authorization="auth2", job="job2"),s)); val reserved=CountDownLatch(1); val resume=CountDownLatch(1)
        val result=Collections.synchronizedList(mutableListOf<Authority.Result>())
        val worker=Thread { result.add(Authority(PauseAfterReserve(d,reserved,resume)).runSimulation(b,s)) }; worker.start(); reserved.await()
        open(f).use { other -> val observer=Authority(other); check(observer.inspect("auth") == "ACTIVE_OR_INTERRUPTED_UNCERTAIN"); check(observer.runSimulation(b,s).fakeOpens == 0); check(observer.runSimulation(b.copy(authorization="auth2",job="job2"),s).fakeOpens == 0) }
        resume.countDown(); worker.join(); check(result.single().status == "COMPLETED"); d.close()
    }
    run {
        val f=database(); val d=open(f); val a=Authority(d); a.initializeEmpty()
        check(a.issue(b.copy(mode=Authority.Mode.PHYSICAL),s)); check(a.runSimulation(b,s).fakeOpens == 0); check(a.runSimulation(b.copy(mode=Authority.Mode.PHYSICAL),s).fakeOpens == 0); d.close()
    }
    // Exercise persistence failures in the actual stored-snapshot/TransferController path.
    for (marker in listOf("state='RESERVED'", "state='STARTED'", "state=?")) {
        val (f,d)=setup(); val cf=database(); val cd=open(cf); val custody=Custody(cd); custody.initializeEmpty()
        check(custody.store(b.authorization,ByteArrayInputStream(bytes),bytes.size,hash))
        val result=Authority(Inject(d,marker,true)).runStoredSimulation(b,custody)
        if (marker == "state=?") check(result.status == "UNCERTAIN" && result.opens == 1)
        else check(result.opens == 0 && result.status == "BLOCKED_OR_UNCERTAIN")
        open(f).use { other -> val view=Authority(other); val stored=view.result(b.authorization)!!
            if(marker == "state=?") check(stored.terminal=="COMPLETED" && stored.acceptedBytes==bytes.size.toLong() && stored.calls==1)
            else check(stored.terminal in listOf("RESERVED","STARTED") && stored.acceptedBytes==null && stored.calls==null)
            check(view.runStoredSimulation(b,custody).opens == 0) }
        cd.close(); d.close()
    }
    run {
        val (f,d1)=setup(); val d2=open(f); val cf=database(); val cd=open(cf); val c=Custody(cd); c.initializeEmpty()
        check(c.store(b.authorization,ByteArrayInputStream(bytes),bytes.size,hash))
        val cd2=open(cf); val gate=CountDownLatch(1); val results=Collections.synchronizedList(mutableListOf<Authority.IntegratedResult>())
        val threads=listOf(d1 to c,d2 to Custody(cd2)).map { (driver,custody) -> Thread { gate.await(); results.add(Authority(driver).runStoredSimulation(b,custody)) }.also { it.start() } }
        gate.countDown(); threads.forEach { it.join() }; check(results.size==2 && results.sumOf { it.opens } <= 1)
        cd2.close(); cd.close(); d2.close(); d1.close()
    }
    run {
        val f=database(); val d=open(f); val a=Authority(d); a.initializeEmpty()
        val cf=database(); val cd=open(cf); val c=Custody(cd); c.initializeEmpty(); check(c.store(b.authorization,ByteArrayInputStream(bytes),bytes.size,hash))
        val physical=b.copy(device="mock-epson",mode=Authority.Mode.PHYSICAL)
        check(a.issue(physical,s)); check(a.runStoredPhysicalMock(physical.copy(mode=Authority.Mode.SIMULATED),c).opens==0)
        check(a.runStoredPhysicalMock(physical.copy(job="other"),c).opens==0)
        val result=a.runStoredPhysicalMock(physical,c)
        check(result.status=="COMPLETED" && result.opens==1 && result.writes>0 && result.accepted==bytes.size.toLong())
        val persisted=a.result(physical.authorization)!!
        check(persisted.terminal=="COMPLETED" && persisted.readBytes==bytes.size.toLong() && persisted.acceptedBytes==bytes.size.toLong() && persisted.calls==1 && persisted.transfer=="SUCCESS" && persisted.cleanup=="OK" && persisted.error==null)
        open(f).use { check(Authority(it).result(physical.authorization)==persisted) }
        check(a.inspect(physical.authorization)=="COMPLETED"); check(a.runStoredPhysicalMock(physical,c).opens==0)
        cd.close(); d.close()
    }
    for (marker in listOf("state='RESERVED'", "state='STARTED'")) {
        val f=database(); val d=open(f); val a=Authority(d); a.initializeEmpty()
        val physical=b.copy(device="mock-epson",mode=Authority.Mode.PHYSICAL); check(a.issue(physical,s))
        val cf=database(); val cd=open(cf); val c=Custody(cd); c.initializeEmpty(); check(c.store(b.authorization,ByteArrayInputStream(bytes),bytes.size,hash))
        val result=Authority(Inject(d,marker,true)).runStoredPhysicalMock(physical,c)
        check(result.opens==0 && result.status=="BLOCKED_OR_UNCERTAIN")
        open(f).use { check(Authority(it).runStoredPhysicalMock(physical,c).opens==0) }
        cd.close(); d.close()
    }
    check(java.lang.reflect.Modifier.isPrivate(Class.forName("org.motoprint.e2p31.Authority\$PrivatePhysicalBackend").modifiers))
    check(java.lang.reflect.Modifier.isPrivate(Class.forName("org.motoprint.e2p31.Authority\$Capability").modifiers))
    run {
        val (f,d)=setup(); val cf=database(); val cd=open(cf); val custody=Custody(cd); custody.initializeEmpty(); check(custody.store(b.authorization,ByteArrayInputStream(bytes),bytes.size,hash))
        val result=Authority(Inject(d,"INSERT INTO execution_results",false)).runStoredSimulation(b,custody)
        check(result.status=="UNCERTAIN" && result.opens==1)
        open(f).use { other -> val view=Authority(other); val record=view.result(b.authorization)!!; check(record.terminal=="STARTED" && record.acceptedBytes==null && record.calls==null); check(view.runStoredSimulation(b,custody).opens==0) }
        cd.close(); d.close()
    }
    run {
        val (f,d)=setup(); check(Authority(d).runSimulation(b,s).status=="COMPLETED")
        d.connection.createStatement().use { it.execute("DROP TABLE execution_results"); it.execute("PRAGMA user_version=1") }; d.close()
        open(f).use { old -> val a=Authority(old); val record=a.result(b.authorization)!!; check(record.terminal=="COMPLETED" && record.calls==null && record.acceptedBytes==null); check(a.runSimulation(b,s).fakeOpens==0) }
        open(f).use { reopened -> check(Authority(reopened).result(b.authorization)!!.terminal=="COMPLETED") }
    }
    run {
        val (_,d)=setup(); val bridge=SimulatedBridge(Authority(d),s,b)
        val selection=SimulatedCoordinator.Selection(b.job,b.device,b.profile,b.length,b.sha256)
        check(bridge.confirmAndRun(selection,false).fakeOpens == 0)
        check(bridge.confirmAndRun(selection.copy(device="other"),true).fakeOpens == 0)
        check(bridge.confirmAndRun(selection,true) == Authority.Result("COMPLETED",1))
        check(bridge.confirmAndRun(selection,true).fakeOpens == 0); d.close()
    }
    run {
        val (_,d)=setup(); d.connection.createStatement().use { it.execute("DROP INDEX exclusive_execution") }
        check(Authority(d).runSimulation(b,s).fakeOpens == 0); d.close()
    }
    for (afterStart in listOf(false,true)) {
        val (f,d)=setup(); val cf=database(); val cd=open(cf); val c=Custody(cd); c.initializeEmpty()
        check(c.store(b.authorization,ByteArrayInputStream(bytes),bytes.size,hash))
        val signalled=CountDownLatch(1); val resume=CountDownLatch(1)
        val results=Collections.synchronizedList(mutableListOf<String>())
        val thread=Thread { results.add(Authority(d).pauseStoredSimulation(b,c,afterStart,{ signalled.countDown() },resume)) }; thread.start(); signalled.await()
        check(thread.isAlive)
        open(f).use { other -> val reopened=Authority(other)
            check(reopened.result(b.authorization)!!.terminal==if(afterStart) "STARTED" else "RESERVED")
            check(reopened.runStoredSimulation(b,c).opens==0)
        }; resume.countDown(); thread.join(); check(results.single()==if(afterStart) "STARTED" else "RESERVED"); d.close(); cd.close()
    }
    for (failBefore in listOf(false,true)) {
        val (_,d)=setup(); val cf=database(); val cd=open(cf); val c=Custody(cd); c.initializeEmpty(); check(c.store(b.authorization,ByteArrayInputStream(bytes),bytes.size,hash))
        val events=JdbcTestDriver(); events.transaction { it.exec("CREATE TABLE evidence (kind TEXT NOT NULL)") }
        val observer=object:Authority.FakeOpenObserver {
            override fun beforeOpen() { if(failBefore) error("evidence unavailable"); events.transaction { it.exec("INSERT INTO evidence VALUES(?)",listOf("attempt")) } }
            override fun afterOpen() { events.transaction { it.exec("INSERT INTO evidence VALUES(?)",listOf("confirmed")) } }
        }
        val result=Authority(d).runStoredSimulationObserved(b,c,observer)
        if(failBefore) check(result.opens==0 && result.status=="UNCERTAIN")
        else { check(result.opens==1 && result.status=="COMPLETED"); check(events.transaction { (it.one("SELECT count(*) FROM evidence")!![0] as Number).toInt() }==2) }
        events.close(); cd.close(); d.close()
    }
    run {
        val (f,d)=setup(); val cf=database(); val cd=open(cf); val c=Custody(cd); c.initializeEmpty(); check(c.store(b.authorization,ByteArrayInputStream(bytes),bytes.size,hash))
        val paused=CountDownLatch(1); val resume=CountDownLatch(1); val done=Collections.synchronizedList(mutableListOf<Authority.IntegratedResult>())
        val observer=object:Authority.FakeOpenObserver {
            override fun beforeOpen() {}
            override fun afterOpen() {}
            override fun afterWrite(accepted:Int) { paused.countDown(); resume.await() }
        }
        val thread=Thread { done.add(Authority(d).runStoredSimulationObserved(b,c,observer)) }; thread.start(); paused.await()
        open(f).use { check(Authority(it).runStoredSimulation(b,c).opens==0) }
        check(thread.isAlive); resume.countDown(); thread.join(); check(done.single().status=="COMPLETED" && done.single().opens==1)
        cd.close(); d.close()
    }
    run {
        val (f,d) = setup(); d.close()
        val java = File(System.getProperty("java.home"),"bin/java").absolutePath; val cp=System.getProperty("java.class.path")
        val p1=ProcessBuilder(java,"-cp",cp,"org.motoprint.e2p31.AuthorityTestsKt",f.absolutePath).redirectErrorStream(true).start()
        val p2=ProcessBuilder(java,"-cp",cp,"org.motoprint.e2p31.AuthorityTestsKt",f.absolutePath).redirectErrorStream(true).start()
        val outputs=listOf(p1.inputStream.bufferedReader().readText(),p2.inputStream.bufferedReader().readText()); check(p1.waitFor()==0 && p2.waitFor()==0)
        println("Process results: " + outputs.map { Regex("RESULT=[A-Z_]+,[0-9]+").find(it)?.value })
        check(outputs.count { it.contains("RESULT=") } == 2)
        check(outputs.sumOf { text -> Regex("RESULT=[A-Z_]+,1").findAll(text).count() } <= 1) { outputs.toString() }
    }
    System.getenv("PRN_FILE")?.let { path ->
        val input=File(path).readBytes(); val digest=MessageDigest.getInstance("SHA-256").digest(input).joinToString("") { "%02x".format(it.toInt() and 255) }
        val vd=JdbcTestDriver(); val r=Repository(vd); r.provisionNewSimulation(LegacyStatus.NONE_CONFIRMED)
        r.importGeneration("prn",ByteArrayInputStream(input),input.size,digest); val snapshot=r.snapshot("prn")
        val dbFile=database(); val cd=JdbcTestDriver("jdbc:sqlite:${dbFile.absolutePath}"); val c=Custody(cd); c.initializeEmpty(); check(c.store("prnauth",ByteArrayInputStream(input),input.size,digest))
        cd.close(); val reopened=JdbcTestDriver("jdbc:sqlite:${dbFile.absolutePath}"); val custody=Custody(reopened)
        val authFile=database(); val ad=open(authFile); val authority=Authority(ad); authority.initializeEmpty()
        val bind=Authority.Binding("prnauth","prnjob",input.size,digest,"fake","simulated",Authority.Mode.SIMULATED)
        check(authority.issueStoredSimulation(bind,custody)); check(!authority.issueStoredSimulation(bind,custody)); check(authority.runStoredSimulation(bind.copy(job="other"),custody).opens==0)
        check(authority.runStoredSimulation(bind.copy(sha256="0".repeat(64)),Custody(reopened)).opens==0)
        val out=authority.runStoredSimulation(bind,custody)
        check(out.status=="COMPLETED" && out.opens==1 && out.writes>0 && out.accepted==input.size.toLong()); check(authority.inspect("prnauth")=="COMPLETED")
        val saved=authority.result("prnauth")!!; check(saved.terminal=="COMPLETED" && saved.readBytes==input.size.toLong() && saved.acceptedBytes==input.size.toLong() && saved.calls==out.writes && saved.cleanup=="OK")
        open(authFile).use { check(Authority(it).result("prnauth")==saved) }
        check(authority.runStoredSimulation(bind,custody).opens==0)
        check(authority.runStoredSimulation(bind.copy(mode=Authority.Mode.PHYSICAL),custody).opens==0)
        ad.close(); reopened.close(); vd.close(); println("Stored PRN + authority + TransferController + fake: PASS")
    }
    snapDb.close(); println("E2-P3.1 authority: 13 groups PASS")
}
