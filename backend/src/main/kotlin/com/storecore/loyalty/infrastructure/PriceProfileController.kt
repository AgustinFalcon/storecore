package com.storecore.loyalty.infrastructure
import com.storecore.configuration.application.CapabilityDecisionPort
import com.storecore.configuration.domain.CapabilityActor
import com.storecore.identity.infrastructure.web.*
import jakarta.servlet.FilterChain
import jakarta.servlet.http.HttpServletRequest
import jakarta.servlet.http.HttpServletResponse
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty
import org.springframework.http.ResponseEntity
import org.springframework.stereotype.Component
import org.springframework.web.bind.annotation.*
import org.springframework.web.filter.OncePerRequestFilter

@RestController
@ConditionalOnProperty(name=["storecore.identity.enabled"],havingValue="true",matchIfMissing=true)
class PriceProfileController(private val auth:RequestAuth,private val mutations:IdentityMutationCoordinator,
 private val capabilities:CapabilityDecisionPort,private val commands:JdbcPriceProfileCommands) {
 private val translator=PriceProfileHttpTranslator()
 @PostMapping("/api/v1/user/catalog/variants/{variantId}/loyalty-price-profiles")
 fun append(http:HttpServletRequest,@PathVariable variantId:String,@RequestHeader("Idempotency-Key") key:String,
  @RequestHeader(RequestAuth.CSRF_HEADER) csrf:String):ResponseEntity<com.fasterxml.jackson.databind.JsonNode> {
  auth.requireSameOrigin(http);val actor=auth.admin(http)
  val variant=PriceProfileIds.variant(variantId);val id=PriceProfileIds.uuid(key)
  val command=translator.translate(http.contentType,http.inputStream)
  val mutation=mutations.execute(actor,csrf) {
   capabilities.decide("CATALOG","MANAGE",CapabilityActor.Internal(actor));commands.append(actor,id,variant,command)
  }
  return ResponseEntity.status(mutation.value.status.code).header(RequestAuth.CSRF_HEADER,mutation.nextCsrf).body(mutation.value.receipt)
 }
 @GetMapping("/api/v1/user/catalog/loyalty-price-profile-commands/{commandId}")
 fun read(http:HttpServletRequest,@PathVariable commandId:String):ResponseEntity<com.fasterxml.jackson.databind.JsonNode> {
  val actor=auth.admin(http);capabilities.decide("CATALOG","MANAGE",CapabilityActor.Internal(actor))
  return ResponseEntity.ok().body(commands.read(actor,PriceProfileIds.uuid(commandId)).receipt)
 }
}
@RestControllerAdvice(assignableTypes=[PriceProfileController::class])
class PriceProfileExceptionAdvice {
 @ExceptionHandler(InvalidPriceProfileRequest::class) fun invalid()=error(400,"LOYALTY_PRICE_PROFILE_INVALID")
 @ExceptionHandler(PriceProfileUnsupportedMedia::class) fun media()=error(415,"UNSUPPORTED_MEDIA_TYPE")
 @ExceptionHandler(PriceProfileNotFound::class) fun missing()=error(404,"RESOURCE_NOT_FOUND")
 @ExceptionHandler(PriceProfileCollision::class) fun collision()=error(409,"LOYALTY_COMMAND_COLLISION")
 @ExceptionHandler(PriceProfileCorrupt::class) fun corrupt()=error(503,"LOYALTY_EVIDENCE_UNAVAILABLE")
 private fun error(status:Int,code:String)=ResponseEntity.status(status).body(BaseResponse<Nothing>(status,null,"Request rejected",code,false,null))
}
/** Set before MVC so authentication, header and parser failures also remain private. */
@Component
class PriceProfileNoStoreFilter:OncePerRequestFilter() {
 override fun shouldNotFilter(request:HttpServletRequest):Boolean = !request.requestURI.matches(Regex("/api/v1/user/catalog/(variants/[^/]+/loyalty-price-profiles|loyalty-price-profile-commands/[^/]+)"))
 override fun doFilterInternal(request:HttpServletRequest,response:HttpServletResponse,chain:FilterChain) { response.setHeader("Cache-Control","no-store");chain.doFilter(request,response) }
}
