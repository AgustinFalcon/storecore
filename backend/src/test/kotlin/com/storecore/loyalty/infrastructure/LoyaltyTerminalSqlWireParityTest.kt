package com.storecore.loyalty.infrastructure

import org.flywaydb.core.Flyway
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.jdbc.datasource.DriverManagerDataSource
import org.testcontainers.containers.PostgreSQLContainer
import java.sql.SQLException
import com.fasterxml.jackson.databind.JsonNode
import com.fasterxml.jackson.databind.node.ObjectNode
import com.storecore.loyalty.application.*
import com.storecore.loyalty.domain.*
import com.storecore.commerce.domain.PaymentStatus
import com.storecore.commerce.domain.CheckoutAttemptState
import java.math.BigDecimal
import java.time.Instant
import java.util.UUID

/** Intentionally RED at V52: the first actual SQL invocation requires the missing E31F helper. */
class LoyaltyTerminalSqlWireParityTest {
    @Test fun `PostgreSQL astronomical range agrees with fixed Kotlin instants before missing formatter RED`() {
        PostgreSQLContainer<Nothing>("postgres:16-alpine").use { pg ->
            pg.start()
            Flyway.configure().dataSource(pg.jdbcUrl, pg.username, pg.password).locations("classpath:db/migration").load().migrate()
            val vectors = LoyaltyTerminalGoldenVectors
            pg.createConnection("").use { c ->
                // Read-only investigative expression, not a production helper or source of golden expectations.
                val astronomical = """
                    SELECT (CASE WHEN y<0 THEN '-'||pg_catalog.lpad((-y)::text,4,'0')
                                 WHEN y>9999 THEN '+'||y::text
                                 ELSE pg_catalog.lpad(y::text,4,'0') END)||
                           pg_catalog.to_char(t AT TIME ZONE 'UTC','"-"MM-DD"T"HH24:MI:SS.US"Z"')
                    FROM (SELECT ?::timestamptz t) p
                    CROSS JOIN LATERAL (SELECT CASE WHEN extract(year from t AT TIME ZONE 'UTC')<0
                        THEN extract(year from t AT TIME ZONE 'UTC')::int+1
                        ELSE extract(year from t AT TIME ZONE 'UTC')::int END y) q
                """.trimIndent()
                for (v in vectors.group("postgresInstants")) {
                    when (vectors.postgresInstantKind(v)) {
                        GoldenPostgresInstantKind.FINITE -> c.prepareStatement(astronomical).use { q ->
                            q.setString(1, v["postgres"].textValue())
                            q.executeQuery().use { rs -> assertTrue(rs.next()); assertEquals(v["canonical"].textValue(), rs.getString(1), v["id"].textValue()) }
                        }
                        GoldenPostgresInstantKind.NON_FINITE -> c.prepareStatement("SELECT pg_catalog.isfinite(?::timestamptz)").use { q ->
                            q.setString(1, v["postgres"].textValue())
                            q.executeQuery().use { rs -> assertTrue(rs.next()); assertFalse(rs.getBoolean(1), v["id"].textValue()) }
                        }
                        GoldenPostgresInstantKind.OUT_OF_RANGE, GoldenPostgresInstantKind.INVALID_LITERAL ->
                            c.prepareStatement("SELECT ?::timestamptz").use { q ->
                                q.setString(1, v["postgres"].textValue())
                                assertEquals(v["sqlState"].textValue(), assertThrows(SQLException::class.java) { q.executeQuery() }.sqlState, v["id"].textValue())
                            }
                        GoldenPostgresInstantKind.UNKNOWN -> fail<Unit>("Unknown PostgreSQL instant fixture kind")
                    }
                }
                // All PostgreSQL/Kotlin boundary expectations above must pass before the intentional absent-helper gap.
                for (v in vectors.group("postgresInstants")) {
                    when (vectors.postgresInstantKind(v)) {
                        GoldenPostgresInstantKind.FINITE, GoldenPostgresInstantKind.NON_FINITE ->
                            c.prepareStatement("SELECT public.loyalty_terminal_instant_v1(?::timestamptz)").use { q ->
                                q.setString(1, v["postgres"].textValue())
                                q.executeQuery().use { rs -> assertTrue(rs.next()); assertEquals(vectors.expected(v, "canonical"), rs.getString(1), v["id"].textValue()) }
                            }
                        GoldenPostgresInstantKind.OUT_OF_RANGE, GoldenPostgresInstantKind.INVALID_LITERAL -> Unit
                        GoldenPostgresInstantKind.UNKNOWN -> fail<Unit>("Unknown PostgreSQL instant fixture kind")
                    }
                }
                for (v in vectors.group("postgresInstants").filter { vectors.postgresInstantKind(it) == GoldenPostgresInstantKind.FINITE }) {
                    c.prepareStatement("SELECT public.loyalty_terminal_instant_v1(public.loyalty_terminal_parse_instant_v1(?))").use { q ->
                        q.setString(1, v["canonical"].textValue())
                        q.executeQuery().use { rs -> assertTrue(rs.next()); assertEquals(v["canonical"].textValue(), rs.getString(1), v["id"].textValue()) }
                    }
                }
            }
        }
    }

