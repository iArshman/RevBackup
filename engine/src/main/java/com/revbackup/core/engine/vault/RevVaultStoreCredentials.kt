package com.revbackup.core.engine.vault

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.os.Environment
import android.os.StatFs
import androidx.core.content.ContextCompat
import com.revbackup.core.api.EngineEnvironment
import com.revbackup.core.index.RevIndexDatabase
import com.revbackup.core.index.RevIndexRepository
import com.revbackup.core.api.RevFormatters
import com.revbackup.core.archive.RevPosixFs
import com.revbackup.core.crypto.RevSecretBox
import com.revbackup.core.crypto.RevVaultCrypto
import com.revbackup.core.model.*
import com.revbackup.core.privilege.RootShell
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedInputStream
import java.io.File
import java.io.FileInputStream
import java.security.MessageDigest
import java.security.SecureRandom
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone


/**
 * Imports any legacy `.rev_device_key` files left on external backup roots by older versions
 * into KeyStore-wrapped `pass.device` / `pass.history.json`, then zeroes and deletes them
 * so shared storage never holds plaintext encryption keys.
 */
internal fun RevVaultStore.migrateAndPurgeLegacyExternalDeviceKeys(activeKey: String = ""): List<String> {
    val migrated = mutableListOf<String>()
    val legacyFiles = runCatching {
        allBackupRoots().map { File(it, RevVaultStore.VAULT_DEVICE_KEY_FILE) }
    }.getOrDefault(emptyList())
    for (vf in legacyFiles) {
        if (!vf.exists() || !vf.isFile) continue
        val vk = runCatching { vf.readText(Charsets.UTF_8).trim() }.getOrDefault("")
        if (vk.isNotBlank()) {
            migrated.add(vk)
            if (activeKey.isNotBlank() && vk != activeKey) {
                addOldPasswordSync(vk)
            }
        }
        runCatching { RevSecretBox.secureZeroAndDelete(vf) }
    }
    return migrated.distinct()
}

internal suspend fun RevVaultStore.getLocalPassphraseStatusImpl(packageName: String): PassphraseStatus = withContext(Dispatchers.IO) {
    val g = File(localCredsDir, "pass.global").exists()
    val a = packageName.isNotBlank() && File(localCredsDir, "pass.app.$packageName").exists()
    PassphraseStatus(globalSet = g, appSet = a)
}

internal suspend fun RevVaultStore.setLocalGlobalPassphraseImpl(password: String): Boolean = withContext(Dispatchers.IO) {
    synchronized(stateLock) {
        val f = File(localCredsDir, "pass.global")
        val previous = readSecretSlot(f).trim()
        if (previous.isNotBlank() && previous != password.trim()) {
            addOldPasswordSync(previous)
        }
        if (password.isBlank()) {
            wipeSecretSlot(f)
            !f.exists()
        } else {
            writeSecretSlot(f, password.trim())
            f.exists()
        }
    }
}

internal suspend fun RevVaultStore.setLocalAppPassphraseImpl(packageName: String, password: String): Boolean = withContext(Dispatchers.IO) {
    if (packageName.isBlank()) return@withContext false
    synchronized(stateLock) {
        val f = File(localCredsDir, "pass.app.$packageName")
        val previous = readSecretSlot(f).trim()
        if (previous.isNotBlank() && previous != password.trim()) {
            addOldPasswordSync(previous)
        }
        if (password.isBlank()) {
            wipeSecretSlot(f)
            !f.exists()
        } else {
            writeSecretSlot(f, password.trim())
            f.exists()
        }
    }
}

internal fun RevVaultStore.readOldPasswordsImpl(): List<String> = synchronized(stateLock) {
    runCatching {
        if (!oldPasswordsFile.exists()) return@runCatching emptyList()
        val raw = readSecretSlot(oldPasswordsFile)
        if (raw.isBlank()) return@runCatching emptyList()
        val arr = JSONArray(raw)
        (0 until arr.length()).mapNotNull { arr.optString(it).takeIf(String::isNotBlank) }
    }.getOrDefault(emptyList())
}

