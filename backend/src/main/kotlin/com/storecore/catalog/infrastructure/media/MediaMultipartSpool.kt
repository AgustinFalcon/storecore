package com.storecore.catalog.infrastructure.media

import jakarta.annotation.PostConstruct
import org.springframework.beans.factory.annotation.Value
import org.springframework.stereotype.Component
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.Path
import java.nio.file.attribute.PosixFilePermissions

@Component
class MediaMultipartSpool(
    @Value("\${storecore.media.spool-dir:}") configured: String,
) {
    val directory: Path = if (configured.isBlank()) {
        Path.of(System.getProperty("java.io.tmpdir"), "storecore-media-spool")
    } else {
        Path.of(configured)
    }

    @PostConstruct
    fun createDedicatedDirectory() {
        if (Files.exists(directory, LinkOption.NOFOLLOW_LINKS) && Files.isSymbolicLink(directory)) {
            error("media spool must not be a symbolic link")
        }
        Files.createDirectories(directory)
        Files.setPosixFilePermissions(directory, DIR)
        check(Files.getPosixFilePermissions(directory) == DIR)
    }

    companion object {
        private val DIR = PosixFilePermissions.fromString("rwx------")
    }
}
