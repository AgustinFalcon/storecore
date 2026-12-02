package com.storecore.schema

import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test
import java.util.UUID

class LoyaltyTerminalSettleLateReasonForgeryTest {
    @Test fun `owner forged late reasons fail at commit`() = LoyaltyTerminalSettleSupport.withDatabase { pg, db ->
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
    }
}
