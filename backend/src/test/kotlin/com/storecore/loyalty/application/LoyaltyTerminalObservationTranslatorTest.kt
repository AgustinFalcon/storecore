package com.storecore.loyalty.application

import com.storecore.commerce.domain.CheckoutAttemptState
import com.storecore.commerce.domain.PaymentStatus
import com.storecore.loyalty.domain.*
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test
import java.time.Instant
import java.util.UUID

class LoyaltyTerminalObservationTranslatorTest {
    private val digest = "a".repeat(64)
    private val uuid = "00000000-0000-0000-0000-000000000002"
    private val at = "2026-11-30T00:00:00.123456Z"
    private val binding = LoyaltyPersistedObservationBinding("10", uuid, digest, digest, digest)
    private val application = LoyaltyPersistedObservedApplication("70", "PAYMENT_CANCELLED", "80", "1", "órden-東京-😀", "ARS", "1.23", at)
    private val inbox = LoyaltyPersistedObservedInbox("80", "PROCESSABLE", "órden-東京-😀", "órden-東京-😀")
    private val attempt = LoyaltyPersistedObservedAttempt("1", "30", "TERMINAL_UNPAID_VERIFIED", "órden-東京-😀", "ARS", "1.23")
    private val payment = LoyaltyPersistedObservedPayment("30", "10", "MERCADO_PAGO", "referencia-ñ", null, "CANCELLED", "ARS", "1.23")
    private val transaction = LoyaltyPersistedObservedTransaction("40", "1", "payment-remote", "órden-東京-😀", "canceled", null, "ARS", "1.23", "0.00")
    private val reversal = LoyaltyPersistedObservedReversal("50", "1", "órden-東京-😀", null, "refund", null, "REFUND_TOTAL", "RESOLVED")
    private val incident = LoyaltyPersistedObservedIncident("60", null, "10", "PAID_WITHOUT_STOCK", "REJECTED")
    private val fence = LoyaltyPersistedObservedFence("10", uuid, "70")
    private fun input() = LoyaltyPersistedTerminalObservation("10", binding, listOf(application), listOf(inbox),
        listOf(attempt, attempt.copy(id = "2", providerOrderId = "another-order")), listOf(payment),
        listOf(transaction), listOf(reversal), listOf(incident), fence)
    private fun decoded(input: LoyaltyPersistedTerminalObservation = input()) =
        (LoyaltyTerminalObservationTranslator.fromWire(input) as LoyaltyTerminalObservationTranslation.Decoded).observation
    private fun unknown(input: LoyaltyPersistedTerminalObservation?) =
        assertSame(LoyaltyTerminalObservationTranslation.Unknown, LoyaltyTerminalObservationTranslator.fromWire(input))

    private fun independent(): LoyaltyTerminalObservation {
        val hash = requireNotNull(LoyaltyFingerprint.fromWire(digest))
        val identity = requireNotNull(LoyaltyTerminalBindingIdentity.create(10, UUID.fromString(uuid), hash, hash, hash))
        val amount = requireNotNull(LoyaltyMinorUnits.fromWire("123"))
        return requireNotNull(LoyaltyTerminalObservation.create(10, identity,
            applications = listOf(LoyaltyObservedApplication(70, LoyaltyCommercialTransition.PAYMENT_CANCELLED, 80, 1,
                "órden-東京-😀", LoyaltyEvidenceCurrency.ARS, amount, Instant.parse(at))),
            inboxes = listOf(LoyaltyObservedInbox(80, LoyaltyAuthorityInboxDisposition.PROCESSABLE, "órden-東京-😀", "órden-東京-😀")),
            attempts = listOf(LoyaltyObservedAttempt(1, 30, CheckoutAttemptState.TERMINAL_UNPAID_VERIFIED, "órden-東京-😀", LoyaltyEvidenceCurrency.ARS, amount),
                LoyaltyObservedAttempt(2, 30, CheckoutAttemptState.TERMINAL_UNPAID_VERIFIED, "another-order", LoyaltyEvidenceCurrency.ARS, amount)),
            payments = listOf(LoyaltyObservedPayment(30, 10, LoyaltyPaymentProvider.MERCADO_PAGO, "referencia-ñ", null, PaymentStatus.CANCELLED, LoyaltyEvidenceCurrency.ARS, amount)),
            transactions = listOf(LoyaltyObservedTransaction(40, 1, "payment-remote", "órden-東京-😀", LoyaltyObservedProviderStatus.CANCELED, null, amount, requireNotNull(LoyaltyMinorUnits.fromWire("0")))),
            reversals = listOf(LoyaltyObservedReversal(50, 1, "órden-東京-😀", null, "refund", null, LoyaltyObservedReversalKind.REFUND_TOTAL, LoyaltyObservedReviewState.RESOLVED)),
            incidents = listOf(LoyaltyObservedIncident(60, null, 10, LoyaltyObservedIncidentKind.PAID_WITHOUT_STOCK, LoyaltyObservedReviewState.REJECTED)),
            fence = LoyaltyObservedFence(10, UUID.fromString(uuid), 70)))
    }

