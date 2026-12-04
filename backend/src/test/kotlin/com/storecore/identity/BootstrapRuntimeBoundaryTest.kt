package com.storecore.identity

import com.storecore.identity.infrastructure.bootstrap.BootstrapAdminRunner
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test
import org.springframework.boot.ApplicationRunner
import org.springframework.context.annotation.AnnotationConfigApplicationContext
import org.springframework.core.env.MapPropertySource
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.transaction.support.TransactionTemplate
import com.storecore.identity.infrastructure.security.Argon2PasswordHasher
import org.mockito.Mockito.mock

class BootstrapRuntimeBoundaryTest {
    @Test fun `legacy property cannot register privileged bootstrap in the runtime context`() {
        AnnotationConfigApplicationContext().use { context ->
            context.environment.propertySources.addFirst(MapPropertySource("legacy-bootstrap",
                mapOf("storecore.bootstrap-admin.enabled" to "true")))
            context.beanFactory.registerSingleton("jdbc", mock(JdbcTemplate::class.java))
            context.beanFactory.registerSingleton("transactions", mock(TransactionTemplate::class.java))
            context.beanFactory.registerSingleton("passwords", Argon2PasswordHasher())
            context.scan("com.storecore.identity.infrastructure.bootstrap")
            context.refresh()
            assertTrue(context.getBeansOfType(BootstrapAdminRunner::class.java).isEmpty())
            assertTrue(context.getBeansOfType(ApplicationRunner::class.java).isEmpty())
        }
    }

    @Test fun `bootstrap service has no application startup callback`() {
        assertFalse(ApplicationRunner::class.java.isAssignableFrom(BootstrapAdminRunner::class.java))
    }
}
