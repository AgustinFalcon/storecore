package com.storecore.loyalty.domain

import java.util.UUID

enum class LoyaltyTerminalRequestKind {
    BOUND_SETTLEMENT, BOUND_RECHECK, UNKNOWN;
    companion object { fun fromWire(raw: String?) = entries.firstOrNull { it.name == raw } ?: UNKNOWN }
}

enum class LoyaltyTerminalSourceKind {
    APPLICATION, NO_APPLICATION, CONTRADICTORY_SET, UNKNOWN;
    companion object { fun fromWire(raw: String?) = entries.firstOrNull { it.name == raw } ?: UNKNOWN }
}

class LoyaltyTerminalSource private constructor(val kind: LoyaltyTerminalSourceKind, val applicationId: Long?,
                                               val observationHash: LoyaltyFingerprint) {
    companion object {
        fun application(id: Long, observation: LoyaltyFingerprint): LoyaltyTerminalSource? =
            id.takeIf { it > 0 }?.let { LoyaltyTerminalSource(LoyaltyTerminalSourceKind.APPLICATION, it, observation) }
        fun noApplication(observation: LoyaltyFingerprint) = LoyaltyTerminalSource(LoyaltyTerminalSourceKind.NO_APPLICATION, null, observation)
        fun contradictorySet(observation: LoyaltyFingerprint) = LoyaltyTerminalSource(LoyaltyTerminalSourceKind.CONTRADICTORY_SET, null, observation)
    }
}

/** Request identity is immutable intent, never a live authority lookup or caller-selected SYSTEM actor. */
sealed class LoyaltyTerminalRequest private constructor(
    commandId: UUID, val orderId: Long, val reservationId: UUID, val policy: LoyaltyPolicyId,
    val expectedReservationRevision: LoyaltyRevision, val source: LoyaltyTerminalSource,
    val kind: LoyaltyTerminalRequestKind, val caseId: UUID?, val expectedCaseRevision: LoyaltyRevision?,
) {
    val binding: LoyaltyCommandBinding = requireNotNull(LoyaltyCommandBinding.create(commandId, LoyaltyRealm.SYSTEM, 1,
        LoyaltyCommandOperation.TERMINAL_SETTLE, LoyaltyAggregateType.ORDER, orderId.toString(),
        LoyaltyCanonicalFrames.hash(listOf("loyalty-bound-terminal-request-v1", "1", kind.name, commandId.toString(), "1",
            "TERMINAL_SETTLE", "ORDER", orderId.toString(), reservationId.toString(), policy.wire,
            expectedReservationRevision.value.toString(), source.kind.name, source.applicationId?.toString(),
            source.observationHash.value, caseId?.toString(), expectedCaseRevision?.value?.toString()))))

    companion object {
        fun settlement(commandId: UUID, orderId: Long, reservationId: UUID, policy: LoyaltyPolicyId,
                       expectedRevision: LoyaltyRevision, source: LoyaltyTerminalSource): LoyaltyTerminalRequest? =
            if (valid(commandId, orderId, reservationId, policy, expectedRevision))
                SettlementRequest.create(commandId, orderId, reservationId, policy, expectedRevision, source) else null

        fun recheck(commandId: UUID, orderId: Long, reservationId: UUID, policy: LoyaltyPolicyId,
                    expectedRevision: LoyaltyRevision, source: LoyaltyTerminalSource, caseId: UUID,
                    expectedCaseRevision: LoyaltyRevision): LoyaltyTerminalRequest? =
            if (valid(commandId, orderId, reservationId, policy, expectedRevision) && caseId != UUID(0, 0) && expectedCaseRevision.value > 0)
                RecheckRequest.create(commandId, orderId, reservationId, policy, expectedRevision, source, caseId, expectedCaseRevision) else null

        private fun valid(command: UUID, order: Long, reservation: UUID, policy: LoyaltyPolicyId, revision: LoyaltyRevision) =
            command != UUID(0, 0) && order > 0 && reservation != UUID(0, 0) && policy == LoyaltyPolicyId.V1 && revision.value > 0
    }
    private class SettlementRequest private constructor(command: UUID, order: Long, reservation: UUID, policy: LoyaltyPolicyId,
                                revision: LoyaltyRevision, source: LoyaltyTerminalSource) :
        LoyaltyTerminalRequest(command, order, reservation, policy, revision, source, LoyaltyTerminalRequestKind.BOUND_SETTLEMENT, null, null) {
        init { require(valid(command, order, reservation, policy, revision)) }
        companion object {
            fun create(command: UUID, order: Long, reservation: UUID, policy: LoyaltyPolicyId, revision: LoyaltyRevision, source: LoyaltyTerminalSource) =
                SettlementRequest(command, order, reservation, policy, revision, source)
        }
    }

    private class RecheckRequest private constructor(command: UUID, order: Long, reservation: UUID, policy: LoyaltyPolicyId,
                             revision: LoyaltyRevision, source: LoyaltyTerminalSource, case: UUID, caseRevision: LoyaltyRevision) :
        LoyaltyTerminalRequest(command, order, reservation, policy, revision, source, LoyaltyTerminalRequestKind.BOUND_RECHECK, case, caseRevision) {
        init { require(valid(command, order, reservation, policy, revision) && case != UUID(0, 0) && caseRevision.value > 0) }
        companion object {
            fun create(command: UUID, order: Long, reservation: UUID, policy: LoyaltyPolicyId, revision: LoyaltyRevision,
                       source: LoyaltyTerminalSource, case: UUID, caseRevision: LoyaltyRevision) =
                RecheckRequest(command, order, reservation, policy, revision, source, case, caseRevision)
        }
    }
}
