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
import com.revbackup.core.engine.common.StageTiming

/**
 * Persistent local vault metadata & storage manager (paths, config, passphrases,
 * destinations, rclone remotes, schedules, and audit log).
 */
class RevVaultStore(val env: EngineEnvironment) {
    val context: Context get() = env.appContext

    val stateDir: File get() {
        val revDir = env.stateDir
        val legacyDir = File(context.filesDir, "vdbackup")
        if (!revDir.exists() && legacyDir.exists()) {
            legacyDir.renameTo(revDir)
        }
        return revDir.apply { mkdirs() }
    }
    internal val stateLock = Any()
    private val configMutex = Mutex()

    internal fun writeAtomicStateText(target: File, text: String) {
        synchronized(stateLock) {
            target.parentFile?.mkdirs()
            val tmp = File(target.parentFile, ".${target.name}.${System.nanoTime()}.tmp")
            try {
                tmp.writeText(text, Charsets.UTF_8)
                RevPosixFs.atomicReplaceFile(tmp, target, fsyncFile = true)
            } finally {
                if (tmp.exists()) tmp.delete()
            }
        }
    }

    internal fun readSecretSlot(file: File): String =
        RevSecretBox.readSecretFile(file, stateDir)

    internal fun writeSecretSlot(file: File, value: String) {
        RevSecretBox.writeSecretFile(file, value, stateDir)
    }

    internal fun wipeSecretSlot(file: File): Boolean =
        RevSecretBox.secureZeroAndDelete(file)

    @Volatile
    var taskLogListener: ((level: String, category: String, tag: String, message: String, detail: String) -> Unit)? = null

    fun logTask(
        tag: String,
        message: String,
        level: String = "INFO",
        category: String = "task",
        detail: String = ""
    ) {
        taskLogListener?.invoke(level, category, tag, message, detail)
    }

    val indexRepository: RevIndexRepository by lazy {
        RevIndexRepository(RevIndexDatabase.getInstance(context))
    }

    val unifiedStore: com.revbackup.core.store.UnifiedBackupStore by lazy {
        com.revbackup.core.store.UnifiedBackupStore(this)
    }

    val legacyBackupsRoot: File get() = File(stateDir, "backups").apply { mkdirs() }

