package com.revbackup.core.crypto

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
import java.io.InputStream
import java.io.OutputStream
import java.nio.ByteBuffer
import java.security.SecureRandom
import java.util.Arrays
import javax.crypto.AEADBadTagException
import javax.crypto.Cipher
import javax.crypto.SecretKey
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec


internal class ChunkedAeadOutputStream(
    private val out: DataOutputStream,
    private val key: RevVaultCrypto.ZeroizableAesKey,
    private val magicBytes: ByteArray,
    private val version: Byte,
    private val role: Byte,
    private val noncePrefix: ByteArray,
    private val chunkSize: Int
) : RevVaultCrypto.EncryptingOutputStream() {
    private val buf = ByteArray(chunkSize)
    private var pos = 0
    private var chunkIndex = 0
    private var closed = false
    private var aborted = false
    private val cipher: Cipher = Cipher.getInstance("AES/GCM/NoPadding")

    override fun abort() {
        aborted = true
    }

    override fun write(b: Int) {
        if (closed) throw IllegalStateException("Stream already closed")
        if (aborted) throw IllegalStateException("Stream aborted")
        try {
            buf[pos++] = b.toByte()
            if (pos == chunkSize) {
                emitChunk(isFinal = false)
            }
        } catch (t: Throwable) {
            aborted = true
            throw t
        }
    }

    override fun write(b: ByteArray, off: Int, len: Int) {
        if (closed) throw IllegalStateException("Stream already closed")
        if (aborted) throw IllegalStateException("Stream aborted")
        try {
            var offset = off
            var remaining = len
            while (remaining > 0) {
                val space = chunkSize - pos
                val toCopy = minOf(space, remaining)
                System.arraycopy(b, offset, buf, pos, toCopy)
                pos += toCopy
                offset += toCopy
                remaining -= toCopy
                if (pos == chunkSize) {
                    emitChunk(isFinal = false)
                }
            }
        } catch (t: Throwable) {
            aborted = true
            throw t
        }
    }

    private fun emitChunk(isFinal: Boolean) {
        val plain = if (pos == chunkSize) buf else buf.copyOf(pos)
        writeEncryptedChunk(out, cipher, key, magicBytes, version, role, noncePrefix, chunkIndex, isFinal, plain)
        if (plain !== buf) Arrays.fill(plain, 0.toByte())
        pos = 0
        chunkIndex++
    }

    override fun close() {
        if (closed) return
        closed = true
        try {
            if (!aborted) {
                emitChunk(isFinal = true)
                out.flush()
            }
        } finally {
            Arrays.fill(buf, 0.toByte())
            key.wipe()
            runCatching { out.close() }
        }
    }
}

internal class ChunkedAeadInputStream(
    private val input: DataInputStream,
    private val key: RevVaultCrypto.ZeroizableAesKey,
    private val magicBytes: ByteArray,
    private val version: Byte,
    private val role: Byte,
    private val noncePrefix: ByteArray,
    private val maxChunkPlaintext: Int
) : InputStream() {
    private var currentPlain: ByteArray = ByteArray(0)
    private var currentPos = 0
    private var chunkIndex = 0
    private var reachedFinal = false
    private var closed = false
    private val cipher: Cipher = Cipher.getInstance("AES/GCM/NoPadding")

    override fun read(): Int {
        val one = ByteArray(1)
        val n = read(one, 0, 1)
        return if (n < 0) -1 else (one[0].toInt() and 0xFF)
    }

    override fun read(b: ByteArray, off: Int, len: Int): Int {
        if (len == 0) return 0
        if (closed) return -1
        while (currentPos >= currentPlain.size) {
            if (reachedFinal) return -1
            loadNextChunk()
        }
        val avail = currentPlain.size - currentPos
        val toCopy = minOf(avail, len)
        System.arraycopy(currentPlain, currentPos, b, off, toCopy)
        currentPos += toCopy
        return toCopy
    }

    private fun loadNextChunk() {
        val ctLen = try {
            input.readInt()
        } catch (_: EOFException) {
            throw SecurityException("ERR_CRYPTO_TRUNCATED: Encrypted archive ended unexpectedly before final chunk")
        }
        if (ctLen < 16 || ctLen > maxChunkPlaintext + 16) {
            throw IllegalArgumentException("ERR_CRYPTO: Corrupt chunk length $ctLen")
        }
        val finalFlag = input.readByte().toInt() != 0
        if (!finalFlag && ctLen != maxChunkPlaintext + 16) {
            throw SecurityException("ERR_CRYPTO: Non-final chunk length mismatch ($ctLen != ${maxChunkPlaintext + 16})")
        }
        val ct = ByteArray(ctLen)
        input.readFully(ct)
        val iv = buildChunkIv(noncePrefix, chunkIndex)
        val aad = buildChunkAad(magicBytes, version, role, chunkIndex, finalFlag)
        cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(RevVaultCrypto.GCM_TAG_BITS, iv))
        cipher.updateAAD(aad)
        val plain = try {
            cipher.doFinal(ct)
        } catch (_: AEADBadTagException) {
            throw AEADBadTagException("ERR_WRONG_PASSWORD: Wrong passphrase or corrupted encrypted archive")
        }
        Arrays.fill(currentPlain, 0.toByte())
        currentPlain = plain
        currentPos = 0
        chunkIndex++
        if (finalFlag) {
            reachedFinal = true
            if (input.read() != -1) {
                throw SecurityException("ERR_CRYPTO_TRAILING: Unexpected trailing bytes after authenticated final chunk")
            }
        }
    }

    override fun close() {
        if (closed) return
        closed = true
        Arrays.fill(currentPlain, 0.toByte())
        key.wipe()
        runCatching { input.close() }
    }
}

