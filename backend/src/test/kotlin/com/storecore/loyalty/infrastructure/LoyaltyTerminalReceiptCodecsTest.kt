package com.storecore.loyalty.infrastructure

import com.fasterxml.jackson.databind.ObjectMapper
import com.storecore.loyalty.domain.*
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test
import java.util.UUID

class LoyaltyTerminalReceiptCodecsTest {
    private val json = ObjectMapper()
    private val cases = LoyaltyTerminalCaseCodec()
    private val snapshots = LoyaltyBoundTerminalSnapshotCodec()
    private val results = LoyaltyTerminalCommandResultCodec()
    private val a = "a".repeat(64)
    private val b = "b".repeat(64)
    private val reservation = "00000000-0000-0000-0000-000000000002"
    private val caseId = "00000000-0000-0000-0000-000000000003"
    private val at = "2026-11-30T00:00:00.123456Z"
    private fun rev(n: String) = requireNotNull(LoyaltyRevision.fromWire(n))
    private fun request(recheck: Boolean = false, observation: String = a, expected: String = "1") =
        if (recheck) requireNotNull(LoyaltyTerminalRequest.recheck(UUID(0, 4), 10, UUID.fromString(reservation),
            LoyaltyPolicyId.V1, rev("2"), requireNotNull(LoyaltyTerminalSource.application(40, requireNotNull(LoyaltyFingerprint.fromWire(observation)))),
            UUID.fromString(caseId), rev(expected)))
        else requireNotNull(LoyaltyTerminalRequest.settlement(UUID(0, 1), 10, UUID.fromString(reservation), LoyaltyPolicyId.V1,
            rev("1"), requireNotNull(LoyaltyTerminalSource.application(40, requireNotNull(LoyaltyFingerprint.fromWire(observation))))))
    private fun caseWire(hash: String = a, state: String = "OPEN", resolution: String = "NONE", revision: String = "1", reason: String = "AUTHORITY_PENDING") =
        """{"id":"$caseId","orderId":"10","reservationId":"$reservation","state":"$state","reason":"$reason","resolution":"$resolution","revision":"$revision","observationHash":"$hash"}"""
    private val wallet = """{"walletId":"60","before":"0","after":"1"}"""
    private val commit = """{"accreditedWitnessId":"00000000-0000-0000-0000-000000000007","checkoutSnapshotId":"10","checkoutSnapshotHash":"$a","bindingId":"$reservation","redeemLedgerId":"80","allocationSetHash":"$a"}"""
    private val release = """{"verifiedUnpaidWitnessId":"00000000-0000-0000-0000-000000000007","completeAttemptMembershipHash":"$a","unpaidApplicationId":"40","bindingId":"$reservation","quoteId":"00000000-0000-0000-0000-000000000009","quoteHash":"$a","allocationSetHash":"$a","fenceOrderId":"10","releaseDispositionHash":"$a"}"""
    private fun snapshotWire(req: LoyaltyTerminalRequest = request(), result: String = "COMMITTED", credited: Boolean = false,
        before: String = "null", after: String = "null"): String {
        val reconciliation = result == "RECONCILIATION"
        val released = result == "RELEASED"
        val walletEffect = if (reconciliation) "NONE" else if (released) "RELEASED" else if (credited) "REDEEMED_AND_CREDITED" else "REDEEMED"
        val earning = if (reconciliation || released) "NONE" else if (credited) "CREDITED" else "ZERO_ELIGIBLE_EARNING"
        return """{"kind":"loyalty-bound-terminal-snapshot-v1","schema":1,"commandId":"${req.binding.commandId}","requestHash":"${req.binding.requestHash.value}","orderId":"10","customerId":"90","reservationId":"$reservation","policy":"${req.policy.wire}","sourceKind":"APPLICATION","observationHash":"${req.source.observationHash.value}","beforeState":"${if (req.kind == LoyaltyTerminalRequestKind.BOUND_RECHECK) "RECONCILIATION_REQUIRED" else "PAYMENT_PENDING"}","beforeRevision":"${req.expectedReservationRevision.value}","afterState":"${if(reconciliation) "RECONCILIATION_REQUIRED" else result}","afterRevision":"${if (reconciliation) 2 else req.expectedReservationRevision.value + 1}","result":"$result","walletEffect":"$walletEffect","earningEffect":"$earning","issuedPoints":"${if(credited) 7 else 0}","selectedPoints":${if(reconciliation) "null" else "\"5\""},"releasedPoints":${if(released) "\"5\"" else "null"},"wallet":${if(reconciliation) "null" else wallet},"commitProof":${if(result == "COMMITTED") commit else "null"},"releaseProof":${if(released) release else "null"},"caseBefore":$before,"caseAfter":$after,"recordedAt":"$at"}"""
    }
    private fun resultWire(req: LoyaltyTerminalRequest = request(), snapshot: String = snapshotWire(req), rejection: String? = null,
        before: String = "null", after: String = before) =
        """{"kind":"loyalty-bound-terminal-command-result-v1","schema":1,"commandId":"${req.binding.commandId}","requestHash":"${req.binding.requestHash.value}","outcome":"${if(rejection == null) "APPLIED" else "REJECTED"}","rejection":${rejection?.let { "\"$it\"" } ?: "null"},"snapshot":$snapshot,"caseBefore":$before,"caseAfter":$after,"recordedAt":"$at"}"""

