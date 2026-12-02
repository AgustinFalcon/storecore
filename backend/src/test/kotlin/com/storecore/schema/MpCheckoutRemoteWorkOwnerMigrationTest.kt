package com.storecore.schema

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.springframework.jdbc.core.JdbcTemplate
import java.util.UUID

class MpCheckoutRemoteWorkOwnerMigrationTest {
    @Test
    fun `V57 adds exclusive remote work owner columns without loyalty grants`() =
        LoyaltyTerminalSettleSupport.withDatabase { pg, db ->
            LoyaltyTerminalSettleSupport.migration(pg, "56").migrate()
            assertFalse(columnExists(db, "remote_work_kind"))
            assertEquals("57", LoyaltyTerminalSettleSupport.migration(pg).migrate().targetSchemaVersion.toString())
            assertTrue(columnExists(db, "remote_work_kind"))
            assertTrue(columnExists(db, "remote_work_id"))
            assertEquals(
                0,
                db.queryForObject(
                    """SELECT count(*) FROM information_schema.role_table_grants
                       WHERE table_name='mp_checkout_attempts' AND grantee='storecore_runtime'
                         AND privilege_type IN ('INSERT','UPDATE','DELETE')""",
                    Int::class.java,
                ),
            )
            assertFalse(
                db.queryForObject(
                    "SELECT has_function_privilege('storecore_runtime','public.loyalty_terminal_settle_v1(jsonb)','EXECUTE')",
                    Boolean::class.java,
                )!!,
            )
        }

    @Test
    fun `live CREATE owner on sibling keeps V56 verified unpaid release from releasing`() =
        LoyaltyTerminalSettleSupport.withDatabase { pg, db ->
            LoyaltyTerminalSettleSupport.migration(pg).migrate()
            val bound = LoyaltyTerminalSettleSupport.bound(db)
            val app = LoyaltyTerminalSettleSupport.unpaidApplication(db, bound)
            // Crash-retained / live CREATE owner on a sibling open attempt (POSTING is already in V56 in_flight).
            db.update(
                """INSERT INTO mp_checkout_attempts(
                     order_id,payment_id,attempt_no,external_reference,idempotency_key,request_hash,
                     amount,currency,snapshot,state,remote_work_kind,remote_work_id
                   ) VALUES (?,?,2,?,?,?,89410.03,'ARS','{}','POSTING','CREATE',?)""",
                bound.order, bound.payment, UUID.randomUUID().toString(), UUID.randomUUID(), "d".repeat(64), UUID.randomUUID(),
            )
            val freeBefore = db.queryForObject("SELECT free FROM loyalty_lot_partitions WHERE lot_id=?", Long::class.java, bound.lot)!!
            val heldBefore = db.queryForObject("SELECT held FROM loyalty_lot_partitions WHERE lot_id=?", Long::class.java, bound.lot)!!
            val obs = LoyaltyTerminalSettleSupport.observationHash(db, bound.order, bound.reservation)
            val result = LoyaltyTerminalSettleSupport.settle(
                db,
                LoyaltyTerminalSettleSupport.settlementRequest(bound, UUID.randomUUID(), "APPLICATION", app, obs),
            )
            assertFalse(LoyaltyTerminalSettleSupport.wireContains(result, "result", "RELEASED"), result.take(500))
            val stateAfter = db.queryForObject(
                "SELECT state FROM loyalty_reservation_states WHERE reservation_id=?",
                String::class.java,
                bound.reservation,
            )
            assertTrue(stateAfter != "RELEASED", "live owner must not release: $stateAfter / ${result.take(300)}")
            assertEquals(freeBefore, db.queryForObject("SELECT free FROM loyalty_lot_partitions WHERE lot_id=?", Long::class.java, bound.lot))
            assertEquals(heldBefore, db.queryForObject("SELECT held FROM loyalty_lot_partitions WHERE lot_id=?", Long::class.java, bound.lot))
            assertEquals(0, db.queryForObject("SELECT count(*) FROM loyalty_unpaid_retry_fences WHERE order_id=?", Int::class.java, bound.order))
            assertEquals(0, db.queryForObject("SELECT count(*) FROM loyalty_ledger WHERE movement='REDEEM'", Int::class.java))
            assertEquals(0, db.queryForObject("SELECT count(*) FROM loyalty_reservation_history WHERE reservation_id=? AND to_state='RELEASED'", Int::class.java, bound.reservation))
        }

    private fun columnExists(db: JdbcTemplate, column: String): Boolean =
        db.queryForObject(
            """SELECT EXISTS (
                 SELECT 1 FROM information_schema.columns
                 WHERE table_schema='public' AND table_name='mp_checkout_attempts' AND column_name=?
               )""",
            Boolean::class.java,
            column,
        ) == true
}
