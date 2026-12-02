package com.storecore.commerce

import com.storecore.commerce.infrastructure.mporders.StuckMarkerRecoverDriver
import com.storecore.schema.LoyaltyTerminalSettleSupport
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.springframework.stereotype.Controller
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RestController
import java.nio.file.Files
import java.nio.file.Path
import java.sql.SQLException
import kotlin.io.path.extension
import kotlin.streams.asSequence

/**
 * E34-B stuck-marker RED item 6: driver is SYSTEM/internal only; no new public route;
 * runtime gains no new DML/EXECUTE on loyalty settle functions.
 */
class StuckMarkerDriverLeastPrivilegeTest {
    @Test
    fun `driver is not a controller and never decides as a non-SYSTEM actor`() {
        val type = StuckMarkerRecoverDriver::class.java
        assertFalse(type.isAnnotationPresent(Controller::class.java))
        assertFalse(type.isAnnotationPresent(RestController::class.java))
        assertFalse(type.isAnnotationPresent(RequestMapping::class.java))
        val source = Files.readString(
            Path.of("src/main/kotlin/com/storecore/commerce/infrastructure/mporders/StuckMarkerRecoverDriver.kt"),
        )
        assertTrue(source.contains("CapabilityActor.System"))
        assertFalse(Regex("CapabilityActor\\.(User|Customer)").containsMatchIn(source))
        assertFalse(source.contains("loyalty_terminal_settle"))
    }

    @Test
    fun `no production route maps recover for stuck markers`() {
        val root = Path.of("src/main/kotlin/com/storecore/commerce")
        val routeHint = Regex("""@(?:Get|Post|Put|Delete|Patch|Request)Mapping\([^)]*(?:recover|stuck.?marker)""", RegexOption.IGNORE_CASE)
        val sources = Files.walk(root).use { paths ->
            paths.asSequence().filter { Files.isRegularFile(it) && it.extension == "kt" }.toList()
        }
        sources.forEach { source ->
            assertFalse(routeHint.containsMatchIn(Files.readString(source)), source.toString())
        }
    }

    @Test
    fun `runtime still lacks settle execute and e30 dml after the driver cut`() =
        LoyaltyTerminalSettleSupport.withDatabase { pg, db ->
            LoyaltyTerminalSettleSupport.migration(pg).migrate()
            db.execute("CREATE ROLE stuck_marker_public_probe NOLOGIN")
            db.execute("CREATE ROLE stuck_marker_inherited_probe NOLOGIN INHERIT")
            db.execute("GRANT storecore_runtime TO stuck_marker_inherited_probe")
            try {
                for (role in listOf("storecore_runtime", "stuck_marker_public_probe", "stuck_marker_inherited_probe")) {
                    assertFalse(
                        db.queryForObject(
                            "SELECT has_function_privilege(?,'public.loyalty_terminal_settle_v1(jsonb)','EXECUTE')",
                            Boolean::class.java,
                            role,
                        )!!,
                    )
                    assertFalse(
                        db.queryForObject(
                            "SELECT has_table_privilege(?,'public.loyalty_terminal_settlement_receipts_e30','INSERT')",
                            Boolean::class.java,
                            role,
                        )!!,
                    )
                }
                db.dataSource!!.connection.use { connection ->
                    connection.createStatement().use { statement ->
                        statement.execute("SET ROLE storecore_runtime")
                        assertEquals(
                            "42501",
                            org.junit.jupiter.api.Assertions.assertThrows(SQLException::class.java) {
                                statement.execute("SELECT public.loyalty_terminal_settle_v1('{}'::jsonb)")
                            }.sqlState,
                        )
                    }
                }
            } finally {
                db.execute("DROP ROLE stuck_marker_inherited_probe")
                db.execute("DROP ROLE stuck_marker_public_probe")
            }
        }
}
