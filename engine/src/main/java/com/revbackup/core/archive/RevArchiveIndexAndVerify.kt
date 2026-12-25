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


internal fun RevArchiveEngine.listArchiveEntriesPageImpl(
        archiveFile: File,
        passphrase: String = "",
        offset: Int = 0,
        limit: Int = 500
    ): RevArchiveEngine.ArchiveEntryPage {
        require(archiveFile.exists()) { "ERR_NOT_FOUND: Archive not found at ${archiveFile.absolutePath}" }
        val safeOffset = offset.coerceAtLeast(0)
        val safeLimit = limit.coerceIn(1, 2_000)
        val cacheKey = "${archiveFile.canonicalPath}:${archiveFile.length()}:${archiveFile.lastModified()}"
        val now = System.currentTimeMillis()
        val cached = synchronized(entryCacheLock) {
            val hit = entryListingCache[cacheKey]
            if (hit != null && (now - hit.createdAtMs) <= ENTRY_CACHE_TTL_MS) {
                hit.entries
            } else {
                if (hit != null) entryListingCache.remove(cacheKey)
                null
            }
        }
        val allEntries = cached ?: loadAllArchiveEntryMetas(archiveFile, passphrase).also { loaded ->
            synchronized(entryCacheLock) {
                entryListingCache[cacheKey] = CachedEntryListing(
                    fileLength = archiveFile.length(),
                    fileMtime = archiveFile.lastModified(),
                    createdAtMs = now,
                    entries = loaded
                )
            }
        }
        val slice = if (safeOffset >= allEntries.size) {
            emptyList()
        } else {
            allEntries.subList(safeOffset, minOf(allEntries.size, safeOffset + safeLimit))
        }
        return RevArchiveEngine.ArchiveEntryPage(
            totalEntries = allEntries.size,
            offset = safeOffset,
            limit = safeLimit,
            entries = slice
        )
    }

internal fun RevArchiveEngine.loadAllArchiveEntryMetas(archiveFile: File, passphrase: String): List<RevArchiveEngine.ArchiveEntryMeta> {
        val isEncrypted = RevVaultCrypto.isEncryptedContainer(archiveFile)
        if (isEncrypted && passphrase.isBlank()) {
            throw SecurityException("ERR_CRYPTO: Encrypted archive requires a passphrase")
        }
        // Fast O(1) footer index read first
        val footerMap = if (isEncrypted) {
            readEncryptedFooterIndex(archiveFile, passphrase)
        } else {
            readPlainFooterIndex(archiveFile)
        }
        if (footerMap != null && footerMap.isNotEmpty()) {
            return footerMap.values.map { e ->
                RevArchiveEngine.ArchiveEntryMeta(path = e.path, sizeBytes = e.fileSize, isDir = false, isSymlink = false)
            }
        }
        // Sequential TAR header scan fallback
        val result = ArrayList<RevArchiveEngine.ArchiveEntryMeta>()
        val ioBuf = ByteArray(IO_BUFFER_SIZE)
        val baseInput: InputStream = if (isEncrypted) {
            RevVaultCrypto.openDecryptingStream(archiveFile, passphrase)
        } else {
            BufferedInputStream(FileInputStream(archiveFile), IO_BUFFER_SIZE)
        }
        baseInput.use { cipherOrRaw ->
            val buffered = BufferedInputStream(cipherOrRaw, IO_BUFFER_SIZE)
            openDecompressStream(buffered).use { tarStream ->
                val headerBuf = ByteArray(RevTarWire.TAR_BLOCK)
                var pendingLongName: String? = null
                var pendingPax: Map<String, ByteArray>? = null
                while (RevTarWire.readExact(tarStream, headerBuf)) {
                    if (RevTarWire.isZeroBlock(headerBuf)) break
                    val hdr = RevTarWire.parseUstarHeader(headerBuf)
                    val type = hdr.typeFlag
                    if (type == 'x'.code.toByte()) {
                        val paxBytes = readEntryBytes(tarStream, hdr.size)
                        skipTarPadding(tarStream, hdr.size, ioBuf)
                        pendingPax = RevTarWire.parsePaxPayloadBinary(paxBytes)
                        continue
                    }
                    if (type == 'L'.code.toByte()) {
                        val nameBytes = readEntryBytes(tarStream, hdr.size)
                        skipTarPadding(tarStream, hdr.size, ioBuf)
                        pendingLongName = String(nameBytes, Charsets.UTF_8).trimEnd('\u0000', '\n')
                        continue
                    }
                    if (type == 'g'.code.toByte() || type == 'K'.code.toByte()) {
                        skipPayloadAndPadding(tarStream, hdr.size, ioBuf)
                        continue
                    }
                    val pax = pendingPax
                    val longName = pendingLongName
                    pendingPax = null
                    pendingLongName = null
                    val rawName = pax?.get("path")?.let { String(it, Charsets.UTF_8) } ?: longName ?: hdr.name
                    val entrySize = pax?.get("size")?.let { String(it, Charsets.UTF_8).toLongOrNull() } ?: hdr.size
                    val safe = RevSecurityGuards.sanitizeArchiveEntry(rawName)
                    if (safe != null) {
                        result.add(
                            RevArchiveEngine.ArchiveEntryMeta(
                                path = safe,
                                sizeBytes = entrySize,
                                isDir = type == '5'.code.toByte(),
                                isSymlink = type == '2'.code.toByte()
                            )
                        )
                    }
                    skipPayloadAndPadding(tarStream, entrySize, ioBuf)
                }
            }
        }
        return result
    }

