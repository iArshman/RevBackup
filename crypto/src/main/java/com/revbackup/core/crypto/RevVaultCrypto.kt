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

/**
 * RevBackup Chunked Authenticated Encryption Engine (RVB2 v3/v4 Argon2id / v2 PBKDF2).
 *
 * Supports true zero-plaintext-temp-file streaming via [openEncryptingStream] and
 * [openDecryptingStream]: TAR -> Zstd -> Chunked AES-256-GCM directly to disk and back.
 *
 * RVB2 binary container format:
 *   Version 3 (Argon2id + AES-256-GCM):
 *     [0..3]   4B  magic: "RVB2"
 *     [4]      1B  format version: 3
 *     [5]      1B  role: 0x01=app-archive, 0x02=phone-data, 0x03=cloud-bundle, 0x04=path-archive
 *     [6..9]   4B  memoryKiB (big-endian int, default 32768 = 32 MiB)
 *     [10..13] 4B  (parallelism << 16) | iterations (big-endian int)
 *     [14..17] 4B  chunk size in bytes (big-endian int, default 262,144 = 256 KiB)
 *     [18..33] 16B random salt
 *     [34..41] 8B  random nonce prefix
 *   Version 2 (PBKDF2-HMAC-SHA256 + AES-256-GCM):
 *     [0..3]   4B  magic: "RVB2"
 *     [4]      1B  format version: 2
 *     [5]      1B  role
 *     [6..9]   4B  PBKDF2 iterations (default 600,000)
 *     [10..13] 4B  chunk size in bytes
 *     [14..29] 16B random salt
 *     [30..37] 8B  random nonce prefix
 *   Chunks (0..N):
 *     [0..3] 4B ciphertext+tag length (big-endian int)
 *     [4]    1B final chunk flag (0x00 or 0x01)
 *     [5..]  ciphertext || 16B GCM tag
 *     IV = noncePrefix(8B) || chunkIndex(4B big-endian)
 *     AAD = magic(4B) || version(1B) || role(1B) || chunkIndex(4B) || finalFlag(1B)
 */
object RevVaultCrypto {
    val MAGIC_RVB2: ByteArray = byteArrayOf('R'.code.toByte(), 'V'.code.toByte(), 'B'.code.toByte(), '2'.code.toByte())

    internal const val FORMAT_VERSION_2: Byte = 2
    internal const val FORMAT_VERSION_3: Byte = 3
    const val FORMAT_VERSION_4: Byte = 4
    internal const val SALT_LEN = 16
    internal const val NONCE_PREFIX_LEN = 8
    internal const val GCM_IV_LEN = 12
    internal const val GCM_TAG_BITS = 128
    internal const val KDF_CACHE_MAX_ENTRIES = 128
    internal const val KDF_CACHE_TTL_MS = 30L * 60L * 1000L

    const val MIN_CHUNK_SIZE = 4 * 1024
    const val DEFAULT_CHUNK_SIZE = 256 * 1024
    const val LARGE_CHUNK_SIZE = 1024 * 1024
    const val DEFAULT_PBKDF2_ITERATIONS = 600_000
    const val DEFAULT_ARGON2_MEMORY_KIB = Argon2id.DEFAULT_MEMORY_KIB
    const val DEFAULT_ARGON2_ITERATIONS = Argon2id.DEFAULT_ITERATIONS
    const val DEFAULT_ARGON2_PARALLELISM = Argon2id.DEFAULT_PARALLELISM

    const val ROLE_APP_ARCHIVE: Byte = 1
    const val ROLE_ARCHIVE: Byte = ROLE_APP_ARCHIVE
    const val ROLE_PHONE_DATA: Byte = 2
    const val ROLE_CONFIG: Byte = ROLE_PHONE_DATA
    const val ROLE_CLOUD_BUNDLE: Byte = 3
    const val ROLE_PATH_ARCHIVE: Byte = 4
    const val ROLE_METADATA: Byte = 5

