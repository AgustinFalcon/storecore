package com.storecore.schema

import com.fasterxml.jackson.databind.ObjectMapper
import org.flywaydb.core.Flyway
import org.junit.jupiter.api.Assertions.assertEquals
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
 * PCC-015E3-T4. The published V51 body still raises 0A000. These assertions
 * require the forward V52 writer: null arguments are 22023, accredited and
 * verified-unpaid settlement are atomic, and runtime keeps no EXECUTE.
 */
class LoyaltyTerminalSettleWriterTest {
    private val json = ObjectMapper()

    private class Bound(val order: Long, val payment: Long, val reservation: UUID, val wallet: Long, val lot: Long, val customer: Long)

    @Test fun `V52 settles a bound order atomically and leaves the stub signature ungranted`() {
        PostgreSQLContainer<Nothing>("postgres:16-alpine").use { pg ->
            pg.start()
            val db = JdbcTemplate(DriverManagerDataSource(pg.jdbcUrl, pg.username, pg.password))
            val flyway = Flyway.configure().dataSource(pg.jdbcUrl, pg.username, pg.password).locations("classpath:db/migration").load()
            assertEquals("52", flyway.migrate().targetSchemaVersion.toString())
            assertEquals(1, db.queryForObject("SELECT count(*) FROM pg_proc p JOIN pg_namespace n ON n.oid=p.pronamespace WHERE n.nspname='public' AND p.proname='loyalty_terminal_settle'", Int::class.java))
            assertEquals("{\"search_path=pg_catalog, pg_temp\"}", db.queryForObject("SELECT proconfig::text FROM pg_proc WHERE oid='public.loyalty_terminal_settle(uuid,bigint)'::regprocedure", String::class.java))
            assertEquals(false, db.queryForObject("SELECT has_function_privilege('storecore_runtime','public.loyalty_terminal_settle(uuid,bigint)','EXECUTE')", Boolean::class.java))

            db.dataSource!!.connection.use { connection -> connection.createStatement().use { statement ->
                statement.execute("SET ROLE storecore_runtime")
                assertEquals("42501", assertThrows(SQLException::class.java) { statement.execute("SELECT public.loyalty_terminal_settle(NULL,NULL)") }.sqlState)
                statement.execute("RESET ROLE")
                statement.execute("SET ROLE storecore_migrator")
                assertEquals("22023", assertThrows(SQLException::class.java) { statement.execute("SELECT public.loyalty_terminal_settle(NULL,NULL)") }.sqlState)
            } }

            val accredited = bound(db)
            val accreditedAttempt = authority(db, accredited, "ACCREDITED", "PAYMENT_ACCREDITED", "89410.03")
            db.update("UPDATE payments SET status='APPROVED' WHERE id=?", accredited.payment)
            val command = UUID.randomUUID()
            val settled = call(db, command, accredited.order)
            assertEquals("RECORDED", settled["result"].asText())
            assertEquals("APPLIED", settled["receipt"]["outcome"].asText())
            assertEquals(200, settled["receipt"]["originalHttpStatus"].asInt())
            assertEquals("COMMITTED", settled["receipt"]["snapshot"]["reservationState"].asText())
            assertEquals("CREDITED", settled["receipt"]["snapshot"]["earningOutcome"].asText())
            assertEquals(call(db, command, accredited.order), settled)
            assertEquals("IDEMPOTENCY_CONFLICT", call(db, command, bound(db).order)["result"].asText())
            assertEquals("COMMITTED", db.queryForObject("SELECT state FROM loyalty_reservation_states WHERE reservation_id=?", String::class.java, accredited.reservation))
            assertEquals(2, db.queryForObject("SELECT revision FROM loyalty_reservation_states WHERE reservation_id=?", Int::class.java, accredited.reservation))
            assertEquals(600L, db.queryForObject("SELECT redeemed FROM loyalty_lot_partitions WHERE lot_id=?", Long::class.java, accredited.lot))
            assertEquals(0L, db.queryForObject("SELECT held FROM loyalty_lot_partitions WHERE lot_id=?", Long::class.java, accredited.lot))
            assertEquals(400L, db.queryForObject("SELECT free FROM loyalty_lot_partitions WHERE lot_id=?", Long::class.java, accredited.lot))
            assertEquals(1L, db.queryForObject("SELECT revision FROM loyalty_wallets WHERE id=?", Long::class.java, accredited.wallet))
            assertEquals(74L, db.queryForObject("SELECT points FROM loyalty_accredited_earning_outcomes WHERE order_id=?", Long::class.java, accredited.order))
            assertEquals("CREDITED", db.queryForObject("SELECT outcome FROM loyalty_accredited_earning_outcomes WHERE order_id=?", String::class.java, accredited.order))
            assertEquals(1, db.queryForObject("SELECT count(*) FROM loyalty_settlement_receipts WHERE order_id=?", Int::class.java, accredited.order))
            assertEquals(1, db.queryForObject("SELECT count(*) FROM loyalty_settlement_audit WHERE order_id=?", Int::class.java, accredited.order))
            assertEquals(0, db.queryForObject("SELECT count(*) FROM loyalty_unpaid_retry_fences WHERE order_id=?", Int::class.java, accredited.order))
            assertTrue(accreditedAttempt > 0)

            val released = bound(db)
            authority(db, released, "TERMINAL_UNPAID_VERIFIED", "PAYMENT_CANCELLED", "0")
            val releaseCommand = UUID.randomUUID()
            val release = call(db, releaseCommand, released.order)
            assertEquals("RELEASED", release["receipt"]["snapshot"]["reservationState"].asText())
            assertEquals("RELEASED", db.queryForObject("SELECT state FROM loyalty_reservation_states WHERE reservation_id=?", String::class.java, released.reservation))
            assertEquals(1000L, db.queryForObject("SELECT free FROM loyalty_lot_partitions WHERE lot_id=?", Long::class.java, released.lot))
            assertEquals(0L, db.queryForObject("SELECT held FROM loyalty_lot_partitions WHERE lot_id=?", Long::class.java, released.lot))
            assertEquals(1L, db.queryForObject("SELECT revision FROM loyalty_wallets WHERE id=?", Long::class.java, released.wallet))
            assertEquals(1, db.queryForObject("SELECT count(*) FROM loyalty_unpaid_retry_fences WHERE order_id=? AND reservation_id=?", Int::class.java, released.order, released.reservation))
            assertEquals(0, db.queryForObject("SELECT count(*) FROM loyalty_accredited_earning_outcomes WHERE order_id=?", Int::class.java, released.order))
            assertEquals("PENDING", db.queryForObject("SELECT status FROM payments WHERE id=?", String::class.java, released.payment))

            val pending = bound(db)
            authority(db, pending, "CREATED", "PAYMENT_CANCELLED", "0")
            val pendingCommand = UUID.randomUUID()
            val pendingResult = call(db, pendingCommand, pending.order)
            assertEquals(409, pendingResult["receipt"]["originalHttpStatus"].asInt())
            assertEquals("RECONCILIATION_REQUIRED", db.queryForObject("SELECT state FROM loyalty_reservation_states WHERE reservation_id=?", String::class.java, pending.reservation))
            assertEquals(0L, db.queryForObject("SELECT revision FROM loyalty_wallets WHERE id=?", Long::class.java, pending.wallet))
            assertEquals(600L, db.queryForObject("SELECT held FROM loyalty_lot_partitions WHERE lot_id=?", Long::class.java, pending.lot))
            assertEquals("OPEN", db.queryForObject("SELECT e.state FROM loyalty_reconciliation_case_events e JOIN loyalty_reconciliation_cases c ON c.id=e.case_id WHERE c.order_id=?", String::class.java, pending.order))
            val recheck = call(db, UUID.randomUUID(), pending.order)
            assertEquals("UNCHANGED", recheck["receipt"]["snapshot"]["effect"].asText())
            assertEquals(1, db.queryForObject("SELECT count(*) FROM loyalty_reservation_history WHERE reservation_id=? AND revision=2", Int::class.java, pending.reservation))
            assertEquals(0L, db.queryForObject("SELECT revision FROM loyalty_wallets WHERE id=?", Long::class.java, pending.wallet))

            val reversed = bound(db)
            val reversedAttempt = authority(db, reversed, "ACCREDITED", "PAYMENT_ACCREDITED", "89410.03")
            db.update("UPDATE payments SET status='REFUNDED' WHERE id=?", reversed.payment)
            db.update("INSERT INTO mp_order_reversal_cases(attempt_id,provider_order_id,kind,review_status,evidence_redacted) SELECT id,provider_order_id,'REFUND_PARTIAL','OPEN','{}'::jsonb FROM mp_checkout_attempts WHERE id=?", reversedAttempt)
            val withheld = call(db, UUID.randomUUID(), reversed.order)
            assertEquals("REVERSAL_WITHHELD", withheld["receipt"]["snapshot"]["reason"].asText())
            assertEquals("RECONCILIATION_REQUIRED", db.queryForObject("SELECT state FROM loyalty_reservation_states WHERE reservation_id=?", String::class.java, reversed.reservation))
            assertEquals(600L, db.queryForObject("SELECT held FROM loyalty_lot_partitions WHERE lot_id=?", Long::class.java, reversed.lot))
            assertEquals(0, db.queryForObject("SELECT count(*) FROM loyalty_accredited_earning_outcomes WHERE order_id=?", Int::class.java, reversed.order))
            assertEquals("REFUNDED", db.queryForObject("SELECT status FROM payments WHERE id=?", String::class.java, reversed.payment))

            db.dataSource!!.connection.use { connection ->
                connection.autoCommit = false
                val tx = JdbcTemplate(SingleConnectionDataSource(connection, true))
                tx.execute("SET LOCAL session_replication_role='replica'")
                val provider = UUID.randomUUID().toString()
                val lateAttempt = tx.queryForObject("INSERT INTO mp_checkout_attempts(order_id,payment_id,attempt_no,external_reference,idempotency_key,request_hash,amount,currency,snapshot,provider_order_id,state) VALUES (?,?,2,?,?,?,89410.03,'ARS','{}',?,'ACCREDITED') RETURNING id", Long::class.java, released.order, released.payment, UUID.randomUUID().toString(), UUID.randomUUID(), "c".repeat(64), provider)!!
                val inbox = tx.queryForObject("INSERT INTO mp_order_notification_inbox(raw_topic,query_data_id,provider_order_id_candidate,x_request_id,signature_version,signature_result,envelope_redacted,disposition) VALUES ('order',?,?,?,'v1','ACCEPTED','{}','PROCESSABLE') RETURNING id", Long::class.java, provider, provider, UUID.randomUUID().toString())!!
                tx.update("INSERT INTO mp_order_commercial_applications(inbox_id,attempt_id,order_id,provider_order_id,transition,confirmed_amount,confirmed_currency,applied_at) VALUES (?,?,?,?,'PAYMENT_ACCREDITED',89410.03,'ARS','2026-11-28T00:00:00Z')", inbox, lateAttempt, released.order, provider)
                tx.execute("SET LOCAL session_replication_role='origin'")
                val blocked = json.readTree(tx.queryForObject("SELECT public.loyalty_terminal_settle(?,?)::text", String::class.java, UUID.randomUUID(), released.order))
                assertEquals("BLOCKED_CONFLICT", blocked["receipt"]["snapshot"]["effect"].asText())
                connection.commit()
            }
            assertEquals("RELEASED", db.queryForObject("SELECT state FROM loyalty_reservation_states WHERE reservation_id=?", String::class.java, released.reservation))
            assertEquals(0L, db.queryForObject("SELECT redeemed FROM loyalty_lot_partitions WHERE lot_id=?", Long::class.java, released.lot))
            assertEquals(0, db.queryForObject("SELECT count(*) FROM loyalty_accredited_earning_outcomes WHERE order_id=?", Int::class.java, released.order))
            assertEquals("PENDING", db.queryForObject("SELECT status FROM payments WHERE id=?", String::class.java, released.payment))
            assertEquals("BLOCKED_CONFLICT", db.queryForObject("SELECT e.state FROM loyalty_reconciliation_case_events e JOIN loyalty_reconciliation_cases c ON c.id=e.case_id WHERE c.order_id=? AND c.reason='LATE_ACCREDITATION_AFTER_RELEASE'", String::class.java, released.order))

            val expiring = bound(db, "2025-11-20T00:00:00Z", "2026-11-19T00:00:00Z", "2026-11-19T00:01:00Z", "2026-11-19T00:15:00Z")
            authority(db, expiring, "ACCREDITED", "PAYMENT_ACCREDITED", "89410.03")
            db.update("UPDATE payments SET status='APPROVED' WHERE id=?", expiring.payment)
            call(db, UUID.randomUUID(), expiring.order)
            assertEquals(400L, db.queryForObject("SELECT expired FROM loyalty_lot_partitions WHERE lot_id=?", Long::class.java, expiring.lot))
            assertEquals(600L, db.queryForObject("SELECT redeemed FROM loyalty_lot_partitions WHERE lot_id=?", Long::class.java, expiring.lot))
            assertEquals(0L, db.queryForObject("SELECT free FROM loyalty_lot_partitions WHERE lot_id=?", Long::class.java, expiring.lot))

            db.dataSource!!.connection.use { connection ->
                connection.autoCommit = false
                val tx = JdbcTemplate(SingleConnectionDataSource(connection, true))
                tx.execute("ALTER TABLE module_configurations DISABLE TRIGGER USER")
                tx.update("UPDATE module_configurations SET config='{\"closed\":true}'::jsonb WHERE module_code='LOYALTY'")
                assertEquals("ADMISSION_DENIED", json.readTree(tx.queryForObject("SELECT public.loyalty_terminal_settle(?,?)::text", String::class.java, UUID.randomUUID(), accredited.order))["result"].asText())
                connection.rollback()
            }

            val locked = bound(db)
            authority(db, locked, "ACCREDITED", "PAYMENT_ACCREDITED", "89410.03")
            db.update("UPDATE payments SET status='APPROVED' WHERE id=?", locked.payment)
            db.dataSource!!.connection.use { holder ->
                holder.autoCommit = false
                holder.createStatement().use { it.execute("SELECT id FROM orders WHERE id=${locked.order} FOR UPDATE") }
                try {
                    db.dataSource!!.connection.use { waiter ->
                        waiter.autoCommit = false
                        waiter.createStatement().use { statement ->
                            statement.execute("SET ROLE storecore_migrator")
                            statement.execute("SET LOCAL lock_timeout='300ms'")
                            assertEquals("55P03", assertThrows(SQLException::class.java) {
                                statement.execute("SELECT public.loyalty_terminal_settle('${UUID.randomUUID()}',${locked.order})")
                            }.sqlState)
                        }
                        waiter.rollback()
                    }
                } finally { holder.rollback() }
            }
            assertEquals("PAYMENT_PENDING", db.queryForObject("SELECT state FROM loyalty_reservation_states WHERE reservation_id=?", String::class.java, locked.reservation))
        }
    }

