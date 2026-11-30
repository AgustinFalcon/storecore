package com.storecore.loyalty.infrastructure

import com.fasterxml.jackson.core.JsonParser
import com.fasterxml.jackson.databind.DeserializationFeature
import com.fasterxml.jackson.databind.JsonNode
import com.fasterxml.jackson.databind.ObjectMapper
import com.storecore.loyalty.application.LoyaltyEarningProjectionCommand
import com.storecore.loyalty.application.LoyaltyEarningProjectionResult
import com.storecore.loyalty.domain.*
import java.time.Instant

/** One strict persisted boundary; corrupt evidence never becomes a successful receipt. */
class LoyaltyEarningProjectionSnapshotCodec {
    private val json = ObjectMapper().enable(JsonParser.Feature.STRICT_DUPLICATE_DETECTION)
        .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS)

    fun decode(raw: String?, command: LoyaltyEarningProjectionCommand): LoyaltyEarningProjectionResult = try {
        val root = json.readTree(requireNotNull(raw))
        when (ProjectionResultKind.fromWire(text(root, "result"))) {
            ProjectionResultKind.RECORDED -> { exact(root, "result", "receipt"); recorded(root["receipt"], command) }
            ProjectionResultKind.ADMISSION_DENIED -> { exact(root, "result"); LoyaltyEarningProjectionResult.AdmissionDenied }
            ProjectionResultKind.IDEMPOTENCY_CONFLICT -> { exact(root, "result"); LoyaltyEarningProjectionResult.IdempotencyConflict }
            ProjectionResultKind.NOT_FOUND -> { exact(root, "result"); LoyaltyEarningProjectionResult.NotFound }
            ProjectionResultKind.RETRYABLE_FAILURE -> { exact(root, "result"); LoyaltyEarningProjectionResult.RetryableFailure }
            ProjectionResultKind.UNKNOWN -> LoyaltyEarningProjectionResult.Unknown
        }
    } catch (_: Exception) { LoyaltyEarningProjectionResult.Unknown }

    private fun recorded(n: JsonNode, command: LoyaltyEarningProjectionCommand): LoyaltyEarningProjectionResult {
        exact(n, "commandId", "realm", "actorId", "operation", "aggregateType", "aggregateId", "requestHash", "outcome", "originalHttpStatus", "snapshot", "recordedAt")
        val expected = command.binding
        check(text(n, "commandId") == expected.commandId.toString())
        check(LoyaltyRealm.fromWire(text(n, "realm")) == expected.realm)
        check(text(n, "actorId") == LoyaltyEarningProjectionCommand.SYSTEM_ACTOR_ID.toString())
        check(LoyaltyCommandOperation.fromWire(text(n, "operation")) == expected.operation)
        check(LoyaltyAggregateType.fromWire(text(n, "aggregateType")) == expected.aggregateType)
        check(text(n, "aggregateId") == expected.aggregateRef && text(n, "requestHash") == expected.requestHash.value)
        val outcome = LoyaltyOutcome.fromWire(text(n, "outcome"))
        val statusText = text(n, "originalHttpStatus")
        val status = LoyaltyReceiptStatus.fromWire(statusText.toIntOrNull())
        check(status.code.toString() == statusText)
        val at = Instant.parse(text(n, "recordedAt")).also { check(it.nano == 0 && it.toString() == text(n, "recordedAt")) }
        val snapshot = snapshot(n["snapshot"], command.orderId)
        return LoyaltyEarningProjectionResult.Recorded(requireNotNull(LoyaltyEarningProjectionReceipt.create(expected, outcome, status, snapshot, at)))
    }

    private fun snapshot(n: JsonNode, order: Long): LoyaltyEarningProjectionSnapshot {
        exact(n, "schemaVersion", "snapshotType", "orderId", "earningOutcome", "reconciliation", "walletEffect")
        check(n["schemaVersion"].isIntegralNumber && n["schemaVersion"].asText() == "1")
        check(LoyaltyProjectionSnapshotKind.fromWire(text(n, "snapshotType")) == LoyaltyProjectionSnapshotKind.EARNING_PROJECTION)
        check(positive(n, "orderId") == order)
        val earning = if (n["earningOutcome"].isNull) null else LoyaltyEarningOutcomeKind.fromWire(text(n, "earningOutcome"))
        val reconciliation = if (n["reconciliation"].isNull) null else LoyaltyProjectionReconciliationReason.fromWire(text(n, "reconciliation"))
        val effect = n["walletEffect"]
        val wallet = when (ProjectionEffectKind.fromWire(text(effect, "kind"))) {
            ProjectionEffectKind.NO_CHANGE -> { exact(effect, "kind"); LoyaltyProjectionWalletEffect.NoChange }
            ProjectionEffectKind.ISSUED -> {
                exact(effect, "kind", "walletId", "beforeRevision", "afterRevision", "points")
                requireNotNull(LoyaltyProjectionWalletEffect.Issued.create(positive(effect, "walletId"),
                    requireNotNull(LoyaltyRevision.fromWire(text(effect, "beforeRevision"))),
                    requireNotNull(LoyaltyRevision.fromWire(text(effect, "afterRevision"))),
                    requireNotNull(LoyaltyPoints.fromWire(text(effect, "points")))))
            }
            ProjectionEffectKind.UNKNOWN -> error("unknown effect")
        }
        return requireNotNull(LoyaltyEarningProjectionSnapshot.create(order, earning, reconciliation, wallet))
    }
    private fun exact(n: JsonNode, vararg fields: String) { check(n.isObject && n.fieldNames().asSequence().toSet() == fields.toSet()) }
    private fun text(n: JsonNode, field: String): String = n[field]?.takeIf { it.isTextual }?.textValue() ?: error("invalid text")
    private fun positive(n: JsonNode, field: String): Long = requireNotNull(LoyaltyPoints.fromWire(text(n, field))).value.also { check(it > 0) }
}

private enum class ProjectionResultKind {
    RECORDED, ADMISSION_DENIED, IDEMPOTENCY_CONFLICT, NOT_FOUND, RETRYABLE_FAILURE, UNKNOWN;
    companion object { fun fromWire(raw: String?) = entries.firstOrNull { it.name == raw } ?: UNKNOWN }
}
private enum class ProjectionEffectKind {
    NO_CHANGE, ISSUED, UNKNOWN;
    companion object { fun fromWire(raw: String?) = entries.firstOrNull { it.name == raw } ?: UNKNOWN }
}
