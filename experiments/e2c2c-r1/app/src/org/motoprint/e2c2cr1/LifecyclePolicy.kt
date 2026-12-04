// SPDX-License-Identifier: GPL-3.0-or-later
package org.motoprint.e2c2cr1
import org.motoprint.e2c1.ErrorCode

fun cancelForDetach(activeName: String?, activeId: Int?, detachedName: String?, detachedId: Int?): Boolean =
    activeName == null || activeId == null || detachedName == null || detachedId == null || (activeName == detachedName && activeId == detachedId)
fun recoverState(state: String, running: Boolean): String =
    if (!running && (state == "CONFIRMADO" || state == "TRANSFERENCIA_INICIADA")) "INTERRUMPIDO_RESULTADO_INCIERTO" else state
fun category(code: ErrorCode?, detail: String = ""): String = if (detail.startsWith("PERSISTENCIA")) "PERSISTENCE" else when (code) {
    null -> "NINGUNO"
    ErrorCode.PERMISSION -> "PERMISSION"
    ErrorCode.TIMEOUT -> "TIMEOUT"
    ErrorCode.DISCONNECTED -> "DISCONNECTED"
    ErrorCode.CANCELLED -> "CANCELLED"
    ErrorCode.OPEN, ErrorCode.CLAIM, ErrorCode.WRITE, ErrorCode.DEVICE, ErrorCode.CLEANUP -> "USB"
    ErrorCode.SOURCE, ErrorCode.INVALID_JOB -> "SOURCE"
    ErrorCode.BUSY -> "BUSY"
}
