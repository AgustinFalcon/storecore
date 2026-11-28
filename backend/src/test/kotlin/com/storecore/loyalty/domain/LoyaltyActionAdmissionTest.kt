package com.storecore.loyalty.domain

import org.junit.jupiter.api.Test
import org.junit.jupiter.api.Assertions.*

class LoyaltyActionAdmissionTest {
    @Test fun `every action actor configuration and kill combination is closed`() {
        val customer = setOf(LoyaltyAction.READ_SELF, LoyaltyAction.RESERVE, LoyaltyAction.BIND_CHECKOUT, LoyaltyAction.CANCEL_HELD)
        val admin = setOf(LoyaltyAction.READ_ADMIN, LoyaltyAction.ADMIN_ADJUST)
        val system = setOf(LoyaltyAction.EXPIRE_QUOTED, LoyaltyAction.TERMINAL_SETTLE)
        val passive = setOf(LoyaltyAction.READ_SELF, LoyaltyAction.READ_ADMIN, LoyaltyAction.CANCEL_HELD,
            LoyaltyAction.EXPIRE_QUOTED, LoyaltyAction.TERMINAL_SETTLE)
        for (action in LoyaltyAction.entries) for (actor in LoyaltyActionActor.entries)
            for (state in LoyaltyConfigurationState.entries) for (kill in LoyaltyKillState.entries) {
                val authorized = when (actor) {
                    LoyaltyActionActor.CUSTOMER -> action in customer
                    LoyaltyActionActor.USER_ADMIN -> action in admin
                    LoyaltyActionActor.SYSTEM -> action in system
                    else -> false
                }
                val expected = authorized && kill == LoyaltyKillState.CLEAR && state != LoyaltyConfigurationState.UNKNOWN &&
                    (state == LoyaltyConfigurationState.ACTIVE || action in passive)
                assertEquals(expected, LoyaltyActionAdmission.decide(action, actor, state, kill) == LoyaltyAdmission.ADMITTED,
                    "$action/$actor/$state/$kill")
            }
    }

    @Test fun `unknown wire values never acquire authority`() {
        assertEquals(LoyaltyAction.UNKNOWN, LoyaltyAction.fromWire("cancel_held"))
        assertEquals(LoyaltyActionActor.UNKNOWN, LoyaltyActionActor.fromWire(null))
        assertEquals(LoyaltyConfigurationState.UNKNOWN, LoyaltyConfigurationState.fromWire("FUTURE"))
        assertEquals(LoyaltyKillState.UNKNOWN, LoyaltyKillState.fromWire("expired"))
    }
}
