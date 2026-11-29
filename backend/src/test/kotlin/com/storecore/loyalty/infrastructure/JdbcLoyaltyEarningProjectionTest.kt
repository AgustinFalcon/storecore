package com.storecore.loyalty.infrastructure

import com.storecore.loyalty.application.*
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test
import org.mockito.Mockito.mock
import org.springframework.jdbc.UncategorizedSQLException
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.transaction.TransactionDefinition
import org.springframework.transaction.support.AbstractPlatformTransactionManager
import org.springframework.transaction.support.DefaultTransactionStatus
import org.springframework.transaction.support.TransactionTemplate
import java.sql.SQLException
import java.util.UUID

class JdbcLoyaltyEarningProjectionTest {
    private val command = requireNotNull(LoyaltyEarningProjectionCommand.create(UUID(1, 2), 10, 20))
    private class Transactions(private val failCommit: Boolean = false) : AbstractPlatformTransactionManager() {
        var commits = 0
        var rollbacks = 0
        var propagation: Int? = null
        var timeout: Int? = null
        override fun doGetTransaction(): Any = Any()
        override fun doBegin(transaction: Any, definition: TransactionDefinition) {
            propagation = definition.propagationBehavior
            timeout = definition.timeout
        }
        override fun doCommit(status: DefaultTransactionStatus) {
            if (failCommit) throw UncategorizedSQLException("commit", "COMMIT", SQLException("closure", "23514"))
            commits++
        }
        override fun doRollback(status: DefaultTransactionStatus) { rollbacks++ }
    }

    @Test fun `adapter sends exactly the immutable four argument request and commits before returning`() {
        val transactions = Transactions()
        val jdbc = mock(JdbcTemplate::class.java) { invocation ->
            assertEquals("queryForObject", invocation.method.name)
            assertEquals("SELECT public.loyalty_project_unbound_earning(?,?,?,?)::text", invocation.arguments[0])
            assertEquals(listOf(command.binding.commandId, 10L, 20L, command.policy.wire), invocation.arguments.drop(2))
            """{"result":"NOT_FOUND"}"""
        }
        val callerTemplate = TransactionTemplate(transactions).apply { timeout = 7 }
        assertSame(LoyaltyEarningProjectionResult.NotFound, JdbcLoyaltyEarningProjection(jdbc, callerTemplate).project(command))
        assertEquals(1, transactions.commits)
        assertEquals(TransactionDefinition.PROPAGATION_REQUIRES_NEW, transactions.propagation)
        assertEquals(7, transactions.timeout)
        assertEquals(TransactionDefinition.PROPAGATION_REQUIRED, callerTemplate.propagationBehavior)
    }

    @Test fun `invalid returned evidence rolls back instead of publishing a receipt`() {
        val transactions = Transactions()
        val jdbc = mock(JdbcTemplate::class.java) { """{"result":"RECORDED","receipt":{}}""" }
        assertSame(LoyaltyEarningProjectionResult.Unknown, JdbcLoyaltyEarningProjection(jdbc, TransactionTemplate(transactions)).project(command))
        assertEquals(0, transactions.commits)
        assertEquals(1, transactions.rollbacks)
    }

    @Test fun `sql states distinguish authorization and absence from retryable failure without generic collision`() {
        listOf("42501" to LoyaltyEarningProjectionResult.AdmissionDenied, "P0002" to LoyaltyEarningProjectionResult.NotFound,
            "23505" to LoyaltyEarningProjectionResult.RetryableFailure, "23514" to LoyaltyEarningProjectionResult.RetryableFailure,
            "40001" to LoyaltyEarningProjectionResult.RetryableFailure, "40P01" to LoyaltyEarningProjectionResult.RetryableFailure,
            "08006" to LoyaltyEarningProjectionResult.RetryableFailure).forEach { (state, expected) ->
            val transactions = Transactions()
            val jdbc = mock(JdbcTemplate::class.java) { throw UncategorizedSQLException("project", "SELECT", SQLException("failure", state)) }
            assertSame(expected, JdbcLoyaltyEarningProjection(jdbc, TransactionTemplate(transactions)).project(command))
            assertEquals(1, transactions.rollbacks)
        }
    }

    @Test fun `deferred commit failure never returns the earlier query result`() {
        val jdbc = mock(JdbcTemplate::class.java) { """{"result":"NOT_FOUND"}""" }
        assertSame(LoyaltyEarningProjectionResult.RetryableFailure, JdbcLoyaltyEarningProjection(jdbc, TransactionTemplate(Transactions(true))).project(command))
    }
}
