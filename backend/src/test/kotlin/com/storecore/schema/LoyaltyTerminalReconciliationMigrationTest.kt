package com.storecore.schema

import org.flywaydb.core.Flyway
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.springframework.dao.DataAccessException
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.jdbc.datasource.DriverManagerDataSource
import org.springframework.jdbc.datasource.SingleConnectionDataSource
import org.testcontainers.containers.PostgreSQLContainer
import java.sql.SQLException
import java.util.UUID

/**
 * PCC-015E3 V53/V54. Each defect is proven on its published predecessor.
 * The V49 stub and the V52 inert v1 body stay untouched, and E2 stays unactivated.
 */
class LoyaltyTerminalReconciliationMigrationTest {
    private class Bound(val order: Long, val payment: Long, val reservation: UUID, val wallet: Long, val lot: Long, val customer: Long)
    private enum class TerminalAuthority(val wire: String, val confirmedPaidMinor: Long) {
        ACCREDITED("ACCREDITED", 8941003),
        VERIFIED_UNPAID("VERIFIED_UNPAID", 0),
    }

    @Test fun `V53 labels V51 scaffolds and closes the remaining reconciliation gaps`() {
        PostgreSQLContainer<Nothing>("postgres:16-alpine").use { pg ->
            pg.start()
            val db = JdbcTemplate(DriverManagerDataSource(pg.jdbcUrl, pg.username, pg.password))
            fun migration(target: String? = null): Flyway {
                val configuration = Flyway.configure().dataSource(pg.jdbcUrl, pg.username, pg.password).locations("classpath:db/migration")
                if (target != null) configuration.target(target)
                return configuration.load()
            }
            assertEquals("52", migration("52").migrate().targetSchemaVersion.toString())
            assertEquals(0, columns(db))
            val open = bound(db)
            assertEquals("ok", fenceBeforeHistory(db, open))
            val paid = bound(db)
            release(db, paid)
            db.update("UPDATE payments SET status='APPROVED' WHERE id=?", paid.payment)
            assertEquals(1, fence(db, paid, unpaidApplication(db, paid)))
            assertEquals(1, accreditationSource(db))
            val witnessed = bound(db)
            witness(db, witnessed, unpaidApplication(db, witnessed), FRACTIONAL)
            assertEquals("23514", sqlState { redeem(db, witnessed, FRACTIONAL) })
            val expiring = bound(db)
            witness(db, expiring, unpaidApplication(db, expiring), EXPIRES)
            assertEquals("23514", sqlState { expire(db, expiring, EXPIRES, expiring.reservation, expiring.lot) })

            assertEquals("53", migration("53").migrate().targetSchemaVersion.toString())
            assertEquals(4, columns(db))
            assertEquals("23514", sqlState { markOperational(db) })
            assertTrue(scaffoldDefault(db).contains("V51_SCAFFOLD"))
            val blocked = bound(db)
            assertEquals("23514", fenceBeforeHistory(db, blocked))
            release(db, blocked)
            db.update("UPDATE payments SET status='APPROVED' WHERE id=?", blocked.payment)
            assertEquals("23514", sqlState { fence(db, blocked, unpaidApplication(db, blocked)) })
            val ready = bound(db)
            release(db, ready)
            assertEquals(1, fence(db, ready, unpaidApplication(db, ready)))
            assertEquals("23514", sqlState { accreditationSource(db) })
            val correlated = bound(db)
            witness(db, correlated, unpaidApplication(db, correlated), FRACTIONAL)
            assertEquals("23514", sqlState { redeem(db, correlated, "2026-11-28T00:00:01.500Z") })
            assertTrue(redeem(db, correlated, FRACTIONAL) > 0)
            val due = bound(db)
            witness(db, due, unpaidApplication(db, due), EXPIRES)
            assertEquals("23514", sqlState { expire(db, due, EXPIRES, UUID.randomUUID(), due.lot) })
            val other = extraLot(db, due)
            val borrowed = assertThrows(DataAccessException::class.java) { expire(db, due, EXPIRES, due.reservation, other) }
            assertEquals("23514", (borrowed.mostSpecificCause as SQLException).sqlState)
            assertTrue(borrowed.mostSpecificCause.message!!.contains("fractional"))
            assertTrue(expire(db, due, EXPIRES, due.reservation, due.lot) > 0)

            // Published V53 accepted an unpaid witness for REDEEM and required
            // every fractional EXPIRE lot to be a reservation allocation.
            migration("54").migrate()
            assertEquals("54", db.queryForObject("SELECT max(version::int)::text FROM flyway_schema_history WHERE success", String::class.java))
            val unpaidRedeem = bound(db)
            terminalWitness(db, unpaidRedeem, unpaidApplication(db, unpaidRedeem), TerminalAuthority.VERIFIED_UNPAID, FRACTIONAL)
            assertEquals("23514", sqlState { redeem(db, unpaidRedeem, FRACTIONAL) })
            val wholeSecondUnpaidRedeem = bound(db)
            terminalWitness(db, wholeSecondUnpaidRedeem, unpaidApplication(db, wholeSecondUnpaidRedeem), TerminalAuthority.VERIFIED_UNPAID, WHOLE_SECOND)
            assertEquals("23514", sqlState { redeem(db, wholeSecondUnpaidRedeem, WHOLE_SECOND) })
            val accreditedRedeem = bound(db)
            terminalWitness(db, accreditedRedeem, accreditedApplication(db, accreditedRedeem), TerminalAuthority.ACCREDITED, FRACTIONAL)
            assertTrue(redeem(db, accreditedRedeem, FRACTIONAL) > 0)
            val accreditedExpiry = bound(db)
            terminalWitness(db, accreditedExpiry, accreditedApplication(db, accreditedExpiry), TerminalAuthority.ACCREDITED, EXPIRES)
            val dueFreeLot = extraLot(db, accreditedExpiry)
            assertTrue(expireFree(db, accreditedExpiry, EXPIRES, dueFreeLot) > 0)
            val futureExpiry = bound(db)
            terminalWitness(db, futureExpiry, accreditedApplication(db, futureExpiry), TerminalAuthority.ACCREDITED, EXPIRES)
            val futureFreeLot = extraLot(db, futureExpiry, "2027-11-26T00:00:00Z")
            assertEquals("23514", sqlState { expireFree(db, futureExpiry, EXPIRES, futureFreeLot) })
            val foreignExpiry = bound(db)
            terminalWitness(db, foreignExpiry, accreditedApplication(db, foreignExpiry), TerminalAuthority.ACCREDITED, EXPIRES)
            val foreign = bound(db)
            assertEquals("23514", sqlState { expireFree(db, foreignExpiry, EXPIRES, foreign.lot) })
            val borrowedAuthority = bound(db)
            terminalWitness(db, borrowedAuthority, accreditedApplication(db, borrowedAuthority), TerminalAuthority.ACCREDITED, EXPIRES)
            val foreignWallet = bound(db)
            assertEquals("23514", sqlState { expireWithBorrowedAuthority(db, borrowedAuthority, foreignWallet, EXPIRES) })
            val unpaidExpiry = bound(db)
            terminalWitness(db, unpaidExpiry, unpaidApplication(db, unpaidExpiry), TerminalAuthority.VERIFIED_UNPAID, EXPIRES)
            assertTrue(expire(db, unpaidExpiry, EXPIRES, unpaidExpiry.reservation, unpaidExpiry.lot) > 0)
            assertEquals("55", migration("55").migrate().targetSchemaVersion.toString())
            dormant(db)
            migration("55").validate()
            assertEquals("57", migration().migrate().targetSchemaVersion.toString())
            assertTrue(db.queryForObject("SELECT prosrc FROM pg_proc WHERE oid='public.loyalty_terminal_settle(uuid,bigint)'::regprocedure", String::class.java)!!
                .contains("LOYALTY_TERMINAL_SETTLEMENT_NOT_ACTIVATED"))
            assertFalse(db.queryForObject("SELECT has_function_privilege('storecore_runtime','public.loyalty_terminal_settle_v1(jsonb)','EXECUTE')", Boolean::class.java)!!)
            migration().validate()
        }
    }

