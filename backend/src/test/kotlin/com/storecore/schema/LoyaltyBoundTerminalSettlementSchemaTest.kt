package com.storecore.schema

import org.flywaydb.core.Flyway
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test
import org.springframework.dao.DataAccessException
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.jdbc.datasource.DriverManagerDataSource
import org.springframework.jdbc.datasource.SingleConnectionDataSource
import org.testcontainers.containers.PostgreSQLContainer
import java.sql.SQLException
import java.util.UUID

/**
 * PCC-015E3-T3. Every behavior below is first proven on the published V50 schema
 * (the defect or the missing capability), then required on V51.
 */
class LoyaltyBoundTerminalSettlementSchemaTest {
    private companion object {
        const val SEARCH_PATH = "{\"search_path=pg_catalog, pg_temp\"}"
        const val AT = "2026-11-28T00:00:00Z"
        val HARDENED = listOf(
            "loyalty_terminal_settle(uuid,bigint)", "loyalty_validate_unpaid_retry_fence()", "loyalty_guard_attempt_after_terminal_authority()",
            "loyalty_withhold_credited_outcome_for_reversal()", "loyalty_withhold_projection_for_reversal()",
            "loyalty_validate_settlement_receipt()", "loyalty_check_settlement_receipt_closure()",
            "loyalty_validate_reconciliation_case()", "loyalty_validate_reconciliation_event()", "loyalty_check_reconciliation_closure()",
            "loyalty_assert_lot_closure(bigint)", "loyalty_protect_reservation_state()", "loyalty_validate_reservation_history()",
            "loyalty_check_binding_state()", "loyalty_check_order_evidence()", "loyalty_validate_evidence()"
        )
    }

    private class Bound(val order: Long, val payment: Long, val reservation: UUID, val wallet: Long, val lot: Long, val customer: Long)

    @Test fun `V51 closes the four V50 residuals and opens bound terminal states forward only`() {
        PostgreSQLContainer<Nothing>("postgres:16-alpine").use { pg ->
            pg.start()
            val db = JdbcTemplate(DriverManagerDataSource(pg.jdbcUrl, pg.username, pg.password))
            fun migration(target: String? = null): Flyway {
                val configuration = Flyway.configure().dataSource(pg.jdbcUrl, pg.username, pg.password).locations("classpath:db/migration")
                if (target != null) configuration.target(target)
                return configuration.load()
            }
            assertEquals("50", migration("50").migrate().targetSchemaVersion.toString())
            baselineDefects(db)
            val history = db.queryForList("SELECT version,script,checksum FROM flyway_schema_history ORDER BY installed_rank")
            // V51–V55 residual proofs intentionally invent terminal bundles without E30 receipts.
            assertEquals("55", migration("55").migrate().targetSchemaVersion?.toString())
            assertEquals(history, db.queryForList("SELECT version,script,checksum FROM flyway_schema_history WHERE version::int<=50 ORDER BY installed_rank"))
            residualOneFence(db)
            fenceWaitsForOrderLock(db)
            residualTwoAttemptGuard(db)
            residualThreeReversal(db)
            residualFourSearchPath(db)
            forwardReservationStates(db)
            redemptionEvidence(db)
            reconciliationAndReceipts(db)
            privileges(db)
            migration("55").validate()
            assertEquals(0, migration("55").migrate().migrationsExecuted)
            // V56 refuses orphan V54-style terminal bundles at actual COMMIT while preserving history.
            assertEquals("57", migration().migrate().targetSchemaVersion?.toString())
            assertEquals("23514", commitSqlState(db) { tx ->
                val orphan = bound(db)
                redeem(tx, orphan, 2, "PAYMENT_PENDING")
            })
            migration().validate()
        }
    }

    private fun baselineDefects(db: JdbcTemplate) {
        val sibling = bound(db)
        val acceptedFence = attempt(db, sibling, "TERMINAL_UNPAID_VERIFIED").let { application(db, sibling, it, "PAYMENT_ACCREDITED") }
        val unpaid = application(db, sibling, attempt(db, sibling, "TERMINAL_UNPAID_VERIFIED"), "PAYMENT_CANCELLED")
        assertTrue(acceptedFence > 0)
        fence(db, sibling, unpaid)
        attempt(db, sibling, "CREATED")
        val witnessed = bound(db)
        witness(db, witnessed, application(db, witnessed, attempt(db, witnessed, "TERMINAL_UNPAID_VERIFIED"), "PAYMENT_CANCELLED"))
        attempt(db, witnessed, "CREATED")
        val credited = accredited(db, reversalReview = "OPEN")
        assertEquals(1, insertOutcome(db, credited))
        assertTrue(db.queryForObject("SELECT proconfig::text FROM pg_proc WHERE oid='public.loyalty_terminal_settle(uuid,bigint)'::regprocedure", String::class.java)!!.contains("public"))
        assertThrows(DataAccessException::class.java) { release(db, bound(db)) }
        assertThrows(DataAccessException::class.java) { commitBound(db, bound(db)) }
        assertThrows(DataAccessException::class.java) { db.update("INSERT INTO loyalty_source_applications(id,wallet_id,source_type,source_id,policy_version,points,accepted_at) VALUES (?,?,'REDEMPTION','x','loyalty-policy-v1',1,?::timestamptz)", UUID.randomUUID(), bound(db).wallet, AT) }
    }

