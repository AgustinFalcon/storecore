package com.storecore.loyalty.domain

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.time.Instant
import kotlin.reflect.KVisibility

class LoyaltyTerminalAuthoritySealTest {
    private val observedAt = Instant.parse("2026-11-28T12:00:00Z")
    private val total = requireNotNull(LoyaltyMinorUnits.fromWire("200000"))

    @Test fun `authority reasons list only the reason the policy emits`() {
        assertEquals(listOf(LoyaltyTerminalAuthorityReason.NO_APPLICATION), LoyaltyTerminalAuthorityReason.entries)
    }

    @Test fun `only the policy can construct pending authority`() {
        val constructor = LoyaltyTerminalAuthority.Pending::class.constructors.single()
        assertSame(KVisibility.INTERNAL, constructor.visibility)
    }

    @Test fun `policy emits pending for an order without any application and nothing else`() {
        val authority = LoyaltyTerminalAuthorityPolicy.assess(1, 2, total, LoyaltyEvidenceCurrency.ARS,
            emptyList(), emptyList(), emptyList(), emptyList(), unresolvedIncident = false, fundedReversal = false, observedAt = observedAt)
        val pending = authority as LoyaltyTerminalAuthority.Pending
        assertSame(LoyaltyTerminalAuthorityReason.NO_APPLICATION, pending.reason)
        assertTrue(authority !is LoyaltyTerminalAuthority.Accredited && authority !is LoyaltyTerminalAuthority.VerifiedUnpaid)
    }
}
