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


internal fun RevArchiveEngine.packTreesToArchiveImpl(
        sources: List<RevArchiveEngine.TreeSource>,
        outArchiveFile: File,
        passphrase: String = "",
        zstdLevel: Int = 1,
        zstdWorkers: Int = defaultZstdWorkers(),
        tempDir: File? = null,
        codec: String = "",
        isCancelled: () -> Boolean = { false },
        onWarning: (String) -> Unit = {},
        onProgress: (percent: Int, currentItem: String, bytesDone: Long, totalBytes: Long) -> Unit = { _, _, _, _ -> }
    ): RevArchiveEngine.ArchiveStats {
        outArchiveFile.parentFile?.mkdirs()
        val encrypted = passphrase.isNotBlank()
        val tmpParent = tempDir?.takeIf { it.exists() || it.mkdirs() } ?: outArchiveFile.parentFile!!
        val tmpOutFile = File(tmpParent, ".${outArchiveFile.name}.root-${System.nanoTime()}")

        val warnings = mutableListOf<String>()
        var entries = 0
        var skippedSpecial = 0
        var incompressibleStored = 0
        var sparseHolesDetected = 0
        var bytesDone = 0L
        val ioBuf = ByteArray(IO_BUFFER_SIZE)
        var succeeded = false
        val shaDigest = MessageDigest.getInstance("SHA-256")
        val indexedEntries = ArrayList<IndexedEntry>()

        fun warn(msg: String) {
            warnings.add(msg)
            onWarning(msg)
        }

        try {
            FileOutputStream(tmpOutFile).use { rawFos ->
                val digestFos = DigestOutputStream(rawFos, shaDigest)
                val baseOut: OutputStream = if (encrypted) {
                    RevVaultCrypto.openEncryptingStream(
                        rawOut = digestFos,
                        passphrase = passphrase,
                        role = RevVaultCrypto.ROLE_APP_ARCHIVE,
                        chunkSize = RevVaultCrypto.LARGE_CHUNK_SIZE,
                        useSessionSubkey = true
                    )
                } else {
                    BufferedOutputStream(digestFos, IO_BUFFER_SIZE)
                }
                try {
                    val cipherOrBuf = baseOut
                    val resolvedCodec = resolveCodecName(codec, outArchiveFile.name)
                    val effectiveLevel = resolveZstdLevel(codec, zstdLevel)
                    if (resolvedCodec == "zstd") {
                        val countingRaw = CountingOutputStream(cipherOrBuf)
                        val rawFrameBuf = ByteArray(128 * 1024)
                        var persistentZstd: ZstdOutputStream? = null
                        var frameOut: CountingOutputStream? = null
                        var hasActiveZstdFrame = false
                        var currentFrameRawStart = 0L
                        var currentFramePlainBytes = 0L

                        fun ensureZstdFrame(): CountingOutputStream {
                            if (persistentZstd == null) {
                                persistentZstd = ZstdOutputStream(NonClosingOutputStream(countingRaw), effectiveLevel).apply {
                                    runCatching { setCloseFrameOnFlush(true) }
                                    runCatching { setChecksum(true) }
                                    runCatching { setWorkers(zstdWorkers.coerceIn(1, 4)) }
                                }
                            }
                            if (!hasActiveZstdFrame) {
                                currentFrameRawStart = countingRaw.count
                                currentFramePlainBytes = 0L
                                hasActiveZstdFrame = true
                                frameOut = CountingOutputStream(persistentZstd!!)
                            }
                            return frameOut!!
                        }

                        fun endZstdFrame() {
                            if (hasActiveZstdFrame) {
                                persistentZstd?.flush()
                                hasActiveZstdFrame = false
                                frameOut = null
                            }
                        }

                        try {
                            for (src in sources) {
                                if (isCancelled()) throw InterruptedException("ERR_CANCELLED: Backup cancelled")
                                if (!src.rootDir.exists() || !src.rootDir.isDirectory) continue
                                val cleanPrefix = src.archivePrefix.trim('/')
                                walkAndStream(
                                    dir = src.rootDir,
                                    relBase = "",
                                    prefix = cleanPrefix,
                                    src = src,
                                    isCancelled = isCancelled,
                                    onEntry = { entryPath, st, file ->
                                        entries++
                                        val useStore = file != null &&
                                            st.kind == RevPosixFs.PosixFileKind.REGULAR &&
                                            st.size >= 16L * 1024L &&
                                            isIncompressibleExtension(file.name)

                                        val maybeSparse = st.size >= 64L * 1024L && (st.stBlocks < 0L || (st.stBlocks * 512L) < st.size)
                                        val sparseExtents = if (file != null && st.kind == RevPosixFs.PosixFileKind.REGULAR && maybeSparse) {
                                            RevPosixFs.detectSparseDataExtents(file)
                                        } else null
                                        if (sparseExtents != null) sparseHolesDetected++

                                        if (useStore) {
                                            endZstdFrame()
                                            val storeStart = countingRaw.count
                                            ZstdRawFrameOutputStream(NonClosingOutputStream(countingRaw), rawFrameBuf).use { rawFrame ->
                                                writeTarEntryWithSparse(
                                                    out = rawFrame,
                                                    entryName = entryPath,
                                                    stat = st,
                                                    sourceFile = file,
                                                    sparseExtents = sparseExtents,
                                                    ioBuffer = ioBuf,
                                                    isCancelled = isCancelled
                                                ) { chunkBytes ->
                                                    bytesDone += chunkBytes
                                                }
                                            }
                                            incompressibleStored++
                                            indexedEntries.add(
                                                IndexedEntry(
                                                    path = entryPath,
                                                    frameRawStart = storeStart,
                                                    offsetInFrame = 0L,
                                                    fileSize = st.size
                                                )
                                            )
                                        } else {
                                            if (!hasActiveZstdFrame || currentFramePlainBytes >= FRAME_TARGET_PLAIN_BYTES) {
                                                endZstdFrame()
                                            }
                                            val activeOut = ensureZstdFrame()
                                            val offsetInFrame = currentFramePlainBytes
                                            val before = activeOut.count
                                            writeTarEntryWithSparse(
                                                out = activeOut,
                                                entryName = entryPath,
                                                stat = st,
                                                sourceFile = file,
                                                sparseExtents = sparseExtents,
                                                ioBuffer = ioBuf,
                                                isCancelled = isCancelled
                                            ) { chunkBytes ->
                                                bytesDone += chunkBytes
                                            }
                                            val written = activeOut.count - before
                                            currentFramePlainBytes += written
                                            if (st.kind == RevPosixFs.PosixFileKind.REGULAR) {
                                                indexedEntries.add(
                                                    IndexedEntry(
                                                        path = entryPath,
                                                        frameRawStart = currentFrameRawStart,
                                                        offsetInFrame = offsetInFrame,
                                                        fileSize = st.size
                                                    )
                                                )
                                            }
                                        }
                                        if (entries % 25 == 0) {
                                            onProgress(50, entryPath, bytesDone, bytesDone)
                                        }
                                    },
                                    onSpecialSkipped = { entryPath, kind ->
                                        skippedSpecial++
                                        warn("Skipped special file ($kind): $entryPath")
                                    }
                                )
                            }
                            val trailerOut = ensureZstdFrame()
                            RevTarWire.writeTarTrailer(trailerOut)
                            endZstdFrame()
                        } finally {
                            runCatching { persistentZstd?.close() }
                        }
                        writeSkippableIndexFrame(countingRaw, indexedEntries)
                        countingRaw.flush()
                    } else {
                        val compOut: OutputStream = when (resolvedCodec) {
                            "none" -> cipherOrBuf
                            "gzip" -> GZIPOutputStream(cipherOrBuf, IO_BUFFER_SIZE)
                            "lz4" -> RevLz4Frame.Lz4FrameOutputStream(cipherOrBuf)
                            else -> cipherOrBuf
                        }
                        compOut.use { tarOut ->
                            val bufferedTar = BufferedOutputStream(tarOut, IO_BUFFER_SIZE)
                            for (src in sources) {
                                if (isCancelled()) throw InterruptedException("ERR_CANCELLED: Backup cancelled")
                                if (!src.rootDir.exists() || !src.rootDir.isDirectory) continue
                                val cleanPrefix = src.archivePrefix.trim('/')
                                walkAndStream(
                                    dir = src.rootDir,
                                    relBase = "",
                                    prefix = cleanPrefix,
                                    src = src,
                                    isCancelled = isCancelled,
                                    onEntry = { entryPath, st, file ->
                                        entries++
                                        val maybeSparse = st.size >= 64L * 1024L && (st.stBlocks < 0L || (st.stBlocks * 512L) < st.size)
                                        val sparseExtents = if (file != null && st.kind == RevPosixFs.PosixFileKind.REGULAR && maybeSparse) {
                                            RevPosixFs.detectSparseDataExtents(file)
                                        } else null
                                        if (sparseExtents != null) sparseHolesDetected++
                                        writeTarEntryWithSparse(
                                            out = bufferedTar,
                                            entryName = entryPath,
                                            stat = st,
                                            sourceFile = file,
                                            sparseExtents = sparseExtents,
                                            ioBuffer = ioBuf,
                                            isCancelled = isCancelled
                                        ) { chunkBytes ->
                                            bytesDone += chunkBytes
                                        }
                                        if (entries % 25 == 0) {
                                            onProgress(50, entryPath, bytesDone, bytesDone)
                                        }
                                    },
                                    onSpecialSkipped = { entryPath, kind ->
                                        skippedSpecial++
                                        warn("Skipped special file ($kind): $entryPath")
                                    }
                                )
                            }
                            RevTarWire.writeTarTrailer(bufferedTar)
                            bufferedTar.flush()
                        }
                    }
                } catch (t: Throwable) {
                    (baseOut as? RevVaultCrypto.EncryptingOutputStream)?.abort()
                    throw t
                } finally {
                    runCatching { baseOut.close() }
                }
                runCatching { rawFos.flush() }
            }

            if (isCancelled()) throw InterruptedException("ERR_CANCELLED: Backup cancelled")
            RevPosixFs.atomicReplaceFile(tmpOutFile, outArchiveFile, fsyncFile = false)
            RevPosixFs.alignMediaOwnership(outArchiveFile)
            val shaHex = shaDigest.digest().joinToString("") { "%02x".format(it) }
            succeeded = true
            onProgress(100, outArchiveFile.name, bytesDone, bytesDone)
            return RevArchiveEngine.ArchiveStats(
                entriesProcessed = entries,
                bytesProcessed = bytesDone,
                encrypted = encrypted,
                skippedSpecial = skippedSpecial,
                warnings = warnings,
                archiveSha256 = shaHex,
                incompressibleStoredCount = incompressibleStored,
                sparseHolesDetected = sparseHolesDetected
            )
        } finally {
            if (!succeeded) {
                runCatching { tmpOutFile.delete() }
            }
        }
    }

