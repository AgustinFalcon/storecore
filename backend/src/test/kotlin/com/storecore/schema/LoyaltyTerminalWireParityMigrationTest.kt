package com.storecore.schema

import org.flywaydb.core.Flyway
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.jdbc.datasource.DriverManagerDataSource
import org.testcontainers.containers.PostgreSQLContainer
import java.sql.SQLException

/** RED requires owner-only pure helpers; published entrypoints remain dormant. */
class LoyaltyTerminalWireParityMigrationTest {
    private enum class WireHelper(val signature: String, val arguments: String) {
        FRAME("loyalty_terminal_frame_hash_v1(text[])", "ARRAY[]::text[]"),
        MONEY("loyalty_terminal_ars_minor_v1(numeric,text)", "0::numeric,'ARS'::text"),
        INSTANT("loyalty_terminal_instant_v1(timestamp with time zone)", "'2026-11-30T00:00:00Z'::timestamptz"),
        REQUEST("loyalty_terminal_request_hash_v1(jsonb)", "NULL::jsonb"),
        OBSERVATION("loyalty_terminal_observation_hash_v1(jsonb)", "NULL::jsonb"),
        CASE("loyalty_terminal_case_wire_v1(jsonb)", "NULL::jsonb"),
        SNAPSHOT("loyalty_terminal_snapshot_wire_v1(jsonb,jsonb)", "NULL::jsonb,NULL::jsonb"),
        RESULT("loyalty_terminal_result_wire_v1(jsonb,jsonb)", "NULL::jsonb,NULL::jsonb");

        val qualifiedSignature get() = "public.$signature"
        val invocation get() = "SELECT public.${signature.substringBefore('(')}($arguments)"
    }

    @Test fun `clean installation supplies only owner accessible E31F helpers`() = verify(false)
    @Test fun `upgrade from V51 preserves history and both dormant entrypoints`() = verify(true)

    private fun verify(upgrade: Boolean) {
        PostgreSQLContainer<Nothing>("postgres:16-alpine").use { pg ->
            pg.start()
            val db = JdbcTemplate(DriverManagerDataSource(pg.jdbcUrl, pg.username, pg.password))
            fun migration(target: String? = null) = Flyway.configure().dataSource(pg.jdbcUrl, pg.username, pg.password)
                .locations("classpath:db/migration").apply { if (target != null) target(target) }.load()
            migration(if (upgrade) "51" else "52").migrate()
            val history = db.queryForList("SELECT version,script,checksum FROM public.flyway_schema_history ORDER BY installed_rank")
            val legacy = db.queryForObject("SELECT pg_catalog.pg_get_functiondef('public.loyalty_terminal_settle(uuid,bigint)'::regprocedure)", String::class.java)
            migration().migrate()
            assertEquals(history, db.queryForList("SELECT version,script,checksum FROM public.flyway_schema_history WHERE version::int<=? ORDER BY installed_rank", if (upgrade) 51 else 52))
            assertEquals(legacy, db.queryForObject("SELECT pg_catalog.pg_get_functiondef('public.loyalty_terminal_settle(uuid,bigint)'::regprocedure)", String::class.java))
            for (helper in WireHelper.entries) {
                // regprocedure produces real PostgreSQL 42883 on the V52 baseline, rather than a test-only marker.
                val metadata = db.queryForMap("SELECT pg_catalog.pg_get_userbyid(proowner) owner,prosecdef,proconfig::text config FROM pg_catalog.pg_proc WHERE oid=?::regprocedure", helper.qualifiedSignature)
                assertEquals("storecore_migrator", metadata["owner"])
                assertEquals(false, metadata["prosecdef"])
                assertEquals("{\"search_path=pg_catalog, pg_temp\"}", metadata["config"])
                assertEquals(0, db.queryForObject("SELECT count(*) FROM pg_catalog.pg_proc p CROSS JOIN LATERAL pg_catalog.aclexplode(COALESCE(p.proacl, pg_catalog.acldefault('f', p.proowner))) a WHERE p.oid=?::regprocedure AND a.grantee<>p.proowner", Int::class.java, helper.qualifiedSignature), helper.qualifiedSignature)
            }
            db.execute("CREATE ROLE terminal_wire_public_probe NOLOGIN")
            db.execute("CREATE ROLE terminal_wire_inherited_probe NOLOGIN INHERIT")
            db.execute("GRANT storecore_runtime TO terminal_wire_inherited_probe")
            db.dataSource!!.connection.use { c -> c.createStatement().use { s ->
                for (role in listOf("storecore_runtime", "terminal_wire_public_probe", "terminal_wire_inherited_probe")) {
                    s.execute("SET ROLE $role")
                    for (helper in WireHelper.entries) {
                        assertFalse(db.queryForObject("SELECT pg_catalog.has_function_privilege(?,?,'EXECUTE')",
                            Boolean::class.java, role, helper.qualifiedSignature)!!, "$role ${helper.qualifiedSignature}")
                        assertEquals("42501", assertThrows(SQLException::class.java) { s.execute(helper.invocation) }.sqlState,
                            "$role ${helper.qualifiedSignature}")
                    }
                    assertEquals("42501", assertThrows(SQLException::class.java) { s.execute("SELECT public.loyalty_terminal_settle_v1(NULL)") }.sqlState)
                    s.execute("RESET ROLE")
                }
                s.execute("SET ROLE storecore_migrator")
                for (argument in listOf("NULL", "'null'::jsonb", "'{}'::jsonb")) {
                    assertEquals("0A000", assertThrows(SQLException::class.java) { s.execute("SELECT public.loyalty_terminal_settle_v1($argument)") }.sqlState)
                }
                s.execute("RESET ROLE")
            } }
            migration().validate()
            assertEquals(0, migration().migrate().migrationsExecuted)
        }
    }
}
