package com.revbackup.core.archive

import com.github.luben.zstd.ZstdInputStream
import com.github.luben.zstd.ZstdOutputStream
import com.revbackup.core.crypto.RevVaultCrypto
import com.revbackup.core.security.RevSecurityGuards
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.EOFException
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.FilterOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.DigestInputStream
import java.security.MessageDigest
import java.util.UUID
import java.util.zip.GZIPInputStream
import java.util.zip.GZIPOutputStream


internal fun RevArchiveEngine.unpackArchiveToTargetsImpl(
        archiveFile: File,
        targets: List<RevArchiveEngine.RestoreTarget>,
        passphrase: String = "",
        cleanRestore: Boolean = false,
        skipExisting: Boolean = false,
        excludeRelPaths: Set<String> = emptySet(),
        stagingParentDir: File? = null,
        expectedSha256: String = "",
        isCancelled: () -> Boolean = { false },
        onWarning: (String) -> Unit = {},
        onProgress: (percent: Int, currentItem: String, bytesDone: Long, totalBytes: Long) -> Unit = { _, _, _, _ -> }
    ): RevArchiveEngine.ArchiveStats {
        require(archiveFile.exists()) { "ERR_NOT_FOUND: Archive not found at ${archiveFile.absolutePath}" }
        val isEncrypted = RevVaultCrypto.isEncryptedContainer(archiveFile)
        if (isEncrypted && passphrase.isBlank()) {
            throw SecurityException("ERR_CRYPTO: Encrypted archive requires a passphrase")
        }
        val trimmedExpectedSha = expectedSha256.trim()
        if (trimmedExpectedSha.isEmpty()) {
            val baseInput: InputStream = if (isEncrypted) {
                RevVaultCrypto.openDecryptingStream(archiveFile, passphrase)
            } else {
                BufferedInputStream(FileInputStream(archiveFile), IO_BUFFER_SIZE)
            }
            return baseInput.use { stream ->
                unpackStreamToTargets(
                    rawInputStream = stream,
                    isAlreadyDecrypted = true,
                    encryptedFlag = isEncrypted,
                    totalArchiveBytesHint = archiveFile.length().coerceAtLeast(1L),
                    archiveNameHint = archiveFile.name,
                    targets = targets,
                    passphrase = "",
                    cleanRestore = cleanRestore,
                    skipExisting = skipExisting,
                    excludeRelPaths = excludeRelPaths,
                    stagingParentDir = stagingParentDir ?: archiveFile.parentFile,
                    isCancelled = isCancelled,
                    onWarning = onWarning,
                    onProgress = onProgress
                )
            }
        }

        val shaDigest = MessageDigest.getInstance("SHA-256")
        var computedSha = ""
        return DigestInputStream(BufferedInputStream(FileInputStream(archiveFile), IO_BUFFER_SIZE), shaDigest).use { digestIn ->
            val nonClosing = NonClosingInputStream(digestIn)
            val baseInput: InputStream = if (isEncrypted) {
                RevVaultCrypto.openDecryptingStream(nonClosing, passphrase)
            } else {
                nonClosing
            }
            val stats = unpackStreamToTargets(
                rawInputStream = baseInput,
                isAlreadyDecrypted = true,
                encryptedFlag = isEncrypted,
                totalArchiveBytesHint = archiveFile.length().coerceAtLeast(1L),
                archiveNameHint = archiveFile.name,
                targets = targets,
                passphrase = "",
                cleanRestore = cleanRestore,
                skipExisting = skipExisting,
                excludeRelPaths = excludeRelPaths,
                stagingParentDir = stagingParentDir ?: archiveFile.parentFile,
                preCommitVerify = {
                    val drainBuf = ByteArray(64 * 1024)
                    while (digestIn.read(drainBuf) >= 0) {
                        // Drain trailing skippable index footer bytes so SHA-256 covers 100% of file before commit
                    }
                    computedSha = shaDigest.digest().joinToString("") { "%02x".format(it) }
                    if (!computedSha.equals(trimmedExpectedSha, ignoreCase = true)) {
                        throw SecurityException(
                            "ERR_VERIFY: Checksum mismatch for ${archiveFile.name} (expected $trimmedExpectedSha, got $computedSha)"
                        )
                    }
                },
                isCancelled = isCancelled,
                onWarning = onWarning,
                onProgress = onProgress
            )
            stats.copy(archiveSha256 = computedSha)
        }
    }

    /**
     * Zero-copy stream / `ParcelFileDescriptor` restore pipeline supporting `FULL_RESTORE` ([cleanRestore] = true),
     * `OVERWRITE` ([cleanRestore] = false, [skipExisting] = false), and `MISSING_ONLY` ([skipExisting] = true).
     */
