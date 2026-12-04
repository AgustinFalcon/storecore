package com.storecore.catalog

import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Files
import java.nio.file.Path
import java.util.concurrent.TimeUnit

class CatalogSchemaMigrationEnvironmentTest {
    @TempDir lateinit var temporary: Path
    private val offline = mapOf(
        "STORECORE_MIGRATION_DB_URL" to "jdbc:postgresql://invalid.invalid/storecore",
        "STORECORE_MIGRATION_DB_USERNAME" to "offline-fixture",
        "STORECORE_MIGRATION_DB_PASSWORD" to "offline-password-fixture",
    )

    @Test fun `missing and partial offline credentials never fall back to runtime`() {
        for (missing in offline.keys) {
            val result = run(offline - missing)
            assertTrue(result.first != 0)
            assertTrue(result.second.contains("$missing is required"), result.second)
            assertFalse(result.second.contains("offline-password-fixture"))
        }
    }

    @Test fun `runtime namespace is rejected even with a complete offline configuration`() {
        for (name in listOf("STORECORE_DB_URL", "STORECORE_DB_USERNAME", "STORECORE_DB_PASSWORD",
            "STORECORE_BOOTSTRAP_DB_URL", "STORECORE_BOOTSTRAP_DB_USERNAME", "STORECORE_BOOTSTRAP_DB_PASSWORD")) {
            for (value in listOf("", "runtime-secret-fixture")) {
                val result = run(offline + (name to value))
                assertTrue(result.first != 0)
                assertTrue(result.second.contains("Runtime or bootstrap database environment is not supported"), result.second)
                assertFalse(result.second.contains("runtime-secret-fixture"))
            }
        }
    }

    @Test fun `offline runner rejects configuration and loader overrides before connecting`() {
        for (name in listOf("SPRING_DATASOURCE_URL", "SPRING_FLYWAY_URL", "SPRING_CONFIG_IMPORT",
            "SPRING_APPLICATION_JSON", "FLYWAY_URL", "LOADER_PATH", "LOADER_MAIN", "loader_path", "loader.config.location")) {
            val result = run(offline + (name to "override-secret-fixture"))
            assertTrue(result.first != 0)
            assertTrue(result.second.contains("Migration configuration overrides are not supported"), result.second)
            assertFalse(result.second.contains("override-secret-fixture"))
        }
    }

    @Test fun `invalid offline URL is rejected without revealing its contents`() {
        val result = run(offline + ("STORECORE_MIGRATION_DB_URL" to "invalid-secret-fixture"))
        assertTrue(result.first != 0)
        assertTrue(result.second.contains("STORECORE_MIGRATION_DB_URL must be a plain PostgreSQL JDBC URL"), result.second)
        assertFalse(result.second.contains("invalid-secret-fixture"))
    }

    @Test fun `offline URL cannot supply credentials or connection options`() {
        for (url in listOf("jdbc:postgresql://user:secret@localhost/db",
            "jdbc:postgresql://localhost/db?user=secret",
            "jdbc:postgresql://localhost/db?sslmode=require",
            "jdbc:postgresql://localhost/db#secret")) {
            val result = run(offline + ("STORECORE_MIGRATION_DB_URL" to url))
            assertTrue(result.first != 0)
            assertTrue(result.second.contains("STORECORE_MIGRATION_DB_URL must be a plain PostgreSQL JDBC URL"), result.second)
            assertFalse(result.second.contains(url))
        }
    }

    private fun run(environment: Map<String, String>): Pair<Int, String> {
        val java = Path.of(System.getProperty("java.home"), "bin", "java").toString()
        val outputFile = Files.createTempFile(temporary, "runner-", ".log")
        val classpath = System.getProperty("surefire.test.class.path") ?: System.getProperty("java.class.path")
        val process = ProcessBuilder(java, "-cp", classpath,
            "com.storecore.catalog.CatalogSchemaMigrationRunner").redirectErrorStream(true).redirectOutput(outputFile.toFile()).apply {
            environment().keys.filter { it.startsWith("STORECORE_DB_") || it.startsWith("STORECORE_MIGRATION_DB_") || it.startsWith("STORECORE_BOOTSTRAP_DB_") ||
                it.startsWith("SPRING_") || it.startsWith("FLYWAY_") || it.startsWith("LOADER_") ||
                it in listOf("JAVA_TOOL_OPTIONS", "JDK_JAVA_OPTIONS", "_JAVA_OPTIONS") }.toList()
                .forEach(environment()::remove)
            environment().putAll(environment)
        }.start()
        try {
            assertTrue(process.waitFor(20, TimeUnit.SECONDS), "Offline runner did not terminate before connection")
            val output = Files.readString(outputFile)
            assertFalse(output.contains("ClassNotFoundException"), output)
            return process.exitValue() to output
        } finally {
            if (process.isAlive) { process.destroyForcibly(); process.waitFor(5, TimeUnit.SECONDS) }
        }
    }
}
