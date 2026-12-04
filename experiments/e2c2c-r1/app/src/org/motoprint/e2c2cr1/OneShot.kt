// SPDX-License-Identifier: GPL-3.0-or-later
package org.motoprint.e2c2cr1

/** Store.reserve must durably and atomically reject any prior reservation. */
interface ReservationStore { fun reserve(jobId: String): Boolean; fun reserved(): Boolean }
class OneShot(private val store: ReservationStore) {
    private var token: String? = null
    @Synchronized fun confirm(jobId: String): Boolean {
        if (token != null || store.reserved() || !store.reserve(jobId)) return false
        token = jobId
        return true
    }
    @Synchronized fun execute(jobId: String, action: () -> Unit): Boolean {
        if (token != jobId) return false
        token = null
        action()
        return true
    }
}
