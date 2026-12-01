package com.storecore.loyalty.domain

import java.util.UUID

enum class LoyaltyBoundTerminalResult {
    COMMITTED, RELEASED, RECONCILIATION, UNKNOWN;
    companion object { fun fromWire(raw: String?) = entries.firstOrNull { it.name == raw } ?: UNKNOWN }
}

enum class LoyaltyTerminalWalletEffect {
    REDEEMED, REDEEMED_AND_CREDITED, RELEASED, NONE, UNKNOWN;
    companion object { fun fromWire(raw: String?) = entries.firstOrNull { it.name == raw } ?: UNKNOWN }
}

enum class LoyaltyTerminalEarningEffect {
    CREDITED, ZERO_ELIGIBLE_EARNING, NONE, UNKNOWN;
    companion object { fun fromWire(raw: String?) = entries.firstOrNull { it.name == raw } ?: UNKNOWN }
}

/** A terminal operation advances its wallet once even when no earning lot is issued. */
class LoyaltyTerminalWalletProof private constructor(val walletId: Long, val before: LoyaltyRevision, val after: LoyaltyRevision) {
    init { require(valid(walletId, before, after)) }
    companion object {
        fun create(walletId: Long, before: LoyaltyRevision, after: LoyaltyRevision): LoyaltyTerminalWalletProof? =
            if (valid(walletId, before, after)) LoyaltyTerminalWalletProof(walletId, before, after) else null
        private fun valid(id: Long, before: LoyaltyRevision, after: LoyaltyRevision) = id > 0 && before.next() == after
    }
}

/** Receipt references, not a claim that this pure object executed or verified database effects. */
class LoyaltyTerminalCommitProof private constructor(val accreditedWitnessId: UUID, val checkoutSnapshotId: Long,
    val checkoutSnapshotHash: LoyaltyFingerprint, val bindingId: UUID, val redeemLedgerId: Long,
    val allocationSetHash: LoyaltyFingerprint) {
    init { require(valid(accreditedWitnessId, checkoutSnapshotId, bindingId, redeemLedgerId)) }
    companion object {
        fun create(witnessId: UUID, snapshotId: Long, snapshotHash: LoyaltyFingerprint, bindingId: UUID,
                   redeemLedgerId: Long, allocations: LoyaltyFingerprint): LoyaltyTerminalCommitProof? =
            if (valid(witnessId, snapshotId, bindingId, redeemLedgerId))
                LoyaltyTerminalCommitProof(witnessId, snapshotId, snapshotHash, bindingId, redeemLedgerId, allocations) else null
        private fun valid(witness: UUID, snapshot: Long, binding: UUID, redeem: Long) =
            witness != UUID(0, 0) && snapshot > 0 && binding != UUID(0, 0) && redeem > 0
    }
}

class LoyaltyTerminalReleaseProof private constructor(val verifiedUnpaidWitnessId: UUID,
    val completeAttemptMembershipHash: LoyaltyFingerprint, val unpaidApplicationId: Long, val bindingId: UUID,
    val quoteId: UUID, val quoteHash: LoyaltyFingerprint, val allocationSetHash: LoyaltyFingerprint,
    val fenceOrderId: Long, val releaseDispositionHash: LoyaltyFingerprint) {
    init { require(valid(verifiedUnpaidWitnessId, unpaidApplicationId, bindingId, quoteId, fenceOrderId)) }
    companion object {
        fun create(witness: UUID, membership: LoyaltyFingerprint, application: Long, binding: UUID,
                   quote: UUID, quoteHash: LoyaltyFingerprint, allocations: LoyaltyFingerprint,
                   fenceOrder: Long, disposition: LoyaltyFingerprint): LoyaltyTerminalReleaseProof? =
            if (valid(witness, application, binding, quote, fenceOrder))
                LoyaltyTerminalReleaseProof(witness, membership, application, binding, quote, quoteHash, allocations, fenceOrder, disposition) else null
        private fun valid(witness: UUID, application: Long, binding: UUID, quote: UUID, fence: Long) =
            witness != UUID(0, 0) && application > 0 && binding != UUID(0, 0) && quote != UUID(0, 0) && fence > 0
    }
}

/** Zero and positive earning choose both effects together; callers cannot combine incompatible enums. */
sealed class LoyaltyTerminalEarning private constructor(val issuedPoints: LoyaltyPoints,
    val walletEffect: LoyaltyTerminalWalletEffect, val earningEffect: LoyaltyTerminalEarningEffect) {
    class Zero private constructor() : LoyaltyTerminalEarning(requireNotNull(LoyaltyPoints.of(0)),
        LoyaltyTerminalWalletEffect.REDEEMED, LoyaltyTerminalEarningEffect.ZERO_ELIGIBLE_EARNING) {
        companion object { internal fun create() = Zero() }
    }
    class Credited private constructor(points: LoyaltyPoints) : LoyaltyTerminalEarning(points,
        LoyaltyTerminalWalletEffect.REDEEMED_AND_CREDITED, LoyaltyTerminalEarningEffect.CREDITED) {
        init { require(points.value > 0) }
        companion object { internal fun create(points: LoyaltyPoints) = points.takeIf { it.value > 0 }?.let(::Credited) }
    }
    companion object {
        fun zero(): Zero = Zero.create()
        fun credited(points: LoyaltyPoints): Credited? = Credited.create(points)
    }
}
