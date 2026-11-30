package com.storecore.schema

import org.flywaydb.core.Flyway
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.jdbc.datasource.DriverManagerDataSource
import org.springframework.jdbc.datasource.SingleConnectionDataSource
import org.springframework.dao.DataAccessException
import org.testcontainers.containers.PostgreSQLContainer
import java.util.UUID
import java.sql.SQLException
import com.fasterxml.jackson.databind.ObjectMapper
import com.storecore.loyalty.domain.*
import java.time.Instant
import java.sql.Timestamp
import java.util.concurrent.Callable
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Future
import java.util.concurrent.atomic.AtomicInteger

class LoyaltyEarningProjectionMigrationTest {
    @Test fun `clean install reaches dormant V50`() = verify(null)
    @Test fun `V49 upgrades without rewriting published history`() = verify("49")
    @Test fun `V48 upgrades without adopting structural outcomes`() = verify("48")

    private fun verify(previous: String?) {
        PostgreSQLContainer<Nothing>("postgres:16-alpine").use { pg ->
            pg.start()
            val db = JdbcTemplate(DriverManagerDataSource(pg.jdbcUrl, pg.username, pg.password))
            fun migration(target: String? = "50"): Flyway {
                val configuration = Flyway.configure().dataSource(pg.jdbcUrl, pg.username, pg.password)
                    .locations("classpath:db/migration")
                if (target != null) configuration.target(target)
                return configuration.load()
            }
            if (previous != null) migration(previous).migrate()
            val historicalOrder = if (previous == null) null else historicalOutcome(db)
            val historicalRows = if (previous == null) emptyList() else db.queryForList("SELECT * FROM loyalty_accredited_earning_outcomes ORDER BY order_id")
            val history = if (previous == null) emptyList() else db.queryForList(
                "SELECT version,script,checksum FROM flyway_schema_history ORDER BY installed_rank")
            assertEquals("50", migration().migrate().targetSchemaVersion.toString())
            if (previous != null) assertEquals(history, db.queryForList(
                "SELECT version,script,checksum FROM flyway_schema_history WHERE version::int<=? ORDER BY installed_rank", previous.toInt()))
            assertEquals(0, db.queryForObject("SELECT count(*) FROM public.loyalty_earning_projections", Int::class.java))
            assertEquals(historicalRows, db.queryForList("SELECT * FROM loyalty_accredited_earning_outcomes ORDER BY order_id"))
            if (historicalOrder != null) {
                val rejection = assertThrows(DataAccessException::class.java) {
                    db.update("INSERT INTO loyalty_earning_projections(order_id,policy_version,authority_witness_id,originating_command_id) SELECT order_id,policy_version,authority_witness_id,? FROM loyalty_accredited_earning_outcomes WHERE order_id=?", UUID.randomUUID(), historicalOrder)
                }
                assertTrue(rejection.mostSpecificCause.message!!.contains("earning projection requires new zero-recovery authority and outcome"))
            }
            assertEquals("DISABLED", db.queryForObject("SELECT state FROM module_configurations WHERE module_code='LOYALTY'", String::class.java))
            dormantPrivileges(db)
            operationalClosure(db)
            writerBehavior(db)
            reconciliationClosure(db)
            writerRollback(db)
            canonicalAndUnicodeParity(db)
            providerIdentityAdmission(db)
            shadowing(db)
            exclusionCases(db)
            financialIncidentAdmission(db)
            concurrentWriters(db)
            migration().validate()
            assertEquals(0, migration().migrate().migrationsExecuted)
        }
    }