internal fun RevArchiveEngine.readPlainFooterIndex(archiveFile: File): Map<String, IndexedEntry>? = runCatching {
        RandomAccessFile(archiveFile, "r").use { raf ->
            val fileLen = raf.length()
            if (fileLen < 20L) return@runCatching null
            raf.seek(fileLen - 8L)
            val tail = ByteArray(8)
            raf.readFully(tail)
            if (!tail.contentEquals(INDEX_FOOTER_MAGIC)) return@runCatching null
            raf.seek(fileLen - 12L)
            val frameTotalSize = readIntLE(raf)
            if (frameTotalSize <= 20 || frameTotalSize > fileLen) return@runCatching null
            val frameStart = fileLen - frameTotalSize
            raf.seek(frameStart)
            if (readIntLE(raf) != ZSTD_SKIPPABLE_MAGIC) return@runCatching null
            val payloadLen = readIntLE(raf)
            if (payloadLen < 12 || payloadLen > frameTotalSize - 8) return@runCatching null
            val payload = ByteArray(payloadLen - 12)
            raf.readFully(payload)
            parseIndexPayload(payload)
        }
    }.getOrNull()

internal fun RevArchiveEngine.readEncryptedFooterIndex(archiveFile: File, passphrase: String): Map<String, IndexedEntry>? {
        val reader = RevVaultCrypto.openRandomAccessReader(archiveFile, passphrase)
        return reader.use {
            runCatching {
                if (reader.chunkCount == 0) return@runCatching null
                val tailChunkStart = (reader.chunkCount - 2).coerceAtLeast(0)
                val baos = ByteArrayOutputStream()
                for (i in tailChunkStart until reader.chunkCount) {
                    baos.write(reader.decryptChunk(i))
                }
                val tailBytes = baos.toByteArray()
                if (tailBytes.size < 20) return@runCatching null
                val suffix = tailBytes.copyOfRange(tailBytes.size - 8, tailBytes.size)
                if (!suffix.contentEquals(INDEX_FOOTER_MAGIC)) return@runCatching null
                val frameTotalSize = ByteBuffer.wrap(tailBytes, tailBytes.size - 12, 4).order(ByteOrder.LITTLE_ENDIAN).int
                if (frameTotalSize <= 20) return@runCatching null
                val totalPlainApprox = (reader.chunkCount - 1).toLong() * reader.chunkSize +
                    reader.decryptChunk(reader.chunkCount - 1).size
                if (frameTotalSize > totalPlainApprox) return@runCatching null
                val framePlainStart = (totalPlainApprox - frameTotalSize).coerceAtLeast(0L)
                val indexBytes = reader.openStreamAtPlainOffset(framePlainStart).use { it.readBytes() }
                if (indexBytes.size < 20) return@runCatching null
                val bb = ByteBuffer.wrap(indexBytes).order(ByteOrder.LITTLE_ENDIAN)
                if (bb.int != ZSTD_SKIPPABLE_MAGIC) return@runCatching null
                val payloadLen = bb.int
                if (payloadLen < 12 || payloadLen - 12 > bb.remaining()) return@runCatching null
                val payload = ByteArray(payloadLen - 12)
                bb.get(payload)
                parseIndexPayload(payload)
            }.onFailure { err ->
                if (err is javax.crypto.AEADBadTagException || err is SecurityException) throw err
            }.getOrNull()
        }
    }

    /**
     * Random-access single-entry extraction. Uses the inline `RVAIDX01` Zstd skippable index footer
     * to jump directly to the single Zstd frame containing [entryPath] (for both unencrypted `.tar.zst`
     * and encrypted `.rvb2` containers) without decompressing the rest of the archive.
     * Falls back to sequential scan if no index footer is present.
     */
