package com.storecore.schema

import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test
import java.util.UUID

class LoyaltyTerminalSettleUpgradeTest {
    @Test fun `V55 to V56 upgrade preserves history and refuses fresh orphans`() = LoyaltyTerminalSettleSupport.withDatabase { pg, db ->
        LoyaltyTerminalSettleSupport.migration(pg, "55").migrate()
        val bound = LoyaltyTerminalSettleSupport.bound(db)
        val history = db.queryForList("SELECT version,script,checksum FROM flyway_schema_history WHERE version::int<=55 ORDER BY installed_rank")
        val v55Fn = db.queryForObject("SELECT prosrc FROM pg_proc WHERE oid='public.loyalty_terminal_settle_v1(jsonb)'::regprocedure", String::class.java)!!
        assertTrue(v55Fn.contains("LOYALTY_BOUND_TERMINAL_SETTLEMENT_NOT_ACTIVATED"))
        assertEquals("57", LoyaltyTerminalSettleSupport.migration(pg).migrate().targetSchemaVersion.toString())
        assertEquals(history, db.queryForList("SELECT version,script,checksum FROM flyway_schema_history WHERE version::int<=55 ORDER BY installed_rank"))
        assertEquals("PAYMENT_PENDING", db.queryForObject("SELECT state FROM loyalty_reservation_states WHERE reservation_id=?", String::class.java, bound.reservation))
        assertEquals("23514", LoyaltyTerminalSettleSupport.commitSqlState(db) { tx ->
            // orphan redeem-style transition without e30
            tx.update("UPDATE loyalty_reservation_states SET state='COMMITTED',revision=2 WHERE reservation_id=?", bound.reservation)
            tx.update("INSERT INTO loyalty_reservation_history(reservation_id,wallet_id,revision,from_state,to_state,recorded_at) VALUES (?,?,2,'PAYMENT_PENDING','COMMITTED','2026-11-28T00:00:00Z')", bound.reservation, bound.wallet)
        })
    }
}
