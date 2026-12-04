// SPDX-License-Identifier: GPL-3.0-or-later
package org.motoprint.sqliteprobe

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import org.motoprint.e3a.CorruptionSignal
import org.motoprint.e3a.SafeAndroidSqlite
import java.io.File

fun main(args: Array<String>) {
    val root = File(args[0]); val dbFile = File(root, "handler-fixture.db"); val journal = File(root, "handler-fixture.db-journal")
    val data = byteArrayOf(1,2,3); val sidecar = byteArrayOf(4,5,6)
    dbFile.writeBytes(data); journal.writeBytes(sidecar)
    val context = Context(root); context.simulateCorruption = true; val createSignal = CorruptionSignal()
    check(runCatching { SafeAndroidSqlite.create(context, dbFile.name, createSignal) }.isFailure)
    check(context.flagsSeen == (Context.MODE_PRIVATE or Context.MODE_NO_LOCALIZED_COLLATORS))
    check(createSignal.isMarked() && context.lastDb!!.closed)
    SQLiteDatabase.simulateCorruption = true; val readSignal = CorruptionSignal()
    check(runCatching { SafeAndroidSqlite.readOnly(context, dbFile.name, readSignal) }.isFailure)
    check(SQLiteDatabase.flagsSeen == (SQLiteDatabase.OPEN_READONLY or SQLiteDatabase.NO_LOCALIZED_COLLATORS))
    check(readSignal.isMarked() && SQLiteDatabase.lastDb!!.closed)
    check(dbFile.readBytes().contentEquals(data) && journal.readBytes().contentEquals(sidecar))
    println("PASS handler host con stubs: flags, callback de corrupción, cierre y conservación de fixture y sidecar")
}