    private fun dormantPrivileges(db: JdbcTemplate) {
        val tables = listOf("loyalty_earning_projections", "loyalty_projection_receipts", "loyalty_projection_audit", "loyalty_projection_cases", "loyalty_projection_case_evidence")
        tables.forEach { table ->
            assertEquals("storecore_migrator", db.queryForObject("SELECT pg_get_userbyid(relowner) FROM pg_class WHERE oid=?::regclass", String::class.java, "public.$table"))
            listOf("SELECT", "INSERT", "UPDATE", "DELETE", "TRUNCATE", "REFERENCES", "TRIGGER").forEach { privilege ->
                assertFalse(db.queryForObject("SELECT has_table_privilege('storecore_runtime',?,?)", Boolean::class.java, "public.$table", privilege)!!)
            }
            assertThrows(DataAccessException::class.java) { db.execute("TRUNCATE public.$table CASCADE") }
            assertEquals(2, db.queryForObject("SELECT count(*) FROM pg_trigger WHERE tgrelid=?::regclass AND NOT tgisinternal AND (tgtype & 2)=2 AND (tgtype & (8|16|32))<>0", Int::class.java, "public.$table"))
        }
        listOf("loyalty_wallets_id_seq", "loyalty_ledger_id_seq", "loyalty_lots_id_seq").forEach { sequence ->
            listOf("USAGE", "SELECT", "UPDATE").forEach { privilege ->
                assertFalse(db.queryForObject("SELECT has_sequence_privilege('storecore_runtime',?,?)", Boolean::class.java, "public.$sequence", privilege)!!)
            }
        }
        val signature = "public.loyalty_project_unbound_earning(uuid,bigint,bigint,character varying)"
        val function = db.queryForMap("SELECT pg_get_userbyid(proowner) owner,prosecdef,proisstrict,proconfig::text config FROM pg_proc WHERE oid=?::regprocedure", signature)
        assertEquals("storecore_migrator", function["owner"])
        assertEquals(true, function["prosecdef"])
        assertEquals(false, function["proisstrict"])
        assertEquals("{\"search_path=pg_catalog, public, pg_temp\"}", function["config"])
        assertEquals(0, db.queryForObject("SELECT count(*) FROM pg_proc p CROSS JOIN LATERAL aclexplode(p.proacl) a WHERE p.oid=?::regprocedure AND a.grantee<>p.proowner", Int::class.java, signature))
        db.dataSource!!.connection.use { connection -> connection.createStatement().use { statement ->
            statement.execute("SET ROLE storecore_runtime")
            assertEquals("42501", assertThrows(SQLException::class.java) {
                statement.execute("SELECT public.loyalty_project_unbound_earning(NULL,NULL,NULL,NULL)")
            }.sqlState)
            tables.forEach { table ->
                listOf("UPDATE public.$table SET order_id=order_id", "DELETE FROM public.$table", "TRUNCATE public.$table").forEach { sql ->
                    assertEquals("42501", assertThrows(SQLException::class.java) { statement.execute(sql) }.sqlState)
                }
            }
        } }
        db.execute("CREATE ROLE e2_public_only NOLOGIN")
        db.dataSource!!.connection.use { connection -> connection.createStatement().use { statement ->
            statement.execute("SET ROLE e2_public_only")
            assertEquals("42501", assertThrows(SQLException::class.java) {
                statement.execute("SELECT public.loyalty_project_unbound_earning(NULL,NULL,NULL,NULL)")
            }.sqlState)
        } }
        listOf(
            "NULL,NULL,NULL,NULL", "'00000000-0000-0000-0000-000000000000',1,1,'loyalty-policy-v1'",
            "'00000000-0000-0000-0000-000000000001',0,1,'loyalty-policy-v1'",
            "'00000000-0000-0000-0000-000000000001',1,0,'loyalty-policy-v1'",
            "'00000000-0000-0000-0000-000000000001',1,1,'future-policy'"
        ).forEach { arguments ->
            val failure=assertThrows(DataAccessException::class.java) { db.queryForObject("SELECT public.loyalty_project_unbound_earning($arguments)::text",String::class.java) }
            assertEquals("22023",(failure.mostSpecificCause as SQLException).sqlState)
        }
    }
    private fun operationalClosure(db: JdbcTemplate) {
        listOf(true, false).forEach { zero ->
            listOf(false, true).forEach { complete ->
                val walletsBefore = db.queryForObject("SELECT count(*) FROM loyalty_wallets", Int::class.java)!!
                val projectionsBefore = db.queryForObject("SELECT count(*) FROM loyalty_earning_projections", Int::class.java)!!
                db.dataSource!!.connection.use { connection ->
                    connection.autoCommit = false
                    val tx = JdbcTemplate(SingleConnectionDataSource(connection, true))
                    val order = historicalOutcome(tx, zero, commitAuthority = false, operational = true)
                    val command = UUID.randomUUID()
                    val snapshot = """{"snapshotType":"EARNING_PROJECTION","schemaVersion":1}"""
                    tx.update("INSERT INTO loyalty_command_bindings(command_id,realm,actor_id,operation,aggregate_type,aggregate_ref,request_hash) VALUES (?,'SYSTEM',1,'TERMINAL_SETTLE','ORDER',?,?)", command, order.toString(), "f".repeat(64))
                    tx.update("INSERT INTO loyalty_command_receipts(command_id,outcome,original_http_status,before_snapshot,after_snapshot,recorded_at) VALUES (?,'APPLIED',200,?::jsonb,?::jsonb,'2026-11-28T00:00:00Z')", command, snapshot, snapshot)
                    tx.update("INSERT INTO loyalty_projection_receipts(command_id,order_id,snapshot,recorded_at) VALUES (?,?,?::jsonb,'2026-11-28T00:00:00Z')", command, order, snapshot)
                    if (complete) tx.update("INSERT INTO loyalty_projection_audit(command_id,order_id,recorded_at) VALUES (?,?,'2026-11-28T00:00:00Z')", command, order)
                    if (zero) {
                        tx.update("INSERT INTO loyalty_earning_projections(order_id,policy_version,authority_witness_id,originating_command_id) SELECT order_id,policy_version,authority_witness_id,? FROM loyalty_accredited_earning_outcomes WHERE order_id=?", command, order)
                    } else {
                        val customer = tx.queryForObject("SELECT customer_id FROM orders WHERE id=?", Long::class.java, order)!!
                        val wallet = tx.queryForObject("INSERT INTO loyalty_wallets(customer_id) VALUES (?) RETURNING id", Long::class.java, customer)!!
                        tx.update("UPDATE loyalty_wallets SET revision=1 WHERE id=?", wallet)
                        val source = UUID.randomUUID()
                        tx.update("INSERT INTO loyalty_source_applications(id,wallet_id,source_type,source_id,policy_version,points,accepted_at) VALUES (?,?,'PAYMENT_ACCREDITATION',?,'loyalty-policy-v1',1,'2026-11-28T00:00:00Z')", source, wallet, order.toString())
                        val ledger = tx.queryForObject("INSERT INTO loyalty_ledger(wallet_id,source_application_id,movement,points,recorded_at) VALUES (?,?,'EARN',1,'2026-11-28T00:00:00Z') RETURNING id", Long::class.java, wallet, source)!!
                        val lot = tx.queryForObject("INSERT INTO loyalty_lots(wallet_id,ledger_id,issued,accepted_at,expires_at) VALUES (?,?,1,'2026-11-28T00:00:00Z','2027-11-28T00:00:00Z') RETURNING id", Long::class.java, wallet, ledger)!!
                        tx.update("INSERT INTO loyalty_lot_partitions(lot_id,wallet_id,issued,free,held,redeemed,expired,reversed) VALUES (?,?,1,1,0,0,0,0)", lot, wallet)
                        tx.update("INSERT INTO loyalty_allocation_events(id,wallet_id,lot_id,ledger_id,kind,points,recorded_at) VALUES (?,?,?,?,'ISSUE',1,'2026-11-28T00:00:00Z')", UUID.randomUUID(), wallet, lot, ledger)
                        tx.update("INSERT INTO loyalty_earning_projections(order_id,policy_version,authority_witness_id,originating_command_id,wallet_id,wallet_revision_before,wallet_revision_after,issuance_source_id,ledger_id,lot_id) SELECT order_id,policy_version,authority_witness_id,?,?,0,1,?,?,? FROM loyalty_accredited_earning_outcomes WHERE order_id=?", command, wallet, source, ledger, lot, order)
                    }
                    if (complete) connection.commit() else {
                        assertEquals("23514", assertThrows(SQLException::class.java) { connection.commit() }.sqlState)
                        connection.rollback()
                    }
                }
                assertEquals(projectionsBefore + if (complete) 1 else 0, db.queryForObject("SELECT count(*) FROM loyalty_earning_projections", Int::class.java))
                assertEquals(walletsBefore + if (complete && !zero) 1 else 0, db.queryForObject("SELECT count(*) FROM loyalty_wallets", Int::class.java))
            }
        }
        listOf("loyalty_earning_projections", "loyalty_projection_receipts", "loyalty_projection_audit").forEach { table ->
            listOf("UPDATE $table SET order_id=order_id", "DELETE FROM $table", "TRUNCATE $table CASCADE").forEach { sql ->
                assertThrows(DataAccessException::class.java) { db.execute(sql) }
            }
        }
    }

