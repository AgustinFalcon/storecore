package com.storecore.identity.infrastructure.bootstrap

import com.storecore.identity.infrastructure.security.Argon2PasswordHasher
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.jdbc.datasource.DataSourceTransactionManager
import org.springframework.jdbc.datasource.DriverManagerDataSource
import org.springframework.transaction.support.TransactionTemplate
import kotlin.system.exitProcess

/** Offline composition root: no Spring application context, server, scheduler or Flyway. */
object OfflineBootstrapAdmin {
    @JvmStatic
    fun main(args: Array<String>) {
        try {
            require(args.isEmpty()) { "BOOTSTRAP_ARGUMENTS_FORBIDDEN" }
            val configuration = BootstrapDatabaseConfiguration.fromEnvironment(System.getenv())
            val console = System.console() ?: error("BOOTSTRAP_TTY_REQUIRED")
            val input = object : BootstrapAdminConsole {
                override fun readEmail(): String? = console.readLine("Bootstrap admin email: ")
                override fun readPassword(): CharArray? = console.readPassword("Bootstrap admin password: ")
            }
            BootstrapAdminConsoleSession(input) { email, password ->
                val datasource = DriverManagerDataSource(configuration.url, configuration.username, configuration.password)
                val service = BootstrapAdminRunner(JdbcTemplate(datasource), Argon2PasswordHasher(),
                    TransactionTemplate(DataSourceTransactionManager(datasource)))
                service.bootstrap(email, password)
            }.run()
            println("Offline initial-admin bootstrap completed")
        } catch (_: Exception) {
            // Driver/SQL exception messages may include credentials or supplied identity data.
            System.err.println("Offline initial-admin bootstrap refused")
            exitProcess(78)
        }
    }
}

internal interface BootstrapAdminConsole {
    fun readEmail(): String?
    fun readPassword(): CharArray?
}

internal class BootstrapAdminConsoleSession(
    private val console: BootstrapAdminConsole,
    private val bootstrap: (String, CharArray) -> Unit,
) {
    fun run() {
        val email = console.readEmail() ?: error("BOOTSTRAP_EMAIL_REQUIRED")
        val password = console.readPassword() ?: error("BOOTSTRAP_PASSWORD_REQUIRED")
        try { bootstrap(email, password) } finally { password.fill('\u0000') }
    }
}

internal class BootstrapDatabaseConfiguration private constructor(val url: String, val username: String, val password: String) {
    companion object {
        fun fromEnvironment(environment: Map<String, String>): BootstrapDatabaseConfiguration {
            require(environment.keys.none { it.startsWith("STORECORE_DB_") || it.startsWith("STORECORE_MIGRATION_DB_") }) {
                "Runtime and migration database environment is not supported"
            }
            require(environment.keys.none { isOverride(it) }) { "Bootstrap configuration overrides are not supported" }
            fun required(name: String) = requireNotNull(environment[name]?.takeIf(String::isNotBlank)) { "$name is required" }
            val url = required("STORECORE_BOOTSTRAP_DB_URL")
            val username = required("STORECORE_BOOTSTRAP_DB_USERNAME")
            val password = required("STORECORE_BOOTSTRAP_DB_PASSWORD")
            require(Regex("jdbc:postgresql://([A-Za-z0-9.-]+|\\[[0-9A-Fa-f:]+\\])(:[0-9]+)?/[A-Za-z0-9_][A-Za-z0-9_.-]*").matches(url)) {
                "STORECORE_BOOTSTRAP_DB_URL must be a plain PostgreSQL JDBC URL"
            }
            return BootstrapDatabaseConfiguration(url, username, password)
        }

        private fun isOverride(name: String): Boolean =
            name.startsWith("SPRING_DATASOURCE_") || name.startsWith("SPRING_FLYWAY_") ||
                name.startsWith("SPRING_CONFIG_") || name == "SPRING_APPLICATION_JSON" ||
                name.startsWith("FLYWAY_") || name.uppercase().replace('.', '_').startsWith("LOADER_") ||
                name in setOf("JAVA_TOOL_OPTIONS", "JDK_JAVA_OPTIONS", "_JAVA_OPTIONS")
    }
}