    private fun columns(db: JdbcTemplate) = db.queryForObject(
        "SELECT count(*) FROM information_schema.columns WHERE table_schema='public' AND column_name='contract_generation' AND table_name IN ('loyalty_settlement_receipts','loyalty_settlement_audit','loyalty_reconciliation_cases','loyalty_reconciliation_case_events')",
        Int::class.java,
    )!!

    private fun scaffoldDefault(db: JdbcTemplate) = db.queryForObject(
        "SELECT column_default FROM information_schema.columns WHERE table_schema='public' AND table_name='loyalty_settlement_receipts' AND column_name='contract_generation'",
        String::class.java,
    )!!

    private fun markOperational(db: JdbcTemplate) = inTx(db) { tx ->
        tx.execute("SET LOCAL session_replication_role='replica'")
        tx.update(
            "INSERT INTO loyalty_settlement_receipts(command_id,order_id,reservation_id,snapshot,recorded_at,contract_generation) VALUES (?,1,?,'{\"snapshotType\":\"TERMINAL_SETTLEMENT\",\"schemaVersion\":1}'::jsonb,'2026-11-28T00:00:00Z','OPERATIONAL')",
            UUID.randomUUID(), UUID.randomUUID(),
        )
    }

    private fun fenceBeforeHistory(db: JdbcTemplate, bound: Bound): String {
        val application = unpaidApplication(db, bound)
        db.dataSource!!.connection.use { connection ->
            connection.autoCommit = false
            val tx = JdbcTemplate(SingleConnectionDataSource(connection, true))
            try {
                tx.update("UPDATE loyalty_reservation_states SET state='RELEASED',revision=2 WHERE reservation_id=?", bound.reservation)
                tx.update("INSERT INTO loyalty_unpaid_retry_fences(order_id,reservation_id,application_id) VALUES (?,?,?)", bound.order, bound.reservation, application)
                tx.update("INSERT INTO loyalty_reservation_history(reservation_id,wallet_id,revision,from_state,to_state,recorded_at) VALUES (?,?,2,'PAYMENT_PENDING','RELEASED','2026-11-28T00:00:00Z')", bound.reservation, bound.wallet)
                tx.update("UPDATE loyalty_lot_partitions SET free=free+600,held=held-600 WHERE lot_id=?", bound.lot)
                connection.commit()
                return "ok"
            } catch (error: DataAccessException) {
                connection.rollback()
                var cause: Throwable? = error
                while (cause != null && cause !is SQLException) cause = cause.cause
                return (cause as SQLException).sqlState
            }
        }
    }

