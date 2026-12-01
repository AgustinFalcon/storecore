package com.storecore.loyalty.domain

import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test
import java.time.Instant
import java.util.UUID
import java.lang.reflect.Modifier
import java.lang.reflect.InvocationTargetException

class LoyaltyTerminalSnapshotTest {
    private val at = Instant.parse("2026-11-30T01:00:00.123456Z")
    private val h = requireNotNull(LoyaltyFingerprint.fromWire("a".repeat(64)))
    private val changed = requireNotNull(LoyaltyFingerprint.fromWire("b".repeat(64)))
    private fun rev(n: Long) = requireNotNull(LoyaltyRevision.fromWire(n.toString()))
    private fun points(n: Long) = requireNotNull(LoyaltyPoints.fromWire(n.toString()))
    private val reservation = UUID(0, 20)
    private fun request(hash: LoyaltyFingerprint = h) = requireNotNull(LoyaltyTerminalRequest.settlement(UUID(0, 10), 30,
        reservation, LoyaltyPolicyId.V1, rev(1), requireNotNull(LoyaltyTerminalSource.application(40, hash))))
    private fun case() = requireNotNull(LoyaltyTerminalCase.open(UUID(0, 50), 30, reservation,
        LoyaltyTerminalCaseReason.AUTHORITY_PENDING, h))
    private fun wallet(before: Long = 0, after: Long = 1) = LoyaltyTerminalWalletProof.create(60, rev(before), rev(after))
    private fun commit() = requireNotNull(LoyaltyTerminalCommitProof.create(UUID(0, 70), 30, h, reservation, 80, h))
    private fun release() = requireNotNull(LoyaltyTerminalReleaseProof.create(UUID(0, 70), h, 40, reservation, UUID(0, 90), h, h, 30, h))

    @Test fun `terminal vocabularies are closed and unknown is a boundary fallback`() {
        for (value in LoyaltyBoundTerminalResult.entries) assertEquals(value, LoyaltyBoundTerminalResult.fromWire(value.name))
        for (value in LoyaltyTerminalWalletEffect.entries) assertEquals(value, LoyaltyTerminalWalletEffect.fromWire(value.name))
        for (value in LoyaltyTerminalEarningEffect.entries) assertEquals(value, LoyaltyTerminalEarningEffect.fromWire(value.name))
        assertEquals(LoyaltyBoundTerminalResult.UNKNOWN, LoyaltyBoundTerminalResult.fromWire("paid"))
        assertEquals(LoyaltyTerminalWalletEffect.UNKNOWN, LoyaltyTerminalWalletEffect.fromWire(null))
        assertEquals(LoyaltyTerminalEarningEffect.UNKNOWN, LoyaltyTerminalEarningEffect.fromWire("credited"))
    }

    @Test fun `wallet effect advances exactly once including zero prior revision without overflow`() {
        assertNotNull(wallet())
        assertNotNull(wallet(Long.MAX_VALUE - 1, Long.MAX_VALUE))
        for ((before, after) in listOf(1L to 1L, 1L to 3L, 2L to 1L, Long.MAX_VALUE to Long.MAX_VALUE))
            assertNull(wallet(before, after))
        assertNull(LoyaltyTerminalWalletProof.create(0, rev(0), rev(1)))
    }