    enum class KdfAlgorithm(val label: String) {
        ARGON2ID("Argon2id (16 MiB, t=3, p=1)"),
        PBKDF2_HMAC_SHA256_600K("PBKDF2-HMAC-SHA256 (600,000 iterations)")
    }

    /**
     * Zeroizable AES SecretKey wrapper whose backing byte array is wiped in place on [wipe],
     * avoiding [javax.crypto.spec.SecretKeySpec.getEncoded]'s defensive clone trap.
     */
    internal class ZeroizableAesKey(rawBytes: ByteArray) : SecretKey {
        private val keyBytes: ByteArray = rawBytes.copyOf()
        @Volatile
        private var wiped: Boolean = false

        override fun getAlgorithm(): String = "AES"
        override fun getFormat(): String = "RAW"
        override fun getEncoded(): ByteArray {
            check(!wiped) { "ERR_CRYPTO: Key has already been wiped" }
            return keyBytes.copyOf()
        }

        fun wipe() {
            wiped = true
            Arrays.fill(keyBytes, 0.toByte())
        }
    }

    /**
     * Streaming encrypting [OutputStream] supporting explicit [abort] so upstream exceptions
     * never emit a valid authenticated final chunk onto a truncated archive.
     */
    abstract class EncryptingOutputStream : OutputStream() {
        abstract fun abort()
    }

    /** Active RFC 9106 Argon2id deriver; set to null in constrained test harnesses to force PBKDF2 fallback. */
    @Volatile
    var argon2idDeriver: ((passphrase: CharArray, salt: ByteArray) -> ByteArray)? = { pass, salt ->
        Argon2id.derive(
            password = pass,
            salt = salt,
            memoryKiB = DEFAULT_ARGON2_MEMORY_KIB,
            iterations = DEFAULT_ARGON2_ITERATIONS,
            parallelism = DEFAULT_ARGON2_PARALLELISM,
            outputLength = 32
        )
    }

    fun activeKdfAlgorithm(): KdfAlgorithm =
        if (argon2idDeriver != null) KdfAlgorithm.ARGON2ID else KdfAlgorithm.PBKDF2_HMAC_SHA256_600K


    private val secureRandom get() = RevVaultKdfSupport.secureRandom

    /** Wipes all cached session master keys from memory immediately. */
    fun clearSessionCache() = RevVaultKdfSupport.clearSessionCache()

    /**
     * RFC 5869 HKDF-SHA256 (Extract + single-block 32-byte Expand) deriving a unique per-file
     * 256-bit AES-GCM key from the Argon2id master key, per-file random [noncePrefix], and [role].
     */
    fun deriveHkdfSubkey(masterKey: ByteArray, noncePrefix: ByteArray, role: Byte): ByteArray {
        val mac = javax.crypto.Mac.getInstance("HmacSHA256")
        mac.init(javax.crypto.spec.SecretKeySpec(noncePrefix, "HmacSHA256"))
        val prk = mac.doFinal(masterKey)
        return try {
            val expandMac = javax.crypto.Mac.getInstance("HmacSHA256")
            expandMac.init(javax.crypto.spec.SecretKeySpec(prk, "HmacSHA256"))
            expandMac.update("RVB2-v4-subkey".toByteArray(Charsets.US_ASCII))
            expandMac.update(role)
            expandMac.update(1.toByte())
            expandMac.doFinal()
        } finally {
            Arrays.fill(prk, 0.toByte())
        }
    }


    fun isEncryptedVaultFile(file: File): Boolean = isEncryptedContainer(file)

    fun isEncryptedContainer(file: File): Boolean {
        if (!file.exists() || !file.isFile || file.length() < 4) return false
        val magic = ByteArray(4)
        FileInputStream(file).use { input ->
            if (input.read(magic) < 4) return false
        }
        return magic.contentEquals(MAGIC_RVB2)
    }

