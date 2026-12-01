package com.storecore.loyalty.domain

import com.storecore.commerce.domain.CheckoutAttemptState
import com.storecore.commerce.domain.PaymentStatus
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test
import java.math.BigDecimal
import java.time.Instant
import java.util.UUID

class LoyaltyTerminalObservationTest {
    private val hash = requireNotNull(LoyaltyFingerprint.fromWire("a".repeat(64)))
    private val identity = requireNotNull(LoyaltyTerminalBindingIdentity.create(10, UUID(0, 2), hash, hash, hash))
    private val amount = requireNotNull(LoyaltyMinorUnits.fromWire("100"))
    private fun attempt(id: Long, provider: String) = LoyaltyObservedAttempt(id, 30,
        CheckoutAttemptState.TERMINAL_UNPAID_VERIFIED, provider, LoyaltyEvidenceCurrency.ARS, amount)
    private fun payment(reference: String = "payment-reference") = LoyaltyObservedPayment(30, 10,
        LoyaltyPaymentProvider.MERCADO_PAGO, reference, null, PaymentStatus.CANCELLED, LoyaltyEvidenceCurrency.ARS, amount)
    private fun observation(attempts: List<LoyaltyObservedAttempt>, payments: List<LoyaltyObservedPayment> = listOf(payment())) =
        LoyaltyTerminalObservation.create(10, identity, attempts = attempts, payments = payments)

    @Test fun `complete sorted memberships retain shared-payment attempts and reject duplicate identities`() {
        val a = attempt(1, "remote-a")
        val b = attempt(2, "remote-b")
        val ordered = requireNotNull(observation(listOf(a, b)))
        assertEquals(ordered.hash, requireNotNull(observation(listOf(b, a))).hash)
        assertNotEquals(ordered.hash, requireNotNull(observation(listOf(a))).hash)
        assertNotEquals(ordered.hash, requireNotNull(observation(listOf(a, attempt(2, "changed")))).hash)
        assertNotEquals(ordered.hash, requireNotNull(observation(listOf(a, b), listOf(payment("changed")))).hash)
        assertNull(observation(listOf(a, a)))
        assertNull(observation(listOf(a), listOf(payment(), payment())))
        val mutable = mutableListOf(a)
        val frozen = requireNotNull(observation(mutable))
        val original = frozen.hash
        mutable.add(b)
        assertEquals(original, frozen.hash)
        assertEquals(1, frozen.attempts.size)
    }

    @Test fun `authority equality excludes settlement-owned revision and admits complete no-application observation`() {
        val initial = requireNotNull(observation(emptyList(), emptyList()))
        val r1 = requireNotNull(LoyaltyRevision.fromWire("1"))
        val r2 = requireNotNull(LoyaltyRevision.fromWire("2"))
        val source = requireNotNull(initial.source(LoyaltyTerminalSourceKind.NO_APPLICATION))
        val before = requireNotNull(LoyaltyTerminalRequest.settlement(UUID(0, 1), 10, identity.reservationId, LoyaltyPolicyId.V1, r1, source))
        val after = requireNotNull(LoyaltyTerminalRequest.recheck(UUID(0, 3), 10, identity.reservationId, LoyaltyPolicyId.V1, r2, source, UUID(0, 4), r1))
        assertEquals(before.source.observationHash, after.source.observationHash)
        assertNull(initial.source(LoyaltyTerminalSourceKind.APPLICATION, 99))
        assertNull(initial.source(LoyaltyTerminalSourceKind.UNKNOWN))
    }

