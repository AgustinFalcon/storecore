package com.storecore.commerce

import com.storecore.commerce.domain.AttemptRemoteDiagnostic
import com.storecore.commerce.domain.CheckoutAttemptState
import com.storecore.commerce.domain.CommercialTransition
import com.storecore.commerce.domain.OfficialPaidAmount
import com.storecore.commerce.domain.OrderCommercialHistory
import com.storecore.commerce.domain.PaymentStatus
import com.storecore.commerce.domain.RecoveryReason
import com.storecore.commerce.domain.RemoteWorkKind
import com.storecore.commerce.domain.RemoteWorkOwner
import com.storecore.commerce.domain.TerminalUnpaidAdmission
import com.storecore.commerce.domain.TerminalUnpaidAdmissionPolicy
import com.storecore.commerce.domain.TerminalUnpaidAttemptView
import com.storecore.commerce.domain.TerminalUnpaidFinance
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.math.BigDecimal
import java.util.UUID

class TerminalUnpaidAdmissionPolicyTest {
    private val ready = TerminalUnpaidAttemptView(1L, CheckoutAttemptState.READY_FOR_REDIRECT, null, AttemptRemoteDiagnostic.None)
    private val finance = TerminalUnpaidFinance(PaymentStatus.PENDING, false)
    private val history = OrderCommercialHistory(false, emptySet())
    private val zero = OfficialPaidAmount.Explicit(BigDecimal.ZERO)

    @Test
    fun `admits ready target with exact zero paid and no siblings`() {
        assertEquals(
            TerminalUnpaidAdmission.Admit,
            TerminalUnpaidAdmissionPolicy.decide(ready, emptyList(), zero, finance, history),
        )
    }

    @Test
    fun `rejects missing invalid and positive paid amounts`() {
        assertTrue(TerminalUnpaidAdmissionPolicy.decide(ready, emptyList(), OfficialPaidAmount.Missing, finance, history) is TerminalUnpaidAdmission.Conflict)
        assertTrue(TerminalUnpaidAdmissionPolicy.decide(ready, emptyList(), OfficialPaidAmount.Invalid, finance, history) is TerminalUnpaidAdmission.Conflict)
        assertTrue(
            TerminalUnpaidAdmissionPolicy.decide(ready, emptyList(), OfficialPaidAmount.Explicit(BigDecimal("10.00")), finance, history)
                is TerminalUnpaidAdmission.Conflict,
        )
    }

    @Test
    fun `live owner or in-flight marker is retryable`() {
        val owned = ready.copy(owner = RemoteWorkOwner(RemoteWorkKind.SEARCH, UUID.randomUUID()))
        assertTrue(TerminalUnpaidAdmissionPolicy.decide(owned, emptyList(), zero, finance, history) is TerminalUnpaidAdmission.Retryable)
        val marked = ready.copy(state = CheckoutAttemptState.RECOVERY_REQUIRED, diagnostic = AttemptRemoteDiagnostic.InFlightMarker)
        assertTrue(TerminalUnpaidAdmissionPolicy.decide(marked, emptyList(), zero, finance, history) is TerminalUnpaidAdmission.Retryable)
    }

    @Test
    fun `unknown diagnostic and accredited history conflict`() {
        val unknown = ready.copy(diagnostic = AttemptRemoteDiagnostic.Unknown)
        assertTrue(TerminalUnpaidAdmissionPolicy.decide(unknown, emptyList(), zero, finance, history) is TerminalUnpaidAdmission.Conflict)
        assertTrue(
            TerminalUnpaidAdmissionPolicy.decide(
                ready,
                emptyList(),
                zero,
                finance,
                OrderCommercialHistory(false, setOf(CommercialTransition.PAYMENT_ACCREDITED)),
            ) is TerminalUnpaidAdmission.Conflict,
        )
    }

    @Test
    fun `sibling awaiting result blocks terminal unpaid`() {
        val sibling = TerminalUnpaidAttemptView(2L, CheckoutAttemptState.AWAITING_RESULT, null, AttemptRemoteDiagnostic.None)
        assertTrue(TerminalUnpaidAdmissionPolicy.decide(ready, listOf(sibling), zero, finance, history) is TerminalUnpaidAdmission.Retryable)
    }