    /**
     * Opens a streaming RVB2 chunked AES-256-GCM OutputStream over [rawOut].
     * Uses RFC 9106 Argon2id (FORMAT_VERSION_3) when [argon2idDeriver] is active,
     * falling back cleanly to PBKDF2-HMAC-SHA256 600k (FORMAT_VERSION_2) otherwise.
     */
    fun openEncryptingStream(
        rawOut: OutputStream,
        passphrase: String,
        role: Byte = ROLE_APP_ARCHIVE,
        chunkSize: Int = DEFAULT_CHUNK_SIZE,
        iterations: Int = DEFAULT_PBKDF2_ITERATIONS,
        useSessionSubkey: Boolean = false
    ): EncryptingOutputStream {
        require(passphrase.isNotEmpty()) { "ERR_CRYPTO: Passphrase cannot be empty" }
        require(chunkSize in MIN_CHUNK_SIZE..(4 * 1024 * 1024)) { "ERR_CRYPTO: Invalid chunk size $chunkSize" }
        val magic = MAGIC_RVB2
        val noncePrefix = ByteArray(NONCE_PREFIX_LEN).also { secureRandom.nextBytes(it) }
        val dataOut = DataOutputStream(BufferedOutputStream(rawOut, chunkSize))

        val deriver = argon2idDeriver
        return if (deriver != null && useSessionSubkey) {
            val (masterSalt, masterKey) = RevVaultKdfSupport.getOrCreateSessionWriteMaster(passphrase, deriver)
            val subKeyBytes = try {
                deriveHkdfSubkey(masterKey, noncePrefix, role)
            } finally {
                Arrays.fill(masterKey, 0.toByte())
            }
            val key = ZeroizableAesKey(subKeyBytes)
            Arrays.fill(subKeyBytes, 0.toByte())
            dataOut.write(magic)
            dataOut.writeByte(FORMAT_VERSION_4.toInt())
            dataOut.writeByte(role.toInt())
            dataOut.writeInt(DEFAULT_ARGON2_MEMORY_KIB)
            dataOut.writeInt((DEFAULT_ARGON2_PARALLELISM shl 16) or DEFAULT_ARGON2_ITERATIONS)
            dataOut.writeInt(chunkSize)
            dataOut.write(masterSalt)
            dataOut.write(noncePrefix)
            ChunkedAeadOutputStream(
                out = dataOut,
                key = key,
                magicBytes = magic,
                version = FORMAT_VERSION_4,
                role = role,
                noncePrefix = noncePrefix,
                chunkSize = chunkSize
            )
        } else if (deriver != null) {
            val salt = ByteArray(SALT_LEN).also { secureRandom.nextBytes(it) }
            val rawKey = RevVaultKdfSupport.getOrDeriveArgon2Master(
                passphrase = passphrase,
                salt = salt,
                memoryKiB = DEFAULT_ARGON2_MEMORY_KIB,
                iterations = DEFAULT_ARGON2_ITERATIONS,
                parallelism = DEFAULT_ARGON2_PARALLELISM,
                deriverOverride = deriver
            )
            val key = ZeroizableAesKey(rawKey)
            Arrays.fill(rawKey, 0.toByte())
            dataOut.write(magic)
            dataOut.writeByte(FORMAT_VERSION_3.toInt())
            dataOut.writeByte(role.toInt())
            dataOut.writeInt(DEFAULT_ARGON2_MEMORY_KIB)
            dataOut.writeInt((DEFAULT_ARGON2_PARALLELISM shl 16) or DEFAULT_ARGON2_ITERATIONS)
            dataOut.writeInt(chunkSize)
            dataOut.write(salt)
            dataOut.write(noncePrefix)
            ChunkedAeadOutputStream(
                out = dataOut,
                key = key,
                magicBytes = magic,
                version = FORMAT_VERSION_3,
                role = role,
                noncePrefix = noncePrefix,
                chunkSize = chunkSize
            )
        } else {
            val salt = ByteArray(SALT_LEN).also { secureRandom.nextBytes(it) }
            val key = RevVaultKdfSupport.deriveKey(passphrase, salt, iterations)
            dataOut.write(magic)
            dataOut.writeByte(FORMAT_VERSION_2.toInt())
            dataOut.writeByte(role.toInt())
            dataOut.writeInt(iterations)
            dataOut.writeInt(chunkSize)
            dataOut.write(salt)
            dataOut.write(noncePrefix)
            ChunkedAeadOutputStream(
                out = dataOut,
                key = key,
                magicBytes = magic,
                version = FORMAT_VERSION_2,
                role = role,
                noncePrefix = noncePrefix,
                chunkSize = chunkSize
            )
        }
    }

