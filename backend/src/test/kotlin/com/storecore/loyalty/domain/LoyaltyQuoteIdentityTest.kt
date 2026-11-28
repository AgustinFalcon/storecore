package com.storecore.loyalty.domain

import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test

class LoyaltyQuoteIdentityTest {
    @Test fun `fingerprint and historical numeric identity remain distinct`() {
        val fingerprint = LoyaltyQuoteIdentity.fromWire(null, "a".repeat(64)) as LoyaltyQuoteIdentity.Fingerprint
        assertEquals("a".repeat(64), fingerprint.fingerprint.value)
        assertNull(fingerprint.historicalNumericRevision)
        val legacy = LoyaltyQuoteIdentity.fromWire("9223372036854775807", null) as LoyaltyQuoteIdentity.LegacyNumeric
        assertEquals(Long.MAX_VALUE, legacy.revision.value)
        val historicalD2 = LoyaltyQuoteIdentity.fromWire("0", "b".repeat(64)) as LoyaltyQuoteIdentity.Fingerprint
        assertEquals(0L, historicalD2.historicalNumericRevision!!.value)
        listOf(null to null, "01" to null, null to "A".repeat(64), "-1" to "a".repeat(64)).forEach {
            assertSame(LoyaltyQuoteIdentity.Unknown, LoyaltyQuoteIdentity.fromWire(it.first, it.second))
        }
    }
}
