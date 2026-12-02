package com.storecore.commerce.infrastructure.mporders

import com.fasterxml.jackson.databind.ObjectMapper
import com.storecore.commerce.application.CommerceValidation
import com.storecore.commerce.application.port.output.OfficialOrderCommandPort
import com.storecore.commerce.application.port.output.OfficialOrderCreateRequest
import com.storecore.commerce.application.port.output.OfficialOrderSearchQuery
import com.storecore.commerce.domain.BindDecision
import com.storecore.commerce.domain.CheckoutAttemptSnapshot
import com.storecore.commerce.domain.CheckoutAttemptState
import com.storecore.commerce.domain.CheckoutAttemptStartDecision
import com.storecore.commerce.domain.OrderStatus
import com.storecore.commerce.domain.PaymentStatus
import com.storecore.commerce.domain.PaymentCurrency
import com.storecore.commerce.domain.CreationDecision
import com.storecore.commerce.domain.ExpectedOrderIdentity
import com.storecore.commerce.domain.MpCheckoutAttemptPolicy
import com.storecore.commerce.domain.ProposeAttemptDecision
import com.storecore.commerce.domain.ProposeAttemptInput
import com.storecore.commerce.domain.RecoverSearchMarker
import com.storecore.commerce.domain.RecoveryDisposition
import com.storecore.commerce.domain.RecoveryReason
import com.storecore.commerce.domain.RemoteWorkKind
import com.storecore.commerce.domain.SearchDecision
import com.storecore.commerce.domain.SearchEvaluationInput
import com.storecore.commerce.domain.SearchLimits
import com.storecore.commerce.domain.SearchWindow
import com.storecore.commerce.infrastructure.sha256
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.stereotype.Service
import org.springframework.transaction.support.TransactionTemplate
import java.math.BigDecimal
import java.time.Duration
import java.time.Instant
import java.time.OffsetDateTime
import java.util.UUID