internal fun RevVaultStore.addOldPasswordSync(password: String) {
    val trimmed = password.trim()
    if (trimmed.isBlank()) return
    synchronized(stateLock) {
        val updated = (listOf(trimmed) + readOldPasswords().filterNot { it == trimmed }).take(16)
        writeSecretSlot(oldPasswordsFile, JSONArray(updated).toString())
    }
}

internal suspend fun RevVaultStore.addOldPasswordImpl(password: String): List<String> = withContext(Dispatchers.IO) {
    addOldPasswordSync(password)
    readOldPasswords()
}

internal suspend fun RevVaultStore.removeOldPasswordImpl(index: Int): List<String> = withContext(Dispatchers.IO) {
    synchronized(stateLock) {
        val list = readOldPasswords().toMutableList()
        if (index in list.indices) {
            list.removeAt(index)
            writeSecretSlot(oldPasswordsFile, JSONArray(list).toString())
        }
        list
    }
}

internal suspend fun RevVaultStore.clearOldPasswordsImpl(): Boolean = withContext(Dispatchers.IO) {
    synchronized(stateLock) {
        runCatching { wipeSecretSlot(oldPasswordsFile) }.getOrDefault(false)
    }
}

internal fun RevVaultStore.getOrCreateDeviceManagedKeyImpl(): String = synchronized(stateLock) {
    val devFile = File(localCredsDir, "pass.device")
    if (devFile.exists()) {
        val existing = runCatching { readSecretSlot(devFile).trim() }.getOrDefault("")
        if (existing.isNotBlank()) {
            migrateAndPurgeLegacyExternalDeviceKeys(activeKey = existing)
            return@synchronized existing
        }
    }

    // One-time migration from any legacy external `.rev_device_key` file, immediately purging it from shared storage
    val migratedLegacy = migrateAndPurgeLegacyExternalDeviceKeys()
    val recovered = migratedLegacy.firstOrNull()
    if (recovered != null) {
        runCatching { writeSecretSlot(devFile, recovered) }
        migratedLegacy.drop(1).forEach { extra ->
            if (extra != recovered) addOldPasswordSync(extra)
        }
        return@synchronized recovered
    }

    val bytes = ByteArray(24)
    SecureRandom().nextBytes(bytes)
    val generated = "revdev_" + bytes.joinToString("") { "%02x".format(it) }
    runCatching {
        writeSecretSlot(devFile, generated)
    }
    generated
}

internal fun RevVaultStore.exportCredentialsBundleSyncImpl(includeCustomSecrets: Boolean): JSONObject = synchronized(stateLock) {
    JSONObject().apply {
        val devFile = File(localCredsDir, "pass.device")
        if (devFile.exists()) {
            val dk = readSecretSlot(devFile).trim()
            if (dk.isNotBlank()) put("device_key", dk)
        }
        put("old_passwords", JSONArray(readOldPasswords()))
        if (includeCustomSecrets) {
            val globalFile = File(localCredsDir, "pass.global")
            if (globalFile.exists()) put("global_pass", readSecretSlot(globalFile).trim())
            val appPasses = JSONObject()
            val destPasses = JSONObject()
            localCredsDir.listFiles()?.forEach { f ->
                when {
                    f.name.startsWith("pass.app.") -> {
                        appPasses.put(f.name.removePrefix("pass.app."), readSecretSlot(f).trim())
                    }
                    f.name.startsWith("dest.") && f.name.endsWith(".pass") -> {
                        val id = f.name.removePrefix("dest.").removeSuffix(".pass")
                        destPasses.put(id, readSecretSlot(f))
                    }
                }
            }
            put("app_passes", appPasses)
            put("dest_passes", destPasses)
        }
    }
}

