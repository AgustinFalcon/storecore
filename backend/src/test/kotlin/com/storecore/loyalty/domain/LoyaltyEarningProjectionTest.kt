package com.storecore.loyalty.domain

import com.storecore.loyalty.application.LoyaltyEarningProjectionCommand
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test
import java.time.Instant
import java.util.UUID

class LoyaltyEarningProjectionTest {
    private fun points(n: Long) = requireNotNull(LoyaltyPoints.fromWire(n.toString()))
    private fun revision(n: Long) = requireNotNull(LoyaltyRevision.fromWire(n.toString()))

    @Test fun `issued wallet advances exactly once and zero never fabricates a wallet`() {
        val effect = requireNotNull(LoyaltyProjectionWalletEffect.Issued.create(1, revision(3), revision(4), points(2)))
        assertNotNull(LoyaltyEarningProjectionSnapshot.create(10, LoyaltyEarningOutcomeKind.CREDITED, null, effect))
        assertNull(LoyaltyProjectionWalletEffect.Issued.create(1, revision(3), revision(3), points(2)))
        assertNull(LoyaltyProjectionWalletEffect.Issued.create(1, revision(3), revision(4), points(0)))
        assertNull(LoyaltyEarningProjectionSnapshot.create(10, LoyaltyEarningOutcomeKind.ZERO_ELIGIBLE_EARNING, null, effect))
        assertNull(LoyaltyEarningProjectionSnapshot.create(10, LoyaltyEarningOutcomeKind.UNKNOWN, null, LoyaltyProjectionWalletEffect.NoChange))
        assertNull(LoyaltyEarningProjectionSnapshot.create(10, LoyaltyEarningOutcomeKind.CREDITED, null, LoyaltyProjectionWalletEffect.NoChange))
    }

    @Test fun `order receipt is separate typed history and rejects contradictory outcome`() {
        val command = requireNotNull(LoyaltyEarningProjectionCommand.create(UUID(1, 2), 10, 20))
        val snapshot = requireNotNull(LoyaltyEarningProjectionSnapshot.create(10,
            LoyaltyEarningOutcomeKind.ZERO_ELIGIBLE_EARNING, null, LoyaltyProjectionWalletEffect.NoChange))
        val receipt = requireNotNull(LoyaltyEarningProjectionReceipt.create(command.binding, LoyaltyOutcome.APPLIED,
            LoyaltyReceiptStatus.OK, snapshot, Instant.EPOCH))
        assertSame(LoyaltyProjectionSnapshotKind.EARNING_PROJECTION, receipt.snapshot.snapshotType)
        assertEquals(1, receipt.snapshot.schemaVersion)
        assertNull(LoyaltyEarningProjectionReceipt.create(command.binding, LoyaltyOutcome.RECONCILIATION_REQUIRED,
            LoyaltyReceiptStatus.CONFLICT, snapshot, Instant.EPOCH))
    }

    @Test fun `every exclusion unknown authority and unsupported recovery retain reconciliation`() {
        for (exclusion in LoyaltyProjectionExclusion.entries) {
            val plan = LoyaltyEarningProjectionPlanner.plan(LoyaltyTerminalAuthority.Unknown, null,
                LoyaltyRecoveryAdmission.SUPPORTED_ZERO, setOf(exclusion), Instant.EPOCH) as LoyaltyEarningProjectionPlan.Reconciliation
            assertSame(LoyaltyProjectionReconciliationReason.EXCLUDED, plan.reason)
        }
        for (recovery in listOf(LoyaltyRecoveryAdmission.UNSUPPORTED, LoyaltyRecoveryAdmission.UNKNOWN)) {
            val plan = LoyaltyEarningProjectionPlanner.plan(LoyaltyTerminalAuthority.Unknown, null,
                recovery, emptySet(), Instant.EPOCH) as LoyaltyEarningProjectionPlan.Reconciliation
            assertSame(LoyaltyProjectionReconciliationReason.RECOVERY_UNSUPPORTED, plan.reason)
        }
    }
}
