package com.storecore.schema

import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test
import java.util.UUID

class LoyaltyTerminalSettleLateReasonForgeryTest {
    @Test fun `owner forged late reasons fail at commit including case update`() = LoyaltyTerminalSettleSupport.withDatabase { pg, db ->
        LoyaltyTerminalSettleSupport.migration(pg).migrate()
        val bound = LoyaltyTerminalSettleSupport.bound(db)
        for (reason in listOf("LATE_CREDIT_AFTER_RELEASE", "LATE_UNPAID_AFTER_COMMIT")) {
            assertEquals("23514", LoyaltyTerminalSettleSupport.commitSqlState(db) { tx ->
                val command = UUID.randomUUID()
                val caseId = UUID.randomUUID()
                tx.update("INSERT INTO loyalty_command_bindings(command_id,realm,actor_id,operation,aggregate_type,aggregate_ref,request_hash) VALUES (?,'SYSTEM',1,'TERMINAL_SETTLE','ORDER',?,?)", command, bound.order.toString(), "a".repeat(64))
                tx.update("""INSERT INTO loyalty_terminal_settlement_cases_e30(
                  id,order_id,reservation_id,state,reason,resolution,revision,observation_hash,opened_command_id,recorded_at)
                  VALUES (?,?,?,'OPEN',?,NULL,1,?,?,clock_timestamp())""", caseId, bound.order, bound.reservation, reason, "a".repeat(64), command)
                tx.update("""INSERT INTO loyalty_terminal_settlement_case_events_e30(
                  case_id,revision,state,reason,resolution,observation_hash,command_id,recorded_at)
                  VALUES (?,1,'OPEN',?,NULL,?,?,clock_timestamp())""", caseId, reason, "a".repeat(64), command)
            })
        }
        assertEquals(0, db.queryForObject("SELECT count(*) FROM loyalty_terminal_settlement_cases_e30", Int::class.java))

        // Insert a permitted reason, then UPDATE the mutable case head to a late-conflict reason.
        // BEFORE UPDATE rejects immediately; deferred UPDATE trigger also covers COMMIT-time paths.
        val command = UUID.randomUUID()
        val caseId = UUID.randomUUID()
        LoyaltyTerminalSettleSupport.inTx(db) { tx ->
            tx.update("INSERT INTO loyalty_command_bindings(command_id,realm,actor_id,operation,aggregate_type,aggregate_ref,request_hash) VALUES (?,'SYSTEM',1,'TERMINAL_SETTLE','ORDER',?,?)", command, bound.order.toString(), "b".repeat(64))
            tx.update("""INSERT INTO loyalty_terminal_settlement_cases_e30(
              id,order_id,reservation_id,state,reason,resolution,revision,observation_hash,opened_command_id,recorded_at)
              VALUES (?,?,?,'OPEN','AUTHORITY_PENDING',NULL,1,?,?,clock_timestamp())""", caseId, bound.order, bound.reservation, "c".repeat(64), command)
            tx.update("""INSERT INTO loyalty_terminal_settlement_case_events_e30(
              case_id,revision,state,reason,resolution,observation_hash,command_id,recorded_at)
              VALUES (?,1,'OPEN','AUTHORITY_PENDING',NULL,?,?,clock_timestamp())""", caseId, "c".repeat(64), command)
        }
        assertEquals("23514", LoyaltyTerminalSettleSupport.sqlState {
            db.update("""UPDATE loyalty_terminal_settlement_cases_e30
              SET revision=2,observation_hash=?,reason='LATE_CREDIT_AFTER_RELEASE',recorded_at=clock_timestamp()
              WHERE id=?""", "d".repeat(64), caseId)
        })
        assertEquals("AUTHORITY_PENDING", db.queryForObject("SELECT reason FROM loyalty_terminal_settlement_cases_e30 WHERE id=?", String::class.java, caseId))

        // APPLIED snapshot path: late reason under snapshot.caseBefore must fail at COMMIT.
        assertEquals("23514", LoyaltyTerminalSettleSupport.commitSqlState(db) { tx ->
            val forged = UUID.randomUUID()
            tx.update("INSERT INTO loyalty_command_bindings(command_id,realm,actor_id,operation,aggregate_type,aggregate_ref,request_hash) VALUES (?,'SYSTEM',1,'TERMINAL_SETTLE','ORDER',?,?)", forged, bound.order.toString(), "e".repeat(64))
            tx.update("""INSERT INTO loyalty_terminal_settlement_receipts_e30(
              command_id,order_id,reservation_id,request_kind,request_hash,observation_hash,outcome,request_json,result_json,recorded_at)
              VALUES (?,?,?,'BOUND_SETTLEMENT',?,?, 'APPLIED','{}'::jsonb,
              jsonb_build_object('snapshot',jsonb_build_object('caseBefore',jsonb_build_object('reason','LATE_CREDIT_AFTER_RELEASE')),
                'caseBefore','null'::jsonb,'caseAfter','null'::jsonb),
              clock_timestamp())""", forged, bound.order, bound.reservation, "e".repeat(64), "e".repeat(64))
            tx.update("INSERT INTO loyalty_terminal_settlement_audit_e30(command_id,order_id,reservation_id,recorded_at) SELECT command_id,order_id,reservation_id,recorded_at FROM loyalty_terminal_settlement_receipts_e30 WHERE command_id=?", forged)
        })
    }
}
