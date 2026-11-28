package com.storecore.commerce.infrastructure

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.CsvSource
import org.springframework.dao.DataIntegrityViolationException
import java.sql.SQLException

class LoyaltyCheckoutPrepareRejectionTest {
    @ParameterizedTest
    @CsvSource(
        "LOYALTY_RESERVATION_EXPIRED,RESERVATION_EXPIRED,true",
        "LOYALTY_RESERVATION_CONFLICT,RESERVATION_CONFLICT,true",
        "LOYALTY_QUOTE_CHANGED,QUOTE_CHANGED,true",
        "LOYALTY_ALLOCATION_DRIFT,UNKNOWN,false",
    )
    fun `translates only the closed recoverable rejection set`(wire: String, expected: LoyaltyCheckoutPrepareRejection, recoverable: Boolean) {
        val failure = DataIntegrityViolationException("boundary", SQLException("ERROR: $wire", "23514"))
        val translated = LoyaltyCheckoutPrepareRejection.from(failure)
        assertEquals(expected, translated)
        assertEquals(recoverable, translated.contextChanged)
    }

    @ParameterizedTest
    @CsvSource("22023,LOYALTY_RESERVATION_EXPIRED", "23514,LOYALTY_RESERVATION_EXPIRED detail")
    fun `fails closed for another sql state or non canonical message`(state: String, message: String) {
        val translated = LoyaltyCheckoutPrepareRejection.from(SQLException("ERROR: $message", state))
        assertEquals(LoyaltyCheckoutPrepareRejection.UNKNOWN, translated)
    }
}
