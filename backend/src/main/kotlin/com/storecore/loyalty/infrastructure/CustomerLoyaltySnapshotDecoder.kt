package com.storecore.loyalty.infrastructure

import com.fasterxml.jackson.core.JsonParser
import com.fasterxml.jackson.databind.DeserializationFeature
import com.fasterxml.jackson.databind.JsonNode
import com.fasterxml.jackson.databind.ObjectMapper
import com.storecore.loyalty.application.*
import com.storecore.loyalty.domain.*
import java.time.Instant
import java.util.UUID

internal data class CustomerLoyaltyWalletDto(val walletId: String,val revision: String,val policyVersion: String,
    val availablePoints: String,val heldPoints: String,val recoveryPendingPoints: String,val nextExpiryAt: String?,val nextExpiryPoints: String)
internal data class CustomerLoyaltyCapDto(val availablePoints: String,val merchandisePoints: String,val tenPercentPoints: String,val policyLimitPoints: String,val maximumPoints: String)
internal data class CustomerLoyaltyQuoteDto(val snapshotRevision: String,val quoteHash: String,val currency: String,val walletRevisionBefore: String,val walletRevisionAfter: String,
    val eligiblePreRedemptionMinor: String,val selectedPoints: String,val monetaryDiscountMinor: String,val cap: CustomerLoyaltyCapDto)
internal sealed interface CustomerCartIdentityDto
internal data class FingerprintCartIdentityDto(val cartFingerprint: String): CustomerCartIdentityDto { val kind=CustomerCartIdentityKind.FINGERPRINT.name }
internal data class LegacyCartIdentityDto(val cartRevision: String): CustomerCartIdentityDto { val kind=CustomerCartIdentityKind.LEGACY_REVISION.name }
internal data class CustomerLoyaltyReservationDto(val reservationId: String,val revision: String,val state: String,val policyVersion: String,val points: String,
    val createdAt: String,val expiresAt: String,val cartIdentity: CustomerCartIdentityDto,val quote: CustomerLoyaltyQuoteDto?)
internal sealed interface CustomerLoyaltySnapshotDto
internal data class CustomerReservationCommandSnapshotDto(val wallet: CustomerLoyaltyWalletDto,val reservation: CustomerLoyaltyReservationDto?): CustomerLoyaltySnapshotDto {
    val schemaVersion=2; val snapshotType=CustomerLoyaltySnapshotKind.CUSTOMER_RESERVATION_COMMAND.name
}
internal data class LegacyWalletCommandSnapshotDto(val walletId: String,val revision: String,val policyVersion: String,val at: String,val createdReservationId: String?): CustomerLoyaltySnapshotDto {
    val schemaVersion=1; val snapshotType=CustomerLoyaltySnapshotKind.LEGACY_WALLET_COMMAND.name
}
internal data class LegacyReservationCommandSnapshotDto(val reservationId: String,val walletId: String,val walletRevision: String,val revision: String,val state: String,
    val policyVersion: String,val points: String,val createdAt: String,val expiresAt: String,val at: String,val cartIdentity: LegacyCartIdentityDto): CustomerLoyaltySnapshotDto {
    val schemaVersion=1; val snapshotType=CustomerLoyaltySnapshotKind.LEGACY_RESERVATION_COMMAND.name
}
internal data class CustomerLoyaltyReceiptDto(val commandId: String,val realm: String,val actorId: String,val operation: String,val aggregateType: String,val aggregateId: String,
    val outcome: String,val originalHttpStatus: String,val before: CustomerLoyaltySnapshotDto,val after: CustomerLoyaltySnapshotDto,val recordedAt: String)
internal data class CustomerLoyaltyStoredReceipt(val commandId: String,val realm: String,val actorId: String,val operation: String,val aggregateType: String,val aggregateId: String,
    val outcome: String,val status: Int,val before: String,val after: String,val recordedAt: Instant,val resultReservationId: String?,val hasCommandResult: Boolean=true)

