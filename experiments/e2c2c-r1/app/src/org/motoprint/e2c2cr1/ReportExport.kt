// SPDX-License-Identifier: GPL-3.0-or-later
package org.motoprint.e2c2cr1

import java.io.OutputStream
fun writeReport(open: () -> OutputStream?, text: String) {
    (open() ?: error("Destino no disponible")).use { it.write(text.toByteArray(Charsets.UTF_8)) }
}