internal fun writeEncryptedChunk(
    out: DataOutputStream,
    cipher: Cipher,
    key: SecretKey,
    magicBytes: ByteArray,
    version: Byte,
    role: Byte,
    noncePrefix: ByteArray,
    chunkIndex: Int,
    isFinal: Boolean,
    plain: ByteArray
) {
    val iv = buildChunkIv(noncePrefix, chunkIndex)
    val aad = buildChunkAad(magicBytes, version, role, chunkIndex, isFinal)
    cipher.init(Cipher.ENCRYPT_MODE, key, GCMParameterSpec(RevVaultCrypto.GCM_TAG_BITS, iv))
    cipher.updateAAD(aad)
    val ct = cipher.doFinal(plain)
    out.writeInt(ct.size)
    out.writeByte(if (isFinal) 1 else 0)
    out.write(ct)
}

internal fun buildChunkIv(noncePrefix: ByteArray, chunkIndex: Int): ByteArray =
    ByteBuffer.allocate(RevVaultCrypto.GCM_IV_LEN)
        .put(noncePrefix)
        .putInt(chunkIndex)
        .array()

internal fun buildChunkAad(magicBytes: ByteArray, version: Byte, role: Byte, chunkIndex: Int, isFinal: Boolean): ByteArray =
    ByteBuffer.allocate(4 + 1 + 1 + 4 + 1)
        .put(magicBytes)
        .put(version)
        .put(role)
        .putInt(chunkIndex)
        .put(if (isFinal) 1.toByte() else 0.toByte())
        .array()


