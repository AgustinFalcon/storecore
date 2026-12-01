package com.storecore.loyalty.domain

import com.storecore.commerce.domain.CheckoutAttemptState
import com.storecore.commerce.domain.PaymentStatus
import java.math.BigDecimal
import java.time.Instant
import java.time.format.DateTimeFormatterBuilder
import java.util.UUID

object LoyaltyObservationScalars {
    fun minor(amount: BigDecimal, currency: LoyaltyEvidenceCurrency): LoyaltyMinorUnits? =
        if (currency != LoyaltyEvidenceCurrency.ARS) null else runCatching {
            LoyaltyMinorUnits.of(amount.movePointRight(2).longValueExact())
        }.getOrNull()

    fun instant(value: Instant): String? = if (value.nano % 1_000 != 0) null else
        runCatching { DateTimeFormatterBuilder().appendInstant(6).toFormatter().format(value) }.getOrNull()
}

enum class LoyaltyPaymentProvider {
    MERCADO_PAGO, UNKNOWN;
    companion object { fun fromWire(raw: String?) = entries.firstOrNull { it.name == raw } ?: UNKNOWN }
}
enum class LoyaltyObservedProviderStatus(val wire: String) {
    CREATED("created"), PROCESSING("processing"), PROCESSED("processed"), FAILED("failed"), CANCELED("canceled"),
    CANCELLED("cancelled"), REFUNDED("refunded"), CHARGED_BACK("charged_back"), UNKNOWN("UNKNOWN");
    companion object { fun fromWire(raw: String?) = entries.firstOrNull { it.wire == raw } ?: UNKNOWN }
}
enum class LoyaltyObservedProviderDetail(val wire: String) {
    ACCREDITED("accredited"), ACTION_REQUIRED("action_required"), REJECTED("rejected"), BY_COLLECTOR("by_collector"),
    REFUNDED("refunded"), PARTIALLY_REFUNDED("partially_refunded"), CHARGEBACK("chargeback"), FRAUD("fraud"), UNKNOWN("UNKNOWN");
    companion object { fun fromWire(raw: String?) = entries.firstOrNull { it.wire == raw } ?: UNKNOWN }
}
enum class LoyaltyObservedReviewState {
    OPEN, UNDER_REVIEW, RESOLVED, REJECTED, UNKNOWN;
    companion object { fun fromWire(raw: String?) = entries.firstOrNull { it.name == raw } ?: UNKNOWN }
}
enum class LoyaltyObservedReversalKind {
    REFUND_TOTAL, REFUND_PARTIAL, CHARGEBACK, FRAUD, UNKNOWN;
    companion object { fun fromWire(raw: String?) = entries.firstOrNull { it.name == raw } ?: UNKNOWN }
}
enum class LoyaltyObservedIncidentKind {
    DUPLICATE_REMOTE_CREDIT, PAID_WITHOUT_STOCK, UNKNOWN;
    companion object { fun fromWire(raw: String?) = entries.firstOrNull { it.name == raw } ?: UNKNOWN }
}

/** Each immutable row owns its exact positional encoding; collection membership belongs to the observation. */
sealed interface LoyaltyObservedRow {
    val id: Long
    fun fields(): List<String?>
    fun valid(): Boolean
}
private fun reference(value: String?) = value == null ||
    (value.isNotBlank() && value == value.trim() && value.length <= 256 && value.none(Char::isISOControl) && runCatching { value.loyaltyCanonicalUtf8() }.isSuccess)

