package com.storecore.schema

import org.flywaydb.core.Flyway
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.jdbc.datasource.DriverManagerDataSource
import org.springframework.jdbc.datasource.SingleConnectionDataSource
import org.testcontainers.containers.PostgreSQLContainer
import java.util.UUID

class LoyaltyBoundaryMigrationTest {
    @Test fun `fingerprint quote stores NULL numeric revision while upgrade preserves legacy quote`() {
        PostgreSQLContainer<Nothing>("postgres:16-alpine").use { pg ->
            pg.start()
            val jdbc = JdbcTemplate(DriverManagerDataSource(pg.jdbcUrl, pg.username, pg.password))
            fun migrate(version: String) = Flyway.configure().dataSource(pg.jdbcUrl, pg.username, pg.password)
                .locations("classpath:db/migration").target(version).load().migrate()
            migrate("45")
            val actor = jdbc.queryForObject("INSERT INTO customers(email,password_hash,first_name,last_name) VALUES (?,'${'$'}argon2id${'$'}fixture','Boundary','Quote') RETURNING id", Long::class.java, "${UUID.randomUUID()}@example.test")!!
            val session = UUID.randomUUID()
            jdbc.update("""INSERT INTO identity_sessions(id,subject_kind,customer_id,token_hash,issued_at,last_seen_at,idle_expires_at,absolute_expires_at)
                VALUES (?,'CUSTOMER',?,?,clock_timestamp(),clock_timestamp(),clock_timestamp()+interval '1 hour',clock_timestamp()+interval '2 hours')""", session, actor, "a".repeat(64))
            val product = jdbc.queryForObject("INSERT INTO products(name,slug,base_price) VALUES ('Boundary',?,30) RETURNING id", Long::class.java, UUID.randomUUID().toString())!!
            val variant = jdbc.queryForObject("INSERT INTO product_variants(product_id,sku,label) VALUES (?,?,'Boundary') RETURNING id", Long::class.java, product, UUID.randomUUID().toString())!!
            val wallet = jdbc.queryForObject("INSERT INTO loyalty_wallets(customer_id) VALUES (?) RETURNING id", Long::class.java, actor)!!
            val profile = jdbc.queryForObject("""INSERT INTO catalog_loyalty_price_profiles(variant_id,revision,currency,gross_unit_minor,merchandise_unit_minor,excluded_tax_unit_minor,classification,evidence_kind,source_reference,admin_command_id,recorded_at)
                VALUES (?,1,'ARS',3000,2500,500,'STANDARD','MERCHANT_ACCOUNTANT_PROFILE','test',?,date_trunc('second',clock_timestamp())) RETURNING id""", Long::class.java, variant, UUID.randomUUID())!!
            jdbc.dataSource!!.connection.use { c ->
                c.autoCommit = false
                val d = JdbcTemplate(SingleConnectionDataSource(c, true))
                val source = UUID.randomUUID()
                d.update("INSERT INTO loyalty_source_applications(id,wallet_id,source_type,source_id,policy_version,points,accepted_at) VALUES (?,?,'ADMIN_ADJUSTMENT',?,'loyalty-policy-v1',1000,'2026-01-01T00:00:00Z')", source, wallet, source.toString())
                val ledger = d.queryForObject("INSERT INTO loyalty_ledger(wallet_id,source_application_id,movement,direction,points,recorded_at) VALUES (?,?,'MANUAL_ADJUSTMENT','CREDIT',1000,'2026-01-01T00:00:00Z') RETURNING id", Long::class.java, wallet, source)!!
                val lot = d.queryForObject("INSERT INTO loyalty_lots(wallet_id,ledger_id,issued,accepted_at,expires_at) VALUES (?,?,1000,'2026-01-01T00:00:00Z','2027-01-01T00:00:00Z') RETURNING id", Long::class.java, wallet, ledger)!!
                d.update("INSERT INTO loyalty_lot_partitions VALUES (?,?,1000,1000,0,0,0,0)", lot, wallet)
                d.update("INSERT INTO loyalty_allocation_events(id,wallet_id,lot_id,ledger_id,kind,points,recorded_at) VALUES (?,?,?,?,'ISSUE',1000,'2026-01-01T00:00:00Z')", UUID.randomUUID(), wallet, lot, ledger)
                c.commit()
            }
            val legacy = UUID.randomUUID()
            jdbc.queryForObject("SELECT loyalty_quote_reservation(?,?,?,?,?,7,0,100,250000,false,?)::text", String::class.java,
                actor, session, UUID.randomUUID(), legacy, wallet, "c".repeat(64))
            migrate("46")
            assertEquals(7L, jdbc.queryForObject("SELECT cart_revision FROM loyalty_reservations WHERE id=?", Long::class.java, legacy))
            // Test-only ACTIVE fixture; no migration or production path promotes the module.
            jdbc.execute("ALTER TABLE module_configurations DISABLE TRIGGER USER")
            try { jdbc.update("UPDATE module_configurations SET state='ACTIVE' WHERE module_code='LOYALTY'") }
            finally { jdbc.execute("ALTER TABLE module_configurations ENABLE TRIGGER USER") }
            val reservation = UUID.randomUUID()
            val lines = """[{"cart_item_id":1,"variant_id":$variant,"profile_id":$profile,"profile_revision":1,"quantity":100,"original_unit_minor":3000,"effective_unit_minor":3000,"gross_minor":300000,"merchandise_minor":250000,"excluded_tax_minor":50000,"eligible_minor":250000,"classification":"STANDARD","existing_discount_state":"NONE"}]"""
            jdbc.dataSource!!.connection.use { c ->
                c.autoCommit = false
                val d = JdbcTemplate(SingleConnectionDataSource(c, true))
                d.execute("SET LOCAL ROLE storecore_runtime")
                val result = d.queryForObject("SELECT loyalty_quote_checkout_reservation(?,?,?,?,?,NULL,1,100,250000,false,?,?,?,?::jsonb)::text", String::class.java,
                    actor, session, UUID.randomUUID(), reservation, wallet, "d".repeat(64), "b".repeat(64), "e".repeat(64), lines)!!
                assertTrue(result.contains("APPLIED"), result)
                c.commit()
            }
            assertNull(jdbc.queryForObject("SELECT cart_revision FROM loyalty_reservations WHERE id=?", Long::class.java, reservation))
            assertEquals("b".repeat(64), jdbc.queryForObject("SELECT cart_fingerprint FROM loyalty_reservations WHERE id=?", String::class.java, reservation))
            assertEquals(2, jdbc.queryForObject("SELECT count(*) FROM loyalty_command_receipts WHERE command_id IN (SELECT command_id FROM loyalty_reservation_command_results WHERE reservation_id IN (?,?))", Int::class.java, legacy, reservation))
            val cancelCommand=UUID.randomUUID()
            jdbc.queryForObject("SELECT public.loyalty_customer_cancel_reservation(?,?,?,?,0,?)::text",String::class.java,actor,session,cancelCommand,reservation,"f".repeat(64))
            val decoder=com.fasterxml.jackson.databind.ObjectMapper()
            fun privateReceipt()=decoder.readTree(jdbc.queryForObject("SELECT public.loyalty_customer_read_receipt(?,?,?)::text",String::class.java,actor,session,cancelCommand))
            assertTrue(privateReceipt().path("hasCommandResult").asBoolean())
            // Deliberate stored corruption: both JSON snapshots agree with each
            // other, but disagree with the immutable reservation's wallet.
            jdbc.execute("ALTER TABLE loyalty_command_receipts DISABLE TRIGGER USER")
            try {
                jdbc.update("""UPDATE loyalty_command_receipts SET
                    before_snapshot=jsonb_set(before_snapshot,ARRAY['wallet','walletId'],to_jsonb(?::text),false),
                    after_snapshot=jsonb_set(after_snapshot,ARRAY['wallet','walletId'],to_jsonb(?::text),false)
                    WHERE command_id=?""",Long.MAX_VALUE.toString(),Long.MAX_VALUE.toString(),cancelCommand)
            } finally { jdbc.execute("ALTER TABLE loyalty_command_receipts ENABLE TRIGGER USER") }
            assertFalse(privateReceipt().path("hasCommandResult").asBoolean(),"paired JSON agreement cannot replace immutable wallet correlation")
            assertEquals(1,jdbc.queryForObject("SELECT count(*) FROM loyalty_audit WHERE command_id=?",Int::class.java,cancelCommand))
        }
    }