internal fun RevArchiveEngine.packTreesToStreamImpl(
        sources: List<RevArchiveEngine.TreeSource>,
        rawOutputStream: OutputStream,
        archiveFileNameHint: String = "data.tar.zst",
        passphrase: String = "",
        zstdLevel: Int = 1,
        zstdWorkers: Int = defaultZstdWorkers(),
        codec: String = "",
        isCancelled: () -> Boolean = { false },
        onWarning: (String) -> Unit = {},
        onProgress: (percent: Int, currentItem: String, bytesDone: Long, totalBytes: Long) -> Unit = { _, _, _, _ -> }
    ): RevArchiveEngine.ArchiveStats {
        val encrypted = passphrase.isNotBlank()
        val warnings = mutableListOf<String>()
        var entries = 0
        var skippedSpecial = 0
        var incompressibleStored = 0
        var sparseHolesDetected = 0
        var bytesDone = 0L
        val ioBuf = ByteArray(IO_BUFFER_SIZE)
        val shaDigest = MessageDigest.getInstance("SHA-256")
        val indexedEntries = ArrayList<IndexedEntry>()

        fun warn(msg: String) {
            warnings.add(msg)
            onWarning(msg)
        }

        val digestOut = DigestOutputStream(rawOutputStream, shaDigest)
        val baseOut: OutputStream = if (encrypted) {
            RevVaultCrypto.openEncryptingStream(
                rawOut = digestOut,
                passphrase = passphrase,
                role = RevVaultCrypto.ROLE_APP_ARCHIVE,
                chunkSize = RevVaultCrypto.LARGE_CHUNK_SIZE,
                useSessionSubkey = true
            )
        } else {
            BufferedOutputStream(digestOut, IO_BUFFER_SIZE)
        }

        try {
            val resolvedCodec = resolveCodecName(codec, archiveFileNameHint)
            val effectiveLevel = resolveZstdLevel(codec, zstdLevel)
            if (resolvedCodec == "zstd") {
                val countingRaw = CountingOutputStream(baseOut)
                val rawFrameBuf = ByteArray(128 * 1024)
                var persistentZstd: ZstdOutputStream? = null
                var frameOut: CountingOutputStream? = null
                var hasActiveZstdFrame = false
                var currentFrameRawStart = 0L
                var currentFramePlainBytes = 0L

                fun ensureZstdFrame(): CountingOutputStream {
                    if (persistentZstd == null) {
                        persistentZstd = ZstdOutputStream(NonClosingOutputStream(countingRaw), effectiveLevel).apply {
                            runCatching { setCloseFrameOnFlush(true) }
                            runCatching { setChecksum(true) }
                            runCatching { setWorkers(zstdWorkers.coerceIn(1, 4)) }
                        }
                    }
                    if (!hasActiveZstdFrame) {
                        currentFrameRawStart = countingRaw.count
                        currentFramePlainBytes = 0L
                        hasActiveZstdFrame = true
                        frameOut = CountingOutputStream(persistentZstd!!)
                    }
                    return frameOut!!
                }

                fun endZstdFrame() {
                    if (hasActiveZstdFrame) {
                        persistentZstd?.flush()
                        hasActiveZstdFrame = false
                        frameOut = null
                    }
                }

                try {
                    for (src in sources) {
                        if (isCancelled()) throw InterruptedException("ERR_CANCELLED: Backup cancelled")
                        if (!src.rootDir.exists() || !src.rootDir.isDirectory) continue
                        val cleanPrefix = src.archivePrefix.trim('/')
                        walkAndStream(
                            dir = src.rootDir,
                            relBase = "",
                            prefix = cleanPrefix,
                            src = src,
                            isCancelled = isCancelled,
                            onEntry = { entryPath, st, file ->
                                entries++
                                val useStore = file != null &&
                                    st.kind == RevPosixFs.PosixFileKind.REGULAR &&
                                    st.size >= 16L * 1024L &&
                                    isIncompressibleExtension(file.name)
                                val maybeSparse = st.size >= 64L * 1024L && (st.stBlocks < 0L || (st.stBlocks * 512L) < st.size)
                                val sparseExtents = if (file != null && st.kind == RevPosixFs.PosixFileKind.REGULAR && maybeSparse) {
                                    RevPosixFs.detectSparseDataExtents(file)
                                } else null
                                if (sparseExtents != null) sparseHolesDetected++

                                if (useStore) {
                                    endZstdFrame()
                                    val storeStart = countingRaw.count
                                    ZstdRawFrameOutputStream(NonClosingOutputStream(countingRaw), rawFrameBuf).use { rawFrame ->
                                        writeTarEntryWithSparse(rawFrame, entryPath, st, file, sparseExtents, ioBuf, isCancelled) { bytesDone += it }
                                    }
                                    incompressibleStored++
                                    indexedEntries.add(IndexedEntry(entryPath, storeStart, 0L, st.size))
                                } else {
                                    if (!hasActiveZstdFrame || currentFramePlainBytes >= FRAME_TARGET_PLAIN_BYTES) {
                                        endZstdFrame()
                                    }
                                    val activeOut = ensureZstdFrame()
                                    val offsetInFrame = currentFramePlainBytes
                                    val before = activeOut.count
                                    writeTarEntryWithSparse(activeOut, entryPath, st, file, sparseExtents, ioBuf, isCancelled) { bytesDone += it }
                                    currentFramePlainBytes += (activeOut.count - before)
                                    if (st.kind == RevPosixFs.PosixFileKind.REGULAR) {
                                        indexedEntries.add(IndexedEntry(entryPath, currentFrameRawStart, offsetInFrame, st.size))
                                    }
                                }
                                if (entries % 25 == 0) onProgress(50, entryPath, bytesDone, bytesDone)
                            },
                            onSpecialSkipped = { entryPath, kind ->
                                skippedSpecial++
                                warn("Skipped special file ($kind): $entryPath")
                            }
                        )
                    }
                    val trailerOut = ensureZstdFrame()
                    RevTarWire.writeTarTrailer(trailerOut)
                    endZstdFrame()
                } finally {
                    runCatching { persistentZstd?.close() }
                }
                writeSkippableIndexFrame(countingRaw, indexedEntries)
                countingRaw.flush()
            } else {
                val compOut: OutputStream = when (resolvedCodec) {
                    "none" -> baseOut
                    "gzip" -> GZIPOutputStream(baseOut, IO_BUFFER_SIZE)
                    "lz4" -> RevLz4Frame.Lz4FrameOutputStream(baseOut)
                    else -> baseOut
                }
                compOut.use { tarOut ->
                    val bufferedTar = BufferedOutputStream(tarOut, IO_BUFFER_SIZE)
                    for (src in sources) {
                        if (isCancelled()) throw InterruptedException("ERR_CANCELLED: Backup cancelled")
                        if (!src.rootDir.exists() || !src.rootDir.isDirectory) continue
                        val cleanPrefix = src.archivePrefix.trim('/')
                        walkAndStream(
                            dir = src.rootDir,
                            relBase = "",
                            prefix = cleanPrefix,
                            src = src,
                            isCancelled = isCancelled,
                            onEntry = { entryPath, st, file ->
                                entries++
                                val maybeSparse = st.size >= 64L * 1024L && (st.stBlocks < 0L || (st.stBlocks * 512L) < st.size)
                                val sparseExtents = if (file != null && st.kind == RevPosixFs.PosixFileKind.REGULAR && maybeSparse) {
                                    RevPosixFs.detectSparseDataExtents(file)
                                } else null
                                if (sparseExtents != null) sparseHolesDetected++
                                writeTarEntryWithSparse(bufferedTar, entryPath, st, file, sparseExtents, ioBuf, isCancelled) { bytesDone += it }
                                if (entries % 25 == 0) onProgress(50, entryPath, bytesDone, bytesDone)
                            },
                            onSpecialSkipped = { entryPath, kind ->
                                skippedSpecial++
                                warn("Skipped special file ($kind): $entryPath")
                            }
                        )
                    }
                    RevTarWire.writeTarTrailer(bufferedTar)
                    bufferedTar.flush()
                }
            }
        } catch (t: Throwable) {
            (baseOut as? RevVaultCrypto.EncryptingOutputStream)?.abort()
            throw t
        } finally {
            runCatching { baseOut.close() }
        }
        val shaHex = shaDigest.digest().joinToString("") { "%02x".format(it) }
        onProgress(100, archiveFileNameHint, bytesDone, bytesDone)
        return RevArchiveEngine.ArchiveStats(
            entriesProcessed = entries,
            bytesProcessed = bytesDone,
            encrypted = encrypted,
            skippedSpecial = skippedSpecial,
            warnings = warnings,
            archiveSha256 = shaHex,
            incompressibleStoredCount = incompressibleStored,
            sparseHolesDetected = sparseHolesDetected
        )
    }

