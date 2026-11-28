package com.storecore.loyalty.infrastructure
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test
import java.io.ByteArrayInputStream
class PriceProfileHttpTranslatorTest {
 private val body = """{"expectedProfileRevision":"0","currency":"ARS","grossUnitMinor":"10000","merchandiseExcludingTaxUnitMinor":"8264","excludedTaxUnitMinor":"1736","classification":"STANDARD","evidenceKind":"MERCHANT_ACCOUNTANT_PROFILE","sourceReference":"contador-2026-11"}"""
 private fun parse(value: String) = PriceProfileHttpTranslator().translate("application/json", ByteArrayInputStream(value.toByteArray()))
 @Test fun `profile hash matches approved vector`() { assertEquals("69ab8f9c94736a0131532a7705e8b81bf391529e253fd07afb9e384b58334a19", parse(body).hash(99).value) }
 @Test fun `exact bounded canonical request rejects ambiguity`() {
  val overlongAfterTrim = " ".repeat(120) + "contador-2026-11"
  assertNotNull(parse(body.padEnd(8192, ' ')))
  for (bad in listOf(body.padEnd(8193,' '),body+"{}",body.replace("\"0\"","\"00\""),body.replace("\"0\"","0"),body.replace("STANDARD","future"),body.replace("contador-2026-11"," contador-2026-11 "),body.replace("contador-2026-11",overlongAfterTrim),body.replace("contador-2026-11","\\u0001"),body.replace("\"currency\":","\"currency\":\"ARS\",\"currency\":"),body.replace("1736","1737"))) assertThrows(InvalidPriceProfileRequest::class.java) { parse(bad) }
  assertThrows(InvalidPriceProfileRequest::class.java) { PriceProfileHttpTranslator().translate("application/json",ByteArrayInputStream(byteArrayOf(0xc3.toByte(),0x28))) }
  assertThrows(PriceProfileUnsupportedMedia::class.java) { PriceProfileHttpTranslator().translate("text/plain",ByteArrayInputStream(body.toByteArray())) }
 }
}
