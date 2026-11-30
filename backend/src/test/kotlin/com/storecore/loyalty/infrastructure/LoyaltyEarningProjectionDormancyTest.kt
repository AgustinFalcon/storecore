package com.storecore.loyalty.infrastructure

import com.storecore.loyalty.application.LoyaltyEarningProjectionCommands
import com.storecore.loyalty.application.LoyaltyEarningProjectionPort
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.springframework.context.annotation.Bean
import org.springframework.core.io.support.PathMatchingResourcePatternResolver
import org.springframework.core.type.classreading.CachingMetadataReaderFactory
import org.springframework.util.ClassUtils
import java.nio.file.Files
import java.nio.file.Path
import kotlin.io.path.extension
import kotlin.streams.asSequence

/** E2 prepares an owner-only writer; E3 and a later activation cut own every production invoker. */
class LoyaltyEarningProjectionDormancyTest {
    private val dormantTypes = listOf(
        JdbcLoyaltyEarningProjection::class.java,
        LoyaltyEarningProjectionCommands::class.java,
    )

    @Test
    fun `projection adapter and orchestration have no Spring registration or scheduled methods`() {
        dormantTypes.forEach { type ->
            assertTrue(type.declaredAnnotations.none { it.annotationClass.java.name.startsWith("org.springframework.") },
                "${type.name} must remain explicitly constructed")
            type.declaredMethods.forEach { method ->
                assertTrue(method.declaredAnnotations.none { it.annotationClass.java.name.startsWith("org.springframework.") },
                    "${type.name}.${method.name} must not become a bean, route or scheduled invoker")
            }
        }
    }

    @Test
    fun `production bean factories cannot register projection implementation orchestration or port`() {
        val resolver = PathMatchingResourcePatternResolver(javaClass.classLoader)
        val metadata = CachingMetadataReaderFactory(resolver)
        val prohibited = dormantTypes + LoyaltyEarningProjectionPort::class.java
        val productionClasses = resolver.getResources("classpath*:com/storecore/**/*.class")
            .filterNot { it.url.path.replace('\\', '/').contains("/test-classes/") }
        assertTrue(productionClasses.isNotEmpty(), "expected compiled production classes")
        productionClasses.forEach { resource ->
            val type = metadata.getMetadataReader(resource).annotationMetadata
            type.getAnnotatedMethods(Bean::class.java.name).forEach { method ->
                val returnedType = ClassUtils.forName(method.returnTypeName, javaClass.classLoader)
                assertFalse(prohibited.any { it.isAssignableFrom(returnedType) },
                    "${type.className}.${method.methodName} must not register a dormant projection type")
            }
        }
    }

    @Test
    fun `production sources contain no projection invoker or alternate SQL entry point`() {
        val root = Path.of("src/main/kotlin/com/storecore")
        val implementationFiles = setOf(
            "loyalty/application/LoyaltyEarningProjectionCommands.kt",
            "loyalty/infrastructure/JdbcLoyaltyEarningProjection.kt",
        )
        val references = Regex("\\b(?:LoyaltyEarningProjectionCommands|LoyaltyEarningProjectionPort|JdbcLoyaltyEarningProjection|loyalty_project_unbound_earning)\\b")
        val sources = Files.walk(root).use { paths ->
            paths.asSequence().filter { Files.isRegularFile(it) && it.extension == "kt" }.toList()
        }
        assertTrue(sources.isNotEmpty(), "expected production Kotlin sources")
        sources.forEach { source ->
            val relative = root.relativize(source).toString().replace('\\', '/')
            if (relative !in implementationFiles) {
                assertFalse(references.containsMatchIn(Files.readString(source)),
                    "$relative must not introduce a projection bean, caller or SQL invoker before activation")
            }
        }
    }
}
