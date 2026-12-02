package com.storecore.schema

import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test
import java.util.UUID

class LoyaltyTerminalSettleTerminalProbeTest {
    @Test fun `fresh commands against committed reservation are refused`() = LoyaltyTerminalSettleSupport.withDatabase { pg, db ->
        LoyaltyTerminalSettleSupport.migration(pg).migrate()
        val bound = LoyaltyTerminalSettleSupport.bound(db)
        val app = LoyaltyTerminalSettleSupport.accreditedApplication(db, bound)
        val obs = LoyaltyTerminalSettleSupport.observationHash(db, bound.order, bound.reservation)
        val command = UUID.randomUUID()
        val req = LoyaltyTerminalSettleSupport.settlementRequest(bound, command, "APPLICATION", app, obs)
        LoyaltyTerminalSettleSupport.settle(db, req)
        // exact replay ok
        LoyaltyTerminalSettleSupport.settle(db, req)
        val fresh = LoyaltyTerminalSettleSupport.settlementRequest(bound, UUID.randomUUID(), "APPLICATION", app, obs)
        assertEquals("22023", LoyaltyTerminalSettleSupport.settleSqlState(db, fresh))
        assertEquals(1, db.queryForObject("SELECT count(*) FROM loyalty_terminal_settlement_receipts_e30 WHERE reservation_id=?", Int::class.java, bound.reservation))
    }
}