    private fun unpaidApplication(db: JdbcTemplate, bound: Bound): Long {
        val provider = UUID.randomUUID().toString()
        val attempt = db.queryForObject(
            "INSERT INTO mp_checkout_attempts(order_id,payment_id,attempt_no,external_reference,idempotency_key,request_hash,amount,currency,snapshot,provider_order_id,state) VALUES (?,?,(SELECT coalesce(max(attempt_no),0)+1 FROM mp_checkout_attempts WHERE order_id=?),?,?,?,89410.03,'ARS','{}',?,'TERMINAL_UNPAID_VERIFIED') RETURNING id",
            Long::class.java, bound.order, bound.payment, bound.order, UUID.randomUUID().toString(), UUID.randomUUID(), "c".repeat(64), provider,
        )!!
        val inbox = db.queryForObject(
            "INSERT INTO mp_order_notification_inbox(raw_topic,query_data_id,provider_order_id_candidate,x_request_id,signature_version,signature_result,envelope_redacted,disposition) VALUES ('order',?,?,?,'v1','ACCEPTED','{}','PROCESSABLE') RETURNING id",
            Long::class.java, provider, provider, UUID.randomUUID().toString(),
        )!!
        return db.queryForObject(
            "INSERT INTO mp_order_commercial_applications(inbox_id,attempt_id,order_id,provider_order_id,transition,confirmed_amount,confirmed_currency,applied_at) VALUES (?,?,?,?,'PAYMENT_CANCELLED',0,'ARS','2026-11-28T00:00:00Z') RETURNING id",
            Long::class.java, inbox, attempt, bound.order, provider,
        )!!
    }

    private fun accreditedApplication(db: JdbcTemplate, bound: Bound): Long {
        val provider = UUID.randomUUID().toString()
        val attempt = db.queryForObject(
            "INSERT INTO mp_checkout_attempts(order_id,payment_id,attempt_no,external_reference,idempotency_key,request_hash,amount,currency,snapshot,provider_order_id,state) VALUES (?,?,(SELECT coalesce(max(attempt_no),0)+1 FROM mp_checkout_attempts WHERE order_id=?),?,?,?,89410.03,'ARS','{}',?,'ACCREDITED') RETURNING id",
            Long::class.java, bound.order, bound.payment, bound.order, UUID.randomUUID().toString(), UUID.randomUUID(), "c".repeat(64), provider,
        )!!
        val inbox = db.queryForObject(
            "INSERT INTO mp_order_notification_inbox(raw_topic,query_data_id,provider_order_id_candidate,x_request_id,signature_version,signature_result,envelope_redacted,disposition) VALUES ('order',?,?,?,'v1','ACCEPTED','{}','PROCESSABLE') RETURNING id",
            Long::class.java, provider, provider, UUID.randomUUID().toString(),
        )!!
        return db.queryForObject(
            "INSERT INTO mp_order_commercial_applications(inbox_id,attempt_id,order_id,provider_order_id,transition,confirmed_amount,confirmed_currency,applied_at) VALUES (?,?,?,?,'PAYMENT_ACCREDITED',89410.03,'ARS','2026-11-28T00:00:00Z') RETURNING id",
            Long::class.java, inbox, attempt, bound.order, provider,
        )!!
    }

