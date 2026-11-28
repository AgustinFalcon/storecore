package com.storecore.loyalty.application

import com.storecore.commerce.domain.CheckoutAttemptState
import com.storecore.commerce.domain.PaymentStatus
import com.storecore.loyalty.domain.*
import java.time.Instant

/** Amounts are canonical integer ARS minor units, converted exactly from NUMERIC by the future JDBC adapter. */
data class LoyaltyPersistedTerminalApplication(val id: String?, val inboxId: String?, val attemptId: String?, val orderId: String?,
    val providerOrderId: String?, val transition: String?, val confirmedMinor: String?, val currency: String?, val appliedAt: Instant)
data class LoyaltyPersistedTerminalInbox(val id: String?, val providerOrderId: String?, val queryProviderOrderId: String?, val disposition: String?)
data class LoyaltyPersistedTerminalAttempt(val id: String?, val orderId: String?, val paymentId: String?, val providerOrderId: String?,
    val state: String?, val amountMinor: String?, val currency: String?)
data class LoyaltyPersistedTerminalPayment(val id: String?, val orderId: String?, val status: String?, val amountMinor: String?, val currency: String?)
data class LoyaltyPersistedTerminalInput(val orderId: String?, val customerId: String?, val totalMinor: String?, val currency: String?,
    val applications: List<LoyaltyPersistedTerminalApplication>, val inboxes: List<LoyaltyPersistedTerminalInbox>,
    val attempts: List<LoyaltyPersistedTerminalAttempt>, val payments: List<LoyaltyPersistedTerminalPayment>,
    val unresolvedIncident: Boolean, val fundedReversal: Boolean)

/** The only persisted-input translator for the pure E1 authority; this installs no reader, bean or runtime port. */
object LoyaltyTerminalAuthorityTranslator {
    fun fromWire(input: LoyaltyPersistedTerminalInput, observedAt: Instant): LoyaltyTerminalAuthority {
        fun corrupt() = LoyaltyTerminalAuthority.Unavailable(LoyaltyTerminalAuthorityReason.CORRUPT_EVIDENCE)
        val orderId = id(input.orderId) ?: return corrupt()
        val customerId = id(input.customerId) ?: return corrupt()
        val total = LoyaltyMinorUnits.fromWire(input.totalMinor) ?: return corrupt()
        val applications = input.applications.map { row ->
            LoyaltyTerminalApplication(id(row.id) ?: return corrupt(), id(row.inboxId) ?: return corrupt(),
                id(row.attemptId) ?: return corrupt(), id(row.orderId) ?: return corrupt(),
                provider(row.providerOrderId) ?: return corrupt(), LoyaltyCommercialTransition.fromWire(row.transition),
                LoyaltyMinorUnits.fromWire(row.confirmedMinor) ?: return corrupt(), LoyaltyEvidenceCurrency.fromWire(row.currency), row.appliedAt)
        }
        val inboxes = input.inboxes.map { row -> LoyaltyTerminalInbox(id(row.id) ?: return corrupt(),
            provider(row.providerOrderId) ?: return corrupt(), provider(row.queryProviderOrderId) ?: return corrupt(),
            LoyaltyAuthorityInboxDisposition.fromWire(row.disposition)) }
        val attempts = input.attempts.map { row ->
            val provider = if (row.providerOrderId == null) null else provider(row.providerOrderId) ?: return corrupt()
            LoyaltyTerminalAttempt(id(row.id) ?: return corrupt(), id(row.orderId) ?: return corrupt(),
                id(row.paymentId) ?: return corrupt(), provider, CheckoutAttemptState.fromWire(row.state),
                LoyaltyMinorUnits.fromWire(row.amountMinor) ?: return corrupt(), LoyaltyEvidenceCurrency.fromWire(row.currency))
        }
        val payments = input.payments.map { row -> LoyaltyTerminalPayment(id(row.id) ?: return corrupt(),
            id(row.orderId) ?: return corrupt(), PaymentStatus.fromWire(row.status),
            LoyaltyMinorUnits.fromWire(row.amountMinor) ?: return corrupt(), LoyaltyEvidenceCurrency.fromWire(row.currency)) }
        return LoyaltyTerminalAuthorityPolicy.assess(orderId, customerId, total, LoyaltyEvidenceCurrency.fromWire(input.currency),
            applications, inboxes, attempts, payments, input.unresolvedIncident, input.fundedReversal, observedAt)
    }
    private fun id(raw: String?) = LoyaltyPoints.fromWire(raw)?.value?.takeIf { it > 0 }
    private fun provider(raw: String?): String? = raw?.takeIf { value ->
        value.isNotBlank() && value == value.trim() && value.length <= 128 && value.none(Char::isISOControl) &&
            runCatching { value.loyaltyCanonicalUtf8() }.isSuccess
    }
}
