// SPDX-License-Identifier: GPL-3.0-or-later
package org.motoprint.e4sim

import org.motoprint.persistence.Recovery

/** An observation is informational and never authorizes use of a recovered session. */
fun authorizationForHistorical(observed: Recovery): Recovery = when (observed) {
    Recovery.EMPTY_EXPLICIT_SIMULATION_PROVISION_REQUIRED, Recovery.PROVISIONED_NO_GENERATION_BLOCKED,
    Recovery.PREPARED_QUARANTINED, Recovery.INTERRUPTED_UNCERTAIN, Recovery.TERMINAL_CONSUMED,
    Recovery.INVALID_OR_UNKNOWN_BLOCKED, Recovery.MEMORY_FAILURE_BLOCKED -> Recovery.INVALID_OR_UNKNOWN_BLOCKED
}
