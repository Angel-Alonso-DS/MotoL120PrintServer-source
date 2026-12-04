// SPDX-License-Identifier: GPL-3.0-or-later
package org.motoprint.e2a

fun main() {
    val d = Descriptor(0x1234, 0x5678, TripleUsb(0, 0, 0), listOf(TripleUsb(7, 1, 2), TripleUsb(3, 1, 1)))
    check(classifyFilter(UsbFilter(0x1234, 0x5678, 7, 1, 2, false), d) == Match.YES)
    check(classifyFilter(UsbFilter(0x1234, 0x5678, 7, 1, 1, false), d) == Match.NO)
    check(classifyFilter(UsbFilter(1, null, null, null, null, true), d) == Match.NO)
    check(classifyFilter(UsbFilter(null, null, null, null, null, false), d) == Match.YES)
    check(classifyFilter(UsbFilter(0x1234, null, 7, 1, 2, true), d) == Match.UNKNOWN)
    check(competition(2, 8).startsWith("Dos"))
    check(competition(1, 1).startsWith("Indeterminado"))
    println("7 verificaciones de filtros USB: OK")
}
