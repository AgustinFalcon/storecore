
package com.storecore.loyalty.infrastructure

import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.nio.file.Files
import java.nio.file.Path
import kotlin.io.path.extension
import kotlin.streams.asSequence

/** Plan item 11: settlement remains unannotated with zero production callers. */
class LoyaltyTerminalSettlementDormancyTest {
    @Test fun `no settlement jdbc spring registration or production callers`() {
        val root = Path.of("src/main/kotlin/com/storecore")
        val references = Regex("\\b(?:loyalty_terminal_settle_v1|JdbcLoyaltyTerminalSettle|LoyaltyTerminalSettleCommands)\\b")
        val sources = Files.walk(root).use { paths ->
            paths.asSequence().filter { Files.isRegularFile(it) && it.extension == "kt" }.toList()
        }
        assertTrue(sources.isNotEmpty())
        sources.forEach { source ->
            assertFalse(references.containsMatchIn(Files.readString(source)), source.toString())
        }
    }
}
