package com.storecore.schema

import org.flywaydb.core.Flyway
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.jdbc.datasource.DriverManagerDataSource
import org.springframework.jdbc.datasource.SingleConnectionDataSource
import org.testcontainers.containers.PostgreSQLContainer
import java.security.MessageDigest
import java.sql.SQLException
import java.util.UUID

/** E31B initial inert entrypoint only. No operational settlement or closure is implemented here. */
class LoyaltyBoundTerminalContractMigrationTest {
    private class Bound(val order: Long, val payment: Long, val reservation: UUID, val wallet: Long, val lot: Long, val customer: Long)

    @Test fun `clean V52 installs exactly one owner only inert v1 entrypoint`() = database { pg, db ->
        assertEquals("52", migration(pg, "52").migrate().targetSchemaVersion.toString())
        assertDormant(db)
        assertPublishedBytes()
    }

    @Test fun `V51 scaffold receipts remain unchanged and cannot be adopted by inert v1`() = database { pg, db ->
        migration(pg, "51").migrate()
        val bound = bound(db)
        val command = UUID.randomUUID()
        val snapshot = """{"snapshotType":"TERMINAL_SETTLEMENT","schemaVersion":1,"orderId":"${bound.order}"}"""
        inTx(db) { tx ->
            tx.update("INSERT INTO loyalty_command_bindings(command_id,realm,actor_id,operation,aggregate_type,aggregate_ref,request_hash) VALUES (?,'SYSTEM',1,'TERMINAL_SETTLE','ORDER',?,?)", command, bound.order.toString(), "f".repeat(64))
            tx.update("INSERT INTO loyalty_command_receipts(command_id,outcome,original_http_status,before_snapshot,after_snapshot,recorded_at) VALUES (?,'INVALID_STATE',409,?::jsonb,?::jsonb,'2026-11-28T00:00:00Z')", command, snapshot, snapshot)
            tx.update("INSERT INTO loyalty_settlement_receipts(command_id,order_id,reservation_id,snapshot,recorded_at) VALUES (?,?,?,?::jsonb,'2026-11-28T00:00:00Z')", command, bound.order, bound.reservation, snapshot)
            tx.update("INSERT INTO loyalty_settlement_audit(command_id,order_id,recorded_at) VALUES (?,?,'2026-11-28T00:00:00Z')", command, bound.order)
        }
        val before = rows(db)
        val history = db.queryForList("SELECT version,script,checksum FROM flyway_schema_history ORDER BY installed_rank")
        val oldDefinition = db.queryForMap("SELECT pg_get_functiondef(oid) definition,proconfig::text config,proacl::text acl FROM pg_proc WHERE oid='public.loyalty_terminal_settle(uuid,bigint)'::regprocedure")
        assertEquals("52", migration(pg, "52").migrate().targetSchemaVersion.toString())
        assertEquals(before, rows(db), "V52 must not backfill or adopt legacy terminal rows")
        assertEquals(history, db.queryForList("SELECT version,script,checksum FROM flyway_schema_history WHERE version::int<=51 ORDER BY installed_rank"))
        assertEquals(oldDefinition, db.queryForMap("SELECT pg_get_functiondef(oid) definition,proconfig::text config,proacl::text acl FROM pg_proc WHERE oid='public.loyalty_terminal_settle(uuid,bigint)'::regprocedure"))
        assertDormant(db, """{"kind":"BOUND_SETTLEMENT","commandId":"$command","orderId":"${bound.order}","reservationId":"${bound.reservation}"}""")
        assertEquals(before, rows(db), "even referencing an existing V51 receipt cannot apply effects")
        assertPublishedBytes()
        migration(pg, "52").validate()
        assertEquals(0, migration(pg, "52").migrate().migrationsExecuted)
        // E31F must also preserve these real V51 scaffold receipts through the pure forward migration.
        assertEquals("55", migration(pg, "55").migrate().targetSchemaVersion.toString())
        assertEquals(before, rows(db), "V55 must not adopt or rewrite V51 receipts or evidence")
        assertEquals(oldDefinition, db.queryForMap("SELECT pg_get_functiondef(oid) definition,proconfig::text config,proacl::text acl FROM pg_proc WHERE oid='public.loyalty_terminal_settle(uuid,bigint)'::regprocedure"))
        assertDormant(db, legacyRequest = snapshot)
        assertEquals(before, rows(db))
        migration(pg, "55").validate()
    }

