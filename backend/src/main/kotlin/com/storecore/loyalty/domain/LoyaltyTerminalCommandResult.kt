package com.storecore.loyalty.domain

import java.time.Instant

enum class LoyaltyTerminalCommandOutcome {
    APPLIED, REJECTED, UNKNOWN;
    companion object { fun fromWire(raw: String?) = entries.firstOrNull { it.name == raw } ?: UNKNOWN }
}

/** E31A models reconciliation intent only. Final allocation/earning proof variants belong to a later tested slice. */
sealed class LoyaltyBoundTerminalSnapshot private constructor(val request: LoyaltyTerminalRequest, val customerId: Long,
    val beforeState: LoyaltyReservationState, val beforeRevision: LoyaltyRevision,
    val afterState: LoyaltyReservationState, val afterRevision: LoyaltyRevision, val recordedAt: Instant) {
    class Reconciliation private constructor(request: LoyaltyTerminalRequest, customerId: Long,
        beforeState: LoyaltyReservationState, beforeRevision: LoyaltyRevision, afterRevision: LoyaltyRevision,
        val case: LoyaltyTerminalCase, recordedAt: Instant) :
        LoyaltyBoundTerminalSnapshot(request, customerId, beforeState, beforeRevision,
            LoyaltyReservationState.RECONCILIATION_REQUIRED, afterRevision, recordedAt) {
        init { require(valid(request, customerId, beforeState, beforeRevision,
            LoyaltyReservationState.RECONCILIATION_REQUIRED, afterRevision, case, recordedAt)) }
        companion object {
            internal fun create(request: LoyaltyTerminalRequest, customer: Long, beforeState: LoyaltyReservationState,
                before: LoyaltyRevision, afterState: LoyaltyReservationState, after: LoyaltyRevision,
                case: LoyaltyTerminalCase, at: Instant): Reconciliation? {
                return if (valid(request, customer, beforeState, before, afterState, after, case, at))
                    Reconciliation(request, customer, beforeState, before, after, case, at) else null
            }
            private fun valid(request: LoyaltyTerminalRequest, customer: Long, beforeState: LoyaltyReservationState,
                before: LoyaltyRevision, afterState: LoyaltyReservationState, after: LoyaltyRevision,
                case: LoyaltyTerminalCase, at: Instant): Boolean {
                if (customer <= 0 || LoyaltyObservationScalars.instant(at) == null || request.expectedReservationRevision != before ||
                    afterState != LoyaltyReservationState.RECONCILIATION_REQUIRED || case.orderId != request.orderId ||
                    case.reservationId != request.reservationId || case.state != LoyaltyTerminalCaseState.OPEN ||
                    case.observationHash != request.source.observationHash) return false
                return when (request.kind) {
                    LoyaltyTerminalRequestKind.BOUND_SETTLEMENT -> beforeState == LoyaltyReservationState.PAYMENT_PENDING &&
                        before.value == 1L && after.value == 2L && case.revision.value == 1L
                    LoyaltyTerminalRequestKind.BOUND_RECHECK -> beforeState == LoyaltyReservationState.RECONCILIATION_REQUIRED &&
                        before.value == 2L && after == before && case.id == request.caseId &&
                        request.expectedCaseRevision?.next() == case.revision
                    LoyaltyTerminalRequestKind.UNKNOWN -> false
                }
            }
        }
    }
    companion object {
        fun reconciliation(request: LoyaltyTerminalRequest, customerId: Long, beforeState: LoyaltyReservationState,
            before: LoyaltyRevision, afterState: LoyaltyReservationState, after: LoyaltyRevision,
            case: LoyaltyTerminalCase, at: Instant): Reconciliation? =
            Reconciliation.create(request, customerId, beforeState, before, afterState, after, case, at)
    }
}