internal fun RevArchiveEngine.writeTarEntryWithSparse(
        out: OutputStream,
        entryName: String,
        stat: RevPosixFs.PosixStat,
        sourceFile: File?,
        sparseExtents: List<LongRange>?,
        ioBuffer: ByteArray,
        isCancelled: () -> Boolean,
        onBytesWritten: (Long) -> Unit
    ) {
        if (sparseExtents == null || sourceFile == null || !stat.isRegularFile || stat.size <= 0L) {
            RevTarWire.writeTarEntry(out, entryName, stat, sourceFile, ioBuffer, isCancelled, onBytesWritten)
            return
        }
        val packedDataBytes = sparseExtents.sumOf { (it.last - it.first + 1L).coerceAtLeast(0L) }
        val holeSavings = (stat.size - packedDataBytes).coerceAtLeast(0L)
        val useGnuSparsePax = holeSavings >= 32L * 1024L && sparseExtents.size <= 512

        val paxRecords = linkedMapOf<String, ByteArray>()
        if (entryName.toByteArray(Charsets.UTF_8).size > 99) paxRecords["path"] = entryName.toByteArray(Charsets.UTF_8)
        val wireSize = if (useGnuSparsePax) packedDataBytes else stat.size
        if (wireSize > 8_589_934_591L) paxRecords["size"] = wireSize.toString().toByteArray(Charsets.UTF_8)
        if (useGnuSparsePax) {
            paxRecords[RevTarWire.PAX_GNU_SPARSE_MAJOR] = "0".toByteArray(Charsets.UTF_8)
            paxRecords[RevTarWire.PAX_GNU_SPARSE_MINOR] = "1".toByteArray(Charsets.UTF_8)
            paxRecords[RevTarWire.PAX_GNU_SPARSE_NAME] = entryName.toByteArray(Charsets.UTF_8)
            paxRecords[RevTarWire.PAX_GNU_SPARSE_REALSIZE] = stat.size.toString().toByteArray(Charsets.UTF_8)
            paxRecords[RevTarWire.PAX_GNU_SPARSE_SIZE] = stat.size.toString().toByteArray(Charsets.UTF_8)
            paxRecords[RevTarWire.PAX_GNU_SPARSE_MAP] = RevTarWire.encodeSparseMap(sparseExtents).toByteArray(Charsets.UTF_8)
        }
        if (!stat.selinuxContext.isNullOrBlank()) paxRecords[RevTarWire.PAX_SELINUX_KEY] = stat.selinuxContext.toByteArray(Charsets.UTF_8)
        for ((xName, xVal) in stat.xattrs) {
            if (xName.isNotBlank() && xName != "security.selinux") {
                paxRecords["${RevTarWire.PAX_XATTR_PREFIX}$xName"] = xVal
            }
        }
        if (paxRecords.isNotEmpty()) {
            val paxPayload = RevTarWire.buildPaxPayloadBinary(paxRecords)
            val paxName = "PaxHeaders.0/${entryName.takeLast(60)}"
            out.write(RevTarWire.buildUstarHeader(paxName, 0b110100100, 0, 0, paxPayload.size.toLong(), stat.mtimeSec, 'x'.code.toByte(), ""))
            out.write(paxPayload)
            val rem = (paxPayload.size.toLong() % RevTarWire.TAR_BLOCK).toInt()
            if (rem != 0) out.write(ByteArray(RevTarWire.TAR_BLOCK - rem))
        }
        out.write(
            RevTarWire.buildUstarHeader(
                name = entryName.take(99),
                mode = stat.mode,
                uid = stat.uid,
                gid = stat.gid,
                size = wireSize,
                mtimeSec = stat.mtimeSec,
                typeFlag = '0'.code.toByte(),
                linkName = ""
            )
        )
        RandomAccessFile(sourceFile, "r").use { raf ->
            var cursor = 0L
            for (ext in sparseExtents) {
                if (isCancelled()) throw InterruptedException("ERR_CANCELLED: Backup cancelled")
                if (!useGnuSparsePax && ext.first > cursor) {
                    writeZeroSpan(out, ext.first - cursor, onBytesWritten)
                    cursor = ext.first
                }
                val len = (ext.last - ext.first + 1L).coerceAtMost(stat.size - ext.first)
                if (len > 0L) {
                    raf.seek(ext.first)
                    var left = len
                    while (left > 0L) {
                        if (isCancelled()) throw InterruptedException("ERR_CANCELLED: Backup cancelled")
                        val want = minOf(ioBuffer.size.toLong(), left).toInt()
                        val read = raf.read(ioBuffer, 0, want)
                        if (read <= 0) break
                        out.write(ioBuffer, 0, read)
                        left -= read
                        cursor = ext.first + (len - left)
                        onBytesWritten(read.toLong())
                    }
                }
            }
            if (!useGnuSparsePax && cursor < stat.size) {
                writeZeroSpan(out, stat.size - cursor, onBytesWritten)
            }
        }
        val rem = (wireSize % RevTarWire.TAR_BLOCK).toInt()
        if (rem != 0) out.write(ByteArray(RevTarWire.TAR_BLOCK - rem))
    }

