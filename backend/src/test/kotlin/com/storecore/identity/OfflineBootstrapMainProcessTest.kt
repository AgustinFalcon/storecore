package com.storecore.identity

import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Files
import java.nio.file.Path
import java.util.concurrent.TimeUnit

class OfflineBootstrapMainProcessTest {
    @TempDir lateinit var temporary: Path

    @Test fun `standalone entry requires a console and never echoes credentials or arguments`() {
        for (arguments in listOf(emptyList(), listOf("admin-secret-fixture"))) {
            val outputFile = Files.createTempFile(temporary, "bootstrap-", ".log")
            val command = mutableListOf(Path.of(System.getProperty("java.home"), "bin", "java").toString(),
                "-cp", System.getProperty("surefire.test.class.path") ?: System.getProperty("java.class.path"),
                "com.storecore.identity.infrastructure.bootstrap.OfflineBootstrapAdmin")
            command.addAll(arguments)
            val process = ProcessBuilder(command).redirectErrorStream(true).redirectOutput(outputFile.toFile()).apply {
                environment().keys.filter { it.startsWith("STORECORE_") || it.startsWith("SPRING_") ||
                    it.startsWith("FLYWAY_") || it.startsWith("LOADER_") ||
                    it in listOf("JAVA_TOOL_OPTIONS", "JDK_JAVA_OPTIONS", "_JAVA_OPTIONS") }.toList()
                    .forEach(environment()::remove)
                environment()["STORECORE_BOOTSTRAP_DB_URL"] = "jdbc:postgresql://localhost:1/storecore"
                environment()["STORECORE_BOOTSTRAP_DB_USERNAME"] = "offline-fixture"
                environment()["STORECORE_BOOTSTRAP_DB_PASSWORD"] = "database-secret-fixture"
            }.start()
            try {
                assertTrue(process.waitFor(20, TimeUnit.SECONDS), "Offline bootstrap did not terminate")
                val output = Files.readString(outputFile).trim()
                assertEquals(78, process.exitValue(), output)
                assertEquals("Offline initial-admin bootstrap refused", output)
                assertFalse(output.contains("secret-fixture"))
                assertFalse(output.contains("ClassNotFoundException"))
            } finally {
                if (process.isAlive) { process.destroyForcibly(); process.waitFor(5, TimeUnit.SECONDS) }
            }
        }
    }
}
