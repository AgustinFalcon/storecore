package com.storecore.schema

import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test
import java.util.UUID

class LoyaltyTerminalSettleRollbackTest {
    @Test fun `closure violation rolls back e30 and financial rows without touching payments`() = LoyaltyTerminalSettleSupport.withDatabase { pg, db ->
        LoyaltyTerminalSettleSupport.migration(pg).migrate()
        val bound = LoyaltyTerminalSettleSupport.bound(db)
        val paymentStatus = db.queryForObject("SELECT status FROM payments WHERE id=?", String::class.java, bound.payment)
        assertEquals("23514", LoyaltyTerminalSettleSupport.commitSqlState(db) { tx ->
            // Fabricate receipt without audit
            val command = UUID.randomUUID()
            tx.update("INSERT INTO loyalty_command_bindings(command_id,realm,actor_id,operation,aggregate_type,aggregate_ref,request_hash) VALUES (?,'SYSTEM',1,'TERMINAL_SETTLE','ORDER',?,?)", command, bound.order.toString(), "a".repeat(64))
            tx.update("""INSERT INTO loyalty_terminal_settlement_receipts_e30(
              command_id,order_id,reservation_id,request_kind,request_hash,observation_hash,outcome,request_json,result_json,recorded_at)
              VALUES (?,?,?,'BOUND_SETTLEMENT',?,?, 'APPLIED','{}'::jsonb,'{}'::jsonb,clock_timestamp())""",
                command, bound.order, bound.reservation, "a".repeat(64), "a".repeat(64))
        })
        assertEquals(0, db.queryForObject("SELECT count(*) FROM loyalty_terminal_settlement_receipts_e30", Int::class.java))
        assertEquals(paymentStatus, db.queryForObject("SELECT status FROM payments WHERE id=?", String::class.java, bound.payment))
    }
}
