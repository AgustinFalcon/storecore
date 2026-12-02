package com.storecore.schema

import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test
import java.util.UUID

class LoyaltyTerminalSettleAccreditedTest {
    @Test fun `accredited commit redeems held units and persists credited or zero earning`() = LoyaltyTerminalSettleSupport.withDatabase { pg, db ->
        LoyaltyTerminalSettleSupport.migration(pg).migrate()
        val bound = LoyaltyTerminalSettleSupport.bound(db)
        val app = LoyaltyTerminalSettleSupport.accreditedApplication(db, bound)
        val obs = LoyaltyTerminalSettleSupport.observationHash(db, bound.order, bound.reservation)
        val result = LoyaltyTerminalSettleSupport.settle(db, LoyaltyTerminalSettleSupport.settlementRequest(bound, UUID.randomUUID(), "APPLICATION", app, obs))
        assertTrue(LoyaltyTerminalSettleSupport.wireContains(result, "result", "COMMITTED"), result.take(500))
        assertEquals("COMMITTED", db.queryForObject("SELECT state FROM loyalty_reservation_states WHERE reservation_id=?", String::class.java, bound.reservation))
        assertEquals(600L, db.queryForObject("SELECT redeemed FROM loyalty_lot_partitions WHERE lot_id=?", Long::class.java, bound.lot))
        assertEquals(1, db.queryForObject("SELECT count(*) FROM loyalty_ledger WHERE movement='REDEEM'", Int::class.java))
        assertEquals(1, db.queryForObject("SELECT count(*) FROM loyalty_terminal_settlement_audit_e30", Int::class.java))
    }
}
