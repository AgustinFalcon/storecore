package com.storecore.schema

import org.flywaydb.core.Flyway
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.jdbc.datasource.DriverManagerDataSource
import org.springframework.jdbc.datasource.SingleConnectionDataSource
import org.testcontainers.containers.PostgreSQLContainer
import java.sql.SQLException
import java.util.UUID

/**
 * PCC-015E3 E31. On published V51 the v1 entrypoint does not exist and the
 * UUID/BIGINT stub is still the 0A000 dormant function. V52 adds only the inert
 * JSONB entrypoint and marks V51 settlement rows as scaffold.
 */
class LoyaltyTerminalSettleWriterTest {
    @Test fun `V52 adds an inert v1 entrypoint and leaves the uuid stub dormant`() {
        PostgreSQLContainer<Nothing>("postgres:16-alpine").use { pg ->
            pg.start()
            val db = JdbcTemplate(DriverManagerDataSource(pg.jdbcUrl, pg.username, pg.password))
            fun migration(target: String? = null): Flyway {
                val configuration = Flyway.configure().dataSource(pg.jdbcUrl, pg.username, pg.password).locations("classpath:db/migration")
                if (target != null) configuration.target(target)
                return configuration.load()
            }
            assertEquals("51", migration("51").migrate().targetSchemaVersion.toString())
            assertEquals(0, db.queryForObject("SELECT count(*) FROM pg_proc p JOIN pg_namespace n ON n.oid=p.pronamespace WHERE n.nspname='public' AND p.proname='loyalty_terminal_settle_v1'", Int::class.java))
            assertEquals(0, db.queryForObject("SELECT count(*) FROM information_schema.columns WHERE table_schema='public' AND table_name='loyalty_settlement_receipts' AND column_name='contract_generation'", Int::class.java))
            db.dataSource!!.connection.use { connection -> connection.createStatement().use { statement ->
                statement.execute("SET ROLE storecore_migrator")
                val dormant = assertThrows(SQLException::class.java) { statement.execute("SELECT public.loyalty_terminal_settle('${UUID.randomUUID()}',1)") }
                assertEquals("0A000", dormant.sqlState)
                assertTrue(dormant.message!!.contains("LOYALTY_TERMINAL_SETTLEMENT_NOT_ACTIVATED"))
            } }

            val published = db.queryForMap("SELECT prosrc, proconfig::text config FROM pg_proc WHERE oid='public.loyalty_terminal_settle(uuid,bigint)'::regprocedure")
            assertEquals("52", migration().migrate().targetSchemaVersion.toString())
            val after = db.queryForMap("SELECT prosrc, proconfig::text config FROM pg_proc WHERE oid='public.loyalty_terminal_settle(uuid,bigint)'::regprocedure")
            assertEquals(published, after)
            assertEquals(1, db.queryForObject("SELECT count(*) FROM pg_proc p JOIN pg_namespace n ON n.oid=p.pronamespace WHERE n.nspname='public' AND p.proname='loyalty_terminal_settle'", Int::class.java))
            assertEquals(1, db.queryForObject("SELECT count(*) FROM pg_proc p JOIN pg_namespace n ON n.oid=p.pronamespace WHERE n.nspname='public' AND p.proname='loyalty_terminal_settle_v1'", Int::class.java))
            assertEquals("{\"search_path=pg_catalog, pg_temp\"}", db.queryForObject("SELECT proconfig::text FROM pg_proc WHERE oid='public.loyalty_terminal_settle_v1(jsonb)'::regprocedure", String::class.java))
            assertFalse(db.queryForObject("SELECT has_function_privilege('storecore_runtime','public.loyalty_terminal_settle(uuid,bigint)','EXECUTE')", Boolean::class.java)!!)
            assertFalse(db.queryForObject("SELECT has_function_privilege('storecore_runtime','public.loyalty_terminal_settle_v1(jsonb)','EXECUTE')", Boolean::class.java)!!)
            assertEquals("storecore_migrator", db.queryForObject("SELECT pg_get_userbyid(proowner) FROM pg_proc WHERE oid='public.loyalty_terminal_settle_v1(jsonb)'::regprocedure", String::class.java))

            db.dataSource!!.connection.use { connection -> connection.createStatement().use { statement ->
                statement.execute("SET ROLE storecore_runtime")
                assertEquals("42501", assertThrows(SQLException::class.java) { statement.execute("SELECT public.loyalty_terminal_settle_v1(NULL)") }.sqlState)
                assertEquals("42501", assertThrows(SQLException::class.java) { statement.execute("SELECT public.loyalty_terminal_settle(NULL,NULL)") }.sqlState)
                statement.execute("RESET ROLE")
                statement.execute("SET ROLE storecore_migrator")
                listOf("NULL", "'{}'::jsonb", "'null'::jsonb", "'{\"command\":\"x\"}'::jsonb").forEach { argument ->
                    val failure = assertThrows(SQLException::class.java) { statement.execute("SELECT public.loyalty_terminal_settle_v1($argument)") }
                    assertEquals("0A000", failure.sqlState, argument)
                    assertTrue(failure.message!!.contains("LOYALTY_TERMINAL_SETTLEMENT_NOT_ACTIVATED"))
                }
                val stillDormant = assertThrows(SQLException::class.java) { statement.execute("SELECT public.loyalty_terminal_settle('${UUID.randomUUID()}',1)") }
                assertEquals("0A000", stillDormant.sqlState)
            } }

            listOf("loyalty_settlement_receipts", "loyalty_settlement_audit", "loyalty_reconciliation_cases", "loyalty_reconciliation_case_events").forEach { table ->
                assertTrue(db.queryForObject("SELECT column_default FROM information_schema.columns WHERE table_schema='public' AND table_name=? AND column_name='contract_generation'", String::class.java, table)!!.contains("V51_SCAFFOLD"))
                assertTrue(db.queryForObject("SELECT pg_get_constraintdef(oid) FROM pg_constraint WHERE conname=?", String::class.java, "ck_${table}_v51_scaffold")!!.contains("V51_SCAFFOLD"))
            }
            db.dataSource!!.connection.use { connection ->
                connection.autoCommit = false
                val tx = JdbcTemplate(SingleConnectionDataSource(connection, true))
                tx.execute("SET LOCAL session_replication_role='replica'")
                tx.execute("SAVEPOINT before_reject")
                val failure = assertThrows(org.springframework.dao.DataAccessException::class.java) {
                    tx.update("INSERT INTO loyalty_settlement_receipts(command_id,order_id,reservation_id,snapshot,recorded_at,contract_generation) VALUES (?::uuid,1,?::uuid,'{\"snapshotType\":\"TERMINAL_SETTLEMENT\",\"schemaVersion\":1}'::jsonb,'2026-11-28T00:00:00Z','E30')", UUID.randomUUID(), UUID.randomUUID())
                }
                assertEquals("23514", (failure.mostSpecificCause as SQLException).sqlState)
                assertTrue(failure.mostSpecificCause.message!!.contains("v51_scaffold"))
                tx.execute("ROLLBACK TO SAVEPOINT before_reject")
                tx.update("INSERT INTO loyalty_settlement_receipts(command_id,order_id,reservation_id,snapshot,recorded_at) VALUES (?::uuid,1,?::uuid,'{\"snapshotType\":\"TERMINAL_SETTLEMENT\",\"schemaVersion\":1}'::jsonb,'2026-11-28T00:00:00Z')", UUID.randomUUID(), UUID.randomUUID())
                assertEquals("V51_SCAFFOLD", tx.queryForObject("SELECT contract_generation FROM loyalty_settlement_receipts", String::class.java))
                connection.rollback()
            }
        }
    }
}
