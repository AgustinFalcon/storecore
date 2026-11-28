package com.storecore.loyalty.infrastructure

import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test
import java.time.Instant

class CustomerLoyaltySnapshotDecoderTest {
    private val decoder = CustomerLoyaltySnapshotDecoder()
    private val command = "11111111-1111-1111-1111-111111111111"
    private val reservation = "22222222-2222-2222-2222-222222222222"
    private val at = Instant.parse("2026-11-28T12:00:00Z")
    private fun wallet(revision: String) = """{"schemaVersion":1,"walletId":"42","customerId":"7","ownerRealm":"CUSTOMER","revision":"$revision","policyVersion":"loyalty-policy-v1","at":"$at","lots":[]}"""
    private fun stored(before: String=wallet("0"), after: String=wallet("1")) = CustomerLoyaltyStoredReceipt(
        command,"CUSTOMER","7","CREATE_RESERVATION","WALLET","42","APPLIED",200,before,after,at,reservation)

    @Test fun `legacy create recovery is historical redacted and does not invent v2 quote fields`() {
        val receipt = decoder.receipt(stored())
        assertEquals("200",receipt.originalHttpStatus)
        val before = receipt.before as LegacyWalletCommandSnapshotDto
        val after = receipt.after as LegacyWalletCommandSnapshotDto
        assertEquals(reservation,after.createdReservationId)
        assertNull(before.createdReservationId)
        assertEquals("1", after.revision)
    }
    @Test fun `corrupt future missing correlation and impossible legacy transition fail closed`() {
        for (row in listOf(stored().copy(resultReservationId=null),stored(after=wallet("2")),
            stored(before=wallet("0").replace("\"schemaVersion\":1","\"schemaVersion\":3")),
            stored(before=wallet("0").replace("\"lots\":[]", "\"lots\":[{}]"))))
            assertThrows(CustomerLoyaltyUnavailable::class.java) { decoder.receipt(row) }
    }

    @Test fun `legacy cancel validates allocations before redacting and correlates paired transition`() {
        fun snapshot(state: String,revision: String,allocations: String="""[{"ordinal":1,"lotId":"10","points":"100"}]""") =
            """{"schemaVersion":1,"reservationId":"$reservation","walletId":"42","policyVersion":"loyalty-policy-v1","cartRevision":"9","walletRevision":"0","points":"100","createdAt":"${at.minusSeconds(10)}","expiresAt":"${at.plusSeconds(890)}","state":"$state","revision":"$revision","at":"$at","allocations":$allocations}"""
        val row=stored().copy(operation="CANCEL_RESERVATION",aggregateType="RESERVATION",aggregateId=reservation,
            before=snapshot("QUOTED","0"),after=snapshot("RELEASED","1"))
        val receipt=decoder.receipt(row)
        assertEquals("RELEASED",(receipt.after as LegacyReservationCommandSnapshotDto).state)
        assertFalse(com.fasterxml.jackson.databind.ObjectMapper().writeValueAsString(receipt).contains("allocations"))
        for (bad in listOf(row.copy(before=snapshot("QUOTED","0","""[{"ordinal":2,"lotId":"10","points":"100"}]""")),
            row.copy(before=snapshot("QUOTED","0","""[{"ordinal":1,"lotId":"10","points":"50"},{"ordinal":2,"lotId":"10","points":"50"}]""")),
            row.copy(after=row.after.replace("\"cartRevision\":\"9\"","\"cartRevision\":\"10\"")),
            row.copy(after=row.after.replace(reservation,command))))
            assertThrows(CustomerLoyaltyUnavailable::class.java) { decoder.receipt(bad) }
    }

