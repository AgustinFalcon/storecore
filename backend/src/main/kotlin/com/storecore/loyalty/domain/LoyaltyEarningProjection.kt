package com.storecore.loyalty.domain

import java.time.Instant
import java.util.UUID

enum class LoyaltyRecoveryAdmission {
    SUPPORTED_ZERO, UNSUPPORTED, UNKNOWN;
    val admitted: Boolean get() = this == SUPPORTED_ZERO
    companion object { fun fromWire(raw: String?) = entries.firstOrNull { it.name == raw } ?: UNKNOWN }
}

enum class LoyaltyProjectionExclusion { UNPAID_HISTORY, RETRY_FENCE, REVERSAL, REDEMPTION_BINDING, REDEMPTION_IDENTITY, UNKNOWN }
enum class LoyaltyProjectionReconciliationReason {
    EXCLUDED, RECOVERY_UNSUPPORTED, AUTHORITY_UNAVAILABLE, INVALID_CHECKOUT, INVALID_EARNING, UNKNOWN;
    companion object { fun fromWire(raw: String?) = entries.firstOrNull { it.name == raw } ?: UNKNOWN }
}
enum class LoyaltyProjectionSnapshotKind {
    EARNING_PROJECTION, UNKNOWN;
    companion object { fun fromWire(raw: String?) = entries.firstOrNull { it.name == raw } ?: UNKNOWN }
}

sealed interface LoyaltyProjectionWalletEffect {
    data object NoChange : LoyaltyProjectionWalletEffect
    class Issued private constructor(val walletId: Long, val before: LoyaltyRevision, val after: LoyaltyRevision,
                                     val points: LoyaltyPoints) : LoyaltyProjectionWalletEffect {
        companion object {
            fun create(walletId: Long, before: LoyaltyRevision, after: LoyaltyRevision, points: LoyaltyPoints): Issued? =
                if (walletId > 0 && points.value > 0 && before.next() == after) Issued(walletId, before, after, points) else null
        }
    }
}

sealed interface LoyaltyEarningProjectionPlan {
    class Final internal constructor(val earning: LoyaltyEarningPlan.Final) : LoyaltyEarningProjectionPlan
    class Reconciliation(val reason: LoyaltyProjectionReconciliationReason) : LoyaltyEarningProjectionPlan
}

/** E2 may only project unbound purchases with operationally proven zero recovery. */
object LoyaltyEarningProjectionPlanner {
    fun plan(authority: LoyaltyTerminalAuthority, checkout: LoyaltyTerminalCheckoutEvidence?,
             recovery: LoyaltyRecoveryAdmission, exclusions: Set<LoyaltyProjectionExclusion>, observedAt: Instant): LoyaltyEarningProjectionPlan {
        fun reconcile(reason: LoyaltyProjectionReconciliationReason) = LoyaltyEarningProjectionPlan.Reconciliation(reason)
        if (exclusions.isNotEmpty()) return reconcile(LoyaltyProjectionReconciliationReason.EXCLUDED)
        if (!recovery.admitted) return reconcile(LoyaltyProjectionReconciliationReason.RECOVERY_UNSUPPORTED)
        if (authority !is LoyaltyTerminalAuthority.Accredited) return reconcile(LoyaltyProjectionReconciliationReason.AUTHORITY_UNAVAILABLE)
        if (checkout == null || checkout.origin != LoyaltyTerminalCheckoutOrigin.Unbound ||
            (checkout.evidence as? LoyaltyEarningEvidence.Available)?.snapshot?.let { snapshot ->
                snapshot.quoteHash != null || snapshot.lines.any { it.allocatedDiscount.value != 0L }
            } == true) return reconcile(LoyaltyProjectionReconciliationReason.INVALID_CHECKOUT)
        return when (val earning = LoyaltyEarningOutcomePlanner.plan(authority, checkout, requireNotNull(LoyaltyPoints.of(0)), observedAt)) {
            is LoyaltyEarningPlan.Final -> LoyaltyEarningProjectionPlan.Final(earning)
            else -> reconcile(LoyaltyProjectionReconciliationReason.INVALID_EARNING)
        }
    }
}

/** A projection is order-specific; zero and reconciliation carry no synthetic wallet identity. */
class LoyaltyEarningProjectionSnapshot private constructor(
    val orderId: Long, val earningOutcome: LoyaltyEarningOutcomeKind?, val reconciliation: LoyaltyProjectionReconciliationReason?,
    val walletEffect: LoyaltyProjectionWalletEffect,
) {
    val snapshotType = LoyaltyProjectionSnapshotKind.EARNING_PROJECTION
    val schemaVersion = 1
    companion object {
        fun create(orderId: Long, earningOutcome: LoyaltyEarningOutcomeKind?, reconciliation: LoyaltyProjectionReconciliationReason?,
                   walletEffect: LoyaltyProjectionWalletEffect): LoyaltyEarningProjectionSnapshot? {
            if (orderId <= 0 || earningOutcome == LoyaltyEarningOutcomeKind.UNKNOWN || reconciliation == LoyaltyProjectionReconciliationReason.UNKNOWN ||
                (earningOutcome == null) == (reconciliation == null)) return null
            if ((earningOutcome == LoyaltyEarningOutcomeKind.CREDITED) != (walletEffect is LoyaltyProjectionWalletEffect.Issued)) return null
            return LoyaltyEarningProjectionSnapshot(orderId, earningOutcome, reconciliation, walletEffect)
        }
    }
}

class LoyaltyEarningProjectionReceipt private constructor(val commandId: UUID, val binding: LoyaltyCommandBinding,
    val outcome: LoyaltyOutcome, val originalStatus: LoyaltyReceiptStatus, val snapshot: LoyaltyEarningProjectionSnapshot,
    val recordedAt: Instant) {
    companion object {
        fun create(binding: LoyaltyCommandBinding, outcome: LoyaltyOutcome, status: LoyaltyReceiptStatus,
                   snapshot: LoyaltyEarningProjectionSnapshot, recordedAt: Instant): LoyaltyEarningProjectionReceipt? {
            if (binding.realm != LoyaltyRealm.SYSTEM || binding.operation != LoyaltyCommandOperation.TERMINAL_SETTLE ||
                binding.aggregateType != LoyaltyAggregateType.ORDER || binding.aggregateRef != snapshot.orderId.toString() ||
                outcome !in setOf(LoyaltyOutcome.APPLIED, LoyaltyOutcome.RECONCILIATION_REQUIRED) || !status.accepts(outcome) ||
                (outcome == LoyaltyOutcome.RECONCILIATION_REQUIRED) != (snapshot.reconciliation != null) || recordedAt.nano != 0) return null
            return LoyaltyEarningProjectionReceipt(binding.commandId, binding, outcome, status, snapshot, recordedAt)
        }
    }
}
