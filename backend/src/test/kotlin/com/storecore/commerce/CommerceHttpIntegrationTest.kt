package com.storecore.commerce

import com.storecore.commerce.infrastructure.InboxApplicationWorker
import com.storecore.commerce.infrastructure.JdbcInventoryService
import com.storecore.configuration.domain.CapabilityState
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.test.web.client.TestRestTemplate
import org.springframework.boot.test.web.server.LocalServerPort
import org.springframework.http.HttpEntity
import org.springframework.http.HttpHeaders
import org.springframework.http.HttpMethod
import org.springframework.http.MediaType
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.test.context.DynamicPropertyRegistry
import org.springframework.test.context.DynamicPropertySource
import org.testcontainers.containers.PostgreSQLContainer
import java.net.URI
import java.time.Instant
import java.time.temporal.ChronoUnit
import java.util.UUID

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = ["storecore.installation-guard.enabled=false"])
class CommerceHttpIntegrationTest(
    @Autowired private val mapper: com.fasterxml.jackson.databind.ObjectMapper,
    @Autowired private val http: TestRestTemplate,
    @Autowired private val jdbc: JdbcTemplate,
    @Autowired private val passwords: com.storecore.identity.infrastructure.security.Argon2PasswordHasher,
    @Autowired private val inventory: JdbcInventoryService,
    @Autowired private val inboxWorker: InboxApplicationWorker,
    @LocalServerPort private val port: Int,
) {
    private lateinit var admin: Session
    private lateinit var customer: Session

    @Test fun `legacy loyalty receipt recovery stays historical and new wire key reuse is collision`() {
        val fixture=loyaltyFixture()
        try {
            val key=UUID.randomUUID(); val legacy=UUID.randomUUID()
            val session=jdbc.queryForObject("SELECT id FROM identity_sessions WHERE customer_id=? AND revoked_at IS NULL ORDER BY issued_at DESC LIMIT 1",UUID::class.java,fixture.actor)!!
            val command=com.storecore.loyalty.application.CustomerLoyaltyQuoteRequest(key,
                com.storecore.loyalty.domain.CartFingerprint.fromWire(fixture.fingerprint)!!,
                com.storecore.loyalty.domain.LoyaltyRevision.fromWire("0")!!,com.storecore.loyalty.domain.LoyaltyPoints.fromWire("100")!!)
            jdbc.queryForObject("SELECT loyalty_quote_reservation(?,?,?,?,?,7,0,100,250000,false,?)::text",String::class.java,
                fixture.actor,session,key,legacy,fixture.wallet,command.hash(fixture.wallet).value)
            val body="""{"cartFingerprint":"${fixture.fingerprint}","expectedWalletRevision":"0","points":"100"}"""
            val collision=exchange("/api/v1/customer/loyalty/reservations",HttpMethod.POST,body,customer.cookie,customer.csrf,key=key)
            assertEquals(409,collision.statusCode.value(),collision.body)
            assertTrue(collision.body!!.contains("IDEMPOTENCY_CONFLICT"))
            customer=customer.copy(csrf=collision.headers.getFirst("X-CSRF-Token")!!)
            val recovered=exchange("/api/v1/customer/loyalty/commands/$key",HttpMethod.GET,null,customer.cookie)
            assertEquals(200,recovered.statusCode.value(),recovered.body)
            val historical=mapper.readTree(recovered.body)
            assertEquals("LEGACY_WALLET_COMMAND",historical.path("after").path("snapshotType").asText())
            assertEquals(legacy.toString(),historical.path("after").path("createdReservationId").asText())
            assertTrue(!recovered.body!!.contains("lots") && !recovered.body!!.contains("quote"))
            assertEquals(1,jdbc.queryForObject("SELECT count(*) FROM loyalty_audit WHERE command_id=?",Int::class.java,key))
        } finally { loyaltyStateFixture(CapabilityState.DISABLED) }
    }

    @Test fun `checkout selection hides missing reservation and never binds legacy numeric evidence`() {
        val fixture=loyaltyFixture()
        try {
            fun checkoutSelection(id: UUID): org.springframework.http.ResponseEntity<String> {
                val command=mapper.readTree(capturedCheckoutCommand(UUID.randomUUID())) as com.fasterxml.jackson.databind.node.ObjectNode
                command.putObject("loyaltyReservation").put("reservationId",id.toString()).put("expectedReservationRevision","0")
                return exchange("/api/v1/customer/checkout",HttpMethod.POST,command.toString(),customer.cookie,customer.csrf)
            }
            val absent=checkoutSelection(UUID.randomUUID())
            assertEquals(404,absent.statusCode.value(),absent.body)
            val session=jdbc.queryForObject("SELECT id FROM identity_sessions WHERE customer_id=? AND revoked_at IS NULL ORDER BY issued_at DESC LIMIT 1",UUID::class.java,fixture.actor)!!
            val legacy=UUID.randomUUID()
            jdbc.queryForObject("SELECT loyalty_quote_reservation(?,?,?,?,?,7,0,100,250000,false,?)::text",String::class.java,fixture.actor,session,UUID.randomUUID(),legacy,fixture.wallet,"c".repeat(64))
            val rejected=checkoutSelection(legacy)
            assertEquals(409,rejected.statusCode.value(),rejected.body)
            assertEquals(0,jdbc.queryForObject("SELECT count(*) FROM orders WHERE customer_id=?",Int::class.java,fixture.actor))
            assertEquals(0,jdbc.queryForObject("SELECT count(*) FROM loyalty_checkout_bindings WHERE reservation_id=?",Int::class.java,legacy))
        } finally { loyaltyStateFixture(CapabilityState.DISABLED) }
    }

    @Test fun `loyalty chunked bodies accept structural 8192 and reject 8193 before mutation`() {
        val base="""{"cartFingerprint":"${"a".repeat(64)}","expectedWalletRevision":"0","points":"1"}"""
        for(bytes in listOf(8192,8193)) {
            val key=UUID.randomUUID()
            val payload=(base+" ".repeat(bytes-base.toByteArray().size)).toByteArray()
            val request=java.net.http.HttpRequest.newBuilder(URI("http://localhost:$port/api/v1/customer/loyalty/reservations"))
                .version(java.net.http.HttpClient.Version.HTTP_1_1)
                .header("Content-Type","application/json").header("Origin","http://localhost:4200")
                .header("Cookie",customer.cookie).header("X-CSRF-Token",customer.csrf).header("Idempotency-Key",key.toString())
                .POST(java.net.http.HttpRequest.BodyPublishers.ofInputStream { java.io.ByteArrayInputStream(payload) }).build()
            java.net.http.HttpClient.newBuilder().version(java.net.http.HttpClient.Version.HTTP_1_1).build().use { client ->
                val response=client.send(request,java.net.http.HttpResponse.BodyHandlers.ofString())
                assertEquals(if(bytes==8192) 404 else 400,response.statusCode(),response.body())
                assertTrue(response.headers().firstValue("Cache-Control").orElse("").contains("no-store"))
                assertEquals(0,jdbc.queryForObject("SELECT count(*) FROM loyalty_command_bindings WHERE command_id=?",Int::class.java,key))
                assertEquals(0,jdbc.queryForObject("SELECT count(*) FROM loyalty_audit WHERE command_id=?",Int::class.java,key))
            }
        }
    }

    @Test fun `loyalty quote conflicts commit receipts and cancel recovers privately`() {
        val fixture=loyaltyFixture()
        try {
            val key=UUID.randomUUID()
            val body="""{"cartFingerprint":"${fixture.fingerprint}","expectedWalletRevision":"0","points":"100"}"""
            val created=exchange("/api/v1/customer/loyalty/reservations",HttpMethod.POST,body,customer.cookie,customer.csrf,key=key)
            assertEquals(200,created.statusCode.value(),created.body)
            customer=customer.copy(csrf=created.headers.getFirst("X-CSRF-Token")!!)
            val receipt=mapper.readTree(created.body)
            assertEquals("200",receipt.path("originalHttpStatus").asText())
            val reservation=receipt.path("after").path("reservation").path("reservationId").asText()
            assertTrue(reservation.isNotBlank(),created.body)
            assertEquals("1000",receipt.path("after").path("reservation").path("quote").path("cap").path("availablePoints").asText())
            assertTrue(jdbc.queryForObject("SELECT cart_revision IS NULL FROM loyalty_reservations WHERE id=?",Boolean::class.java,UUID.fromString(reservation))==true)
            val conflictKey=UUID.randomUUID()
            val conflict=exchange("/api/v1/customer/loyalty/reservations",HttpMethod.POST,body,customer.cookie,customer.csrf,key=conflictKey)
            assertEquals(409,conflict.statusCode.value(),conflict.body)
            customer=customer.copy(csrf=conflict.headers.getFirst("X-CSRF-Token")!!)
            val conflictReceipt=mapper.readTree(conflict.body)
            assertEquals("REVISION_CONFLICT",conflictReceipt.path("outcome").asText())
            assertEquals("409",conflictReceipt.path("originalHttpStatus").asText())
            assertEquals(1,jdbc.queryForObject("SELECT count(*) FROM loyalty_audit WHERE command_id=?",Int::class.java,conflictKey))
            val recovery=exchange("/api/v1/customer/loyalty/commands/$conflictKey",HttpMethod.GET,null,customer.cookie)
            assertEquals(200,recovery.statusCode.value(),recovery.body)
            assertEquals(conflictReceipt,mapper.readTree(recovery.body))
            val cancel=exchange("/api/v1/customer/loyalty/reservations/$reservation/commands",HttpMethod.POST,"""{"operation":"CANCEL","expectedReservationRevision":"0"}""",customer.cookie,customer.csrf,key=UUID.randomUUID())
            assertEquals(200,cancel.statusCode.value(),cancel.body)
            customer=customer.copy(csrf=cancel.headers.getFirst("X-CSRF-Token")!!)
            assertEquals("RELEASED",mapper.readTree(cancel.body).path("after").path("reservation").path("state").asText())
            assertEquals(receipt,mapper.readTree(exchange("/api/v1/customer/loyalty/commands/$key",HttpMethod.GET,null,customer.cookie).body))
            val stranger=registerCustomer("loyalty-foreign-${UUID.randomUUID()}@example.test")
            val foreign=exchange("/api/v1/customer/loyalty/commands/$key",HttpMethod.GET,null,stranger.cookie)
            val absent=exchange("/api/v1/customer/loyalty/commands/${UUID.randomUUID()}",HttpMethod.GET,null,stranger.cookie)
            assertEquals(404,foreign.statusCode.value()); assertEquals(foreign.body,absent.body)
            val foreignKey=UUID.randomUUID()
            assertEquals(404,exchange("/api/v1/customer/loyalty/reservations/$reservation/commands",HttpMethod.POST,"""{"operation":"CANCEL","expectedReservationRevision":"1"}""",stranger.cookie,stranger.csrf,key=foreignKey).statusCode.value())
            assertEquals(0,jdbc.queryForObject("SELECT count(*) FROM loyalty_command_bindings WHERE command_id=?",Int::class.java,foreignKey))
            assertEquals(0L,jdbc.queryForObject("SELECT sum(held) FROM loyalty_lot_partitions WHERE wallet_id=?",Long::class.java,fixture.wallet))
        } finally { loyaltyStateFixture(CapabilityState.DISABLED) }
    }

    @Test fun `selected loyalty binds once and exact checkout replay survives disabled admission`() {
        val fixture=loyaltyFixture()
        try {
            val quote=exchange("/api/v1/customer/loyalty/reservations",HttpMethod.POST,"""{"cartFingerprint":"${fixture.fingerprint}","expectedWalletRevision":"0","points":"100"}""",customer.cookie,customer.csrf,key=UUID.randomUUID())
            assertEquals(200,quote.statusCode.value(),quote.body)
            customer=customer.copy(csrf=quote.headers.getFirst("X-CSRF-Token")!!)
            val reservation=mapper.readTree(quote.body).path("after").path("reservation").path("reservationId").asText()
            val checkoutKey=UUID.randomUUID()
            val checkout=mapper.readTree(capturedCheckoutCommand(checkoutKey)) as com.fasterxml.jackson.databind.node.ObjectNode
            checkout.putObject("loyaltyReservation").put("reservationId",reservation).put("expectedReservationRevision","0")
            val command=checkout.toString()
            val created=exchange("/api/v1/customer/checkout",HttpMethod.POST,command,customer.cookie,customer.csrf)
            assertEquals(200,created.statusCode.value(),created.body)
            customer=customer.copy(csrf=created.headers.getFirst("X-CSRF-Token")!!)
            val order=mapper.readTree(created.body).path("data").path("orderId").asText().toLong()
            assertEquals(java.math.BigDecimal("2900.00"),jdbc.queryForObject("SELECT total FROM orders WHERE id=?",java.math.BigDecimal::class.java,order))
            assertEquals("PAYMENT_PENDING",jdbc.queryForObject("SELECT state FROM loyalty_reservation_states WHERE reservation_id=?",String::class.java,UUID.fromString(reservation)))
            loyaltyStateFixture(CapabilityState.DISABLED)
            val replay=exchange("/api/v1/customer/checkout",HttpMethod.POST,command,customer.cookie,customer.csrf)
            assertEquals(200,replay.statusCode.value(),replay.body)
            customer=customer.copy(csrf=replay.headers.getFirst("X-CSRF-Token")!!)
            assertEquals(1,jdbc.queryForObject("SELECT count(*) FROM loyalty_checkout_bindings WHERE reservation_id=?",Int::class.java,UUID.fromString(reservation)))
            assertEquals(1,jdbc.queryForObject("SELECT count(*) FROM orders WHERE customer_id=?",Int::class.java,fixture.actor))
            val cancel=exchange("/api/v1/customer/loyalty/reservations/$reservation/commands",HttpMethod.POST,"""{"operation":"CANCEL","expectedReservationRevision":"1"}""",customer.cookie,customer.csrf,key=UUID.randomUUID())
            assertEquals(409,cancel.statusCode.value(),cancel.body)
            assertEquals("INVALID_STATE",mapper.readTree(cancel.body).path("outcome").asText())
            assertEquals(100L,jdbc.queryForObject("SELECT sum(held) FROM loyalty_lot_partitions WHERE wallet_id=?",Long::class.java,fixture.wallet))
        } finally { loyaltyStateFixture(CapabilityState.DISABLED) }
    }

    private data class LoyaltyFixture(val actor: Long,val wallet: Long,val fingerprint: String)
    private fun loyaltyStateFixture(state: CapabilityState) {
        val current=CapabilityState.fromWire(jdbc.queryForObject("SELECT state FROM module_configurations WHERE module_code='LOYALTY'",String::class.java))
        if(current==state) return
        val version=jdbc.queryForObject("SELECT config_version FROM module_configurations WHERE module_code='LOYALTY'",Int::class.java)!!
        val actor=adminUserId()
        jdbc.query("SELECT capability_session_change_configuration(?,?,?,?,?,?::jsonb,?,?)",{_,_->},actor,adminSessionId(actor),"LOYALTY",version,state.wire,"{}",UUID.randomUUID(),"Explicit loyalty test authority")
    }
    private fun loyaltyFixture(): LoyaltyFixture {
        val actor=jdbc.queryForObject("SELECT id FROM customers ORDER BY id DESC LIMIT 1",Long::class.java)!!
        val wallet=jdbc.queryForObject("INSERT INTO loyalty_wallets(customer_id) VALUES (?) RETURNING id",Long::class.java,actor)!!
        val sku="LOYALTY-${UUID.randomUUID()}"
        val product=jdbc.queryForObject("INSERT INTO products(name,slug,status,base_price) VALUES ('Loyalty',?,'ACTIVE',30) RETURNING id",Long::class.java,UUID.randomUUID().toString())!!
        val variant=jdbc.queryForObject("INSERT INTO product_variants(product_id,sku,label) VALUES (?,?,'Loyalty') RETURNING id",Long::class.java,product,sku)!!
        jdbc.update("INSERT INTO inventory_balances(variant_id,available_quantity) VALUES (?,100)",variant)
        jdbc.update("""INSERT INTO catalog_loyalty_price_profiles(variant_id,revision,currency,gross_unit_minor,merchandise_unit_minor,excluded_tax_unit_minor,classification,evidence_kind,source_reference,admin_command_id,recorded_at)
            VALUES (?,1,'ARS',3000,2500,500,'STANDARD','MERCHANT_ACCOUNTANT_PROFILE','test',?,date_trunc('second',clock_timestamp()))""",variant,UUID.randomUUID())
        jdbc.dataSource!!.connection.use { c ->
            c.autoCommit=false
            val d=JdbcTemplate(org.springframework.jdbc.datasource.SingleConnectionDataSource(c,true))
            val source=UUID.randomUUID()
            d.update("INSERT INTO loyalty_source_applications(id,wallet_id,source_type,source_id,policy_version,points,accepted_at) VALUES (?,?,'ADMIN_ADJUSTMENT',?,'loyalty-policy-v1',1000,'2026-01-01T00:00:00Z')",source,wallet,source.toString())
            val ledger=d.queryForObject("INSERT INTO loyalty_ledger(wallet_id,source_application_id,movement,direction,points,recorded_at) VALUES (?,?,'MANUAL_ADJUSTMENT','CREDIT',1000,'2026-01-01T00:00:00Z') RETURNING id",Long::class.java,wallet,source)!!
            val lot=d.queryForObject("INSERT INTO loyalty_lots(wallet_id,ledger_id,issued,accepted_at,expires_at) VALUES (?,?,1000,'2026-01-01T00:00:00Z','2027-01-01T00:00:00Z') RETURNING id",Long::class.java,wallet,ledger)!!
            d.update("INSERT INTO loyalty_lot_partitions VALUES (?,?,1000,1000,0,0,0,0)",lot,wallet)
            d.update("INSERT INTO loyalty_allocation_events(id,wallet_id,lot_id,ledger_id,kind,points,recorded_at) VALUES (?,?,?,?,'ISSUE',1000,'2026-01-01T00:00:00Z')",UUID.randomUUID(),wallet,lot,ledger)
            c.commit()
        }
        customer=addAddress(customer)
        val added=exchange("/api/v1/customer/cart/items",HttpMethod.PUT,"""{"sku":"$sku","quantity":100}""",customer.cookie,customer.csrf)
        assertEquals(200,added.statusCode.value(),added.body)
        customer=customer.copy(csrf=added.headers.getFirst("X-CSRF-Token")!!)
        val fingerprint=mapper.readTree(added.body).path("data").path("revision").asText()
        loyaltyStateFixture(CapabilityState.ACTIVE)
        return LoyaltyFixture(actor,wallet,fingerprint)
    }

    @Test fun `customer wallet read is private and admits disabled-state reads without creating missing wallets`() {
        val owner = jdbc.queryForObject("SELECT id FROM customers ORDER BY id DESC LIMIT 1", Long::class.java)!!
        val missing = exchange("/api/v1/customer/loyalty", HttpMethod.GET, null, customer.cookie)
        assertEquals(404, missing.statusCode.value())
        jdbc.update("INSERT INTO loyalty_wallets(customer_id) VALUES (?)", owner)
        val response = exchange("/api/v1/customer/loyalty", HttpMethod.GET, null, customer.cookie)
        assertEquals(200, response.statusCode.value(), response.body)
        val wallet = mapper.readTree(response.body).path("data")
        assertEquals("0", wallet.path("availablePoints").asText())
        assertEquals("0", wallet.path("heldPoints").asText())
        assertEquals("0", wallet.path("recoveryPendingPoints").asText())
        assertTrue(response.headers.cacheControl!!.contains("no-store"))
        val command = UUID.randomUUID()
        assertEquals(404, exchange("/api/v1/customer/loyalty/commands/$command", HttpMethod.GET, null, customer.cookie).statusCode.value())
        assertEquals(0, jdbc.queryForObject("SELECT count(*) FROM loyalty_command_bindings WHERE command_id=?",Int::class.java, command))
    }

    @BeforeEach
    fun seed() {
        jdbc.update("INSERT INTO installation_settings(installation_id,business_name,allowed_host,currency) VALUES (1,'Test','localhost','ARS') ON CONFLICT (installation_id) DO UPDATE SET currency='ARS'")
        admin = provisionAdmin("admin-${UUID.randomUUID()}@example.com")
        customer = registerCustomer("shopper-${UUID.randomUUID()}@example.com")
        listOf("STOREFRONT", "CATALOG", "PAYMENTS_MP", "MANUAL_FULFILLMENT", "MANUAL_PROMOTIONS", "MARKETPLACE_ML", "PROFILE_CONTENT").forEach { activate(it) }
        configureDeliveryFixture()
    }

    @Test fun `unclaimed checkout rejects old cart revision after quantity changes from one to three`() {
        val sku = "STALE-CART-${UUID.randomUUID()}"
        putProduct(sku, "Cart context", available = 8, safety = 0)
        customer = addAddress(customer)
        putCheckoutContextQuantity(sku, 1)
        val key = UUID.randomUUID()
        val command = capturedCheckoutCommand(key)
        assertEquals(0, jdbc.queryForObject("SELECT count(*) FROM checkout_idempotency_claims WHERE checkout_idempotency_key=?", Int::class.java, key))

        putCheckoutContextQuantity(sku, 3)
        val currentCart = exchange("/api/v1/customer/cart", HttpMethod.GET, null, customer.cookie).body
        assertTrue(mapper.readTree(currentCart).path("data").path("revision").asText() != mapper.readTree(command).path("cartRevision").asText())
        val effects = checkoutEffects()
        val balances = checkoutContextBalances(sku)
        repeat(2) {
            val rejected = exchange("/api/v1/customer/checkout", HttpMethod.POST, command, customer.cookie, customer.csrf)
            assertEquals(409, rejected.statusCode.value(), rejected.body)
            assertEquals("CHECKOUT_CONTEXT_CHANGED", mapper.readTree(rejected.body).path("errorCode").asText())
            customer = customer.copy(csrf = rejected.headers.getFirst("X-CSRF-Token") ?: customer.csrf)
            assertEquals(effects, checkoutEffects())
            assertEquals(balances, checkoutContextBalances(sku))
            assertEquals(0, jdbc.queryForObject("SELECT count(*) FROM checkout_idempotency_claims WHERE checkout_idempotency_key=?", Int::class.java, key))
            assertEquals(0, jdbc.queryForObject("SELECT count(*) FROM orders WHERE checkout_idempotency_key=?", Int::class.java, key))
            assertEquals(mapper.readTree(currentCart).path("data"), mapper.readTree(exchange("/api/v1/customer/cart", HttpMethod.GET, null, customer.cookie).body).path("data"))
        }
    }

    @Test fun `unclaimed checkout rejects old revision when the same address id is edited`() {
        val sku = "STALE-ADDRESS-${UUID.randomUUID()}"
        putProduct(sku, "Address context", available = 8, safety = 0)
        customer = addAddress(customer)
        putCheckoutContextQuantity(sku, 1)
        val key = UUID.randomUUID()
        val command = capturedCheckoutCommand(key)
        val selectedAddressId = customer.addressId
        editCheckoutContextAddress()
        assertEquals(selectedAddressId, customer.addressId)
        val address = jdbc.queryForMap("SELECT street,updated_at FROM customer_addresses WHERE id=?", selectedAddressId.toLong())
        assertEquals("Changed street", address["street"])
        assertTrue((address["updated_at"] as java.sql.Timestamp).toInstant() != Instant.parse(mapper.readTree(command).path("addressRevision").asText()))
        val effects = checkoutEffects()
        val balances = checkoutContextBalances(sku)
        repeat(2) {
            val rejected = exchange("/api/v1/customer/checkout", HttpMethod.POST, command, customer.cookie, customer.csrf)
            assertEquals(409, rejected.statusCode.value(), rejected.body)
            assertEquals("CHECKOUT_CONTEXT_CHANGED", mapper.readTree(rejected.body).path("errorCode").asText())
            customer = customer.copy(csrf = rejected.headers.getFirst("X-CSRF-Token") ?: customer.csrf)
            assertEquals(effects, checkoutEffects())
            assertEquals(balances, checkoutContextBalances(sku))
            assertEquals(0, jdbc.queryForObject("SELECT count(*) FROM checkout_idempotency_claims WHERE checkout_idempotency_key=?", Int::class.java, key))
            assertEquals(0, jdbc.queryForObject("SELECT count(*) FROM orders WHERE checkout_idempotency_key=?", Int::class.java, key))
            assertEquals(1, jdbc.queryForObject("SELECT quantity FROM cart_items i JOIN carts c ON c.id=i.cart_id WHERE c.customer_id=(SELECT customer_id FROM customer_addresses WHERE id=?)", Int::class.java, selectedAddressId.toLong()))
        }
    }

    @Test fun `claimed checkout replays historical cart and address after both current contexts change`() {
        val sku = "HISTORICAL-CONTEXT-${UUID.randomUUID()}"
        putProduct(sku, "Historical context", available = 8, safety = 0)
        customer = addAddress(customer)
        putCheckoutContextQuantity(sku, 1)
        val key = UUID.randomUUID()
        val command = capturedCheckoutCommand(key)
        val first = exchange("/api/v1/customer/checkout", HttpMethod.POST, command, customer.cookie, customer.csrf)
        assertEquals(200, first.statusCode.value(), first.body)
        customer = customer.copy(csrf = first.headers.getFirst("X-CSRF-Token")!!)
        val orderId = mapper.readTree(first.body).path("data").path("orderId").asLong()
        val historicalOrder = jdbc.queryForMap("SELECT buyer_snapshot,checkout_snapshot,subtotal,shipping_cost,total FROM orders WHERE id=?", orderId)
        assertEquals("Main", mapper.readTree(historicalOrder["buyer_snapshot"].toString()).path("street").asText())
        assertEquals(1, jdbc.queryForObject("SELECT quantity FROM order_items WHERE order_id=?", Int::class.java, orderId))

        putCheckoutContextQuantity(sku, 3)
        editCheckoutContextAddress()
        val effects = checkoutEffects()
        val balances = checkoutContextBalances(sku)
        val replay = exchange("/api/v1/customer/checkout", HttpMethod.POST, command, customer.cookie, customer.csrf)
        assertEquals(200, replay.statusCode.value(), replay.body)
        assertEquals(orderId, mapper.readTree(replay.body).path("data").path("orderId").asLong())
        assertEquals(historicalOrder, jdbc.queryForMap("SELECT buyer_snapshot,checkout_snapshot,subtotal,shipping_cost,total FROM orders WHERE id=?", orderId))
        assertEquals(effects, checkoutEffects())
        assertEquals(balances, checkoutContextBalances(sku))
        assertEquals(1, jdbc.queryForObject("SELECT count(*) FROM checkout_idempotency_claims WHERE checkout_idempotency_key=?", Int::class.java, key))
        assertEquals(1, jdbc.queryForObject("SELECT count(*) FROM orders WHERE checkout_idempotency_key=?", Int::class.java, key))
        val cart = mapper.readTree(exchange("/api/v1/customer/cart", HttpMethod.GET, null, customer.cookie).body).path("data")
        assertEquals(3, cart.path("lines").single().path("quantity").asInt())
        assertEquals("Changed street", jdbc.queryForObject("SELECT street FROM customer_addresses WHERE id=?", String::class.java, customer.addressId.toLong()))
    }

    private fun putCheckoutContextQuantity(sku: String, quantity: Int) {
        val response = exchange("/api/v1/customer/cart/items", HttpMethod.PUT, """{"sku":"$sku","quantity":$quantity}""", customer.cookie, customer.csrf)
        assertEquals(200, response.statusCode.value(), response.body)
        customer = customer.copy(csrf = response.headers.getFirst("X-CSRF-Token")!!)
    }

    private fun editCheckoutContextAddress() {
        val response = exchange("/api/v1/customer/me/addresses/${customer.addressId}", HttpMethod.PUT, """{"street":"Changed street","number":"3","city":"City","province":"Province","postalCode":"1000","isDefault":true}""", customer.cookie, customer.csrf)
        assertEquals(200, response.statusCode.value(), response.body)
        customer = customer.copy(csrf = response.headers.getFirst("X-CSRF-Token")!!)
    }

    private fun capturedCheckoutCommand(key: UUID): String = deliveryFixtureBody("/api/v1/customer/checkout", """{"idempotencyKey":"$key","addressId":"${customer.addressId}","currency":"ARS"}""", customer.cookie)!!

    private fun checkoutEffects() = listOf("checkout_idempotency_claims", "orders", "order_items", "payments", "shipments", "inventory_reservations", "inventory_ledger", "mp_checkout_attempts").associateWith {
        jdbc.queryForObject("SELECT count(*) FROM $it", Long::class.java)!!
    }

    private fun checkoutContextBalances(sku: String) = jdbc.queryForList("SELECT * FROM inventory_balances WHERE variant_id=(SELECT id FROM product_variants WHERE sku=?)", sku)

    @Test fun `delivery policy writer waits for checked quote through checkout commit`() {
        val sku="LOCK-FEE-${UUID.randomUUID()}"
        putProduct(sku,"Quote locked",available=5,safety=0)
        customer=addAddress(customer)
        val added=exchange("/api/v1/customer/cart/items",HttpMethod.PUT,"""{"sku":"$sku","quantity":1}""",customer.cookie,customer.csrf)
        customer=customer.copy(csrf=added.headers.getFirst("X-CSRF-Token")!!)
        val version=jdbc.queryForObject("SELECT config_version FROM module_configurations WHERE module_code='MANUAL_FULFILLMENT'",Int::class.java)!!
        val key=UUID.randomUUID()
        val checkoutBody="""{"idempotencyKey":"$key","addressId":"${customer.addressId}","currency":"ARS","deliveryMode":"LOCAL_DELIVERY","deliveryConfigurationVersion":$version}"""
        val policy="""{"expectedConfigVersion":$version,"reason":"Concurrent configured fee","correlationId":"${UUID.randomUUID()}","pickup":{"enabled":false},"localDelivery":{"enabled":true,"label":"Delivery","cost":"5.00","minDays":1,"maxDays":2}}"""
        val executor=java.util.concurrent.Executors.newFixedThreadPool(2)
        try {
            jdbc.dataSource!!.connection.use { blocker ->
                blocker.autoCommit=false
                blocker.prepareStatement("SELECT b.variant_id FROM inventory_balances b JOIN product_variants v ON v.id=b.variant_id WHERE v.sku=? FOR UPDATE OF b").use { it.setString(1,sku);it.executeQuery().close() }
                val checkout=executor.submit<org.springframework.http.ResponseEntity<String>> { exchange("/api/v1/customer/checkout",HttpMethod.POST,checkoutBody,customer.cookie,customer.csrf) }
                fun waiting():Int=jdbc.queryForObject("SELECT count(*) FROM pg_stat_activity WHERE wait_event_type='Lock' AND (query LIKE '%inventory_balances%' OR query LIKE '%module_configurations%')",Int::class.java)!!
                var deadline=System.nanoTime()+java.util.concurrent.TimeUnit.SECONDS.toNanos(8)
                while(waiting()<1 && System.nanoTime()<deadline) Thread.sleep(20)
                assertTrue(waiting()>=1,"checkout must wait on inventory after locking configuration")
                val writer=executor.submit<org.springframework.http.ResponseEntity<String>> { exchange("/api/v1/user/capabilities/MANUAL_FULFILLMENT/policy",HttpMethod.PUT,policy,admin.cookie,admin.csrf) }
                deadline=System.nanoTime()+java.util.concurrent.TimeUnit.SECONDS.toNanos(8)
                while(waiting()<2 && System.nanoTime()<deadline) Thread.sleep(20)
                assertTrue(waiting()>=2,"policy writer must wait until checkout commits")
                blocker.commit()
                val created=checkout.get(15,java.util.concurrent.TimeUnit.SECONDS)
                assertEquals(200,created.statusCode.value(),created.body)
                val configured=writer.get(15,java.util.concurrent.TimeUnit.SECONDS)
                assertEquals(200,configured.statusCode.value(),configured.body)
                assertEquals(java.math.BigDecimal("0.00"),jdbc.queryForObject("SELECT shipping_cost FROM orders WHERE checkout_idempotency_key=?",java.math.BigDecimal::class.java,key))
                assertEquals(version+1,jdbc.queryForObject("SELECT config_version FROM module_configurations WHERE module_code='MANUAL_FULFILLMENT'",Int::class.java))
            }
        } finally { executor.shutdownNow() }
    }

    @Test fun `shipping overflow rejects before claims stock or orders`() {
        val sku="OVERFLOW-${UUID.randomUUID()}"
        putProduct(sku,"Bounded total",available=5,safety=0)
        jdbc.update("UPDATE products SET base_price=999999999999.99 WHERE id=(SELECT product_id FROM product_variants WHERE sku=?)",sku)
        val version=jdbc.queryForObject("SELECT config_version FROM module_configurations WHERE module_code='MANUAL_FULFILLMENT'",Int::class.java)!!
        val policy="""{"expectedConfigVersion":$version,"reason":"Overflow fixture","correlationId":"${UUID.randomUUID()}","pickup":{"enabled":false},"localDelivery":{"enabled":true,"label":"Delivery","cost":"0.01","minDays":1,"maxDays":2}}"""
        val configured=exchange("/api/v1/user/capabilities/MANUAL_FULFILLMENT/policy",HttpMethod.PUT,policy,admin.cookie,admin.csrf)
        assertEquals(200,configured.statusCode.value(),configured.body)
        customer=addAddress(customer)
        val added=exchange("/api/v1/customer/cart/items",HttpMethod.PUT,"""{"sku":"$sku","quantity":1}""",customer.cookie,customer.csrf)
        customer=customer.copy(csrf=added.headers.getFirst("X-CSRF-Token")!!)
        val before=jdbc.queryForList("SELECT * FROM inventory_balances WHERE variant_id=(SELECT id FROM product_variants WHERE sku=?)",sku)
        val key=UUID.randomUUID()
        val failed=exchange("/api/v1/customer/checkout",HttpMethod.POST,"""{"idempotencyKey":"$key","addressId":"${customer.addressId}","currency":"ARS"}""",customer.cookie,customer.csrf)
        assertEquals(400,failed.statusCode.value(),failed.body)
        assertEquals("CHECKOUT_TOTAL_INVALID",mapper.readTree(failed.body!!).path("errorCode").asText())
        assertEquals(0,jdbc.queryForObject("SELECT count(*) FROM checkout_idempotency_claims WHERE checkout_idempotency_key=?",Int::class.java,key))
        assertEquals(before,jdbc.queryForList("SELECT * FROM inventory_balances WHERE variant_id=(SELECT id FROM product_variants WHERE sku=?)",sku))
    }
    @Test fun `pickup without addresses freezes quote and replay survives configuration replacement`() {
        val sku="PICKUP-${UUID.randomUUID()}"
        putProduct(sku,"Pickup product",available=4,safety=0)
        val selectedVersion=jdbc.queryForObject("SELECT config_version FROM module_configurations WHERE module_code='MANUAL_FULFILLMENT'",Int::class.java)!!
        val policy="""{"expectedConfigVersion":$selectedVersion,"reason":"Pickup contract","correlationId":"${UUID.randomUUID()}","pickup":{"enabled":true,"label":"Collect","cost":"0.00","minDays":0,"maxDays":1,"destination":"Store A","instructions":"Bring reference"},"localDelivery":{"enabled":false}}"""
        val configured=exchange("/api/v1/user/capabilities/MANUAL_FULFILLMENT/policy",HttpMethod.PUT,policy,admin.cookie,admin.csrf)
        assertEquals(200,configured.statusCode.value(),configured.body)
        admin=admin.copy(csrf=configured.headers.getFirst("X-CSRF-Token")!!)
        val version=selectedVersion+1
        val added=exchange("/api/v1/customer/cart/items",HttpMethod.PUT,"""{"sku":"$sku","quantity":1}""",customer.cookie,customer.csrf)
        customer=customer.copy(csrf=added.headers.getFirst("X-CSRF-Token")!!)
        val key=UUID.randomUUID()
        val body="""{"idempotencyKey":"$key","currency":"ARS","deliveryMode":"PICKUP","deliveryConfigurationVersion":$version}"""
        val created=exchange("/api/v1/customer/checkout",HttpMethod.POST,body,customer.cookie,customer.csrf)
        assertEquals(200,created.statusCode.value(),created.body)
        customer=customer.copy(csrf=created.headers.getFirst("X-CSRF-Token")!!)
        val orderId=mapper.readTree(created.body!!).path("data").path("orderId").asText().toLong()
        val snapshot=mapper.readTree(jdbc.queryForObject("SELECT checkout_snapshot::text FROM orders WHERE id=?",String::class.java,orderId))
        assertEquals("Store A",snapshot.path("delivery").path("destination").asText())
        assertEquals("Bring reference",snapshot.path("delivery").path("instructions").asText())
        assertEquals(0,jdbc.queryForObject("SELECT shipping_cost FROM orders WHERE id=?",Int::class.java,orderId))
        val buyer=mapper.readTree(jdbc.queryForObject("SELECT buyer_snapshot::text FROM orders WHERE id=?",String::class.java,orderId))
        assertEquals(false,buyer.has("street"))
        val disabled="""{"expectedConfigVersion":$version,"reason":"Disable future orders","correlationId":"${UUID.randomUUID()}","pickup":{"enabled":false},"localDelivery":{"enabled":false}}"""
        assertEquals(200,exchange("/api/v1/user/capabilities/MANUAL_FULFILLMENT/policy",HttpMethod.PUT,disabled,admin.cookie,admin.csrf).statusCode.value())
        val replay=exchange("/api/v1/customer/checkout",HttpMethod.POST,body,customer.cookie,customer.csrf)
        assertEquals(200,replay.statusCode.value(),replay.body)
        assertEquals(orderId.toString(),mapper.readTree(replay.body!!).path("data").path("orderId").asText())
        val detail=exchange("/api/v1/customer/orders/$orderId",HttpMethod.GET,null,customer.cookie)
        assertEquals("KNOWN",mapper.readTree(detail.body!!).path("data").path("deliveryDecision").path("state").asText())
    }

    @Test fun `manual policy endpoint is admin CSRF CAS validated and audited`() {
        val version=jdbc.queryForObject("SELECT config_version FROM module_configurations WHERE module_code='MANUAL_FULFILLMENT'",Int::class.java)!!
        val body="""{"expectedConfigVersion":$version,"reason":"Contract verification","correlationId":"${UUID.randomUUID()}","pickup":{"enabled":false},"localDelivery":{"enabled":true,"label":"Delivery","cost":"3.50","minDays":1,"maxDays":2}}"""
        assertEquals(401,exchange("/api/v1/user/capabilities/MANUAL_FULFILLMENT/policy",HttpMethod.PUT,body,customer.cookie,customer.csrf).statusCode.value())
        assertEquals(403,exchange("/api/v1/user/capabilities/MANUAL_FULFILLMENT/policy",HttpMethod.PUT,body,admin.cookie).statusCode.value())
        assertEquals(409,exchange("/api/v1/user/capabilities/MANUAL_FULFILLMENT/policy",HttpMethod.PUT,body.replace("3.50","3.005"),admin.cookie,admin.csrf).statusCode.value())
        val accepted=exchange("/api/v1/user/capabilities/MANUAL_FULFILLMENT/policy",HttpMethod.PUT,body,admin.cookie,admin.csrf)
        assertEquals(200,accepted.statusCode.value(),accepted.body)
        admin=admin.copy(csrf=accepted.headers.getFirst("X-CSRF-Token")!!)
        assertEquals(409,exchange("/api/v1/user/capabilities/MANUAL_FULFILLMENT/policy",HttpMethod.PUT,body,admin.cookie,admin.csrf).statusCode.value())
        assertEquals(1,jdbc.queryForObject("SELECT count(*) FROM capability_configuration_audit_events WHERE module_code='MANUAL_FULFILLMENT' AND resulting_config_version=?",Int::class.java,version+1))
        val before=jdbc.queryForObject("SELECT config::text FROM module_configurations WHERE module_code='MANUAL_FULFILLMENT'",String::class.java)
        val state=exchange("/api/v1/user/capabilities/MANUAL_FULFILLMENT/state",HttpMethod.POST,"""{"state":"PAUSED","expectedConfigVersion":${version+1},"reason":"Preserve quote policy","correlationId":"${UUID.randomUUID()}"}""",admin.cookie,admin.csrf)
        assertEquals(200,state.statusCode.value(),state.body)
        assertEquals(before,jdbc.queryForObject("SELECT config::text FROM module_configurations WHERE module_code='MANUAL_FULFILLMENT'",String::class.java))
    }
    @Test
    fun `catalog search and admin home draft`() {
        val sku = "SKU-HOME-${UUID.randomUUID()}"
        putProduct(sku, "Home Drill")
        val search = exchange("/api/v1/catalog?query=Home", HttpMethod.GET, null)
        assertEquals(200, search.statusCode.value())
        assertTrue(search.body!!.contains(sku))
        val beforeHome = exchange("/api/v1/user/content/home", HttpMethod.GET, null, admin.cookie)
        val revision = mapper.readTree(beforeHome.body!!).path("data").path("revision").asLong()
        val saved = exchange("/api/v1/user/content/home", HttpMethod.PUT, """{"expectedRevision":$revision,"sections":[{"key":"hero","kind":"HERO","active":true,"sortOrder":0,"content":{"title":"Vitrina","body":"Hero body"}}]}""", admin.cookie, admin.csrf)
        assertEquals(200, saved.statusCode.value())
        admin = admin.copy(csrf = saved.headers.getFirst("X-CSRF-Token")!!)
        val draft = exchange("/api/v1/user/content/home", HttpMethod.GET, null, admin.cookie)
        assertEquals(200, draft.statusCode.value())
        assertTrue(draft.body!!.contains("\"title\":\"Vitrina\""))
        assertTrue(draft.body!!.contains("\"body\":\"Hero body\""))
        val catalog = exchange("/api/v1/user/catalog", HttpMethod.GET, null, admin.cookie)
        assertEquals(200, catalog.statusCode.value())
        assertTrue(catalog.body!!.contains(sku))
    }

    @Test
    fun `cart snapshots prices and checkout replays the same claim`() {
        val sku = "SKU-CART-${UUID.randomUUID()}"
        putProduct(sku, "Cart Item", available = 8, safety = 1)
        customer = addAddress(customer)
        val added = exchange("/api/v1/customer/cart/items", HttpMethod.PUT, """{"sku":"$sku","quantity":2}""", customer.cookie, customer.csrf)
        assertEquals(200, added.statusCode.value())
        assertTrue(added.body!!.contains("originalUnitPrice"))
        assertTrue(added.body!!.contains("effectiveUnitPrice"))
        customer = customer.copy(csrf = added.headers.getFirst("X-CSRF-Token")!!)
        val cart = exchange("/api/v1/customer/cart", HttpMethod.GET, null, customer.cookie)
        assertTrue(cart.body!!.contains(sku) && cart.body!!.contains("ARS"))
        val key = UUID.randomUUID()
        val body = """{"idempotencyKey":"$key","addressId":"${customer.addressId}","currency":"ARS"}"""
        val first = exchange("/api/v1/customer/checkout", HttpMethod.POST, body, customer.cookie, customer.csrf)
        assertEquals(200, first.statusCode.value(), first.body)
        val orderId = Regex(""""orderId"\s*:\s*"(\d+)"""").find(first.body!!)!!.groupValues[1]
        customer = customer.copy(csrf = first.headers.getFirst("X-CSRF-Token")!!)
        val replay = exchange("/api/v1/customer/checkout", HttpMethod.POST, body, customer.cookie, customer.csrf)
        assertEquals(200, replay.statusCode.value())
        assertTrue(replay.body!!.contains("\"orderId\":\"$orderId\""))
        customer = customer.copy(csrf = replay.headers.getFirst("X-CSRF-Token")!!)
        val conflict = exchange("/api/v1/customer/checkout", HttpMethod.POST, """{"idempotencyKey":"$key","addressId":"${customer.addressId}","currency":"USD"}""", customer.cookie, customer.csrf)
        assertEquals(400, conflict.statusCode.value(), conflict.body)
        assertTrue(conflict.body!!.contains("UNSUPPORTED_CURRENCY"))
        customer = customer.copy(csrf = conflict.headers.getFirst("X-CSRF-Token") ?: customer.csrf)
        customer = addAddress(customer)
        val changedAddress = exchange("/api/v1/customer/checkout", HttpMethod.POST, """{"idempotencyKey":"$key","addressId":"${customer.addressId}","currency":"ARS"}""", customer.cookie, customer.csrf)
        assertEquals(409, changedAddress.statusCode.value())
        assertTrue(changedAddress.body!!.contains("CHECKOUT_IDEMPOTENCY_CONFLICT"))
        val addedAgain = exchange("/api/v1/customer/cart/items", HttpMethod.PUT, """{"sku":"$sku","quantity":1}""", customer.cookie, customer.csrf)
        customer = customer.copy(csrf = addedAgain.headers.getFirst("X-CSRF-Token")!!)
        val hashConflict = exchange("/api/v1/customer/checkout", HttpMethod.POST, """{"idempotencyKey":"$key","addressId":"${customer.addressId}","currency":"ARS"}""", customer.cookie, customer.csrf)
        assertEquals(409, hashConflict.statusCode.value())
        assertTrue(hashConflict.body!!.contains("CHECKOUT_IDEMPOTENCY_CONFLICT"))
        val reservations = jdbc.queryForList("SELECT reservation_saga_key,reservation_line_key FROM inventory_reservations WHERE variant_id=(SELECT id FROM product_variants WHERE sku=?)", sku)
        assertEquals(1, reservations.size)
        val saga = reservations[0]["reservation_saga_key"].toString()
        val line = reservations[0]["reservation_line_key"].toString()
        val events = jdbc.queryForList("SELECT event_idempotency_key,event_type FROM inventory_ledger WHERE reservation_id=(SELECT id FROM inventory_reservations WHERE reservation_line_key=?::uuid)", line)
        val keys = events.map { it["event_idempotency_key"].toString() } + listOf(saga, line)
        assertEquals(keys.size, keys.toSet().size)
        assertTrue(events.any { it["event_type"] == "RESERVATION" })
        jdbc.update("UPDATE inventory_reservations SET created_at=now()-interval '2 minutes', expires_at=now()-interval '1 minute' WHERE reservation_line_key=?::uuid", line)
        inventory.expireOverdue()
        assertEquals("EXPIRED", jdbc.queryForObject("SELECT status FROM inventory_reservations WHERE reservation_line_key=?::uuid", String::class.java, line))
        val after = jdbc.queryForList("SELECT event_idempotency_key,event_type FROM inventory_ledger WHERE reservation_id=(SELECT id FROM inventory_reservations WHERE reservation_line_key=?::uuid)", line)
        assertTrue(after.any { it["event_type"] == "RELEASE" })
        assertEquals(after.map { it["event_idempotency_key"].toString() }.size, after.map { it["event_idempotency_key"].toString() }.toSet().size)
        val stranger = registerCustomer("stranger-${UUID.randomUUID()}@example.com")
        val foreign = exchange("/api/v1/customer/orders/$orderId", HttpMethod.GET, null, stranger.cookie)
        assertEquals(404, foreign.statusCode.value())
        assertTrue(foreign.body!!.contains("RESOURCE_NOT_FOUND"))
    }

    @Test
    fun `checkout freezes canonical buyer identity and replay never recaptures profile`() {
        val email = "buyer-snapshot-${UUID.randomUUID()}@example.com"
        var buyer = addAddress(registerCustomer(email))
        val sku = "SKU-BUYER-${UUID.randomUUID()}"
        putProduct(sku, "Buyer snapshot product", available = 8, safety = 1)
        val added = exchange("/api/v1/customer/cart/items", HttpMethod.PUT, """{"sku":"$sku","quantity":1}""", buyer.cookie, buyer.csrf)
        buyer = buyer.copy(csrf = added.headers.getFirst("X-CSRF-Token")!!)
        val key = UUID.randomUUID()
        val checkoutBody = """{"idempotencyKey":"$key","addressId":"${buyer.addressId}","currency":"ARS"}"""
        val checkout = exchange("/api/v1/customer/checkout", HttpMethod.POST, checkoutBody, buyer.cookie, buyer.csrf)
        assertEquals(200, checkout.statusCode.value(), checkout.body)
        buyer = buyer.copy(csrf = checkout.headers.getFirst("X-CSRF-Token")!!)
        val orderId = mapper.readTree(checkout.body!!).path("data").path("orderId").asText()
        val snapshot = mapper.readTree(jdbc.queryForObject("SELECT buyer_snapshot::text FROM orders WHERE id=?", String::class.java, orderId.toLong())!!)
        assertEquals("Person One", snapshot.path("name").asText())
        assertEquals(email, snapshot.path("email").asText())

        fun assertKnown(path: String, session: Session, list: Boolean) {
            val response = exchange(path, HttpMethod.GET, null, session.cookie)
            assertEquals(200, response.statusCode.value(), response.body)
            val data = mapper.readTree(response.body!!).path("data")
            val order = if (list) data.path("items").first { it.path("id").asText() == orderId } else data
            assertEquals("KNOWN", order.path("buyerName").path("state").asText(), path)
            assertEquals("Person One", order.path("buyerName").path("value").asText(), path)
            assertEquals("KNOWN", order.path("buyerEmail").path("state").asText(), path)
            assertEquals(email, order.path("buyerEmail").path("value").asText(), path)
        }
        assertKnown("/api/v1/customer/orders", buyer, true)
        assertKnown("/api/v1/customer/orders/$orderId", buyer, false)
        assertKnown("/api/v1/user/orders", admin, true)
        assertKnown("/api/v1/user/orders/$orderId", admin, false)

        val updated = exchange("/api/v1/customer/me", HttpMethod.PUT, """{"email":"$email","firstName":"Updated","lastName":"Buyer","phone":null}""", buyer.cookie, buyer.csrf)
        assertEquals(200, updated.statusCode.value(), updated.body)
        buyer = buyer.copy(csrf = updated.headers.getFirst("X-CSRF-Token")!!)
        val replay = exchange("/api/v1/customer/checkout", HttpMethod.POST, checkoutBody, buyer.cookie, buyer.csrf)
        assertEquals(200, replay.statusCode.value(), replay.body)
        assertEquals(orderId, mapper.readTree(replay.body!!).path("data").path("orderId").asText())
        val unchanged = mapper.readTree(jdbc.queryForObject("SELECT buyer_snapshot::text FROM orders WHERE id=?", String::class.java, orderId.toLong())!!)
        assertEquals("Person One", unchanged.path("name").asText())
        assertEquals(email, unchanged.path("email").asText())
        buyer = buyer.copy(csrf = replay.headers.getFirst("X-CSRF-Token")!!)

        val addedAgain = exchange("/api/v1/customer/cart/items", HttpMethod.PUT, """{"sku":"$sku","quantity":1}""", buyer.cookie, buyer.csrf)
        buyer = buyer.copy(csrf = addedAgain.headers.getFirst("X-CSRF-Token")!!)
        val next = exchange("/api/v1/customer/checkout", HttpMethod.POST, """{"idempotencyKey":"${UUID.randomUUID()}","addressId":"${buyer.addressId}","currency":"ARS"}""", buyer.cookie, buyer.csrf)
        assertEquals(200, next.statusCode.value(), next.body)
        val nextId = mapper.readTree(next.body!!).path("data").path("orderId").asLong()
        val nextSnapshot = mapper.readTree(jdbc.queryForObject("SELECT buyer_snapshot::text FROM orders WHERE id=?", String::class.java, nextId)!!)
        assertEquals("Updated Buyer", nextSnapshot.path("name").asText())
        assertEquals(email, nextSnapshot.path("email").asText())
    }

    @Test
    fun `invalid canonical buyer identity fails before checkout effects`() {
        val email = "invalid-buyer-${UUID.randomUUID()}@example.com"
        var buyer = addAddress(registerCustomer(email))
        val customerId = jdbc.queryForObject("SELECT id FROM customers WHERE email=?", Long::class.java, email)!!
        val sku = "SKU-INVALID-BUYER-${UUID.randomUUID()}"
        putProduct(sku, "Invalid buyer product", available = 8, safety = 1)
        val added = exchange("/api/v1/customer/cart/items", HttpMethod.PUT, """{"sku":"$sku","quantity":1}""", buyer.cookie, buyer.csrf)
        buyer = buyer.copy(csrf = added.headers.getFirst("X-CSRF-Token")!!)
        jdbc.update("UPDATE customers SET email='not-an-email' WHERE id=?", customerId)
        val key = UUID.randomUUID()
        val denied = exchange("/api/v1/customer/checkout", HttpMethod.POST, """{"idempotencyKey":"$key","addressId":"${buyer.addressId}","currency":"ARS"}""", buyer.cookie, buyer.csrf)
        assertEquals(409, denied.statusCode.value(), denied.body)
        assertTrue(denied.body!!.contains("CUSTOMER_IDENTITY_UNAVAILABLE"), denied.body)
        assertEquals(0, jdbc.queryForObject("SELECT count(*) FROM checkout_idempotency_claims WHERE checkout_idempotency_key=?", Int::class.java, key))
        assertEquals(0, jdbc.queryForObject("SELECT count(*) FROM orders WHERE checkout_idempotency_key=?", Int::class.java, key))
        assertEquals(0, jdbc.queryForObject("SELECT count(*) FROM inventory_reservations WHERE variant_id=(SELECT id FROM product_variants WHERE sku=?)", Int::class.java, sku))
    }

    @Test
    fun `concurrent profile mutation and checkout never mix buyer name versions`() {
        val email = "buyer-race-${UUID.randomUUID()}@example.com"
        val updatedEmail = "buyer-race-updated-${UUID.randomUUID()}@example.com"
        var checkoutSession = addAddress(registerCustomer(email))
        val profileSession = loginCustomer(email)
        val customerId = jdbc.queryForObject("SELECT id FROM customers WHERE email=?", Long::class.java, email)!!
        val sku = "SKU-BUYER-RACE-${UUID.randomUUID()}"
        putProduct(sku, "Buyer race product", available = 8, safety = 1)
        val added = exchange("/api/v1/customer/cart/items", HttpMethod.PUT, """{"sku":"$sku","quantity":1}""", checkoutSession.cookie, checkoutSession.csrf)
        checkoutSession = checkoutSession.copy(csrf = added.headers.getFirst("X-CSRF-Token")!!)
        val key = UUID.randomUUID()
        val start = java.util.concurrent.CountDownLatch(1)
        val executor = java.util.concurrent.Executors.newFixedThreadPool(2)
        jdbc.dataSource!!.connection.use { blocker ->
            blocker.autoCommit = false
            val blockerPid = blocker.createStatement().use { statement ->
                statement.executeQuery("SELECT pg_backend_pid()").use { result -> result.next(); result.getInt(1) }
            }
            blocker.prepareStatement("SELECT pg_advisory_xact_lock(0,?)").use {
                it.setInt(1, customerId.toInt())
                it.executeQuery().close()
            }
            try {
                val checkout = executor.submit<org.springframework.http.ResponseEntity<String>> {
                    start.await()
                    exchange("/api/v1/customer/checkout", HttpMethod.POST, """{"idempotencyKey":"$key","addressId":"${checkoutSession.addressId}","currency":"ARS"}""", checkoutSession.cookie, checkoutSession.csrf)
                }
                val profile = executor.submit<org.springframework.http.ResponseEntity<String>> {
                    start.await()
                    exchange("/api/v1/customer/me", HttpMethod.PUT, """{"email":"$updatedEmail","firstName":"Concurrent","lastName":"Buyer","phone":null}""", profileSession.cookie, profileSession.csrf)
                }
                start.countDown()
                val deadline = System.nanoTime() + java.util.concurrent.TimeUnit.SECONDS.toNanos(10)
                var waiting = 0
                while (waiting < 2 && System.nanoTime() < deadline) {
                    waiting = jdbc.queryForObject(
                        "SELECT count(*) FROM pg_stat_activity WHERE ?=ANY(pg_blocking_pids(pid))",
                        Int::class.java,
                        blockerPid,
                    ) ?: 0
                    if (waiting < 2) Thread.sleep(20)
                }
                assertEquals(2, waiting, "profile and checkout must both wait on the CUSTOMER root lock")
                blocker.commit()
                val checkoutResponse = checkout.get(15, java.util.concurrent.TimeUnit.SECONDS)
                val profileResponse = profile.get(15, java.util.concurrent.TimeUnit.SECONDS)
                assertEquals(200, checkoutResponse.statusCode.value(), checkoutResponse.body)
                assertEquals(200, profileResponse.statusCode.value(), profileResponse.body)
                val orderId = mapper.readTree(checkoutResponse.body!!).path("data").path("orderId").asLong()
                val snapshot = mapper.readTree(jdbc.queryForObject("SELECT buyer_snapshot::text FROM orders WHERE id=?", String::class.java, orderId)!!)
                val captured = snapshot.path("name").asText() to snapshot.path("email").asText()
                assertTrue(captured in setOf("Person One" to email, "Concurrent Buyer" to updatedEmail), snapshot.toString())
            } finally {
                runCatching { blocker.rollback() }
                executor.shutdownNow()
            }
        }
    }

    @Test
    fun `missing installation currency is explicit unknown and checkout has no side effects`() {
        val sku = "SKU-NO-CURRENCY-${UUID.randomUUID()}"
        putProduct(sku, "No currency item", available = 5, safety = 0)
        customer = addAddress(customer)
        val added = exchange("/api/v1/customer/cart/items", HttpMethod.PUT, """{"sku":"$sku","quantity":1}""", customer.cookie, customer.csrf)
        customer = customer.copy(csrf = added.headers.getFirst("X-CSRF-Token")!!)
        val beforeOrders = jdbc.queryForObject("SELECT COUNT(*) FROM orders", Int::class.java)!!
        val beforePayments = jdbc.queryForObject("SELECT COUNT(*) FROM payments", Int::class.java)!!
        val beforeReservations = jdbc.queryForObject("SELECT COUNT(*) FROM inventory_reservations", Int::class.java)!!

        jdbc.update("DELETE FROM installation_settings WHERE installation_id=1")
        try {
            val cart = exchange("/api/v1/customer/cart", HttpMethod.GET, null, customer.cookie)
            assertEquals("UNKNOWN", mapper.readTree(cart.body!!).path("data").path("currency").asText())
            val checkout = exchange("/api/v1/customer/checkout", HttpMethod.POST, """{"idempotencyKey":"${UUID.randomUUID()}","addressId":"${customer.addressId}","currency":"ARS"}""", customer.cookie, customer.csrf)
            assertEquals(400, checkout.statusCode.value(), checkout.body)
            assertTrue(checkout.body!!.contains("UNSUPPORTED_CURRENCY"))
            assertEquals(beforeOrders, jdbc.queryForObject("SELECT COUNT(*) FROM orders", Int::class.java))
            assertEquals(beforePayments, jdbc.queryForObject("SELECT COUNT(*) FROM payments", Int::class.java))
            assertEquals(beforeReservations, jdbc.queryForObject("SELECT COUNT(*) FROM inventory_reservations", Int::class.java))
        } finally {
            jdbc.update("INSERT INTO installation_settings(installation_id,business_name,allowed_host,currency) VALUES (1,'Test','localhost','ARS') ON CONFLICT (installation_id) DO UPDATE SET currency='ARS'")
        }
    }

    @Test
    fun `replay rejects an unknown snapshotted currency without creating new effects`() {
        val sku = "SKU-REPLAY-CURRENCY-${UUID.randomUUID()}"
        putProduct(sku, "Replay currency item", available = 5, safety = 0)
        customer = addAddress(customer)
        val added = exchange("/api/v1/customer/cart/items", HttpMethod.PUT, """{"sku":"$sku","quantity":1}""", customer.cookie, customer.csrf)
        customer = customer.copy(csrf = added.headers.getFirst("X-CSRF-Token")!!)
        val key = UUID.randomUUID()
        val body = """{"idempotencyKey":"$key","addressId":"${customer.addressId}","currency":"ARS"}"""
        val first = exchange("/api/v1/customer/checkout", HttpMethod.POST, body, customer.cookie, customer.csrf)
        assertEquals(200, first.statusCode.value(), first.body)
        customer = customer.copy(csrf = first.headers.getFirst("X-CSRF-Token")!!)
        val beforeOrders = jdbc.queryForObject("SELECT COUNT(*) FROM orders", Int::class.java)!!
        val beforePayments = jdbc.queryForObject("SELECT COUNT(*) FROM payments", Int::class.java)!!
        val beforeReservations = jdbc.queryForObject("SELECT COUNT(*) FROM inventory_reservations", Int::class.java)!!
        jdbc.execute("ALTER TABLE checkout_idempotency_claims DISABLE TRIGGER trg_prevent_checkout_claim_evidence_mutation")
        try {
            jdbc.update("UPDATE checkout_idempotency_claims SET checkout_snapshot=jsonb_set(checkout_snapshot,'{currency}','\"USD\"'::jsonb) WHERE checkout_idempotency_key=?", key)
            val replay = exchange("/api/v1/customer/checkout", HttpMethod.POST, body, customer.cookie, customer.csrf)

            assertEquals(400, replay.statusCode.value(), replay.body)
            assertTrue(replay.body!!.contains("UNSUPPORTED_CURRENCY"))
            assertEquals(beforeOrders, jdbc.queryForObject("SELECT COUNT(*) FROM orders", Int::class.java))
            assertEquals(beforePayments, jdbc.queryForObject("SELECT COUNT(*) FROM payments", Int::class.java))
            assertEquals(beforeReservations, jdbc.queryForObject("SELECT COUNT(*) FROM inventory_reservations", Int::class.java))
        } finally {
            jdbc.execute("ALTER TABLE checkout_idempotency_claims ENABLE TRIGGER trg_prevent_checkout_claim_evidence_mutation")
        }
    }

    @Test
    fun `retired checkout rejects without effects and retired removal is idempotent`() {
        for (retireProduct in listOf(true, false)) {
            customer = addAddress(registerCustomer("boundary-${UUID.randomUUID()}@example.com"))
            val good = "GOOD-${UUID.randomUUID()}"
            val retired = "RETIRED-${UUID.randomUUID()}"
            putProduct(good, "Sellable")
            putProduct(retired, "Retired")
            for (sku in listOf(good, retired)) {
                val added = exchange("/api/v1/customer/cart/items", HttpMethod.PUT, """{"sku":"$sku","quantity":1}""", customer.cookie, customer.csrf)
                assertEquals(200, added.statusCode.value(), added.body)
                customer = customer.copy(csrf = added.headers.getFirst("X-CSRF-Token")!!)
            }
            if (retireProduct) jdbc.update("UPDATE products SET status='ARCHIVED' WHERE id=(SELECT product_id FROM product_variants WHERE sku=?)", retired)
            else jdbc.update("UPDATE product_variants SET active=false WHERE sku=?", retired)
            val cartBefore = exchange("/api/v1/customer/cart", HttpMethod.GET, null, customer.cookie).body
            fun effects() = listOf("checkout_idempotency_claims", "orders", "order_items", "payments", "shipments", "inventory_reservations", "inventory_ledger").associateWith {
                jdbc.queryForObject("SELECT count(*) FROM $it", Long::class.java)
            }
            val before = effects()
            val balances = jdbc.queryForList("SELECT b.* FROM inventory_balances b JOIN product_variants v ON v.id=b.variant_id WHERE v.sku IN (?,?) ORDER BY b.variant_id", good, retired)
            val body = """{"idempotencyKey":"${UUID.randomUUID()}","addressId":"${customer.addressId}","currency":"ARS"}"""
            val denied = exchange("/api/v1/customer/checkout", HttpMethod.POST, body, customer.cookie, customer.csrf)
            assertEquals(400, denied.statusCode.value(), denied.body)
            assertTrue(denied.body!!.contains("PRODUCT_NOT_SELLABLE"), denied.body)
            assertEquals(before, effects())
            assertEquals(balances, jdbc.queryForList("SELECT b.* FROM inventory_balances b JOIN product_variants v ON v.id=b.variant_id WHERE v.sku IN (?,?) ORDER BY b.variant_id", good, retired))
            assertEquals(cartBefore, exchange("/api/v1/customer/cart", HttpMethod.GET, null, customer.cookie).body)
            repeat(2) {
                val removed = exchange("/api/v1/customer/cart/items", HttpMethod.PUT, """{"sku":"$retired","quantity":0}""", customer.cookie, customer.csrf)
                assertEquals(200, removed.statusCode.value(), removed.body)
                customer = customer.copy(csrf = removed.headers.getFirst("X-CSRF-Token")!!)
                assertTrue(!removed.body!!.contains(retired))
            }
            val stale = exchange("/api/v1/customer/checkout", HttpMethod.POST, body, customer.cookie, customer.csrf)
            assertEquals(409, stale.statusCode.value(), stale.body)
            assertEquals("CHECKOUT_CONTEXT_CHANGED", mapper.readTree(stale.body).path("errorCode").asText())
            customer = customer.copy(csrf = stale.headers.getFirst("X-CSRF-Token") ?: customer.csrf)
            val refreshed = capturedCheckoutCommand(UUID.randomUUID())
            assertEquals(200, exchange("/api/v1/customer/checkout", HttpMethod.POST, refreshed, customer.cookie, customer.csrf).statusCode.value())
        }
    }

    @Test
    fun `completed checkout replays after catalog retirement`() {
        val sku = "REPLAY-${UUID.randomUUID()}"
        putProduct(sku, "Historical")
        customer = addAddress(customer)
        val added = exchange("/api/v1/customer/cart/items", HttpMethod.PUT, """{"sku":"$sku","quantity":1}""", customer.cookie, customer.csrf)
        customer = customer.copy(csrf = added.headers.getFirst("X-CSRF-Token")!!)
        val body = """{"idempotencyKey":"${UUID.randomUUID()}","addressId":"${customer.addressId}","currency":"ARS"}"""
        val first = exchange("/api/v1/customer/checkout", HttpMethod.POST, body, customer.cookie, customer.csrf)
        assertEquals(200, first.statusCode.value(), first.body)
        customer = customer.copy(csrf = first.headers.getFirst("X-CSRF-Token")!!)
        jdbc.update("UPDATE products SET status='ARCHIVED' WHERE id=(SELECT product_id FROM product_variants WHERE sku=?)", sku)
        jdbc.update("UPDATE product_variants SET active=false WHERE sku=?", sku)
        val replay = exchange("/api/v1/customer/checkout", HttpMethod.POST, body, customer.cookie, customer.csrf)
        assertEquals(200, replay.statusCode.value(), replay.body)
        assertEquals(mapper.readTree(first.body).path("data"), mapper.readTree(replay.body).path("data"))
        assertEquals(1, jdbc.queryForObject("SELECT count(*) FROM inventory_reservations WHERE variant_id=(SELECT id FROM product_variants WHERE sku=?)", Int::class.java, sku))
    }

    @Test
    fun `checkout waits for retiring catalog writer and then rejects without reserving`() {
        val sku = "RACE-${UUID.randomUUID()}"
        putProduct(sku, "Retiring")
        customer = addAddress(customer)
        val added = exchange("/api/v1/customer/cart/items", HttpMethod.PUT, """{"sku":"$sku","quantity":1}""", customer.cookie, customer.csrf)
        customer = customer.copy(csrf = added.headers.getFirst("X-CSRF-Token")!!)
        val key = UUID.randomUUID()
        val executor = java.util.concurrent.Executors.newSingleThreadExecutor()
        try {
            jdbc.dataSource!!.connection.use { writer ->
                writer.autoCommit = false
                val pid = writer.createStatement().use { statement -> statement.executeQuery("SELECT pg_backend_pid()").use { rs -> rs.next(); rs.getInt(1) } }
                writer.prepareStatement("UPDATE products SET status='ARCHIVED' WHERE id=(SELECT product_id FROM product_variants WHERE sku=?)").use { statement -> statement.setString(1, sku); statement.executeUpdate() }
                val pending = executor.submit<org.springframework.http.ResponseEntity<String>> {
                    exchange("/api/v1/customer/checkout", HttpMethod.POST, """{"idempotencyKey":"$key","addressId":"${customer.addressId}","currency":"ARS"}""", customer.cookie, customer.csrf)
                }
                val deadline = System.nanoTime() + java.util.concurrent.TimeUnit.SECONDS.toNanos(10)
                var waiting = false
                while (!waiting && System.nanoTime() < deadline) {
                    waiting = jdbc.queryForObject("SELECT EXISTS (SELECT 1 FROM pg_stat_activity WHERE ?=ANY(pg_blocking_pids(pid)) AND query LIKE '%FROM products WHERE id=%FOR%UPDATE%')", Boolean::class.java, pid) == true
                    if (!waiting) Thread.sleep(20)
                }
                assertTrue(waiting, "checkout must wait for the writer before deciding sellability")
                writer.commit()
                val denied = pending.get(10, java.util.concurrent.TimeUnit.SECONDS)
                assertEquals(400, denied.statusCode.value(), denied.body)
                assertTrue(denied.body!!.contains("PRODUCT_NOT_SELLABLE"), denied.body)
            }
            assertEquals(0, jdbc.queryForObject("SELECT count(*) FROM checkout_idempotency_claims WHERE checkout_idempotency_key=?", Int::class.java, key))
            assertEquals(0, jdbc.queryForObject("SELECT count(*) FROM inventory_reservations WHERE variant_id=(SELECT id FROM product_variants WHERE sku=?)", Int::class.java, sku))
        } finally { executor.shutdownNow() }
    }

    @Test
    fun `crossed multi product carts serialize without deadlock`() {
        val a1 = "A1-${UUID.randomUUID()}"
        val b1 = "B1-${UUID.randomUUID()}"
        val b2 = "B2-${UUID.randomUUID()}"
        val a2 = "A2-${UUID.randomUUID()}"
        putProduct(a1, "First parent", available = 20)
        putProduct(b1, "Second parent", available = 20)
        val firstProduct = jdbc.queryForObject("SELECT product_id FROM product_variants WHERE sku=?", Long::class.java, a1)!!
        val secondProduct = jdbc.queryForObject("SELECT product_id FROM product_variants WHERE sku=?", Long::class.java, b1)!!
        // Deliberately interleave variant ids across parents: A1 < B1 < B2 < A2.
        for ((sku, productId) in listOf(b2 to secondProduct, a2 to firstProduct)) {
            val id = jdbc.queryForObject("INSERT INTO product_variants(product_id,sku,label) VALUES (?,?,?) RETURNING id", Long::class.java, productId, sku, sku)!!
            jdbc.update("INSERT INTO inventory_balances(variant_id,available_quantity) VALUES (?,20)", id)
        }
        fun owner(skus: List<String>): Session {
            var session = addAddress(registerCustomer("crossed-${UUID.randomUUID()}@example.com"))
            for (sku in skus) {
                val added = exchange("/api/v1/customer/cart/items", HttpMethod.PUT, """{"sku":"$sku","quantity":1}""", session.cookie, session.csrf)
                assertEquals(200, added.statusCode.value(), added.body)
                session = session.copy(csrf = added.headers.getFirst("X-CSRF-Token")!!)
            }
            return session
        }
        val owners = listOf(owner(listOf(a1, b2)), owner(listOf(b1, a2)))
        val executor = java.util.concurrent.Executors.newFixedThreadPool(2)
        try {
            jdbc.dataSource!!.connection.use { blocker ->
                blocker.autoCommit = false
                val pid = blocker.createStatement().use { statement -> statement.executeQuery("SELECT pg_backend_pid()").use { rs -> rs.next(); rs.getInt(1) } }
                blocker.prepareStatement("SELECT id FROM products WHERE id=? FOR UPDATE").use { statement -> statement.setLong(1, firstProduct); statement.executeQuery().close() }
                val pending = owners.map { session -> executor.submit<org.springframework.http.ResponseEntity<String>> {
                    exchange("/api/v1/customer/checkout", HttpMethod.POST, """{"idempotencyKey":"${UUID.randomUUID()}","addressId":"${session.addressId}","currency":"ARS"}""", session.cookie, session.csrf)
                } }
                val deadline = System.nanoTime() + java.util.concurrent.TimeUnit.SECONDS.toNanos(10)
                var waiting = 0
                while (waiting < 2 && System.nanoTime() < deadline) {
                    // A queued row-lock waiter can be blocked by the preceding waiter,
                    // rather than directly by our transaction's pid.
                    waiting = jdbc.queryForObject("SELECT count(*) FROM pg_stat_activity WHERE pid<>? AND wait_event_type='Lock' AND query LIKE '%FROM products WHERE id=%FOR%UPDATE%'", Int::class.java, pid)!!
                    if (waiting < 2) Thread.sleep(20)
                }
                assertEquals(2, waiting, "both checkouts must wait on the first parent, rather than hold crossed parents")
                blocker.commit()
                pending.forEach { future ->
                    val response = future.get(10, java.util.concurrent.TimeUnit.SECONDS)
                    assertEquals(200, response.statusCode.value(), response.body)
                }
            }
        } finally { executor.shutdownNow() }
    }

    @Test
    fun `legacy payment webhook is retired without inbox`() {
        val first = exchange("/api/v1/payments/mercadopago/notifications?topic=payment&id=mp-88", HttpMethod.POST, """{"type":"payment","data":{"id":"mp-88"}}""")
        assertEquals(410, first.statusCode.value())
        assertTrue(first.body!!.contains("LEGACY_MP_NOTIFICATION_RETIRED"))
        val replay = exchange("/api/v1/payments/mercadopago/notifications", HttpMethod.POST, """{"action":"payment.updated","data":{"id":"mp-88"}}""")
        assertEquals(410, replay.statusCode.value())
        assertEquals(0, jdbc.queryForObject("SELECT COUNT(*) FROM payment_event_inbox WHERE provider_event_id='mp-88'", Int::class.java))
        assertEquals(0, inboxWorker.processPayments())
    }

    @Test
    fun `admin order reads require fulfillment capability`() {
        val allowed = exchange("/api/v1/user/orders", HttpMethod.GET, null, admin.cookie)
        assertEquals(200, allowed.statusCode.value(), allowed.body)
        val version = jdbc.queryForObject("SELECT config_version FROM module_configurations WHERE module_code=?", Int::class.java, "MANUAL_FULFILLMENT")
        val actorId = adminUserId()
        jdbc.query("SELECT capability_session_change_configuration(?,?,?,?,?,?::jsonb,?,?)", { _, _ -> }, actorId, adminSessionId(actorId), "MANUAL_FULFILLMENT", version, "PAUSED", jdbc.queryForObject("SELECT config::text FROM module_configurations WHERE module_code=?",String::class.java,"MANUAL_FULFILLMENT"), UUID.randomUUID(), "test")
        val denied = exchange("/api/v1/user/orders", HttpMethod.GET, null, admin.cookie)
        assertEquals(409, denied.statusCode.value(), denied.body)
        assertTrue(denied.body!!.contains("CAPABILITY_PAUSED"))
    }

    @Test
    fun `manual policy approval and lifecycle are server owned and overlap is atomic`() {
        val sku = "SKU-PROMO-${UUID.randomUUID()}"
        putProduct(sku, "Promo Item", available = 5, safety = 0)
        val from = Instant.now().plusSeconds(60).truncatedTo(ChronoUnit.SECONDS)
        val to = from.plus(2, ChronoUnit.DAYS)
        val promo = """{"listingSku":"$sku","currency":"ARS","priceScope":"CAMPAIGN","desiredPrice":90,"effectivePromoPrice":80,"validFrom":"$from","validTo":"$to","writer":"MANUAL"}"""
        val before = jdbc.queryForObject("SELECT count(*) FROM channel_price_policies", Long::class.java)
        for (extra in listOf("\"priority\":10", "\"margin\":15", "\"approvedBy\":\"1\"", "\"approvedAt\":\"$from\"", "\"status\":\"ACTIVE\"")) {
            assertEquals(400, exchange("/api/v1/user/promos", HttpMethod.POST, promo.dropLast(1) + "," + extra + "}", admin.cookie, admin.csrf).statusCode.value())
        }
        assertEquals(before, jdbc.queryForObject("SELECT count(*) FROM channel_price_policies", Long::class.java))
        assertEquals(403, exchange("/api/v1/user/promos", HttpMethod.POST, promo, admin.cookie).statusCode.value())
        assertEquals(401, exchange("/api/v1/user/promos", HttpMethod.POST, promo, customer.cookie, customer.csrf).statusCode.value())
        val created = exchange("/api/v1/user/promos", HttpMethod.POST, promo, admin.cookie, admin.csrf)
        assertEquals(200, created.statusCode.value(), created.body)
        val draft = mapper.readTree(created.body).path("data")
        assertEquals("DRAFT", draft.path("status").asText())
        assertTrue(draft.path("approvedBy").isNull && draft.path("approvedAt").isNull)
        assertTrue(!draft.has("priority") && !draft.has("margin"))
        val id = draft.path("id").asLong()
        assertEquals(0, jdbc.queryForObject("SELECT COUNT(*) FROM offers WHERE name=?", Int::class.java, "manual-$sku"))
        admin = admin.copy(csrf = created.headers.getFirst("X-CSRF-Token")!!)
        val active = exchange("/api/v1/user/promos/$id/state", HttpMethod.POST, """{"transition":"ACTIVATE"}""", admin.cookie, admin.csrf)
        assertEquals(200, active.statusCode.value(), active.body)
        val approved = mapper.readTree(active.body).path("data")
        assertEquals(adminUserId().toString(), approved.path("approvedBy").asText())
        assertTrue(Instant.parse(approved.path("approvedAt").asText()).isBefore(Instant.now().plusSeconds(1)))
        admin = admin.copy(csrf = active.headers.getFirst("X-CSRF-Token")!!)
        val other = exchange("/api/v1/user/promos", HttpMethod.POST, promo, admin.cookie, admin.csrf)
        val otherId = mapper.readTree(other.body).path("data").path("id").asLong()
        admin = admin.copy(csrf = other.headers.getFirst("X-CSRF-Token")!!)
        val overlap = exchange("/api/v1/user/promos/$otherId/state", HttpMethod.POST, """{"transition":"ACTIVATE"}""", admin.cookie, admin.csrf)
        assertEquals(409, overlap.statusCode.value())
        assertTrue(overlap.body!!.contains("PROMO_WINDOW_OVERLAP"))
        assertEquals("DRAFT", jdbc.queryForObject("SELECT status FROM channel_price_policies WHERE id=?", String::class.java, otherId))
        assertEquals(0, jdbc.queryForObject("SELECT count(*) FROM audit_events WHERE aggregate_type='channel_price_policies' AND aggregate_id=? AND event_type='PRICE_POLICY_ACTIVE'", Int::class.java, otherId))
        for (command in listOf("PAUSE", "ACTIVATE", "END")) {
            val response = exchange("/api/v1/user/promos/$id/state", HttpMethod.POST, """{"transition":"$command"}""", admin.cookie, admin.csrf)
            assertEquals(200, response.statusCode.value(), response.body)
            admin = admin.copy(csrf = response.headers.getFirst("X-CSRF-Token")!!)
        }
        assertEquals(400, exchange("/api/v1/user/promos/$id/state", HttpMethod.POST, """{"transition":"ACTIVATE"}""", admin.cookie, admin.csrf).statusCode.value())
        val listed = exchange("/api/v1/user/promos?size=50", HttpMethod.GET, null, admin.cookie)
        assertEquals(200, listed.statusCode.value(), listed.body)
        assertTrue(mapper.readTree(listed.body).path("data").path("items").isArray)
        assertEquals(400, exchange("/api/v1/user/promos?size=51", HttpMethod.GET, null, admin.cookie).statusCode.value())
    }

    @Test
    fun `concurrent manual activations serialize one effective authority and roll back the loser`() {
        val sku = "SKU-PRICE-RACE-${UUID.randomUUID()}"
        putProduct(sku, "Concurrent policy")
        val from = Instant.now().plusSeconds(60).truncatedTo(ChronoUnit.SECONDS)
        val to = from.plusSeconds(3600)
        val body = """{"listingSku":"$sku","currency":"ARS","priceScope":"DEFAULT","desiredPrice":90,"validFrom":"$from","validTo":"$to"}"""
        val ids = (1..2).map {
            val response = exchange("/api/v1/user/promos", HttpMethod.POST, body, admin.cookie, admin.csrf)
            assertEquals(200, response.statusCode.value(), response.body)
            admin = admin.copy(csrf = response.headers.getFirst("X-CSRF-Token")!!)
            mapper.readTree(response.body).path("data").path("id").asLong()
        }
        val competitor = provisionAdmin("admin-race-${UUID.randomUUID()}@example.com")
        val sessions = listOf(admin, competitor)
        val ready = java.util.concurrent.CountDownLatch(2)
        val start = java.util.concurrent.CountDownLatch(1)
        val executor = java.util.concurrent.Executors.newFixedThreadPool(2)
        val responses = try {
            val futures = ids.zip(sessions).map { (id, session) ->
                executor.submit<org.springframework.http.ResponseEntity<String>> {
                    ready.countDown()
                    check(start.await(10, java.util.concurrent.TimeUnit.SECONDS))
                    exchange("/api/v1/user/promos/$id/state", HttpMethod.POST, """{"transition":"ACTIVATE"}""", session.cookie, session.csrf)
                }
            }
            assertTrue(ready.await(10, java.util.concurrent.TimeUnit.SECONDS))
            start.countDown()
            futures.map { it.get(30, java.util.concurrent.TimeUnit.SECONDS) }
        } finally {
            start.countDown()
            executor.shutdownNow()
        }
        assertEquals(listOf(200, 409), responses.map { it.statusCode.value() }.sorted(), responses.map { it.body }.toString())
        val winner = responses.indexOfFirst { it.statusCode.value() == 200 }
        val loser = 1 - winner
        assertTrue(responses[loser].body!!.contains("PROMO_WINDOW_OVERLAP"))
        assertTrue(responses[loser].headers.getFirst("X-CSRF-Token") == null)
        assertNotNull(responses[winner].headers.getFirst("X-CSRF-Token"))
        assertEquals("ACTIVE", jdbc.queryForObject("SELECT status FROM channel_price_policies WHERE id=?", String::class.java, ids[winner]))
        assertEquals("DRAFT", jdbc.queryForObject("SELECT status FROM channel_price_policies WHERE id=?", String::class.java, ids[loser]))
        assertTrue(jdbc.queryForMap("SELECT approved_by,approved_at FROM channel_price_policies WHERE id=?", ids[loser]).values.all { it == null })
        assertEquals(1, jdbc.queryForObject("SELECT count(*) FROM channel_price_policies WHERE id IN (?,?) AND status='ACTIVE'", Int::class.java, ids[0], ids[1]))
        assertEquals(1, jdbc.queryForObject("SELECT count(*) FROM audit_events WHERE aggregate_type='channel_price_policies' AND aggregate_id IN (?,?) AND event_type='PRICE_POLICY_ACTIVE'", Int::class.java, ids[0], ids[1]))
        // A failed transaction preserves the losing session's CSRF token.
        val retry = exchange("/api/v1/user/promos/${ids[loser]}/state", HttpMethod.POST, """{"transition":"ACTIVATE"}""", sessions[loser].cookie, sessions[loser].csrf)
        assertEquals(409, retry.statusCode.value(), retry.body)
    }

    @Test
    fun `manual promotion waits on product before locking its variant`() {
        val sku = "SKU-PROMO-LOCK-${UUID.randomUUID()}"
        putProduct(sku, "Ordered promotion lock")
        val productId = jdbc.queryForObject("SELECT product_id FROM product_variants WHERE sku=?", Long::class.java, sku)!!
        val from = Instant.now().plusSeconds(60).truncatedTo(ChronoUnit.SECONDS)
        val to = from.plusSeconds(3600)
        val body = """{"listingSku":"$sku","currency":"ARS","priceScope":"DEFAULT","desiredPrice":90,"validFrom":"$from","validTo":"$to"}"""
        val executor = java.util.concurrent.Executors.newSingleThreadExecutor()
        try {
            jdbc.dataSource!!.connection.use { blocker ->
                blocker.autoCommit = false
                val pid = blocker.createStatement().use { statement -> statement.executeQuery("SELECT pg_backend_pid()").use { rs -> rs.next(); rs.getInt(1) } }
                blocker.prepareStatement("SELECT id FROM products WHERE id=? FOR UPDATE").use { statement ->
                    statement.setLong(1, productId)
                    statement.executeQuery().close()
                }
                val pending = executor.submit<org.springframework.http.ResponseEntity<String>> {
                    exchange("/api/v1/user/promos", HttpMethod.POST, body, admin.cookie, admin.csrf)
                }
                val deadline = System.nanoTime() + java.util.concurrent.TimeUnit.SECONDS.toNanos(10)
                var waiting = false
                while (!waiting && System.nanoTime() < deadline) {
                    waiting = jdbc.queryForObject("SELECT EXISTS (SELECT 1 FROM pg_stat_activity WHERE ?=ANY(pg_blocking_pids(pid)) AND query LIKE '%FROM products WHERE id=%FOR NO KEY UPDATE%')", Boolean::class.java, pid) == true
                    if (!waiting) Thread.sleep(20)
                }
                assertTrue(waiting, "promotion must wait on the product before taking the variant lock")
                jdbc.dataSource!!.connection.use { observer ->
                    observer.prepareStatement("SELECT id FROM product_variants WHERE sku=? FOR UPDATE NOWAIT").use { statement ->
                        statement.setString(1, sku)
                        statement.executeQuery().close()
                    }
                }
                blocker.commit()
                val created = pending.get(10, java.util.concurrent.TimeUnit.SECONDS)
                assertEquals(200, created.statusCode.value(), created.body)
                admin = admin.copy(csrf = created.headers.getFirst("X-CSRF-Token")!!)
            }
        } finally {
            executor.shutdownNow()
        }
    }

    @Test
    fun `ml local mapping enforces admin capability same origin csrf and atomic audit`() {
        val sku = "SKU-MAPPING-${UUID.randomUUID()}"
        putProduct(sku, "Local mapping")
        val accountKey = "mapping-${UUID.randomUUID()}"
        jdbc.update("INSERT INTO channel_accounts(account_key,channel,oauth_secret_reference,state) VALUES (?,'MERCADO_LIBRE','ref:local-only','ACTIVE')", accountKey)
        try {
        val listingId = "mapping-${UUID.randomUUID()}"
        val path = "/api/v1/user/mercadolibre/listings/$listingId"
        val body = """{"sku":"$sku","variationId":"v"}"""
        val operator = provisionAdmin("operator-${UUID.randomUUID()}@example.com", "OPERATOR")
        val outboxBefore = jdbc.queryForObject("SELECT count(*) FROM channel_outbox", Long::class.java)
        assertEquals(401, exchange(path, HttpMethod.PUT, body, customer.cookie, customer.csrf).statusCode.value())
        assertEquals(403, exchange(path, HttpMethod.PUT, body, operator.cookie, operator.csrf).statusCode.value())
        assertEquals(403, exchange("/api/v1/user/mercadolibre/account", HttpMethod.GET, null, operator.cookie).statusCode.value())
        assertEquals(403, exchange("/api/v1/user/mercadolibre/listings", HttpMethod.GET, null, operator.cookie).statusCode.value())
        assertEquals(403, exchange(path, HttpMethod.PUT, body, admin.cookie).statusCode.value())
        assertEquals(403, exchange(path, HttpMethod.PUT, body, admin.cookie, "invalid").statusCode.value())
        assertEquals(403, exchange(path, HttpMethod.PUT, body, admin.cookie, admin.csrf, "https://foreign.invalid").statusCode.value())
        val actorId = jdbc.queryForObject("SELECT id FROM users WHERE email LIKE 'admin-%' ORDER BY id DESC LIMIT 1", Long::class.java)!!
        val version = jdbc.queryForObject("SELECT config_version FROM module_configurations WHERE module_code='MARKETPLACE_ML'", Int::class.java)
        jdbc.query("SELECT capability_session_change_configuration(?,?,?,?,?,?::jsonb,?,?)", { _, _ -> }, actorId, adminSessionId(actorId), "MARKETPLACE_ML", version, "PAUSED", "{}", UUID.randomUUID(), "test")
        try {
            val denied = exchange(path, HttpMethod.PUT, body, admin.cookie, admin.csrf)
            assertEquals(409, denied.statusCode.value(), denied.body)
            assertTrue(denied.body!!.contains("CAPABILITY_PAUSED"))
            assertEquals(0, jdbc.queryForObject("SELECT count(*) FROM channel_listings WHERE external_listing_id=?", Int::class.java, listingId))
            assertEquals(0, jdbc.queryForObject("SELECT count(*) FROM audit_events WHERE event_type='ML_LOCAL_MAPPING_SAVED' AND payload_redacted->>'reference'=?", Int::class.java, listingId))
        } finally { activate("MARKETPLACE_ML") }
        val staleCsrf = admin.csrf
        val saved = exchange(path, HttpMethod.PUT, body, admin.cookie, admin.csrf)
        assertEquals(200, saved.statusCode.value(), saved.body)
        admin = admin.copy(csrf = saved.headers.getFirst("X-CSRF-Token")!!)
        assertEquals("UNAVAILABLE", mapper.readTree(saved.body).path("data").path("observedQuantity").path("state").asText())
        assertEquals(1, jdbc.queryForObject("SELECT count(*) FROM channel_listings WHERE external_listing_id=?", Int::class.java, listingId))
        assertEquals(1, jdbc.queryForObject("SELECT count(*) FROM audit_events WHERE event_type='ML_LOCAL_MAPPING_SAVED' AND payload_redacted->>'reference'=?", Int::class.java, listingId))
        assertEquals(403, exchange(path, HttpMethod.PUT, body, admin.cookie, staleCsrf).statusCode.value())
        assertEquals(outboxBefore, jdbc.queryForObject("SELECT count(*) FROM channel_outbox", Long::class.java))
        } finally {
            jdbc.update("UPDATE channel_accounts SET state='PAUSED' WHERE account_key=?", accountKey)
        }
    }

    @Test
    fun `expired policy cannot activate and invalid monetary scope inputs do not persist`() {
        val sku = "SKU-EXPIRED-${UUID.randomUUID()}"
        putProduct(sku, "Expired policy")
        val from = Instant.now().minusSeconds(120)
        val to = from.plusSeconds(60)
        val body = """{"listingSku":"$sku","currency":"ARS","desiredPrice":90,"validFrom":"$from","validTo":"$to"}"""
        val created = exchange("/api/v1/user/promos", HttpMethod.POST, body, admin.cookie, admin.csrf)
        assertEquals(200, created.statusCode.value(), created.body)
        admin = admin.copy(csrf = created.headers.getFirst("X-CSRF-Token")!!)
        val id = mapper.readTree(created.body).path("data").path("id").asLong()
        val rejected = exchange("/api/v1/user/promos/$id/state", HttpMethod.POST, """{"transition":"ACTIVATE"}""", admin.cookie, admin.csrf)
        assertEquals(400, rejected.statusCode.value())
        assertTrue(jdbc.queryForMap("SELECT approved_by,approved_at FROM channel_price_policies WHERE id=?", id).values.all { it == null })
        for (invalid in listOf(body.replace("\"ARS\"", "\"USD\""), body.replace("\"desiredPrice\":90", "\"desiredPrice\":-1"),
            body.replace("\"desiredPrice\":90", "\"desiredPrice\":1.123"), body.dropLast(1) + ",\"priceScope\":\"FUTURE\"}",
            body.dropLast(1) + ",\"effectivePromoPrice\":100}")) {
            assertEquals(400, exchange("/api/v1/user/promos", HttpMethod.POST, invalid, admin.cookie, admin.csrf).statusCode.value())
        }
    }

    @Test
    fun `channel projections distinguish historical observations from missing external evidence`() {
        val sku = "SKU-CHANNEL-${UUID.randomUUID()}"
        putProduct(sku, "Channel item")
        val account = jdbc.queryForObject("INSERT INTO channel_accounts(account_key,channel,oauth_secret_reference,state) VALUES (?,'MERCADO_LIBRE','ref:must-never-leak','PAUSED') RETURNING id", Long::class.java, "channel-${UUID.randomUUID()}")!!
        val variant = jdbc.queryForObject("SELECT id FROM product_variants WHERE sku=?", Long::class.java, sku)!!
        val listing = jdbc.queryForObject("""INSERT INTO channel_listings(account_id,external_listing_id,variation_id,variant_id,desired_quantity,observed_quantity,manual_intervention_required,state,updated_at)
            VALUES (?,'historical','v',?,9,3,true,'ERROR',now()-interval '30 days') RETURNING id""", Long::class.java, account, variant)!!
        jdbc.update("""INSERT INTO channel_price_policies(listing_id,base_price,desired_price,observed_price,effective_from,effective_to) VALUES (?,100,90,85,now(),now()+interval '1 day')""", listing)
        jdbc.update("INSERT INTO channel_listings(account_id,external_listing_id,variation_id,variant_id,state) VALUES (?,'missing','v',?,'DISABLED')", account, variant)
        // Page through stable bounded reads; pre-existing data from other tests cannot conceal these rows.
        val all = mutableListOf<com.fasterxml.jackson.databind.JsonNode>()
        var page = 0
        do {
            val response = exchange("/api/v1/user/mercadolibre/listings?page=$page&size=50", HttpMethod.GET, null, admin.cookie)
            assertEquals(200, response.statusCode.value(), response.body)
            val data = mapper.readTree(response.body).path("data")
            all.addAll(data.path("items").toList())
            page++
        } while (all.size < data.path("total").asInt())
        val historical = all.first { it.path("sku").asText() == sku && it.path("listingId").asText() == "historical" }
        assertEquals("ERROR", historical.path("status").asText())
        assertEquals(9, historical.path("desiredQuantity").asInt())
        assertEquals(3, historical.path("observedQuantity").path("value").asInt())
        assertEquals("UNVERIFIED", historical.path("observedQuantity").path("freshness").asText())
        assertEquals(90, historical.path("desiredPrice").asInt())
        assertEquals(85, historical.path("observedPrice").path("value").asInt())
        assertEquals("UNVERIFIED", historical.path("observedPrice").path("freshness").asText())
        assertTrue(historical.path("manualInterventionRequired").asBoolean())
        assertTrue(!historical.has("observedAt") && !historical.path("observedPrice").has("observedAt"))
        val missing = all.first { it.path("sku").asText() == sku && it.path("listingId").asText() == "missing" }
        assertTrue(missing.path("observedQuantity").path("value").isNull)
        assertEquals("UNAVAILABLE", missing.path("observedPrice").path("state").asText())
        assertEquals("EXTERNAL_NOT_AVAILABLE", missing.path("observedPrice").path("reason").asText())
        assertEquals(400, exchange("/api/v1/user/mercadolibre/listings?size=51", HttpMethod.GET, null, admin.cookie).statusCode.value())
        val accountResponse = exchange("/api/v1/user/mercadolibre/account", HttpMethod.GET, null, admin.cookie)
        assertEquals(200, accountResponse.statusCode.value(), accountResponse.body)
        assertTrue(!accountResponse.body!!.contains("authorized") && !accountResponse.body!!.contains("secret"))
    }

    @Test
    fun `local offers require admin csrf and expose only committed transitions`() {
        val sku = "SKU-OFFER-${UUID.randomUUID()}"
        putProduct(sku, "Offer Item")
        val startsAt = Instant.now().plusSeconds(60).truncatedTo(ChronoUnit.SECONDS)
        val endsAt = startsAt.plus(2, ChronoUnit.DAYS)
        val body = """{"name":"Oferta web","priority":7,"startsAt":"$startsAt","endsAt":"$endsAt","discountKind":"PERCENT","discountValue":12.5,"minMarginPercent":0,"skus":["$sku"]}"""
        val before = jdbc.queryForObject("SELECT count(*) FROM offers", Int::class.java)
        val noCsrf = exchange("/api/v1/user/offers", HttpMethod.POST, body, admin.cookie)
        assertEquals(403, noCsrf.statusCode.value())
        val customerDenied = exchange("/api/v1/user/offers", HttpMethod.POST, body, customer.cookie, customer.csrf)
        assertEquals(401, customerDenied.statusCode.value())
        assertEquals(before, jdbc.queryForObject("SELECT count(*) FROM offers", Int::class.java))

        val created = exchange("/api/v1/user/offers", HttpMethod.POST, body, admin.cookie, admin.csrf)
        assertEquals(201, created.statusCode.value(), created.body)
        assertTrue(created.body!!.contains("\"status\":\"DRAFT\"") && created.body!!.contains(sku))
        admin = admin.copy(csrf = created.headers.getFirst("X-CSRF-Token")!!)
        val id = mapper.readTree(created.body!!).path("data").path("id").asLong()
        val active = exchange("/api/v1/user/offers/$id/state", HttpMethod.POST, """{"transition":"ACTIVATE"}""", admin.cookie, admin.csrf)
        assertEquals(200, active.statusCode.value(), active.body)
        assertTrue(active.body!!.contains("\"status\":\"ACTIVE\""))
        admin = admin.copy(csrf = active.headers.getFirst("X-CSRF-Token")!!)
        val listed = exchange("/api/v1/user/offers", HttpMethod.GET, null, admin.cookie)
        assertEquals(200, listed.statusCode.value())
        assertTrue(listed.headers.cacheControl.contains("no-store"))
        assertTrue(listed.body!!.contains("Oferta web") && listed.body!!.contains("\"approvedAt\":"))
    }

    @Test
    fun `checkout without official accreditation rejects every fulfillment command without effects`() {
        val sku = "SKU-UNPAID-${UUID.randomUUID()}"
        putProduct(sku, "Unpaid item", available = 5, safety = 0)
        customer = addAddress(customer)
        val added = exchange("/api/v1/customer/cart/items", HttpMethod.PUT, """{"sku":"$sku","quantity":1}""", customer.cookie, customer.csrf)
        customer = customer.copy(csrf = added.headers.getFirst("X-CSRF-Token")!!)
        val checkout = exchange("/api/v1/customer/checkout", HttpMethod.POST, """{"idempotencyKey":"${UUID.randomUUID()}","addressId":"${customer.addressId}","currency":"ARS"}""", customer.cookie, customer.csrf)
        assertEquals(200, checkout.statusCode.value(), checkout.body)
        val receipt = mapper.readTree(checkout.body!!).path("data")
        val orderId = receipt.path("orderId").asText().toLong()
        assertTrue(orderId > 0)
        assertEquals(com.storecore.commerce.domain.OrderStatus.PENDING_PAYMENT.name, receipt.path("orderStatus").asText())
        assertEquals(com.storecore.commerce.domain.PaymentStatus.PENDING.name, receipt.path("paymentStatus").asText())
        val before = jdbc.queryForList("SELECT * FROM shipments WHERE order_id=?", orderId)
        val ledgerBefore = jdbc.queryForObject("SELECT COUNT(*) FROM inventory_ledger WHERE variant_id=(SELECT id FROM product_variants WHERE sku=?)", Int::class.java, sku)
        for ((route, commands) in listOf("shipments" to listOf("PACKED", "SHIPPED", "DELIVERED"), "rma" to listOf("RECEIVED", "INSPECTED", "ADJUSTED"))) {
            for (command in commands) {
                val denied = exchange("/api/v1/user/orders/$orderId/$route", HttpMethod.POST, """{"status":"$command"}""", admin.cookie, admin.csrf)
                assertEquals(400, denied.statusCode.value(), denied.body)
                assertTrue(denied.body!!.contains("FULFILLMENT_TRANSITION_REJECTED"))
                val customerDenied = exchange("/api/v1/user/orders/$orderId/$route", HttpMethod.POST, """{"status":"$command"}""", customer.cookie, customer.csrf)
                assertEquals(401, customerDenied.statusCode.value(), customerDenied.body)
                assertEquals(before, jdbc.queryForList("SELECT * FROM shipments WHERE order_id=?", orderId))
                assertEquals(0, jdbc.queryForObject("SELECT COUNT(*) FROM returns WHERE order_id=?", Int::class.java, orderId))
                assertEquals(0, jdbc.queryForObject("SELECT COUNT(*) FROM fulfillment_events e JOIN shipments s ON s.id=e.shipment_id WHERE s.order_id=?", Int::class.java, orderId))
                assertEquals(ledgerBefore, jdbc.queryForObject("SELECT COUNT(*) FROM inventory_ledger WHERE variant_id=(SELECT id FROM product_variants WHERE sku=?)", Int::class.java, sku))
            }
        }
    }

    @Test
    fun `ml inbox persists before ack and profiles reject secrets`() {
        val missing = exchange("/api/v1/integrations/mercadolibre/notifications?topic=orders_v2&resource=/orders/555", HttpMethod.POST, """{"topic":"orders_v2","resource":"/orders/555"}""")
        assertEquals(409, missing.statusCode.value())
        assertTrue(missing.body!!.contains("ML_ACCOUNT_NOT_AUTHORIZED"))
        assertTrue(missing.body!!.contains("\"retryable\":true"))
        jdbc.update("INSERT INTO channel_accounts(account_key,channel,oauth_secret_reference,state) VALUES ('ml-auth','MERCADO_LIBRE','ref:ml-auth','ACTIVE')")
        val first = exchange("/api/v1/integrations/mercadolibre/notifications?topic=orders_v2&resource=/orders/555", HttpMethod.POST, """{"topic":"orders_v2","resource":"/orders/555"}""")
        assertEquals(200, first.statusCode.value())
        val replay = exchange("/api/v1/integrations/mercadolibre/notifications", HttpMethod.POST, """{"topic":"orders_v2","resource":"/orders/555"}""")
        assertEquals(200, replay.statusCode.value())
        assertEquals(1, jdbc.queryForObject("SELECT COUNT(*) FROM ml_notification_inbox WHERE notification_id='orders_v2:/orders/555' OR resource='/orders/555'", Int::class.java))
        val secret = exchange("/api/v1/user/profiles/preview", HttpMethod.POST, """{"manifest":"{\"profile_name\":\"universal-tools-profile\",\"coreCompatibility\":\"1.x\",\"oauth_token\":\"nope\"}"}""", admin.cookie, admin.csrf)
        assertEquals(400, secret.statusCode.value())
        assertTrue(secret.body!!.contains("PROFILE_SECRET_REJECTED"))
        val preview = exchange("/api/v1/user/profiles/preview", HttpMethod.POST, """{"manifest":"{\"profile_name\":\"universal-tools-profile\",\"profile_version\":\"1.0.0\",\"coreCompatibility\":\"1.x\",\"fixtures\":true}"}""", admin.cookie, admin.csrf)
        assertEquals(200, preview.statusCode.value())
        assertTrue(preview.body!!.contains("\"compatible\":true"))
    }

    private fun putProduct(sku: String, name: String, available: Int = 10, safety: Int = 0) {
        val body = """{"sku":"$sku","name":"$name","description":"$name","brand":"Tools","category":"Hand","images":[],"variants":[{"sku":"$sku","name":"$name","availableQuantity":$available}],"price":{"base":100,"effective":100,"priceVersion":"v1"},"active":true}"""
        val saved = exchange("/api/v1/user/catalog/products/$sku", HttpMethod.PUT, body, admin.cookie, admin.csrf)
        assertEquals(200, saved.statusCode.value())
        admin = admin.copy(csrf = saved.headers.getFirst("X-CSRF-Token")!!)
        jdbc.update("INSERT INTO inventory_balances(variant_id,available_quantity,safety_stock) SELECT id,?,? FROM product_variants WHERE sku=? ON CONFLICT (variant_id) DO UPDATE SET available_quantity=excluded.available_quantity,safety_stock=excluded.safety_stock,updated_at=now()", available, safety, sku)
    }

    @Test
    fun `favorite capability revocation while csrf verification waits prevents writes and rotation`() {
        val sku = "SKU-FAVORITE-RACE-${UUID.randomUUID()}"
        putProduct(sku, "Favorite race item")
        val email = "favorite-race-${UUID.randomUUID()}@example.com"
        var owner = registerCustomer(email)
        val ownerId = jdbc.queryForObject("SELECT id FROM customers WHERE email=?", Long::class.java, email)!!
        val sessionId = jdbc.queryForObject("SELECT id FROM identity_sessions WHERE customer_id=? AND revoked_at IS NULL", UUID::class.java, ownerId)!!
        val executor = java.util.concurrent.Executors.newSingleThreadExecutor()
        try {
            for (state in listOf(CapabilityState.DISABLED, CapabilityState.PAUSED)) {
                for (method in listOf(HttpMethod.PUT, HttpMethod.DELETE)) {
                    activate("FAVORITES")
                    jdbc.update("DELETE FROM customer_favorites WHERE customer_id=?", ownerId)
                    if (method == HttpMethod.DELETE) {
                        jdbc.update("INSERT INTO customer_favorites(customer_id,variant_id) SELECT ?,id FROM product_variants WHERE sku=?", ownerId, sku)
                    }
                    val beforeFavorites = jdbc.queryForList("SELECT * FROM customer_favorites WHERE customer_id=?", ownerId)
                    val beforeTokens = jdbc.queryForList("SELECT * FROM identity_session_csrf_tokens WHERE session_id=? ORDER BY id", sessionId)
                    jdbc.dataSource!!.connection.use { blocker ->
                        blocker.autoCommit = false
                        val blockerPid = blocker.createStatement().use { statement ->
                            statement.executeQuery("SELECT pg_backend_pid()").use { result -> result.next(); result.getInt(1) }
                        }
                        // Block only CSRF verification, allowing authentication and the old pre-transaction decision to finish.
                        blocker.prepareStatement("SELECT id FROM identity_session_csrf_tokens WHERE session_id=? AND retired_at IS NULL FOR UPDATE").use {
                            it.setObject(1, sessionId)
                            it.executeQuery().close()
                        }
                        val pending = executor.submit<org.springframework.http.ResponseEntity<String>> {
                            exchange("/api/v1/customer/favorites/$sku", method, null, owner.cookie, owner.csrf)
                        }
                        val deadline = System.nanoTime() + java.util.concurrent.TimeUnit.SECONDS.toNanos(10)
                        var waiting = false
                        while (!waiting && System.nanoTime() < deadline) {
                            waiting = jdbc.queryForObject(
                                "SELECT EXISTS (SELECT 1 FROM pg_stat_activity WHERE ?=ANY(pg_blocking_pids(pid)) AND query LIKE '%identity_session_csrf_tokens%')",
                                Boolean::class.java, blockerPid,
                            ) == true
                            if (!waiting) Thread.sleep(20)
                        }
                        assertTrue(waiting, "favorite request must reach the CSRF row lock before capability revocation")
                        val version = jdbc.queryForObject("SELECT config_version FROM module_configurations WHERE module_code='FAVORITES'", Int::class.java)
                        val actorId = adminUserId()
                        jdbc.query("SELECT capability_session_change_configuration(?,?,?,?,?,?::jsonb,?,?)", { _, _ -> }, actorId, adminSessionId(actorId), "FAVORITES", version, state.wire, "{}", UUID.randomUUID(), "test revoke while CSRF waits")
                        blocker.commit()
                        val denied = pending.get(10, java.util.concurrent.TimeUnit.SECONDS)
                        assertEquals(409, denied.statusCode.value(), denied.body)
                        assertTrue(denied.body!!.contains("CAPABILITY_${state.wire}"), denied.body)
                        assertEquals(null, denied.headers.getFirst("X-CSRF-Token"))
                    }
                    assertEquals(beforeFavorites, jdbc.queryForList("SELECT * FROM customer_favorites WHERE customer_id=?", ownerId))
                    assertEquals(beforeTokens, jdbc.queryForList("SELECT * FROM identity_session_csrf_tokens WHERE session_id=? ORDER BY id", sessionId))
                    activate("FAVORITES")
                    // The same token is still usable after rollback, and only a successful mutation rotates it.
                    val recovered = exchange("/api/v1/customer/favorites/$sku", method, null, owner.cookie, owner.csrf)
                    assertEquals(200, recovered.statusCode.value(), recovered.body)
                    assertNotNull(recovered.headers.getFirst("X-CSRF-Token"))
                    owner = owner.copy(csrf = recovered.headers.getFirst("X-CSRF-Token")!!)
                }
            }
        } finally {
            executor.shutdownNow()
            activate("FAVORITES")
        }
    }

    @Test
    fun `order projections are scoped paged correlated and keep post sale information safe`() {
        val email = "projection-${UUID.randomUUID()}@example.com"
        val owner = registerCustomer(email)
        val ownerId = jdbc.queryForObject("SELECT id FROM customers WHERE email=?", Long::class.java, email)!!
        val ids = (1..3).map { projectionOrder(ownerId) }
        for ((path, session) in listOf(
            "/api/v1/customer/orders" to owner,
            "/api/v1/customer/orders/${ids.first()}" to owner,
            "/api/v1/user/orders" to admin,
            "/api/v1/user/orders/${ids.first()}" to admin,
        )) {
            val response = exchange(path, HttpMethod.GET, null, session.cookie)
            assertEquals(200, response.statusCode.value(), response.body)
            assertEquals("no-store", response.headers.cacheControl, path)
        }
        jdbc.update("UPDATE orders SET created_at='2026-01-01T00:00:00Z' WHERE customer_id=?", ownerId)
        fun read(path: String, session: Session = owner) = exchange(path, HttpMethod.GET, null, session.cookie)
        val page = mapper.readTree(read("/api/v1/customer/orders?size=2").body!!).path("data")
        assertEquals(3, page.path("total").asInt())
        assertEquals(true, page.path("truncated").asBoolean())
        assertEquals(ids.reversed().take(2).map { it.toString() }, page.path("items").map { it.path("id").asText() })
        val second = mapper.readTree(read("/api/v1/customer/orders?size=2&page=1").body!!).path("data")
        assertEquals(ids.first().toString(), second.path("items").first().path("id").asText())
        assertEquals(false, second.path("truncated").asBoolean())
        assertEquals(401, read("/api/v1/customer/orders", admin).statusCode.value())
        assertEquals(401, read("/api/v1/user/orders", owner).statusCode.value())
        assertEquals(404, read("/api/v1/customer/orders/${ids.first()}", customer).statusCode.value())
        for (query in listOf("size=51", "size=0", "page=-1", "orderStatus=madeup", "paymentStatus=madeup", "shipmentStatus=madeup")) {
            assertEquals(400, read("/api/v1/customer/orders?$query").statusCode.value(), query)
        }
        val id = ids.first()
        jdbc.update("UPDATE orders SET status='PAID' WHERE id=?", id)
        val paymentId = jdbc.queryForObject("INSERT INTO payments(order_id,external_reference,status,amount) VALUES (?,?,'APPROVED',100) RETURNING id", Long::class.java, id, UUID.randomUUID().toString())!!
        fun detail() = mapper.readTree(read("/api/v1/customer/orders/$id").body!!).path("data")
        assertEquals("UNAVAILABLE", detail().path("payment").path("state").asText())
        assertEquals("UNKNOWN", detail().path("orderStatus").asText())
        assertEquals("PAYMENT_NOT_VERIFIED", detail().path("fulfillmentEligibility").asText())
        val orphanPaidFilter = mapper.readTree(read("/api/v1/customer/orders?orderStatus=PAID").body!!).path("data")
        assertEquals(0, orphanPaidFilter.path("total").asInt(), "an orphan payment cannot match paid projections")
        assertEquals("PAYMENT_UNVERIFIED", detail().path("returnEligibility").asText())
        val attempt = projectionAccredit(id, paymentId)
        assertEquals("APPROVED", detail().path("payment").path("value").asText())
        val paidFilter = mapper.readTree(read("/api/v1/customer/orders?orderStatus=PAID").body!!).path("data")
        assertEquals(1, paidFilter.path("total").asInt())
        assertEquals("NOT_DELIVERED", detail().path("returnEligibility").asText())
        jdbc.update("INSERT INTO shipments(order_id,status,shipped_at,delivered_at) VALUES (?,'DELIVERED',now(),now())", id)
        assertEquals("ELIGIBLE", detail().path("returnEligibility").asText())
        jdbc.update("INSERT INTO fulfillment_events(shipment_id,event_type,actor,details) SELECT id,'DELIVERED','PRIVATE_ACTOR','{\"secret\":\"private-audit\"}'::jsonb FROM shipments WHERE order_id=?", id)
        val safe = detail()
        assertEquals("UNAVAILABLE", safe.path("buyerName").path("state").asText())
        assertEquals("KNOWN", safe.path("delivery").path("state").asText())
        assertTrue(!safe.toString().contains("PRIVATE_ACTOR") && !safe.toString().contains("private-audit"))
        val kinds = safe.path("timeline").path("value").map { it.path("kind").asText() }
        assertTrue(kinds.contains("PAYMENT_ACCREDITED") && kinds.contains("SHIPMENT_DELIVERED"), safe.toString())
        jdbc.update("INSERT INTO returns(rma_number,order_id,status) VALUES (?,?,'CLOSED')", UUID.randomUUID().toString(), id)
        assertEquals("ALREADY_OPEN", detail().path("returnEligibility").asText())
        assertEquals("NONE", detail().path("rmaStatus").asText())
        jdbc.update("INSERT INTO returns(rma_number,order_id,status) VALUES (?,?,'REQUESTED')", UUID.randomUUID().toString(), id)
        assertEquals("ALREADY_OPEN", detail().path("returnEligibility").asText(), "multiple known return rows are definitive persisted returns")
        val reversal = jdbc.queryForObject("INSERT INTO mp_order_reversal_cases(attempt_id,provider_order_id,kind,review_status,evidence_redacted) SELECT id,provider_order_id,'CHARGEBACK','UNDER_REVIEW','{}' FROM mp_checkout_attempts WHERE id=? RETURNING id", Long::class.java, attempt)!!
        assertEquals("UNAVAILABLE", detail().path("payment").path("state").asText())
        assertEquals("PAYMENT_UNVERIFIED", detail().path("returnEligibility").asText())
        assertEquals("REVERSAL_OR_INCIDENT", detail().path("fulfillmentEligibility").asText())
        jdbc.update("UPDATE mp_order_reversal_cases SET review_status='REJECTED' WHERE id=?", reversal)
        assertEquals("APPROVED", detail().path("payment").path("value").asText())
        jdbc.update("UPDATE mp_order_reversal_cases SET review_status='RESOLVED' WHERE id=?", reversal)
        assertEquals("CHARGED_BACK", detail().path("payment").path("value").asText())
        assertEquals("PAYMENT_UNVERIFIED", detail().path("returnEligibility").asText())
        val filtered = mapper.readTree(read("/api/v1/customer/orders?paymentStatus=CHARGED_BACK&shipmentStatus=DELIVERED").body!!).path("data")
        assertEquals(1, filtered.path("total").asInt())
        assertEquals(id.toString(), filtered.path("items").first().path("id").asText())
    }

    private fun projectionOrder(customerId: Long): Long {
        val key = UUID.randomUUID()
        val hash = "a".repeat(64)
        val claim = jdbc.queryForObject("INSERT INTO checkout_idempotency_claims(customer_id,checkout_idempotency_key,request_hash,checkout_snapshot) VALUES (?,?,?,'{}') RETURNING id", Long::class.java, customerId, key, hash)!!
        return jdbc.queryForObject("INSERT INTO orders(order_number,checkout_claim_id,checkout_idempotency_key,checkout_request_hash,customer_id,status,buyer_snapshot,checkout_snapshot,subtotal,shipping_cost,total) VALUES (?,?,?,?,?,'PENDING_PAYMENT','{\"street\":\"Main\",\"number\":\"1\",\"city\":\"City\",\"province\":\"Province\",\"postalCode\":\"1000\"}','{}',100,0,100) RETURNING id", Long::class.java, UUID.randomUUID().toString(), claim, key, hash, customerId)!!
    }

    private fun projectionAccredit(orderId: Long, paymentId: Long): Long {
        val provider = UUID.randomUUID().toString()
        val attempt = jdbc.queryForObject("INSERT INTO mp_checkout_attempts(order_id,payment_id,attempt_no,external_reference,idempotency_key,request_hash,amount,currency,snapshot,provider_order_id,state) VALUES (?,?,1,?,?,?,100,'ARS','{}',?,'ACCREDITED') RETURNING id", Long::class.java, orderId, paymentId, UUID.randomUUID().toString(), UUID.randomUUID(), "a".repeat(64), provider)!!
        val inbox = jdbc.queryForObject("INSERT INTO mp_order_notification_inbox(raw_topic,query_data_id,provider_order_id_candidate,x_request_id,signature_version,signature_result,envelope_redacted,disposition) VALUES ('merchant_order',?,?,?,'v1','ACCEPTED','{}','PROCESSABLE') RETURNING id", Long::class.java, provider, provider, UUID.randomUUID().toString())!!
        jdbc.update("INSERT INTO mp_order_commercial_applications(inbox_id,attempt_id,order_id,provider_order_id,transition,confirmed_amount,confirmed_currency) VALUES (?,?,?,?,'PAYMENT_ACCREDITED',100,'ARS')", inbox, attempt, orderId, provider)
        return attempt
    }

    private fun activate(module: String) {
        val state = jdbc.queryForObject("SELECT state FROM module_configurations WHERE module_code=?", String::class.java, module)
        if (state == "ACTIVE") return
        val version = jdbc.queryForObject("SELECT config_version FROM module_configurations WHERE module_code=?", Int::class.java, module)
        val actorId = adminUserId()
        jdbc.query("SELECT capability_session_change_configuration(?,?,?,?,?,?::jsonb,?,?)", { _, _ -> }, actorId, adminSessionId(actorId), module, version, "ACTIVE", jdbc.queryForObject("SELECT config::text FROM module_configurations WHERE module_code=?",String::class.java,module), UUID.randomUUID(), "test")
    }

    private fun adminSessionId(actorId: Long): UUID = jdbc.queryForObject(
        "SELECT id FROM identity_sessions WHERE subject_kind='USER' AND user_id=? AND revoked_at IS NULL ORDER BY issued_at DESC LIMIT 1",
        UUID::class.java,
        actorId,
    )!!

    private fun provisionAdmin(email: String, role: String = "ADMIN"): Session {
        val hash = passwords.hash("a-very-long-password".toCharArray())
        val userId = jdbc.queryForObject("INSERT INTO users(email,password_hash,first_name,last_name) VALUES(?,?, 'Admin','User') RETURNING id", Long::class.java, email, hash)
        jdbc.update("INSERT INTO user_roles(user_id,role_id) SELECT ?, id FROM roles WHERE code=?", userId, role)
        val login = exchange("/api/v1/internal/auth/login", HttpMethod.POST, """{"email":"$email","password":"a-very-long-password"}""")
        val cookie = login.headers.getFirst(HttpHeaders.SET_COOKIE) ?: error("admin login ${login.statusCode} ${login.body}")
        val csrf = login.headers.getFirst("X-CSRF-Token") ?: error("admin login missing csrf ${login.statusCode} ${login.body}")
        return Session(cookie.substringBefore(';'), csrf)
    }

    private fun registerCustomer(email: String): Session {
        val registered = exchange("/api/v1/customer/auth/register", HttpMethod.POST, """{"email":"$email","password":"a-very-long-password","firstName":"Person","lastName":"One"}""")
        return Session(registered.headers.getFirst(HttpHeaders.SET_COOKIE)!!.substringBefore(';'), registered.headers.getFirst("X-CSRF-Token")!!)
    }

    private fun loginCustomer(email: String): Session {
        val login = exchange("/api/v1/customer/auth/login", HttpMethod.POST, """{"email":"$email","password":"a-very-long-password"}""")
        return Session(login.headers.getFirst(HttpHeaders.SET_COOKIE)!!.substringBefore(';'), login.headers.getFirst("X-CSRF-Token")!!)
    }

    private fun addAddress(session: Session): Session {
        val created = exchange("/api/v1/customer/me/addresses", HttpMethod.POST, """{"street":"Main","number":"1","city":"City","province":"Province","postalCode":"1000","isDefault":true}""", session.cookie, session.csrf)
        return session.copy(csrf = created.headers.getFirst("X-CSRF-Token")!!, addressId = Regex(""""id"\s*:\s*(\d+)""").find(created.body!!)!!.groupValues[1])
    }

    private fun adminUserId() = jdbc.queryForObject("SELECT id FROM users WHERE email LIKE 'admin-%' ORDER BY id DESC LIMIT 1", Long::class.java)!!

    private fun configureDeliveryFixture() {
        val version=jdbc.queryForObject("SELECT config_version FROM module_configurations WHERE module_code='MANUAL_FULFILLMENT'",Int::class.java)!!
        val response=exchange("/api/v1/user/capabilities/MANUAL_FULFILLMENT/policy",HttpMethod.PUT,"""{"expectedConfigVersion":$version,"reason":"Explicit checkout fixture","correlationId":"${UUID.randomUUID()}","pickup":{"enabled":false},"localDelivery":{"enabled":true,"label":"Test local delivery ${UUID.randomUUID()}","cost":"0.00","minDays":1,"maxDays":2}}""",admin.cookie,admin.csrf)
        assertEquals(200,response.statusCode.value(),response.body)
        admin=admin.copy(csrf=response.headers.getFirst("X-CSRF-Token")!!)
    }
    // A retry sends the originally observed context, even after checkout clears the cart.
    private val checkoutRevisionFixtures = java.util.concurrent.ConcurrentHashMap<String, Pair<String, String?>>()

    private fun deliveryFixtureBody(path:String,body:String?,cookie:String?):String? {
        if(path!="/api/v1/customer/checkout" || body==null) return body
        val json=com.fasterxml.jackson.module.kotlin.jacksonObjectMapper().readTree(body) as com.fasterxml.jackson.databind.node.ObjectNode
        if(!json.has("deliveryMode")) {
            json.put("deliveryMode",com.storecore.commerce.domain.DeliveryMode.LOCAL_DELIVERY.name)
            json.put("deliveryConfigurationVersion",jdbc.queryForObject("SELECT config_version FROM module_configurations WHERE module_code='MANUAL_FULFILLMENT'",Int::class.java)!!)
        }
        if (!json.has("cartRevision")) {
            val revisions = checkoutRevisionFixtures.computeIfAbsent(json.path("idempotencyKey").asText()) {
                val cart = exchange("/api/v1/customer/cart", HttpMethod.GET, null, cookie)
                assertEquals(200, cart.statusCode.value(), cart.body)
                val revision = com.fasterxml.jackson.module.kotlin.jacksonObjectMapper().readTree(cart.body!!).path("data").path("revision").asText()
                assertTrue(revision.matches(Regex("[0-9a-f]{64}")), "cart must expose its authoritative revision")
                val addressRevision = json.path("addressId").asText(null)?.let { addressId ->
                    val addresses = exchange("/api/v1/customer/me/addresses", HttpMethod.GET, null, cookie)
                    assertEquals(200, addresses.statusCode.value(), addresses.body)
                    val selected = com.fasterxml.jackson.module.kotlin.jacksonObjectMapper().readTree(addresses.body!!).path("data").single { it.path("id").asText() == addressId }
                    selected.path("revision").asText().also { java.time.Instant.parse(it) }
                }
                revision to addressRevision
            }
            json.put("cartRevision", revisions.first)
            if (!json.has("addressRevision")) revisions.second?.let { json.put("addressRevision", it) }
        }
        if (!json.has("loyaltyReservation")) json.putNull("loyaltyReservation")
        if (!json.has("addressId")) json.putNull("addressId")
        if (!json.has("addressRevision")) json.putNull("addressRevision")
        return json.toString()
    }

    private fun exchange(path: String, method: HttpMethod, body: String?, cookie: String? = null, csrf: String? = null, origin: String = "http://localhost:4200",key: UUID? = null) = http.exchange(
        URI("http://localhost:$port$path"), method,
        HttpEntity(deliveryFixtureBody(path,body,cookie), HttpHeaders().apply {
            contentType = MediaType.APPLICATION_JSON
            set(HttpHeaders.ORIGIN, origin)
            cookie?.let { set(HttpHeaders.COOKIE, it) }
            csrf?.let { set("X-CSRF-Token", it) }
            key?.let { set("Idempotency-Key",it.toString()) }
        }), String::class.java,
    )

    private data class Session(val cookie: String, val csrf: String, val addressId: String = "")

    companion object {
        private val postgres = PostgreSQLContainer<Nothing>("postgres:16-alpine")

        @JvmStatic
        @DynamicPropertySource
        fun database(registry: DynamicPropertyRegistry) {
            postgres.start()
            registry.add("spring.datasource.url") { postgres.jdbcUrl }
            registry.add("spring.datasource.username") { postgres.username }
            registry.add("spring.datasource.password") { postgres.password }
        }
    }
}
