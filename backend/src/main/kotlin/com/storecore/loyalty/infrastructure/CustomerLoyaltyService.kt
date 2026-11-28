package com.storecore.loyalty.infrastructure

import com.fasterxml.jackson.databind.ObjectMapper
import com.storecore.commerce.infrastructure.JdbcCartService
import com.storecore.configuration.application.CapabilityActionNotAllowed
import com.storecore.identity.application.ResourceNotFound
import com.storecore.identity.domain.CustomerPrincipal
import com.storecore.loyalty.application.*
import com.storecore.loyalty.domain.*
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.stereotype.Service
import org.springframework.transaction.TransactionDefinition
import org.springframework.transaction.support.TransactionTemplate
import org.springframework.transaction.support.TransactionSynchronizationManager
import java.time.Instant
import java.util.UUID

internal sealed interface CustomerLoyaltyMutation {
    data class Recorded(val receipt: CustomerLoyaltyReceiptDto,val status: LoyaltyReceiptStatus): CustomerLoyaltyMutation
    data object Collision: CustomerLoyaltyMutation
}
internal data class CustomerLoyaltyPageDto<T>(val items: List<T>,val total: Long,val page: Int,val size: Int,val hasMore: Boolean)

@Service
@ConditionalOnProperty(name=["storecore.identity.enabled"],havingValue="true",matchIfMissing=true)
internal class CustomerLoyaltyService(private val jdbc: JdbcTemplate,private val mapper: ObjectMapper,
    private val admission: LoyaltyActionAdmissionPort,private val carts: JdbcCartService,transactions: TransactionTemplate) {
    private val decoder=CustomerLoyaltySnapshotDecoder()
    private val reads=TransactionTemplate(requireNotNull(transactions.transactionManager)).apply { isolationLevel=TransactionDefinition.ISOLATION_REPEATABLE_READ }

    private fun admit(action: LoyaltyAction) {
        if(admission.decide(action,LoyaltyActionActor.CUSTOMER)!=LoyaltyAdmission.ADMITTED) throw CapabilityActionNotAllowed()
    }
    fun wallet(actor: CustomerPrincipal): CustomerLoyaltyWalletDto=reads.execute {
        admit(LoyaltyAction.READ_SELF)
        readWallet(actor)
    } ?: throw CustomerLoyaltyUnavailable()
    private fun readWallet(actor: CustomerPrincipal): CustomerLoyaltyWalletDto {
        val raw=jdbc.queryForObject("SELECT public.loyalty_customer_read_wallet(?,?)::text",String::class.java,actor.customerId,actor.sessionId) ?: throw ResourceNotFound()
        return decoder.wallet(raw)
    }
    fun reservations(actor: CustomerPrincipal,page: CustomerLoyaltyPage): CustomerLoyaltyPageDto<CustomerLoyaltyReservationDto> = reads.execute {
        admit(LoyaltyAction.READ_SELF)
        val wallet=readWallet(actor)
        val total=jdbc.queryForObject("SELECT count(*) FROM public.loyalty_reservations WHERE wallet_id=?",Long::class.java,wallet.walletId.toLong())!!
        val ids=jdbc.query("SELECT id FROM public.loyalty_reservations WHERE wallet_id=? ORDER BY created_at DESC,id DESC LIMIT ? OFFSET ?",{rs,_->rs.getObject(1,UUID::class.java)},wallet.walletId.toLong(),page.size,page.offset)
        val items=ids.map { id -> decoder.reservation(jdbc.queryForObject("SELECT public.loyalty_customer_read_reservation(?,?,?)::text",String::class.java,actor.customerId,actor.sessionId,id) ?: throw CustomerLoyaltyUnavailable()) }
        CustomerLoyaltyPageDto(items,total,page.page,page.size,page.offset+items.size<total)
    } ?: throw CustomerLoyaltyUnavailable()
    fun receipt(actor: CustomerPrincipal,id: UUID): CustomerLoyaltyReceiptDto=reads.execute {
        admit(LoyaltyAction.READ_SELF)
        loadReceipt(actor,id)?.receipt ?: throw ResourceNotFound()
    } ?: throw CustomerLoyaltyUnavailable()

    /** Called inside IdentityMutationCoordinator; all known outcomes return before HTTP mapping. */
    fun quote(actor: CustomerPrincipal,request: CustomerLoyaltyQuoteRequest): CustomerLoyaltyMutation {
        check(TransactionSynchronizationManager.isActualTransactionActive())
        lockCommand(request.commandId)
        val wallet=jdbc.query("SELECT id FROM public.loyalty_wallets WHERE customer_id=?",{rs,_->rs.getLong(1)},actor.customerId).singleOrNull() ?: throw ResourceNotFound()
        val hash=request.hash(wallet)
        replay(actor,request.commandId,LoyaltyCommandOperation.CREATE_RESERVATION,LoyaltyAggregateType.WALLET,wallet.toString(),hash)?.let { return it }
        admit(LoyaltyAction.RESERVE)
        val cart=carts.freezeLoyaltyQuoteCart(actor,request.cartFingerprint)
        if(cart is CustomerLoyaltyQuoteCart.Rejected) return rejectQuote(actor,request,wallet,hash,cart.outcome)
        val frozen=cart as CustomerLoyaltyQuoteCart.Available
        val quote=LoyaltyQuoteEvidenceStep.freeze(request.cartFingerprint,requireNotNull(LoyaltyEvidenceRevision.fromWire("0")),frozen.lines,request.points,request.points)
        if(quote !is LoyaltyEvidenceAdmission.Available) return rejectQuote(actor,request,wallet,hash,LoyaltyOutcome.INVALID_DEFINITION)
        val evidence=quote.snapshot
        val lines=evidence.lines.map { e -> mapOf("cart_item_id" to e.cart.cartItemId,"variant_id" to e.cart.variantId,"profile_id" to e.source.id,
            "profile_revision" to e.source.revision.value,"quantity" to e.cart.quantity,"original_unit_minor" to e.cart.originalUnitPrice.value,"effective_unit_minor" to e.cart.effectiveUnitPrice.value,
            "gross_minor" to e.grossLineBeforeLoyalty.value,"merchandise_minor" to e.merchandiseExcludingTax.value,"excluded_tax_minor" to e.excludedTax.value,
            "eligible_minor" to e.eligiblePreRedemption.value,"classification" to e.source.classification.wire,"existing_discount_state" to e.cart.discountState.wire) }
        jdbc.queryForObject("SELECT public.loyalty_quote_checkout_reservation(?,?,?,?,?,NULL,?,?,?,?,?,?,?,?::jsonb)::text",String::class.java,
            actor.customerId,actor.sessionId,request.commandId,UUID.randomUUID(),wallet,request.expectedWalletRevision.value,request.points.value,evidence.eligibleBase.value,false,hash.value,
            request.cartFingerprint.value,evidence.hash.value,mapper.writeValueAsString(lines))
        return loadReceipt(actor,request.commandId) ?: throw CustomerLoyaltyUnavailable()
    }
    private fun rejectQuote(actor: CustomerPrincipal,request: CustomerLoyaltyQuoteRequest,wallet: Long,hash: LoyaltyFingerprint,outcome: LoyaltyOutcome): CustomerLoyaltyMutation {
        jdbc.queryForObject("SELECT public.loyalty_customer_record_rejection(?,?,?,?,?,?)::text",String::class.java,actor.customerId,actor.sessionId,request.commandId,wallet,hash.value,outcome.wire)
        return loadReceipt(actor,request.commandId) ?: throw CustomerLoyaltyUnavailable()
    }
    fun cancel(actor: CustomerPrincipal,request: CustomerLoyaltyCancelRequest): CustomerLoyaltyMutation {
        check(TransactionSynchronizationManager.isActualTransactionActive())
        lockCommand(request.commandId)
        replay(actor,request.commandId,LoyaltyCommandOperation.CANCEL_RESERVATION,LoyaltyAggregateType.RESERVATION,request.reservationId.toString(),request.hash)?.let { return it }
        val owned=jdbc.queryForObject("SELECT EXISTS(SELECT 1 FROM public.loyalty_reservations r JOIN public.loyalty_wallets w ON w.id=r.wallet_id WHERE r.id=? AND w.customer_id=?)",Boolean::class.java,request.reservationId,actor.customerId)==true
        if(!owned) throw ResourceNotFound()
        admit(LoyaltyAction.CANCEL_HELD)
        jdbc.queryForObject("SELECT public.loyalty_customer_cancel_reservation(?,?,?,?,?,?)::text",String::class.java,actor.customerId,actor.sessionId,request.commandId,request.reservationId,request.expectedRevision.value,request.hash.value)
        return loadReceipt(actor,request.commandId) ?: throw CustomerLoyaltyUnavailable()
    }
    private fun lockCommand(command: UUID) { jdbc.queryForObject("SELECT pg_advisory_xact_lock(hashtextextended(?::text,0))::text",String::class.java,command.toString()) }
    private fun replay(actor: CustomerPrincipal,id: UUID,operation: LoyaltyCommandOperation,aggregate: LoyaltyAggregateType,ref: String,hash: LoyaltyFingerprint): CustomerLoyaltyMutation? {
        val rows=jdbc.queryForList("SELECT realm,actor_id,operation,aggregate_type,aggregate_ref,request_hash FROM public.loyalty_command_bindings WHERE command_id=?",id)
        val row=rows.singleOrNull() ?: return null
        if(LoyaltyRealm.fromWire(row["realm"]?.toString())!=LoyaltyRealm.CUSTOMER || row["actor_id"].toString()!=actor.customerId.toString() ||
            LoyaltyCommandOperation.fromWire(row["operation"]?.toString())!=operation || LoyaltyAggregateType.fromWire(row["aggregate_type"]?.toString())!=aggregate ||
            row["aggregate_ref"]!=ref || row["request_hash"]!=hash.value) return CustomerLoyaltyMutation.Collision
        val recorded=loadReceipt(actor,id) ?: throw CustomerLoyaltyUnavailable()
        if(recorded.receipt.before !is CustomerReservationCommandSnapshotDto || recorded.receipt.after !is CustomerReservationCommandSnapshotDto)
            return CustomerLoyaltyMutation.Collision
        return recorded
    }
    private fun loadReceipt(actor: CustomerPrincipal,id: UUID): CustomerLoyaltyMutation.Recorded? {
        admit(LoyaltyAction.READ_SELF)
        val raw=jdbc.queryForObject("SELECT public.loyalty_customer_read_receipt(?,?,?)::text",String::class.java,actor.customerId,actor.sessionId,id) ?: return null
        val n=mapper.readTree(raw)
        val stored=CustomerLoyaltyStoredReceipt(n.path("commandId").asText(),n.path("realm").asText(),n.path("actorId").asText(),n.path("operation").asText(),n.path("aggregateType").asText(),
            n.path("aggregateId").asText(),n.path("outcome").asText(),n.path("status").takeIf { it.isIntegralNumber && it.canConvertToInt() }?.intValue() ?: throw CustomerLoyaltyUnavailable(),
            n.path("before").toString(),n.path("after").toString(),runCatching { Instant.parse(n.path("recordedAt").asText()) }.getOrElse { throw CustomerLoyaltyUnavailable() },
            n.path("resultReservationId").takeUnless { it.isNull || it.isMissingNode }?.asText(),n.path("hasCommandResult").isBoolean && n.path("hasCommandResult").booleanValue())
        return CustomerLoyaltyMutation.Recorded(decoder.receipt(stored),LoyaltyReceiptStatus.fromWire(stored.status))
    }
}