    /**
     * Derives a 32-byte master key for a given [passphrase] and 16-byte [repoSalt] ONCE using
     * Argon2id (or PBKDF2 when [argon2idDeriver] is null). Callers must zeroize the returned array
     * when finished.
     */
    fun deriveRepoMasterKey(passphrase: String, repoSalt: ByteArray): ByteArray {
        require(passphrase.isNotEmpty()) { "ERR_CRYPTO: Passphrase cannot be empty" }
        require(repoSalt.size == SALT_LEN) { "ERR_CRYPTO: Repo salt must be $SALT_LEN bytes" }
        val deriver = argon2idDeriver
        return if (deriver != null) {
            RevVaultKdfSupport.getOrDeriveArgon2Master(
                passphrase = passphrase,
                salt = repoSalt,
                memoryKiB = DEFAULT_ARGON2_MEMORY_KIB,
                iterations = DEFAULT_ARGON2_ITERATIONS,
                parallelism = DEFAULT_ARGON2_PARALLELISM,
                deriverOverride = deriver
            )
        } else {
            val k = RevVaultKdfSupport.deriveKey(passphrase, repoSalt, DEFAULT_PBKDF2_ITERATIONS)
            try {
                k.encoded
            } finally {
                k.wipe()
            }
        }
    }

    /**
     * Encrypts a stream using a pre-derived per-repo [masterKey] and [masterSalt] with a fresh
     * random per-stream nonce prefix and HKDF-SHA256 subkey (RVB2 FORMAT_VERSION_4) — zero
     * additional Argon2id invocations per chunk.
     */
    fun openEncryptingStreamWithMasterKey(
        rawOut: OutputStream,
        masterSalt: ByteArray,
        masterKey: ByteArray,
        role: Byte = ROLE_APP_ARCHIVE,
        chunkSize: Int = DEFAULT_CHUNK_SIZE
    ): EncryptingOutputStream {
        require(masterSalt.size == SALT_LEN) { "ERR_CRYPTO: Master salt must be $SALT_LEN bytes" }
        require(masterKey.size == 32) { "ERR_CRYPTO: Master key must be 32 bytes" }
        require(chunkSize in MIN_CHUNK_SIZE..(4 * 1024 * 1024)) { "ERR_CRYPTO: Invalid chunk size $chunkSize" }
        val noncePrefix = ByteArray(NONCE_PREFIX_LEN).also { secureRandom.nextBytes(it) }
        val dataOut = DataOutputStream(BufferedOutputStream(rawOut, chunkSize))
        val subKeyBytes = deriveHkdfSubkey(masterKey, noncePrefix, role)
        val key = ZeroizableAesKey(subKeyBytes)
        Arrays.fill(subKeyBytes, 0.toByte())
        dataOut.write(MAGIC_RVB2)
        dataOut.writeByte(FORMAT_VERSION_4.toInt())
        dataOut.writeByte(role.toInt())
        dataOut.writeInt(DEFAULT_ARGON2_MEMORY_KIB)
        dataOut.writeInt((DEFAULT_ARGON2_PARALLELISM shl 16) or DEFAULT_ARGON2_ITERATIONS)
        dataOut.writeInt(chunkSize)
        dataOut.write(masterSalt)
        dataOut.write(noncePrefix)
        return ChunkedAeadOutputStream(
            out = dataOut,
            key = key,
            magicBytes = MAGIC_RVB2,
            version = FORMAT_VERSION_4,
            role = role,
            noncePrefix = noncePrefix,
            chunkSize = chunkSize
        )
    }