internal fun RevArchiveEngine.writeSkippableIndexFrame(out: OutputStream, entries: List<IndexedEntry>) {
        val payloadOut = ByteArrayOutputStream()
        val dos = DataOutputStream(payloadOut)
        dos.writeInt(entries.size)
        for (e in entries) {
            val pathBytes = e.path.toByteArray(Charsets.UTF_8)
            dos.writeInt(pathBytes.size)
            dos.write(pathBytes)
            dos.writeLong(e.frameRawStart)
            dos.writeLong(e.offsetInFrame)
            dos.writeLong(e.fileSize)
        }
        dos.flush()
        val payloadBytes = payloadOut.toByteArray()
        val framePayloadLen = payloadBytes.size + 12
        val totalFrameLen = 8 + framePayloadLen
        val header = ByteBuffer.allocate(8).order(ByteOrder.LITTLE_ENDIAN)
            .putInt(ZSTD_SKIPPABLE_MAGIC)
            .putInt(framePayloadLen)
            .array()
        val footer = ByteBuffer.allocate(12).order(ByteOrder.LITTLE_ENDIAN)
            .putInt(totalFrameLen)
            .put(INDEX_FOOTER_MAGIC)
            .array()
        out.write(header)
        out.write(payloadBytes)
        out.write(footer)
    }