    private fun residualOneFence(db: JdbcTemplate) {
        val control = releasedBound(db)
        val unpaid = application(db, control, attempt(db, control, "TERMINAL_UNPAID_VERIFIED"), "PAYMENT_CANCELLED")

        val sibling = releasedBound(db)
        attempt(db, sibling, "TERMINAL_UNPAID_VERIFIED").also { application(db, sibling, it, "PAYMENT_ACCREDITED") }
        assertSqlState("23514") { fence(db, sibling, application(db, sibling, attempt(db, sibling, "TERMINAL_UNPAID_VERIFIED"), "PAYMENT_CANCELLED")) }

        listOf("OPEN", "UNDER_REVIEW", "RESOLVED", "REJECTED").forEach { review ->
            val order = releasedBound(db)
            val a = attempt(db, order, "TERMINAL_UNPAID_VERIFIED")
            val app = application(db, order, a, "PAYMENT_REJECTED")
            reversal(db, a, review)
            assertSqlState("23514") { fence(db, order, app) }
        }

        val unproven = releasedBound(db)
        attempt(db, unproven, "CREATED")
        assertSqlState("23514") { fence(db, unproven, application(db, unproven, attempt(db, unproven, "TERMINAL_UNPAID_VERIFIED"), "PAYMENT_CANCELLED")) }

        val pending = bound(db)
        assertSqlState("23514") { fence(db, pending, application(db, pending, attempt(db, pending, "TERMINAL_UNPAID_VERIFIED"), "PAYMENT_CANCELLED")) }

        fence(db, control, unpaid)
        assertEquals(1, db.queryForObject("SELECT count(*) FROM loyalty_unpaid_retry_fences WHERE order_id=?", Int::class.java, control.order))
    }

    private fun fenceWaitsForOrderLock(db: JdbcTemplate) {
        val locked = bound(db)
        db.dataSource!!.connection.use { holder ->
            holder.autoCommit = false
            holder.createStatement().use { it.execute("SELECT id FROM orders WHERE id=${locked.order} FOR SHARE") }
            try {
                db.dataSource!!.connection.use { waiter ->
                    waiter.autoCommit = false
                    waiter.createStatement().use { statement ->
                        statement.execute("SET LOCAL lock_timeout='300ms'")
                        assertEquals("55P03", assertThrows(SQLException::class.java) {
                            statement.execute("INSERT INTO loyalty_unpaid_retry_fences(order_id,reservation_id,application_id) VALUES (${locked.order},'${locked.reservation}',1)")
                        }.sqlState)
                    }
                    waiter.rollback()
                }
            } finally {
                holder.rollback()
            }
        }
    }

    private fun residualTwoAttemptGuard(db: JdbcTemplate) {
        val fenced = releasedBound(db)
        fence(db, fenced, application(db, fenced, attempt(db, fenced, "TERMINAL_UNPAID_VERIFIED"), "PAYMENT_CANCELLED"))
        assertSqlState("23514") { attempt(db, fenced, "CREATED") }
        val witnessed = releasedBound(db)
        witness(db, witnessed, application(db, witnessed, attempt(db, witnessed, "TERMINAL_UNPAID_VERIFIED"), "PAYMENT_CANCELLED"))
        assertSqlState("23514") { attempt(db, witnessed, "CREATED") }
        val open = bound(db)
        val before = db.queryForObject("SELECT count(*) FROM mp_checkout_attempts WHERE order_id=?", Int::class.java, open.order)
        attempt(db, open, "CREATED")
        assertEquals(before!! + 1, db.queryForObject("SELECT count(*) FROM mp_checkout_attempts WHERE order_id=?", Int::class.java, open.order))
        db.dataSource!!.connection.use { connection -> connection.createStatement().use { statement ->
            statement.execute("SET ROLE storecore_migrator")
            val insert = "INSERT INTO mp_checkout_attempts(order_id,payment_id,attempt_no,external_reference,idempotency_key,request_hash,amount,currency,snapshot,state) VALUES (%d,%d,%d,'%s','%s','%s',89410.03,'ARS','{}','CREATED')"
            assertEquals("23514", assertThrows(SQLException::class.java) {
                statement.execute(insert.format(fenced.order, fenced.payment, 99, UUID.randomUUID(), UUID.randomUUID(), "c".repeat(64)))
            }.sqlState)
            statement.execute(insert.format(open.order, open.payment, 99, UUID.randomUUID(), UUID.randomUUID(), "c".repeat(64)).replace("'CREATED')", "'TERMINAL_UNPAID_VERIFIED')"))
        } }
    }

    private fun residualThreeReversal(db: JdbcTemplate) {
        listOf("OPEN", "UNDER_REVIEW", "RESOLVED", "REJECTED").forEach { review ->
            val order = accredited(db, reversalReview = review)
            assertSqlState("23514") { insertOutcome(db, order) }
            assertEquals(0, db.queryForObject("SELECT count(*) FROM loyalty_accredited_earning_outcomes WHERE order_id=?", Int::class.java, order))
        }
        val clean = accredited(db, reversalReview = null)
        assertEquals(1, insertOutcome(db, clean))
        val zero = accredited(db, reversalReview = "OPEN", zero = true)
        assertEquals(1, insertOutcome(db, zero, zero = true))
        db.dataSource!!.connection.use { connection ->
            connection.autoCommit = false
            val tx = JdbcTemplate(SingleConnectionDataSource(connection, true))
            tx.execute("SET LOCAL session_replication_role='replica'")
            tx.update("INSERT INTO mp_order_reversal_cases(attempt_id,provider_order_id,kind,review_status,evidence_redacted) SELECT id,provider_order_id,'REFUND_PARTIAL','UNDER_REVIEW','{}'::jsonb FROM mp_checkout_attempts WHERE order_id=?", clean)
            tx.execute("SET LOCAL session_replication_role='origin'")
            val failure = assertThrows(DataAccessException::class.java) {
                tx.update("INSERT INTO loyalty_earning_projections(order_id,policy_version,authority_witness_id,originating_command_id,wallet_id,wallet_revision_before,wallet_revision_after,issuance_source_id,ledger_id,lot_id) SELECT order_id,policy_version,authority_witness_id,?,1,0,1,?,1,1 FROM loyalty_accredited_earning_outcomes WHERE order_id=?", UUID.randomUUID(), UUID.randomUUID(), clean)
            }
            assertEquals("23514", (failure.mostSpecificCause as SQLException).sqlState)
            assertTrue(failure.mostSpecificCause.message!!.contains("reversal case withholds"))
            connection.rollback()
        }
    }

