package com.revbackup.core.crypto

import com.revbackup.core.archive.RevPosixFs
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.util.Arrays
import java.util.UUID

/**
 * Whole-file RVB2 metadata encryption and decryption using [RevVaultCrypto] (`ROLE_METADATA`).
 *
 * Policy:
 * - Backups with a user password encrypt metadata files (`metadata.json`, `manifest.json`,
 *   `file_index.json`) with that password using RVB2 v4 session-subkey caching so listing many
 *   backups does not run Argon2id once per backup.
 * - Backups without a password obfuscate metadata files with a fixed app key and fixed salt
 *   (Argon2id runs at most once per process lifetime; each write still uses a fresh random 8-byte
 *   nonce prefix and unique HKDF-SHA256 subkey). This is obfuscation only: callers must NEVER
 *   label such backups as "encrypted" or "protected" in the UI.
 * - No plain-text metadata copy is ever written to disk (including temp files), and no plain-text
 *   fallback reader exists.
 */
object RevSealedMetadata {
    /**
     * Fixed app-level obfuscation key used ONLY when a backup has no user password.
     * Treated as obfuscation only — never presented as user encryption in the UI.
     */
    internal const val APP_OBFUSCATION_KEY = "revbackup-meta-obf-v1-fixed-app-key"

    /**
     * Fixed 16-byte salt for [APP_OBFUSCATION_KEY] so all no-password backups across devices,
     * sessions, and reinstalls hit [RevVaultCrypto]'s KDF cache after a single Argon2id call per
     * process lifetime while still deriving a unique HKDF-SHA256 subkey per file.
     */
    private val APP_OBFUSCATION_SALT: ByteArray = byteArrayOf(
        0x52, 0x45, 0x56, 0x4D, 0x45, 0x54, 0x41, 0x31,
        0x4F, 0x42, 0x46, 0x53, 0x41, 0x4C, 0x54, 0x01
    )

    /**
     * Exact RVB2 v4 framing overhead for a single-chunk metadata payload (<= 256 KiB):
     * 42-byte v4 header + 5-byte chunk framing + 16-byte AES-256-GCM tag = 63 bytes.
     */
    const val RVB2_V4_SINGLE_CHUNK_OVERHEAD_BYTES = 42 + 5 + 16

    data class DecryptResult(
        val plaintext: ByteArray,
        val matchedPassphrase: String,
        val usedAppObfuscationKey: Boolean,
        val usedFallbackPassword: Boolean = false
    )

    data class DecryptJsonResult(
        val json: JSONObject,
        val matchedPassphrase: String,
        val usedAppObfuscationKey: Boolean,
        val usedFallbackPassword: Boolean = false
    )

    /**
     * Returns true iff [bytes] begins with the 4-byte `RVB2` magic header.
     */
    fun isRvb2Bytes(bytes: ByteArray): Boolean =
        bytes.size >= 4 &&
            bytes[0] == RevVaultCrypto.MAGIC_RVB2[0] &&
            bytes[1] == RevVaultCrypto.MAGIC_RVB2[1] &&
            bytes[2] == RevVaultCrypto.MAGIC_RVB2[2] &&
            bytes[3] == RevVaultCrypto.MAGIC_RVB2[3]

    /**
     * Returns true iff [file] exists, is non-empty, and starts with the `RVB2` magic header.
     */
    fun isEncryptedMetadataFile(file: File): Boolean =
        RevVaultCrypto.isEncryptedContainer(file)

    /**
     * Returns true iff [bytes] is an RVB2 v4 `ROLE_METADATA` header carrying [APP_OBFUSCATION_SALT],
     * allowing readers to route directly to [APP_OBFUSCATION_KEY] without running Argon2id against
     * user candidate passphrases (and vice versa for password-encrypted files).
     */
    fun isAppObfuscatedHeader(bytes: ByteArray): Boolean {
        if (!isRvb2Bytes(bytes) || bytes.size < 34) return false
        if (bytes[4] != RevVaultCrypto.FORMAT_VERSION_4) return false
        if (bytes[5] != RevVaultCrypto.ROLE_METADATA) return false
        for (i in 0 until 16) {
            if (bytes[18 + i] != APP_OBFUSCATION_SALT[i]) return false
        }
        return true
    }

    /**
     * Returns true iff [file] is an RVB2 file encrypted with a user password (i.e. NOT obfuscated
     * with [APP_OBFUSCATION_SALT]).
     */
    fun isPasswordEncryptedMetadataFile(file: File): Boolean {
        if (!file.isFile || file.length() < 34L) return false
        val hdr = ByteArray(34)
        val n = runCatching { FileInputStream(file).use { it.read(hdr) } }.getOrDefault(0)
        if (n < 34 || !isRvb2Bytes(hdr)) return false
        return !isAppObfuscatedHeader(hdr)
    }

