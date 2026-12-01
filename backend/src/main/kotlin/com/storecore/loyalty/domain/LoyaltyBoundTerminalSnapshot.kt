package com.storecore.loyalty.domain

import java.time.Instant

/** Pure immutable receipt algebra. Each variant owns its required financial references. */
sealed class LoyaltyBoundTerminalSnapshot private constructor(val request: LoyaltyTerminalRequest, val customerId: Long,
    val beforeState: LoyaltyReservationState, val beforeRevision: LoyaltyRevision,
    val afterState: LoyaltyReservationState, val afterRevision: LoyaltyRevision, val recordedAt: Instant) {
    val kind = "loyalty-bound-terminal-snapshot-v1"
    val schema = 1
    val commandId get() = request.binding.commandId
    val requestHash get() = request.binding.requestHash
    val orderId get() = request.orderId
    val reservationId get() = request.reservationId
    val policy get() = request.policy
    val sourceKind get() = request.source.kind
    val observationHash get() = request.source.observationHash
    abstract val result: LoyaltyBoundTerminalResult
    abstract val walletEffect: LoyaltyTerminalWalletEffect
    abstract val earningEffect: LoyaltyTerminalEarningEffect
    abstract val issuedPoints: LoyaltyPoints

    class Committed private constructor(request: LoyaltyTerminalRequest, customer: Long,
        val wallet: LoyaltyTerminalWalletProof, val selectedPoints: LoyaltyPoints, val proof: LoyaltyTerminalCommitProof,
        val earning: LoyaltyTerminalEarning, at: Instant, val caseChange: LoyaltyTerminalCaseChange.Advanced?) :
        LoyaltyBoundTerminalSnapshot(request, customer, priorState(request), request.expectedReservationRevision,
            LoyaltyReservationState.COMMITTED, requireNotNull(request.expectedReservationRevision.next()), at) {
        init { require(validCommit(request, customer, selectedPoints, proof, at, caseChange)) }
        override val result = LoyaltyBoundTerminalResult.COMMITTED
        override val walletEffect get() = earning.walletEffect
        override val earningEffect get() = earning.earningEffect
        override val issuedPoints get() = earning.issuedPoints
        companion object {
            internal fun create(request: LoyaltyTerminalRequest, customer: Long, wallet: LoyaltyTerminalWalletProof,
                selected: LoyaltyPoints, proof: LoyaltyTerminalCommitProof, earning: LoyaltyTerminalEarning,
                at: Instant, change: LoyaltyTerminalCaseChange.Advanced?): Committed? =
                if (validCommit(request, customer, selected, proof, at, change))
                    Committed(request, customer, wallet, selected, proof, earning, at, change) else null
        }
    }

    class Released private constructor(request: LoyaltyTerminalRequest, customer: Long,
        val wallet: LoyaltyTerminalWalletProof, val selectedPoints: LoyaltyPoints, val proof: LoyaltyTerminalReleaseProof,
        at: Instant, val caseChange: LoyaltyTerminalCaseChange.Advanced?) :
        LoyaltyBoundTerminalSnapshot(request, customer, priorState(request), request.expectedReservationRevision,
            LoyaltyReservationState.RELEASED, requireNotNull(request.expectedReservationRevision.next()), at) {
        init { require(validRelease(request, customer, selectedPoints, proof, at, caseChange)) }
        override val result = LoyaltyBoundTerminalResult.RELEASED
        override val walletEffect = LoyaltyTerminalWalletEffect.RELEASED
        override val earningEffect = LoyaltyTerminalEarningEffect.NONE
        override val issuedPoints = requireNotNull(LoyaltyPoints.of(0))
        val releasedPoints get() = selectedPoints
        companion object {
            internal fun create(request: LoyaltyTerminalRequest, customer: Long, wallet: LoyaltyTerminalWalletProof,
                selected: LoyaltyPoints, proof: LoyaltyTerminalReleaseProof, at: Instant,
                change: LoyaltyTerminalCaseChange.Advanced?): Released? =
                if (validRelease(request, customer, selected, proof, at, change))
                    Released(request, customer, wallet, selected, proof, at, change) else null
        }
    }

    class Reconciliation private constructor(request: LoyaltyTerminalRequest, customer: Long,
        val case: LoyaltyTerminalCase, at: Instant, val caseChange: LoyaltyTerminalCaseChange.Advanced?) :
        LoyaltyBoundTerminalSnapshot(request, customer, priorState(request), request.expectedReservationRevision,
            LoyaltyReservationState.RECONCILIATION_REQUIRED, revision(2), at) {
        init { require(validReconciliation(request, customer, case, at, caseChange)) }
        override val result = LoyaltyBoundTerminalResult.RECONCILIATION
        override val walletEffect = LoyaltyTerminalWalletEffect.NONE
        override val earningEffect = LoyaltyTerminalEarningEffect.NONE
        override val issuedPoints = requireNotNull(LoyaltyPoints.of(0))
        companion object {
            internal fun create(request: LoyaltyTerminalRequest, customer: Long, case: LoyaltyTerminalCase,
                at: Instant, change: LoyaltyTerminalCaseChange.Advanced?): Reconciliation? =
                if (validReconciliation(request, customer, case, at, change)) Reconciliation(request, customer, case, at, change) else null
        }
    }

    companion object {
        fun committed(request: LoyaltyTerminalRequest, customerId: Long, wallet: LoyaltyTerminalWalletProof,
            selectedPoints: LoyaltyPoints, proof: LoyaltyTerminalCommitProof, earning: LoyaltyTerminalEarning, at: Instant,
            change: LoyaltyTerminalCaseChange.Advanced? = null): Committed? =
            Committed.create(request, customerId, wallet, selectedPoints, proof, earning, at, change)

        fun released(request: LoyaltyTerminalRequest, customerId: Long, wallet: LoyaltyTerminalWalletProof,
            selectedPoints: LoyaltyPoints, proof: LoyaltyTerminalReleaseProof, at: Instant,
            change: LoyaltyTerminalCaseChange.Advanced? = null): Released? =
            Released.create(request, customerId, wallet, selectedPoints, proof, at, change)

        /** Compatibility for E31A initial settlement only. A recheck must supply its before/after transition. */
        fun reconciliation(request: LoyaltyTerminalRequest, customerId: Long, beforeState: LoyaltyReservationState,
            before: LoyaltyRevision, afterState: LoyaltyReservationState, after: LoyaltyRevision,
            case: LoyaltyTerminalCase, at: Instant): Reconciliation? =
            if (request.kind == LoyaltyTerminalRequestKind.BOUND_SETTLEMENT && beforeState == LoyaltyReservationState.PAYMENT_PENDING &&
                before == request.expectedReservationRevision && afterState == LoyaltyReservationState.RECONCILIATION_REQUIRED && after == revision(2))
                Reconciliation.create(request, customerId, case, at, null) else null

        fun reconciliationRecheck(request: LoyaltyTerminalRequest, customerId: Long,
            change: LoyaltyTerminalCaseChange.Advanced, at: Instant): Reconciliation? =
            if (request.kind == LoyaltyTerminalRequestKind.BOUND_RECHECK)
                Reconciliation.create(request, customerId, change.after, at, change) else null
    }
}

