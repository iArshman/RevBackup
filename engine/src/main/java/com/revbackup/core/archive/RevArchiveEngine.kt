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

/**
 * RevCore streaming POSIX TAR + PAX + multi-frame Zstandard (.tar.zst) & RVB2 chunked-AEAD archive engine.
 *
 * Security & performance guarantees:
 * 1. ZERO plaintext temp files: streams TAR -> multi-frame Zstd / raw Zstd STORE (2..4 workers) -> Chunked AEAD directly.
 *    Computes SHA-256 inline during pack (no second 1 GB read pass).
 * 2. Skips Zstd compression (writes RFC 8878 Raw Zstd frames) for incompressible media/APK/archive extensions.
 * 3. Writes an inline `RVAIDX01` Zstd Skippable Frame index footer so [extractSingleEntry] seeks O(1)
 *    without decompressing the whole archive (for both unencrypted `.tar.zst` and encrypted `.rvb2`).
 * 4. Single-pass streaming DFS walk with 256 KiB I/O buffers and `SEEK_DATA`/`SEEK_HOLE` sparse detection.
 * 5. Path traversal, symlink-escape, explicit UID/GID ownership, merge-over/clean restore, and batched `restorecon`.
 */
object RevArchiveEngine {

    data class ArchiveEntryMeta(
        val path: String,
        val sizeBytes: Long,
        val isDir: Boolean = false,
        val isSymlink: Boolean = false
    )

    data class ArchiveEntryPage(
        val totalEntries: Int,
        val offset: Int,
        val limit: Int,
        val entries: List<ArchiveEntryMeta>
    ) {
        val totalCount: Int get() = totalEntries
        val hasMore: Boolean get() = (offset + entries.size) < totalEntries
    }


    data class ArchiveStats(
        val entriesProcessed: Int,
        val bytesProcessed: Long,
        val encrypted: Boolean,
        val skippedSpecial: Int = 0,
        val warnings: List<String> = emptyList(),
        val archiveSha256: String = "",
        val incompressibleStoredCount: Int = 0,
        val sparseHolesDetected: Int = 0,
        val skippedExisting: Int = 0,
        val skippedRestoreconViaXattr: Boolean = false
    )

    data class TreeSource(
        val rootDir: File,
        val archivePrefix: String,
        val excludeCache: Boolean = true,
        val includeGlobs: List<String> = emptyList(),
        val excludeGlobs: List<String> = emptyList(),
        val isAppData: Boolean = archivePrefix == "ce" || archivePrefix == "de",
        val exactPaths: Set<String> = emptySet()
    )

    data class RestoreTarget(
        val archivePrefix: String,
        val targetDir: File,
        val targetUid: Int = -1,
        val targetGid: Int = -1,
        val cacheGid: Int = -1,
        val restoreSelinux: Boolean = true,
        val requireExplicitOwnership: Boolean = false
    )


    fun defaultZstdWorkers(): Int =
        Runtime.getRuntime().availableProcessors().coerceIn(2, 4)

    fun isIncompressibleExtension(fileName: String): Boolean {
        val ext = fileName.substringAfterLast('.', "").lowercase()
        return ext in INCOMPRESSIBLE_EXTENSIONS
    }

    /** Resolves canonical codec name (`zstd`, `gzip`, `lz4`, `none`) from explicit spec or archive filename. */
    fun resolveCodecName(codecSpec: String, fileName: String = ""): String {
        val raw = codecSpec.trim().lowercase().substringBefore(':')
        if (raw in setOf("zstd", "gzip", "gz", "lz4", "none", "tar")) {
            return when (raw) {
                "gz" -> "gzip"
                "tar" -> "none"
                else -> raw
            }
        }
        val base = fileName.lowercase().removeSuffix(".rvb2")
        return when {
            base.endsWith(".lz4") -> "lz4"
            base.endsWith(".gz") || base.endsWith(".tgz") -> "gzip"
            base.endsWith(".tar") -> "none"
            else -> "zstd"
        }
    }

    /** Parses optional compression level suffix (e.g. `zstd:10` -> 10). */
    fun resolveZstdLevel(codecSpec: String, fallback: Int = 1): Int {
        val part = codecSpec.substringAfter(':', "").toIntOrNull()
        return (part ?: fallback).coerceIn(1, 19)
    }