    private fun assertDormant(db: JdbcTemplate, legacyRequest: String = "{}") {
        val signature = "public.loyalty_terminal_settle_v1(jsonb)"
        assertEquals(1, db.queryForObject("SELECT count(*) FROM pg_proc p JOIN pg_namespace n ON n.oid=p.pronamespace WHERE n.nspname='public' AND p.proname='loyalty_terminal_settle_v1'", Int::class.java))
        val definition = db.queryForMap("SELECT pg_get_userbyid(proowner) owner,prosecdef,proisstrict,prorettype::regtype::text result,proconfig::text config FROM pg_proc WHERE oid=?::regprocedure", signature)
        assertEquals("storecore_migrator", definition["owner"])
        assertEquals(true, definition["prosecdef"])
        assertEquals(false, definition["proisstrict"])
        assertEquals("jsonb", definition["result"])
        assertEquals("{\"search_path=pg_catalog, pg_temp\"}", definition["config"])
        assertEquals(0, db.queryForObject("SELECT count(*) FROM pg_proc p CROSS JOIN LATERAL aclexplode(p.proacl) a WHERE p.oid=?::regprocedure AND a.grantee<>p.proowner", Int::class.java, signature))
        db.execute("CREATE ROLE terminal_public_probe NOLOGIN")
        db.execute("CREATE ROLE terminal_inherited_probe NOLOGIN INHERIT")
        db.execute("GRANT storecore_runtime TO terminal_inherited_probe")
        val before = rows(db)
        try {
            db.dataSource!!.connection.use { connection ->
                connection.createStatement().use { statement ->
                    for (role in listOf("storecore_runtime", "terminal_public_probe", "terminal_inherited_probe")) {
                        statement.execute("SET ROLE $role")
                        assertEquals("42501", assertThrows(SQLException::class.java) { statement.execute("SELECT public.loyalty_terminal_settle_v1(NULL)") }.sqlState, role)
                        statement.execute("RESET ROLE")
                    }
                    statement.execute("SET ROLE storecore_migrator")
                    for (json in listOf(null, "null", "{}", """{"schema":999,"kind":"UNKNOWN"}""", validRequest(), legacyRequest)) {
                        connection.prepareStatement("SELECT public.loyalty_terminal_settle_v1(?::jsonb)").use { query ->
                            query.setString(1, json)
                            assertEquals("0A000", assertThrows(SQLException::class.java) { query.execute() }.sqlState)
                        }
                    }
                    statement.execute("RESET ROLE")
                }
            }
            assertEquals(before, rows(db), "the inert function cannot write receipts, cases or financial effects")
            assertEquals("DISABLED", db.queryForObject("SELECT state FROM module_configurations WHERE module_code='LOYALTY'", String::class.java))
        } finally {
            db.execute("DROP ROLE terminal_inherited_probe")
            db.execute("DROP ROLE terminal_public_probe")
        }
    }

    private fun validRequest() = """{"kind":"BOUND_SETTLEMENT","schema":1,"commandId":"00000000-0000-0000-0000-000000000001","orderId":"10","reservationId":"00000000-0000-0000-0000-000000000002","policy":"loyalty-policy-v1","expectedReservationRevision":"1","sourceKind":"APPLICATION","applicationId":"20","observationHash":"${"a".repeat(64)}","caseId":null,"expectedCaseRevision":null}"""

    private fun rows(db: JdbcTemplate): Map<String, List<String>> =
        db.queryForList("SELECT tablename FROM pg_catalog.pg_tables WHERE schemaname='public' AND starts_with(tablename,'loyalty_') ORDER BY tablename", String::class.java)
            .associateWith { table ->
                require(table.matches(Regex("[a-z_]+")))
                // V53 adds contract_generation (default V51_SCAFFOLD, checked); exclude it so V51 snapshots stay comparable across V53/V55.
                db.queryForList("SELECT (to_jsonb(t) - 'contract_generation')::text FROM public.\"$table\" t ORDER BY (to_jsonb(t) - 'contract_generation')::text", String::class.java)
            }

    private fun assertPublishedBytes() {
        val expected = mapOf(
            "V49__loyalty_terminal_settlement_alignment.sql" to "734971dc8ec642342c6d64673bb59878f3b6ec9f81e8817432032a8bb0946bbb",
            "V51__loyalty_bound_terminal_settlement.sql" to "8f2d9aa53035fe2af47be8121c1497f420be156c40e6c51abbb838f3f23116ca",
        )
        expected.forEach { (file, hash) ->
            val text = javaClass.getResource("/db/migration/$file")!!.readText().replace("\r\n", "\n")
            assertEquals(hash, MessageDigest.getInstance("SHA-256").digest(text.toByteArray(Charsets.UTF_8)).joinToString("") { "%02x".format(it) }, file)
        }
    }

