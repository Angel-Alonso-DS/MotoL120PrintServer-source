// SPDX-License-Identifier: GPL-3.0-or-later
package org.motoprint.e2p4

import org.motoprint.e2c1.*
import org.motoprint.e2p1.*
import org.motoprint.e2p31.Authority
import org.motoprint.e2p32.Custody
import org.motoprint.persistence.*
import java.io.ByteArrayInputStream
import java.io.File
import java.nio.file.Files
import java.security.MessageDigest
import java.util.concurrent.CountDownLatch
import java.util.concurrent.atomic.AtomicInteger
import kotlin.concurrent.thread

private const val KEY = "/dev/bus/usb/001/002#1002"
private const val OTHER_KEY = "/dev/bus/usb/001/003#1003"
private const val SIZE = 40_000
private val data = ByteArray(SIZE) { (it % 251).toByte() }
private fun sha(b: ByteArray) = MessageDigest.getInstance("SHA-256").digest(b).joinToString("") { "%02x".format(it.toInt() and 255) }
private val hash = sha(data)

private fun binding(auth: String = "auth", job: String = "job") =
    PhysicalAuthority.Binding(auth, job, SIZE, hash, "profile-a", KEY, PhysicalAuthority.Mode.PHYSICAL)
private fun summary(b: PhysicalAuthority.Binding) =
    PhysicalAuthority.ConsentSummary(b.job, b.length, b.sha256, b.profile, b.device)

private class FakeClock(var now: Long = -5_000_000_000L) : Clock { override fun nanoTime() = now }

private class MockPort : UsbPermissionPort {
    val devicesCalls = AtomicInteger(); val permissionCalls = AtomicInteger(); val requests = AtomicInteger()
    val opens = AtomicInteger(); val claims = AtomicInteger(); val bulkOuts = AtomicInteger()
    val releases = AtomicInteger(); val closes = AtomicInteger()
    @Volatile var present = true
    @Volatile var allowed = true
    @Volatile var key = KEY
    var loseAfterWrite = false
    private val descriptor = DeviceDescriptor(0x04b8, 0x005e, 0, listOf(InterfaceDescriptor(0, 0, 7, 1, 2, listOf(Endpoint(4, 2, 64)))))
    override fun devices(): List<UsbCandidate> { devicesCalls.incrementAndGet(); return if (present) listOf(UsbCandidate(key, descriptor)) else emptyList() }
    override fun hasPermission(key: String): Boolean { permissionCalls.incrementAndGet(); return allowed }
    override fun requestPermission(key: String) { requests.incrementAndGet() }
    override fun open(key: String): UsbConnectionPort {
        opens.incrementAndGet()
        return object : UsbConnectionPort {
            override fun claim(interfaceIndex: Int, force: Boolean): Boolean { claims.incrementAndGet(); return !force }
            override fun bulkOut(interfaceIndex: Int, endpointIndex: Int, buffer: ByteArray, offset: Int, length: Int, timeoutMs: Int): Int {
                bulkOuts.incrementAndGet(); if (loseAfterWrite) allowed = false; return length
            }
            override fun release(interfaceIndex: Int): Boolean { releases.incrementAndGet(); return true }
            override fun close() { closes.incrementAndGet() }
        }
    }
    fun assertUntouched(label: String) {
        check(opens.get() == 0 && claims.get() == 0 && bulkOuts.get() == 0 && requests.get() == 0) {
            "$label: opens=${opens.get()} claims=${claims.get()} bulkOut=${bulkOuts.get()} requests=${requests.get()}"
        }
    }
}