    private fun residualFourSearchPath(db: JdbcTemplate) {
        HARDENED.forEach { signature ->
            assertEquals(SEARCH_PATH, db.queryForObject("SELECT proconfig::text FROM pg_proc WHERE oid=?::regprocedure", String::class.java, "public.$signature"), signature)
        }
        val order = bound(db)
        val unpaid = application(db, order, attempt(db, order, "TERMINAL_UNPAID_VERIFIED"), "PAYMENT_CANCELLED")
        db.dataSource!!.connection.use { connection ->
            connection.autoCommit = false
            val tx = JdbcTemplate(SingleConnectionDataSource(connection, true))
            tx.execute("CREATE TEMP TABLE loyalty_reservation_states(reservation_id uuid,wallet_id bigint,state text,revision bigint)")
            tx.update("INSERT INTO pg_temp.loyalty_reservation_states VALUES (?,?,'RELEASED',2)", order.reservation, order.wallet)
            tx.execute("CREATE TEMP TABLE mp_order_reversal_cases(attempt_id bigint)")
            tx.execute("CREATE FUNCTION pg_temp.timezone(text,timestamptz) RETURNS timestamp LANGUAGE sql AS 'SELECT NULL::timestamp'")
            tx.execute("SET LOCAL search_path=pg_temp,public,pg_catalog")
            val failure = assertThrows(DataAccessException::class.java) { fence(tx, order, unpaid) }
            assertEquals("23514", (failure.mostSpecificCause as SQLException).sqlState)
            connection.rollback()
        }
    }

    private fun forwardReservationStates(db: JdbcTemplate) {
        val committed = bound(db)
        commitBound(db, committed)
        assertEquals("COMMITTED", state(db, committed))
        assertEquals(600L, db.queryForObject("SELECT redeemed FROM loyalty_lot_partitions WHERE lot_id=?", Long::class.java, committed.lot))
        listOf("RELEASED", "RECONCILIATION_REQUIRED", "COMMITTED").forEach { next ->
            assertSqlState("23514") { db.update("UPDATE loyalty_reservation_states SET state=?,revision=3 WHERE reservation_id=?", next, committed.reservation) }
        }

        val reconciled = bound(db)
        inTx(db) { tx -> reconcile(tx, reconciled) }
        assertEquals("RECONCILIATION_REQUIRED", state(db, reconciled))
        assertSqlState("23514") { db.update("UPDATE loyalty_reservation_states SET state='RECONCILIATION_REQUIRED',revision=3 WHERE reservation_id=?", reconciled.reservation) }
        assertSqlState("23514") { db.update("UPDATE loyalty_reservation_states SET state='RECONCILIATION_REQUIRED',revision=2 WHERE reservation_id=?", reconciled.reservation) }
        inTx(db) { tx -> redeem(tx, reconciled, 3, "RECONCILIATION_REQUIRED") }
        assertEquals("COMMITTED", state(db, reconciled))
        assertEquals(3, db.queryForObject("SELECT revision FROM loyalty_reservation_states WHERE reservation_id=?", Int::class.java, reconciled.reservation))

        val releasedFromReconciliation = bound(db)
        inTx(db) { tx -> reconcile(tx, releasedFromReconciliation) }
        inTx(db) { tx -> releaseIn(tx, releasedFromReconciliation, 3, "RECONCILIATION_REQUIRED", AT) }
        assertEquals("RELEASED", state(db, releasedFromReconciliation))
        assertEquals(1000L, db.queryForObject("SELECT free FROM loyalty_lot_partitions WHERE lot_id=?", Long::class.java, releasedFromReconciliation.lot))

        val expired = bound(db)
        inTx(db) { tx -> releaseIn(tx, expired, 2, "PAYMENT_PENDING", "2027-12-01T00:00:00Z", expire = true) }
        val partition = db.queryForMap("SELECT free,held,expired FROM loyalty_lot_partitions WHERE lot_id=?", expired.lot)
        assertEquals(listOf(400L, 0L, 600L), listOf(partition["free"], partition["held"], partition["expired"]))

        assertSqlState("23514") { inTx(db) { tx -> releaseIn(tx, bound(db), 2, "PAYMENT_PENDING", AT, skipPartition = true) } }
        assertSqlState("23514") { inTx(db) { tx -> releaseIn(tx, bound(db), 1, "PAYMENT_PENDING", AT) } }

        val unbound = unboundQuote(db)
        inTx(db) { tx -> releaseIn(tx, unbound, 1, "QUOTED", AT) }
        assertEquals("RELEASED", state(db, unbound))
        assertEquals(1, db.queryForObject("SELECT revision FROM loyalty_reservation_states WHERE reservation_id=?", Int::class.java, unbound.reservation))
    }

