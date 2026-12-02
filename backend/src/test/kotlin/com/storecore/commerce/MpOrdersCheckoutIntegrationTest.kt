package com.storecore.commerce

import com.storecore.commerce.domain.RecoverSearchMarker
import com.storecore.commerce.application.port.output.OfficialOrderCommandPort
import com.storecore.commerce.application.port.output.OfficialOrderCreateRequest
import com.storecore.commerce.application.port.output.OfficialOrderQueryPort
import com.storecore.commerce.application.port.output.OfficialOrderSearchQuery
import com.storecore.commerce.application.port.output.OfficialOrderSearchResult
import com.storecore.commerce.application.port.output.OfficialWebhookSignaturePort
import com.storecore.commerce.application.port.output.WebhookSignatureDecision
import com.storecore.commerce.domain.CreationObservation
import com.storecore.commerce.domain.OfficialOrderResource
import com.storecore.commerce.domain.OfficialOrderTransaction
import com.storecore.commerce.domain.OfficialPaidAmount
import com.storecore.commerce.domain.PaymentCurrency
import com.storecore.commerce.domain.RemoteOrderCandidate
import com.storecore.commerce.infrastructure.mporders.CheckoutAttemptCheckpoint
import com.storecore.commerce.infrastructure.mporders.CheckoutAttemptCheckpoints
import com.storecore.commerce.infrastructure.mporders.MpCheckoutAttemptService
import com.storecore.commerce.infrastructure.mporders.MpOrderApplicationWorker
import com.storecore.commerce.infrastructure.mporders.StuckMarkerRecoverDriver
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.test.context.TestConfiguration
import org.springframework.boot.test.web.client.TestRestTemplate
import org.springframework.boot.test.web.server.LocalServerPort
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Import
import org.springframework.context.annotation.Primary
import org.springframework.http.HttpEntity
import org.springframework.http.HttpHeaders
import org.springframework.http.HttpMethod
import org.springframework.http.MediaType
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.test.context.DynamicPropertyRegistry
import org.springframework.test.context.DynamicPropertySource
import org.testcontainers.containers.PostgreSQLContainer
import java.math.BigDecimal
import java.net.URI
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference
import javax.sql.DataSource
import org.springframework.transaction.support.TransactionSynchronizationManager