/** Fails before or after the commit of the first transaction that executes [marker]. */
private class Fault(private val inner: SqlDriver, private val marker: String, private val after: Boolean) : SqlDriver {
    var fired = false; private set
    /** Statements executed by the faulted transaction. */
    var statements = emptyList<String>(); private set
    override fun <T> transaction(block: (SqlTx) -> T): T {
        var selected = false
        val executed = mutableListOf<String>()
        val result = inner.transaction { tx ->
            val value = block(object : SqlTx {
                override fun exec(sql: String, args: List<Any?>): Int {
                    executed.add(sql); if (!fired && sql.contains(marker)) { selected = true; statements = executed }
                    return tx.exec(sql, args)
                }
                override fun one(sql: String, args: List<Any?>) = tx.one(sql, args)
            })
            if (selected && !after) { fired = true; error("injected before commit") }
            value
        }
        if (selected && after) { fired = true; error("injected ambiguous commit") }
        return result
    }
}
/** Runs [action] once, right after the transaction that reserved has committed. */
private class AfterReserve(private val inner: SqlDriver, private val action: () -> Unit) : SqlDriver {
    var fired = false; private set
    override fun <T> transaction(block: (SqlTx) -> T): T {
        var selected = false
        val result = inner.transaction { tx -> block(object : SqlTx {
            override fun exec(sql: String, args: List<Any?>): Int { if (sql.contains("SET state='RESERVED'")) selected = true; return tx.exec(sql, args) }
            override fun one(sql: String, args: List<Any?>) = tx.one(sql, args)
        }) }
        if (selected && !fired) { fired = true; action() }
        return result
    }
}
/** Reports zero affected rows for one statement, without executing it. */
private class ZeroRows(private val inner: SqlDriver, private val marker: String) : SqlDriver {
    var fired = false; private set
    override fun <T> transaction(block: (SqlTx) -> T): T = inner.transaction { tx -> block(object : SqlTx {
        override fun exec(sql: String, args: List<Any?>): Int = if (sql.contains(marker)) { fired = true; 0 } else tx.exec(sql, args)
        override fun one(sql: String, args: List<Any?>) = tx.one(sql, args)
    }) }
}

private fun temp(prefix: String): File = Files.createTempFile(prefix, ".db").toFile().also { it.deleteOnExit() }
private fun open(f: File) = JdbcTestDriver("jdbc:sqlite:${f.absolutePath}")

private fun validated(): ValidatedSnapshot = JdbcTestDriver().use { d ->
    val r = Repository(d); r.provisionNewSimulation(LegacyStatus.NONE_CONFIRMED)
    r.importGeneration("generation", ByteArrayInputStream(data), data.size, hash)
    r.snapshot("generation")
}

/** One authority database and one custody database; every Fixture.authority() is a new "process". */
private class Fixture : AutoCloseable {
    val file = temp("p4-authority-")
    val custodyDriver = open(temp("p4-custody-"))
    val custody = Custody(custodyDriver).also { it.initializeEmpty() }
    val port = MockPort()
    val clock = FakeClock()
    private val drivers = mutableListOf<JdbcTestDriver>()
    fun driver(): JdbcTestDriver = open(file).also { drivers.add(it) }
    fun authority(db: SqlDriver = driver()) = PhysicalAuthority(db, port, clock)
    fun prepare(b: PhysicalAuthority.Binding = binding(), snapshot: Boolean = true): PhysicalAuthority {
        val a = authority()
        if (a.inspectLayout() == "EMPTY") a.initializeEmpty()
        check(a.issue(b, validated()))
        if (snapshot) check(custody.store(b.authorization, ByteArrayInputStream(data), data.size, hash))
        return a
    }
    private fun <T> read(sql: String, args: List<Any?>, map: (List<Any?>?) -> T): T =
        open(file).use { d -> d.transaction { map(it.one(sql, args)) } }
    /** Reopens the database: schema must still be valid. */
    fun state(auth: String = "auth"): String {
        open(file).use { check(PhysicalAuthority(it, port, clock).inspectLayout() == "READY") }
        return read("SELECT state FROM authorizations WHERE authorization=?", listOf(auth)) { it!![0] as String }
    }
    fun consent(id: String): String = read("SELECT state FROM consents WHERE consent_id=?", listOf(id)) { it!![0] as String }
    fun consents(): Int = read("SELECT count(*) FROM consents", emptyList()) { (it!![0] as Number).toInt() }
    fun results(): Int = read("SELECT count(*) FROM execution_results", emptyList()) { (it!![0] as Number).toInt() }
    override fun close() { drivers.forEach { it.close() }; custodyDriver.close() }
}