    /**
     * Encrypts [plaintext] into an RVB2 container with [RevVaultCrypto.ROLE_METADATA].
     * - Non-blank [passphrase]: RVB2 v4 using [RevVaultCrypto]'s session master key cache.
     * - Blank [passphrase]: RVB2 v4 using [APP_OBFUSCATION_KEY] + [APP_OBFUSCATION_SALT]
     *   (cached via [RevVaultCrypto.deriveRepoMasterKey] so Argon2id runs at most once per process).
     */
    fun encryptBytes(plaintext: ByteArray, passphrase: String): ByteArray {
        if (passphrase.isNotBlank()) {
            return RevVaultCrypto.encryptBytes(
                plaintext = plaintext,
                passphrase = passphrase,
                role = RevVaultCrypto.ROLE_METADATA,
                useSessionSubkey = true
            )
        }
        val deriver = RevVaultCrypto.argon2idDeriver
        return if (deriver != null) {
            val masterKey = RevVaultCrypto.deriveRepoMasterKey(APP_OBFUSCATION_KEY, APP_OBFUSCATION_SALT)
            try {
                val baos = ByteArrayOutputStream(plaintext.size + RVB2_V4_SINGLE_CHUNK_OVERHEAD_BYTES + 16)
                val enc = RevVaultCrypto.openEncryptingStreamWithMasterKey(
                    rawOut = baos,
                    masterSalt = APP_OBFUSCATION_SALT,
                    masterKey = masterKey,
                    role = RevVaultCrypto.ROLE_METADATA
                )
                try {
                    enc.write(plaintext)
                } catch (t: Throwable) {
                    enc.abort()
                    throw t
                } finally {
                    enc.close()
                }
                baos.toByteArray()
            } finally {
                Arrays.fill(masterKey, 0.toByte())
            }
        } else {
            RevVaultCrypto.encryptBytes(
                plaintext = plaintext,
                passphrase = APP_OBFUSCATION_KEY,
                role = RevVaultCrypto.ROLE_METADATA,
                useSessionSubkey = true
            )
        }
    }

    /**
     * Encrypts [plaintext] in memory and writes ONLY ciphertext atomically to [target].
     * No plain-text bytes ever touch disk (including temporary files).
     * When [maxEncryptedBytes] > 0, enforces the limit against the final encrypted byte length
     * before touching disk.
     */
    fun writeEncryptedAtomic(
        target: File,
        plaintext: ByteArray,
        passphrase: String,
        maxEncryptedBytes: Int = -1
    ): ByteArray {
        val encBytes = encryptBytes(plaintext, passphrase)
        if (maxEncryptedBytes > 0) {
            require(encBytes.size <= maxEncryptedBytes) {
                "Encrypted metadata exceeds ${maxEncryptedBytes / 1024} KiB limit (${encBytes.size} bytes)"
            }
        }
        target.parentFile?.mkdirs()
        val tmp = File(target.parentFile, ".${target.name}.${UUID.randomUUID().toString().take(8)}.tmp")
        var ok = false
        try {
            FileOutputStream(tmp).use { fos ->
                fos.write(encBytes)
                fos.flush()
                runCatching { fos.fd.sync() }
            }
            RevPosixFs.atomicReplaceFile(tmp, target, fsyncFile = false)
            ok = true
            return encBytes
        } finally {
            if (!ok && tmp.exists()) runCatching { tmp.delete() }
        }
    }

    fun writeJsonAtomic(
        target: File,
        json: JSONObject,
        passphrase: String,
        maxEncryptedBytes: Int = -1
    ): ByteArray = writeEncryptedAtomic(
        target = target,
        plaintext = json.toString().toByteArray(Charsets.UTF_8),
        passphrase = passphrase,
        maxEncryptedBytes = maxEncryptedBytes
    )

    /**
     * Decrypts an RVB2 `ROLE_METADATA` payload. Strict: rejects plain text and wrong roles.
     * Returns `null` if [ciphertext] is not RVB2, has the wrong role, or none of the keys match.
     */
    fun decryptBytesOrNull(
        ciphertext: ByteArray,
        candidatePassphrases: List<String> = emptyList()
    ): DecryptResult? {
        if (!isRvb2Bytes(ciphertext)) return null
        if (isAppObfuscatedHeader(ciphertext)) {
            return runCatching {
                val plain = RevVaultCrypto.decryptBytes(
                    ciphertext = ciphertext,
                    passphrase = APP_OBFUSCATION_KEY,
                    expectedRole = RevVaultCrypto.ROLE_METADATA
                )
                DecryptResult(
                    plaintext = plain,
                    matchedPassphrase = "",
                    usedAppObfuscationKey = true,
                    usedFallbackPassword = false
                )
            }.getOrNull()
        }

        val distinct = candidatePassphrases.filter { it.isNotBlank() }.distinct()
        distinct.forEachIndexed { idx, pass ->
            val attempt = runCatching {
                RevVaultCrypto.decryptBytes(
                    ciphertext = ciphertext,
                    passphrase = pass,
                    expectedRole = RevVaultCrypto.ROLE_METADATA
                )
            }
            if (attempt.isSuccess) {
                return DecryptResult(
                    plaintext = attempt.getOrThrow(),
                    matchedPassphrase = pass,
                    usedAppObfuscationKey = false,
                    usedFallbackPassword = idx > 0
                )
            }
        }

        // Support PBKDF2 v2 fallback only when Argon2id was unavailable during encryption.
        if (ciphertext.size >= 5 && ciphertext[4] != RevVaultCrypto.FORMAT_VERSION_4) {
            val appAttempt = runCatching {
                RevVaultCrypto.decryptBytes(
                    ciphertext = ciphertext,
                    passphrase = APP_OBFUSCATION_KEY,
                    expectedRole = RevVaultCrypto.ROLE_METADATA
                )
            }
            if (appAttempt.isSuccess) {
                return DecryptResult(
                    plaintext = appAttempt.getOrThrow(),
                    matchedPassphrase = "",
                    usedAppObfuscationKey = true,
                    usedFallbackPassword = false
                )
            }
        }
        return null
    }

