package com.storecore.loyalty.application

import com.storecore.loyalty.domain.*
import java.util.UUID

data class CustomerLoyaltyQuoteRequest(val commandId: UUID, val cartFingerprint: CartFingerprint,
    val expectedWalletRevision: LoyaltyRevision, val points: LoyaltyPoints) {
    fun hash(walletId: Long): LoyaltyFingerprint = LoyaltyFingerprint.canonical(listOf(
        "storecore-loyalty-command-create-reservation-v2", LoyaltyRealm.CUSTOMER.wire,
        LoyaltyCommandOperation.CREATE_RESERVATION.wire, LoyaltyAggregateType.WALLET.wire,
        walletId.toString(), cartFingerprint.value, expectedWalletRevision.value.toString(), points.value.toString()))
}

data class CustomerLoyaltyCancelRequest(val commandId: UUID, val reservationId: UUID, val expectedRevision: LoyaltyRevision) {
    val hash: LoyaltyFingerprint get() = LoyaltyFingerprint.canonical(listOf(
        "storecore-loyalty-command-cancel-reservation-v2", LoyaltyRealm.CUSTOMER.wire,
        LoyaltyCommandOperation.CANCEL_RESERVATION.wire, LoyaltyAggregateType.RESERVATION.wire,
        reservationId.toString(), CustomerLoyaltyWireOperation.CANCEL.name, expectedRevision.value.toString()))
}

enum class CustomerLoyaltyWireOperation {
    CANCEL, UNKNOWN;
    companion object { fun fromWire(raw: String?) = entries.firstOrNull { it.name==raw } ?: UNKNOWN }
}

enum class CustomerCartIdentityKind {
    FINGERPRINT, LEGACY_REVISION, UNKNOWN;
    companion object { fun fromWire(raw: String?) = entries.firstOrNull { it.name==raw } ?: UNKNOWN }
}

enum class CustomerLoyaltySnapshotSchema(val wire: Int) {
    LEGACY(1), CURRENT(2), UNKNOWN(-1);
    companion object { fun fromWire(raw: Int?) = entries.firstOrNull { it.wire==raw } ?: UNKNOWN }
}

enum class CustomerLoyaltySnapshotKind {
    CUSTOMER_RESERVATION_COMMAND, LEGACY_WALLET_COMMAND, LEGACY_RESERVATION_COMMAND, UNKNOWN;
    companion object { fun fromWire(raw: String?) = entries.firstOrNull { it.name == raw } ?: UNKNOWN }
}

sealed interface CustomerLoyaltyQuoteCart {
    data class Available(val lines: List<LoyaltyFrozenLine>): CustomerLoyaltyQuoteCart
    data class Rejected(val outcome: LoyaltyOutcome): CustomerLoyaltyQuoteCart
}
