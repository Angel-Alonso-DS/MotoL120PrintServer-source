// SPDX-License-Identifier: GPL-3.0-or-later
package org.motoprint.e2p32
import org.motoprint.persistence.JdbcTestDriver
import java.io.ByteArrayInputStream
import java.io.File
import java.security.MessageDigest
fun main() {
    val f=File.createTempFile("custody-", ".db"); f.deleteOnExit(); val url="jdbc:sqlite:${f.absolutePath}"
    val b=ByteArray(4096) { (it%251).toByte() }; val hash=MessageDigest.getInstance("SHA-256").digest(b).joinToString("") { "%02x".format(it.toInt() and 255) }
    JdbcTestDriver(url).use { d -> val c=Custody(d); c.initializeEmpty(); check(runCatching { c.store("short",ByteArrayInputStream(b.copyOf(b.size-1)),b.size,hash) }.isFailure); check(runCatching { c.store("long",ByteArrayInputStream(b+byteArrayOf(1)),b.size,hash) }.isFailure); check(runCatching { c.store("bad",ByteArrayInputStream(b),b.size,"0".repeat(64)) }.isFailure); check(c.store("auth",ByteArrayInputStream(b),b.size,hash)); check(!c.store("auth",ByteArrayInputStream(b),b.size,hash)) }
    JdbcTestDriver(url).use { d -> val c=Custody(d); val s=c.load("auth",b.size,hash)!!; check(s.open().readBytes().contentEquals(b)); check(c.load("other",b.size,hash)==null)
        d.connection.prepareStatement("UPDATE snapshots SET content=? WHERE authorization='auth'").use { p -> p.setBytes(1,ByteArray(b.size)); p.executeUpdate() }
        check(runCatching { c.load("auth",b.size,hash) }.isFailure); check(s.open().readBytes().contentEquals(b))
    }
    println("E2-P3.2 custody: reopen, duplicate, replacement and immutable copy PASS")
}
