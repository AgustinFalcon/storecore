package com.storecore.loyalty.infrastructure

import com.fasterxml.jackson.databind.ObjectMapper
import com.storecore.identity.infrastructure.security.Argon2PasswordHasher
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.test.web.client.TestRestTemplate
import org.springframework.boot.test.web.server.LocalServerPort
import org.springframework.http.*
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.test.context.DynamicPropertyRegistry
import org.springframework.test.context.DynamicPropertySource
import org.testcontainers.containers.PostgreSQLContainer
import java.net.URI
import java.util.UUID

@SpringBootTest(webEnvironment=SpringBootTest.WebEnvironment.RANDOM_PORT,properties=["storecore.installation-guard.enabled=false"])
class PriceProfileHttpIntegrationTest(@Autowired private val mapper:ObjectMapper,@Autowired private val http:TestRestTemplate,
 @Autowired private val jdbc:JdbcTemplate,@Autowired private val passwords:Argon2PasswordHasher,@LocalServerPort private val port:Int) {
 @Test fun `ADMIN profile applied and committed conflict rotate csrf and recover privately`() {
  var owner=admin();val stranger=admin()
  assertEquals("DISABLED",jdbc.queryForObject("SELECT state FROM module_configurations WHERE module_code='LOYALTY'",String::class.java))
  jdbc.execute("ALTER TABLE module_configurations DISABLE TRIGGER USER")
  try { jdbc.update("UPDATE module_configurations SET state='ACTIVE' WHERE module_code='CATALOG'") } finally { jdbc.execute("ALTER TABLE module_configurations ENABLE TRIGGER USER") }
  val product=jdbc.queryForObject("INSERT INTO products(name,slug,base_price) VALUES ('HTTP profile',?,100) RETURNING id",Long::class.java,UUID.randomUUID().toString())!!
  val variant=jdbc.queryForObject("INSERT INTO product_variants(product_id,sku,label) VALUES (?,?,'HTTP profile') RETURNING id",Long::class.java,product,UUID.randomUUID().toString())!!
  val body="""{"expectedProfileRevision":"0","currency":"ARS","grossUnitMinor":"10000","merchandiseExcludingTaxUnitMinor":"8264","excludedTaxUnitMinor":"1736","classification":"STANDARD","evidenceKind":"MERCHANT_ACCOUNTANT_PROFILE","sourceReference":"contador-2026-11"}"""
  val route="/api/v1/user/catalog/variants/$variant/loyalty-price-profiles"
  val invalidKey=UUID.randomUUID();val invalid=exchange(route,HttpMethod.POST,body.replace("contador-2026-11"," contador-2026-11 "),owner,invalidKey)
  assertEquals(400,invalid.statusCode.value(),invalid.body);assertEquals("no-store",invalid.headers.cacheControl)
  assertEquals(0,jdbc.queryForObject("SELECT count(*) FROM loyalty_command_bindings WHERE command_id=?",Int::class.java,invalidKey))
  assertEquals(0,jdbc.queryForObject("SELECT count(*) FROM loyalty_command_receipts WHERE command_id=?",Int::class.java,invalidKey))
  assertEquals(0,jdbc.queryForObject("SELECT count(*) FROM loyalty_price_profile_audit WHERE command_id=?",Int::class.java,invalidKey))
  invalid.headers.getFirst("X-CSRF-Token")?.let { owner=owner.copy(csrf=it) }
  val key=UUID.randomUUID();val applied=exchange(route,HttpMethod.POST,body,owner,key)
  assertEquals(200,applied.statusCode.value(),applied.body);assertEquals("no-store",applied.headers.cacheControl)
  owner=owner.copy(csrf=applied.headers.getFirst("X-CSRF-Token")!!)
  val receipt=mapper.readTree(applied.body);assertEquals("200",receipt["originalHttpStatus"].textValue());assertFalse(receipt.has("data"))
  assertEquals("1",receipt["after"]["profile"]["revision"].textValue())
  val conflictKey=UUID.randomUUID();val rejected=exchange(route,HttpMethod.POST,body,owner,conflictKey)
  assertEquals(409,rejected.statusCode.value(),rejected.body);assertEquals("no-store",rejected.headers.cacheControl)
  val next=rejected.headers.getFirst("X-CSRF-Token")!!;assertNotEquals(owner.csrf,next);owner=owner.copy(csrf=next)
  val conflict=mapper.readTree(rejected.body);assertEquals("REVISION_CONFLICT",conflict["outcome"].textValue());assertEquals("409",conflict["originalHttpStatus"].textValue())
  assertEquals(1,jdbc.queryForObject("SELECT count(*) FROM loyalty_price_profile_audit WHERE command_id=?",Int::class.java,conflictKey))
  val recover="/api/v1/user/catalog/loyalty-price-profile-commands/$conflictKey"
  val recovered=exchange(recover,HttpMethod.GET,null,owner)
  assertEquals(200,recovered.statusCode.value(),recovered.body);assertEquals(conflict,mapper.readTree(recovered.body));assertEquals("no-store",recovered.headers.cacheControl)
  val replay=exchange(route,HttpMethod.POST,body,owner,key)
  assertEquals(200,replay.statusCode.value(),replay.body);assertEquals(receipt,mapper.readTree(replay.body))
  val foreign=exchange(recover,HttpMethod.GET,null,stranger)
  val missing=exchange("/api/v1/user/catalog/loyalty-price-profile-commands/${UUID.randomUUID()}",HttpMethod.GET,null,stranger)
  assertEquals(404,foreign.statusCode.value());assertEquals(foreign.statusCode,missing.statusCode);assertEquals(foreign.body,missing.body)
  assertEquals("no-store",foreign.headers.cacheControl);assertEquals("no-store",missing.headers.cacheControl)
  owner=owner.copy(csrf=replay.headers.getFirst("X-CSRF-Token")!!)
  val actor=jdbc.queryForObject("SELECT actor_id FROM loyalty_command_bindings WHERE command_id=?",Long::class.java,key)!!
  val offer=jdbc.queryForObject("""INSERT INTO offers(name,status,starts_at,ends_at,discount_type,discount_value,min_margin_percent,created_by,approved_by,approved_at) VALUES ('Profile offer','ACTIVE',now()-interval '1 hour',now()+interval '1 hour','PERCENT',5,0,?,?,now()) RETURNING id""",Long::class.java,actor,actor)!!
  jdbc.update("INSERT INTO offer_products(offer_id,product_id) VALUES (?,?)",offer,product)
  val offeredBody=body.replace("\"expectedProfileRevision\":\"0\"","\"expectedProfileRevision\":\"1\"").replace("10000","9500").replace("8264","8000").replace("1736","1500")
  val offered=exchange(route,HttpMethod.POST,offeredBody,owner,UUID.randomUUID())
  assertEquals(200,offered.statusCode.value(),offered.body);assertEquals("9500",mapper.readTree(offered.body)["after"]["profile"]["grossUnitMinor"].textValue())
  assertEquals(3,jdbc.queryForObject("SELECT count(*) FROM loyalty_price_profile_audit",Int::class.java))
  assertEquals(2,jdbc.queryForObject("SELECT count(*) FROM catalog_loyalty_price_profiles",Int::class.java))
  assertEquals(0,jdbc.queryForObject("SELECT count(*) FROM loyalty_wallets",Int::class.java))
  jdbc.execute("ALTER TABLE loyalty_command_receipts DISABLE TRIGGER USER")
  try { jdbc.update("UPDATE loyalty_command_receipts SET after_snapshot=jsonb_set(after_snapshot,'{schemaVersion}','3'::jsonb) WHERE command_id=?",conflictKey) } finally { jdbc.execute("ALTER TABLE loyalty_command_receipts ENABLE TRIGGER USER") }
  val corrupt=exchange(recover,HttpMethod.GET,null,owner)
  assertEquals(503,corrupt.statusCode.value(),corrupt.body);assertEquals("no-store",corrupt.headers.cacheControl)
 }
 private data class Session(val cookie:String,val csrf:String)
 private fun admin():Session {
  val email="profile-${UUID.randomUUID()}@example.test"
  val id=jdbc.queryForObject("INSERT INTO users(email,password_hash,first_name,last_name) VALUES (?,?,'Profile','Admin') RETURNING id",Long::class.java,email,passwords.hash("a-very-long-password".toCharArray()))!!
  jdbc.update("INSERT INTO user_roles(user_id,role_id) SELECT ?,id FROM roles WHERE code='ADMIN'",id)
  val login=exchange("/api/v1/internal/auth/login",HttpMethod.POST,"""{"email":"$email","password":"a-very-long-password"}""")
  assertEquals(200,login.statusCode.value(),login.body)
  return Session(login.headers.getFirst(HttpHeaders.SET_COOKIE)!!.substringBefore(';'),login.headers.getFirst("X-CSRF-Token")!!)
 }
 private fun exchange(path:String,method:HttpMethod,body:String?,session:Session?=null,key:UUID?=null)=http.exchange(URI("http://localhost:$port$path"),method,HttpEntity(body,HttpHeaders().apply {
  contentType=MediaType.APPLICATION_JSON;set(HttpHeaders.ORIGIN,"http://localhost:4200")
  session?.let { set(HttpHeaders.COOKIE,it.cookie);set("X-CSRF-Token",it.csrf) };key?.let { set("Idempotency-Key",it.toString()) }
 }),String::class.java)
 companion object {
  private val postgres=PostgreSQLContainer<Nothing>("postgres:16-alpine")
  @JvmStatic @DynamicPropertySource fun database(registry:DynamicPropertyRegistry) {
   postgres.start();registry.add("spring.datasource.url",postgres::getJdbcUrl);registry.add("spring.datasource.username",postgres::getUsername);registry.add("spring.datasource.password",postgres::getPassword)
  }
 }
}