    private fun fence(db: JdbcTemplate, bound: Bound, application: Long) =
        db.update("INSERT INTO loyalty_unpaid_retry_fences(order_id,reservation_id,application_id) VALUES (?,?,?)", bound.order, bound.reservation, application)

    private fun accreditationSource(db: JdbcTemplate): Int {
        val customer = db.queryForObject("INSERT INTO customers(email,password_hash,first_name,last_name) VALUES (?,'\$argon2id\$fixture','Issuance','Customer') RETURNING id", Long::class.java, "${UUID.randomUUID()}@example.test")!!
        val key = UUID.randomUUID()
        val claim = db.queryForObject("INSERT INTO checkout_idempotency_claims(customer_id,checkout_idempotency_key,request_hash,checkout_snapshot) VALUES (?,?,?,'{}') RETURNING id", Long::class.java, customer, key, "a".repeat(64))!!
        val order = db.queryForObject("INSERT INTO orders(order_number,checkout_claim_id,checkout_idempotency_key,checkout_request_hash,customer_id,buyer_snapshot,checkout_snapshot,subtotal,total) VALUES (?,?,?,?,?,'{}','{}',10,10) RETURNING id", Long::class.java, UUID.randomUUID().toString(), claim, key, "a".repeat(64), customer)!!
        val payment = db.queryForObject("INSERT INTO payments(order_id,external_reference,amount) VALUES (?,?,10) RETURNING id", Long::class.java, order, UUID.randomUUID().toString())!!
        val provider = UUID.randomUUID().toString()
        val attempt = db.queryForObject("INSERT INTO mp_checkout_attempts(order_id,payment_id,attempt_no,external_reference,idempotency_key,request_hash,amount,currency,snapshot,provider_order_id,state) VALUES (?,?,1,?,?,?,10,'ARS','{}',?,'ACCREDITED') RETURNING id", Long::class.java, order, payment, UUID.randomUUID().toString(), UUID.randomUUID(), "c".repeat(64), provider)!!
        db.update("INSERT INTO mp_order_reversal_cases(attempt_id,provider_order_id,kind,review_status,evidence_redacted) VALUES (?,?,'REFUND_PARTIAL','REJECTED','{}')", attempt, provider)
        val wallet = db.queryForObject("INSERT INTO loyalty_wallets(customer_id) VALUES (?) RETURNING id", Long::class.java, customer)!!
        val source = UUID.randomUUID()
        return db.update("INSERT INTO loyalty_source_applications(id,wallet_id,source_type,source_id,policy_version,points,accepted_at) VALUES (?,?,'PAYMENT_ACCREDITATION',?,'loyalty-policy-v1',1,'2026-11-28T00:00:00Z')", source, wallet, order.toString())
    }

    private fun witness(db: JdbcTemplate, bound: Bound, application: Long, observedAt: String) =
        terminalWitness(db, bound, application, TerminalAuthority.VERIFIED_UNPAID, observedAt)

    private fun terminalWitness(db: JdbcTemplate, bound: Bound, application: Long, authority: TerminalAuthority, observedAt: String) = inTx(db) { tx ->
        val witness = UUID.randomUUID()
        tx.update(
            "INSERT INTO loyalty_terminal_authority_witnesses(id,authority,application_id,order_id,customer_id,payment_id,attempt_id,inbox_id,provider_order_id,transition,currency,order_total_minor,confirmed_paid_minor,applied_at,observed_at,evidence_hash) SELECT ?,?,a.id,a.order_id,?,?,a.attempt_id,a.inbox_id,a.provider_order_id,a.transition,'ARS',8941003,?,a.applied_at,?::timestamptz,? FROM mp_order_commercial_applications a WHERE a.id=?",
            witness, authority.wire, bound.customer, bound.payment, authority.confirmedPaidMinor, observedAt, "d".repeat(64), application,
        )
        tx.update(
            "INSERT INTO loyalty_terminal_authority_attempts(witness_id,order_id,attempt_id,payment_id) SELECT ?,a.order_id,a.attempt_id,? FROM mp_order_commercial_applications a WHERE a.id=?",
            witness, bound.payment, application,
        )
    }