    private fun writerBehavior(db: JdbcTemplate) {
        val mapper=ObjectMapper()
        fun call(command:UUID,order:Long,application:Long)=mapper.readTree(db.queryForObject(
            "SELECT public.loyalty_project_unbound_earning(?,?,?,'loyalty-policy-v1')::text",String::class.java,command,order,application))
        val unicode=listOf("loyalty-earning-projection-request-v1","1","2","loyalty-policy-v1","á工具😀")
        val sqlHash=db.queryForObject("SELECT public.loyalty_projection_hash(ARRAY[?,?,?,?,?])",String::class.java,*unicode.toTypedArray())
        assertEquals(LoyaltyFingerprint.canonical(unicode).value,sqlHash)
        listOf(true,false).forEach { zero ->
            val order=historicalOutcome(db,zero,scaffold=false)
            val application=db.queryForObject("SELECT id FROM mp_order_commercial_applications WHERE order_id=?",Long::class.java,order)!!
            val command=UUID.randomUUID()
            val walletsBefore=db.queryForObject("SELECT count(*) FROM loyalty_wallets",Int::class.java)!!
            val first=call(command,order,application)
            assertEquals("RECORDED",first["result"].asText())
            val receipt=first["receipt"]
            assertEquals("APPLIED",receipt["outcome"].asText())
            assertEquals(if(zero) "ZERO_ELIGIBLE_EARNING" else "CREDITED",receipt["snapshot"]["earningOutcome"].asText())
            assertEquals(if(zero) "NO_CHANGE" else "ISSUED",receipt["snapshot"]["walletEffect"]["kind"].asText())
            assertEquals(walletsBefore+if(zero)0 else 1,db.queryForObject("SELECT count(*) FROM loyalty_wallets",Int::class.java))
            assertEquals(1,db.queryForObject("SELECT count(*) FROM loyalty_earning_projections WHERE order_id=?",Int::class.java,order))
            assertEquals(first,call(command,order,application))
            val repeated=call(UUID.randomUUID(),order,application)
            assertEquals(receipt["snapshot"],repeated["receipt"]["snapshot"])
            assertEquals(1,db.queryForObject("SELECT count(*) FROM loyalty_earning_projections WHERE order_id=?",Int::class.java,order))
            assertEquals("IDEMPOTENCY_CONFLICT",call(command,order,application+1)["result"].asText())
            // A new contradictory command records a case without rewriting the final result.
            val contradiction=call(UUID.randomUUID(),order,application+1)
            assertEquals("RECONCILIATION_REQUIRED",contradiction["receipt"]["outcome"].asText())
            assertEquals("NO_CHANGE",contradiction["receipt"]["snapshot"]["walletEffect"]["kind"].asText())
            assertEquals(first,call(command,order,application))
            assertEquals(1,db.queryForObject("SELECT count(*) FROM loyalty_projection_case_evidence WHERE order_id=?",Int::class.java,order))
        }
        assertEquals("NOT_FOUND",call(UUID.randomUUID(),Long.MAX_VALUE,1)["result"].asText())
        val unavailableOrder=historicalOutcome(db,scaffold=false,unavailable=true)
        val unavailableApplication=db.queryForObject("SELECT id FROM mp_order_commercial_applications WHERE order_id=?",Long::class.java,unavailableOrder)!!
        val unavailable=call(UUID.randomUUID(),unavailableOrder,unavailableApplication)
        assertEquals("CHECKOUT_EVIDENCE_UNAVAILABLE",unavailable["receipt"]["snapshot"]["earningOutcome"].asText())
        assertEquals("NO_CHANGE",unavailable["receipt"]["snapshot"]["walletEffect"]["kind"].asText())
        assertEquals(LoyaltyFingerprint.canonical(listOf("loyalty-unavailable-earning-v1","b".repeat(64),"0","loyalty-policy-v1","MISSING_PROFILE")).value,
            db.queryForObject("SELECT final_snapshot_hash FROM loyalty_accredited_earning_outcomes WHERE order_id=?",String::class.java,unavailableOrder))
        // Corrupt/future financial evidence is retained as reconciliation, never a wallet.
        val order=historicalOutcome(db,scaffold=false)
        val application=db.queryForObject("SELECT id FROM mp_order_commercial_applications WHERE order_id=?",Long::class.java,order)!!
        db.update("UPDATE payments SET status='REFUNDED' WHERE order_id=?",order)
        val rejectedCommand=UUID.randomUUID()
        val rejected=call(rejectedCommand,order,application)
        assertEquals("RECONCILIATION_REQUIRED",rejected["receipt"]["outcome"].asText())
        assertEquals(0,db.queryForObject("SELECT count(*) FROM loyalty_earning_projections WHERE order_id=?",Int::class.java,order))
        assertEquals(0,db.queryForObject("SELECT count(*) FROM loyalty_wallets WHERE customer_id=(SELECT customer_id FROM orders WHERE id=?)",Int::class.java,order))
        // Terminal safety admits every known configuration, with a clear global kill.
        db.dataSource!!.connection.use { connection ->
            connection.autoCommit=false
            val tx=JdbcTemplate(SingleConnectionDataSource(connection,true))
            tx.execute("ALTER TABLE module_configurations DISABLE TRIGGER USER")
            listOf("ACTIVE","READ_ONLY","PAUSED","ERROR","DISABLED").forEach { state ->
                tx.update("UPDATE module_configurations SET state=? WHERE module_code='LOYALTY'",state)
                val result=mapper.readTree(tx.queryForObject("SELECT public.loyalty_project_unbound_earning(?,?,?,'loyalty-policy-v1')::text",String::class.java,rejectedCommand,order,application))
                assertEquals(rejected,result,state)
            }
            tx.update("UPDATE module_configurations SET config='{\"future\":true}'::jsonb WHERE module_code='LOYALTY'")
            assertEquals("ADMISSION_DENIED",mapper.readTree(tx.queryForObject("SELECT public.loyalty_project_unbound_earning(?,?,?,'loyalty-policy-v1')::text",String::class.java,rejectedCommand,order,application))["result"].asText())
            tx.update("UPDATE module_configurations SET config='{}'::jsonb WHERE module_code='LOYALTY'")
            val actor=tx.queryForObject("INSERT INTO users(email,password_hash,first_name,last_name) VALUES (?,'${'$'}argon2id${'$'}fixture','Kill','Owner') RETURNING id",Long::class.java,"${UUID.randomUUID()}@example.test")!!
            tx.update("INSERT INTO capability_kill_switches(module_code,action_code,owner,reason,expires_at,removal_ticket,created_by_user_id) VALUES ('LOYALTY','RESERVE','e2-owner','test hold',clock_timestamp()+interval '1 hour','e2-removal',?)",actor)
            val denied=mapper.readTree(tx.queryForObject("SELECT public.loyalty_project_unbound_earning(?,?,?,'loyalty-policy-v1')::text",String::class.java,rejectedCommand,order,application))
            assertEquals("ADMISSION_DENIED",denied["result"].asText())
            connection.rollback()
        }
        listOf("loyalty_projection_cases","loyalty_projection_case_evidence").forEach { table ->
            listOf("UPDATE $table SET order_id=order_id","DELETE FROM $table","TRUNCATE $table CASCADE").forEach { sql ->
                assertThrows(DataAccessException::class.java) { db.execute(sql) }
            }
        }
    }

    private fun reconciliationClosure(db:JdbcTemplate) {
        val order=historicalOutcome(db,scaffold=false)
        val application=db.queryForObject("SELECT id FROM mp_order_commercial_applications WHERE order_id=?",Long::class.java,order)!!
        listOf("missing","timestamp","request").forEach { corruption ->
            val before=db.queryForObject("SELECT count(*) FROM loyalty_projection_cases",Int::class.java)
            db.dataSource!!.connection.use { connection ->
                connection.autoCommit=false
                val tx=JdbcTemplate(SingleConnectionDataSource(connection,true))
                val command=UUID.randomUUID()
                val hash=LoyaltyFingerprint.canonical(listOf("loyalty-earning-projection-request-v1",order.toString(),application.toString(),"loyalty-policy-v1")).value
                val snapshot="""{"schemaVersion":1,"snapshotType":"EARNING_PROJECTION","orderId":"$order","earningOutcome":null,"reconciliation":"AUTHORITY_UNAVAILABLE","walletEffect":{"kind":"NO_CHANGE"}}"""
                tx.update("INSERT INTO loyalty_command_bindings(command_id,realm,actor_id,operation,aggregate_type,aggregate_ref,request_hash) VALUES (?,'SYSTEM',1,'TERMINAL_SETTLE','ORDER',?,?)",command,order.toString(),hash)
                tx.update("INSERT INTO loyalty_command_receipts(command_id,outcome,original_http_status,before_snapshot,after_snapshot,recorded_at) VALUES (?,'RECONCILIATION_REQUIRED',409,?::jsonb,?::jsonb,'2026-11-28T00:00:00Z')",command,snapshot,snapshot)
                tx.update("INSERT INTO loyalty_projection_receipts(command_id,order_id,snapshot,recorded_at) VALUES (?,?,?::jsonb,'2026-11-28T00:00:00Z')",command,order,snapshot)
                tx.update("INSERT INTO loyalty_projection_audit(command_id,order_id,recorded_at) VALUES (?,?,'2026-11-28T00:00:00Z')",command,order)
                tx.update("INSERT INTO loyalty_projection_cases(order_id,policy_version,first_command_id,recorded_at) VALUES (?,'loyalty-policy-v1',?,'2026-11-28T00:00:00Z')",order,command)
                if(corruption!="missing") tx.update("INSERT INTO loyalty_projection_case_evidence(command_id,order_id,accreditation_application_id,reason,recorded_at) VALUES (?,?,?,'AUTHORITY_UNAVAILABLE',?::timestamptz)",command,order,
                    application+if(corruption=="request")1 else 0,if(corruption=="timestamp")"2026-11-28T00:00:01Z" else "2026-11-28T00:00:00Z")
                assertEquals("23514",assertThrows(SQLException::class.java) { connection.commit() }.sqlState,corruption)
                connection.rollback()
            }
            assertEquals(before,db.queryForObject("SELECT count(*) FROM loyalty_projection_cases",Int::class.java))
        }
    }

    private fun writerRollback(db:JdbcTemplate) {
        val order=historicalOutcome(db,scaffold=false)
        val application=db.queryForObject("SELECT id FROM mp_order_commercial_applications WHERE order_id=?",Long::class.java,order)!!
        val tables=listOf("loyalty_wallets","loyalty_terminal_authority_witnesses","loyalty_terminal_authority_attempts","loyalty_accredited_earning_outcomes","loyalty_source_applications","loyalty_ledger","loyalty_lots","loyalty_lot_partitions","loyalty_allocation_events","loyalty_earning_projections","loyalty_command_receipts","loyalty_projection_receipts","loyalty_projection_audit")
        fun counts()=tables.map { db.queryForObject("SELECT count(*) FROM $it",Long::class.java) }
        db.execute("""CREATE FUNCTION public.e2_test_abort() RETURNS trigger LANGUAGE plpgsql AS ${'$'}${'$'} BEGIN RAISE EXCEPTION 'e2 injected failure' USING ERRCODE='23514'; END ${'$'}${'$'}""")
        try {
            tables.forEach { table ->
                val before=counts()
                db.execute("CREATE TRIGGER e2_injected_failure BEFORE INSERT ON $table FOR EACH ROW EXECUTE FUNCTION public.e2_test_abort()")
                try {
                    assertThrows(DataAccessException::class.java) { db.queryForObject("SELECT public.loyalty_project_unbound_earning(?,?,?,'loyalty-policy-v1')::text",String::class.java,UUID.randomUUID(),order,application) }
                } finally { db.execute("DROP TRIGGER e2_injected_failure ON $table") }
                assertEquals(before,counts(),table)
            }
        } finally { db.execute("DROP FUNCTION public.e2_test_abort()") }
    }