internal fun RevArchiveEngine.walkAndStream(
        dir: File,
        relBase: String,
        prefix: String,
        src: RevArchiveEngine.TreeSource,
        isCancelled: () -> Boolean,
        onEntry: (String, RevPosixFs.PosixStat, File?) -> Unit,
        onSpecialSkipped: (String, RevPosixFs.PosixFileKind) -> Unit
    ) {
        val children = dir.listFiles()?.sortedBy { it.name } ?: return
        for (child in children) {
            if (isCancelled()) throw InterruptedException("ERR_CANCELLED: Backup cancelled")
            if (relBase.isEmpty()) {
                if (src.isAppData && (child.name == "code_cache" || child.name == "lib")) {
                    continue
                }
                if (src.excludeCache && child.name in DEFAULT_CACHE_DIR_NAMES) {
                    continue
                }
            }
            val relPath = if (relBase.isEmpty()) child.name else "$relBase/${child.name}"
            if (src.isAppData && relPath.startsWith("shared_prefs/com.google.android.gms.")) {
                continue
            }
            if (src.excludeGlobs.any { RevSecurityGuards.matchesGlob(relPath, it) }) {
                continue
            }
            // For app data (CE/DE), kernel SELinux inheritance handles labels on restore, so fastStat()
            // avoids 3 xattr syscalls + ErrnoException + PAX header doubling per file.
            val st = if (src.isAppData) {
                RevPosixFs.fastStat(child)
            } else {
                RevPosixFs.stat(child, includeSelinux = true, includeXattrs = true)
            }
            val entryPath = if (prefix.isEmpty()) relPath else "$prefix/$relPath"

            if (st.isSpecial) {
                onSpecialSkipped(entryPath, st.kind)
                continue
            }

            if (st.kind == RevPosixFs.PosixFileKind.DIRECTORY) {
                val hasExactMatchOrDescendant = src.exactPaths.isEmpty() ||
                    src.exactPaths.any { it == relPath || it.startsWith("$relPath/") }
                if (!hasExactMatchOrDescendant) {
                    continue
                }
                val includeDir = if (src.exactPaths.isNotEmpty()) {
                    relPath in src.exactPaths || src.exactPaths.any { it.startsWith("$relPath/") }
                } else {
                    src.includeGlobs.isEmpty() ||
                        src.includeGlobs.any { pat ->
                            RevSecurityGuards.matchesGlob(relPath, pat) ||
                                pat.startsWith("$relPath/") ||
                                pat.startsWith("**")
                        }
                }
                if (includeDir) {
                    onEntry(entryPath, st, null)
                }
                walkAndStream(child, relPath, prefix, src, isCancelled, onEntry, onSpecialSkipped)
            } else {
                if (src.exactPaths.isNotEmpty() && relPath !in src.exactPaths) {
                    continue
                }
                if (src.includeGlobs.isNotEmpty() &&
                    src.includeGlobs.none { RevSecurityGuards.matchesGlob(relPath, it) }
                ) {
                    continue
                }
                if (st.kind == RevPosixFs.PosixFileKind.REGULAR && !child.exists()) {
                    continue
                }
                onEntry(entryPath, st, if (st.kind == RevPosixFs.PosixFileKind.REGULAR) child else null)
            }
        }
    }