    private fun redemptionEvidence(db: JdbcTemplate) {
        val wrongSource = bound(db)
        rolledBack(db) { tx ->
            accreditedAuthority(tx, wrongSource)
            val source = UUID.randomUUID()
            tx.update("INSERT INTO loyalty_source_applications(id,wallet_id,source_type,source_id,policy_version,points,accepted_at) VALUES (?,?,'ADMIN_ADJUSTMENT',?,'loyalty-policy-v1',600,?::timestamptz)", source, wrongSource.wallet, source.toString(), AT)
            assertSqlState("23514") { tx.update("INSERT INTO loyalty_ledger(wallet_id,source_application_id,movement,points,recorded_at) VALUES (?,?,'REDEEM',600,?::timestamptz)", wrongSource.wallet, source, AT) }
        }
        val directional = bound(db)
        rolledBack(db) { tx ->
            val source = redemptionSource(tx, directional)
            assertSqlState("23514") { tx.update("INSERT INTO loyalty_ledger(wallet_id,source_application_id,movement,direction,points,recorded_at) VALUES (?,?,'REDEEM','CREDIT',600,?::timestamptz)", directional.wallet, source, AT) }
        }
        val onExpiry = bound(db)
        rolledBack(db) { tx ->
            val source = UUID.randomUUID()
            tx.update("INSERT INTO loyalty_source_applications(id,wallet_id,source_type,source_id,policy_version,points,accepted_at) VALUES (?,?,'EXPIRY',?,'loyalty-policy-v1',600,?::timestamptz)", source, onExpiry.wallet, source.toString(), "2027-12-01T00:00:00Z")
            val ledger = tx.queryForObject("INSERT INTO loyalty_ledger(wallet_id,source_application_id,movement,points,recorded_at) VALUES (?,?,'EXPIRE',600,'2027-12-01T00:00:00Z') RETURNING id", Long::class.java, onExpiry.wallet, source)!!
            assertSqlState("23514") { tx.update("INSERT INTO loyalty_allocation_events(id,wallet_id,lot_id,ledger_id,kind,points,recorded_at) VALUES (?,?,?,?,'REDEEM',600,'2027-12-01T00:00:00Z')", UUID.randomUUID(), onExpiry.wallet, onExpiry.lot, ledger) }
        }
        val lateSettlement = bound(db)
        val late = "2027-12-01T00:00:00Z"
        inTx(db) { tx ->
            accreditedAuthority(tx, lateSettlement, late)
            advance(tx, lateSettlement, "COMMITTED", 2, "PAYMENT_PENDING", late)
            val source = UUID.randomUUID()
            tx.update("INSERT INTO loyalty_source_applications(id,wallet_id,source_type,source_id,policy_version,points,accepted_at) VALUES (?,?,'REDEMPTION',?,'loyalty-policy-v1',600,?::timestamptz)", source, lateSettlement.wallet, lateSettlement.reservation.toString(), late)
            val ledger = tx.queryForObject("INSERT INTO loyalty_ledger(wallet_id,source_application_id,movement,points,recorded_at) VALUES (?,?,'REDEEM',600,?::timestamptz) RETURNING id", Long::class.java, lateSettlement.wallet, source, late)!!
            tx.update("INSERT INTO loyalty_allocation_events(id,wallet_id,lot_id,ledger_id,kind,points,recorded_at) VALUES (?,?,?,?,'REDEEM',600,?::timestamptz)", UUID.randomUUID(), lateSettlement.wallet, lateSettlement.lot, ledger, late)
            tx.update("UPDATE loyalty_lot_partitions SET held=held-600,redeemed=redeemed+600 WHERE lot_id=?", lateSettlement.lot)
        }
        assertEquals("COMMITTED", state(db, lateSettlement))

        val projectionOnly = bound(db)
        assertEquals("23514", commitSqlState(db) { tx ->
            tx.update("UPDATE loyalty_lot_partitions SET held=held-600,redeemed=redeemed+600 WHERE lot_id=?", projectionOnly.lot)
        })
        val stateOnly = bound(db)
        assertEquals("23514", commitSqlState(db) { tx -> advance(tx, stateOnly, "COMMITTED", 2, "PAYMENT_PENDING") })
        val partial = bound(db)
        assertEquals("23514", commitSqlState(db) { tx ->
            advance(tx, partial, "COMMITTED", 2, "PAYMENT_PENDING")
            val source = redemptionSource(tx, partial)
            val ledger = tx.queryForObject("INSERT INTO loyalty_ledger(wallet_id,source_application_id,movement,points,recorded_at) VALUES (?,?,'REDEEM',600,?::timestamptz) RETURNING id", Long::class.java, partial.wallet, source, AT)!!
            tx.update("INSERT INTO loyalty_allocation_events(id,wallet_id,lot_id,ledger_id,kind,points,recorded_at) VALUES (?,?,?,?,'REDEEM',500,?::timestamptz)", UUID.randomUUID(), partial.wallet, partial.lot, ledger, AT)
            tx.update("UPDATE loyalty_lot_partitions SET held=held-600,redeemed=redeemed+600 WHERE lot_id=?", partial.lot)
        })
        val uncommittedRedeem = bound(db)
        assertEquals("23514", commitSqlState(db) { tx ->
            val source = redemptionSource(tx, uncommittedRedeem)
            val ledger = tx.queryForObject("INSERT INTO loyalty_ledger(wallet_id,source_application_id,movement,points,recorded_at) VALUES (?,?,'REDEEM',600,?::timestamptz) RETURNING id", Long::class.java, uncommittedRedeem.wallet, source, AT)!!
            tx.update("INSERT INTO loyalty_allocation_events(id,wallet_id,lot_id,ledger_id,kind,points,recorded_at) VALUES (?,?,?,?,'REDEEM',600,?::timestamptz)", UUID.randomUUID(), uncommittedRedeem.wallet, uncommittedRedeem.lot, ledger, AT)
            tx.update("UPDATE loyalty_lot_partitions SET held=held-600,redeemed=redeemed+600 WHERE lot_id=?", uncommittedRedeem.lot)
        })
        listOf("loyalty_source_applications", "loyalty_ledger", "loyalty_allocation_events").forEach { table ->
            assertThrows(DataAccessException::class.java) { db.execute("DELETE FROM $table WHERE false OR true") }
        }
    }

