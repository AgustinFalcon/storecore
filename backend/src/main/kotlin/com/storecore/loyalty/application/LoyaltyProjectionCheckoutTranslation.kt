package com.storecore.loyalty.application

import com.storecore.loyalty.domain.*

enum class LoyaltyCheckoutAvailability {
    AVAILABLE, UNAVAILABLE, UNKNOWN;
    val wire: String get() = name
    companion object { fun fromWire(raw: String?) = entries.firstOrNull { it.wire == raw } ?: UNKNOWN }
}

data class LoyaltyPersistedProjectionOrderItem(val id: String?, val variantId: String?, val quantity: String?, val effectiveUnitMinor: String?)
data class LoyaltyPersistedProjectionLine(
    val orderItemId: String?, val cartItemId: String?, val variantId: String?, val profileId: String?, val profileRevision: String?,
    val quantity: String?, val originalUnitMinor: String?, val effectiveUnitMinor: String?, val discountState: String?, val classification: String?,
    val grossMinor: String?, val merchandiseMinor: String?, val excludedTaxMinor: String?, val eligibleMinor: String?,
    val allocatedDiscountMinor: String?, val payableMinor: String?, val finalEarningMinor: String?, val profile: LoyaltyPriceProfile?,
)
data class LoyaltyPersistedProjectionCheckout(
    val orderId: String?, val customerId: String?, val paymentId: String?, val policy: String?, val availability: String?,
    val cartFingerprint: String?, val revision: String?, val snapshotHash: String?, val unavailableReason: String?,
    val reservationId: String?, val quoteHash: String?, val quoteRevision: String?, val netSubtotalMinor: String?,
    val shippingMinor: String?, val totalMinor: String?, val discountMinor: String?, val finalEarningMinor: String?,
    val lines: List<LoyaltyPersistedProjectionLine>,
)

sealed interface LoyaltyProjectionCheckoutRead {
    class Available(val checkout: LoyaltyTerminalCheckoutEvidence) : LoyaltyProjectionCheckoutRead
    data object Unknown : LoyaltyProjectionCheckoutRead
}

