// SPDX-License-Identifier: GPL-3.0-or-later
package org.motoprint.e2d1

import org.motoprint.e2c1.*
import java.io.File
import java.security.MessageDigest
import org.motoprint.e2c2cr1.OneShot
import org.motoprint.e2c2cr1.ReservationStore

fun main(args: Array<String>) {
    val file = File(args[0]); val bytes = file.readBytes(); val dir = File(args[1])
    val hash = "75ffab7b9ae9d990d1d108f6c8ca5d1ba1a87aa6afd7dcfde6236736cbad355e"
    check(bytes.size == 1674316 && MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it.toInt() and 255) } == hash)
    val source = object : PrintJobSource { override val metadata = JobMetadata(1674316, hash); override fun open() = file.inputStream() }
    for (mode in listOf("COMPLETO_LENTO", "PARCIAL_LENTO", "ERROR_EN_ESCRITURA", "DESCONEXION")) {
        var opens = 0; var starts = 0; var closes = 0; var delays = 0
        val fake = ProfiledFake(mode, { check(it == 250L); delays++ }, { opens++ }, { starts++ }, { closes++ })
        val result = TransferController(dir).run(source, fake, 100)
        check(opens == 1 && starts == 1 && closes == 1 && fake.fake.closed == 1 && fake.fake.released == 1 && fake.writes == delays)
        if (mode == "ERROR_EN_ESCRITURA" || mode == "DESCONEXION") check(!result.success && result.error == (if (mode == "DESCONEXION") ErrorCode.DISCONNECTED else ErrorCode.WRITE) && result.calls == 4 && result.bytes > 0)
        else check(result.success && result.bytes == bytes.size.toLong() && fake.fake.output.toByteArray().contentEquals(bytes))
        println("PASS perfil=$mode bytes=${result.bytes} llamadas=${result.calls} opens=$opens closes=$closes")
    }
    var started = false; val blocked = ProfiledFake("COMPLETO_LENTO", {}, { error("persistencia") }, { started = true }, {})
    val fail = TransferController(dir).run(source, blocked, 100)
    check(!fail.success && !started && blocked.writes == 0 && blocked.fake.opened == 0)
    val cancel = Cancellation(); val simulated = ProfiledFake("COMPLETO_LENTO", {}, {}, {}, {})
    val stopped = TransferController(dir).run(source, simulated, 100, cancel) { _, _ -> cancel.cancel() }
    check(stopped.error == ErrorCode.CANCELLED && stopped.calls == 1 && simulated.fake.released == 1 && simulated.fake.closed == 1)
    println("PASS fallo persistencia impide abrir, cancelación sin reintento y cierre fake")
    val permission = SimulatedPermission(); check(!permission.granted); permission.granted = true; check(permission.granted); permission.granted = false; check(!permission.granted)
    println("PASS permiso simulado: denegado por defecto y cambios explícitos")
    val store = object : ReservationStore {
        var used = false
        override fun reserved() = used
        override fun reserve(jobId: String): Boolean { if (used) return false; used = true; return true }
    }
    val gate = OneShot(store); val oneShotFake = ProfiledFake("PARCIAL_LENTO", {}, {}, {}, {})
    val action = { check(TransferController(dir).run(source, oneShotFake, 100).success) }
    check(!gate.execute("job", action) && oneShotFake.fake.opened == 0)
    check(gate.confirm("job") && gate.execute("job", action))
    check(oneShotFake.fake.output.toByteArray().contentEquals(bytes) && oneShotFake.fake.opened == 1)
    check(!gate.execute("job", action) && !gate.confirm("other") && oneShotFake.fake.opened == 1)
    println("PASS gate compartido: sin confirmación no abre, un envío simulado exacto, sin reintento")
}
