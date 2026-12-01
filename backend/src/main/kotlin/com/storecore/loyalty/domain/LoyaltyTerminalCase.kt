package com.storecore.loyalty.domain

import java.util.UUID

enum class LoyaltyTerminalCaseState {
    OPEN, RESOLVED, UNKNOWN;
    companion object { fun fromWire(raw: String?) = entries.firstOrNull { it.name == raw } ?: UNKNOWN }
}
enum class LoyaltyTerminalCaseReason {
    AUTHORITY_PENDING, AUTHORITY_CONFLICT, BOUND_EVIDENCE_INVALID, RECOVERY_UNSUPPORTED, PAYMENT_IN_FLIGHT,
    LATE_CREDIT_AFTER_RELEASE, LATE_UNPAID_AFTER_COMMIT, UNKNOWN;
    companion object { fun fromWire(raw: String?) = entries.firstOrNull { it.name == raw } ?: UNKNOWN }
}
enum class LoyaltyTerminalCaseResolution {
    COMMITTED, RELEASED, NONE, UNKNOWN;
    companion object { fun fromWire(raw: String?) = entries.firstOrNull { it.name == raw } ?: UNKNOWN }
}
enum class LoyaltyTerminalRejection {
    UNCHANGED, STALE_CASE, STALE_OBSERVATION, UNKNOWN;
    companion object { fun fromWire(raw: String?) = entries.firstOrNull { it.name == raw } ?: UNKNOWN }
}

sealed class LoyaltyTerminalCaseChange private constructor() {
    class Advanced private constructor(val before: LoyaltyTerminalCase, val after: LoyaltyTerminalCase) : LoyaltyTerminalCaseChange() {
        init {
            require(before.id == after.id && before.orderId == after.orderId && before.reservationId == after.reservationId &&
                before.state == LoyaltyTerminalCaseState.OPEN && before.revision.next() == after.revision &&
                before.observationHash != after.observationHash && after.reason != LoyaltyTerminalCaseReason.UNKNOWN &&
                ((after.state == LoyaltyTerminalCaseState.OPEN && after.resolution == LoyaltyTerminalCaseResolution.NONE) ||
                 (after.state == LoyaltyTerminalCaseState.RESOLVED && after.resolution in setOf(
                     LoyaltyTerminalCaseResolution.COMMITTED, LoyaltyTerminalCaseResolution.RELEASED))))
        }
        companion object {
            internal fun validated(before: LoyaltyTerminalCase, after: LoyaltyTerminalCase) = Advanced(before, after)
        }
    }
    class Rejected private constructor(val case: LoyaltyTerminalCase, expectedRevision: LoyaltyRevision,
                                       observation: LoyaltyFingerprint) : LoyaltyTerminalCaseChange() {
        val reason: LoyaltyTerminalRejection = when {
            expectedRevision != case.revision -> LoyaltyTerminalRejection.STALE_CASE
            observation == case.observationHash -> LoyaltyTerminalRejection.UNCHANGED
            else -> throw IllegalArgumentException("Observation is neither stale nor unchanged")
        }
        init { require(case.state == LoyaltyTerminalCaseState.OPEN) }
        companion object {
            internal fun forObservation(case: LoyaltyTerminalCase, expected: LoyaltyRevision, observation: LoyaltyFingerprint): Rejected? =
                if (case.state == LoyaltyTerminalCaseState.OPEN && (expected != case.revision || observation == case.observationHash))
                    Rejected(case, expected, observation) else null
        }
    }
    data object Invalid : LoyaltyTerminalCaseChange()
    data object RevisionExhausted : LoyaltyTerminalCaseChange()
}