    private fun project(db:JdbcTemplate,command:UUID,order:Long,application:Long)=ObjectMapper().readTree(db.queryForObject(
        "SELECT public.loyalty_project_unbound_earning(?,?,?,'loyalty-policy-v1')::text",String::class.java,command,order,application))
    private fun application(db:JdbcTemplate,order:Long)=db.queryForObject("SELECT id FROM mp_order_commercial_applications WHERE order_id=?",Long::class.java,order)!!

    private fun canonicalAndUnicodeParity(db:JdbcTemplate) {
        val sources=listOf("\u00a0","\u2007","\u202f","\u1680","\u2000\u200a","\u2028\u2029","\u205f\u3000","\u0085","x\u009f","\u180e","\u200b","\ufeff","工具-á😀"," x","x ","x".repeat(129))
        sources.forEach { source ->
            val admitted=AppendPriceProfile.fromWire("0","ARS","100000","100000","0","STANDARD","MERCHANT_ACCOUNTANT_PROFILE",source)!=null
            assertEquals(admitted,db.queryForObject("SELECT public.loyalty_projection_source_valid(?)",Boolean::class.java,source),source)
        }
        val rejected=historicalOutcome(db,scaffold=false,sourceReference="\u00a0")
        val result=project(db,UUID.randomUUID(),rejected,application(db,rejected))
        assertEquals("INVALID_CHECKOUT",result["receipt"]["snapshot"]["reconciliation"].asText())
        assertEquals(0,db.queryForObject("SELECT count(*) FROM loyalty_wallets WHERE customer_id=(SELECT customer_id FROM orders WHERE id=?)",Int::class.java,rejected))
        val order=historicalOutcome(db,scaffold=false,sourceReference="凭据-á工具😀")
        val evidence=db.query("""SELECT l.*,p.currency,p.gross_unit_minor,p.merchandise_unit_minor,p.excluded_tax_unit_minor,p.evidence_kind,p.source_reference,p.admin_command_id,p.recorded_at
            FROM loyalty_order_lines l JOIN catalog_loyalty_price_profiles p ON p.id=l.profile_id WHERE l.order_id=?""",{ rs,_ ->
            fun money(value:Long)=requireNotNull(LoyaltyMinorUnits.of(value))
            val revision=requireNotNull(LoyaltyEvidenceRevision.fromWire(rs.getLong("profile_revision").toString()))
            val profile=LoyaltyPriceProfile(rs.getLong("profile_id"),rs.getLong("variant_id"),revision,LoyaltyEvidenceCurrency.ARS,
                money(rs.getLong("gross_unit_minor")),money(rs.getLong("merchandise_unit_minor")),money(rs.getLong("excluded_tax_unit_minor")),
                LoyaltyItemClassification.fromWire(rs.getString("classification")),LoyaltyEvidenceKind.fromWire(rs.getString("evidence_kind")),
                rs.getString("source_reference"),rs.getObject("admin_command_id",UUID::class.java),rs.getTimestamp("recorded_at").toInstant())
            val cart=LoyaltyCartLine(rs.getLong("cart_item_id"),rs.getLong("variant_id"),rs.getLong("quantity"),money(rs.getLong("original_unit_minor")),money(rs.getLong("effective_unit_minor")),LoyaltyDiscountState.fromWire(rs.getString("existing_discount_state")))
            val admitted=LoyaltyEvidenceAdmissionStep.admit(cart,profile,revision,LoyaltyEvidencePurpose.EARNING) as LoyaltyEvidenceAdmission.Available
            LoyaltyOrderItemCorrelation(rs.getLong("order_item_id"),admitted.snapshot)
        },order)
        val expected=LoyaltyFinalEvidenceStep.withoutRedemption(requireNotNull(CartFingerprint.fromWire("b".repeat(64))),requireNotNull(LoyaltyEvidenceRevision.fromWire("0")),evidence,requireNotNull(LoyaltyMinorUnits.of(0))) as LoyaltyEvidenceAdmission.Available
        val witness=db.query("""SELECT a.*,t.payment_id,o.customer_id FROM mp_order_commercial_applications a
            JOIN mp_checkout_attempts t ON t.id=a.attempt_id JOIN orders o ON o.id=a.order_id WHERE a.order_id=?""",{rs,_ ->
            LoyaltyTerminalWitness(rs.getLong("id"),rs.getLong("inbox_id"),rs.getLong("attempt_id"),rs.getLong("payment_id"),order,rs.getLong("customer_id"),
                rs.getString("provider_order_id"),LoyaltyCommercialTransition.PAYMENT_ACCREDITED,requireNotNull(LoyaltyMinorUnits.of(100000)),rs.getTimestamp("applied_at").toInstant(),listOf(rs.getLong("attempt_id")))
        },order).single()
        assertEquals("CREDITED",project(db,UUID.randomUUID(),order,application(db,order))["receipt"]["snapshot"]["earningOutcome"].asText())
        assertEquals(expected.snapshot.hash.value,db.queryForObject("SELECT final_snapshot_hash FROM loyalty_accredited_earning_outcomes WHERE order_id=?",String::class.java,order))
        assertEquals(witness.hash.value,db.queryForObject("SELECT evidence_hash FROM loyalty_terminal_authority_witnesses WHERE order_id=?",String::class.java,order))
    }

    private fun shadowing(db:JdbcTemplate) {
        val order=historicalOutcome(db,scaffold=false)
        val application=application(db,order)
        db.dataSource!!.connection.use { connection ->
            connection.autoCommit=false
            val tx=JdbcTemplate(SingleConnectionDataSource(connection,true))
            listOf("orders","payments","module_configurations","loyalty_command_bindings","loyalty_order_snapshots","loyalty_wallets").forEach { table ->
                tx.execute("CREATE TEMP TABLE $table(poison boolean)")
            }
            tx.execute("CREATE FUNCTION pg_temp.loyalty_projection_hash(text[]) RETURNS text LANGUAGE sql AS 'SELECT ''poison''' ")
            tx.execute("SET LOCAL search_path=pg_temp,public,pg_catalog")
            assertEquals("CREDITED",project(tx,UUID.randomUUID(),order,application)["receipt"]["snapshot"]["earningOutcome"].asText())
            tx.execute("SET CONSTRAINTS ALL IMMEDIATE")
            connection.rollback()
        }
        listOf("loyalty_projection_hash(text[])","loyalty_projection_instant(timestamp with time zone)","loyalty_projection_source_valid(text)","loyalty_projection_recorded_result(uuid)").forEach { signature ->
            assertFalse(db.queryForObject("SELECT has_function_privilege('storecore_runtime',?,'EXECUTE')",Boolean::class.java,"public.$signature")!!)
            assertFalse(db.queryForObject("SELECT has_function_privilege('e2_public_only',?,'EXECUTE')",Boolean::class.java,"public.$signature")!!)
        }
    }

