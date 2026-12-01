package com.storecore.loyalty.infrastructure

import com.storecore.loyalty.domain.*
import com.fasterxml.jackson.core.JsonFactory
import com.fasterxml.jackson.core.StreamReadConstraints
import com.fasterxml.jackson.core.StreamReadFeature
import com.fasterxml.jackson.databind.DeserializationFeature
import com.fasterxml.jackson.databind.JsonNode
import com.fasterxml.jackson.databind.ObjectMapper
import com.fasterxml.jackson.databind.node.ObjectNode
import java.time.Instant
import java.util.UUID

sealed class LoyaltyTerminalCaseDecodeResult {
    data class Decoded(val case: LoyaltyTerminalCase) : LoyaltyTerminalCaseDecodeResult()
    data object Unknown : LoyaltyTerminalCaseDecodeResult()
}
sealed class LoyaltyBoundTerminalSnapshotDecodeResult {
    data class Decoded(val snapshot: LoyaltyBoundTerminalSnapshot) : LoyaltyBoundTerminalSnapshotDecodeResult()
    data object Unknown : LoyaltyBoundTerminalSnapshotDecodeResult()
}
sealed class LoyaltyTerminalCommandResultDecodeResult {
    data class Decoded(val result: LoyaltyTerminalCommandResult) : LoyaltyTerminalCommandResultDecodeResult()
    data object Unknown : LoyaltyTerminalCommandResultDecodeResult()
}
class LoyaltyTerminalCaseCodec {
    fun decode(raw: String?): LoyaltyTerminalCaseDecodeResult = try {
        LoyaltyTerminalCaseDecodeResult.Decoded(TerminalCaseWire.read(ReceiptJson.parse(raw)))
    } catch (_: Exception) { LoyaltyTerminalCaseDecodeResult.Unknown }
    fun encode(value: LoyaltyTerminalCase): String = ReceiptJson.write(TerminalCaseWire.write(value))
}
class LoyaltyBoundTerminalSnapshotCodec {
    fun decode(raw: String?, request: LoyaltyTerminalRequest): LoyaltyBoundTerminalSnapshotDecodeResult = try {
        LoyaltyBoundTerminalSnapshotDecodeResult.Decoded(TerminalSnapshotWire.read(ReceiptJson.parse(raw), request))
    } catch (_: Exception) { LoyaltyBoundTerminalSnapshotDecodeResult.Unknown }
    fun encode(value: LoyaltyBoundTerminalSnapshot): String = ReceiptJson.write(TerminalSnapshotWire.write(value))
}
class LoyaltyTerminalCommandResultCodec {
    fun decode(raw: String?, request: LoyaltyTerminalRequest): LoyaltyTerminalCommandResultDecodeResult = try {
        val n = ReceiptJson.parse(raw)
        ReceiptJson.fields(n, "kind,schema,commandId,requestHash,outcome,rejection,snapshot,caseBefore,caseAfter,recordedAt")
        ReceiptJson.envelope(n, ReceiptKind.RESULT)
        val at = ReceiptJson.instant(n, "recordedAt")
        val result = requireNotNull(when (LoyaltyTerminalCommandOutcome.fromWire(ReceiptJson.text(n, "outcome"))) {
            LoyaltyTerminalCommandOutcome.APPLIED -> LoyaltyTerminalCommandResult.applied(request,
                TerminalSnapshotWire.read(n["snapshot"], request), at)
            LoyaltyTerminalCommandOutcome.REJECTED -> LoyaltyTerminalCommandResult.rejected(request,
                LoyaltyTerminalRejection.fromWire(ReceiptJson.text(n, "rejection")), TerminalCaseWire.optional(n["caseBefore"]), at)
            LoyaltyTerminalCommandOutcome.UNKNOWN -> null
        })
        check(writeNode(result) == n)
        LoyaltyTerminalCommandResultDecodeResult.Decoded(result)
    } catch (_: Exception) { LoyaltyTerminalCommandResultDecodeResult.Unknown }

