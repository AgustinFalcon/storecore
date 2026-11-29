package com.storecore.loyalty.domain

import com.storecore.loyalty.application.*
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test
import java.time.Instant
import java.util.UUID

class LoyaltyTerminalPlanningTest {
    private val now = Instant.parse("2026-11-28T12:00:00.900Z")
    private val second = Instant.parse("2026-11-28T12:00:00Z")
    private fun points(n: Long) = requireNotNull(LoyaltyPoints.fromWire(n.toString()))
    private fun minor(n: Long) = requireNotNull(LoyaltyMinorUnits.fromWire(n.toString()))
    private fun revision(n: Long) = requireNotNull(LoyaltyRevision.fromWire(n.toString()))
    private fun authority(unpaid: Boolean = false): LoyaltyTerminalAuthority = LoyaltyTerminalAuthorityTranslator.fromWire(
        LoyaltyPersistedTerminalInput("1", "2", "200000", "ARS",
            listOf(LoyaltyPersistedTerminalApplication("3", "4", "5", "1", "provider", if (unpaid) "PAYMENT_REJECTED" else "PAYMENT_ACCREDITED", if (unpaid) "0" else "200000", "ARS", now.minusNanos(1))),
            listOf(LoyaltyPersistedTerminalInbox("4", "provider", "provider", "PROCESSABLE")),
            listOf(LoyaltyPersistedTerminalAttempt("5", "1", "6", "provider", if (unpaid) "TERMINAL_UNPAID_VERIFIED" else "ACCREDITED", "200000", "ARS")),
            listOf(LoyaltyPersistedTerminalPayment("6", "1", if (unpaid) "REJECTED" else "APPROVED", "200000", "ARS")), false, false), now)
    private val fingerprint = requireNotNull(CartFingerprint.fromWire("a".repeat(64)))
    private val evidenceRevision = requireNotNull(LoyaltyEvidenceRevision.fromWire("1"))
    private fun evidence(classification: LoyaltyItemClassification = LoyaltyItemClassification.STANDARD,
                         snapshotRevision: LoyaltyEvidenceRevision = evidenceRevision): LoyaltyTerminalCheckoutEvidence {
        val profile = LoyaltyPriceProfile(1, 10, evidenceRevision, LoyaltyEvidenceCurrency.ARS, minor(200000), minor(200000), minor(0),
            classification, LoyaltyEvidenceKind.MERCHANT_ACCOUNTANT_PROFILE, "profile", UUID(1, 1), Instant.EPOCH)
        val cart = LoyaltyCartLine(1, 10, 1, minor(200000), minor(200000), LoyaltyDiscountState.NONE)
        val frozen = LoyaltyEarningEvidenceStep.freeze(fingerprint, snapshotRevision,
            listOf(LoyaltyEarningCandidate(1, cart, profile, evidenceRevision)), minor(0))
        return LoyaltyTerminalCheckoutEvidence(1, 2, 1, 6, LoyaltyPolicyId.V1, frozen)
    }
    private fun reservation(state: LoyaltyReservationState = LoyaltyReservationState.PAYMENT_PENDING) = requireNotNull(LoyaltyReservationAggregate.create(
        UUID(2, 2), 10, 2, LoyaltyQuoteIdentity.fromWire("1", fingerprint.value), revision(4), revision(if (state == LoyaltyReservationState.PAYMENT_PENDING) 1 else 2), LoyaltyPolicyId.V1,
        state, points(3), requireNotNull(LoyaltyReservationWindow.create(second.minusSeconds(1000))),
        listOf(requireNotNull(LoyaltyReservationAllocation.create(1, 9, points(3)))), second))
    private fun boundEvidence(snapshotRevision: LoyaltyEvidenceRevision = evidenceRevision): LoyaltyTerminalCheckoutEvidence {
        val profile = LoyaltyPriceProfile(1, 10, evidenceRevision, LoyaltyEvidenceCurrency.ARS, minor(200300), minor(200300), minor(0),
            LoyaltyItemClassification.STANDARD, LoyaltyEvidenceKind.MERCHANT_ACCOUNTANT_PROFILE, "profile", UUID(1, 1), Instant.EPOCH)
        val cart = LoyaltyCartLine(1, 10, 1, minor(200300), minor(200300), LoyaltyDiscountState.NONE)
        val frozen = (LoyaltyEvidenceAdmissionStep.admit(cart, profile, evidenceRevision, LoyaltyEvidencePurpose.REDEMPTION)
            as LoyaltyEvidenceAdmission.Available).snapshot
        val quote = (LoyaltyQuoteEvidenceStep.freeze(fingerprint, snapshotRevision, listOf(frozen), points(3), points(3))
            as LoyaltyEvidenceAdmission.Available).snapshot
        val final = (LoyaltyFinalEvidenceStep.bind(quote, fingerprint, listOf(LoyaltyOrderItemCorrelation(1, frozen)), minor(0))
            as LoyaltyEvidenceAdmission.Available).snapshot
        return LoyaltyTerminalCheckoutEvidence(1, 2, 1, 6, LoyaltyPolicyId.V1, LoyaltyEarningEvidence.Available(final),
            LoyaltyTerminalCheckoutOrigin.Bound(UUID(2, 2), quote))
    }
    private fun lot() = requireNotNull(LoyaltyLot.create(9, second.minusSeconds(31_536_000), points(3), points(0), points(3), points(0), points(0), points(0)))
    private fun settle(authority: LoyaltyTerminalAuthority, state: LoyaltyReservationState = LoyaltyReservationState.PAYMENT_PENDING,
                       wallet: LoyaltyRevision = revision(4), checkout: LoyaltyTerminalCheckoutEvidence? = boundEvidence()) =
        LoyaltyTerminalSettlementPlanner.plan(reservation(state), 1, 6, authority, checkout, listOf(lot()), wallet, points(0), now)

