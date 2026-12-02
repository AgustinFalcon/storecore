package com.storecore.schema

import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test
import java.util.UUID

class LoyaltyTerminalSettleExactHistoryTest {
    @Test fun `applied transition uses full precision receipt and truncated history`() = LoyaltyTerminalSettleSupport.withDatabase { pg, db ->
        LoyaltyTerminalSettleSupport.migration(pg).migrate()
        val bound = LoyaltyTerminalSettleSupport.bound(db)
        val obs = LoyaltyTerminalSettleSupport.observationHash(db, bound.order, bound.reservation)
        LoyaltyTerminalSettleSupport.settle(db, LoyaltyTerminalSettleSupport.settlementRequest(bound, UUID.randomUUID(), "NO_APPLICATION", null, obs))
        val receiptAt = db.queryForObject("SELECT recorded_at FROM loyalty_terminal_settlement_receipts_e30", java.sql.Timestamp::class.java)!!
        val historyAt = db.queryForObject("SELECT recorded_at FROM loyalty_reservation_history WHERE reservation_id=? AND revision=2", java.sql.Timestamp::class.java, bound.reservation)!!
        assertNotEquals(0, receiptAt.nanos)
        assertEquals(0, historyAt.nanos)
        assertEquals(historyAt.time / 1000, receiptAt.time / 1000)
    }
}