    @Test fun `money and observation instants use exact checked persisted scalar encodings`() {
        assertEquals(123L, LoyaltyObservationScalars.minor(BigDecimal("1.23"), LoyaltyEvidenceCurrency.ARS)?.value)
        assertEquals(Long.MAX_VALUE, LoyaltyObservationScalars.minor(BigDecimal("92233720368547758.07"), LoyaltyEvidenceCurrency.ARS)?.value)
        assertNull(LoyaltyObservationScalars.minor(BigDecimal("1.001"), LoyaltyEvidenceCurrency.ARS))
        assertNull(LoyaltyObservationScalars.minor(BigDecimal("-1"), LoyaltyEvidenceCurrency.ARS))
        assertNull(LoyaltyObservationScalars.minor(BigDecimal("92233720368547758.08"), LoyaltyEvidenceCurrency.ARS))
        assertNull(LoyaltyObservationScalars.minor(BigDecimal.ONE, LoyaltyEvidenceCurrency.UNKNOWN))
        assertEquals("2026-11-30T00:00:00.123456Z", LoyaltyObservationScalars.instant(Instant.parse("2026-11-30T00:00:00.123456Z")))
        assertNull(LoyaltyObservationScalars.instant(Instant.parse("2026-11-30T00:00:00.123456789Z")))
    }

    @Test fun `known foreign crosslinks remain complete immutable contradictory observations`() {
        val incident = LoyaltyObservedIncident(90, 999, 10,
            LoyaltyObservedIncidentKind.DUPLICATE_REMOTE_CREDIT, LoyaltyObservedReviewState.OPEN)
        val mutable = mutableListOf(incident)
        val withIncident = requireNotNull(LoyaltyTerminalObservation.create(10, identity,
            attempts = listOf(attempt(1, "remote-a")), payments = listOf(payment()), incidents = mutable))
        val incidentHash = withIncident.hash
        mutable.clear()
        assertEquals(listOf(incident), withIncident.incidents)
        assertEquals(incidentHash, withIncident.hash)
        assertNull(withIncident.source(LoyaltyTerminalSourceKind.NO_APPLICATION))
        assertNull(withIncident.source(LoyaltyTerminalSourceKind.APPLICATION, 70))
        assertEquals(incidentHash, requireNotNull(withIncident.source(LoyaltyTerminalSourceKind.CONTRADICTORY_SET)).observationHash)

        val application = LoyaltyObservedApplication(70, LoyaltyCommercialTransition.PAYMENT_CANCELLED,
            80, 999, "foreign-remote", LoyaltyEvidenceCurrency.ARS, requireNotNull(LoyaltyMinorUnits.fromWire("0")),
            Instant.parse("2026-11-30T00:00:00Z"))
        val inbox = LoyaltyObservedInbox(80, LoyaltyAuthorityInboxDisposition.PROCESSABLE, "foreign-remote", "foreign-remote")
        val withApplication = requireNotNull(LoyaltyTerminalObservation.create(10, identity,
            applications = listOf(application), inboxes = listOf(inbox), attempts = listOf(attempt(1, "remote-a")), payments = listOf(payment())))
        assertEquals(listOf(application), withApplication.applications)
        assertNull(withApplication.source(LoyaltyTerminalSourceKind.APPLICATION, 70))
        assertNull(withApplication.source(LoyaltyTerminalSourceKind.NO_APPLICATION))
        assertNotNull(withApplication.source(LoyaltyTerminalSourceKind.CONTRADICTORY_SET))
        assertNotEquals(withIncident.hash, withApplication.hash)
    }

    @Test fun `unknown malformed or duplicate facts never acquire a usable observation source`() {
        val known = attempt(1, "remote-a")
        assertNull(observation(listOf(known.copy(state = CheckoutAttemptState.UNKNOWN))))
        assertNull(observation(listOf(known.copy(id = 0))))
        assertNull(observation(listOf(known, known)))
        assertNull(observation(listOf(known), listOf(payment().copy(provider = LoyaltyPaymentProvider.UNKNOWN))))
        val unknownIncident = LoyaltyObservedIncident(90, null, 10,
            LoyaltyObservedIncidentKind.UNKNOWN, LoyaltyObservedReviewState.OPEN)
        assertNull(LoyaltyTerminalObservation.create(10, identity, incidents = listOf(unknownIncident)))
    }
}