    private fun extraLot(db: JdbcTemplate, bound: Bound, acceptedAt: String = "2026-11-26T00:00:00Z"): Long {
        var lot = 0L
        inTx(db) { tx ->
            val source = UUID.randomUUID()
            tx.update("INSERT INTO loyalty_source_applications(id,wallet_id,source_type,source_id,policy_version,points,accepted_at) VALUES (?,?,'ADMIN_ADJUSTMENT',?,'loyalty-policy-v1',600,?::timestamptz)", source, bound.wallet, source.toString(), acceptedAt)
            val ledger = tx.queryForObject("INSERT INTO loyalty_ledger(wallet_id,source_application_id,movement,direction,points,recorded_at) VALUES (?,?,'MANUAL_ADJUSTMENT','CREDIT',600,?::timestamptz) RETURNING id", Long::class.java, bound.wallet, source, acceptedAt)!!
            lot = tx.queryForObject("INSERT INTO loyalty_lots(wallet_id,ledger_id,issued,accepted_at,expires_at) VALUES (?,?,600,?::timestamptz,?::timestamptz+interval '31536000 seconds') RETURNING id", Long::class.java, bound.wallet, ledger, acceptedAt, acceptedAt)!!
            tx.update("INSERT INTO loyalty_allocation_events(id,wallet_id,lot_id,ledger_id,kind,points,recorded_at) VALUES (?,?,?,?,'ISSUE',600,?::timestamptz)", UUID.randomUUID(), bound.wallet, lot, ledger, acceptedAt)
            tx.update("INSERT INTO loyalty_lot_partitions(lot_id,wallet_id,issued,free,held,redeemed,expired,reversed) VALUES (?,?,600,600,0,0,0,0)", lot, bound.wallet)
        }
        return lot
    }

    private fun expire(db: JdbcTemplate, bound: Bound, at: String, reservation: UUID, lot: Long): Int = inReturning(db) { tx ->
        tx.update("UPDATE loyalty_reservation_states SET state='RELEASED',revision=2 WHERE reservation_id=?", bound.reservation)
        tx.update("INSERT INTO loyalty_reservation_history(reservation_id,wallet_id,revision,from_state,to_state,recorded_at) VALUES (?,?,2,'PAYMENT_PENDING','RELEASED','2027-11-26T00:00:00Z')", bound.reservation, bound.wallet)
        tx.update("UPDATE loyalty_lot_partitions SET held=held-600,expired=expired+600 WHERE lot_id=?", bound.lot)
        val source = UUID.randomUUID()
        tx.update("INSERT INTO loyalty_source_applications(id,wallet_id,source_type,source_id,policy_version,points,accepted_at) VALUES (?,?,'EXPIRY',?,'loyalty-policy-v1',600,'2027-11-26T00:00:00Z')", source, bound.wallet, reservation.toString())
        val ledger = tx.queryForObject("INSERT INTO loyalty_ledger(wallet_id,source_application_id,movement,points,recorded_at) VALUES (?,?,'EXPIRE',600,?::timestamptz) RETURNING id", Long::class.java, bound.wallet, source, at)!!
        tx.update("INSERT INTO loyalty_allocation_events(id,wallet_id,lot_id,ledger_id,kind,points,recorded_at) VALUES (?,?,?,?,'EXPIRE',600,?::timestamptz)", UUID.randomUUID(), bound.wallet, lot, ledger, at)
        1
    }

    private fun expireFree(db: JdbcTemplate, bound: Bound, at: String, lot: Long): Int = inReturning(db) { tx ->
        val points = tx.queryForObject("SELECT free FROM loyalty_lot_partitions WHERE lot_id=?", Long::class.java, lot)!!
        val source = UUID.randomUUID()
        tx.update(
            "INSERT INTO loyalty_source_applications(id,wallet_id,source_type,source_id,policy_version,points,accepted_at) VALUES (?,?,'EXPIRY',?,'loyalty-policy-v1',?,date_trunc('second',?::timestamptz))",
            source, bound.wallet, bound.reservation.toString(), points, at,
        )
        val ledger = tx.queryForObject(
            "INSERT INTO loyalty_ledger(wallet_id,source_application_id,movement,points,recorded_at) VALUES (?,?,'EXPIRE',?,?::timestamptz) RETURNING id",
            Long::class.java, bound.wallet, source, points, at,
        )!!
        tx.update(
            "INSERT INTO loyalty_allocation_events(id,wallet_id,lot_id,ledger_id,kind,points,recorded_at) VALUES (?,?,?,?,'EXPIRE',?,?::timestamptz)",
            UUID.randomUUID(), bound.wallet, lot, ledger, points, at,
        )
        tx.update("UPDATE loyalty_lot_partitions SET free=0,expired=expired+? WHERE lot_id=?", points, lot)
        1
    }