/** Pure transition intent only: persistence must bind a resolution to its matching final effect atomically. */
class LoyaltyTerminalCase private constructor(val id: UUID, val orderId: Long, val reservationId: UUID,
    val state: LoyaltyTerminalCaseState, val reason: LoyaltyTerminalCaseReason,
    val resolution: LoyaltyTerminalCaseResolution, val revision: LoyaltyRevision, val observationHash: LoyaltyFingerprint) {
    init { require(valid(id, orderId, reservationId, state, reason, resolution, revision)) }

    fun observe(expectedRevision: LoyaltyRevision, observation: LoyaltyFingerprint, reason: LoyaltyTerminalCaseReason): LoyaltyTerminalCaseChange {
        if (reason == LoyaltyTerminalCaseReason.UNKNOWN || state != LoyaltyTerminalCaseState.OPEN) return LoyaltyTerminalCaseChange.Invalid
        LoyaltyTerminalCaseChange.Rejected.forObservation(this, expectedRevision, observation)?.let { return it }
        return advance(observation, reason, LoyaltyTerminalCaseResolution.NONE, LoyaltyTerminalCaseState.OPEN)
    }

    fun resolve(expectedRevision: LoyaltyRevision, observation: LoyaltyFingerprint, resolution: LoyaltyTerminalCaseResolution): LoyaltyTerminalCaseChange {
        if (resolution !in setOf(LoyaltyTerminalCaseResolution.COMMITTED, LoyaltyTerminalCaseResolution.RELEASED) || state != LoyaltyTerminalCaseState.OPEN)
            return LoyaltyTerminalCaseChange.Invalid
        LoyaltyTerminalCaseChange.Rejected.forObservation(this, expectedRevision, observation)?.let { return it }
        return advance(observation, reason, resolution, LoyaltyTerminalCaseState.RESOLVED)
    }

    private fun advance(observation: LoyaltyFingerprint, reason: LoyaltyTerminalCaseReason,
                        resolution: LoyaltyTerminalCaseResolution, state: LoyaltyTerminalCaseState): LoyaltyTerminalCaseChange {
        val next = revision.next() ?: return LoyaltyTerminalCaseChange.RevisionExhausted
        return LoyaltyTerminalCaseChange.Advanced.validated(this, LoyaltyTerminalCase(id, orderId, reservationId, state, reason, resolution, next, observation))
    }

    companion object {
        /** Persisted values are translated to closed types before restoration. UNKNOWN is never a case. */
        fun restore(id: UUID, orderId: Long, reservationId: UUID, state: LoyaltyTerminalCaseState,
                    reason: LoyaltyTerminalCaseReason, resolution: LoyaltyTerminalCaseResolution,
                    revision: LoyaltyRevision, observation: LoyaltyFingerprint): LoyaltyTerminalCase? =
            if (valid(id, orderId, reservationId, state, reason, resolution, revision))
                LoyaltyTerminalCase(id, orderId, reservationId, state, reason, resolution, revision, observation) else null

        private fun valid(id: UUID, order: Long, reservation: UUID, state: LoyaltyTerminalCaseState,
                          reason: LoyaltyTerminalCaseReason, resolution: LoyaltyTerminalCaseResolution, revision: LoyaltyRevision) =
            id != UUID(0, 0) && order > 0 && reservation != UUID(0, 0) && reason != LoyaltyTerminalCaseReason.UNKNOWN &&
                when (state) {
                    LoyaltyTerminalCaseState.OPEN -> resolution == LoyaltyTerminalCaseResolution.NONE && revision.value >= 1
                    LoyaltyTerminalCaseState.RESOLVED -> resolution in setOf(LoyaltyTerminalCaseResolution.COMMITTED,
                        LoyaltyTerminalCaseResolution.RELEASED) && revision.value >= 2
                    LoyaltyTerminalCaseState.UNKNOWN -> false
                }

        fun open(id: UUID, orderId: Long, reservationId: UUID, reason: LoyaltyTerminalCaseReason,
                 observation: LoyaltyFingerprint): LoyaltyTerminalCase? =
            restore(id, orderId, reservationId, LoyaltyTerminalCaseState.OPEN, reason,
                LoyaltyTerminalCaseResolution.NONE, requireNotNull(LoyaltyRevision.fromWire("1")), observation)
    }
}
