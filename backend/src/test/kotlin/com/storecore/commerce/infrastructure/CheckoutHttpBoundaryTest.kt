package com.storecore.commerce.infrastructure

import com.storecore.identity.domain.CustomerPrincipal
import com.storecore.identity.infrastructure.web.IdentityMutationCoordinator
import com.storecore.identity.infrastructure.web.RequestAuth
import jakarta.servlet.http.HttpServletRequest
import org.junit.jupiter.api.Test
import org.mockito.ArgumentMatchers.any
import org.mockito.Mockito.*
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import org.springframework.test.web.servlet.setup.MockMvcBuilders
import java.util.UUID

class CheckoutHttpBoundaryTest {
    @Test fun `malformed or oversized chunked checkout cannot enter authenticated mutation`() {
        val carts = mock(JdbcCartService::class.java)
        val auth = mock(RequestAuth::class.java)
        val mutations = mock(IdentityMutationCoordinator::class.java)
        `when`(auth.customer(any(HttpServletRequest::class.java) ?: org.springframework.mock.web.MockHttpServletRequest())).thenReturn(CustomerPrincipal(UUID.randomUUID(), 1))
        val mvc = MockMvcBuilders.standaloneSetup(CartController(carts, auth, mutations)).setControllerAdvice(CommerceExceptionAdvice()).build()
        for (body in listOf("{}", " ".repeat(8193), "{\"loyaltyReservation\":null} {}"))
            mvc.perform(post("/api/v1/customer/checkout").contentType("application/json")
                .header("X-CSRF-Token", "test").content(body)).andExpect(status().isBadRequest)
        mvc.perform(post("/api/v1/customer/checkout").contentType("text/plain").header("X-CSRF-Token", "test").content("{}"))
            .andExpect(status().isUnsupportedMediaType)
        verifyNoInteractions(carts, mutations)
    }
}
