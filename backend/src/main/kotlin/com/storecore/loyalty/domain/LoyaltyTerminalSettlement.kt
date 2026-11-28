package com.storecore.loyalty.domain

import java.time.Instant
import java.time.temporal.ChronoUnit

enum class LoyaltyTerminalSettlementReason { INVALID_STATE, CORRUPT_BINDING, INVALID_EARNING, INVALID_ALLOCATION, REVISION_EXHAUSTED, UNKNOWN_AUTHORITY }

sealed interface LoyaltyTerminalReconciliationCause {
    class Authority(val reason: LoyaltyTerminalAuthorityReason) : LoyaltyTerminalReconciliationCause
    class Earning(val reason: LoyaltyEarningReconciliationReason) : LoyaltyTerminalReconciliationCause
}

sealed interface LoyaltyTerminalSettlement {
    class Settled internal constructor(val state: LoyaltyReservationState, val reservationRevision: LoyaltyRevision,
        val walletRevision: LoyaltyRevision, lots: List<LoyaltyLot>, val witness: LoyaltyTerminalWitness,
        val earning: LoyaltyEarningPlan.Final?, val requiresPaymentFence: Boolean) : LoyaltyTerminalSettlement {
        val lots: List<LoyaltyLot> = java.util.List.copyOf(lots)
    }
    class Reconciliation internal constructor(val reservationRevision: LoyaltyRevision, val walletRevision: LoyaltyRevision,
        val transitionRequired: Boolean, val cause: LoyaltyTerminalReconciliationCause) : LoyaltyTerminalSettlement {
        val state = LoyaltyReservationState.RECONCILIATION_REQUIRED
    }
    class Rejected(val reason: LoyaltyTerminalSettlementReason) : LoyaltyTerminalSettlement
}

/** Each authoritative effect owns one allocation rule. The planner only orders proof and transition steps. */
private sealed interface LoyaltyTerminalAllocationStep {
    val destination: LoyaltyReservationState
    val requiresFence: Boolean
    fun settle(lots: List<LoyaltyLot>, allocations: List<LoyaltyLotAllocation>, at: Instant): LoyaltyLotResult
    data object Commit : LoyaltyTerminalAllocationStep {
        override val destination = LoyaltyReservationState.COMMITTED
        override val requiresFence = false
        override fun settle(lots: List<LoyaltyLot>, allocations: List<LoyaltyLotAllocation>, at: Instant) = LoyaltyLotAllocator.commit(lots, allocations, at)
    }
    data object Release : LoyaltyTerminalAllocationStep {
        override val destination = LoyaltyReservationState.RELEASED
        override val requiresFence = true
        override fun settle(lots: List<LoyaltyLot>, allocations: List<LoyaltyLotAllocation>, at: Instant) = LoyaltyLotAllocator.release(lots, allocations, at)
    }
}

/** Reuses the quote's bijection and deterministic allocation to prove the complete available bound snapshot. */
private object LoyaltyBoundCheckoutCorrelationStep {
    fun matches(reservation: LoyaltyReservationAggregate, checkout: LoyaltyTerminalCheckoutEvidence): Boolean {
        val available = checkout.evidence as? LoyaltyEarningEvidence.Available ?: return false
        val binding = checkout.origin as? LoyaltyTerminalCheckoutOrigin.Bound ?: return false
        val cart = reservation.cartIdentity as? LoyaltyQuoteIdentity.Fingerprint ?: return false
        val quote = binding.quote
        val snapshot = available.snapshot
        if (binding.reservationId != reservation.id || quote.cartFingerprint != cart.fingerprint ||
            quote.policy != reservation.policy || quote.selectedPoints != reservation.points ||
            snapshot.cartFingerprint != cart.fingerprint || snapshot.quoteHash != quote.hash ||
            snapshot.revision != quote.revision) return false
        val expectedDiscount = reservation.points.value.toBigInteger() * 100.toBigInteger()
        val allocated = LoyaltyCheckedMoney.sum(snapshot.lines.map { it.allocatedDiscount }) ?: return false
        if (quote.discount.value.toBigInteger() != expectedDiscount || allocated.value.toBigInteger() != expectedDiscount) return false
        return when (val rebuilt = LoyaltyFinalEvidenceStep.bind(quote, snapshot.cartFingerprint,
            snapshot.lines.map { LoyaltyOrderItemCorrelation(it.orderItemId, it.evidence) }, snapshot.shipping)) {
            is LoyaltyEvidenceAdmission.Available -> rebuilt.snapshot.hash == snapshot.hash
            is LoyaltyEvidenceAdmission.Unavailable -> false
        }
    }
}

