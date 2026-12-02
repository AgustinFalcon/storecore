package com.storecore.schema

import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test
import java.util.UUID

class LoyaltyTerminalSettleAuditClosureTest {
    @Test fun `receipt without audit and audit without receipt fail at commit`() = LoyaltyTerminalSettleSupport.withDatabase { pg, db ->
        LoyaltyTerminalSettleSupport.migration(pg).migrate()
        val bound = LoyaltyTerminalSettleSupport.bound(db)
        assertEquals("23514", LoyaltyTerminalSettleSupport.commitSqlState(db) { tx ->
            val command = UUID.randomUUID()
            tx.update("INSERT INTO loyalty_command_bindings(command_id,realm,actor_id,operation,aggregate_type,aggregate_ref,request_hash) VALUES (?,'SYSTEM',1,'TERMINAL_SETTLE','ORDER',?,?)", command, bound.order.toString(), "a".repeat(64))
            tx.update("""INSERT INTO loyalty_terminal_settlement_receipts_e30(
              command_id,order_id,reservation_id,request_kind,request_hash,observation_hash,outcome,rejection,request_json,result_json,recorded_at)
              VALUES (?,?,?,'BOUND_SETTLEMENT',?,?, 'REJECTED','STALE_OBSERVATION','{}'::jsonb,'{}'::jsonb,clock_timestamp())""",
                command, bound.order, bound.reservation, "a".repeat(64), "a".repeat(64))
        })
        val obs = LoyaltyTerminalSettleSupport.observationHash(db, bound.order, bound.reservation)
        LoyaltyTerminalSettleSupport.settle(db, LoyaltyTerminalSettleSupport.settlementRequest(bound, UUID.randomUUID(), "NO_APPLICATION", null, obs))
        assertEquals(1, db.queryForObject("SELECT count(*) FROM loyalty_terminal_settlement_audit_e30", Int::class.java))
    }
}