    private fun reconciliationAndReceipts(db: JdbcTemplate) {
        val pending = bound(db)
        val open = UUID.randomUUID()
        val openCommand = UUID.randomUUID()
        inTx(db) { tx ->
            reconcile(tx, pending)
            command(tx, pending, openCommand, "RECONCILIATION_REQUIRED", 409)
            settlementReceipt(tx, pending, openCommand, complete = true)
            tx.update("INSERT INTO loyalty_reconciliation_cases(id,order_id,reservation_id,opened_command_id,reason,opened_at) VALUES (?,?,?,?,'PAYMENT_PENDING',?::timestamptz)", open, pending.order, pending.reservation, openCommand, AT)
            tx.update("INSERT INTO loyalty_reconciliation_case_events(case_id,revision,state,command_id,recorded_at) VALUES (?,0,'OPEN',?,?::timestamptz)", open, openCommand, AT)
        }
        val missingAudit = bound(db)
        val missingAuditCommand = UUID.randomUUID()
        assertEquals("23514", commitSqlState(db) { tx ->
            command(tx, missingAudit, missingAuditCommand, "INVALID_STATE", 409)
            settlementReceipt(tx, missingAudit, missingAuditCommand, complete = false)
        })
        val wrongAggregate = bound(db)
        val foreign = bound(db)
        assertSqlState("23514") { inTx(db) { tx ->
            val id = UUID.randomUUID()
            command(tx, foreign, id, "INVALID_STATE", 409)
            settlementReceipt(tx, wrongAggregate, id, complete = true)
        } }
        val resolution = UUID.randomUUID()
        assertEquals("23514", commitSqlState(db) { tx ->
            redeem(tx, pending, 3, "RECONCILIATION_REQUIRED")
            command(tx, pending, resolution, "APPLIED", 200)
            tx.update("INSERT INTO loyalty_reconciliation_case_events(case_id,revision,state,command_id,recorded_at) VALUES (?,1,'RESOLVED_NO_EFFECT',?,?::timestamptz)", open, resolution, AT)
        })
        val applied = UUID.randomUUID()
        inTx(db) { tx ->
            redeem(tx, pending, 3, "RECONCILIATION_REQUIRED")
            command(tx, pending, applied, "APPLIED", 200)
            tx.update("INSERT INTO loyalty_reconciliation_case_events(case_id,revision,state,command_id,recorded_at) VALUES (?,1,'RESOLVED_EFFECT_APPLIED',?,?::timestamptz)", open, applied, AT)
        }
        assertSqlState("23514") { db.update("INSERT INTO loyalty_reconciliation_case_events(case_id,revision,state,command_id,recorded_at) VALUES (?,2,'RESOLVED_NO_EFFECT',?,?::timestamptz)", open, applied, AT) }
        listOf("loyalty_reconciliation_cases", "loyalty_reconciliation_case_events", "loyalty_settlement_receipts", "loyalty_settlement_audit").forEach { table ->
            val identity = if (table == "loyalty_reconciliation_cases") "id" else if (table == "loyalty_reconciliation_case_events") "case_id" else "command_id"
            listOf("UPDATE public.$table SET $identity=$identity", "DELETE FROM public.$table", "TRUNCATE public.$table CASCADE").forEach { sql -> assertThrows(DataAccessException::class.java) { db.execute(sql) } }
        }

        val conflict = releasedBound(db)
        val conflictApplication = application(db, conflict, attempt(db, conflict, "TERMINAL_UNPAID_VERIFIED"), "PAYMENT_CANCELLED")
        val blockedCase = UUID.randomUUID()
        val blockedCommand = UUID.randomUUID()
        assertEquals("23514", commitSqlState(db) { tx ->
            command(tx, conflict, blockedCommand, "RECONCILIATION_REQUIRED", 409)
            tx.update("INSERT INTO loyalty_reconciliation_cases(id,order_id,reservation_id,opened_command_id,reason,opened_at) VALUES (?,?,?,?,'LATE_ACCREDITATION_AFTER_RELEASE',?::timestamptz)", blockedCase, conflict.order, conflict.reservation, blockedCommand, AT)
            tx.update("INSERT INTO loyalty_reconciliation_case_events(case_id,revision,state,command_id,recorded_at) VALUES (?,0,'BLOCKED_CONFLICT',?,?::timestamptz)", blockedCase, blockedCommand, AT)
        })
        fence(db, conflict, conflictApplication)
        val lateCase = UUID.randomUUID()
        val lateCommand = UUID.randomUUID()
        inTx(db) { tx ->
            command(tx, conflict, lateCommand, "RECONCILIATION_REQUIRED", 409)
            tx.update("INSERT INTO loyalty_reconciliation_cases(id,order_id,reservation_id,opened_command_id,reason,opened_at) VALUES (?,?,?,?,'LATE_ACCREDITATION_AFTER_RELEASE',?::timestamptz)", lateCase, conflict.order, conflict.reservation, lateCommand, AT)
            tx.update("INSERT INTO loyalty_reconciliation_case_events(case_id,revision,state,command_id,recorded_at) VALUES (?,0,'BLOCKED_CONFLICT',?,?::timestamptz)", lateCase, lateCommand, AT)
        }
        assertEquals(1, db.queryForObject("SELECT count(*) FROM loyalty_reconciliation_case_events WHERE case_id=? AND state='BLOCKED_CONFLICT'", Int::class.java, lateCase))
    }

    private fun privileges(db: JdbcTemplate) {
        val tables = listOf("loyalty_reconciliation_cases", "loyalty_reconciliation_case_events", "loyalty_settlement_receipts", "loyalty_settlement_audit")
        tables.forEach { table ->
            assertEquals("storecore_migrator", db.queryForObject("SELECT pg_get_userbyid(relowner) FROM pg_class WHERE oid=?::regclass", String::class.java, "public.$table"))
            listOf("SELECT", "INSERT", "UPDATE", "DELETE", "TRUNCATE", "REFERENCES", "TRIGGER").forEach { privilege ->
                assertFalse(db.queryForObject("SELECT has_table_privilege('storecore_runtime',?,?)", Boolean::class.java, "public.$table", privilege)!!, "$table $privilege")
            }
            assertEquals(0, db.queryForObject("SELECT count(*) FROM pg_class c CROSS JOIN LATERAL aclexplode(c.relacl) a WHERE c.oid=?::regclass AND a.grantee=0", Int::class.java, "public.$table"), table)
        }
        HARDENED.filterNot { it.startsWith("loyalty_terminal_settle") }.forEach { signature ->
            assertFalse(db.queryForObject("SELECT has_function_privilege('storecore_runtime',?,'EXECUTE')", Boolean::class.java, "public.$signature")!!, signature)
        }
        assertFalse(db.queryForObject("SELECT has_function_privilege('storecore_runtime','public.loyalty_terminal_settle(uuid,bigint)','EXECUTE')", Boolean::class.java)!!)
        assertEquals("storecore_migrator", db.queryForObject("SELECT pg_get_userbyid(proowner) FROM pg_proc WHERE oid='public.loyalty_guard_attempt_after_terminal_authority()'::regprocedure", String::class.java))
        db.dataSource!!.connection.use { c -> c.createStatement().use { s ->
            s.execute("SET ROLE storecore_migrator")
            assertEquals("0A000", assertThrows(SQLException::class.java) { s.execute("SELECT public.loyalty_terminal_settle('${UUID.randomUUID()}',1)") }.sqlState)
        } }
    }