/** E1 computes an indivisible intent only; the E3 writer must enforce binding, history, fence and effects in one transaction. */
object LoyaltyTerminalSettlementPlanner {
    fun plan(reservation: LoyaltyReservationAggregate, boundOrderId: Long, boundPaymentId: Long,
             authority: LoyaltyTerminalAuthority, checkout: LoyaltyTerminalCheckoutEvidence?, lots: List<LoyaltyLot>,
             walletRevision: LoyaltyRevision, recovery: LoyaltyPoints, observedAt: Instant): LoyaltyTerminalSettlement {
        fun reject(reason: LoyaltyTerminalSettlementReason) = LoyaltyTerminalSettlement.Rejected(reason)
        val expectedRevision = when (reservation.state) {
            LoyaltyReservationState.PAYMENT_PENDING -> 1L
            LoyaltyReservationState.RECONCILIATION_REQUIRED -> 2L
            else -> return reject(LoyaltyTerminalSettlementReason.INVALID_STATE)
        }
        if (reservation.revision.value != expectedRevision || boundOrderId <= 0 || boundPaymentId <= 0 ||
            walletRevision.value < reservation.walletRevision.value)
            return reject(LoyaltyTerminalSettlementReason.CORRUPT_BINDING)
        if (authority == LoyaltyTerminalAuthority.Unknown) return reject(LoyaltyTerminalSettlementReason.UNKNOWN_AUTHORITY)
        fun reconcile(cause: LoyaltyTerminalReconciliationCause): LoyaltyTerminalSettlement {
            val transition = reservation.state == LoyaltyReservationState.PAYMENT_PENDING
            val revision = if (transition) reservation.revision.next() ?: return reject(LoyaltyTerminalSettlementReason.REVISION_EXHAUSTED)
                else reservation.revision
            return LoyaltyTerminalSettlement.Reconciliation(revision, walletRevision, transition, cause)
        }
        when (authority) {
            is LoyaltyTerminalAuthority.Pending -> return reconcile(LoyaltyTerminalReconciliationCause.Authority(authority.reason))
            is LoyaltyTerminalAuthority.Unavailable -> return reconcile(LoyaltyTerminalReconciliationCause.Authority(authority.reason))
            else -> Unit
        }
        val witness = when (authority) {
            is LoyaltyTerminalAuthority.Accredited -> authority.witness
            is LoyaltyTerminalAuthority.VerifiedUnpaid -> authority.witness
            else -> return reject(LoyaltyTerminalSettlementReason.UNKNOWN_AUTHORITY)
        }
        if (witness.orderId != boundOrderId || witness.paymentId != boundPaymentId || witness.customerId != reservation.customerId ||
            witness.policy != reservation.policy || witness.appliedAt > observedAt)
            return reject(LoyaltyTerminalSettlementReason.CORRUPT_BINDING)
        val earning = when (val result = LoyaltyEarningOutcomePlanner.plan(authority, checkout, recovery, observedAt)) {
            is LoyaltyEarningPlan.Final -> result
            LoyaltyEarningPlan.NoAccreditation -> null
            is LoyaltyEarningPlan.Reconciliation -> return if (result.reason == LoyaltyEarningReconciliationReason.LIFETIME_OVERFLOW)
                reject(LoyaltyTerminalSettlementReason.INVALID_EARNING)
            else reconcile(LoyaltyTerminalReconciliationCause.Earning(result.reason))
        }
        if (authority is LoyaltyTerminalAuthority.Accredited &&
            (checkout == null || !LoyaltyBoundCheckoutCorrelationStep.matches(reservation, checkout)))
            return reconcile(LoyaltyTerminalReconciliationCause.Earning(LoyaltyEarningReconciliationReason.INVALID_BOUND_EVIDENCE))
        val step = if (authority is LoyaltyTerminalAuthority.Accredited) LoyaltyTerminalAllocationStep.Commit else LoyaltyTerminalAllocationStep.Release
        val nextWallet = walletRevision.next() ?: return reject(LoyaltyTerminalSettlementReason.REVISION_EXHAUSTED)
        val nextReservation = reservation.revision.next() ?: return reject(LoyaltyTerminalSettlementReason.REVISION_EXHAUSTED)
        val allocations = reservation.allocations.map { LoyaltyLotAllocation(it.lotId, it.points) }
        // Lot model uses whole seconds; classification remains exact because each original expiry is a whole second.
        val settled = step.settle(lots, allocations, observedAt.truncatedTo(ChronoUnit.SECONDS))
        if (settled.outcome != LoyaltyOutcome.APPLIED) return reject(LoyaltyTerminalSettlementReason.INVALID_ALLOCATION)
        return LoyaltyTerminalSettlement.Settled(step.destination, nextReservation, nextWallet, settled.lots,
            witness, earning, step.requiresFence)
    }
}