internal fun RevArchiveEngine.extractSingleEntryImpl(
        archiveFile: File,
        entryPath: String,
        outFile: File,
        passphrase: String = ""
    ): Boolean {
        require(archiveFile.exists()) { "ERR_NOT_FOUND: Archive not found at ${archiveFile.absolutePath}" }
        val normalizedTarget = RevSecurityGuards.sanitizeArchiveEntry(entryPath)
            ?: throw SecurityException("ERR_UNSAFE_ARCHIVE: Rejected path '$entryPath'")
        val isEncrypted = RevVaultCrypto.isEncryptedContainer(archiveFile)
        if (isEncrypted && passphrase.isBlank()) {
            throw SecurityException("ERR_CRYPTO: Encrypted archive requires a passphrase")
        }

        val indexedMatch = if (isEncrypted) {
            extractSingleEntryEncryptedIndexed(archiveFile, normalizedTarget, outFile, passphrase)
        } else {
            extractSingleEntryPlainIndexed(archiveFile, normalizedTarget, outFile)
        }
        if (indexedMatch != null) return indexedMatch

        // Fallback sequential TAR scan (for gzip/lz4/none or legacy single-frame archives without RVAIDX01)
        val baseInput: InputStream = if (isEncrypted) {
            RevVaultCrypto.openDecryptingStream(archiveFile, passphrase)
        } else {
            BufferedInputStream(FileInputStream(archiveFile), IO_BUFFER_SIZE)
        }
        baseInput.use { cipherOrRaw ->
            val buffered = BufferedInputStream(cipherOrRaw, IO_BUFFER_SIZE)
            openDecompressStream(buffered).use { tarStream ->
                return scanTarStreamForSingleEntry(tarStream, normalizedTarget, outFile)
            }
        }
    }

