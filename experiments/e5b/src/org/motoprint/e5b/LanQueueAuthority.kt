// SPDX-License-Identifier: GPL-3.0-or-later
package org.motoprint.e5b

import org.motoprint.e2c1.*
import org.motoprint.e2p4.EpsonSelector
import org.motoprint.e2p4.SelectedUsb
import org.motoprint.e2p4.UsbConnectionPort
import org.motoprint.e2p4.UsbPermissionPort
import org.motoprint.persistence.SqlDriver
import org.motoprint.persistence.SqlTx
import java.io.File
import java.io.FilterInputStream
import java.io.InputStream
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.UUID
import java.util.concurrent.atomic.AtomicBoolean

/** Compares the digest against every stored one, without stopping at the first match. */
internal fun matchingDigest(presented: ByteArray, stored: List<ByteArray>,
                            equals: (ByteArray, ByteArray) -> Boolean = { a, b -> MessageDigest.isEqual(a, b) }): Int {
    var match = -1
    for ((index, digest) in stored.withIndex()) if (equals(presented, digest)) match = index
    return match
}

/**
 * Durable FIFO print queue for paired clients, over its own database and a [FileCustody]. An authenticated
 * upload is the consent: there is no approval per job. A job whose outcome is uncertain stops the queue until a
 * person acknowledges it; nothing is ever sent twice.
 *
 * One instance per process and database. Uploads, pairing and revocation stay available while a job is sent.
 * The only transfer path over the port is the private transport below; the port is never handed out.
 */