    @Test fun `complete persisted evidence equals independently constructed domain including shared payments`() {
        val actual = decoded()
        val expected = independent()
        assertEquals(expected.hash, actual.hash)
        assertEquals(expected.applications, actual.applications)
        assertEquals(expected.inboxes, actual.inboxes)
        assertEquals(expected.attempts, actual.attempts)
        assertEquals(expected.payments, actual.payments)
        assertEquals(expected.transactions, actual.transactions)
        assertEquals(expected.reversals, actual.reversals)
        assertEquals(expected.incidents, actual.incidents)
        assertEquals(expected.fence, actual.fence)
        assertEquals(2, actual.attempts.size)
        assertEquals(1, actual.payments.size)
        assertNotNull(actual.source(LoyaltyTerminalSourceKind.APPLICATION, 70))
    }

    @Test fun `all seven collections are order invariant and membership sensitive`() {
        val i = input().let { it.copy(applications = it.applications!! + application.copy(id = "71"),
            inboxes = it.inboxes!! + inbox.copy(id = "81"), payments = it.payments!! + payment.copy(id = "31"),
            transactions = it.transactions!! + transaction.copy(id = "41"), reversals = it.reversals!! + reversal.copy(id = "51"),
            incidents = it.incidents!! + incident.copy(id = "61")) }
        val hash = decoded(i).hash
        assertEquals(hash, decoded(i.copy(applications = i.applications!!.reversed(), inboxes = i.inboxes!!.reversed(),
            attempts = i.attempts!!.reversed(), payments = i.payments!!.reversed(), transactions = i.transactions!!.reversed(),
            reversals = i.reversals!!.reversed(), incidents = i.incidents!!.reversed())).hash)
        listOf(i.copy(applications = listOf(application)), i.copy(inboxes = listOf(inbox)), i.copy(attempts = listOf(attempt)),
            i.copy(payments = listOf(payment)), i.copy(transactions = listOf(transaction)),
            i.copy(reversals = listOf(reversal)), i.copy(incidents = listOf(incident))).forEach { assertNotEquals(hash, decoded(it).hash) }
    }

    @Test fun `every physical payment field and every evidence group changes recomputed hash`() {
        val i = input()
        val base = decoded(i).hash
        val payments = listOf(payment.copy(id = "31"), payment.copy(orderId = "11"), payment.copy(externalReference = "changed"),
            payment.copy(providerPaymentId = "remote"), payment.copy(status = "APPROVED"), payment.copy(amount = "1.24"))
        val changed = payments.map { i.copy(payments = listOf(it)) } + listOf(
            i.copy(applications = listOf(application.copy(confirmed = "1.24"))), i.copy(inboxes = listOf(inbox.copy(queryDataId = "changed"))),
            i.copy(attempts = listOf(attempt.copy(providerOrderId = "changed"))),
            i.copy(transactions = listOf(transaction.copy(detail = "rejected"))),
            i.copy(reversals = listOf(reversal.copy(review = "OPEN"))), i.copy(incidents = listOf(incident.copy(attemptId = "2"))),
            i.copy(fence = null), i.copy(binding = binding.copy(quoteHash = "b".repeat(64))))
        changed.forEach { assertNotEquals(base, decoded(it).hash) }
    }

