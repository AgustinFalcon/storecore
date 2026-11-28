package com.storecore.loyalty.infrastructure
import com.storecore.configuration.application.CapabilityDecisionPort
import com.storecore.identity.domain.*
import com.storecore.identity.infrastructure.web.*
import jakarta.servlet.http.HttpServletRequest
import org.junit.jupiter.api.Test
import org.mockito.ArgumentMatchers.any
import org.mockito.Mockito.*
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.*
import org.springframework.test.web.servlet.setup.MockMvcBuilders
import java.util.UUID

class PriceProfileHttpBoundaryTest {
 @Test fun `malformed profile never enters mutation and every response is no store`() {
  val principal=InternalUserPrincipal(UUID.randomUUID(),1,setOf(InternalRole.ADMIN))
  val auth=mock(RequestAuth::class.java,org.mockito.stubbing.Answer { invocation -> if(invocation.method.name=="admin") principal else null });val mutations=mock(IdentityMutationCoordinator::class.java)
  val capabilities=mock(CapabilityDecisionPort::class.java);val commands=mock(JdbcPriceProfileCommands::class.java)
  val mvc=MockMvcBuilders.standaloneSetup(PriceProfileController(auth,mutations,capabilities,commands)).setControllerAdvice(PriceProfileExceptionAdvice()).addFilters<org.springframework.test.web.servlet.setup.StandaloneMockMvcBuilder>(PriceProfileNoStoreFilter()).build()
  val route="/api/v1/user/catalog/variants/99/loyalty-price-profiles"
  for(body in listOf("{}"," ".repeat(8193),"{} {}")) mvc.perform(post(route).contentType("application/json").header("Idempotency-Key",UUID.randomUUID()).header("X-CSRF-Token","test").content(body)).andExpect(status().isBadRequest).andExpect(header().string("Cache-Control","no-store"))
  mvc.perform(post(route).contentType("text/plain").header("Idempotency-Key",UUID.randomUUID()).header("X-CSRF-Token","test").content("{}")).andExpect(status().isUnsupportedMediaType).andExpect(header().string("Cache-Control","no-store"))
  verifyNoInteractions(mutations,commands,capabilities)
 }
}