@Service
@ConditionalOnMpOrdersAdapter
class MpCheckoutAttemptService(
    private val jdbc: JdbcTemplate,
    private val transactions: TransactionTemplate,
    private val commands: OfficialOrderCommandPort,
    private val properties: MpOrdersProperties,
    private val mapper: ObjectMapper,
    private val checkpoints: CheckoutAttemptCheckpoints,
) {
    fun startForLocalOrder(orderId: Long): String? {
        val latest = selectLatestAttempt(orderId)
        val existing = latest.attempt
        val decision = MpCheckoutAttemptPolicy.start(
            existing?.state,
            existing?.checkoutUrl?.let(properties::allowlistedCheckoutUrl) == true,
            latest.unpaidRetryFenced,
        )
        if (decision == CheckoutAttemptStartDecision.ReturnExistingUrl) {
            checkpoints.reached(CheckoutAttemptCheckpoint.AFTER_CACHED_READ)
            return existing?.checkoutUrl
        }
        if (decision == CheckoutAttemptStartDecision.RequireRecovery || decision == CheckoutAttemptStartDecision.Blocked) return null
        val attemptId = when (decision) {
            CheckoutAttemptStartDecision.RetryCreate -> requireNotNull(existing).id
            CheckoutAttemptStartDecision.CreateNew -> prepare(orderId, UUID.randomUUID())
            CheckoutAttemptStartDecision.ReturnExistingUrl,
            CheckoutAttemptStartDecision.RequireRecovery,
            CheckoutAttemptStartDecision.Blocked -> return null
        }
        checkpoints.reached(CheckoutAttemptCheckpoint.AFTER_PRECHECK)
        val bound = postAndBind(attemptId)
        val boundState = CheckoutAttemptState.fromWire(bound["state"] as? String)
        if (!boundState.allowsRedirect) return null
        val url = bound["checkoutUrl"] as? String
        return url?.takeIf { properties.allowlistedCheckoutUrl(it) }
    }

    private fun selectLatestAttempt(orderId: Long): LatestAttempt = transactions.execute {
        jdbc.query("SELECT id FROM orders WHERE id=? FOR UPDATE", { rs, _ -> rs.getLong(1) }, orderId)
            .singleOrNull() ?: throw CommerceValidation("ORDER_NOT_FOUND")
        val fenced = unpaidRetryFenced(orderId)
        val attempt = jdbc.query(
            "SELECT id,state,checkout_url FROM mp_checkout_attempts WHERE order_id=? ORDER BY attempt_no DESC LIMIT 1",
            { rs, _ -> ExistingAttempt(rs.getLong("id"), CheckoutAttemptState.fromWire(rs.getString("state")), rs.getString("checkout_url")) },
            orderId,
        ).singleOrNull()
        LatestAttempt(attempt, fenced)
    } ?: throw CommerceValidation("ATTEMPT_LOOKUP_FAILED")

    fun prepare(orderId: Long, idempotencyKey: UUID): Long {
        if (!commands.configured() && properties.adapterMode != MpOrdersAdapterMode.FAKE) throw CommerceValidation("MP_ORDERS_UNCONFIGURED")
        return transactions.execute {
            val order = jdbc.query(
                "SELECT o.id,o.status,o.total,o.currency,p.id payment_id,p.status payment_status FROM orders o JOIN payments p ON p.order_id=o.id WHERE o.id=? FOR UPDATE OF o",
                { rs, _ ->
                    OrderLock(rs.getLong("id"), OrderStatus.fromWire(rs.getString("status")), rs.getBigDecimal("total"), rs.getString("currency"), rs.getLong("payment_id"), PaymentStatus.fromWire(rs.getString("payment_status")))
                },
                orderId,
            ).singleOrNull() ?: throw CommerceValidation("ORDER_NOT_FOUND")
            val existing = jdbc.query(
                "SELECT order_id,attempt_no,external_reference,idempotency_key,state FROM mp_checkout_attempts WHERE order_id=? ORDER BY attempt_no",
                { rs, _ ->
                    CheckoutAttemptSnapshot(
                        orderId = rs.getLong("order_id"),
                        attemptNo = rs.getInt("attempt_no"),
                        externalReference = rs.getString("external_reference"),
                        idempotencyKey = rs.getObject("idempotency_key", UUID::class.java),
                        state = CheckoutAttemptState.fromWire(rs.getString("state")),
                    )
                },
                orderId,
            )
            val nextNo = (existing.maxOfOrNull { it.attemptNo } ?: 0) + 1
            val decision = MpCheckoutAttemptPolicy.propose(
                ProposeAttemptInput(
                    orderId = orderId,
                    attemptNo = nextNo,
                    idempotencyKey = idempotencyKey,
                    existingAttempts = existing,
                    financialAccredited = order.paymentStatus == PaymentStatus.APPROVED || order.paymentStatus == PaymentStatus.UNKNOWN,
                    unpaidRetryFenced = unpaidRetryFenced(orderId),
                ),
            )
            val snapshot = when (decision) {
                is ProposeAttemptDecision.Reuse -> decision.attempt
                is ProposeAttemptDecision.Create -> decision.attempt
                is ProposeAttemptDecision.Blocked -> throw CommerceValidation(decision.reason.name)
                is ProposeAttemptDecision.Invalid -> throw CommerceValidation(decision.reason)
            }
            if (decision is ProposeAttemptDecision.Reuse) {
                return@execute jdbc.queryForObject(
                    "SELECT id FROM mp_checkout_attempts WHERE order_id=? AND attempt_no=?",
                    Long::class.java,
                    orderId, snapshot.attemptNo,
                )!!
            }
            val requestHash = sha256("${snapshot.externalReference}|${order.total}|${order.currency}")
            jdbc.queryForObject(
                """INSERT INTO mp_checkout_attempts(
                     order_id,payment_id,attempt_no,external_reference,idempotency_key,request_hash,amount,currency,snapshot,state
                   ) VALUES (?,?,?,?,?,?,?,?,?::jsonb,'CREATED') RETURNING id""",
                Long::class.java,
                orderId, order.paymentId, snapshot.attemptNo, snapshot.externalReference, snapshot.idempotencyKey,
                requestHash, order.total, order.currency,
                mapper.createObjectNode().put("orderId", orderId).put("attemptNo", snapshot.attemptNo).toString(),
            )!!
        } ?: throw CommerceValidation("ATTEMPT_PREPARE_FAILED")
    }

    fun postAndBind(attemptId: Long): Map<String, Any?> {
        val attempt = load(attemptId)
        if (!commands.configured() && properties.adapterMode != MpOrdersAdapterMode.FAKE) throw CommerceValidation("MP_ORDERS_UNCONFIGURED")
        val ownerId = UUID.randomUUID()
        val admission = transactions.execute {
            val orderId = lockAttemptOrder(attemptId)
            if (unpaidRetryFenced(orderId)) return@execute Admission.Refused(currentState(attemptId))
            val admitted = jdbc.update(
                """UPDATE mp_checkout_attempts
                   SET state='POSTING',remote_work_kind=?,remote_work_id=?,updated_at=now()
                   WHERE id=? AND state IN ('CREATED','POSTING') AND remote_work_kind IS NULL""",
                RemoteWorkKind.CREATE.name, ownerId, attemptId,
            )
            if (admitted == 1) Admission.Admitted else Admission.Refused(currentState(attemptId))
        } ?: throw CommerceValidation("ATTEMPT_ADMISSION_FAILED")
        if (admission is Admission.Refused) return mapOf("state" to admission.state.name, "checkoutUrl" to null)
        val observation = try {
            commands.create(
                OfficialOrderCreateRequest(attempt.idempotencyKey, attempt.externalReference, attempt.amount, attempt.currency, attempt.requestHash),
            )
        } catch (error: RuntimeException) {
            // Adapter-level create failure: clear this CREATE owner, keep POSTING so a later retry can admit.
            // A true process death before this catch leaves the owner set and fails closed for terminal unpaid.
            clearOwnerKeepPosting(attemptId, ownerId, RemoteWorkKind.CREATE)
            throw error
        }
        return when (val decision = MpCheckoutAttemptPolicy.classifyCreation(observation)) {
            is CreationDecision.ReadyForRedirect -> {
                if (!properties.allowlistedCheckoutUrl(decision.checkoutUrl)) {
                    markQuarantined(attemptId, "CHECKOUT_URL_NOT_ALLOWLISTED", ownerId, RemoteWorkKind.CREATE)
                    return mapOf("state" to "QUARANTINED")
                }
                bind(attemptId, decision.providerOrderId, decision.checkoutUrl, ownerId, RemoteWorkKind.CREATE)
            }
            is CreationDecision.Recovery -> {
                recordCreateRecovery(attemptId, decision.reason, ownerId, RemoteWorkKind.CREATE)
                mapOf("state" to decision.reason.disposition.persistedState, "reason" to decision.reason.name)
            }
        }
    }

    fun recover(attemptId: Long): Map<String, Any?> {
        val attempt = load(attemptId)
        val ownerId = UUID.randomUUID()
        val admission = transactions.execute {
            val orderId = lockAttemptOrder(attemptId)
            if (unpaidRetryFenced(orderId)) return@execute Admission.Refused(currentState(attemptId))
            val admitted = jdbc.update(
                """UPDATE mp_checkout_attempts
                   SET state='RECOVERY_REQUIRED',error_sanitized=?,remote_work_kind=?,remote_work_id=?,updated_at=now()
                   WHERE id=? AND state IN ('CREATED','POSTING','RECOVERY_REQUIRED','READY_FOR_REDIRECT','AWAITING_RESULT')
                     AND remote_work_kind IS NULL""",
                RecoverSearchMarker.IN_FLIGHT.wire, RemoteWorkKind.SEARCH.name, ownerId, attemptId,
            )
            if (admitted == 1) Admission.Admitted else Admission.Refused(currentState(attemptId))
        } ?: throw CommerceValidation("ATTEMPT_ADMISSION_FAILED")
        if (admission is Admission.Refused) return mapOf("state" to admission.state.name, "checkoutUrl" to null)
        val queriedAt = jdbc.queryForObject("SELECT clock_timestamp()", OffsetDateTime::class.java)!!.toInstant()
        val window = SearchWindow(attempt.createdAt.minus(Duration.ofMinutes(5)), queriedAt.plus(Duration.ofMinutes(5)), queriedAt)
        val result = try {
            commands.search(
                OfficialOrderSearchQuery(attempt.externalReference, window.from, window.to, 1, 20),
            )
        } catch (error: RuntimeException) {
            // Controlled search failure: clear this SEARCH owner, keep RECOVERY_REQUIRED + in-flight marker
            // so a later recover can re-admit. Hard-crash without this catch leaves the owner set.
            clearOwnerKeepInFlightMarker(attemptId, ownerId, RemoteWorkKind.SEARCH)
            throw error
        }
        val decision = MpCheckoutAttemptPolicy.evaluateSearch(
            SearchEvaluationInput(
                attemptCreatedAt = attempt.createdAt,
                window = window,
                limits = SearchLimits(Duration.ofHours(24), 10),
                pagesFetched = result.pagesFetched,
                pagesExhausted = result.pagesExhausted,
                candidates = result.candidates,
                expected = ExpectedOrderIdentity(
                    attempt.externalReference, properties.expectedUserId, properties.expectedApplicationId,
                    attempt.amount, PaymentCurrency.fromWire(attempt.currency),
                ),
            ),
        )
        return when (decision) {
            is SearchDecision.Bind -> bind(attemptId, decision.providerOrderId, null, ownerId, RemoteWorkKind.SEARCH)
            is SearchDecision.Recovery -> {
                recordAuthoritativeRecovery(attemptId, decision.reason, ownerId, RemoteWorkKind.SEARCH)
                mapOf("state" to decision.reason.disposition.persistedState, "reason" to decision.reason.name)
            }
        }
    }

    private fun bind(
        attemptId: Long,
        providerOrderId: String,
        checkoutUrl: String?,
        ownerId: UUID,
        ownerKind: RemoteWorkKind,
    ): Map<String, Any?> {
        return transactions.execute {
            val fenced = unpaidRetryFenced(lockAttemptOrder(attemptId))
            val current = jdbc.query(
                "SELECT provider_order_id,state,checkout_url,remote_work_id FROM mp_checkout_attempts WHERE id=? FOR UPDATE",
                { rs, _ ->
                    BindRow(
                        rs.getString("provider_order_id"),
                        CheckoutAttemptState.fromWire(rs.getString("state")),
                        rs.getString("checkout_url"),
                        rs.getObject("remote_work_id", UUID::class.java),
                    )
                },
                attemptId,
            ).singleOrNull() ?: throw CommerceValidation("ATTEMPT_NOT_FOUND")
            if (current.ownerId != ownerId) {
                return@execute mapOf("state" to current.state.name, "providerOrderId" to current.providerOrderId, "checkoutUrl" to null)
            }
            if (!MpCheckoutAttemptPolicy.allowsRemoteBinding(current.state, fenced)) {
                return@execute mapOf("state" to current.state.name, "providerOrderId" to current.providerOrderId, "checkoutUrl" to null)
            }
            when (val decision = MpCheckoutAttemptPolicy.bind(current.providerOrderId, providerOrderId)) {
                is BindDecision.Bind, is BindDecision.Replay -> {
                    val url = checkoutUrl ?: jdbc.queryForObject("SELECT checkout_url FROM mp_checkout_attempts WHERE id=?", String::class.java, attemptId)
                    val cleared = jdbc.update(
                        """UPDATE mp_checkout_attempts
                           SET provider_order_id=?,checkout_url=COALESCE(?,checkout_url),state='READY_FOR_REDIRECT',
                               error_sanitized=NULL,remote_work_kind=NULL,remote_work_id=NULL,updated_at=now()
                           WHERE id=? AND remote_work_kind=? AND remote_work_id=?""",
                        providerOrderId, url, attemptId, ownerKind.name, ownerId,
                    )
                    if (cleared == 0) {
                        return@execute mapOf("state" to current.state.name, "providerOrderId" to current.providerOrderId, "checkoutUrl" to null)
                    }
                    mapOf("state" to "READY_FOR_REDIRECT", "providerOrderId" to providerOrderId, "checkoutUrl" to url)
                }
                is BindDecision.Conflict -> {
                    markQuarantined(attemptId, "PROVIDER_ORDER_CONFLICT", ownerId, ownerKind)
                    mapOf("state" to "QUARANTINED")
                }
                is BindDecision.Recovery -> {
                    recordAuthoritativeRecovery(attemptId, decision.reason, ownerId, ownerKind)
                    mapOf("state" to decision.reason.disposition.persistedState)
                }
            }
        } ?: mapOf("state" to "RECOVERY_REQUIRED")
    }

    private fun recordCreateRecovery(attemptId: Long, reason: RecoveryReason, ownerId: UUID, ownerKind: RemoteWorkKind) {
        when (reason.disposition) {
            RecoveryDisposition.RETRYABLE -> markInconclusiveRecovery(attemptId, reason.name, ownerId, ownerKind)
            RecoveryDisposition.QUARANTINE -> markQuarantined(attemptId, reason.name, ownerId, ownerKind)
        }
    }

    private fun recordAuthoritativeRecovery(attemptId: Long, reason: RecoveryReason, ownerId: UUID, ownerKind: RemoteWorkKind) {
        when (reason.disposition) {
            RecoveryDisposition.RETRYABLE -> markRecovery(attemptId, reason.name, ownerId, ownerKind)
            RecoveryDisposition.QUARANTINE -> markQuarantined(attemptId, reason.name, ownerId, ownerKind)
        }
    }

    private fun markRecovery(attemptId: Long, reason: String, ownerId: UUID, ownerKind: RemoteWorkKind) {
        transactions.executeWithoutResult {
            lockAttemptOrder(attemptId)
            jdbc.update(
                """UPDATE mp_checkout_attempts
                   SET state='RECOVERY_REQUIRED',error_sanitized=?,remote_work_kind=NULL,remote_work_id=NULL,updated_at=now()
                   WHERE id=? AND remote_work_kind=? AND remote_work_id=?
                     AND state IN ('CREATED','POSTING','RECOVERY_REQUIRED','READY_FOR_REDIRECT','AWAITING_RESULT')""",
                reason.take(200), attemptId, ownerKind.name, ownerId,
            )
        }
    }

    private fun markInconclusiveRecovery(attemptId: Long, reason: String, ownerId: UUID, ownerKind: RemoteWorkKind) {
        transactions.executeWithoutResult {
            lockAttemptOrder(attemptId)
            jdbc.update(
                """UPDATE mp_checkout_attempts
                   SET state='RECOVERY_REQUIRED',error_sanitized=?,remote_work_kind=NULL,remote_work_id=NULL,updated_at=now()
                   WHERE id=? AND remote_work_kind=? AND remote_work_id=?
                     AND state IN ('CREATED','POSTING','RECOVERY_REQUIRED')""",
                reason.take(200), attemptId, ownerKind.name, ownerId,
            )
        }
    }

    private fun markQuarantined(attemptId: Long, reason: String, ownerId: UUID, ownerKind: RemoteWorkKind) {
        transactions.executeWithoutResult {
            lockAttemptOrder(attemptId)
            jdbc.update(
                """UPDATE mp_checkout_attempts
                   SET state='QUARANTINED',error_sanitized=?,remote_work_kind=NULL,remote_work_id=NULL,updated_at=now()
                   WHERE id=? AND remote_work_kind=? AND remote_work_id=?
                     AND state IN ('CREATED','POSTING','RECOVERY_REQUIRED','READY_FOR_REDIRECT','AWAITING_RESULT')""",
                reason.take(200), attemptId, ownerKind.name, ownerId,
            )
        }
    }

    private fun clearOwnerKeepInFlightMarker(attemptId: Long, ownerId: UUID, ownerKind: RemoteWorkKind) {
        transactions.executeWithoutResult {
            lockAttemptOrder(attemptId)
            jdbc.update(
                """UPDATE mp_checkout_attempts
                   SET remote_work_kind=NULL,remote_work_id=NULL,updated_at=now()
                   WHERE id=? AND remote_work_kind=? AND remote_work_id=?
                     AND state='RECOVERY_REQUIRED' AND error_sanitized=?""",
                attemptId, ownerKind.name, ownerId, RecoverSearchMarker.IN_FLIGHT.wire,
            )
        }
    }

    private fun clearOwnerKeepPosting(attemptId: Long, ownerId: UUID, ownerKind: RemoteWorkKind) {
        transactions.executeWithoutResult {
            lockAttemptOrder(attemptId)
            jdbc.update(
                """UPDATE mp_checkout_attempts
                   SET remote_work_kind=NULL,remote_work_id=NULL,updated_at=now()
                   WHERE id=? AND remote_work_kind=? AND remote_work_id=? AND state='POSTING'""",
                attemptId, ownerKind.name, ownerId,
            )
        }
    }

    private data class BindRow(
        val providerOrderId: String?,
        val state: CheckoutAttemptState,
        val checkoutUrl: String?,
        val ownerId: UUID?,
    )

    private sealed interface Admission {
        object Admitted : Admission
        class Refused(val state: CheckoutAttemptState) : Admission
    }

    private val RecoveryDisposition.persistedState: String
        get() = when (this) {
            RecoveryDisposition.RETRYABLE -> "RECOVERY_REQUIRED"
            RecoveryDisposition.QUARANTINE -> "QUARANTINED"
        }

    private fun lockAttemptOrder(attemptId: Long): Long {
        val orderId = jdbc.query("SELECT order_id FROM mp_checkout_attempts WHERE id=?", { rs, _ -> rs.getLong("order_id") }, attemptId).singleOrNull() ?: throw CommerceValidation("ATTEMPT_NOT_FOUND")
        jdbc.query("SELECT id FROM orders WHERE id=? FOR UPDATE", { rs, _ -> rs.getLong("id") }, orderId)
        return orderId
    }

    /** Must run inside the transaction that already holds the order row lock. */
    private fun unpaidRetryFenced(orderId: Long): Boolean =
        jdbc.queryForObject("SELECT EXISTS (SELECT 1 FROM loyalty_unpaid_retry_fences WHERE order_id=?)", Boolean::class.java, orderId) == true

    private fun currentState(attemptId: Long): CheckoutAttemptState =
        CheckoutAttemptState.fromWire(jdbc.queryForObject("SELECT state FROM mp_checkout_attempts WHERE id=?", String::class.java, attemptId))

    private fun load(attemptId: Long): StoredAttempt = jdbc.query(
        "SELECT id,order_id,external_reference,idempotency_key,request_hash,amount,currency,created_at FROM mp_checkout_attempts WHERE id=?",
        { rs, _ ->
            StoredAttempt(
                rs.getLong("id"), rs.getLong("order_id"), rs.getString("external_reference"),
                rs.getObject("idempotency_key", UUID::class.java), rs.getString("request_hash"),
                rs.getBigDecimal("amount"), rs.getString("currency"),
                rs.getObject("created_at", OffsetDateTime::class.java).toInstant(),
            )
        },
        attemptId,
    ).firstOrNull() ?: throw CommerceValidation("ATTEMPT_NOT_FOUND")

    private data class OrderLock(
        val id: Long,
        val status: OrderStatus,
        val total: BigDecimal,
        val currency: String,
        val paymentId: Long,
        val paymentStatus: PaymentStatus,
    )

    private data class StoredAttempt(
        val id: Long,
        val orderId: Long,
        val externalReference: String,
        val idempotencyKey: UUID,
        val requestHash: String,
        val amount: BigDecimal,
        val currency: String,
        val createdAt: Instant,
    )

    private data class ExistingAttempt(val id: Long, val state: CheckoutAttemptState, val checkoutUrl: String?)

    private data class LatestAttempt(val attempt: ExistingAttempt?, val unpaidRetryFenced: Boolean)
}
