package com.storecore.loyalty.infrastructure

import com.fasterxml.jackson.databind.node.ObjectNode
import com.fasterxml.jackson.module.kotlin.jacksonObjectMapper
import com.storecore.loyalty.application.*
import com.storecore.loyalty.domain.*
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test
import java.util.UUID

class LoyaltyEarningProjectionSnapshotCodecTest {
    private val command = requireNotNull(LoyaltyEarningProjectionCommand.create(UUID(1, 2), 10, 20))
    private val codec = LoyaltyEarningProjectionSnapshotCodec()
    private val json = jacksonObjectMapper()
    private fun response(): ObjectNode = json.readTree("""{"result":"RECORDED","receipt":{"commandId":"${command.binding.commandId}","realm":"SYSTEM","actorId":"1","operation":"TERMINAL_SETTLE","aggregateType":"ORDER","aggregateId":"10","requestHash":"${command.binding.requestHash.value}","outcome":"APPLIED","originalHttpStatus":"200","snapshot":{"schemaVersion":1,"snapshotType":"EARNING_PROJECTION","orderId":"10","earningOutcome":"ZERO_ELIGIBLE_EARNING","reconciliation":null,"walletEffect":{"kind":"NO_CHANGE"}},"recordedAt":"2026-11-29T00:00:00Z"}}""") as ObjectNode
    private fun decode(n: ObjectNode) = codec.decode(n.toString(), command)

    @Test fun `valid zero positive and reconciliation receipts decode to closed types`() {
        val zero = (decode(response()) as LoyaltyEarningProjectionResult.Recorded).receipt
        assertSame(LoyaltyProjectionWalletEffect.NoChange, zero.snapshot.walletEffect)
        val positive = response()
        (positive["receipt"]["snapshot"] as ObjectNode).apply {
            put("earningOutcome", "CREDITED")
            set<ObjectNode>("walletEffect", json.readTree("""{"kind":"ISSUED","walletId":"2","beforeRevision":"3","afterRevision":"4","points":"5"}""") as ObjectNode)
        }
        assertEquals(5L, ((decode(positive) as LoyaltyEarningProjectionResult.Recorded).receipt.snapshot.walletEffect as LoyaltyProjectionWalletEffect.Issued).points.value)
        val reconciliation = response()
        (reconciliation["receipt"] as ObjectNode).apply { put("outcome", "RECONCILIATION_REQUIRED"); put("originalHttpStatus", "409") }
        (reconciliation["receipt"]["snapshot"] as ObjectNode).apply { putNull("earningOutcome"); put("reconciliation", "EXCLUDED") }
        assertSame(LoyaltyProjectionReconciliationReason.EXCLUDED, (decode(reconciliation) as LoyaltyEarningProjectionResult.Recorded).receipt.snapshot.reconciliation)
    }

    @Test fun `forged command bindings identities versions effects and timestamp fail closed`() {
        val mutations: List<(ObjectNode) -> Unit> = listOf(
            { (it["receipt"] as ObjectNode).put("actorId", "2") },
            { (it["receipt"] as ObjectNode).put("commandId", UUID.randomUUID().toString()) },
            { (it["receipt"] as ObjectNode).put("requestHash", "f".repeat(64)) },
            { (it["receipt"] as ObjectNode).put("aggregateId", "11") },
            { (it["receipt"] as ObjectNode).put("originalHttpStatus", "0200") },
            { (it["receipt"] as ObjectNode).put("recordedAt", "2026-11-29T00:00:00.001Z") },
            { (it["receipt"]["snapshot"] as ObjectNode).put("schemaVersion", "1") },
            { (it["receipt"]["snapshot"] as ObjectNode).put("orderId", "010") },
            { (it["receipt"]["snapshot"] as ObjectNode).put("snapshotType", "future") },
            { (it["receipt"]["snapshot"] as ObjectNode).put("earningOutcome", "CREDITED") },
            { (it["receipt"]["snapshot"] as ObjectNode).put("reconciliation", "future") },
            { (it["receipt"]["snapshot"]["walletEffect"] as ObjectNode).put("extra", "value") },
            { it.put("extra", "value") },
        )
        mutations.forEach { mutate -> assertSame(LoyaltyEarningProjectionResult.Unknown, decode(response().also(mutate))) }
        val encoded = response().toString()
        assertSame(LoyaltyEarningProjectionResult.Unknown, codec.decode(encoded.replace("\"result\":\"RECORDED\"", "\"result\":\"RECORDED\",\"result\":\"RECORDED\""), command))
        assertSame(LoyaltyEarningProjectionResult.Unknown, codec.decode("$encoded {}", command))
    }

    @Test fun `failure envelopes are exact and cannot carry an untrusted receipt`() {
        assertSame(LoyaltyEarningProjectionResult.AdmissionDenied, codec.decode("""{"result":"ADMISSION_DENIED"}""", command))
        assertSame(LoyaltyEarningProjectionResult.IdempotencyConflict, codec.decode("""{"result":"IDEMPOTENCY_CONFLICT"}""", command))
        assertSame(LoyaltyEarningProjectionResult.NotFound, codec.decode("""{"result":"NOT_FOUND"}""", command))
        assertSame(LoyaltyEarningProjectionResult.Unknown, codec.decode("""{"result":"NOT_FOUND","receipt":{}}""", command))
        assertSame(LoyaltyEarningProjectionResult.Unknown, codec.decode(null, command))
    }
}
