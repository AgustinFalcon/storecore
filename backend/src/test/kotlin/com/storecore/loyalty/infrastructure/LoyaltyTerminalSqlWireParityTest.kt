package com.storecore.loyalty.infrastructure

import org.flywaydb.core.Flyway
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.jdbc.datasource.DriverManagerDataSource
import org.testcontainers.containers.PostgreSQLContainer
import java.sql.SQLException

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
                    require(table.matches(Regex("[a-z_]+")))
                    db.queryForList("SELECT pg_catalog.to_jsonb(t)::text FROM public.\"$table\" t ORDER BY pg_catalog.to_jsonb(t)::text", String::class.java)
                }
            val before = rows()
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
                    for (v in vectors.group("instants")) {
                        c.prepareStatement("SELECT public.loyalty_terminal_instant_v1(?::timestamptz)").use { q ->
                            q.setString(1, v["input"].textValue())
                            q.executeQuery().use { rs -> assertTrue(rs.next()); assertEquals(v["canonical"].textValue(), rs.getString(1)) }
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
            assertEquals(before, rows(), "pure E31F helpers cannot write commercial or loyalty data")
        }
    }
}
