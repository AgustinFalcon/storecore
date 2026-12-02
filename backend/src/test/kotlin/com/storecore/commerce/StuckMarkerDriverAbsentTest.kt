package com.storecore.commerce

import com.storecore.commerce.infrastructure.mporders.MpOrderApplicationWorker
import com.storecore.commerce.infrastructure.mporders.StuckMarkerRecoverDriver
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.springframework.scheduling.annotation.Scheduled
import java.nio.file.Files
import java.nio.file.Path
import kotlin.io.path.extension
import kotlin.streams.asSequence

/**
 * E34-B stuck-marker RED item 1 (post-GREEN): exactly one authorized SYSTEM `@Scheduled`
 * sibling selects the stuck marker and calls `recover`. No public/admin recover route.
 * No second competing scheduler shape. [MpOrderApplicationWorker] is not that driver.
 */
class StuckMarkerDriverAbsentTest {
    @Test
    fun `sole authorized stuck marker driver is the SYSTEM scheduled sibling`() {
        assertTrue(StuckMarkerRecoverDriver::class.java.getAnnotation(Scheduled::class.java) == null)
        val tick = StuckMarkerRecoverDriver::class.java.declaredMethods.single { it.name == "tick" }
        assertTrue(tick.isAnnotationPresent(Scheduled::class.java))
        assertFalse(MpOrderApplicationWorker::class.java.declaredMethods.any { method ->
            method.name.contains("recover", ignoreCase = true) ||
                method.isAnnotationPresent(Scheduled::class.java) && method.name != "tick"
        })
        val workerTick = MpOrderApplicationWorker::class.java.declaredMethods.single { it.name == "tick" }
        assertTrue(workerTick.isAnnotationPresent(Scheduled::class.java))
    }

    @Test
    fun `no production controller exposes a recover route for checkout attempts`() {
        val commerceRoot = Path.of("src/main/kotlin/com/storecore/commerce")
        val routeHint = Regex("""@(?:Get|Post|Put|Delete|Patch|Request)Mapping\([^)]*(?:recover|stuck.?marker)""", RegexOption.IGNORE_CASE)
        val sources = Files.walk(commerceRoot).use { paths ->
            paths.asSequence().filter { Files.isRegularFile(it) && it.extension == "kt" }.toList()
        }
        assertTrue(sources.isNotEmpty())
        val hits = sources.mapNotNull { source ->
            val relative = commerceRoot.relativize(source).toString().replace('\\', '/')
            if (routeHint.containsMatchIn(Files.readString(source))) relative else null
        }
        assertEquals(emptyList<String>(), hits)
        assertFalse(Files.exists(Path.of("src/main/kotlin/com/storecore/commerce/infrastructure/mporders/StuckMarkerRecoverController.kt")))
    }

    @Test
    fun `production sources have exactly one stuck marker recover scheduled caller`() {
        val root = Path.of("src/main/kotlin/com/storecore")
        val driverRelative = "commerce/infrastructure/mporders/StuckMarkerRecoverDriver.kt"
        val marker = Regex("RECOVER_SEARCH_IN_FLIGHT|RecoverSearchMarker\\.IN_FLIGHT")
        val recoverCall = Regex("\\.recover\\s*\\(")
        val scheduled = Regex("@Scheduled")
        val sources = Files.walk(root).use { paths ->
            paths.asSequence().filter { Files.isRegularFile(it) && it.extension == "kt" }.toList()
        }
        assertTrue(sources.isNotEmpty())
        val scheduledMarkerCallers = sources.mapNotNull { source ->
            val relative = root.relativize(source).toString().replace('\\', '/')
            val text = Files.readString(source)
            val selectsMarker = marker.containsMatchIn(text)
            val callsRecover = recoverCall.containsMatchIn(text)
            val isScheduled = scheduled.containsMatchIn(text)
            if (selectsMarker && callsRecover && isScheduled) relative else null
        }
        assertEquals(listOf(driverRelative), scheduledMarkerCallers)
        val workerSource = Files.readString(root.resolve("commerce/infrastructure/mporders/MpOrderApplicationWorker.kt"))
        assertFalse(marker.containsMatchIn(workerSource))
        assertFalse(recoverCall.containsMatchIn(workerSource))
    }
}
