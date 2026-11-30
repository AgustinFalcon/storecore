package com.storecore.commerce

import com.storecore.commerce.domain.CommercialTransition
import com.storecore.commerce.domain.MpOrderCommercialConflictPolicy
import com.storecore.commerce.domain.OrderCommercialConflict
import com.storecore.commerce.domain.OrderCommercialHistory
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Test

class MpOrderCommercialConflictPolicyTest {
    private val none = OrderCommercialHistory(unpaidRetryFenced = false, transitions = emptySet())

    @Test
    fun `accredit proceeds on an order without prior commercial facts`() {
        assertEquals(OrderCommercialConflict.None, MpOrderCommercialConflictPolicy.forAccredit(none))
    }

    @Test
    fun `accredit proceeds when the same accreditation is already recorded so duplicate handling stays in the worker`() {
        val accredited = OrderCommercialHistory(false, setOf(CommercialTransition.PAYMENT_ACCREDITED))
        assertEquals(OrderCommercialConflict.None, MpOrderCommercialConflictPolicy.forAccredit(accredited))
    }

    @Test
    fun `accredit conflicts with a prior rejection or cancellation`() {
        for (transition in listOf(CommercialTransition.PAYMENT_REJECTED, CommercialTransition.PAYMENT_CANCELLED)) {
            assertEquals(
                OrderCommercialConflict.UnpaidTerminalRecorded,
                MpOrderCommercialConflictPolicy.forAccredit(OrderCommercialHistory(false, setOf(transition))),
            )
        }
    }

    @Test
    fun `accredit conflicts with an unpaid retry fence even without an unpaid application`() {
        assertEquals(
            OrderCommercialConflict.UnpaidRetryFenced,
            MpOrderCommercialConflictPolicy.forAccredit(OrderCommercialHistory(true, emptySet())),
        )
    }

    @Test
    fun `terminal unpaid proceeds on an order without an accreditation`() {
        assertEquals(OrderCommercialConflict.None, MpOrderCommercialConflictPolicy.forTerminateUnpaid(none))
    }

    @Test
    fun `terminal unpaid conflicts with a prior accreditation`() {
        assertEquals(
            OrderCommercialConflict.AccreditationRecorded,
            MpOrderCommercialConflictPolicy.forTerminateUnpaid(OrderCommercialHistory(false, setOf(CommercialTransition.PAYMENT_ACCREDITED))),
        )
    }

    @Test
    fun `unknown wire transitions fail closed instead of being ignored`() {
        assertThrows(IllegalStateException::class.java) { CommercialTransition.fromWire("PAYMENT_MYSTERY") }
        assertEquals(CommercialTransition.PAYMENT_REJECTED, CommercialTransition.fromWire("PAYMENT_REJECTED"))
    }
}