internal fun openRandomAccessReaderImpl(
    inputFile: File,
    passphrase: String,
    expectedRole: Byte? = null
): RevVaultCrypto.RandomAccessContainerReader {
    require(inputFile.exists() && inputFile.isFile) { "ERR_NOT_FOUND: Encrypted archive not found" }
    require(passphrase.isNotEmpty()) { "ERR_CRYPTO: Passphrase cannot be empty" }
    val raf = java.io.RandomAccessFile(inputFile, "r")
    var handedOff = false
    try {
        val magic = ByteArray(4)
        raf.readFully(magic)
        if (!magic.contentEquals(RevVaultCrypto.MAGIC_RVB2)) {
            throw IllegalArgumentException("ERR_CRYPTO: Random-access reader requires RVB2 container")
        }
        val version = raf.readByte()
        val role: Byte
        val chunkSize: Int
        val key: RevVaultCrypto.ZeroizableAesKey
        val noncePrefix = ByteArray(RevVaultCrypto.NONCE_PREFIX_LEN)
        when (version) {
            RevVaultCrypto.FORMAT_VERSION_3, RevVaultCrypto.FORMAT_VERSION_4 -> {
                role = raf.readByte()
                if (expectedRole != null && role != expectedRole) {
                    throw IllegalArgumentException("ERR_CRYPTO: Archive role mismatch")
                }
                val memoryKiB = raf.readInt()
                val packedParams = raf.readInt()
                val parallelism = (packedParams ushr 16) and 0xFFFF
                val iterations = packedParams and 0xFFFF
                chunkSize = raf.readInt()
                if (memoryKiB !in 8..(512 * 1024) || parallelism !in 1..32 || iterations !in 1..100 ||
                    chunkSize !in RevVaultCrypto.MIN_CHUNK_SIZE..(16 * 1024 * 1024)
                ) {
                    throw IllegalArgumentException("ERR_CRYPTO: Invalid Argon2id or chunk parameters")
                }
                val salt = ByteArray(RevVaultCrypto.SALT_LEN).also { raf.readFully(it) }
                raf.readFully(noncePrefix)
                val masterKey = RevVaultKdfSupport.getOrDeriveArgon2Master(
                    passphrase = passphrase,
                    salt = salt,
                    memoryKiB = memoryKiB,
                    iterations = iterations,
                    parallelism = parallelism,
                    deriverOverride = RevVaultCrypto.argon2idDeriver
                )
                val effectiveRaw = if (version == RevVaultCrypto.FORMAT_VERSION_4) {
                    try {
                        RevVaultCrypto.deriveHkdfSubkey(masterKey, noncePrefix, role)
                    } finally {
                        Arrays.fill(masterKey, 0.toByte())
                    }
                } else {
                    masterKey
                }
                key = RevVaultCrypto.ZeroizableAesKey(effectiveRaw)
                Arrays.fill(effectiveRaw, 0.toByte())
            }
            RevVaultCrypto.FORMAT_VERSION_2 -> {
                role = raf.readByte()
                if (expectedRole != null && role != expectedRole) {
                    throw IllegalArgumentException("ERR_CRYPTO: Archive role mismatch")
                }
                val iterations = raf.readInt()
                chunkSize = raf.readInt()
                if (iterations !in 10_000..5_000_000 || chunkSize !in RevVaultCrypto.MIN_CHUNK_SIZE..(16 * 1024 * 1024)) {
                    throw IllegalArgumentException("ERR_CRYPTO: Invalid KDF or chunk parameters")
                }
                val salt = ByteArray(RevVaultCrypto.SALT_LEN).also { raf.readFully(it) }
                raf.readFully(noncePrefix)
                key = RevVaultKdfSupport.deriveKey(passphrase, salt, iterations)
            }
            else -> throw IllegalArgumentException("ERR_CRYPTO: Unsupported container version $version")
        }

        val offsets = ArrayList<Long>()
        val ctLens = ArrayList<Int>()
        val finals = ArrayList<Boolean>()
        val fileLen = raf.length()
        while (raf.filePointer < fileLen) {
            val ctLen = raf.readInt()
            if (ctLen < 16 || ctLen > chunkSize + 16) {
                throw IllegalArgumentException("ERR_CRYPTO: Corrupt chunk length $ctLen")
            }
            val isFinal = raf.readByte().toInt() != 0
            if (!isFinal && ctLen != chunkSize + 16) {
                throw SecurityException("ERR_CRYPTO: Non-final chunk length mismatch ($ctLen != ${chunkSize + 16})")
            }
            val payloadPos = raf.filePointer
            offsets.add(payloadPos)
            ctLens.add(ctLen)
            finals.add(isFinal)
            raf.seek(payloadPos + ctLen)
            if (isFinal) break
        }
        if (finals.isEmpty() || !finals.last()) {
            throw SecurityException("ERR_CRYPTO_TRUNCATED: Encrypted archive missing final chunk")
        }
        if (raf.filePointer < fileLen) {
            throw SecurityException("ERR_CRYPTO_TRAILING: Unexpected trailing bytes after authenticated final chunk")
        }
        handedOff = true
        return RevVaultCrypto.RandomAccessContainerReader(
            raf = raf,
            key = key,
            magicBytes = magic,
            version = version,
            role = role,
            noncePrefix = noncePrefix,
            chunkSize = chunkSize,
            chunkOffsets = offsets.toLongArray(),
            chunkCtLens = ctLens.toIntArray(),
            chunkFinals = finals.toBooleanArray()
        )
    } finally {
        if (!handedOff) runCatching { raf.close() }
    }
}
