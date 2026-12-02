package com.storecore.commerce.infrastructure.mporders

import com.storecore.commerce.domain.RecoverSearchMarker
import com.storecore.configuration.application.CapabilityDecisionPort
import com.storecore.configuration.domain.CapabilityActor
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.scheduling.annotation.Scheduled
import org.springframework.stereotype.Service
import org.springframework.transaction.support.TransactionTemplate

/**
 * E34-B stuck-marker driver: sole SYSTEM-scoped `@Scheduled` sibling of [MpOrderApplicationWorker]
 * that selects only `RECOVERY_REQUIRED` + `RECOVER_SEARCH_IN_FLIGHT` rows whose `updated_at` is older
 * than the stated backoff, compare-and-swaps that `updated_at`, then calls existing [MpCheckoutAttemptService.recover].
 * No public/admin recover route. No settlement activation.
 */
@Service
@ConditionalOnMpOrdersAdapter
class StuckMarkerRecoverDriver(
    private val jdbc: JdbcTemplate,
    private val transactions: TransactionTemplate,
    private val attempts: MpCheckoutAttemptService,
    private val properties: MpOrdersProperties,
    private val capabilities: CapabilityDecisionPort,
) {
    @Scheduled(
        initialDelayString = "\${storecore.integrations.refetch-delay-ms:30000}",
        fixedDelayString = "\${storecore.integrations.refetch-delay-ms:30000}",
    )
    fun tick() {
        if (!properties.adapterEnabled() || !properties.identityReady()) return
        runCatching { process() }
    }

    fun process(): Int {
        capabilities.decide("PAYMENTS_MP", "CLAIM_CHECKOUT", CapabilityActor.System)
        if (!properties.adapterEnabled() || !properties.identityReady()) return 0
        val backoffMs = properties.stuckMarkerBackoffMs.coerceAtLeast(0L)
        val candidates = jdbc.query(
            """SELECT id FROM mp_checkout_attempts
               WHERE state='RECOVERY_REQUIRED'
                 AND error_sanitized=?
                 AND updated_at < clock_timestamp() - make_interval(secs => ?::double precision / 1000.0)
               ORDER BY updated_at ASC, id ASC
               LIMIT 20""",
            { rs, _ -> rs.getLong("id") },
            RecoverSearchMarker.IN_FLIGHT.wire,
            backoffMs,
        )
        return candidates.count { attemptId ->
            val claimed = transactions.execute {
                jdbc.update(
                    """UPDATE mp_checkout_attempts
                       SET updated_at=clock_timestamp()
                       WHERE id=?
                         AND state='RECOVERY_REQUIRED'
                         AND error_sanitized=?
                         AND updated_at < clock_timestamp() - make_interval(secs => ?::double precision / 1000.0)""",
                    attemptId,
                    RecoverSearchMarker.IN_FLIGHT.wire,
                    backoffMs,
                )
            } ?: 0
            if (claimed != 1) return@count false
            runCatching { attempts.recover(attemptId) }.isSuccess
        }
    }
}