private fun revision(value: Long) = requireNotNull(LoyaltyRevision.fromWire(value.toString()))
private fun priorState(request: LoyaltyTerminalRequest) = when (request.kind) {
    LoyaltyTerminalRequestKind.BOUND_SETTLEMENT -> LoyaltyReservationState.PAYMENT_PENDING
    LoyaltyTerminalRequestKind.BOUND_RECHECK -> LoyaltyReservationState.RECONCILIATION_REQUIRED
    LoyaltyTerminalRequestKind.UNKNOWN -> LoyaltyReservationState.UNKNOWN
}

private fun validCommon(request: LoyaltyTerminalRequest, customer: Long, at: Instant): Boolean =
    customer > 0 && LoyaltyObservationScalars.instant(at) != null && when (request.kind) {
        LoyaltyTerminalRequestKind.BOUND_SETTLEMENT -> request.expectedReservationRevision == revision(1)
        LoyaltyTerminalRequestKind.BOUND_RECHECK -> request.expectedReservationRevision == revision(2)
        LoyaltyTerminalRequestKind.UNKNOWN -> false
    }

private fun validChange(request: LoyaltyTerminalRequest, change: LoyaltyTerminalCaseChange.Advanced?,
    resolution: LoyaltyTerminalCaseResolution): Boolean {
    if (request.kind == LoyaltyTerminalRequestKind.BOUND_SETTLEMENT) return change == null
    if (request.kind != LoyaltyTerminalRequestKind.BOUND_RECHECK || change == null) return false
    val before = change.before
    val after = change.after
    return before.id == request.caseId && before.orderId == request.orderId && before.reservationId == request.reservationId &&
        before.state == LoyaltyTerminalCaseState.OPEN && before.resolution == LoyaltyTerminalCaseResolution.NONE &&
        before.revision == request.expectedCaseRevision && after.observationHash == request.source.observationHash &&
        after.resolution == resolution && after.state == if (resolution == LoyaltyTerminalCaseResolution.NONE)
            LoyaltyTerminalCaseState.OPEN else LoyaltyTerminalCaseState.RESOLVED
}

private fun validCommit(request: LoyaltyTerminalRequest, customer: Long, selected: LoyaltyPoints,
    proof: LoyaltyTerminalCommitProof, at: Instant, change: LoyaltyTerminalCaseChange.Advanced?) =
    validCommon(request, customer, at) && selected.value > 0 && request.source.kind == LoyaltyTerminalSourceKind.APPLICATION &&
        proof.bindingId == request.reservationId && proof.checkoutSnapshotId == request.orderId &&
        validChange(request, change, LoyaltyTerminalCaseResolution.COMMITTED)

private fun validRelease(request: LoyaltyTerminalRequest, customer: Long, selected: LoyaltyPoints,
    proof: LoyaltyTerminalReleaseProof, at: Instant, change: LoyaltyTerminalCaseChange.Advanced?) =
    validCommon(request, customer, at) && selected.value > 0 && request.source.kind == LoyaltyTerminalSourceKind.APPLICATION &&
        proof.bindingId == request.reservationId && proof.fenceOrderId == request.orderId &&
        proof.unpaidApplicationId == request.source.applicationId && validChange(request, change, LoyaltyTerminalCaseResolution.RELEASED)

private fun validReconciliation(request: LoyaltyTerminalRequest, customer: Long, case: LoyaltyTerminalCase,
    at: Instant, change: LoyaltyTerminalCaseChange.Advanced?): Boolean {
    if (!validCommon(request, customer, at) || case.orderId != request.orderId || case.reservationId != request.reservationId ||
        case.state != LoyaltyTerminalCaseState.OPEN || case.resolution != LoyaltyTerminalCaseResolution.NONE ||
        case.observationHash != request.source.observationHash) return false
    return when (request.kind) {
        LoyaltyTerminalRequestKind.BOUND_SETTLEMENT -> change == null && case.revision == revision(1)
        LoyaltyTerminalRequestKind.BOUND_RECHECK -> change?.after === case && validChange(request, change, LoyaltyTerminalCaseResolution.NONE)
        LoyaltyTerminalRequestKind.UNKNOWN -> false
    }
}