    fun encode(value: LoyaltyTerminalCommandResult): String = ReceiptJson.write(writeNode(value))

    private fun writeNode(v: LoyaltyTerminalCommandResult) = ReceiptJson.obj().apply {
        put("kind", ReceiptKind.RESULT.wire); put("schema", 1)
        put("commandId", v.commandId.toString()); put("requestHash", v.requestHash.value)
        put("outcome", v.outcome.name); put("rejection", v.rejection?.name)
        set<JsonNode>("snapshot", v.snapshot?.let(TerminalSnapshotWire::write) ?: ReceiptJson.nil())
        set<JsonNode>("caseBefore", v.caseBefore?.let(TerminalCaseWire::write) ?: ReceiptJson.nil())
        set<JsonNode>("caseAfter", v.caseAfter?.let(TerminalCaseWire::write) ?: ReceiptJson.nil())
        put("recordedAt", requireNotNull(LoyaltyObservationScalars.instant(v.recordedAt)))
    }
}

private enum class ReceiptKind(val wire: String) {
    SNAPSHOT("loyalty-bound-terminal-snapshot-v1"), RESULT("loyalty-bound-terminal-command-result-v1"), UNKNOWN("UNKNOWN");
    companion object { fun fromWire(raw: String?) = entries.firstOrNull { it.wire == raw } ?: UNKNOWN }
}

/** Resource admission and scalar translation shared by this wire only; no domain reflection. */
private object ReceiptJson {
    private const val MAX_BYTES = 16384
    private val mapper = ObjectMapper(JsonFactory.builder()
        .enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION)
        .streamReadConstraints(StreamReadConstraints.builder().maxNestingDepth(8).maxStringLength(128).maxNumberLength(19).build())
        .build()).enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS)
    fun parse(raw: String?): JsonNode {
        requireNotNull(raw)
        check(raw.toByteArray(Charsets.UTF_8).size <= MAX_BYTES)
        return requireNotNull(mapper.readTree(raw)).also { bounded(it, 1) }
    }
    private fun bounded(n: JsonNode, depth: Int) {
        check(!n.isArray)
        if (n.isObject) {
            check(depth <= 8)
            n.fields().forEachRemaining { (name, value) ->
                check(name.length <= 128); bounded(value, depth + 1)
            }
        }
        if (n.isTextual) check(n.textValue().length <= 128)
        if (n.isNumber) check(n.asText().length <= 19)
    }
    fun write(n: ObjectNode): String = n.toString().also { parse(it) }
    fun obj(): ObjectNode = mapper.createObjectNode()
    fun nil(): JsonNode = mapper.nodeFactory.nullNode()
    fun fields(n: JsonNode, expected: String) {
        check(n.isObject && n.fieldNames().asSequence().toSet() == expected.split(',').toSet())
    }
    fun envelope(n: JsonNode, kind: ReceiptKind) {
        check(ReceiptKind.fromWire(text(n, "kind")) == kind)
        check(n["schema"].isIntegralNumber && n["schema"].asText() == "1")
    }
    fun text(n: JsonNode, field: String): String = requireNotNull(n[field]?.takeIf { it.isTextual }?.textValue())
    fun positive(n: JsonNode, field: String): Long = points(n, field).value.also { check(it > 0) }
    fun points(n: JsonNode, field: String): LoyaltyPoints = requireNotNull(LoyaltyPoints.fromWire(text(n, field)))
    fun revision(n: JsonNode, field: String): LoyaltyRevision = requireNotNull(LoyaltyRevision.fromWire(text(n, field)))
    fun hash(n: JsonNode, field: String): LoyaltyFingerprint = requireNotNull(LoyaltyFingerprint.fromWire(text(n, field)))
    fun uuid(n: JsonNode, field: String): UUID {
        val raw = text(n, field)
        return UUID.fromString(raw).also { check(it != UUID(0, 0) && it.toString() == raw) }
    }
    fun instant(n: JsonNode, field: String): Instant {
        val raw = text(n, field)
        return Instant.parse(raw).also { check(LoyaltyObservationScalars.instant(it) == raw) }
    }
}

