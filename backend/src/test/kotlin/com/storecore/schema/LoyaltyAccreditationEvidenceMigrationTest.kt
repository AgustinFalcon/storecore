package com.storecore.schema

import org.flywaydb.core.Flyway
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test
import org.springframework.dao.DataAccessException
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.jdbc.datasource.DriverManagerDataSource
import org.springframework.jdbc.datasource.SingleConnectionDataSource
import org.testcontainers.containers.PostgreSQLContainer
import java.util.UUID

class LoyaltyAccreditationEvidenceMigrationTest {
    @Test fun `clean install and V47 upgrade preserve history and protect non operative evidence`() {
        listOf(false, true).forEach { upgrade ->
            PostgreSQLContainer<Nothing>("postgres:16-alpine").use { pg ->
                pg.start()
                val db = JdbcTemplate(DriverManagerDataSource(pg.jdbcUrl, pg.username, pg.password))
                fun migration(version: String) = Flyway.configure().dataSource(pg.jdbcUrl, pg.username, pg.password)
                    .locations("classpath:db/migration").target(version).load()
                if (upgrade) {
                    migration("47").migrate()
                    historicalReceipt(db)
                }
                val history = if (upgrade) db.queryForList("SELECT version,script,checksum FROM flyway_schema_history ORDER BY installed_rank") else emptyList()
                val receipts = if (upgrade) db.queryForList("SELECT * FROM loyalty_command_receipts ORDER BY command_id") else emptyList()
                val reservations = if (upgrade) db.queryForList("SELECT * FROM loyalty_reservations ORDER BY id") else emptyList()
                assertEquals("48", migration("48").migrate().targetSchemaVersion.toString())
                assertEquals(history, db.queryForList("SELECT version,script,checksum FROM flyway_schema_history ORDER BY installed_rank").take(history.size))
                assertEquals(receipts,db.queryForList("SELECT * FROM loyalty_command_receipts ORDER BY command_id"))
                assertEquals(reservations,db.queryForList("SELECT * FROM loyalty_reservations ORDER BY id"))
                rowConstraints(db)
                listOf("loyalty_terminal_authority_witnesses", "loyalty_terminal_authority_attempts", "loyalty_accredited_earning_outcomes").forEach { table ->
                    assertEquals(1, db.queryForObject("SELECT count(*) FROM public.$table", Int::class.java))
                    listOf("SELECT","INSERT","UPDATE","DELETE","TRUNCATE","REFERENCES","TRIGGER").forEach { privilege ->
                        assertFalse(db.queryForObject("SELECT has_table_privilege('storecore_runtime',?,?)", Boolean::class.java, table, privilege)!!)
                    }
                    assertThrows(DataAccessException::class.java) { db.execute("TRUNCATE public.$table CASCADE") }
                    assertEquals(2,db.queryForObject("SELECT count(*) FROM pg_trigger WHERE tgrelid=?::regclass AND NOT tgisinternal AND (tgtype & 2)=2 AND (tgtype & (8|16|32))<>0",Int::class.java,table))
                }
                availableOutcomeShape(db, zero=false)
                availableOutcomeShape(db, zero=true)
                assertEquals(0, db.queryForObject("SELECT count(*) FROM pg_proc WHERE proname IN ('loyalty_validate_terminal_witness','loyalty_validate_terminal_attempt','loyalty_check_terminal_attempts','loyalty_validate_earning_outcome') AND (prosecdef OR proconfig IS NULL OR has_function_privilege('storecore_runtime',oid,'EXECUTE'))", Int::class.java))
                assertEquals("DISABLED", db.queryForObject("SELECT state FROM module_configurations WHERE module_code='LOYALTY'",String::class.java))
                migration("48").validate()
                assertEquals(0, migration("48").migrate().migrationsExecuted)
            }
        }
    }

