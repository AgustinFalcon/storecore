package com.storecore.loyalty.infrastructure

import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test
import java.io.ByteArrayInputStream

class CustomerLoyaltyHttpTranslatorTest {
    private val key = "11111111-1111-1111-1111-111111111111"
    @Test fun `quote input is exact bounded and hashed with approved vector`() {
        val translator = CustomerLoyaltyHttpTranslator()
        val body = """{"cartFingerprint":"${"a".repeat(64)}","expectedWalletRevision":"7","points":"100"}"""
        val quote = translator.quote(key, "application/json", ByteArrayInputStream(body.toByteArray()))
        assertEquals("274869b0b16520c3a34e4ba0ef5554353c67bd15caa227a7aa9d417f6c3e6495", quote.hash(42).value)
        val exact=body+" ".repeat(8192-body.toByteArray().size)
        assertEquals(100L,translator.quote(key,"application/json",ByteArrayInputStream(exact.toByteArray())).points.value)
        assertThrows(InvalidCustomerLoyaltyRequest::class.java) { translator.quote(key,"application/json",ByteArrayInputStream((exact+" ").toByteArray())) }
        assertThrows(InvalidCustomerLoyaltyRequest::class.java) { translator.quote(key,"application/json",ByteArrayInputStream(body.toByteArray()+byteArrayOf(0xc3.toByte(),0x28))) }
        assertThrows(InvalidCustomerLoyaltyRequest::class.java) { translator.quote(key,"application/json",ByteArrayInputStream(body.replaceFirst("{","{\"points\":\"100\",").toByteArray())) }
        assertThrows(CustomerLoyaltyUnsupportedMedia::class.java) { translator.quote(key,"text/plain",ByteArrayInputStream(body.toByteArray())) }
        for (bad in listOf(body.replace("\"7\"", "7"), body.replace("\"100\"", "\"0\""), body + " {}", body.dropLast(1)+",\"actor\":\"1\"}", body+" ".repeat(8193)))
            assertThrows(InvalidCustomerLoyaltyRequest::class.java) { translator.quote(key,"application/json", ByteArrayInputStream(bad.toByteArray())) }
    }
    @Test fun `cancel wire operation translates once and pins versioned hash`() {
        val translator = CustomerLoyaltyHttpTranslator()
        val cancel = translator.cancel(key,key,"application/json", ByteArrayInputStream("""{"operation":"CANCEL","expectedReservationRevision":"3"}""".toByteArray()))
        assertEquals("160961b98be37f0b402d856ea8a71ece85b632577007e7bb5611da9e606a6569", cancel.hash.value)
        assertThrows(InvalidCustomerLoyaltyRequest::class.java) { translator.cancel(key,key,"application/json", ByteArrayInputStream("""{"operation":"EXPIRE","expectedReservationRevision":"3"}""".toByteArray())) }
    }
}