    @Test fun `commit zero and positive earning carry distinct inseparable effects`() {
        val zero = requireNotNull(LoyaltyBoundTerminalSnapshot.committed(request(), 90, requireNotNull(wallet()), points(5),
            commit(), LoyaltyTerminalEarning.zero(), at))
        assertEquals(LoyaltyBoundTerminalResult.COMMITTED, zero.result)
        assertEquals(LoyaltyTerminalWalletEffect.REDEEMED, zero.walletEffect)
        assertEquals(LoyaltyTerminalEarningEffect.ZERO_ELIGIBLE_EARNING, zero.earningEffect)
        assertEquals(0, zero.issuedPoints.value)
        assertEquals(LoyaltyReservationState.COMMITTED, zero.afterState)
        assertEquals(2, zero.afterRevision.value)
        assertNull(zero.caseChange)
        assertNull(LoyaltyTerminalEarning.credited(points(0)))
        val positive = requireNotNull(LoyaltyBoundTerminalSnapshot.committed(request(), 90, requireNotNull(wallet()), points(5),
            commit(), requireNotNull(LoyaltyTerminalEarning.credited(points(7))), at))
        assertEquals(LoyaltyTerminalWalletEffect.REDEEMED_AND_CREDITED, positive.walletEffect)
        assertEquals(LoyaltyTerminalEarningEffect.CREDITED, positive.earningEffect)
        assertEquals(7, positive.issuedPoints.value)
        assertNull(LoyaltyBoundTerminalSnapshot.committed(request(), 90, requireNotNull(wallet()), points(0), commit(), LoyaltyTerminalEarning.zero(), at))
        assertNull(LoyaltyBoundTerminalSnapshot.committed(request(), 0, requireNotNull(wallet()), points(5), commit(), LoyaltyTerminalEarning.zero(), at))
        assertNull(LoyaltyBoundTerminalSnapshot.committed(request(), 90, requireNotNull(wallet()), points(5), commit(), LoyaltyTerminalEarning.zero(), at.plusNanos(1)))
    }

    @Test fun `release carries unpaid membership binding quote fence and disposition but no earning or redeem`() {
        val released = requireNotNull(LoyaltyBoundTerminalSnapshot.released(request(), 90, requireNotNull(wallet()), points(5), release(), at))
        assertEquals(LoyaltyBoundTerminalResult.RELEASED, released.result)
        assertEquals(LoyaltyTerminalWalletEffect.RELEASED, released.walletEffect)
        assertEquals(LoyaltyTerminalEarningEffect.NONE, released.earningEffect)
        assertEquals(5, released.releasedPoints.value)
        assertEquals(0, released.issuedPoints.value)
        assertNull(released.caseChange)
        val foreignOrder = requireNotNull(LoyaltyTerminalReleaseProof.create(UUID(0, 70), h, 40, reservation, UUID(0, 90), h, h, 31, h))
        assertNull(LoyaltyBoundTerminalSnapshot.released(request(), 90, requireNotNull(wallet()), points(5), foreignOrder, at))
        val foreignApplication = requireNotNull(LoyaltyTerminalReleaseProof.create(UUID(0, 70), h, 41, reservation, UUID(0, 90), h, h, 30, h))
        assertNull(LoyaltyBoundTerminalSnapshot.released(request(), 90, requireNotNull(wallet()), points(5), foreignApplication, at))
    }

    @Test fun `proof admission refuses missing identities and raw malformed hashes are rejected once`() {
        assertNull(LoyaltyTerminalCommitProof.create(UUID(0, 0), 30, h, reservation, 80, h))
        assertNull(LoyaltyTerminalCommitProof.create(UUID(0, 70), 0, h, reservation, 80, h))
        assertNull(LoyaltyTerminalCommitProof.create(UUID(0, 70), 30, h, UUID(0, 0), 80, h))
        assertNull(LoyaltyTerminalCommitProof.create(UUID(0, 70), 30, h, reservation, 0, h))
        assertNull(LoyaltyTerminalReleaseProof.create(UUID(0, 0), h, 40, reservation, UUID(0, 90), h, h, 30, h))
        assertNull(LoyaltyTerminalReleaseProof.create(UUID(0, 70), h, 0, reservation, UUID(0, 90), h, h, 30, h))
        assertNull(LoyaltyTerminalReleaseProof.create(UUID(0, 70), h, 40, UUID(0, 0), UUID(0, 90), h, h, 30, h))
        assertNull(LoyaltyTerminalReleaseProof.create(UUID(0, 70), h, 40, reservation, UUID(0, 0), h, h, 30, h))
        assertNull(LoyaltyTerminalReleaseProof.create(UUID(0, 70), h, 40, reservation, UUID(0, 90), h, h, 0, h))
        assertNull(LoyaltyFingerprint.fromWire("not-a-hash"))
    }

