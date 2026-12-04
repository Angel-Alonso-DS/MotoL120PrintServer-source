// SPDX-License-Identifier: GPL-3.0-or-later
package org.motoprint.e2a

/** Numeric Android USB attach filter approximation, with unknown attributes explicit. */
data class TripleUsb(val cls: Int, val sub: Int, val protocol: Int)
data class Descriptor(val vendor: Int, val product: Int, val device: TripleUsb, val interfaces: List<TripleUsb>)
data class UsbFilter(val vendor: Int?, val product: Int?, val cls: Int?, val sub: Int?, val protocol: Int?, val unknown: Boolean)
enum class Match { YES, NO, UNKNOWN }

fun classifyFilter(filter: UsbFilter, d: Descriptor): Match {
    if (filter.vendor != null && filter.vendor != d.vendor) return Match.NO
    if (filter.product != null && filter.product != d.product) return Match.NO
    fun matches(t: TripleUsb) = (filter.cls == null || filter.cls == t.cls) &&
        (filter.sub == null || filter.sub == t.sub) && (filter.protocol == null || filter.protocol == t.protocol)
    if (!(matches(d.device) || d.interfaces.any { matches(it) })) return Match.NO
    return if (filter.unknown) Match.UNKNOWN else Match.YES
}

fun competition(matches: Int, unknown: Int): String = when {
    matches >= 2 -> "Dos o más paquetes con filtro numérico compatible"
    unknown > 0 -> "Indeterminado: existen filtros no interpretables"
    else -> "No se detectaron dos paquetes compatibles; no excluye apps que enumeren USB sin filtro"
}
