package com.storecore.loyalty.application

import com.storecore.loyalty.domain.*
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test
import java.time.Instant

class LoyaltyTerminalAuthorityTranslatorTest {
    private val now = Instant.parse("2026-11-28T12:00:00.900Z")
    private fun input() = LoyaltyPersistedTerminalInput("1", "2", "200000", "ARS",
        listOf(LoyaltyPersistedTerminalApplication("3", "4", "5", "1", "provider", "PAYMENT_ACCREDITED", "200000", "ARS", now.minusNanos(1))),
        listOf(LoyaltyPersistedTerminalInbox("4", "provider", "provider", "PROCESSABLE")),
        listOf(LoyaltyPersistedTerminalAttempt("5", "1", "6", "provider", "ACCREDITED", "200000", "ARS")),
        listOf(LoyaltyPersistedTerminalPayment("6", "1", "APPROVED", "200000", "ARS")), false, false)
    private fun translate(input: LoyaltyPersistedTerminalInput = input()) = LoyaltyTerminalAuthorityTranslator.fromWire(input, now)

    @Test fun `correlated accreditation accepts full precision same second source`() {
        val authority = translate() as LoyaltyTerminalAuthority.Accredited
        assertEquals(3L, authority.witness.applicationId)
        assertEquals(6L, authority.witness.paymentId)
        assertEquals(now.minusNanos(1), authority.witness.appliedAt)
    }
    @Test fun `future source and contradictory current payment never accredit`() {
        val row = input()
        assertTrue(translate(row.copy(applications = listOf(row.applications.single().copy(appliedAt = now.plusNanos(1))))) == LoyaltyTerminalAuthority.Unknown)
        for (status in listOf("PENDING", "REJECTED", "CANCELLED", "REFUNDED", "CHARGED_BACK", "future"))
            assertFalse(translate(row.copy(payments = listOf(row.payments.single().copy(status = status)))) is LoyaltyTerminalAuthority.Accredited)
    }
    @Test fun `every correlation and money layer is mandatory`() {
        val row = input()
        listOf(
            row.copy(applications = row.applications + row.applications.single().copy(id = "7")),
            row.copy(applications = listOf(row.applications.single().copy(attemptId = "9"))),
            row.copy(inboxes = listOf(row.inboxes.single().copy(queryProviderOrderId = "different"))),
            row.copy(inboxes = listOf(row.inboxes.single().copy(disposition = "QUARANTINED"))),
            row.copy(attempts = listOf(row.attempts.single().copy(orderId = "9"))),
            row.copy(payments = listOf(row.payments.single().copy(amountMinor = "199999"))),
            row.copy(currency = "USD"), row.copy(fundedReversal = true), row.copy(unresolvedIncident = true),
        ).forEach { assertSame(LoyaltyTerminalAuthority.Unknown, translate(it)) }
    }
    @Test fun `unpaid requires all attempts terminal and zero confirmed paid`() {
        val row = input()
        val unpaid = row.copy(
            applications = listOf(row.applications.single().copy(transition = "PAYMENT_REJECTED", confirmedMinor = "0")),
            attempts = listOf(row.attempts.single().copy(state = "TERMINAL_UNPAID_VERIFIED")),
            payments = listOf(row.payments.single().copy(status = "REJECTED")),
        )
        assertTrue(translate(unpaid) is LoyaltyTerminalAuthority.VerifiedUnpaid)
        assertFalse(translate(unpaid.copy(applications = listOf(unpaid.applications.single().copy(confirmedMinor = "1")))) is LoyaltyTerminalAuthority.VerifiedUnpaid)
        val competing = unpaid.attempts.single().copy(id = "8", state = "AWAITING_RESULT")
        assertFalse(translate(unpaid.copy(attempts = unpaid.attempts + competing)) is LoyaltyTerminalAuthority.VerifiedUnpaid)
        val funded = unpaid.payments.single().copy(id = "9", status = "APPROVED")
        assertFalse(translate(unpaid.copy(payments = unpaid.payments + funded)) is LoyaltyTerminalAuthority.VerifiedUnpaid)
    }
    @Test fun `unknown states and malformed identities cannot escape as authority`() {
        val row = input()
        assertSame(LoyaltyTerminalAuthority.Unknown, translate(row.copy(applications = listOf(row.applications.single().copy(transition = "future")))))
        assertTrue(translate(row.copy(orderId = "01")) == LoyaltyTerminalAuthority.Unknown)
        assertTrue(translate(row.copy(applications = emptyList(), attempts = listOf(row.attempts.single().copy(state = "AWAITING_RESULT")), payments = listOf(row.payments.single().copy(status = "PENDING")))) is LoyaltyTerminalAuthority.Pending)
    }
    @Test fun `live orphan payment and terminal unpaid attempt without its own application fail closed`() {
        val row = input()
        val orphan = row.payments.single().copy(id = "9", status = "PENDING")
        assertTrue(translate(row.copy(payments = row.payments + orphan)) == LoyaltyTerminalAuthority.Unknown)
        val competing = row.attempts.single().copy(id = "8", state = "TERMINAL_UNPAID_VERIFIED")
        assertTrue(translate(row.copy(attempts = row.attempts + competing)) == LoyaltyTerminalAuthority.Unknown)
    }
    @Test fun `unpaid cancellation is coherent but an unproven cancellation is not`() {
        val row = input()
        val cancelled = row.copy(
            applications = listOf(row.applications.single().copy(transition = "PAYMENT_CANCELLED", confirmedMinor = "0")),
            attempts = listOf(row.attempts.single().copy(state = "TERMINAL_UNPAID_VERIFIED")),
            payments = listOf(row.payments.single().copy(status = "CANCELLED")))
        assertTrue(translate(cancelled) is LoyaltyTerminalAuthority.VerifiedUnpaid)
        assertTrue(translate(cancelled.copy(payments = listOf(cancelled.payments.single().copy(status = "REJECTED")))) == LoyaltyTerminalAuthority.Unknown)
    }
    private fun withPriorUnpaid(row: LoyaltyPersistedTerminalInput, transition: String = "PAYMENT_REJECTED"): LoyaltyPersistedTerminalInput = row.copy(
        applications = row.applications + row.applications.single().copy(id = "9", inboxId = "10", attemptId = "8",
            providerOrderId = "prior", transition = transition, confirmedMinor = "0", appliedAt = now.minusSeconds(1)),
        inboxes = row.inboxes + row.inboxes.single().copy(id = "10", providerOrderId = "prior", queryProviderOrderId = "prior"),
        attempts = row.attempts + row.attempts.single().copy(id = "8", providerOrderId = "prior", state = "TERMINAL_UNPAID_VERIFIED"),
    )
    @Test fun `historical zero paid attempt sharing payment contradicts later accreditation`() {
        for (transition in listOf("PAYMENT_REJECTED", "PAYMENT_CANCELLED")) {
            assertSame(LoyaltyTerminalAuthority.Unknown, translate(withPriorUnpaid(input(), transition)))
        }
    }
    @Test fun `mixed terminal unpaid history sharing payment uses current status only for selected source`() {
        val row = input()
        val cancelled = row.copy(
            applications = listOf(row.applications.single().copy(transition = "PAYMENT_CANCELLED", confirmedMinor = "0")),
            attempts = listOf(row.attempts.single().copy(state = "TERMINAL_UNPAID_VERIFIED")),
            payments = listOf(row.payments.single().copy(status = "CANCELLED")))
        val authority = translate(withPriorUnpaid(cancelled)) as LoyaltyTerminalAuthority.VerifiedUnpaid
        assertEquals(5L, authority.witness.attemptId)
        assertTrue(translate(withPriorUnpaid(cancelled).copy(attempts = listOf(
            cancelled.attempts.single().copy(state = "AWAITING_RESULT"),
            cancelled.attempts.single().copy(id = "8", providerOrderId = "prior")))) == LoyaltyTerminalAuthority.Unknown)
    }
    @Test fun `distinct pending payment contradicts its immutable terminal unpaid attempt even beside exact accreditation`() {
        val row = withPriorUnpaid(input())
        val distinct = row.copy(attempts = row.attempts.map { if (it.id == "8") it.copy(paymentId = "11") else it },
            payments = row.payments + row.payments.single().copy(id = "11", status = "PENDING"))
        assertTrue(translate(distinct) == LoyaltyTerminalAuthority.Unknown)
        assertTrue(translate(distinct.copy(payments = distinct.payments.map { if (it.id == "11") it.copy(status = "CANCELLED") else it })) == LoyaltyTerminalAuthority.Unknown)
        assertTrue(translate(distinct.copy(payments = distinct.payments.map { if (it.id == "11") it.copy(status = "REJECTED") else it })) == LoyaltyTerminalAuthority.Unknown)
    }
    @Test fun `malformed persisted values map to the single unknown authority`() {
        val row = input()
        listOf(
            row.copy(orderId = null), row.copy(customerId = "-2"), row.copy(totalMinor = "0200000"),
            row.copy(applications = listOf(row.applications.single().copy(id = "0"))),
            row.copy(applications = listOf(row.applications.single().copy(inboxId = "01"))),
            row.copy(applications = listOf(row.applications.single().copy(providerOrderId = " provider"))),
            row.copy(applications = listOf(row.applications.single().copy(confirmedMinor = "bad"))),
            row.copy(inboxes = listOf(row.inboxes.single().copy(providerOrderId = ""))),
            row.copy(inboxes = listOf(row.inboxes.single().copy(disposition = "future"))),
            row.copy(attempts = listOf(row.attempts.single().copy(paymentId = "9223372036854775808"))),
            row.copy(attempts = listOf(row.attempts.single().copy(providerOrderId = "\uD800"))),
            row.copy(attempts = listOf(row.attempts.single().copy(state = "future"))),
            row.copy(payments = listOf(row.payments.single().copy(amountMinor = "-1"))),
            row.copy(payments = listOf(row.payments.single().copy(status = "future"))),
        ).forEach { assertSame(LoyaltyTerminalAuthority.Unknown, translate(it)) }
    }
    @Test fun `absence of applications cannot hide funded reversal or corrupt authority`() {
        val row = input().copy(applications = emptyList())
        assertSame(LoyaltyTerminalAuthority.Unknown, translate(row))
        assertSame(LoyaltyTerminalAuthority.Unknown, translate(row.copy(fundedReversal = true)))
        assertSame(LoyaltyTerminalAuthority.Unknown, translate(row.copy(unresolvedIncident = true)))
    }
}