    @Test fun `all variant and proof constructors are private and reflective construction retains validation`() {
        val roots = listOf(LoyaltyBoundTerminalSnapshot::class.java, LoyaltyTerminalEarning::class.java,
            LoyaltyTerminalWalletProof::class.java, LoyaltyTerminalCommitProof::class.java,
            LoyaltyTerminalReleaseProof::class.java, LoyaltyTerminalCase::class.java)
        for (root in roots) for (type in listOf(root) + root.declaredClasses.filter { root.isAssignableFrom(it) })
            type.declaredConstructors.filterNot { it.isSynthetic }.forEach {
                assertTrue(Modifier.isPrivate(it.modifiers), "${type.name} exposes $it")
            }
        val constructor = LoyaltyTerminalCommitProof::class.java.declaredConstructors.single { !it.isSynthetic }
        constructor.isAccessible = true
        val failure = assertThrows(InvocationTargetException::class.java) {
            constructor.newInstance(UUID(0, 0), 30L, h, reservation, 80L, h)
        }
        assertTrue(failure.cause is IllegalArgumentException)
    }

    @Test fun `terminal factories refuse invalid revision source and foreign binding`() {
        val source = requireNotNull(LoyaltyTerminalSource.application(40, h))
        for (revision in listOf(0L, 2L, 3L, Long.MAX_VALUE)) {
            val invalidRequest = LoyaltyTerminalRequest.settlement(UUID(0, 10), 30, reservation, LoyaltyPolicyId.V1, rev(revision), source)
            if (invalidRequest != null) {
                assertNull(LoyaltyBoundTerminalSnapshot.committed(invalidRequest, 90, requireNotNull(wallet()), points(5), commit(), LoyaltyTerminalEarning.zero(), at))
                assertNull(LoyaltyBoundTerminalSnapshot.released(invalidRequest, 90, requireNotNull(wallet()), points(5), release(), at))
            }
        }
        for (unavailable in listOf(LoyaltyTerminalSource.noApplication(h), LoyaltyTerminalSource.contradictorySet(h))) {
            val invalidRequest = requireNotNull(LoyaltyTerminalRequest.settlement(UUID(0, 10), 30, reservation, LoyaltyPolicyId.V1, rev(1), unavailable))
            assertNull(LoyaltyBoundTerminalSnapshot.committed(invalidRequest, 90, requireNotNull(wallet()), points(5), commit(), LoyaltyTerminalEarning.zero(), at))
            assertNull(LoyaltyBoundTerminalSnapshot.released(invalidRequest, 90, requireNotNull(wallet()), points(5), release(), at))
        }
        val foreignBinding = requireNotNull(LoyaltyTerminalCommitProof.create(UUID(0, 70), 30, h, UUID(0, 21), 80, h))
        val foreignOrder = requireNotNull(LoyaltyTerminalCommitProof.create(UUID(0, 70), 31, h, reservation, 80, h))
        for (proof in listOf(foreignBinding, foreignOrder))
            assertNull(LoyaltyBoundTerminalSnapshot.committed(request(), 90, requireNotNull(wallet()), points(5), proof, LoyaltyTerminalEarning.zero(), at))
    }