    @Test fun `PostgreSQL reproduces the independent wire corpus without financial writes`() {
        PostgreSQLContainer<Nothing>("postgres:16-alpine").use { pg ->
            pg.start()
            Flyway.configure().dataSource(pg.jdbcUrl, pg.username, pg.password).locations("classpath:db/migration").load().migrate()
            val db = JdbcTemplate(DriverManagerDataSource(pg.jdbcUrl, pg.username, pg.password))
            val vectors = LoyaltyTerminalGoldenVectors
            fun rows() = db.queryForList("SELECT tablename FROM pg_catalog.pg_tables WHERE schemaname='public' AND tablename<>'flyway_schema_history' ORDER BY tablename", String::class.java)
                .associateWith { table ->
                    require(table.matches(Regex("[a-z0-9_]+")))
                    db.queryForList("SELECT pg_catalog.to_jsonb(t)::text FROM public.\"$table\" t ORDER BY pg_catalog.to_jsonb(t)::text", String::class.java)
                }
            val before = rows()
            db.execute("CREATE FUNCTION public.sha256(bytea) RETURNS bytea LANGUAGE plpgsql AS 'BEGIN RAISE EXCEPTION ''public shadow invoked''; END'")
            db.dataSource!!.connection.use { c -> c.createStatement().use { s ->
                s.execute("CREATE FUNCTION pg_temp.sha256(bytea) RETURNS bytea LANGUAGE plpgsql AS 'BEGIN RAISE EXCEPTION ''temporary shadow invoked''; END'")
                s.execute("CREATE FUNCTION pg_temp.loyalty_terminal_parse_instant_v1(text) RETURNS timestamptz LANGUAGE plpgsql AS 'BEGIN RAISE EXCEPTION ''temporary parser shadow invoked''; END'")
                s.execute("SET search_path=pg_temp,public,pg_catalog")
                s.execute("SET ROLE storecore_migrator")
                c.prepareStatement("SELECT public.loyalty_terminal_frame_hash_v1(ARRAY['é','😀'])").use { q ->
                    q.executeQuery().use { rs -> assertTrue(rs.next()); assertEquals(vectors.group("frames").first { it["id"].textValue()=="unicode" }["hash"].textValue(), rs.getString(1)) }
                }
                c.prepareStatement("SELECT public.loyalty_terminal_case_wire_v1(?::jsonb)::text").use { q ->
                    q.setString(1, vectors.group("cases").first()["wire"].toString())
                    q.executeQuery().use { rs -> assertTrue(rs.next()); assertNotNull(rs.getString(1)) }
                }
                c.prepareStatement("SELECT public.loyalty_terminal_snapshot_wire_v1(?::jsonb,?::jsonb)::text").use { q ->
                    val v = vectors.group("snapshots").first()
                    q.setString(1,v["wire"].toString()); q.setString(2,v["request"].toString())
                    q.executeQuery().use { rs -> assertTrue(rs.next()); assertNotNull(rs.getString(1)) }
                }
                s.execute("RESET ROLE")
            } }
            vectors.group("frames").forEach { v ->
                db.dataSource!!.connection.use { c ->
                    val fields = v["fields"].map { if (it.isNull) null else it.textValue() }.toTypedArray()
                    val array = c.createArrayOf("text", fields)
                    try {
                        c.prepareStatement("SELECT public.loyalty_terminal_frame_hash_v1(?)").use { s ->
                            s.setArray(1, array)
                            s.executeQuery().use { rs -> assertTrue(rs.next()); assertEquals(v["hash"].textValue(), rs.getString(1), v["id"].textValue()) }
                        }
                    } finally { array.free() }
                }
            }
            vectors.group("requests").forEach { v ->
                assertEquals(vectors.expected(v, "hash"), db.queryForObject(
                    "SELECT public.loyalty_terminal_request_hash_v1(?::jsonb)", String::class.java, v["wire"].toString()), v["id"].textValue())
            }
            vectors.group("observations").forEach { v ->
                assertEquals(vectors.expected(v, "hash"), db.queryForObject(
                    "SELECT public.loyalty_terminal_observation_hash_v1(?::jsonb)", String::class.java, v["wire"].toString()), v["id"].textValue())
            }
            vectors.group("money").forEach { v ->
                assertEquals(vectors.expected(v, "minor"), db.queryForObject(
                    "SELECT public.loyalty_terminal_ars_minor_v1(?::numeric,?)::text", String::class.java,
                    v["amount"].textValue(), v["currency"].textValue()), v["id"].textValue())
            }
            for (zone in listOf("UTC", "America/Argentina/Buenos_Aires", "Asia/Tokyo")) {
                db.dataSource!!.connection.use { c -> c.createStatement().use { s ->
                    s.execute("SET TIME ZONE '$zone'")
                    for (style in listOf("ISO, MDY", "SQL, DMY", "German, DMY")) {
                        for (v in vectors.group("instants")) {
                            // pgjdbc rejects non-ISO ParameterStatus. Assert inside one server block,
                            // restoring ISO before command completion; no formatter gate is skipped.
                            val input = v["input"].textValue()
                            val expected = v["canonical"].textValue()
                            s.execute("""
                                DO $$ BEGIN
                                  PERFORM pg_catalog.set_config('DateStyle','$style',true);
                                  IF public.loyalty_terminal_instant_v1('$input'::timestamptz) IS DISTINCT FROM '$expected'
                                  THEN RAISE EXCEPTION 'DateStyle formatting drift'; END IF;
                                  PERFORM pg_catalog.set_config('DateStyle','ISO, MDY',true);
                                END $$;
                            """.trimIndent())
                        }
                    }
                } }
            }
            vectors.group("cases").forEach { v ->
                val encoded = db.queryForObject("SELECT public.loyalty_terminal_case_wire_v1(?::jsonb)::text", String::class.java, v["wire"].toString())
                when (vectors.admission(v)) {
                    GoldenAdmission.ADMITTED -> assertEquals(v["wire"], vectors.mapper.readTree(requireNotNull(encoded)))
                    GoldenAdmission.REJECTED -> assertNull(encoded)
                    GoldenAdmission.UNKNOWN -> fail<Unit>("Unknown fixture admission")
                }
            }
            for (kind in GoldenReceiptKind.entries) {
                for (v in vectors.group(kind.group)) {
                    val encoded = db.queryForObject("SELECT ${kind.sqlFunction}(?::jsonb,?::jsonb)::text", String::class.java,
                        v["wire"].toString(), v["request"].toString())
                    when (vectors.admission(v)) {
                        GoldenAdmission.ADMITTED -> assertEquals(v["wire"], vectors.mapper.readTree(requireNotNull(encoded)))
                        GoldenAdmission.REJECTED -> assertNull(encoded)
                        GoldenAdmission.UNKNOWN -> fail<Unit>("Unknown fixture admission")
                    }
                }
            }
            assertNull(db.queryForObject("SELECT public.loyalty_terminal_frame_hash_v1(NULL)", String::class.java))
            assertNull(db.queryForObject("SELECT public.loyalty_terminal_frame_hash_v1('[0:0]={x}'::text[])", String::class.java))
            assertNull(db.queryForObject("SELECT public.loyalty_terminal_frame_hash_v1(ARRAY[['x'],['y']])", String::class.java))
            for (amount in listOf("NaN", "Infinity", "-Infinity")) {
                assertNull(db.queryForObject("SELECT public.loyalty_terminal_ars_minor_v1(?::numeric,'ARS')", Long::class.java, amount))
            }
            verifyObservationMutations(db)
            verifyReceiptMutations(db)
            verifyRechecks(db)
            assertEquals(before, rows(), "pure E31F helpers cannot write commercial or loyalty data")
        }
    }

