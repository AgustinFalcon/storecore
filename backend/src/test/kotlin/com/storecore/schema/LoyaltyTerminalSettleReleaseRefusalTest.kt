package com.storecore.schema

import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test
import java.util.UUID

class LoyaltyTerminalSettleReleaseRefusalTest {
    @Test fun `release refuses while recover search is in flight`() = LoyaltyTerminalSettleSupport.withDatabase { pg, db ->
        LoyaltyTerminalSettleSupport.migration(pg).migrate()
        val bound = LoyaltyTerminalSettleSupport.bound(db)
        val app = LoyaltyTerminalSettleSupport.unpaidApplication(db, bound)
        // Add in-flight recover marker attempt sharing payment
        db.update("INSERT INTO mp_checkout_attempts(order_id,payment_id,attempt_no,external_reference,idempotency_key,request_hash,amount,currency,snapshot,state,error_sanitized) VALUES (?,?,2,?,?,?,89410.03,'ARS','{}','RECOVERY_REQUIRED','RECOVER_SEARCH_IN_FLIGHT')",
            bound.order, bound.payment, UUID.randomUUID().toString(), UUID.randomUUID(), "d".repeat(64))
        val obs = LoyaltyTerminalSettleSupport.observationHash(db, bound.order, bound.reservation)
        val result = LoyaltyTerminalSettleSupport.settle(db, LoyaltyTerminalSettleSupport.settlementRequest(bound, UUID.randomUUID(), "APPLICATION", app, obs))
        assertTrue(result.contains("PAYMENT_IN_FLIGHT") || result.contains("RECONCILIATION"))
        assertEquals(0, db.queryForObject("SELECT count(*) FROM loyalty_unpaid_retry_fences WHERE order_id=?", Int::class.java, bound.order))
        assertEquals(0L, db.queryForObject("SELECT redeemed+expired FROM loyalty_lot_partitions WHERE lot_id=?", Long::class.java, bound.lot)!! - 0L)
        assertEquals(600L, db.queryForObject("SELECT held FROM loyalty_lot_partitions WHERE lot_id=?", Long::class.java, bound.lot))
    }
}
