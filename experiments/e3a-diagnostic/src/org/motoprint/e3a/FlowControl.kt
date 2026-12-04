// SPDX-License-Identifier: GPL-3.0-or-later
package org.motoprint.e3a

import org.motoprint.persistence.Recovery

/** UI authorization is volatile and never derives from an empty database. */
class FlowControl {
    data class View(val inventoryKnown: Boolean, val sessions: Map<String, Recovery>, val declared: Boolean,
                    val selecting: Boolean, val busy: Boolean, val prepared: Boolean,
                    val attempted: Boolean, val notice: String)
    private var known = false
    private var sessions: Map<String, Recovery> = emptyMap()
    private var declared = false
    private var selecting = false
    private var busy = false
    private var prepared = false
    private var attempted = false
    private var isolated = false
    private var notice = "Inspeccione las sesiones antes de declarar una nueva."
    @Synchronized fun view() = View(known, sessions.toMap(), declared, selecting, busy, prepared, attempted, notice)
    @Synchronized fun notice(message: String) { notice = message }
    @Synchronized fun inventory(values: Map<String, Recovery>) { sessions = values.toMap(); known = true; if (sessions.values.any { !safe(it) }) declared = false }
    @Synchronized fun inventoryFailed() { known = false; declared = false; notice = "No se pudo inspeccionar el almacenamiento; bloqueado." }
    private fun safe(r: Recovery) = r == Recovery.PREPARED_QUARANTINED || r == Recovery.TERMINAL_CONSUMED
    @Synchronized fun declare(existingConfirmed: Boolean): Boolean {
        if (!known || busy || selecting || prepared || sessions.values.any { !safe(it) } || (sessions.isNotEmpty() && !existingConfirmed)) {
            declared = false; notice = "Declaración bloqueada: inspeccione sesiones y resuelva estados ambiguos."; return false
        }
        declared = true
        notice = "Declaración aceptada para esta sesión; aún no hay provisión ni importación."
        return true
    }
    @Synchronized fun beginSelection(): Boolean {
        if (!known || sessions.values.any { !safe(it) } || !declared || busy || selecting || prepared) return false
        selecting = true; return true
    }
    @Synchronized fun cancelSelection() { selecting = false; declared = false; notice = "Selección cancelada; no se creó ninguna sesión." }
    @Synchronized fun beginImport(): Map<String, Recovery>? {
        if (!known || sessions.values.any { !safe(it) } || !selecting || !declared || busy || prepared) return null
        selecting = false; declared = false; busy = true; notice = "Importación en curso; aún no se ha reservado."
        return sessions.toMap()
    }
    @Synchronized fun beginIsolatedImport(): Boolean {
        if (busy || selecting || prepared || !known) return false
        declared = false; busy = true; isolated = true; notice = "Creación aislada en curso; no se ha reservado."
        return true
    }
    @Synchronized fun importDone(ok: Boolean, message: String) { busy = false; prepared = ok; attempted = false; if (!ok) isolated = false; notice = message }
    @Synchronized fun beginReservation(confirmed: Boolean): Boolean {
        if (!confirmed || busy || !known || (!isolated && sessions.values.any { !safe(it) }) || !prepared || attempted) return false
        attempted = true; busy = true; notice = "Reserva en curso; no se intentará automáticamente de nuevo."
        return true
    }
    @Synchronized fun reservationDone(message: String) { busy = false; prepared = false; isolated = false; notice = message }
    @Synchronized fun beginOther(): Boolean { if (busy || selecting) return false; busy = true; return true }
    @Synchronized fun endOther(message: String) { busy = false; notice = message }
}
