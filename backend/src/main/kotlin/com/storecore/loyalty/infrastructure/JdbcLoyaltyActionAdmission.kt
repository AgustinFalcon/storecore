package com.storecore.loyalty.infrastructure

import com.storecore.loyalty.application.LoyaltyActionAdmissionPort
import com.storecore.loyalty.domain.*
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.stereotype.Service
import org.springframework.transaction.support.TransactionSynchronizationManager

/** Context locks belong to the caller's identity mutation transaction. */
@Service
@ConditionalOnProperty(name = ["storecore.identity.enabled"], havingValue = "true", matchIfMissing = true)
class JdbcLoyaltyActionAdmission(private val jdbc: JdbcTemplate) : LoyaltyActionAdmissionPort {
    override fun decide(action: LoyaltyAction, actor: LoyaltyActionActor): LoyaltyAdmission {
        check(TransactionSynchronizationManager.isActualTransactionActive()) { "Loyalty admission requires the mutation transaction" }
        val context = jdbc.query("SELECT configuration_state,kill_state FROM public.loyalty_admission_context(?)", { rs, _ ->
            LoyaltyConfigurationState.fromWire(rs.getString("configuration_state")) to LoyaltyKillState.fromWire(rs.getString("kill_state"))
        }, action.wire).singleOrNull() ?: return LoyaltyAdmission.DENIED
        return LoyaltyActionAdmission.decide(action, actor, context.first, context.second)
    }
}
