package com.storecore.schema

import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test

class LoyaltyTerminalSettleEffectClosureTest {
    @Test fun `V55 allows orphan redeem bundle and V56 rejects it`() = LoyaltyTerminalSettleSupport.withDatabase { pg, db ->
        LoyaltyTerminalSettleSupport.migration(pg, "55").migrate()
        val ok = LoyaltyTerminalSettleSupport.bound(db)
        // On V55, state+history without e30 can commit for reconciliation transition
        LoyaltyTerminalSettleSupport.inTx(db) { tx ->
            tx.update("UPDATE loyalty_reservation_states SET state='RECONCILIATION_REQUIRED',revision=2 WHERE reservation_id=?", ok.reservation)
            tx.update("INSERT INTO loyalty_reservation_history(reservation_id,wallet_id,revision,from_state,to_state,recorded_at) VALUES (?,?,2,'PAYMENT_PENDING','RECONCILIATION_REQUIRED','2026-11-28T00:00:00Z')", ok.reservation, ok.wallet)
        }
        LoyaltyTerminalSettleSupport.migration(pg).migrate()
        val orphan = LoyaltyTerminalSettleSupport.bound(db)
        assertEquals("23514", LoyaltyTerminalSettleSupport.commitSqlState(db) { tx ->
            tx.update("UPDATE loyalty_reservation_states SET state='RECONCILIATION_REQUIRED',revision=2 WHERE reservation_id=?", orphan.reservation)
            tx.update("INSERT INTO loyalty_reservation_history(reservation_id,wallet_id,revision,from_state,to_state,recorded_at) VALUES (?,?,2,'PAYMENT_PENDING','RECONCILIATION_REQUIRED','2026-11-28T00:00:00Z')", orphan.reservation, orphan.wallet)
        })
    }
}