private fun PhysicalAuthority.consent(b: PhysicalAuthority.Binding = binding()): String {
    val r = recordConsent(b, summary(b), true)
    check(r.status == "RECORDED" && r.consentId != null) { "consent: ${r.status}" }
    return r.consentId
}
private fun PhysicalAuthority.IntegratedResult.assertZero(status: String, label: String) =
    check(this.status == status && opens == 0 && writes == 0 && accepted == 0L) { "$label: $this" }

private var passed = 0
private fun case(name: String, body: (Fixture) -> Unit) {
    Fixture().use(body); passed++; println("$name PASS")
}

fun main() {
    case("C00 schema, layout and triggers") { f ->
        val a = f.authority(); check(a.inspectLayout() == "EMPTY"); a.initializeEmpty(); check(a.inspectLayout() == "READY")
        check(runCatching { f.authority().initializeEmpty() }.isFailure)
        JdbcTestDriver().use { d ->
            d.connection.createStatement().use { it.execute("CREATE TABLE android_metadata (locale TEXT)") }
            val m = PhysicalAuthority(d, f.port); check(m.inspectLayout() == "EMPTY"); m.initializeEmpty(); check(m.inspectLayout() == "READY")
        }
        for (extra in listOf("CREATE TABLE stray (v TEXT)", "DROP TRIGGER consent_no_delete", "DROP INDEX one_pending_consent", "PRAGMA user_version = 2")) {
            JdbcTestDriver().use { d ->
                PhysicalAuthority(d, f.port).initializeEmpty()
                d.connection.createStatement().use { it.execute(extra) }
                check(runCatching { PhysicalAuthority(d, f.port).inspectLayout() }.isFailure) { extra }
            }
        }
        val b = binding(); check(a.issue(b, validated())); check(!a.issue(b, validated()))
        val first = a.consent(); val second = a.consent()
        f.driver().let { d ->
            fun refused(sql: String) = check(runCatching { d.connection.createStatement().use { it.executeUpdate(sql) } }.isFailure) { sql }
            refused("DELETE FROM consents")
            refused("DELETE FROM authorizations")
            refused("UPDATE consents SET sha256='x'")
            refused("UPDATE consents SET session_id='x'")
            refused("UPDATE consents SET ttl_ms=999999999 WHERE consent_id='$second'")
            refused("UPDATE consents SET state='PENDING' WHERE consent_id='$first'")
            refused("UPDATE consents SET state='CONSUMED' WHERE consent_id='$first'")
            refused("UPDATE authorizations SET profile='other'")
            refused("UPDATE authorizations SET state='COMPLETED',nonce='n'")
            refused("INSERT INTO consents SELECT 'dup',authorization,job,length,sha256,profile,device_key,session_id,issued_at_mono,ttl_ms,'PENDING' FROM consents WHERE consent_id='$second'")
        }
        check(f.consent(first) == "VOID" && f.consent(second) == "PENDING" && f.state() == "AUTHORIZED")
        f.port.assertUntouched("C00")
    }

    case("C01 no consent") { f ->
        val a = f.prepare()
        a.runPhysical(binding(), "no-such-consent", f.custody).assertZero("REJECTED", "C01")
        check(f.state() == "AUTHORIZED" && f.consents() == 0 && f.results() == 0); f.port.assertUntouched("C01")
    }

    case("C02 humanConfirmed=false") { f ->
        val a = f.prepare()
        val r = a.recordConsent(binding(), summary(binding()), false)
        check(r.status == "REJECTED" && r.consentId == null)
        check(f.state() == "AUTHORIZED" && f.consents() == 0); f.port.assertUntouched("C02")
    }

    case("C03 presented summary differs") { f ->
        val a = f.prepare(); val b = binding(); val s = summary(b)
        val valid = a.consent()
        for (other in listOf(s.copy(job = "job2"), s.copy(length = SIZE - 1), s.copy(sha256 = sha(byteArrayOf(1))),
                s.copy(sha256 = s.sha256.take(16)), s.copy(profile = "profile-b"), s.copy(deviceKey = OTHER_KEY))) {
            check(a.recordConsent(b, other, true).status == "REJECTED") { "C03 $other" }
        }
        check(f.state() == "AUTHORIZED" && f.consents() == 1 && f.consent(valid) == "PENDING"); f.port.assertUntouched("C03")
    }

    case("C04 consent from another session") { f ->
        val id = f.prepare().consent()
        f.authority().runPhysical(binding(), id, f.custody).assertZero("REJECTED", "C04")
        check(f.state() == "AUTHORIZED" && f.consent(id) == "PENDING" && f.results() == 0); f.port.assertUntouched("C04")
    }

    case("C05 expired consent") { f ->
        val a = f.prepare(); val id = a.consent()
        f.clock.now += 120_000L * 1_000_000
        a.runPhysical(binding(), id, f.custody).assertZero("REJECTED", "C05 at TTL")
        f.clock.now += 1_000_000_000
        a.runPhysical(binding(), id, f.custody).assertZero("REJECTED", "C05 past TTL")
        f.clock.now -= 200_000L * 1_000_000 // clock behind the issue time
        a.runPhysical(binding(), id, f.custody).assertZero("REJECTED", "C05 negative elapsed")
        check(f.state() == "AUTHORIZED" && f.consent(id) == "PENDING"); f.port.assertUntouched("C05")
    }

    case("C06 no permission") { f ->
        val a = f.prepare(); val id = a.consent(); f.port.allowed = false
        a.runPhysical(binding(), id, f.custody).assertZero("REJECTED", "C06")
        check(f.state() == "AUTHORIZED" && f.consent(id) == "PENDING"); f.port.assertUntouched("C06")
    }

    case("C07 SIMULATED binding or foreign mode") { f ->
        val a = f.prepare(); val id = a.consent()
        val sim = binding().copy(mode = PhysicalAuthority.Mode.SIMULATED)
        check(!a.issue(sim.copy(authorization = "sim", job = "sim-job"), validated()))
        check(a.recordConsent(sim, summary(sim), true).status == "REJECTED")
        a.runPhysical(sim, id, f.custody).assertZero("REJECTED", "C07")
        check(runCatching { f.driver().connection.createStatement().use {
            it.executeUpdate("INSERT INTO authorizations VALUES('sim','sim-job',1,'x','p','d','SIMULATED','AUTHORIZED',NULL)") } }.isFailure)
        check(f.state() == "AUTHORIZED" && f.consents() == 1 && f.consent(id) == "PENDING")
        // A database owned by the E2-P3 Authority is not accepted.
        val foreign = temp("p4-foreign-")
        open(foreign).use { d ->
            val old = Authority(d); old.initializeEmpty()
            check(old.issue(Authority.Binding("auth", "job", SIZE, hash, "profile-a", "device", Authority.Mode.SIMULATED), validated()))
        }
        open(foreign).use { d -> check(runCatching { PhysicalAuthority(d, f.port).inspectLayout() }.isFailure) }
        open(foreign).use { d -> check(PhysicalAuthority(d, f.port).recordConsent(binding(), summary(binding()), true).status == "BLOCKED_OR_UNCERTAIN") }
        open(foreign).use { d -> PhysicalAuthority(d, f.port).runPhysical(binding(), id, f.custody).assertZero("BLOCKED_OR_UNCERTAIN", "C07 foreign") }
        f.port.assertUntouched("C07")
    }

    case("C08 custody snapshot absent or different") { f ->
        val a = f.prepare(snapshot = false); val id = a.consent()
        a.runPhysical(binding(), id, f.custody).assertZero("REJECTED", "C08 absent")
        val other = data.copyOf().also { it[0] = 99 }
        open(temp("p4-custody-other-")).use { d ->
            val c = Custody(d); c.initializeEmpty(); check(c.store("auth", ByteArrayInputStream(other), other.size, sha(other)))
            a.runPhysical(binding(), id, c).assertZero("REJECTED", "C08 different")
        }
        check(f.state() == "AUTHORIZED" && f.consent(id) == "PENDING"); f.port.assertUntouched("C08")
    }

    case("C09 profile change") { f ->
        val a = f.prepare(); val id = a.consent(); val changed = binding().copy(profile = "profile-b")
        a.runPhysical(changed, id, f.custody).assertZero("REJECTED", "C09")
        check(a.recordConsent(changed, summary(changed), true).status == "REJECTED")
        check(f.state() == "AUTHORIZED" && f.consent(id) == "PENDING" && f.consents() == 1); f.port.assertUntouched("C09")
    }

    case("C10 device substituted after consent") { f ->
        val a = f.prepare(); val id = a.consent(); f.port.key = OTHER_KEY
        a.runPhysical(binding(), id, f.custody).assertZero("REJECTED", "C10")
        val moved = binding().copy(device = OTHER_KEY)
        a.runPhysical(moved, id, f.custody).assertZero("REJECTED", "C10 rebound")
        check(a.recordConsent(moved, summary(moved), true).status == "REJECTED")
        check(f.state() == "AUTHORIZED" && f.consent(id) == "PENDING"); f.port.assertUntouched("C10")
    }

    case("C11 disconnection after consent") { f ->
        val a = f.prepare(); val id = a.consent(); f.port.present = false
        a.runPhysical(binding(), id, f.custody).assertZero("REJECTED", "C11")
        check(f.state() == "AUTHORIZED" && f.consent(id) == "PENDING"); f.port.assertUntouched("C11")
    }

    for ((label, change, expected) in listOf(
            Triple("C12 disconnection between RESERVED and open", { p: MockPort -> p.present = false }, "DISCONNECTED:"),
            Triple("C12 substitution between RESERVED and open", { p: MockPort -> p.key = OTHER_KEY }, "DISCONNECTED:"),
            Triple("C14 permission lost between RESERVED and open", { p: MockPort -> p.allowed = false }, "PERMISSION:"))) {
        case(label) { f ->
            f.prepare()
            val hook = AfterReserve(f.driver()) { change(f.port) }
            val a = f.authority(hook); val id = a.consent()
            val r = a.runPhysical(binding(), id, f.custody)
            check(hook.fired); r.assertZero("UNCERTAIN", label)
            check(f.state() == "UNCERTAIN" && f.consent(id) == "CONSUMED" && f.results() == 1)
            val stored = f.authority().result("auth")!!
            check(stored.terminal == "UNCERTAIN" && stored.calls == 0 && stored.error!!.startsWith(expected)) { "$label: $stored" }
            f.port.assertUntouched(label)
        }
    }

    case("C13 sequential duplicate confirmation") { f ->
        val a = f.prepare(); val id = a.consent()
        check(a.runPhysical(binding(), id, f.custody).status == "COMPLETED")
        a.runPhysical(binding(), id, f.custody).assertZero("REJECTED", "C13")
        check(a.recordConsent(binding(), summary(binding()), true).status == "REJECTED")
        check(f.state() == "COMPLETED" && f.consent(id) == "CONSUMED" && f.consents() == 1 && f.port.opens.get() == 1)
    }

    case("C13 concurrent duplicate confirmation") { f ->
        val a = f.prepare(); val id = a.consent()
        val start = CountDownLatch(1); val results = arrayOfNulls<PhysicalAuthority.IntegratedResult>(2)
        val threads = (0..1).map { i -> thread { start.await(); results[i] = a.runPhysical(binding(), id, f.custody) } }
        start.countDown(); threads.forEach { it.join() }
        check(results.sumOf { it!!.opens } == 1 && f.port.opens.get() == 1) { results.toList().toString() }
        check(results.map { it!!.status }.sorted() == listOf("COMPLETED", "REJECTED"))
        check(f.state() == "COMPLETED" && f.consent(id) == "CONSUMED" && f.results() == 1)
    }

    for (marker in listOf("SET state='CONSUMED'", "SET state='RESERVED'")) case("C13 rollback when $marker affects 0 rows") { f ->
        f.prepare()
        val zero = ZeroRows(f.driver(), marker); val a = f.authority(zero); val id = a.consent()
        a.runPhysical(binding(), id, f.custody).assertZero("REJECTED", marker)
        check(zero.fired && f.state() == "AUTHORIZED" && f.consent(id) == "PENDING"); f.port.assertUntouched(marker)
    }

    case("C14 permission lost between consent and open") { f ->
        val a = f.prepare(); val id = a.consent(); f.port.allowed = false
        a.runPhysical(binding(), id, f.custody).assertZero("REJECTED", "C14")
        check(f.state() == "AUTHORIZED" && f.consent(id) == "PENDING"); f.port.assertUntouched("C14")
    }

    case("C14 permission lost during write") { f ->
        val a = f.prepare(); val id = a.consent(); f.port.loseAfterWrite = true
        val r = a.runPhysical(binding(), id, f.custody)
        check(r.status == "UNCERTAIN" && r.opens == 1 && r.writes == 2 && r.accepted == TransferController.MAX_WRITE_BYTES.toLong()) { "$r" }
        check(f.port.bulkOuts.get() == 1 && f.port.releases.get() == 1 && f.port.closes.get() == 1 && f.port.requests.get() == 0)
        val stored = f.authority().result("auth")!!
        check(f.state() == "UNCERTAIN" && f.consent(id) == "CONSUMED" && stored.error!!.startsWith("PERMISSION:") && stored.cleanup == "OK")
    }

    for ((marker, after, expected) in listOf(
            Triple("SET state='CONSUMED'", false, "AUTHORIZED" to "PENDING"),
            Triple("SET state='CONSUMED'", true, "RESERVED" to "CONSUMED"),
            Triple("SET state='RESERVED'", false, "AUTHORIZED" to "PENDING"),
            Triple("SET state='RESERVED'", true, "RESERVED" to "CONSUMED"),
            Triple("SET state='STARTED'", false, "RESERVED" to "CONSUMED"),
            Triple("SET state='STARTED'", true, "STARTED" to "CONSUMED"))) {
        val label = "C15 ${if (after) "after" else "before"} commit of $marker"
        case(label) { f ->
            f.prepare()
            val fault = Fault(f.driver(), marker, after); val a = f.authority(fault); val id = a.consent()
            a.runPhysical(binding(), id, f.custody).assertZero("BLOCKED_OR_UNCERTAIN", label)
            check(fault.fired)
            if (!marker.contains("STARTED")) for (both in listOf("SET state='CONSUMED'", "SET state='RESERVED'"))
                check(fault.statements.any { it.contains(both) }) { "$label: $both not in the same transaction" }
            check(f.state() == expected.first && f.consent(id) == expected.second && f.results() == 0) { "$label: ${f.state()} ${f.consent(id)}" }
            a.runPhysical(binding(), id, f.custody).assertZero("BLOCKED_OR_UNCERTAIN", "$label blocked instance")
            check(a.recordConsent(binding(), summary(binding()), true).status == "BLOCKED_OR_UNCERTAIN")
            f.authority().runPhysical(binding(), id, f.custody).assertZero("REJECTED", "$label new instance")
            if (expected.first != "AUTHORIZED") {
                check(f.authority().recordConsent(binding(), summary(binding()), true).status == "REJECTED") { "$label: new consent" }
                check(f.state() == expected.first && f.consent(id) == expected.second && f.consents() == 1)
            }
            f.port.assertUntouched(label)
        }
    }

    for (after in listOf(false, true)) case("C15 consent ${if (after) "ambiguous commit" else "failed commit"} grants nothing") { f ->
        f.prepare()
        val a = f.authority(Fault(f.driver(), "INSERT INTO consents", after))
        val r = a.recordConsent(binding(), summary(binding()), true)
        check(r.status == "BLOCKED_OR_UNCERTAIN" && r.consentId == null)
        check(f.state() == "AUTHORIZED" && f.consents() == if (after) 1 else 0); f.port.assertUntouched("C15 consent")
    }

    for (after in listOf(false, true)) case("C15 result persistence ${if (after) "after" else "before"} commit") { f ->
        f.prepare()
        val a = f.authority(Fault(f.driver(), "INSERT INTO execution_results", after)); val id = a.consent()
        val r = a.runPhysical(binding(), id, f.custody)
        check(r.status == "UNCERTAIN" && r.opens == 1) { "$r" }
        check(f.state() == (if (after) "COMPLETED" else "STARTED") && f.results() == (if (after) 1 else 0) && f.consent(id) == "CONSUMED")
        f.authority().runPhysical(binding(), id, f.custody).assertZero("REJECTED", "C15 result")
        check(f.port.opens.get() == 1)
    }

    for ((label, marker, left) in listOf(Triple("C16 recovery RESERVED", "SET state='RESERVED'", "RESERVED"),
            Triple("C16 recovery STARTED", "SET state='STARTED'", "STARTED"))) case(label) { f ->
        f.prepare(); val second = binding("auth2", "job2"); f.prepare(second)
        // Simulated death: the checkpoint commits and the instance is abandoned.
        val dying = f.authority(Fault(f.driver(), marker, true))
        val pendingOther = dying.consent(second); val id = dying.consent()
        dying.runPhysical(binding(), id, f.custody).assertZero("BLOCKED_OR_UNCERTAIN", label)
        val reborn = f.authority()
        check(reborn.inspect("auth") == "ACTIVE_OR_INTERRUPTED_UNCERTAIN")
        check(reborn.recordConsent(binding(), summary(binding()), true).status == "REJECTED")
        check(reborn.recordConsent(second, summary(second), true).status == "REJECTED")
        reborn.runPhysical(binding(), id, f.custody).assertZero("REJECTED", label)
        reborn.runPhysical(second, pendingOther, f.custody).assertZero("REJECTED", "$label other authorization")
        check(reborn.result("auth")!!.terminal == left)
        check(f.state() == left && f.state("auth2") == "AUTHORIZED" && f.consent(id) == "CONSUMED" && f.consents() == 2 && f.results() == 0)
        f.port.assertUntouched(label)
    }

    case("C17 happy path") { f ->
        val a = f.prepare(); val id = a.consent()
        f.clock.now += 119_999L * 1_000_000
        val r = a.runPhysical(binding(), id, f.custody)
        check(r.status == "COMPLETED" && r.opens == 1 && r.writes > 0 && r.accepted == SIZE.toLong()) { "$r" }
        val p = f.port
        check(p.opens.get() == 1 && p.claims.get() == 1 && p.bulkOuts.get() == r.writes && p.releases.get() == 1 && p.closes.get() == 1 && p.requests.get() == 0)
        check(f.state() == "COMPLETED" && f.consent(id) == "CONSUMED" && f.results() == 1)
        val reopened = f.authority()
        val stored = reopened.result("auth")!!
        check(reopened.inspect("auth") == "COMPLETED" && reopened.inspect("none") == "MISSING" && reopened.result("none") == null)
        check(stored == PhysicalAuthority.DurableResult("COMPLETED", SIZE.toLong(), SIZE.toLong(), r.writes, "SUCCESS", "OK", null)) { "$stored" }
    }

    case("C18 new consent after VOID only while AUTHORIZED") { f ->
        val a = f.prepare()
        val expired = a.consent(); f.clock.now += 121_000L * 1_000_000
        val replaced = a.consent()
        val current = a.consent()
        check(f.consent(expired) == "VOID" && f.consent(replaced) == "VOID" && f.consent(current) == "PENDING")
        a.runPhysical(binding(), replaced, f.custody).assertZero("REJECTED", "C18 void consent")
        check(f.state() == "AUTHORIZED"); f.port.assertUntouched("C18")
        check(a.runPhysical(binding(), current, f.custody).status == "COMPLETED")
        check(a.recordConsent(binding(), summary(binding()), true).status == "REJECTED")
        check(f.state() == "COMPLETED" && f.consents() == 3 && f.consent(current) == "CONSUMED" && f.port.opens.get() == 1)
    }

    println("PhysicalAuthority: $passed cases PASS")
}