private object TerminalCaseWire {
    fun optional(n: JsonNode): LoyaltyTerminalCase? = if (n.isNull) null else read(n)
    fun read(n: JsonNode): LoyaltyTerminalCase {
        ReceiptJson.fields(n, "id,orderId,reservationId,state,reason,resolution,revision,observationHash")
        return requireNotNull(LoyaltyTerminalCase.restore(ReceiptJson.uuid(n, "id"), ReceiptJson.positive(n, "orderId"),
            ReceiptJson.uuid(n, "reservationId"), LoyaltyTerminalCaseState.fromWire(ReceiptJson.text(n, "state")),
            LoyaltyTerminalCaseReason.fromWire(ReceiptJson.text(n, "reason")),
            LoyaltyTerminalCaseResolution.fromWire(ReceiptJson.text(n, "resolution")),
            ReceiptJson.revision(n, "revision"), ReceiptJson.hash(n, "observationHash")))
    }
    fun write(v: LoyaltyTerminalCase) = ReceiptJson.obj().apply {
        put("id", v.id.toString()); put("orderId", v.orderId.toString()); put("reservationId", v.reservationId.toString())
        put("state", v.state.name); put("reason", v.reason.name); put("resolution", v.resolution.name)
        put("revision", v.revision.value.toString()); put("observationHash", v.observationHash.value)
    }
    /** Replay the public transition; compare every field rather than invent a transition constructor. */
    fun change(before: LoyaltyTerminalCase?, after: LoyaltyTerminalCase?): LoyaltyTerminalCaseChange.Advanced? {
        if (before == null) return null
        requireNotNull(after)
        val change = when (after.state) {
            LoyaltyTerminalCaseState.OPEN -> before.observe(before.revision, after.observationHash, after.reason)
            LoyaltyTerminalCaseState.RESOLVED -> before.resolve(before.revision, after.observationHash, after.resolution)
            LoyaltyTerminalCaseState.UNKNOWN -> error("Unknown case state")
        }
        check(change is LoyaltyTerminalCaseChange.Advanced && write(change.after) == write(after))
        return change
    }
}

