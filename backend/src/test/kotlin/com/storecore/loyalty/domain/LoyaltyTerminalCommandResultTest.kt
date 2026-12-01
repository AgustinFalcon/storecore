package com.storecore.loyalty.domain

import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test
import java.time.Instant
import java.util.UUID
import java.lang.reflect.Modifier
import java.lang.reflect.InvocationTargetException

class LoyaltyTerminalCommandResultTest {
    private val at = Instant.parse("2026-11-30T00:00:00.123456Z")
    private val hash = requireNotNull(LoyaltyFingerprint.fromWire("a".repeat(64)))
    private val one = requireNotNull(LoyaltyRevision.fromWire("1"))
    private val two = requireNotNull(LoyaltyRevision.fromWire("2"))
    private val reservation = UUID(0, 2)
    private val request = requireNotNull(LoyaltyTerminalRequest.settlement(UUID(0, 1), 10, reservation,
        LoyaltyPolicyId.V1, one, LoyaltyTerminalSource.noApplication(hash)))
    private fun case() = requireNotNull(LoyaltyTerminalCase.open(UUID(0, 3), 10, reservation,
        LoyaltyTerminalCaseReason.AUTHORITY_PENDING, hash))

    @Test fun `result and case-change construction cannot bypass the validating factories`() {
        for (root in listOf(LoyaltyTerminalCommandResult::class.java, LoyaltyTerminalCaseChange::class.java,
            LoyaltyBoundTerminalSnapshot::class.java, LoyaltyTerminalRequest::class.java)) {
            assertFalse(root.isInterface, "${root.name} must restrict subclass construction")
            val variants = root.declaredClasses.filter { root.isAssignableFrom(it) }
            assertTrue(variants.isNotEmpty())
            for (type in variants + root) {
                val constructors = type.declaredConstructors.filterNot { it.isSynthetic }
                assertTrue(constructors.isNotEmpty(), "${type.name} must have an inspectable construction boundary")
                constructors.forEach { assertTrue(Modifier.isPrivate(it.modifiers), "${type.name} exposes $it") }
            }
        }
        assertNull(LoyaltyTerminalCommandResult.rejected(request, LoyaltyTerminalRejection.UNKNOWN, null, at))
        val existing = case()
        val recheck = requireNotNull(LoyaltyTerminalRequest.recheck(UUID(0, 4), 10, reservation,
            LoyaltyPolicyId.V1, two, request.source, existing.id, one))
        assertNull(LoyaltyTerminalCommandResult.rejected(recheck, LoyaltyTerminalRejection.STALE_CASE, existing, at))
        assertNull(LoyaltyTerminalCommandResult.rejected(recheck, LoyaltyTerminalRejection.UNCHANGED, existing,
            Instant.parse("2026-11-30T00:00:00.123456789Z")))

        // Even reflective access to a private constructor must not skip its invariants.
        fun refuses(root: Class<*>, variant: String, vararg args: Any?) {
            val type = root.declaredClasses.single { it.simpleName == variant }
            val constructor = type.declaredConstructors.single { !it.isSynthetic }
            constructor.isAccessible = true
            val failure = assertThrows(InvocationTargetException::class.java) { constructor.newInstance(*args) }
            assertTrue(failure.cause is IllegalArgumentException)
        }
        val snapshot = requireNotNull(LoyaltyBoundTerminalSnapshot.reconciliation(request, 40,
            LoyaltyReservationState.PAYMENT_PENDING, one, LoyaltyReservationState.RECONCILIATION_REQUIRED, two, existing, at))
        refuses(LoyaltyTerminalCommandResult::class.java, "Applied", recheck, snapshot, at)
        refuses(LoyaltyTerminalCommandResult::class.java, "Applied", request, snapshot, at.plusNanos(1))
        refuses(LoyaltyTerminalCommandResult::class.java, "Rejected", request, LoyaltyTerminalRejection.UNKNOWN, null, at)
        refuses(LoyaltyTerminalCaseChange::class.java, "Advanced", existing, existing)
    }