/** Persisted schema is translated once. Historical evidence is validated before redaction. */
internal class CustomerLoyaltySnapshotDecoder {
    private val json=ObjectMapper().enable(JsonParser.Feature.STRICT_DUPLICATE_DETECTION).enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS)
    private val historical=HistoricalLoyaltySnapshotDecoder()
    private fun corrupt(): Nothing = throw CustomerLoyaltyUnavailable()
    private fun node(raw: String): JsonNode=runCatching { json.readTree(raw) }.getOrNull() ?: corrupt()
    private fun exact(n: JsonNode,vararg fields: String) { if(!n.isObject || n.fieldNames().asSequence().toSet()!=fields.toSet()) corrupt() }
    private fun text(n: JsonNode,key: String)=n[key]?.takeIf { it.isTextual }?.textValue() ?: corrupt()
    private fun magnitude(n: JsonNode,key: String,positive: Boolean=false): String = text(n,key).also {
        val value=LoyaltyPoints.fromWire(it)?.value ?: corrupt(); if(positive && value==0L) corrupt()
    }
    private fun uuid(raw: String): String=runCatching { UUID.fromString(raw) }.getOrNull()?.takeIf { it!=UUID(0,0) && it.toString()==raw }?.toString() ?: corrupt()
    private fun instant(raw: String): Instant=runCatching { Instant.parse(raw) }.getOrNull()?.takeIf { it.nano==0 && it.toString()==raw } ?: corrupt()
    private fun policy(n: JsonNode): String=text(n,"policyVersion").also { if(LoyaltyPolicyId.fromWire(it)!=LoyaltyPolicyId.V1) corrupt() }

    fun wallet(raw: String): CustomerLoyaltyWalletDto = wallet(node(raw))
    private fun wallet(n: JsonNode): CustomerLoyaltyWalletDto {
        exact(n,"walletId","revision","policyVersion","availablePoints","heldPoints","recoveryPendingPoints","nextExpiryAt","nextExpiryPoints")
        val available=magnitude(n,"availablePoints"); val next=magnitude(n,"nextExpiryPoints")
        val expiry=if(n["nextExpiryAt"].isNull) null else text(n,"nextExpiryAt").also { instant(it) }
        val recovery=magnitude(n,"recoveryPendingPoints")
        // The current closed ledger supports ISSUE/REVERSE/EXPIRE, not recovery sources.
        if(recovery!="0" || next.toLong()>available.toLong() || (expiry==null)!=(next=="0")) corrupt()
        return CustomerLoyaltyWalletDto(magnitude(n,"walletId",true),magnitude(n,"revision"),policy(n),available,magnitude(n,"heldPoints"),recovery,expiry,next)
    }

    fun reservation(raw: String): CustomerLoyaltyReservationDto = reservation(node(raw))
    private fun reservation(n: JsonNode): CustomerLoyaltyReservationDto {
        exact(n,"reservationId","revision","state","policyVersion","points","createdAt","expiresAt","cartIdentity","quote")
        val state=LoyaltyReservationState.fromWire(text(n,"state")); val revision=magnitude(n,"revision")
        if(!state.acceptsEvidenceRevision(LoyaltyRevision.fromWire(revision) ?: corrupt())) corrupt()
        val created=text(n,"createdAt"); val expires=text(n,"expiresAt")
        if(runCatching { instant(created).plusSeconds(900) }.getOrNull()!=instant(expires)) corrupt()
        val identity=n["cartIdentity"]
        val cartIdentity: CustomerCartIdentityDto=when(CustomerCartIdentityKind.fromWire(text(identity,"kind"))) {
            CustomerCartIdentityKind.FINGERPRINT -> { exact(identity,"kind","cartFingerprint"); FingerprintCartIdentityDto(CartFingerprint.fromWire(text(identity,"cartFingerprint"))?.value ?: corrupt()) }
            CustomerCartIdentityKind.LEGACY_REVISION -> { exact(identity,"kind","cartRevision"); LegacyCartIdentityDto(magnitude(identity,"cartRevision")) }
            else -> corrupt()
        }
        val quote=if(n["quote"].isNull) null else quote(n["quote"])
        if((cartIdentity is FingerprintCartIdentityDto)!=(quote!=null) || (quote!=null && quote.selectedPoints!=text(n,"points"))) corrupt()
        return CustomerLoyaltyReservationDto(uuid(text(n,"reservationId")),revision,state.wire,policy(n),magnitude(n,"points",true),created,expires,cartIdentity,quote)
    }
    private fun quote(n: JsonNode): CustomerLoyaltyQuoteDto {
        exact(n,"snapshotRevision","quoteHash","currency","walletRevisionBefore","walletRevisionAfter","eligiblePreRedemptionMinor","selectedPoints","monetaryDiscountMinor","cap")
        val before=magnitude(n,"walletRevisionBefore"); val after=magnitude(n,"walletRevisionAfter")
        val eligible=magnitude(n,"eligiblePreRedemptionMinor"); val selected=magnitude(n,"selectedPoints",true); val discount=magnitude(n,"monetaryDiscountMinor",true)
        val cap=n["cap"]; exact(cap,"availablePoints","merchandisePoints","tenPercentPoints","policyLimitPoints","maximumPoints")
        val available=magnitude(cap,"availablePoints"); val merchandise=magnitude(cap,"merchandisePoints"); val percentage=magnitude(cap,"tenPercentPoints")
        val limit=magnitude(cap,"policyLimitPoints"); val maximum=magnitude(cap,"maximumPoints")
        if(before.toBigInteger()+java.math.BigInteger.ONE!=after.toBigInteger() || merchandise.toLong()!=eligible.toLong()/100 || percentage.toLong()!=eligible.toLong()/1000 ||
            limit!="10000" || maximum.toLong()!=minOf(available.toLong(),merchandise.toLong(),percentage.toLong(),limit.toLong()) || selected.toLong()>maximum.toLong() ||
            discount.toBigInteger()!=selected.toBigInteger()*100.toBigInteger() || LoyaltyEvidenceCurrency.fromWire(text(n,"currency"))!=LoyaltyEvidenceCurrency.ARS) corrupt()
        return CustomerLoyaltyQuoteDto(magnitude(n,"snapshotRevision"),LoyaltyFingerprint.fromWire(text(n,"quoteHash"))?.value ?: corrupt(),LoyaltyEvidenceCurrency.ARS.wire,before,after,eligible,selected,discount,
            CustomerLoyaltyCapDto(available,merchandise,percentage,limit,maximum))
    }
    fun receipt(row: CustomerLoyaltyStoredReceipt): CustomerLoyaltyReceiptDto {
        uuid(row.commandId); if(LoyaltyRealm.fromWire(row.realm)!=LoyaltyRealm.CUSTOMER || LoyaltyPoints.fromWire(row.actorId)?.value?.let { it>0 }!=true) corrupt()
        if(row.recordedAt.nano!=0 || !row.hasCommandResult) corrupt()
        val operation=LoyaltyCommandOperation.fromWire(row.operation); val aggregate=LoyaltyAggregateType.fromWire(row.aggregateType)
        if(operation !in setOf(LoyaltyCommandOperation.CREATE_RESERVATION,LoyaltyCommandOperation.CANCEL_RESERVATION) || !operation.admits(LoyaltyRealm.CUSTOMER,aggregate) || !aggregate.accepts(row.aggregateId)) corrupt()
        val outcome=LoyaltyOutcome.fromWire(row.outcome); val status=LoyaltyReceiptStatus.fromWire(row.status)
        if(!status.accepts(outcome)) corrupt()
        val before=node(row.before); val after=node(row.after)
        if(!before.path("schemaVersion").isIntegralNumber || !after.path("schemaVersion").isIntegralNumber || before["schemaVersion"]!=after["schemaVersion"]) corrupt()
        val version=CustomerLoyaltySnapshotSchema.fromWire(before["schemaVersion"].takeIf { it.canConvertToInt() }?.intValue())
        val snapshots: Pair<CustomerLoyaltySnapshotDto,CustomerLoyaltySnapshotDto> = when(version) {
            CustomerLoyaltySnapshotSchema.LEGACY -> legacy(row,before,after,operation,outcome)
            CustomerLoyaltySnapshotSchema.CURRENT -> {
                val first=current(before); val last=current(after)
                if(first.wallet.walletId!=last.wallet.walletId || operation==LoyaltyCommandOperation.CREATE_RESERVATION && first.wallet.walletId!=row.aggregateId) corrupt()
                if(outcome!=LoyaltyOutcome.APPLIED) {
                    if(before!=after) corrupt()
                    when(operation) {
                        LoyaltyCommandOperation.CREATE_RESERVATION -> if(first.reservation!=null || row.resultReservationId!=null) corrupt()
                        LoyaltyCommandOperation.CANCEL_RESERVATION -> if(first.reservation?.reservationId!=row.aggregateId || row.resultReservationId!=row.aggregateId) corrupt()
                        else -> corrupt()
                    }
                }
                else {
                    if(first.wallet.revision.toBigInteger()+java.math.BigInteger.ONE!=last.wallet.revision.toBigInteger()) corrupt()
                    when(operation) {
                        LoyaltyCommandOperation.CREATE_RESERVATION -> {
                            val created=last.reservation ?: corrupt()
                            if(first.reservation!=null || created.state!=LoyaltyReservationState.QUOTED.wire || created.reservationId!=row.resultReservationId || created.createdAt!=row.recordedAt.toString() || created.quote?.walletRevisionBefore!=first.wallet.revision || created.quote?.walletRevisionAfter!=last.wallet.revision) corrupt()
                            val points=created.points.toBigInteger()
                            if(first.wallet.heldPoints.toBigInteger()+points!=last.wallet.heldPoints.toBigInteger() || first.wallet.availablePoints.toBigInteger()-points!=last.wallet.availablePoints.toBigInteger()) corrupt()
                        }
                        LoyaltyCommandOperation.CANCEL_RESERVATION -> {
                            val original=first.reservation ?: corrupt(); val terminal=last.reservation ?: corrupt()
                            if(original.reservationId!=row.aggregateId || terminal.reservationId!=row.aggregateId || original.state!=LoyaltyReservationState.QUOTED.wire || terminal.state!=LoyaltyReservationState.RELEASED.wire || original.copy(state=terminal.state,revision=terminal.revision)!=terminal || row.resultReservationId!=row.aggregateId) corrupt()
                            val points=original.points.toBigInteger()
                            val restored=last.wallet.availablePoints.toBigInteger()-first.wallet.availablePoints.toBigInteger()
                            if(last.wallet.heldPoints.toBigInteger()+points!=first.wallet.heldPoints.toBigInteger() || restored.signum()<0 || restored>points) corrupt()
                        }
                        else -> corrupt()
                    }
                }
                first to last
            }
            else -> corrupt()
        }
        return CustomerLoyaltyReceiptDto(row.commandId,LoyaltyRealm.CUSTOMER.wire,row.actorId,operation.wire,aggregate.wire,row.aggregateId,outcome.wire,status.code.toString(),snapshots.first,snapshots.second,row.recordedAt.toString())
    }
    private fun current(n: JsonNode): CustomerReservationCommandSnapshotDto {
        exact(n,"schemaVersion","snapshotType","wallet","reservation")
        if(CustomerLoyaltySnapshotKind.fromWire(text(n,"snapshotType"))!=CustomerLoyaltySnapshotKind.CUSTOMER_RESERVATION_COMMAND) corrupt()
        return CustomerReservationCommandSnapshotDto(wallet(n["wallet"]),if(n["reservation"].isNull) null else reservation(n["reservation"]))
    }
    private fun legacy(row: CustomerLoyaltyStoredReceipt,before: JsonNode,after: JsonNode,operation: LoyaltyCommandOperation,outcome: LoyaltyOutcome): Pair<CustomerLoyaltySnapshotDto,CustomerLoyaltySnapshotDto> {
        if(operation==LoyaltyCommandOperation.CREATE_RESERVATION) {
            if(instant(text(before,"at"))!=row.recordedAt || instant(text(after,"at"))!=row.recordedAt) corrupt()
            val first=historical.decode(row.before,row.recordedAt) ?: corrupt(); val last=historical.decode(row.after,row.recordedAt) ?: corrupt()
            if(first.walletId.toString()!=row.aggregateId || last.walletId!=first.walletId || first.customerId.toString()!=row.actorId || last.customerId!=first.customerId) corrupt()
            if(outcome==LoyaltyOutcome.APPLIED) {
                if(first.revision.next()!=last.revision || row.resultReservationId==null) corrupt()
                uuid(row.resultReservationId)
            } else if(before!=after || row.resultReservationId!=null) corrupt()
            fun projection(value: LoyaltyWalletSnapshot,result: String?)=LegacyWalletCommandSnapshotDto(value.walletId.toString(),value.revision.value.toString(),value.policy.wire,text(before,"at"),result)
            return projection(first,null) to projection(last,if(outcome==LoyaltyOutcome.APPLIED) row.resultReservationId else null)
        }
        fun reservation(n: JsonNode): LegacyReservationCommandSnapshotDto {
            exact(n,"schemaVersion","reservationId","walletId","policyVersion","cartRevision","walletRevision","points","createdAt","expiresAt","state","revision","at","allocations")
            if(uuid(text(n,"reservationId"))!=row.aggregateId || instant(text(n,"at"))!=row.recordedAt || !n["allocations"].isArray) corrupt()
            val wallet=magnitude(n,"walletId",true)
            val allocations=n["allocations"].map { a ->
                exact(a,"ordinal","lotId","points")
                if(!a["ordinal"].isIntegralNumber || !a["ordinal"].canConvertToInt()) corrupt()
                LoyaltyPersistedReservationAllocation(row.aggregateId,wallet,a["ordinal"].intValue(),magnitude(a,"lotId",true),magnitude(a,"points",true))
            }
            val raw=LoyaltyPersistedReservation(row.aggregateId,wallet,row.actorId,magnitude(n,"cartRevision"),magnitude(n,"walletRevision"),magnitude(n,"revision"),policy(n),text(n,"state"),magnitude(n,"points",true),instant(text(n,"createdAt")),instant(text(n,"expiresAt")))
            if(LoyaltyReservationTranslator.fromWire(raw,allocations,wallet.toLong(),row.actorId.toLong(),row.recordedAt) !is LoyaltyReservationRead.Available) corrupt()
            return LegacyReservationCommandSnapshotDto(row.aggregateId,wallet,raw.walletRevision!!,raw.revision!!,raw.state!!,raw.policy!!,raw.points!!,raw.createdAt.toString(),raw.expiresAt.toString(),row.recordedAt.toString(),LegacyCartIdentityDto(raw.cartRevision!!))
        }
        val first=reservation(before); val last=reservation(after)
        if(first.copy(state=last.state,revision=last.revision)!=last) corrupt()
        fun definition(n: JsonNode) = n.fields().asSequence().filter { it.key !in setOf("state","revision") }.associate { it.key to it.value }
        if(definition(before)!=definition(after)) corrupt()
        if(outcome!=LoyaltyOutcome.APPLIED) { if(before!=after) corrupt() }
        else if(first.state!=LoyaltyReservationState.QUOTED.wire || last.state!=LoyaltyReservationState.RELEASED.wire || first.revision!="0" || last.revision!="1") corrupt()
        if(row.resultReservationId!=row.aggregateId) corrupt()
        return first to last
    }
}