    private fun historicalReceipt(db: JdbcTemplate) {
        val customer=db.queryForObject("INSERT INTO customers(email,password_hash,first_name,last_name) VALUES (?,'\$argon2id\$fixture','Historical','Customer') RETURNING id",Long::class.java,"${UUID.randomUUID()}@example.test")!!
        val wallet=db.queryForObject("INSERT INTO loyalty_wallets(customer_id) VALUES (?) RETURNING id",Long::class.java,customer)!!
        val command=UUID.randomUUID()
        db.dataSource!!.connection.use { connection ->
            connection.autoCommit=false
            val tx=JdbcTemplate(SingleConnectionDataSource(connection,true))
            val source=UUID.randomUUID()
            tx.update("INSERT INTO loyalty_source_applications(id,wallet_id,source_type,source_id,policy_version,points,accepted_at) VALUES (?,?,'ADMIN_ADJUSTMENT',?,'loyalty-policy-v1',1,'2026-11-27T00:00:00Z')",source,wallet,source.toString())
            val ledger=tx.queryForObject("INSERT INTO loyalty_ledger(wallet_id,source_application_id,movement,direction,points,recorded_at) VALUES (?,?,'MANUAL_ADJUSTMENT','CREDIT',1,'2026-11-27T00:00:00Z') RETURNING id",Long::class.java,wallet,source)!!
            val lot=tx.queryForObject("INSERT INTO loyalty_lots(wallet_id,ledger_id,issued,accepted_at,expires_at) VALUES (?,?,1,'2026-11-27T00:00:00Z','2027-11-27T00:00:00Z') RETURNING id",Long::class.java,wallet,ledger)!!
            tx.update("INSERT INTO loyalty_lot_partitions(lot_id,wallet_id,issued,free,held,redeemed,expired,reversed) VALUES (?,?,1,0,1,0,0,0)",lot,wallet)
            tx.update("INSERT INTO loyalty_allocation_events(id,wallet_id,lot_id,ledger_id,kind,points,recorded_at) VALUES (?,?,?,?,'ISSUE',1,'2026-11-27T00:00:00Z')",UUID.randomUUID(),wallet,lot,ledger)
            val reservation=UUID.randomUUID()
            tx.update("INSERT INTO loyalty_reservations(id,wallet_id,cart_revision,wallet_revision,points,created_at,expires_at) VALUES (?,?,0,0,1,'2026-11-27T00:00:00Z','2026-11-27T00:15:00Z')",reservation,wallet)
            tx.update("INSERT INTO loyalty_reservation_allocations(reservation_id,wallet_id,lot_id,ordinal,points) VALUES (?,?,?,1,1)",reservation,wallet,lot)
            tx.update("INSERT INTO loyalty_reservation_states(reservation_id,wallet_id,state,revision) VALUES (?,?,'QUOTED',0)",reservation,wallet)
            tx.update("INSERT INTO loyalty_reservation_history(reservation_id,wallet_id,revision,from_state,to_state,recorded_at) VALUES (?,?,0,NULL,'QUOTED','2026-11-27T00:00:00Z')",reservation,wallet)
            connection.commit()
        }
        db.update("INSERT INTO loyalty_command_bindings(command_id,realm,actor_id,operation,aggregate_type,aggregate_ref,request_hash) VALUES (?,'SYSTEM',1,'MATERIALIZE_EXPIRY','WALLET',?,?)",command,wallet.toString(),"a".repeat(64))
        db.update("INSERT INTO loyalty_command_receipts(command_id,outcome,original_http_status,before_snapshot,after_snapshot,recorded_at) VALUES (?,'REVISION_CONFLICT',409,'{}','{}','2026-11-27T00:00:00Z')",command)
    }