    @Test fun `restore enforces state resolution revision and identity across all closed combinations`() {
        for (state in LoyaltyTerminalCaseState.entries) for (resolution in LoyaltyTerminalCaseResolution.entries)
            for (revision in listOf(0L, 1L, 2L, Long.MAX_VALUE)) {
                val valid = (state == LoyaltyTerminalCaseState.OPEN && resolution == LoyaltyTerminalCaseResolution.NONE && revision >= 1) ||
                    (state == LoyaltyTerminalCaseState.RESOLVED && resolution in setOf(LoyaltyTerminalCaseResolution.COMMITTED, LoyaltyTerminalCaseResolution.RELEASED) && revision >= 2)
                assertEquals(valid, LoyaltyTerminalCase.restore(UUID(0, 50), 30, reservation, state,
                    LoyaltyTerminalCaseReason.AUTHORITY_PENDING, resolution, rev(revision), h) != null, "$state/$resolution/$revision")
            }
        assertNull(LoyaltyTerminalCase.restore(UUID(0, 0), 30, reservation, LoyaltyTerminalCaseState.OPEN,
            LoyaltyTerminalCaseReason.AUTHORITY_PENDING, LoyaltyTerminalCaseResolution.NONE, rev(1), h))
        assertNull(LoyaltyTerminalCase.restore(UUID(0, 50), 0, reservation, LoyaltyTerminalCaseState.OPEN,
            LoyaltyTerminalCaseReason.AUTHORITY_PENDING, LoyaltyTerminalCaseResolution.NONE, rev(1), h))
        assertNull(LoyaltyTerminalCase.restore(UUID(0, 50), 30, UUID(0, 0), LoyaltyTerminalCaseState.OPEN,
            LoyaltyTerminalCaseReason.AUTHORITY_PENDING, LoyaltyTerminalCaseResolution.NONE, rev(1), h))
        assertNull(LoyaltyTerminalCase.restore(UUID(0, 50), 30, reservation, LoyaltyTerminalCaseState.OPEN,
            LoyaltyTerminalCaseReason.UNKNOWN, LoyaltyTerminalCaseResolution.NONE, rev(1), h))
        val exhausted = requireNotNull(LoyaltyTerminalCase.restore(UUID(0, 50), 30, reservation, LoyaltyTerminalCaseState.OPEN,
            LoyaltyTerminalCaseReason.AUTHORITY_PENDING, LoyaltyTerminalCaseResolution.NONE, rev(Long.MAX_VALUE), h))
        assertEquals(LoyaltyTerminalCaseChange.RevisionExhausted, exhausted.observe(exhausted.revision, changed, LoyaltyTerminalCaseReason.AUTHORITY_CONFLICT))
        assertEquals(LoyaltyTerminalCaseChange.RevisionExhausted, exhausted.resolve(exhausted.revision, changed, LoyaltyTerminalCaseResolution.RELEASED))
    }

    @Test fun `recheck requires the validated changed observation transition and matching resolution`() {
        val original = case()
        val recheck = requireNotNull(LoyaltyTerminalRequest.recheck(UUID(0, 11), 30, reservation, LoyaltyPolicyId.V1, rev(2),
            requireNotNull(LoyaltyTerminalSource.application(40, changed)), original.id, rev(1)))
        val committed = original.resolve(rev(1), changed, LoyaltyTerminalCaseResolution.COMMITTED) as LoyaltyTerminalCaseChange.Advanced
        val released = original.resolve(rev(1), changed, LoyaltyTerminalCaseResolution.RELEASED) as LoyaltyTerminalCaseChange.Advanced
        assertNotNull(LoyaltyBoundTerminalSnapshot.committed(recheck, 90, requireNotNull(wallet()), points(5), commit(), LoyaltyTerminalEarning.zero(), at, committed))
        assertNull(LoyaltyBoundTerminalSnapshot.committed(recheck, 90, requireNotNull(wallet()), points(5), commit(), LoyaltyTerminalEarning.zero(), at))
        assertNull(LoyaltyBoundTerminalSnapshot.committed(recheck, 90, requireNotNull(wallet()), points(5), commit(), LoyaltyTerminalEarning.zero(), at, released))
        assertNull(LoyaltyBoundTerminalSnapshot.committed(request(), 90, requireNotNull(wallet()), points(5), commit(), LoyaltyTerminalEarning.zero(), at, committed))
        assertNotNull(LoyaltyBoundTerminalSnapshot.released(recheck, 90, requireNotNull(wallet()), points(5), release(), at, released))
        assertNull(LoyaltyBoundTerminalSnapshot.released(recheck, 90, requireNotNull(wallet()), points(5), release(), at, committed))
        val advanced = original.observe(rev(1), changed, LoyaltyTerminalCaseReason.AUTHORITY_CONFLICT) as LoyaltyTerminalCaseChange.Advanced
        assertNotNull(LoyaltyBoundTerminalSnapshot.reconciliationRecheck(recheck, 90, advanced, at))
        assertNull(LoyaltyBoundTerminalSnapshot.reconciliationRecheck(recheck, 90, committed, at))
        assertNull(LoyaltyBoundTerminalSnapshot.reconciliation(recheck, 90, LoyaltyReservationState.RECONCILIATION_REQUIRED,
            rev(2), LoyaltyReservationState.RECONCILIATION_REQUIRED, rev(2), advanced.after, at))
        val unchangedRequest = requireNotNull(LoyaltyTerminalRequest.recheck(UUID(0, 11), 30, reservation, LoyaltyPolicyId.V1, rev(2), request().source, original.id, rev(1)))
        assertNull(LoyaltyBoundTerminalSnapshot.reconciliationRecheck(unchangedRequest, 90, advanced, at))
    }

