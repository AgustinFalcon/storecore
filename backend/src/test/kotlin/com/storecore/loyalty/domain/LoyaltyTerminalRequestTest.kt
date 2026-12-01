package com.storecore.loyalty.domain

import com.storecore.loyalty.application.LoyaltyEarningProjectionCommand
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test
import java.util.UUID

class LoyaltyTerminalRequestTest {
    private val command = UUID(0, 1)
    private val reservation = UUID(0, 2)
    private val observation = requireNotNull(LoyaltyFingerprint.fromWire("a".repeat(64)))
    private val revision = requireNotNull(LoyaltyRevision.fromWire("1"))
    private fun source(application: Long = 20) = requireNotNull(LoyaltyTerminalSource.application(application, observation))
    private fun settlement(application: Long = 20) = requireNotNull(LoyaltyTerminalRequest.settlement(
        command, 10, reservation, LoyaltyPolicyId.V1, revision, source(application)))

    @Test fun `request uses the independently encoded nullable framed golden vector`() {
        val request = settlement()
        assertEquals("e1726ade48f171c52c7107bc3f901e75daab9dd94a0f5d05af4df32aeb3d4915", request.binding.requestHash.value)
        assertEquals(LoyaltyTerminalRequestKind.BOUND_SETTLEMENT, request.kind)
        assertEquals(LoyaltyRealm.SYSTEM, request.binding.realm)
        assertEquals(1L, request.binding.actorId)
        assertEquals(LoyaltyCommandMatch.EXACT_REPLAY, request.binding.match(settlement().binding))
        assertEquals(LoyaltyCommandMatch.CONFLICT, request.binding.match(settlement(21).binding))
        val e2 = requireNotNull(LoyaltyEarningProjectionCommand.create(command, 10, 20))
        assertEquals(LoyaltyCommandMatch.CONFLICT, request.binding.match(e2.binding))
    }

    @Test fun `sealed request variants enforce case source and identity invariants`() {
        assertNull(LoyaltyTerminalRequest.settlement(UUID(0, 0), 10, reservation, LoyaltyPolicyId.V1, revision, source()))
        assertNull(LoyaltyTerminalRequest.settlement(command, 0, reservation, LoyaltyPolicyId.V1, revision, source()))
        assertNull(LoyaltyTerminalRequest.settlement(command, 10, UUID(0, 0), LoyaltyPolicyId.V1, revision, source()))
        assertNull(LoyaltyTerminalRequest.settlement(command, 10, reservation, LoyaltyPolicyId.UNKNOWN, revision, source()))
        assertNull(LoyaltyTerminalSource.application(0, observation))
        assertNull(LoyaltyTerminalRequest.recheck(command, 10, reservation, LoyaltyPolicyId.V1, revision,
            source(), UUID(0, 0), revision))
        assertNull(LoyaltyTerminalRequest.recheck(command, 10, reservation, LoyaltyPolicyId.V1, revision,
            source(), UUID(0, 3), requireNotNull(LoyaltyRevision.fromWire("0"))))
        val recheck = requireNotNull(LoyaltyTerminalRequest.recheck(command, 10, reservation, LoyaltyPolicyId.V1,
            revision, LoyaltyTerminalSource.noApplication(observation), UUID(0, 3), revision))
        assertEquals(LoyaltyTerminalRequestKind.BOUND_RECHECK, recheck.kind)
        assertEquals(LoyaltyCommandMatch.CONFLICT, settlement().binding.match(recheck.binding))
        assertEquals(LoyaltyTerminalRequestKind.UNKNOWN, LoyaltyTerminalRequestKind.fromWire("future"))
        assertEquals(LoyaltyTerminalSourceKind.UNKNOWN, LoyaltyTerminalSourceKind.fromWire(null))
    }

    @Test fun `nullable framing distinguishes null empty and supplementary UTF8 without changing E2 framing`() {
        assertNotEquals(LoyaltyCanonicalFrames.hash(listOf(null)), LoyaltyCanonicalFrames.hash(listOf("")))
        assertEquals(LoyaltyFingerprint.canonical(listOf("é", "😀")), LoyaltyCanonicalFrames.hash(listOf("é", "😀")))
        assertThrows(IllegalArgumentException::class.java) { LoyaltyCanonicalFrames.hash(listOf("\uD800")) }
    }
}