    /**
     * Decrypts a stream using a pre-derived per-repo [cachedMasterKey] when the container's salt
     * matches [cachedMasterSalt] (zero KDF cost), transparently falling back to [passphrase]
     * derivation for legacy v2/v3 or differently-salted containers.
     */
    fun openDecryptingStreamWithMasterKey(
        inputFile: File,
        passphrase: String,
        cachedMasterSalt: ByteArray?,
        cachedMasterKey: ByteArray?,
        expectedRole: Byte? = null
    ): InputStream {
        if (cachedMasterSalt == null || cachedMasterKey == null) {
            return openDecryptingStream(inputFile, passphrase, expectedRole)
        }
        val bis = BufferedInputStream(FileInputStream(inputFile), DEFAULT_CHUNK_SIZE)
        bis.mark(64)
        var handedOff = false
        try {
            val dataIn = DataInputStream(bis)
            val magic = ByteArray(4)
            dataIn.readFully(magic)
            if (magic.contentEquals(MAGIC_RVB2)) {
                val version = dataIn.readByte()
                if (version == FORMAT_VERSION_4) {
                    val role = dataIn.readByte()
                    if (expectedRole != null && role != expectedRole) {
                        throw IllegalArgumentException("ERR_CRYPTO: Archive role mismatch (expected $expectedRole, got $role)")
                    }
                    val memoryKiB = dataIn.readInt()
                    val costPacked = dataIn.readInt()
                    val parallelism = (costPacked ushr 16) and 0xFFFF
                    val iterations = costPacked and 0xFFFF
                    val chunkSize = dataIn.readInt()
                    if (memoryKiB !in 8..(512 * 1024) || parallelism !in 1..32 || iterations !in 1..100 ||
                        chunkSize !in MIN_CHUNK_SIZE..(16 * 1024 * 1024)
                    ) {
                        throw IllegalArgumentException("ERR_CRYPTO: Invalid Argon2id or chunk parameters")
                    }
                    val salt = ByteArray(SALT_LEN).also { dataIn.readFully(it) }
                    val noncePrefix = ByteArray(NONCE_PREFIX_LEN).also { dataIn.readFully(it) }
                    if (salt.contentEquals(cachedMasterSalt)) {
                        val subKeyBytes = deriveHkdfSubkey(cachedMasterKey, noncePrefix, role)
                        val key = ZeroizableAesKey(subKeyBytes)
                        Arrays.fill(subKeyBytes, 0.toByte())
                        val stream = ChunkedAeadInputStream(
                            input = dataIn,
                            key = key,
                            magicBytes = magic,
                            version = version,
                            role = role,
                            noncePrefix = noncePrefix,
                            maxChunkPlaintext = chunkSize
                        )
                        handedOff = true
                        return stream
                    }
                }
            }
            bis.reset()
            val fallback = openDecryptingStream(bis, passphrase, expectedRole)
            handedOff = true
            return fallback
        } finally {
            if (!handedOff) runCatching { bis.close() }
        }
    }

    /**
     * Opens a streaming decrypting InputStream for RVB2 (v2/v3/v4) containers.
     * Verifies GCM authentication tags chunk-by-chunk; throws [AEADBadTagException] on wrong password or tamper.
     */
    fun openDecryptingStream(
        inputFile: File,
        passphrase: String,
        expectedRole: Byte? = null
    ): InputStream = openDecryptingStream(FileInputStream(inputFile), passphrase, expectedRole)

