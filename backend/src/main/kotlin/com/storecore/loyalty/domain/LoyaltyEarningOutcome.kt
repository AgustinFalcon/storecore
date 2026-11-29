package com.storecore.loyalty.domain

import java.time.DateTimeException
import java.time.Instant
import java.time.temporal.ChronoUnit
import java.util.UUID

/** The AVAILABLE header's immutable reservation/quote relationship, separate from an unbound purchase. */
sealed interface LoyaltyTerminalCheckoutOrigin {
    data object Unbound : LoyaltyTerminalCheckoutOrigin
    class Bound(val reservationId: UUID, val quote: LoyaltyQuoteEvidence) : LoyaltyTerminalCheckoutOrigin
    data object Unknown : LoyaltyTerminalCheckoutOrigin
}

/** D3 order snapshots are keyed by order id; the snapshot key must correlate with the accredited order. */
data class LoyaltyTerminalCheckoutEvidence(val snapshotOrderId: Long, val customerId: Long, val orderId: Long,
    val paymentId: Long, val policy: LoyaltyPolicyId, val evidence: LoyaltyEarningEvidence,
    val origin: LoyaltyTerminalCheckoutOrigin = LoyaltyTerminalCheckoutOrigin.Unbound)

enum class LoyaltyEarningOutcomeKind {
    CREDITED, ZERO_ELIGIBLE_EARNING, CHECKOUT_EVIDENCE_UNAVAILABLE, UNKNOWN;
    val wire: String get() = name
    companion object { fun fromWire(raw: String?) = entries.firstOrNull { it.wire == raw } ?: UNKNOWN }
}
enum class LoyaltyEarningReconciliationReason { AUTHORITY_UNAVAILABLE, INVALID_EVIDENCE, INVALID_BOUND_EVIDENCE, UNSUPPORTED_POLICY, FUTURE_APPLICATION, LIFETIME_OVERFLOW }

sealed interface LoyaltyEarningPlan {
    /** Final intent, not a committed receipt. E2/E3 must persist it atomically and replay the original receipt. */
    class Final internal constructor(val kind: LoyaltyEarningOutcomeKind, val witness: LoyaltyTerminalWitness,
        val snapshotOrderId: Long, val snapshotHash: LoyaltyFingerprint, val grossPoints: LoyaltyPoints? = null,
        val recoveryApplied: LoyaltyPoints? = null, val lotIssued: LoyaltyPoints? = null,
        val acceptedAt: Instant? = null, val expiresAt: Instant? = null) : LoyaltyEarningPlan
    class Reconciliation(val reason: LoyaltyEarningReconciliationReason) : LoyaltyEarningPlan
    data object NoAccreditation : LoyaltyEarningPlan
}

