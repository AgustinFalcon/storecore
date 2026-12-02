package com.storecore.commerce

import com.fasterxml.jackson.databind.ObjectMapper
import com.storecore.commerce.domain.OfficialPaidAmount
import com.storecore.commerce.infrastructure.mporders.OfficialOrderWireMapper
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class OfficialPaidAmountWireMapperTest {
    private val mapper = ObjectMapper()

    @Test
    fun `present null paid alias never becomes exact zero`() {
        val nullPrimary = mapper.readTree("""{"paid_amount":null,"total_paid_amount":0}""")
        assertEquals(OfficialPaidAmount.Invalid, OfficialOrderWireMapper.decodePaidAmount(nullPrimary))
        val nullAlternate = mapper.readTree("""{"paid_amount":0,"total_paid_amount":null}""")
        assertEquals(OfficialPaidAmount.Invalid, OfficialOrderWireMapper.decodePaidAmount(nullAlternate))
        val bothNull = mapper.readTree("""{"paid_amount":null,"total_paid_amount":null}""")
        assertEquals(OfficialPaidAmount.Invalid, OfficialOrderWireMapper.decodePaidAmount(bothNull))
        val missing = mapper.readTree("""{"total_amount":10}""")
        assertEquals(OfficialPaidAmount.Missing, OfficialOrderWireMapper.decodePaidAmount(missing))
        val zero = mapper.readTree("""{"paid_amount":0}""")
        assertTrue(OfficialOrderWireMapper.decodePaidAmount(zero).isExactZero())
    }
}