    private fun migration(pg: PostgreSQLContainer<*>, target: String) =
        Flyway.configure().dataSource(pg.jdbcUrl, pg.username, pg.password).locations("classpath:db/migration").target(target).load()

    private fun database(body: (PostgreSQLContainer<*>, JdbcTemplate) -> Unit) {
        PostgreSQLContainer<Nothing>("postgres:16-alpine").use { pg ->
            pg.start()
            body(pg, JdbcTemplate(DriverManagerDataSource(pg.jdbcUrl, pg.username, pg.password)))
        }
    }

    private fun inTx(db: JdbcTemplate, body: (JdbcTemplate) -> Unit) {
        db.dataSource!!.connection.use { connection ->
            connection.autoCommit = false
            try {
                body(JdbcTemplate(SingleConnectionDataSource(connection, true)))
                connection.commit()
            } catch (failure: Throwable) {
                connection.rollback()
                throw failure
            }
        }
    }

    private fun bound(db: JdbcTemplate): Bound {
        val product = db.queryForObject("INSERT INTO products(name,slug,base_price) VALUES ('Settle',?,30000.01) RETURNING id", Long::class.java, UUID.randomUUID().toString())!!
        val variant = db.queryForObject("INSERT INTO product_variants(product_id,sku,label) VALUES (?,?,'Settle') RETURNING id", Long::class.java, product, UUID.randomUUID().toString())!!
        var profile = 0L
        (1..3).forEach { revision ->
            profile = db.queryForObject("INSERT INTO catalog_loyalty_price_profiles(variant_id,revision,currency,gross_unit_minor,merchandise_unit_minor,excluded_tax_unit_minor,classification,evidence_kind,source_reference,admin_command_id,recorded_at) VALUES (?,?,'ARS',3000001,2500001,500000,'STANDARD','MERCHANT_ACCOUNTANT_PROFILE','settle',?,'2026-11-26T00:00:00Z') RETURNING id", Long::class.java, variant, revision, UUID.randomUUID())!!
        }
        var result: Bound? = null
        inTx(db) { tx ->
            val (wallet, lot) = issue(tx)
            val reservation = quote(tx, wallet, lot)
            val (order, payment, customer) = bindEvidence(tx, reservation, variant, profile)
            result = Bound(order, payment, reservation, wallet, lot, customer)
        }
        return result!!
    }

    private fun quote(jdbc: JdbcTemplate, wallet: Long, lot: Long): UUID {
        val id = UUID.randomUUID()
        jdbc.update("INSERT INTO loyalty_reservations(id,wallet_id,cart_fingerprint,cart_revision,wallet_revision,points,created_at,expires_at) VALUES (?,?,?,0,0,600,'2026-11-26T00:00:00Z','2026-11-26T00:15:00Z')", id, wallet, "a".repeat(64))
        jdbc.update("INSERT INTO loyalty_reservation_allocations(reservation_id,wallet_id,lot_id,ordinal,points) VALUES (?,?,?,1,600)", id, wallet, lot)
        jdbc.update("INSERT INTO loyalty_reservation_states(reservation_id,wallet_id,state,revision) VALUES (?,?,'QUOTED',0)", id, wallet)
        jdbc.update("INSERT INTO loyalty_reservation_history(reservation_id,wallet_id,revision,from_state,to_state,recorded_at) VALUES (?,?,0,NULL,'QUOTED','2026-11-26T00:00:00Z')", id, wallet)
        jdbc.update("UPDATE loyalty_lot_partitions SET free=free-600,held=held+600 WHERE lot_id=?", lot)
        return id
    }

