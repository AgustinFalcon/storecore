package com.storecore.loyalty.domain

import com.storecore.commerce.domain.CheckoutAttemptState
import com.storecore.commerce.domain.PaymentStatus
import java.time.Instant

/** Persisted commercial transition; a reporting payment classification is never authority. */
enum class LoyaltyCommercialTransition {
    PAYMENT_ACCREDITED, PAYMENT_REJECTED, PAYMENT_CANCELLED, UNKNOWN;
    val isUnpaid: Boolean get() = this == PAYMENT_REJECTED || this == PAYMENT_CANCELLED
    val currentPaymentStatus: PaymentStatus? get() = when (this) {
        PAYMENT_ACCREDITED -> PaymentStatus.APPROVED
        PAYMENT_REJECTED -> PaymentStatus.REJECTED
        PAYMENT_CANCELLED -> PaymentStatus.CANCELLED
        UNKNOWN -> null
    }
    companion object { fun fromWire(raw: String?) = entries.firstOrNull { it.name == raw } ?: UNKNOWN }
}
enum class LoyaltyAuthorityInboxDisposition {
    PROCESSABLE, QUARANTINED, UNKNOWN;
    companion object { fun fromWire(raw: String?) = entries.firstOrNull { it.name == raw } ?: UNKNOWN }
}
enum class LoyaltyTerminalAuthorityReason {
    NO_APPLICATION, CORRUPT_EVIDENCE, CORRELATION_MISMATCH, MONEY_MISMATCH, FUTURE_APPLICATION,
    DUPLICATE_ACCREDITATION, COMPETING_ATTEMPT, FUNDED_REVERSAL, UNRESOLVED_INCIDENT, CONTRADICTORY_PAYMENT,
}

internal data class LoyaltyTerminalApplication(val id: Long, val inboxId: Long, val attemptId: Long, val orderId: Long,
    val providerOrderId: String, val transition: LoyaltyCommercialTransition, val confirmed: LoyaltyMinorUnits,
    val currency: LoyaltyEvidenceCurrency, val appliedAt: Instant)
internal data class LoyaltyTerminalInbox(val id: Long, val providerOrderId: String, val queryProviderOrderId: String,
    val disposition: LoyaltyAuthorityInboxDisposition)
internal data class LoyaltyTerminalAttempt(val id: Long, val orderId: Long, val paymentId: Long, val providerOrderId: String?,
    val state: CheckoutAttemptState, val amount: LoyaltyMinorUnits, val currency: LoyaltyEvidenceCurrency)
internal data class LoyaltyTerminalPayment(val id: Long, val orderId: Long, val status: PaymentStatus,
    val amount: LoyaltyMinorUnits, val currency: LoyaltyEvidenceCurrency)

/** Only the policy can produce a correlated witness. No provider payload or mutable order status escapes. */
class LoyaltyTerminalWitness internal constructor(
    val applicationId: Long, val inboxId: Long, val attemptId: Long, val paymentId: Long,
    val orderId: Long, val customerId: Long, val providerOrderId: String,
    val transition: LoyaltyCommercialTransition, val total: LoyaltyMinorUnits, val appliedAt: Instant,
    accountedAttemptIds: List<Long>,
) {
    val policy = LoyaltyPolicyId.V1
    val accountedAttemptIds: List<Long> = java.util.List.copyOf(accountedAttemptIds.sorted())
    val hash = LoyaltyFingerprint.canonical(listOf("loyalty-terminal-authority-v1", applicationId.toString(), inboxId.toString(),
        attemptId.toString(), paymentId.toString(), orderId.toString(), customerId.toString(), providerOrderId,
        transition.name, total.value.toString(), LoyaltyEvidenceCurrency.ARS.wire, policy.wire, appliedAt.toString()) +
        this.accountedAttemptIds.map(Long::toString))
}

sealed interface LoyaltyTerminalAuthority {
    class Accredited internal constructor(val witness: LoyaltyTerminalWitness) : LoyaltyTerminalAuthority
    class VerifiedUnpaid internal constructor(val witness: LoyaltyTerminalWitness) : LoyaltyTerminalAuthority
    class Pending(val reason: LoyaltyTerminalAuthorityReason) : LoyaltyTerminalAuthority
    class Unavailable(val reason: LoyaltyTerminalAuthorityReason) : LoyaltyTerminalAuthority
    data object Unknown : LoyaltyTerminalAuthority
}