    private fun scalarMutations(root: ObjectNode, wrongTypes: Boolean = false): List<ObjectNode> {
        val result = mutableListOf<ObjectNode>()
        fun visit(n: JsonNode, path: String) {
            when {
                n.isObject -> n.fields().forEachRemaining { (key, value) -> visit(value, "$path/$key") }
                n.isArray -> n.forEachIndexed { index, value -> visit(value, "$path/$index") }
                n.isTextual -> {
                    val s = n.textValue()
                    val changed = when {
                        s.matches(Regex("[0-9]+")) -> (s.toBigInteger() + java.math.BigInteger.ONE).toString()
                        s.matches(Regex("[0-9]+[.][0-9]+")) -> BigDecimal(s).add(BigDecimal("0.01")).toPlainString()
                        s.matches(Regex("[a-f0-9]{64}")) -> "b".repeat(64)
                        s.matches(Regex("[a-f0-9-]{36}")) -> UUID(0, 99).toString()
                        s.endsWith("Z") -> runCatching { LoyaltyObservationScalars.instant(Instant.parse(s).plusNanos(1000)) }.getOrNull() ?: s+"x"
                        else -> s+"x"
                    }
                    result += root.deepCopy().apply { (at(path.substringBeforeLast('/')) as ObjectNode).put(path.substringAfterLast('/'), changed) }
                    if (wrongTypes) {
                        val factory = LoyaltyTerminalGoldenVectors.mapper.nodeFactory
                        for (value in listOf(factory.numberNode(s.toBigDecimalOrNull() ?: BigDecimal.ONE),factory.booleanNode(true),factory.arrayNode(),factory.objectNode(),factory.nullNode())) {
                            result += root.deepCopy().apply {
                                (at(path.substringBeforeLast('/')) as ObjectNode).set<JsonNode>(path.substringAfterLast('/'),value)
                            }
                        }
                    }
                }
            }
        }
        visit(root, "")
        return result
    }