    private fun call(db: JdbcTemplate, command: UUID, order: Long) =
        json.readTree(db.queryForObject("SELECT public.loyalty_terminal_settle(?,?)::text", String::class.java, command, order))

    private fun authority(db: JdbcTemplate, bound: Bound, state: String, transition: String, amount: String): Long {
        val provider = UUID.randomUUID().toString()
        val attempt = db.queryForObject("INSERT INTO mp_checkout_attempts(order_id,payment_id,attempt_no,external_reference,idempotency_key,request_hash,amount,currency,snapshot,provider_order_id,state) VALUES (?,?,1,?,?,?,89410.03,'ARS','{}',?,?) RETURNING id", Long::class.java, bound.order, bound.payment, UUID.randomUUID().toString(), UUID.randomUUID(), "c".repeat(64), provider, state)!!
        val inbox = db.queryForObject("INSERT INTO mp_order_notification_inbox(raw_topic,query_data_id,provider_order_id_candidate,x_request_id,signature_version,signature_result,envelope_redacted,disposition) VALUES ('order',?,?,?,'v1','ACCEPTED','{}','PROCESSABLE') RETURNING id", Long::class.java, provider, provider, UUID.randomUUID().toString())!!
        db.update("INSERT INTO mp_order_commercial_applications(inbox_id,attempt_id,order_id,provider_order_id,transition,confirmed_amount,confirmed_currency,applied_at) VALUES (?,?,?,?,?,?,'ARS','2026-11-28T00:00:00Z')", inbox, attempt, bound.order, provider, transition, amount.toBigDecimal())
        return attempt
    }

