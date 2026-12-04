// SPDX-License-Identifier: GPL-3.0-or-later
package org.motoprint.e2p32

import org.motoprint.persistence.SqlDriver
import java.io.ByteArrayInputStream
import java.io.InputStream
import java.security.MessageDigest

/** Snapshot storage only; never provides authorization or access to a transport. */
class Custody(private val db: SqlDriver) {
    data class SnapshotIdentity(val authorization:String,val length:Int,val sha256:String)
    class Snapshot private constructor(private val bytes: ByteArray, val length: Int, val sha256: String) {
        fun open(): InputStream = ByteArrayInputStream(bytes)
        internal companion object { fun validated(bytes: ByteArray, hash: String) = Snapshot(bytes.copyOf(), bytes.size, hash) }
    }
    private var blocked = false
    private val ddl = "CREATE TABLE snapshots (authorization TEXT PRIMARY KEY, length INTEGER NOT NULL CHECK(length BETWEEN 1 AND 1674316), sha256 TEXT NOT NULL, content BLOB NOT NULL, CHECK(length(content)=length))"
    private fun hash(b: ByteArray) = MessageDigest.getInstance("SHA-256").digest(b).joinToString("") { "%02x".format(it.toInt() and 255) }
    private fun <T> transaction(f: (org.motoprint.persistence.SqlTx) -> T): T {
        check(!blocked) { "Custody: bloqueada por fallo o commit ambiguo" }; return try { db.transaction(f) } catch (t: Throwable) { blocked = true; throw t }
    }
    private fun metadataCount(tx: org.motoprint.persistence.SqlTx): Int {
        val row=tx.one("SELECT type,sql FROM sqlite_master WHERE name=?",listOf("android_metadata")) ?: return 0
        check(row[0]=="table" && row[1]=="CREATE TABLE android_metadata (locale TEXT)") { "Custody: android_metadata incompatible" }
        return 1
    }
    @Synchronized fun inspectLayout(): String = transaction { tx ->
        val version=(tx.one("PRAGMA user_version")!![0] as Number).toInt(); val metadata=metadataCount(tx)
        if(version==0) {
            check((tx.one("SELECT count(*) FROM sqlite_master WHERE name NOT GLOB 'sqlite_*'")!![0] as Number).toInt()==metadata) { "Custody: base v0 contiene objetos inesperados" }
            "EMPTY"
        } else { schema(tx); "READY" }
    }
    @Synchronized fun inspectIdentity(): SnapshotIdentity? = transaction { tx ->
        schema(tx)
        val count=(tx.one("SELECT count(*) FROM snapshots")!![0] as Number).toInt()
        check(count in 0..1) { "Custody: cantidad de snapshots incompatible" }
        if(count==0) null else {
            val row=tx.one("SELECT authorization,length,sha256 FROM snapshots") ?: error("Custody: snapshot ausente")
            SnapshotIdentity(row[0] as String,(row[1] as Number).toInt(),row[2] as String)
        }
    }
    private fun schema(tx: org.motoprint.persistence.SqlTx) {
        check((tx.one("PRAGMA user_version")!![0] as Number).toInt() == 1) { "Custody: versión incompatible" }
        check((tx.one("SELECT count(*) FROM sqlite_master WHERE name NOT GLOB 'sqlite_*'")!![0] as Number).toInt() == 1+metadataCount(tx)) { "Custody: objetos inesperados" }
        check(tx.one("SELECT sql FROM sqlite_master WHERE name='snapshots'")?.get(0) == ddl) { "Custody: tabla snapshots incompatible" }
    }
    @Synchronized fun initializeEmpty() = transaction { tx ->
        check((tx.one("PRAGMA user_version")!![0] as Number).toInt() == 0) { "Custody: versión no inicializable" }
        check((tx.one("SELECT count(*) FROM sqlite_master WHERE name NOT GLOB 'sqlite_*'")!![0] as Number).toInt() == metadataCount(tx)) { "Custody: objetos previos impiden inicializar" }
        tx.exec(ddl); tx.exec("PRAGMA user_version = 1")
    }
    @Synchronized fun store(id: String, input: InputStream, length: Int, expectedHash: String): Boolean {
        require(id.matches(Regex("[A-Za-z0-9_.:-]{1,120}")) && length in 1..1_674_316 && expectedHash.matches(Regex("[a-f0-9]{64}")))
        val bytes = ByteArray(length); var offset = 0
        input.use { stream -> while (offset < length) { val n = stream.read(bytes, offset, length-offset); check(n > 0) { "Custody: lectura incompleta o sin progreso" }; offset += n }; check(stream.read() == -1) { "Custody: longitud excedida" } }
        check(hash(bytes) == expectedHash) { "Custody: SHA-256 incorrecto" }
        return transaction { tx -> schema(tx); tx.exec("INSERT OR IGNORE INTO snapshots(authorization,length,sha256,content) VALUES(?,?,?,?)", listOf(id,length,expectedHash,bytes)) == 1 }
    }
    @Synchronized fun load(id: String, length: Int, expectedHash: String): Snapshot? = transaction { tx ->
        schema(tx); val row = tx.one("SELECT length,sha256,content FROM snapshots WHERE authorization=?", listOf(id)) ?: return@transaction null
        val bytes = row[2] as ByteArray
        check((row[0] as Number).toInt() == length && row[1] == expectedHash && bytes.size == length && hash(bytes) == expectedHash) { "Custody: snapshot persistido incompatible" }
        Snapshot.validated(bytes, expectedHash)
    }
}