    private fun verifyObservationMutations(db: JdbcTemplate) {
        val vectors = LoyaltyTerminalGoldenVectors
        val original = vectors.group("observations").first { it["id"].textValue()=="complete-contradictory" }["wire"] as ObjectNode
        fun verify(wire: ObjectNode) {
            val raw = vectors.mapper.treeToValue(wire, LoyaltyPersistedTerminalObservation::class.java)
            val expected = when (val decoded = LoyaltyTerminalObservationTranslator.fromWire(raw)) {
                is LoyaltyTerminalObservationTranslation.Decoded -> decoded.observation.hash.value
                LoyaltyTerminalObservationTranslation.Unknown -> null
            }
            assertEquals(expected, db.queryForObject("SELECT public.loyalty_terminal_observation_hash_v1(?::jsonb)", String::class.java, wire.toString()), wire.toString())
        }
        // Metamorphic parity extends the fixed independent golden; these values never rewrite the fixture.
        scalarMutations(original).forEach(::verify)
        for (collection in listOf("applications","inboxes","attempts","payments","transactions","reversals","incidents")) {
            verify(original.deepCopy().apply { (get(collection) as com.fasterxml.jackson.databind.node.ArrayNode).remove(0) })
            verify(original.deepCopy().apply {
                val rows = get(collection) as com.fasterxml.jackson.databind.node.ArrayNode
                rows.add((rows[0].deepCopy() as ObjectNode).apply { put("id", "1001") })
            })
            verify(original.deepCopy().apply {
                val rows = get(collection) as com.fasterxml.jackson.databind.node.ArrayNode
                rows.add(rows[0].deepCopy<JsonNode>())
            })
        }
        val states = listOf(
            Triple("applications","transition",LoyaltyCommercialTransition.PAYMENT_REJECTED.name),
            Triple("attempts","state",CheckoutAttemptState.ACCREDITED.name),
            Triple("payments","status",PaymentStatus.REJECTED.name),
            Triple("transactions","status",LoyaltyObservedProviderStatus.PROCESSED.wire),
            Triple("reversals","kind",LoyaltyObservedReversalKind.FRAUD.name),
            Triple("reversals","review",LoyaltyObservedReviewState.RESOLVED.name),
            Triple("incidents","kind",LoyaltyObservedIncidentKind.PAID_WITHOUT_STOCK.name))
        for ((collection,field,value) in states) verify(original.deepCopy().apply { (get(collection)[0] as ObjectNode).put(field,value) })
        for (reference in listOf("😀".repeat(128),"😀".repeat(129),"x".repeat(256),"x".repeat(257),"\u00a0edge","edge\u3000","embedded\u0085control")) {
            verify(original.deepCopy().apply { (get("payments")[0] as ObjectNode).put("externalReference",reference) })
        }
        verify(original.deepCopy().apply { putNull("fence") })
        verify(original.deepCopy().apply { (get("transactions")[0] as ObjectNode).put("detail",LoyaltyObservedProviderDetail.ACCREDITED.wire) })
        verify(original.deepCopy().apply { (get("payments")[0] as ObjectNode).put("providerPaymentId","remote") })
    }