    private fun bound(db: JdbcTemplate, issuedAt: String = "2026-11-26T00:00:00Z", quotedAt: String = "2026-11-26T00:00:00Z", boundAt: String = "2026-11-26T00:01:00Z", quoteExpiresAt: String = "2026-11-26T00:15:00Z"): Bound {
        val product = db.queryForObject("INSERT INTO products(name,slug,base_price) VALUES ('Settle',?,30000.01) RETURNING id", Long::class.java, UUID.randomUUID().toString())!!
        val variant = db.queryForObject("INSERT INTO product_variants(product_id,sku,label) VALUES (?,?,'Settle') RETURNING id", Long::class.java, product, UUID.randomUUID().toString())!!
        var profile = 0L
        (1..3).forEach { revision ->
            profile = db.queryForObject("INSERT INTO catalog_loyalty_price_profiles(variant_id,revision,currency,gross_unit_minor,merchandise_unit_minor,excluded_tax_unit_minor,classification,evidence_kind,source_reference,admin_command_id,recorded_at) VALUES (?,?,'ARS',3000001,2500001,500000,'STANDARD','MERCHANT_ACCOUNTANT_PROFILE','settle',?,'2026-11-26T00:00:00Z') RETURNING id", Long::class.java, variant, revision, UUID.randomUUID())!!
        }
        var result: Bound? = null
        db.dataSource!!.connection.use { connection ->
            connection.autoCommit = false
            val tx = JdbcTemplate(SingleConnectionDataSource(connection, true))
            val customer = tx.queryForObject("INSERT INTO customers(email,password_hash,first_name,last_name) VALUES (?,?,'Reservation','Fixture') RETURNING id", Long::class.java, "${UUID.randomUUID()}@example.test", "${'$'}argon2id${'$'}fixture")!!
            val wallet = tx.queryForObject("INSERT INTO loyalty_wallets(customer_id) VALUES (?) RETURNING id", Long::class.java, customer)!!
            val source = UUID.randomUUID()
            tx.update("INSERT INTO loyalty_source_applications(id,wallet_id,source_type,source_id,policy_version,points,accepted_at) VALUES (?,?,'ADMIN_ADJUSTMENT',?,'loyalty-policy-v1',1000,?::timestamptz)", source, wallet, source.toString(), issuedAt)
            val ledger = tx.queryForObject("INSERT INTO loyalty_ledger(wallet_id,source_application_id,movement,direction,points,recorded_at) VALUES (?,?,'MANUAL_ADJUSTMENT','CREDIT',1000,?::timestamptz) RETURNING id", Long::class.java, wallet, source, issuedAt)!!
            val lot = tx.queryForObject("INSERT INTO loyalty_lots(wallet_id,ledger_id,issued,accepted_at,expires_at) VALUES (?,?,1000,?::timestamptz,?::timestamptz+interval '31536000 seconds') RETURNING id", Long::class.java, wallet, ledger, issuedAt, issuedAt)!!
            tx.update("INSERT INTO loyalty_lot_partitions(lot_id,wallet_id,issued,free,held,redeemed,expired,reversed) VALUES (?,?,1000,1000,0,0,0,0)", lot, wallet)
            tx.update("INSERT INTO loyalty_allocation_events(id,wallet_id,lot_id,ledger_id,kind,points,recorded_at) VALUES (?,?,?,?,'ISSUE',1000,?::timestamptz)", UUID.randomUUID(), wallet, lot, ledger, issuedAt)
            val reservation = UUID.randomUUID()
            tx.update("INSERT INTO loyalty_reservations(id,wallet_id,cart_fingerprint,cart_revision,wallet_revision,points,created_at,expires_at) VALUES (?,?,?,0,0,600,?::timestamptz,?::timestamptz)", reservation, wallet, "a".repeat(64), quotedAt, quoteExpiresAt)
            tx.update("INSERT INTO loyalty_reservation_allocations(reservation_id,wallet_id,lot_id,ordinal,points) VALUES (?,?,?,1,600)", reservation, wallet, lot)
            tx.update("INSERT INTO loyalty_reservation_states(reservation_id,wallet_id,state,revision) VALUES (?,?,'QUOTED',0)", reservation, wallet)
            tx.update("INSERT INTO loyalty_reservation_history(reservation_id,wallet_id,revision,from_state,to_state,recorded_at) VALUES (?,?,0,NULL,'QUOTED',?::timestamptz)", reservation, wallet, quotedAt)
            tx.update("UPDATE loyalty_lot_partitions SET free=free-600,held=held+600 WHERE lot_id=?", lot)
            tx.update("INSERT INTO loyalty_quote_snapshots VALUES (?,? ,?,'loyalty-policy-v1',0,1,600,60000)", reservation, "a".repeat(64), "b".repeat(64))
            tx.update("INSERT INTO loyalty_quote_lines VALUES (?,1,?,?,3,3,3000001,3000001,9000003,7500003,1500000,7500003,'STANDARD','NONE')", reservation, variant, profile)
            val key = UUID.randomUUID()
            val claim = tx.queryForObject("INSERT INTO checkout_idempotency_claims(customer_id,checkout_idempotency_key,request_hash,checkout_snapshot) VALUES (?,? ,?,'{}') RETURNING id", Long::class.java, customer, key, "c".repeat(64))!!
            val order = tx.queryForObject("INSERT INTO orders(order_number,checkout_claim_id,checkout_idempotency_key,checkout_request_hash,customer_id,buyer_snapshot,checkout_snapshot,subtotal,shipping_cost,total) VALUES (?,?,?,?,?,'{}','{}',89400.03,10,89410.03) RETURNING id", Long::class.java, UUID.randomUUID().toString(), claim, key, "c".repeat(64), customer)!!
            val item = tx.queryForObject("INSERT INTO order_items(order_id,variant_id,product_snapshot,quantity,original_unit_price,effective_unit_price,subtotal) VALUES (?,?,'{\"sku\":\"EVIDENCE\"}',3,30000.01,30000.01,90000.03) RETURNING id", Long::class.java, order, variant)!!
            val payment = tx.queryForObject("INSERT INTO payments(order_id,external_reference,amount) VALUES (?,?,89410.03) RETURNING id", Long::class.java, order, UUID.randomUUID().toString())!!
            tx.update("INSERT INTO loyalty_order_snapshots VALUES (?,? ,?,'loyalty-policy-v1','AVAILABLE',NULL,?,? ,8940003,1000,8941003,60000,7440003,?::timestamptz,0,0)", order, payment, "a".repeat(64), reservation, "b".repeat(64), boundAt)
            tx.update("INSERT INTO loyalty_order_lines VALUES (?,?,?,?,?,3,3,3000001,3000001,9000003,7500003,1500000,7500003,60000,8940003,7440003,'STANDARD','NONE')", order, item, 1, variant, profile)
            tx.update("INSERT INTO loyalty_checkout_bindings VALUES (?,?,?,?::timestamptz)", reservation, order, payment, boundAt)
            tx.update("UPDATE loyalty_reservation_states SET state='PAYMENT_PENDING',revision=1 WHERE reservation_id=?", reservation)
            tx.update("INSERT INTO loyalty_reservation_history(reservation_id,wallet_id,revision,from_state,to_state,recorded_at) SELECT id,wallet_id,1,'QUOTED','PAYMENT_PENDING',?::timestamptz FROM loyalty_reservations WHERE id=?", boundAt, reservation)
            connection.commit()
            result = Bound(order, payment, reservation, wallet, lot, customer)
        }
        return result!!
    }
}
