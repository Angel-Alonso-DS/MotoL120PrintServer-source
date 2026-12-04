// SPDX-License-Identifier: GPL-3.0-or-later
package org.motoprint.e3a
import java.io.File
fun main(args: Array<String>) {
    val result = runCatching { ProcessLease.acquire(File(args[0])) }
    check(result.isFailure) { "Segundo proceso obtuvo bloqueo" }
    println("PASS bloqueo entre procesos")
}
