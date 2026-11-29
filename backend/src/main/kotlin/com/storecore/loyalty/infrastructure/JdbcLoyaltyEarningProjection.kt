package com.storecore.loyalty.infrastructure

import com.storecore.loyalty.application.LoyaltyEarningProjectionCommand
import com.storecore.loyalty.application.LoyaltyEarningProjectionPort
import com.storecore.loyalty.application.LoyaltyEarningProjectionResult
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.transaction.TransactionDefinition
import org.springframework.transaction.support.TransactionTemplate
import java.sql.SQLException

/** Dormant: explicitly constructed only. Commit/deferred closure precedes every published result. */
class JdbcLoyaltyEarningProjection(
    private val jdbc: JdbcTemplate,
    transactions: TransactionTemplate,
    private val codec: LoyaltyEarningProjectionSnapshotCodec = LoyaltyEarningProjectionSnapshotCodec(),
) : LoyaltyEarningProjectionPort {
    private val independent = TransactionTemplate(requireNotNull(transactions.transactionManager), transactions).apply {
        propagationBehavior = TransactionDefinition.PROPAGATION_REQUIRES_NEW
    }
    override fun project(command: LoyaltyEarningProjectionCommand): LoyaltyEarningProjectionResult = try {
        independent.execute {
            val raw = jdbc.queryForObject("SELECT public.loyalty_project_unbound_earning(?,?,?,?)::text", String::class.java,
                command.binding.commandId, command.orderId, command.accreditationApplicationId, command.policy.wire)
            codec.decode(raw, command).also { if (it === LoyaltyEarningProjectionResult.Unknown) throw InvalidProjectionResponse() }
        } ?: LoyaltyEarningProjectionResult.Unknown
    } catch (_: InvalidProjectionResponse) {
        LoyaltyEarningProjectionResult.Unknown
    } catch (failure: RuntimeException) {
        val sql = generateSequence(failure as Throwable?) { it.cause }.filterIsInstance<SQLException>().firstOrNull()
        when (sql?.sqlState) {
            "42501" -> LoyaltyEarningProjectionResult.AdmissionDenied
            "P0002" -> LoyaltyEarningProjectionResult.NotFound
            else -> if (sql != null || failure is org.springframework.transaction.TransactionException || failure is org.springframework.dao.DataAccessException)
                LoyaltyEarningProjectionResult.RetryableFailure else throw failure
        }
    }
}
private class InvalidProjectionResponse : RuntimeException()
