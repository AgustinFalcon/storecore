package com.storecore.loyalty.domain

/** Historical numeric evidence is retained verbatim; it never substitutes for a cart fingerprint. */
sealed interface LoyaltyQuoteIdentity {
    class LegacyNumeric internal constructor(val revision: LoyaltyRevision) : LoyaltyQuoteIdentity
    class Fingerprint internal constructor(val fingerprint: CartFingerprint, val historicalNumericRevision: LoyaltyRevision?) : LoyaltyQuoteIdentity
    data object Unknown : LoyaltyQuoteIdentity

    companion object {
        fun fromWire(numericRevision: String?, fingerprint: String?): LoyaltyQuoteIdentity {
            val legacy = if (numericRevision == null) null else LoyaltyRevision.fromWire(numericRevision) ?: return Unknown
            if (fingerprint == null) return legacy?.let(::LegacyNumeric) ?: Unknown
            val cart = CartFingerprint.fromWire(fingerprint) ?: return Unknown
            return Fingerprint(cart, legacy)
        }
    }
}
