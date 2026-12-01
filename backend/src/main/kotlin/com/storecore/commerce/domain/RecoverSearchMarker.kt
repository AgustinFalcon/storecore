package com.storecore.commerce.domain

enum class RecoverSearchMarker(val wire: String?) {
    IN_FLIGHT("RECOVER_SEARCH_IN_FLIGHT"),
    NONE(null),
    UNKNOWN(null);

    companion object {
        fun fromWire(raw: String?): RecoverSearchMarker = when (raw) {
            null -> NONE
            IN_FLIGHT.wire -> IN_FLIGHT
            else -> UNKNOWN
        }
    }
}