    @Test
    fun `known retryable recovery reason stays retryable`() {
        val attempt = ready.copy(
            state = CheckoutAttemptState.RECOVERY_REQUIRED,
            diagnostic = AttemptRemoteDiagnostic.KnownRetryable(RecoveryReason.ZERO_CANDIDATES),
        )
        assertTrue(TerminalUnpaidAdmissionPolicy.decide(attempt, emptyList(), zero, finance, history) is TerminalUnpaidAdmission.Retryable)
    }

    @Test
    fun `paid amount decode distinguishes missing alias conflict and explicit zero`() {
        assertEquals(OfficialPaidAmount.Missing, OfficialPaidAmount.decode(null, null, false, false))
        assertEquals(OfficialPaidAmount.Invalid, OfficialPaidAmount.decode(null, null, true, false))
        assertEquals(OfficialPaidAmount.Invalid, OfficialPaidAmount.decode(null, BigDecimal.ZERO, true, true), "null alias with zero peer is Invalid")
        assertEquals(OfficialPaidAmount.Invalid, OfficialPaidAmount.decode(BigDecimal.ZERO, null, true, true))
        assertEquals(OfficialPaidAmount.Invalid, OfficialPaidAmount.decode(BigDecimal.ONE, BigDecimal.ZERO, true, true))
        assertEquals(OfficialPaidAmount.Explicit(BigDecimal.ZERO), OfficialPaidAmount.decode(BigDecimal.ZERO, BigDecimal.ZERO, true, true))
    }

    @Test
    fun `superseded target conflicts and unsettled sibling terminals conflict`() {
        val superseded = ready.copy(state = CheckoutAttemptState.SUPERSEDED)
        assertTrue(TerminalUnpaidAdmissionPolicy.decide(superseded, emptyList(), zero, finance, history) is TerminalUnpaidAdmission.Conflict)
        val sibling = TerminalUnpaidAttemptView(2L, CheckoutAttemptState.SUPERSEDED, null, AttemptRemoteDiagnostic.None, settledEvidenceCoherent = false)
        assertTrue(TerminalUnpaidAdmissionPolicy.decide(ready, listOf(sibling), zero, finance, history) is TerminalUnpaidAdmission.Conflict)
        val coherentSibling = sibling.copy(settledEvidenceCoherent = true)
        assertEquals(TerminalUnpaidAdmission.Admit, TerminalUnpaidAdmissionPolicy.decide(ready, listOf(coherentSibling), zero, finance, history))
    }

    @Test
    fun `terminal unpaid target with coherent evidence is replay`() {
        val terminal = ready.copy(state = CheckoutAttemptState.TERMINAL_UNPAID_VERIFIED, settledEvidenceCoherent = true)
        assertEquals(TerminalUnpaidAdmission.Replay, TerminalUnpaidAdmissionPolicy.decide(terminal, emptyList(), zero, finance, history))
        val withoutEvidence = terminal.copy(settledEvidenceCoherent = false)
        assertTrue(TerminalUnpaidAdmissionPolicy.decide(withoutEvidence, emptyList(), zero, finance, history) is TerminalUnpaidAdmission.Conflict)
    }

    @Test
    fun `diagnostic translator preserves known wires and in-flight marker`() {
        assertEquals(AttemptRemoteDiagnostic.None, AttemptRemoteDiagnostic.fromWire(null))
        assertEquals(AttemptRemoteDiagnostic.InFlightMarker, AttemptRemoteDiagnostic.fromWire("RECOVER_SEARCH_IN_FLIGHT"))
        assertEquals(
            AttemptRemoteDiagnostic.KnownRetryable(RecoveryReason.ZERO_CANDIDATES),
            AttemptRemoteDiagnostic.fromWire("ZERO_CANDIDATES"),
        )
        assertEquals(AttemptRemoteDiagnostic.Unknown, AttemptRemoteDiagnostic.fromWire("NOT_A_REASON"))
    }
}