class LanQueueAuthority(
    private val db: SqlDriver,
    private val custody: FileCustody,
    private val port: UsbPermissionPort,
    private val writeTimeoutMs: Int = 60_000,
    private val maxAuthFailures: Int = 5,
) {
    companion object {
        const val PROFILE = "L120-LETTER-STANDARD-PHOTO"
        const val MAX_QUEUE = 5
        const val MAX_JOB_BYTES = FileCustody.MAX_BYTES
    }
    /** The token is shown once; only its SHA-256 is kept. */
    data class Pairing(val clientId: String, val token: String)
    data class Session(val sessionId: String, val deviceKey: String)
    enum class Upload { ACCEPTED, UNAUTHENTICATED, ORIGIN_BLOCKED, NO_SESSION, QUEUE_STOPPED, QUEUE_FULL, TOO_LARGE, BAD_UPLOAD, UNAVAILABLE }
    data class Enqueued(val status: Upload, val jobId: String? = null)
    enum class RunStatus { IDLE, BUSY, NO_SESSION, STOPPED, WAITING, REJECTED, COMPLETED, UNCERTAIN, UNAVAILABLE }
    data class Run(val status: RunStatus, val jobId: String? = null, val opens: Int = 0, val writes: Int = 0, val accepted: Long = 0)
    data class JobResult(val state: String, val acknowledged: Boolean, val readBytes: Long?, val acceptedBytes: Long?,
                         val calls: Int?, val transfer: String?, val cleanup: String?, val error: String?)

    private val lock = Any()
    private val running = AtomicBoolean(false)
    @Volatile private var blocked = false
    private var session: Session? = null // only a session opened by this instance accepts anything
    private var uploading = 0
    private val failures = HashMap<String, Int>()
    private val random = SecureRandom()

    private val definitions = listOf(
        "q_meta" to "CREATE TABLE q_meta (id INTEGER PRIMARY KEY CHECK(id=1), version INTEGER NOT NULL CHECK(version=1))",
        "clients" to "CREATE TABLE clients (client_id TEXT PRIMARY KEY, token_sha256 TEXT NOT NULL UNIQUE CHECK(length(token_sha256)=64), label TEXT NOT NULL, state TEXT NOT NULL CHECK(state IN ('ACTIVE','REVOKED')))",
        "client_immutable" to "CREATE TRIGGER client_immutable BEFORE UPDATE OF client_id,token_sha256,label ON clients BEGIN SELECT RAISE(ABORT,'immutable client'); END",
        "client_transition" to "CREATE TRIGGER client_transition BEFORE UPDATE OF state ON clients WHEN NOT (OLD.state='ACTIVE' AND NEW.state='REVOKED') BEGIN SELECT RAISE(ABORT,'invalid client transition'); END",
        "client_no_delete" to "CREATE TRIGGER client_no_delete BEFORE DELETE ON clients BEGIN SELECT RAISE(ABORT,'client retained'); END",
        "sessions" to "CREATE TABLE sessions (session_id TEXT PRIMARY KEY, device_key TEXT NOT NULL, state TEXT NOT NULL CHECK(state IN ('OPEN','CLOSED')))",
        "one_open_session" to "CREATE UNIQUE INDEX one_open_session ON sessions((1)) WHERE state='OPEN'",
        "session_immutable" to "CREATE TRIGGER session_immutable BEFORE UPDATE OF session_id,device_key ON sessions BEGIN SELECT RAISE(ABORT,'immutable session'); END",
        "session_transition" to "CREATE TRIGGER session_transition BEFORE UPDATE OF state ON sessions WHEN NOT (OLD.state='OPEN' AND NEW.state='CLOSED') BEGIN SELECT RAISE(ABORT,'invalid session transition'); END",
        "session_no_delete" to "CREATE TRIGGER session_no_delete BEFORE DELETE ON sessions BEGIN SELECT RAISE(ABORT,'session retained'); END",
        "jobs" to "CREATE TABLE jobs (job_id TEXT PRIMARY KEY, client_id TEXT NOT NULL REFERENCES clients(client_id), session_id TEXT NOT NULL REFERENCES sessions(session_id), seq INTEGER NOT NULL UNIQUE, length INTEGER NOT NULL CHECK(length BETWEEN 1 AND 33554432), sha256 TEXT NOT NULL, profile TEXT NOT NULL CHECK(profile='L120-LETTER-STANDARD-PHOTO'), device_key TEXT NOT NULL, state TEXT NOT NULL CHECK(state IN ('QUEUED','RESERVED','STARTED','COMPLETED','UNCERTAIN','VOID','REJECTED')), nonce TEXT, acknowledged INTEGER NOT NULL CHECK(acknowledged IN (0,1)), CHECK((state IN ('QUEUED','VOID','REJECTED') AND nonce IS NULL) OR (state IN ('RESERVED','STARTED','COMPLETED','UNCERTAIN') AND nonce IS NOT NULL)), CHECK(acknowledged=0 OR state='UNCERTAIN'))",
        "exclusive_execution" to "CREATE UNIQUE INDEX exclusive_execution ON jobs((1)) WHERE state IN ('RESERVED','STARTED')",
        "job_insert" to "CREATE TRIGGER job_insert BEFORE INSERT ON jobs WHEN NEW.state<>'QUEUED' OR NOT EXISTS (SELECT 1 FROM sessions WHERE session_id=NEW.session_id AND device_key=NEW.device_key AND state='OPEN') OR NOT EXISTS (SELECT 1 FROM clients WHERE client_id=NEW.client_id AND state='ACTIVE') BEGIN SELECT RAISE(ABORT,'invalid job'); END",
        "job_immutable" to "CREATE TRIGGER job_immutable BEFORE UPDATE OF job_id,client_id,session_id,seq,length,sha256,profile,device_key ON jobs BEGIN SELECT RAISE(ABORT,'immutable job'); END",
        "job_transition" to "CREATE TRIGGER job_transition BEFORE UPDATE OF state,nonce,acknowledged ON jobs WHEN NOT ((OLD.state='QUEUED' AND NEW.state='RESERVED' AND NEW.nonce IS NOT NULL) OR (OLD.state='QUEUED' AND NEW.state IN ('VOID','REJECTED')) OR (OLD.state='RESERVED' AND NEW.state IN ('STARTED','UNCERTAIN') AND NEW.nonce=OLD.nonce) OR (OLD.state='STARTED' AND NEW.state IN ('COMPLETED','UNCERTAIN') AND NEW.nonce=OLD.nonce) OR (OLD.state='UNCERTAIN' AND NEW.state='UNCERTAIN' AND NEW.nonce=OLD.nonce AND OLD.acknowledged=0 AND NEW.acknowledged=1)) BEGIN SELECT RAISE(ABORT,'invalid transition'); END",
        "job_no_delete" to "CREATE TRIGGER job_no_delete BEFORE DELETE ON jobs BEGIN SELECT RAISE(ABORT,'job retained'); END",
        "execution_results" to "CREATE TABLE execution_results (job_id TEXT PRIMARY KEY REFERENCES jobs(job_id), read_bytes INTEGER, accepted_bytes INTEGER, calls INTEGER, transfer_result TEXT, cleanup_result TEXT, error TEXT, terminal TEXT NOT NULL CHECK(terminal IN ('COMPLETED','UNCERTAIN')))",
        "result_immutable" to "CREATE TRIGGER result_immutable BEFORE UPDATE ON execution_results BEGIN SELECT RAISE(ABORT,'immutable result'); END",
        "result_no_delete" to "CREATE TRIGGER result_no_delete BEFORE DELETE ON execution_results BEGIN SELECT RAISE(ABORT,'result retained'); END",
    )

    init {
        require(writeTimeoutMs in 1000..120_000) { "invalid write timeout" }
        require(maxAuthFailures > 0)
        transaction { tx -> prepare(tx) }
        reconcile() // nothing can be uploading yet: there is no session
    }

    private fun <T> transaction(body: (SqlTx) -> T): T = synchronized(lock) {
        check(!blocked) { "LanQueueAuthority blocked" }
        try { db.transaction(body) } catch (t: Throwable) { blocked = true; throw t }
    }

    /** Initialises an empty database or checks the v1 layout strictly; there is no migration path. */
    private fun prepare(tx: SqlTx) {
        val metadata = if (tx.one("SELECT 1 FROM sqlite_master WHERE type='table' AND name='android_metadata'") != null) 1 else 0
        val version = (tx.one("PRAGMA user_version")!![0] as Number).toInt()
        val objects = (tx.one("SELECT count(*) FROM sqlite_master WHERE name NOT GLOB 'sqlite_*'")!![0] as Number).toInt()
        if (version == 0) {
            check(objects == metadata) { "LanQueueAuthority: v0 database has unexpected objects" }
            definitions.forEach { (name, sql) -> tx.exec(sql); if (name == "q_meta") tx.exec("INSERT INTO q_meta VALUES(1,1)") }
            tx.exec("PRAGMA user_version = 1")
        } else {
            check(version == 1 && objects == definitions.size + metadata) { "LanQueueAuthority: incompatible database" }
            definitions.forEach { (name, sql) ->
                check(tx.one("SELECT sql FROM sqlite_master WHERE name=?", listOf(name))?.get(0) == sql) { "LanQueueAuthority: incompatible definition: $name" }
            }
        }
    }

    private fun jobState(tx: SqlTx, job: String): Pair<String, Boolean>? =
        tx.one("SELECT state,acknowledged FROM jobs WHERE job_id=?", listOf(job))?.let { it[0] as String to ((it[1] as Number).toInt() == 1) }

    /** Startup: removes what custody and the queue do not agree on. */
    private fun reconcile() {
        val result = custody.reconcile()
        result.jobsWithoutFile.forEach { job -> transaction { tx -> tx.exec("UPDATE jobs SET state='VOID' WHERE job_id=? AND state='QUEUED'", listOf(job)) } }
        var job = custody.next("")
        while (job != null) {
            val state = transaction { tx -> jobState(tx, job!!) }
            val finished = state == null || state.first in setOf("COMPLETED", "VOID", "REJECTED") || state.second
            if (finished) custody.delete(job)
            job = custody.next(job)
        }
    }

    /** Best effort: whatever remains is removed at the next start. */
    private fun discard(job: String) { try { custody.delete(job) } catch (_: Exception) {} }

    private fun stopped(tx: SqlTx) = tx.one("SELECT 1 FROM jobs WHERE state='UNCERTAIN' AND acknowledged=0 LIMIT 1") != null
    private fun pending(tx: SqlTx) = (tx.one("SELECT count(*) FROM jobs WHERE state IN ('QUEUED','RESERVED','STARTED')")!![0] as Number).toInt()
    private fun open(tx: SqlTx, s: Session) = tx.one("SELECT 1 FROM sessions WHERE session_id=? AND state='OPEN'", listOf(s.sessionId)) != null
    private fun active(tx: SqlTx, client: String) = tx.one("SELECT 1 FROM clients WHERE client_id=? AND state='ACTIVE'", listOf(client)) != null

    /** Moves every QUEUED job selected by [where] to VOID and returns their ids. */
    private fun void(tx: SqlTx, where: String, args: List<Any?>): List<String> {
        val ids = mutableListOf<String>()
        while (true) {
            val id = tx.one("SELECT job_id FROM jobs WHERE state='QUEUED' AND $where ORDER BY seq LIMIT 1", args)?.get(0) as String? ?: return ids
            check(tx.exec("UPDATE jobs SET state='VOID' WHERE job_id=? AND state='QUEUED'", listOf(id)) == 1)
            ids.add(id)
        }
    }

    /* ---- actions on the phone ---- */

    fun pair(label: String): Pairing {
        require(label.isNotBlank() && label.length <= 80)
        val token = hex(ByteArray(32).also { random.nextBytes(it) })
        val id = UUID.randomUUID().toString()
        transaction { tx -> check(tx.exec("INSERT INTO clients(client_id,token_sha256,label,state) VALUES(?,?,?,'ACTIVE')", listOf(id, sha256(token), label)) == 1) }
        return Pairing(id, token)
    }

    /** Immediate: the client can no longer upload and its queued jobs are void. A job being sent is not interrupted. */
    fun revoke(clientId: String): Boolean {
        val (revoked, ids) = transaction { tx ->
            if (tx.exec("UPDATE clients SET state='REVOKED' WHERE client_id=? AND state='ACTIVE'", listOf(clientId)) != 1) false to emptyList()
            else true to void(tx, "client_id=?", listOf(clientId))
        }
        ids.forEach { discard(it) }
        return revoked
    }

    /**
     * Chooses the single L120 present, closes the previous session, voids what it left queued and marks as
     * uncertain what it left reserved or started. Null when there is no single device or a job is being sent.
     */
    fun openSession(): Session? {
        if (!running.compareAndSet(false, true)) return null
        try {
            val key = try { EpsonSelector.select(port.devices()).candidate.key } catch (e: Exception) { return null }
            val next = Session(UUID.randomUUID().toString(), key)
            val voided = synchronized(lock) {
                val ids = transaction { tx ->
                    tx.exec("UPDATE sessions SET state='CLOSED' WHERE state='OPEN'")
                    val ids = void(tx, "1=1", emptyList())
                    tx.exec("UPDATE jobs SET state='UNCERTAIN' WHERE state IN ('RESERVED','STARTED')")
                    check(tx.exec("INSERT INTO sessions(session_id,device_key,state) VALUES(?,?,'OPEN')", listOf(next.sessionId, next.deviceKey)) == 1)
                    ids
                }
                session = next
                failures.clear()
                ids
            }
            voided.forEach { discard(it) }
            return next
        } finally { running.set(false) }
    }

    /** A person reviewed an uncertain job: it only lets the queue continue. Nothing is resent; its PRN is deleted. */
    fun acknowledge(jobId: String): Boolean {
        val done = transaction { tx -> tx.exec("UPDATE jobs SET acknowledged=1 WHERE job_id=? AND state='UNCERTAIN' AND acknowledged=0", listOf(jobId)) == 1 }
        if (done) discard(jobId)
        return done
    }

    /**
     * Ends the session: its queued jobs are void and their PRN deleted, and nothing else is reserved. A job already
     * reserved or started finishes normally. Returns how many jobs were voided.
     */
    fun closeSession(): Int {
        val ids = synchronized(lock) {
            val s = session
            if (blocked || s == null) { session = null; return 0 }
            val ids = transaction { tx ->
                tx.exec("UPDATE sessions SET state='CLOSED' WHERE session_id=? AND state='OPEN'", listOf(s.sessionId))
                void(tx, "session_id=?", listOf(s.sessionId))
            }
            session = null
            ids
        }
        ids.forEach { discard(it) }
        return ids.size
    }

    fun queueStopped(): Boolean = transaction { tx -> stopped(tx) }

    data class JobSummary(val jobId: String, val clientId: String, val state: String, val acknowledged: Boolean, val error: String?)
    data class ClientSummary(val clientId: String, val label: String, val active: Boolean)

    /** For the phone's screen: the latest [limit] jobs, newest first. */
    fun recentJobs(limit: Int = 20): List<JobSummary> = transaction { tx ->
        val jobs = mutableListOf<JobSummary>()
        var before = Long.MAX_VALUE
        while (jobs.size < limit) {
            val row = tx.one("SELECT j.seq,j.job_id,j.client_id,j.state,j.acknowledged,r.error FROM jobs j LEFT JOIN execution_results r ON r.job_id=j.job_id WHERE j.seq<? ORDER BY j.seq DESC LIMIT 1", listOf(before)) ?: break
            before = (row[0] as Number).toLong()
            jobs.add(JobSummary(row[1] as String, row[2] as String, row[3] as String, (row[4] as Number).toInt() == 1, row[5] as String?))
        }
        jobs
    }

    /** For the phone's screen: every paired client, in pairing order. */
    fun clients(): List<ClientSummary> = transaction { tx ->
        val clients = mutableListOf<ClientSummary>()
        var after = 0L
        while (true) {
            val row = tx.one("SELECT rowid,client_id,label,state FROM clients WHERE rowid>? ORDER BY rowid LIMIT 1", listOf(after)) ?: break
            after = (row[0] as Number).toLong()
            clients.add(ClientSummary(row[1] as String, row[2] as String, row[3] == "ACTIVE"))
        }
        clients
    }

    fun result(jobId: String): JobResult? = transaction { tx ->
        val (state, acknowledged) = jobState(tx, jobId) ?: return@transaction null
        val row = tx.one("SELECT read_bytes,accepted_bytes,calls,transfer_result,cleanup_result,error FROM execution_results WHERE job_id=?", listOf(jobId))
        JobResult(state, acknowledged, (row?.get(0) as? Number)?.toLong(), (row?.get(1) as? Number)?.toLong(), (row?.get(2) as? Number)?.toInt(),
            row?.get(3) as String?, row?.get(4) as String?, row?.get(5) as String?)
    }

    /* ---- uploads ---- */

    private fun sha256(text: String) = hex(MessageDigest.getInstance("SHA-256").digest(text.toByteArray(Charsets.UTF_8)))

    private fun authenticate(tx: SqlTx, token: String): String? = owner(tx, token)?.takeIf { it.second }?.first

    /** The client that owns the token and whether it is still ACTIVE. Every stored digest is compared. */
    private fun owner(tx: SqlTx, token: String): Pair<String, Boolean>? {
        val ids = mutableListOf<String>(); val digests = mutableListOf<ByteArray>(); val states = mutableListOf<String>()
        var after = ""
        while (true) {
            val row = tx.one("SELECT client_id,token_sha256,state FROM clients WHERE client_id>? ORDER BY client_id LIMIT 1", listOf(after)) ?: break
            after = row[0] as String
            ids.add(after); digests.add((row[1] as String).toByteArray(Charsets.US_ASCII)); states.add(row[2] as String)
        }
        val match = matchingDigest(sha256(token).toByteArray(Charsets.US_ASCII), digests)
        return if (match >= 0) ids[match] to (states[match] == "ACTIVE") else null
    }

    /**
     * [origin] identifies where the request comes from, for the failure count. [length] is what the sender
     * declares; an upload of any other size is refused. [prn] is only read once everything else has passed, and
     * belongs to the caller.
     */
    fun enqueue(origin: String, token: String?, length: Long, prn: InputStream): Enqueued {
        var client = ""
        lateinit var current: Session
        synchronized(lock) {
            if (blocked) return Enqueued(Upload.UNAVAILABLE)
            if ((failures[origin] ?: 0) >= maxAuthFailures) return Enqueued(Upload.ORIGIN_BLOCKED)
            val refusal = try {
                transaction { tx ->
                    val id = if (token.isNullOrEmpty() || token.length > 256) null else authenticate(tx, token)
                    val s = session
                    when {
                        id == null -> Upload.UNAUTHENTICATED
                        s == null || !open(tx, s) -> Upload.NO_SESSION
                        stopped(tx) -> Upload.QUEUE_STOPPED
                        pending(tx) + uploading >= MAX_QUEUE -> Upload.QUEUE_FULL
                        length > MAX_JOB_BYTES -> Upload.TOO_LARGE
                        length < 1 -> Upload.BAD_UPLOAD
                        else -> { client = id; current = s; null }
                    }
                }
            } catch (e: Exception) { return Enqueued(Upload.UNAVAILABLE) }
            if (refusal == Upload.UNAUTHENTICATED) failures[origin] = (failures[origin] ?: 0) + 1
            if (refusal != null) return Enqueued(refusal)
            uploading++
        }
        // The slow part runs outside the lock; everything is checked again before the job exists.
        val job = UUID.randomUUID().toString()
        var recorded = false
        try {
            // A failure of the sender's stream is a bad upload; any other one is ours.
            var inputFailed = false
            val input = object : FilterInputStream(prn) {
                override fun read(b: ByteArray, off: Int, len: Int): Int =
                    try { super.read(b, off, len) } catch (e: Exception) { inputFailed = true; throw e }
            }
            val stored = try { custody.store(job, input, MAX_JOB_BYTES, length) }
                catch (e: Exception) { return Enqueued(if (inputFailed) Upload.BAD_UPLOAD else Upload.UNAVAILABLE) }
            val identity = stored.identity
                ?: return Enqueued(if (stored.rejection == FileCustody.Rejection.TOO_LARGE) Upload.TOO_LARGE else Upload.BAD_UPLOAD)
            val refusal = synchronized(lock) {
                try {
                    transaction { tx ->
                        when {
                            !active(tx, client) -> Upload.UNAUTHENTICATED
                            session != current || !open(tx, current) -> Upload.NO_SESSION
                            stopped(tx) -> Upload.QUEUE_STOPPED
                            pending(tx) >= MAX_QUEUE -> Upload.QUEUE_FULL
                            else -> {
                                val seq = (tx.one("SELECT coalesce(max(seq),0) FROM jobs")!![0] as Number).toLong() + 1
                                check(tx.exec("INSERT INTO jobs(job_id,client_id,session_id,seq,length,sha256,profile,device_key,state,nonce,acknowledged) VALUES(?,?,?,?,?,?,?,?,'QUEUED',NULL,0)",
                                    listOf(job, client, current.sessionId, seq, identity.length, identity.sha256, PROFILE, current.deviceKey)) == 1)
                                null
                            }
                        }
                    }
                } catch (e: Exception) { Upload.UNAVAILABLE }
            }
            if (refusal != null) return Enqueued(refusal)
            recorded = true
            return Enqueued(Upload.ACCEPTED, job)
        } finally {
            // An unconfirmed insert keeps its file: the next start decides from the queue.
            if (!recorded && !blocked) discard(job)
            synchronized(lock) { uploading-- }
        }
    }

    /**
     * [clientId] is set whenever the token belongs to an active client, also when the upload would be refused.
     * [revoked] tells a revoked client's token from an unknown one; [stoppedJob] is the job a person has to review.
     */
    data class Precheck(val status: Upload, val clientId: String? = null, val sessionId: String? = null, val freeSlots: Int = 0,
                        val revoked: Boolean = false, val stoppedJob: String? = null)

    /**
     * Whether an upload with this token would be admitted now, in the order of [enqueue]. It only reads: nothing is
     * created or reserved and no failure is counted (see [authenticationFailed]). The answer may be stale by the time
     * the upload arrives; [enqueue] checks everything again.
     */
    fun precheck(origin: String, token: String?): Precheck = synchronized(lock) {
        if (blocked) return Precheck(Upload.UNAVAILABLE)
        if ((failures[origin] ?: 0) >= maxAuthFailures) return Precheck(Upload.ORIGIN_BLOCKED)
        try {
            transaction { tx ->
                val known = if (token.isNullOrEmpty() || token.length > 256) null else owner(tx, token)
                val id = known?.takeIf { it.second }?.first
                val s = session
                val review = tx.one("SELECT job_id FROM jobs WHERE state='UNCERTAIN' AND acknowledged=0 ORDER BY seq LIMIT 1")?.get(0) as String?
                when {
                    id == null -> Precheck(Upload.UNAUTHENTICATED, revoked = known != null)
                    s == null || !open(tx, s) -> Precheck(Upload.NO_SESSION, id)
                    review != null -> Precheck(Upload.QUEUE_STOPPED, id, s.sessionId, stoppedJob = review)
                    else -> {
                        val free = MAX_QUEUE - pending(tx) - uploading
                        Precheck(if (free > 0) Upload.ACCEPTED else Upload.QUEUE_FULL, id, s.sessionId, maxOf(0, free))
                    }
                }
            }
        } catch (e: Exception) { Precheck(Upload.UNAVAILABLE) }
    }

    /** Counts a failed authentication seen through [precheck], towards the same per-origin block as [enqueue]. */
    fun authenticationFailed(origin: String) = synchronized(lock) { failures[origin] = (failures[origin] ?: 0) + 1 }

    /* ---- worker ---- */

    private data class Job(val id: String, val client: String, val length: Int, val sha256: String, val device: String, val session: String)

    private fun reject(job: Job): Run {
        val done = transaction { tx -> tx.exec("UPDATE jobs SET state='REJECTED' WHERE job_id=? AND state='QUEUED'", listOf(job.id)) == 1 }
        if (!done) return Run(RunStatus.IDLE)
        discard(job.id)
        return Run(RunStatus.REJECTED, job.id)
    }

    /**
     * Sends at most the oldest queued job of the current session. Meant to be called in a loop by one worker;
     * concurrent calls get BUSY. WAITING leaves the job queued (device absent or without permission).
     */
    fun runNext(cancel: Cancellation = Cancellation()): Run {
        if (!running.compareAndSet(false, true)) return Run(RunStatus.BUSY)
        try {
            if (blocked) return Run(RunStatus.UNAVAILABLE)
            var refusal: RunStatus? = null
            val job = synchronized(lock) {
                val s = session
                transaction { tx ->
                    if (s == null || !open(tx, s)) { refusal = RunStatus.NO_SESSION; null }
                    else if (stopped(tx)) { refusal = RunStatus.STOPPED; null }
                    else tx.one("SELECT job_id,client_id,length,sha256,device_key,session_id FROM jobs WHERE state='QUEUED' AND session_id=? ORDER BY seq LIMIT 1", listOf(s.sessionId))
                        ?.let { Job(it[0] as String, it[1] as String, (it[2] as Number).toInt(), it[3] as String, it[4] as String, it[5] as String) }
                }
            } ?: return Run(refusal ?: RunStatus.IDLE)

            // Before reserving: the file is what was accepted, and the session's device is there.
            val intact = custody.identity(job.id) == FileCustody.Identity(job.id, job.length, job.sha256) && custody.verify(job.id)
            if (!intact) return reject(job)
            val selected = try { EpsonSelector.select(port.devices()) } catch (e: Exception) { return Run(RunStatus.WAITING, job.id) }
            if (selected.candidate.key != job.device) return reject(job)
            val permitted = try { port.hasPermission(job.device) } catch (e: Exception) { false }
            if (!permitted) return Run(RunStatus.WAITING, job.id)

            val nonce = UUID.randomUUID().toString()
            val reserved = synchronized(lock) {
                transaction { tx ->
                    val s = session
                    s != null && s.sessionId == job.session && open(tx, s) && !stopped(tx) && active(tx, job.client) &&
                        tx.exec("UPDATE jobs SET state='RESERVED',nonce=? WHERE job_id=? AND state='QUEUED' AND NOT EXISTS (SELECT 1 FROM jobs WHERE state IN ('RESERVED','STARTED'))", listOf(nonce, job.id)) == 1
                }
            }
            if (!reserved) return Run(RunStatus.IDLE)
            val started = transaction { tx -> tx.exec("UPDATE jobs SET state='STARTED' WHERE job_id=? AND nonce=? AND state='RESERVED'", listOf(job.id, nonce)) == 1 }
            if (!started) return Run(RunStatus.UNAVAILABLE, job.id)
            return send(job, nonce, selected, cancel)
        } catch (e: Exception) {
            blocked = true
            return Run(RunStatus.UNAVAILABLE)
        } catch (e: Error) {
            blocked = true // the job stays reserved or started: uncertain at the next session
            throw e
        } finally { running.set(false) }
    }

    private fun send(job: Job, nonce: String, selected: SelectedUsb, cancel: Cancellation): Run {
        val transport = QueueTransport(port, selected)
        val source = object : PrintJobSource {
            override val metadata = JobMetadata(job.length.toLong(), job.sha256)
            override fun open() = custody.openForTransfer(job.id)
        }
        // The controller copies the file to memory and checks its hash before opening the device.
        val result = TransferController(File("."), MAX_JOB_BYTES).run(source, transport, writeTimeoutMs, cancel)
        val terminal = if (result.success) "COMPLETED" else "UNCERTAIN"
        val saved = try {
            transaction { tx ->
                check(tx.exec("UPDATE jobs SET state=? WHERE job_id=? AND nonce=? AND state='STARTED'", listOf(terminal, job.id, nonce)) == 1)
                val transfer = if (result.success || result.error == ErrorCode.CLEANUP) "SUCCESS" else "FAILED"
                check(tx.exec("INSERT INTO execution_results(job_id,read_bytes,accepted_bytes,calls,transfer_result,cleanup_result,error,terminal) VALUES(?,?,?,?,?,?,?,?)",
                    listOf(job.id, result.bytesRead, result.bytes, result.calls, transfer, transport.cleanup,
                        if (result.success) null else "${result.error}:${result.detail}", terminal)) == 1)
            }
            true
        } catch (e: Exception) { false }
        if (saved && result.success) discard(job.id)
        return Run(if (saved && result.success) RunStatus.COMPLETED else RunStatus.UNCERTAIN, job.id, transport.opens, transport.writes, result.bytes)
    }

    /** Minimal copy of PhysicalAuthority's CountedTransport: identity and permission are checked again in open and write. */
    private class QueueTransport(private val port: UsbPermissionPort, private val selected: SelectedUsb) : UsbTransport {
        var opens = 0; private set
        var writes = 0; private set
        var cleanup = "NOT_ATTEMPTED"; private set
        private var connection: UsbConnectionPort? = null
        private var claimed = false
        override val physical = true
        override fun connected(): Boolean = port.devices().any { it == selected.candidate }
        override fun open() {
            if (connection != null) throw TransportException(ErrorCode.OPEN, "already open")
            if (!connected()) throw TransportException(ErrorCode.DISCONNECTED, "device absent or descriptor changed")
            if (EpsonSelector.select(port.devices()) != selected) throw TransportException(ErrorCode.DEVICE, "selection changed")
            if (!port.hasPermission(selected.candidate.key)) throw TransportException(ErrorCode.PERMISSION, "USB permission missing")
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
}
