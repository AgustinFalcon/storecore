package com.storecore.schema

import org.flywaydb.core.Flyway
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.jdbc.datasource.DriverManagerDataSource
import org.testcontainers.containers.PostgreSQLContainer
import java.sql.SQLException
import java.security.MessageDigest
import com.storecore.loyalty.infrastructure.LoyaltyTerminalGoldenVectors
import com.storecore.loyalty.infrastructure.LoyaltyTerminalRequestCodec
import com.storecore.loyalty.infrastructure.LoyaltyTerminalRequestDecodeResult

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
        assertPublishedBlobs()
        PostgreSQLContainer<Nothing>("postgres:16-alpine").use { pg ->
            pg.start()
            val db = JdbcTemplate(DriverManagerDataSource(pg.jdbcUrl, pg.username, pg.password))
            fun migration(target: String? = null) = Flyway.configure().dataSource(pg.jdbcUrl, pg.username, pg.password)
                .locations("classpath:db/migration").apply { if (target != null) target(target) }.load()
            migration(if (upgrade) "51" else "52").migrate()
            if (upgrade) {
                val customer = db.queryForObject("INSERT INTO public.customers(email,password_hash,first_name,last_name) VALUES ('wire-upgrade@example.test',?,'Wire','Upgrade') RETURNING id", Long::class.java, "\$argon2id\$fixture")!!
                db.update("INSERT INTO public.loyalty_wallets(customer_id) VALUES (?)", customer)
            }
            fun rows() = db.queryForList("SELECT tablename FROM pg_catalog.pg_tables WHERE schemaname='public' AND tablename<>'flyway_schema_history' ORDER BY tablename", String::class.java)
                .associateWith { table ->
                    require(table.matches(Regex("[a-z0-9_]+")))
                    db.queryForList("SELECT pg_catalog.to_jsonb(t)::text FROM public.\"$table\" t ORDER BY pg_catalog.to_jsonb(t)::text", String::class.java)
                }
            val before = rows()
            val history = db.queryForList("SELECT version,script,checksum FROM public.flyway_schema_history ORDER BY installed_rank")
            val legacy = db.queryForObject("SELECT pg_catalog.pg_get_functiondef('public.loyalty_terminal_settle(uuid,bigint)'::regprocedure)", String::class.java)
            migration("52").migrate()
            val v1 = db.queryForMap("SELECT pg_catalog.pg_get_functiondef(oid) definition,proacl::text acl FROM pg_catalog.pg_proc WHERE oid='public.loyalty_terminal_settle_v1(jsonb)'::regprocedure")
            // E31F wire helpers land at V55; keep inert v1 body assertions on that baseline.
            migration("55").migrate()
            assertEquals(before, rows(), "forward wire migration cannot adopt or rewrite historical data")
            assertEquals(history, db.queryForList("SELECT version,script,checksum FROM public.flyway_schema_history WHERE version::int<=? ORDER BY installed_rank", if (upgrade) 51 else 52))
            assertEquals(legacy, db.queryForObject("SELECT pg_catalog.pg_get_functiondef('public.loyalty_terminal_settle(uuid,bigint)'::regprocedure)", String::class.java))
            assertEquals(v1, db.queryForMap("SELECT pg_catalog.pg_get_functiondef(oid) definition,proacl::text acl FROM pg_catalog.pg_proc WHERE oid='public.loyalty_terminal_settle_v1(jsonb)'::regprocedure"))
            for (helper in WireHelper.entries) {
                // regprocedure produces real PostgreSQL 42883 on the V52 baseline, rather than a test-only marker.
                val metadata = db.queryForMap("SELECT pg_catalog.pg_get_userbyid(proowner) owner,prosecdef,proconfig::text config FROM pg_catalog.pg_proc WHERE oid=?::regprocedure", helper.qualifiedSignature)
                assertEquals("storecore_migrator", metadata["owner"])
                assertEquals(false, metadata["prosecdef"])
                assertEquals("{\"search_path=pg_catalog, pg_temp\"}", metadata["config"])
                assertEquals(0, db.queryForObject("SELECT count(*) FROM pg_catalog.pg_proc p CROSS JOIN LATERAL pg_catalog.aclexplode(COALESCE(p.proacl, pg_catalog.acldefault('f', p.proowner))) a WHERE p.oid=?::regprocedure AND a.grantee<>p.proowner", Int::class.java, helper.qualifiedSignature), helper.qualifiedSignature)
                assertEquals(1, db.queryForObject("SELECT count(*) FROM pg_catalog.pg_proc p JOIN pg_catalog.pg_namespace n ON n.oid=p.pronamespace WHERE n.nspname='public' AND p.proname=?", Int::class.java, helper.signature.substringBefore('(')))
            }
            assertEquals(0, db.queryForObject("""
                SELECT count(*) FROM pg_catalog.pg_proc p JOIN pg_catalog.pg_namespace n ON n.oid=p.pronamespace
                WHERE n.nspname='public' AND p.proname IN ('loyalty_terminal_parse_instant_v1','loyalty_terminal_shape_v1',
                'loyalty_terminal_value_v1','loyalty_terminal_fields_v1','loyalty_terminal_row_frames_v1') AND
                (pg_catalog.pg_get_userbyid(p.proowner)<>'storecore_migrator' OR p.prosecdef OR
                 p.proconfig::text IS DISTINCT FROM '{"search_path=pg_catalog, pg_temp"}' OR EXISTS
                 (SELECT 1 FROM pg_catalog.aclexplode(COALESCE(p.proacl,pg_catalog.acldefault('f',p.proowner))) a WHERE a.grantee<>p.proowner))
            """.trimIndent(), Int::class.java))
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
                val codec = LoyaltyTerminalRequestCodec()
                val request = (codec.decode(LoyaltyTerminalGoldenVectors.group("requests").first()["wire"].toString()) as LoyaltyTerminalRequestDecodeResult.Decoded).request
                c.prepareStatement("SELECT public.loyalty_terminal_settle_v1(?::jsonb)").use { q ->
                    q.setString(1, codec.encode(request))
                    assertEquals("0A000", assertThrows(SQLException::class.java) { q.executeQuery() }.sqlState)
                }
                s.execute("RESET ROLE")
            } }
            assertEquals(before, rows(), "privilege and dormant stub probes cannot write data")
            migration("55").validate()
            assertEquals(0, migration("55").migrate().migrationsExecuted)
            // Forward operational settle body is out of E31F scope; latest still preserves V49 stub.
            migration().migrate()
            assertEquals(legacy, db.queryForObject("SELECT pg_catalog.pg_get_functiondef('public.loyalty_terminal_settle(uuid,bigint)'::regprocedure)", String::class.java))
            assertFalse(db.queryForObject("SELECT has_function_privilege('storecore_runtime','public.loyalty_terminal_settle_v1(jsonb)','EXECUTE')", Boolean::class.java)!!)
        }
    }

    private fun assertPublishedBlobs() {
        // Published Git blob identities (canonical LF checkout bytes); V53/V54 are from master 1d61c03.
        val expected = mapOf(
            "V41__loyalty_wallet_ledger.sql" to "44015345505cbc224f282365823143c854e41445",
            "V42__loyalty_reservation_evidence.sql" to "81f15b88d61ba989f1381170a0e8fae25db5e16d",
            "V43__loyalty_reservation_quote_writer.sql" to "688c6cbd7850c972562c0e12de72ef478e447161",
            "V44__loyalty_checkout_evidence.sql" to "63c83105bfbf17d0893b05ce0492ca1fb75d5d66",
            "V45__loyalty_atomic_checkout_binding.sql" to "35feec66d15f982895f984a920a71f7f10dda25e",
            "V46__loyalty_boundary_admission.sql" to "9e576ee1cfcfa26ed526aff9f38f3be739c4c47e",
            "V47__loyalty_price_profile_commands.sql" to "1500ba802254a5bf20792877276093bd489257bb",
            "V48__loyalty_accreditation_evidence.sql" to "d43fd47a11050e38b2db74ba973a3f1dd1cc0db5",
            "V49__loyalty_terminal_settlement_alignment.sql" to "65c1efeb0868cb2dd68ccff262fd4cac7aa1b6bd",
            "V50__loyalty_unbound_earning_projection.sql" to "f2eb386a738ac7cdd67ad0c32a7e3e6ae0ed7576",
            "V51__loyalty_bound_terminal_settlement.sql" to "5f863840123abbe47b17fdcbd7a9d62207eb378d",
            "V52__loyalty_bound_terminal_inert_entrypoint.sql" to "96b3746fdbd20d047dd5f53e2d1347b385b8092f",
            "V53__loyalty_terminal_reconciliation.sql" to "d528881d1aadb95457b41837c0b9e188e7f22b61",
            "V54__loyalty_terminal_authority_guards.sql" to "0c23cd89f34eee0c944233ae092dda2aed9f6062")
        for ((file, hash) in expected) {
            val bytes = javaClass.getResource("/db/migration/$file")!!.readText().replace("\r\n", "\n").toByteArray(Charsets.UTF_8)
            val digest = MessageDigest.getInstance("SHA-1")
            digest.update(("blob " + bytes.size + "\u0000").toByteArray(Charsets.UTF_8))
            assertEquals(hash, java.util.HexFormat.of().formatHex(digest.digest(bytes)), file)
        }
    }
}
