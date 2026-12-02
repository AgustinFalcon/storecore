package com.storecore.schema

import com.storecore.loyalty.domain.LoyaltyFingerprint
import com.storecore.loyalty.domain.LoyaltyPolicyId
import com.storecore.loyalty.domain.LoyaltyRevision
import com.storecore.loyalty.domain.LoyaltyTerminalRequest
import com.storecore.loyalty.domain.LoyaltyTerminalSource
import com.storecore.loyalty.infrastructure.LoyaltyTerminalRequestCodec
import org.flywaydb.core.Flyway
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertThrows
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.jdbc.datasource.DriverManagerDataSource
import org.springframework.jdbc.datasource.SingleConnectionDataSource
import org.testcontainers.containers.PostgreSQLContainer
import java.sql.SQLException
import java.util.UUID

/** Shared fixtures for E32/E33 RED/GREEN settle suites. Not a JUnit base class. */
internal object LoyaltyTerminalSettleSupport {
    private val requestCodec = LoyaltyTerminalRequestCodec()

    fun wireContains(payload: String, field: String, value: String): Boolean =
        Regex("\"$field\"\\s*:\\s*\"$value\"").containsMatchIn(payload)

    data class Bound(val order: Long, val payment: Long, val reservation: UUID, val wallet: Long, val lot: Long, val customer: Long)

    fun withDatabase(body: (PostgreSQLContainer<*>, JdbcTemplate) -> Unit) {
        PostgreSQLContainer<Nothing>("postgres:16-alpine").use { pg ->
            pg.start()
            body(pg, JdbcTemplate(DriverManagerDataSource(pg.jdbcUrl, pg.username, pg.password)))
        }
    }

    fun migration(pg: PostgreSQLContainer<*>, target: String? = null): Flyway {
        val configuration = Flyway.configure().dataSource(pg.jdbcUrl, pg.username, pg.password).locations("classpath:db/migration")
        if (target != null) configuration.target(target)
        return configuration.load()
    }

