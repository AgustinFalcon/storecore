package com.storecore.loyalty.infrastructure

import com.fasterxml.jackson.core.JsonParser
import com.fasterxml.jackson.databind.DeserializationFeature
import com.fasterxml.jackson.databind.JsonNode
import com.fasterxml.jackson.databind.ObjectMapper
import com.storecore.loyalty.domain.*
import java.util.UUID

sealed class LoyaltyTerminalRequestDecodeResult private constructor() {
    data class Decoded(val request: LoyaltyTerminalRequest) : LoyaltyTerminalRequestDecodeResult()
    data object Unknown : LoyaltyTerminalRequestDecodeResult()
}

/** Strict immutable-intent boundary. Live observation verification belongs to the dormant writer. */
class LoyaltyTerminalRequestCodec {
    private val json = ObjectMapper().enable(JsonParser.Feature.STRICT_DUPLICATE_DETECTION)
        .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS)

    fun decode(raw: String?): LoyaltyTerminalRequestDecodeResult {
        return try {
            val n = json.readTree(requireNotNull(raw))
            check(n.isObject && n.fieldNames().asSequence().toSet() == FIELDS)
            check(RequestEnvelopeKind.fromWire(text(n, "kind")) == RequestEnvelopeKind.BOUND_TERMINAL)
            check(n["schema"].isIntegralNumber && n["schema"].asText() == "1")
            check(positive(n, "actorId") == 1L)
            check(LoyaltyCommandOperation.fromWire(text(n, "operation")) == LoyaltyCommandOperation.TERMINAL_SETTLE)
            check(LoyaltyAggregateType.fromWire(text(n, "aggregateType")) == LoyaltyAggregateType.ORDER)
            val command = uuid(n, "commandId")
            val order = positive(n, "orderId")
            val reservation = uuid(n, "reservationId")
            val policy = LoyaltyPolicyId.fromWire(text(n, "policy"))
            val revision = revision(n, "expectedReservationRevision")
            val observation = requireNotNull(LoyaltyFingerprint.fromWire(text(n, "observationHash")))
            val source = when (LoyaltyTerminalSourceKind.fromWire(text(n, "sourceKind"))) {
                LoyaltyTerminalSourceKind.APPLICATION -> requireNotNull(LoyaltyTerminalSource.application(positive(n, "applicationId"), observation))
                LoyaltyTerminalSourceKind.NO_APPLICATION -> {
                    check(n["applicationId"].isNull)
                    LoyaltyTerminalSource.noApplication(observation)
                }
                LoyaltyTerminalSourceKind.CONTRADICTORY_SET -> {
                    check(n["applicationId"].isNull)
                    LoyaltyTerminalSource.contradictorySet(observation)
                }
                LoyaltyTerminalSourceKind.UNKNOWN -> return LoyaltyTerminalRequestDecodeResult.Unknown
            }
            val request = when (LoyaltyTerminalRequestKind.fromWire(text(n, "requestKind"))) {
                LoyaltyTerminalRequestKind.BOUND_SETTLEMENT -> {
                    check(n["caseId"].isNull && n["expectedCaseRevision"].isNull)
                    LoyaltyTerminalRequest.settlement(command, order, reservation, policy, revision, source)
                }
                LoyaltyTerminalRequestKind.BOUND_RECHECK -> LoyaltyTerminalRequest.recheck(command, order, reservation,
                    policy, revision, source, uuid(n, "caseId"), revision(n, "expectedCaseRevision"))
                LoyaltyTerminalRequestKind.UNKNOWN -> return LoyaltyTerminalRequestDecodeResult.Unknown
            }
            val admitted = requireNotNull(request)
            check(LoyaltyFingerprint.fromWire(text(n, "requestHash")) == admitted.binding.requestHash)
            LoyaltyTerminalRequestDecodeResult.Decoded(admitted)
        } catch (_: Exception) { LoyaltyTerminalRequestDecodeResult.Unknown }
    }

    fun encode(request: LoyaltyTerminalRequest): String {
        val binding = request.binding
        return json.createObjectNode().apply {
            put("kind", RequestEnvelopeKind.BOUND_TERMINAL.wire)
            put("schema", 1)
            put("requestKind", request.kind.name)
            put("commandId", binding.commandId.toString())
            put("actorId", binding.actorId.toString())
            put("operation", binding.operation.wire)
            put("aggregateType", binding.aggregateType.wire)
            put("orderId", request.orderId.toString())
            put("reservationId", request.reservationId.toString())
            put("policy", request.policy.wire)
            put("expectedReservationRevision", request.expectedReservationRevision.value.toString())
            put("sourceKind", request.source.kind.name)
            put("applicationId", request.source.applicationId?.toString())
            put("observationHash", request.source.observationHash.value)
            put("caseId", request.caseId?.toString())
            put("expectedCaseRevision", request.expectedCaseRevision?.value?.toString())
            put("requestHash", binding.requestHash.value)
        }.toString()
    }

    private fun text(n: JsonNode, field: String): String =
        requireNotNull(n[field]?.takeIf { it.isTextual }?.textValue())

    private fun positive(n: JsonNode, field: String): Long =
        requireNotNull(LoyaltyPoints.fromWire(text(n, field))).value.also { check(it > 0) }

    private fun revision(n: JsonNode, field: String): LoyaltyRevision =
        requireNotNull(LoyaltyRevision.fromWire(text(n, field))).also { check(it.value > 0) }

    private fun uuid(n: JsonNode, field: String): UUID {
        val raw = text(n, field)
        return UUID.fromString(raw).also { check(it != UUID(0, 0) && it.toString() == raw) }
    }

    private companion object {
        val FIELDS = setOf("kind", "schema", "requestKind", "commandId", "actorId", "operation", "aggregateType",
            "orderId", "reservationId", "policy", "expectedReservationRevision", "sourceKind", "applicationId",
            "observationHash", "caseId", "expectedCaseRevision", "requestHash")
    }
}

private enum class RequestEnvelopeKind(val wire: String) {
    BOUND_TERMINAL("loyalty-bound-terminal-request-v1"), UNKNOWN("UNKNOWN");
    companion object { fun fromWire(raw: String?) = entries.firstOrNull { it.wire == raw } ?: UNKNOWN }
}
