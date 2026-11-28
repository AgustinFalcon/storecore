package com.storecore.loyalty.infrastructure
import com.fasterxml.jackson.core.JsonParser
import com.fasterxml.jackson.databind.DeserializationFeature
import com.fasterxml.jackson.databind.ObjectMapper
import com.storecore.loyalty.domain.AppendPriceProfile
import org.springframework.http.MediaType
import java.io.InputStream

class InvalidPriceProfileRequest : RuntimeException()
class PriceProfileUnsupportedMedia : RuntimeException()
class PriceProfileNotFound : RuntimeException()
class PriceProfileCorrupt : RuntimeException()
class PriceProfileCollision : RuntimeException()

class PriceProfileHttpTranslator {
 private val mapper=ObjectMapper().enable(JsonParser.Feature.STRICT_DUPLICATE_DETECTION).enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS)
 fun translate(contentType:String?,input:InputStream): AppendPriceProfile {
  val media=runCatching { MediaType.parseMediaType(contentType ?: "") }.getOrNull() ?: throw PriceProfileUnsupportedMedia()
  if(!media.type.equals("application",true) || !media.subtype.equals("json",true) || (media.charset != null && media.charset != Charsets.UTF_8)) throw PriceProfileUnsupportedMedia()
  val bytes=input.readNBytes(8193);if(bytes.size>8192) throw InvalidPriceProfileRequest()
  val text=bytes.toString(Charsets.UTF_8);if(!text.toByteArray(Charsets.UTF_8).contentEquals(bytes)) throw InvalidPriceProfileRequest()
  val node=runCatching { mapper.readTree(text) }.getOrNull() ?: throw InvalidPriceProfileRequest()
  val fields=listOf("expectedProfileRevision","currency","grossUnitMinor","merchandiseExcludingTaxUnitMinor","excludedTaxUnitMinor","classification","evidenceKind","sourceReference")
  if(!node.isObject || node.fieldNames().asSequence().toSet()!=fields.toSet() || fields.any { !node[it].isTextual }) throw InvalidPriceProfileRequest()
  val values=fields.map { node[it].textValue() }
  return AppendPriceProfile.fromWire(values[0],values[1],values[2],values[3],values[4],values[5],values[6],values[7]) ?: throw InvalidPriceProfileRequest()
 }
}