    fun inTx(db: JdbcTemplate, body: (JdbcTemplate) -> Unit) {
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

    fun commitSqlState(db: JdbcTemplate, body: (JdbcTemplate) -> Unit): String {
        db.dataSource!!.connection.use { connection ->
            connection.autoCommit = false
            body(JdbcTemplate(SingleConnectionDataSource(connection, true)))
            val failure = assertThrows(SQLException::class.java) { connection.commit() }
            connection.rollback()
            return failure.sqlState
        }
    }

    fun sqlState(block: () -> Unit): String {
        val failure = assertThrows(Exception::class.java, block)
        val cause = generateSequence<Throwable>(failure) { it.cause }.filterIsInstance<SQLException>().first()
        return cause.sqlState
    }

    fun asMigrator(db: JdbcTemplate, sql: String, vararg args: Any?): Any? {
        db.dataSource!!.connection.use { connection ->
            connection.createStatement().use { it.execute("SET ROLE storecore_migrator") }
            return try {
                if (args.isEmpty()) db.queryForObject(sql, Any::class.java)
                else db.queryForObject(sql, Any::class.java, *args)
            } finally {
                connection.createStatement().use { it.execute("RESET ROLE") }
            }
        }
    }

    fun settle(db: JdbcTemplate, request: String): String {
        db.dataSource!!.connection.use { connection ->
            connection.autoCommit = false
            try {
                connection.createStatement().use { it.execute("SET ROLE storecore_migrator") }
                connection.prepareStatement("SELECT public.loyalty_terminal_settle_v1(?::jsonb)::text").use { ps ->
                    ps.setString(1, request)
                    ps.executeQuery().use { rs ->
                        assertEquals(true, rs.next())
                        val value = rs.getString(1)
                        connection.commit()
                        return value
                    }
                }
            } catch (failure: Throwable) {
                connection.rollback()
                throw failure
            } finally {
                runCatching { connection.createStatement().use { it.execute("RESET ROLE") } }
            }
        }
    }

    fun settleSqlState(db: JdbcTemplate, request: String?): String {
        db.dataSource!!.connection.use { connection ->
            connection.createStatement().use { it.execute("SET ROLE storecore_migrator") }
            return try {
                connection.prepareStatement("SELECT public.loyalty_terminal_settle_v1(?::jsonb)").use { ps ->
                    ps.setString(1, request)
                    assertThrows(SQLException::class.java) { ps.executeQuery() }.sqlState
                }
            } finally {
                connection.createStatement().use { it.execute("RESET ROLE") }
            }
        }
    }

    fun bound(db: JdbcTemplate): Bound {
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

    fun issue(jdbc: JdbcTemplate): Pair<Long, Long> {
        val customer = jdbc.queryForObject("INSERT INTO customers(email,password_hash,first_name,last_name) VALUES (?,?,'Reservation','Fixture') RETURNING id", Long::class.java, "${UUID.randomUUID()}@example.test", "\$argon2id\$fixture")!!
        val wallet = jdbc.queryForObject("INSERT INTO loyalty_wallets(customer_id) VALUES (?) RETURNING id", Long::class.java, customer)!!
        val source = UUID.randomUUID()
        jdbc.update("INSERT INTO loyalty_source_applications(id,wallet_id,source_type,source_id,policy_version,points,accepted_at) VALUES (?,?,'ADMIN_ADJUSTMENT',?,'loyalty-policy-v1',1000,'2026-11-26T00:00:00Z')", source, wallet, source.toString())
        val ledger = jdbc.queryForObject("INSERT INTO loyalty_ledger(wallet_id,source_application_id,movement,direction,points,recorded_at) VALUES (?,?,'MANUAL_ADJUSTMENT','CREDIT',1000,'2026-11-26T00:00:00Z') RETURNING id", Long::class.java, wallet, source)!!
        val lot = jdbc.queryForObject("INSERT INTO loyalty_lots(wallet_id,ledger_id,issued,accepted_at,expires_at) VALUES (?,?,1000,'2026-11-26T00:00:00Z','2027-11-26T00:00:00Z') RETURNING id", Long::class.java, wallet, ledger)!!
        jdbc.update("INSERT INTO loyalty_lot_partitions(lot_id,wallet_id,issued,free,held,redeemed,expired,reversed) VALUES (?,?,1000,1000,0,0,0,0)", lot, wallet)
        jdbc.update("INSERT INTO loyalty_allocation_events(id,wallet_id,lot_id,ledger_id,kind,points,recorded_at) VALUES (?,?,?,?,'ISSUE',1000,'2026-11-26T00:00:00Z')", UUID.randomUUID(), wallet, lot, ledger)
        return wallet to lot
    }

    fun quote(jdbc: JdbcTemplate, wallet: Long, lot: Long): UUID {
        val id = UUID.randomUUID()
        jdbc.update("INSERT INTO loyalty_reservations(id,wallet_id,cart_fingerprint,cart_revision,wallet_revision,points,created_at,expires_at) VALUES (?,?,?,0,0,600,'2026-11-26T00:00:00Z','2026-11-26T00:15:00Z')", id, wallet, "a".repeat(64))
        jdbc.update("INSERT INTO loyalty_reservation_allocations(reservation_id,wallet_id,lot_id,ordinal,points) VALUES (?,?,?,1,600)", id, wallet, lot)
        jdbc.update("INSERT INTO loyalty_reservation_states(reservation_id,wallet_id,state,revision) VALUES (?,?,'QUOTED',0)", id, wallet)
        jdbc.update("INSERT INTO loyalty_reservation_history(reservation_id,wallet_id,revision,from_state,to_state,recorded_at) VALUES (?,?,0,NULL,'QUOTED','2026-11-26T00:00:00Z')", id, wallet)
        jdbc.update("UPDATE loyalty_lot_partitions SET free=free-600,held=held+600 WHERE lot_id=?", lot)
        return id
    }

    fun bindEvidence(jdbc: JdbcTemplate, reservation: UUID, variant: Long, profile: Long): Triple<Long, Long, Long> {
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

    fun accreditedApplication(db: JdbcTemplate, bound: Bound, at: String = "2026-11-28T00:00:00.500Z"): Long {
        db.update("UPDATE payments SET status='APPROVED' WHERE id=?", bound.payment)
        val provider = UUID.randomUUID().toString()
        val attempt = db.queryForObject("INSERT INTO mp_checkout_attempts(order_id,payment_id,attempt_no,external_reference,idempotency_key,request_hash,amount,currency,snapshot,provider_order_id,state) VALUES (?,?,1,?,?,?,89410.03,'ARS','{}',?,'ACCREDITED') RETURNING id",
            Long::class.java, bound.order, bound.payment, UUID.randomUUID().toString(), UUID.randomUUID(), "c".repeat(64), provider)!!
        val inbox = db.queryForObject("INSERT INTO mp_order_notification_inbox(raw_topic,query_data_id,provider_order_id_candidate,x_request_id,signature_version,signature_result,envelope_redacted,disposition) VALUES ('order',?,?,?,'v1','ACCEPTED','{}','PROCESSABLE') RETURNING id",
            Long::class.java, provider, provider, UUID.randomUUID().toString())!!
        return db.queryForObject("INSERT INTO mp_order_commercial_applications(inbox_id,attempt_id,order_id,provider_order_id,transition,confirmed_amount,confirmed_currency,applied_at) VALUES (?,?,?,?,'PAYMENT_ACCREDITED',89410.03,'ARS',?::timestamptz) RETURNING id",
            Long::class.java, inbox, attempt, bound.order, provider, at)!!
    }

    fun unpaidApplication(db: JdbcTemplate, bound: Bound, at: String = "2026-11-28T00:00:00.500Z"): Long {
        db.update("UPDATE payments SET status='CANCELLED' WHERE id=?", bound.payment)
        val provider = UUID.randomUUID().toString()
        val attempt = db.queryForObject("INSERT INTO mp_checkout_attempts(order_id,payment_id,attempt_no,external_reference,idempotency_key,request_hash,amount,currency,snapshot,provider_order_id,state) VALUES (?,?,1,?,?,?,89410.03,'ARS','{}',?,'TERMINAL_UNPAID_VERIFIED') RETURNING id",
            Long::class.java, bound.order, bound.payment, UUID.randomUUID().toString(), UUID.randomUUID(), "c".repeat(64), provider)!!
        val inbox = db.queryForObject("INSERT INTO mp_order_notification_inbox(raw_topic,query_data_id,provider_order_id_candidate,x_request_id,signature_version,signature_result,envelope_redacted,disposition) VALUES ('order',?,?,?,'v1','ACCEPTED','{}','PROCESSABLE') RETURNING id",
            Long::class.java, provider, provider, UUID.randomUUID().toString())!!
        return db.queryForObject("INSERT INTO mp_order_commercial_applications(inbox_id,attempt_id,order_id,provider_order_id,transition,confirmed_amount,confirmed_currency,applied_at) VALUES (?,?,?,?,'PAYMENT_CANCELLED',0,'ARS',?::timestamptz) RETURNING id",
            Long::class.java, inbox, attempt, bound.order, provider, at)!!
    }

    fun observationHash(db: JdbcTemplate, order: Long, reservation: UUID): String {
        val hash = db.queryForObject(
            "SELECT public.loyalty_terminal_observation_hash_v1(public.loyalty_terminal_rebuild_observation_v1(?,?))",
            String::class.java, order, reservation,
        )
        requireNotNull(hash) { "rebuild observation hash returned null for order=$order reservation=$reservation" }
        return hash
    }

    fun source(kind: String, applicationId: Long?, observation: String): LoyaltyTerminalSource {
        val fingerprint = requireNotNull(LoyaltyFingerprint.fromWire(observation))
        return when (kind) {
            "APPLICATION" -> requireNotNull(LoyaltyTerminalSource.application(requireNotNull(applicationId), fingerprint))
            "NO_APPLICATION" -> LoyaltyTerminalSource.noApplication(fingerprint)
            "CONTRADICTORY_SET" -> LoyaltyTerminalSource.contradictorySet(fingerprint)
            else -> error("unsupported sourceKind=$kind")
        }
    }

    fun settlementRequest(bound: Bound, command: UUID, sourceKind: String, applicationId: Long?, observation: String, expectedRevision: Long = 1): String {
        val request = requireNotNull(
            LoyaltyTerminalRequest.settlement(
                command, bound.order, bound.reservation, LoyaltyPolicyId.V1,
                requireNotNull(LoyaltyRevision.fromWire(expectedRevision.toString())),
                source(sourceKind, applicationId, observation),
            ),
        )
        return requestCodec.encode(request)
    }

    fun recheckRequest(bound: Bound, command: UUID, caseId: UUID, caseRev: Long, sourceKind: String, applicationId: Long?, observation: String, expectedRevision: Long = 2): String {
        val request = requireNotNull(
            LoyaltyTerminalRequest.recheck(
                command, bound.order, bound.reservation, LoyaltyPolicyId.V1,
                requireNotNull(LoyaltyRevision.fromWire(expectedRevision.toString())),
                source(sourceKind, applicationId, observation), caseId,
                requireNotNull(LoyaltyRevision.fromWire(caseRev.toString())),
            ),
        )
        return requestCodec.encode(request)
    }
}
