package com.storecore.schema

import com.storecore.loyalty.domain.LoyaltyReservationState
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

class LoyaltyTerminalSettlementMigrationTest {
    @Test fun `clean install leaves terminal settlement dormant`() = verify(false)
    @Test fun `V48 upgrade preserves historical reservations receipts and checksums`() = verify(true)

    private fun verify(upgrade: Boolean) {
        PostgreSQLContainer<Nothing>("postgres:16-alpine").use { pg ->
            pg.start()
            val db=JdbcTemplate(DriverManagerDataSource(pg.jdbcUrl,pg.username,pg.password))
            fun migration(version:String)=Flyway.configure().dataSource(pg.jdbcUrl,pg.username,pg.password)
                .locations("classpath:db/migration").target(version).load()
            if (upgrade) { migration("48").migrate(); historicalReceipt(db) }
            val tables=listOf("flyway_schema_history","loyalty_reservations","loyalty_reservation_states","loyalty_reservation_history","loyalty_command_bindings","loyalty_command_receipts")
            fun preservedRows(table:String)=db.queryForList("SELECT * FROM $table"+
                (if(table=="flyway_schema_history") " WHERE version::int<=48" else "")+" ORDER BY 1,2,3")
            val before=if(upgrade) tables.associateWith { preservedRows(it) } else emptyMap()
            assertEquals("49",migration("49").migrate().targetSchemaVersion.toString())
            before.forEach { (table,rows) ->
                val after=preservedRows(table)
                assertEquals(rows.size,after.size,table)
                assertEquals(rows,after,table)
            }
            commandArms(db)
            dormantAuthority(db)
            fencePrivileges(db)
            fenceCorrelation(db)
            assertEquals("DISABLED",db.queryForObject("SELECT state FROM module_configurations WHERE module_code='LOYALTY'",String::class.java))
            migration("49").validate()
            assertEquals(0,migration("49").migrate().migrationsExecuted)
        }
    }

    private fun commandArms(db:JdbcTemplate) {
        val arms=listOf(Triple("USER","ADMIN_ADJUSTMENT","WALLET"),Triple("SYSTEM","MATERIALIZE_EXPIRY","WALLET"),
            Triple("CUSTOMER","CREATE_RESERVATION","WALLET"),Triple("CUSTOMER","CANCEL_RESERVATION","RESERVATION"),
            Triple("SYSTEM","EXPIRE_RESERVATION","RESERVATION"),Triple("USER","APPEND_PRICE_PROFILE","CATALOG_VARIANT"),
            Triple("SYSTEM","TERMINAL_SETTLE","ORDER"))
        fun insert(realm:String,operation:String,type:String,ref:String)=db.update("INSERT INTO loyalty_command_bindings(command_id,realm,actor_id,operation,aggregate_type,aggregate_ref,request_hash) VALUES (?,?,1,?,?,?,?)",UUID.randomUUID(),realm,operation,type,ref,"a".repeat(64))
        arms.forEach { (realm,operation,type) -> insert(realm,operation,type,if(type=="RESERVATION") UUID.randomUUID().toString() else "1") }
        insert("SYSTEM","TERMINAL_SETTLE","ORDER",Long.MAX_VALUE.toString())
        listOf("0","-1","01","+1","1.0"," 1","1 ","9223372036854775808","1e2",UUID.randomUUID().toString()).forEach { ref ->
            assertThrows(DataAccessException::class.java) { insert("SYSTEM","TERMINAL_SETTLE","ORDER",ref) }
        }
        listOf("USER","CUSTOMER").forEach { realm -> assertThrows(DataAccessException::class.java) { insert(realm,"TERMINAL_SETTLE","ORDER","1") } }
        assertThrows(DataAccessException::class.java) { insert("SYSTEM","MATERIALIZE_EXPIRY","ORDER","1") }
        assertThrows(DataAccessException::class.java) { insert("SYSTEM","TERMINAL_SETTLE","WALLET","1") }
    }

