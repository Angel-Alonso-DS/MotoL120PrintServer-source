// SPDX-License-Identifier: GPL-3.0-or-later
package org.motoprint.e2p4

import org.motoprint.e2c1.*
import org.motoprint.e2p32.Custody
import org.motoprint.persistence.SqlDriver
import org.motoprint.persistence.SqlTx
import org.motoprint.persistence.ValidatedSnapshot
import java.io.File
import java.security.MessageDigest
import java.util.UUID
import java.util.concurrent.atomic.AtomicBoolean

/** Monotonic time source; only differences between two readings are meaningful. */
fun interface Clock { fun nanoTime(): Long }

/**
 * Durable authority plus per-session human consent for the physical route. Own database, PHYSICAL only.
 * The USB port is supplied by the composition root; this file contains no Android USB code.
 * The only transfer path over that port is the private transport below.
 */
class PhysicalAuthority(
    private val db: SqlDriver,
    private val port: UsbPermissionPort,
    private val clock: Clock = Clock { System.nanoTime() },
    private val ttlMs: Long = 120_000,
    private val writeTimeoutMs: Int = 5000,
) {
    enum class Mode { SIMULATED, PHYSICAL }
    data class Binding(val authorization: String, val job: String, val length: Int, val sha256: String,
                       val profile: String, val device: String, val mode: Mode)
    /** Exactly what the UI showed to the human. */
    data class ConsentSummary(val job: String, val length: Int, val sha256: String, val profile: String, val deviceKey: String)
    data class ConsentResult(val status: String, val consentId: String?)
    data class IntegratedResult(val status: String, val opens: Int, val writes: Int, val accepted: Long)
    data class DurableResult(val terminal: String, val readBytes: Long?, val acceptedBytes: Long?, val calls: Int?,
                             val transfer: String?, val cleanup: String?, val error: String?)

    init {
        require(ttlMs in 1..Long.MAX_VALUE / 1_000_000) { "invalid consent TTL" }
        require(writeTimeoutMs in 1000..120_000) { "invalid write timeout" }
    }

    private val sessionId = UUID.randomUUID().toString()
    private var blocked = false

    private class Capability(val binding: Binding, val nonce: String) {
        private val used = AtomicBoolean(false)
        fun consume() = used.compareAndSet(false, true)
    }
    /** Deliberate rollback of a rejected state change; it does not poison the instance. */
    private class Rejected : RuntimeException()

    private fun <T> transaction(body: (SqlTx) -> T): T {
        check(!blocked) { "authority blocked" }
        return try { db.transaction(body) }
        catch (r: Rejected) { throw r }
        catch (t: Throwable) { blocked = true; throw t }
    }

    private val definitions = listOf(
        "p4_meta" to "CREATE TABLE p4_meta (id INTEGER PRIMARY KEY CHECK(id=1), version INTEGER NOT NULL CHECK(version=1))",
        "authorizations" to "CREATE TABLE authorizations (authorization TEXT PRIMARY KEY, job TEXT NOT NULL UNIQUE, length INTEGER NOT NULL CHECK(length BETWEEN 1 AND 1674316), sha256 TEXT NOT NULL, profile TEXT NOT NULL, device TEXT NOT NULL, mode TEXT NOT NULL CHECK(mode='PHYSICAL'), state TEXT NOT NULL CHECK(state IN ('AUTHORIZED','RESERVED','STARTED','COMPLETED','UNCERTAIN')), nonce TEXT, CHECK((state='AUTHORIZED' AND nonce IS NULL) OR (state<>'AUTHORIZED' AND nonce IS NOT NULL)))",
        "exclusive_execution" to "CREATE UNIQUE INDEX exclusive_execution ON authorizations((1)) WHERE state IN ('RESERVED','STARTED')",
        "immutable_binding" to "CREATE TRIGGER immutable_binding BEFORE UPDATE OF authorization,job,length,sha256,profile,device,mode ON authorizations BEGIN SELECT RAISE(ABORT,'immutable binding'); END",
        "valid_transition" to "CREATE TRIGGER valid_transition BEFORE UPDATE OF state,nonce ON authorizations WHEN NOT ((OLD.state='AUTHORIZED' AND NEW.state='RESERVED' AND OLD.nonce IS NULL AND NEW.nonce IS NOT NULL) OR (OLD.state='RESERVED' AND NEW.state='STARTED' AND NEW.nonce=OLD.nonce) OR (OLD.state='STARTED' AND NEW.state IN ('COMPLETED','UNCERTAIN') AND NEW.nonce=OLD.nonce)) BEGIN SELECT RAISE(ABORT,'invalid transition'); END",
        "no_delete" to "CREATE TRIGGER no_delete BEFORE DELETE ON authorizations BEGIN SELECT RAISE(ABORT,'authorization retained'); END",
        "consents" to "CREATE TABLE consents (consent_id TEXT PRIMARY KEY, authorization TEXT NOT NULL REFERENCES authorizations(authorization), job TEXT NOT NULL, length INTEGER NOT NULL, sha256 TEXT NOT NULL, profile TEXT NOT NULL, device_key TEXT NOT NULL, session_id TEXT NOT NULL, issued_at_mono INTEGER NOT NULL, ttl_ms INTEGER NOT NULL CHECK(ttl_ms>0), state TEXT NOT NULL CHECK(state IN ('PENDING','CONSUMED','VOID')))",
        "one_pending_consent" to "CREATE UNIQUE INDEX one_pending_consent ON consents(authorization) WHERE state='PENDING'",
        "one_consumed_consent" to "CREATE UNIQUE INDEX one_consumed_consent ON consents(authorization) WHERE state='CONSUMED'",
        "consent_immutable" to "CREATE TRIGGER consent_immutable BEFORE UPDATE OF consent_id,authorization,job,length,sha256,profile,device_key,session_id,issued_at_mono,ttl_ms ON consents BEGIN SELECT RAISE(ABORT,'immutable consent'); END",
        "consent_transition" to "CREATE TRIGGER consent_transition BEFORE UPDATE OF state ON consents WHEN NOT (OLD.state='PENDING' AND NEW.state IN ('CONSUMED','VOID')) BEGIN SELECT RAISE(ABORT,'invalid consent transition'); END",
        "consent_no_delete" to "CREATE TRIGGER consent_no_delete BEFORE DELETE ON consents BEGIN SELECT RAISE(ABORT,'consent retained'); END",
        "execution_results" to "CREATE TABLE execution_results (authorization TEXT PRIMARY KEY REFERENCES authorizations(authorization), read_bytes INTEGER, accepted_bytes INTEGER, calls INTEGER, transfer_result TEXT, cleanup_result TEXT, error TEXT, terminal TEXT NOT NULL CHECK(terminal IN ('COMPLETED','UNCERTAIN')))",
    )

    private fun metadataCount(tx: SqlTx): Int {
        val row = tx.one("SELECT type,sql FROM sqlite_master WHERE name=?", listOf("android_metadata")) ?: return 0
        check(row[0] == "table" && row[1] == "CREATE TABLE android_metadata (locale TEXT)") { "PhysicalAuthority: incompatible android_metadata" }
        return 1
    }
    private fun userVersion(tx: SqlTx) = (tx.one("PRAGMA user_version")!![0] as Number).toInt()
    private fun objectCount(tx: SqlTx) = (tx.one("SELECT count(*) FROM sqlite_master WHERE name NOT GLOB 'sqlite_*'")!![0] as Number).toInt()

    /** Strict check of the v1 layout; there is no migration path. */
    private fun schema(tx: SqlTx) {
        check(userVersion(tx) == 1) { "PhysicalAuthority: incompatible version" }
        check(objectCount(tx) == definitions.size + metadataCount(tx)) { "PhysicalAuthority: unexpected schema objects" }
        definitions.forEach { (name, sql) ->
            check(tx.one("SELECT sql FROM sqlite_master WHERE name=?", listOf(name))?.get(0) == sql) { "PhysicalAuthority: incompatible definition: $name" }
        }
        check((tx.one("SELECT version FROM p4_meta WHERE id=1")?.get(0) as? Number)?.toInt() == 1) { "PhysicalAuthority: invalid schema metadata" }
    }

    @Synchronized fun inspectLayout(): String = transaction { tx ->
        if (userVersion(tx) == 0) {
            check(objectCount(tx) == metadataCount(tx)) { "PhysicalAuthority: v0 database has unexpected objects" }
            "EMPTY"
        } else { schema(tx); "READY" }
    }

    /** Only an empty, independently owned database may be initialized. */
    @Synchronized fun initializeEmpty() = transaction { tx ->
        check(userVersion(tx) == 0) { "PhysicalAuthority: version not initializable" }
        check(objectCount(tx) == metadataCount(tx)) { "PhysicalAuthority: existing objects prevent initialization" }
        definitions.forEach { (name, sql) -> tx.exec(sql); if (name == "p4_meta") tx.exec("INSERT INTO p4_meta VALUES(1,1)") }
        tx.exec("PRAGMA user_version = 1")
    }

    private fun valid(b: Binding) = b.mode == Mode.PHYSICAL && listOf(b.authorization, b.job, b.profile).all {
        it.matches(Regex("[A-Za-z0-9_.:-]{1,120}"))
    } && b.device.isNotEmpty() && b.device.length <= 120 && b.device.all { it.code in 0x21..0x7e } &&
        b.length in 1..TransferController.MAX_JOB_BYTES && b.sha256.matches(Regex("[a-f0-9]{64}"))

    private fun snapshotMatches(b: Binding, s: ValidatedSnapshot): Boolean {
        if (s.length != b.length || s.sha256 != b.sha256) return false
        val digest = MessageDigest.getInstance("SHA-256"); var count = 0
        s.open().use { input -> val buf = ByteArray(16384); while (true) {
            val n = input.read(buf); if (n == -1) break
            if (n <= 0 || count > b.length - n) return false
            digest.update(buf, 0, n); count += n
        } }
        return count == b.length && digest.digest().joinToString("") { "%02x".format(it.toInt() and 255) } == b.sha256
    }
    private fun args(b: Binding) = listOf(b.authorization, b.job, b.length, b.sha256, b.profile, b.device, b.mode.name)

    @Synchronized fun issue(b: Binding, s: ValidatedSnapshot): Boolean {
        if (!valid(b) || !snapshotMatches(b, s)) return false
        return transaction { tx -> schema(tx)
            tx.exec("INSERT OR IGNORE INTO authorizations(authorization,job,length,sha256,profile,device,mode,state) VALUES(?,?,?,?,?,?,?,'AUTHORIZED')", args(b)) == 1
        }
    }

    /** The exact binding is still AUTHORIZED and nothing in this database is in flight. */
    private fun authorizedAndIdle(tx: SqlTx, b: Binding): Boolean =
        tx.one("SELECT 1 FROM authorizations WHERE authorization=? AND job=? AND length=? AND sha256=? AND profile=? AND device=? AND mode=? AND state='AUTHORIZED'", args(b)) != null &&
            tx.one("SELECT 1 FROM authorizations WHERE state IN ('RESERVED','STARTED') LIMIT 1") == null

    /** Records an explicit human confirmation. Never requests permission nor opens a device. */
    @Synchronized fun recordConsent(binding: Binding, presented: ConsentSummary, humanConfirmed: Boolean): ConsentResult {
        val rejected = ConsentResult("REJECTED", null)
        if (!humanConfirmed || !valid(binding)) return rejected
        if (presented != ConsentSummary(binding.job, binding.length, binding.sha256, binding.profile, binding.device)) return rejected
        val consentId = UUID.randomUUID().toString()
        return try {
            transaction { tx -> schema(tx)
                if (!authorizedAndIdle(tx, binding)) return@transaction rejected
                if (tx.one("SELECT 1 FROM consents WHERE authorization=? AND state='CONSUMED'", listOf(binding.authorization)) != null) return@transaction rejected
                tx.exec("UPDATE consents SET state='VOID' WHERE authorization=? AND state='PENDING'", listOf(binding.authorization))
                check(tx.exec("INSERT INTO consents(consent_id,authorization,job,length,sha256,profile,device_key,session_id,issued_at_mono,ttl_ms,state) VALUES(?,?,?,?,?,?,?,?,?,?,'PENDING')",
                    listOf(consentId, binding.authorization, presented.job, presented.length, presented.sha256, presented.profile,
                        presented.deviceKey, sessionId, clock.nanoTime(), ttlMs)) == 1)
                ConsentResult("RECORDED", consentId)
            }
        } catch (_: Exception) { ConsentResult("BLOCKED_OR_UNCERTAIN", null) }
    }

    /** PENDING, issued by this instance, not expired and identical to the binding. */
    private fun consentUsable(tx: SqlTx, b: Binding, consentId: String): Boolean {
        val row = tx.one("SELECT issued_at_mono,ttl_ms FROM consents WHERE consent_id=? AND authorization=? AND job=? AND length=? AND sha256=? AND profile=? AND device_key=? AND session_id=? AND state='PENDING'",
            listOf(consentId, b.authorization, b.job, b.length, b.sha256, b.profile, b.device, sessionId)) ?: return false
        val elapsed = clock.nanoTime() - (row[0] as Number).toLong()
        return elapsed >= 0 && elapsed < (row[1] as Number).toLong() * 1_000_000
    }

    @Synchronized fun runPhysical(binding: Binding, consentId: String, custody: Custody, cancel: Cancellation = Cancellation()): IntegratedResult {
        val rejected = IntegratedResult("REJECTED", 0, 0, 0)
        val blockedResult = IntegratedResult("BLOCKED_OR_UNCERTAIN", 0, 0, 0)

        // Preconditions: no writes, no opens.
        if (!valid(binding)) return rejected
        val snapshot = try { custody.load(binding.authorization, binding.length, binding.sha256) }
            catch (_: Exception) { return rejected } ?: return rejected
        val eligible = try {
            transaction { tx -> schema(tx); authorizedAndIdle(tx, binding) && consentUsable(tx, binding, consentId) }
        } catch (_: Exception) { return blockedResult }
        if (!eligible) return rejected
        val selected = try {
            val s = EpsonSelector.select(port.devices())
            if (s.candidate.key != binding.device || !port.hasPermission(s.candidate.key)) return rejected
            s
        } catch (_: Exception) { return rejected }

        // Consume the consent and reserve the authorization atomically, revalidating inside the transaction.
        val nonce = UUID.randomUUID().toString()
        try {
            transaction { tx -> schema(tx)
                if (!consentUsable(tx, binding, consentId)) throw Rejected()
                if (tx.exec("UPDATE consents SET state='CONSUMED' WHERE consent_id=? AND authorization=? AND session_id=? AND state='PENDING'",
                        listOf(consentId, binding.authorization, sessionId)) != 1) throw Rejected()
                if (tx.exec("UPDATE authorizations SET state='RESERVED',nonce=? WHERE authorization=? AND job=? AND length=? AND sha256=? AND profile=? AND device=? AND mode=? AND state='AUTHORIZED' AND NOT EXISTS (SELECT 1 FROM authorizations WHERE state IN ('RESERVED','STARTED'))",
                        listOf(nonce) + args(binding)) != 1) throw Rejected()
            }
        } catch (_: Rejected) { return rejected }
          catch (_: Exception) { return blockedResult }

        try {
            val started = transaction { tx -> schema(tx)
                tx.exec("UPDATE authorizations SET state='STARTED' WHERE authorization=? AND job=? AND nonce=? AND state='RESERVED'", listOf(binding.authorization, binding.job, nonce)) == 1
            }
            if (!started) return IntegratedResult("UNCERTAIN", 0, 0, 0)
            val capability = Capability(binding, nonce)
            check(capability.binding.mode == Mode.PHYSICAL && capability.consume())
            // The private transport revalidates identity and permission in open and write.
            val transport = CountedTransport(port, selected)
            val source = object : PrintJobSource {
                override val metadata = JobMetadata(snapshot.length.toLong(), snapshot.sha256)
                override fun open() = snapshot.open()
            }
            val result = TransferController(File(".")).run(source, transport, writeTimeoutMs, cancel)
            val terminal = if (result.success) "COMPLETED" else "UNCERTAIN"
            val saved = try { transaction { tx -> persistResult(tx, binding, nonce, terminal, result, transport.cleanup) } }
                catch (_: Exception) { false }
            return IntegratedResult(if (saved) terminal else "UNCERTAIN", transport.opens, transport.writes, result.bytes)
        } catch (_: Exception) { return blockedResult }
    }

    private fun persistResult(tx: SqlTx, b: Binding, nonce: String, terminal: String, result: TransferResult, cleanup: String): Boolean {
        schema(tx)
        val changed = tx.exec("UPDATE authorizations SET state=? WHERE authorization=? AND job=? AND nonce=? AND state='STARTED'", listOf(terminal, b.authorization, b.job, nonce))
        if (changed != 1) return false
        val transfer = if (result.success || result.error == ErrorCode.CLEANUP) "SUCCESS" else "FAILED"
        val error = if (result.success) null else "${result.error}:${result.detail}"
        check(tx.exec("INSERT INTO execution_results(authorization,read_bytes,accepted_bytes,calls,transfer_result,cleanup_result,error,terminal) VALUES(?,?,?,?,?,?,?,?)",
            listOf(b.authorization, result.bytesRead, result.bytes, result.calls, transfer, cleanup, error, terminal)) == 1)
        return true
    }

    /**
     * E2-P1's PhysicalUsbTransport sequence, reachable only from runPhysical. No automatic permission request
     * or retry; TransferController owns sequencing. Also counts connections and writes and records cleanup.
     */
    private class CountedTransport(private val port: UsbPermissionPort, private val selected: SelectedUsb) : UsbTransport {
        var opens = 0; private set
        var writes = 0; private set
        var cleanup = "NOT_ATTEMPTED"; private set
        private var connection: UsbConnectionPort? = null
        private var claimed = false
        override val physical = true
        override fun connected(): Boolean = port.devices().any { it == selected.candidate }
        override fun open() {
            if (connection != null) throw TransportException(ErrorCode.OPEN, "already open")
            // Revalidate uniqueness as well as identity immediately before opening.
            if (!connected()) throw TransportException(ErrorCode.DISCONNECTED, "device absent or descriptor changed")
            if (EpsonSelector.select(port.devices()) != selected) throw TransportException(ErrorCode.DEVICE, "selection changed")
            if (!port.hasPermission(selected.candidate.key)) throw TransportException(ErrorCode.PERMISSION, "USB permission missing")
            if (!connected()) throw TransportException(ErrorCode.DISCONNECTED, "device disconnected before open")
            val c = try { port.open(selected.candidate.key) } catch (e: SecurityException) {
                throw TransportException(ErrorCode.PERMISSION, "USB permission lost during open")
            } ?: throw TransportException(ErrorCode.OPEN, "open failed")
            opens++
            connection = c
            val ok = try { c.claim(selected.interfaceIndex, false) } catch (e: SecurityException) {
                throw TransportException(ErrorCode.PERMISSION, "USB permission lost during claim")
            }
            if (!ok) throw TransportException(ErrorCode.CLAIM, "claim failed")
            claimed = true
        }
        override fun write(buffer: ByteArray, offset: Int, length: Int, timeoutMs: Int): Int {
            writes++
            require(offset >= 0 && length in 1..TransferController.MAX_WRITE_BYTES && offset <= buffer.size - length && timeoutMs > 0)
            if (!connected()) throw TransportException(ErrorCode.DISCONNECTED, "device disconnected")
            if (!port.hasPermission(selected.candidate.key)) throw TransportException(ErrorCode.PERMISSION, "USB permission lost")
            val c = connection ?: throw TransportException(ErrorCode.OPEN, "not open")
            if (!claimed) throw TransportException(ErrorCode.CLAIM, "not claimed")
            return try { c.bulkOut(selected.interfaceIndex, selected.endpointIndex, buffer, offset, length, timeoutMs) }
            catch (e: SecurityException) { throw TransportException(ErrorCode.PERMISSION, "USB permission lost during write") }
        }
        override fun close() {
            try { releaseAndClose(); cleanup = "OK" } catch (e: Exception) { cleanup = "FAILED"; throw e }
        }
        private fun releaseAndClose() {
            val c = connection ?: return
            var error: Exception? = null
            try { if (claimed && !c.release(selected.interfaceIndex)) error = IllegalStateException("release failed") }
            catch (e: Exception) { error = e }
            finally {
                try { c.close() } catch (e: Exception) { if (error == null) error = e else error.addSuppressed(e) }
                connection = null; claimed = false
            }
            error?.let { throw it }
        }
    }

    /** Observation only; never resumes RESERVED or STARTED work. */
    @Synchronized fun inspect(id: String): String = transaction { tx -> schema(tx)
        when (val state = tx.one("SELECT state FROM authorizations WHERE authorization=?", listOf(id))?.get(0) as? String) {
            null -> "MISSING"; "RESERVED", "STARTED" -> "ACTIVE_OR_INTERRUPTED_UNCERTAIN"; else -> state
        }
    }
    @Synchronized fun result(id: String): DurableResult? = transaction { tx -> schema(tx)
        val state = tx.one("SELECT state FROM authorizations WHERE authorization=?", listOf(id))?.get(0) as? String ?: return@transaction null
        val row = tx.one("SELECT terminal,read_bytes,accepted_bytes,calls,transfer_result,cleanup_result,error FROM execution_results WHERE authorization=?", listOf(id))
        if (row == null) DurableResult(state, null, null, null, null, null, null)
        else DurableResult(row[0] as String, (row[1] as? Number)?.toLong(), (row[2] as? Number)?.toLong(), (row[3] as? Number)?.toInt(),
            row[4] as String?, row[5] as String?, row[6] as String?)
    }
}
