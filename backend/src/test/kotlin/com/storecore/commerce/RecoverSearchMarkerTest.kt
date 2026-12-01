package com.storecore.commerce

import com.storecore.commerce.domain.RecoverSearchMarker
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test

class RecoverSearchMarkerTest {
    @Test
    fun `persisted marker translates to the closed in flight case`() {
        assertEquals(RecoverSearchMarker.IN_FLIGHT, RecoverSearchMarker.fromWire("RECOVER_SEARCH_IN_FLIGHT"))
        assertEquals("RECOVER_SEARCH_IN_FLIGHT", RecoverSearchMarker.IN_FLIGHT.wire)
    }

    @Test
    fun `absent marker is none and any other text is unknown`() {
        assertEquals(RecoverSearchMarker.NONE, RecoverSearchMarker.fromWire(null))
        assertEquals(RecoverSearchMarker.UNKNOWN, RecoverSearchMarker.fromWire("RECOVER_SEARCH_IN_FLIGHT "))
        assertEquals(RecoverSearchMarker.UNKNOWN, RecoverSearchMarker.fromWire("provider said: boom"))
        assertNull(RecoverSearchMarker.NONE.wire)
    }
}