    private fun dormantAuthority(db:JdbcTemplate) {
        assertEquals(1,db.queryForObject("SELECT count(*) FROM pg_proc p JOIN pg_namespace n ON n.oid=p.pronamespace WHERE n.nspname='public' AND p.proname='loyalty_terminal_settle'",Int::class.java))
        val definition=db.queryForMap("SELECT pg_get_userbyid(proowner) owner,prosecdef,proisstrict,prorettype::regtype::text result,proconfig::text config FROM pg_proc WHERE oid='public.loyalty_terminal_settle(uuid,bigint)'::regprocedure")
        assertEquals("storecore_migrator",definition["owner"])
        assertEquals(true,definition["prosecdef"])
        assertEquals(false,definition["proisstrict"])
        assertEquals("jsonb",definition["result"])
        assertEquals("{\"search_path=pg_catalog, public, pg_temp\"}",definition["config"])
        assertEquals(0,db.queryForObject("SELECT count(*) FROM pg_proc p CROSS JOIN LATERAL aclexplode(p.proacl) a WHERE p.oid='public.loyalty_terminal_settle(uuid,bigint)'::regprocedure AND a.grantee<>p.proowner",Int::class.java))
        val tables=listOf("loyalty_command_bindings","loyalty_command_receipts","loyalty_ledger","loyalty_lots","loyalty_unpaid_retry_fences","loyalty_accredited_earning_outcomes")
        val counts=tables.associateWith { db.queryForObject("SELECT count(*) FROM $it",Int::class.java) }
        db.dataSource!!.connection.use { c -> c.createStatement().use { s ->
            s.execute("SET ROLE storecore_runtime")
            assertEquals("42501",assertThrows(SQLException::class.java) { s.execute("SELECT public.loyalty_terminal_settle(NULL,NULL)") }.sqlState)
            s.execute("RESET ROLE")
            s.execute("SET ROLE storecore_migrator")
            listOf("NULL,NULL","NULL,1","'${UUID.randomUUID()}',NULL","'${UUID.randomUUID()}',1").forEach { args ->
                val failure=assertThrows(SQLException::class.java) { s.execute("SELECT public.loyalty_terminal_settle($args)") }
                assertEquals("0A000",failure.sqlState)
                assertTrue(failure.message!!.contains("LOYALTY_TERMINAL_SETTLEMENT_NOT_ACTIVATED"))
            }
        } }
        counts.forEach { (table,count) -> assertEquals(count,db.queryForObject("SELECT count(*) FROM $table",Int::class.java)) }
    }

    private fun fencePrivileges(db:JdbcTemplate) {
        assertTrue(db.queryForObject("SELECT has_table_privilege('storecore_runtime','public.loyalty_unpaid_retry_fences','SELECT')",Boolean::class.java)!!)
        listOf("INSERT","UPDATE","DELETE","TRUNCATE","REFERENCES","TRIGGER").forEach { privilege ->
            assertFalse(db.queryForObject("SELECT has_table_privilege('storecore_runtime','public.loyalty_unpaid_retry_fences',?)",Boolean::class.java,privilege)!!)
        }
        db.dataSource!!.connection.use { c -> c.createStatement().use { s ->
            s.execute("SET ROLE storecore_runtime")
            s.execute("SELECT * FROM public.loyalty_unpaid_retry_fences")
            listOf("INSERT INTO public.loyalty_unpaid_retry_fences(order_id,reservation_id,application_id) VALUES (1,'${UUID.randomUUID()}',1)","UPDATE public.loyalty_unpaid_retry_fences SET order_id=order_id","DELETE FROM public.loyalty_unpaid_retry_fences","TRUNCATE public.loyalty_unpaid_retry_fences").forEach { sql ->
                assertEquals("42501",assertThrows(SQLException::class.java) { s.execute(sql) }.sqlState)
            }
        } }
        assertThrows(DataAccessException::class.java) { db.execute("TRUNCATE public.loyalty_unpaid_retry_fences") }
        assertThrows(DataAccessException::class.java) { db.update("INSERT INTO loyalty_unpaid_retry_fences(order_id,reservation_id,application_id) VALUES (1,?,1)",UUID.randomUUID()) }
    }