private object TerminalSnapshotWire {
    fun read(n: JsonNode, request: LoyaltyTerminalRequest): LoyaltyBoundTerminalSnapshot {
        ReceiptJson.fields(n, "kind,schema,commandId,requestHash,orderId,customerId,reservationId,policy,sourceKind,observationHash,beforeState,beforeRevision,afterState,afterRevision,result,walletEffect,earningEffect,issuedPoints,selectedPoints,releasedPoints,wallet,commitProof,releaseProof,caseBefore,caseAfter,recordedAt")
        ReceiptJson.envelope(n, ReceiptKind.SNAPSHOT)
        // All wire vocabulary crosses its single closed translator before projection comparison.
        check(LoyaltyPolicyId.fromWire(ReceiptJson.text(n, "policy")) == request.policy)
        check(LoyaltyTerminalSourceKind.fromWire(ReceiptJson.text(n, "sourceKind")) == request.source.kind)
        check(LoyaltyReservationState.fromWire(ReceiptJson.text(n, "beforeState")) != LoyaltyReservationState.UNKNOWN)
        check(LoyaltyReservationState.fromWire(ReceiptJson.text(n, "afterState")) != LoyaltyReservationState.UNKNOWN)
        check(LoyaltyTerminalWalletEffect.fromWire(ReceiptJson.text(n, "walletEffect")) != LoyaltyTerminalWalletEffect.UNKNOWN)
        check(LoyaltyTerminalEarningEffect.fromWire(ReceiptJson.text(n, "earningEffect")) != LoyaltyTerminalEarningEffect.UNKNOWN)
        val customer = ReceiptJson.positive(n, "customerId")
        val at = ReceiptJson.instant(n, "recordedAt")
        val before = TerminalCaseWire.optional(n["caseBefore"])
        val after = TerminalCaseWire.optional(n["caseAfter"])
        val change = TerminalCaseWire.change(before, after)
        val v = requireNotNull(when (LoyaltyBoundTerminalResult.fromWire(ReceiptJson.text(n, "result"))) {
            LoyaltyBoundTerminalResult.COMMITTED -> {
                val p = n["commitProof"]
                ReceiptJson.fields(p, "accreditedWitnessId,checkoutSnapshotId,checkoutSnapshotHash,bindingId,redeemLedgerId,allocationSetHash")
                val proof = requireNotNull(LoyaltyTerminalCommitProof.create(ReceiptJson.uuid(p, "accreditedWitnessId"),
                    ReceiptJson.positive(p, "checkoutSnapshotId"), ReceiptJson.hash(p, "checkoutSnapshotHash"),
                    ReceiptJson.uuid(p, "bindingId"), ReceiptJson.positive(p, "redeemLedgerId"), ReceiptJson.hash(p, "allocationSetHash")))
                val points = ReceiptJson.points(n, "issuedPoints")
                val earning = if (points.value == 0L) LoyaltyTerminalEarning.zero() else requireNotNull(LoyaltyTerminalEarning.credited(points))
                LoyaltyBoundTerminalSnapshot.committed(request, customer, wallet(n["wallet"]), ReceiptJson.points(n, "selectedPoints"), proof, earning, at, change)
            }
            LoyaltyBoundTerminalResult.RELEASED -> {
                val p = n["releaseProof"]
                ReceiptJson.fields(p, "verifiedUnpaidWitnessId,completeAttemptMembershipHash,unpaidApplicationId,bindingId,quoteId,quoteHash,allocationSetHash,fenceOrderId,releaseDispositionHash")
                val proof = requireNotNull(LoyaltyTerminalReleaseProof.create(ReceiptJson.uuid(p, "verifiedUnpaidWitnessId"),
                    ReceiptJson.hash(p, "completeAttemptMembershipHash"), ReceiptJson.positive(p, "unpaidApplicationId"),
                    ReceiptJson.uuid(p, "bindingId"), ReceiptJson.uuid(p, "quoteId"), ReceiptJson.hash(p, "quoteHash"),
                    ReceiptJson.hash(p, "allocationSetHash"), ReceiptJson.positive(p, "fenceOrderId"), ReceiptJson.hash(p, "releaseDispositionHash")))
                LoyaltyBoundTerminalSnapshot.released(request, customer, wallet(n["wallet"]), ReceiptJson.points(n, "selectedPoints"), proof, at, change)
            }
            LoyaltyBoundTerminalResult.RECONCILIATION -> if (change != null)
                LoyaltyBoundTerminalSnapshot.reconciliationRecheck(request, customer, change, at)
            else LoyaltyBoundTerminalSnapshot.reconciliation(request, customer, LoyaltyReservationState.PAYMENT_PENDING,
                request.expectedReservationRevision, LoyaltyReservationState.RECONCILIATION_REQUIRED,
                requireNotNull(LoyaltyRevision.fromWire("2")), requireNotNull(after), at)
            LoyaltyBoundTerminalResult.UNKNOWN -> null
        })
        check(write(v) == n)
        return v
    }
    private fun wallet(n: JsonNode): LoyaltyTerminalWalletProof {
        ReceiptJson.fields(n, "walletId,before,after")
        return requireNotNull(LoyaltyTerminalWalletProof.create(ReceiptJson.positive(n, "walletId"),
            ReceiptJson.revision(n, "before"), ReceiptJson.revision(n, "after")))
    }
    private fun wallet(v: LoyaltyTerminalWalletProof) = ReceiptJson.obj().apply {
        put("walletId", v.walletId.toString()); put("before", v.before.value.toString()); put("after", v.after.value.toString())
    }
    private fun commit(v: LoyaltyTerminalCommitProof) = ReceiptJson.obj().apply {
        put("accreditedWitnessId", v.accreditedWitnessId.toString()); put("checkoutSnapshotId", v.checkoutSnapshotId.toString())
        put("checkoutSnapshotHash", v.checkoutSnapshotHash.value); put("bindingId", v.bindingId.toString())
        put("redeemLedgerId", v.redeemLedgerId.toString()); put("allocationSetHash", v.allocationSetHash.value)
    }
    private fun release(v: LoyaltyTerminalReleaseProof) = ReceiptJson.obj().apply {
        put("verifiedUnpaidWitnessId", v.verifiedUnpaidWitnessId.toString()); put("completeAttemptMembershipHash", v.completeAttemptMembershipHash.value)
        put("unpaidApplicationId", v.unpaidApplicationId.toString()); put("bindingId", v.bindingId.toString())
        put("quoteId", v.quoteId.toString()); put("quoteHash", v.quoteHash.value); put("allocationSetHash", v.allocationSetHash.value)
        put("fenceOrderId", v.fenceOrderId.toString()); put("releaseDispositionHash", v.releaseDispositionHash.value)
    }
    fun write(v: LoyaltyBoundTerminalSnapshot): ObjectNode {
        val wallet: LoyaltyTerminalWalletProof?
        val selected: LoyaltyPoints?
        val committed: LoyaltyTerminalCommitProof?
        val released: LoyaltyTerminalReleaseProof?
        val change: LoyaltyTerminalCaseChange.Advanced?
        val after: LoyaltyTerminalCase?
        when (v) {
            is LoyaltyBoundTerminalSnapshot.Committed -> { wallet = v.wallet; selected = v.selectedPoints; committed = v.proof; released = null; change = v.caseChange; after = change?.after }
            is LoyaltyBoundTerminalSnapshot.Released -> { wallet = v.wallet; selected = v.selectedPoints; committed = null; released = v.proof; change = v.caseChange; after = change?.after }
            is LoyaltyBoundTerminalSnapshot.Reconciliation -> { wallet = null; selected = null; committed = null; released = null; change = v.caseChange; after = v.case }
        }
        return ReceiptJson.obj().apply {
            put("kind", ReceiptKind.SNAPSHOT.wire); put("schema", 1)
            put("commandId", v.commandId.toString()); put("requestHash", v.requestHash.value)
            put("orderId", v.orderId.toString()); put("customerId", v.customerId.toString()); put("reservationId", v.reservationId.toString())
            put("policy", v.policy.wire); put("sourceKind", v.sourceKind.name); put("observationHash", v.observationHash.value)
            put("beforeState", v.beforeState.name); put("beforeRevision", v.beforeRevision.value.toString())
            put("afterState", v.afterState.name); put("afterRevision", v.afterRevision.value.toString())
            put("result", v.result.name); put("walletEffect", v.walletEffect.name); put("earningEffect", v.earningEffect.name)
            put("issuedPoints", v.issuedPoints.value.toString()); put("selectedPoints", selected?.value?.toString())
            put("releasedPoints", (v as? LoyaltyBoundTerminalSnapshot.Released)?.releasedPoints?.value?.toString())
            set<JsonNode>("wallet", wallet?.let(::wallet) ?: ReceiptJson.nil())
            set<JsonNode>("commitProof", committed?.let(::commit) ?: ReceiptJson.nil())
            set<JsonNode>("releaseProof", released?.let(::release) ?: ReceiptJson.nil())
            set<JsonNode>("caseBefore", change?.before?.let(TerminalCaseWire::write) ?: ReceiptJson.nil())
            set<JsonNode>("caseAfter", after?.let(TerminalCaseWire::write) ?: ReceiptJson.nil())
            put("recordedAt", requireNotNull(LoyaltyObservationScalars.instant(v.recordedAt)))
        }
    }
}
