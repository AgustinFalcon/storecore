package com.storecore.loyalty.application

import com.storecore.loyalty.domain.*
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test
import java.time.Instant
import java.util.UUID

class LoyaltyProjectionCheckoutTranslatorTest {
    private val cart = requireNotNull(CartFingerprint.fromWire("a".repeat(64)))
    private val revision = requireNotNull(LoyaltyEvidenceRevision.fromWire("0"))
    private val reason = LoyaltyEvidenceUnavailableReason.MISSING_PROFILE
    private val frozen = LoyaltyUnavailableEarningSnapshot.create(cart, revision, reason)
    private fun row() = LoyaltyPersistedProjectionCheckout("1", "2", "3", LoyaltyPolicyId.V1.wire,
        LoyaltyCheckoutAvailability.UNAVAILABLE.wire, cart.value, "0", frozen.hash.value,
        reason.wire, null, null, null, "100", "0", "100", "0", null, emptyList())

    @Test fun `recognized unavailable reconstructs canonical revision zero snapshot`() {
        val result = LoyaltyProjectionCheckoutTranslator.fromWire(row(), emptyList())
        assertTrue(result is LoyaltyProjectionCheckoutRead.Available)
        val evidence = (result as LoyaltyProjectionCheckoutRead.Available).checkout.evidence as LoyaltyEarningEvidence.Unavailable
        assertEquals(frozen.hash, evidence.snapshot.hash)
    }
    @Test fun `unknown reason forged hash lines or redemption identity fail closed`() {
        for (input in listOf(row().copy(unavailableReason = "future"), row().copy(snapshotHash = "b".repeat(64)),
            row().copy(reservationId = "reservation"), row().copy(finalEarningMinor = "0"),
            row().copy(availability = LoyaltyCheckoutAvailability.AVAILABLE.wire))) {
            assertSame(LoyaltyProjectionCheckoutRead.Unknown, LoyaltyProjectionCheckoutTranslator.fromWire(input, emptyList()))
        }
    }

    @Test fun `available reconstructs exact historical profile and rejects tampered components`() {
        fun minor(n: Long) = requireNotNull(LoyaltyMinorUnits.fromWire(n.toString()))
        val profile = LoyaltyPriceProfile(7, 8, requireNotNull(LoyaltyEvidenceRevision.fromWire("1")),
            LoyaltyEvidenceCurrency.ARS, minor(120000), minor(100000), minor(20000), LoyaltyItemClassification.STANDARD,
            LoyaltyEvidenceKind.MERCHANT_ACCOUNTANT_PROFILE, "historical", UUID(1, 2), Instant.EPOCH)
        val line = LoyaltyPersistedProjectionLine("11", "12", "8", "7", "1", "1", "120000", "120000",
            LoyaltyDiscountState.NONE.wire, LoyaltyItemClassification.STANDARD.wire, "120000", "100000", "20000",
            "100000", "0", "120000", "100000", profile)
        val frozen = LoyaltyEarningEvidenceStep.freeze(cart, revision, listOf(LoyaltyEarningCandidate(11,
            LoyaltyCartLine(12, 8, 1, minor(120000), minor(120000), LoyaltyDiscountState.NONE), profile, profile.revision)), minor(0)) as LoyaltyEarningEvidence.Available
        val input = row().copy(availability = LoyaltyCheckoutAvailability.AVAILABLE.wire, snapshotHash = frozen.snapshot.hash.value,
            unavailableReason = null, netSubtotalMinor = "120000", totalMinor = "120000", finalEarningMinor = "100000", lines = listOf(line))
        val items = listOf(LoyaltyPersistedProjectionOrderItem("11", "8", "1", "120000"))
        assertTrue(LoyaltyProjectionCheckoutTranslator.fromWire(input, items) is LoyaltyProjectionCheckoutRead.Available)
        for (bad in listOf(input.copy(lines = listOf(line.copy(merchandiseMinor = "99999"))),
            input.copy(lines = listOf(line.copy(profileRevision = "2"))), input.copy(snapshotHash = "b".repeat(64)),
            input.copy(lines = listOf(line.copy(allocatedDiscountMinor = "1"))))) {
            assertSame(LoyaltyProjectionCheckoutRead.Unknown, LoyaltyProjectionCheckoutTranslator.fromWire(bad, items))
        }
        assertSame(LoyaltyProjectionCheckoutRead.Unknown, LoyaltyProjectionCheckoutTranslator.fromWire(input, items + items))
    }
}
