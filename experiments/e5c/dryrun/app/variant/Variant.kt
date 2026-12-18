// SPDX-License-Identifier: GPL-3.0-or-later
package org.motoprint.e5c.app

/** What differs between the two applications' screens. This one has no bulk transfer. */
internal object Variant {
    const val HEADER = "E5-C2 ENSAYO LAN SIN ENVÍO — 0 BYTES — SIN IMPRESIÓN"
    const val READY = "Listo. Conecta la L120 (sin papel) y pulsa Iniciar sesión."
    const val EVENTS = "e5c2-events.db"
    const val JOBS_PER_SESSION = Int.MAX_VALUE
}
