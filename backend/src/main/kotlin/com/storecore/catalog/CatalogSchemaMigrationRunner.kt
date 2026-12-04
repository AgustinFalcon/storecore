package com.storecore.catalog

import org.flywaydb.core.Flyway
import org.flywaydb.core.api.output.MigrateResult

/** Offline database migration entry point. It never starts Spring or an HTTP listener. */
object CatalogSchemaMigrationRunner {
    @JvmStatic
    fun main(args: Array<String>) {
        require(args.isEmpty()) { "Catalog migration does not accept arguments" }
        val environment = System.getenv()
        require(environment.keys.none { it.startsWith("STORECORE_DB_") || it.startsWith("STORECORE_BOOTSTRAP_DB_") }) {
            "Runtime or bootstrap database environment is not supported"
        }
        require(environment.keys.none { isOverride(it) }) {
            "Migration configuration overrides are not supported"
        }
        val result = migrate(
            requiredEnvironment("STORECORE_MIGRATION_DB_URL"),
            requiredEnvironment("STORECORE_MIGRATION_DB_USERNAME"),
            requiredEnvironment("STORECORE_MIGRATION_DB_PASSWORD"),
        )
        println("StoreCore catalog migration completed at version ${result.targetSchemaVersion}")
    }

    internal fun migrate(url: String, username: String, password: String): MigrateResult {
        require(Regex("jdbc:postgresql://([A-Za-z0-9.-]+|\\[[0-9A-Fa-f:]+\\])(:[0-9]+)?/[A-Za-z0-9_][A-Za-z0-9_.-]*").matches(url)) {
            "STORECORE_MIGRATION_DB_URL must be a plain PostgreSQL JDBC URL"
        }
        return Flyway.configure()
            .dataSource(url, username, password)
            .locations("classpath:db/migration")
            .load()
            .migrate()
    }

    private fun requiredEnvironment(name: String): String =
        requireNotNull(System.getenv(name)?.takeIf(String::isNotBlank)) { "$name is required" }

    private fun isOverride(name: String): Boolean =
        name.startsWith("SPRING_DATASOURCE_") || name.startsWith("SPRING_FLYWAY_") ||
            name.startsWith("SPRING_CONFIG_") || name == "SPRING_APPLICATION_JSON" ||
            name.startsWith("FLYWAY_") || name.uppercase().replace('.', '_').startsWith("LOADER_") ||
            name in setOf("JAVA_TOOL_OPTIONS", "JDK_JAVA_OPTIONS", "_JAVA_OPTIONS")
}