    private fun fenceCorrelation(db:JdbcTemplate) {
        val product=db.queryForObject("INSERT INTO products(name,slug,base_price) VALUES ('Fence',?,30000.01) RETURNING id",Long::class.java,UUID.randomUUID().toString())!!
        val variant=db.queryForObject("INSERT INTO product_variants(product_id,sku,label) VALUES (?,?,'Fence') RETURNING id",Long::class.java,product,UUID.randomUUID().toString())!!
        var profile=0L
        (1..3).forEach { revision -> profile=db.queryForObject("INSERT INTO catalog_loyalty_price_profiles(variant_id,revision,currency,gross_unit_minor,merchandise_unit_minor,excluded_tax_unit_minor,classification,evidence_kind,source_reference,admin_command_id,recorded_at) VALUES (?,?,'ARS',3000001,2500001,500000,'STANDARD','MERCHANT_ACCOUNTANT_PROFILE','fence',?,'2026-11-26T00:00:00Z') RETURNING id",Long::class.java,variant,revision,UUID.randomUUID())!! }
        lateinit var reservation:UUID
        var order=0L
        var payment=0L
        db.dataSource!!.connection.use { c ->
            c.autoCommit=false
            val tx=JdbcTemplate(SingleConnectionDataSource(c,true))
            val (wallet,lot)=issue(tx)
            reservation=quote(tx,wallet,lot)
            val bound=bindEvidence(tx,reservation,variant,profile)
            order=bound.first; payment=bound.third
            c.commit()
        }
        lateinit var otherReservation:UUID
        var otherOrder=0L
        var otherPayment=0L
        db.dataSource!!.connection.use { c ->
            c.autoCommit=false
            val tx=JdbcTemplate(SingleConnectionDataSource(c,true))
            val (wallet,lot)=issue(tx)
            otherReservation=quote(tx,wallet,lot)
            val bound=bindEvidence(tx,otherReservation,variant,profile)
            otherOrder=bound.first; otherPayment=bound.third
            c.commit()
        }
        fun application(transition:String,amount:Int,ownerOrder:Long=order,ownerPayment:Long=payment):Long {
            val provider=UUID.randomUUID().toString()
            val attempt=db.queryForObject("INSERT INTO mp_checkout_attempts(order_id,payment_id,attempt_no,external_reference,idempotency_key,request_hash,amount,currency,snapshot,provider_order_id,state) VALUES (?,?,(SELECT coalesce(max(attempt_no),0)+1 FROM mp_checkout_attempts WHERE order_id=?),?,?,?,89410.03,'ARS','{}',?,'TERMINAL_UNPAID_VERIFIED') RETURNING id",Long::class.java,ownerOrder,ownerPayment,ownerOrder,UUID.randomUUID().toString(),UUID.randomUUID(),"c".repeat(64),provider)!!
            val inbox=db.queryForObject("INSERT INTO mp_order_notification_inbox(raw_topic,query_data_id,provider_order_id_candidate,x_request_id,signature_version,signature_result,envelope_redacted,disposition) VALUES ('order',?,?,?,'v1','ACCEPTED','{}','PROCESSABLE') RETURNING id",Long::class.java,provider,provider,UUID.randomUUID().toString())!!
            return db.queryForObject("INSERT INTO mp_order_commercial_applications(inbox_id,attempt_id,order_id,provider_order_id,transition,confirmed_amount,confirmed_currency,applied_at) VALUES (?,?,?,?,?,?,'ARS','2026-11-28T00:00:00Z') RETURNING id",Long::class.java,inbox,attempt,ownerOrder,provider,transition,amount)!!
        }
        val paid=application("PAYMENT_ACCREDITED",89410)
        val partial=application("PAYMENT_REJECTED",1)
        val unpaid=application("PAYMENT_CANCELLED",0)
        fun fence(id:Long,res:UUID=reservation)=db.update("INSERT INTO loyalty_unpaid_retry_fences(order_id,reservation_id,application_id) VALUES (?,?,?)",order,res,id)
        assertThrows(DataAccessException::class.java) { fence(paid) }
        assertThrows(DataAccessException::class.java) { fence(partial) }
        assertThrows(DataAccessException::class.java) { fence(application("PAYMENT_REJECTED",0,otherOrder,otherPayment)) }
        assertThrows(DataAccessException::class.java) { fence(unpaid,otherReservation) }
        assertThrows(DataAccessException::class.java) { fence(unpaid,UUID.randomUUID()) }
        fence(unpaid)
        assertThrows(DataAccessException::class.java) { fence(unpaid) }
        listOf("UPDATE loyalty_unpaid_retry_fences SET order_id=order_id","DELETE FROM loyalty_unpaid_retry_fences","TRUNCATE loyalty_unpaid_retry_fences CASCADE").forEach { sql -> assertThrows(DataAccessException::class.java) { db.execute(sql) } }
        assertEquals(1,db.queryForObject("SELECT count(*) FROM loyalty_unpaid_retry_fences WHERE order_id=? AND reservation_id=? AND application_id=?",Int::class.java,order,reservation,unpaid))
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


    private fun quote(jdbc: JdbcTemplate, wallet: Long, lot: Long): UUID {
        val id=UUID.randomUUID()
        jdbc.update("INSERT INTO loyalty_reservations(id,wallet_id,cart_fingerprint,cart_revision,wallet_revision,points,created_at,expires_at) VALUES (?,?,?,0,0,600,'2026-11-26T00:00:00Z','2026-11-26T00:15:00Z')",id,wallet,"a".repeat(64))
        jdbc.update("INSERT INTO loyalty_reservation_allocations(reservation_id,wallet_id,lot_id,ordinal,points) VALUES (?,?,?,1,600)",id,wallet,lot)
        jdbc.update("INSERT INTO loyalty_reservation_states(reservation_id,wallet_id,state,revision) VALUES (?,?,?,0)",id,wallet,LoyaltyReservationState.QUOTED.name)
        jdbc.update("INSERT INTO loyalty_reservation_history(reservation_id,wallet_id,revision,from_state,to_state,recorded_at) VALUES (?,?,0,NULL,?,'2026-11-26T00:00:00Z')",id,wallet,LoyaltyReservationState.QUOTED.name)
        jdbc.update("UPDATE loyalty_lot_partitions SET free=free-600,held=held+600 WHERE lot_id=?",lot)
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

    private fun bindEvidence(jdbc: JdbcTemplate, reservation: UUID, variant: Long, profile: Long, cartItem: Int = 1): Triple<Long,Long,Long> {
        jdbc.update("INSERT INTO loyalty_quote_snapshots VALUES (?,? ,?,'loyalty-policy-v1',0,1,600,60000)", reservation, "a".repeat(64), "b".repeat(64))
        jdbc.update("""INSERT INTO loyalty_quote_lines VALUES (?,1,?,?,3,3,3000001,3000001,9000003,7500003,1500000,7500003,'STANDARD','NONE')""", reservation, variant, profile)
        val customer = jdbc.queryForObject("SELECT w.customer_id FROM loyalty_reservations r JOIN loyalty_wallets w ON w.id=r.wallet_id WHERE r.id=?",Long::class.java,reservation)!!
        val key=UUID.randomUUID()
        val claim=jdbc.queryForObject("INSERT INTO checkout_idempotency_claims(customer_id,checkout_idempotency_key,request_hash,checkout_snapshot) VALUES (?,? ,?,'{}') RETURNING id",Long::class.java,customer,key,"c".repeat(64))!!
        val order=jdbc.queryForObject("""INSERT INTO orders(order_number,checkout_claim_id,checkout_idempotency_key,checkout_request_hash,customer_id,buyer_snapshot,checkout_snapshot,subtotal,shipping_cost,total)
            VALUES (?,?,?,?,?,'{}','{}',89400.03,10,89410.03) RETURNING id""",Long::class.java,UUID.randomUUID().toString(),claim,key,"c".repeat(64),customer)!!
        val item=jdbc.queryForObject("""INSERT INTO order_items(order_id,variant_id,product_snapshot,quantity,original_unit_price,effective_unit_price,subtotal)
            VALUES (?,?,'{"sku":"EVIDENCE","name":"Evidence item"}',3,30000.01,30000.01,90000.03) RETURNING id""",Long::class.java,order,variant)!!
        val payment=jdbc.queryForObject("INSERT INTO payments(order_id,external_reference,amount) VALUES (?,?,89410.03) RETURNING id",Long::class.java,order,UUID.randomUUID().toString())!!
        jdbc.update("""INSERT INTO loyalty_order_snapshots VALUES (?,? ,?,'loyalty-policy-v1','AVAILABLE',NULL,?,? ,8940003,1000,8941003,60000,7440003,'2026-11-26T00:01:00Z',0,0)""",order,payment,"a".repeat(64),reservation,"b".repeat(64))
        jdbc.update("""INSERT INTO loyalty_order_lines VALUES (?,?,?,?,?,3,3,3000001,3000001,9000003,7500003,1500000,7500003,60000,8940003,7440003,'STANDARD','NONE')""",order,item,cartItem,variant,profile)
        jdbc.update("INSERT INTO loyalty_checkout_bindings VALUES (?,?,?,'2026-11-26T00:01:00Z')",reservation,order,payment)
        jdbc.update("UPDATE loyalty_reservation_states SET state='PAYMENT_PENDING',revision=1 WHERE reservation_id=?",reservation)
        jdbc.update("INSERT INTO loyalty_reservation_history SELECT id,wallet_id,1,'QUOTED','PAYMENT_PENDING','2026-11-26T00:01:00Z' FROM loyalty_reservations WHERE id=?",reservation)
        return Triple(order,item,payment)
    }

}
