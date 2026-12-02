package com.storecore.catalog.media

import com.storecore.catalog.infrastructure.media.MediaMultipartSpool
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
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
}