    @Test fun `envelope matches immutable binding time and closed unchanged case projections`() {
        val snapshot = requireNotNull(LoyaltyBoundTerminalSnapshot.released(request(), 90, requireNotNull(wallet()), points(5), release(), at))
        val result = requireNotNull(LoyaltyTerminalCommandResult.applied(request(), snapshot, at))
        assertEquals(request().binding.commandId, result.commandId)
        assertEquals(request().binding.requestHash, result.requestHash)
        assertNull(result.caseBefore)
        assertNull(result.caseAfter)
        assertNull(LoyaltyTerminalCommandResult.applied(request(), snapshot, at.plusSeconds(1)))
        assertNull(LoyaltyTerminalCommandResult.applied(request(changed), snapshot, at))
        val original = case()
        val resolved = (original.resolve(rev(1), changed, LoyaltyTerminalCaseResolution.COMMITTED) as LoyaltyTerminalCaseChange.Advanced).after
        val recheck = requireNotNull(LoyaltyTerminalRequest.recheck(UUID(0, 11), 30, reservation, LoyaltyPolicyId.V1, rev(2), request().source, original.id, rev(2)))
        assertNull(LoyaltyTerminalCommandResult.rejected(recheck, LoyaltyTerminalRejection.STALE_CASE, resolved, at))
        val stale = requireNotNull(LoyaltyTerminalCommandResult.rejected(recheck, LoyaltyTerminalRejection.STALE_CASE, original, at))
        assertSame(stale.caseBefore, stale.caseAfter)
        val racedRecheck = requireNotNull(LoyaltyTerminalRequest.recheck(UUID(0, 11), 30, reservation, LoyaltyPolicyId.V1, rev(2),
            request().source, original.id, rev(1)))
        val alreadyResolved = requireNotNull(LoyaltyTerminalCommandResult.rejected(racedRecheck, LoyaltyTerminalRejection.STALE_CASE, resolved, at))
        assertSame(resolved, alreadyResolved.caseBefore)
        assertSame(alreadyResolved.caseBefore, alreadyResolved.caseAfter)
        val sameResolvedObservation = requireNotNull(LoyaltyTerminalRequest.recheck(UUID(0, 11), 30, reservation, LoyaltyPolicyId.V1, rev(2),
            requireNotNull(LoyaltyTerminalSource.application(40, changed)), original.id, rev(2)))
        assertNull(LoyaltyTerminalCommandResult.rejected(sameResolvedObservation, LoyaltyTerminalRejection.UNCHANGED, resolved, at))
    }
}

