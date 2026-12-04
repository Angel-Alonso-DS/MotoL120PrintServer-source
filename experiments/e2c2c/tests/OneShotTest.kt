// SPDX-License-Identifier: GPL-3.0-or-later
package org.motoprint.e2c2c

import java.util.concurrent.CountDownLatch
import java.util.concurrent.atomic.AtomicInteger

private class Store: ReservationStore {
    var used = false; var fail = false
    @Synchronized override fun reserved() = used
    @Synchronized override fun reserve(jobId: String): Boolean { if (fail || used) return false; used = true; return true }
}
fun main() {
    val store = Store(); val gate = OneShot(store); var calls = 0
    check(!gate.execute("job") { calls++ } && calls == 0)
    check(gate.confirm("job")); check(!gate.execute("other") { calls++ })
    check(gate.execute("job") { calls++ } && calls == 1)
    check(!gate.execute("job") { calls++ } && !gate.confirm("another") && calls == 1)
    val restarted = OneShot(store); check(!restarted.execute("job") { calls++ } && !restarted.confirm("job"))
    val failedStore = Store().apply { fail = true }; check(!OneShot(failedStore).confirm("job"))
    val interruptedStore = Store(); val interrupted = OneShot(interruptedStore); check(interrupted.confirm("reserved"))
    check(!OneShot(interruptedStore).confirm("after-process-death"))
    val concurrentStore = Store(); val ready = CountDownLatch(1); val successes = AtomicInteger(0)
    val threads = (1..8).map { i -> Thread { ready.await(); if (OneShot(concurrentStore).confirm("job$i")) successes.incrementAndGet() }.apply { start() } }
    ready.countDown(); threads.forEach { it.join() }; check(successes.get() == 1)
    val thrownStore = Store(); val thrown = OneShot(thrownStore); check(thrown.confirm("x"))
    try { thrown.execute("x") { error("interrupted") } } catch (_: IllegalStateException) { }
    check(!thrown.execute("x") { calls++ } && !OneShot(thrownStore).confirm("y"))
    var closed = false
    val output = object : java.io.OutputStream() { override fun write(value: Int) { throw java.io.IOException("destino lleno") }; override fun close() { closed = true } }
    try { writeReport({ output }, "informe"); error("se esperaba error") } catch (_: java.io.IOException) { }
    check(closed)
    try { writeReport({ null }, "informe"); error("se esperaba error") } catch (_: IllegalStateException) { }
    println("PASS: exportación fallida cierra recursos y propaga error")
    println("PASS: sin confirmación no ejecuta; una reserva y acción, concurrencia, fallo de reserva, excepción e interrupción sin reintento")
}
