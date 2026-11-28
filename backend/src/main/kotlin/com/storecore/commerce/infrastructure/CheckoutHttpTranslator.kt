package com.storecore.commerce.infrastructure

import com.fasterxml.jackson.core.JsonParser
import com.fasterxml.jackson.databind.DeserializationFeature
import com.fasterxml.jackson.databind.JsonNode
import com.fasterxml.jackson.databind.ObjectMapper
import com.storecore.commerce.domain.DeliveryMode
import com.storecore.commerce.domain.PaymentCurrency
import com.storecore.loyalty.domain.CartFingerprint
import com.storecore.loyalty.domain.CheckoutLoyaltySelection
import org.springframework.http.MediaType
import java.io.InputStream
import java.time.Instant
import java.util.UUID

internal class InvalidCheckoutRequest : RuntimeException()
internal class CheckoutUnsupportedMedia : RuntimeException()

internal data class TranslatedCheckoutRequest(
    val idempotencyKey: UUID, val addressId: Long?, val currency: PaymentCurrency,
    val deliveryMode: DeliveryMode, val deliveryConfigurationVersion: Int,
    val cartFingerprint: CartFingerprint, val addressRevision: Instant?, val loyaltySelection: CheckoutLoyaltySelection,
)

/** Reads at most 8193 bytes even for chunked requests; transport values enter the domain once. */
internal class CheckoutHttpTranslator {
    private val json = ObjectMapper().enable(JsonParser.Feature.STRICT_DUPLICATE_DETECTION)
        .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS)

    fun translate(contentType: String?, input: InputStream): TranslatedCheckoutRequest {
        val media = runCatching { MediaType.parseMediaType(contentType ?: "") }.getOrNull() ?: throw CheckoutUnsupportedMedia()
        if (!media.type.equals("application", true) || !media.subtype.equals("json", true) ||
            (media.charset != null && media.charset != Charsets.UTF_8)) throw CheckoutUnsupportedMedia()
        val raw = input.readNBytes(8193)
        if (raw.size > 8192) throw InvalidCheckoutRequest()
        val text = raw.toString(Charsets.UTF_8)
        if (!text.toByteArray(Charsets.UTF_8).contentEquals(raw)) throw InvalidCheckoutRequest()
        val root = runCatching { json.readTree(text) }.getOrNull() ?: throw InvalidCheckoutRequest()
        exact(root, setOf("idempotencyKey", "addressId", "currency", "deliveryMode", "deliveryConfigurationVersion",
            "cartRevision", "addressRevision", "loyaltyReservation"))
        val currency = PaymentCurrency.fromWire(text(root, "currency"))
        val mode = DeliveryMode.fromWire(text(root, "deliveryMode"))
        if (currency != PaymentCurrency.ARS) throw com.storecore.commerce.application.CommerceValidation("UNSUPPORTED_CURRENCY")
        if (mode == DeliveryMode.UNKNOWN) throw InvalidCheckoutRequest()
        val version = root["deliveryConfigurationVersion"].takeIf { it.isIntegralNumber && it.canConvertToInt() }
            ?.intValue()?.takeIf { it > 0 } ?: throw InvalidCheckoutRequest()
        val address = if (root["addressId"].isNull) null else text(root, "addressId").let {
            if (!it.matches(Regex("[1-9][0-9]*"))) throw InvalidCheckoutRequest()
            it.toLongOrNull() ?: throw InvalidCheckoutRequest()
        }
        val addressRevision = if (root["addressRevision"].isNull) null else text(root, "addressRevision").let { value ->
            runCatching { Instant.parse(value) }.getOrNull()?.takeIf { it.toString() == value } ?: throw InvalidCheckoutRequest()
        }
        if (mode.requiresAddress != (address != null && addressRevision != null) ||
            (!mode.requiresAddress && (address != null || addressRevision != null))) throw InvalidCheckoutRequest()
        return TranslatedCheckoutRequest(uuid(text(root, "idempotencyKey")), address, currency, mode, version,
            CartFingerprint.fromWire(text(root, "cartRevision")) ?: throw InvalidCheckoutRequest(), addressRevision, selection(root["loyaltyReservation"]))
    }

    private fun selection(node: JsonNode): CheckoutLoyaltySelection {
        if (node.isNull) return CheckoutLoyaltySelection.None
        exact(node, setOf("reservationId", "expectedReservationRevision"))
        val selection = CheckoutLoyaltySelection.fromWire(true, text(node, "reservationId"), text(node, "expectedReservationRevision"))
        if (selection == CheckoutLoyaltySelection.Unknown) throw InvalidCheckoutRequest()
        return selection
    }
    private fun exact(node: JsonNode, fields: Set<String>) {
        if (!node.isObject || node.fieldNames().asSequence().toSet() != fields) throw InvalidCheckoutRequest()
    }
    private fun text(node: JsonNode, field: String): String = node[field]?.takeIf { it.isTextual }?.textValue() ?: throw InvalidCheckoutRequest()
    private fun uuid(raw: String): UUID = runCatching { UUID.fromString(raw) }.getOrNull()
        ?.takeIf { it != UUID(0, 0) && it.toString() == raw } ?: throw InvalidCheckoutRequest()
}