    private fun rowConstraints(db: JdbcTemplate) {
        val ledgerBefore=db.queryForObject("SELECT count(*) FROM loyalty_ledger",Int::class.java)
        val lotsBefore=db.queryForObject("SELECT count(*) FROM loyalty_lots",Int::class.java)
        val customer = db.queryForObject("INSERT INTO customers(email,password_hash,first_name,last_name) VALUES (?,'\$argon2id\$fixture','Evidence','Customer') RETURNING id", Long::class.java, "${UUID.randomUUID()}@example.test")!!
        val key = UUID.randomUUID()
        val claim = db.queryForObject("INSERT INTO checkout_idempotency_claims(customer_id,checkout_idempotency_key,request_hash,checkout_snapshot) VALUES (?,?,?,'{}') RETURNING id",Long::class.java,customer,key,"a".repeat(64))!!
        var order = 0L
        var payment = 0L
        db.dataSource!!.connection.use { connection ->
            connection.autoCommit=false
            val tx=JdbcTemplate(SingleConnectionDataSource(connection,true))
            order=tx.queryForObject("INSERT INTO orders(order_number,checkout_claim_id,checkout_idempotency_key,checkout_request_hash,customer_id,buyer_snapshot,checkout_snapshot,subtotal,total) VALUES (?,?,?,?,?,'{}','{}',30,30) RETURNING id",Long::class.java,UUID.randomUUID().toString(),claim,key,"a".repeat(64),customer)!!
            payment=tx.queryForObject("INSERT INTO payments(order_id,external_reference,amount,status) VALUES (?,?,30,'APPROVED') RETURNING id",Long::class.java,order,UUID.randomUUID().toString())!!
            tx.update("INSERT INTO loyalty_order_snapshots(order_id,payment_id,cart_fingerprint,policy_version,availability,unavailable_reason,net_subtotal_minor,shipping_minor,total_minor,discount_minor,recorded_at) VALUES (?,?,?,'loyalty-policy-v1','UNAVAILABLE','MISSING_PROFILE',3000,0,3000,0,'2026-11-28T00:00:00Z')",order,payment,"b".repeat(64))
            connection.commit()
        }
        val provider=UUID.randomUUID().toString()
        val attempt=db.queryForObject("INSERT INTO mp_checkout_attempts(order_id,payment_id,attempt_no,external_reference,idempotency_key,request_hash,amount,currency,snapshot,provider_order_id,state) VALUES (?,?,1,?,?,?,30,'ARS','{}',?,'ACCREDITED') RETURNING id",Long::class.java,order,payment,UUID.randomUUID().toString(),UUID.randomUUID(),"c".repeat(64),provider)!!
        val inbox=db.queryForObject("INSERT INTO mp_order_notification_inbox(raw_topic,query_data_id,provider_order_id_candidate,x_request_id,signature_version,signature_result,envelope_redacted,disposition) VALUES ('order',?,?,?,'v1','ACCEPTED','{}','PROCESSABLE') RETURNING id",Long::class.java,provider,provider,UUID.randomUUID().toString())!!
        val application=db.queryForObject("INSERT INTO mp_order_commercial_applications(inbox_id,attempt_id,order_id,provider_order_id,transition,confirmed_amount,confirmed_currency,applied_at) VALUES (?,?,?,?,'PAYMENT_ACCREDITED',30,'ARS','2026-11-28T00:00:00.500Z') RETURNING id",Long::class.java,inbox,attempt,order,provider)!!
        val witness=UUID.randomUUID()
        fun insertWitness(hash:String="d".repeat(64),paid:Long=3000,owner:Long=customer,observed:String="2026-11-28T00:00:00.750Z")=db.update("INSERT INTO loyalty_terminal_authority_witnesses(id,authority,application_id,order_id,customer_id,payment_id,attempt_id,inbox_id,provider_order_id,transition,currency,order_total_minor,confirmed_paid_minor,applied_at,observed_at,evidence_hash) VALUES (?,'ACCREDITED',?,?,?,?,?,?,?,'PAYMENT_ACCREDITED','ARS',3000,?,'2026-11-28T00:00:00.500Z',?::timestamptz,?)",witness,application,order,owner,payment,attempt,inbox,provider,paid,observed,hash)
        assertThrows(DataAccessException::class.java) { insertWitness(hash="D".repeat(64)) }
        assertThrows(DataAccessException::class.java) { insertWitness(paid=0) }
        assertThrows(DataAccessException::class.java) { insertWitness(owner=customer+1000) }
        assertThrows(DataAccessException::class.java) { insertWitness(observed="2026-11-28T00:00:00.250Z") }
        assertThrows(DataAccessException::class.java) { insertWitness() } // Missing order-wide attempt membership.
        db.dataSource!!.connection.use { connection ->
            connection.autoCommit=false
            val tx=JdbcTemplate(SingleConnectionDataSource(connection,true))
            tx.update("INSERT INTO loyalty_terminal_authority_witnesses(id,authority,application_id,order_id,customer_id,payment_id,attempt_id,inbox_id,provider_order_id,transition,currency,order_total_minor,confirmed_paid_minor,applied_at,observed_at,evidence_hash) VALUES (?,'ACCREDITED',?,?,?,?,?,?,?,'PAYMENT_ACCREDITED','ARS',3000,3000,'2026-11-28T00:00:00.500Z','2026-11-28T00:00:00.750Z',?)",witness,application,order,customer,payment,attempt,inbox,provider,"d".repeat(64))
            tx.update("INSERT INTO loyalty_terminal_authority_attempts(witness_id,order_id,attempt_id,payment_id) VALUES (?,?,?,?)",witness,order,attempt,payment)
            connection.commit()
        }
        assertThrows(DataAccessException::class.java) { insertWitness() }
        fun outcome(kind:String="CHECKOUT_EVIDENCE_UNAVAILABLE",basis:Long?=null,points:Long=0,hash:String="e".repeat(64))=db.update("INSERT INTO loyalty_accredited_earning_outcomes(order_id,policy_version,authority_witness_id,snapshot_revision,final_snapshot_hash,outcome,reason,earning_minor,points,recorded_at) VALUES (?,'loyalty-policy-v1',?,0,?,?,?,?,?,'2026-11-28T00:00:00Z')",order,witness,hash,kind,kind,basis,points)
        assertThrows(DataAccessException::class.java) { outcome("UNKNOWN") }
        assertThrows(DataAccessException::class.java) { outcome("CREDITED",3000,1) }
        assertThrows(DataAccessException::class.java) { outcome("ZERO_ELIGIBLE_EARNING",0) }
        assertThrows(DataAccessException::class.java) { outcome(hash="e".repeat(63)) }
        outcome()
        assertThrows(DataAccessException::class.java) { outcome() }
        assertEquals(ledgerBefore,db.queryForObject("SELECT count(*) FROM loyalty_ledger",Int::class.java))
        assertEquals(lotsBefore,db.queryForObject("SELECT count(*) FROM loyalty_lots",Int::class.java))
        listOf("loyalty_terminal_authority_witnesses","loyalty_terminal_authority_attempts","loyalty_accredited_earning_outcomes").forEach { table ->
            listOf("UPDATE $table SET order_id=order_id","DELETE FROM $table").forEach { sql -> assertThrows(DataAccessException::class.java) { db.execute(sql) } }
        }
        val lateAttempt=db.queryForObject("INSERT INTO mp_checkout_attempts(order_id,payment_id,attempt_no,external_reference,idempotency_key,request_hash,amount,currency,snapshot,state) VALUES (?,?,2,?,?,?,30,'ARS','{}','SUPERSEDED') RETURNING id",Long::class.java,order,payment,UUID.randomUUID().toString(),UUID.randomUUID(),"f".repeat(64))!!
        assertThrows(DataAccessException::class.java) {
            db.update("INSERT INTO loyalty_terminal_authority_attempts(witness_id,order_id,attempt_id,payment_id) VALUES (?,?,?,?)",witness,order,lateAttempt,payment)
        }
    }