    private fun exclusionCases(db:JdbcTemplate) {
        listOf("OPEN","UNDER_REVIEW","RESOLVED","REJECTED").forEach { review ->
            val order=historicalOutcome(db,scaffold=false)
            db.update("INSERT INTO mp_order_reversal_cases(attempt_id,provider_order_id,kind,review_status,evidence_redacted) SELECT id,provider_order_id,'REFUND_PARTIAL',?,'{}'::jsonb FROM mp_checkout_attempts WHERE order_id=?",review,order)
            assertExcluded(db,order)
        }
        listOf("PAYMENT_REJECTED","PAYMENT_CANCELLED").forEach { transition ->
            val order=historicalOutcome(db,scaffold=false)
            db.update("INSERT INTO mp_order_commercial_applications(inbox_id,attempt_id,order_id,provider_order_id,transition,confirmed_amount,confirmed_currency,applied_at) SELECT inbox_id,attempt_id,order_id,provider_order_id,?,0,'ARS',applied_at FROM mp_order_commercial_applications WHERE order_id=?",transition,order)
            val accreditation=db.queryForObject("SELECT id FROM mp_order_commercial_applications WHERE order_id=? AND transition='PAYMENT_ACCREDITED'",Long::class.java,order)!!
            val result=project(db,UUID.randomUUID(),order,accreditation)
            assertEquals("EXCLUDED",result["receipt"]["snapshot"]["reconciliation"].asText())
            assertNoProjection(db,order)
        }
        listOf(false,true).forEach { fence ->
            val bound=boundOrder(db,fence)
            val before=db.queryForObject("SELECT revision FROM loyalty_wallets WHERE id=?",Long::class.java,bound.third)
            assertEquals("EXCLUDED",project(db,UUID.randomUUID(),bound.first,bound.second)["receipt"]["snapshot"]["reconciliation"].asText())
            assertNoProjection(db,bound.first)
            assertEquals(before,db.queryForObject("SELECT revision FROM loyalty_wallets WHERE id=?",Long::class.java,bound.third))
            assertEquals(if(fence)1 else 0,db.queryForObject("SELECT count(*) FROM loyalty_unpaid_retry_fences WHERE order_id=?",Int::class.java,bound.first))
        }
        // A competing attempt sharing the same payment cannot borrow its accreditation.
        val shared=historicalOutcome(db,scaffold=false)
        db.update("INSERT INTO mp_checkout_attempts(order_id,payment_id,attempt_no,external_reference,idempotency_key,request_hash,amount,currency,snapshot,state) SELECT order_id,payment_id,2,?,?,request_hash,amount,currency,'{}','SUPERSEDED' FROM mp_checkout_attempts WHERE order_id=?",UUID.randomUUID().toString(),UUID.randomUUID(),shared)
        assertEquals("AUTHORITY_UNAVAILABLE",project(db,UUID.randomUUID(),shared,application(db,shared))["receipt"]["snapshot"]["reconciliation"].asText())
        assertNoProjection(db,shared)
    }

    private fun assertExcluded(db:JdbcTemplate,order:Long) {
        assertEquals("EXCLUDED",project(db,UUID.randomUUID(),order,application(db,order))["receipt"]["snapshot"]["reconciliation"].asText())
        assertNoProjection(db,order)
    }

    private fun financialIncidentAdmission(db:JdbcTemplate) {
        listOf("OPEN","UNDER_REVIEW","RESOLVED","REJECTED").forEach { review ->
            val order=historicalOutcome(db,scaffold=false)
            db.update("UPDATE orders SET status='PAID_STOCK_REVIEW' WHERE id=?",order)
            db.update("INSERT INTO mp_order_incidents(attempt_id,order_id,kind,review_status,evidence_redacted) SELECT id,order_id,'PAID_WITHOUT_STOCK',?,'{}'::jsonb FROM mp_checkout_attempts WHERE order_id=?",review,order)
            assertEquals(0,db.queryForObject("SELECT count(*) FROM mp_verified_business_events e JOIN mp_order_commercial_applications a ON a.id=e.application_id WHERE a.order_id=?",Int::class.java,order))
            val result=project(db,UUID.randomUUID(),order,application(db,order))
            assertEquals("CREDITED",result["receipt"]["snapshot"]["earningOutcome"].asText(),review)
            assertEquals("PAID_STOCK_REVIEW",db.queryForObject("SELECT status FROM orders WHERE id=?",String::class.java,order))
            assertEquals(1,db.queryForObject("SELECT count(*) FROM loyalty_earning_projections WHERE order_id=?",Int::class.java,order))
        }
        listOf("OPEN","UNDER_REVIEW").forEach { review ->
            val order=historicalOutcome(db,scaffold=false)
            db.update("INSERT INTO mp_order_incidents(attempt_id,order_id,kind,review_status,evidence_redacted) SELECT id,order_id,'DUPLICATE_REMOTE_CREDIT',?,'{}'::jsonb FROM mp_checkout_attempts WHERE order_id=?",review,order)
            val result=project(db,UUID.randomUUID(),order,application(db,order))
            assertEquals("AUTHORITY_UNAVAILABLE",result["receipt"]["snapshot"]["reconciliation"].asText(),review)
            assertNoProjection(db,order)
            assertEquals(0,db.queryForObject("SELECT count(*) FROM loyalty_wallets WHERE customer_id=(SELECT customer_id FROM orders WHERE id=?)",Int::class.java,order))
            assertEquals("APPROVED",db.queryForObject("SELECT status FROM payments WHERE order_id=?",String::class.java,order))
        }
        // Simulate a future producer schema inside a rolled-back owner transaction:
        // the boundary must reject the new kind even when its review says resolved.
        val order=historicalOutcome(db,scaffold=false)
        val application=application(db,order)
        db.dataSource!!.connection.use { connection ->
            connection.autoCommit=false
            val tx=JdbcTemplate(SingleConnectionDataSource(connection,true))
            val constraint=tx.queryForObject("SELECT conname FROM pg_constraint WHERE conrelid='public.mp_order_incidents'::regclass AND contype='c' AND pg_get_constraintdef(oid) LIKE '%DUPLICATE_REMOTE_CREDIT%'",String::class.java)!!
            tx.execute("ALTER TABLE public.mp_order_incidents DROP CONSTRAINT \"$constraint\"")
            tx.update("INSERT INTO mp_order_incidents(attempt_id,order_id,kind,review_status,evidence_redacted) SELECT id,order_id,'FUTURE_FINANCIAL_KIND','RESOLVED','{}'::jsonb FROM mp_checkout_attempts WHERE order_id=?",order)
            assertEquals("AUTHORITY_UNAVAILABLE",project(tx,UUID.randomUUID(),order,application)["receipt"]["snapshot"]["reconciliation"].asText())
            assertNoProjection(tx,order)
            tx.execute("SET CONSTRAINTS ALL IMMEDIATE")
            connection.rollback()
        }
    }

    private fun providerIdentityAdmission(db: JdbcTemplate) {
        listOf("\u00a0", "\u00a0remote\u00a0", "😀".repeat(65)).forEach { provider ->
            val order = historicalOutcome(db, scaffold = false, providerOrderId = provider)
            val result = project(db, UUID.randomUUID(), order, application(db, order))
            assertEquals(
                "AUTHORITY_UNAVAILABLE",
                result["receipt"]["snapshot"]["reconciliation"].asText(),
                "provider identity must match the closed Kotlin boundary"
            )
            assertNoProjection(db, order)
            assertEquals(
                0,
                db.queryForObject(
                    "SELECT count(*) FROM loyalty_wallets WHERE customer_id=(SELECT customer_id FROM orders WHERE id=?)",
                    Int::class.java,
                    order
                )
            )
        }
    }

    private fun assertNoProjection(db:JdbcTemplate,order:Long) {
        assertEquals(0,db.queryForObject("SELECT count(*) FROM loyalty_earning_projections WHERE order_id=?",Int::class.java,order))
        assertEquals(0,db.queryForObject("SELECT count(*) FROM loyalty_source_applications WHERE source_type='PAYMENT_ACCREDITATION' AND source_id=?",Int::class.java,order.toString()))
    }