@SpringBootTest(
    webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
    properties = [
        "storecore.installation-guard.enabled=false",
        "storecore.integrations.refetch-delay-ms=3600000",
        "storecore.integrations.mp-orders.adapter=fake",
        "storecore.integrations.mp-orders.accepted-topic=order",
        "storecore.integrations.mp-orders.expected-user-id=user-1",
        "storecore.integrations.mp-orders.expected-application-id=app-1",
        "storecore.integrations.mp-orders.checkout-url-hosts[0]=www.mercadopago.com.ar",
        "storecore.integrations.mp-orders.stuck-marker-backoff-ms=1000",
    ],
)
@Import(MpOrdersCheckoutIntegrationTest.Fakes::class)
class MpOrdersCheckoutIntegrationTest(
    @Autowired private val http: TestRestTemplate,
    @Autowired private val jdbc: JdbcTemplate,
    @Autowired private val passwords: com.storecore.identity.infrastructure.security.Argon2PasswordHasher,
    @Autowired private val attempts: MpCheckoutAttemptService,
    @Autowired private val worker: MpOrderApplicationWorker,
    @Autowired private val stuckMarkerDriver: StuckMarkerRecoverDriver,
    @LocalServerPort private val port: Int,
) {
    private lateinit var admin: Session
    private lateinit var customer: Session
    @Autowired private lateinit var localCarts: com.storecore.commerce.infrastructure.JdbcCartService
    @Autowired private lateinit var localTransactions: org.springframework.transaction.support.TransactionTemplate
    @Autowired private lateinit var checkoutEvidence: com.storecore.commerce.infrastructure.LoyaltyCheckoutEvidenceService
    @Autowired private lateinit var deliveryPolicies: com.storecore.commerce.infrastructure.ManualFulfillmentPolicyReader
    @Autowired private lateinit var mapper: com.fasterxml.jackson.databind.ObjectMapper
    @Autowired private lateinit var reports: com.storecore.channelreporting.application.StoreCoreCreatedOrderReportRepository

    @Test fun `legacy completed checkout without fingerprint version replays and recovers remote attachment`() {
        val fixture = localCheckoutFixture()
        val key = UUID.randomUUID()
        val cart = localCarts.read(fixture.first)
        val option = deliveryPolicies.selection(com.storecore.commerce.domain.DeliveryMode.PICKUP, fixture.third)
        val delivery = com.storecore.commerce.domain.DeliveryPolicySnapshot(option.mode, option.label, option.cost,
            option.minDays, option.maxDays, option.configurationVersion,
            com.storecore.commerce.domain.DeliveryDestination.Pickup(option.destination!!), option.instructions)
        val legacyFingerprint = com.storecore.commerce.infrastructure.sha256(mapper.writeValueAsString(listOf(
            option.mode.name, fixture.third, null, null, fixture.second, PaymentCurrency.ARS.name)))
        val requestHash = com.storecore.commerce.infrastructure.sha256(
            legacyFingerprint + "|" + mapper.writeValueAsString(cart.lines) + "|" + mapper.writeValueAsString(delivery))
        val payload = mapper.createObjectNode().putNull("addressId").put("commandFingerprint", legacyFingerprint)
            .set<com.fasterxml.jackson.databind.node.ObjectNode>("delivery", mapper.valueToTree(delivery))
            .put("currency", PaymentCurrency.ARS.name).put("reservationSagaKey", UUID.randomUUID().toString())
            .set<com.fasterxml.jackson.databind.node.ObjectNode>("lines", mapper.valueToTree(cart.lines))
        val lineKeys = payload.putObject("lineKeys")
        cart.lines.forEach { lineKeys.put(it.sku, UUID.randomUUID().toString()) }
        val claim = jdbc.queryForObject("INSERT INTO checkout_idempotency_claims(customer_id,checkout_idempotency_key,request_hash,checkout_snapshot,state) VALUES (?,?,?,?::jsonb,'COMPLETED') RETURNING id",
            Long::class.java, fixture.first.customerId, key, requestHash, payload.toString())!!
        val subtotal = cart.lines.fold(BigDecimal.ZERO) { total, line -> total + line.effectiveUnitPrice.multiply(BigDecimal(line.quantity)) }
        val order = jdbc.queryForObject("INSERT INTO orders(order_number,checkout_claim_id,checkout_idempotency_key,checkout_request_hash,customer_id,status,buyer_snapshot,checkout_snapshot,subtotal,shipping_cost,total,currency) VALUES (?,?,?,?,?,'PENDING_PAYMENT','{}',?::jsonb,?,?,?,'ARS') RETURNING id",
            Long::class.java, "SC-$claim", claim, key, requestHash, fixture.first.customerId, payload.toString(), subtotal, option.cost, subtotal + option.cost)!!
        cart.lines.forEach { line ->
            val variant = jdbc.queryForObject("SELECT id FROM product_variants WHERE sku=?", Long::class.java, line.sku)!!
            jdbc.update("INSERT INTO order_items(order_id,variant_id,product_snapshot,quantity,original_unit_price,discount_amount,effective_unit_price,subtotal) VALUES (?,? ,?::jsonb,?,?,?,?,?)",
                order, variant, mapper.writeValueAsString(mapOf("sku" to line.sku, "name" to line.name)), line.quantity,
                line.originalUnitPrice, line.discountAmount, line.effectiveUnitPrice, line.effectiveUnitPrice.multiply(BigDecimal(line.quantity)))
        }
        jdbc.update("INSERT INTO payments(order_id,external_reference,status,amount,currency) VALUES (?,?,'PENDING',?,'ARS')", order, "SC-$claim", subtotal + option.cost)
        jdbc.update("DELETE FROM cart_items WHERE cart_id=(SELECT id FROM carts WHERE customer_id=?)", fixture.first.customerId)

        val replay = localTransactions.execute { localCarts.checkout(fixture.first, key, null, PaymentCurrency.ARS,
            com.storecore.commerce.domain.DeliveryMode.PICKUP, fixture.third, fixture.second, null,
            com.storecore.loyalty.domain.CheckoutLoyaltySelection.None) }!!
        assertEquals(order.toString(), replay.orderId)
        assertEquals(1, jdbc.queryForObject("SELECT count(*) FROM orders WHERE checkout_claim_id=?", Int::class.java, claim))
        assertEquals(0, jdbc.queryForObject("SELECT count(*) FROM loyalty_order_snapshots WHERE order_id=?", Int::class.java, order))
        val providerOrderId = "ORD-LEGACY-${UUID.randomUUID()}"
        Fakes.createResult.set(
            CreationObservation.VerifiedSuccess(
                providerOrderId,
                "https://www.mercadopago.com.ar/checkout/$providerOrderId",
            ),
        )
        val attached = localCarts.attachRemoteCheckout(replay)
        assertTrue(!attached.checkoutUrl.isNullOrBlank())
        assertEquals(1, Fakes.createRequests.size)
    }

    @Test fun `selected checkout binds held points with exact net amounts and survives unrelated wallet revision`() {
        val fixture = localCheckoutFixture()
        val (reservation, wallet) = quotedReservation(fixture)
        // The quote wallet revisions are historical; another valid wallet change must not invalidate the hold.
        jdbc.update("UPDATE loyalty_wallets SET revision=revision+1 WHERE id=?", wallet)
        val selection = com.storecore.loyalty.domain.CheckoutLoyaltySelection.fromWire(true, reservation.toString(), "0")
        val key = UUID.randomUUID()
        fun checkout() = localTransactions.execute {
            localCarts.checkout(fixture.first, key, null, PaymentCurrency.ARS, com.storecore.commerce.domain.DeliveryMode.PICKUP,
                fixture.third, fixture.second, null, selection)
        }!!
        val receipt = checkout()
        assertEquals(BigDecimal("199.00"), jdbc.queryForObject("SELECT subtotal FROM orders WHERE id=?", BigDecimal::class.java, receipt.orderId.toLong()))
        assertEquals(BigDecimal("199.00"), jdbc.queryForObject("SELECT amount FROM payments WHERE order_id=?", BigDecimal::class.java, receipt.orderId.toLong()))
        assertEquals(BigDecimal("200.00"), jdbc.queryForObject("SELECT subtotal FROM order_items WHERE order_id=?", BigDecimal::class.java, receipt.orderId.toLong()))
        assertEquals("PAYMENT_PENDING", jdbc.queryForObject("SELECT state FROM loyalty_reservation_states WHERE reservation_id=?", String::class.java, reservation))
        assertEquals(3L, jdbc.queryForObject("SELECT revision FROM loyalty_wallets WHERE id=?", Long::class.java, wallet))
        assertEquals(1L, jdbc.queryForObject("SELECT held FROM loyalty_lot_partitions WHERE wallet_id=?", Long::class.java, wallet))
        assertEquals(receipt, checkout())
        assertEquals(1, jdbc.queryForObject("SELECT count(*) FROM loyalty_checkout_bindings WHERE reservation_id=?", Int::class.java, reservation))
        assertTrue(Fakes.createRequests.isEmpty())
    }

    @Test fun `discounted net total reaches provider attempt and reporting while order items keep gross prices`() {
        val fixture = localCheckoutFixture()
        val (reservation, _) = quotedReservation(fixture)
        val selection = com.storecore.loyalty.domain.CheckoutLoyaltySelection.fromWire(true, reservation.toString(), "0")
        val receipt = localTransactions.execute {
            localCarts.checkout(fixture.first, UUID.randomUUID(), null, PaymentCurrency.ARS, com.storecore.commerce.domain.DeliveryMode.PICKUP,
                fixture.third, fixture.second, null, selection)
        }!!
        val orderId = receipt.orderId.toLong()
        val item = jdbc.queryForMap("SELECT original_unit_price,effective_unit_price,subtotal FROM order_items WHERE order_id=?", orderId)
        assertEquals(BigDecimal("100.00"), item["original_unit_price"])
        assertEquals(BigDecimal("100.00"), item["effective_unit_price"])
        assertEquals(BigDecimal("200.00"), item["subtotal"])

        val providerOrderId = "ORD-NET-${UUID.randomUUID()}"
        Fakes.createResult.set(CreationObservation.VerifiedSuccess(providerOrderId, "https://www.mercadopago.com.ar/checkout/$providerOrderId"))
        assertTrue(!attempts.startForLocalOrder(orderId).isNullOrBlank())
        assertEquals(BigDecimal("199.00"), Fakes.lastRequest.get()!!.amount)
        assertEquals(BigDecimal("199.00"), jdbc.queryForObject("SELECT amount FROM mp_checkout_attempts WHERE order_id=?", BigDecimal::class.java, orderId))

        val attemptId = jdbc.queryForObject("SELECT id FROM mp_checkout_attempts WHERE order_id=?", Long::class.java, orderId)!!
        jdbc.update("UPDATE orders SET created_at='2003-05-15T12:00:00Z' WHERE id=?", orderId)
        jdbc.update("UPDATE mp_checkout_attempts SET state='ACCREDITED' WHERE id=?", attemptId)
        jdbc.update("UPDATE payments SET status='APPROVED' WHERE order_id=?", orderId)
        jdbc.update("UPDATE orders SET status='PAID' WHERE id=?", orderId)
        val inbox = jdbc.queryForObject(
            """INSERT INTO mp_order_notification_inbox(raw_topic,query_data_id,provider_order_id_candidate,x_request_id,
               signature_version,signature_result,envelope_redacted,disposition)
               VALUES ('order',?,?,?,'v1','ACCEPTED','{}','PROCESSABLE') RETURNING id""",
            Long::class.java, providerOrderId, providerOrderId, "req-${UUID.randomUUID()}")!!
        jdbc.update(
            """INSERT INTO mp_order_commercial_applications(inbox_id,attempt_id,order_id,provider_order_id,transition,
               confirmed_amount,confirmed_currency,applied_at)
               VALUES (?,?,?,?,'PAYMENT_ACCREDITED',199.00,'ARS','2003-05-16T12:00:00Z')""",
            inbox, attemptId, orderId, providerOrderId)
        val report = kotlin.test.assertIs<com.storecore.channelreporting.application.StoreCoreCreatedOrderReadResult.Found>(
            reports.read("2003-05-01", "2003-06-01")).report
        assertEquals("199.00", report.createdOrdersValue()!!.nominalTotal.wire)
        assertEquals("1", report.appliedAccreditationsValue()!!.count.wire)
        assertEquals("199.00", report.appliedAccreditationsValue()!!.confirmedGross.wire)
        assertEquals("199.00", report.appliedAccreditationsValue()!!.merchandiseSubtotal.wire)
    }

    @Test fun `explicit null checkout with matching profile freezes available zero redemption earning`() {
        val fixture = localCheckoutFixture()
        localTransactions.executeWithoutResult {
            val variant = jdbc.queryForObject("SELECT i.variant_id FROM cart_items i JOIN carts c ON c.id=i.cart_id WHERE c.customer_id=?", Long::class.java, fixture.first.customerId)!!
            jdbc.update("INSERT INTO catalog_loyalty_price_profiles(variant_id,revision,currency,gross_unit_minor,merchandise_unit_minor,excluded_tax_unit_minor,classification,evidence_kind,source_reference,admin_command_id,recorded_at) VALUES (?,1,'ARS',10000,8000,2000,'STANDARD','MERCHANT_ACCOUNTANT_PROFILE','null-selection-profile',?,date_trunc('second',clock_timestamp()))", variant, UUID.randomUUID())
        }
        val receipt = localTransactions.execute {
            localCarts.checkout(fixture.first, UUID.randomUUID(), null, PaymentCurrency.ARS, com.storecore.commerce.domain.DeliveryMode.PICKUP,
                fixture.third, fixture.second, null, com.storecore.loyalty.domain.CheckoutLoyaltySelection.None)
        }!!
        val orderId = receipt.orderId.toLong()
        val snapshot = jdbc.queryForMap("SELECT availability,unavailable_reason,reservation_id,discount_minor,final_earning_minor,net_subtotal_minor FROM loyalty_order_snapshots WHERE order_id=?", orderId)
        assertEquals("AVAILABLE", snapshot["availability"])
        assertEquals(null, snapshot["unavailable_reason"])
        assertEquals(null, snapshot["reservation_id"])
        assertEquals(0L, snapshot["discount_minor"])
        assertEquals(16000L, snapshot["final_earning_minor"])
        assertEquals(20000L, snapshot["net_subtotal_minor"])
        val line = jdbc.queryForMap("SELECT allocated_discount_minor,payable_minor,eligible_minor,final_earning_minor FROM loyalty_order_lines WHERE order_id=?", orderId)
        assertEquals(0L, line["allocated_discount_minor"])
        assertEquals(20000L, line["payable_minor"])
        assertEquals(16000L, line["eligible_minor"])
        assertEquals(16000L, line["final_earning_minor"])
        assertEquals(BigDecimal("200.00"), jdbc.queryForObject("SELECT subtotal FROM orders WHERE id=?", BigDecimal::class.java, orderId))
        assertEquals(0, jdbc.queryForObject("SELECT count(*) FROM loyalty_checkout_bindings WHERE order_id=?", Int::class.java, orderId))
        assertTrue(Fakes.createRequests.isEmpty())
    }

    private fun quotedReservation(fixture: Triple<com.storecore.identity.domain.CustomerPrincipal, String, Int>): Pair<UUID, Long> {
        activate("LOYALTY")
        val reservation = UUID.randomUUID()
        val wallet = localTransactions.execute {
            val walletId = issueCheckoutPoints(fixture.first.customerId)
            val line = jdbc.query("SELECT i.id,i.variant_id,i.quantity FROM cart_items i JOIN carts c ON c.id=i.cart_id WHERE c.customer_id=?", { rs, _ ->
                com.storecore.loyalty.domain.LoyaltyCartLine(rs.getLong("id"), rs.getLong("variant_id"), rs.getLong("quantity"), loyaltyMinor(10000), loyaltyMinor(10000), com.storecore.loyalty.domain.LoyaltyDiscountState.NONE)
            }, fixture.first.customerId).single()
            jdbc.update("INSERT INTO catalog_loyalty_price_profiles(variant_id,revision,currency,gross_unit_minor,merchandise_unit_minor,excluded_tax_unit_minor,classification,evidence_kind,source_reference,admin_command_id,recorded_at) VALUES (?,1,'ARS',10000,8000,2000,'STANDARD','MERCHANT_ACCOUNTANT_PROFILE','checkout-profile',?,date_trunc('second',clock_timestamp()))", line.variantId, UUID.randomUUID())
            checkoutEvidence.lockCatalog(fixture.first, listOf(line.variantId))
            val fingerprint = com.storecore.loyalty.domain.CartFingerprint.fromWire(fixture.second)!!
            val candidate = checkoutEvidence.prepare(fixture.first, com.storecore.loyalty.domain.CheckoutLoyaltySelection.None, fingerprint, listOf(line)).candidates.single()
            val admitted = (com.storecore.loyalty.domain.LoyaltyEvidenceAdmissionStep.admit(line, candidate.source, candidate.latestProfileRevision, com.storecore.loyalty.domain.LoyaltyEvidencePurpose.REDEMPTION) as com.storecore.loyalty.domain.LoyaltyEvidenceAdmission.Available).snapshot
            val point = com.storecore.loyalty.domain.LoyaltyPoints.fromWire("1")!!
            val quote = (com.storecore.loyalty.domain.LoyaltyQuoteEvidenceStep.freeze(fingerprint, com.storecore.loyalty.domain.LoyaltyEvidenceRevision.fromWire("0")!!, listOf(admitted), point, point) as com.storecore.loyalty.domain.LoyaltyEvidenceAdmission.Available).snapshot
            val lines = """[{"cart_item_id":${line.cartItemId},"variant_id":${line.variantId},"profile_id":${candidate.source!!.id},"profile_revision":1,"quantity":2,"original_unit_minor":10000,"effective_unit_minor":10000,"gross_minor":20000,"merchandise_minor":16000,"excluded_tax_minor":4000,"eligible_minor":16000,"classification":"STANDARD","existing_discount_state":"NONE"}]"""
            jdbc.queryForList("SELECT loyalty_quote_checkout_reservation(?,?,?,?,?,NULL,?,?,?,?,?,?,?,?::jsonb)", fixture.first.customerId, fixture.first.sessionId, UUID.randomUUID(), reservation, walletId, 0L, 1L, 16000L, false, "d".repeat(64), fixture.second, quote.hash.value, lines)
            walletId
        }!!
        return reservation to wallet
    }

    private fun loyaltyMinor(value: Long) = com.storecore.loyalty.domain.LoyaltyMinorUnits.fromWire(value.toString())!!
    private fun issueCheckoutPoints(customerId: Long): Long {
        val wallet = jdbc.queryForObject("INSERT INTO loyalty_wallets(customer_id) VALUES (?) RETURNING id", Long::class.java, customerId)!!
        val source = UUID.randomUUID()
        val accepted = jdbc.queryForObject("SELECT date_trunc('second',clock_timestamp())", java.sql.Timestamp::class.java)!!
        jdbc.update("INSERT INTO loyalty_source_applications(id,wallet_id,source_type,source_id,policy_version,points,accepted_at) VALUES (?,?,'ADMIN_ADJUSTMENT',?,'loyalty-policy-v1',1000,?)", source, wallet, source.toString(), accepted)
        val ledger = jdbc.queryForObject("INSERT INTO loyalty_ledger(wallet_id,source_application_id,movement,direction,points,recorded_at) VALUES (?,?,'MANUAL_ADJUSTMENT','CREDIT',1000,?) RETURNING id", Long::class.java, wallet, source, accepted)!!
        val lot = jdbc.queryForObject("INSERT INTO loyalty_lots(wallet_id,ledger_id,issued,accepted_at,expires_at) VALUES (?,?,1000,?,?) RETURNING id", Long::class.java, wallet, ledger, accepted, java.sql.Timestamp.from(accepted.toInstant().plusSeconds(31536000)))!!
        jdbc.update("INSERT INTO loyalty_lot_partitions(lot_id,wallet_id,issued,free,held,redeemed,expired,reversed) VALUES (?,?,1000,1000,0,0,0,0)", lot, wallet)
        jdbc.update("INSERT INTO loyalty_allocation_events(id,wallet_id,lot_id,ledger_id,kind,points,recorded_at) VALUES (?,?,?,?,'ISSUE',1000,?)", UUID.randomUUID(), wallet, lot, ledger, accepted)
        return wallet
    }

    @Test fun `explicit null local checkout freezes unavailable evidence and exact replay rejects another selection`() {
        val fixture = localCheckoutFixture()
        val key = UUID.randomUUID()
        fun checkout(selection: com.storecore.loyalty.domain.CheckoutLoyaltySelection) = localTransactions.execute {
            localCarts.checkout(fixture.first, key, null, PaymentCurrency.ARS, com.storecore.commerce.domain.DeliveryMode.PICKUP,
                fixture.third, fixture.second, null, selection)
        }!!
        val first = checkout(com.storecore.loyalty.domain.CheckoutLoyaltySelection.None)
        assertEquals("UNAVAILABLE", jdbc.queryForObject("SELECT availability FROM loyalty_order_snapshots WHERE order_id=?", String::class.java, first.orderId.toLong()))
        assertEquals("MISSING_PROFILE", jdbc.queryForObject("SELECT unavailable_reason FROM loyalty_order_snapshots WHERE order_id=?", String::class.java, first.orderId.toLong()))
        assertEquals(0, jdbc.queryForObject("SELECT count(*) FROM loyalty_order_lines WHERE order_id=?", Int::class.java, first.orderId.toLong()))
        assertEquals(first, checkout(com.storecore.loyalty.domain.CheckoutLoyaltySelection.None))
        val changed = com.storecore.loyalty.domain.CheckoutLoyaltySelection.fromWire(true, UUID.randomUUID().toString(), "0")
        org.junit.jupiter.api.Assertions.assertThrows(com.storecore.commerce.application.CheckoutConflict::class.java) { checkout(changed) }
        assertEquals(1, jdbc.queryForObject("SELECT count(*) FROM checkout_idempotency_claims WHERE customer_id=? AND checkout_idempotency_key=?", Int::class.java, fixture.first.customerId, key))
        assertEquals(0, jdbc.queryForObject("SELECT count(*) FROM cart_items i JOIN carts c ON c.id=i.cart_id WHERE c.customer_id=?", Int::class.java, fixture.first.customerId))
        assertTrue(Fakes.createRequests.isEmpty(), "local checkout must not call provider")
    }

    @Test fun `failure after frozen checkout rolls back all local effects and retains cart`() {
        val fixture = localCheckoutFixture()
        val key = UUID.randomUUID()
        val inventoryBefore = jdbc.queryForObject("SELECT sum(b.reserved_quantity) FROM inventory_balances b", Long::class.java)
        org.junit.jupiter.api.Assertions.assertThrows(IllegalStateException::class.java) {
            localTransactions.executeWithoutResult {
                localCarts.checkout(fixture.first, key, null, PaymentCurrency.ARS, com.storecore.commerce.domain.DeliveryMode.PICKUP,
                    fixture.third, fixture.second, null, com.storecore.loyalty.domain.CheckoutLoyaltySelection.None)
                throw IllegalStateException("injected after snapshot and cart clear")
            }
        }
        assertEquals(0, jdbc.queryForObject("SELECT count(*) FROM checkout_idempotency_claims WHERE checkout_idempotency_key=?", Int::class.java, key))
        assertEquals(0, jdbc.queryForObject("SELECT count(*) FROM orders WHERE checkout_idempotency_key=?", Int::class.java, key))
        assertEquals(0, jdbc.queryForObject("SELECT count(*) FROM loyalty_order_snapshots s JOIN orders o ON o.id=s.order_id WHERE o.customer_id=?", Int::class.java, fixture.first.customerId))
        assertEquals(inventoryBefore, jdbc.queryForObject("SELECT sum(b.reserved_quantity) FROM inventory_balances b", Long::class.java))
        assertEquals(fixture.second, localCarts.read(fixture.first).revision)
        assertTrue(Fakes.createRequests.isEmpty())
    }

    private fun localCheckoutFixture(): Triple<com.storecore.identity.domain.CustomerPrincipal, String, Int> {
        val sku = "LOCAL-${UUID.randomUUID()}"
        putProduct(sku, "Local evidence", available = 5)
        val added = exchange("/api/v1/customer/cart/items", HttpMethod.PUT, """{"sku":"$sku","quantity":2}""", customer.cookie, customer.csrf)
        assertEquals(200, added.statusCode.value(), added.body)
        customer = customer.copy(csrf = added.headers.getFirst("X-CSRF-Token")!!)
        val principal = jdbc.query("SELECT id,customer_id FROM identity_sessions WHERE customer_id=(SELECT max(id) FROM customers) AND revoked_at IS NULL ORDER BY issued_at DESC LIMIT 1", { rs, _ ->
            com.storecore.identity.domain.CustomerPrincipal(rs.getObject("id", UUID::class.java), rs.getLong("customer_id"))
        }).single()
        val version = jdbc.queryForObject("SELECT config_version FROM module_configurations WHERE module_code='MANUAL_FULFILLMENT'", Int::class.java)!!
        return Triple(principal, localCarts.read(principal).revision, version)
    }

    @BeforeEach
    fun seed() {
        jdbc.update("INSERT INTO installation_settings(installation_id,business_name,allowed_host,currency) VALUES (1,'Test','localhost','ARS') ON CONFLICT (installation_id) DO UPDATE SET currency='ARS'")
        Fakes.orders.clear()
        Fakes.createResult.set(null)
        Fakes.searchResult.set(OfficialOrderSearchResult(emptyList(), 1, true))
        Fakes.createRequests.clear()
        Fakes.throwOnCreate.set(false)
        Fakes.transactionActiveAtCreate.set(null)
        Fakes.durableAttemptVisibleAtCreate.set(null)
        Fakes.createHandler.set(null)
        admin = provisionAdmin("admin-${UUID.randomUUID()}@example.com")
        customer = registerCustomer("shopper-${UUID.randomUUID()}@example.com")
        listOf("STOREFRONT", "CATALOG", "PAYMENTS_MP", "MANUAL_FULFILLMENT", "PROFILE_CONTENT").forEach { activate(it) }
        configureDeliveryFixture()
    }

    @Test fun `delivery cost reaches local order payment and fake provider total`() {
        configureDeliveryFixture("3.50")
        val orderId=checkoutWithQuantity("FEE-${UUID.randomUUID()}",2)
        assertEquals(BigDecimal("203.50"),jdbc.queryForObject("SELECT total FROM orders WHERE id=?",BigDecimal::class.java,orderId))
        assertEquals(BigDecimal("3.50"),jdbc.queryForObject("SELECT shipping_cost FROM orders WHERE id=?",BigDecimal::class.java,orderId))
        assertEquals(BigDecimal("203.50"),jdbc.queryForObject("SELECT amount FROM payments WHERE order_id=?",BigDecimal::class.java,orderId))
        assertEquals(BigDecimal("203.50"),Fakes.lastRequest.get()!!.amount)
    }

    @Test fun `paid pickup has ready collected timeline and return without tracking or fake shipment`() {
        val orderId=checkoutWithQuantity("COLLECT-${UUID.randomUUID()}",1,mode=com.storecore.commerce.domain.DeliveryMode.PICKUP)
        val provider="COLLECT-${UUID.randomUUID()}"
        bindRemote(orderId,provider)
        assertEquals(200,notify(provider,"collect-paid","collect-paid").statusCode.value())
        assertEquals(1,worker.process())
        assertClosedFulfillmentRejection(command(orderId,"shipments","PACKED"))
        assertEquals(200,command(orderId,"shipments","PACKED",null).statusCode.value())
        assertClosedFulfillmentRejection(command(orderId,"shipments","SHIPPED",null))
        assertEquals(200,command(orderId,"shipments","READY_FOR_PICKUP",null).statusCode.value())
        assertClosedFulfillmentRejection(command(orderId,"rma","RECEIVED"))
        assertEquals(200,command(orderId,"shipments","PICKED_UP",null).statusCode.value())
        val shipment=jdbc.queryForMap("SELECT status,tracking_code,shipped_at,delivered_at FROM shipments WHERE order_id=?",orderId)
        assertEquals("PICKED_UP",shipment["status"])
        assertEquals(null,shipment["tracking_code"])
        assertEquals(null,shipment["shipped_at"])
        assertTrue(shipment["delivered_at"]!=null)
        val detail=exchange("/api/v1/customer/orders/$orderId",HttpMethod.GET,null,customer.cookie)
        assertTrue(detail.body!!.contains("SHIPMENT_PICKED_UP"),detail.body)
        assertTrue(detail.body!!.contains("ELIGIBLE"),detail.body)
        assertEquals(200,command(orderId,"rma","RECEIVED").statusCode.value())
    }
    @Test
    fun `signed order notification persists before ack and accredits once`() {
        val orderId = checkout("SKU-MP-${UUID.randomUUID()}")
        val providerOrderId = "ORD-HAPPY-${UUID.randomUUID()}"
        bindRemote(orderId, providerOrderId)
        val first = notify(providerOrderId, "evt-1", "req-1")
        assertEquals(200, first.statusCode.value(), first.body)
        assertEquals(1, jdbc.queryForObject("SELECT COUNT(*) FROM mp_order_notification_inbox WHERE query_data_id=?", Int::class.java, providerOrderId))
        val replay = notify(providerOrderId, "evt-1", "req-1")
        assertEquals(200, replay.statusCode.value())
        assertEquals(1, jdbc.queryForObject("SELECT COUNT(*) FROM mp_order_notification_inbox WHERE query_data_id=?", Int::class.java, providerOrderId))
        assertEquals(1, worker.process())
        assertEquals("APPROVED", jdbc.queryForObject("SELECT status FROM payments WHERE order_id=?", String::class.java, orderId))
        assertEquals("PAID", jdbc.queryForObject("SELECT status FROM orders WHERE id=?", String::class.java, orderId))
        assertEquals("CONSUMED", jdbc.queryForObject("SELECT status FROM inventory_reservations WHERE reservation_saga_key=(SELECT (checkout_snapshot->>'reservationSagaKey')::uuid FROM orders WHERE id=?)", String::class.java, orderId))
        assertEquals(1, jdbc.queryForObject("SELECT COUNT(*) FROM mp_order_commercial_applications WHERE order_id=? AND transition='PAYMENT_ACCREDITED'", Int::class.java, orderId))
        assertEquals(1, jdbc.queryForObject("SELECT COUNT(*) FROM mp_verified_business_events e JOIN mp_order_commercial_applications a ON a.id=e.application_id WHERE a.order_id=?", Int::class.java, orderId))
        assertEquals(0, worker.process())
        notify(providerOrderId, "evt-2", "req-2")
        assertEquals(1, worker.process())
        assertEquals(1, jdbc.queryForObject("SELECT COUNT(*) FROM mp_order_commercial_applications WHERE order_id=? AND transition='PAYMENT_ACCREDITED'", Int::class.java, orderId))
    }

    @Test
    fun `accredit after a prior unpaid application leaves payment order stock and attempt untouched`() {
        val orderId = checkout("SKU-GUARD-UNPAID-${UUID.randomUUID()}")
        val providerOrderId = "ORD-GUARD-UNPAID-${UUID.randomUUID()}"
        bindRemote(orderId, providerOrderId)
        insertSeededApplication(orderId, providerOrderId, "PAYMENT_REJECTED")
        val attemptState = jdbc.queryForObject("SELECT state FROM mp_checkout_attempts WHERE order_id=?", String::class.java, orderId)
        val reservationStatus = reservationStatus(orderId)
        notify(providerOrderId, "evt-guard-unpaid", "req-guard-unpaid")
        assertEquals(0, worker.process())
        assertEquals("PENDING", jdbc.queryForObject("SELECT status FROM payments WHERE order_id=?", String::class.java, orderId))
        assertEquals("PENDING_PAYMENT", jdbc.queryForObject("SELECT status FROM orders WHERE id=?", String::class.java, orderId))
        assertEquals(attemptState, jdbc.queryForObject("SELECT state FROM mp_checkout_attempts WHERE order_id=?", String::class.java, orderId))
        assertEquals(reservationStatus, reservationStatus(orderId))
        assertEquals(0, jdbc.queryForObject("SELECT COUNT(*) FROM mp_order_commercial_applications WHERE order_id=? AND transition='PAYMENT_ACCREDITED'", Int::class.java, orderId))
        assertEquals(0, jdbc.queryForObject("SELECT COUNT(*) FROM mp_verified_business_events e JOIN mp_order_commercial_applications a ON a.id=e.application_id WHERE a.order_id=?", Int::class.java, orderId))
        assertEquals("QUARANTINED", processingStatus(providerOrderId))
        assertEquals("ORDER_COMMERCIAL_CONFLICT", processingError(providerOrderId))
    }

    @Test
    fun `terminal unpaid after prior accreditation leaves attempt payment and order untouched`() {
        val orderId = checkout("SKU-GUARD-CANCEL-${UUID.randomUUID()}")
        val providerOrderId = "ORD-GUARD-CANCEL-${UUID.randomUUID()}"
        bindRemote(orderId, providerOrderId)
        notify(providerOrderId, "evt-guard-accredit", "req-guard-accredit")
        assertEquals(1, worker.process())
        bindRemote(orderId, providerOrderId, status = "canceled", detail = "by_collector")
        notify(providerOrderId, "evt-guard-cancel", "req-guard-cancel")
        assertEquals(0, worker.process())
        assertEquals("ACCREDITED", jdbc.queryForObject("SELECT state FROM mp_checkout_attempts WHERE order_id=?", String::class.java, orderId))
        assertEquals("APPROVED", jdbc.queryForObject("SELECT status FROM payments WHERE order_id=?", String::class.java, orderId))
        assertEquals("PAID", jdbc.queryForObject("SELECT status FROM orders WHERE id=?", String::class.java, orderId))
        assertEquals(0, jdbc.queryForObject("SELECT COUNT(*) FROM mp_order_commercial_applications WHERE order_id=? AND transition IN ('PAYMENT_REJECTED','PAYMENT_CANCELLED')", Int::class.java, orderId))
        assertEquals("QUARANTINED", processingStatus(providerOrderId))
        assertEquals("ORDER_COMMERCIAL_CONFLICT", processingError(providerOrderId))
    }

    @Test
    fun `terminate unpaid while recover search in flight leaves finance untouched and stays retryable`() {
        val orderId = checkout("SKU-E34A2-INFLIGHT-${UUID.randomUUID()}")
        val providerOrderId = "ORD-E34A2-INFLIGHT-${UUID.randomUUID()}"
        bindRemote(orderId, providerOrderId, status = "canceled", detail = "by_collector", paid = BigDecimal.ZERO)
        val attemptId = jdbc.queryForObject("SELECT id FROM mp_checkout_attempts WHERE order_id=?", Long::class.java, orderId)!!
        Fakes.searchHandler.set { throw IllegalStateException("leave stuck marker for terminal race") }
        try {
            runCatching { attempts.recover(attemptId) }
        } finally {
            Fakes.searchHandler.set(null)
        }
        assertEquals("RECOVERY_REQUIRED", jdbc.queryForObject("SELECT state FROM mp_checkout_attempts WHERE id=?", String::class.java, attemptId))
        assertEquals(RecoverSearchMarker.IN_FLIGHT.wire, jdbc.queryForObject("SELECT error_sanitized FROM mp_checkout_attempts WHERE id=?", String::class.java, attemptId))
        assertEquals(null, jdbc.queryForObject("SELECT remote_work_kind FROM mp_checkout_attempts WHERE id=?", String::class.java, attemptId))
        val before = commercialState(orderId)
        notify(providerOrderId, "evt-e34a2-inflight", "req-e34a2-inflight")
        assertEquals(0, worker.process())
        assertEquals("RETRYABLE", processingStatus(providerOrderId))
        assertEquals("RECOVER_SEARCH_IN_FLIGHT", processingError(providerOrderId))
        assertEquals(before, commercialState(orderId))
        assertEquals("PENDING", jdbc.queryForObject("SELECT status FROM payments WHERE order_id=?", String::class.java, orderId))
        assertEquals("PENDING_PAYMENT", jdbc.queryForObject("SELECT status FROM orders WHERE id=?", String::class.java, orderId))
    }

    @Test
    fun `terminate unpaid with positive paid amount quarantines without mutation`() {
        val orderId = checkout("SKU-E34A2-PAID-${UUID.randomUUID()}")
        val providerOrderId = "ORD-E34A2-PAID-${UUID.randomUUID()}"
        bindRemote(orderId, providerOrderId, status = "canceled", detail = "by_collector", paid = BigDecimal("10.00"))
        val before = commercialState(orderId)
        notify(providerOrderId, "evt-e34a2-paid", "req-e34a2-paid")
        assertEquals(0, worker.process())
        assertEquals("QUARANTINED", processingStatus(providerOrderId))
        assertEquals("PAID_AMOUNT_NOT_ZERO", processingError(providerOrderId))
        assertEquals(before, commercialState(orderId))
    }

    @Test
    fun `sibling terminal with mismatched unpaid evidence blocks terminate unpaid`() {
        val orderId = checkout("SKU-E34A2-SIBLING-${UUID.randomUUID()}")
        val providerOrderId = "ORD-E34A2-SIBLING-${UUID.randomUUID()}"
        bindRemote(orderId, providerOrderId, status = "canceled", detail = "by_collector", paid = BigDecimal.ZERO)
        val targetAttempt = jdbc.queryForObject("SELECT id FROM mp_checkout_attempts WHERE order_id=?", Long::class.java, orderId)!!
        val paymentId = jdbc.queryForObject("SELECT payment_id FROM mp_checkout_attempts WHERE id=?", Long::class.java, targetAttempt)!!
        // SUPERSEDED sibling whose commercial row points at another provider order and a non-zero amount.
        val siblingId = jdbc.queryForObject(
            """INSERT INTO mp_checkout_attempts(
                 order_id,payment_id,attempt_no,external_reference,idempotency_key,request_hash,
                 amount,currency,snapshot,provider_order_id,state
               ) VALUES (?,?,2,?,?,?,10.00,'ARS','{}',?,'SUPERSEDED') RETURNING id""",
            Long::class.java,
            orderId, paymentId, UUID.randomUUID().toString(), UUID.randomUUID(), "e".repeat(64), "ORD-OTHER-${UUID.randomUUID()}",
        )!!
        val seedQueryId = "seed-sibling-${UUID.randomUUID()}"
        val inbox = jdbc.queryForObject(
            """INSERT INTO mp_order_notification_inbox(raw_topic,query_data_id,provider_order_id_candidate,x_request_id,
               signature_version,signature_result,envelope_redacted,disposition)
               VALUES ('order',?,?,?,'v1','ACCEPTED','{}','QUARANTINED') RETURNING id""",
            Long::class.java, seedQueryId, seedQueryId, "req-${UUID.randomUUID()}",
        )!!
        jdbc.update(
            """INSERT INTO mp_order_commercial_applications(inbox_id,attempt_id,order_id,provider_order_id,transition,confirmed_amount,confirmed_currency)
               VALUES (?,?,?,?,'PAYMENT_CANCELLED',10.00,'ARS')""",
            inbox, siblingId, orderId, "ORD-MISMATCH-${UUID.randomUUID()}",
        )
        val before = commercialState(orderId)
        notify(providerOrderId, "evt-e34a2-sibling", "req-e34a2-sibling")
        assertEquals(0, worker.process())
        assertEquals("QUARANTINED", processingStatus(providerOrderId))
        assertEquals("SIBLING_SUPERSEDED_UNSETTLED", processingError(providerOrderId))
        assertEquals(before, commercialState(orderId))
    }

    @Test
    fun `unknown persisted commercial history quarantines every terminal effect without domain mutation`() {
        val effects = listOf(
            Triple("processed", "accredited", null),
            Triple("failed", "rejected", BigDecimal.ZERO),
            Triple("canceled", "by_collector", BigDecimal.ZERO),
        )
        effects.forEachIndexed { index, (status, detail, paid) ->
            val orderId = checkout("SKU-GUARD-UNKNOWN-$index-${UUID.randomUUID()}")
            val providerOrderId = "ORD-GUARD-UNKNOWN-$index-${UUID.randomUUID()}"
            bindRemote(orderId, providerOrderId, status, detail, paid)
            insertSeededApplication(orderId, providerOrderId, "PAYMENT_MYSTERY")
            notify(providerOrderId, "evt-guard-unknown-$index", "req-guard-unknown-$index")
            val before = commercialState(orderId)
            val loyaltyBefore = loyaltyState()

            assertEquals(0, worker.process(), "$status/$detail must not apply")
            assertEquals("QUARANTINED", processingStatus(providerOrderId))
            assertEquals("ORDER_COMMERCIAL_CONFLICT", processingError(providerOrderId))
            val attemptsAfterQuarantine = processingAttemptCount(providerOrderId)
            assertEquals(before, commercialState(orderId), "$status/$detail changed commercial state")
            assertEquals(loyaltyBefore, loyaltyState(), "$status/$detail changed loyalty state")

            assertEquals(0, worker.process(), "$status/$detail quarantine must be terminal")
            assertEquals(attemptsAfterQuarantine, processingAttemptCount(providerOrderId))
            assertEquals(before, commercialState(orderId))
            assertEquals(loyaltyBefore, loyaltyState())
        }
    }

    private fun insertSeededApplication(orderId: Long, providerOrderId: String, transition: String) {
        val attemptId = jdbc.queryForObject("SELECT id FROM mp_checkout_attempts WHERE order_id=?", Long::class.java, orderId)!!
        val seedQueryId = "seed-${UUID.randomUUID()}"
        val inbox = jdbc.queryForObject(
            """INSERT INTO mp_order_notification_inbox(raw_topic,query_data_id,provider_order_id_candidate,x_request_id,
               signature_version,signature_result,envelope_redacted,disposition)
               VALUES ('order',?,?,?,'v1','ACCEPTED','{}','QUARANTINED') RETURNING id""",
            Long::class.java, seedQueryId, seedQueryId, "req-${UUID.randomUUID()}",
        )!!
        jdbc.update(
            """INSERT INTO mp_order_commercial_applications(inbox_id,attempt_id,order_id,provider_order_id,transition,confirmed_amount,confirmed_currency)
               VALUES (?,?,?,?,?,0.00,'ARS')""",
            inbox, attemptId, orderId, providerOrderId, transition,
        )
    }

    private fun reservationStatus(orderId: Long) = jdbc.queryForObject(
        "SELECT status FROM inventory_reservations WHERE reservation_saga_key=(SELECT (checkout_snapshot->>'reservationSagaKey')::uuid FROM orders WHERE id=?)",
        String::class.java, orderId,
    )
    private fun processingStatus(providerOrderId: String) = jdbc.queryForObject(
        "SELECT p.status FROM mp_order_notification_processing p JOIN mp_order_notification_inbox i ON i.id=p.inbox_id WHERE i.query_data_id=? ORDER BY i.id DESC LIMIT 1",
        String::class.java, providerOrderId,
    )
    private fun processingError(providerOrderId: String) = jdbc.queryForObject(
        "SELECT p.last_error FROM mp_order_notification_processing p JOIN mp_order_notification_inbox i ON i.id=p.inbox_id WHERE i.query_data_id=? ORDER BY i.id DESC LIMIT 1",
        String::class.java, providerOrderId,
    )
    private fun processingAttemptCount(providerOrderId: String) = jdbc.queryForObject(
        "SELECT p.attempt_count FROM mp_order_notification_processing p JOIN mp_order_notification_inbox i ON i.id=p.inbox_id WHERE i.query_data_id=? ORDER BY i.id DESC LIMIT 1",
        Int::class.java, providerOrderId,
    )

    private fun commercialState(orderId: Long): Map<String, Any> = mapOf(
        "payment" to jdbc.queryForList("SELECT * FROM payments WHERE order_id=? ORDER BY id", orderId),
        "order" to jdbc.queryForList("SELECT * FROM orders WHERE id=?", orderId),
        "attempt" to jdbc.queryForList("SELECT * FROM mp_checkout_attempts WHERE order_id=? ORDER BY id", orderId),
        "balance" to jdbc.queryForList("SELECT b.* FROM inventory_balances b JOIN order_items i ON i.variant_id=b.variant_id WHERE i.order_id=? ORDER BY b.variant_id", orderId),
        "reservation" to jdbc.queryForList("SELECT r.* FROM inventory_reservations r WHERE r.reservation_saga_key=(SELECT (checkout_snapshot->>'reservationSagaKey')::uuid FROM orders WHERE id=?) ORDER BY r.id", orderId),
        "ledger" to jdbc.queryForList("SELECT l.* FROM inventory_ledger l JOIN order_items i ON i.variant_id=l.variant_id WHERE i.order_id=? ORDER BY l.id", orderId),
        "providerTransaction" to jdbc.queryForList("SELECT t.* FROM mp_order_payment_transactions t JOIN mp_checkout_attempts a ON a.id=t.attempt_id WHERE a.order_id=? ORDER BY t.id", orderId),
        "application" to jdbc.queryForList("SELECT * FROM mp_order_commercial_applications WHERE order_id=? ORDER BY id", orderId),
        "businessEvent" to jdbc.queryForList("SELECT e.* FROM mp_verified_business_events e JOIN mp_order_commercial_applications a ON a.id=e.application_id WHERE a.order_id=? ORDER BY e.id", orderId),
        "outbox" to jdbc.queryForList("SELECT o.* FROM mp_order_outbox o JOIN mp_verified_business_events e ON e.id=o.business_event_id JOIN mp_order_commercial_applications a ON a.id=e.application_id WHERE a.order_id=? ORDER BY o.id", orderId),
        "outboxDelivery" to jdbc.queryForList("SELECT d.* FROM mp_order_outbox_delivery d JOIN mp_order_outbox o ON o.id=d.outbox_id JOIN mp_verified_business_events e ON e.id=o.business_event_id JOIN mp_order_commercial_applications a ON a.id=e.application_id WHERE a.order_id=? ORDER BY d.outbox_id", orderId),
        "incident" to jdbc.queryForList("SELECT * FROM mp_order_incidents WHERE order_id=? ORDER BY id", orderId),
        "reversal" to jdbc.queryForList("SELECT r.* FROM mp_order_reversal_cases r JOIN mp_checkout_attempts a ON a.id=r.attempt_id WHERE a.order_id=? ORDER BY r.id", orderId),
    )

    private fun loyaltyState(): Map<String, List<Map<String, Any>>> =
        jdbc.queryForList(
            "SELECT table_name FROM information_schema.tables WHERE table_schema='public' AND table_name LIKE 'loyalty_%' ORDER BY table_name",
            String::class.java,
        ).associateWith { table ->
            jdbc.queryForList("SELECT * FROM public.\"$table\"")
        }

    @Test
    fun `invalid signature and unknown topic never persist processable inbox`() {
        val unsignedId = "ORD-X-${UUID.randomUUID()}"
        val unsigned = notify(unsignedId, "evt-x", "req-x", signature = "NOPE")
        assertEquals(401, unsigned.statusCode.value())
        assertEquals(0, jdbc.queryForObject("SELECT COUNT(*) FROM mp_order_notification_inbox WHERE query_data_id=?", Int::class.java, unsignedId))
        val aliasId = "ORD-Y-${UUID.randomUUID()}"
        val alias = notify(aliasId, "evt-y", "req-y", topic = "orders_v2")
        assertEquals(200, alias.statusCode.value())
        assertEquals("QUARANTINED", jdbc.queryForObject("SELECT disposition FROM mp_order_notification_inbox WHERE query_data_id=?", String::class.java, aliasId))
        val discordId = "ORD-Z-${UUID.randomUUID()}"
        val discord = notify(discordId, "evt-z", "req-z", bodyDataId = "OTHER")
        assertEquals(200, discord.statusCode.value())
        assertEquals("QUARANTINED", jdbc.queryForObject("SELECT disposition FROM mp_order_notification_inbox WHERE query_data_id=?", String::class.java, discordId))
        assertEquals(0, worker.process())
    }

    @Test
    fun `expired reservation without stock confirms review without consume or fulfillment`() {
        val sku = "SKU-REVIEW-${UUID.randomUUID()}"
        val orderId = checkout(sku)
        jdbc.update("UPDATE inventory_reservations SET status='EXPIRED',expires_at=created_at+interval '1 second' WHERE reservation_saga_key=(SELECT (checkout_snapshot->>'reservationSagaKey')::uuid FROM orders WHERE id=?)", orderId)
        jdbc.update("UPDATE inventory_balances SET available_quantity=0,reserved_quantity=0 WHERE variant_id=(SELECT id FROM product_variants WHERE sku=?)", sku)
        val providerOrderId = "ORD-REVIEW-${UUID.randomUUID()}"
        bindRemote(orderId, providerOrderId)
        notify(providerOrderId, "evt-rev", "req-rev")
        assertEquals(1, worker.process())
        assertEquals("APPROVED", jdbc.queryForObject("SELECT status FROM payments WHERE order_id=?", String::class.java, orderId))
        assertEquals("PAID_STOCK_REVIEW", jdbc.queryForObject("SELECT status FROM orders WHERE id=?", String::class.java, orderId))
        assertEquals(0, jdbc.queryForObject("SELECT COUNT(*) FROM inventory_reservations WHERE status='CONSUMED' AND reservation_saga_key=(SELECT (checkout_snapshot->>'reservationSagaKey')::uuid FROM orders WHERE id=?)", Int::class.java, orderId))
        assertEquals(1, jdbc.queryForObject("SELECT COUNT(*) FROM mp_order_incidents WHERE order_id=? AND kind='PAID_WITHOUT_STOCK'", Int::class.java, orderId))
        assertEquals(0, jdbc.queryForObject("SELECT COUNT(*) FROM mp_verified_business_events e JOIN mp_order_commercial_applications a ON a.id=e.application_id WHERE a.order_id=?", Int::class.java, orderId))
        val ship = exchange("/api/v1/user/orders/$orderId/shipments", HttpMethod.POST, """{"status":"PACKED","tracking":null}""", admin.cookie, admin.csrf)
        assertEquals(400, ship.statusCode.value())
    }

    @Test
    fun `refund opens under review without restock and recovery stays conservative`() {
        val orderId = checkout("SKU-REF-${UUID.randomUUID()}")
        val providerOrderId = "ORD-REF-${UUID.randomUUID()}"
        bindRemote(orderId, providerOrderId, status = "processed", detail = "refunded", paid = BigDecimal.ZERO)
        notify(providerOrderId, "evt-ref", "req-ref")
        assertEquals(1, worker.process())
        assertEquals(1, jdbc.queryForObject("SELECT COUNT(*) FROM mp_order_reversal_cases WHERE provider_order_id=? AND kind='REFUND_TOTAL' AND review_status='UNDER_REVIEW'", Int::class.java, providerOrderId))
        assertEquals(0, jdbc.queryForObject("SELECT COUNT(*) FROM inventory_ledger WHERE event_type='RELEASE' AND actor='MP_ORDERS:$orderId'", Int::class.java))
        Fakes.searchResult.set(OfficialOrderSearchResult(emptyList(), 1, true))
        val recovered = attempts.recover(jdbc.queryForObject("SELECT id FROM mp_checkout_attempts WHERE provider_order_id=?", Long::class.java, providerOrderId)!!)
        assertEquals("RECOVERY_REQUIRED", recovered["state"], recovered.toString())
        assertEquals("RECOVERY_REQUIRED", jdbc.queryForObject("SELECT state FROM mp_checkout_attempts WHERE provider_order_id=?", String::class.java, providerOrderId))
        Fakes.searchResult.set(
            OfficialOrderSearchResult(
                listOf(
                    candidate(providerOrderId, "SC-mismatch"),
                    candidate("ORD-OTHER", "SC-mismatch-2"),
                ),
                1,
                true,
            ),
        )
        val multi = attempts.recover(jdbc.queryForObject("SELECT id FROM mp_checkout_attempts WHERE provider_order_id=?", Long::class.java, providerOrderId)!!)
        assertEquals("QUARANTINED", multi["state"])
        assertEquals("QUARANTINED", jdbc.queryForObject("SELECT state FROM mp_checkout_attempts WHERE provider_order_id=?", String::class.java, providerOrderId))
    }

    @Test
    fun `customer checkout returns allowlisted remote url`() {
        val sku = "SKU-URL-${UUID.randomUUID()}"
        val providerOrderId = "ORD-URL-${UUID.randomUUID()}"
        val checkoutUrl = "https://www.mercadopago.com.ar/checkout/$providerOrderId"
        Fakes.createResult.set(CreationObservation.VerifiedSuccess(providerOrderId, checkoutUrl))
        putProduct(sku, "Paid Item", available = 5)
        customer = addAddress(customer)
        val added = exchange("/api/v1/customer/cart/items", HttpMethod.PUT, """{"sku":"$sku","quantity":1}""", customer.cookie, customer.csrf)
        customer = customer.copy(csrf = added.headers.getFirst("X-CSRF-Token")!!)
        val checkout = exchange("/api/v1/customer/checkout", HttpMethod.POST, """{"idempotencyKey":"${UUID.randomUUID()}","addressId":"${customer.addressId}","currency":"ARS"}""", customer.cookie, customer.csrf)
        assertEquals(200, checkout.statusCode.value(), checkout.body)
        assertTrue(checkout.body!!.contains(checkoutUrl), checkout.body)
        val orderId = Regex(""""orderId"\s*:\s*"(\d+)"""").find(checkout.body!!)!!.groupValues[1].toLong()
        assertEquals("READY_FOR_REDIRECT", jdbc.queryForObject("SELECT state FROM mp_checkout_attempts WHERE order_id=?", String::class.java, orderId))
        assertEquals(providerOrderId, jdbc.queryForObject("SELECT provider_order_id FROM mp_checkout_attempts WHERE order_id=?", String::class.java, orderId))
        assertEquals(false, Fakes.transactionActiveAtCreate.get(), "remote create must run outside Spring transaction")
        assertEquals(true, Fakes.durableAttemptVisibleAtCreate.get(), "order and POSTING attempt must be committed before remote create")
    }

    @Test
    fun `remote crash keeps one durable attempt and retry uses the same idempotency key`() {
        val sku = "SKU-CRASH-${UUID.randomUUID()}"
        val key = UUID.randomUUID()
        Fakes.throwOnCreate.set(true)
        putProduct(sku, "Crash-safe item", available = 5)
        customer = addAddress(customer)
        val added = exchange("/api/v1/customer/cart/items", HttpMethod.PUT, """{"sku":"$sku","quantity":1}""", customer.cookie, customer.csrf)
        customer = customer.copy(csrf = added.headers.getFirst("X-CSRF-Token")!!)
        val body = """{"idempotencyKey":"$key","addressId":"${customer.addressId}","currency":"ARS"}"""

        val first = exchange("/api/v1/customer/checkout", HttpMethod.POST, body, customer.cookie, customer.csrf)
        assertEquals(200, first.statusCode.value(), first.body)
        customer = customer.copy(csrf = requireNotNull(first.headers.getFirst("X-CSRF-Token")))
        val orderId = Regex(""""orderId"\s*:\s*"(\d+)"""").find(first.body!!)!!.groupValues[1].toLong()
        val persistedKey = jdbc.queryForObject("SELECT idempotency_key FROM mp_checkout_attempts WHERE order_id=?", UUID::class.java, orderId)
        assertEquals("POSTING", jdbc.queryForObject("SELECT state FROM mp_checkout_attempts WHERE order_id=?", String::class.java, orderId))
        assertEquals(1, jdbc.queryForObject("SELECT COUNT(*) FROM mp_checkout_attempts WHERE order_id=?", Int::class.java, orderId))

        val providerOrderId = "ORD-RETRY-${UUID.randomUUID()}"
        val checkoutUrl = "https://www.mercadopago.com.ar/checkout/$providerOrderId"
        Fakes.throwOnCreate.set(false)
        Fakes.createResult.set(CreationObservation.VerifiedSuccess(providerOrderId, checkoutUrl))
        val retry = exchange("/api/v1/customer/checkout", HttpMethod.POST, body, customer.cookie, customer.csrf)

        assertEquals(200, retry.statusCode.value(), retry.body)
        assertTrue(retry.body!!.contains(checkoutUrl), retry.body)
        assertEquals(2, Fakes.createRequests.size, "retry must reach the remote port instead of becoming a no-op")
        assertEquals(persistedKey, Fakes.createRequests[0].idempotencyKey)
        assertEquals(persistedKey, Fakes.createRequests[1].idempotencyKey)
        assertEquals(1, jdbc.queryForObject("SELECT COUNT(*) FROM mp_checkout_attempts WHERE order_id=?", Int::class.java, orderId))
        assertEquals(providerOrderId, jdbc.queryForObject("SELECT provider_order_id FROM mp_checkout_attempts WHERE order_id=?", String::class.java, orderId))
    }

    @Test
    fun `capability denial during post commit attachment preserves receipt and rotated csrf`() {
        val sku = "SKU-DENY-${UUID.randomUUID()}"
        val key = UUID.randomUUID()
        val providerOrderId = "ORD-DENY-${UUID.randomUUID()}"
        Fakes.createResult.set(CreationObservation.VerifiedSuccess(providerOrderId, "https://www.mercadopago.com.ar/checkout/$providerOrderId"))
        putProduct(sku, "Capability item", available = 5)
        customer = addAddress(customer)
        val added = exchange("/api/v1/customer/cart/items", HttpMethod.PUT, """{"sku":"$sku","quantity":1}""", customer.cookie, customer.csrf)
        customer = customer.copy(csrf = added.headers.getFirst("X-CSRF-Token")!!)
        val body = """{"idempotencyKey":"$key","addressId":"${customer.addressId}","currency":"ARS"}"""
        val first = exchange("/api/v1/customer/checkout", HttpMethod.POST, body, customer.cookie, customer.csrf)
        assertEquals(200, first.statusCode.value(), first.body)
        customer = customer.copy(csrf = first.headers.getFirst("X-CSRF-Token")!!)
        val orderId = Regex(""""orderId"\s*:\s*"(\d+)"""").find(first.body!!)!!.groupValues[1].toLong()
        val remoteCalls = Fakes.createRequests.size

        jdbc.update("UPDATE module_configurations SET state='PAUSED',config_version=config_version+1 WHERE module_code='PAYMENTS_MP'")
        val replay = exchange("/api/v1/customer/checkout", HttpMethod.POST, body, customer.cookie, customer.csrf)

        assertEquals(200, replay.statusCode.value(), replay.body)
        assertEquals(orderId.toString(), Regex(""""orderId"\s*:\s*"(\d+)"""").find(replay.body!!)!!.groupValues[1])
        assertTrue(!replay.headers.getFirst("X-CSRF-Token").isNullOrBlank(), "committed replay must return the rotated CSRF")
        assertEquals(remoteCalls, Fakes.createRequests.size, "denied capability must not invoke the remote port")
        assertEquals(1, jdbc.queryForObject("SELECT COUNT(*) FROM orders WHERE checkout_idempotency_key=?", Int::class.java, key))
    }

    @Test
    fun `late concurrent create failure cannot degrade a bound checkout`() {
        val sku = "SKU-RACE-${UUID.randomUUID()}"
        Fakes.throwOnCreate.set(true)
        putProduct(sku, "Concurrent retry item", available = 5)
        customer = addAddress(customer)
        val added = exchange("/api/v1/customer/cart/items", HttpMethod.PUT, """{"sku":"$sku","quantity":1}""", customer.cookie, customer.csrf)
        customer = customer.copy(csrf = added.headers.getFirst("X-CSRF-Token")!!)
        val first = exchange("/api/v1/customer/checkout", HttpMethod.POST, """{"idempotencyKey":"${UUID.randomUUID()}","addressId":"${customer.addressId}","currency":"ARS"}""", customer.cookie, customer.csrf)
        assertEquals(200, first.statusCode.value(), first.body)
        val orderId = Regex(""""orderId"\s*:\s*"(\d+)"""").find(first.body!!)!!.groupValues[1].toLong()
        val attemptId = jdbc.queryForObject("SELECT id FROM mp_checkout_attempts WHERE order_id=?", Long::class.java, orderId)!!
        val providerOrderId = "ORD-RACE-${UUID.randomUUID()}"
        val checkoutUrl = "https://www.mercadopago.com.ar/checkout/$providerOrderId"
        val arrivals = CountDownLatch(1)
        val createsBefore = Fakes.createRequests.size
        Fakes.throwOnCreate.set(false)
        Fakes.createHandler.set { _ ->
            arrivals.countDown()
            CreationObservation.VerifiedSuccess(providerOrderId, checkoutUrl)
        }
        val executor = Executors.newFixedThreadPool(2)
        try {
            val outcomes = listOf(
                executor.submit<Map<String, Any?>> { attempts.postAndBind(attemptId) },
                executor.submit<Map<String, Any?>> { attempts.postAndBind(attemptId) },
            ).map { it.get(15, TimeUnit.SECONDS) }
            // E34-A2 exclusive CREATE owner: only one remote create is admitted; the peer is refused.
            assertTrue(outcomes.any { it["state"] == "READY_FOR_REDIRECT" && it["checkoutUrl"] != null }, outcomes.toString())
            assertTrue(
                outcomes.any { it["state"] == "POSTING" || (it["state"] == "READY_FOR_REDIRECT" && it["checkoutUrl"] == null) },
                outcomes.toString(),
            )
            assertEquals(createsBefore + 1, Fakes.createRequests.size, "exclusive CREATE owner admits only one remote create")
            assertTrue(arrivals.await(10, TimeUnit.SECONDS))
        } finally {
            executor.shutdownNow()
            Fakes.createHandler.set(null)
        }
        assertEquals("READY_FOR_REDIRECT", jdbc.queryForObject("SELECT state FROM mp_checkout_attempts WHERE id=?", String::class.java, attemptId))
        assertEquals(providerOrderId, jdbc.queryForObject("SELECT provider_order_id FROM mp_checkout_attempts WHERE id=?", String::class.java, attemptId))
        assertEquals(checkoutUrl, attempts.startForLocalOrder(orderId))
    }

    @Test
    fun `bound checkout admits no contradictory provider create`() {
        val sku = "SKU-CONFLICT-${UUID.randomUUID()}"
        val firstProviderOrderId = "ORD-FIRST-${UUID.randomUUID()}"
        val firstCheckoutUrl = "https://www.mercadopago.com.ar/checkout/$firstProviderOrderId"
        Fakes.createResult.set(CreationObservation.VerifiedSuccess(firstProviderOrderId, firstCheckoutUrl))
        putProduct(sku, "Provider conflict item", available = 5)
        customer = addAddress(customer)
        val added = exchange("/api/v1/customer/cart/items", HttpMethod.PUT, """{"sku":"$sku","quantity":1}""", customer.cookie, customer.csrf)
        customer = customer.copy(csrf = added.headers.getFirst("X-CSRF-Token")!!)
        val checkout = exchange("/api/v1/customer/checkout", HttpMethod.POST, """{"idempotencyKey":"${UUID.randomUUID()}","addressId":"${customer.addressId}","currency":"ARS"}""", customer.cookie, customer.csrf)
        assertEquals(200, checkout.statusCode.value(), checkout.body)
        val orderId = Regex(""""orderId"\s*:\s*"(\d+)"""").find(checkout.body!!)!!.groupValues[1].toLong()
        val attemptId = jdbc.queryForObject("SELECT id FROM mp_checkout_attempts WHERE order_id=?", Long::class.java, orderId)!!
        assertEquals("READY_FOR_REDIRECT", jdbc.queryForObject("SELECT state FROM mp_checkout_attempts WHERE id=?", String::class.java, attemptId))

        val creates = Fakes.createRequests.size
        val conflict = attempts.postAndBind(attemptId)

        assertEquals("READY_FOR_REDIRECT", conflict["state"])
        assertEquals(null, conflict["checkoutUrl"])
        assertEquals(creates, Fakes.createRequests.size, "a bound checkout must not admit a contradictory provider create")
        assertEquals("READY_FOR_REDIRECT", jdbc.queryForObject("SELECT state FROM mp_checkout_attempts WHERE id=?", String::class.java, attemptId))
        assertEquals(firstProviderOrderId, jdbc.queryForObject("SELECT provider_order_id FROM mp_checkout_attempts WHERE id=?", String::class.java, attemptId))
        assertEquals(firstCheckoutUrl, attempts.startForLocalOrder(orderId))
    }

    @Test
    fun `fenced order refuses prepare and start without a new attempt or provider call`() {
        val orderId = checkout("SKU-FENCE-${UUID.randomUUID()}")
        val before = attemptRows(orderId)
        val creates = Fakes.createRequests.size
        insertUnpaidRetryFence(orderId)

        val refusal = org.junit.jupiter.api.Assertions.assertThrows(com.storecore.commerce.application.CommerceValidation::class.java) {
            attempts.prepare(orderId, UUID.randomUUID())
        }
        assertEquals("UNPAID_RETRY_FENCED", refusal.message)
        assertEquals(null, attempts.startForLocalOrder(orderId))
        assertEquals(before, attemptRows(orderId))
        assertEquals(creates, Fakes.createRequests.size, "a fenced order must never reach the provider create port")
    }

    @Test
    fun `fenced order cannot post bind or recover an in flight attempt`() {
        val orderId = checkout("SKU-FENCE-INFLIGHT-${UUID.randomUUID()}")
        val attemptId = jdbc.queryForObject("SELECT id FROM mp_checkout_attempts WHERE order_id=? ORDER BY attempt_no DESC LIMIT 1", Long::class.java, orderId)!!
        val before = attemptRows(orderId)
        val creates = Fakes.createRequests.size
        val reference = jdbc.queryForObject("SELECT external_reference FROM mp_checkout_attempts WHERE id=?", String::class.java, attemptId)!!
        val providerOrderId = "ORD-FENCED-${UUID.randomUUID()}"
        insertUnpaidRetryFence(orderId)
        Fakes.createResult.set(CreationObservation.VerifiedSuccess(providerOrderId, "https://www.mercadopago.com.ar/checkout/$providerOrderId"))
        Fakes.searchResult.set(com.storecore.commerce.application.port.output.OfficialOrderSearchResult(listOf(candidate(providerOrderId, reference)), 1, true))
        try {
            val posted = attempts.postAndBind(attemptId)
            assertEquals(null, posted["checkoutUrl"])
            assertEquals(before.single().state, posted["state"])
            val recovered = attempts.recover(attemptId)
            assertEquals(null, recovered["checkoutUrl"])
            assertEquals(before.single().state, recovered["state"])
        } finally {
            Fakes.createResult.set(null)
            Fakes.searchResult.set(com.storecore.commerce.application.port.output.OfficialOrderSearchResult(emptyList(), 1, true))
        }

        assertEquals(before, attemptRows(orderId))
        assertEquals(null, jdbc.queryForObject("SELECT provider_order_id FROM mp_checkout_attempts WHERE id=?", String::class.java, attemptId))
        assertEquals(creates, Fakes.createRequests.size, "a fenced order must never reach the provider create port")
    }

    @Test
    fun `fence inserted after a ready checkout stops url replay and rebind`() {
        val sku = "SKU-FENCE-READY-${UUID.randomUUID()}"
        val providerOrderId = "ORD-READY-${UUID.randomUUID()}"
        val checkoutUrl = "https://www.mercadopago.com.ar/checkout/$providerOrderId"
        Fakes.createResult.set(CreationObservation.VerifiedSuccess(providerOrderId, checkoutUrl))
        val orderId = try { checkout(sku) } finally { Fakes.createResult.set(null) }
        val attemptId = jdbc.queryForObject("SELECT id FROM mp_checkout_attempts WHERE order_id=?", Long::class.java, orderId)!!
        assertEquals(checkoutUrl, attempts.startForLocalOrder(orderId))
        val before = attemptRows(orderId)
        val creates = Fakes.createRequests.size
        insertUnpaidRetryFence(orderId)

        assertEquals(null, attempts.startForLocalOrder(orderId), "a fenced order must not replay a checkout URL")
        Fakes.createResult.set(CreationObservation.VerifiedSuccess(providerOrderId, checkoutUrl))
        try {
            assertEquals(null, attempts.postAndBind(attemptId)["checkoutUrl"])
        } finally {
            Fakes.createResult.set(null)
        }
        assertEquals(before, attemptRows(orderId))
        assertEquals(creates, Fakes.createRequests.size)
    }

    @Test
    fun `quarantined attempt admits no provider create when post loses the precheck race`() {
        val orderId = checkout("SKU-STALE-CREATE-${UUID.randomUUID()}")
        val attemptId = latestAttemptId(orderId)
        jdbc.update("UPDATE mp_checkout_attempts SET state='QUARANTINED' WHERE id=?", attemptId)
        val before = attemptRows(orderId)
        val creates = Fakes.createRequests.size

        val posted = attempts.postAndBind(attemptId)

        assertEquals("QUARANTINED", posted["state"])
        assertEquals(null, posted["checkoutUrl"])
        assertEquals(creates, Fakes.createRequests.size, "a zero-row create admission must never reach the provider create port")
        assertEquals(before, attemptRows(orderId))
    }

    @Test
    fun `quarantined attempt performs no remote search when recover loses the admission race`() {
        val orderId = checkout("SKU-STALE-SEARCH-${UUID.randomUUID()}")
        val attemptId = latestAttemptId(orderId)
        jdbc.update("UPDATE mp_checkout_attempts SET state='QUARANTINED' WHERE id=?", attemptId)
        val before = attemptRows(orderId)
        val searches = Fakes.searchRequests.size

        val recovered = attempts.recover(attemptId)

        assertEquals("QUARANTINED", recovered["state"])
        assertEquals(searches, Fakes.searchRequests.size, "a zero-row recovery admission must never reach the provider search port")
        assertEquals(before, attemptRows(orderId))
    }

    @Test
    fun `in flight recover search withholds cached url and refuses concurrent create admission`() {
        val sku = "SKU-INFLIGHT-${UUID.randomUUID()}"
        val providerOrderId = "ORD-INFLIGHT-${UUID.randomUUID()}"
        val checkoutUrl = "https://www.mercadopago.com.ar/checkout/$providerOrderId"
        Fakes.createResult.set(CreationObservation.VerifiedSuccess(providerOrderId, checkoutUrl))
        val orderId = try { checkout(sku) } finally { Fakes.createResult.set(null) }
        val attemptId = latestAttemptId(orderId)
        assertEquals(checkoutUrl, attempts.startForLocalOrder(orderId))
        val creates = Fakes.createRequests.size
        val stateDuringSearch = AtomicReference<String?>(null)
        val markerDuringSearch = AtomicReference<String?>(null)
        val urlDuringSearch = AtomicReference<String?>("unset")
        val postDuringSearch = AtomicReference<Map<String, Any?>?>(null)
        Fakes.searchHandler.set({ _: OfficialOrderSearchQuery ->
            stateDuringSearch.set(jdbc.queryForObject("SELECT state FROM mp_checkout_attempts WHERE id=?", String::class.java, attemptId))
            markerDuringSearch.set(jdbc.queryForObject("SELECT error_sanitized FROM mp_checkout_attempts WHERE id=?", String::class.java, attemptId))
            urlDuringSearch.set(attempts.startForLocalOrder(orderId))
            postDuringSearch.set(attempts.postAndBind(attemptId))
            com.storecore.commerce.application.port.output.OfficialOrderSearchResult(emptyList(), 1, true)
        })
        try {
            attempts.recover(attemptId)
        } finally {
            Fakes.searchHandler.set(null)
        }

        assertEquals("RECOVERY_REQUIRED", stateDuringSearch.get(), "recovery must be admitted before the remote search")
        assertEquals(RecoverSearchMarker.IN_FLIGHT, RecoverSearchMarker.fromWire(markerDuringSearch.get()), "the admitted recovery must persist the closed search marker")
        assertEquals(null, urlDuringSearch.get(), "an in-flight recovery must not republish the cached checkout url")
        assertEquals(null, postDuringSearch.get()?.get("checkoutUrl"))
        assertEquals(creates, Fakes.createRequests.size, "an in-flight recovery must refuse create admission")
    }

    @Test
    fun `search marker left by a crashed recovery is never retried as create`() {
        val orderId = checkout("SKU-CRASH-MARKER-${UUID.randomUUID()}")
        val attemptId = latestAttemptId(orderId)
        jdbc.update("UPDATE mp_checkout_attempts SET state='RECOVERY_REQUIRED', error_sanitized=? WHERE id=?", RecoverSearchMarker.IN_FLIGHT.wire, attemptId)
        val creates = Fakes.createRequests.size

        assertEquals(null, attempts.startForLocalOrder(orderId))
        assertEquals(null, attempts.postAndBind(attemptId)["checkoutUrl"])

        assertEquals(creates, Fakes.createRequests.size, "a crashed search marker must require recovery, not a second provider create")
    }

    @Test
    fun `GUARD stuck recover marker withholds the cached url until a later recover re-admits and clears it`() {
        val providerOrderId = "ORD-STUCK-${UUID.randomUUID()}"
        val checkoutUrl = "https://www.mercadopago.com.ar/checkout/$providerOrderId"
        Fakes.createResult.set(CreationObservation.VerifiedSuccess(providerOrderId, checkoutUrl))
        val orderId = try { checkout("SKU-STUCK-MARKER-${UUID.randomUUID()}") } finally { Fakes.createResult.set(null) }
        val attemptId = latestAttemptId(orderId)
        assertEquals(checkoutUrl, attempts.startForLocalOrder(orderId))
        val reference = jdbc.queryForObject("SELECT external_reference FROM mp_checkout_attempts WHERE id=?", String::class.java, attemptId)!!
        val amount = jdbc.queryForObject("SELECT amount FROM mp_checkout_attempts WHERE id=?", BigDecimal::class.java, attemptId)!!
        val creates = Fakes.createRequests.size

        Fakes.searchHandler.set { _: OfficialOrderSearchQuery -> throw IllegalStateException("simulated search crash after admission") }
        val crash = try { runCatching { attempts.recover(attemptId) }.exceptionOrNull() } finally { Fakes.searchHandler.set(null) }
        assertTrue(crash is IllegalStateException, crash.toString())
        assertEquals("RECOVERY_REQUIRED", jdbc.queryForObject("SELECT state FROM mp_checkout_attempts WHERE id=?", String::class.java, attemptId))
        assertEquals(RecoverSearchMarker.IN_FLIGHT, RecoverSearchMarker.fromWire(jdbc.queryForObject("SELECT error_sanitized FROM mp_checkout_attempts WHERE id=?", String::class.java, attemptId)))
        assertEquals(null, attempts.startForLocalOrder(orderId), "a stuck marker must withhold the cached url")

        Fakes.searchResult.set(OfficialOrderSearchResult(listOf(RemoteOrderCandidate(providerOrderId, reference, "user-1", "app-1", amount, PaymentCurrency.ARS)), 1, true))
        val recovered = try { attempts.recover(attemptId) } finally { Fakes.searchResult.set(OfficialOrderSearchResult(emptyList(), 1, true)) }

        assertEquals("READY_FOR_REDIRECT", recovered["state"])
        assertEquals(null, jdbc.queryForObject("SELECT error_sanitized FROM mp_checkout_attempts WHERE id=?", String::class.java, attemptId))
        assertEquals(checkoutUrl, attempts.startForLocalOrder(orderId))
        assertEquals(creates, Fakes.createRequests.size, "a later recovery must never open a second provider create")
    }

    /** Shared SpringBootTest DB can retain aged stuck markers from earlier cases; neutralize them before a driver assertion. */
    private fun clearAgedStuckMarkersExcept(keepAttemptId: Long? = null) {
        jdbc.update(
            """UPDATE mp_checkout_attempts
               SET error_sanitized='OTHER_RECOVERY',updated_at=clock_timestamp()
               WHERE state='RECOVERY_REQUIRED'
                 AND error_sanitized=?
                 AND (?::bigint IS NULL OR id<>?)""",
            RecoverSearchMarker.IN_FLIGHT.wire,
            keepAttemptId,
            keepAttemptId ?: -1L,
        )
    }

    @Test
    fun `StuckMarkerDriverSelectsOnlyMarkerTest`() {
        clearAgedStuckMarkersExcept()
        val markerOrder = checkout("SKU-STUCK-SELECT-${UUID.randomUUID()}")
        val markerAttempt = latestAttemptId(markerOrder)
        jdbc.update(
            "UPDATE mp_checkout_attempts SET state='RECOVERY_REQUIRED',error_sanitized=?,updated_at=clock_timestamp()-interval '5 seconds' WHERE id=?",
            RecoverSearchMarker.IN_FLIGHT.wire,
            markerAttempt,
        )
        val decoys = listOf("CREATED", "POSTING", "READY_FOR_REDIRECT", "QUARANTINED").map { state ->
            val orderId = checkout("SKU-STUCK-DECOY-$state-${UUID.randomUUID()}")
            val attemptId = latestAttemptId(orderId)
            when (state) {
                "READY_FOR_REDIRECT" -> {
                    val providerOrderId = "ORD-DECOY-${UUID.randomUUID()}"
                    jdbc.update(
                        "UPDATE mp_checkout_attempts SET state='READY_FOR_REDIRECT',provider_order_id=?,checkout_url=?,error_sanitized=NULL,updated_at=clock_timestamp()-interval '5 seconds' WHERE id=?",
                        providerOrderId,
                        "https://www.mercadopago.com.ar/checkout/$providerOrderId",
                        attemptId,
                    )
                }
                "QUARANTINED" -> jdbc.update(
                    "UPDATE mp_checkout_attempts SET state='QUARANTINED',error_sanitized='OTHER',updated_at=clock_timestamp()-interval '5 seconds' WHERE id=?",
                    attemptId,
                )
                else -> jdbc.update(
                    "UPDATE mp_checkout_attempts SET state=?,error_sanitized=NULL,updated_at=clock_timestamp()-interval '5 seconds' WHERE id=?",
                    state,
                    attemptId,
                )
            }
            attemptId to state
        }
        clearAgedStuckMarkersExcept(markerAttempt)
        val creates = Fakes.createRequests.size
        val searches = Fakes.searchRequests.size
        assertEquals(1, stuckMarkerDriver.process())
        assertEquals(creates, Fakes.createRequests.size, "driver must never call commands.create")
        assertEquals(searches + 1, Fakes.searchRequests.size)
        decoys.forEach { (attemptId, state) ->
            assertEquals(state, jdbc.queryForObject("SELECT state FROM mp_checkout_attempts WHERE id=?", String::class.java, attemptId))
        }
    }

    @Test
    fun `StuckMarkerDriverRecoverClearsMarkerTest`() {
        clearAgedStuckMarkersExcept()
        val providerOrderId = "ORD-STUCK-CLEAR-${UUID.randomUUID()}"
        val checkoutUrl = "https://www.mercadopago.com.ar/checkout/$providerOrderId"
        Fakes.createResult.set(CreationObservation.VerifiedSuccess(providerOrderId, checkoutUrl))
        val orderId = try { checkout("SKU-STUCK-CLEAR-${UUID.randomUUID()}") } finally { Fakes.createResult.set(null) }
        val attemptId = latestAttemptId(orderId)
        assertEquals(checkoutUrl, attempts.startForLocalOrder(orderId))
        val reference = jdbc.queryForObject("SELECT external_reference FROM mp_checkout_attempts WHERE id=?", String::class.java, attemptId)!!
        val amount = jdbc.queryForObject("SELECT amount FROM mp_checkout_attempts WHERE id=?", BigDecimal::class.java, attemptId)!!
        val creates = Fakes.createRequests.size

        Fakes.searchHandler.set { throw IllegalStateException("simulated search crash after admission") }
        val crash = try { runCatching { attempts.recover(attemptId) }.exceptionOrNull() } finally { Fakes.searchHandler.set(null) }
        assertTrue(crash is IllegalStateException, crash.toString())
        assertEquals(RecoverSearchMarker.IN_FLIGHT, RecoverSearchMarker.fromWire(jdbc.queryForObject("SELECT error_sanitized FROM mp_checkout_attempts WHERE id=?", String::class.java, attemptId)))
        clearAgedStuckMarkersExcept(attemptId)
        jdbc.update("UPDATE mp_checkout_attempts SET updated_at=clock_timestamp()-interval '5 seconds' WHERE id=?", attemptId)

        Fakes.searchResult.set(OfficialOrderSearchResult(listOf(RemoteOrderCandidate(providerOrderId, reference, "user-1", "app-1", amount, PaymentCurrency.ARS)), 1, true))
        try {
            assertEquals(1, stuckMarkerDriver.process())
        } finally {
            Fakes.searchResult.set(OfficialOrderSearchResult(emptyList(), 1, true))
        }
        assertEquals("READY_FOR_REDIRECT", jdbc.queryForObject("SELECT state FROM mp_checkout_attempts WHERE id=?", String::class.java, attemptId))
        assertEquals(null, jdbc.queryForObject("SELECT error_sanitized FROM mp_checkout_attempts WHERE id=?", String::class.java, attemptId))
        assertEquals(checkoutUrl, attempts.startForLocalOrder(orderId))
        assertEquals(creates, Fakes.createRequests.size)
    }

    @Test
    fun `StuckMarkerDriverLeaseBackoffTest`() {
        clearAgedStuckMarkersExcept()
        val providerOrderId = "ORD-STUCK-LEASE-${UUID.randomUUID()}"
        val checkoutUrl = "https://www.mercadopago.com.ar/checkout/$providerOrderId"
        Fakes.createResult.set(CreationObservation.VerifiedSuccess(providerOrderId, checkoutUrl))
        val orderId = try { checkout("SKU-STUCK-LEASE-${UUID.randomUUID()}") } finally { Fakes.createResult.set(null) }
        val attemptId = latestAttemptId(orderId)
        assertEquals(checkoutUrl, attempts.startForLocalOrder(orderId))
        val reference = jdbc.queryForObject("SELECT external_reference FROM mp_checkout_attempts WHERE id=?", String::class.java, attemptId)!!
        val amount = jdbc.queryForObject("SELECT amount FROM mp_checkout_attempts WHERE id=?", BigDecimal::class.java, attemptId)!!

        Fakes.searchHandler.set { throw IllegalStateException("leave stuck marker") }
        try { runCatching { attempts.recover(attemptId) } } finally { Fakes.searchHandler.set(null) }
        clearAgedStuckMarkersExcept(attemptId)
        jdbc.update("UPDATE mp_checkout_attempts SET updated_at=clock_timestamp()-interval '5 seconds' WHERE id=?", attemptId)

        val entered = CountDownLatch(1)
        val release = CountDownLatch(1)
        val searches = AtomicInteger(0)
        Fakes.searchHandler.set { _: OfficialOrderSearchQuery ->
            searches.incrementAndGet()
            entered.countDown()
            check(release.await(10, TimeUnit.SECONDS)) { "search must be released" }
            OfficialOrderSearchResult(listOf(RemoteOrderCandidate(providerOrderId, reference, "user-1", "app-1", amount, PaymentCurrency.ARS)), 1, true)
        }
        val executor = Executors.newSingleThreadExecutor()
        try {
            val first = executor.submit<Int> { stuckMarkerDriver.process() }
            assertTrue(entered.await(10, TimeUnit.SECONDS), "first driver tick must reach commands.search")
            assertEquals(0, stuckMarkerDriver.process(), "overlapping tick must lose the updated_at CAS and call no search")
            release.countDown()
            assertEquals(1, first.get(10, TimeUnit.SECONDS))
            assertEquals(1, searches.get(), "only the CAS winner may call commands.search")
        } finally {
            release.countDown()
            Fakes.searchHandler.set(null)
            executor.shutdownNow()
        }
        assertEquals("READY_FOR_REDIRECT", jdbc.queryForObject("SELECT state FROM mp_checkout_attempts WHERE id=?", String::class.java, attemptId))
        assertEquals(null, jdbc.queryForObject("SELECT error_sanitized FROM mp_checkout_attempts WHERE id=?", String::class.java, attemptId))
    }

    private class CheckpointBarrier(private val target: CheckoutAttemptCheckpoint) : CheckoutAttemptCheckpoints {
        val reached = CountDownLatch(1)
        val release = CountDownLatch(1)

        override fun reached(point: CheckoutAttemptCheckpoint) {
            if (point != target) return
            reached.countDown()
            check(release.await(10, TimeUnit.SECONDS)) { "checkpoint ${target.name} must be released" }
        }
    }

    @Test
    fun `GUARD quarantine committed after precheck refuses create admission at the checkpoint`() {
        val orderId = checkout("SKU-CHECKPOINT-CREATE-${UUID.randomUUID()}")
        val attemptId = latestAttemptId(orderId)
        jdbc.update("UPDATE mp_checkout_attempts SET state='CREATED',provider_order_id=NULL,checkout_url=NULL,error_sanitized=NULL WHERE id=?", attemptId)
        val creates = Fakes.createRequests.size
        val barrier = CheckpointBarrier(CheckoutAttemptCheckpoint.AFTER_PRECHECK)
        val executor = Executors.newSingleThreadExecutor()
        Fakes.activeCheckpoints.set(barrier)
        try {
            val started = executor.submit<String?> { attempts.startForLocalOrder(orderId) }
            assertTrue(barrier.reached.await(10, TimeUnit.SECONDS), "start must reach the precheck checkpoint")
            jdbc.update("UPDATE mp_checkout_attempts SET state='QUARANTINED' WHERE id=?", attemptId)
            barrier.release.countDown()
            assertEquals(null, started.get(10, TimeUnit.SECONDS))
        } finally {
            barrier.release.countDown()
            Fakes.activeCheckpoints.set(null)
            executor.shutdownNow()
        }
        assertEquals("QUARANTINED", jdbc.queryForObject("SELECT state FROM mp_checkout_attempts WHERE id=?", String::class.java, attemptId))
        assertEquals(creates, Fakes.createRequests.size, "a stale precheck must not reach the provider create port")
    }

    @Test
    fun `GUARD quarantine committed inside the cached url window withholds every later url`() {
        val providerOrderId = "ORD-WINDOW-${UUID.randomUUID()}"
        val checkoutUrl = "https://www.mercadopago.com.ar/checkout/$providerOrderId"
        Fakes.createResult.set(CreationObservation.VerifiedSuccess(providerOrderId, checkoutUrl))
        val orderId = try { checkout("SKU-CACHED-WINDOW-${UUID.randomUUID()}") } finally { Fakes.createResult.set(null) }
        val attemptId = latestAttemptId(orderId)
        assertEquals(checkoutUrl, attempts.startForLocalOrder(orderId))
        val barrier = CheckpointBarrier(CheckoutAttemptCheckpoint.AFTER_CACHED_READ)
        val executor = Executors.newSingleThreadExecutor()
        Fakes.activeCheckpoints.set(barrier)
        try {
            val windowed = executor.submit<String?> { attempts.startForLocalOrder(orderId) }
            assertTrue(barrier.reached.await(10, TimeUnit.SECONDS), "cached read must reach the window checkpoint")
            jdbc.update("UPDATE mp_checkout_attempts SET state='QUARANTINED' WHERE id=?", attemptId)
            barrier.release.countDown()
            windowed.get(10, TimeUnit.SECONDS)
        } finally {
            barrier.release.countDown()
            Fakes.activeCheckpoints.set(null)
            executor.shutdownNow()
        }
        val creates = Fakes.createRequests.size

        assertEquals(null, attempts.startForLocalOrder(orderId), "a quarantined attempt must withhold the cached url on every later read")
        assertEquals(null, attempts.postAndBind(attemptId)["checkoutUrl"])
        assertEquals("QUARANTINED", jdbc.queryForObject("SELECT state FROM mp_checkout_attempts WHERE id=?", String::class.java, attemptId))
        assertEquals(creates, Fakes.createRequests.size, "a later read after the window must never reach the provider create port")
    }

    private fun latestAttemptId(orderId: Long): Long =
        jdbc.queryForObject("SELECT id FROM mp_checkout_attempts WHERE order_id=? ORDER BY attempt_no DESC LIMIT 1", Long::class.java, orderId)!!

    private data class AttemptRow(val id: Long, val attemptNo: Int, val state: String, val providerOrderId: String?, val checkoutUrl: String?)

    private fun attemptRows(orderId: Long): List<AttemptRow> = jdbc.query(
        "SELECT id,attempt_no,state,provider_order_id,checkout_url FROM mp_checkout_attempts WHERE order_id=? ORDER BY attempt_no",
        { rs, _ -> AttemptRow(rs.getLong("id"), rs.getInt("attempt_no"), rs.getString("state"), rs.getString("provider_order_id"), rs.getString("checkout_url")) },
        orderId,
    )

    /**
     * V49 only lets a fence exist after a rejected or cancelled application of a bound discounted order; that closed
     * path is wired in E3-T3. These tests exercise the read side of the fence, so the row is seeded with replication
     * triggers off on one dedicated connection.
     */
    private fun insertUnpaidRetryFence(orderId: Long) {
        jdbc.dataSource!!.connection.use { connection ->
            connection.createStatement().use { statement ->
                statement.execute("SET session_replication_role = replica")
                try {
                    statement.executeUpdate(
                        "INSERT INTO loyalty_unpaid_retry_fences(order_id,reservation_id,application_id) VALUES ($orderId,'${UUID.randomUUID()}',${900_000_000_000L + orderId})",
                    )
                } finally {
                    statement.execute("SET session_replication_role = DEFAULT")
                }
            }
        }
    }

    @Test
    fun `start already in flight cannot return a url after provider conflict quarantine`() {
        val sku = "SKU-INFLIGHT-${UUID.randomUUID()}"
        Fakes.throwOnCreate.set(true)
        putProduct(sku, "In-flight quarantine item", available = 5)
        customer = addAddress(customer)
        val added = exchange("/api/v1/customer/cart/items", HttpMethod.PUT, """{"sku":"$sku","quantity":1}""", customer.cookie, customer.csrf)
        customer = customer.copy(csrf = added.headers.getFirst("X-CSRF-Token")!!)
        val checkout = exchange("/api/v1/customer/checkout", HttpMethod.POST, """{"idempotencyKey":"${UUID.randomUUID()}","addressId":"${customer.addressId}","currency":"ARS"}""", customer.cookie, customer.csrf)
        assertEquals(200, checkout.statusCode.value(), checkout.body)
        val orderId = Regex(""""orderId"\s*:\s*"(\d+)"""").find(checkout.body!!)!!.groupValues[1].toLong()
        val attemptId = jdbc.queryForObject("SELECT id FROM mp_checkout_attempts WHERE order_id=?", Long::class.java, orderId)!!
        val providerA = "ORD-INFLIGHT-A-${UUID.randomUUID()}"
        val urlA = "https://www.mercadopago.com.ar/checkout/$providerA"
        val firstEntered = CountDownLatch(1)
        val releaseFirst = CountDownLatch(1)
        val createsBefore = Fakes.createRequests.size
        Fakes.throwOnCreate.set(false)
        Fakes.createHandler.set {
            firstEntered.countDown()
            check(releaseFirst.await(10, TimeUnit.SECONDS)) { "late peer must be observed while CREATE owner is live" }
            CreationObservation.VerifiedSuccess(providerA, urlA)
        }
        val executor = Executors.newSingleThreadExecutor()
        try {
            val inFlightStart = executor.submit<String?> { attempts.startForLocalOrder(orderId) }
            assertTrue(firstEntered.await(10, TimeUnit.SECONDS), "start must reach remote create")
            // Exclusive CREATE owner refuses a concurrent postAndBind; it cannot bind a second provider order.
            assertEquals("POSTING", attempts.postAndBind(attemptId)["state"])
            assertEquals(null, jdbc.queryForObject("SELECT provider_order_id FROM mp_checkout_attempts WHERE id=?", String::class.java, attemptId))
            releaseFirst.countDown()
            assertEquals(urlA, inFlightStart.get(15, TimeUnit.SECONDS), "owner holder binds the sole CREATE result")
        } finally {
            releaseFirst.countDown()
            executor.shutdownNow()
            Fakes.createHandler.set(null)
        }
        assertEquals("READY_FOR_REDIRECT", jdbc.queryForObject("SELECT state FROM mp_checkout_attempts WHERE id=?", String::class.java, attemptId))
        assertEquals(providerA, jdbc.queryForObject("SELECT provider_order_id FROM mp_checkout_attempts WHERE id=?", String::class.java, attemptId))
        assertEquals(createsBefore + 1, Fakes.createRequests.size, "peer refused at admission must not call create")
    }

    @Test
    fun `refetched official order id different from claimed query is quarantined`() {
        val orderId = checkout("SKU-MIS-${UUID.randomUUID()}")
        val claimed = "ORD-CLAIM-${UUID.randomUUID()}"
        bindRemote(orderId, claimed)
        val official = Fakes.orders.getValue(claimed)
        Fakes.orders[claimed] = official.copy(providerOrderId = "ORD-OTHER-${UUID.randomUUID()}")
        notify(claimed, "evt-mis", "req-mis")
        assertEquals(0, worker.process())
        assertEquals("QUARANTINED", jdbc.queryForObject("SELECT status FROM mp_order_notification_processing p JOIN mp_order_notification_inbox i ON i.id=p.inbox_id WHERE i.query_data_id=?", String::class.java, claimed))
        assertEquals("REFETCHED_ORDER_ID_MISMATCH", jdbc.queryForObject("SELECT last_error FROM mp_order_notification_processing p JOIN mp_order_notification_inbox i ON i.id=p.inbox_id WHERE i.query_data_id=?", String::class.java, claimed))
        assertEquals("PENDING", jdbc.queryForObject("SELECT status FROM payments WHERE order_id=?", String::class.java, orderId))
        assertEquals(0, jdbc.queryForObject("SELECT COUNT(*) FROM mp_order_commercial_applications WHERE order_id=?", Int::class.java, orderId))
    }

    @Test
    fun `official order with unknown currency is quarantined without financial or stock effects`() {
        val sku = "SKU-CURRENCY-${UUID.randomUUID()}"
        val orderId = checkout(sku)
        val providerOrderId = "ORD-CURRENCY-${UUID.randomUUID()}"
        bindRemote(orderId, providerOrderId, currency = PaymentCurrency.UNKNOWN)
        val balanceBefore = jdbc.queryForObject(
            "SELECT available_quantity FROM inventory_balances b JOIN product_variants v ON v.id=b.variant_id WHERE v.sku=?",
            Int::class.java,
            sku,
        )
        notify(providerOrderId, "evt-currency", "req-currency")

        assertEquals(0, worker.process())
        assertEquals("PENDING", jdbc.queryForObject("SELECT status FROM payments WHERE order_id=?", String::class.java, orderId))
        assertEquals("PENDING_PAYMENT", jdbc.queryForObject("SELECT status FROM orders WHERE id=?", String::class.java, orderId))
        assertEquals(0, jdbc.queryForObject("SELECT COUNT(*) FROM mp_order_commercial_applications WHERE order_id=?", Int::class.java, orderId))
        assertEquals(0, jdbc.queryForObject("SELECT COUNT(*) FROM inventory_ledger WHERE actor=?", Int::class.java, "MP_ORDERS:$orderId"))
        assertEquals(
            balanceBefore,
            jdbc.queryForObject(
                "SELECT available_quantity FROM inventory_balances b JOIN product_variants v ON v.id=b.variant_id WHERE v.sku=?",
                Int::class.java,
                sku,
            ),
        )
        assertEquals(
            "ACTIVE",
            jdbc.queryForObject(
                "SELECT status FROM inventory_reservations WHERE reservation_saga_key=(SELECT (checkout_snapshot->>'reservationSagaKey')::uuid FROM orders WHERE id=?)",
                String::class.java,
                orderId,
            ),
        )
        assertEquals(
            "OFFICIAL_ORDER_MISMATCH",
            jdbc.queryForObject(
                "SELECT last_error FROM mp_order_notification_processing p JOIN mp_order_notification_inbox i ON i.id=p.inbox_id WHERE i.query_data_id=?",
                String::class.java,
                providerOrderId,
            ),
        )
        assertEquals(
            "QUARANTINED",
            jdbc.queryForObject(
                "SELECT status FROM mp_order_notification_processing p JOIN mp_order_notification_inbox i ON i.id=p.inbox_id WHERE i.query_data_id=?",
                String::class.java,
                providerOrderId,
            ),
        )
    }

    @Test
    fun `two remotes and concurrent workers accredit once and record duplicate`() {
        val orderId = checkout("SKU-DUP-${UUID.randomUUID()}")
        val first = "ORD-DUP-A-${UUID.randomUUID()}"
        val second = "ORD-DUP-B-${UUID.randomUUID()}"
        bindRemote(orderId, first)
        jdbc.update("UPDATE mp_checkout_attempts SET state='SUPERSEDED' WHERE order_id=?", orderId)
        bindRemote(orderId, second)
        assertNotEquals(first, second)
        notify(first, "evt-dup-a", "req-dup-a")
        notify(second, "evt-dup-b", "req-dup-b")
        val start = CountDownLatch(1)
        val done = CountDownLatch(2)
        val pool = Executors.newFixedThreadPool(2)
        repeat(2) {
            pool.submit {
                start.await()
                runCatching { worker.process() }
                done.countDown()
            }
        }
        start.countDown()
        assertTrue(done.await(20, TimeUnit.SECONDS))
        pool.shutdownNow()
        assertEquals(1, jdbc.queryForObject("SELECT COUNT(*) FROM mp_order_commercial_applications WHERE order_id=? AND transition='PAYMENT_ACCREDITED'", Int::class.java, orderId))
        assertEquals("APPROVED", jdbc.queryForObject("SELECT status FROM payments WHERE order_id=?", String::class.java, orderId))
        assertEquals(1, jdbc.queryForObject("SELECT COUNT(*) FROM mp_order_incidents WHERE order_id=? AND kind='DUPLICATE_REMOTE_CREDIT'", Int::class.java, orderId))
    }

@Test
    fun `official worker proof permits ordered shipment and full reception without stock effects`() {
        val sku = "SKU-FULFILL-${UUID.randomUUID()}"
        val orderId = checkoutWithQuantity(sku, 2)
        val provider = "ORD-FULFILL-${UUID.randomUUID()}"
        bindRemote(orderId, provider)
        assertEquals(200, notify(provider, "fulfill", "fulfill").statusCode.value())
        assertEquals(1, worker.process())
        val read = exchange("/api/v1/user/orders/$orderId", HttpMethod.GET, null, admin.cookie)
        assertEquals(200, read.statusCode.value(), read.body)
        assertTrue(read.body!!.contains("\"fulfillmentEligibility\":\"ELIGIBLE\""))
        assertEquals(1, jdbc.queryForObject("SELECT COUNT(*) FROM inventory_ledger l JOIN inventory_reservations r ON r.id=l.reservation_id WHERE l.actor=? AND l.event_type='SALE' AND l.channel='WEB' AND l.quantity_delta=-2 AND r.quantity=2 AND r.status='CONSUMED'", Int::class.java, "MP_ORDERS:$orderId"))
        val stock = jdbc.queryForList("SELECT b.* FROM inventory_balances b JOIN product_variants v ON v.id=b.variant_id WHERE v.sku=?", sku)
        val ledger = jdbc.queryForList("SELECT l.* FROM inventory_ledger l JOIN product_variants v ON v.id=l.variant_id WHERE v.sku=? ORDER BY l.id", sku)
        val early = command(orderId, "rma", "RECEIVED")
        assertEquals(400, early.statusCode.value(), early.body)
        assertEquals(0, jdbc.queryForObject("SELECT COUNT(*) FROM returns WHERE order_id=?", Int::class.java, orderId))
        for ((wire, persisted) in listOf("PACKED" to "PREPARING", "SHIPPED" to "SHIPPED", "DELIVERED" to "DELIVERED")) {
            val response = command(orderId, "shipments", wire)
            assertEquals(200, response.statusCode.value(), response.body)
            assertTrue(response.body!!.contains("\"shipmentStatus\":\"$persisted\""))
            assertEquals(persisted, jdbc.queryForObject("SELECT status FROM shipments WHERE order_id=?", String::class.java, orderId))
            val replay = command(orderId, "shipments", wire)
            assertEquals(400, replay.statusCode.value(), replay.body)
        }
        assertEquals(3, jdbc.queryForObject("SELECT COUNT(*) FROM fulfillment_events e JOIN shipments s ON s.id=e.shipment_id WHERE s.order_id=?", Int::class.java, orderId))
        val dates = jdbc.queryForList("SELECT shipped_at,delivered_at FROM shipments WHERE order_id=?", orderId)
        val shippedAt = dates.single()["shipped_at"] as java.sql.Timestamp
        val deliveredAt = dates.single()["delivered_at"] as java.sql.Timestamp
        assertTrue(!deliveredAt.before(shippedAt), "delivery timestamp must follow shipment")
        val received = command(orderId, "rma", "RECEIVED")
        assertEquals(200, received.statusCode.value(), received.body)
        assertTrue(received.body!!.contains("\"rmaStatus\":\"RETURN_RECEIVED\""))
        assertEquals("RETURN_RECEIVED", jdbc.queryForObject("SELECT status FROM returns WHERE order_id=?", String::class.java, orderId))
        assertEquals(listOf(2), jdbc.query("SELECT ri.quantity FROM return_items ri JOIN returns r ON r.id=ri.return_id WHERE r.order_id=?", { rs, _ -> rs.getInt(1) }, orderId))
        for (wire in listOf("RECEIVED", "INSPECTED", "ADJUSTED")) assertEquals(400, command(orderId, "rma", wire).statusCode.value())
        assertEquals(stock, jdbc.queryForList("SELECT b.* FROM inventory_balances b JOIN product_variants v ON v.id=b.variant_id WHERE v.sku=?", sku))
        assertEquals(ledger, jdbc.queryForList("SELECT l.* FROM inventory_ledger l JOIN product_variants v ON v.id=l.variant_id WHERE v.sku=? ORDER BY l.id", sku))
        assertEquals(dates, jdbc.queryForList("SELECT shipped_at,delivered_at FROM shipments WHERE order_id=?", orderId))
        assertEquals(0, jdbc.queryForObject("SELECT COUNT(*) FROM return_items ri JOIN returns r ON r.id=ri.return_id WHERE r.order_id=? AND ri.adjustment_ledger_id IS NOT NULL", Int::class.java, orderId))
        val reload = exchange("/api/v1/user/orders/$orderId", HttpMethod.GET, null, admin.cookie)
        assertTrue(reload.body!!.contains("\"shipmentStatus\":\"DELIVERED\""))
        assertTrue(reload.body!!.contains("\"rmaStatus\":\"RETURN_RECEIVED\""))
        jdbc.update("UPDATE returns SET status='INSPECTED',inspection_result='RESTOCK' WHERE order_id=?", orderId)
        for (wire in listOf("RECEIVED", "INSPECTED", "ADJUSTED")) assertEquals(400, command(orderId, "rma", wire).statusCode.value())
        assertEquals("INSPECTED", jdbc.queryForObject("SELECT status FROM returns WHERE order_id=?", String::class.java, orderId))
        assertEquals(ledger, jdbc.queryForList("SELECT l.* FROM inventory_ledger l JOIN product_variants v ON v.id=l.variant_id WHERE v.sku=? ORDER BY l.id", sku))
        assertEquals(stock, jdbc.queryForList("SELECT b.* FROM inventory_balances b JOIN product_variants v ON v.id=b.variant_id WHERE v.sku=?", sku))
    }

    @Test
    fun `orphan successful or reversed payment blocks direct shipment and return commands under aggregate lock`() {
        val orderId = checkoutWithQuantity("SKU-ORPHAN-WRITER-${UUID.randomUUID()}", 2)
        val provider = "ORD-ORPHAN-WRITER-${UUID.randomUUID()}"
        bindRemote(orderId, provider)
        assertEquals(200, notify(provider, "orphan-writer", "orphan-writer").statusCode.value())
        assertEquals(1, worker.process())
        val orphan = jdbc.queryForObject("INSERT INTO payments(order_id,external_reference,status,amount) SELECT id,?,'APPROVED',total FROM orders WHERE id=? RETURNING id", Long::class.java, UUID.randomUUID().toString(), orderId)!!
        val ledger = jdbc.queryForList("SELECT l.* FROM inventory_ledger l JOIN order_items oi ON oi.variant_id=l.variant_id WHERE oi.order_id=? ORDER BY l.id", orderId)
        val shipmentBefore = jdbc.queryForList("SELECT * FROM shipments WHERE order_id=?", orderId)
        val eventsBefore = jdbc.queryForList("SELECT e.* FROM fulfillment_events e JOIN shipments s ON s.id=e.shipment_id WHERE s.order_id=? ORDER BY e.id", orderId)
        for (status in listOf("APPROVED", "REFUNDED", "CHARGED_BACK")) {
            jdbc.update("UPDATE payments SET status=? WHERE id=?", status, orphan)
            assertClosedFulfillmentRejection(command(orderId, "shipments", "PACKED"))
            assertEquals(shipmentBefore, jdbc.queryForList("SELECT * FROM shipments WHERE order_id=?", orderId))
            assertEquals(eventsBefore, jdbc.queryForList("SELECT e.* FROM fulfillment_events e JOIN shipments s ON s.id=e.shipment_id WHERE s.order_id=? ORDER BY e.id", orderId))
            val read = exchange("/api/v1/user/orders/$orderId", HttpMethod.GET, null, admin.cookie)
            val data = com.fasterxml.jackson.module.kotlin.jacksonObjectMapper().readTree(read.body!!).path("data")
            assertEquals("UNAVAILABLE", data.path("payment").path("state").asText(), status)
            assertEquals("PAYMENT_NOT_VERIFIED", data.path("fulfillmentEligibility").asText(), status)
            assertTrue(data.path("shipmentAction").isNull, status)
            assertEquals(ledger, jdbc.queryForList("SELECT l.* FROM inventory_ledger l JOIN order_items oi ON oi.variant_id=l.variant_id WHERE oi.order_id=? ORDER BY l.id", orderId))
        }
        jdbc.update("UPDATE payments SET status='PENDING' WHERE id=?", orphan)
        for (wire in listOf("PACKED", "SHIPPED", "DELIVERED")) assertEquals(200, command(orderId, "shipments", wire).statusCode.value())
        val returnsBefore = jdbc.queryForList("SELECT * FROM returns WHERE order_id=?", orderId)
        for (status in listOf("APPROVED", "REFUNDED", "CHARGED_BACK")) {
            jdbc.update("UPDATE payments SET status=? WHERE id=?", status, orphan)
            assertClosedFulfillmentRejection(command(orderId, "rma", "RECEIVED"))
            assertEquals(returnsBefore, jdbc.queryForList("SELECT * FROM returns WHERE order_id=?", orderId))
        }
        assertEquals(ledger, jdbc.queryForList("SELECT l.* FROM inventory_ledger l JOIN order_items oi ON oi.variant_id=l.variant_id WHERE oi.order_id=? ORDER BY l.id", orderId))
    }

    @Test
    fun `re-reservation accreditation qualifies but reversed or unproved paid orders do not`() {
        val orderId = checkout("SKU-RERESERVE-${UUID.randomUUID()}")
        jdbc.update("UPDATE inventory_reservations SET created_at=now()-interval '2 minutes',expires_at=now()-interval '1 minute' WHERE reservation_saga_key=(SELECT (checkout_snapshot->>'reservationSagaKey')::uuid FROM orders WHERE id=?)", orderId)
        val inventory = com.storecore.commerce.infrastructure.JdbcInventoryService(jdbc, org.springframework.transaction.support.TransactionTemplate(org.springframework.jdbc.datasource.DataSourceTransactionManager(jdbc.dataSource!!)))
        inventory.expireOverdue()
        val provider = "ORD-RERESERVE-${UUID.randomUUID()}"
        bindRemote(orderId, provider)
        notify(provider, "rereserve", "rereserve")
        assertEquals(1, worker.process())
        assertEquals("EXPIRED", jdbc.queryForObject("SELECT status FROM inventory_reservations WHERE reservation_saga_key=(SELECT (checkout_snapshot->>'reservationSagaKey')::uuid FROM orders WHERE id=?)", String::class.java, orderId))
        assertEquals(200, command(orderId, "shipments", "PACKED").statusCode.value())
        val before = jdbc.queryForList("SELECT * FROM shipments WHERE order_id=?", orderId)
        bindRemote(orderId, provider, "charged_back", "charged_back")
        notify(provider, "reverse", "reverse")
        assertEquals(1, worker.process())
        assertEquals(1, jdbc.queryForObject("SELECT COUNT(*) FROM mp_order_reversal_cases r JOIN mp_checkout_attempts a ON a.id=r.attempt_id WHERE a.order_id=?", Int::class.java, orderId))
        jdbc.update("UPDATE mp_order_reversal_cases SET review_status='RESOLVED' WHERE attempt_id IN (SELECT id FROM mp_checkout_attempts WHERE order_id=?)", orderId)
        assertEquals(400, command(orderId, "shipments", "SHIPPED").statusCode.value())
        assertEquals(before, jdbc.queryForList("SELECT * FROM shipments WHERE order_id=?", orderId))
        val unpaid = checkout("SKU-FORGED-${UUID.randomUUID()}")
        jdbc.update("UPDATE orders SET status='PAID' WHERE id=?", unpaid)
        jdbc.update("UPDATE payments SET status='APPROVED' WHERE order_id=?", unpaid)
        assertEquals(400, command(unpaid, "shipments", "PACKED").statusCode.value())
        assertEquals(0, jdbc.queryForObject("SELECT COUNT(*) FROM fulfillment_events e JOIN shipments s ON s.id=e.shipment_id WHERE s.order_id=?", Int::class.java, unpaid))
    }

    @Test
    fun `two independent user sessions serialize shipment and reception with one effect`() {
        val sku = "SKU-RACE-${UUID.randomUUID()}"
        val orderId = checkout(sku)
        val provider = "ORD-RACE-${UUID.randomUUID()}"
        bindRemote(orderId, provider); notify(provider, "race", "race")
        assertEquals(1, worker.process())
        val stock = jdbc.queryForList("SELECT b.* FROM inventory_balances b JOIN product_variants v ON v.id=b.variant_id WHERE v.sku=?", sku)
        val ledger = jdbc.queryForList("SELECT l.* FROM inventory_ledger l JOIN product_variants v ON v.id=l.variant_id WHERE v.sku=? ORDER BY l.id", sku)
        assertClosedFulfillmentRejection(command(orderId, "shipments", com.storecore.commerce.domain.ShipmentCommand.DELIVERED.name))
        assertClosedFulfillmentRejection(command(orderId, "rma", com.storecore.commerce.domain.RmaCommand.RECEIVED.name))
        val other = provisionAdmin("admin-race-${UUID.randomUUID()}@example.com")
        val packed = raceCommand(orderId, "shipments", "PACKED", other)
        assertEquals(listOf(200, 400), packed.map { it.statusCode.value() }.sorted())
        packed.first().headers.getFirst("X-CSRF-Token")?.let { admin = admin.copy(csrf = it) }
        assertEquals(1, jdbc.queryForObject("SELECT COUNT(*) FROM fulfillment_events e JOIN shipments s ON s.id=e.shipment_id WHERE s.order_id=?", Int::class.java, orderId))
        assertEquals(200, command(orderId, "shipments", "SHIPPED").statusCode.value())
        assertEquals(200, command(orderId, "shipments", "DELIVERED").statusCode.value())
        val received = raceCommand(orderId, "rma", "RECEIVED", other.copy(csrf = packed.last().headers.getFirst("X-CSRF-Token") ?: other.csrf))
        assertEquals(listOf(200, 400), received.map { it.statusCode.value() }.sorted())
        assertEquals(1, jdbc.queryForObject("SELECT COUNT(*) FROM returns WHERE order_id=?", Int::class.java, orderId))
        assertEquals(1, jdbc.queryForObject("SELECT COUNT(*) FROM return_items ri JOIN returns r ON r.id=ri.return_id WHERE r.order_id=?", Int::class.java, orderId))
        assertEquals(0, jdbc.queryForObject("SELECT COUNT(*) FROM return_items ri JOIN returns r ON r.id=ri.return_id WHERE r.order_id=? AND adjustment_ledger_id IS NOT NULL", Int::class.java, orderId))
        assertEquals(stock, jdbc.queryForList("SELECT b.* FROM inventory_balances b JOIN product_variants v ON v.id=b.variant_id WHERE v.sku=?", sku))
        assertEquals(ledger, jdbc.queryForList("SELECT l.* FROM inventory_ledger l JOIN product_variants v ON v.id=l.variant_id WHERE v.sku=? ORDER BY l.id", sku))
    }

    private fun command(orderId: Long, route: String, wire: String, tracking:String?="fixture-tracking"): org.springframework.http.ResponseEntity<String> {
        val body=if(tracking==null) """{"status":"$wire"}""" else """{"status":"$wire","tracking":"$tracking"}"""
        val response = exchange("/api/v1/user/orders/$orderId/$route", HttpMethod.POST,body, admin.cookie, admin.csrf)
        response.headers.getFirst("X-CSRF-Token")?.let { admin = admin.copy(csrf = it) }
        return response
    }

    @Test
    fun `eligible fulfillment rejects missing authority csrf origin and capability without writes`() {
        val orderId = checkout("SKU-SECURITY-${UUID.randomUUID()}")
        val provider = "ORD-SECURITY-${UUID.randomUUID()}"
        bindRemote(orderId, provider); notify(provider, "security", "security")
        assertEquals(1, worker.process())
        val actor = adminUserId()
        val other = provisionAdmin("admin-no-role-${UUID.randomUUID()}@example.com")
        val otherId = adminUserId()
        jdbc.update("DELETE FROM user_roles WHERE user_id=?", otherId)
        val shipments = jdbc.queryForList("SELECT * FROM shipments WHERE order_id=?", orderId)
        val balances = jdbc.queryForList("SELECT * FROM inventory_balances ORDER BY variant_id")
        val ledger = jdbc.queryForList("SELECT * FROM inventory_ledger ORDER BY id")
        for ((route, wire) in listOf("shipments" to com.storecore.commerce.domain.ShipmentCommand.PACKED.name, "rma" to com.storecore.commerce.domain.RmaCommand.RECEIVED.name)) {
            val path = "/api/v1/user/orders/$orderId/$route"
            val body = """{"status":"$wire"}"""
            for (session in listOf(null, customer, other)) {
                val denied = exchange(path, HttpMethod.POST, body, session?.cookie, session?.csrf ?: "unused")
                assertEquals(401, denied.statusCode.value(), denied.body)
            }
            for (token in listOf(null, "stale-token")) assertEquals(403, exchange(path, HttpMethod.POST, body, admin.cookie, token).statusCode.value())
            assertEquals(403, exchange(path, HttpMethod.POST, body, admin.cookie, admin.csrf, mapOf(HttpHeaders.ORIGIN to "https://foreign.example.test")).statusCode.value())
        }
        // The only persisted roles are ADMIN/OPERATOR, both permitted. A USER with
        // no role is rejected as unauthenticated; there is no invented third role.
        for (state in listOf(com.storecore.configuration.domain.CapabilityState.DISABLED, com.storecore.configuration.domain.CapabilityState.READ_ONLY)) {
            val version = jdbc.queryForObject("SELECT config_version FROM module_configurations WHERE module_code='MANUAL_FULFILLMENT'", Int::class.java)
            jdbc.query("SELECT capability_session_change_configuration(?,?,?,?,?,?::jsonb,?,?)", { _, _ -> }, actor, adminSessionId(actor), "MANUAL_FULFILLMENT", version, state.wire, jdbc.queryForObject("SELECT config::text FROM module_configurations WHERE module_code=?",String::class.java,"MANUAL_FULFILLMENT"), UUID.randomUUID(), "acceptance security matrix")
            for ((route, wire) in listOf("shipments" to com.storecore.commerce.domain.ShipmentCommand.PACKED.name, "rma" to com.storecore.commerce.domain.RmaCommand.RECEIVED.name)) {
                assertEquals(409, command(orderId, route, wire).statusCode.value())
            }
        }
        val version = jdbc.queryForObject("SELECT config_version FROM module_configurations WHERE module_code='MANUAL_FULFILLMENT'", Int::class.java)
        jdbc.query("SELECT capability_session_change_configuration(?,?,?,?,?,?::jsonb,?,?)", { _, _ -> }, actor, adminSessionId(actor), "MANUAL_FULFILLMENT", version, com.storecore.configuration.domain.CapabilityState.ACTIVE.wire, jdbc.queryForObject("SELECT config::text FROM module_configurations WHERE module_code=?",String::class.java,"MANUAL_FULFILLMENT"), UUID.randomUUID(), "restore fixture")
        val stranger = registerCustomer("stranger-${UUID.randomUUID()}@example.com")
        assertEquals(404, exchange("/api/v1/customer/orders/$orderId", HttpMethod.GET, null, stranger.cookie).statusCode.value())
        assertEquals(shipments, jdbc.queryForList("SELECT * FROM shipments WHERE order_id=?", orderId))
        assertEquals(0, jdbc.queryForObject("SELECT count(*) FROM returns WHERE order_id=?", Int::class.java, orderId))
        assertEquals(0, jdbc.queryForObject("SELECT count(*) FROM fulfillment_events e JOIN shipments s ON s.id=e.shipment_id WHERE s.order_id=?", Int::class.java, orderId))
        assertEquals(balances, jdbc.queryForList("SELECT * FROM inventory_balances ORDER BY variant_id"))
        assertEquals(ledger, jdbc.queryForList("SELECT * FROM inventory_ledger ORDER BY id"))
    }

    @Test
    fun `re-reserved stock requires exact quantity variant and order actor`() {
        val orderId = checkoutWithQuantity("SKU-EXACT-${UUID.randomUUID()}", 2)
        val foreignId = checkout("SKU-FOREIGN-${UUID.randomUUID()}")
        jdbc.update("UPDATE inventory_reservations SET created_at=now()-interval '2 minutes',expires_at=now()-interval '1 minute' WHERE reservation_saga_key=(SELECT (checkout_snapshot->>'reservationSagaKey')::uuid FROM orders WHERE id=?)", orderId)
        val inventory = com.storecore.commerce.infrastructure.JdbcInventoryService(jdbc, org.springframework.transaction.support.TransactionTemplate(org.springframework.jdbc.datasource.DataSourceTransactionManager(jdbc.dataSource!!)))
        inventory.expireOverdue()
        val provider = "ORD-EXACT-${UUID.randomUUID()}"
        bindRemote(orderId, provider); notify(provider, "exact", "exact")
        assertEquals(1, worker.process())
        val reservation = jdbc.queryForObject("SELECT reservation_id FROM inventory_ledger WHERE actor=? AND event_type='SALE'", Long::class.java, "MP_ORDERS:$orderId")!!
        val variant = jdbc.queryForObject("SELECT variant_id FROM inventory_reservations WHERE id=?", Long::class.java, reservation)!!
        val foreignVariant = jdbc.queryForObject("SELECT variant_id FROM order_items WHERE order_id=?", Long::class.java, foreignId)!!
        val before = jdbc.queryForList("SELECT * FROM shipments WHERE order_id=?", orderId)
        for (quantity in listOf(1, 3)) {
            jdbc.update("UPDATE inventory_reservations SET quantity=? WHERE id=?", quantity, reservation)
            assertClosedFulfillmentRejection(command(orderId, "shipments", com.storecore.commerce.domain.ShipmentCommand.PACKED.name))
        }
        jdbc.update("UPDATE inventory_reservations SET quantity=2,variant_id=? WHERE id=?", foreignVariant, reservation)
        assertClosedFulfillmentRejection(command(orderId, "shipments", com.storecore.commerce.domain.ShipmentCommand.PACKED.name))
        jdbc.update("UPDATE inventory_reservations SET variant_id=? WHERE id=?", variant, reservation)
        jdbc.update("UPDATE orders SET status=? WHERE id=?", com.storecore.commerce.domain.OrderStatus.PAID.name, foreignId)
        jdbc.update("UPDATE payments SET status=? WHERE order_id=?", com.storecore.commerce.domain.PaymentStatus.APPROVED.name, foreignId)
        assertClosedFulfillmentRejection(command(foreignId, "shipments", com.storecore.commerce.domain.ShipmentCommand.PACKED.name))
        assertEquals(before, jdbc.queryForList("SELECT * FROM shipments WHERE order_id=?", orderId))
        assertEquals(0, jdbc.queryForObject("SELECT count(*) FROM fulfillment_events e JOIN shipments s ON s.id=e.shipment_id WHERE s.order_id IN (?,?)", Int::class.java, orderId, foreignId))
        assertEquals(200, command(orderId, "shipments", com.storecore.commerce.domain.ShipmentCommand.PACKED.name).statusCode.value())
    }

    private fun raceCommand(orderId: Long, route: String, wire: String, other: Session): List<org.springframework.http.ResponseEntity<String>> {
        val start = CountDownLatch(1)
        val pool = Executors.newFixedThreadPool(2)
        try {
            val results = listOf(admin, other).map { session -> pool.submit<org.springframework.http.ResponseEntity<String>> {
                assertTrue(start.await(10, TimeUnit.SECONDS))
                exchange("/api/v1/user/orders/$orderId/$route", HttpMethod.POST, """{"status":"$wire"}""", session.cookie, session.csrf)
            } }
            start.countDown()
            return results.map { it.get(20, TimeUnit.SECONDS) }
        } finally { pool.shutdownNow(); assertTrue(pool.awaitTermination(5, TimeUnit.SECONDS)) }
    }

    @Test
    fun `late checkout bind and recovery cannot regress accredited fulfillment evidence`() {
        val orderId = checkout("SKU-LATE-BIND-${UUID.randomUUID()}")
        val provider = "ORD-LATE-BIND-${UUID.randomUUID()}"
        bindRemote(orderId, provider)
        notify(provider, "late-bind", "late-bind")
        assertEquals(1, worker.process())
        val attemptId = jdbc.queryForObject("SELECT id FROM mp_checkout_attempts WHERE order_id=? AND state='ACCREDITED'", Long::class.java, orderId)!!
        Fakes.createResult.set(
            CreationObservation.VerifiedSuccess(provider, "https://www.mercadopago.com.ar/checkout/$provider"),
        )
        val bound = try {
            attempts.postAndBind(attemptId)
        } finally {
            Fakes.createResult.set(null)
        }
        assertEquals("ACCREDITED", bound["state"])
        attempts.recover(attemptId)
        assertEquals("ACCREDITED", jdbc.queryForObject("SELECT state FROM mp_checkout_attempts WHERE id=?", String::class.java, attemptId))
        assertEquals(200, command(orderId, "shipments", "PACKED").statusCode.value())
    }

@Test
    fun `blocked commercial states and corrupted exact stock proof produce no writes`() {
        val orderId = checkout("SKU-MATRIX-${UUID.randomUUID()}")
        val provider = "ORD-MATRIX-${UUID.randomUUID()}"
        bindRemote(orderId, provider); notify(provider, "matrix", "matrix")
        assertEquals(1, worker.process())
        val before = jdbc.queryForList("SELECT * FROM shipments WHERE order_id=?", orderId)
        for (status in com.storecore.commerce.domain.OrderStatus.entries.filter { it != com.storecore.commerce.domain.OrderStatus.PAID && it != com.storecore.commerce.domain.OrderStatus.UNKNOWN }) {
            jdbc.update("UPDATE orders SET status=? WHERE id=?", status.name, orderId)
            assertEquals(400, command(orderId, "shipments", "PACKED").statusCode.value())
        }
        jdbc.update("UPDATE orders SET status='PAID' WHERE id=?", orderId)
        for (status in com.storecore.commerce.domain.PaymentStatus.entries.filter { it != com.storecore.commerce.domain.PaymentStatus.APPROVED && it != com.storecore.commerce.domain.PaymentStatus.UNKNOWN }) {
            jdbc.update("UPDATE payments SET status=? WHERE order_id=?", status.name, orderId)
            assertEquals(400, command(orderId, "shipments", "PACKED").statusCode.value())
        }
        jdbc.update("UPDATE payments SET status='APPROVED' WHERE order_id=?", orderId)
        val frozenAmount = jdbc.queryForObject("SELECT amount FROM payments WHERE order_id=?", BigDecimal::class.java, orderId)
        org.junit.jupiter.api.Assertions.assertThrows(org.springframework.dao.DataIntegrityViolationException::class.java) {
            jdbc.update("UPDATE payments SET amount=amount+1 WHERE order_id=?", orderId)
        }
        assertEquals(frozenAmount, jdbc.queryForObject("SELECT amount FROM payments WHERE order_id=?", BigDecimal::class.java, orderId))
        val reservationId = jdbc.queryForObject("SELECT reservation_id FROM inventory_ledger WHERE actor=? AND event_type='SALE' AND channel='WEB'", Long::class.java, "MP_ORDERS:$orderId")!!
        jdbc.update("UPDATE inventory_reservations SET quantity=quantity+1 WHERE id=?", reservationId)
        assertEquals(400, command(orderId, "shipments", "PACKED").statusCode.value())
        jdbc.update("UPDATE inventory_reservations SET quantity=quantity-1 WHERE id=?", reservationId)
        jdbc.update("INSERT INTO inventory_ledger(variant_id,reservation_id,event_idempotency_key,event_type,channel,quantity_delta,actor) SELECT variant_id,reservation_id,?,'SALE','WEB',quantity_delta,actor FROM inventory_ledger WHERE actor=? AND event_type='SALE' AND channel='WEB'", UUID.randomUUID(), "MP_ORDERS:$orderId")
        assertEquals(400, command(orderId, "shipments", "PACKED").statusCode.value())
        assertEquals(before, jdbc.queryForList("SELECT * FROM shipments WHERE order_id=?", orderId))
        assertEquals(0, jdbc.queryForObject("SELECT COUNT(*) FROM fulfillment_events e JOIN shipments s ON s.id=e.shipment_id WHERE s.order_id=?", Int::class.java, orderId))
        assertEquals(0, jdbc.queryForObject("SELECT COUNT(*) FROM returns WHERE order_id=?", Int::class.java, orderId))
    }

    @Test
    fun `failure after shipment writes rolls back children events and csrf rotation`() {
        val orderId = checkout("SKU-ROLLBACK-${UUID.randomUUID()}")
        val provider = "ORD-ROLLBACK-${UUID.randomUUID()}"
        bindRemote(orderId, provider); notify(provider, "rollback", "rollback")
        assertEquals(1, worker.process())
        jdbc.update("DELETE FROM shipments WHERE order_id=?", orderId)
        val csrf = admin.csrf
        val function = "cfe_fixture_failure_$orderId"
        jdbc.execute("CREATE FUNCTION $function() RETURNS trigger LANGUAGE plpgsql AS \$\$ BEGIN RAISE EXCEPTION 'CFE fixture failure'; END; \$\$")
        jdbc.execute("CREATE TRIGGER $function AFTER INSERT ON fulfillment_events FOR EACH ROW WHEN (NEW.actor='USER:${adminUserId()}') EXECUTE FUNCTION $function()")
        try {
            val failed = command(orderId, "shipments", "PACKED")
            assertEquals(500, failed.statusCode.value(), failed.body)
            assertEquals(csrf, admin.csrf)
            assertEquals(0, jdbc.queryForObject("SELECT COUNT(*) FROM shipments WHERE order_id=?", Int::class.java, orderId))
            assertEquals(0, jdbc.queryForObject("SELECT COUNT(*) FROM returns WHERE order_id=?", Int::class.java, orderId))
        } finally {
            jdbc.execute("DROP TRIGGER $function ON fulfillment_events")
            jdbc.execute("DROP FUNCTION $function()")
        }
        assertEquals(200, command(orderId, "shipments", "PACKED").statusCode.value())
        assertEquals(1, jdbc.queryForObject("SELECT COUNT(*) FROM shipments WHERE order_id=?", Int::class.java, orderId))
        assertEquals(1, jdbc.queryForObject("SELECT COUNT(*) FROM fulfillment_events e JOIN shipments s ON s.id=e.shipment_id WHERE s.order_id=?", Int::class.java, orderId))
    }

    private enum class WriterOrdering { PAYMENT_FIRST, FULFILLMENT_FIRST }

    @Test
    fun `ambiguous historical returns suppress advertised actions and all fulfillment writes`() {
        val orderId = checkout("SKU-AMBIGUOUS-RMA-${UUID.randomUUID()}")
        val provider = "ORD-AMBIGUOUS-RMA-${UUID.randomUUID()}"
        bindRemote(orderId, provider)
        notify(provider, "ambiguous-rma", "ambiguous-rma")
        assertEquals(1, worker.process())
        for (suffix in listOf("FIRST", "SECOND")) jdbc.update("INSERT INTO returns(rma_number,order_id,status) VALUES (?,?,'REQUESTED')", "RMA-$orderId-$suffix", orderId)
        val before = jdbc.queryForList("SELECT * FROM shipments WHERE order_id=?", orderId)
        val returns = jdbc.queryForList("SELECT * FROM returns WHERE order_id=? ORDER BY id", orderId)
        val ledger = jdbc.queryForList("SELECT l.* FROM inventory_ledger l JOIN order_items oi ON oi.variant_id=l.variant_id WHERE oi.order_id=? ORDER BY l.id", orderId)
        val read = exchange("/api/v1/user/orders/$orderId", HttpMethod.GET, null, admin.cookie)
        assertEquals(200, read.statusCode.value(), read.body)
        val data = com.fasterxml.jackson.module.kotlin.jacksonObjectMapper().readTree(read.body!!).path("data")
        assertEquals(com.storecore.commerce.domain.RmaStatus.UNKNOWN.name, data.path("rmaStatus").asText())
        assertTrue(data.path("shipmentAction").isNull)
        assertTrue(data.path("rmaAction").isNull)
        for (command in com.storecore.commerce.domain.ShipmentCommand.entries) assertClosedFulfillmentRejection(command(orderId, "shipments", command.name))
        for (command in com.storecore.commerce.domain.RmaCommand.entries) assertClosedFulfillmentRejection(command(orderId, "rma", command.name))
        assertEquals(before, jdbc.queryForList("SELECT * FROM shipments WHERE order_id=?", orderId))
        assertEquals(returns, jdbc.queryForList("SELECT * FROM returns WHERE order_id=? ORDER BY id", orderId))
        assertEquals(0, jdbc.queryForObject("SELECT COUNT(*) FROM fulfillment_events e JOIN shipments s ON s.id=e.shipment_id WHERE s.order_id=?", Int::class.java, orderId))
        assertEquals(ledger, jdbc.queryForList("SELECT l.* FROM inventory_ledger l JOIN order_items oi ON oi.variant_id=l.variant_id WHERE oi.order_id=? ORDER BY l.id", orderId))
    }

    @Test
    fun `controlled order-lock queues prove both payment and fulfillment orderings`() {
        for (effect in listOf(com.storecore.commerce.domain.CommercialEffect.ACCREDIT, com.storecore.commerce.domain.CommercialEffect.CHARGEBACK, com.storecore.commerce.domain.CommercialEffect.REJECT)) {
            for (ordering in WriterOrdering.entries) {
                val orderId = checkout("SKU-WRITER-RACE-${UUID.randomUUID()}")
                val provider = "ORD-WRITER-RACE-${UUID.randomUUID()}"
                bindRemote(orderId, provider)
                if (effect == com.storecore.commerce.domain.CommercialEffect.CHARGEBACK) {
                    notify(provider, "writer-initial", "writer-initial")
                    assertEquals(1, worker.process())
                    bindRemote(orderId, provider, "processed", "charged_back")
                } else if (effect == com.storecore.commerce.domain.CommercialEffect.REJECT) {
                    bindRemote(orderId, provider, "failed", "rejected", BigDecimal.ZERO)
                }
                notify(provider, "writer-race", "writer-race")
                jdbc.dataSource!!.connection.use { barrier ->
                    val pool = Executors.newFixedThreadPool(2)
                    barrier.autoCommit = false
                    try {
                        val barrierPid = barrier.createStatement().use { statement -> statement.executeQuery("SELECT pg_backend_pid()").use { rs -> check(rs.next()); rs.getInt(1) } }
                        barrier.prepareStatement("SELECT id FROM orders WHERE id=? FOR UPDATE").use { statement ->
                            statement.setLong(1, orderId)
                            statement.executeQuery().use { rs -> assertTrue(rs.next()) }
                        }
                        lateinit var apply: java.util.concurrent.Future<Int>
                        lateinit var fulfill: java.util.concurrent.Future<org.springframework.http.ResponseEntity<String>>
                        val firstPid = if (ordering == WriterOrdering.PAYMENT_FIRST) {
                            apply = pool.submit<Int> { worker.process() }
                            awaitOrderLockWaiter(barrierPid)
                        } else {
                            fulfill = pool.submit<org.springframework.http.ResponseEntity<String>> { command(orderId, "shipments", com.storecore.commerce.domain.ShipmentCommand.PACKED.name) }
                            awaitOrderLockWaiter(barrierPid)
                        }
                        if (ordering == WriterOrdering.PAYMENT_FIRST) {
                            fulfill = pool.submit<org.springframework.http.ResponseEntity<String>> { command(orderId, "shipments", com.storecore.commerce.domain.ShipmentCommand.PACKED.name) }
                        } else {
                            apply = pool.submit<Int> { worker.process() }
                        }
                        val secondPid = awaitOrderLockWaiter(barrierPid, firstPid, firstPid)
                        assertNotEquals(firstPid, secondPid)
                        // Both writers are observed blocked on this owned barrier in the chosen queue order.
                        barrier.commit()
                        assertEquals(1, apply.get(20, TimeUnit.SECONDS))
                        val result = fulfill.get(20, TimeUnit.SECONDS)
                        val packed = (effect == com.storecore.commerce.domain.CommercialEffect.ACCREDIT && ordering == WriterOrdering.PAYMENT_FIRST) ||
                            (effect == com.storecore.commerce.domain.CommercialEffect.CHARGEBACK && ordering == WriterOrdering.FULFILLMENT_FIRST)
                        assertEquals(if (packed) 200 else 400, result.statusCode.value(), "$effect/$ordering: ${result.body}")
                        if (!packed) assertClosedFulfillmentRejection(result)
                        val events = jdbc.queryForList("SELECT e.* FROM fulfillment_events e JOIN shipments s ON s.id=e.shipment_id WHERE s.order_id=? ORDER BY e.id", orderId)
                        assertEquals(if (packed) 1 else 0, events.size)
                        if (effect != com.storecore.commerce.domain.CommercialEffect.ACCREDIT) {
                            val before = jdbc.queryForList("SELECT * FROM shipments WHERE order_id=?", orderId)
                            val stock = jdbc.queryForList("SELECT b.* FROM inventory_balances b JOIN order_items oi ON oi.variant_id=b.variant_id WHERE oi.order_id=?", orderId)
                            val ledger = jdbc.queryForList("SELECT l.* FROM inventory_ledger l JOIN order_items oi ON oi.variant_id=l.variant_id WHERE oi.order_id=? ORDER BY l.id", orderId)
                            // After PACKED won, SHIPPED is otherwise valid: only the verified payment reversal may reject it.
                            val next = if (packed) com.storecore.commerce.domain.ShipmentCommand.SHIPPED else com.storecore.commerce.domain.ShipmentCommand.PACKED
                            assertClosedFulfillmentRejection(command(orderId, "shipments", next.name))
                            assertEquals(before, jdbc.queryForList("SELECT * FROM shipments WHERE order_id=?", orderId))
                            assertEquals(events, jdbc.queryForList("SELECT e.* FROM fulfillment_events e JOIN shipments s ON s.id=e.shipment_id WHERE s.order_id=? ORDER BY e.id", orderId))
                            assertEquals(stock, jdbc.queryForList("SELECT b.* FROM inventory_balances b JOIN order_items oi ON oi.variant_id=b.variant_id WHERE oi.order_id=?", orderId))
                            assertEquals(ledger, jdbc.queryForList("SELECT l.* FROM inventory_ledger l JOIN order_items oi ON oi.variant_id=l.variant_id WHERE oi.order_id=? ORDER BY l.id", orderId))
                            val read = exchange("/api/v1/user/orders/$orderId", HttpMethod.GET, null, admin.cookie)
                            val data = com.fasterxml.jackson.module.kotlin.jacksonObjectMapper().readTree(read.body!!).path("data")
                            val reason = if (effect == com.storecore.commerce.domain.CommercialEffect.CHARGEBACK) com.storecore.commerce.domain.FulfillmentEligibility.REVERSAL_OR_INCIDENT else com.storecore.commerce.domain.FulfillmentEligibility.ORDER_NOT_PAID
                            assertEquals(reason.name, data.path("fulfillmentEligibility").asText())
                            assertTrue(data.path("shipmentAction").isNull)
                        } else {
                            val authoritative = exchange("/api/v1/user/orders/$orderId", HttpMethod.GET, null, admin.cookie)
                            assertTrue(authoritative.body!!.contains("\"fulfillmentEligibility\":\"ELIGIBLE\""))
                        }
                    } finally {
                        barrier.rollback()
                        pool.shutdownNow()
                        assertTrue(pool.awaitTermination(5, TimeUnit.SECONDS))
                    }
                }
            }
        }
    }

    @Test
    fun `RMA mixed disposition commits once and replays immutable result after reversal`() {
        val sku = "SKU-RMA-DISPOSE-${UUID.randomUUID()}"
        val orderId = receivedOrder(sku, 2)
        val route = "/api/v1/user/orders/$orderId/return-disposition"
        val initial = exchange(route, HttpMethod.GET, null, admin.cookie)
        val tree = com.fasterxml.jackson.module.kotlin.jacksonObjectMapper().readTree(initial.body!!).path("data")
        assertEquals(com.storecore.commerce.domain.ReturnDispositionState.EDITABLE.name, tree.path("state").asText())
        val itemId = tree.path("lines").single().path("returnItemId").asText()
        val key = UUID.randomUUID()
        val payload = """{"idempotencyKey":"$key","lines":[{"returnItemId":"$itemId","restockQuantity":1,"damagedQuantity":1,"rejectedQuantity":0,"damageReason":"COSMETIC"}]}"""
        val balance = available(sku)
        val first = disposition(orderId, payload)
        assertEquals(200, first.statusCode.value(), first.body)
        val confirmed = com.fasterxml.jackson.module.kotlin.jacksonObjectMapper().readTree(first.body!!).path("data")
        assertEquals(com.storecore.commerce.domain.ReturnDispositionState.CONFIRMED.name, confirmed.path("state").asText())
        assertEquals(balance + 1, available(sku))
        assertEquals(1, jdbc.queryForObject("SELECT COUNT(*) FROM inventory_ledger l JOIN return_items ri ON ri.adjustment_ledger_id=l.id WHERE ri.id=? AND l.event_type='RMA_RESTOCK' AND l.channel='INTERNAL' AND l.quantity_delta=1", Int::class.java, itemId.toLong()))
        val replay = disposition(orderId, payload)
        assertEquals(200, replay.statusCode.value(), replay.body)
        assertEquals(confirmed, com.fasterxml.jackson.module.kotlin.jacksonObjectMapper().readTree(replay.body!!).path("data"))
        assertEquals(409, disposition(orderId, payload.replace("COSMETIC", "FUNCTIONAL")).statusCode.value())
        val provider = jdbc.queryForObject("SELECT provider_order_id FROM mp_checkout_attempts WHERE order_id=?", String::class.java, orderId)!!
        bindRemote(orderId, provider, "processed", "charged_back")
        notify(provider, "rma-reversal", "rma-reversal")
        assertEquals(1, worker.process())
        assertEquals(200, disposition(orderId, payload).statusCode.value())
        assertEquals(balance + 1, available(sku))
        assertEquals(confirmed, com.fasterxml.jackson.module.kotlin.jacksonObjectMapper().readTree(exchange(route, HttpMethod.GET, null, admin.cookie).body!!).path("data"))
        assertEquals(409, disposition(orderId, payload.replace(key.toString(), UUID.randomUUID().toString())).statusCode.value())
        assertTrue(!exchange("/api/v1/customer/orders/$orderId", HttpMethod.GET, null, customer.cookie).body!!.contains("idempotencyKey"))
    }

    @Test
    fun `RMA invalid partitions and legacy history cannot change inventory`() {
        val sku = "SKU-RMA-INVALID-${UUID.randomUUID()}"
        val orderId = receivedOrder(sku, 2)
        val itemId = jdbc.queryForObject("SELECT ri.id FROM return_items ri JOIN returns r ON r.id=ri.return_id WHERE r.order_id=?", Long::class.java, orderId)!!
        val balance = available(sku)
        val base = """{"idempotencyKey":"${UUID.randomUUID()}","lines":[{"returnItemId":"$itemId","restockQuantity":1,"damagedQuantity":0,"rejectedQuantity":0}]}"""
        assertEquals(409, disposition(orderId, base).statusCode.value())
        assertEquals(409, disposition(orderId, base.replace("\"restockQuantity\":1", "\"restockQuantity\":-1")).statusCode.value())
        assertEquals(409, disposition(orderId, base.replace("\"restockQuantity\":1", "\"restockQuantity\":0").replace("\"damagedQuantity\":0", "\"damagedQuantity\":2")).statusCode.value())
        assertEquals(balance, available(sku))
        assertEquals(0, jdbc.queryForObject("SELECT count(*) FROM rma_disposition_commands c JOIN returns r ON r.id=c.return_id WHERE r.order_id=?", Int::class.java, orderId))
        jdbc.update("UPDATE returns SET status='INSPECTED',inspection_result='RESTOCK' WHERE order_id=?", orderId)
        val historical = exchange("/api/v1/user/orders/$orderId/return-disposition", HttpMethod.GET, null, admin.cookie)
        assertTrue(historical.body!!.contains(com.storecore.commerce.domain.ReturnDispositionState.HISTORICAL_INCOMPLETE.name))
        assertEquals(409, disposition(orderId, base.replace("\"restockQuantity\":1", "\"restockQuantity\":2")).statusCode.value())
        assertEquals(balance, available(sku))
    }

    @Test
    fun `RMA no-restock closes without ledger and authority is enforced`() {
        val sku = "SKU-RMA-DAMAGED-${UUID.randomUUID()}"
        val orderId = receivedOrder(sku, 2)
        val itemId = jdbc.queryForObject("SELECT ri.id FROM return_items ri JOIN returns r ON r.id=ri.return_id WHERE r.order_id=?", Long::class.java, orderId)!!
        val route = "/api/v1/user/orders/$orderId/return-disposition"
        val payload = """{"idempotencyKey":"${UUID.randomUUID()}","lines":[{"returnItemId":"$itemId","restockQuantity":0,"damagedQuantity":2,"rejectedQuantity":0,"damageReason":"FUNCTIONAL"}]}"""
        val before = available(sku)
        assertEquals(401, exchange(route, HttpMethod.GET, null).statusCode.value())
        assertEquals(401, exchange(route, HttpMethod.GET, null, customer.cookie).statusCode.value())
        assertEquals(401, exchange(route, HttpMethod.POST, payload, customer.cookie, customer.csrf).statusCode.value())
        assertEquals(403, exchange(route, HttpMethod.POST, payload, admin.cookie, "bad-csrf").statusCode.value())
        assertEquals(403, exchange(route, HttpMethod.POST, payload, admin.cookie, admin.csrf, mapOf(HttpHeaders.ORIGIN to "https://foreign.example.test")).statusCode.value())
        assertEquals(200, disposition(orderId, payload).statusCode.value())
        assertEquals(before, available(sku))
        assertEquals(0, jdbc.queryForObject("SELECT count(*) FROM return_items WHERE id=? AND adjustment_ledger_id IS NOT NULL", Int::class.java, itemId))
    }

    @Test
    fun `RMA two independent operator sessions can only restock once`() {
        val sku = "SKU-RMA-RACE-${UUID.randomUUID()}"
        val orderId = receivedOrder(sku, 2)
        val firstOperator = admin
        val secondOperator = provisionAdmin("rma-operator-${UUID.randomUUID()}@example.com")
        val itemId = jdbc.queryForObject("SELECT ri.id FROM return_items ri JOIN returns r ON r.id=ri.return_id WHERE r.order_id=?", Long::class.java, orderId)!!
        val payload = """{"idempotencyKey":"${UUID.randomUUID()}","lines":[{"returnItemId":"$itemId","restockQuantity":2,"damagedQuantity":0,"rejectedQuantity":0}]}"""
        val before = available(sku)
        val pool = Executors.newFixedThreadPool(2)
        jdbc.dataSource!!.connection.use { barrier ->
            barrier.autoCommit = false
            try {
                val barrierPid = barrier.createStatement().use { it.executeQuery("SELECT pg_backend_pid()").use { rs -> check(rs.next()); rs.getInt(1) } }
                barrier.prepareStatement("SELECT id FROM orders WHERE id=? FOR UPDATE").use { it.setLong(1, orderId); it.executeQuery().close() }
                val first = pool.submit<org.springframework.http.ResponseEntity<String>> { exchange("/api/v1/user/orders/$orderId/return-disposition", HttpMethod.POST, payload, firstOperator.cookie, firstOperator.csrf) }
                val firstPid = awaitOrderLockWaiter(barrierPid)
                val second = pool.submit<org.springframework.http.ResponseEntity<String>> { exchange("/api/v1/user/orders/$orderId/return-disposition", HttpMethod.POST, payload, secondOperator.cookie, secondOperator.csrf) }
                assertNotEquals(firstPid, awaitOrderLockWaiter(barrierPid, firstPid, firstPid))
                // Both sessions are visibly queued on the same aggregate lock.
                barrier.commit()
                listOf(first, second).forEach { val response = it.get(20, TimeUnit.SECONDS); assertEquals(200, response.statusCode.value(), response.body) }
                assertEquals(before + 2, available(sku))
                assertEquals(1, jdbc.queryForObject("SELECT count(*) FROM rma_disposition_commands c JOIN returns r ON r.id=c.return_id WHERE r.order_id=?", Int::class.java, orderId))
            } finally { barrier.rollback(); pool.shutdownNow(); assertTrue(pool.awaitTermination(5, TimeUnit.SECONDS)) }
        }
    }

    @Test
    fun `RMA failure after ledger and balance writes rolls back command classification and stock`() {
        val sku = "SKU-RMA-ROLLBACK-${UUID.randomUUID()}"
        val orderId = receivedOrder(sku, 2)
        val itemId = jdbc.queryForObject("SELECT ri.id FROM return_items ri JOIN returns r ON r.id=ri.return_id WHERE r.order_id=?", Long::class.java, orderId)!!
        val before = available(sku)
        val payload = """{"idempotencyKey":"${UUID.randomUUID()}","lines":[{"returnItemId":"$itemId","restockQuantity":2,"damagedQuantity":0,"rejectedQuantity":0}]}"""
        jdbc.execute("""CREATE FUNCTION fail_rma_fixture() RETURNS trigger LANGUAGE plpgsql AS ${'$'}${'$'} BEGIN IF NEW.id=$itemId AND NEW.disposition_command_id IS NOT NULL THEN RAISE EXCEPTION 'RMA fixture failure'; END IF; RETURN NEW; END; ${'$'}${'$'}""")
        jdbc.execute("CREATE TRIGGER zz_fail_rma_fixture BEFORE UPDATE ON return_items FOR EACH ROW EXECUTE FUNCTION fail_rma_fixture()")
        try {
            assertEquals(500, disposition(orderId, payload).statusCode.value())
            assertEquals(before, available(sku))
            assertEquals(0, jdbc.queryForObject("SELECT count(*) FROM rma_disposition_commands c JOIN returns r ON r.id=c.return_id WHERE r.order_id=?", Int::class.java, orderId))
            assertEquals(0, jdbc.queryForObject("SELECT count(*) FROM inventory_ledger l JOIN product_variants v ON v.id=l.variant_id WHERE v.sku=? AND l.event_type='RMA_RESTOCK'", Int::class.java, sku))
            assertEquals(com.storecore.commerce.domain.RmaStatus.RETURN_RECEIVED.name, jdbc.queryForObject("SELECT status FROM returns WHERE order_id=?", String::class.java, orderId))
        } finally { jdbc.execute("DROP TRIGGER zz_fail_rma_fixture ON return_items"); jdbc.execute("DROP FUNCTION fail_rma_fixture()") }
    }

    @Test
    fun `RMA order lock serializes reversal before or after physical disposition`() {
        for (ordering in WriterOrdering.entries) {
            val sku = "SKU-RMA-REVERSE-RACE-${UUID.randomUUID()}"
            val orderId = receivedOrder(sku, 1)
            val provider = jdbc.queryForObject("SELECT provider_order_id FROM mp_checkout_attempts WHERE order_id=?", String::class.java, orderId)!!
            val itemId = jdbc.queryForObject("SELECT ri.id FROM return_items ri JOIN returns r ON r.id=ri.return_id WHERE r.order_id=?", Long::class.java, orderId)!!
            val payload = """{"idempotencyKey":"${UUID.randomUUID()}","lines":[{"returnItemId":"$itemId","restockQuantity":1,"damagedQuantity":0,"rejectedQuantity":0}]}"""
            val before = available(sku)
            bindRemote(orderId, provider, "processed", "charged_back")
            notify(provider, "rma-reversal-race", "rma-reversal-race")
            jdbc.dataSource!!.connection.use { barrier ->
                val pool = Executors.newFixedThreadPool(2)
                barrier.autoCommit = false
                try {
                    val barrierPid = barrier.createStatement().use { it.executeQuery("SELECT pg_backend_pid()").use { rs -> check(rs.next()); rs.getInt(1) } }
                    barrier.prepareStatement("SELECT id FROM orders WHERE id=? FOR UPDATE").use { it.setLong(1, orderId); it.executeQuery().close() }
                    lateinit var reversal: java.util.concurrent.Future<Int>
                    lateinit var physical: java.util.concurrent.Future<org.springframework.http.ResponseEntity<String>>
                    val firstPid = if (ordering == WriterOrdering.PAYMENT_FIRST) {
                        reversal = pool.submit<Int> { worker.process() }
                        awaitOrderLockWaiter(barrierPid)
                    } else {
                        physical = pool.submit<org.springframework.http.ResponseEntity<String>> { disposition(orderId, payload) }
                        awaitOrderLockWaiter(barrierPid)
                    }
                    if (ordering == WriterOrdering.PAYMENT_FIRST) physical = pool.submit<org.springframework.http.ResponseEntity<String>> { disposition(orderId, payload) }
                    else reversal = pool.submit<Int> { worker.process() }
                    assertNotEquals(firstPid, awaitOrderLockWaiter(barrierPid, firstPid, firstPid))
                    barrier.commit()
                    assertEquals(1, reversal.get(20, TimeUnit.SECONDS))
                    val response = physical.get(20, TimeUnit.SECONDS)
                    val physicalFirst = ordering == WriterOrdering.FULFILLMENT_FIRST
                    assertEquals(if (physicalFirst) 200 else 409, response.statusCode.value(), response.body)
                    assertEquals(before + if (physicalFirst) 1 else 0, available(sku))
                    assertEquals(if (physicalFirst) 1 else 0, jdbc.queryForObject("SELECT count(*) FROM rma_disposition_commands c JOIN returns r ON r.id=c.return_id WHERE r.order_id=?", Int::class.java, orderId))
                } finally { barrier.rollback(); pool.shutdownNow(); assertTrue(pool.awaitTermination(5, TimeUnit.SECONDS)) }
            }
        }
    }

    @Test
    fun `RMA lost role and disabled capability cannot commit physical inspection`() {
        val sku = "SKU-RMA-AUTHORITY-${UUID.randomUUID()}"
        val orderId = receivedOrder(sku, 1)
        val actor = adminUserId()
        val lostRoleEmail = "admin-rma-lost-${UUID.randomUUID()}@example.com"
        val other = provisionAdmin(lostRoleEmail)
        jdbc.update("DELETE FROM user_roles WHERE user_id=(SELECT id FROM users WHERE email=?)", lostRoleEmail)
        val itemId = jdbc.queryForObject("SELECT ri.id FROM return_items ri JOIN returns r ON r.id=ri.return_id WHERE r.order_id=?", Long::class.java, orderId)!!
        val route = "/api/v1/user/orders/$orderId/return-disposition"
        val payload = """{"idempotencyKey":"${UUID.randomUUID()}","lines":[{"returnItemId":"$itemId","restockQuantity":1,"damagedQuantity":0,"rejectedQuantity":0}]}"""
        val before = available(sku)
        assertEquals(401, exchange(route, HttpMethod.POST, payload, other.cookie, other.csrf).statusCode.value())
        val version = jdbc.queryForObject("SELECT config_version FROM module_configurations WHERE module_code='MANUAL_FULFILLMENT'", Int::class.java)
        jdbc.query("SELECT capability_session_change_configuration(?,?,?,?,?,?::jsonb,?,?)", { _, _ -> }, actor, adminSessionId(actor), "MANUAL_FULFILLMENT", version, com.storecore.configuration.domain.CapabilityState.DISABLED.wire, jdbc.queryForObject("SELECT config::text FROM module_configurations WHERE module_code=?",String::class.java,"MANUAL_FULFILLMENT"), UUID.randomUUID(), "RMA authority fixture")
        try {
            assertEquals(409, disposition(orderId, payload).statusCode.value())
            assertEquals(before, available(sku))
            assertEquals(0, jdbc.queryForObject("SELECT count(*) FROM rma_disposition_commands c JOIN returns r ON r.id=c.return_id WHERE r.order_id=?", Int::class.java, orderId))
        } finally {
            val disabledVersion = jdbc.queryForObject("SELECT config_version FROM module_configurations WHERE module_code='MANUAL_FULFILLMENT'", Int::class.java)
            jdbc.query("SELECT capability_session_change_configuration(?,?,?,?,?,?::jsonb,?,?)", { _, _ -> }, actor, adminSessionId(actor), "MANUAL_FULFILLMENT", disabledVersion, com.storecore.configuration.domain.CapabilityState.ACTIVE.wire, jdbc.queryForObject("SELECT config::text FROM module_configurations WHERE module_code=?",String::class.java,"MANUAL_FULFILLMENT"), UUID.randomUUID(), "restore RMA authority fixture")
        }
    }

    @Test
    fun `RMA mutation linearizes before a concurrent role revocation while waiting for the order`() {
        val sku = "SKU-RMA-ROLE-RACE-${UUID.randomUUID()}"
        val orderId = receivedOrder(sku, 1)
        val email = "admin-rma-race-${UUID.randomUUID()}@example.com"
        val actor = provisionAdmin(email)
        val actorId = jdbc.queryForObject("SELECT id FROM users WHERE email=?", Long::class.java, email)!!
        val itemId = jdbc.queryForObject("SELECT ri.id FROM return_items ri JOIN returns r ON r.id=ri.return_id WHERE r.order_id=?", Long::class.java, orderId)!!
        val payload = """{"idempotencyKey":"${UUID.randomUUID()}","lines":[{"returnItemId":"$itemId","restockQuantity":1,"damagedQuantity":0,"rejectedQuantity":0}]}"""
        val before = available(sku)
        val pool = Executors.newFixedThreadPool(2)
        jdbc.dataSource!!.connection.use { barrier ->
            barrier.autoCommit = false
            try {
                val barrierPid = barrier.createStatement().use { it.executeQuery("SELECT pg_backend_pid()").use { rs -> check(rs.next()); rs.getInt(1) } }
                barrier.prepareStatement("SELECT id FROM orders WHERE id=? FOR UPDATE").use { it.setLong(1, orderId); it.executeQuery().close() }
                val mutation = pool.submit<org.springframework.http.ResponseEntity<String>> {
                    exchange("/api/v1/user/orders/$orderId/return-disposition", HttpMethod.POST, payload, actor.cookie, actor.csrf)
                }
                awaitOrderLockWaiter(barrierPid)
                val revocation = pool.submit<Int> { jdbc.update("DELETE FROM user_roles WHERE user_id=?", actorId) }
                Thread.sleep(200)
                assertTrue(!revocation.isDone, "role removal must wait behind the mutation's live-authority lock")
                barrier.commit()
                val response = mutation.get(20, TimeUnit.SECONDS)
                assertEquals(200, response.statusCode.value(), response.body)
                assertEquals(1, revocation.get(20, TimeUnit.SECONDS))
                assertEquals(before + 1, available(sku))
                assertEquals(1, jdbc.queryForObject("SELECT count(*) FROM rma_disposition_commands c JOIN returns r ON r.id=c.return_id WHERE r.order_id=?", Int::class.java, orderId))
                assertEquals(401, exchange("/api/v1/user/orders/$orderId/return-disposition", HttpMethod.POST, payload, actor.cookie, actor.csrf).statusCode.value())
            } finally { barrier.rollback(); pool.shutdownNow(); assertTrue(pool.awaitTermination(5, TimeUnit.SECONDS)) }
        }
    }

    private enum class StockWriterOrdering { ADJUSTMENT_FIRST, RESTOCK_FIRST }

    @Test
    fun `stock adjustment and RMA restock serialize on balance in either order`() {
        for (ordering in StockWriterOrdering.entries) {
            val sku="SKU-ADJUST-RMA-${UUID.randomUUID()}"
            val orderId=receivedOrder(sku,2)
            val adjustmentActor=provisionAdmin("stock-rma-${UUID.randomUUID()}@example.com")
            val variant=jdbc.queryForObject("SELECT id FROM product_variants WHERE sku=?",Long::class.java,sku)!!
            val item=jdbc.queryForObject("SELECT ri.id FROM return_items ri JOIN returns r ON r.id=ri.return_id WHERE r.order_id=?",Long::class.java,orderId)!!
            val before=available(sku)
            val adjustPayload="""{"commandId":"${UUID.randomUUID()}","quantityDelta":-1,"expected":{"available":$before,"reserved":0,"safety":0},"reason":"Count"}"""
            val rmaPayload="""{"idempotencyKey":"${UUID.randomUUID()}","lines":[{"returnItemId":"$item","restockQuantity":2,"damagedQuantity":0,"rejectedQuantity":0}]}"""
            val pool=Executors.newFixedThreadPool(2)
            jdbc.dataSource!!.connection.use { barrier ->
                barrier.autoCommit=false
                try {
                    val pid=barrier.createStatement().use { it.executeQuery("SELECT pg_backend_pid()").use { rs -> check(rs.next());rs.getInt(1) } }
                    barrier.prepareStatement("SELECT variant_id FROM inventory_balances WHERE variant_id=? FOR UPDATE").use { it.setLong(1,variant);it.executeQuery().close() }
                    fun awaitBalanceWaiter(exclude:Int=0):Int {
                        val deadline=System.nanoTime()+TimeUnit.SECONDS.toNanos(10)
                        while(System.nanoTime()<deadline) {
                            val waiting=jdbc.query("SELECT pid FROM pg_stat_activity WHERE pid<>? AND wait_event_type='Lock' AND (?=ANY(pg_blocking_pids(pid))) AND query LIKE '%inventory_balances%FOR UPDATE%'",{rs,_->rs.getInt(1)},exclude,pid).firstOrNull()
                            if(waiting!=null)return waiting
                            Thread.sleep(20)
                        }
                        throw AssertionError("stock writer did not queue on balance lock")
                    }
                    fun adjustment()=exchange("/api/v1/user/inventory/$variant/adjustments",HttpMethod.POST,adjustPayload,adjustmentActor.cookie,adjustmentActor.csrf)
                    fun restock()=exchange("/api/v1/user/orders/$orderId/return-disposition",HttpMethod.POST,rmaPayload,admin.cookie,admin.csrf)
                    val first=pool.submit<org.springframework.http.ResponseEntity<String>> { if(ordering==StockWriterOrdering.ADJUSTMENT_FIRST)adjustment() else restock() }
                    val firstPid=awaitBalanceWaiter()
                    val second=pool.submit<org.springframework.http.ResponseEntity<String>> { if(ordering==StockWriterOrdering.ADJUSTMENT_FIRST)restock() else adjustment() }
                    // The second may queue behind the first row waiter rather than directly behind the barrier.
                    val deadline=System.nanoTime()+TimeUnit.SECONDS.toNanos(10)
                    var queued=false
                    while(!queued && System.nanoTime()<deadline) {
                        queued=jdbc.queryForObject("SELECT EXISTS (SELECT 1 FROM pg_stat_activity WHERE pid<>? AND wait_event_type='Lock' AND (?=ANY(pg_blocking_pids(pid)) OR ?=ANY(pg_blocking_pids(pid))) AND query LIKE '%inventory_balances%FOR UPDATE%')",Boolean::class.java,firstPid,pid,firstPid)==true
                        if(!queued)Thread.sleep(20)
                    }
                    assertTrue(queued,"both writers must queue on the reviewed balance")
                    barrier.commit()
                    val firstResponse=first.get(20,TimeUnit.SECONDS)
                    assertEquals(200,firstResponse.statusCode.value(),firstResponse.body)
                    val secondResponse=second.get(20,TimeUnit.SECONDS)
                    assertEquals(if(ordering==StockWriterOrdering.ADJUSTMENT_FIRST)200 else 409,secondResponse.statusCode.value(),secondResponse.body)
                    val restockResponse=if(ordering==StockWriterOrdering.RESTOCK_FIRST)firstResponse else secondResponse
                    admin=admin.copy(csrf=restockResponse.headers.getFirst("X-CSRF-Token")!!)
                    assertEquals(before+if(ordering==StockWriterOrdering.ADJUSTMENT_FIRST)1 else 2,available(sku))
                    assertEquals(1,jdbc.queryForObject("SELECT count(*) FROM inventory_ledger WHERE variant_id=? AND event_type='RMA_RESTOCK'",Int::class.java,variant))
                } finally { barrier.rollback();pool.shutdownNow();assertTrue(pool.awaitTermination(5,TimeUnit.SECONDS)) }
            }
        }
    }

    private fun receivedOrder(sku: String, quantity: Int): Long {
        val orderId = checkoutWithQuantity(sku, quantity)
        val provider = "ORD-RMA-${UUID.randomUUID()}"
        bindRemote(orderId, provider)
        assertEquals(200, notify(provider, "rma-accredit", "rma-accredit").statusCode.value())
        assertEquals(1, worker.process())
        listOf(com.storecore.commerce.domain.ShipmentCommand.PACKED,com.storecore.commerce.domain.ShipmentCommand.SHIPPED,com.storecore.commerce.domain.ShipmentCommand.DELIVERED).forEach { assertEquals(200, command(orderId, "shipments", it.name).statusCode.value()) }
        assertEquals(200, command(orderId, "rma", com.storecore.commerce.domain.RmaCommand.RECEIVED.name).statusCode.value())
        return orderId
    }
    private fun available(sku: String) = jdbc.queryForObject("SELECT b.available_quantity FROM inventory_balances b JOIN product_variants v ON v.id=b.variant_id WHERE v.sku=?", Int::class.java, sku)!!
    private fun disposition(orderId: Long, payload: String): org.springframework.http.ResponseEntity<String> {
        val response = exchange("/api/v1/user/orders/$orderId/return-disposition", HttpMethod.POST, payload, admin.cookie, admin.csrf)
        response.headers.getFirst("X-CSRF-Token")?.let { admin = admin.copy(csrf = it) }
        return response
    }

    private fun awaitOrderLockWaiter(barrierPid: Int, firstWriterPid: Int = 0, excludePid: Int = 0): Int {
        val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10)
        while (System.nanoTime() < deadline) {
            val pids = jdbc.query(
                """SELECT pid FROM pg_stat_activity
                   WHERE datname=current_database() AND pid<>? AND wait_event_type='Lock'
                     AND query LIKE 'SELECT id FROM orders WHERE id=% FOR UPDATE%'
                     AND (? = ANY(pg_blocking_pids(pid)) OR ? = ANY(pg_blocking_pids(pid)))""",
                { rs, _ -> rs.getInt("pid") }, excludePid, barrierPid, firstWriterPid,
            )
            if (pids.size == 1) return pids.single()
            Thread.sleep(20)
        }
        error("Order-lock writer did not reach the controlled PostgreSQL barrier")
    }

    private fun assertClosedFulfillmentRejection(response: org.springframework.http.ResponseEntity<String>) {
        assertEquals(400, response.statusCode.value(), response.body)
        val envelope = com.fasterxml.jackson.module.kotlin.jacksonObjectMapper().readTree(response.body!!)
        assertEquals(com.storecore.commerce.application.FulfillmentRejected().message, envelope.path("errorCode").asText())
    }

    @Test fun `variant override reaches order payment snapshot and fake provider unchanged by later edit`() {
        val sku="SKU-OVERRIDE-${UUID.randomUUID()}"
        val orderId=checkoutWithQuantity(sku,2,BigDecimal("230.25"))
        assertEquals(BigDecimal("460.50"),jdbc.queryForObject("SELECT total FROM orders WHERE id=?",BigDecimal::class.java,orderId))
        assertEquals(BigDecimal("460.50"),jdbc.queryForObject("SELECT amount FROM payments WHERE order_id=?",BigDecimal::class.java,orderId))
        assertEquals(BigDecimal("230.25"),jdbc.queryForObject("SELECT effective_unit_price FROM order_items WHERE order_id=?",BigDecimal::class.java,orderId))
        assertEquals(BigDecimal("460.50"),Fakes.lastRequest.get()!!.amount)
        assertEquals(BigDecimal("460.50"),jdbc.queryForObject("SELECT amount FROM mp_checkout_attempts WHERE order_id=?",BigDecimal::class.java,orderId))
        jdbc.update("UPDATE product_variants SET base_price_override=999 WHERE sku=?",sku)
        assertEquals(BigDecimal("230.25"),jdbc.queryForObject("SELECT effective_unit_price FROM order_items WHERE order_id=?",BigDecimal::class.java,orderId))
        assertEquals(BigDecimal("460.50"),jdbc.queryForObject("SELECT amount FROM payments WHERE order_id=?",BigDecimal::class.java,orderId))
    }
    private fun checkout(sku: String): Long {
        return checkoutWithQuantity(sku, 1)
    }

    private fun checkoutWithQuantity(sku: String, quantity: Int, overrideAmount: BigDecimal? = null,mode:com.storecore.commerce.domain.DeliveryMode=com.storecore.commerce.domain.DeliveryMode.LOCAL_DELIVERY): Long {
        putProduct(sku, "Paid Item", available = 5)
        if(overrideAmount != null) jdbc.update("UPDATE product_variants SET base_price_override=? WHERE sku=?",overrideAmount,sku)
        customer = addAddress(customer)
        val added = exchange("/api/v1/customer/cart/items", HttpMethod.PUT, """{"sku":"$sku","quantity":$quantity}""", customer.cookie, customer.csrf)
        assertEquals(200, added.statusCode.value(), added.body)
        customer = customer.copy(csrf = requireNotNull(added.headers.getFirst("X-CSRF-Token")) { "cart mutation must rotate CSRF" })
        val version=jdbc.queryForObject("SELECT config_version FROM module_configurations WHERE module_code='MANUAL_FULFILLMENT'",Int::class.java)!!
        val addressPart=if(mode.requiresAddress) "\"addressId\":\"${customer.addressId}\"," else ""
        val checkout = exchange("/api/v1/customer/checkout", HttpMethod.POST, """{"idempotencyKey":"${UUID.randomUUID()}",${addressPart}"currency":"ARS","deliveryMode":"${mode.name}","deliveryConfigurationVersion":$version}""", customer.cookie, customer.csrf)
        assertEquals(200, checkout.statusCode.value(), checkout.body)
        customer = customer.copy(csrf = requireNotNull(checkout.headers.getFirst("X-CSRF-Token")) { "checkout must rotate CSRF" })
        return Regex(""""orderId"\s*:\s*"(\d+)"""").find(checkout.body!!)!!.groupValues[1].toLong()
    }

    private fun bindRemote(
        orderId: Long,
        providerOrderId: String,
        status: String = "processed",
        detail: String = "accredited",
        paid: BigDecimal? = null,
        currency: PaymentCurrency = PaymentCurrency.ARS,
    ) {
        val amount = jdbc.queryForObject("SELECT total FROM orders WHERE id=?", BigDecimal::class.java, orderId)!!
        val paidAmount = paid ?: amount
        val existing = jdbc.query(
            "SELECT id,external_reference,provider_order_id FROM mp_checkout_attempts WHERE order_id=? ORDER BY attempt_no DESC LIMIT 1",
            { rs, _ -> Triple(rs.getLong(1), rs.getString(2), rs.getString(3)) },
            orderId,
        ).firstOrNull()
        val reference = if (existing == null || existing.third.isNullOrBlank() || existing.third != providerOrderId) {
            Fakes.createResult.set(
                CreationObservation.VerifiedSuccess(providerOrderId, "https://www.mercadopago.com.ar/checkout/$providerOrderId"),
            )
            try {
                val attemptId = if (existing != null && existing.third.isNullOrBlank()) {
                    // Fixture: a timed-out create is retried from CREATED; postAndBind no longer posts from RECOVERY_REQUIRED.
                    jdbc.update("UPDATE mp_checkout_attempts SET state='CREATED',error_sanitized=NULL WHERE id=? AND provider_order_id IS NULL AND state='RECOVERY_REQUIRED'", existing.first)
                    existing.first
                } else attempts.prepare(orderId, UUID.randomUUID())
                val bound = attempts.postAndBind(attemptId)
                assertEquals("READY_FOR_REDIRECT", bound["state"], bound.toString())
                jdbc.queryForObject("SELECT external_reference FROM mp_checkout_attempts WHERE id=?", String::class.java, attemptId)!!
            } finally {
                Fakes.createResult.set(null)
            }
        } else {
            existing.second
        }
        Fakes.orders[providerOrderId] = OfficialOrderResource(
            providerOrderId = providerOrderId,
            externalReference = reference,
            merchantId = "user-1",
            applicationId = "app-1",
            totalAmount = amount,
            paidAmount = paidAmount,
            paidAmountEvidence = OfficialPaidAmount.Explicit(paidAmount),
            currency = currency,
            status = status,
            statusDetail = detail,
            transactions = listOf(OfficialOrderTransaction(providerOrderId + "-pay", status, detail, paidAmount, "account_money")),
        )
    }

    private fun notify(
        providerOrderId: String,
        eventId: String,
        requestId: String,
        topic: String = "order",
        bodyDataId: String = providerOrderId,
        signature: String = "VALID",
    ) = exchange(
        "/api/v1/payments/mercadopago/orders/notifications?data.id=$providerOrderId&type=$topic",
        HttpMethod.POST,
        """{"id":"$eventId","type":"$topic","action":"order.processed","user_id":"user-1","application_id":"app-1","data":{"id":"$bodyDataId"}}""",
        headers = mapOf("x-signature" to signature, "x-request-id" to requestId),
    )

    private fun candidate(id: String, reference: String) = RemoteOrderCandidate(
        id, reference, "user-1", "app-1", BigDecimal("100.00"), PaymentCurrency.ARS,
    )

    private fun putProduct(sku: String, name: String, available: Int) {
        val body = """{"sku":"$sku","name":"$name","description":"$name","brand":"Casa","category":"Luz","images":[],"variants":[{"sku":"$sku","name":"$name","availableQuantity":$available}],"price":{"base":100,"effective":100,"priceVersion":"v1"},"active":true}"""
        val saved = exchange("/api/v1/user/catalog/products/$sku", HttpMethod.PUT, body, admin.cookie, admin.csrf)
        assertEquals(200, saved.statusCode.value(), saved.body)
        admin = admin.copy(csrf = saved.headers.getFirst("X-CSRF-Token")!!)
        jdbc.update("INSERT INTO inventory_balances(variant_id,available_quantity,safety_stock) SELECT id,?,0 FROM product_variants WHERE sku=? ON CONFLICT (variant_id) DO UPDATE SET available_quantity=excluded.available_quantity,updated_at=now()", available, sku)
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

    private fun provisionAdmin(email: String): Session {
        val hash = passwords.hash("a-very-long-password".toCharArray())
        val userId = jdbc.queryForObject("INSERT INTO users(email,password_hash,first_name,last_name) VALUES(?,?, 'Admin','User') RETURNING id", Long::class.java, email, hash)
        jdbc.update("INSERT INTO user_roles(user_id,role_id) SELECT ?, id FROM roles WHERE code='ADMIN'", userId)
        val login = exchange("/api/v1/internal/auth/login", HttpMethod.POST, """{"email":"$email","password":"a-very-long-password"}""")
        return Session(login.headers.getFirst(HttpHeaders.SET_COOKIE)!!.substringBefore(';'), login.headers.getFirst("X-CSRF-Token")!!)
    }

    private fun registerCustomer(email: String): Session {
        val registered = exchange("/api/v1/customer/auth/register", HttpMethod.POST, """{"email":"$email","password":"a-very-long-password","firstName":"Person","lastName":"One"}""")
        return Session(registered.headers.getFirst(HttpHeaders.SET_COOKIE)!!.substringBefore(';'), registered.headers.getFirst("X-CSRF-Token")!!)
    }

    private fun addAddress(session: Session): Session {
        val customerId = jdbc.queryForObject("SELECT id FROM customers ORDER BY id DESC LIMIT 1", Long::class.java)!!
        val addressId = jdbc.query(
            "SELECT id FROM customer_addresses WHERE customer_id=? AND is_default=TRUE ORDER BY id LIMIT 1",
            { rs, _ -> rs.getLong("id") },
            customerId,
        ).firstOrNull() ?: jdbc.queryForObject(
            "INSERT INTO customer_addresses(customer_id,street,number,city,province,postal_code,is_default) VALUES (?,'Main','1','City','Province','1000',TRUE) RETURNING id",
            Long::class.java,
            customerId,
        )!!
        return session.copy(addressId = addressId.toString())
    }

    private fun adminUserId() = jdbc.queryForObject("SELECT id FROM users WHERE email LIKE 'admin-%' ORDER BY id DESC LIMIT 1", Long::class.java)!!

    private fun configureDeliveryFixture(cost:String="0.00") {
        val version=jdbc.queryForObject("SELECT config_version FROM module_configurations WHERE module_code='MANUAL_FULFILLMENT'",Int::class.java)!!
        val response=exchange("/api/v1/user/capabilities/MANUAL_FULFILLMENT/policy",HttpMethod.PUT,"""{"expectedConfigVersion":$version,"reason":"Explicit checkout fixture","correlationId":"${UUID.randomUUID()}","pickup":{"enabled":true,"label":"Collect","cost":"0.00","minDays":0,"maxDays":1,"destination":"Store A","instructions":"Bring reference"},"localDelivery":{"enabled":true,"label":"Test local delivery ${UUID.randomUUID()}","cost":"$cost","minDays":1,"maxDays":2}}""",admin.cookie,admin.csrf)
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

    private fun exchange(
        path: String,
        method: HttpMethod,
        body: String?,
        cookie: String? = null,
        csrf: String? = null,
        headers: Map<String, String> = emptyMap(),
    ) = http.exchange(
        URI("http://localhost:$port$path"),
        method,
        HttpEntity(
            deliveryFixtureBody(path,body,cookie),
            HttpHeaders().apply {
                contentType = MediaType.APPLICATION_JSON
                set(HttpHeaders.ORIGIN, "http://localhost:4200")
                cookie?.let { set(HttpHeaders.COOKIE, it) }
                csrf?.let { set("X-CSRF-Token", it) }
                headers.forEach { (key, value) -> set(key, value) }
            },
        ),
        String::class.java,
    )

    private data class Session(val cookie: String, val csrf: String, val addressId: String = "")

    @TestConfiguration
    open class Fakes {
        @Bean
        @Primary
        open fun signatures(): OfficialWebhookSignaturePort = object : OfficialWebhookSignaturePort {
            override fun configured() = true
            override fun validate(xSignature: String?, xRequestId: String?, queryDataId: String?) =
                if (xSignature == "VALID" && !xRequestId.isNullOrBlank() && !queryDataId.isNullOrBlank()) {
                    WebhookSignatureDecision.Accepted
                } else {
                    WebhookSignatureDecision.Rejected("INVALID")
                }
        }

        @Bean
        @Primary
        open fun officialOrders(dataSource: DataSource): Lane = Lane(dataSource)

        @Bean
        @Primary
        open fun checkpoints(): CheckoutAttemptCheckpoints = object : CheckoutAttemptCheckpoints {
            override fun reached(point: CheckoutAttemptCheckpoint) {
                activeCheckpoints.get()?.reached(point)
            }
        }

        class Lane(private val dataSource: DataSource) : OfficialOrderQueryPort, OfficialOrderCommandPort {
            override fun configured() = true
            override fun getByProviderOrderId(providerOrderId: String) = orders[providerOrderId]
            override fun create(request: OfficialOrderCreateRequest): CreationObservation {
                lastRequest.set(request)
                createRequests += request
                transactionActiveAtCreate.set(TransactionSynchronizationManager.isActualTransactionActive())
                durableAttemptVisibleAtCreate.set(dataSource.connection.use { connection ->
                    connection.prepareStatement(
                        "SELECT COUNT(*) FROM mp_checkout_attempts a JOIN orders o ON o.id=a.order_id WHERE a.external_reference=? AND a.state='POSTING'",
                    ).use { statement ->
                        statement.setString(1, request.externalReference)
                        statement.executeQuery().use { result -> result.next() && result.getInt(1) == 1 }
                    }
                })
                if (throwOnCreate.get()) throw IllegalStateException("simulated crash after remote acceptance window")
                createHandler.get()?.let { return it(request) }
                return createResult.get() ?: CreationObservation.Timeout
            }
            override fun search(query: OfficialOrderSearchQuery): com.storecore.commerce.application.port.output.OfficialOrderSearchResult {
                searchRequests += query
                searchHandler.get()?.let { return it(query) }
                return searchResult.get()
            }
        }

        companion object {
            val lastRequest = AtomicReference<OfficialOrderCreateRequest?>(null)
            val createRequests = CopyOnWriteArrayList<OfficialOrderCreateRequest>()
            val throwOnCreate = AtomicBoolean(false)
            val transactionActiveAtCreate = AtomicReference<Boolean?>(null)
            val durableAttemptVisibleAtCreate = AtomicReference<Boolean?>(null)
            val createHandler = AtomicReference<((OfficialOrderCreateRequest) -> CreationObservation)?>(null)
            val orders = ConcurrentHashMap<String, OfficialOrderResource>()
            val createResult = AtomicReference<CreationObservation?>(null)
            val searchResult = AtomicReference(OfficialOrderSearchResult(emptyList(), 1, true))
            val searchRequests = CopyOnWriteArrayList<OfficialOrderSearchQuery>()
            val searchHandler = AtomicReference<((OfficialOrderSearchQuery) -> com.storecore.commerce.application.port.output.OfficialOrderSearchResult)?>(null)
            val activeCheckpoints = AtomicReference<CheckoutAttemptCheckpoints?>(null)
        }
    }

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
