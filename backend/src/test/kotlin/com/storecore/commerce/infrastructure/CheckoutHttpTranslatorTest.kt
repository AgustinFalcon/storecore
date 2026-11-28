package com.storecore.commerce.infrastructure

import com.storecore.loyalty.domain.CheckoutLoyaltySelection
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test
import java.io.ByteArrayInputStream

class CheckoutHttpTranslatorTest {
    private val translator = CheckoutHttpTranslator()
    private val body = """{"idempotencyKey":"11111111-1111-4111-8111-111111111111","addressId":null,"currency":"ARS","deliveryMode":"PICKUP","deliveryConfigurationVersion":1,"cartRevision":"${"a".repeat(64)}","addressRevision":null,"loyaltyReservation":null}"""
    private fun decode(raw: String) = translator.translate("application/json", ByteArrayInputStream(raw.toByteArray()))

    @Test fun `explicit null is an actionable no loyalty choice but absence is invalid`() {
        assertSame(CheckoutLoyaltySelection.None, decode(body).loyaltySelection)
        assertThrows(InvalidCheckoutRequest::class.java) { decode(body.replace(",\"loyaltyReservation\":null", "")) }
    }
    @Test fun `canonical reservation preserves full signed Long revision without numeric coercion`() {
        val selection = """{"reservationId":"22222222-2222-4222-8222-222222222222","expectedReservationRevision":"9223372036854775807"}"""
        val result = decode(body.replace("\"loyaltyReservation\":null", "\"loyaltyReservation\":$selection"))
        assertEquals(Long.MAX_VALUE, (result.loyaltySelection as CheckoutLoyaltySelection.Reservation).expectedRevision.value)
        listOf("{}", "{\"reservationId\":null,\"expectedReservationRevision\":null}",
            selection.replace("9223372036854775807", "01"), selection.replace("\"9223372036854775807\"", "1"),
            selection.replace("22222222-2222-4222-8222-222222222222", "00000000-0000-0000-0000-000000000000"),
            selection.replace("9223372036854775807", "9223372036854775808")).forEach {
            assertThrows(InvalidCheckoutRequest::class.java) { decode(body.replace("\"loyaltyReservation\":null", "\"loyaltyReservation\":$it")) }
        }
    }
    @Test fun `body byte limit is enforced while reading with no content length`() {
        val exact = body + " ".repeat(8192 - body.toByteArray().size)
        assertSame(CheckoutLoyaltySelection.None, decode(exact).loyaltySelection)
        assertThrows(InvalidCheckoutRequest::class.java) { decode(exact + " ") }
    }
    @Test fun `duplicate extra trailing malformed and invalid UTF8 fail closed`() {
        listOf(body.replaceFirst("{", "{\"currency\":\"ARS\","), body.dropLast(1) + ",\"actorId\":\"1\"}",
            body + " {}", body.dropLast(1), body.replace("11111111-1111-4111-8111-111111111111", "11111111-1111-4111-8111-11111111111A"))
            .forEach { assertThrows(InvalidCheckoutRequest::class.java) { decode(it) } }
        assertThrows(InvalidCheckoutRequest::class.java) {
            translator.translate("application/json", ByteArrayInputStream(body.toByteArray() + byteArrayOf(0xc3.toByte(), 0x28)))
        }
        assertThrows(CheckoutUnsupportedMedia::class.java) { translator.translate("text/plain", ByteArrayInputStream(body.toByteArray())) }
    }
}
