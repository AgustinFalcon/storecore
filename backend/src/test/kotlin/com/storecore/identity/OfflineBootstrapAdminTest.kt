package com.storecore.identity

import com.storecore.identity.infrastructure.bootstrap.BootstrapAdminConsole
import com.storecore.identity.infrastructure.bootstrap.BootstrapAdminConsoleSession
import com.storecore.identity.infrastructure.bootstrap.BootstrapDatabaseConfiguration
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test

class OfflineBootstrapAdminTest {
    private val environment = mapOf(
        "STORECORE_BOOTSTRAP_DB_URL" to "jdbc:postgresql://localhost:5432/storecore",
        "STORECORE_BOOTSTRAP_DB_USERNAME" to "offline-fixture",
        "STORECORE_BOOTSTRAP_DB_PASSWORD" to "database-secret-fixture",
    )

    @Test fun `bootstrap accepts only its own complete nonblank namespace`() {
        val configuration = BootstrapDatabaseConfiguration.fromEnvironment(environment)
        assertEquals(environment.getValue("STORECORE_BOOTSTRAP_DB_URL"), configuration.url)
        assertEquals("offline-fixture", configuration.username)
        assertFalse(configuration.toString().contains("database-secret-fixture"))
        for (key in environment.keys) {
            for (values in listOf(environment - key, environment + (key to ""), environment + (key to "   "))) {
                val failure = assertThrows(IllegalArgumentException::class.java) {
                    BootstrapDatabaseConfiguration.fromEnvironment(values)
                }
                assertEquals("$key is required", failure.message)
            }
        }
    }

    @Test fun `bootstrap refuses runtime migration and process authority overrides without revealing values`() {
        for (key in listOf("STORECORE_DB_PASSWORD", "STORECORE_MIGRATION_DB_PASSWORD", "SPRING_DATASOURCE_URL",
            "SPRING_FLYWAY_URL", "SPRING_CONFIG_IMPORT", "SPRING_APPLICATION_JSON", "FLYWAY_URL", "LOADER_PATH",
            "LOADER_MAIN", "loader_path", "loader.config.location", "JAVA_TOOL_OPTIONS", "JDK_JAVA_OPTIONS", "_JAVA_OPTIONS")) {
            for (value in listOf("", "override-secret-fixture")) {
                val failure = assertThrows(IllegalArgumentException::class.java) {
                    BootstrapDatabaseConfiguration.fromEnvironment(environment + (key to value))
                }
                assertFalse(failure.message.orEmpty().contains("override-secret-fixture"))
            }
        }
    }

    @Test fun `bootstrap URL cannot select credentials or connection options`() {
        for (url in listOf("jdbc:postgresql://user:secret-fixture@localhost/db",
            "jdbc:postgresql://localhost/db?sslmode=require", "jdbc:postgresql://localhost/db#secret-fixture")) {
            val failure = assertThrows(IllegalArgumentException::class.java) {
                BootstrapDatabaseConfiguration.fromEnvironment(environment + ("STORECORE_BOOTSTRAP_DB_URL" to url))
            }
            assertEquals("STORECORE_BOOTSTRAP_DB_URL must be a plain PostgreSQL JDBC URL", failure.message)
        }
    }

    @Test fun `console clears the password after successful bootstrap`() {
        val password = "administrator-secret-fixture".toCharArray()
        var calls = 0
        BootstrapAdminConsoleSession(console("admin@example.test", password)) { email, received ->
            assertEquals("admin@example.test", email)
            assertSame(password, received)
            assertTrue(received.any { it != '\u0000' })
            calls++
        }.run()
        assertEquals(1, calls)
        assertTrue(password.all { it == '\u0000' })
    }

    @Test fun `console clears password and propagates bootstrap failure`() {
        val password = "administrator-secret-fixture".toCharArray()
        val failure = IllegalStateException("transaction-refused")
        assertSame(failure, assertThrows(IllegalStateException::class.java) {
            BootstrapAdminConsoleSession(console("admin@example.test", password)) { _, _ -> throw failure }.run()
        })
        assertTrue(password.all { it == '\u0000' })
    }

    @Test fun `console EOF never invokes the bootstrap transaction`() {
        for (input in listOf(console(null, null), console("admin@example.test", null))) {
            var calls = 0
            assertThrows(IllegalStateException::class.java) {
                BootstrapAdminConsoleSession(input) { _, _ -> calls++ }.run()
            }
            assertEquals(0, calls)
        }
    }

    private fun console(email: String?, password: CharArray?) = object : BootstrapAdminConsole {
        override fun readEmail() = email
        override fun readPassword() = password
    }
}