/** Immutable command receipt intent, separate from E2 and generic HTTP receipts. No persistence or effects. */
sealed class LoyaltyTerminalCommandResult private constructor(val request: LoyaltyTerminalRequest, val recordedAt: Instant) {
    val kind = "loyalty-bound-terminal-command-result-v1"
    val schema = 1
    abstract val outcome: LoyaltyTerminalCommandOutcome
    abstract val rejection: LoyaltyTerminalRejection?
    abstract val snapshot: LoyaltyBoundTerminalSnapshot?
    abstract val caseBefore: LoyaltyTerminalCase?
    abstract val caseAfter: LoyaltyTerminalCase?

    class Applied private constructor(request: LoyaltyTerminalRequest, override val snapshot: LoyaltyBoundTerminalSnapshot, at: Instant) :
        LoyaltyTerminalCommandResult(request, at) {
        init { require(validApplied(request, snapshot, at)) }
        override val outcome = LoyaltyTerminalCommandOutcome.APPLIED
        override val rejection: LoyaltyTerminalRejection? = null
        override val caseBefore: LoyaltyTerminalCase? = null
        override val caseAfter: LoyaltyTerminalCase? = null
        companion object {
            internal fun validated(request: LoyaltyTerminalRequest, snapshot: LoyaltyBoundTerminalSnapshot, at: Instant): Applied? =
                if (validApplied(request, snapshot, at)) Applied(request, snapshot, at) else null
        }
    }
    class Rejected private constructor(request: LoyaltyTerminalRequest, override val rejection: LoyaltyTerminalRejection,
        override val caseBefore: LoyaltyTerminalCase?, at: Instant) : LoyaltyTerminalCommandResult(request, at) {
        init { require(validRejected(request, rejection, caseBefore, at)) }
        override val outcome = LoyaltyTerminalCommandOutcome.REJECTED
        override val snapshot: LoyaltyBoundTerminalSnapshot? = null
        override val caseAfter = caseBefore
        companion object {
            internal fun validated(request: LoyaltyTerminalRequest, reason: LoyaltyTerminalRejection, case: LoyaltyTerminalCase?, at: Instant): Rejected? =
                if (validRejected(request, reason, case, at)) Rejected(request, reason, case, at) else null
        }
    }

    companion object {
        fun applied(request: LoyaltyTerminalRequest, snapshot: LoyaltyBoundTerminalSnapshot, at: Instant): Applied? =
            Applied.validated(request, snapshot, at)

        fun rejected(request: LoyaltyTerminalRequest, reason: LoyaltyTerminalRejection, case: LoyaltyTerminalCase?, at: Instant): Rejected? {
            return Rejected.validated(request, reason, case, at)
        }
    }
}

private fun validApplied(request: LoyaltyTerminalRequest, snapshot: LoyaltyBoundTerminalSnapshot, at: Instant) =
    snapshot.request.binding.match(request.binding) == LoyaltyCommandMatch.EXACT_REPLAY && snapshot.recordedAt == at &&
        LoyaltyObservationScalars.instant(at) != null

private fun validRejected(request: LoyaltyTerminalRequest, reason: LoyaltyTerminalRejection, case: LoyaltyTerminalCase?, at: Instant): Boolean {
    if (reason == LoyaltyTerminalRejection.UNKNOWN || LoyaltyObservationScalars.instant(at) == null) return false
    if (request.kind == LoyaltyTerminalRequestKind.BOUND_SETTLEMENT)
        return reason == LoyaltyTerminalRejection.STALE_OBSERVATION && case == null
    if (case == null || case.id != request.caseId || case.orderId != request.orderId || case.reservationId != request.reservationId) return false
    return when (reason) {
        LoyaltyTerminalRejection.UNCHANGED -> case.revision == request.expectedCaseRevision && case.observationHash == request.source.observationHash
        LoyaltyTerminalRejection.STALE_CASE -> case.revision != request.expectedCaseRevision
        LoyaltyTerminalRejection.STALE_OBSERVATION -> case.revision == request.expectedCaseRevision
        LoyaltyTerminalRejection.UNKNOWN -> false
    }
}
