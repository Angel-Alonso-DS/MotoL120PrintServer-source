// SPDX-License-Identifier: GPL-3.0-or-later
package org.motoprint.e2p31

import org.motoprint.e2p3.SimulatedCoordinator
import org.motoprint.persistence.ValidatedSnapshot

/** Uses the selection contract from E2-P3; durable exclusivity remains entirely in Authority. */
class SimulatedBridge(private val authority: Authority, private val snapshot: ValidatedSnapshot,
                      private val binding: Authority.Binding) {
    fun confirmAndRun(selection: SimulatedCoordinator.Selection, confirmed: Boolean): Authority.Result {
        if (!confirmed || selection.job != binding.job || selection.device != binding.device ||
            selection.profile != binding.profile || selection.length != binding.length || selection.sha256 != binding.sha256 ||
            binding.mode != Authority.Mode.SIMULATED) return Authority.Result("REJECTED", 0)
        return authority.runSimulation(binding, snapshot)
    }
}