    fun archiveExtensionForCodec(codecSpec: String, encrypted: Boolean): String {
        val base = when (resolveCodecName(codecSpec)) {
            "gzip" -> "tar.gz"
            "lz4" -> "tar.lz4"
            "none" -> "tar"
            else -> "tar.zst"
        }
        return if (encrypted) "$base.rvb2" else base
    }

    fun findArchiveFile(dir: File, baseName: String): File? {
        val candidates = listOf(
            "$baseName.tar.zst.rvb2",
            "$baseName.tar.lz4.rvb2",
            "$baseName.tar.gz.rvb2",
            "$baseName.tar.rvb2",
            "$baseName.tar.zst",
            "$baseName.tar.lz4",
            "$baseName.tar.gz",
            "$baseName.tar"
        )
        return candidates.map { File(dir, it) }.firstOrNull { it.exists() }
    }


    fun packTreesToArchive(
        sources: List<TreeSource>,
        outArchiveFile: File,
        passphrase: String = "",
        zstdLevel: Int = 1,
        zstdWorkers: Int = defaultZstdWorkers(),
        tempDir: File? = null,
        codec: String = "",
        isCancelled: () -> Boolean = { false },
        onWarning: (String) -> Unit = {},
        onProgress: (percent: Int, currentItem: String, bytesDone: Long, totalBytes: Long) -> Unit = { _, _, _, _ -> }
    ): ArchiveStats = packTreesToArchiveImpl(
        sources, outArchiveFile, passphrase, zstdLevel, zstdWorkers, tempDir, codec, isCancelled, onWarning, onProgress
    )

    fun packTreesToStream(
        sources: List<TreeSource>,
        rawOutputStream: OutputStream,
        archiveFileNameHint: String = "data.tar.zst",
        passphrase: String = "",
        zstdLevel: Int = 1,
        zstdWorkers: Int = defaultZstdWorkers(),
        codec: String = "",
        isCancelled: () -> Boolean = { false },
        onWarning: (String) -> Unit = {},
        onProgress: (percent: Int, currentItem: String, bytesDone: Long, totalBytes: Long) -> Unit = { _, _, _, _ -> }
    ): ArchiveStats = packTreesToStreamImpl(
        sources, rawOutputStream, archiveFileNameHint, passphrase, zstdLevel, zstdWorkers, codec, isCancelled, onWarning, onProgress
    )

    fun listArchiveEntriesPage(
        archiveFile: File,
        passphrase: String = "",
        offset: Int = 0,
        limit: Int = 500
    ): ArchiveEntryPage = listArchiveEntriesPageImpl(archiveFile, passphrase, offset, limit)

    fun extractSingleEntry(
        archiveFile: File,
        entryPath: String,
        outFile: File,
        passphrase: String = ""
    ): Boolean = extractSingleEntryImpl(archiveFile, entryPath, outFile, passphrase)

    fun unpackArchiveToTargets(
        archiveFile: File,
        targets: List<RestoreTarget>,
        passphrase: String = "",
        cleanRestore: Boolean = false,
        skipExisting: Boolean = false,
        excludeRelPaths: Set<String> = emptySet(),
        stagingParentDir: File? = null,
        expectedSha256: String = "",
        isCancelled: () -> Boolean = { false },
        onWarning: (String) -> Unit = {},
        onProgress: (percent: Int, currentItem: String, bytesDone: Long, totalBytes: Long) -> Unit = { _, _, _, _ -> }
    ): ArchiveStats = unpackArchiveToTargetsImpl(
        archiveFile, targets, passphrase, cleanRestore, skipExisting, excludeRelPaths, stagingParentDir, expectedSha256, isCancelled, onWarning, onProgress
    )

    fun unpackStreamToTargets(
        rawInputStream: InputStream,
        isAlreadyDecrypted: Boolean = false,
        encryptedFlag: Boolean = false,
        totalArchiveBytesHint: Long = 1L,
        archiveNameHint: String = "archive",
        targets: List<RestoreTarget>,
        passphrase: String = "",
        cleanRestore: Boolean = false,
        skipExisting: Boolean = false,
        excludeRelPaths: Set<String> = emptySet(),
        stagingParentDir: File? = null,
        preCommitVerify: (() -> Unit)? = null,
        isCancelled: () -> Boolean = { false },
        onWarning: (String) -> Unit = {},
        onProgress: (percent: Int, currentItem: String, bytesDone: Long, totalBytes: Long) -> Unit = { _, _, _, _ -> }
    ): ArchiveStats = unpackStreamToTargetsImpl(
        rawInputStream, isAlreadyDecrypted, encryptedFlag, totalArchiveBytesHint, archiveNameHint, targets, passphrase, cleanRestore, skipExisting, excludeRelPaths, stagingParentDir, preCommitVerify, isCancelled, onWarning, onProgress
    )