/** Facts must cover the complete order, including orphan payments and every attempt, under the future writer's locks. */
internal object LoyaltyTerminalAuthorityPolicy {
    fun assess(orderId: Long, customerId: Long, total: LoyaltyMinorUnits, currency: LoyaltyEvidenceCurrency,
               applications: List<LoyaltyTerminalApplication>, inboxes: List<LoyaltyTerminalInbox>,
               attempts: List<LoyaltyTerminalAttempt>, payments: List<LoyaltyTerminalPayment>,
               unresolvedIncident: Boolean, fundedReversal: Boolean, observedAt: Instant): LoyaltyTerminalAuthority {
        fun unavailable(reason: LoyaltyTerminalAuthorityReason) = LoyaltyTerminalAuthority.Unavailable(reason)
        if (applications.any { it.transition == LoyaltyCommercialTransition.UNKNOWN } ||
            inboxes.any { it.disposition == LoyaltyAuthorityInboxDisposition.UNKNOWN } ||
            attempts.any { it.state == CheckoutAttemptState.UNKNOWN } || payments.any { it.status == PaymentStatus.UNKNOWN })
            return LoyaltyTerminalAuthority.Unknown
        if (listOf(applications.map { it.id }, inboxes.map { it.id }, attempts.map { it.id }, payments.map { it.id })
                .any { ids -> ids.toSet().size != ids.size }) return unavailable(LoyaltyTerminalAuthorityReason.CORRUPT_EVIDENCE)
        if (currency != LoyaltyEvidenceCurrency.ARS || attempts.any { it.currency != currency || it.amount != total } ||
            payments.any { it.currency != currency || it.amount != total } || applications.any { it.currency != currency })
            return unavailable(LoyaltyTerminalAuthorityReason.MONEY_MISMATCH)
        if (unresolvedIncident) return unavailable(LoyaltyTerminalAuthorityReason.UNRESOLVED_INCIDENT)
        if (fundedReversal) return unavailable(LoyaltyTerminalAuthorityReason.FUNDED_REVERSAL)
        if (attempts.any { it.orderId != orderId } || payments.any { it.orderId != orderId } || applications.any { it.orderId != orderId })
            return unavailable(LoyaltyTerminalAuthorityReason.CORRELATION_MISMATCH)
        if (applications.any { it.appliedAt > observedAt }) return unavailable(LoyaltyTerminalAuthorityReason.FUTURE_APPLICATION)
        val byAttempt = attempts.associateBy { it.id }
        val byPayment = payments.associateBy { it.id }
        val byInbox = inboxes.associateBy { it.id }
        if (attempts.any { it.paymentId !in byPayment } || payments.any { payment -> attempts.none { it.paymentId == payment.id } })
            return unavailable(LoyaltyTerminalAuthorityReason.CORRELATION_MISMATCH)
        for (application in applications) {
            val attempt = byAttempt[application.attemptId] ?: return unavailable(LoyaltyTerminalAuthorityReason.CORRELATION_MISMATCH)
            val inbox = byInbox[application.inboxId] ?: return unavailable(LoyaltyTerminalAuthorityReason.CORRELATION_MISMATCH)
            if (inbox.disposition != LoyaltyAuthorityInboxDisposition.PROCESSABLE ||
                inbox.providerOrderId != application.providerOrderId || inbox.queryProviderOrderId != application.providerOrderId ||
                attempt.providerOrderId != application.providerOrderId)
                return unavailable(LoyaltyTerminalAuthorityReason.CORRELATION_MISMATCH)
        }
        val credits = applications.filter { it.transition == LoyaltyCommercialTransition.PAYMENT_ACCREDITED }
        if (credits.size > 1) return unavailable(LoyaltyTerminalAuthorityReason.DUPLICATE_ACCREDITATION)
        val creditedAttempt = credits.singleOrNull()?.attemptId
        // Payment identity alone cannot discharge another attempt's authority obligation.
        if (payments.any { payment -> payment.status in setOf(PaymentStatus.APPROVED, PaymentStatus.REFUNDED, PaymentStatus.CHARGED_BACK) &&
                attempts.none { it.id == creditedAttempt && it.paymentId == payment.id } })
            return unavailable(LoyaltyTerminalAuthorityReason.CONTRADICTORY_PAYMENT)
        if (applications.isEmpty()) return LoyaltyTerminalAuthority.Pending(LoyaltyTerminalAuthorityReason.NO_APPLICATION)
        val applicationsByPayment = applications.groupBy { byAttempt.getValue(it.attemptId).paymentId }
        for (payment in payments) {
            val history = applicationsByPayment[payment.id]
                ?: return unavailable(LoyaltyTerminalAuthorityReason.COMPETING_ATTEMPT)
            // Accreditation owns the shared payment's current state; earlier retries retain their own zero-paid proof.
            val currentSource = history.singleOrNull { it.transition == LoyaltyCommercialTransition.PAYMENT_ACCREDITED }
                ?: history.maxWith(compareBy<LoyaltyTerminalApplication> { it.appliedAt }.thenBy { it.id })
            if (payment.status != currentSource.transition.currentPaymentStatus)
                return unavailable(LoyaltyTerminalAuthorityReason.CONTRADICTORY_PAYMENT)
        }
        fun unpaidProven(attempt: LoyaltyTerminalAttempt): Boolean {
            val application = applications.singleOrNull { it.attemptId == attempt.id } ?: return false
            // Historical zero-paid proof belongs to this attempt, even when a later attempt shares its payment row.
            return attempt.state == CheckoutAttemptState.TERMINAL_UNPAID_VERIFIED && application.confirmed.value == 0L && application.transition.isUnpaid
        }
        val source = credits.singleOrNull() ?: applications.maxWith(compareBy<LoyaltyTerminalApplication> { it.appliedAt }.thenBy { it.id })
        val sourceAttempt = byAttempt.getValue(source.attemptId)
        if (credits.isNotEmpty()) {
            if (source.confirmed != total || sourceAttempt.state != CheckoutAttemptState.ACCREDITED)
                return unavailable(LoyaltyTerminalAuthorityReason.CONTRADICTORY_PAYMENT)
            if (applications.count { it.attemptId == source.attemptId } != 1 || attempts.any { it.id != source.attemptId && !unpaidProven(it) })
                return unavailable(LoyaltyTerminalAuthorityReason.COMPETING_ATTEMPT)
        } else if (attempts.isEmpty() || attempts.any { !unpaidProven(it) } ||
            payments.any { it.status != PaymentStatus.REJECTED && it.status != PaymentStatus.CANCELLED })
            return unavailable(LoyaltyTerminalAuthorityReason.COMPETING_ATTEMPT)
        val witness = LoyaltyTerminalWitness(source.id, source.inboxId, source.attemptId, sourceAttempt.paymentId,
            orderId, customerId, source.providerOrderId, source.transition, total, source.appliedAt, attempts.map { it.id })
        return if (credits.isNotEmpty()) LoyaltyTerminalAuthority.Accredited(witness) else LoyaltyTerminalAuthority.VerifiedUnpaid(witness)
    }
}
