package com.storecore.configuration.infrastructure.web

import com.storecore.configuration.application.CapabilityActionNotAllowed
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class CapabilityExceptionAdviceTest {
    @Test fun `capability denial is never cacheable`() {
        val response=CapabilityExceptionAdvice().capability(CapabilityActionNotAllowed())
        assertEquals(409,response.statusCode.value())
        assertEquals("no-store",response.headers.cacheControl)
        assertEquals("CAPABILITY_ACTION_NOT_ALLOWED",response.body?.errorCode)
    }
}
