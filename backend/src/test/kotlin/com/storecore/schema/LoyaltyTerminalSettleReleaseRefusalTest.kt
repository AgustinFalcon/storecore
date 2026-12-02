package com.storecore.schema

import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test
import java.util.UUID

class LoyaltyTerminalSettleReleaseRefusalTest {
    @Test fun `release refuses while recover search is in flight`() = refuseWhile(attemptState = "RECOVERY_REQUIRED", error = "RECOVER_SEARCH_IN_FLIGHT")

    @Test fun `release refuses while a sibling attempt is quarantined`() = refuseWhile(attemptState = "QUARANTINED", error = "quarantine")

    @Test fun `release refuses while a sibling attempt is recoverable without recover marker`() = refuseWhile(attemptState = "RECOVERY_REQUIRED", error = "OTHER_RECOVERY")

    private fun refuseWhile(attemptState: String, error: String) = LoyaltyTerminalSettleSupport.withDatabase { pg, db ->
        LoyaltyTerminalSettleSupport.migration(pg).migrate()
        val bound = LoyaltyTerminalSettleSupport.bound(db)
        val app = LoyaltyTerminalSettleSupport.unpaidApplication(db, bound)
        db.update(
            "INSERT INTO mp_checkout_attempts(order_id,payment_id,attempt_no,external_reference,idempotency_key,request_hash,amount,currency,snapshot,state,error_sanitized) VALUES (?,?,2,?,?,?,89410.03,'ARS','{}',?,?)",
            bound.order, bound.payment, UUID.randomUUID().toString(), UUID.randomUUID(), "d".repeat(64), attemptState, error,
        )
        val obs = LoyaltyTerminalSettleSupport.observationHash(db, bound.order, bound.reservation)
        val result = LoyaltyTerminalSettleSupport.settle(db, LoyaltyTerminalSettleSupport.settlementRequest(bound, UUID.randomUUID(), "APPLICATION", app, obs))
        assertTrue(result.contains("PAYMENT_IN_FLIGHT") || result.contains("RECONCILIATION"), result.take(500))
        assertEquals(0, db.queryForObject("SELECT count(*) FROM loyalty_unpaid_retry_fences WHERE order_id=?", Int::class.java, bound.order))
        assertEquals(600L, db.queryForObject("SELECT held FROM loyalty_lot_partitions WHERE lot_id=?", Long::class.java, bound.lot))
        assertEquals(0, db.queryForObject("SELECT count(*) FROM loyalty_ledger WHERE movement='REDEEM'", Int::class.java))
        val state = db.queryForObject("SELECT state FROM loyalty_reservation_states WHERE reservation_id=?", String::class.java, bound.reservation)
        assertTrue(state == "PAYMENT_PENDING" || state == "RECONCILIATION_REQUIRED", state)
    }
}