    fun hasAllFilesAccess(): Boolean =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            runCatching { Environment.isExternalStorageManager() }.getOrDefault(false)
        } else {
            ContextCompat.checkSelfPermission(context, Manifest.permission.WRITE_EXTERNAL_STORAGE) ==
                PackageManager.PERMISSION_GRANTED
        }

    fun defaultSurvivableExternalDir(): File? = runCatching {
        Environment.getExternalStorageDirectory()?.let { File(it, "RevBackup") }
    }.getOrNull()

    fun ensureNoMedia(dir: File) {
        runCatching {
            if (!dir.exists()) dir.mkdirs()
            if (dir.isDirectory && dir.canWrite()) {
                val nm = File(dir, ".nomedia")
                if (!nm.exists()) nm.writeText("")
            }
        }
    }

    private fun isWritableDir(target: File): Boolean = runCatching {
        if (!target.exists()) target.mkdirs()
        if (target.isDirectory && target.canWrite()) {
            val probe = File(target, ".rev_probe")
            probe.writeText("ok")
            probe.delete()
            ensureNoMedia(target)
            true
        } else false
    }.getOrDefault(false)

    val backupsRoot: File
        get() {
            val configured = readConfiguredBackupsDir()
            if (configured.isNotBlank()) {
                val target = File(configured)
                if (isWritableDir(target)) return target
                if (configured.startsWith("/sdcard") || configured.startsWith("/storage")) {
                    context.getExternalFilesDir("RevBackup")?.let { extDir ->
                        if (isWritableDir(extDir)) return extDir
                    }
                }
            }
            if (hasAllFilesAccess()) {
                defaultSurvivableExternalDir()?.let { extRoot ->
                    if (isWritableDir(extRoot)) return extRoot
                }
            }
            env.defaultBackupRoot?.let { customDefault ->
                if (isWritableDir(customDefault)) return customDefault
            }
            return legacyBackupsRoot.also { ensureNoMedia(it) }
        }

    val configExportsDir: File get() = File(backupsRoot, ".config_exports").apply { ensureNoMedia(this) }
    val logsDir: File get() = File(stateDir, "logs").apply { mkdirs() }

    private fun readConfiguredBackupsDir(): String = runCatching {
        if (!configFile.exists()) return@runCatching ""
        JSONObject(configFile.readText()).optString("backups_dir", "").trim()
    }.getOrDefault("")

    fun allBackupRoots(): List<File> = listOfNotNull(
        backupsRoot,
        defaultSurvivableExternalDir(),
        env.defaultBackupRoot,
        runCatching { context.getExternalFilesDir("RevBackup") }.getOrNull(),
        legacyBackupsRoot
    )
        .distinctBy { runCatching { it.canonicalPath }.getOrDefault(it.absolutePath) }
        .filter { it.exists() && it.isDirectory }

    val configFile: File get() = File(stateDir, "config.json")
    val destsFile: File get() = File(stateDir, "dests.json")
    val remotesFile: File get() = File(stateDir, "remotes.json")
    val schedulesFile: File get() = File(stateDir, "schedules.json")
    internal val auditFile: File get() = File(logsDir, "audit.jsonl")

    internal val isoFormat: SimpleDateFormat
        get() = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", Locale.US).apply {
            timeZone = TimeZone.getTimeZone("UTC")
        }

    internal val stampFormat: SimpleDateFormat
        get() = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US)

    fun nowIso(): String = isoFormat.format(Date())


    val stampNow: String get() = stampFormat.format(Date())

    fun getStorageStats(dir: File = backupsRoot): Pair<Long, Long> {
        return runCatching {
            val stat = StatFs(dir.absolutePath)
            stat.availableBytes to stat.totalBytes
        }.getOrDefault(0L to 0L)
    }

    fun calculateDirectorySize(dir: File): Long {
        if (!dir.exists()) return 0L
        if (dir.isFile) return dir.length()
        return dir.walkTopDown().filter { it.isFile }.sumOf { it.length() }
    }


    // ---- Config, Destinations, Remotes, Schedules, Audit Log ----

    suspend fun readConfig(): AppEngineConfig = withContext(Dispatchers.IO) {
        if (!configFile.exists()) return@withContext AppEngineConfig(backupsDir = backupsRoot.absolutePath)
        runCatching {
            val o = JSONObject(configFile.readText())
            val excl = buildSet {
                val arr = o.optJSONArray("excluded_packages") ?: o.optJSONArray("excluded")
                if (arr != null) for (i in 0 until arr.length()) add(arr.optString(i))
            }
            val dataExcl = buildSet {
                val arr = o.optJSONArray("data_excluded_packages") ?: o.optJSONArray("blacklist_data")
                if (arr != null) for (i in 0 until arr.length()) add(arr.optString(i))
            }
            val appItemsMap = buildMap<String, List<String>> {
                o.optJSONObject("app_items")?.let { obj ->
                    obj.keys().forEach { pkg ->
                        val a = obj.optJSONArray(pkg) ?: return@forEach
                        val items = buildList { for (i in 0 until a.length()) add(a.optString(i)) }
                        if (items.isNotEmpty()) put(pkg, items)
                    }
                }
            }
            val favorites = buildSet {
                o.optJSONArray("favorite_packages")?.let { arr ->
                    for (i in 0 until arr.length()) add(arr.optString(i))
                }
            }
            val includeGlobsMap = buildMap<String, List<String>> {
                o.optJSONObject("app_include_globs")?.let { obj ->
                    obj.keys().forEach { pkg ->
                        val a = obj.optJSONArray(pkg) ?: return@forEach
                        val globs = buildList { for (i in 0 until a.length()) add(a.optString(i)) }.filter { it.isNotBlank() }
                        if (globs.isNotEmpty()) put(pkg, globs)
                    }
                }
            }
            val excludeGlobsMap = buildMap<String, List<String>> {
                o.optJSONObject("app_exclude_globs")?.let { obj ->
                    obj.keys().forEach { pkg ->
                        val a = obj.optJSONArray(pkg) ?: return@forEach
                        val globs = buildList { for (i in 0 until a.length()) add(a.optString(i)) }.filter { it.isNotBlank() }
                        if (globs.isNotEmpty()) put(pkg, globs)
                    }
                }
            }
            val maxSizeMap = buildMap<String, Int> {
                o.optJSONObject("app_max_size_mb")?.let { obj ->
                    obj.keys().forEach { pkg ->
                        val mb = obj.optInt(pkg, 0)
                        if (mb > 0) put(pkg, mb)
                    }
                }
            }
            val profilesList = buildList {
                o.optJSONArray("backup_profiles")?.let { arr ->
                    for (i in 0 until arr.length()) {
                        val po = arr.optJSONObject(i) ?: continue
                        val pItems = mutableListOf<String>()
                        po.optJSONArray("items")?.let { a -> for (k in 0 until a.length()) pItems.add(a.optString(k)) }
                        val pInc = mutableListOf<String>()
                        po.optJSONArray("include_globs")?.let { a -> for (k in 0 until a.length()) pInc.add(a.optString(k)) }
                        val pExc = mutableListOf<String>()
                        po.optJSONArray("exclude_globs")?.let { a -> for (k in 0 until a.length()) pExc.add(a.optString(k)) }
                        add(
                            BackupConfigProfile(
                                id = po.optString("id"),
                                name = po.optString("name"),
                                mode = po.optString("mode", "full"),
                                compression = po.optString("compression", "zstd:1").let { if (it == "zstd:10") "zstd:1" else it },
                                items = pItems.ifEmpty { listOf("apk", "data", "permissions") },
                                keepCount = po.optInt("keep_count", 5),
                                encryptData = po.optBoolean("encrypt_data", true),
                                includeGlobs = pInc,
                                excludeGlobs = pExc,
                                maxSizeMb = po.optInt("max_size_mb", 0),
                                cleanRestore = po.optBoolean("clean_restore", false)
                            )
                        )
                    }
                }
            }
            val perPartLimits = o.optJSONObject("per_part_size_limits")?.let { lim ->
                PerPartSizeLimits(
                    dataMb = lim.optInt("data_mb", 0),
                    externalMb = lim.optInt("external_mb", 0),
                    mediaMb = lim.optInt("media_mb", 0),
                    obbMb = lim.optInt("obb_mb", 0)
                )
            } ?: PerPartSizeLimits()
            val labelConfigsList = buildList {
                o.optJSONArray("app_label_configs")?.let { arr ->
                    for (i in 0 until arr.length()) {
                        val co = arr.optJSONObject(i) ?: continue
                        val cItems = mutableListOf<String>()
                        co.optJSONArray("items")?.let { a -> for (k in 0 until a.length()) cItems.add(a.optString(k)) }
                        val limObj = co.optJSONObject("size_limits")
                        add(
                            AppLabelConfig(
                                id = co.optString("id"),
                                name = co.optString("name", co.optString("label_name")),
                                labelName = co.optString("label_name"),
                                items = cItems.ifEmpty { listOf("apk", "data", "permissions") },
                                mode = co.optString("mode", "full"),
                                compression = CompressionCodec.normalizeKey(co.optString("compression", "zstd:1")),
                                multipleBackupStrategy = MultipleBackupStrategy.fromWire(co.optString("multiple_backup_strategy", "single")),
                                maxBackups = co.optInt("max_backups", 5),
                                maxAgeDays = co.optInt("max_age_days", 30),
                                backupCache = co.optBoolean("backup_cache", false),
                                encryptData = co.optBoolean("encrypt_data", true),
                                includeRuntimePerms = co.optBoolean("include_runtime_perms", true),
                                includeSpecialData = co.optBoolean("include_special_data", true),
                                includeSsaid = co.optBoolean("include_ssaid", false),
                                includeMagiskDenyList = co.optBoolean("include_magisk_denylist", false),
                                sizeLimits = PerPartSizeLimits(
                                    dataMb = limObj?.optInt("data_mb", 0) ?: 0,
                                    externalMb = limObj?.optInt("external_mb", 0) ?: 0,
                                    mediaMb = limObj?.optInt("media_mb", 0) ?: 0,
                                    obbMb = limObj?.optInt("obb_mb", 0) ?: 0
                                ),
                                enabled = co.optBoolean("enabled", true)
                            )
                        )
                    }
                }
            }
            AppEngineConfig(
                compression = CompressionCodec.normalizeKey(o.optString("compression", "zstd:1")),
                folderCompression = CompressionCodec.normalizeKey(o.optString("folder_compression", "zstd:1")),
                defaultBackupMode = o.optString("default_backup_mode", "full"),
                networkPolicy = o.optString("network_policy", "any"),
                batchAppTimeoutSec = o.optInt("batch_app_timeout", 1800),
                thermalThrottle = o.optBoolean("thermal_throttle", true),
                spacePreflight = o.optBoolean("space_preflight", true),
                spoofInstallerDefault = o.optBoolean("spoof_installer", false),
                spoofInstallerPkg = o.optString("spoof_installer_pkg", "com.android.vending"),
                autoBackupOnInstall = o.optBoolean("auto_backup_on_install", false),
                autoBackupKeep = o.optInt("auto_backup_keep", 5),
                manualKeep = o.optBoolean("manual_keep", false),
                verifyByDefault = o.optBoolean("verify_default", true),
                includeCache = o.optBoolean("include_cache", false),
                localCopy = o.optBoolean("local_copy", false),
                encryptDataDefault = o.optBoolean("encrypt_data", true),
                encryptApkDefault = o.optBoolean("encrypt_apk", false),
                relaunchApps = o.optBoolean("relaunch_apps", false),
                includeSsaidDefault = o.optBoolean("include_ssaid_default", false),
                includeNetpolicyDefault = o.optBoolean("include_netpolicy_default", false),
                appItems = appItemsMap,
                hasAgeKeypair = o.optBoolean("has_age_keypair", false),
                agePublicKey = o.optString("age_public_key", ""),
                excludedPackages = excl,
                dataExcludedPackages = dataExcl,
                favoritePackages = favorites,
                appIncludeGlobs = includeGlobsMap,
                appExcludeGlobs = excludeGlobsMap,
                appMaxSizeMb = maxSizeMap,
                backupProfiles = profilesList,
                backupsDir = o.optString("backups_dir", backupsRoot.absolutePath),
                multipleBackupStrategy = MultipleBackupStrategy.fromWire(o.optString("multiple_backup_strategy", "single")),
                maxBackupAgeDays = o.optInt("max_backup_age_days", 30),
                allowBatchApkDowngrades = o.optBoolean("allow_batch_apk_downgrades", false),
                inPlaceApkDowngrades = o.optBoolean("in_place_apk_downgrades", false),
                forcePlayStoreInstaller = o.optBoolean("force_play_store_installer", false),
                includeMagiskDenyList = o.optBoolean("include_magisk_denylist", false),
                perPartSizeLimits = perPartLimits,
                appLabelConfigs = labelConfigsList,
                runtimePermissionsRestoreMode = o.optString("runtime_permissions_restore_mode", "backed_up"),
                restoreSpecialDataDefault = o.optBoolean("restore_special_data_default", true),
                encryptionPasswordStrategy = o.optString("encryption_password_strategy", "standard"),
                showSystemApps = o.optBoolean("show_system_apps", false),
                messagesIncludeMms = o.optBoolean("messages_include_mms", true),
                messagesIncludeRcs = o.optBoolean("messages_include_rcs", true),
                messagesPortableJson = o.optBoolean("messages_portable_json", true),
                messagesMaxCount = o.optInt("messages_max_count", 0),
                messagesMaxBackups = o.optInt("messages_max_backups", 0),
                messagesCompression = CompressionCodec.normalizeKey(o.optString("messages_compression", o.optString("compression", "zstd:1"))),
                callLogsMaxCount = o.optInt("call_logs_max_count", 0),
                callLogsMaxBackups = o.optInt("call_logs_max_backups", 0),
                callLogsIncludeBlocked = o.optBoolean("call_logs_include_blocked", true),
                callLogsCompression = CompressionCodec.normalizeKey(o.optString("call_logs_compression", o.optString("compression", "zstd:1"))),
                foldersIncludeHidden = o.optBoolean("folders_include_hidden", false),
                foldersSkipCache = o.optBoolean("folders_skip_cache", true),
                foldersPreserveTimestamps = o.optBoolean("folders_preserve_timestamps", true),
                foldersEncrypt = o.optBoolean("folders_encrypt", true),
                autoCloudUpload = o.optBoolean("auto_cloud_upload", false),
                autoCloudWifiOnly = o.optBoolean("auto_cloud_wifi_only", true),
                testPdras = o.optBoolean("test_pdras", false),
                extraLogging = o.optBoolean("extra_logging", false),
                skipSpaceChecks = o.optBoolean("skip_space_checks", false),
                extendScheduleDataSyncTimeout = o.optBoolean("extend_datasync_timeout", false)
            )
        }.getOrDefault(AppEngineConfig(backupsDir = backupsRoot.absolutePath))
    }

    suspend fun writeConfig(cfg: AppEngineConfig) = withContext(Dispatchers.IO) {
        val appItemsObj = JSONObject().apply {
            cfg.appItems.forEach { (pkg, items) -> put(pkg, JSONArray(items)) }
        }
        val obj = JSONObject().apply {
            put("compression", CompressionCodec.normalizeKey(cfg.compression))
            put("folder_compression", CompressionCodec.normalizeKey(cfg.folderCompression))
            put("default_backup_mode", cfg.defaultBackupMode)
            put("network_policy", cfg.networkPolicy)
            put("batch_app_timeout", cfg.batchAppTimeoutSec)
            put("thermal_throttle", cfg.thermalThrottle)
            put("space_preflight", cfg.spacePreflight)
            put("spoof_installer", cfg.spoofInstallerDefault)
            put("spoof_installer_pkg", cfg.spoofInstallerPkg)
            put("auto_backup_on_install", cfg.autoBackupOnInstall)
            put("auto_backup_keep", cfg.autoBackupKeep)
            put("manual_keep", cfg.manualKeep)
            put("verify_default", cfg.verifyByDefault)
            put("include_cache", cfg.includeCache)
            put("local_copy", cfg.localCopy)
            put("encrypt_data", cfg.encryptDataDefault)
            put("encrypt_apk", cfg.encryptApkDefault)
            put("relaunch_apps", cfg.relaunchApps)
            put("include_ssaid_default", cfg.includeSsaidDefault)
            put("include_netpolicy_default", cfg.includeNetpolicyDefault)
            put("app_items", appItemsObj)
            put("has_age_keypair", cfg.hasAgeKeypair)
            put("age_public_key", cfg.agePublicKey)
            put("excluded_packages", JSONArray(cfg.excludedPackages.toList()))
            put("data_excluded_packages", JSONArray(cfg.dataExcludedPackages.toList()))
            put("favorite_packages", JSONArray(cfg.favoritePackages.toList()))
            put("app_include_globs", JSONObject().apply {
                cfg.appIncludeGlobs.forEach { (k, v) -> put(k, JSONArray(v)) }
            })
            put("app_exclude_globs", JSONObject().apply {
                cfg.appExcludeGlobs.forEach { (k, v) -> put(k, JSONArray(v)) }
            })
            put("app_max_size_mb", JSONObject().apply {
                cfg.appMaxSizeMb.forEach { (k, v) -> put(k, v) }
            })
            put("backup_profiles", JSONArray().apply {
                cfg.backupProfiles.forEach { p ->
                    put(JSONObject().apply {
                        put("id", p.id)
                        put("name", p.name)
                        put("mode", p.mode)
                        put("compression", CompressionCodec.normalizeKey(p.compression))
                        put("items", JSONArray(p.items))
                        put("keep_count", p.keepCount)
                        put("encrypt_data", p.encryptData)
                        put("include_globs", JSONArray(p.includeGlobs))
                        put("exclude_globs", JSONArray(p.excludeGlobs))
                        put("max_size_mb", p.maxSizeMb)
                        put("clean_restore", p.cleanRestore)
                    })
                }
            })
            put("backups_dir", cfg.backupsDir)
            put("multiple_backup_strategy", cfg.multipleBackupStrategy.wireKey)
            put("max_backup_age_days", cfg.maxBackupAgeDays)
            put("allow_batch_apk_downgrades", cfg.allowBatchApkDowngrades)
            put("in_place_apk_downgrades", cfg.inPlaceApkDowngrades)
            put("force_play_store_installer", cfg.forcePlayStoreInstaller)
            put("include_magisk_denylist", cfg.includeMagiskDenyList)
            put("runtime_permissions_restore_mode", cfg.runtimePermissionsRestoreMode)
            put("restore_special_data_default", cfg.restoreSpecialDataDefault)
            put("encryption_password_strategy", cfg.encryptionPasswordStrategy)
            put("show_system_apps", cfg.showSystemApps)
            put("messages_include_mms", cfg.messagesIncludeMms)
            put("messages_include_rcs", cfg.messagesIncludeRcs)
            put("messages_portable_json", cfg.messagesPortableJson)
            put("messages_max_count", cfg.messagesMaxCount)
            put("messages_max_backups", cfg.messagesMaxBackups)
            put("messages_compression", CompressionCodec.normalizeKey(cfg.messagesCompression))
            put("call_logs_max_count", cfg.callLogsMaxCount)
            put("call_logs_max_backups", cfg.callLogsMaxBackups)
            put("call_logs_include_blocked", cfg.callLogsIncludeBlocked)
            put("call_logs_compression", CompressionCodec.normalizeKey(cfg.callLogsCompression))
            put("folders_include_hidden", cfg.foldersIncludeHidden)
            put("folders_skip_cache", cfg.foldersSkipCache)
            put("folders_preserve_timestamps", cfg.foldersPreserveTimestamps)
            put("folders_encrypt", cfg.foldersEncrypt)
            put("auto_cloud_upload", cfg.autoCloudUpload)
            put("auto_cloud_wifi_only", cfg.autoCloudWifiOnly)
            put("test_pdras", cfg.testPdras)
            put("extra_logging", cfg.extraLogging)
            put("skip_space_checks", cfg.skipSpaceChecks)
            put("extend_datasync_timeout", cfg.extendScheduleDataSyncTimeout)
            put("per_part_size_limits", JSONObject().apply {
                put("data_mb", cfg.perPartSizeLimits.dataMb)
                put("external_mb", cfg.perPartSizeLimits.externalMb)
                put("media_mb", cfg.perPartSizeLimits.mediaMb)
                put("obb_mb", cfg.perPartSizeLimits.obbMb)
            })
            put("app_label_configs", JSONArray().apply {
                cfg.appLabelConfigs.forEach { c ->
                    put(JSONObject().apply {
                        put("id", c.id)
                        put("name", c.name)
                        put("label_name", c.labelName)
                        put("items", JSONArray(c.items))
                        put("mode", c.mode)
                        put("compression", c.compression)
                        put("multiple_backup_strategy", c.multipleBackupStrategy.wireKey)
                        put("max_backups", c.maxBackups)
                        put("max_age_days", c.maxAgeDays)
                        put("backup_cache", c.backupCache)
                        put("encrypt_data", c.encryptData)
                        put("include_runtime_perms", c.includeRuntimePerms)
                        put("include_special_data", c.includeSpecialData)
                        put("include_ssaid", c.includeSsaid)
                        put("include_magisk_denylist", c.includeMagiskDenyList)
                        put("size_limits", JSONObject().apply {
                            put("data_mb", c.sizeLimits.dataMb)
                            put("external_mb", c.sizeLimits.externalMb)
                            put("media_mb", c.sizeLimits.mediaMb)
                            put("obb_mb", c.sizeLimits.obbMb)
                        })
                        put("enabled", c.enabled)
                    })
                }
            })
        }
        writeAtomicStateText(configFile, obj.toString(2))
    }

    suspend fun updateConfig(transform: (AppEngineConfig) -> AppEngineConfig): AppEngineConfig =
        withContext(Dispatchers.IO) {
            configMutex.withLock {
                val next = transform(readConfig())
                writeConfig(next)
                next
            }
        }

    internal val localCredsDir: File
        get() = File(stateDir, "creds").apply {
            mkdirs()
            RevSecretBox.enforceOwnerOnlyDir(this)
        }
    internal val oldPasswordsFile: File get() = File(localCredsDir, "pass.history.json")
    internal val ageIdentityFile: File get() = File(localCredsDir, "age_identity.pk8")



    internal val scheduleRunsFile: File get() = File(stateDir, "schedule_runs.jsonl")

    suspend fun getLocalPassphraseStatus(packageName: String): PassphraseStatus = getLocalPassphraseStatusImpl(packageName)
    suspend fun setLocalGlobalPassphrase(password: String): Boolean = setLocalGlobalPassphraseImpl(password)
    suspend fun setLocalAppPassphrase(packageName: String, password: String): Boolean = setLocalAppPassphraseImpl(packageName, password)
    fun readOldPasswords(): List<String> = readOldPasswordsImpl()
    suspend fun addOldPassword(password: String): List<String> = addOldPasswordImpl(password)
    suspend fun removeOldPassword(index: Int): List<String> = removeOldPasswordImpl(index)
    suspend fun clearOldPasswords(): Boolean = clearOldPasswordsImpl()
    fun getOrCreateDeviceManagedKey(): String = getOrCreateDeviceManagedKeyImpl()
    fun exportCredentialsBundleSync(includeCustomSecrets: Boolean): JSONObject = exportCredentialsBundleSyncImpl(includeCustomSecrets)
    fun importCredentialsBundleSync(credsObj: JSONObject?) = importCredentialsBundleSyncImpl(credsObj)
    fun readEncryptionStrategySync(): String = readEncryptionStrategySyncImpl()
    fun isExtraLoggingEnabledSync(): Boolean = isExtraLoggingEnabledSyncImpl()
    fun resolveCandidatePasswords(packageName: String = "", explicitPassphrase: String = ""): List<String> = resolveCandidatePasswordsImpl(packageName, explicitPassphrase)
    fun hasActiveUserPassword(): Boolean = hasActiveUserPasswordImpl()
    fun resolvePassphrase(packageName: String): String = resolvePassphraseImpl(packageName)
    fun resolvePassphraseForBackup(packageName: String, encryptionRequested: Boolean = true): String = resolvePassphraseForBackupImpl(packageName, encryptionRequested)
    fun readGlobalPassphrase(): String = readGlobalPassphraseImpl()
    fun saveDestinationPassword(destId: String, password: String) = saveDestinationPasswordImpl(destId, password)
    fun readDestinationPassword(destId: String): String = readDestinationPasswordImpl(destId)
    suspend fun generateLocalKeypair(): String = generateLocalKeypairImpl()
    suspend fun readDestinations(): List<DestinationConfig> = readDestinationsImpl()
    suspend fun saveDestination(dest: DestinationConfig) = saveDestinationImpl(dest)
    suspend fun deleteDestination(id: String) = deleteDestinationImpl(id)
    suspend fun readRcloneRemotes(): List<RcloneRemoteConfig> = readRcloneRemotesImpl()
    suspend fun saveRcloneRemote(remote: RcloneRemoteConfig) = saveRcloneRemoteImpl(remote)
    suspend fun deleteRcloneRemote(name: String) = deleteRcloneRemoteImpl(name)
    suspend fun readSchedules(): List<ScheduleJob> = readSchedulesImpl()
    suspend fun saveSchedule(job: ScheduleJob) = saveScheduleImpl(job)
    suspend fun reorderSchedules(orderedIds: List<String>) = reorderSchedulesImpl(orderedIds)
    suspend fun deleteSchedule(id: String) = deleteScheduleImpl(id)
    fun checkFreeSpaceBytes(requiredBytes: Long, minReserveBytes: Long = 50L * 1024L * 1024L): Result<Long> = checkFreeSpaceBytesImpl(requiredBytes, minReserveBytes)
    suspend fun appendAudit(
        op: String,
        target: String,
        status: String,
        detail: String,
        code: String = "",
        timingSpans: Map<String, Long> = emptyMap(),
        stageTimings: List<StageTiming> = emptyList()
    ) = appendAuditImpl(op, target, status, detail, code, timingSpans, stageTimings)
    suspend fun appendScheduleRun(record: ScheduleRunRecord) = appendScheduleRunImpl(record)
    suspend fun readScheduleRuns(limit: Int = 50): List<ScheduleRunRecord> = readScheduleRunsImpl(limit)
    suspend fun readAuditLog(limit: Int = 200): List<AuditLogEntry> = readAuditLogImpl(limit)
    suspend fun pruneAuditLog(maxEntries: Int = 100): Int = pruneAuditLogImpl(maxEntries)
    suspend fun clearAuditLog(): Boolean = clearAuditLogImpl()
    suspend fun exportAuditReport(): File = exportAuditReportImpl()
    suspend fun wipeLocalCredentials(): Int = wipeLocalCredentialsImpl()

    // ---- Streaming Chunked AEAD (RVB2 AES-256-GCM) Encryption & SHA-256 ----

    internal fun encryptFileAesGcm(inputFile: File, outputFile: File, passphrase: String) {
        RevVaultCrypto.encryptFile(inputFile, outputFile, passphrase)
    }

    internal fun decryptFileAesGcm(inputFile: File, outputFile: File, passphrase: String) {
        RevVaultCrypto.decryptFile(inputFile, outputFile, passphrase)
    }

    fun encryptFileAesGcmPublic(inputFile: File, outputFile: File, passphrase: String) =
        RevVaultCrypto.encryptFile(inputFile, outputFile, passphrase)

    fun decryptFileAesGcmPublic(inputFile: File, outputFile: File, passphrase: String) =
        RevVaultCrypto.decryptFile(inputFile, outputFile, passphrase)

    fun sha256Public(file: File): String = sha256OfFile(file)

    internal fun sha256OfFile(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        BufferedInputStream(FileInputStream(file)).use { bis ->
            val buf = ByteArray(64 * 1024)
            while (true) {
                val r = bis.read(buf)
                if (r <= 0) break
                digest.update(buf, 0, r)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }


    companion object {
        const val VAULT_DEVICE_KEY_FILE = ".rev_device_key"
        /**
         * Portable Standard encryption vault key:
         * encrypts every local archive with AES-256-GCM at rest while surviving factory resets
         * and copy-to-new-phone restores without losing device-only Keystore files.
         */
        const val STANDARD_PORTABLE_VAULT_KEY = "revbackup-standard-v1-portable-aes256gcm"
        fun formatBytes(bytes: Long): String = RevFormatters.formatBytes(bytes)
    }
}