    @Test fun `independent case fixtures restore closed variants and encode exact fields`() {
        for (raw in listOf(caseWire(), caseWire(b, "RESOLVED", "COMMITTED", "2"), caseWire(b, "RESOLVED", "RELEASED", "9223372036854775807"))) {
            val decoded = cases.decode(raw) as LoyaltyTerminalCaseDecodeResult.Decoded
            assertEquals(json.readTree(raw), json.readTree(cases.encode(decoded.case)))
        }
    }
    @Test fun `independent settlement fixtures cover commit zero positive release and reconciliation`() {
        val req = request()
        for (raw in listOf(snapshotWire(), snapshotWire(credited = true), snapshotWire(result = "RELEASED"),
            snapshotWire(result = "RECONCILIATION", after = caseWire()))) {
            val decoded = snapshots.decode(raw, req) as LoyaltyBoundTerminalSnapshotDecodeResult.Decoded
            assertEquals(json.readTree(raw), json.readTree(snapshots.encode(decoded.snapshot)))
            val wire = resultWire(snapshot = raw)
            val result = results.decode(wire, req) as LoyaltyTerminalCommandResultDecodeResult.Decoded
            assertEquals(json.readTree(wire), json.readTree(results.encode(result.result)))
        }
    }
    @Test fun `recheck fixtures restore transitions through domain and retain exact cases`() {
        val req = request(true, b)
        for (result in listOf("COMMITTED", "RELEASED", "RECONCILIATION")) {
            val after = if(result == "RECONCILIATION") caseWire(b, revision = "2", reason = "AUTHORITY_CONFLICT")
                else caseWire(b, "RESOLVED", result, "2")
            val raw = snapshotWire(req, result, before = caseWire(), after = after)
            val decoded = snapshots.decode(raw, req) as LoyaltyBoundTerminalSnapshotDecodeResult.Decoded
            assertEquals(json.readTree(raw), json.readTree(snapshots.encode(decoded.snapshot)))
        }
    }
    @Test fun `rejected fixtures cover all reasons and unchanged resolved stale cases`() {
        val fixtures = listOf(request() to resultWire(snapshot = "null", rejection = "STALE_OBSERVATION"),
            request(true) to resultWire(request(true), "null", "UNCHANGED", caseWire()),
            request(true, b) to resultWire(request(true, b), "null", "STALE_OBSERVATION", caseWire()),
            request(true, b, "2") to resultWire(request(true, b, "2"), "null", "STALE_CASE", caseWire()),
            request(true) to resultWire(request(true), "null", "STALE_CASE", caseWire(b, "RESOLVED", "COMMITTED", "2")))
        for ((req, raw) in fixtures) {
            val result = results.decode(raw, req) as LoyaltyTerminalCommandResultDecodeResult.Decoded
            assertEquals(json.readTree(raw), json.readTree(results.encode(result.result)))
            assertSame(result.result.caseBefore, result.result.caseAfter)
        }
    }
    @Test fun `strict structure rejects every missing extra duplicate and wrong type field`() {
        val inputs = listOf(caseWire() to { s: String? -> cases.decode(s) == LoyaltyTerminalCaseDecodeResult.Unknown },
            snapshotWire() to { s: String? -> snapshots.decode(s, request()) == LoyaltyBoundTerminalSnapshotDecodeResult.Unknown },
            resultWire() to { s: String? -> results.decode(s, request()) == LoyaltyTerminalCommandResultDecodeResult.Unknown })
        for ((raw, unknown) in inputs) {
            val obj = json.readTree(raw) as com.fasterxml.jackson.databind.node.ObjectNode
            for (field in obj.fieldNames().asSequence().toList()) {
                assertTrue(unknown(obj.deepCopy().apply { remove(field) }.toString()), "missing $field")
                assertTrue(unknown(obj.deepCopy().apply { putArray(field).add("bad") }.toString()), "array $field")
                assertTrue(unknown(raw.dropLast(1) + ",\"$field\":" + obj[field] + "}"), "duplicate $field")
            }
            for (bad in listOf(null, "", "null", "[]", raw + " {}", raw.dropLast(1) + ",\"extra\":null}")) assertTrue(unknown(bad), "$bad")
        }
    }
    @Test fun `scalars aliases enum unknown cross binding and proof mutations fail closed`() {
        val raw = snapshotWire()
        val bad = listOf(raw.replace("snapshot-v1", "snapshot-v51"), raw.replace("snapshot-v1", "snapshot-v2"),
            raw.replace("\"schema\":1", "\"schema\":1.0"), raw.replace("\"schema\":1", "\"schema\":\"1\""),
            raw.replace("COMMITTED", "UNKNOWN"), raw.replace("REDEEMED", "redeemed"), raw.replace(a, "A".repeat(64)),
            raw.replace("\"customerId\":\"90\"", "\"customerId\":90"), raw.replace("\"90\"", "\"090\""),
            raw.replace("\"90\"", "\"+90\""), raw.replace("\"90\"", "\"９０\""), raw.replace("\"90\"", "\"9223372036854775808\""),
            raw.replace(at, "2026-11-30T00:00:00Z"), raw.replace(at, "2026-11-30T00:00:00.123456+00:00"),
            raw.replace("\"checkoutSnapshotId\":\"10\"", "\"checkoutSnapshotId\":\"11\""),
            raw.replace("\"after\":\"1\"", "\"after\":\"2\""), raw.replace("ZERO_ELIGIBLE_EARNING", "NONE"),
            raw.replace("\"releasedPoints\":null", "\"releasedPoints\":\"5\""), raw.replace("000000000007", "000000000000"),
            raw.replace("\"beforeRevision\":\"1\"", "\"beforeRevision\":\"2\""))
        for (wire in bad) assertEquals(LoyaltyBoundTerminalSnapshotDecodeResult.Unknown, snapshots.decode(wire, request()), wire)
        assertEquals(LoyaltyBoundTerminalSnapshotDecodeResult.Unknown, snapshots.decode(raw, request(observation = b)))
        for (wire in listOf(resultWire().replace(at, "2026-11-30T00:00:01.123456Z").replaceFirst("00:00:01", "00:00:00"),
            resultWire().replace("APPLIED", "UNKNOWN"), resultWire().replace("result-v1", "result-v2"),
            resultWire(snapshot = "null", rejection = "UNCHANGED"), resultWire(snapshot = "null", rejection = "UNKNOWN")))
            assertEquals(LoyaltyTerminalCommandResultDecodeResult.Unknown, results.decode(wire, request()))
        for (wire in listOf(caseWire(state = "UNKNOWN"), caseWire(resolution = "COMMITTED"), caseWire(reason = "pending"),
            caseWire(revision = "0"), caseWire().replace(caseId, caseId.uppercase().replace("003", "00A"))))
            assertEquals(LoyaltyTerminalCaseDecodeResult.Unknown, cases.decode(wire))
    }
    @Test fun `byte cap is exact and adversarial depth strings numbers and arrays fail closed`() {
        val raw = caseWire()
        val padded = raw + " ".repeat(16384 - raw.toByteArray(Charsets.UTF_8).size)
        assertTrue(cases.decode(padded) is LoyaltyTerminalCaseDecodeResult.Decoded)
        assertEquals(LoyaltyTerminalCaseDecodeResult.Unknown, cases.decode(padded + " "))
        for (wire in listOf("{\"x\":".repeat(9) + "null" + "}".repeat(9), "{\"x\":\"${"a".repeat(129)}\"}",
            "{\"x\":12345678901234567890}", "{\"x\":[]}"))
            assertEquals(LoyaltyTerminalCaseDecodeResult.Unknown, cases.decode(wire))
    }
    @Test fun `all document byte boundaries count UTF8 and reject cap plus one`() {
        for (raw in listOf(snapshotWire(), resultWire())) {
            val padding = " ".repeat(16384 - raw.toByteArray(Charsets.UTF_8).size)
            if (raw.contains("command-result")) {
                assertTrue(results.decode(raw + padding, request()) is LoyaltyTerminalCommandResultDecodeResult.Decoded)
                assertEquals(LoyaltyTerminalCommandResultDecodeResult.Unknown, results.decode(raw + padding + " ", request()))
            } else {
                assertTrue(snapshots.decode(raw + padding, request()) is LoyaltyBoundTerminalSnapshotDecodeResult.Decoded)
                assertEquals(LoyaltyBoundTerminalSnapshotDecodeResult.Unknown, snapshots.decode(raw + padding + " ", request()))
            }
        }
        assertEquals(LoyaltyTerminalCaseDecodeResult.Unknown, cases.decode(caseWire().dropLast(1) + ",\"x\":\"${"é".repeat(8192)}\"}"))
    }
    @Test fun `nested objects reject missing extra duplicate null and aliases without inference`() {
        val raw = snapshotWire()
        for (key in listOf("wallet", "commitProof")) {
            val root = json.readTree(raw) as com.fasterxml.jackson.databind.node.ObjectNode
            val nested = root[key] as com.fasterxml.jackson.databind.node.ObjectNode
            for (field in nested.fieldNames().asSequence().toList()) {
                val altered = root.deepCopy()
                (altered[key] as com.fasterxml.jackson.databind.node.ObjectNode).remove(field)
                assertEquals(LoyaltyBoundTerminalSnapshotDecodeResult.Unknown, snapshots.decode(altered.toString(), request()), "$key/$field")
            }
            for (replacement in listOf("null", nested.toString().dropLast(1) + ",\"extra\":null}",
                nested.toString().dropLast(1) + ",\"${nested.fieldNames().next()}\":null}")) {
                assertEquals(LoyaltyBoundTerminalSnapshotDecodeResult.Unknown,
                    snapshots.decode(raw.replace(nested.toString(), replacement), request()))
            }
        }
        val req = request(true, b)
        val valid = snapshotWire(req, "COMMITTED", before = caseWire(), after = caseWire(b, "RESOLVED", "COMMITTED", "2"))
        for (bad in listOf(valid.replace("\"reason\":\"AUTHORITY_PENDING\"", "\"reason\":\"UNKNOWN\""),
            valid.replace("\"revision\":\"2\"", "\"revision\":\"3\""),
            valid.replace("\"state\":\"RESOLVED\"", "\"state\":\"OPEN\""),
            valid.replace(caseId, "00000000-0000-0000-0000-000000000005")))
            assertEquals(LoyaltyBoundTerminalSnapshotDecodeResult.Unknown, snapshots.decode(bad, req))
        val rejected = resultWire(request(true), "null", "UNCHANGED", caseWire())
        assertEquals(LoyaltyTerminalCommandResultDecodeResult.Unknown,
            results.decode(rejected.replace("\"caseAfter\":" + caseWire(), "\"caseAfter\":" + caseWire(b)), request(true)))
        val released = snapshotWire(result = "RELEASED")
        for (bad in listOf(released.replace("\"unpaidApplicationId\":\"40\"", "\"unpaidApplicationId\":\"41\""),
            released.replace("\"fenceOrderId\":\"10\"", "\"fenceOrderId\":\"11\""),
            released.replace("\"releasedPoints\":\"5\"", "\"releasedPoints\":\"4\""),
            released.replace("\"quoteId\"", "\"quote\"")))
            assertEquals(LoyaltyBoundTerminalSnapshotDecodeResult.Unknown, snapshots.decode(bad, request()))
    }
    @Test fun `uncertain sources restore reconciliation without application inference`() {
        val observation = requireNotNull(LoyaltyFingerprint.fromWire(a))
        for (source in listOf(LoyaltyTerminalSource.noApplication(observation), LoyaltyTerminalSource.contradictorySet(observation))) {
            val req = requireNotNull(LoyaltyTerminalRequest.settlement(UUID(0, 1), 10, UUID.fromString(reservation), LoyaltyPolicyId.V1, rev("1"), source))
            val wire = snapshotWire(req, "RECONCILIATION", after = caseWire()).replace("\"sourceKind\":\"APPLICATION\"", "\"sourceKind\":\"${source.kind.name}\"")
            val decoded = snapshots.decode(wire, req) as LoyaltyBoundTerminalSnapshotDecodeResult.Decoded
            assertEquals(json.readTree(wire), json.readTree(snapshots.encode(decoded.snapshot)))
            assertEquals(LoyaltyBoundTerminalSnapshotDecodeResult.Unknown, snapshots.decode(snapshotWire(req), req))
        }
    }
    @Test fun `published V51 and E2 projection shapes and request envelope are not terminal receipts`() {
        val legacy = listOf("""{"snapshotType":"TERMINAL_SETTLEMENT","schemaVersion":1}""",
            """{"schemaVersion":1,"snapshotType":"EARNING_PROJECTION","orderId":"10","earningOutcome":"ZERO_ELIGIBLE_EARNING","reconciliation":null,"walletEffect":{"kind":"NO_CHANGE"}}""",
            LoyaltyTerminalRequestCodec().encode(request()))
        for (wire in legacy) {
            assertEquals(LoyaltyBoundTerminalSnapshotDecodeResult.Unknown, snapshots.decode(wire, request()))
            assertEquals(LoyaltyTerminalCommandResultDecodeResult.Unknown, results.decode(wire, request()))
            assertEquals(LoyaltyTerminalCaseDecodeResult.Unknown, cases.decode(wire))
        }
    }
}