    @Test fun `clean and V45 upgrade preserve checksums and restrictive authority`() {
        for (upgrade in listOf(false, true)) PostgreSQLContainer<Nothing>("postgres:16-alpine").use { pg ->
            pg.start()
            val jdbc = JdbcTemplate(DriverManagerDataSource(pg.jdbcUrl, pg.username, pg.password))
            fun migration(target: String) = Flyway.configure().dataSource(pg.jdbcUrl, pg.username, pg.password)
                .locations("classpath:db/migration").target(target).load()
            if (upgrade) migration("45").migrate()
            val before = if (upgrade) jdbc.queryForList("SELECT version,checksum FROM flyway_schema_history ORDER BY installed_rank") else emptyList()
            val otherModules = if(upgrade) jdbc.queryForList("SELECT * FROM capability_modules WHERE module_code<>'LOYALTY' ORDER BY module_code") else emptyList()
            val configurations = if(upgrade) jdbc.queryForList("SELECT * FROM module_configurations ORDER BY id") else emptyList()
            assertEquals("46", migration("46").migrate().targetSchemaVersion.toString())
            assertEquals(before, jdbc.queryForList("SELECT version,checksum FROM flyway_schema_history ORDER BY installed_rank").take(before.size))
            migration("46").validate()
            assertEquals("DISABLED", jdbc.queryForObject("SELECT state FROM module_configurations WHERE module_code='LOYALTY'", String::class.java))
            assertFalse(jdbc.queryForObject("SELECT future_optional FROM capability_modules WHERE module_code='LOYALTY'",Boolean::class.java)!!)
            if(upgrade) {
                assertEquals(otherModules,jdbc.queryForList("SELECT * FROM capability_modules WHERE module_code<>'LOYALTY' ORDER BY module_code"))
                assertEquals(configurations,jdbc.queryForList("SELECT * FROM module_configurations ORDER BY id"))
            }
            for (table in listOf("loyalty_wallets", "loyalty_reservations", "loyalty_quote_snapshots", "loyalty_quote_lines", "catalog_loyalty_price_profiles"))
                for (privilege in listOf("INSERT", "UPDATE", "DELETE", "TRUNCATE"))
                    assertFalse(jdbc.queryForObject("SELECT has_table_privilege('storecore_runtime',?,?)", Boolean::class.java, table, privilege)!!)
            assertTrue(jdbc.queryForObject("SELECT prosecdef AND proowner='storecore_migrator'::regrole AND proconfig=ARRAY['search_path=pg_catalog, public, pg_temp'] FROM pg_proc WHERE proname='loyalty_admission_context'", Boolean::class.java)!!)
            jdbc.dataSource!!.connection.use { connection ->
                connection.createStatement().use { statement ->
                    statement.execute("SET ROLE storecore_runtime")
                    statement.executeQuery("SELECT configuration_state,kill_state FROM public.loyalty_admission_context('CANCEL_HELD')").use {
                        assertTrue(it.next()); assertEquals("DISABLED", it.getString(1)); assertEquals("CLEAR", it.getString(2))
                    }
                    statement.executeQuery("SELECT configuration_state,kill_state FROM public.loyalty_admission_context('future')").use {
                        assertTrue(it.next()); assertEquals("UNKNOWN", it.getString(1)); assertEquals("UNKNOWN", it.getString(2))
                    }
                }
            }
            val owner=jdbc.queryForObject("INSERT INTO users(email,password_hash,first_name,last_name) VALUES (?,'${'$'}argon2id${'$'}fixture','Kill','Owner') RETURNING id",Long::class.java,"${UUID.randomUUID()}@example.test")!!
            jdbc.dataSource!!.connection.use { connection ->
                connection.autoCommit=false
                val d=JdbcTemplate(SingleConnectionDataSource(connection,true))
                d.update("""INSERT INTO capability_kill_switches(module_code,action_code,owner,reason,expires_at,removal_ticket,created_by_user_id)
                    VALUES ('LOYALTY','RESERVE','test-owner','explicit hold',clock_timestamp()+interval '1 hour','test-removal',?)""",owner)
                d.execute("SET LOCAL ROLE storecore_runtime")
                assertEquals("BLOCKED",d.queryForObject("SELECT kill_state FROM public.loyalty_admission_context('READ_SELF')",String::class.java))
                assertEquals("BLOCKED",d.queryForObject("SELECT kill_state FROM public.loyalty_admission_context('CANCEL_HELD')",String::class.java))
                connection.rollback()
            }
        }
    }
}