internal fun RevArchiveEngine.unpackStreamToTargetsImpl(
        rawInputStream: InputStream,
        isAlreadyDecrypted: Boolean = false,
        encryptedFlag: Boolean = false,
        totalArchiveBytesHint: Long = 1L,
        archiveNameHint: String = "archive",
        targets: List<RevArchiveEngine.RestoreTarget>,
        passphrase: String = "",
        cleanRestore: Boolean = false,
        skipExisting: Boolean = false,
        excludeRelPaths: Set<String> = emptySet(),
        stagingParentDir: File? = null,
        preCommitVerify: (() -> Unit)? = null,
        isCancelled: () -> Boolean = { false },
        onWarning: (String) -> Unit = {},
        onProgress: (percent: Int, currentItem: String, bytesDone: Long, totalBytes: Long) -> Unit = { _, _, _, _ -> }
    ): RevArchiveEngine.ArchiveStats {
        val targetMap = targets.associateBy { it.archivePrefix.trim('/') }
        for (target in targets) {
            if (target.requireExplicitOwnership && (target.targetUid <= 0 || target.targetGid <= 0)) {
                throw IllegalStateException(
                    "ERR_UID_NOT_FOUND: Refusing restore into ${target.targetDir.absolutePath} without valid current UID/GID (got uid=${target.targetUid}, gid=${target.targetGid})"
                )
            }
        }

        val warnings = mutableListOf<String>()
        var entries = 0
        var skippedSpecial = 0
        var skippedExistingCount = 0
        var bytesDone = 0L
        val ioBuf = ByteArray(IO_BUFFER_SIZE)
        val stageDirs = linkedMapOf<RevArchiveEngine.RestoreTarget, File>()
        val stageInsideTarget = HashMap<RevArchiveEngine.RestoreTarget, Boolean>()
        val isDirectMediaByTarget = HashMap<RevArchiveEngine.RestoreTarget, Boolean>()
        val directMediaGidByTarget = HashMap<RevArchiveEngine.RestoreTarget, Int>()
        val hasSymlinkInStage = HashMap<RevArchiveEngine.RestoreTarget, Boolean>()
        val createdStageDirs = HashMap<RevArchiveEngine.RestoreTarget, HashSet<String>>()
        val nonSymlinkCountByTarget = HashMap<RevArchiveEngine.RestoreTarget, Int>()
        val selinuxRecordedCountByTarget = HashMap<RevArchiveEngine.RestoreTarget, Int>()
        val entryMetaByTarget = HashMap<RevArchiveEngine.RestoreTarget, LinkedHashMap<String, StagedEntryMeta>>()

        fun warn(msg: String) {
            warnings.add(msg)
            onWarning(msg)
        }

        fun resolveUidGid(target: RevArchiveEngine.RestoreTarget, relPath: String): Pair<Int, Int> {
            val isDirectMedia = isDirectMediaByTarget[target] == true
            val isCache = relPath.startsWith("cache/") || relPath == "cache" ||
                relPath.startsWith("code_cache/") || relPath == "code_cache"
            val uid = when {
                isDirectMedia -> 1023
                target.targetUid > 0 -> target.targetUid
                else -> -1
            }
            val gid = when {
                isDirectMedia -> directMediaGidByTarget[target] ?: 1023
                target.targetGid <= 0 -> -1
                isCache && target.cacheGid > 0 -> target.cacheGid
                else -> target.targetGid
            }
            return uid to gid
        }

        // Merge-extract writes directly into targetDir via atomic per-file temp+rename
        // (no staging dir, no wipe; existing files remain untouched on error). Keep staging only for cleanRestore
        // or when a caller explicitly requests preCommitVerify (e.g. standalone whole-file SHA verification).
        val directMergeMode = !cleanRestore && preCommitVerify == null

        try {
            for (target in targets) {
                target.targetDir.mkdirs()
                val directMedia = RevPosixFs.isDirectMediaBackingPath(target.targetDir)
                isDirectMediaByTarget[target] = directMedia
                directMediaGidByTarget[target] = if (target.targetGid in setOf(1023, 1078, 1079)) target.targetGid else 1023
                if (directMergeMode) {
                    stageDirs[target] = target.targetDir
                    stageInsideTarget[target] = true
                } else {
                    val insideWritable = target.targetDir.exists() && target.targetDir.isDirectory && target.targetDir.canWrite()
                    val parent = if (insideWritable) {
                        target.targetDir
                    } else {
                        target.targetDir.parentFile?.takeIf { it.exists() && it.canWrite() }
                            ?: stagingParentDir?.takeIf { it.exists() || it.mkdirs() }
                            ?: target.targetDir.parentFile
                            ?: target.targetDir
                    }
                    val stage = File(parent, ".rev_stage_${UUID.randomUUID().toString().take(8)}")
                    stage.mkdirs()
                    stageDirs[target] = stage
                    stageInsideTarget[target] = (parent == target.targetDir)
                }
                hasSymlinkInStage[target] = false
                createdStageDirs[target] = HashSet()
                entryMetaByTarget[target] = LinkedHashMap()
            }

            val totalArchiveSize = totalArchiveBytesHint.coerceAtLeast(1L)
            val baseInput: InputStream = if (!isAlreadyDecrypted && passphrase.isNotBlank()) {
                RevVaultCrypto.openDecryptingStream(rawInputStream, passphrase)
            } else {
                rawInputStream
            }
            val isEncrypted = encryptedFlag || (!isAlreadyDecrypted && passphrase.isNotBlank())

            val pendingXattrsByFile = linkedMapOf<File, Map<String, ByteArray>>()
            val pendingSelinuxByFile = linkedMapOf<File, Pair<RevArchiveEngine.RestoreTarget, String>>()
            var sawEndOfArchive = false
            baseInput.use { cipherOrRaw ->
                val buffered = BufferedInputStream(cipherOrRaw, IO_BUFFER_SIZE)
                openDecompressStream(buffered).use { tarStream ->
                    val headerBuf = ByteArray(RevTarWire.TAR_BLOCK)
                    val secondZeroBuf = ByteArray(RevTarWire.TAR_BLOCK)
                    var pendingLongName: String? = null
                    var pendingLongLink: String? = null
                    var pendingPax: Map<String, ByteArray>? = null

                    while (RevTarWire.readExact(tarStream, headerBuf)) {
                        if (isCancelled()) throw InterruptedException("ERR_CANCELLED: Restore cancelled")
                        if (RevTarWire.isZeroBlock(headerBuf)) {
                            if (RevTarWire.readExact(tarStream, secondZeroBuf) && RevTarWire.isZeroBlock(secondZeroBuf)) {
                                sawEndOfArchive = true
                                break
                            }
                            throw EOFException("ERR_TRUNCATED_ARCHIVE: Missing second TAR end-of-archive zero block")
                        }
                        if (!RevTarWire.verifyUstarHeaderChecksum(headerBuf)) {
                            throw IOException("ERR_CORRUPT_ARCHIVE: Invalid TAR header checksum")
                        }

                        val hdr = RevTarWire.parseUstarHeader(headerBuf)
                        val type = hdr.typeFlag

                        if (type == 'x'.code.toByte()) {
                            val paxBytes = readEntryBytes(tarStream, hdr.size)
                            skipTarPadding(tarStream, hdr.size, ioBuf)
                            pendingPax = RevTarWire.parsePaxPayloadBinary(paxBytes)
                            continue
                        }
                        if (type == 'g'.code.toByte()) {
                            skipPayloadAndPadding(tarStream, hdr.size, ioBuf)
                            continue
                        }
                        if (type == 'L'.code.toByte()) {
                            val nameBytes = readEntryBytes(tarStream, hdr.size)
                            skipTarPadding(tarStream, hdr.size, ioBuf)
                            pendingLongName = String(nameBytes, Charsets.UTF_8).trimEnd('\u0000', '\n')
                            continue
                        }
                        if (type == 'K'.code.toByte()) {
                            val linkBytes = readEntryBytes(tarStream, hdr.size)
                            skipTarPadding(tarStream, hdr.size, ioBuf)
                            pendingLongLink = String(linkBytes, Charsets.UTF_8).trimEnd('\u0000', '\n')
                            continue
                        }

                        val pax = pendingPax
                        val longName = pendingLongName
                        val longLink = pendingLongLink
                        pendingPax = null
                        pendingLongName = null
                        pendingLongLink = null

                        val sparseSpec = RevTarWire.parseSparsePax(pax)
                        val rawName = sparseSpec?.realName?.takeIf { it.isNotBlank() }
                            ?: pax?.get("path")?.let { String(it, Charsets.UTF_8) }
                            ?: longName
                            ?: hdr.name
                        val linkName = pax?.get("linkpath")?.let { String(it, Charsets.UTF_8) } ?: longLink ?: hdr.linkName
                        val entrySize = pax?.get("size")?.let { String(it, Charsets.UTF_8).toLongOrNull() } ?: hdr.size
                        val selinux = pax?.get(RevTarWire.PAX_SELINUX_KEY)?.let { String(it, Charsets.UTF_8) }
                        val entryXattrs = pax?.entries
                            ?.filter { it.key.startsWith(RevTarWire.PAX_XATTR_PREFIX) && it.key != RevTarWire.PAX_SELINUX_KEY }
                            ?.associate { it.key.removePrefix(RevTarWire.PAX_XATTR_PREFIX) to it.value }
                            .orEmpty()

                        val isSupportedType = type == '0'.code.toByte() ||
                            type == 0.toByte() ||
                            type == '5'.code.toByte() ||
                            type == '2'.code.toByte() ||
                            (sparseSpec != null)
                        if (!isSupportedType) {
                            skippedSpecial++
                            val kindDesc = when (type.toInt().toChar()) {
                                '1' -> "hardlink"
                                '3' -> "char-device"
                                '4' -> "block-device"
                                '6' -> "fifo"
                                's', 'S' -> "socket"
                                else -> "type=${type.toInt()}"
                            }
                            warn("Skipped unsupported TAR entry ($kindDesc): $rawName")
                            skipPayloadAndPadding(tarStream, entrySize, ioBuf)
                            continue
                        }

                        val safeFull = RevSecurityGuards.sanitizeArchiveEntry(rawName)
                            ?: throw SecurityException("ERR_UNSAFE_ARCHIVE: Rejected path '$rawName'")

                        val matched = matchTarget(safeFull, targetMap)
                        if (matched == null) {
                            skipPayloadAndPadding(tarStream, entrySize, ioBuf)
                            continue
                        }

                        val (target, relPath) = matched
                        val extractRoot = stageDirs.getValue(target)
                        val stageHasSym = hasSymlinkInStage[target] == true
                        val touchesReservedLib = relPath == "lib" || relPath.startsWith("lib/")
                        // relPath is already sanitized (no "..", no leading "/", no NUL). Avoid expensive
                        // per-file canonicalPath syscalls unless symlinks exist in staging or path hits `lib`.
                        val outFile = if (stageHasSym || touchesReservedLib) {
                            RevSecurityGuards.requirePathUnderTarget(extractRoot, relPath)
                        } else {
                            File(extractRoot, relPath)
                        }
                        val finalDestCheck = if (skipExisting || touchesReservedLib || type == '2'.code.toByte() || entryXattrs.isNotEmpty() || !selinux.isNullOrBlank()) {
                            RevSecurityGuards.requirePathUnderTarget(target.targetDir, relPath)
                        } else {
                            File(target.targetDir, relPath)
                        }
                        if (type != '5'.code.toByte() &&
                            (relPath in excludeRelPaths || (skipExisting && RevPosixFs.isReadableLinkOrFile(finalDestCheck)))
                        ) {
                            skippedExistingCount++
                            skipPayloadAndPadding(tarStream, entrySize, ioBuf)
                            continue
                        }
                        val targetMeta = entryMetaByTarget.getValue(target)
                        val dirSet = createdStageDirs.getValue(target)
                        val (uid, gid) = resolveUidGid(target, relPath)
                        val isDirectMedia = isDirectMediaByTarget[target] == true

                        when {
                            type == '5'.code.toByte() -> {
                                if (dirSet.add(relPath)) {
                                    outFile.mkdirs()
                                }
                                val dirMode = if (isDirectMedia) {
                                    (if (hdr.mode > 0) hdr.mode else 0b111_111_101) or 0b111_111_000
                                } else {
                                    hdr.mode
                                }
                                targetMeta[relPath] = StagedEntryMeta(
                                    kind = RevPosixFs.PosixFileKind.DIRECTORY,
                                    mode = dirMode,
                                    mtimeSec = hdr.mtime,
                                    uid = uid,
                                    gid = gid
                                )
                                nonSymlinkCountByTarget[target] = (nonSymlinkCountByTarget[target] ?: 0) + 1
                                if (entryXattrs.isNotEmpty()) pendingXattrsByFile[finalDestCheck] = entryXattrs
                                if (target.restoreSelinux && !selinux.isNullOrBlank()) {
                                    pendingSelinuxByFile[finalDestCheck] = target to selinux
                                    selinuxRecordedCountByTarget[target] = (selinuxRecordedCountByTarget[target] ?: 0) + 1
                                }
                            }
                            type == '2'.code.toByte() -> {
                                // Validate symlink against target.targetDir so intra-app absolute symlinks (e.g. Termux)
                                // are preserved; escaping symlinks are skipped with a warning rather than aborting restore.
                                if (!RevSecurityGuards.isSafeSymlinkTarget(target.targetDir, finalDestCheck, linkName)) {
                                    warn("Skipped unsafe symlink '$rawName' -> '$linkName'")
                                    continue
                                }
                                hasSymlinkInStage[target] = true
                                val parentRel = relPath.substringBeforeLast('/', "")
                                if (parentRel.isNotEmpty() && dirSet.add(parentRel)) {
                                    outFile.parentFile?.mkdirs()
                                }
                                RevPosixFs.createSymlink(linkName, outFile)
                                RevPosixFs.applyOwnershipAndMode(outFile, uid, gid, hdr.mode, true, hdr.mtime, null)
                                targetMeta[relPath] = StagedEntryMeta(
                                    kind = RevPosixFs.PosixFileKind.SYMLINK,
                                    mode = hdr.mode,
                                    mtimeSec = hdr.mtime,
                                    symlinkTarget = linkName,
                                    uid = uid,
                                    gid = gid,
                                    metadataApplied = true
                                )
                            }
                            else -> {
                                val parentRel = relPath.substringBeforeLast('/', "")
                                if (parentRel.isNotEmpty() && dirSet.add(parentRel)) {
                                    outFile.parentFile?.mkdirs()
                                }
                                if (stageHasSym && RevPosixFs.isSymlink(outFile)) outFile.delete()
                                val fileMode = if (isDirectMedia) {
                                    (if (hdr.mode > 0) hdr.mode else 0b110_110_100) or 0b110_110_000
                                } else {
                                    hdr.mode
                                }
                                if (directMergeMode) {
                                    // Direct merge-extract: write to sibling temp .<name>.root-<nanoTime> and atomic-rename
                                    val writeFile = File(outFile.parentFile ?: target.targetDir, ".${outFile.name}.root-${System.nanoTime()}")
                                    var replaceOk = false
                                    try {
                                        if (sparseSpec != null) {
                                            var remainingPayload = entrySize
                                            val extents = if (sparseSpec.formatMajor == 1 && sparseSpec.formatMinor == 0 && sparseSpec.extents.isEmpty()) {
                                                val (parsedExtents, headerConsumed) = RevTarWire.readPax10SparseHeader(tarStream)
                                                remainingPayload = (entrySize - headerConsumed).coerceAtLeast(0L)
                                                parsedExtents
                                            } else {
                                                sparseSpec.extents
                                            }
                                            RandomAccessFile(writeFile, "rw").use { raf ->
                                                raf.setLength(sparseSpec.realSize.coerceAtLeast(0L))
                                                for (ext in extents) {
                                                    if (isCancelled()) throw InterruptedException("ERR_CANCELLED: Restore cancelled")
                                                    raf.seek(ext.offset)
                                                    var left = minOf(ext.length, remainingPayload)
                                                    while (left > 0L) {
                                                        if (isCancelled()) throw InterruptedException("ERR_CANCELLED: Restore cancelled")
                                                        val want = minOf(ioBuf.size.toLong(), left).toInt()
                                                        val read = tarStream.read(ioBuf, 0, want)
                                                        if (read <= 0) {
                                                            throw EOFException("ERR_TRUNCATED_ARCHIVE: Unexpected EOF while reading sparse '$rawName' ($left bytes remaining)")
                                                        }
                                                        raf.write(ioBuf, 0, read)
                                                        left -= read
                                                        remainingPayload -= read
                                                        bytesDone += read
                                                    }
                                                }
                                                RevPosixFs.applyOwnershipAndModeFd(raf.fd, writeFile, uid, gid, fileMode)
                                            }
                                            if (remainingPayload > 0L) {
                                                RevTarWire.skipFully(tarStream, remainingPayload, ioBuf)
                                            }
                                            skipTarPadding(tarStream, entrySize, ioBuf)
                                        } else {
                                            FileOutputStream(writeFile).use { fos ->
                                                var left = entrySize
                                                while (left > 0L) {
                                                    if (isCancelled()) throw InterruptedException("ERR_CANCELLED: Restore cancelled")
                                                    val want = minOf(ioBuf.size.toLong(), left).toInt()
                                                    val read = tarStream.read(ioBuf, 0, want)
                                                    if (read <= 0) {
                                                        throw EOFException("ERR_TRUNCATED_ARCHIVE: Unexpected EOF while reading '$rawName' ($left bytes remaining)")
                                                    }
                                                    fos.write(ioBuf, 0, read)
                                                    left -= read
                                                    bytesDone += read
                                                }
                                                RevPosixFs.applyOwnershipAndModeFd(fos.fd, writeFile, uid, gid, fileMode)
                                            }
                                            skipTarPadding(tarStream, entrySize, ioBuf)
                                        }
                                        if (hdr.mtime > 0L) {
                                            runCatching { writeFile.setLastModified(hdr.mtime * 1000L) }
                                        }
                                        RevPosixFs.atomicReplaceFile(writeFile, outFile, fsyncFile = false)
                                        replaceOk = true
                                    } finally {
                                        if (!replaceOk) runCatching { writeFile.delete() }
                                    }
                                } else if (sparseSpec != null) {
                                    var remainingPayload = entrySize
                                    val extents = if (sparseSpec.formatMajor == 1 && sparseSpec.formatMinor == 0 && sparseSpec.extents.isEmpty()) {
                                        val (parsedExtents, headerConsumed) = RevTarWire.readPax10SparseHeader(tarStream)
                                        remainingPayload = (entrySize - headerConsumed).coerceAtLeast(0L)
                                        parsedExtents
                                    } else {
                                        sparseSpec.extents
                                    }
                                    RandomAccessFile(outFile, "rw").use { raf ->
                                        raf.setLength(sparseSpec.realSize.coerceAtLeast(0L))
                                        for (ext in extents) {
                                            if (isCancelled()) throw InterruptedException("ERR_CANCELLED: Restore cancelled")
                                            raf.seek(ext.offset)
                                            var left = minOf(ext.length, remainingPayload)
                                            while (left > 0L) {
                                                if (isCancelled()) throw InterruptedException("ERR_CANCELLED: Restore cancelled")
                                                val want = minOf(ioBuf.size.toLong(), left).toInt()
                                                val read = tarStream.read(ioBuf, 0, want)
                                                if (read <= 0) {
                                                    throw EOFException("ERR_TRUNCATED_ARCHIVE: Unexpected EOF while reading sparse '$rawName' ($left bytes remaining)")
                                                }
                                                raf.write(ioBuf, 0, read)
                                                left -= read
                                                remainingPayload -= read
                                                bytesDone += read
                                            }
                                        }
                                        RevPosixFs.applyOwnershipAndModeFd(raf.fd, outFile, uid, gid, fileMode)
                                    }
                                    if (remainingPayload > 0L) {
                                        RevTarWire.skipFully(tarStream, remainingPayload, ioBuf)
                                    }
                                    skipTarPadding(tarStream, entrySize, ioBuf)
                                } else {
                                    // Direct FileOutputStream using shared ioBuf (zero per-file 512 KiB BufferedOutputStream garbage!)
                                    FileOutputStream(outFile).use { fos ->
                                        var left = entrySize
                                        while (left > 0L) {
                                            if (isCancelled()) throw InterruptedException("ERR_CANCELLED: Restore cancelled")
                                            val want = minOf(ioBuf.size.toLong(), left).toInt()
                                            val read = tarStream.read(ioBuf, 0, want)
                                            if (read <= 0) {
                                                throw EOFException("ERR_TRUNCATED_ARCHIVE: Unexpected EOF while reading '$rawName' ($left bytes remaining)")
                                            }
                                            fos.write(ioBuf, 0, read)
                                            left -= read
                                            bytesDone += read
                                        }
                                        RevPosixFs.applyOwnershipAndModeFd(fos.fd, outFile, uid, gid, fileMode)
                                    }
                                    skipTarPadding(tarStream, entrySize, ioBuf)
                                }
                                if (!directMergeMode && hdr.mtime > 0L) {
                                    runCatching { outFile.setLastModified(hdr.mtime * 1000L) }
                                }
                                targetMeta[relPath] = StagedEntryMeta(
                                    kind = RevPosixFs.PosixFileKind.REGULAR,
                                    mode = fileMode,
                                    mtimeSec = hdr.mtime,
                                    uid = uid,
                                    gid = gid,
                                    metadataApplied = true
                                )
                                nonSymlinkCountByTarget[target] = (nonSymlinkCountByTarget[target] ?: 0) + 1
                                if (entryXattrs.isNotEmpty()) pendingXattrsByFile[finalDestCheck] = entryXattrs
                                if (target.restoreSelinux && !selinux.isNullOrBlank()) {
                                    pendingSelinuxByFile[finalDestCheck] = target to selinux
                                    selinuxRecordedCountByTarget[target] = (selinuxRecordedCountByTarget[target] ?: 0) + 1
                                }
                            }
                        }

                        entries++
                        if (entries % 25 == 0) {
                            val pct = ((bytesDone * 85L) / totalArchiveSize).toInt().coerceIn(5, 85)
                            onProgress(pct, relPath, bytesDone, totalArchiveSize)
                        }
                    }
                    if (sawEndOfArchive) {
                        // Drain remaining compressed frame trailer / final AEAD chunk tag before closing
                        while (tarStream.read(ioBuf) >= 0) {
                            // consume trailer
                        }
                    }
                }
            }

            if (!sawEndOfArchive) {
                throw EOFException("ERR_TRUNCATED_ARCHIVE: Archive ended before TAR end-of-archive marker")
            }

            // Verify inline SHA-256 (when requested) BEFORE touching targetDir
            preCommitVerify?.invoke()

            // In directMergeMode, every file was already extracted straight into targetDir with atomic rename
            // and inline fchown/fchmod. Only staged modes need the post-extract swap/merge pass.
            if (directMergeMode) {
                for (target in targets) {
                    val metaMap = entryMetaByTarget[target].orEmpty()
                    for ((relPath, meta) in metaMap) {
                        if (meta.kind == RevPosixFs.PosixFileKind.DIRECTORY) {
                            val dirFile = File(target.targetDir, relPath)
                            val (uid, gid) = resolveUidGid(target, relPath)
                            if (dirFile.isDirectory) {
                                RevPosixFs.applyOwnershipAndMode(dirFile, uid, gid, meta.mode, false, meta.mtimeSec, null)
                            }
                        }
                    }
                }
            } else {
                // Archive is fully authenticated and extracted to same-FS staging dirs (with fchown/fchmod already applied).
                // Now commit each staged tree into targetDir (O(top-level) swap on cleanRestore).
                for ((target, stageDir) in stageDirs) {
                    if (isCancelled()) throw InterruptedException("ERR_CANCELLED: Restore cancelled")
                    val metaMap = entryMetaByTarget[target].orEmpty()
                    if (cleanRestore && !skipExisting) {
                        replaceTargetFromStagedTree(
                            stageDir = stageDir,
                            targetDir = target.targetDir,
                            target = target,
                            metaByRelPath = metaMap,
                            ioBuf = ioBuf,
                            onWarning = ::warn
                        )
                    } else {
                        mergeStagedTree(
                            stageDir = stageDir,
                            targetDir = target.targetDir,
                            target = target,
                            metaByRelPath = metaMap,
                            ioBuf = ioBuf,
                            skipExisting = skipExisting,
                            onWarning = ::warn
                        )
                    }
                }
            }

            for (target in targets) {
                if (RevPosixFs.isDirectMediaBackingPath(target.targetDir)) {
                    val mediaGid = if (target.targetGid in setOf(1023, 1078, 1079)) target.targetGid else 1023
                    RevPosixFs.applyOwnershipAndMode(
                        file = target.targetDir,
                        uid = 1023,
                        gid = mediaGid,
                        mode = 0b111_111_101,
                        isSymlink = false,
                        mtimeSec = 0L,
                        selinuxContext = null
                    )
                } else if (target.targetUid > 0 && target.targetGid > 0) {
                    RevPosixFs.chownTargetRootAndTopCacheDirs(
                        target.targetDir,
                        target.targetUid,
                        target.targetGid,
                        target.cacheGid
                    )
                } else {
                    RevPosixFs.alignMediaOwnershipRecursive(target.targetDir)
                }
            }

            // SELinux handling:
            // When we staged directly inside targetDir (and targetDir already carries a valid app_data_file
            // SELinux context with current MCS categories), the Linux kernel automatically labeled EVERY
            // extracted file & directory with the exact current app_data_file context on creation —
            // zero per-file setxattr and zero `restorecon -RF` needed!
            val currentDirCtxByTarget = targets.associateWith { target ->
                if (target.restoreSelinux) RevPosixFs.readSelinuxContext(target.targetDir) else null
            }
            val inheritedSelinuxTargets = HashSet<RevArchiveEngine.RestoreTarget>()
            for (target in targets) {
                if (!target.restoreSelinux) continue
                val dirCtx = currentDirCtxByTarget[target]
                if (stageInsideTarget[target] == true && dirCtx != null && dirCtx.contains(":app_data_file:")) {
                    inheritedSelinuxTargets.add(target)
                }
            }

            val inlineSelinuxOkCount = HashMap<RevArchiveEngine.RestoreTarget, Int>()
            for ((dstFile, pair) in pendingSelinuxByFile) {
                val (tgt, ctx) = pair
                if (tgt in inheritedSelinuxTargets) continue
                val currentDirCtx = currentDirCtxByTarget[tgt]
                if (dstFile.exists() &&
                    !RevPosixFs.isSymlink(dstFile) &&
                    RevPosixFs.isSelinuxMcsCompatible(ctx, currentDirCtx)
                ) {
                    if (RevPosixFs.trySetSelinuxContext(dstFile, ctx)) {
                        inlineSelinuxOkCount[tgt] = (inlineSelinuxOkCount[tgt] ?: 0) + 1
                    }
                }
            }

            val fallbackRestoreconDirs = mutableListOf<File>()
            var skippedRestorecon = false
            for (target in targets) {
                if (!target.restoreSelinux) continue
                if (target in inheritedSelinuxTargets) {
                    skippedRestorecon = true
                    continue
                }
                val totalNonSym = nonSymlinkCountByTarget[target] ?: 0
                val appliedOk = inlineSelinuxOkCount[target] ?: 0
                val recorded = selinuxRecordedCountByTarget[target] ?: 0
                if (totalNonSym > 0 && recorded == totalNonSym && appliedOk == totalNonSym) {
                    skippedRestorecon = true
                } else {
                    fallbackRestoreconDirs.add(target.targetDir)
                }
            }
            if (fallbackRestoreconDirs.isNotEmpty()) {
                RevPosixFs.restoreconBatch(fallbackRestoreconDirs)
            }

            for ((dstFile, xattrs) in pendingXattrsByFile) {
                if (dstFile.exists() && !RevPosixFs.isSymlink(dstFile)) {
                    RevPosixFs.applyXattrs(dstFile, xattrs)
                }
            }

            onProgress(100, archiveNameHint, bytesDone, totalArchiveSize)
            return RevArchiveEngine.ArchiveStats(
                entriesProcessed = entries,
                bytesProcessed = bytesDone,
                encrypted = isEncrypted,
                skippedSpecial = skippedSpecial,
                warnings = warnings,
                skippedExisting = skippedExistingCount,
                skippedRestoreconViaXattr = skippedRestorecon && fallbackRestoreconDirs.isEmpty()
            )
        } finally {
            if (!directMergeMode) {
                for (stageDir in stageDirs.values) {
                    runCatching { RevPosixFs.deleteRecursivelyNoFollow(stageDir) }
                }
            }
        }
    }
