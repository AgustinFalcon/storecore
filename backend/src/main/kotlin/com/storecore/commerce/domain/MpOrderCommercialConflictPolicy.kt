package com.storecore.commerce.domain

/** Order-wide commercial facts already recorded for one order. Pure value; no I/O. */
data class OrderCommercialHistory(
    val unpaidRetryFenced: Boolean,
    val transitions: Set<CommercialTransition>,
)

enum class CommercialTransition {
    PAYMENT_ACCREDITED,
    PAYMENT_REJECTED,
    PAYMENT_CANCELLED,
    UNKNOWN;

    companion object {
        fun fromWire(value: String?): CommercialTransition =
            entries.firstOrNull { it != UNKNOWN && it.name == value } ?: UNKNOWN
    }
}

sealed interface OrderCommercialConflict {
    data object None : OrderCommercialConflict
    data object UnpaidRetryFenced : OrderCommercialConflict
    data object UnpaidTerminalRecorded : OrderCommercialConflict
    data object AccreditationRecorded : OrderCommercialConflict
    data object UnknownHistory : OrderCommercialConflict
}

/**
 * Guards for the two payment worker effects that could contradict an earlier commercial fact.
 * A prior accreditation keeps the duplicate-credit path in the worker; it is not a conflict for accredit.
 */
object MpOrderCommercialConflictPolicy {
    fun forAccredit(history: OrderCommercialHistory): OrderCommercialConflict = when {
        CommercialTransition.UNKNOWN in history.transitions -> OrderCommercialConflict.UnknownHistory
        history.unpaidRetryFenced -> OrderCommercialConflict.UnpaidRetryFenced
        history.transitions.any { it == CommercialTransition.PAYMENT_REJECTED || it == CommercialTransition.PAYMENT_CANCELLED } ->
            OrderCommercialConflict.UnpaidTerminalRecorded
        else -> OrderCommercialConflict.None
    }

    fun forTerminateUnpaid(history: OrderCommercialHistory): OrderCommercialConflict = when {
        CommercialTransition.UNKNOWN in history.transitions -> OrderCommercialConflict.UnknownHistory
        CommercialTransition.PAYMENT_ACCREDITED in history.transitions -> OrderCommercialConflict.AccreditationRecorded
        else -> OrderCommercialConflict.None
    }
}