/** Rebuild from frozen facts and exact historical revisions, never today's profile head. */
object LoyaltyProjectionCheckoutTranslator {
    fun fromWire(row: LoyaltyPersistedProjectionCheckout, items: List<LoyaltyPersistedProjectionOrderItem>): LoyaltyProjectionCheckoutRead {
        fun unknown() = LoyaltyProjectionCheckoutRead.Unknown
        val order = id(row.orderId) ?: return unknown()
        val customer = id(row.customerId) ?: return unknown()
        val payment = id(row.paymentId) ?: return unknown()
        if (LoyaltyPolicyId.fromWire(row.policy) != LoyaltyPolicyId.V1 || row.reservationId != null ||
            row.quoteHash != null || row.quoteRevision != null) return unknown()
        val cart = CartFingerprint.fromWire(row.cartFingerprint) ?: return unknown()
        val revision = LoyaltyEvidenceRevision.fromWire(row.revision) ?: return unknown()
        val hash = LoyaltyFingerprint.fromWire(row.snapshotHash) ?: return unknown()
        val subtotal = LoyaltyMinorUnits.fromWire(row.netSubtotalMinor) ?: return unknown()
        val shipping = LoyaltyMinorUnits.fromWire(row.shippingMinor) ?: return unknown()
        val total = LoyaltyMinorUnits.fromWire(row.totalMinor) ?: return unknown()
        if (LoyaltyMinorUnits.fromWire(row.discountMinor)?.value != 0L ||
            LoyaltyCheckedMoney.sum(listOf(subtotal, shipping)) != total) return unknown()
        val evidence = when (LoyaltyCheckoutAvailability.fromWire(row.availability)) {
            LoyaltyCheckoutAvailability.UNAVAILABLE -> {
                val reason = LoyaltyEvidenceUnavailableReason.fromWire(row.unavailableReason)
                if (reason == LoyaltyEvidenceUnavailableReason.UNKNOWN || row.lines.isNotEmpty() || row.finalEarningMinor != null) return unknown()
                val rebuilt = LoyaltyUnavailableEarningSnapshot.create(cart, revision, reason)
                if (rebuilt.hash != hash) return unknown()
                LoyaltyEarningEvidence.Unavailable(rebuilt)
            }
            LoyaltyCheckoutAvailability.AVAILABLE -> {
                if (row.unavailableReason != null || row.lines.isEmpty() || items.size != row.lines.size) return unknown()
                val byId = items.associateBy { id(it.id) ?: return unknown() }
                if (byId.size != items.size) return unknown()
                val correlated = row.lines.map { line ->
                    val itemId = id(line.orderItemId) ?: return unknown()
                    val item = byId[itemId] ?: return unknown()
                    val variant = id(line.variantId) ?: return unknown()
                    val quantity = id(line.quantity) ?: return unknown()
                    val original = LoyaltyMinorUnits.fromWire(line.originalUnitMinor) ?: return unknown()
                    val effective = LoyaltyMinorUnits.fromWire(line.effectiveUnitMinor) ?: return unknown()
                    if (id(item.variantId) != variant || id(item.quantity) != quantity ||
                        LoyaltyMinorUnits.fromWire(item.effectiveUnitMinor) != effective) return unknown()
                    val profile = line.profile ?: return unknown()
                    if (profile.id != id(line.profileId) || profile.revision != LoyaltyEvidenceRevision.fromWire(line.profileRevision) ||
                        profile.classification != LoyaltyItemClassification.fromWire(line.classification)) return unknown()
                    val cartLine = LoyaltyCartLine(id(line.cartItemId) ?: return unknown(), variant, quantity,
                        original, effective, LoyaltyDiscountState.fromWire(line.discountState))
                    val admitted = LoyaltyEvidenceAdmissionStep.admit(cartLine, profile, profile.revision, LoyaltyEvidencePurpose.EARNING)
                    if (admitted !is LoyaltyEvidenceAdmission.Available) return unknown()
                    val frozen = admitted.snapshot
                    if (frozen.grossLineBeforeLoyalty != LoyaltyMinorUnits.fromWire(line.grossMinor) ||
                        frozen.merchandiseExcludingTax != LoyaltyMinorUnits.fromWire(line.merchandiseMinor) ||
                        frozen.excludedTax != LoyaltyMinorUnits.fromWire(line.excludedTaxMinor) ||
                        frozen.eligiblePreRedemption != LoyaltyMinorUnits.fromWire(line.eligibleMinor) ||
                        LoyaltyMinorUnits.fromWire(line.allocatedDiscountMinor)?.value != 0L ||
                        frozen.grossLineBeforeLoyalty != LoyaltyMinorUnits.fromWire(line.payableMinor) ||
                        frozen.eligiblePreRedemption != LoyaltyMinorUnits.fromWire(line.finalEarningMinor)) return unknown()
                    LoyaltyOrderItemCorrelation(itemId, frozen)
                }
                val rebuilt = LoyaltyFinalEvidenceStep.withoutRedemption(cart, revision, correlated, shipping)
                if (rebuilt !is LoyaltyEvidenceAdmission.Available) return unknown()
                val final = rebuilt.snapshot
                if (final.hash != hash || final.netSubtotal != subtotal || final.total != total ||
                    final.finalEarning != LoyaltyMinorUnits.fromWire(row.finalEarningMinor)) return unknown()
                LoyaltyEarningEvidence.Available(final)
            }
            LoyaltyCheckoutAvailability.UNKNOWN -> return unknown()
        }
        return LoyaltyProjectionCheckoutRead.Available(LoyaltyTerminalCheckoutEvidence(order, customer, order,
            payment, LoyaltyPolicyId.V1, evidence, LoyaltyTerminalCheckoutOrigin.Unbound))
    }
    private fun id(raw: String?) = LoyaltyPoints.fromWire(raw)?.value?.takeIf { it > 0 }
}