/** Financial authority and earning evidence are independent proofs. No rows or lots are fabricated for zero/unavailable. */
object LoyaltyEarningOutcomePlanner {
    fun plan(authority: LoyaltyTerminalAuthority, checkout: LoyaltyTerminalCheckoutEvidence?, recovery: LoyaltyPoints,
             observedAt: Instant): LoyaltyEarningPlan {
        fun reconcile(reason: LoyaltyEarningReconciliationReason) = LoyaltyEarningPlan.Reconciliation(reason)
        if (authority is LoyaltyTerminalAuthority.VerifiedUnpaid) return LoyaltyEarningPlan.NoAccreditation
        if (authority !is LoyaltyTerminalAuthority.Accredited) return reconcile(LoyaltyEarningReconciliationReason.AUTHORITY_UNAVAILABLE)
        val witness = authority.witness
        if (witness.appliedAt > observedAt) return reconcile(LoyaltyEarningReconciliationReason.FUTURE_APPLICATION)
        if (checkout == null || checkout.snapshotOrderId != witness.orderId || checkout.customerId != witness.customerId ||
            checkout.orderId != witness.orderId || checkout.paymentId != witness.paymentId ||
            checkout.origin == LoyaltyTerminalCheckoutOrigin.Unknown)
            return reconcile(LoyaltyEarningReconciliationReason.INVALID_EVIDENCE)
        if (checkout.policy != LoyaltyPolicyId.V1) return reconcile(LoyaltyEarningReconciliationReason.UNSUPPORTED_POLICY)
        when (val evidence = checkout.evidence) {
            is LoyaltyEarningEvidence.Unavailable -> {
                if (checkout.origin is LoyaltyTerminalCheckoutOrigin.Bound)
                    return reconcile(LoyaltyEarningReconciliationReason.INVALID_BOUND_EVIDENCE)
                if (evidence.snapshot.policy != checkout.policy || evidence.snapshot.reason == LoyaltyEvidenceUnavailableReason.UNKNOWN)
                    return reconcile(LoyaltyEarningReconciliationReason.INVALID_EVIDENCE)
                // This sealed D3 case intrinsically has no lines and no final-earning amount.
                return LoyaltyEarningPlan.Final(LoyaltyEarningOutcomeKind.CHECKOUT_EVIDENCE_UNAVAILABLE, witness,
                    checkout.snapshotOrderId, evidence.snapshot.hash)
            }
            is LoyaltyEarningEvidence.Available -> {
                val snapshot = evidence.snapshot
                if (!valid(snapshot, witness.total)) return reconcile(LoyaltyEarningReconciliationReason.INVALID_EVIDENCE)
                val gross = LoyaltyPolicyV1.earn(snapshot.finalEarning)
                if (gross.value == 0L) return LoyaltyEarningPlan.Final(LoyaltyEarningOutcomeKind.ZERO_ELIGIBLE_EARNING,
                    witness, checkout.snapshotOrderId, snapshot.hash)
                // Compare full precision above; only then floor acceptance. Source application time never starts the lifetime.
                val accepted = observedAt.truncatedTo(ChronoUnit.SECONDS)
                val expires = try { accepted.plusSeconds(31_536_000) } catch (_: DateTimeException) {
                    return reconcile(LoyaltyEarningReconciliationReason.LIFETIME_OVERFLOW)
                }
                val recovered = minOf(gross.value, recovery.value)
                return LoyaltyEarningPlan.Final(LoyaltyEarningOutcomeKind.CREDITED, witness, checkout.snapshotOrderId, snapshot.hash,
                    gross, requireNotNull(LoyaltyPoints.of(recovered)), requireNotNull(LoyaltyPoints.of(gross.value - recovered)), accepted, expires)
            }
        }
    }

    private fun valid(snapshot: LoyaltyFinalEvidence, total: LoyaltyMinorUnits): Boolean {
        // D3 starts snapshots at revision zero; LoyaltyEvidenceRevision already rejects invalid wire values.
        if (snapshot.policy != LoyaltyPolicyId.V1 || snapshot.total != total || snapshot.lines.isEmpty() ||
            snapshot.lines.map { it.orderItemId }.toSet().size != snapshot.lines.size ||
            snapshot.lines.map { it.evidence.cart.cartItemId }.toSet().size != snapshot.lines.size) return false
        if (snapshot.lines.any { line ->
                val frozen = line.evidence
                line.orderItemId <= 0 ||
                    LoyaltyCheckedMoney.subtract(frozen.eligiblePreRedemption, line.allocatedDiscount) != line.finalEarning ||
                    LoyaltyCheckedMoney.subtract(frozen.grossLineBeforeLoyalty, line.allocatedDiscount) != line.payable ||
                    LoyaltyCheckedMoney.sum(listOf(frozen.merchandiseExcludingTax, frozen.excludedTax)) != frozen.grossLineBeforeLoyalty
            }) return false
        return LoyaltyCheckedMoney.sum(snapshot.lines.map { it.finalEarning }) == snapshot.finalEarning &&
            LoyaltyCheckedMoney.sum(snapshot.lines.map { it.payable }) == snapshot.netSubtotal &&
            LoyaltyCheckedMoney.sum(listOf(snapshot.netSubtotal, snapshot.shipping)) == snapshot.total
    }
}
