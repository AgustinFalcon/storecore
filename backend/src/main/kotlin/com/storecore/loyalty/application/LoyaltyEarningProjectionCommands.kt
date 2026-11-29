package com.storecore.loyalty.application

import com.storecore.loyalty.domain.*
import java.util.UUID

/** Immutable request identity never depends on live authority or caller-supplied time/debt. */
class LoyaltyEarningProjectionCommand private constructor(
    val binding: LoyaltyCommandBinding, val orderId: Long,
    val accreditationApplicationId: Long, val policy: LoyaltyPolicyId,
) {
    companion object {
        const val SYSTEM_ACTOR_ID = 1L
        fun create(commandId: UUID, orderId: Long, accreditationApplicationId: Long,
                   policy: LoyaltyPolicyId = LoyaltyPolicyId.V1): LoyaltyEarningProjectionCommand? {
            if (orderId <= 0 || accreditationApplicationId <= 0 || policy != LoyaltyPolicyId.V1) return null
            val hash = LoyaltyFingerprint.canonical(listOf("loyalty-earning-projection-request-v1",
                orderId.toString(), accreditationApplicationId.toString(), policy.wire))
            val binding = LoyaltyCommandBinding.create(commandId, LoyaltyRealm.SYSTEM, SYSTEM_ACTOR_ID,
                LoyaltyCommandOperation.TERMINAL_SETTLE, LoyaltyAggregateType.ORDER, orderId.toString(), hash) ?: return null
            return LoyaltyEarningProjectionCommand(binding, orderId, accreditationApplicationId, policy)
        }
    }
}

sealed interface LoyaltyEarningProjectionResult {
    class Recorded(val receipt: LoyaltyEarningProjectionReceipt) : LoyaltyEarningProjectionResult
    data object AdmissionDenied : LoyaltyEarningProjectionResult
    data object IdempotencyConflict : LoyaltyEarningProjectionResult
    data object NotFound : LoyaltyEarningProjectionResult
    data object RetryableFailure : LoyaltyEarningProjectionResult
    data object Unknown : LoyaltyEarningProjectionResult
}

/** Implementations own admission, serialization, fresh DB observation, effects, receipt and audit atomically. */
fun interface LoyaltyEarningProjectionPort {
    fun project(command: LoyaltyEarningProjectionCommand): LoyaltyEarningProjectionResult
}

/** Dormant orchestration: explicitly constructed only; no framework registration or invoker. */
class LoyaltyEarningProjectionCommands(private val port: LoyaltyEarningProjectionPort) {
    fun project(command: LoyaltyEarningProjectionCommand): LoyaltyEarningProjectionResult = port.project(command)
}