    @Test fun `positive earning starts lifetime at first acceptance second with recovery before issuance`() {
        val plan = LoyaltyEarningOutcomePlanner.plan(authority(), evidence(), points(1), now) as LoyaltyEarningPlan.Final
        assertSame(LoyaltyEarningOutcomeKind.CREDITED, plan.kind)
        assertEquals(2L, plan.grossPoints!!.value)
        assertEquals(1L, plan.recoveryApplied!!.value)
        assertEquals(1L, plan.lotIssued!!.value)
        assertEquals(second, plan.acceptedAt)
        assertEquals(second.plusSeconds(31_536_000), plan.expiresAt)
    }
    @Test fun `zero and frozen unavailable are final outcomes without source ledger or lot`() {
        val zero = LoyaltyEarningOutcomePlanner.plan(authority(), evidence(LoyaltyItemClassification.OUTLET), points(0), now) as LoyaltyEarningPlan.Final
        assertSame(LoyaltyEarningOutcomeKind.ZERO_ELIGIBLE_EARNING, zero.kind)
        assertNull(zero.grossPoints)
        assertNull(zero.acceptedAt)
        val unavailable = evidence().copy(evidence = LoyaltyEarningEvidence.Unavailable(
            LoyaltyUnavailableEarningSnapshot.create(fingerprint, evidenceRevision, LoyaltyEvidenceUnavailableReason.MISSING_PROFILE)))
        val plan = LoyaltyEarningOutcomePlanner.plan(authority(), unavailable, points(0), now) as LoyaltyEarningPlan.Final
        assertSame(LoyaltyEarningOutcomeKind.CHECKOUT_EVIDENCE_UNAVAILABLE, plan.kind)
        assertNull(plan.grossPoints)
        assertNull(plan.expiresAt)
    }
    @Test fun `unpaid never earns and missing wrong binding or unknown policy never invent zero`() {
        assertSame(LoyaltyEarningPlan.NoAccreditation, LoyaltyEarningOutcomePlanner.plan(authority(true), null, points(0), now))
        for (snapshot in listOf(null, evidence().copy(customerId = 7), evidence().copy(paymentId = 7), evidence().copy(policy = LoyaltyPolicyId.UNKNOWN)))
            assertTrue(LoyaltyEarningOutcomePlanner.plan(authority(), snapshot, points(0), now) is LoyaltyEarningPlan.Reconciliation)
    }
    @Test fun `accreditation commits expired held lots and advances each revision once`() {
        val result = settle(authority()) as LoyaltyTerminalSettlement.Settled
        assertSame(LoyaltyReservationState.COMMITTED, result.state)
        assertEquals(2L, result.reservationRevision.value)
        assertEquals(5L, result.walletRevision.value)
        assertEquals(3L, result.lots.single().redeemed.value)
        assertEquals(0L, result.lots.single().expired.value)
        assertNotNull(result.earning)
        assertFalse(result.requiresPaymentFence)
    }
    @Test fun `verified unpaid releases due holds to expired and requires irreversible order fence`() {
        val result = settle(authority(true), checkout = null) as LoyaltyTerminalSettlement.Settled
        assertSame(LoyaltyReservationState.RELEASED, result.state)
        assertEquals(3L, result.lots.single().expired.value)
        assertNull(result.earning)
        assertTrue(result.requiresPaymentFence)
    }
    @Test fun `uncertainty transitions once and unchanged recheck does not advance revisions`() {
        val pending = LoyaltyTerminalAuthority.Pending(LoyaltyTerminalAuthorityReason.NO_APPLICATION)
        val initial = settle(pending) as LoyaltyTerminalSettlement.Reconciliation
        assertTrue(initial.transitionRequired)
        assertEquals(2L, initial.reservationRevision.value)
        assertEquals(4L, initial.walletRevision.value)
        val recheck = settle(pending, LoyaltyReservationState.RECONCILIATION_REQUIRED) as LoyaltyTerminalSettlement.Reconciliation
        assertFalse(recheck.transitionRequired)
        assertEquals(2L, recheck.reservationRevision.value)
    }
    @Test fun `incomplete earning or exhausted wallet revision cannot partially settle`() {
        assertTrue(settle(authority(), checkout = null) is LoyaltyTerminalSettlement.Reconciliation)
        assertTrue(settle(authority(), wallet = revision(Long.MAX_VALUE)) is LoyaltyTerminalSettlement.Rejected)
        val recheck = settle(authority(), LoyaltyReservationState.RECONCILIATION_REQUIRED) as LoyaltyTerminalSettlement.Settled
        assertEquals(3L, recheck.reservationRevision.value)
    }
    @Test fun `outcome wire is closed and unknown authority has no settlement intent`() {
        LoyaltyEarningOutcomeKind.entries.forEach { assertSame(it, LoyaltyEarningOutcomeKind.fromWire(it.wire)) }
        assertSame(LoyaltyEarningOutcomeKind.UNKNOWN, LoyaltyEarningOutcomeKind.fromWire("future"))
        assertTrue(settle(LoyaltyTerminalAuthority.Unknown) is LoyaltyTerminalSettlement.Rejected)
    }
    @Test fun `recovery can absorb the whole positive credit without inventing a zero outcome`() {
        val plan = LoyaltyEarningOutcomePlanner.plan(authority(), evidence(), points(100), now) as LoyaltyEarningPlan.Final
        assertSame(LoyaltyEarningOutcomeKind.CREDITED, plan.kind)
        assertEquals(2L, plan.recoveryApplied!!.value)
        assertEquals(0L, plan.lotIssued!!.value)
    }
    @Test fun `wrong bound order and incomplete held allocations reject the entire plan`() {
        assertTrue(LoyaltyTerminalSettlementPlanner.plan(reservation(), 99, 6, authority(), evidence(), listOf(lot()),
            revision(4), points(0), now) is LoyaltyTerminalSettlement.Rejected)
        assertTrue(LoyaltyTerminalSettlementPlanner.plan(reservation(), 1, 6, authority(), boundEvidence(), emptyList(),
            revision(4), points(0), now) is LoyaltyTerminalSettlement.Rejected)
    }
    @Test fun `earning rechecks full precision before flooring and fails closed on lifetime overflow`() {
        val future = LoyaltyEarningOutcomePlanner.plan(authority(), evidence(), points(0), now.minusNanos(2)) as LoyaltyEarningPlan.Reconciliation
        assertSame(LoyaltyEarningReconciliationReason.FUTURE_APPLICATION, future.reason)
        val overflow = LoyaltyEarningOutcomePlanner.plan(authority(), evidence(), points(0), Instant.MAX) as LoyaltyEarningPlan.Reconciliation
        assertSame(LoyaltyEarningReconciliationReason.LIFETIME_OVERFLOW, overflow.reason)
    }
    @Test fun `unpaid returns unexpired held units to free at fresh settlement time`() {
        val unexpired = requireNotNull(LoyaltyLot.create(9, second.minusSeconds(31_535_999), points(3), points(0), points(3), points(0), points(0), points(0)))
        val result = LoyaltyTerminalSettlementPlanner.plan(reservation(), 1, 6, authority(true), null, listOf(unexpired),
            revision(4), points(0), now) as LoyaltyTerminalSettlement.Settled
        assertEquals(3L, result.lots.single().free.value)
        assertEquals(0L, result.lots.single().expired.value)
    }
    @Test fun `accredited but incomplete earning reconciles once without settling held units`() {
        val initial = settle(authority(), checkout = null) as LoyaltyTerminalSettlement.Reconciliation
        assertSame(LoyaltyEarningReconciliationReason.INVALID_EVIDENCE, (initial.cause as LoyaltyTerminalReconciliationCause.Earning).reason)
        assertTrue(initial.transitionRequired)
        assertEquals(2L, initial.reservationRevision.value)
        assertEquals(4L, initial.walletRevision.value)
        val recheck = settle(authority(), LoyaltyReservationState.RECONCILIATION_REQUIRED, checkout = null) as LoyaltyTerminalSettlement.Reconciliation
        assertFalse(recheck.transitionRequired)
        assertEquals(2L, recheck.reservationRevision.value)
        assertEquals(4L, recheck.walletRevision.value)
        val wrongOwner = settle(authority(), checkout = evidence().copy(customerId = 99)) as LoyaltyTerminalSettlement.Reconciliation
        assertTrue(wrongOwner.transitionRequired)
    }
    @Test fun `unbound no redemption earning cannot commit a three point bound reservation`() {
        val initial = settle(authority(), checkout = evidence()) as LoyaltyTerminalSettlement.Reconciliation
        assertTrue(initial.transitionRequired)
        assertEquals(2L, initial.reservationRevision.value)
        assertEquals(4L, initial.walletRevision.value)
        val unchanged = settle(authority(), LoyaltyReservationState.RECONCILIATION_REQUIRED, checkout = evidence()) as LoyaltyTerminalSettlement.Reconciliation
        assertFalse(unchanged.transitionRequired)
        assertEquals(2L, unchanged.reservationRevision.value)
        assertEquals(4L, unchanged.walletRevision.value)
    }
    @Test fun `bound final evidence requires the exact reservation cart quote hash and quote revision`() {
        val checkout = boundEvidence()
        val origin = checkout.origin as LoyaltyTerminalCheckoutOrigin.Bound
        val snapshot = (checkout.evidence as LoyaltyEarningEvidence.Available).snapshot
        fun changed(cart: CartFingerprint = snapshot.cartFingerprint, quoteHash: LoyaltyFingerprint? = snapshot.quoteHash,
                    revision: LoyaltyEvidenceRevision = snapshot.revision) = checkout.copy(evidence = LoyaltyEarningEvidence.Available(
            LoyaltyFinalEvidence(cart, revision, quoteHash, snapshot.lines, snapshot.netSubtotal, snapshot.shipping, snapshot.total, snapshot.finalEarning)))
        listOf(
            checkout.copy(origin = LoyaltyTerminalCheckoutOrigin.Bound(UUID(99, 99), origin.quote)),
            checkout.copy(origin = LoyaltyTerminalCheckoutOrigin.Unbound),
            changed(cart = requireNotNull(CartFingerprint.fromWire("b".repeat(64)))),
            changed(quoteHash = null),
            changed(revision = requireNotNull(LoyaltyEvidenceRevision.fromWire("2"))),
        ).forEach { invalid ->
            val result = settle(authority(), checkout = invalid) as LoyaltyTerminalSettlement.Reconciliation
            assertSame(LoyaltyEarningReconciliationReason.INVALID_BOUND_EVIDENCE,
                (result.cause as LoyaltyTerminalReconciliationCause.Earning).reason)
            assertEquals(4L, result.walletRevision.value)
        }
    }
    @Test fun `claiming the correct bound quote cannot conceal zero allocated redemption discount`() {
        val checkout = boundEvidence()
        val origin = checkout.origin as LoyaltyTerminalCheckoutOrigin.Bound
        val unbound = (evidence().evidence as LoyaltyEarningEvidence.Available).snapshot
        val falselyBound = LoyaltyFinalEvidence(unbound.cartFingerprint, unbound.revision, origin.quote.hash,
            unbound.lines, unbound.netSubtotal, unbound.shipping, unbound.total, unbound.finalEarning)
        val result = settle(authority(), checkout = checkout.copy(evidence = LoyaltyEarningEvidence.Available(falselyBound)))
            as LoyaltyTerminalSettlement.Reconciliation
        assertSame(LoyaltyEarningReconciliationReason.INVALID_BOUND_EVIDENCE,
            (result.cause as LoyaltyTerminalReconciliationCause.Earning).reason)
        assertTrue(result.transitionRequired)
    }
    @Test fun `unknown checkout origin cannot produce an earning or bound settlement intent`() {
        val unknown = boundEvidence().copy(origin = LoyaltyTerminalCheckoutOrigin.Unknown)
        assertTrue(LoyaltyEarningOutcomePlanner.plan(authority(), unknown, points(0), now) is LoyaltyEarningPlan.Reconciliation)
        assertTrue(settle(authority(), checkout = unknown) is LoyaltyTerminalSettlement.Reconciliation)
    }
    @Test fun `legitimate unavailable unbound earning evidence cannot commit a bound reservation`() {
        val unavailable = evidence().copy(evidence = LoyaltyEarningEvidence.Unavailable(
            LoyaltyUnavailableEarningSnapshot.create(fingerprint, evidenceRevision, LoyaltyEvidenceUnavailableReason.MISSING_PROFILE)))
        val earning = LoyaltyEarningOutcomePlanner.plan(authority(), unavailable, points(0), now) as LoyaltyEarningPlan.Final
        assertSame(LoyaltyEarningOutcomeKind.CHECKOUT_EVIDENCE_UNAVAILABLE, earning.kind)
        val initial = settle(authority(), checkout = unavailable) as LoyaltyTerminalSettlement.Reconciliation
        assertSame(LoyaltyEarningReconciliationReason.INVALID_BOUND_EVIDENCE,
            (initial.cause as LoyaltyTerminalReconciliationCause.Earning).reason)
        assertTrue(initial.transitionRequired)
        assertEquals(2L, initial.reservationRevision.value)
        assertEquals(4L, initial.walletRevision.value)
        val unchanged = settle(authority(), LoyaltyReservationState.RECONCILIATION_REQUIRED, checkout = unavailable)
            as LoyaltyTerminalSettlement.Reconciliation
        assertFalse(unchanged.transitionRequired)
        assertEquals(2L, unchanged.reservationRevision.value)
        assertEquals(4L, unchanged.walletRevision.value)
    }
    @Test fun `D3 available initial snapshot revision zero retains positive profile revision and earns`() {
        val zero = requireNotNull(LoyaltyEvidenceRevision.fromWire("0"))
        val checkout = evidence(snapshotRevision = zero).copy(snapshotOrderId = 1)
        val snapshot = (checkout.evidence as LoyaltyEarningEvidence.Available).snapshot
        assertEquals(0L, snapshot.revision.value)
        assertEquals(1L, snapshot.lines.single().evidence.source.revision.value)
        val plan = LoyaltyEarningOutcomePlanner.plan(authority(), checkout, points(0), now) as LoyaltyEarningPlan.Final
        assertSame(LoyaltyEarningOutcomeKind.CREDITED, plan.kind)
        assertEquals(1L, plan.snapshotOrderId)
        assertEquals(2L, plan.grossPoints!!.value)
    }
    @Test fun `D3 unavailable initial snapshot revision zero is a final unavailable earning outcome`() {
        val zero = requireNotNull(LoyaltyEvidenceRevision.fromWire("0"))
        val checkout = evidence().copy(snapshotOrderId = 1, evidence = LoyaltyEarningEvidence.Unavailable(
            LoyaltyUnavailableEarningSnapshot.create(fingerprint, zero, LoyaltyEvidenceUnavailableReason.MISSING_PROFILE)))
        val plan = LoyaltyEarningOutcomePlanner.plan(authority(), checkout, points(0), now) as LoyaltyEarningPlan.Final
        assertSame(LoyaltyEarningOutcomeKind.CHECKOUT_EVIDENCE_UNAVAILABLE, plan.kind)
        assertEquals(1L, plan.snapshotOrderId)
        assertNull(plan.grossPoints)
    }
    @Test fun `D3 bound quote and final snapshot revision zero can commit exact held redemption`() {
        val zero = requireNotNull(LoyaltyEvidenceRevision.fromWire("0"))
        val result = settle(authority(), checkout = boundEvidence(zero).copy(snapshotOrderId = 1)) as LoyaltyTerminalSettlement.Settled
        assertSame(LoyaltyReservationState.COMMITTED, result.state)
        assertEquals(3L, result.lots.single().redeemed.value)
        assertEquals(1L, result.earning!!.snapshotOrderId)
    }
    @Test fun `order snapshot identity must equal its actual order key for every earning shape`() {
        val available = evidence().copy(snapshotOrderId = 1)
        val unavailable = available.copy(evidence = LoyaltyEarningEvidence.Unavailable(
            LoyaltyUnavailableEarningSnapshot.create(fingerprint, evidenceRevision, LoyaltyEvidenceUnavailableReason.MISSING_PROFILE)))
        for (checkout in listOf(available, unavailable)) {
            val valid = LoyaltyEarningOutcomePlanner.plan(authority(), checkout, points(0), now) as LoyaltyEarningPlan.Final
            assertEquals(1L, valid.snapshotOrderId)
            assertTrue(LoyaltyEarningOutcomePlanner.plan(authority(), checkout.copy(snapshotOrderId = 8), points(0), now)
                is LoyaltyEarningPlan.Reconciliation)
        }
    }
    @Test fun `zero snapshot revision does not admit invalid revision wire or unknown unavailable reason`() {
        listOf(null, "-1", "01", "UNKNOWN", "future").forEach { assertNull(LoyaltyEvidenceRevision.fromWire(it)) }
        val zero = requireNotNull(LoyaltyEvidenceRevision.fromWire("0"))
        val unknown = evidence().copy(snapshotOrderId = 1, evidence = LoyaltyEarningEvidence.Unavailable(
            LoyaltyUnavailableEarningSnapshot.create(fingerprint, zero, LoyaltyEvidenceUnavailableReason.fromWire("future"))))
        assertTrue(LoyaltyEarningOutcomePlanner.plan(authority(), unknown, points(0), now) is LoyaltyEarningPlan.Reconciliation)
    }
    @Test fun `bound unavailable snapshot reconciles in earning planner before settlement`() {
        val bound = boundEvidence()
        val unavailable = bound.copy(evidence = LoyaltyEarningEvidence.Unavailable(
            LoyaltyUnavailableEarningSnapshot.create(fingerprint, evidenceRevision, LoyaltyEvidenceUnavailableReason.MISSING_PROFILE)))
        val earning = LoyaltyEarningOutcomePlanner.plan(authority(), unavailable, points(0), now) as LoyaltyEarningPlan.Reconciliation
        assertSame(LoyaltyEarningReconciliationReason.INVALID_BOUND_EVIDENCE, earning.reason)
        val settlement = settle(authority(), checkout = unavailable) as LoyaltyTerminalSettlement.Reconciliation
        assertSame(LoyaltyEarningReconciliationReason.INVALID_BOUND_EVIDENCE,
            (settlement.cause as LoyaltyTerminalReconciliationCause.Earning).reason)
        assertEquals(4L, settlement.walletRevision.value)
    }
}
