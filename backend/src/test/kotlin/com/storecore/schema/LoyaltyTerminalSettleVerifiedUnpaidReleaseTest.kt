package com.storecore.schema

import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test
import java.util.UUID

class LoyaltyTerminalSettleVerifiedUnpaidReleaseTest {
    @Test fun `verified unpaid release frees holds and inserts fence`() = LoyaltyTerminalSettleSupport.withDatabase { pg, db ->
        LoyaltyTerminalSettleSupport.migration(pg).migrate()
        val bound = LoyaltyTerminalSettleSupport.bound(db)
        val app = LoyaltyTerminalSettleSupport.unpaidApplication(db, bound)
        val obs = LoyaltyTerminalSettleSupport.observationHash(db, bound.order, bound.reservation)
        val result = LoyaltyTerminalSettleSupport.settle(db, LoyaltyTerminalSettleSupport.settlementRequest(bound, UUID.randomUUID(), "APPLICATION", app, obs))
        assertTrue(LoyaltyTerminalSettleSupport.wireContains(result, "result", "RELEASED"), result.take(500))
        assertEquals("RELEASED", db.queryForObject("SELECT state FROM loyalty_reservation_states WHERE reservation_id=?", String::class.java, bound.reservation))
        assertEquals(1000L, db.queryForObject("SELECT free FROM loyalty_lot_partitions WHERE lot_id=?", Long::class.java, bound.lot))
        assertEquals(1, db.queryForObject("SELECT count(*) FROM loyalty_unpaid_retry_fences WHERE order_id=?", Int::class.java, bound.order))
        assertEquals(0, db.queryForObject("SELECT count(*) FROM loyalty_ledger WHERE movement='REDEEM'", Int::class.java))
    }
}