    @Test fun `v2 create enforces cap equations wallet hold and immutable identity`() {
        fun projection(revision: String,available: String,held: String) = """{"walletId":"42","revision":"$revision","policyVersion":"loyalty-policy-v1","availablePoints":"$available","heldPoints":"$held","recoveryPendingPoints":"0","nextExpiryAt":"${at.plusSeconds(2000)}","nextExpiryPoints":"$available"}"""
        val quote="""{"snapshotRevision":"0","quoteHash":"${"b".repeat(64)}","currency":"ARS","walletRevisionBefore":"0","walletRevisionAfter":"1","eligiblePreRedemptionMinor":"250000","selectedPoints":"100","monetaryDiscountMinor":"10000","cap":{"availablePoints":"1000","merchandisePoints":"2500","tenPercentPoints":"250","policyLimitPoints":"10000","maximumPoints":"250"}}"""
        val reservationSnapshot="""{"reservationId":"$reservation","revision":"0","state":"QUOTED","policyVersion":"loyalty-policy-v1","points":"100","createdAt":"$at","expiresAt":"${at.plusSeconds(900)}","cartIdentity":{"kind":"FINGERPRINT","cartFingerprint":"${"a".repeat(64)}"},"quote":$quote}"""
        val before="""{"schemaVersion":2,"snapshotType":"CUSTOMER_RESERVATION_COMMAND","wallet":${projection("0","1000","0")},"reservation":null}"""
        val after="""{"schemaVersion":2,"snapshotType":"CUSTOMER_RESERVATION_COMMAND","wallet":${projection("1","900","100")},"reservation":$reservationSnapshot}"""
        val row=stored(before,after)
        assertEquals(reservation,(decoder.receipt(row).after as CustomerReservationCommandSnapshotDto).reservation!!.reservationId)
        for (bad in listOf(after.replace("\"heldPoints\":\"100\"","\"heldPoints\":\"99\""),after.replace("\"maximumPoints\":\"250\"","\"maximumPoints\":\"251\""),after.replace("\"state\":\"QUOTED\"","\"state\":\"FUTURE\"")))
            assertThrows(CustomerLoyaltyUnavailable::class.java) { decoder.receipt(row.copy(after=bad)) }
    }

    @Test fun `v2 rejected cancel keeps the exact reservation while rejected create keeps none`() {
        fun projection(revision: String,available: String,held: String) = """{"walletId":"42","revision":"$revision","policyVersion":"loyalty-policy-v1","availablePoints":"$available","heldPoints":"$held","recoveryPendingPoints":"0","nextExpiryAt":"${at.plusSeconds(2000)}","nextExpiryPoints":"$available"}"""
        val quote="""{"snapshotRevision":"0","quoteHash":"${"b".repeat(64)}","currency":"ARS","walletRevisionBefore":"0","walletRevisionAfter":"1","eligiblePreRedemptionMinor":"250000","selectedPoints":"100","monetaryDiscountMinor":"10000","cap":{"availablePoints":"1000","merchandisePoints":"2500","tenPercentPoints":"250","policyLimitPoints":"10000","maximumPoints":"250"}}"""
        fun reservationSnapshot(id: String) = """{"reservationId":"$id","revision":"0","state":"QUOTED","policyVersion":"loyalty-policy-v1","points":"100","createdAt":"$at","expiresAt":"${at.plusSeconds(900)}","cartIdentity":{"kind":"FINGERPRINT","cartFingerprint":"${"a".repeat(64)}"},"quote":$quote}"""
        fun snapshot(reservationJson: String) = """{"schemaVersion":2,"snapshotType":"CUSTOMER_RESERVATION_COMMAND","wallet":${projection("1","900","100")},"reservation":$reservationJson}"""
        val preserved=snapshot(reservationSnapshot(reservation))
        val rejectedCancel=stored(preserved,preserved).copy(operation="CANCEL_RESERVATION",aggregateType="RESERVATION",aggregateId=reservation,
            outcome="INVALID_STATE",status=409,resultReservationId=reservation)
        assertEquals(reservation,(decoder.receipt(rejectedCancel).before as CustomerReservationCommandSnapshotDto).reservation!!.reservationId)
        for(bad in listOf(rejectedCancel.copy(before=snapshot("null"),after=snapshot("null")),
            rejectedCancel.copy(before=snapshot(reservationSnapshot(command)),after=snapshot(reservationSnapshot(command)))))
            assertThrows(CustomerLoyaltyUnavailable::class.java) { decoder.receipt(bad) }
        val rejectedCreate=stored(snapshot("null"),snapshot("null")).copy(outcome="INVALID_STATE",status=409,resultReservationId=null)
        assertNull((decoder.receipt(rejectedCreate).before as CustomerReservationCommandSnapshotDto).reservation)
        assertThrows(CustomerLoyaltyUnavailable::class.java) { decoder.receipt(rejectedCreate.copy(before=preserved,after=preserved)) }
    }
}
