package com.storecore.schema

import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test
import java.util.UUID

class LoyaltyTerminalSettleV1EnvelopeTest {
    @Test fun `V55 inert settle_v1 raises 0A000 for valid envelopes`() = LoyaltyTerminalSettleSupport.withDatabase { pg, db ->
        LoyaltyTerminalSettleSupport.migration(pg, "55").migrate()
        val bound = LoyaltyTerminalSettleSupport.bound(db)
        val app = LoyaltyTerminalSettleSupport.accreditedApplication(db, bound)
        val draft = """{"kind":"loyalty-bound-terminal-request-v1","schema":1,"requestKind":"BOUND_SETTLEMENT","commandId":"${UUID.randomUUID()}","actorId":"1","operation":"TERMINAL_SETTLE","aggregateType":"ORDER","orderId":"${bound.order}","reservationId":"${bound.reservation}","policy":"loyalty-policy-v1","expectedReservationRevision":"1","sourceKind":"APPLICATION","applicationId":"$app","observationHash":"${"a".repeat(64)}","caseId":null,"expectedCaseRevision":null,"requestHash":"${"a".repeat(64)}"}"""
        assertEquals("0A000", LoyaltyTerminalSettleSupport.settleSqlState(db, draft))
        assertEquals("0A000", LoyaltyTerminalSettleSupport.settleSqlState(db, null))
    }

    @Test fun `V56 rejects null malformed and unknown envelopes before receipt`() = LoyaltyTerminalSettleSupport.withDatabase { pg, db ->
        LoyaltyTerminalSettleSupport.migration(pg).migrate()
        assertEquals("22023", LoyaltyTerminalSettleSupport.settleSqlState(db, null))
        assertEquals("22023", LoyaltyTerminalSettleSupport.settleSqlState(db, "{}"))
        assertEquals("22023", LoyaltyTerminalSettleSupport.settleSqlState(db, """{"kind":"UNKNOWN","schema":1}"""))
        assertEquals(0, db.queryForObject("SELECT count(*) FROM loyalty_terminal_settlement_receipts_e30", Int::class.java))
        val bound = LoyaltyTerminalSettleSupport.bound(db)
        val obs = LoyaltyTerminalSettleSupport.observationHash(db, bound.order, bound.reservation)
        val req = LoyaltyTerminalSettleSupport.settlementRequest(bound, UUID.randomUUID(), "NO_APPLICATION", null, obs)
        val result = LoyaltyTerminalSettleSupport.settle(db, req)
        assertTrue(LoyaltyTerminalSettleSupport.wireContains(result, "outcome", "APPLIED"), result.take(500))
        assertEquals(1, db.queryForObject("SELECT count(*) FROM loyalty_terminal_settlement_receipts_e30", Int::class.java))
    }
}