    private fun issue(jdbc: JdbcTemplate): Pair<Long, Long> {
        val customer = jdbc.queryForObject("INSERT INTO customers(email,password_hash,first_name,last_name) VALUES (?,?,'Reservation','Fixture') RETURNING id", Long::class.java, "${UUID.randomUUID()}@example.test", "${'$'}argon2id${'$'}fixture")!!
        val wallet = jdbc.queryForObject("INSERT INTO loyalty_wallets(customer_id) VALUES (?) RETURNING id", Long::class.java, customer)!!
        val source = UUID.randomUUID()
        jdbc.update("INSERT INTO loyalty_source_applications(id,wallet_id,source_type,source_id,policy_version,points,accepted_at) VALUES (?,?,'ADMIN_ADJUSTMENT',?,'loyalty-policy-v1',1000,'2026-11-26T00:00:00Z')", source, wallet, source.toString())
        val ledger = jdbc.queryForObject("INSERT INTO loyalty_ledger(wallet_id,source_application_id,movement,direction,points,recorded_at) VALUES (?,?,'MANUAL_ADJUSTMENT','CREDIT',1000,'2026-11-26T00:00:00Z') RETURNING id", Long::class.java, wallet, source)!!
        val lot = jdbc.queryForObject("INSERT INTO loyalty_lots(wallet_id,ledger_id,issued,accepted_at,expires_at) VALUES (?,?,1000,'2026-11-26T00:00:00Z','2027-11-26T00:00:00Z') RETURNING id", Long::class.java, wallet, ledger)!!
        jdbc.update("INSERT INTO loyalty_lot_partitions(lot_id,wallet_id,issued,free,held,redeemed,expired,reversed) VALUES (?,?,1000,1000,0,0,0,0)", lot, wallet)
        jdbc.update("INSERT INTO loyalty_allocation_events(id,wallet_id,lot_id,ledger_id,kind,points,recorded_at) VALUES (?,?,?,?,'ISSUE',1000,'2026-11-26T00:00:00Z')", UUID.randomUUID(), wallet, lot, ledger)
        return wallet to lot
    }

    private fun bindEvidence(jdbc: JdbcTemplate, reservation: UUID, variant: Long, profile: Long): Triple<Long, Long, Long> {
        jdbc.update("INSERT INTO loyalty_quote_snapshots VALUES (?,? ,?,'loyalty-policy-v1',0,1,600,60000)", reservation, "a".repeat(64), "b".repeat(64))
        jdbc.update("""INSERT INTO loyalty_quote_lines VALUES (?,1,?,?,3,3,3000001,3000001,9000003,7500003,1500000,7500003,'STANDARD','NONE')""", reservation, variant, profile)
        val customer = jdbc.queryForObject("SELECT w.customer_id FROM loyalty_reservations r JOIN loyalty_wallets w ON w.id=r.wallet_id WHERE r.id=?", Long::class.java, reservation)!!
        val key = UUID.randomUUID()
        val claim = jdbc.queryForObject("INSERT INTO checkout_idempotency_claims(customer_id,checkout_idempotency_key,request_hash,checkout_snapshot) VALUES (?,? ,?,'{}') RETURNING id", Long::class.java, customer, key, "c".repeat(64))!!
        val order = jdbc.queryForObject("""INSERT INTO orders(order_number,checkout_claim_id,checkout_idempotency_key,checkout_request_hash,customer_id,buyer_snapshot,checkout_snapshot,subtotal,shipping_cost,total)
            VALUES (?,?,?,?,?,'{}','{}',89400.03,10,89410.03) RETURNING id""", Long::class.java, UUID.randomUUID().toString(), claim, key, "c".repeat(64), customer)!!
        val item = jdbc.queryForObject("""INSERT INTO order_items(order_id,variant_id,product_snapshot,quantity,original_unit_price,effective_unit_price,subtotal)
            VALUES (?,?,'{"sku":"EVIDENCE","name":"Evidence item"}',3,30000.01,30000.01,90000.03) RETURNING id""", Long::class.java, order, variant)!!
        val payment = jdbc.queryForObject("INSERT INTO payments(order_id,external_reference,amount) VALUES (?,?,89410.03) RETURNING id", Long::class.java, order, UUID.randomUUID().toString())!!
        jdbc.update("""INSERT INTO loyalty_order_snapshots VALUES (?,? ,?,'loyalty-policy-v1','AVAILABLE',NULL,?,? ,8940003,1000,8941003,60000,7440003,'2026-11-26T00:01:00Z',0,0)""", order, payment, "a".repeat(64), reservation, "b".repeat(64))
        jdbc.update("""INSERT INTO loyalty_order_lines VALUES (?,?,?,?,?,3,3,3000001,3000001,9000003,7500003,1500000,7500003,60000,8940003,7440003,'STANDARD','NONE')""", order, item, 1, variant, profile)
        jdbc.update("INSERT INTO loyalty_checkout_bindings VALUES (?,?,?,'2026-11-26T00:01:00Z')", reservation, order, payment)
        jdbc.update("UPDATE loyalty_reservation_states SET state='PAYMENT_PENDING',revision=1 WHERE reservation_id=?", reservation)
        jdbc.update("INSERT INTO loyalty_reservation_history SELECT id,wallet_id,1,'QUOTED','PAYMENT_PENDING','2026-11-26T00:01:00Z' FROM loyalty_reservations WHERE id=?", reservation)
        return Triple(order, payment, customer)
    }
}