    fun verifyArchive(
        archiveFile: File,
        passphrase: String = "",
        expectedSha256: String? = null
    ): ArchiveStats = verifyArchiveImpl(archiveFile, passphrase, expectedSha256)
}

internal const val IO_BUFFER_SIZE = RevTarWire.IO_BUFFER_SIZE
internal const val FRAME_TARGET_PLAIN_BYTES = 64L * 1024L * 1024L
internal const val ZSTD_SKIPPABLE_MAGIC = 0x184D2A5D
internal const val ENTRY_CACHE_MAX = 8
internal const val ENTRY_CACHE_TTL_MS = 10L * 60L * 1000L
internal val INDEX_FOOTER_MAGIC = byteArrayOf('R'.code.toByte(), 'V'.code.toByte(), 'A'.code.toByte(), 'I'.code.toByte(), 'D'.code.toByte(), 'X'.code.toByte(), '0'.code.toByte(), '1'.code.toByte())
internal val DEFAULT_CACHE_DIR_NAMES = setOf("cache", "code_cache")
internal val INCOMPRESSIBLE_EXTENSIONS = setOf(
    "jpg", "jpeg", "png", "webp", "mp4", "mkv", "zip", "apk",
    "gz", "zst", "lz4", "mp3", "aac", "ogg", "opus", "m4a", "flac", "mov", "avi", "webm", "heic", "avif", "7z", "rar", "xz", "br", "jar", "obb", "woff2", "pdf"
)
internal val ZERO_BUF = ByteArray(IO_BUFFER_SIZE)

internal data class CachedEntryListing(
    val fileLength: Long,
    val fileMtime: Long,
    val createdAtMs: Long,
    val entries: List<RevArchiveEngine.ArchiveEntryMeta>
)

internal val entryCacheLock = Any()
internal val entryListingCache = object : LinkedHashMap<String, CachedEntryListing>(12, 0.75f, true) {
    override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, CachedEntryListing>?): Boolean =
        size > ENTRY_CACHE_MAX
}

internal data class IndexedEntry(
    val path: String,
    val frameRawStart: Long,
    val offsetInFrame: Long,
    val fileSize: Long
)

internal data class StagedEntryMeta(
    val kind: RevPosixFs.PosixFileKind,
    val mode: Int,
    val mtimeSec: Long,
    val symlinkTarget: String? = null,
    val uid: Int = -1,
    val gid: Int = -1,
    val metadataApplied: Boolean = false
)

internal fun writeZeroSpan(out: OutputStream, count: Long, onBytesWritten: (Long) -> Unit) {
    var left = count
    while (left > 0L) {
        val chunk = minOf(left, ZERO_BUF.size.toLong()).toInt()
        out.write(ZERO_BUF, 0, chunk)
        left -= chunk
        onBytesWritten(chunk.toLong())
    }
}

internal fun readIntLE(raf: RandomAccessFile): Int {
    val b = ByteArray(4)
    raf.readFully(b)
    return ByteBuffer.wrap(b).order(ByteOrder.LITTLE_ENDIAN).int
}

internal fun openDecompressStream(buffered: BufferedInputStream): InputStream {
    buffered.mark(4)
    val b0 = buffered.read()
    val b1 = buffered.read()
    val b2 = buffered.read()
    val b3 = buffered.read()
    buffered.reset()
    return when {
        b0 == 0x28 && b1 == 0xB5 && b2 == 0x2F && b3 == 0xFD ->
            ZstdInputStream(buffered).apply { setContinuous(true) }
        b0 == 0x1F && b1 == 0x8B -> GZIPInputStream(buffered, IO_BUFFER_SIZE)
        b0 == 0x04 && b1 == 0x22 && b2 == 0x4D && b3 == 0x18 -> RevLz4Frame.Lz4FrameInputStream(buffered)
        else -> buffered
    }
}

