package com.storecore.loyalty.infrastructure

import com.fasterxml.jackson.databind.ObjectMapper
import com.fasterxml.jackson.databind.node.ObjectNode
import com.storecore.loyalty.domain.*
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test
import java.util.UUID

class LoyaltyTerminalRequestCodecTest {
    private val codec = LoyaltyTerminalRequestCodec()
    private val json = ObjectMapper()
    // Literal fixture and expected digest come from E30/E31A, never from this codec's encoder.
    private val golden = """{"kind":"loyalty-bound-terminal-request-v1","schema":1,"requestKind":"BOUND_SETTLEMENT","commandId":"00000000-0000-0000-0000-000000000001","actorId":"1","operation":"TERMINAL_SETTLE","aggregateType":"ORDER","orderId":"10","reservationId":"00000000-0000-0000-0000-000000000002","policy":"loyalty-policy-v1","expectedReservationRevision":"1","sourceKind":"APPLICATION","applicationId":"20","observationHash":"aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa","caseId":null,"expectedCaseRevision":null,"requestHash":"e1726ade48f171c52c7107bc3f901e75daab9dd94a0f5d05af4df32aeb3d4915"}"""

    private fun edited(edit: (ObjectNode) -> Unit): String = (json.readTree(golden) as ObjectNode).also(edit).toString()
    private fun unknown(raw: String?) = assertSame(LoyaltyTerminalRequestDecodeResult.Unknown, codec.decode(raw), raw)
    private fun decoded(raw: String): LoyaltyTerminalRequest =
        assertInstanceOf(LoyaltyTerminalRequestDecodeResult.Decoded::class.java, codec.decode(raw)).request

    @Test fun `independent golden decodes to typed immutable intent and encodes exact envelope`() {
        val request = decoded(golden)
        assertEquals(LoyaltyTerminalRequestKind.BOUND_SETTLEMENT, request.kind)
        assertEquals(LoyaltyTerminalSourceKind.APPLICATION, request.source.kind)
        assertEquals(20L, request.source.applicationId)
        assertEquals(LoyaltyRealm.SYSTEM, request.binding.realm)
        assertEquals("e1726ade48f171c52c7107bc3f901e75daab9dd94a0f5d05af4df32aeb3d4915", request.binding.requestHash.value)
        assertEquals(golden, codec.encode(request))
        assertEquals(request.binding.requestHash, decoded("  $golden\n").binding.requestHash)
    }

    @Test fun `all request source variants roundtrip without inventing optional identities`() {
        val observation = requireNotNull(LoyaltyFingerprint.fromWire("a".repeat(64)))
        val sources = listOf(requireNotNull(LoyaltyTerminalSource.application(20, observation)),
            LoyaltyTerminalSource.noApplication(observation), LoyaltyTerminalSource.contradictorySet(observation))
        val max = requireNotNull(LoyaltyRevision.fromWire(Long.MAX_VALUE.toString()))
        // Independently generated with Node Buffer.writeInt32BE and crypto SHA-256 over E30's tuple.
        val hashes = listOf(
            listOf("b7fcc499c8a02b9697185add895824ffa92c47af700f56053b9e017e9f068956", "f18abd69ed0d4a45ee9e12cfa1b0f90ef7be9eb2860f1d3cecc3b28df2689431"),
            listOf("339f1e239b174dbd7518f6db77f700d78b457c6468758cbcd8425033e0346e23", "58be33ebbc00c0c9453dbdcff7d75bdea4e7557b69b8244a936e8de7f82723b4"),
            listOf("5515e2d0f3f55c1f8b67af05c345578694fa202135de106cdd0708edbc3a65e1", "f1d1aee08e1235a8397c2af8646691a2c1e25b4e69a2595dc328adc2d2a23fb1"))
        sources.forEachIndexed { sourceIndex, source ->
            val requests = listOf(
                requireNotNull(LoyaltyTerminalRequest.settlement(UUID(0, 1), Long.MAX_VALUE, UUID(0, 2), LoyaltyPolicyId.V1, max, source)),
                requireNotNull(LoyaltyTerminalRequest.recheck(UUID(0, 1), Long.MAX_VALUE, UUID(0, 2), LoyaltyPolicyId.V1, max, source, UUID(0, 3), max)))
            requests.forEachIndexed { requestIndex, request ->
                val restored = decoded(codec.encode(request))
                assertEquals(hashes[sourceIndex][requestIndex], restored.binding.requestHash.value)
                assertEquals(LoyaltyCommandMatch.EXACT_REPLAY, request.binding.match(restored.binding))
                assertEquals(request.kind, restored.kind)
                assertEquals(source.kind, restored.source.kind)
                assertEquals(source.applicationId, restored.source.applicationId)
                assertEquals(request.caseId, restored.caseId)
                assertEquals(request.expectedCaseRevision, restored.expectedCaseRevision)
            }
        }
    }