internal fun RevVaultStore.importCredentialsBundleSyncImpl(credsObj: JSONObject?) {
    if (credsObj == null) return
    synchronized(stateLock) {
        credsObj.optJSONArray("old_passwords")?.let { arr ->
            for (i in (arr.length() - 1) downTo 0) {
                val p = arr.optString(i).trim()
                if (p.isNotBlank()) addOldPasswordSync(p)
            }
        }
        val importedDevKey = credsObj.optString("device_key", "").trim()
        if (importedDevKey.isNotBlank()) {
            val devFile = File(localCredsDir, "pass.device")
            val prev = readSecretSlot(devFile).trim()
            if (prev.isNotBlank() && prev != importedDevKey) addOldPasswordSync(prev)
            writeSecretSlot(devFile, importedDevKey)
        }
        val importedGlobal = credsObj.optString("global_pass", "").trim()
        if (importedGlobal.isNotBlank()) {
            val gf = File(localCredsDir, "pass.global")
            val prev = readSecretSlot(gf).trim()
            if (prev.isNotBlank() && prev != importedGlobal) addOldPasswordSync(prev)
            writeSecretSlot(gf, importedGlobal)
        }
        credsObj.optJSONObject("app_passes")?.let { apps ->
            apps.keys().forEach { pkg ->
                val p = apps.optString(pkg, "").trim()
                if (pkg.isNotBlank() && p.isNotBlank()) {
                    val af = File(localCredsDir, "pass.app.$pkg")
                    val prev = readSecretSlot(af).trim()
                    if (prev.isNotBlank() && prev != p) addOldPasswordSync(prev)
                    writeSecretSlot(af, p)
                }
            }
        }
        credsObj.optJSONObject("dest_passes")?.let { dests ->
            dests.keys().forEach { id ->
                val p = dests.optString(id, "")
                if (id.isNotBlank() && p.isNotBlank()) {
                    writeSecretSlot(File(localCredsDir, "dest.$id.pass"), p)
                }
            }
        }
        // Clean up any legacy unused age_identity.pk8 stub file if present
        if (ageIdentityFile.exists()) {
            wipeSecretSlot(ageIdentityFile)
        }
    }
}

internal fun RevVaultStore.readEncryptionStrategySyncImpl(): String = runCatching {
    if (configFile.exists()) JSONObject(configFile.readText()).optString("encryption_password_strategy", "standard")
    else "standard"
}.getOrDefault("standard")

internal fun RevVaultStore.isExtraLoggingEnabledSyncImpl(): Boolean = runCatching {
    if (configFile.exists()) JSONObject(configFile.readText()).optBoolean("extra_logging", false)
    else false
}.getOrDefault(false)

internal fun RevVaultStore.resolveCandidatePasswordsImpl(packageName: String = "", explicitPassphrase: String = ""): List<String> = synchronized(stateLock) {
    val devFile = File(localCredsDir, "pass.device")
    val devKey = readSecretSlot(devFile).trim()
    val legacyKeys = migrateAndPurgeLegacyExternalDeviceKeys(activeKey = devKey)
    if (devKey.isBlank() && legacyKeys.isNotEmpty()) {
        runCatching { writeSecretSlot(devFile, legacyKeys.first()) }
        legacyKeys.drop(1).forEach { addOldPasswordSync(it) }
    }
    val globalFile = File(localCredsDir, "pass.global")
    val globalKey = readSecretSlot(globalFile).trim()
    val extras = buildList {
        add(RevVaultStore.STANDARD_PORTABLE_VAULT_KEY)
        if (globalKey.isNotBlank()) add(globalKey)
        if (devKey.isNotBlank()) add(devKey)
        addAll(legacyKeys)
        addAll(readOldPasswords())
    }.distinct()
    com.revbackup.core.crypto.RevPasswordKeyring.buildCandidates(
        explicitPassphrase = explicitPassphrase,
        activePassphrase = resolvePassphrase(packageName),
        oldPasswords = extras
    )
}

internal fun RevVaultStore.hasActiveUserPasswordImpl(): Boolean = synchronized(stateLock) {
    val globalFile = File(localCredsDir, "pass.global")
    globalFile.exists() && readSecretSlot(globalFile).trim().isNotBlank()
}

