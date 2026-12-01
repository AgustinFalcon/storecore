package com.storecore.loyalty.application

import com.storecore.commerce.domain.CheckoutAttemptState
import com.storecore.commerce.domain.PaymentStatus
import com.storecore.loyalty.domain.*
import java.math.BigDecimal
import java.time.Instant
import java.util.UUID

/** Raw persisted NUMERIC values are decimal major units, never pre-rounded minor units. */
data class LoyaltyPersistedObservedApplication(val id: String?, val transition: String?, val inboxId: String?,
    val attemptId: String?, val providerOrderId: String?, val currency: String?, val confirmed: String?, val appliedAt: String?)
data class LoyaltyPersistedObservedInbox(val id: String?, val disposition: String?, val queryDataId: String?, val providerOrderCandidate: String?)
data class LoyaltyPersistedObservedAttempt(val id: String?, val paymentId: String?, val state: String?,
    val providerOrderId: String?, val currency: String?, val amount: String?)
data class LoyaltyPersistedObservedPayment(val id: String?, val orderId: String?, val provider: String?,
    val externalReference: String?, val providerPaymentId: String?, val status: String?, val currency: String?, val amount: String?)
data class LoyaltyPersistedObservedTransaction(val id: String?, val attemptId: String?, val providerPaymentId: String?,
    val providerOrderId: String?, val status: String?, val detail: String?, val currency: String?, val total: String?, val paid: String?)
data class LoyaltyPersistedObservedReversal(val id: String?, val attemptId: String?, val providerOrderId: String?,
    val providerPaymentId: String?, val refundId: String?, val chargebackId: String?, val kind: String?, val review: String?)
data class LoyaltyPersistedObservedIncident(val id: String?, val attemptId: String?, val orderId: String?, val kind: String?, val review: String?)
data class LoyaltyPersistedObservedFence(val orderId: String?, val reservationId: String?, val applicationId: String?)
data class LoyaltyPersistedObservationBinding(val orderId: String?, val reservationId: String?,
    val bindingHash: String?, val quoteHash: String?, val reservationHash: String?)

/** Required memberships have no defaults. A future locked reader must establish their completeness. */
data class LoyaltyPersistedTerminalObservation(val orderId: String?, val binding: LoyaltyPersistedObservationBinding?,
    val applications: List<LoyaltyPersistedObservedApplication?>?, val inboxes: List<LoyaltyPersistedObservedInbox?>?,
    val attempts: List<LoyaltyPersistedObservedAttempt?>?, val payments: List<LoyaltyPersistedObservedPayment?>?,
    val transactions: List<LoyaltyPersistedObservedTransaction?>?, val reversals: List<LoyaltyPersistedObservedReversal?>?,
    val incidents: List<LoyaltyPersistedObservedIncident?>?, val fence: LoyaltyPersistedObservedFence?)

sealed interface LoyaltyTerminalObservationTranslation {
    data class Decoded(val observation: LoyaltyTerminalObservation) : LoyaltyTerminalObservationTranslation
    data object Unknown : LoyaltyTerminalObservationTranslation
}

/** One persisted boundary, no operational authority or caller. The domain always rebuilds the hash. */
object LoyaltyTerminalObservationTranslator {
    fun fromWire(input: LoyaltyPersistedTerminalObservation?): LoyaltyTerminalObservationTranslation {
        val unknown = LoyaltyTerminalObservationTranslation.Unknown
        input ?: return unknown
        val orderId = id(input.orderId) ?: return unknown
        val rawBinding = input.binding ?: return unknown
        val binding = LoyaltyTerminalBindingIdentity.create(id(rawBinding.orderId) ?: return unknown,
            uuid(rawBinding.reservationId) ?: return unknown,
            LoyaltyFingerprint.fromWire(rawBinding.bindingHash) ?: return unknown,
            LoyaltyFingerprint.fromWire(rawBinding.quoteHash) ?: return unknown,
            LoyaltyFingerprint.fromWire(rawBinding.reservationHash) ?: return unknown) ?: return unknown
        val applications = rows(input.applications, ::application) ?: return unknown
        val inboxes = rows(input.inboxes, ::inbox) ?: return unknown
        val attempts = rows(input.attempts, ::attempt) ?: return unknown
        val payments = rows(input.payments, ::payment) ?: return unknown
        val transactions = rows(input.transactions, ::transaction) ?: return unknown
        val reversals = rows(input.reversals, ::reversal) ?: return unknown
        val incidents = rows(input.incidents, ::incident) ?: return unknown
        val fence = input.fence?.let { fence(it) ?: return unknown }
        val observation = LoyaltyTerminalObservation.create(orderId, binding, applications, inboxes, attempts,
            payments, transactions, reversals, incidents, fence) ?: return unknown
        return LoyaltyTerminalObservationTranslation.Decoded(observation)
    }

