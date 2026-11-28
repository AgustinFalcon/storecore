package com.storecore.loyalty.infrastructure

import com.fasterxml.jackson.core.JsonParser
import com.fasterxml.jackson.databind.DeserializationFeature
import com.fasterxml.jackson.databind.JsonNode
import com.fasterxml.jackson.databind.ObjectMapper
import com.storecore.loyalty.application.CustomerLoyaltyQuoteRequest
import com.storecore.loyalty.application.CustomerLoyaltyCancelRequest
import com.storecore.loyalty.application.CustomerLoyaltyWireOperation
import com.storecore.loyalty.domain.*
import org.springframework.http.MediaType
import org.springframework.util.MultiValueMap
import java.io.InputStream
import java.util.UUID

internal class InvalidCustomerLoyaltyRequest : RuntimeException()
internal class CustomerLoyaltyUnsupportedMedia : RuntimeException()
internal class CustomerLoyaltyUnavailable : RuntimeException()

internal data class CustomerLoyaltyPage(val page: Int, val size: Int) {
    val offset: Long get() = page.toLong() * size
}

internal class CustomerLoyaltyHttpTranslator {
    private val mapper = ObjectMapper().enable(JsonParser.Feature.STRICT_DUPLICATE_DETECTION)
        .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS)
    fun uuid(raw: String?): UUID = runCatching { UUID.fromString(raw) }.getOrNull()
        ?.takeIf { it != UUID(0,0) && it.toString() == raw } ?: throw InvalidCustomerLoyaltyRequest()
    fun quote(key: String?, contentType: String?, input: InputStream): CustomerLoyaltyQuoteRequest {
        val node = parse(contentType,input)
        exact(node,setOf("cartFingerprint","expectedWalletRevision","points"))
        return CustomerLoyaltyQuoteRequest(uuid(key),CartFingerprint.fromWire(text(node,"cartFingerprint")) ?: throw InvalidCustomerLoyaltyRequest(),
            LoyaltyRevision.fromWire(text(node,"expectedWalletRevision")) ?: throw InvalidCustomerLoyaltyRequest(),
            LoyaltyPoints.fromWire(text(node,"points"))?.takeIf { it.value > 0 } ?: throw InvalidCustomerLoyaltyRequest())
    }
    fun cancel(id: String, key: String?, contentType: String?, input: InputStream): CustomerLoyaltyCancelRequest {
        val node = parse(contentType,input)
        exact(node,setOf("operation","expectedReservationRevision"))
        if (CustomerLoyaltyWireOperation.fromWire(text(node,"operation")) != CustomerLoyaltyWireOperation.CANCEL) throw InvalidCustomerLoyaltyRequest()
        return CustomerLoyaltyCancelRequest(uuid(key),uuid(id),LoyaltyRevision.fromWire(text(node,"expectedReservationRevision")) ?: throw InvalidCustomerLoyaltyRequest())
    }
    fun paging(params: MultiValueMap<String,String>): CustomerLoyaltyPage {
        if(params.keys.any { it !in setOf("page","size") } || params.values.any { it.size != 1 }) throw InvalidCustomerLoyaltyRequest()
        fun integer(name: String, default: Int): Int = params.getFirst(name)?.let {
            if(!it.matches(Regex("0|[1-9][0-9]*"))) throw InvalidCustomerLoyaltyRequest()
            it.toIntOrNull() ?: throw InvalidCustomerLoyaltyRequest()
        } ?: default
        val page=integer("page",0); val size=integer("size",25)
        if(size !in 1..100) throw InvalidCustomerLoyaltyRequest()
        return CustomerLoyaltyPage(page,size)
    }
    private fun parse(contentType: String?, input: InputStream): JsonNode {
        val media=runCatching { MediaType.parseMediaType(contentType ?: "") }.getOrNull() ?: throw CustomerLoyaltyUnsupportedMedia()
        if(!media.type.equals("application",true) || !media.subtype.equals("json",true) || media.charset!=null && media.charset!=Charsets.UTF_8) throw CustomerLoyaltyUnsupportedMedia()
        val raw=input.readNBytes(8193)
        if(raw.size>8192) throw InvalidCustomerLoyaltyRequest()
        val value=raw.toString(Charsets.UTF_8)
        if(!value.toByteArray(Charsets.UTF_8).contentEquals(raw)) throw InvalidCustomerLoyaltyRequest()
        return runCatching { mapper.readTree(value) }.getOrNull() ?: throw InvalidCustomerLoyaltyRequest()
    }
    private fun exact(node: JsonNode, fields: Set<String>) { if(!node.isObject || node.fieldNames().asSequence().toSet()!=fields) throw InvalidCustomerLoyaltyRequest() }
    private fun text(node: JsonNode,key: String)=node[key]?.takeIf { it.isTextual }?.textValue() ?: throw InvalidCustomerLoyaltyRequest()
}