    private fun expireWithBorrowedAuthority(db: JdbcTemplate, authority: Bound, foreign: Bound, at: String): Int = inReturning(db) { tx ->
        val points = tx.queryForObject("SELECT free FROM loyalty_lot_partitions WHERE lot_id=?", Long::class.java, foreign.lot)!!
        val source = UUID.randomUUID()
        tx.update(
            "INSERT INTO loyalty_source_applications(id,wallet_id,source_type,source_id,policy_version,points,accepted_at) VALUES (?,?,'EXPIRY',?,'loyalty-policy-v1',?,date_trunc('second',?::timestamptz))",
            source, foreign.wallet, authority.reservation.toString(), points, at,
        )
        val ledger = tx.queryForObject(
            "INSERT INTO loyalty_ledger(wallet_id,source_application_id,movement,points,recorded_at) VALUES (?,?,'EXPIRE',?,?::timestamptz) RETURNING id",
            Long::class.java, foreign.wallet, source, points, at,
        )!!
        tx.update(
            "INSERT INTO loyalty_allocation_events(id,wallet_id,lot_id,ledger_id,kind,points,recorded_at) VALUES (?,?,?,?,'EXPIRE',?,?::timestamptz)",
            UUID.randomUUID(), foreign.wallet, foreign.lot, ledger, points, at,
        )
        tx.update("UPDATE loyalty_lot_partitions SET free=0,expired=expired+? WHERE lot_id=?", points, foreign.lot)
        1
    }

    private fun redeem(db: JdbcTemplate, bound: Bound, at: String): Int = inReturning(db) { tx ->
        tx.update("UPDATE loyalty_reservation_states SET state='COMMITTED',revision=2 WHERE reservation_id=?", bound.reservation)
        tx.update("INSERT INTO loyalty_reservation_history(reservation_id,wallet_id,revision,from_state,to_state,recorded_at) VALUES (?,?,2,'PAYMENT_PENDING','COMMITTED','2026-11-28T00:00:00Z')", bound.reservation, bound.wallet)
        val source = UUID.randomUUID()
        tx.update("INSERT INTO loyalty_source_applications(id,wallet_id,source_type,source_id,policy_version,points,accepted_at) VALUES (?,?,'REDEMPTION',?,'loyalty-policy-v1',600,'2026-11-26T00:00:00Z')", source, bound.wallet, bound.reservation.toString())
        val ledger = tx.queryForObject("INSERT INTO loyalty_ledger(wallet_id,source_application_id,movement,points,recorded_at) VALUES (?,?,'REDEEM',600,?::timestamptz) RETURNING id", Long::class.java, bound.wallet, source, at)!!
        tx.update("INSERT INTO loyalty_allocation_events(id,wallet_id,lot_id,ledger_id,kind,points,recorded_at) VALUES (?,?,?,?,'REDEEM',600,?::timestamptz)", UUID.randomUUID(), bound.wallet, bound.lot, ledger, at)
        tx.update("UPDATE loyalty_lot_partitions SET held=held-600,redeemed=redeemed+600 WHERE lot_id=?", bound.lot)
        1
    }

    private fun dormant(db: JdbcTemplate) {
        val stub = db.queryForObject("SELECT prosrc FROM pg_proc WHERE oid='public.loyalty_terminal_settle(uuid,bigint)'::regprocedure", String::class.java)!!
        assertTrue(stub.contains("LOYALTY_TERMINAL_SETTLEMENT_NOT_ACTIVATED"))
        assertTrue(!stub.contains("LOYALTY_BOUND_TERMINAL_SETTLEMENT_NOT_ACTIVATED"))
        val v1 = db.queryForObject("SELECT prosrc FROM pg_proc WHERE oid='public.loyalty_terminal_settle_v1(jsonb)'::regprocedure", String::class.java)!!
        assertTrue(v1.contains("LOYALTY_BOUND_TERMINAL_SETTLEMENT_NOT_ACTIVATED"))
        assertEquals(
            "{\"search_path=pg_catalog, pg_temp\"}",
            db.queryForObject("SELECT proconfig::text FROM pg_proc WHERE oid='public.loyalty_validate_terminal_timestamp()'::regprocedure", String::class.java),
        )
        db.dataSource!!.connection.use { connection ->
            connection.createStatement().use { statement ->
                statement.execute("SET ROLE storecore_runtime")
                assertEquals("42501", rawState { statement.execute("SELECT public.loyalty_terminal_settle_v1(NULL)") })
                statement.execute("RESET ROLE")
                val granted = statement.executeQuery("SELECT has_function_privilege('storecore_runtime','public.loyalty_project_unbound_earning(uuid,bigint,bigint,character varying)','EXECUTE')")
                assertTrue(granted.next())
                assertEquals(false, granted.getBoolean(1))
                granted.close()
                statement.execute("SET ROLE storecore_migrator")
                assertEquals("0A000", rawState { statement.execute("SELECT public.loyalty_terminal_settle_v1('{}'::jsonb)") })
                assertEquals("0A000", rawState { statement.execute("SELECT public.loyalty_terminal_settle('${UUID.randomUUID()}'::uuid, 1)") })
                statement.execute("RESET ROLE")
            }
        }
    }

