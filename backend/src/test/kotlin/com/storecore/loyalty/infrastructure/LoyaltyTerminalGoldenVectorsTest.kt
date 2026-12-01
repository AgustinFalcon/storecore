package com.storecore.loyalty.infrastructure

import com.storecore.loyalty.application.*
import com.storecore.loyalty.domain.*
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test
import java.math.BigDecimal
import java.security.MessageDigest
import java.time.Instant

class LoyaltyTerminalGoldenVectorsTest {
    private val vectors = LoyaltyTerminalGoldenVectors

    @Test fun `frozen independent frame bytes and request hashes agree with Kotlin`() {
        vectors.group("frames").forEach { v ->
            val fields = v["fields"].map { if (it.isNull) null else it.textValue() }
            val bytes = java.util.HexFormat.of().parseHex(v["bytes"].textValue())
            val independentlyHashed = java.util.HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes))
            assertEquals(v["hash"].textValue(), independentlyHashed, v["id"].textValue())
            assertEquals(v["hash"].textValue(), LoyaltyCanonicalFrames.hash(fields).value, v["id"].textValue())
        }
        vectors.group("requests").forEach { v ->
            val decoded = LoyaltyTerminalRequestCodec().decode(v["wire"].toString())
            when (vectors.admission(v)) {
                GoldenAdmission.ADMITTED -> {
                    assertTrue(decoded is LoyaltyTerminalRequestDecodeResult.Decoded, v["id"].textValue())
                    assertEquals(v["hash"].textValue(), (decoded as LoyaltyTerminalRequestDecodeResult.Decoded).request.binding.requestHash.value)
                }
                GoldenAdmission.REJECTED -> assertEquals(LoyaltyTerminalRequestDecodeResult.Unknown, decoded, v["id"].textValue())
                GoldenAdmission.UNKNOWN -> fail<Unit>("Unknown fixture admission")
            }
        }
    }

    @Test fun `complete persisted observation corpus crosses only the closed translator`() {
        vectors.group("observations").forEach { v ->
            val raw = vectors.mapper.treeToValue(v["wire"], LoyaltyPersistedTerminalObservation::class.java)
            val translated = LoyaltyTerminalObservationTranslator.fromWire(raw)
            when (vectors.admission(v)) {
                GoldenAdmission.ADMITTED -> {
                    assertTrue(translated is LoyaltyTerminalObservationTranslation.Decoded, v["id"].textValue())
                    val observed = (translated as LoyaltyTerminalObservationTranslation.Decoded).observation
                    assertEquals(v["hash"].textValue(), observed.hash.value, v["id"].textValue())
                    val fields = v["fields"].map { if (it.isNull) null else it.textValue() }
                    assertEquals(v["hash"].textValue(), LoyaltyCanonicalFrames.hash(fields).value)
                    val source = LoyaltyTerminalSourceKind.fromWire(v["source"].textValue())
                    assertNotEquals(LoyaltyTerminalSourceKind.UNKNOWN, source)
                    assertNotNull(observed.source(source), v["id"].textValue())
                    assertEquals(observed.hash, requireNotNull(LoyaltyTerminalObservation.create(observed.orderId, observed.binding,
                        observed.applications.reversed(), observed.inboxes.reversed(), observed.attempts.reversed(),
                        observed.payments.reversed(), observed.transactions.reversed(), observed.reversals.reversed(),
                        observed.incidents.reversed(), observed.fence)).hash)
                }
                GoldenAdmission.REJECTED -> assertEquals(LoyaltyTerminalObservationTranslation.Unknown, translated, v["id"].textValue())
                GoldenAdmission.UNKNOWN -> fail<Unit>("Unknown fixture admission")
            }
        }
    }

    @Test fun `terminal snapshots and command results admit only complete frozen variants`() {
        for (kind in GoldenReceiptKind.entries) for (v in vectors.group(kind.group)) {
            val request = (LoyaltyTerminalRequestCodec().decode(v["request"].toString()) as LoyaltyTerminalRequestDecodeResult.Decoded).request
            val encoded = when (kind) {
                GoldenReceiptKind.SNAPSHOT -> {
                    when (val decoded = LoyaltyBoundTerminalSnapshotCodec().decode(v["wire"].toString(), request)) {
                        is LoyaltyBoundTerminalSnapshotDecodeResult.Decoded -> LoyaltyBoundTerminalSnapshotCodec().encode(decoded.snapshot)
                        LoyaltyBoundTerminalSnapshotDecodeResult.Unknown -> null
                    }
                }
                GoldenReceiptKind.RESULT -> {
                    when (val decoded = LoyaltyTerminalCommandResultCodec().decode(v["wire"].toString(), request)) {
                        is LoyaltyTerminalCommandResultDecodeResult.Decoded -> LoyaltyTerminalCommandResultCodec().encode(decoded.result)
                        LoyaltyTerminalCommandResultDecodeResult.Unknown -> null
                    }
                }
            }
            when (vectors.admission(v)) {
                GoldenAdmission.ADMITTED -> assertEquals(v["wire"], vectors.mapper.readTree(requireNotNull(encoded) { v["id"].textValue() }))
                GoldenAdmission.REJECTED -> assertNull(encoded, v["id"].textValue())
                GoldenAdmission.UNKNOWN -> fail<Unit>("Unknown fixture admission")
            }
        }
    }

    @Test fun `scalar and case corpus agrees with Kotlin boundaries`() {
        vectors.group("money").forEach { v ->
            assertEquals(vectors.expected(v, "minor"), LoyaltyObservationScalars.minor(BigDecimal(v["amount"].textValue()),
                LoyaltyEvidenceCurrency.fromWire(v["currency"].textValue()))?.value?.toString(), v["id"].textValue())
        }
        vectors.group("instants").forEach { v ->
            assertEquals(v["canonical"].textValue(), LoyaltyObservationScalars.instant(Instant.parse(v["input"].textValue())))
        }
        vectors.group("postgresInstants").forEach { v ->
            when (vectors.postgresInstantKind(v)) {
                GoldenPostgresInstantKind.FINITE -> assertEquals(v["canonical"].textValue(),
                    LoyaltyObservationScalars.instant(Instant.parse(v["canonical"].textValue())), v["id"].textValue())
                GoldenPostgresInstantKind.NON_FINITE, GoldenPostgresInstantKind.OUT_OF_RANGE,
                GoldenPostgresInstantKind.INVALID_LITERAL -> assertTrue(v["canonical"].isNull)
                GoldenPostgresInstantKind.UNKNOWN -> fail<Unit>("Unknown PostgreSQL instant fixture kind")
            }
        }
        vectors.group("cases").forEach { v ->
            val result = LoyaltyTerminalCaseCodec().decode(v["wire"].toString())
            when (vectors.admission(v)) {
                GoldenAdmission.ADMITTED -> {
                    assertTrue(result is LoyaltyTerminalCaseDecodeResult.Decoded)
                    val encoded = LoyaltyTerminalCaseCodec().encode((result as LoyaltyTerminalCaseDecodeResult.Decoded).case)
                    assertEquals(v["wire"], vectors.mapper.readTree(encoded))
                }
                GoldenAdmission.REJECTED -> assertEquals(LoyaltyTerminalCaseDecodeResult.Unknown, result)
                GoldenAdmission.UNKNOWN -> fail<Unit>("Unknown fixture admission")
            }
        }
    }
}