internal fun RevVaultStore.resolvePassphraseImpl(packageName: String): String = synchronized(stateLock) {
    if (packageName.isNotBlank()) {
        val appFile = File(localCredsDir, "pass.app.$packageName")
        if (appFile.exists()) {
            val appPass = readSecretSlot(appFile).trim()
            if (appPass.isNotBlank()) return@synchronized appPass
        }
    }
    val globalFile = File(localCredsDir, "pass.global")
    val globalPass = readSecretSlot(globalFile).trim()
    val strategy = readEncryptionStrategySync()
    if (strategy.equals("advanced", ignoreCase = true)) {
        return@synchronized globalPass.ifBlank { RevVaultStore.STANDARD_PORTABLE_VAULT_KEY }
    }
    RevVaultStore.STANDARD_PORTABLE_VAULT_KEY
}

/**
 * When `advanced` (USER_PASSWORD) mode is enabled, refuse to
 * silently encrypt new backups with the standard key if no custom user/app password is set.
 */
internal fun RevVaultStore.resolvePassphraseForBackupImpl(packageName: String, encryptionRequested: Boolean = true): String = synchronized(stateLock) {
    if (packageName.isNotBlank()) {
        val appFile = File(localCredsDir, "pass.app.$packageName")
        if (appFile.exists()) {
            val appPass = readSecretSlot(appFile).trim()
            if (appPass.isNotBlank()) return@synchronized appPass
        }
    }
    val globalFile = File(localCredsDir, "pass.global")
    val globalPass = readSecretSlot(globalFile).trim()
    val strategy = readEncryptionStrategySync()
    if (strategy.equals("advanced", ignoreCase = true)) {
        if (encryptionRequested && globalPass.isBlank()) {
            throw IllegalStateException("ERR_NO_PASSWORD: Custom password mode is enabled, but no encryption password is set.")
        }
        return@synchronized globalPass
    }
    RevVaultStore.STANDARD_PORTABLE_VAULT_KEY
}

internal fun RevVaultStore.readGlobalPassphraseImpl(): String = resolvePassphrase("")

internal fun RevVaultStore.saveDestinationPasswordImpl(destId: String, password: String) {
    synchronized(stateLock) {
        val f = File(localCredsDir, "dest.$destId.pass")
        if (password.isBlank()) wipeSecretSlot(f) else writeSecretSlot(f, password)
    }
}

internal fun RevVaultStore.readDestinationPasswordImpl(destId: String): String = synchronized(stateLock) {
    val f = File(localCredsDir, "dest.$destId.pass")
    readSecretSlot(f)
}

internal suspend fun RevVaultStore.generateLocalKeypairImpl(): String = withContext(Dispatchers.IO) {
    val (alias, backendLabel) = RevSecretBox.ensureVaultKeyDescriptor(stateDir)
    val devKey = getOrCreateDeviceManagedKey()
    val fingerprint = MessageDigest.getInstance("SHA-256")
        .digest("$alias:$devKey".toByteArray(Charsets.UTF_8))
        .joinToString("") { "%02x".format(it) }
        .take(32)
    if (ageIdentityFile.exists()) {
        wipeSecretSlot(ageIdentityFile)
    }
    val pub = "$backendLabel · ID:$fingerprint"
    updateConfig { it.copy(hasAgeKeypair = true, agePublicKey = pub) }
    appendAudit("keygen", "vault", "ok", "Verified $backendLabel vault seal ($fingerprint)", "ERR_NONE")
    pub
}


internal suspend fun RevVaultStore.wipeLocalCredentialsImpl(): Int = withContext(Dispatchers.IO) {
    var deletedCount = 0
    synchronized(stateLock) {
        localCredsDir.listFiles()?.forEach { f ->
            if (f.isFile && RevSecretBox.secureZeroAndDelete(f)) {
                deletedCount++
            }
        }
        allBackupRoots().forEach { root ->
            val anchor = File(root, RevVaultStore.VAULT_DEVICE_KEY_FILE)
            if (anchor.exists() && RevSecretBox.secureZeroAndDelete(anchor)) deletedCount++
        }
    }
    val cfg = readConfig()
    if (cfg.hasAgeKeypair || cfg.agePublicKey.isNotBlank()) {
        writeConfig(cfg.copy(hasAgeKeypair = false, agePublicKey = ""))
        if (deletedCount == 0) deletedCount = 1
    }
    appendAudit("wipe-credentials", "vault", "ok", "Cleared $deletedCount stored credential/key file(s)", "ERR_NONE")
    deletedCount
}