    private fun boundOrder(db:JdbcTemplate,fence:Boolean):Triple<Long,Long,Long> {
        db.dataSource!!.connection.use { connection ->
            connection.autoCommit=false
            val tx=JdbcTemplate(SingleConnectionDataSource(connection,true))
            val customer=tx.queryForObject("INSERT INTO customers(email,password_hash,first_name,last_name) VALUES (?,'${'$'}argon2id${'$'}fixture','Bound','Customer') RETURNING id",Long::class.java,"${UUID.randomUUID()}@example.test")!!
            val wallet=tx.queryForObject("INSERT INTO loyalty_wallets(customer_id) VALUES (?) RETURNING id",Long::class.java,customer)!!
            val source=UUID.randomUUID()
            tx.update("INSERT INTO loyalty_source_applications(id,wallet_id,source_type,source_id,policy_version,points,accepted_at) VALUES (?,?,'ADMIN_ADJUSTMENT',?,'loyalty-policy-v1',1,'2026-11-26T00:00:00Z')",source,wallet,source.toString())
            val ledger=tx.queryForObject("INSERT INTO loyalty_ledger(wallet_id,source_application_id,movement,direction,points,recorded_at) VALUES (?,?,'MANUAL_ADJUSTMENT','CREDIT',1,'2026-11-26T00:00:00Z') RETURNING id",Long::class.java,wallet,source)!!
            val lot=tx.queryForObject("INSERT INTO loyalty_lots(wallet_id,ledger_id,issued,accepted_at,expires_at) VALUES (?,?,1,'2026-11-26T00:00:00Z','2027-11-26T00:00:00Z') RETURNING id",Long::class.java,wallet,ledger)!!
            tx.update("INSERT INTO loyalty_lot_partitions(lot_id,wallet_id,issued,free,held,redeemed,expired,reversed) VALUES (?,?,1,0,1,0,0,0)",lot,wallet)
            tx.update("INSERT INTO loyalty_allocation_events(id,wallet_id,lot_id,ledger_id,kind,points,recorded_at) VALUES (?,?,?,?,'ISSUE',1,'2026-11-26T00:00:00Z')",UUID.randomUUID(),wallet,lot,ledger)
            val reservation=UUID.randomUUID()
            tx.update("INSERT INTO loyalty_reservations(id,wallet_id,cart_fingerprint,cart_revision,wallet_revision,points,created_at,expires_at) VALUES (?,?,?,0,0,1,'2026-11-26T00:00:00Z','2026-11-26T00:15:00Z')",reservation,wallet,"b".repeat(64))
            tx.update("INSERT INTO loyalty_reservation_allocations(reservation_id,wallet_id,lot_id,ordinal,points) VALUES (?,?,?,1,1)",reservation,wallet,lot)
            tx.update("INSERT INTO loyalty_reservation_states(reservation_id,wallet_id,state,revision) VALUES (?,?,'QUOTED',0)",reservation,wallet)
            tx.update("INSERT INTO loyalty_reservation_history(reservation_id,wallet_id,revision,from_state,to_state,recorded_at) VALUES (?,?,0,NULL,'QUOTED','2026-11-26T00:00:00Z')",reservation,wallet)
            tx.update("UPDATE loyalty_wallets SET revision=1 WHERE id=?",wallet)
            val product=tx.queryForObject("INSERT INTO products(name,slug,base_price) VALUES ('Bound',?,1000) RETURNING id",Long::class.java,UUID.randomUUID().toString())!!
            val variant=tx.queryForObject("INSERT INTO product_variants(product_id,sku,label) VALUES (?,?,'Bound') RETURNING id",Long::class.java,product,UUID.randomUUID().toString())!!
            val profile=tx.queryForObject("INSERT INTO catalog_loyalty_price_profiles(variant_id,revision,currency,gross_unit_minor,merchandise_unit_minor,excluded_tax_unit_minor,classification,evidence_kind,source_reference,admin_command_id,recorded_at) VALUES (?,1,'ARS',100000,100000,0,'STANDARD','MERCHANT_ACCOUNTANT_PROFILE','bound',?,'2026-11-26T00:00:00Z') RETURNING id",Long::class.java,variant,UUID.randomUUID())!!
            tx.update("INSERT INTO loyalty_quote_snapshots(reservation_id,cart_fingerprint,snapshot_hash,policy_version,wallet_revision_before,wallet_revision_after,selected_points,discount_minor) VALUES (?,?,?,'loyalty-policy-v1',0,1,1,100)",reservation,"b".repeat(64),"c".repeat(64))
            tx.update("INSERT INTO loyalty_quote_lines(reservation_id,cart_item_id,variant_id,profile_id,profile_revision,quantity,original_unit_minor,effective_unit_minor,gross_minor,merchandise_minor,excluded_tax_minor,eligible_minor,classification,existing_discount_state) VALUES (?,1,?,?,1,1,100000,100000,100000,100000,0,100000,'STANDARD','NONE')",reservation,variant,profile)
            val key=UUID.randomUUID()
            val claim=tx.queryForObject("INSERT INTO checkout_idempotency_claims(customer_id,checkout_idempotency_key,request_hash,checkout_snapshot) VALUES (?,?,?,'{}') RETURNING id",Long::class.java,customer,key,"a".repeat(64))!!
            val order=tx.queryForObject("INSERT INTO orders(order_number,checkout_claim_id,checkout_idempotency_key,checkout_request_hash,customer_id,buyer_snapshot,checkout_snapshot,subtotal,total) VALUES (?,?,?,?,?,'{}','{}',999,999) RETURNING id",Long::class.java,UUID.randomUUID().toString(),claim,key,"a".repeat(64),customer)!!
            val item=tx.queryForObject("INSERT INTO order_items(order_id,variant_id,product_snapshot,quantity,original_unit_price,effective_unit_price,subtotal) VALUES (?,?,'{}',1,1000,1000,1000) RETURNING id",Long::class.java,order,variant)!!
            val payment=tx.queryForObject("INSERT INTO payments(order_id,external_reference,amount,status) VALUES (?,?,999,'APPROVED') RETURNING id",Long::class.java,order,UUID.randomUUID().toString())!!
            tx.update("INSERT INTO loyalty_order_snapshots(order_id,payment_id,cart_fingerprint,policy_version,availability,reservation_id,quote_hash,quote_snapshot_revision,net_subtotal_minor,shipping_minor,total_minor,discount_minor,final_earning_minor,recorded_at) VALUES (?,?,?,'loyalty-policy-v1','AVAILABLE',?,?,0,99900,0,99900,100,99900,'2026-11-26T00:01:00Z')",order,payment,"b".repeat(64),reservation,"c".repeat(64))
            tx.update("INSERT INTO loyalty_order_lines(order_id,order_item_id,cart_item_id,variant_id,profile_id,profile_revision,quantity,original_unit_minor,effective_unit_minor,gross_minor,merchandise_minor,excluded_tax_minor,eligible_minor,allocated_discount_minor,payable_minor,final_earning_minor,classification,existing_discount_state) VALUES (?,?,1,?,?,1,1,100000,100000,100000,100000,0,100000,100,99900,99900,'STANDARD','NONE')",order,item,variant,profile)
            tx.update("INSERT INTO loyalty_checkout_bindings(reservation_id,order_id,payment_id,bound_at) VALUES (?,?,?,'2026-11-26T00:01:00Z')",reservation,order,payment)
            tx.update("UPDATE loyalty_reservation_states SET state='PAYMENT_PENDING',revision=1 WHERE reservation_id=?",reservation)
            tx.update("INSERT INTO loyalty_reservation_history(reservation_id,wallet_id,revision,from_state,to_state,recorded_at) VALUES (?,?,1,'QUOTED','PAYMENT_PENDING','2026-11-26T00:01:00Z')",reservation,wallet)
            fun addApplication(number:Int,transition:String,paid:Int,state:String):Long {
                val provider=UUID.randomUUID().toString()
                val attempt=tx.queryForObject("INSERT INTO mp_checkout_attempts(order_id,payment_id,attempt_no,external_reference,idempotency_key,request_hash,amount,currency,snapshot,provider_order_id,state) VALUES (?,?,?,?,?,?,999,'ARS','{}',?,?) RETURNING id",Long::class.java,order,payment,number,UUID.randomUUID().toString(),UUID.randomUUID(),"a".repeat(64),provider,state)!!
                val inbox=tx.queryForObject("INSERT INTO mp_order_notification_inbox(raw_topic,query_data_id,provider_order_id_candidate,x_request_id,signature_version,signature_result,envelope_redacted,disposition) VALUES ('order',?,?,?,'v1','ACCEPTED','{}','PROCESSABLE') RETURNING id",Long::class.java,provider,provider,UUID.randomUUID().toString())!!
                return tx.queryForObject("INSERT INTO mp_order_commercial_applications(inbox_id,attempt_id,order_id,provider_order_id,transition,confirmed_amount,confirmed_currency,applied_at) VALUES (?,?,?,?,?,?,'ARS','2026-11-28T00:00:00.500Z') RETURNING id",Long::class.java,inbox,attempt,order,provider,transition,paid)!!
            }
            val application=addApplication(1,"PAYMENT_ACCREDITED",999,"ACCREDITED")
            if(fence) tx.update("INSERT INTO loyalty_unpaid_retry_fences(order_id,reservation_id,application_id) VALUES (?,?,?)",order,reservation,addApplication(2,"PAYMENT_CANCELLED",0,"TERMINAL_UNPAID_VERIFIED"))
            connection.commit()
            return Triple(order,application,wallet)
        }
    }