    @Test fun `initial stale settlement is rejected without a fabricated snapshot or case`() {
        val result = requireNotNull(LoyaltyTerminalCommandResult.rejected(request,
            LoyaltyTerminalRejection.STALE_OBSERVATION, null, at))
        assertEquals(LoyaltyTerminalCommandOutcome.REJECTED, result.outcome)
        assertNull(result.snapshot)
        assertNull(result.caseBefore)
        assertNull(result.caseAfter)
        assertNull(LoyaltyTerminalCommandResult.rejected(request, LoyaltyTerminalRejection.UNCHANGED, null, at))
        assertNull(LoyaltyTerminalCommandResult.rejected(request, LoyaltyTerminalRejection.UNKNOWN, null, at))
    }

    @Test fun `case changes advance once unchanged evidence and stale CAS do not mutate`() {
        val original = case()
        assertEquals(LoyaltyTerminalCaseState.OPEN, original.state)
        assertEquals(1L, original.revision.value)
        val unchanged = original.observe(one, hash, LoyaltyTerminalCaseReason.AUTHORITY_PENDING)
        assertTrue(unchanged is LoyaltyTerminalCaseChange.Rejected)
        assertSame(original, (unchanged as LoyaltyTerminalCaseChange.Rejected).case)
        assertEquals(LoyaltyTerminalRejection.UNCHANGED, unchanged.reason)
        val changedHash = requireNotNull(LoyaltyFingerprint.fromWire("b".repeat(64)))
        val changed = original.observe(one, changedHash, LoyaltyTerminalCaseReason.AUTHORITY_CONFLICT) as LoyaltyTerminalCaseChange.Advanced
        assertEquals(2L, changed.after.revision.value)
        val stale = original.observe(two, changedHash, LoyaltyTerminalCaseReason.AUTHORITY_CONFLICT) as LoyaltyTerminalCaseChange.Rejected
        assertEquals(LoyaltyTerminalRejection.STALE_CASE, stale.reason)
        assertSame(original, stale.case)
        val resolved = original.resolve(one, changedHash, LoyaltyTerminalCaseResolution.COMMITTED) as LoyaltyTerminalCaseChange.Advanced
        assertEquals(LoyaltyTerminalCaseState.RESOLVED, resolved.after.state)
        assertEquals(2L, resolved.after.revision.value)
        assertNull(LoyaltyTerminalCase.open(UUID(0, 0), 10, reservation, LoyaltyTerminalCaseReason.AUTHORITY_PENDING, hash))
        assertNull(LoyaltyTerminalCase.open(UUID(0, 3), 10, reservation, LoyaltyTerminalCaseReason.UNKNOWN, hash))
    }

    @Test fun `admitted financial uncertainty is applied reconciliation while recheck rejection preserves exact case`() {
        val existing = case()
        val snapshot = requireNotNull(LoyaltyBoundTerminalSnapshot.reconciliation(request, 40,
            LoyaltyReservationState.PAYMENT_PENDING, one, LoyaltyReservationState.RECONCILIATION_REQUIRED, two, existing, at))
        val applied = requireNotNull(LoyaltyTerminalCommandResult.applied(request, snapshot, at))
        assertEquals(LoyaltyTerminalCommandOutcome.APPLIED, applied.outcome)
        assertNull(applied.rejection)
        assertNull(applied.caseBefore)
        val recheck = requireNotNull(LoyaltyTerminalRequest.recheck(UUID(0, 4), 10, reservation,
            LoyaltyPolicyId.V1, two, request.source, existing.id, one))
        val rejected = requireNotNull(LoyaltyTerminalCommandResult.rejected(recheck, LoyaltyTerminalRejection.UNCHANGED, existing, at))
        assertEquals(existing, rejected.caseBefore)
        assertSame(rejected.caseBefore, rejected.caseAfter)
        assertNull(rejected.snapshot)
        assertNull(LoyaltyTerminalCommandResult.applied(recheck, snapshot, at))
    }
}