data class LoyaltyObservedApplication(override val id: Long, val transition: LoyaltyCommercialTransition, val inboxId: Long,
    val attemptId: Long, val providerOrderId: String, val currency: LoyaltyEvidenceCurrency, val confirmed: LoyaltyMinorUnits,
    val appliedAt: Instant) : LoyaltyObservedRow {
    override fun fields() = listOf(id.toString(), transition.name, inboxId.toString(), attemptId.toString(), providerOrderId,
        currency.wire, confirmed.value.toString(), LoyaltyObservationScalars.instant(appliedAt))
    override fun valid() = id > 0 && transition != LoyaltyCommercialTransition.UNKNOWN && inboxId > 0 && attemptId > 0 && reference(providerOrderId) && currency == LoyaltyEvidenceCurrency.ARS && LoyaltyObservationScalars.instant(appliedAt) != null
}
data class LoyaltyObservedInbox(override val id: Long, val disposition: LoyaltyAuthorityInboxDisposition,
    val queryDataId: String, val providerOrderCandidate: String) : LoyaltyObservedRow {
    override fun fields() = listOf(id.toString(), disposition.name, queryDataId, providerOrderCandidate)
    override fun valid() = id > 0 && disposition != LoyaltyAuthorityInboxDisposition.UNKNOWN && reference(queryDataId) && reference(providerOrderCandidate)
}
data class LoyaltyObservedAttempt(override val id: Long, val paymentId: Long, val state: CheckoutAttemptState,
    val providerOrderId: String?, val currency: LoyaltyEvidenceCurrency, val amount: LoyaltyMinorUnits) : LoyaltyObservedRow {
    override fun fields() = listOf(id.toString(), paymentId.toString(), state.name, providerOrderId, currency.wire, amount.value.toString())
    override fun valid() = id > 0 && paymentId > 0 && state != CheckoutAttemptState.UNKNOWN && reference(providerOrderId) && currency == LoyaltyEvidenceCurrency.ARS
}
data class LoyaltyObservedPayment(override val id: Long, val orderId: Long, val provider: LoyaltyPaymentProvider,
    val externalReference: String, val providerPaymentId: String?, val status: PaymentStatus,
    val currency: LoyaltyEvidenceCurrency, val amount: LoyaltyMinorUnits) : LoyaltyObservedRow {
    override fun fields() = listOf(id.toString(), orderId.toString(), provider.name, externalReference, providerPaymentId,
        status.name, currency.wire, amount.value.toString())
    override fun valid() = id > 0 && orderId > 0 && provider != LoyaltyPaymentProvider.UNKNOWN && status != PaymentStatus.UNKNOWN && reference(externalReference) && reference(providerPaymentId) && currency == LoyaltyEvidenceCurrency.ARS
}
data class LoyaltyObservedTransaction(override val id: Long, val attemptId: Long, val providerPaymentId: String,
    val providerOrderId: String, val status: LoyaltyObservedProviderStatus, val detail: LoyaltyObservedProviderDetail?,
    val total: LoyaltyMinorUnits, val paid: LoyaltyMinorUnits) : LoyaltyObservedRow {
    override fun fields() = listOf(id.toString(), attemptId.toString(), providerPaymentId, providerOrderId, status.wire,
        detail?.wire, total.value.toString(), paid.value.toString())
    override fun valid() = id > 0 && attemptId > 0 && status != LoyaltyObservedProviderStatus.UNKNOWN && detail != LoyaltyObservedProviderDetail.UNKNOWN && reference(providerPaymentId) && reference(providerOrderId)
}
data class LoyaltyObservedReversal(override val id: Long, val attemptId: Long, val providerOrderId: String,
    val providerPaymentId: String?, val refundId: String?, val chargebackId: String?,
    val kind: LoyaltyObservedReversalKind, val review: LoyaltyObservedReviewState) : LoyaltyObservedRow {
    override fun fields() = listOf(id.toString(), attemptId.toString(), providerOrderId, providerPaymentId, refundId, chargebackId, kind.name, review.name)
    override fun valid() = id > 0 && attemptId > 0 && kind != LoyaltyObservedReversalKind.UNKNOWN && review != LoyaltyObservedReviewState.UNKNOWN && listOf(providerOrderId, providerPaymentId, refundId, chargebackId).all(::reference)
}
data class LoyaltyObservedIncident(override val id: Long, val attemptId: Long?, val orderId: Long,
    val kind: LoyaltyObservedIncidentKind, val review: LoyaltyObservedReviewState) : LoyaltyObservedRow {
    override fun fields() = listOf(id.toString(), attemptId?.toString(), orderId.toString(), kind.name, review.name)
    override fun valid() = id > 0 && (attemptId == null || attemptId > 0) && orderId > 0 && kind != LoyaltyObservedIncidentKind.UNKNOWN && review != LoyaltyObservedReviewState.UNKNOWN
}
data class LoyaltyObservedFence(val orderId: Long, val reservationId: UUID, val applicationId: Long)

class LoyaltyTerminalBindingIdentity private constructor(val orderId: Long, val reservationId: UUID,
    val bindingHash: LoyaltyFingerprint, val quoteHash: LoyaltyFingerprint, val reservationHash: LoyaltyFingerprint) {
    internal fun fields() = listOf(reservationId.toString(), bindingHash.value, reservationId.toString(), quoteHash.value,
        reservationId.toString(), reservationHash.value)
    companion object {
        fun create(orderId: Long, reservationId: UUID, bindingHash: LoyaltyFingerprint, quoteHash: LoyaltyFingerprint,
                   reservationHash: LoyaltyFingerprint): LoyaltyTerminalBindingIdentity? =
            if (orderId > 0 && reservationId != UUID(0, 0)) LoyaltyTerminalBindingIdentity(orderId, reservationId, bindingHash, quoteHash, reservationHash) else null
    }
}