    private fun concurrentWriters(db:JdbcTemplate) {
        val pool=Executors.newFixedThreadPool(2)
        try {
            fun launch(order:Long,application:Long,command:UUID,pid:AtomicInteger,ready:CountDownLatch):Future<com.fasterxml.jackson.databind.JsonNode> = pool.submit(Callable {
                db.dataSource!!.connection.use { connection ->
                    connection.autoCommit=false
                    val tx=JdbcTemplate(SingleConnectionDataSource(connection,true))
                    tx.execute("SET LOCAL lock_timeout='15s'")
                    pid.set(tx.queryForObject("SELECT pg_backend_pid()",Int::class.java)!!)
                    ready.countDown()
                    val result=project(tx,command,order,application)
                    connection.commit()
                    result
                }
            })
            fun awaitBlocked(pids:List<AtomicInteger>,ready:CountDownLatch) {
                assertTrue(ready.await(5,TimeUnit.SECONDS),"workers acquired database sessions")
                val deadline=System.nanoTime()+TimeUnit.SECONDS.toNanos(10)
                while(System.nanoTime()<deadline) {
                    val waiting=db.queryForObject("SELECT count(*) FROM pg_stat_activity WHERE pid IN (?,?) AND wait_event_type='Lock'",Int::class.java,pids[0].get(),pids[1].get())!!
                    if(waiting==2)return
                    Thread.sleep(20)
                }
                fail<Unit>("both database sessions must actually wait for the held authority lock")
            }
            listOf(true,false).forEach { sameCommand ->
                val order=historicalOutcome(db,scaffold=false)
                val application=application(db,order)
                db.dataSource!!.connection.use { blocker ->
                    blocker.autoCommit=false
                    val lock=JdbcTemplate(SingleConnectionDataSource(blocker,true))
                    lock.queryForObject("SELECT id FROM orders WHERE id=? FOR UPDATE",Long::class.java,order)
                    val pids=listOf(AtomicInteger(),AtomicInteger())
                    val ready=CountDownLatch(2)
                    val command=UUID.randomUUID()
                    val first=launch(order,application,command,pids[0],ready)
                    val second=launch(order,application,if(sameCommand)command else UUID.randomUUID(),pids[1],ready)
                    awaitBlocked(pids,ready)
                    blocker.commit()
                    val a=first.get(15,TimeUnit.SECONDS)
                    val b=second.get(15,TimeUnit.SECONDS)
                    assertEquals("APPLIED",a["receipt"]["outcome"].asText())
                    assertEquals(a["receipt"]["snapshot"],b["receipt"]["snapshot"])
                    if(sameCommand)assertEquals(a,b)
                }
                assertEquals(1,db.queryForObject("SELECT count(*) FROM loyalty_earning_projections WHERE order_id=?",Int::class.java,order))
                assertEquals(1,db.queryForObject("SELECT count(*) FROM loyalty_source_applications WHERE source_type='PAYMENT_ACCREDITATION' AND source_id=?",Int::class.java,order.toString()))
                assertEquals(if(sameCommand)1 else 2,db.queryForObject("SELECT count(*) FROM loyalty_projection_receipts WHERE order_id=?",Int::class.java,order))
                assertEquals(1L,db.queryForObject("SELECT revision FROM loyalty_wallets WHERE customer_id=(SELECT customer_id FROM orders WHERE id=?)",Long::class.java,order))
            }
            val firstOrder=historicalOutcome(db,scaffold=false)
            val customer=db.queryForObject("SELECT customer_id FROM orders WHERE id=?",Long::class.java,firstOrder)!!
            val secondOrder=historicalOutcome(db,scaffold=false,existingCustomer=customer)
            val firstApplication=application(db,firstOrder)
            val secondApplication=application(db,secondOrder)
            val wallet=db.queryForObject("INSERT INTO loyalty_wallets(customer_id) VALUES (?) RETURNING id",Long::class.java,customer)!!
            db.dataSource!!.connection.use { blocker ->
                blocker.autoCommit=false
                val lock=JdbcTemplate(SingleConnectionDataSource(blocker,true))
                lock.queryForObject("SELECT id FROM loyalty_wallets WHERE id=? FOR UPDATE",Long::class.java,wallet)
                val beforeWait=db.queryForObject("SELECT clock_timestamp()",Timestamp::class.java)!!.toInstant()
                val pids=listOf(AtomicInteger(),AtomicInteger())
                val ready=CountDownLatch(2)
                val first=launch(firstOrder,firstApplication,UUID.randomUUID(),pids[0],ready)
                val second=launch(secondOrder,secondApplication,UUID.randomUUID(),pids[1],ready)
                awaitBlocked(pids,ready)
                // Cross a DB second only after both sessions demonstrably wait.
                var released=db.queryForObject("SELECT clock_timestamp()",Timestamp::class.java)!!.toInstant()
                val deadline=System.nanoTime()+TimeUnit.SECONDS.toNanos(3)
                while(released.epochSecond<=beforeWait.epochSecond && System.nanoTime()<deadline) {
                    Thread.sleep(20)
                    released=db.queryForObject("SELECT clock_timestamp()",Timestamp::class.java)!!.toInstant()
                }
                assertTrue(released.epochSecond>beforeWait.epochSecond)
                blocker.commit()
                val results=listOf(first.get(15,TimeUnit.SECONDS),second.get(15,TimeUnit.SECONDS))
                assertEquals(listOf("0","1"),results.map { it["receipt"]["snapshot"]["walletEffect"]["beforeRevision"].asText() }.sorted())
                assertEquals(listOf("1","2"),results.map { it["receipt"]["snapshot"]["walletEffect"]["afterRevision"].asText() }.sorted())
                db.query("SELECT accepted_at,expires_at FROM loyalty_lots WHERE wallet_id=?",{rs,_ -> rs.getTimestamp("accepted_at").toInstant() to rs.getTimestamp("expires_at").toInstant()},wallet).forEach { (accepted,expires) ->
                    assertTrue(accepted.epochSecond>=released.epochSecond,"acceptance comes from the observation after lock release")
                    assertTrue(accepted.epochSecond>beforeWait.epochSecond,"pre-wait clock cannot authorize issuance")
                    assertEquals(accepted.plusSeconds(31536000),expires)
                }
            }
            assertEquals(2L,db.queryForObject("SELECT revision FROM loyalty_wallets WHERE id=?",Long::class.java,wallet))
            assertEquals(2,db.queryForObject("SELECT count(*) FROM loyalty_lots WHERE wallet_id=?",Int::class.java,wallet))
            assertEquals(2L,db.queryForObject("SELECT sum(free) FROM loyalty_lot_partitions WHERE wallet_id=?",Long::class.java,wallet))
            assertEquals(2L,db.queryForObject("SELECT sum(points) FROM loyalty_ledger WHERE wallet_id=? AND movement='EARN'",Long::class.java,wallet))
        } finally {
            pool.shutdownNow()
            assertTrue(pool.awaitTermination(20,TimeUnit.SECONDS),"all test workers stopped")
        }
    }

