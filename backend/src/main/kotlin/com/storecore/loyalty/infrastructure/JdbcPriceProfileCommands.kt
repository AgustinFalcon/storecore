package com.storecore.loyalty.infrastructure

import com.fasterxml.jackson.databind.JsonNode
import com.fasterxml.jackson.databind.ObjectMapper
import com.storecore.identity.domain.InternalUserPrincipal
import com.storecore.loyalty.domain.*
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.stereotype.Service
import org.springframework.transaction.support.TransactionTemplate
import java.sql.SQLException
import java.time.Instant
import java.util.UUID

/** No exception is generalized to a committed business rejection. Only returned evidence commits. */
@Service
@ConditionalOnProperty(name=["storecore.identity.enabled"],havingValue="true",matchIfMissing=true)
class JdbcPriceProfileCommands(private val jdbc:JdbcTemplate,private val transactions:TransactionTemplate,private val mapper:ObjectMapper) {
 fun append(actor:InternalUserPrincipal,id:UUID,variant:Long,command:AppendPriceProfile): PriceProfileCommandResult = sql {
  val raw=jdbc.queryForObject("SELECT public.loyalty_append_price_profile(?,?,?,?,?,?,?,?,?,?,?,?)::text",String::class.java,
   actor.userId,actor.sessionId,id,variant,command.hash(variant).value,command.expectedRevision.value,
   command.gross.value,command.merchandise.value,command.excludedTax.value,command.classification.wire,command.evidenceKind.wire,command.sourceReference)
  decode(raw,id,actor.userId)
 }
 fun read(actor:InternalUserPrincipal,id:UUID): PriceProfileCommandResult = transactions.execute { sql {
  decode(jdbc.queryForObject("SELECT public.loyalty_read_price_profile_command(?,?,?)::text",String::class.java,actor.userId,actor.sessionId,id),id,actor.userId)
 } } ?: throw PriceProfileCorrupt()
 private fun <T> sql(block:()->T):T = try { block() } catch(e:org.springframework.dao.DataAccessException) {
  val messages=generateSequence(e as Throwable?) { it.cause }.filterIsInstance<SQLException>().map { it.message.orEmpty() }.toList()
  when {
   messages.any { it.contains("LOYALTY_COMMAND_COLLISION") } -> throw PriceProfileCollision()
   messages.any { it.contains("PRICE_PROFILE_NOT_FOUND") } -> throw PriceProfileNotFound()
   messages.any { it.contains("PRICE_PROFILE_CORRUPT") } -> throw PriceProfileCorrupt()
   else -> throw e
  }
 }
 private fun decode(raw:String?,id:UUID,actor:Long):PriceProfileCommandResult {
  if(raw==null) throw PriceProfileNotFound()
  try {
   val n=mapper.readTree(raw)
   exact(n,"commandId","realm","actorId","operation","aggregateType","aggregateId","outcome","originalHttpStatus","before","after","recordedAt")
   check(text(n,"commandId")==id.toString() && text(n,"actorId")==actor.toString())
   check(LoyaltyRealm.fromWire(text(n,"realm"))==LoyaltyRealm.USER)
   check(LoyaltyCommandOperation.fromWire(text(n,"operation"))==LoyaltyCommandOperation.APPEND_PRICE_PROFILE)
   check(LoyaltyAggregateType.fromWire(text(n,"aggregateType"))==LoyaltyAggregateType.CATALOG_VARIANT)
   val variant=number(n,"aggregateId",true);val outcome=LoyaltyOutcome.fromWire(text(n,"outcome"))
   check(outcome in setOf(LoyaltyOutcome.APPLIED,LoyaltyOutcome.REVISION_CONFLICT,LoyaltyOutcome.REVISION_EXHAUSTED,LoyaltyOutcome.CART_CHANGED))
   val status=LoyaltyReceiptStatus.fromWire(text(n,"originalHttpStatus").toIntOrNull());check(status.accepts(outcome))
   val at=instant(text(n,"recordedAt"))
   val before=snapshot(n["before"],variant,at);val after=snapshot(n["after"],variant,at)
   if(outcome==LoyaltyOutcome.APPLIED) {
    check(before<Long.MAX_VALUE && after==before+1)
    check(text(n["after"]["profile"],"authorizingCommandId")==id.toString())
   } else check(n["before"]==n["after"])
   return PriceProfileCommandResult(status,n)
  } catch(e:Exception) { if(e is PriceProfileNotFound) throw e; throw PriceProfileCorrupt() }
 }
 private fun snapshot(n:JsonNode,variant:Long,at:Instant):Long {
  exact(n,"schemaVersion","snapshotType","variantId","headRevision","profile")
  check(n["schemaVersion"].isIntegralNumber && n["schemaVersion"].asText()=="2" && text(n,"snapshotType")=="PRICE_PROFILE_COMMAND")
  check(number(n,"variantId",true)==variant);val revision=number(n,"headRevision")
  val p=n["profile"];if(p.isNull) { check(revision==0L);return revision }
  exact(p,"profileId","variantId","revision","currency","grossUnitMinor","merchandiseExcludingTaxUnitMinor","excludedTaxUnitMinor","classification","evidenceKind","sourceReference","authorizingCommandId","recordedAt")
  number(p,"profileId",true);check(number(p,"variantId",true)==variant && number(p,"revision",true)==revision)
  check(AppendPriceProfile.fromWire("0",text(p,"currency"),text(p,"grossUnitMinor"),text(p,"merchandiseExcludingTaxUnitMinor"),text(p,"excludedTaxUnitMinor"),text(p,"classification"),text(p,"evidenceKind"),text(p,"sourceReference"))!=null)
  check(text(p,"sourceReference")==text(p,"sourceReference").trim(' '))
  PriceProfileIds.uuid(text(p,"authorizingCommandId"));check(instant(text(p,"recordedAt"))<=at)
  return revision
 }
 private fun exact(n:JsonNode,vararg fields:String) { check(n.isObject && n.fieldNames().asSequence().toSet()==fields.toSet()) }
 private fun text(n:JsonNode,field:String):String=n[field]?.takeIf { it.isTextual }?.textValue() ?: error("invalid text")
 private fun number(n:JsonNode,field:String,positive:Boolean=false):Long {
  val value=LoyaltyEvidenceRevision.fromWire(text(n,field))?.value ?: error("invalid decimal");check(!positive || value>0);return value
 }
 private fun instant(raw:String)=Instant.parse(raw).also { check(it.nano==0 && it.toString()==raw) }
}
data class PriceProfileCommandResult(val status:LoyaltyReceiptStatus,val receipt:JsonNode)
object PriceProfileIds {
 fun uuid(raw:String):UUID=runCatching { UUID.fromString(raw) }.getOrNull()?.takeIf { it!=UUID(0,0) && it.toString()==raw } ?: throw InvalidPriceProfileRequest()
 fun variant(raw:String):Long=LoyaltyEvidenceRevision.fromWire(raw)?.value?.takeIf { it>0 } ?: throw InvalidPriceProfileRequest()
}