internal fun RevArchiveEngine.extractSingleEntryPlainIndexed(
        archiveFile: File,
        targetPath: String,
        outFile: File
    ): Boolean? = runCatching {
        RandomAccessFile(archiveFile, "r").use { raf ->
            val fileLen = raf.length()
            if (fileLen < 20L) return null
            raf.seek(fileLen - 8L)
            val tail = ByteArray(8)
            raf.readFully(tail)
            if (!tail.contentEquals(INDEX_FOOTER_MAGIC)) return null
            raf.seek(fileLen - 12L)
            val frameTotalSize = readIntLE(raf)
            if (frameTotalSize <= 20 || frameTotalSize > fileLen) return null
            val frameStart = fileLen - frameTotalSize
            raf.seek(frameStart)
            if (readIntLE(raf) != ZSTD_SKIPPABLE_MAGIC) return null
            val payloadLen = readIntLE(raf)
            if (payloadLen < 12 || payloadLen > frameTotalSize - 8) return null
            val payload = ByteArray(payloadLen - 12)
            raf.readFully(payload)
            val indexMap = parseIndexPayload(payload) ?: return null
            val entry = indexMap[targetPath] ?: return false
            if (entry.frameRawStart < 0L || entry.frameRawStart >= frameStart) return null

            raf.seek(entry.frameRawStart)
            val sliceStream = object : InputStream() {
                override fun read(): Int = raf.read()
                override fun read(b: ByteArray, off: Int, len: Int): Int = raf.read(b, off, len)
            }
            val zis = ZstdInputStream(BufferedInputStream(sliceStream, IO_BUFFER_SIZE)).apply {
                setContinuous(true)
            }
            zis.use { tarStream ->
                if (entry.offsetInFrame > 0L) {
                    RevTarWire.skipFully(tarStream, entry.offsetInFrame, ByteArray(IO_BUFFER_SIZE))
                }
                return scanTarStreamForSingleEntry(tarStream, targetPath, outFile)
            }
        }
    }.getOrNull()

internal fun RevArchiveEngine.extractSingleEntryEncryptedIndexed(
        archiveFile: File,
        targetPath: String,
        outFile: File,
        passphrase: String
    ): Boolean? {
        // Propagate wrong-password / corrupt-container AEAD errors directly, only falling back on malformed index frames
        val reader = RevVaultCrypto.openRandomAccessReader(archiveFile, passphrase)
        return reader.use {
            runCatching {
                if (reader.chunkCount == 0) return@runCatching null
                val tailChunkStart = (reader.chunkCount - 2).coerceAtLeast(0)
                val baos = ByteArrayOutputStream()
                for (i in tailChunkStart until reader.chunkCount) {
                    baos.write(reader.decryptChunk(i))
                }
                val tailBytes = baos.toByteArray()
                if (tailBytes.size < 20) return@runCatching null
                val suffix = tailBytes.copyOfRange(tailBytes.size - 8, tailBytes.size)
                if (!suffix.contentEquals(INDEX_FOOTER_MAGIC)) return@runCatching null
                val frameTotalSize = ByteBuffer.wrap(tailBytes, tailBytes.size - 12, 4).order(ByteOrder.LITTLE_ENDIAN).int
                if (frameTotalSize <= 20) return@runCatching null
                val totalPlainApprox = (reader.chunkCount - 1).toLong() * reader.chunkSize +
                    reader.decryptChunk(reader.chunkCount - 1).size
                if (frameTotalSize > totalPlainApprox) return@runCatching null
                val framePlainStart = (totalPlainApprox - frameTotalSize).coerceAtLeast(0L)
                val indexBytes = reader.openStreamAtPlainOffset(framePlainStart).use { it.readBytes() }
                if (indexBytes.size < 20) return@runCatching null
                val bb = ByteBuffer.wrap(indexBytes).order(ByteOrder.LITTLE_ENDIAN)
                if (bb.int != ZSTD_SKIPPABLE_MAGIC) return@runCatching null
                val payloadLen = bb.int
                if (payloadLen < 12 || payloadLen - 12 > bb.remaining()) return@runCatching null
                val payload = ByteArray(payloadLen - 12)
                bb.get(payload)
                val indexMap = parseIndexPayload(payload) ?: return@runCatching null
                val entry = indexMap[targetPath] ?: return@runCatching false
                if (entry.frameRawStart < 0L || entry.frameRawStart >= framePlainStart) return@runCatching null

                reader.openStreamAtPlainOffset(entry.frameRawStart).use { plainSlice ->
                    val zis = ZstdInputStream(BufferedInputStream(plainSlice, IO_BUFFER_SIZE)).apply {
                        setContinuous(true)
                    }
                    zis.use { tarStream ->
                        if (entry.offsetInFrame > 0L) {
                            RevTarWire.skipFully(tarStream, entry.offsetInFrame, ByteArray(IO_BUFFER_SIZE))
                        }
                        scanTarStreamForSingleEntry(tarStream, targetPath, outFile)
                    }
                }
            }.onFailure { err ->
                if (err is javax.crypto.AEADBadTagException || err is SecurityException) throw err
            }.getOrNull()
        }
    }

