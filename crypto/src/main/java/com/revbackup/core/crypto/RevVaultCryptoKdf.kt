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


internal object RevVaultKdfSupport {
    internal val secureRandom = SecureRandom()
    private val cacheHmacSecret = ByteArray(32).also { secureRandom.nextBytes(it) }

    private class CachedMasterKey(
        val salt: ByteArray,
        val keyBytes: ByteArray,
        val createdAtMs: Long = System.currentTimeMillis()
    ) {
        fun isExpired(nowMs: Long = System.currentTimeMillis()): Boolean =
            (nowMs - createdAtMs) > RevVaultCrypto.KDF_CACHE_TTL_MS

        fun wipe() {
            Arrays.fill(keyBytes, 0.toByte())
        }
    }

    private val kdfReadCache = object : LinkedHashMap<String, CachedMasterKey>(24, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, CachedMasterKey>?): Boolean {
            if (size > RevVaultCrypto.KDF_CACHE_MAX_ENTRIES) {
                eldest?.value?.wipe()
                return true
            }
            return false
        }
    }

    private val sessionWriteMasters = LinkedHashMap<String, CachedMasterKey>()
    private val cacheLock = Any()

    fun clearSessionCache() {
        synchronized(cacheLock) {
            kdfReadCache.values.forEach { it.wipe() }
            kdfReadCache.clear()
            sessionWriteMasters.values.forEach { it.wipe() }
            sessionWriteMasters.clear()
        }
    }

    private fun passphraseTagHex(passphrase: String): String {
        val mac = javax.crypto.Mac.getInstance("HmacSHA256")
        mac.init(javax.crypto.spec.SecretKeySpec(cacheHmacSecret, "HmacSHA256"))
        val tag = mac.doFinal(passphrase.toByteArray(Charsets.UTF_8))
        return tag.joinToString("") { "%02x".format(it) }
    }

    private fun bytesToHex(bytes: ByteArray): String =
        bytes.joinToString("") { "%02x".format(it) }

    fun getOrDeriveArgon2Master(
        passphrase: String,
        salt: ByteArray,
        memoryKiB: Int,
        iterations: Int,
        parallelism: Int,
        deriverOverride: ((CharArray, ByteArray) -> ByteArray)?
    ): ByteArray {
        val passTag = passphraseTagHex(passphrase)
        val cacheKey = "a2:$passTag:${bytesToHex(salt)}:$memoryKiB:$iterations:$parallelism:${System.identityHashCode(deriverOverride)}"
        val now = System.currentTimeMillis()
        synchronized(cacheLock) {
            val hit = kdfReadCache[cacheKey]
            if (hit != null && !hit.isExpired(now)) {
                return hit.keyBytes.copyOf()
            } else if (hit != null) {
                kdfReadCache.remove(cacheKey)?.wipe()
            }
        }
        val pwdChars = passphrase.toCharArray()
        val derived = try {
            if (memoryKiB == RevVaultCrypto.DEFAULT_ARGON2_MEMORY_KIB &&
                iterations == RevVaultCrypto.DEFAULT_ARGON2_ITERATIONS &&
                parallelism == RevVaultCrypto.DEFAULT_ARGON2_PARALLELISM &&
                deriverOverride != null
            ) {
                deriverOverride.invoke(pwdChars, salt)
            } else {
                Argon2id.derive(pwdChars, salt, memoryKiB, iterations, parallelism, 32)
            }
        } finally {
            Arrays.fill(pwdChars, '\u0000')
        }
        require(derived.size == 32) { "ERR_CRYPTO: Argon2id deriver must return 32 bytes" }
        synchronized(cacheLock) {
            kdfReadCache[cacheKey]?.wipe()
            kdfReadCache[cacheKey] = CachedMasterKey(salt.copyOf(), derived.copyOf(), now)
        }
        return derived
    }

    fun getOrCreateSessionWriteMaster(
        passphrase: String,
        deriver: (CharArray, ByteArray) -> ByteArray
    ): Pair<ByteArray, ByteArray> {
        val passTag = "${passphraseTagHex(passphrase)}:${System.identityHashCode(deriver)}"
        val now = System.currentTimeMillis()
        synchronized(cacheLock) {
            val hit = sessionWriteMasters[passTag]
            if (hit != null && !hit.isExpired(now)) {
                return hit.salt.copyOf() to hit.keyBytes.copyOf()
            } else if (hit != null) {
                sessionWriteMasters.remove(passTag)?.wipe()
            }
        }
        val masterSalt = ByteArray(RevVaultCrypto.SALT_LEN).also { secureRandom.nextBytes(it) }
        val masterKey = getOrDeriveArgon2Master(
            passphrase = passphrase,
            salt = masterSalt,
            memoryKiB = RevVaultCrypto.DEFAULT_ARGON2_MEMORY_KIB,
            iterations = RevVaultCrypto.DEFAULT_ARGON2_ITERATIONS,
            parallelism = RevVaultCrypto.DEFAULT_ARGON2_PARALLELISM,
            deriverOverride = deriver
        )
        synchronized(cacheLock) {
            if (sessionWriteMasters.size >= RevVaultCrypto.KDF_CACHE_MAX_ENTRIES) {
                val firstKey = sessionWriteMasters.keys.firstOrNull()
                if (firstKey != null) sessionWriteMasters.remove(firstKey)?.wipe()
            }
            sessionWriteMasters[passTag] = CachedMasterKey(masterSalt.copyOf(), masterKey.copyOf(), now)
        }
        return masterSalt to masterKey
    }

    fun deriveKey(passphrase: String, salt: ByteArray, iterations: Int): RevVaultCrypto.ZeroizableAesKey {
        val passTag = passphraseTagHex(passphrase)
        val cacheKey = "pbkdf2:$passTag:${bytesToHex(salt)}:$iterations"
        val now = System.currentTimeMillis()
        synchronized(cacheLock) {
            val hit = kdfReadCache[cacheKey]
            if (hit != null && !hit.isExpired(now)) {
                return RevVaultCrypto.ZeroizableAesKey(hit.keyBytes)
            } else if (hit != null) {
                kdfReadCache.remove(cacheKey)?.wipe()
            }
        }
        val factory = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256")
        val pwdChars = passphrase.toCharArray()
        val spec = PBEKeySpec(pwdChars, salt, iterations, 256)
        Arrays.fill(pwdChars, '\u0000')
        val raw = try {
            factory.generateSecret(spec).encoded
        } finally {
            spec.clearPassword()
        }
        synchronized(cacheLock) {
            kdfReadCache[cacheKey]?.wipe()
            kdfReadCache[cacheKey] = CachedMasterKey(salt.copyOf(), raw.copyOf(), now)
        }
        return try {
            RevVaultCrypto.ZeroizableAesKey(raw)
        } finally {
            Arrays.fill(raw, 0.toByte())
        }
    }
}
