package com.storecore.schema

import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test
import java.util.UUID

class LoyaltyTerminalSettleReplayTest {
    @Test fun `exact replay returns immutable receipt and changed tuple conflicts`() = LoyaltyTerminalSettleSupport.withDatabase { pg, db ->
        LoyaltyTerminalSettleSupport.migration(pg).migrate()
        val bound = LoyaltyTerminalSettleSupport.bound(db)
        val obs = LoyaltyTerminalSettleSupport.observationHash(db, bound.order, bound.reservation)
        val command = UUID.randomUUID()
        val req = LoyaltyTerminalSettleSupport.settlementRequest(bound, command, "NO_APPLICATION", null, obs)
        val first = LoyaltyTerminalSettleSupport.settle(db, req)
        val second = LoyaltyTerminalSettleSupport.settle(db, req)
        assertEquals(first, second)
        assertEquals(1, db.queryForObject("SELECT count(*) FROM loyalty_terminal_settlement_receipts_e30 WHERE command_id=?", Int::class.java, command))
        val conflict = LoyaltyTerminalSettleSupport.settlementRequest(bound, command, "NO_APPLICATION", null, "b".repeat(64))
        assertEquals("23505", LoyaltyTerminalSettleSupport.settleSqlState(db, conflict))
    }
}