    fun openDecryptingStream(
        rawIn: InputStream,
        passphrase: String,
        expectedRole: Byte? = null
    ): InputStream {
        require(passphrase.isNotEmpty()) { "ERR_CRYPTO: Passphrase cannot be empty" }
        val bis = BufferedInputStream(rawIn, DEFAULT_CHUNK_SIZE)
        val dataIn = DataInputStream(bis)
        var handedOff = false
        try {
            val magic = ByteArray(4)
            dataIn.readFully(magic)
            val stream: InputStream = when {
                magic.contentEquals(MAGIC_RVB2) -> {
                    val version = dataIn.readByte()
                    when (version) {
                        FORMAT_VERSION_3, FORMAT_VERSION_4 -> {
                            val role = dataIn.readByte()
                            if (expectedRole != null && role != expectedRole) {
                                throw IllegalArgumentException("ERR_CRYPTO: Archive role mismatch (expected $expectedRole, got $role)")
                            }
                            val memoryKiB = dataIn.readInt()
                            val costPacked = dataIn.readInt()
                            val parallelism = (costPacked ushr 16) and 0xFFFF
                            val iterations = costPacked and 0xFFFF
                            val chunkSize = dataIn.readInt()
                            if (memoryKiB !in 8..(512 * 1024) || parallelism !in 1..32 || iterations !in 1..100 ||
                                chunkSize !in MIN_CHUNK_SIZE..(16 * 1024 * 1024)
                            ) {
                                throw IllegalArgumentException("ERR_CRYPTO: Invalid Argon2id or chunk parameters")
                            }
                            val salt = ByteArray(SALT_LEN).also { dataIn.readFully(it) }
                            val noncePrefix = ByteArray(NONCE_PREFIX_LEN).also { dataIn.readFully(it) }
                            val masterKey = RevVaultKdfSupport.getOrDeriveArgon2Master(
                                passphrase = passphrase,
                                salt = salt,
                                memoryKiB = memoryKiB,
                                iterations = iterations,
                                parallelism = parallelism,
                                deriverOverride = argon2idDeriver
                            )
                            val effectiveRaw = if (version == FORMAT_VERSION_4) {
                                try {
                                    deriveHkdfSubkey(masterKey, noncePrefix, role)
                                } finally {
                                    Arrays.fill(masterKey, 0.toByte())
                                }
                            } else {
                                masterKey
                            }
                            val key = ZeroizableAesKey(effectiveRaw)
                            Arrays.fill(effectiveRaw, 0.toByte())
                            ChunkedAeadInputStream(
                                input = dataIn,
                                key = key,
                                magicBytes = magic,
                                version = version,
                                role = role,
                                noncePrefix = noncePrefix,
                                maxChunkPlaintext = chunkSize
                            )
                        }
                        FORMAT_VERSION_2 -> {
                            val role = dataIn.readByte()
                            if (expectedRole != null && role != expectedRole) {
                                throw IllegalArgumentException("ERR_CRYPTO: Archive role mismatch (expected $expectedRole, got $role)")
                            }
                            val iterations = dataIn.readInt()
                            val chunkSize = dataIn.readInt()
                            if (iterations !in 10_000..5_000_000 || chunkSize !in MIN_CHUNK_SIZE..(16 * 1024 * 1024)) {
                                throw IllegalArgumentException("ERR_CRYPTO: Invalid KDF or chunk parameters")
                            }
                            val salt = ByteArray(SALT_LEN).also { dataIn.readFully(it) }
                            val noncePrefix = ByteArray(NONCE_PREFIX_LEN).also { dataIn.readFully(it) }
                            val key = RevVaultKdfSupport.deriveKey(passphrase, salt, iterations)
                            ChunkedAeadInputStream(
                                input = dataIn,
                                key = key,
                                magicBytes = magic,
                                version = FORMAT_VERSION_2,
                                role = role,
                                noncePrefix = noncePrefix,
                                maxChunkPlaintext = chunkSize
                            )
                        }
                        else -> throw IllegalArgumentException("ERR_CRYPTO: Unsupported container version $version")
                    }
                }
                else -> throw IllegalArgumentException("ERR_CRYPTO: Unknown encrypted archive format")
            }
            handedOff = true
            return stream
        } finally {
            if (!handedOff) runCatching { dataIn.close() }
        }
    }

    /**
     * Verifies integrity and password validity of an encrypted container by streaming and
     * authenticating every chunk in memory without writing any plaintext to disk.
     */
    fun verifyEncryptedContainer(
        inputFile: File,
        passphrase: String,
        expectedRole: Byte? = null
    ): Long {
        var totalPlainBytes = 0L
        val sink = ByteArray(DEFAULT_CHUNK_SIZE)
        openDecryptingStream(inputFile, passphrase, expectedRole).use { plainIn ->
            while (true) {
                val n = plainIn.read(sink)
                if (n < 0) break
                totalPlainBytes += n
            }
        }
        return totalPlainBytes
    }

