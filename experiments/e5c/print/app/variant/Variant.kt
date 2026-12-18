// SPDX-License-Identifier: GPL-3.0-or-later
package org.motoprint.e5c.app

/** What differs between the two applications' screens. This one PRINTS. */
internal object Variant {
    const val HEADER = "E5-E IMPRESIÓN REAL POR LAN — MARGEN SUPERIOR 3 MM — 1 HOJA CARTA — PARADA: APAGAR LA L120"
    const val READY = "Listo. Pon UNA hoja carta, enciende y conecta la L120 y pulsa Iniciar sesión."
    const val EVENTS = "e5d-events.db"
    /** One sheet: a second upload needs a person to stop the session and start another. */
    const val JOBS_PER_SESSION = 1
}
