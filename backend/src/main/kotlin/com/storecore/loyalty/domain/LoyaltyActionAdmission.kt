package com.storecore.loyalty.domain

enum class LoyaltyAction {
    READ_SELF, READ_ADMIN, RESERVE, BIND_CHECKOUT, CANCEL_HELD, EXPIRE_QUOTED, ADMIN_ADJUST, TERMINAL_SETTLE, UNKNOWN;
    val wire: String get() = name
    val requiresActive: Boolean get() = this == RESERVE || this == BIND_CHECKOUT || this == ADMIN_ADJUST
    fun authorized(actor: LoyaltyActionActor): Boolean = when (this) {
        READ_SELF, RESERVE, BIND_CHECKOUT, CANCEL_HELD -> actor == LoyaltyActionActor.CUSTOMER
        READ_ADMIN, ADMIN_ADJUST -> actor == LoyaltyActionActor.USER_ADMIN
        EXPIRE_QUOTED, TERMINAL_SETTLE -> actor == LoyaltyActionActor.SYSTEM
        UNKNOWN -> false
    }
    companion object { fun fromWire(raw: String?) = entries.firstOrNull { it.wire == raw } ?: UNKNOWN }
}

enum class LoyaltyActionActor {
    CUSTOMER, USER_ADMIN, USER_OPERATOR, SYSTEM, PUBLIC, UNKNOWN;
    companion object { fun fromWire(raw: String?) = entries.firstOrNull { it.name == raw } ?: UNKNOWN }
}

enum class LoyaltyConfigurationState {
    ACTIVE, READ_ONLY, PAUSED, ERROR, DISABLED, UNKNOWN;
    companion object { fun fromWire(raw: String?) = entries.firstOrNull { it.name == raw } ?: UNKNOWN }
}

/** CLEAR requires an explicit, valid cleared switch. Expiry never silently clears a hold. */
enum class LoyaltyKillState {
    CLEAR, BLOCKED, UNKNOWN;
    companion object { fun fromWire(raw: String?) = entries.firstOrNull { it.name == raw } ?: UNKNOWN }
}

enum class LoyaltyAdmission { ADMITTED, DENIED }

object LoyaltyActionAdmission {
    fun decide(action: LoyaltyAction, actor: LoyaltyActionActor, state: LoyaltyConfigurationState, kill: LoyaltyKillState): LoyaltyAdmission =
        if (kill == LoyaltyKillState.CLEAR && state != LoyaltyConfigurationState.UNKNOWN && action.authorized(actor) &&
            (!action.requiresActive || state == LoyaltyConfigurationState.ACTIVE)) LoyaltyAdmission.ADMITTED else LoyaltyAdmission.DENIED
}