    fun encryptFile(
        inputFile: File,
        outputFile: File,
        passphrase: String,
        role: Byte = ROLE_APP_ARCHIVE,
        chunkSize: Int = DEFAULT_CHUNK_SIZE,
        iterations: Int = DEFAULT_PBKDF2_ITERATIONS,
        onProgress: (bytesDone: Long, totalBytes: Long) -> Unit = { _, _ -> }
    ) {
        outputFile.parentFile?.mkdirs()
        val tmpFile = File(outputFile.parentFile, ".${outputFile.name}.enc.tmp")
        val total = inputFile.length().coerceAtLeast(1L)
        var succeeded = false
        try {
            FileOutputStream(tmpFile).use { fos ->
                val encOut = openEncryptingStream(fos, passphrase, role, chunkSize, iterations)
                try {
                    BufferedInputStream(FileInputStream(inputFile), chunkSize).use { input ->
                        val buf = ByteArray(chunkSize)
                        var written = 0L
                        while (true) {
                            val read = input.read(buf)
                            if (read <= 0) break
                            encOut.write(buf, 0, read)
                            written += read
                            onProgress(written, total)
                        }
                    }
                } catch (t: Throwable) {
                    encOut.abort()
                    throw t
                } finally {
                    encOut.close()
                }
            }
            atomicReplace(tmpFile, outputFile)
            succeeded = true
        } finally {
            if (!succeeded) tmpFile.delete()
        }
    }

    fun decryptFile(
        inputFile: File,
        outputFile: File,
        passphrase: String,
        expectedRole: Byte? = null,
        onProgress: (bytesDone: Long, totalBytes: Long) -> Unit = { _, _ -> }
    ) {
        outputFile.parentFile?.mkdirs()
        val tmpFile = File(outputFile.parentFile, ".${outputFile.name}.dec.tmp")
        val total = inputFile.length().coerceAtLeast(1L)
        var succeeded = false
        try {
            openDecryptingStream(inputFile, passphrase, expectedRole).use { decIn ->
                BufferedOutputStream(FileOutputStream(tmpFile), DEFAULT_CHUNK_SIZE).use { out ->
                    val buf = ByteArray(DEFAULT_CHUNK_SIZE)
                    var written = 0L
                    while (true) {
                        val read = decIn.read(buf)
                        if (read <= 0) break
                        out.write(buf, 0, read)
                        written += read
                        onProgress(written.coerceAtMost(total), total)
                    }
                }
            }
            atomicReplace(tmpFile, outputFile)
            succeeded = true
        } finally {
            if (!succeeded) tmpFile.delete()
        }
    }

    fun encryptBytes(
        plaintext: ByteArray,
        passphrase: String,
        role: Byte = ROLE_PHONE_DATA,
        iterations: Int = DEFAULT_PBKDF2_ITERATIONS,
        useSessionSubkey: Boolean = false
    ): ByteArray {
        val baos = ByteArrayOutputStream(plaintext.size + 128)
        val enc = openEncryptingStream(
            rawOut = baos,
            passphrase = passphrase,
            role = role,
            chunkSize = DEFAULT_CHUNK_SIZE,
            iterations = iterations,
            useSessionSubkey = useSessionSubkey
        )
        try {
            enc.write(plaintext)
        } catch (t: Throwable) {
            enc.abort()
            throw t
        } finally {
            enc.close()
        }
        return baos.toByteArray()
    }

    fun decryptBytes(
        ciphertext: ByteArray,
        passphrase: String,
        expectedRole: Byte? = null
    ): ByteArray = openDecryptingStream(ByteArrayInputStream(ciphertext), passphrase, expectedRole).use {
        it.readBytes()
    }

    private fun atomicReplace(tmpFile: File, targetFile: File) {
        RevAtomicFile.atomicReplaceFile(tmpFile, targetFile, fsyncFile = true)
    }


