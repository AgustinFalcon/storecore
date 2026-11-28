package com.storecore.schema
import org.flywaydb.core.Flyway
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.jdbc.datasource.DriverManagerDataSource
import org.springframework.jdbc.datasource.SingleConnectionDataSource
import org.testcontainers.containers.PostgreSQLContainer
import java.util.UUID
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import com.fasterxml.jackson.databind.ObjectMapper
import com.storecore.identity.domain.*
import com.storecore.loyalty.infrastructure.*
import org.springframework.jdbc.datasource.DataSourceTransactionManager
import org.springframework.transaction.support.TransactionTemplate

class LoyaltyPriceProfileMigrationTest {
 @Test fun `profile writer commits CAS receipt replay and audit without wallet`() {
  PostgreSQLContainer<Nothing>("postgres:16-alpine").use { pg ->
   pg.start()
   val db=JdbcTemplate(DriverManagerDataSource(pg.jdbcUrl,pg.username,pg.password))
   fun migrate(v:String)=Flyway.configure().dataSource(pg.jdbcUrl,pg.username,pg.password).locations("classpath:db/migration").target(v).load().migrate()
   migrate("46")
   val before=db.queryForList("SELECT version,checksum FROM flyway_schema_history ORDER BY installed_rank")
   migrate("47")
   assertEquals(before,db.queryForList("SELECT version,checksum FROM flyway_schema_history ORDER BY installed_rank").take(before.size))
   val actor=db.queryForObject("INSERT INTO users(email,password_hash,first_name,last_name) VALUES (?,'\$argon2id\$fixture','Price','Admin') RETURNING id",Long::class.java,"${UUID.randomUUID()}@example.com")!!
   db.update("INSERT INTO user_roles(user_id,role_id) SELECT ?,id FROM roles WHERE code='ADMIN'",actor)
   db.execute("ALTER TABLE module_configurations DISABLE TRIGGER USER")
   try { db.update("UPDATE module_configurations SET state='ACTIVE' WHERE module_code='CATALOG'") } finally { db.execute("ALTER TABLE module_configurations ENABLE TRIGGER USER") }
   val session=UUID.randomUUID()
   db.update("""INSERT INTO identity_sessions(id,subject_kind,user_id,token_hash,issued_at,last_seen_at,idle_expires_at,absolute_expires_at) VALUES (?,'USER',?,?,clock_timestamp(),clock_timestamp(),clock_timestamp()+interval '1 hour',clock_timestamp()+interval '2 hours')""",session,actor,"a".repeat(64))
   val product=db.queryForObject("INSERT INTO products(name,slug,base_price) VALUES ('Profile',?,100) RETURNING id",Long::class.java,UUID.randomUUID().toString())!!
   val variant=db.queryForObject("INSERT INTO product_variants(product_id,sku,label) VALUES (?,?,'Profile') RETURNING id",Long::class.java,product,UUID.randomUUID().toString())!!
   fun append(id:UUID,revision:Long,hash:String="b".repeat(64))=db.dataSource!!.connection.use { c ->
    c.autoCommit=false
    val runtime=JdbcTemplate(SingleConnectionDataSource(c,true));runtime.execute("SET LOCAL ROLE storecore_runtime")
    val result=runtime.queryForObject("SELECT loyalty_append_price_profile(?,?,?,?,?,?,10000,8264,1736,'STANDARD','MERCHANT_ACCOUNTANT_PROFILE','contador-2026-11')::text",String::class.java,actor,session,id,variant,hash,revision)!!
    c.commit();result
   }
   val command=UUID.randomUUID();val applied=append(command,0)
   assertTrue(applied.contains("APPLIED"),applied)
   assertEquals(applied,append(command,0))
   val service=JdbcPriceProfileCommands(db,TransactionTemplate(DataSourceTransactionManager(db.dataSource!!)),ObjectMapper())
   val principal=InternalUserPrincipal(session,actor,setOf(InternalRole.ADMIN))
   assertEquals(ObjectMapper().readTree(applied),service.read(principal,command).receipt)
   assertThrows(PriceProfileNotFound::class.java) { service.read(principal,UUID.randomUUID()) }
   assertTrue(append(UUID.randomUUID(),0).contains("REVISION_CONFLICT"))
   db.update("UPDATE products SET base_price=101 WHERE id=?",product)
   assertEquals(applied,append(command,0))
   assertTrue(append(UUID.randomUUID(),1).contains("CART_CHANGED"))
   assertEquals(1,db.queryForObject("SELECT count(*) FROM catalog_loyalty_price_profiles",Int::class.java))
   assertEquals(3,db.queryForObject("SELECT count(*) FROM loyalty_price_profile_audit",Int::class.java))
   assertEquals(0,db.queryForObject("SELECT count(*) FROM loyalty_wallets",Int::class.java))
   assertThrows(Exception::class.java) { append(command,0,"c".repeat(64)) }
   db.update("UPDATE products SET base_price=100 WHERE id=?",product)
   val pool=Executors.newFixedThreadPool(2)
   try {
    val same=UUID.randomUUID()
    val exact=pool.invokeAll(listOf(java.util.concurrent.Callable { append(same,1) },java.util.concurrent.Callable { append(same,1) })).map { it.get(15,TimeUnit.SECONDS) }
    assertEquals(exact[0],exact[1]);assertTrue(exact[0].contains("APPLIED"))
    val raced=pool.invokeAll(listOf(java.util.concurrent.Callable { append(UUID.randomUUID(),2) },java.util.concurrent.Callable { append(UUID.randomUUID(),2) })).map { it.get(15,TimeUnit.SECONDS) }
    assertEquals(1,raced.count { it.contains("APPLIED") });assertEquals(1,raced.count { it.contains("REVISION_CONFLICT") })
    assertEquals(3,db.queryForObject("SELECT count(*) FROM catalog_loyalty_price_profiles",Int::class.java))
    assertEquals(6,db.queryForObject("SELECT count(*) FROM loyalty_price_profile_audit",Int::class.java))
   } finally { pool.shutdownNow() }
   for(table in listOf("catalog_loyalty_price_profiles","loyalty_price_profile_audit")) for(privilege in listOf("INSERT","UPDATE","DELETE","TRUNCATE")) assertFalse(db.queryForObject("SELECT has_table_privilege('storecore_runtime',?,?)",Boolean::class.java,table,privilege)!!)
  }
 }
}