    private fun verifyReceiptMutations(db: JdbcTemplate) {
        val vectors = LoyaltyTerminalGoldenVectors
        for (kind in GoldenReceiptKind.entries) for (v in vectors.group(kind.group).filter { vectors.admission(it)==GoldenAdmission.ADMITTED }) {
            val request = (LoyaltyTerminalRequestCodec().decode(v["request"].toString()) as LoyaltyTerminalRequestDecodeResult.Decoded).request
            val base = v["wire"] as ObjectNode
            val candidates = scalarMutations(base,wrongTypes = true) + base.fieldNames().asSequence().map { field -> base.deepCopy().apply { remove(field) } }.toList() +
                listOf(base.deepCopy().apply { put("extra",true) })
            for (wire in candidates) {
                val admitted = when (kind) {
                    GoldenReceiptKind.SNAPSHOT -> LoyaltyBoundTerminalSnapshotCodec().decode(wire.toString(),request) is LoyaltyBoundTerminalSnapshotDecodeResult.Decoded
                    GoldenReceiptKind.RESULT -> LoyaltyTerminalCommandResultCodec().decode(wire.toString(),request) is LoyaltyTerminalCommandResultDecodeResult.Decoded
                }
                val actual = db.queryForObject("SELECT ${kind.sqlFunction}(?::jsonb,?::jsonb)::text",String::class.java,wire.toString(),v["request"].toString())
                if (admitted) assertEquals(wire,vectors.mapper.readTree(requireNotNull(actual)),wire.toString())
                else assertNull(actual,wire.toString())
            }
        }
    }