    /**
     * Random-access reader over an RVB2 chunked AEAD container.
     * Performs ONE KDF on open and indexes chunk offsets via O(N_chunks) header seeks
     * without decrypting skipped chunks, enabling O(1) seek-and-decrypt for single-entry extraction.
     */
    class RandomAccessContainerReader internal constructor(
        private val raf: java.io.RandomAccessFile,
        private val key: ZeroizableAesKey,
        private val magicBytes: ByteArray,
        private val version: Byte,
        private val role: Byte,
        private val noncePrefix: ByteArray,
        val chunkSize: Int,
        private val chunkOffsets: LongArray,
        private val chunkCtLens: IntArray,
        private val chunkFinals: BooleanArray
    ) : java.io.Closeable {
        val chunkCount: Int get() = chunkOffsets.size
        private val cipher: Cipher = Cipher.getInstance("AES/GCM/NoPadding")
        private var closed = false

        @Synchronized
        fun decryptChunk(index: Int): ByteArray {
            if (closed) throw IllegalStateException("Reader closed")
            require(index in 0 until chunkCount) { "ERR_CRYPTO: Chunk index $index out of range 0..${chunkCount - 1}" }
            raf.seek(chunkOffsets[index])
            val ctLen = chunkCtLens[index]
            val finalFlag = chunkFinals[index]
            val ct = ByteArray(ctLen)
            raf.readFully(ct)
            val iv = buildChunkIv(noncePrefix, index)
            val aad = buildChunkAad(magicBytes, version, role, index, finalFlag)
            cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(GCM_TAG_BITS, iv))
            cipher.updateAAD(aad)
            return try {
                cipher.doFinal(ct)
            } catch (_: AEADBadTagException) {
                throw AEADBadTagException("ERR_WRONG_PASSWORD: Wrong passphrase or corrupted encrypted archive")
            }
        }

        fun openStreamAtPlainOffset(plainOffset: Long): InputStream {
            require(plainOffset >= 0L) { "Negative offset" }
            val startChunk = (plainOffset / chunkSize.toLong()).toInt()
            val startInChunk = (plainOffset % chunkSize.toLong()).toInt()
            return object : InputStream() {
                private var nextChunkIdx = startChunk
                private var buf: ByteArray = ByteArray(0)
                private var pos = 0
                private var eof = false

                override fun read(): Int {
                    val b = ByteArray(1)
                    val n = read(b, 0, 1)
                    return if (n < 0) -1 else (b[0].toInt() and 0xFF)
                }

                override fun read(b: ByteArray, off: Int, len: Int): Int {
                    if (len == 0) return 0
                    while (pos >= buf.size) {
                        if (eof || nextChunkIdx >= chunkCount) return -1
                        val plain = decryptChunk(nextChunkIdx)
                        val skip = if (nextChunkIdx == startChunk) startInChunk else 0
                        nextChunkIdx++
                        if (nextChunkIdx >= chunkCount) eof = true
                        if (skip >= plain.size) {
                            Arrays.fill(plain, 0.toByte())
                            continue
                        }
                        Arrays.fill(buf, 0.toByte())
                        buf = plain
                        pos = skip
                    }
                    val avail = buf.size - pos
                    val take = minOf(avail, len)
                    System.arraycopy(buf, pos, b, off, take)
                    pos += take
                    return take
                }

                override fun close() {
                    Arrays.fill(buf, 0.toByte())
                }
            }
        }

        override fun close() {
            if (closed) return
            closed = true
            key.wipe()
            runCatching { raf.close() }
        }
    }


    fun openRandomAccessReader(
        inputFile: File,
        passphrase: String,
        expectedRole: Byte? = null
    ): RandomAccessContainerReader = openRandomAccessReaderImpl(inputFile, passphrase, expectedRole)

    internal fun deriveKey(passphrase: String, salt: ByteArray, iterations: Int): ZeroizableAesKey =
        RevVaultKdfSupport.deriveKey(passphrase, salt, iterations)
}
