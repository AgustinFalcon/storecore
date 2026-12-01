package com.storecore.loyalty.infrastructure

import com.fasterxml.jackson.databind.JsonNode
import com.fasterxml.jackson.module.kotlin.jacksonObjectMapper

/** Fixture admission is closed and decoded once; no production-derived expected values. */
internal enum class GoldenAdmission {
    ADMITTED, REJECTED, UNKNOWN;
    companion object { fun fromWire(raw: String?) = entries.firstOrNull { it.name == raw } ?: UNKNOWN }
}

internal enum class GoldenReceiptKind(val group: String, val sqlFunction: String) {
    SNAPSHOT("snapshots", "public.loyalty_terminal_snapshot_wire_v1"),
    RESULT("results", "public.loyalty_terminal_result_wire_v1")
}

internal enum class GoldenPostgresInstantKind {
    FINITE, NON_FINITE, OUT_OF_RANGE, INVALID_LITERAL, UNKNOWN;
    companion object { fun fromWire(raw: String?) = entries.firstOrNull { it.name == raw } ?: UNKNOWN }
}

internal object LoyaltyTerminalGoldenVectors {
    val mapper = jacksonObjectMapper()
    val root: JsonNode = mapper.readTree(requireNotNull(javaClass.getResourceAsStream(
        "/loyalty/terminal/v1/sql-wire-golden.json")))
    fun group(name: String): List<JsonNode> = root.required(name).also { check(it.isArray) }.toList()
    fun admission(vector: JsonNode): GoldenAdmission = GoldenAdmission.fromWire(vector["admission"]?.textValue())
    fun postgresInstantKind(vector: JsonNode): GoldenPostgresInstantKind = GoldenPostgresInstantKind.fromWire(vector["kind"]?.textValue())
    fun expected(vector: JsonNode, field: String): String? = vector.required(field).let { if (it.isNull) null else it.textValue() }
}
