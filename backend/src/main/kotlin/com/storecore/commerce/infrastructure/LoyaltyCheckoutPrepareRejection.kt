package com.storecore.commerce.infrastructure

import java.sql.SQLException

/** Closed translation of the recoverable rejections emitted by loyalty_prepare_checkout. */
enum class LoyaltyCheckoutPrepareRejection(val wire: String, val contextChanged: Boolean) {
    RESERVATION_EXPIRED("LOYALTY_RESERVATION_EXPIRED", true),
    RESERVATION_CONFLICT("LOYALTY_RESERVATION_CONFLICT", true),
    QUOTE_CHANGED("LOYALTY_QUOTE_CHANGED", true),
    UNKNOWN("UNKNOWN", false);

    companion object {
        fun from(error: Throwable): LoyaltyCheckoutPrepareRejection {
            val sql = generateSequence(error as Throwable?) { it.cause }
                .filterIsInstance<SQLException>()
                .firstOrNull { it.sqlState == "23514" }
                ?: return UNKNOWN
            val message = sql.message
                ?.lineSequence()
                ?.firstOrNull()
                ?.removePrefix("ERROR: ")
                ?.trim()
                ?: return UNKNOWN
            return entries.firstOrNull { it !== UNKNOWN && it.wire == message } ?: UNKNOWN
        }
    }
}
