package com.storecore.loyalty.infrastructure

import com.storecore.identity.infrastructure.web.BaseResponse
import com.storecore.identity.infrastructure.web.IdentityMutationCoordinator
import com.storecore.identity.infrastructure.web.RequestAuth
import jakarta.servlet.http.HttpServletRequest
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty
import org.springframework.dao.DataAccessException
import org.springframework.http.CacheControl
import org.springframework.http.ResponseEntity
import org.springframework.util.MultiValueMap
import org.springframework.web.bind.annotation.*

@RestController
@RequestMapping("/api/v1/customer/loyalty")
@ConditionalOnProperty(name=["storecore.identity.enabled"],havingValue="true",matchIfMissing=true)
internal class CustomerLoyaltyController(private val auth: RequestAuth,private val mutations: IdentityMutationCoordinator,private val loyalty: CustomerLoyaltyService) {
    private val wire=CustomerLoyaltyHttpTranslator()
    @GetMapping fun wallet(http: HttpServletRequest,@RequestParam params: MultiValueMap<String,String>): ResponseEntity<BaseResponse<CustomerLoyaltyWalletDto>> {
        if(params.isNotEmpty()) throw InvalidCustomerLoyaltyRequest()
        return ok(loyalty.wallet(auth.customer(http)))
    }
    @GetMapping("/reservations") fun reservations(http: HttpServletRequest,@RequestParam params: MultiValueMap<String,String>)=ok(loyalty.reservations(auth.customer(http),wire.paging(params)))
    @GetMapping("/commands/{commandId}") fun receipt(http: HttpServletRequest,@PathVariable commandId: String,@RequestParam params: MultiValueMap<String,String>): ResponseEntity<CustomerLoyaltyReceiptDto> {
        if(params.isNotEmpty()) throw InvalidCustomerLoyaltyRequest()
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(loyalty.receipt(auth.customer(http),wire.uuid(commandId)))
    }
    @PostMapping("/reservations") fun quote(http: HttpServletRequest,@RequestHeader("X-CSRF-Token") csrf: String,@RequestHeader("Idempotency-Key",required=false) key: String?): ResponseEntity<Any> {
        auth.requireSameOrigin(http); val actor=auth.customer(http)
        val command=wire.quote(key,http.contentType,http.inputStream)
        val committed=mutations.execute(actor,csrf) { loyalty.quote(actor,command) }
        return response(committed.value,committed.nextCsrf)
    }
    @PostMapping("/reservations/{reservationId}/commands") fun cancel(http: HttpServletRequest,@PathVariable reservationId: String,@RequestHeader("X-CSRF-Token") csrf: String,@RequestHeader("Idempotency-Key",required=false) key: String?): ResponseEntity<Any> {
        auth.requireSameOrigin(http); val actor=auth.customer(http)
        val command=wire.cancel(reservationId,key,http.contentType,http.inputStream)
        val committed=mutations.execute(actor,csrf) { loyalty.cancel(actor,command) }
        return response(committed.value,committed.nextCsrf)
    }
    private fun response(value: CustomerLoyaltyMutation,csrf: String): ResponseEntity<Any> {
        val status=when(value) { is CustomerLoyaltyMutation.Recorded->value.status.code; CustomerLoyaltyMutation.Collision->409 }
        val body: Any = when(value) {
            is CustomerLoyaltyMutation.Recorded->value.receipt
            CustomerLoyaltyMutation.Collision->mapOf("code" to "IDEMPOTENCY_CONFLICT")
        }
        return ResponseEntity.status(status).cacheControl(CacheControl.noStore()).header(RequestAuth.CSRF_HEADER,csrf).body(body)
    }
    private fun <T> ok(value: T): ResponseEntity<BaseResponse<T>> = ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(BaseResponse.ok(value))
}

@RestControllerAdvice(assignableTypes=[CustomerLoyaltyController::class])
internal class CustomerLoyaltyExceptionAdvice {
    @ExceptionHandler(InvalidCustomerLoyaltyRequest::class) fun invalid()=error(400,"REQUEST_VALIDATION_FAILED")
    @ExceptionHandler(CustomerLoyaltyUnsupportedMedia::class) fun media()=error(415,"UNSUPPORTED_MEDIA_TYPE")
    @ExceptionHandler(CustomerLoyaltyUnavailable::class,DataAccessException::class) fun unavailable()=error(503,"LOYALTY_UNAVAILABLE")
    private fun error(status: Int,code: String)=ResponseEntity.status(status).cacheControl(CacheControl.noStore()).body(BaseResponse<Nothing>(status,null,"Request rejected",code,false,null))
}