    private fun assertSqlState(state: String, action: () -> Unit) {
        val failure = assertThrows(Exception::class.java) { action() }
        val cause = generateSequence<Throwable>(failure) { it.cause }.filterIsInstance<SQLException>().first()
        assertEquals(state, cause.sqlState, cause.message)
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

    private fun rolledBack(db: JdbcTemplate, body: (JdbcTemplate) -> Unit) {
        db.dataSource!!.connection.use { connection ->
            connection.autoCommit = false
            try { body(JdbcTemplate(SingleConnectionDataSource(connection, true))) } finally { connection.rollback() }
        }
    }

    private fun commitSqlState(db: JdbcTemplate, body: (JdbcTemplate) -> Unit): String {
        db.dataSource!!.connection.use { connection ->
            connection.autoCommit = false
            body(JdbcTemplate(SingleConnectionDataSource(connection, true)))
            val failure = assertThrows(SQLException::class.java) { connection.commit() }
            connection.rollback()
            return failure.sqlState
        }
    }

    private fun state(db: JdbcTemplate, bound: Bound) = db.queryForObject("SELECT state FROM loyalty_reservation_states WHERE reservation_id=?", String::class.java, bound.reservation)!!

    private fun attempt(db: JdbcTemplate, bound: Bound, state: String): Long {
        val provider = UUID.randomUUID().toString()
        return db.queryForObject("INSERT INTO mp_checkout_attempts(order_id,payment_id,attempt_no,external_reference,idempotency_key,request_hash,amount,currency,snapshot,provider_order_id,state) VALUES (?,?,(SELECT coalesce(max(attempt_no),0)+1 FROM mp_checkout_attempts WHERE order_id=?),?,?,?,89410.03,'ARS','{}',?,?) RETURNING id",
            Long::class.java, bound.order, bound.payment, bound.order, UUID.randomUUID().toString(), UUID.randomUUID(), "c".repeat(64), provider, state)!!
    }

    private fun application(db: JdbcTemplate, bound: Bound, attempt: Long, transition: String): Long {
        val provider = db.queryForObject("SELECT provider_order_id FROM mp_checkout_attempts WHERE id=?", String::class.java, attempt)!!
        val inbox = db.queryForObject("INSERT INTO mp_order_notification_inbox(raw_topic,query_data_id,provider_order_id_candidate,x_request_id,signature_version,signature_result,envelope_redacted,disposition) VALUES ('order',?,?,?,'v1','ACCEPTED','{}','PROCESSABLE') RETURNING id", Long::class.java, provider, provider, UUID.randomUUID().toString())!!
        return db.queryForObject("INSERT INTO mp_order_commercial_applications(inbox_id,attempt_id,order_id,provider_order_id,transition,confirmed_amount,confirmed_currency,applied_at) VALUES (?,?,?,?,?,?,'ARS',?::timestamptz) RETURNING id",
            Long::class.java, inbox, attempt, bound.order, provider, transition, if (transition == "PAYMENT_ACCREDITED") "89410.03".toBigDecimal() else java.math.BigDecimal.ZERO, AT)!!
    }

    private fun fence(db: JdbcTemplate, bound: Bound, application: Long) =
        db.update("INSERT INTO loyalty_unpaid_retry_fences(order_id,reservation_id,application_id) VALUES (?,?,?)", bound.order, bound.reservation, application)

    private fun reversal(db: JdbcTemplate, attempt: Long, review: String) =
        db.update("INSERT INTO mp_order_reversal_cases(attempt_id,provider_order_id,kind,review_status,evidence_redacted) SELECT id,provider_order_id,'REFUND_PARTIAL',?,'{}'::jsonb FROM mp_checkout_attempts WHERE id=?", review, attempt)

    private fun witness(db: JdbcTemplate, bound: Bound, application: Long) {
        inTx(db) { tx ->
            tx.execute("SET LOCAL session_replication_role='replica'")
            tx.update("INSERT INTO loyalty_terminal_authority_witnesses(id,authority,application_id,order_id,customer_id,payment_id,attempt_id,inbox_id,provider_order_id,transition,currency,order_total_minor,confirmed_paid_minor,applied_at,observed_at,evidence_hash) SELECT ?,'VERIFIED_UNPAID',a.id,a.order_id,?,?,a.attempt_id,a.inbox_id,a.provider_order_id,a.transition,'ARS',8941003,0,a.applied_at,a.applied_at,? FROM mp_order_commercial_applications a WHERE a.id=?",
                UUID.randomUUID(), bound.customer, bound.payment, "d".repeat(64), application)
        }
    }

    private fun releasedBound(db: JdbcTemplate): Bound = bound(db).also { release(db, it) }

    private fun release(db: JdbcTemplate, bound: Bound) = inTx(db) { tx -> releaseIn(tx, bound, 2, "PAYMENT_PENDING", AT) }

    private fun releaseIn(tx: JdbcTemplate, bound: Bound, revision: Int, from: String, at: String, expire: Boolean = false, skipPartition: Boolean = false) {
        advance(tx, bound, "RELEASED", revision, from, at)
        if (skipPartition) return
        if (expire) {
            val source = UUID.randomUUID()
            tx.update("INSERT INTO loyalty_source_applications(id,wallet_id,source_type,source_id,policy_version,points,accepted_at) VALUES (?,?,'EXPIRY',?,'loyalty-policy-v1',600,?::timestamptz)", source, bound.wallet, source.toString(), at)
            val ledger = tx.queryForObject("INSERT INTO loyalty_ledger(wallet_id,source_application_id,movement,points,recorded_at) VALUES (?,?,'EXPIRE',600,?::timestamptz) RETURNING id", Long::class.java, bound.wallet, source, at)!!
            tx.update("INSERT INTO loyalty_allocation_events(id,wallet_id,lot_id,ledger_id,kind,points,recorded_at) VALUES (?,?,?,?,'EXPIRE',600,?::timestamptz)", UUID.randomUUID(), bound.wallet, bound.lot, ledger, at)
            tx.update("UPDATE loyalty_lot_partitions SET held=held-600,expired=expired+600 WHERE lot_id=?", bound.lot)
        } else {
            tx.update("UPDATE loyalty_lot_partitions SET free=free+600,held=held-600 WHERE lot_id=?", bound.lot)
        }
    }

    private fun advance(tx: JdbcTemplate, bound: Bound, to: String, revision: Int, from: String, at: String = AT) {
        tx.update("UPDATE loyalty_reservation_states SET state=?,revision=? WHERE reservation_id=?", to, revision, bound.reservation)
        tx.update("INSERT INTO loyalty_reservation_history(reservation_id,wallet_id,revision,from_state,to_state,recorded_at) VALUES (?,?,?,?,?,?::timestamptz)", bound.reservation, bound.wallet, revision, from, to, at)
    }

    private fun reconcile(tx: JdbcTemplate, bound: Bound) = advance(tx, bound, "RECONCILIATION_REQUIRED", 2, "PAYMENT_PENDING")

    private fun commitBound(db: JdbcTemplate, bound: Bound) = inTx(db) { tx -> redeem(tx, bound, 2, "PAYMENT_PENDING") }

    private fun redemptionSource(tx: JdbcTemplate, bound: Bound): UUID {
        accreditedAuthority(tx, bound)
        val source = UUID.randomUUID()
        tx.update("INSERT INTO loyalty_source_applications(id,wallet_id,source_type,source_id,policy_version,points,accepted_at) VALUES (?,?,'REDEMPTION',?,'loyalty-policy-v1',600,?::timestamptz)", source, bound.wallet, bound.reservation.toString(), AT)
        return source
    }

    private fun accreditedAuthority(tx: JdbcTemplate, bound: Bound, observedAt: String = AT) {
        val attempt = attempt(tx, bound, "ACCREDITED")
        val application = application(tx, bound, attempt, "PAYMENT_ACCREDITED")
        val witness = UUID.randomUUID()
        tx.update("INSERT INTO loyalty_terminal_authority_witnesses(id,authority,application_id,order_id,customer_id,payment_id,attempt_id,inbox_id,provider_order_id,transition,currency,order_total_minor,confirmed_paid_minor,applied_at,observed_at,evidence_hash) SELECT ?,'ACCREDITED',a.id,a.order_id,?,?,a.attempt_id,a.inbox_id,a.provider_order_id,a.transition,'ARS',8941003,8941003,a.applied_at,?::timestamptz,? FROM mp_order_commercial_applications a WHERE a.id=?",
            witness, bound.customer, bound.payment, observedAt, "d".repeat(64), application)
        tx.update("INSERT INTO loyalty_terminal_authority_attempts(witness_id,order_id,attempt_id,payment_id) VALUES (?,?,?,?)", witness, bound.order, attempt, bound.payment)
    }

    private fun redeem(tx: JdbcTemplate, bound: Bound, revision: Int, from: String) {
        advance(tx, bound, "COMMITTED", revision, from)
        val source = redemptionSource(tx, bound)
        val ledger = tx.queryForObject("INSERT INTO loyalty_ledger(wallet_id,source_application_id,movement,points,recorded_at) VALUES (?,?,'REDEEM',600,?::timestamptz) RETURNING id", Long::class.java, bound.wallet, source, AT)!!
        tx.update("INSERT INTO loyalty_allocation_events(id,wallet_id,lot_id,ledger_id,kind,points,recorded_at) VALUES (?,?,?,?,'REDEEM',600,?::timestamptz)", UUID.randomUUID(), bound.wallet, bound.lot, ledger, AT)
        tx.update("UPDATE loyalty_lot_partitions SET held=held-600,redeemed=redeemed+600 WHERE lot_id=?", bound.lot)
    }

    private fun command(tx: JdbcTemplate, bound: Bound, command: UUID, outcome: String, status: Int) {
        val snapshot = """{"snapshotType":"TERMINAL_SETTLEMENT","schemaVersion":1,"orderId":"${bound.order}"}"""
        tx.update("INSERT INTO loyalty_command_bindings(command_id,realm,actor_id,operation,aggregate_type,aggregate_ref,request_hash) VALUES (?,'SYSTEM',1,'TERMINAL_SETTLE','ORDER',?,?)", command, bound.order.toString(), "f".repeat(64))
        tx.update("INSERT INTO loyalty_command_receipts(command_id,outcome,original_http_status,before_snapshot,after_snapshot,recorded_at) VALUES (?,?,?,?::jsonb,?::jsonb,?::timestamptz)", command, outcome, status, snapshot, snapshot, AT)
    }

    private fun settlementReceipt(tx: JdbcTemplate, bound: Bound, command: UUID, complete: Boolean) {
        val snapshot = """{"snapshotType":"TERMINAL_SETTLEMENT","schemaVersion":1,"orderId":"${bound.order}"}"""
        tx.update("INSERT INTO loyalty_settlement_receipts(command_id,order_id,reservation_id,snapshot,recorded_at) VALUES (?,?,?,?::jsonb,?::timestamptz)", command, bound.order, bound.reservation, snapshot, AT)
        if (complete) tx.update("INSERT INTO loyalty_settlement_audit(command_id,order_id,recorded_at) VALUES (?,?,?::timestamptz)", command, bound.order, AT)
    }

    private fun insertOutcome(db: JdbcTemplate, order: Long, zero: Boolean = false): Int {
        val kind = if (zero) "ZERO_ELIGIBLE_EARNING" else "CREDITED"
        val points = if (zero) 0L else 1L
        val earning = if (zero) 0L else 100000L
        return db.update("INSERT INTO loyalty_accredited_earning_outcomes(order_id,policy_version,authority_witness_id,snapshot_revision,final_snapshot_hash,outcome,reason,earning_minor,points,recovery_applied,new_lot_issued,accepted_at,expires_at,recorded_at) SELECT ?,'loyalty-policy-v1',id,0,?,?,?,?,?,0,?,?::timestamptz,?::timestamptz,'2026-11-28T00:00:00Z' FROM loyalty_terminal_authority_witnesses WHERE order_id=?",
            order, "e".repeat(64), kind, kind, earning, points, points, if (zero) null else AT, if (zero) null else "2027-11-28T00:00:00Z", order)
    }

    private fun accredited(db: JdbcTemplate, reversalReview: String?, zero: Boolean = false): Long {
        val earning = if (zero) 0L else 100000L
        val customer = db.queryForObject("INSERT INTO customers(email,password_hash,first_name,last_name) VALUES (?,'\$argon2id\$fixture','Credit','Customer') RETURNING id", Long::class.java, "${UUID.randomUUID()}@example.test")!!
        val product = db.queryForObject("INSERT INTO products(name,slug,base_price) VALUES ('Credit',?,1000) RETURNING id", Long::class.java, UUID.randomUUID().toString())!!
        val variant = db.queryForObject("INSERT INTO product_variants(product_id,sku,label) VALUES (?,?,'Credit') RETURNING id", Long::class.java, product, UUID.randomUUID().toString())!!
        val profile = db.queryForObject("INSERT INTO catalog_loyalty_price_profiles(variant_id,revision,currency,gross_unit_minor,merchandise_unit_minor,excluded_tax_unit_minor,classification,evidence_kind,source_reference,admin_command_id,recorded_at) VALUES (?,1,'ARS',100000,100000,0,?,'MERCHANT_ACCOUNTANT_PROFILE','credit',?,'2026-11-28T00:00:00Z') RETURNING id", Long::class.java, variant, if (zero) "OUTLET" else "STANDARD", UUID.randomUUID())!!
        val key = UUID.randomUUID()
        val claim = db.queryForObject("INSERT INTO checkout_idempotency_claims(customer_id,checkout_idempotency_key,request_hash,checkout_snapshot) VALUES (?,?,?,'{}') RETURNING id", Long::class.java, customer, key, "a".repeat(64))!!
        var order = 0L
        db.dataSource!!.connection.use { connection ->
            connection.autoCommit = false
            val tx = JdbcTemplate(SingleConnectionDataSource(connection, true))
            order = tx.queryForObject("INSERT INTO orders(order_number,checkout_claim_id,checkout_idempotency_key,checkout_request_hash,customer_id,buyer_snapshot,checkout_snapshot,subtotal,total) VALUES (?,?,?,?,?,'{}','{}',1000,1000) RETURNING id", Long::class.java, UUID.randomUUID().toString(), claim, key, "a".repeat(64), customer)!!
            val item = tx.queryForObject("INSERT INTO order_items(order_id,variant_id,product_snapshot,quantity,original_unit_price,effective_unit_price,subtotal) VALUES (?,?,'{}',1,1000,1000,1000) RETURNING id", Long::class.java, order, variant)!!
            val payment = tx.queryForObject("INSERT INTO payments(order_id,external_reference,amount,status) VALUES (?,?,1000,'APPROVED') RETURNING id", Long::class.java, order, UUID.randomUUID().toString())!!
            tx.update("INSERT INTO loyalty_order_snapshots(order_id,payment_id,cart_fingerprint,policy_version,availability,net_subtotal_minor,shipping_minor,total_minor,discount_minor,final_earning_minor,recorded_at) VALUES (?,?,?,'loyalty-policy-v1','AVAILABLE',100000,0,100000,0,?,'2026-11-28T00:00:00Z')", order, payment, "b".repeat(64), earning)
            tx.update("INSERT INTO loyalty_order_lines(order_id,order_item_id,cart_item_id,variant_id,profile_id,profile_revision,quantity,original_unit_minor,effective_unit_minor,gross_minor,merchandise_minor,excluded_tax_minor,eligible_minor,allocated_discount_minor,payable_minor,final_earning_minor,classification,existing_discount_state) VALUES (?,?,1,?,?,1,1,100000,100000,100000,100000,0,?,0,100000,?,?,'NONE')", order, item, variant, profile, earning, earning, if (zero) "OUTLET" else "STANDARD")
            val provider = UUID.randomUUID().toString()
            val attempt = tx.queryForObject("INSERT INTO mp_checkout_attempts(order_id,payment_id,attempt_no,external_reference,idempotency_key,request_hash,amount,currency,snapshot,provider_order_id,state) VALUES (?,?,1,?,?,?,1000,'ARS','{}',?,'ACCREDITED') RETURNING id", Long::class.java, order, payment, UUID.randomUUID().toString(), UUID.randomUUID(), "c".repeat(64), provider)!!
            val inbox = tx.queryForObject("INSERT INTO mp_order_notification_inbox(raw_topic,query_data_id,provider_order_id_candidate,x_request_id,signature_version,signature_result,envelope_redacted,disposition) VALUES ('order',?,?,?,'v1','ACCEPTED','{}','PROCESSABLE') RETURNING id", Long::class.java, provider, provider, UUID.randomUUID().toString())!!
            val application = tx.queryForObject("INSERT INTO mp_order_commercial_applications(inbox_id,attempt_id,order_id,provider_order_id,transition,confirmed_amount,confirmed_currency,applied_at) VALUES (?,?,?,?,'PAYMENT_ACCREDITED',1000,'ARS','2026-11-28T00:00:00.500Z') RETURNING id", Long::class.java, inbox, attempt, order, provider)!!
            val witness = UUID.randomUUID()
            tx.update("INSERT INTO loyalty_terminal_authority_witnesses(id,authority,application_id,order_id,customer_id,payment_id,attempt_id,inbox_id,provider_order_id,transition,currency,order_total_minor,confirmed_paid_minor,applied_at,observed_at,evidence_hash) VALUES (?,'ACCREDITED',?,?,?,?,?,?,?,'PAYMENT_ACCREDITED','ARS',100000,100000,'2026-11-28T00:00:00.500Z','2026-11-28T00:00:00.750Z',?)", witness, application, order, customer, payment, attempt, inbox, provider, "d".repeat(64))
            tx.update("INSERT INTO loyalty_terminal_authority_attempts(witness_id,order_id,attempt_id,payment_id) VALUES (?,?,?,?)", witness, order, attempt, payment)
            if (reversalReview != null) reversal(tx, attempt, reversalReview)
            connection.commit()
        }
        return order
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

    private fun unboundQuote(db: JdbcTemplate): Bound {
        var result: Bound? = null
        inTx(db) { tx ->
            val (wallet, lot) = issue(tx)
            result = Bound(0, 0, quote(tx, wallet, lot, exact = false), wallet, lot, 0)
        }
        return result!!
    }

    private fun quote(jdbc: JdbcTemplate, wallet: Long, lot: Long, exact: Boolean = true): UUID {
        val id = UUID.randomUUID()
        jdbc.update("INSERT INTO loyalty_reservations(id,wallet_id,cart_fingerprint,cart_revision,wallet_revision,points,created_at,expires_at) VALUES (?,?,?,0,0,600,'2026-11-26T00:00:00Z','2026-11-26T00:15:00Z')", id, wallet, if (exact) "a".repeat(64) else null)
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