    private fun application(row: LoyaltyPersistedObservedApplication): LoyaltyObservedApplication? {
        return LoyaltyObservedApplication(id(row.id) ?: return null, LoyaltyCommercialTransition.fromWire(row.transition),
            id(row.inboxId) ?: return null, id(row.attemptId) ?: return null, row.providerOrderId ?: return null,
            LoyaltyEvidenceCurrency.fromWire(row.currency), money(row.confirmed, row.currency) ?: return null,
            instant(row.appliedAt) ?: return null)
    }

    private fun inbox(row: LoyaltyPersistedObservedInbox): LoyaltyObservedInbox? {
        return LoyaltyObservedInbox(id(row.id) ?: return null, LoyaltyAuthorityInboxDisposition.fromWire(row.disposition),
            row.queryDataId ?: return null, row.providerOrderCandidate ?: return null)
    }

    private fun attempt(row: LoyaltyPersistedObservedAttempt): LoyaltyObservedAttempt? {
        return LoyaltyObservedAttempt(id(row.id) ?: return null, id(row.paymentId) ?: return null,
            CheckoutAttemptState.fromWire(row.state), row.providerOrderId, LoyaltyEvidenceCurrency.fromWire(row.currency),
            money(row.amount, row.currency) ?: return null)
    }

    private fun payment(row: LoyaltyPersistedObservedPayment): LoyaltyObservedPayment? {
        return LoyaltyObservedPayment(id(row.id) ?: return null, id(row.orderId) ?: return null,
            LoyaltyPaymentProvider.fromWire(row.provider), row.externalReference ?: return null, row.providerPaymentId,
            PaymentStatus.fromWire(row.status), LoyaltyEvidenceCurrency.fromWire(row.currency), money(row.amount, row.currency) ?: return null)
    }

    private fun transaction(row: LoyaltyPersistedObservedTransaction): LoyaltyObservedTransaction? {
        return LoyaltyObservedTransaction(id(row.id) ?: return null, id(row.attemptId) ?: return null,
            row.providerPaymentId ?: return null, row.providerOrderId ?: return null,
            LoyaltyObservedProviderStatus.fromWire(row.status), row.detail?.let(LoyaltyObservedProviderDetail::fromWire),
            money(row.total, row.currency) ?: return null, money(row.paid, row.currency) ?: return null)
    }

    private fun reversal(row: LoyaltyPersistedObservedReversal): LoyaltyObservedReversal? {
        return LoyaltyObservedReversal(id(row.id) ?: return null, id(row.attemptId) ?: return null, row.providerOrderId ?: return null,
            row.providerPaymentId, row.refundId, row.chargebackId, LoyaltyObservedReversalKind.fromWire(row.kind),
            LoyaltyObservedReviewState.fromWire(row.review))
    }

    private fun incident(row: LoyaltyPersistedObservedIncident): LoyaltyObservedIncident? {
        val attemptId = row.attemptId?.let { id(it) ?: return null }
        return LoyaltyObservedIncident(id(row.id) ?: return null, attemptId, id(row.orderId) ?: return null,
            LoyaltyObservedIncidentKind.fromWire(row.kind), LoyaltyObservedReviewState.fromWire(row.review))
    }

    private fun fence(row: LoyaltyPersistedObservedFence): LoyaltyObservedFence? {
        return LoyaltyObservedFence(id(row.orderId) ?: return null, uuid(row.reservationId) ?: return null, id(row.applicationId) ?: return null)
    }

    private fun id(raw: String?) = LoyaltyPoints.fromWire(raw)?.value?.takeIf { it > 0 }
    private fun uuid(raw: String?): UUID? = raw?.let { value ->
        runCatching { UUID.fromString(value) }.getOrNull()?.takeIf { it != UUID(0, 0) && it.toString() == value }
    }
    private fun money(raw: String?, currency: String?): LoyaltyMinorUnits? {
        if (raw == null || !raw.matches(Regex("[0-9]+(?:\\.[0-9]+)?"))) return null
        return runCatching { BigDecimal(raw) }.getOrNull()?.let {
            LoyaltyObservationScalars.minor(it, LoyaltyEvidenceCurrency.fromWire(currency))
        }
    }
    private fun instant(raw: String?): Instant? = raw?.let { value ->
        runCatching { Instant.parse(value) }.getOrNull()?.takeIf { LoyaltyObservationScalars.instant(it) == value }
    }
    private fun <P : Any, D : Any> rows(input: List<P?>?, translate: (P) -> D?): List<D>? {
        input ?: return null
        return input.map { translate(it ?: return null) ?: return null }
    }
}