internal fun readEntryBytes(input: InputStream, size: Long): ByteArray {
    if (size <= 0L || size > 4 * 1024 * 1024L) return ByteArray(0)
    val out = ByteArray(size.toInt())
    if (!RevTarWire.readExact(input, out, out.size)) {
        throw EOFException("ERR_TRUNCATED_ARCHIVE: Truncated TAR metadata entry ($size bytes)")
    }
    return out
}

internal fun skipTarPadding(input: InputStream, dataSize: Long, scratch: ByteArray) {
    val rem = (dataSize % RevTarWire.TAR_BLOCK).toInt()
    if (rem != 0) {
        RevTarWire.skipFully(input, (RevTarWire.TAR_BLOCK - rem).toLong(), scratch)
    }
}

internal fun skipPayloadAndPadding(input: InputStream, dataSize: Long, scratch: ByteArray) {
    if (dataSize > 0L) {
        RevTarWire.skipFully(input, dataSize, scratch)
        skipTarPadding(input, dataSize, scratch)
    }
}

internal class CountingOutputStream(out: OutputStream) : FilterOutputStream(out) {
    var count: Long = 0L
        private set

    override fun write(b: Int) {
        out.write(b)
        count++
    }

    override fun write(b: ByteArray, off: Int, len: Int) {
        out.write(b, off, len)
        count += len
    }
}

internal class DigestOutputStream(
    out: OutputStream,
    internal val digest: MessageDigest
) : FilterOutputStream(out) {
    override fun write(b: Int) {
        out.write(b)
        digest.update(b.toByte())
    }

    override fun write(b: ByteArray, off: Int, len: Int) {
        out.write(b, off, len)
        digest.update(b, off, len)
    }
}

internal class NonClosingOutputStream(out: OutputStream) : FilterOutputStream(out) {
    override fun write(b: ByteArray, off: Int, len: Int) {
        out.write(b, off, len)
    }

    override fun close() {
        out.flush()
    }
}

internal class NonClosingInputStream(internal val delegate: InputStream) : InputStream() {
    override fun read(): Int = delegate.read()
    override fun read(b: ByteArray, off: Int, len: Int): Int = delegate.read(b, off, len)
    override fun available(): Int = delegate.available()
    override fun close() {
        // Intentionally keep delegate open so trailing bytes can be hashed by caller
    }
}

/**
 * Writes an RFC 8878 valid Zstd frame containing uncompressed Raw_Block blocks (<= 128 KiB each),
 * skipping CPU compression completely for incompressible files while remaining 100% readable
 * by any Zstd decoder.
 */
internal class ZstdRawFrameOutputStream(
    internal val out: OutputStream,
    internal val blockBuf: ByteArray = ByteArray(128 * 1024)
) : OutputStream() {
    private var bufPos = 0
    private var headerWritten = false
    private var closed = false

    internal fun writeFrameHeaderIfNeeded() {
        if (!headerWritten) {
            headerWritten = true
            // Magic: 0xFD2FB528 LE, FHD: 0x00, Window_Descriptor: 0x40 (256 KiB)
            out.write(byteArrayOf(0x28, 0xB5.toByte(), 0x2F, 0xFD.toByte(), 0x00, 0x40))
        }
    }

    internal fun emitBlock(isLast: Boolean) {
        writeFrameHeaderIfNeeded()
        val headerVal = (bufPos shl 3) or (if (isLast) 1 else 0)
        out.write(
            byteArrayOf(
                (headerVal and 0xFF).toByte(),
                ((headerVal ushr 8) and 0xFF).toByte(),
                ((headerVal ushr 16) and 0xFF).toByte()
            )
        )
        if (bufPos > 0) {
            out.write(blockBuf, 0, bufPos)
            bufPos = 0
        }
    }

    override fun write(b: Int) {
        if (closed) throw IllegalStateException("Stream closed")
        if (bufPos == blockBuf.size) emitBlock(isLast = false)
        blockBuf[bufPos++] = b.toByte()
    }

    override fun write(b: ByteArray, off: Int, len: Int) {
        if (closed) throw IllegalStateException("Stream closed")
        var pos = off
        var left = len
        while (left > 0) {
            if (bufPos == blockBuf.size) emitBlock(isLast = false)
            val take = minOf(blockBuf.size - bufPos, left)
            System.arraycopy(b, pos, blockBuf, bufPos, take)
            bufPos += take
            pos += take
            left -= take
        }
    }

    override fun close() {
        if (closed) return
        closed = true
        emitBlock(isLast = true)
        out.flush()
    }
}

