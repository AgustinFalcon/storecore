package com.storecore.schema

import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test
import java.util.UUID

class LoyaltyTerminalSettleRecheckTest {
    @Test fun `initial uncertainty opens case and unchanged recheck returns UNCHANGED`() = LoyaltyTerminalSettleSupport.withDatabase { pg, db ->
        LoyaltyTerminalSettleSupport.migration(pg).migrate()
        val bound = LoyaltyTerminalSettleSupport.bound(db)
        val obs = LoyaltyTerminalSettleSupport.observationHash(db, bound.order, bound.reservation)
        val open = LoyaltyTerminalSettleSupport.settle(db, LoyaltyTerminalSettleSupport.settlementRequest(bound, UUID.randomUUID(), "NO_APPLICATION", null, obs))
        assertTrue(LoyaltyTerminalSettleSupport.wireContains(open, "result", "RECONCILIATION"), open.take(500))
        val caseId = db.queryForObject("SELECT id FROM loyalty_terminal_settlement_cases_e30 WHERE reservation_id=?", UUID::class.java, bound.reservation)!!
        val beforeWallet = db.queryForObject("SELECT revision FROM loyalty_wallets WHERE id=?", Long::class.java, bound.wallet)!!
        val unchanged = LoyaltyTerminalSettleSupport.settle(db, LoyaltyTerminalSettleSupport.recheckRequest(bound, UUID.randomUUID(), caseId, 1, "NO_APPLICATION", null, obs))
        assertTrue(LoyaltyTerminalSettleSupport.wireContains(unchanged, "rejection", "UNCHANGED"), unchanged.take(500))
        assertEquals(beforeWallet, db.queryForObject("SELECT revision FROM loyalty_wallets WHERE id=?", Long::class.java, bound.wallet))
        assertEquals(2, db.queryForObject("SELECT revision FROM loyalty_reservation_states WHERE reservation_id=?", Int::class.java, bound.reservation))
    }
}