internal fun RevArchiveEngine.scanTarStreamForSingleEntry(
        tarStream: InputStream,
        normalizedTarget: String,
        outFile: File
    ): Boolean {
        val headerBuf = ByteArray(RevTarWire.TAR_BLOCK)
        val ioBuf = ByteArray(IO_BUFFER_SIZE)
        var pendingLongName: String? = null
        var pendingPax: Map<String, ByteArray>? = null
        while (RevTarWire.readExact(tarStream, headerBuf)) {
            if (RevTarWire.isZeroBlock(headerBuf)) break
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
            if (type == 'L'.code.toByte()) {
                val nameBytes = readEntryBytes(tarStream, hdr.size)
                skipTarPadding(tarStream, hdr.size, ioBuf)
                pendingLongName = String(nameBytes, Charsets.UTF_8).trimEnd('\u0000', '\n')
                continue
            }
            val pax = pendingPax
            val longName = pendingLongName
            pendingPax = null
            pendingLongName = null

            val sparseSpec = RevTarWire.parseSparsePax(pax)
            val rawName = sparseSpec?.realName?.takeIf { it.isNotBlank() }
                ?: pax?.get("path")?.let { String(it, Charsets.UTF_8) }
                ?: longName
                ?: hdr.name
            val entrySize = pax?.get("size")?.let { String(it, Charsets.UTF_8).toLongOrNull() } ?: hdr.size
            val safe = RevSecurityGuards.sanitizeArchiveEntry(rawName)
            if (safe == normalizedTarget && (type == '0'.code.toByte() || type == 0.toByte() || sparseSpec != null)) {
                outFile.parentFile?.mkdirs()
                if (sparseSpec != null) {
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
                            raf.seek(ext.offset)
                            var left = minOf(ext.length, remainingPayload)
                            while (left > 0L) {
                                val want = minOf(ioBuf.size.toLong(), left).toInt()
                                val read = tarStream.read(ioBuf, 0, want)
                                if (read <= 0) {
                                    throw EOFException("ERR_TRUNCATED_ARCHIVE: Unexpected EOF while extracting sparse '$rawName'")
                                }
                                raf.write(ioBuf, 0, read)
                                left -= read
                                remainingPayload -= read
                            }
                        }
                    }
                } else {
                    BufferedOutputStream(FileOutputStream(outFile), IO_BUFFER_SIZE).use { fos ->
                        var left = entrySize
                        while (left > 0L) {
                            val want = minOf(ioBuf.size.toLong(), left).toInt()
                            val read = tarStream.read(ioBuf, 0, want)
                            if (read <= 0) {
                                throw EOFException("ERR_TRUNCATED_ARCHIVE: Unexpected EOF while extracting '$rawName'")
                            }
                            fos.write(ioBuf, 0, read)
                            left -= read
                        }
                    }
                }
                return true
            } else {
                skipPayloadAndPadding(tarStream, entrySize, ioBuf)
            }
        }
        return false
    }

