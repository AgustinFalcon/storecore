package com.storecore.commerce

import com.storecore.schema.LoyaltyTerminalSettleSupport
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.nio.file.Files
import java.nio.file.Path
import java.util.UUID

/**
 * E34-B stuck-marker RED item 5: while the marker remains set, verified-unpaid release still
 * refuses with `PAYMENT_IN_FLIGHT`. The driver never releases through the marker.
 */
class StuckMarkerDriverReleaseStillRefusesTest {
    @Test
    fun `StuckMarkerDriverReleaseStillRefusesTest`() = LoyaltyTerminalSettleSupport.withDatabase { pg, db ->
        LoyaltyTerminalSettleSupport.migration(pg).migrate()
        val bound = LoyaltyTerminalSettleSupport.bound(db)
        val app = LoyaltyTerminalSettleSupport.unpaidApplication(db, bound)
        db.update(
            """INSERT INTO mp_checkout_attempts(
                 order_id,payment_id,attempt_no,external_reference,idempotency_key,request_hash,amount,currency,snapshot,state,error_sanitized
               ) VALUES (?,?,2,?,?,?,89410.03,'ARS','{}','RECOVERY_REQUIRED','RECOVER_SEARCH_IN_FLIGHT')""",
            bound.order, bound.payment, UUID.randomUUID().toString(), UUID.randomUUID(), "d".repeat(64),
        )
        val obs = LoyaltyTerminalSettleSupport.observationHash(db, bound.order, bound.reservation)
        val result = LoyaltyTerminalSettleSupport.settle(
            db,
            LoyaltyTerminalSettleSupport.settlementRequest(bound, UUID.randomUUID(), "APPLICATION", app, obs),
        )
        assertTrue(result.contains("PAYMENT_IN_FLIGHT") || result.contains("RECONCILIATION"), result.take(500))
        assertEquals(0, db.queryForObject("SELECT count(*) FROM loyalty_unpaid_retry_fences WHERE order_id=?", Int::class.java, bound.order)!!)
        assertEquals(600L, db.queryForObject("SELECT held FROM loyalty_lot_partitions WHERE lot_id=?", Long::class.java, bound.lot)!!)
        val state = db.queryForObject("SELECT state FROM loyalty_reservation_states WHERE reservation_id=?", String::class.java, bound.reservation)
        assertTrue(state == "PAYMENT_PENDING" || state == "RECONCILIATION_REQUIRED", state)

        val driver = Files.readString(
            Path.of("src/main/kotlin/com/storecore/commerce/infrastructure/mporders/StuckMarkerRecoverDriver.kt"),
        )
        assertFalse(driver.contains("loyalty_terminal_settle"))
        assertFalse(driver.contains("RELEASED"))
        assertTrue(driver.contains("attempts.recover"))
    }
}
