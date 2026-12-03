package com.storecore.catalog.media

import com.storecore.catalog.infrastructure.media.MediaMultipartSpool
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import org.springframework.util.unit.DataSize
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.attribute.PosixFilePermission

class MediaMultipartSpoolTest {
    @Test
    fun `dedicated directory is owner-only and not group or other executable`(@TempDir root: Path) {
        val directory = root.resolve("spool")
        val spool = MediaMultipartSpool(directory.toString())
        spool.createDedicatedDirectory()
        assertTrue(Files.isDirectory(spool.directory))
        val permissions = Files.getPosixFilePermissions(spool.directory)
        assertTrue(permissions.contains(PosixFilePermission.OWNER_EXECUTE))
        assertFalse(permissions.contains(PosixFilePermission.GROUP_EXECUTE))
        assertFalse(permissions.contains(PosixFilePermission.OTHERS_EXECUTE))
        assertFalse(permissions.contains(PosixFilePermission.GROUP_READ))
        assertFalse(permissions.contains(PosixFilePermission.OTHERS_READ))
        assertFalse(permissions.contains(PosixFilePermission.GROUP_WRITE))
        assertFalse(permissions.contains(PosixFilePermission.OTHERS_WRITE))
        assertEquals(directory, spool.directory)
    }

    @Test
    fun `a symbolic link spool fails closed`(@TempDir root: Path) {
        val target = Files.createDirectories(root.resolve("real"))
        val link = root.resolve("link")
        Files.createSymbolicLink(link, target)
        assertThrows(IllegalStateException::class.java) {
            MediaMultipartSpool(link.toString()).createDedicatedDirectory()
        }
    }

    @Test
    fun `spring multipart YAML uses a DataSize suffix this runtime binds`() {
        assertEquals(10L * 1024 * 1024, DataSize.parse("10MB").toBytes())
        assertThrows(IllegalArgumentException::class.java) { DataSize.parse("10MiB") }
        val yaml = Files.readString(Path.of("src/main/resources/application.yml"))
        assertTrue(yaml.contains("max-file-size: 10MB"))
        assertTrue(yaml.contains("max-request-size: 10MB"))
        assertFalse(yaml.contains("10MiB"))
    }
}