internal fun RevArchiveEngine.verifyArchiveImpl(
        archiveFile: File,
        passphrase: String = "",
        expectedSha256: String? = null
    ): RevArchiveEngine.ArchiveStats {
        require(archiveFile.exists()) { "ERR_NOT_FOUND: Archive not found at ${archiveFile.absolutePath}" }
        val isEncrypted = RevVaultCrypto.isEncryptedContainer(archiveFile)
        if (isEncrypted && passphrase.isBlank()) {
            throw SecurityException("ERR_CRYPTO: Encrypted archive requires a passphrase")
        }
        var entries = 0
        var bytesDone = 0L
        val ioBuf = ByteArray(IO_BUFFER_SIZE)
        val shaDigest = MessageDigest.getInstance("SHA-256")
        var sawEndOfArchive = false

        DigestInputStream(BufferedInputStream(FileInputStream(archiveFile), IO_BUFFER_SIZE), shaDigest).use { digestIn ->
            val nonClosingDigest = NonClosingInputStream(digestIn)
            val baseInput: InputStream = if (isEncrypted) {
                RevVaultCrypto.openDecryptingStream(nonClosingDigest, passphrase)
            } else {
                nonClosingDigest
            }
            baseInput.use { cipherOrRaw ->
                val buffered = BufferedInputStream(cipherOrRaw, IO_BUFFER_SIZE)
                openDecompressStream(buffered).use { tarStream ->
                    val headerBuf = ByteArray(RevTarWire.TAR_BLOCK)
                    val secondZeroBuf = ByteArray(RevTarWire.TAR_BLOCK)
                    var pendingPax: Map<String, ByteArray>? = null
                    while (RevTarWire.readExact(tarStream, headerBuf)) {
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
                        if (type == 'g'.code.toByte() || type == 'L'.code.toByte() || type == 'K'.code.toByte()) {
                            skipPayloadAndPadding(tarStream, hdr.size, ioBuf)
                            continue
                        }
                        val pax = pendingPax
                        pendingPax = null
                        val entrySize = pax?.get("size")?.let { String(it, Charsets.UTF_8).toLongOrNull() } ?: hdr.size
                        entries++
                        bytesDone += entrySize
                        skipPayloadAndPadding(tarStream, entrySize, ioBuf)
                    }
                    // Drain any remaining compressed/decompressed trailing data (triggers final zstd checksum / AEAD final tag)
                    while (tarStream.read(ioBuf) >= 0) {
                        // consume until EOF
                    }
                }
            }
            // Drain any trailing raw bytes (e.g. skippable index frames) so SHA-256 covers the entire file
            while (digestIn.read(ioBuf) >= 0) {
                // consume remaining bytes for digest
            }
        }
        if (!sawEndOfArchive) {
            throw EOFException("ERR_TRUNCATED_ARCHIVE: Archive ended before TAR end-of-archive marker")
        }
        val actualSha = shaDigest.digest().joinToString("") { "%02x".format(it) }
        if (!expectedSha256.isNullOrBlank() && !actualSha.equals(expectedSha256.trim(), ignoreCase = true)) {
            throw SecurityException("ERR_CHECKSUM_MISMATCH: Archive SHA-256 mismatch (expected $expectedSha256, got $actualSha)")
        }
        return RevArchiveEngine.ArchiveStats(
            entriesProcessed = entries,
            bytesProcessed = bytesDone,
            encrypted = isEncrypted,
            archiveSha256 = actualSha
        )
    }

internal fun RevArchiveEngine.parseIndexPayload(payload: ByteArray): Map<String, IndexedEntry>? = runCatching {
        val dis = DataInputStream(ByteArrayInputStream(payload))
        val count = dis.readInt()
        if (count < 0 || count > 2_000_000) return@runCatching null
        val map = HashMap<String, IndexedEntry>(count)
        repeat(count) {
            val pLen = dis.readInt()
            if (pLen <= 0 || pLen > 8192) return@runCatching null
            val pBytes = ByteArray(pLen)
            dis.readFully(pBytes)
            val frameStart = dis.readLong()
            val offsetInFrame = dis.readLong()
            val size = dis.readLong()
            val path = String(pBytes, Charsets.UTF_8)
            map[path] = IndexedEntry(path, frameStart, offsetInFrame, size)
        }
        map
    }.getOrNull()