    private fun historicalOutcome(db: JdbcTemplate, zero: Boolean = false, commitAuthority: Boolean = true, operational: Boolean = false, scaffold:Boolean=true, unavailable:Boolean=false,
                                  sourceReference:String="recovery", existingCustomer:Long?=null, providerOrderId:String?=null): Long {
        val earning = if (zero) 0L else 100000L
        val classification = if (zero) "OUTLET" else "STANDARD"
        val customer=existingCustomer ?: db.queryForObject("INSERT INTO customers(email,password_hash,first_name,last_name) VALUES (?,'\$argon2id\$fixture','Recovery','Customer') RETURNING id",Long::class.java,"${UUID.randomUUID()}@example.test")!!
        val product=db.queryForObject("INSERT INTO products(name,slug,base_price) VALUES ('Recovery',?,1000) RETURNING id",Long::class.java,UUID.randomUUID().toString())!!
        val variant=db.queryForObject("INSERT INTO product_variants(product_id,sku,label) VALUES (?,?,'Recovery') RETURNING id",Long::class.java,product,UUID.randomUUID().toString())!!
        val profile=db.queryForObject("INSERT INTO catalog_loyalty_price_profiles(variant_id,revision,currency,gross_unit_minor,merchandise_unit_minor,excluded_tax_unit_minor,classification,evidence_kind,source_reference,admin_command_id,recorded_at) VALUES (?,1,'ARS',100000,100000,0,?,'MERCHANT_ACCOUNTANT_PROFILE',?,?,'2026-11-28T00:00:00Z') RETURNING id",Long::class.java,variant,classification,sourceReference,UUID.randomUUID())!!
        val key=UUID.randomUUID()
        val claim=db.queryForObject("INSERT INTO checkout_idempotency_claims(customer_id,checkout_idempotency_key,request_hash,checkout_snapshot) VALUES (?,?,?,'{}') RETURNING id",Long::class.java,customer,key,"a".repeat(64))!!
        var order=0L
        val witness=UUID.randomUUID()
        db.dataSource!!.connection.use { connection ->
            connection.autoCommit=false
            val tx=JdbcTemplate(SingleConnectionDataSource(connection,true))
            order=tx.queryForObject("INSERT INTO orders(order_number,checkout_claim_id,checkout_idempotency_key,checkout_request_hash,customer_id,buyer_snapshot,checkout_snapshot,subtotal,total) VALUES (?,?,?,?,?,'{}','{}',1000,1000) RETURNING id",Long::class.java,UUID.randomUUID().toString(),claim,key,"a".repeat(64),customer)!!
            val item=tx.queryForObject("INSERT INTO order_items(order_id,variant_id,product_snapshot,quantity,original_unit_price,effective_unit_price,subtotal) VALUES (?,?,'{}',1,1000,1000,1000) RETURNING id",Long::class.java,order,variant)!!
            val payment=tx.queryForObject("INSERT INTO payments(order_id,external_reference,amount,status) VALUES (?,?,1000,'APPROVED') RETURNING id",Long::class.java,order,UUID.randomUUID().toString())!!
            if(unavailable) {
                tx.update("INSERT INTO loyalty_order_snapshots(order_id,payment_id,cart_fingerprint,policy_version,availability,unavailable_reason,net_subtotal_minor,shipping_minor,total_minor,discount_minor,final_earning_minor,recorded_at) VALUES (?,?,?,'loyalty-policy-v1','UNAVAILABLE','MISSING_PROFILE',100000,0,100000,0,NULL,'2026-11-28T00:00:00Z')",order,payment,"b".repeat(64))
            } else {
                tx.update("INSERT INTO loyalty_order_snapshots(order_id,payment_id,cart_fingerprint,policy_version,availability,net_subtotal_minor,shipping_minor,total_minor,discount_minor,final_earning_minor,recorded_at) VALUES (?,?,?,'loyalty-policy-v1','AVAILABLE',100000,0,100000,0,?,'2026-11-28T00:00:00Z')",order,payment,"b".repeat(64),earning)
                tx.update("INSERT INTO loyalty_order_lines(order_id,order_item_id,cart_item_id,variant_id,profile_id,profile_revision,quantity,original_unit_minor,effective_unit_minor,gross_minor,merchandise_minor,excluded_tax_minor,eligible_minor,allocated_discount_minor,payable_minor,final_earning_minor,classification,existing_discount_state) VALUES (?,?,1,?,?,1,1,100000,100000,100000,100000,0,?,0,100000,?,?,'NONE')",order,item,variant,profile,earning,earning,classification)
            }
            val provider=providerOrderId ?: UUID.randomUUID().toString()
            val attempt=tx.queryForObject("INSERT INTO mp_checkout_attempts(order_id,payment_id,attempt_no,external_reference,idempotency_key,request_hash,amount,currency,snapshot,provider_order_id,state) VALUES (?,?,1,?,?,?,1000,'ARS','{}',?,'ACCREDITED') RETURNING id",Long::class.java,order,payment,UUID.randomUUID().toString(),UUID.randomUUID(),"c".repeat(64),provider)!!
            val inbox=tx.queryForObject("INSERT INTO mp_order_notification_inbox(raw_topic,query_data_id,provider_order_id_candidate,x_request_id,signature_version,signature_result,envelope_redacted,disposition) VALUES ('order',?,?,?,'v1','ACCEPTED','{}','PROCESSABLE') RETURNING id",Long::class.java,provider,provider,UUID.randomUUID().toString())!!
            val application=tx.queryForObject("INSERT INTO mp_order_commercial_applications(inbox_id,attempt_id,order_id,provider_order_id,transition,confirmed_amount,confirmed_currency,applied_at) VALUES (?,?,?,?,'PAYMENT_ACCREDITED',1000,'ARS','2026-11-28T00:00:00.500Z') RETURNING id",Long::class.java,inbox,attempt,order,provider)!!
            if(scaffold) {
                tx.update("INSERT INTO loyalty_terminal_authority_witnesses(id,authority,application_id,order_id,customer_id,payment_id,attempt_id,inbox_id,provider_order_id,transition,currency,order_total_minor,confirmed_paid_minor,applied_at,observed_at,evidence_hash) VALUES (?,'ACCREDITED',?,?,?,?,?,?,?,'PAYMENT_ACCREDITED','ARS',100000,100000,'2026-11-28T00:00:00.500Z','2026-11-28T00:00:00.750Z',?)",witness,application,order,customer,payment,attempt,inbox,provider,"d".repeat(64))
                tx.update("INSERT INTO loyalty_terminal_authority_attempts(witness_id,order_id,attempt_id,payment_id) VALUES (?,?,?,?)",witness,order,attempt,payment)
            }
            if (commitAuthority) connection.commit()
        }
        // This is an immutable structural plan, not V41 issuance. E2 owns ledger/recovery closure.
        val kind=if (zero) "ZERO_ELIGIBLE_EARNING" else "CREDITED"
        val points=if (zero) 0L else 1L
        fun outcome(recovery:Long=points,issued:Long=0,expiry:String?=if (zero) null else "2027-11-28T00:00:00Z")=db.update("INSERT INTO loyalty_accredited_earning_outcomes(order_id,policy_version,authority_witness_id,snapshot_revision,final_snapshot_hash,outcome,reason,earning_minor,points,recovery_applied,new_lot_issued,accepted_at,expires_at,recorded_at) VALUES (?,'loyalty-policy-v1',?,0,?,?,?,?,?,?,?,?::timestamptz,?::timestamptz,'2026-11-28T00:00:00Z')",order,witness,"e".repeat(64),kind,kind,earning,points,recovery,issued,if (zero) null else "2026-11-28T00:00:00Z",expiry)
        if(scaffold) outcome(recovery=if (operational) 0 else points, issued=if (operational) points else 0)
        return order
    }
}