    private fun availableOutcomeShape(db: JdbcTemplate, zero: Boolean) {
        val issuanceTables=listOf("loyalty_source_applications","loyalty_ledger","loyalty_lots")
        val issuanceBefore=issuanceTables.associateWith { db.queryForObject("SELECT count(*) FROM public.$it",Int::class.java) }
        val earning = if (zero) 0L else 100000L
        val classification = if (zero) "OUTLET" else "STANDARD"
        val customer=db.queryForObject("INSERT INTO customers(email,password_hash,first_name,last_name) VALUES (?,'\$argon2id\$fixture','Recovery','Customer') RETURNING id",Long::class.java,"${UUID.randomUUID()}@example.test")!!
        val product=db.queryForObject("INSERT INTO products(name,slug,base_price) VALUES ('Recovery',?,1000) RETURNING id",Long::class.java,UUID.randomUUID().toString())!!
        val variant=db.queryForObject("INSERT INTO product_variants(product_id,sku,label) VALUES (?,?,'Recovery') RETURNING id",Long::class.java,product,UUID.randomUUID().toString())!!
        val profile=db.queryForObject("INSERT INTO catalog_loyalty_price_profiles(variant_id,revision,currency,gross_unit_minor,merchandise_unit_minor,excluded_tax_unit_minor,classification,evidence_kind,source_reference,admin_command_id,recorded_at) VALUES (?,1,'ARS',100000,100000,0,?,'MERCHANT_ACCOUNTANT_PROFILE','recovery',?,'2026-11-28T00:00:00Z') RETURNING id",Long::class.java,variant,classification,UUID.randomUUID())!!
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
            tx.update("INSERT INTO loyalty_order_snapshots(order_id,payment_id,cart_fingerprint,policy_version,availability,net_subtotal_minor,shipping_minor,total_minor,discount_minor,final_earning_minor,recorded_at) VALUES (?,?,?,'loyalty-policy-v1','AVAILABLE',100000,0,100000,0,?,'2026-11-28T00:00:00Z')",order,payment,"b".repeat(64),earning)
            tx.update("INSERT INTO loyalty_order_lines(order_id,order_item_id,cart_item_id,variant_id,profile_id,profile_revision,quantity,original_unit_minor,effective_unit_minor,gross_minor,merchandise_minor,excluded_tax_minor,eligible_minor,allocated_discount_minor,payable_minor,final_earning_minor,classification,existing_discount_state) VALUES (?,?,1,?,?,1,1,100000,100000,100000,100000,0,?,0,100000,?,?,'NONE')",order,item,variant,profile,earning,earning,classification)
            val provider=UUID.randomUUID().toString()
            val attempt=tx.queryForObject("INSERT INTO mp_checkout_attempts(order_id,payment_id,attempt_no,external_reference,idempotency_key,request_hash,amount,currency,snapshot,provider_order_id,state) VALUES (?,?,1,?,?,?,1000,'ARS','{}',?,'ACCREDITED') RETURNING id",Long::class.java,order,payment,UUID.randomUUID().toString(),UUID.randomUUID(),"c".repeat(64),provider)!!
            val inbox=tx.queryForObject("INSERT INTO mp_order_notification_inbox(raw_topic,query_data_id,provider_order_id_candidate,x_request_id,signature_version,signature_result,envelope_redacted,disposition) VALUES ('order',?,?,?,'v1','ACCEPTED','{}','PROCESSABLE') RETURNING id",Long::class.java,provider,provider,UUID.randomUUID().toString())!!
            val application=tx.queryForObject("INSERT INTO mp_order_commercial_applications(inbox_id,attempt_id,order_id,provider_order_id,transition,confirmed_amount,confirmed_currency,applied_at) VALUES (?,?,?,?,'PAYMENT_ACCREDITED',1000,'ARS','2026-11-28T00:00:00.500Z') RETURNING id",Long::class.java,inbox,attempt,order,provider)!!
            tx.update("INSERT INTO loyalty_terminal_authority_witnesses(id,authority,application_id,order_id,customer_id,payment_id,attempt_id,inbox_id,provider_order_id,transition,currency,order_total_minor,confirmed_paid_minor,applied_at,observed_at,evidence_hash) VALUES (?,'ACCREDITED',?,?,?,?,?,?,?,'PAYMENT_ACCREDITED','ARS',100000,100000,'2026-11-28T00:00:00.500Z','2026-11-28T00:00:00.750Z',?)",witness,application,order,customer,payment,attempt,inbox,provider,"d".repeat(64))
            tx.update("INSERT INTO loyalty_terminal_authority_attempts(witness_id,order_id,attempt_id,payment_id) VALUES (?,?,?,?)",witness,order,attempt,payment)
            connection.commit()
        }
        // This is an immutable structural plan, not V41 issuance. E2 owns ledger/recovery closure.
        val kind=if (zero) "ZERO_ELIGIBLE_EARNING" else "CREDITED"
        val points=if (zero) 0L else 1L
        fun outcome(recovery:Long=points,issued:Long=0,expiry:String?=if (zero) null else "2027-11-28T00:00:00Z")=db.update("INSERT INTO loyalty_accredited_earning_outcomes(order_id,policy_version,authority_witness_id,snapshot_revision,final_snapshot_hash,outcome,reason,earning_minor,points,recovery_applied,new_lot_issued,accepted_at,expires_at,recorded_at) VALUES (?,'loyalty-policy-v1',?,0,?,?,?,?,?,?,?,?::timestamptz,?::timestamptz,'2026-11-28T00:00:00Z')",order,witness,"e".repeat(64),kind,kind,earning,points,recovery,issued,if (zero) null else "2026-11-28T00:00:00Z",expiry)
        assertThrows(DataAccessException::class.java) { outcome(1,1) }
        assertThrows(DataAccessException::class.java) { outcome(expiry="2027-11-29T00:00:00Z") }
        outcome()
        assertEquals(1,db.queryForObject("SELECT count(*) FROM loyalty_accredited_earning_outcomes WHERE order_id=? AND points=recovery_applied AND new_lot_issued=0",Int::class.java,order))
        issuanceTables.forEach { table ->
            assertEquals(issuanceBefore[table],db.queryForObject("SELECT count(*) FROM public.$table",Int::class.java))
        }
    }
}



