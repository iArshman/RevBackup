package com.revbackup.core.crypto

import java.io.File
import java.io.IOException
import java.io.RandomAccessFile
import java.nio.file.Files
import java.nio.file.StandardCopyOption

/**
 * Crash-safe atomic file replacement helper shared by `:core:crypto` and archive engines
 * so `:core:crypto` maintains zero dependency on archive/engine modules.
 */
object RevAtomicFile {
    fun atomicReplaceFile(tmpFile: File, targetFile: File, fsyncFile: Boolean = true) {
        targetFile.parentFile?.mkdirs()
        if (fsyncFile) {
            runCatching {
                RandomAccessFile(tmpFile, "rw").use { it.fd.sync() }
            }
        }
        val moved = runCatching {
            Files.move(
                tmpFile.toPath(),
                targetFile.toPath(),
                StandardCopyOption.REPLACE_EXISTING,
                StandardCopyOption.ATOMIC_MOVE
            )
            true
        }.getOrElse {
            runCatching {
                Files.move(
                    tmpFile.toPath(),
                    targetFile.toPath(),
                    StandardCopyOption.REPLACE_EXISTING
                )
                true
            }.getOrDefault(false)
        }
        if (!moved) {
            if (!tmpFile.renameTo(targetFile)) {
                val sibling = File(targetFile.parentFile, ".${targetFile.name}.root-${System.nanoTime()}")
                try {
                    tmpFile.copyTo(sibling, overwrite = true)
                    runCatching { RandomAccessFile(sibling, "rw").use { it.fd.sync() } }
                    val siblingMoved = runCatching {
                        Files.move(
                            sibling.toPath(),
                            targetFile.toPath(),
                            StandardCopyOption.REPLACE_EXISTING,
                            StandardCopyOption.ATOMIC_MOVE
                        )
                        true
                    }.getOrElse {
                        runCatching {
                            Files.move(sibling.toPath(), targetFile.toPath(), StandardCopyOption.REPLACE_EXISTING)
                            true
                        }.getOrElse { sibling.renameTo(targetFile) }
                    }
                    if (!siblingMoved) {
                        throw IOException("ERR_IO: Failed to replace ${targetFile.absolutePath}")
                    }
                } finally {
                    if (sibling.exists()) sibling.delete()
                    runCatching { tmpFile.delete() }
                }
            }
        }
    }
}
