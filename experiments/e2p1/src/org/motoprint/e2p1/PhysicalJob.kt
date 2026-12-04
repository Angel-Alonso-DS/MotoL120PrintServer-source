// SPDX-License-Identifier: GPL-3.0-or-later
package org.motoprint.e2p1

import java.io.File
import org.motoprint.e2c1.*
import org.motoprint.e2c2cr1.OneShot
import org.motoprint.e2c2cr1.ReservationStore

/** All updates must be synchronous; failed/ambiguous writes must not enable a retry. */
interface PhysicalReservation : ReservationStore {
    fun markTransferAttempt(): Boolean
    fun recordResult(state: String, accepted: Long, calls: Int): Boolean
}
// PAPER_CONFIRMED_BY_HUMAN is reserved for a later, independently evidenced workflow;
// this runner never assigns it.
enum class PhysicalOutcome { NOT_STARTED, TRANSFER_ATTEMPTED, USB_ACCEPTED_NOT_PAPER_CONFIRMED, PHYSICAL_OUTCOME_UNCERTAIN, PAPER_CONFIRMED_BY_HUMAN }
data class PhysicalJobResult(val outcome: PhysicalOutcome, val transfer: TransferResult?, val detail: String)

/** Explicit one-shot call; it never observes or asserts a physical paper result. */
class PhysicalJobRunner(private val reservation: PhysicalReservation, private val cacheDir: File,
    private val expected: JobMetadata = JobMetadata(1_674_316, "75ffab7b9ae9d990d1d108f6c8ca5d1ba1a87aa6afd7dcfde6236736cbad355e")) {
    private val gate = OneShot(reservation)
    @Synchronized fun run(jobId: String, source: PrintJobSource, transport: UsbTransport, cancel: Cancellation = Cancellation()): PhysicalJobResult {
        if (!transport.physical) return PhysicalJobResult(PhysicalOutcome.NOT_STARTED, null, "physical transport required")
        if (source.metadata != expected || expected.length <= 0) return PhysicalJobResult(PhysicalOutcome.NOT_STARTED, null, "job identity mismatch")
        try {
            if (!gate.confirm(jobId)) return PhysicalJobResult(PhysicalOutcome.NOT_STARTED, null, "reservation rejected")
        } catch (e: Exception) { return PhysicalJobResult(PhysicalOutcome.NOT_STARTED, null, "reservation failure: ${e.javaClass.simpleName}") }
        var result: TransferResult? = null
        var attempted = false
        try {
            val launched = gate.execute(jobId) {
                val wrapper = object : UsbTransport by transport {
                    override fun write(buffer: ByteArray, offset: Int, length: Int, timeoutMs: Int): Int {
                        if (!attempted) {
                            if (!reservation.markTransferAttempt()) throw TransportException(ErrorCode.WRITE, "transfer state persistence failed")
                            attempted = true
                        }
                        return transport.write(buffer, offset, length, timeoutMs)
                    }
                }
                result = TransferController(cacheDir).run(source, wrapper, 5000, cancel)
            }
            if (!launched) return PhysicalJobResult(PhysicalOutcome.NOT_STARTED, null, "gate did not start")
            val r = result ?: return PhysicalJobResult(PhysicalOutcome.NOT_STARTED, null, "gate returned no result")
            val outcome = if (r.success) PhysicalOutcome.USB_ACCEPTED_NOT_PAPER_CONFIRMED
                else if (attempted || r.physicalOutcomeUncertain) PhysicalOutcome.PHYSICAL_OUTCOME_UNCERTAIN
                else PhysicalOutcome.NOT_STARTED
            if (!reservation.recordResult(outcome.name, r.bytes, r.calls))
                return PhysicalJobResult(if (attempted) PhysicalOutcome.PHYSICAL_OUTCOME_UNCERTAIN else PhysicalOutcome.NOT_STARTED, r, "result persistence failed")
            return PhysicalJobResult(outcome, r, "USB acceptance is not confirmation of paper output")
        } catch (e: Exception) {
            return PhysicalJobResult(if (attempted) PhysicalOutcome.PHYSICAL_OUTCOME_UNCERTAIN else PhysicalOutcome.NOT_STARTED, result, "exception: ${e.javaClass.simpleName}")
        }
    }
}