    @Test fun `known crosslink contradictions survive as complete contradictory observations`() {
        val i = input().copy(applications = listOf(application.copy(attemptId = "999")),
            incidents = listOf(incident.copy(orderId = "99", attemptId = "888")), fence = fence.copy(orderId = "99"))
        val actual = decoded(i)
        assertEquals(999L, actual.applications.single().attemptId)
        assertEquals(99L, actual.incidents.single().orderId)
        assertNotNull(actual.source(LoyaltyTerminalSourceKind.CONTRADICTORY_SET))
        assertNull(actual.source(LoyaltyTerminalSourceKind.APPLICATION, 70))
        assertNull(actual.source(LoyaltyTerminalSourceKind.NO_APPLICATION))
        assertNotEquals(decoded().hash, actual.hash)
    }

    @Test fun `no application still hashes all remaining evidence without settlement revisions`() {
        val i = input().copy(applications = emptyList(), inboxes = emptyList(), fence = null)
        val actual = decoded(i)
        assertNotNull(actual.source(LoyaltyTerminalSourceKind.NO_APPLICATION))
        assertEquals(2, actual.attempts.size)
        assertEquals(1, actual.transactions.size)
        assertNotEquals(actual.hash, decoded(i.copy(reversals = emptyList())).hash)
        assertEquals(actual.hash, decoded(i).hash)
        assertTrue(LoyaltyPersistedTerminalObservation::class.java.declaredFields.none { it.name.contains("revision", true) || it.name.contains("state", true) || it.name.contains("hash", true) })
    }

    @Test fun `null missing malformed and duplicate memberships never decode`() {
        unknown(null)
        val i = input()
        listOf(i.copy(orderId = null), i.copy(binding = null), i.copy(applications = null), i.copy(inboxes = null),
            i.copy(attempts = null), i.copy(payments = null), i.copy(transactions = null), i.copy(reversals = null), i.copy(incidents = null),
            i.copy(applications = listOf(null)), i.copy(inboxes = listOf(null)), i.copy(attempts = listOf(null)),
            i.copy(payments = listOf(null)), i.copy(transactions = listOf(null)), i.copy(reversals = listOf(null)), i.copy(incidents = listOf(null)),
            i.copy(applications = listOf(application, application)), i.copy(inboxes = listOf(inbox, inbox)),
            i.copy(attempts = listOf(attempt, attempt)), i.copy(payments = listOf(payment, payment)),
            i.copy(transactions = listOf(transaction, transaction)), i.copy(reversals = listOf(reversal, reversal)),
            i.copy(incidents = listOf(incident, incident))).forEach(::unknown)
        listOf(null, "0", "01", "-1", "1.0", "9223372036854775808", " 10", "١٠").forEach { unknown(i.copy(orderId = it)) }
    }

    @Test fun `every closed persisted enum rejects unknown null and noncanonical spellings`() {
        val i = input()
        listOf(null, "UNKNOWN", "future", "", " OPEN").forEach { bad ->
            listOf(i.copy(applications = listOf(application.copy(transition = bad))), i.copy(inboxes = listOf(inbox.copy(disposition = bad))),
                i.copy(attempts = listOf(attempt.copy(state = bad))), i.copy(payments = listOf(payment.copy(provider = bad))),
                i.copy(payments = listOf(payment.copy(status = bad))), i.copy(transactions = listOf(transaction.copy(status = bad))),
                i.copy(reversals = listOf(reversal.copy(kind = bad))), i.copy(reversals = listOf(reversal.copy(review = bad))),
                i.copy(incidents = listOf(incident.copy(kind = bad))), i.copy(incidents = listOf(incident.copy(review = bad)))).forEach(::unknown)
            if (bad != null) unknown(i.copy(transactions = listOf(transaction.copy(detail = bad))))
        }
    }