    private fun verifyRechecks(db: JdbcTemplate) {
        val vectors = LoyaltyTerminalGoldenVectors
        val caseBefore = vectors.group("cases").first()["wire"] as ObjectNode
        val observationHash = requireNotNull(LoyaltyFingerprint.fromWire("a".repeat(64)))
        for (sourceVariant in listOf(LoyaltyTerminalSource.noApplication(observationHash),LoyaltyTerminalSource.contradictorySet(observationHash))) {
            val initial = requireNotNull(LoyaltyTerminalRequest.settlement(UUID(0,6),10,UUID(0,2),LoyaltyPolicyId.V1,
                requireNotNull(LoyaltyRevision.fromWire("1")),sourceVariant))
            assertEquals(initial.binding.requestHash.value,db.queryForObject("SELECT public.loyalty_terminal_request_hash_v1(?::jsonb)",
                String::class.java,LoyaltyTerminalRequestCodec().encode(initial)))
        }
        val source = requireNotNull(LoyaltyTerminalSource.application(20,requireNotNull(LoyaltyFingerprint.fromWire("b".repeat(64)))))
        val request = requireNotNull(LoyaltyTerminalRequest.recheck(UUID(0,3),10,UUID(0,2),LoyaltyPolicyId.V1,
            requireNotNull(LoyaltyRevision.fromWire("2")),source,UUID(0,4),requireNotNull(LoyaltyRevision.fromWire("1"))))
        val requestWire = LoyaltyTerminalRequestCodec().encode(request)
        assertEquals(request.binding.requestHash.value,db.queryForObject("SELECT public.loyalty_terminal_request_hash_v1(?::jsonb)",String::class.java,requestWire))
        for (v in vectors.group("snapshots").filter { vectors.admission(it)==GoldenAdmission.ADMITTED }) {
            val wire = (v["wire"] as ObjectNode).deepCopy()
            val result = LoyaltyBoundTerminalResult.fromWire(wire["result"].textValue())
            assertNotEquals(LoyaltyBoundTerminalResult.UNKNOWN,result)
            wire.put("commandId",request.binding.commandId.toString()); wire.put("requestHash",request.binding.requestHash.value)
            wire.put("observationHash",source.observationHash.value); wire.put("beforeState",LoyaltyReservationState.RECONCILIATION_REQUIRED.name)
            wire.put("beforeRevision","2"); wire.put("afterRevision",if(result==LoyaltyBoundTerminalResult.RECONCILIATION) "2" else "3")
            wire.set<JsonNode>("caseBefore",caseBefore)
            wire.set<JsonNode>("caseAfter",caseBefore.deepCopy().apply {
                put("revision","2"); put("observationHash",source.observationHash.value)
                if(result==LoyaltyBoundTerminalResult.RECONCILIATION) put("reason",LoyaltyTerminalCaseReason.AUTHORITY_CONFLICT.name)
                else { put("state",LoyaltyTerminalCaseState.RESOLVED.name); put("resolution",result.name) }
            })
            assertTrue(LoyaltyBoundTerminalSnapshotCodec().decode(wire.toString(),request) is LoyaltyBoundTerminalSnapshotDecodeResult.Decoded)
            assertEquals(wire,vectors.mapper.readTree(requireNotNull(db.queryForObject("SELECT public.loyalty_terminal_snapshot_wire_v1(?::jsonb,?::jsonb)::text",String::class.java,wire.toString(),requestWire))))
        }
        for (reason in LoyaltyTerminalRejection.entries.filter { it!=LoyaltyTerminalRejection.UNKNOWN }) {
            val rejectionRequest = requireNotNull(LoyaltyTerminalRequest.recheck(UUID(0,5),10,UUID(0,2),LoyaltyPolicyId.V1,
                requireNotNull(LoyaltyRevision.fromWire("2")),
                if(reason==LoyaltyTerminalRejection.UNCHANGED) requireNotNull(LoyaltyTerminalSource.application(20,requireNotNull(LoyaltyFingerprint.fromWire("a".repeat(64))))) else source,
                UUID(0,4),requireNotNull(LoyaltyRevision.fromWire(if(reason==LoyaltyTerminalRejection.STALE_CASE) "2" else "1"))))
            val rawRequest = LoyaltyTerminalRequestCodec().encode(rejectionRequest)
            val wire = (vectors.group("results").first { it["id"].textValue()=="first-stale-no-case" }["wire"] as ObjectNode).deepCopy().apply {
                put("commandId",rejectionRequest.binding.commandId.toString()); put("requestHash",rejectionRequest.binding.requestHash.value); put("rejection",reason.name)
                set<JsonNode>("caseBefore",caseBefore); set<JsonNode>("caseAfter",caseBefore)
            }
            assertTrue(LoyaltyTerminalCommandResultCodec().decode(wire.toString(),rejectionRequest) is LoyaltyTerminalCommandResultDecodeResult.Decoded)
            assertEquals(wire,vectors.mapper.readTree(requireNotNull(db.queryForObject("SELECT public.loyalty_terminal_result_wire_v1(?::jsonb,?::jsonb)::text",String::class.java,wire.toString(),rawRequest))))
        }
        val resolved = caseBefore.deepCopy().apply {
            put("state",LoyaltyTerminalCaseState.RESOLVED.name); put("resolution",LoyaltyTerminalCaseResolution.COMMITTED.name)
            put("revision","2"); put("observationHash",source.observationHash.value)
        }
        val staleResolved = (vectors.group("results").first { it["id"].textValue()=="first-stale-no-case" }["wire"] as ObjectNode).deepCopy().apply {
            put("commandId",request.binding.commandId.toString()); put("requestHash",request.binding.requestHash.value)
            put("rejection",LoyaltyTerminalRejection.STALE_CASE.name)
            set<JsonNode>("caseBefore",resolved); set<JsonNode>("caseAfter",resolved)
        }
        assertTrue(LoyaltyTerminalCommandResultCodec().decode(staleResolved.toString(),request) is LoyaltyTerminalCommandResultDecodeResult.Decoded)
        assertEquals(staleResolved,vectors.mapper.readTree(requireNotNull(db.queryForObject("SELECT public.loyalty_terminal_result_wire_v1(?::jsonb,?::jsonb)::text",
            String::class.java,staleResolved.toString(),requestWire))))
    }
}
