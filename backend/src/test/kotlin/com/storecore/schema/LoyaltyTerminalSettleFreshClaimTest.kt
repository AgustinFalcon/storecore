package com.storecore.schema

import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test
import java.util.UUID

class LoyaltyTerminalSettleFreshClaimTest {
    @Test fun `old history cannot be adopted by new e30 receipt without same-xid claim`() = LoyaltyTerminalSettleSupport.withDatabase { pg, db ->
        LoyaltyTerminalSettleSupport.migration(pg, "54").migrate()
        val bound = LoyaltyTerminalSettleSupport.bound(db)
        LoyaltyTerminalSettleSupport.inTx(db) { tx ->
            tx.update("UPDATE loyalty_reservation_states SET state='RECONCILIATION_REQUIRED',revision=2 WHERE reservation_id=?", bound.reservation)
            tx.update("INSERT INTO loyalty_reservation_history(reservation_id,wallet_id,revision,from_state,to_state,recorded_at) VALUES (?,?,2,'PAYMENT_PENDING','RECONCILIATION_REQUIRED','2026-11-28T00:00:00Z')", bound.reservation, bound.wallet)
        }
        LoyaltyTerminalSettleSupport.migration(pg).migrate()
        assertEquals("23514", LoyaltyTerminalSettleSupport.commitSqlState(db) { tx ->
            val command = UUID.randomUUID()
            tx.update("INSERT INTO loyalty_command_bindings(command_id,realm,actor_id,operation,aggregate_type,aggregate_ref,request_hash) VALUES (?,'SYSTEM',1,'TERMINAL_SETTLE','ORDER',?,?)", command, bound.order.toString(), "a".repeat(64))
            tx.update("""INSERT INTO loyalty_terminal_settlement_receipts_e30(
              command_id,order_id,reservation_id,request_kind,request_hash,observation_hash,outcome,request_json,result_json,
              before_state,before_revision,after_state,after_revision,transition_revision,recorded_at)
              VALUES (?,?,?,'BOUND_SETTLEMENT',?,?, 'APPLIED','{}'::jsonb,'{}'::jsonb,
              'PAYMENT_PENDING',1,'RECONCILIATION_REQUIRED',2,2,clock_timestamp())""",
                command, bound.order, bound.reservation, "a".repeat(64), "a".repeat(64))
            tx.update("INSERT INTO loyalty_terminal_settlement_audit_e30(command_id,order_id,reservation_id,before_state,before_revision,after_state,after_revision,transition_revision,recorded_at) SELECT command_id,order_id,reservation_id,before_state,before_revision,after_state,after_revision,transition_revision,recorded_at FROM loyalty_terminal_settlement_receipts_e30 WHERE command_id=?", command)
        })

        // Direct claim insert rejected even after setting a session GUC (no GUC authority).
        assertEquals("23514", LoyaltyTerminalSettleSupport.sqlState {
            db.execute("SELECT set_config('loyalty.e30_claim_insert','1',true)")
            db.update("""INSERT INTO loyalty_terminal_effect_claims_e30(
              source_kind,reservation_id,wallet_id,history_revision,history_to_state)
              VALUES ('RESERVATION_HISTORY',?,?,2,'RECONCILIATION_REQUIRED')""", bound.reservation, bound.wallet)
        })
        assertEquals(0, db.queryForObject("SELECT count(*) FROM loyalty_terminal_effect_claims_e30", Int::class.java))

        assertEquals("23514", LoyaltyTerminalSettleSupport.commitSqlState(db) { tx ->
            val command = UUID.randomUUID()
            tx.update("INSERT INTO loyalty_command_bindings(command_id,realm,actor_id,operation,aggregate_type,aggregate_ref,request_hash) VALUES (?,'SYSTEM',1,'TERMINAL_SETTLE','ORDER',?,?)", command, bound.order.toString(), "b".repeat(64))
            tx.update("""INSERT INTO loyalty_terminal_settlement_receipts_e30(
              command_id,order_id,reservation_id,request_kind,request_hash,observation_hash,outcome,request_json,result_json,
              before_state,before_revision,after_state,after_revision,transition_revision,recorded_at)
              VALUES (?,?,?,'BOUND_SETTLEMENT',?,?, 'APPLIED','{}'::jsonb,'{}'::jsonb,
              'PAYMENT_PENDING',1,'RECONCILIATION_REQUIRED',2,2,'2026-11-28T00:00:00Z'::timestamptz)""",
                command, bound.order, bound.reservation, "b".repeat(64), "b".repeat(64))
            tx.update("INSERT INTO loyalty_terminal_settlement_audit_e30(command_id,order_id,reservation_id,before_state,before_revision,after_state,after_revision,transition_revision,recorded_at) SELECT command_id,order_id,reservation_id,before_state,before_revision,after_state,after_revision,transition_revision,recorded_at FROM loyalty_terminal_settlement_receipts_e30 WHERE command_id=?", command)
        })
    }
}