    @Test fun `malformed or ambiguous JSON always returns closed Unknown`() {
        listOf(null, "", " ", "null", "true", "1", "\"text\"", "[]", "[$golden]", "{}", golden.dropLast(1),
            "$golden {}", "$golden null", "$golden garbage", "{\"kind\":null," + golden.drop(1),
            golden.replace("\"orderId\":\"10\"", "\"orderId\":\"10\",\"orderId\":\"10\""),
            golden.replace("\"schema\":1", "\"schema\":01")).forEach(::unknown)
        val fields = json.readTree(golden).fieldNames().asSequence().toList()
        fields.forEach { field -> unknown(edited { it.remove(field) }) }
        unknown(edited { it.put("extra", "untrusted") })
        fields.filterNot { it in listOf("caseId", "expectedCaseRevision") }.forEach { field ->
            unknown(edited { it.putNull(field) })
            unknown(edited { it.set<ObjectNode>(field, json.createObjectNode()) })
            unknown(edited { it.set<com.fasterxml.jackson.databind.JsonNode>(field, json.createArrayNode()) })
        }
    }

    @Test fun `schema enums fixed authority and foreign E2 V51 shapes fail closed`() {
        listOf("kind" to "loyalty-earning-projection-request-v1", "kind" to "loyalty-bound-terminal-snapshot-v1",
            "requestKind" to "SETTLEMENT", "requestKind" to "UNKNOWN", "sourceKind" to "UNKNOWN",
            "sourceKind" to "FUTURE", "policy" to "future", "operation" to "CREATE_RESERVATION",
            "operation" to "UNKNOWN", "aggregateType" to "WALLET", "aggregateType" to "UNKNOWN",
            "actorId" to "2").forEach { (field, value) -> unknown(edited { it.put(field, value) }) }
        listOf("0", "2", "\"1\"", "1.0", "1e0", "true").forEach { value ->
            unknown(golden.replace("\"schema\":1", "\"schema\":$value"))
        }
        unknown("""{"commandId":"00000000-0000-0000-0000-000000000001","orderId":"10","applicationId":"20"}""")
        unknown("""{"kind":"BOUND_SETTLEMENT","schemaVersion":1,"orderId":"10","result":"COMMITTED"}""")
    }

    @Test fun `numeric UUID and hash representations are canonical bounded and integrity checked`() {
        listOf("actorId", "orderId", "applicationId", "expectedReservationRevision").forEach { field ->
            listOf("0", "-1", "+1", "01", " 1", "1 ", "1.0", "1e0", "１", "9223372036854775808", "").forEach { value ->
                unknown(edited { it.put(field, value) })
            }
            unknown(edited { it.put(field, 1) })
        }
        listOf("commandId", "reservationId").forEach { field ->
            listOf("00000000-0000-0000-0000-000000000000", "0-0-0-0-1", "00000000-0000-0000-0000-00000000000A", "bad", "").forEach { value ->
                unknown(edited { it.put(field, value) })
            }
        }
        listOf("observationHash", "requestHash").forEach { field ->
            listOf("A".repeat(64), "a".repeat(63), "g".repeat(64), " " + "a".repeat(64)).forEach { value ->
                unknown(edited { it.put(field, value) })
            }
        }
        listOf("orderId" to "11", "applicationId" to "21", "expectedReservationRevision" to "2",
            "observationHash" to "b".repeat(64), "requestHash" to "b".repeat(64)).forEach { (field, value) ->
            unknown(edited { it.put(field, value) })
        }
    }

    @Test fun `cross variant case and application fields cannot enter the domain`() {
        unknown(edited { it.putNull("applicationId") })
        listOf(LoyaltyTerminalSourceKind.NO_APPLICATION, LoyaltyTerminalSourceKind.CONTRADICTORY_SET).forEach { source ->
            unknown(edited { it.put("sourceKind", source.name) })
        }
        unknown(edited { it.put("caseId", UUID(0, 3).toString()) })
        unknown(edited { it.put("expectedCaseRevision", "1") })
        unknown(edited { it.put("caseId", UUID(0, 3).toString()); it.put("expectedCaseRevision", "1") })
        val observation = requireNotNull(LoyaltyFingerprint.fromWire("a".repeat(64)))
        val revision = requireNotNull(LoyaltyRevision.fromWire("1"))
        val recheck = codec.encode(requireNotNull(LoyaltyTerminalRequest.recheck(UUID(0, 1), 10, UUID(0, 2),
            LoyaltyPolicyId.V1, revision, LoyaltyTerminalSource.noApplication(observation), UUID(0, 3), revision)))
        listOf("caseId", "expectedCaseRevision").forEach { field ->
            val root = json.readTree(recheck) as ObjectNode
            root.putNull(field); unknown(root.toString())
        }
        listOf("0", "01", "-1", "9223372036854775808").forEach { value ->
            unknown(recheck.replace("\"expectedCaseRevision\":\"1\"", "\"expectedCaseRevision\":\"$value\""))
        }
        unknown(recheck.replace(UUID(0, 3).toString(), "0-0-0-0-3"))
    }
}