    @Test fun `every required correlation and nullable identity is validated without inventing replacements`() {
        val i = input()
        listOf(i.copy(binding = binding.copy(orderId = "11")), i.copy(binding = binding.copy(orderId = null)),
            i.copy(applications = listOf(application.copy(id = null))), i.copy(applications = listOf(application.copy(inboxId = null))),
            i.copy(applications = listOf(application.copy(attemptId = null))), i.copy(applications = listOf(application.copy(providerOrderId = null))),
            i.copy(inboxes = listOf(inbox.copy(id = null))), i.copy(inboxes = listOf(inbox.copy(queryDataId = null))),
            i.copy(inboxes = listOf(inbox.copy(providerOrderCandidate = null))), i.copy(attempts = listOf(attempt.copy(id = null))),
            i.copy(attempts = listOf(attempt.copy(paymentId = null))), i.copy(payments = listOf(payment.copy(id = null))),
            i.copy(payments = listOf(payment.copy(orderId = null))), i.copy(payments = listOf(payment.copy(externalReference = null))),
            i.copy(transactions = listOf(transaction.copy(id = null))), i.copy(transactions = listOf(transaction.copy(attemptId = null))),
            i.copy(transactions = listOf(transaction.copy(providerPaymentId = null))), i.copy(transactions = listOf(transaction.copy(providerOrderId = null))),
            i.copy(reversals = listOf(reversal.copy(id = null))), i.copy(reversals = listOf(reversal.copy(attemptId = null))),
            i.copy(reversals = listOf(reversal.copy(providerOrderId = null))), i.copy(incidents = listOf(incident.copy(id = null))),
            i.copy(incidents = listOf(incident.copy(orderId = null))), i.copy(incidents = listOf(incident.copy(attemptId = "0"))),
            i.copy(incidents = listOf(incident.copy(attemptId = "01"))), i.copy(fence = fence.copy(orderId = null)),
            i.copy(fence = fence.copy(applicationId = null))).forEach(::unknown)
    }

    @Test fun `NUMERIC money uses exact checked ARS minor units in every monetary row`() {
        val i = input()
        listOf(null, "", "NaN", "1e2", " 1", "-1", "1.001", "92233720368547758.08").forEach { bad ->
            listOf(i.copy(applications = listOf(application.copy(confirmed = bad))), i.copy(attempts = listOf(attempt.copy(amount = bad))),
                i.copy(payments = listOf(payment.copy(amount = bad))), i.copy(transactions = listOf(transaction.copy(total = bad))),
                i.copy(transactions = listOf(transaction.copy(paid = bad)))).forEach(::unknown)
        }
        listOf(null, "USD", "UNKNOWN", "ars").forEach { bad ->
            listOf(i.copy(applications = listOf(application.copy(currency = bad))), i.copy(attempts = listOf(attempt.copy(currency = bad))),
                i.copy(payments = listOf(payment.copy(currency = bad))), i.copy(transactions = listOf(transaction.copy(currency = bad)))).forEach(::unknown)
        }
        assertEquals(Long.MAX_VALUE, decoded(i.copy(payments = listOf(payment.copy(amount = "92233720368547758.07")))).payments.single().amount.value)
        assertEquals(decoded().hash, decoded(i.copy(payments = listOf(payment.copy(amount = "1.2300")))).hash)
    }

    @Test fun `UUID hash time and Unicode boundaries preserve exact null semantics`() {
        val i = input()
        listOf(null, "", "0-0-0-0-2", "00000000-0000-0000-0000-000000000000", "00000000-0000-0000-0000-00000000000A").forEach { bad ->
            unknown(i.copy(binding = binding.copy(reservationId = bad)))
            unknown(i.copy(fence = fence.copy(reservationId = bad)))
        }
        listOf(null, "", "A".repeat(64), "a".repeat(63)).forEach { bad ->
            listOf(i.copy(binding = binding.copy(bindingHash = bad)), i.copy(binding = binding.copy(quoteHash = bad)),
                i.copy(binding = binding.copy(reservationHash = bad))).forEach(::unknown)
        }
        listOf(null, "bad", "2026-11-30T00:00:00.123456789Z", "2026-11-30T01:00:00.123456+01:00").forEach {
            unknown(i.copy(applications = listOf(application.copy(appliedAt = it))))
        }
        assertNotEquals(decoded().hash, decoded(i.copy(applications = listOf(application.copy(appliedAt = "2026-11-30T00:00:00.123457Z")))).hash)
        listOf("", " ", " padded", "a\n", "\uD800").forEach { bad ->
            unknown(i.copy(payments = listOf(payment.copy(providerPaymentId = bad))))
            unknown(i.copy(attempts = listOf(attempt.copy(providerOrderId = bad))))
            unknown(i.copy(reversals = listOf(reversal.copy(refundId = bad))))
        }
        assertNull(decoded().payments.single().providerPaymentId)
        assertNull(decoded().transactions.single().detail)
        assertNull(decoded().incidents.single().attemptId)
        assertNotNull(decoded(i.copy(attempts = listOf(attempt.copy(providerOrderId = null)))).source(LoyaltyTerminalSourceKind.CONTRADICTORY_SET))
    }
}
