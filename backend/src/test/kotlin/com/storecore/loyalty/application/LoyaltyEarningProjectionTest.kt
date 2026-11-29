package com.storecore.loyalty.application

import com.storecore.loyalty.domain.*
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test
import java.util.UUID

class LoyaltyEarningProjectionTest {
    @Test fun `operational recovery accepts only proven zero`() {
        assertSame(LoyaltyRecoveryAdmission.SUPPORTED_ZERO, LoyaltyRecoveryAdmission.fromWire("SUPPORTED_ZERO"))
        assertFalse(LoyaltyRecoveryAdmission.UNSUPPORTED.admitted)
        assertFalse(LoyaltyRecoveryAdmission.fromWire("future").admitted)
        assertFalse(LoyaltyRecoveryAdmission.fromWire(null).admitted)
    }

    @Test fun `command binds immutable application and uses existing system identity`() {
        val id = UUID(1, 1)
        val command = requireNotNull(LoyaltyEarningProjectionCommand.create(id, 10, 20))
        assertSame(LoyaltyRealm.SYSTEM, command.binding.realm)
        assertSame(LoyaltyCommandOperation.TERMINAL_SETTLE, command.binding.operation)
        assertSame(LoyaltyAggregateType.ORDER, command.binding.aggregateType)
        assertSame(LoyaltyCommandMatch.EXACT_REPLAY, command.binding.match(requireNotNull(LoyaltyEarningProjectionCommand.create(id, 10, 20)).binding))
        assertSame(LoyaltyCommandMatch.CONFLICT, command.binding.match(requireNotNull(LoyaltyEarningProjectionCommand.create(id, 10, 21)).binding))
        assertNull(LoyaltyEarningProjectionCommand.create(UUID(0, 0), 10, 20))
        assertNull(LoyaltyEarningProjectionCommand.create(id, 0, 20))
        assertNull(LoyaltyEarningProjectionCommand.create(id, 10, 20, LoyaltyPolicyId.UNKNOWN))
    }

    @Test fun `orchestration delegates typed request without providing observation or recovery magnitude`() {
        val command = requireNotNull(LoyaltyEarningProjectionCommand.create(UUID(1, 2), 10, 20))
        var received: LoyaltyEarningProjectionCommand? = null
        val commands = LoyaltyEarningProjectionCommands(LoyaltyEarningProjectionPort {
            received = it
            LoyaltyEarningProjectionResult.RetryableFailure
        })
        assertSame(LoyaltyEarningProjectionResult.RetryableFailure, commands.project(command))
        assertSame(command, received)
    }
}