    private fun release(db: JdbcTemplate, bound: Bound) = inTx(db) { tx ->
        tx.update("UPDATE loyalty_reservation_states SET state='RELEASED',revision=2 WHERE reservation_id=?", bound.reservation)
        tx.update("INSERT INTO loyalty_reservation_history(reservation_id,wallet_id,revision,from_state,to_state,recorded_at) VALUES (?,?,2,'PAYMENT_PENDING','RELEASED','2026-11-28T00:00:00Z')", bound.reservation, bound.wallet)
        tx.update("UPDATE loyalty_lot_partitions SET free=free+600,held=held-600 WHERE lot_id=?", bound.lot)
    }

    private fun bound(db: JdbcTemplate): Bound {
        val product = db.queryForObject("INSERT INTO products(name,slug,base_price) VALUES ('Reconcile',?,30000.01) RETURNING id", Long::class.java, UUID.randomUUID().toString())!!
        val variant = db.queryForObject("INSERT INTO product_variants(product_id,sku,label) VALUES (?,?,'Reconcile') RETURNING id", Long::class.java, product, UUID.randomUUID().toString())!!
        var profile = 0L
        (1..3).forEach { revision ->
            profile = db.queryForObject("INSERT INTO catalog_loyalty_price_profiles(variant_id,revision,currency,gross_unit_minor,merchandise_unit_minor,excluded_tax_unit_minor,classification,evidence_kind,source_reference,admin_command_id,recorded_at) VALUES (?,?,'ARS',3000001,2500001,500000,'STANDARD','MERCHANT_ACCOUNTANT_PROFILE','reconcile',?,'2026-11-26T00:00:00Z') RETURNING id", Long::class.java, variant, revision, UUID.randomUUID())!!
        }
        var result: Bound? = null
        inTx(db) { tx ->
            val customer = tx.queryForObject("INSERT INTO customers(email,password_hash,first_name,last_name) VALUES (?,'\$argon2id\$fixture','Reservation','Fixture') RETURNING id", Long::class.java, "${UUID.randomUUID()}@example.test")!!
            val wallet = tx.queryForObject("INSERT INTO loyalty_wallets(customer_id) VALUES (?) RETURNING id", Long::class.java, customer)!!
            val source = UUID.randomUUID()
            tx.update("INSERT INTO loyalty_source_applications(id,wallet_id,source_type,source_id,policy_version,points,accepted_at) VALUES (?,?,'ADMIN_ADJUSTMENT',?,'loyalty-policy-v1',1000,'2026-11-26T00:00:00Z')", source, wallet, source.toString())
            val ledger = tx.queryForObject("INSERT INTO loyalty_ledger(wallet_id,source_application_id,movement,direction,points,recorded_at) VALUES (?,?,'MANUAL_ADJUSTMENT','CREDIT',1000,'2026-11-26T00:00:00Z') RETURNING id", Long::class.java, wallet, source)!!
            val lot = tx.queryForObject("INSERT INTO loyalty_lots(wallet_id,ledger_id,issued,accepted_at,expires_at) VALUES (?,?,1000,'2026-11-26T00:00:00Z','2027-11-26T00:00:00Z') RETURNING id", Long::class.java, wallet, ledger)!!
            tx.update("INSERT INTO loyalty_lot_partitions(lot_id,wallet_id,issued,free,held,redeemed,expired,reversed) VALUES (?,?,1000,400,600,0,0,0)", lot, wallet)
            tx.update("INSERT INTO loyalty_allocation_events(id,wallet_id,lot_id,ledger_id,kind,points,recorded_at) VALUES (?,?,?,?,'ISSUE',1000,'2026-11-26T00:00:00Z')", UUID.randomUUID(), wallet, lot, ledger)
            val reservation = UUID.randomUUID()
            tx.update("INSERT INTO loyalty_reservations(id,wallet_id,cart_fingerprint,cart_revision,wallet_revision,points,created_at,expires_at) VALUES (?,?,?,0,0,600,'2026-11-26T00:00:00Z','2026-11-26T00:15:00Z')", reservation, wallet, "a".repeat(64))
            tx.update("INSERT INTO loyalty_reservation_allocations(reservation_id,wallet_id,lot_id,ordinal,points) VALUES (?,?,?,1,600)", reservation, wallet, lot)
            tx.update("INSERT INTO loyalty_reservation_states(reservation_id,wallet_id,state,revision) VALUES (?,?,'QUOTED',0)", reservation, wallet)
            tx.update("INSERT INTO loyalty_reservation_history(reservation_id,wallet_id,revision,from_state,to_state,recorded_at) VALUES (?,?,0,NULL,'QUOTED','2026-11-26T00:00:00Z')", reservation, wallet)
            tx.update("INSERT INTO loyalty_quote_snapshots VALUES (?,? ,?,'loyalty-policy-v1',0,1,600,60000)", reservation, "a".repeat(64), "b".repeat(64))
            tx.update("INSERT INTO loyalty_quote_lines VALUES (?,1,?,?,3,3,3000001,3000001,9000003,7500003,1500000,7500003,'STANDARD','NONE')", reservation, variant, profile)
            val key = UUID.randomUUID()
            val claim = tx.queryForObject("INSERT INTO checkout_idempotency_claims(customer_id,checkout_idempotency_key,request_hash,checkout_snapshot) VALUES (?,? ,?,'{}') RETURNING id", Long::class.java, customer, key, "c".repeat(64))!!
            val order = tx.queryForObject("INSERT INTO orders(order_number,checkout_claim_id,checkout_idempotency_key,checkout_request_hash,customer_id,buyer_snapshot,checkout_snapshot,subtotal,shipping_cost,total) VALUES (?,?,?,?,?,'{}','{}',89400.03,10,89410.03) RETURNING id", Long::class.java, UUID.randomUUID().toString(), claim, key, "c".repeat(64), customer)!!
            val item = tx.queryForObject("INSERT INTO order_items(order_id,variant_id,product_snapshot,quantity,original_unit_price,effective_unit_price,subtotal) VALUES (?,?,'{\"sku\":\"EVIDENCE\",\"name\":\"Evidence item\"}',3,30000.01,30000.01,90000.03) RETURNING id", Long::class.java, order, variant)!!
            val payment = tx.queryForObject("INSERT INTO payments(order_id,external_reference,amount) VALUES (?,?,89410.03) RETURNING id", Long::class.java, order, UUID.randomUUID().toString())!!
            tx.update("INSERT INTO loyalty_order_snapshots VALUES (?,? ,?,'loyalty-policy-v1','AVAILABLE',NULL,?,? ,8940003,1000,8941003,60000,7440003,'2026-11-26T00:01:00Z',0,0)", order, payment, "a".repeat(64), reservation, "b".repeat(64))
            tx.update("INSERT INTO loyalty_order_lines VALUES (?,?,?,?,?,3,3,3000001,3000001,9000003,7500003,1500000,7500003,60000,8940003,7440003,'STANDARD','NONE')", order, item, 1, variant, profile)
            tx.update("INSERT INTO loyalty_checkout_bindings VALUES (?,?,?,'2026-11-26T00:01:00Z')", reservation, order, payment)
            tx.update("UPDATE loyalty_reservation_states SET state='PAYMENT_PENDING',revision=1 WHERE reservation_id=?", reservation)
            tx.update("INSERT INTO loyalty_reservation_history SELECT id,wallet_id,1,'QUOTED','PAYMENT_PENDING','2026-11-26T00:01:00Z' FROM loyalty_reservations WHERE id=?", reservation)
            result = Bound(order, payment, reservation, wallet, lot, customer)
        }
        return result!!
    }

    private fun inReturning(db: JdbcTemplate, body: (JdbcTemplate) -> Int): Int {
        var value = 0
        inTx(db) { value = body(it) }
        return value
    }

    private fun inTx(db: JdbcTemplate, body: (JdbcTemplate) -> Unit) {
        db.dataSource!!.connection.use { connection ->
            connection.autoCommit = false
            body(JdbcTemplate(SingleConnectionDataSource(connection, true)))
            connection.commit()
        }
    }

    private fun rawState(block: () -> Unit): String = assertThrows(SQLException::class.java, block).sqlState

    private fun sqlState(block: () -> Unit): String {
        val error = assertThrows(DataAccessException::class.java, block)
        var cause: Throwable? = error
        while (cause != null && cause !is SQLException) cause = cause.cause
        return (cause as SQLException).sqlState
    }

    private companion object {
        const val FRACTIONAL = "2026-11-28T00:00:00.500Z"
        const val WHOLE_SECOND = "2026-11-28T00:00:00Z"
        const val EXPIRES = "2027-11-26T00:00:00.500Z"
    }
}