    /**
     * Strict variant of [decryptBytesOrNull]: throws on plain text, wrong role, missing passphrase,
     * or authentication failure.
     */
    fun decryptBytesStrict(
        ciphertext: ByteArray,
        candidatePassphrases: List<String> = emptyList()
    ): DecryptResult {
        if (!isRvb2Bytes(ciphertext)) {
            throw IllegalArgumentException("ERR_CRYPTO: Metadata is not an encrypted RVB2 container")
        }
        if (ciphertext.size >= 6 && ciphertext[5] != RevVaultCrypto.ROLE_METADATA) {
            throw SecurityException("ERR_CRYPTO: Metadata role mismatch (expected ${RevVaultCrypto.ROLE_METADATA}, got ${ciphertext[5]})")
        }
        decryptBytesOrNull(ciphertext, candidatePassphrases)?.let { return it }
        if (isAppObfuscatedHeader(ciphertext)) {
            throw SecurityException("ERR_CRYPTO: Corrupted obfuscated metadata container")
        }
        val distinct = candidatePassphrases.filter { it.isNotBlank() }.distinct()
        if (distinct.isEmpty()) {
            throw SecurityException("ERR_PASSPHRASE_REQUIRED: Passphrase required to decrypt backup metadata")
        }
        throw SecurityException("ERR_WRONG_PASSWORD: Wrong password for encrypted backup metadata")
    }

    fun readEncryptedBytesOrNull(
        file: File,
        candidatePassphrases: List<String> = emptyList(),
        maxEncryptedBytes: Int = -1
    ): DecryptResult? {
        if (!file.isFile) return null
        val len = file.length()
        if (len <= 0L) return null
        if (maxEncryptedBytes > 0 && len > maxEncryptedBytes.toLong()) return null
        val raw = runCatching { file.readBytes() }.getOrNull() ?: return null
        return decryptBytesOrNull(raw, candidatePassphrases)
    }

    fun readEncryptedBytesStrict(
        file: File,
        candidatePassphrases: List<String> = emptyList(),
        maxEncryptedBytes: Int = -1
    ): DecryptResult {
        require(file.isFile) { "Missing ${file.name}" }
        val len = file.length()
        if (maxEncryptedBytes > 0) {
            require(len <= maxEncryptedBytes.toLong()) {
                "Encrypted ${file.name} exceeds ${maxEncryptedBytes / 1024} KiB limit ($len bytes)"
            }
        }
        return decryptBytesStrict(file.readBytes(), candidatePassphrases)
    }

    fun readJsonFileOrNull(
        file: File,
        candidatePassphrases: List<String> = emptyList(),
        maxEncryptedBytes: Int = -1
    ): DecryptJsonResult? {
        val dec = readEncryptedBytesOrNull(file, candidatePassphrases, maxEncryptedBytes) ?: return null
        val obj = runCatching { JSONObject(String(dec.plaintext, Charsets.UTF_8)) }.getOrNull() ?: return null
        return DecryptJsonResult(
            json = obj,
            matchedPassphrase = dec.matchedPassphrase,
            usedAppObfuscationKey = dec.usedAppObfuscationKey,
            usedFallbackPassword = dec.usedFallbackPassword
        )
    }

    fun readJsonFileStrict(
        file: File,
        candidatePassphrases: List<String> = emptyList(),
        maxEncryptedBytes: Int = -1
    ): DecryptJsonResult {
        val dec = readEncryptedBytesStrict(file, candidatePassphrases, maxEncryptedBytes)
        val obj = JSONObject(String(dec.plaintext, Charsets.UTF_8))
        return DecryptJsonResult(
            json = obj,
            matchedPassphrase = dec.matchedPassphrase,
            usedAppObfuscationKey = dec.usedAppObfuscationKey,
            usedFallbackPassword = dec.usedFallbackPassword
        )
    }
}
