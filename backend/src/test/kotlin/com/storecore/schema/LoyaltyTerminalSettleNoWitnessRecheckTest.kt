package com.storecore.schema

import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test
import java.util.UUID

class LoyaltyTerminalSettleNoWitnessRecheckTest {
    @Test fun `no-application open and case-only recheck omit redeem and history claim`() = LoyaltyTerminalSettleSupport.withDatabase { pg, db ->
        LoyaltyTerminalSettleSupport.migration(pg).migrate()
        val bound = LoyaltyTerminalSettleSupport.bound(db)
        val obs1 = LoyaltyTerminalSettleSupport.observationHash(db, bound.order, bound.reservation)
        LoyaltyTerminalSettleSupport.settle(db, LoyaltyTerminalSettleSupport.settlementRequest(bound, UUID.randomUUID(), "NO_APPLICATION", null, obs1))
        assertEquals(0, db.queryForObject("SELECT count(*) FROM loyalty_terminal_authority_witnesses WHERE order_id=?", Int::class.java, bound.order))
        val caseId = db.queryForObject("SELECT id FROM loyalty_terminal_settlement_cases_e30 WHERE reservation_id=?", UUID::class.java, bound.reservation)!!
        // change observation by adding an attempt without application (contradictory / membership change)
        db.update("INSERT INTO mp_checkout_attempts(order_id,payment_id,attempt_no,external_reference,idempotency_key,request_hash,amount,currency,snapshot,state) VALUES (?,?,2,?,?,?,89410.03,'ARS','{}','CREATED')",
            bound.order, bound.payment, UUID.randomUUID().toString(), UUID.randomUUID(), "e".repeat(64))
        val obs2 = LoyaltyTerminalSettleSupport.observationHash(db, bound.order, bound.reservation)
        assertNotEquals(obs1, obs2)
        val beforeHistory = db.queryForObject("SELECT count(*) FROM loyalty_reservation_history WHERE reservation_id=?", Int::class.java, bound.reservation)!!
        LoyaltyTerminalSettleSupport.settle(db, LoyaltyTerminalSettleSupport.recheckRequest(bound, UUID.randomUUID(), caseId, 1, "NO_APPLICATION", null, obs2))
        assertEquals(beforeHistory, db.queryForObject("SELECT count(*) FROM loyalty_reservation_history WHERE reservation_id=?", Int::class.java, bound.reservation))
        assertEquals(2, db.queryForObject("SELECT revision FROM loyalty_terminal_settlement_cases_e30 WHERE id=?", Int::class.java, caseId))
        // Initial r1→r2 created one history claim; case-only recheck must not create another history claim.
        assertEquals(1, db.queryForObject("SELECT count(*) FROM loyalty_terminal_effect_claims_e30 WHERE reservation_id=? AND source_kind='RESERVATION_HISTORY'", Int::class.java, bound.reservation))
    }
}