/** Complete observed membership, not an actionable authority. Mutable settlement revisions are deliberately absent. */
class LoyaltyTerminalObservation private constructor(val orderId: Long, val binding: LoyaltyTerminalBindingIdentity,
    applications: List<LoyaltyObservedApplication>, inboxes: List<LoyaltyObservedInbox>, attempts: List<LoyaltyObservedAttempt>,
    payments: List<LoyaltyObservedPayment>, transactions: List<LoyaltyObservedTransaction>, reversals: List<LoyaltyObservedReversal>,
    incidents: List<LoyaltyObservedIncident>, val fence: LoyaltyObservedFence?) {
    val applications: List<LoyaltyObservedApplication> = java.util.List.copyOf(applications.sortedBy { it.id })
    val inboxes: List<LoyaltyObservedInbox> = java.util.List.copyOf(inboxes.sortedBy { it.id })
    val attempts: List<LoyaltyObservedAttempt> = java.util.List.copyOf(attempts.sortedBy { it.id })
    val payments: List<LoyaltyObservedPayment> = java.util.List.copyOf(payments.sortedBy { it.id })
    val transactions: List<LoyaltyObservedTransaction> = java.util.List.copyOf(transactions.sortedBy { it.id })
    val reversals: List<LoyaltyObservedReversal> = java.util.List.copyOf(reversals.sortedBy { it.id })
    val incidents: List<LoyaltyObservedIncident> = java.util.List.copyOf(incidents.sortedBy { it.id })
    val hash: LoyaltyFingerprint = LoyaltyCanonicalFrames.hash(buildList {
        addAll(listOf("loyalty-terminal-authority-observation-v1", "1", orderId.toString()))
        listOf(this@LoyaltyTerminalObservation.applications, this@LoyaltyTerminalObservation.inboxes,
            this@LoyaltyTerminalObservation.attempts, this@LoyaltyTerminalObservation.payments,
            this@LoyaltyTerminalObservation.transactions, this@LoyaltyTerminalObservation.reversals,
            this@LoyaltyTerminalObservation.incidents).forEach { rows ->
            add(rows.size.toString()); rows.forEach { addAll(it.fields()) }
        }
        addAll(listOf(fence?.orderId?.toString(), fence?.reservationId?.toString(), fence?.applicationId?.toString()))
        addAll(binding.fields())
    })

    // Correlation conflicts are evidence, never a reason to discard known rows or authorize a selected application.
    private val contradictory = payments.any { it.orderId != orderId } || incidents.any { it.orderId != orderId } ||
        attempts.any { a -> payments.none { it.id == a.paymentId } } ||
        applications.any { a -> inboxes.none { it.id == a.inboxId } || attempts.none { it.id == a.attemptId } } ||
        inboxes.any { i -> applications.none { it.inboxId == i.id } } ||
        transactions.any { t -> attempts.none { it.id == t.attemptId } } ||
        reversals.any { r -> attempts.none { it.id == r.attemptId } } ||
        incidents.any { i -> i.attemptId != null && attempts.none { it.id == i.attemptId } } ||
        applications.any { a ->
            inboxes.any { it.id == a.inboxId && (it.providerOrderCandidate != a.providerOrderId || it.queryDataId != a.providerOrderId) } ||
                attempts.any { it.id == a.attemptId && it.providerOrderId != a.providerOrderId }
        } ||
        (fence != null && (fence.orderId != orderId || fence.reservationId != binding.reservationId || applications.none { it.id == fence.applicationId }))

    fun source(kind: LoyaltyTerminalSourceKind, applicationId: Long? = null): LoyaltyTerminalSource? {
        if (contradictory) return if (kind == LoyaltyTerminalSourceKind.CONTRADICTORY_SET && applicationId == null)
            LoyaltyTerminalSource.contradictorySet(hash) else null
        return when (kind) {
        LoyaltyTerminalSourceKind.APPLICATION -> applicationId?.takeIf { id -> applications.any { it.id == id } }
            ?.let { LoyaltyTerminalSource.application(it, hash) }
        LoyaltyTerminalSourceKind.NO_APPLICATION -> if (applications.isEmpty() && applicationId == null) LoyaltyTerminalSource.noApplication(hash) else null
        LoyaltyTerminalSourceKind.CONTRADICTORY_SET -> if (applicationId == null) LoyaltyTerminalSource.contradictorySet(hash) else null
        LoyaltyTerminalSourceKind.UNKNOWN -> null
        }
    }

    companion object {
        fun create(orderId: Long, binding: LoyaltyTerminalBindingIdentity,
            applications: List<LoyaltyObservedApplication> = emptyList(), inboxes: List<LoyaltyObservedInbox> = emptyList(),
            attempts: List<LoyaltyObservedAttempt> = emptyList(), payments: List<LoyaltyObservedPayment> = emptyList(),
            transactions: List<LoyaltyObservedTransaction> = emptyList(), reversals: List<LoyaltyObservedReversal> = emptyList(),
            incidents: List<LoyaltyObservedIncident> = emptyList(), fence: LoyaltyObservedFence? = null): LoyaltyTerminalObservation? {
            if (orderId <= 0 || binding.orderId != orderId) return null
            val groups: List<List<LoyaltyObservedRow>> = listOf(applications, inboxes, attempts, payments, transactions, reversals, incidents)
            if (groups.any { rows -> rows.any { !it.valid() } || rows.map { it.id }.toSet().size != rows.size }) return null
            if (fence != null && (fence.orderId <= 0 || fence.reservationId == UUID(0, 0) || fence.applicationId <= 0)) return null
            return LoyaltyTerminalObservation(orderId, binding, applications, inboxes, attempts, payments, transactions, reversals, incidents, fence)
        }
    }
}
