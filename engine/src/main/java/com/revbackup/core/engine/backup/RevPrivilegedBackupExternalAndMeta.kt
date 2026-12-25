package com.revbackup.core.engine.backup

import android.content.Context
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.content.pm.PermissionInfo
import android.os.Build
import android.os.Environment
import android.os.StatFs
import com.revbackup.core.archive.RevArchiveEngine
import com.revbackup.core.crypto.RevPasswordKeyring
import com.revbackup.core.crypto.RevRecoveryKit
import com.revbackup.core.crypto.RevSealedMetadata
import com.revbackup.core.crypto.RevVaultCrypto
import com.revbackup.core.daemon.RevDaemonClient
import com.revbackup.core.installer.LocalPackageInstaller
import com.revbackup.core.model.AppEngineConfig
import com.revbackup.core.model.AppEntry
import com.revbackup.core.model.BackupItemType
import com.revbackup.core.model.BackupMode
import com.revbackup.core.model.BackupRecord
import com.revbackup.core.model.BackupRequest
import com.revbackup.core.model.OperationRunStatus
import com.revbackup.core.model.PartOutcome
import com.revbackup.core.model.PartOutcomeStatus
import com.revbackup.core.privilege.PrivilegeMode
import com.revbackup.core.privilege.PrivilegeProvider
import com.revbackup.core.privilege.RevPathResolver
import com.revbackup.core.privilege.RootPrivilegeProvider
import com.revbackup.core.privilege.RootShell
import com.revbackup.core.privilege.ShizukuPrivilegeProvider
import com.revbackup.core.security.RevSecurityGuards
import com.revbackup.core.store.*
import com.revbackup.core.system.RevSystemManager
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.InputStream
import java.security.DigestInputStream
import java.security.MessageDigest
import java.util.zip.ZipInputStream
import javax.crypto.AEADBadTagException
import com.revbackup.core.engine.common.RevPrivilegedAppEngine
import com.revbackup.core.engine.common.StageTimer
import com.revbackup.core.engine.vault.RevVaultStore


internal suspend fun RevPrivilegedAppEngine.finalizePrivilegedExternalMetaAndCommit(
    app: AppEntry,
    request: BackupRequest,
    backend: com.revbackup.core.privilege.DaemonBackend,
    systemManager: RevSystemManager?,
    cfg: AppEngineConfig,
    effectivePass: String,
    encryptData: Boolean,
    excludeCache: Boolean,
    includeGlobs: List<String>,
    excludeGlobs: List<String>,
    needStrictSpaceEstimate: Boolean,
    partLimits: com.revbackup.core.model.PerPartSizeLimits,
    scopeDir: File,
    backupDir: File,
    baseRecord: BackupRecord,
    existingUnified: UnifiedManifest?,
    rawManifest: JSONObject,
    partsList: MutableList<UnifiedBackupPart>,
    itemsMeta: JSONArray,
    existingTypes: MutableSet<String>,
    recordPart: (UnifiedBackupPart) -> Unit,
    totalSizeRef: LongArray,
    timer: StageTimer,
    onFinalized: () -> Unit,
    onProgress: (percent: Int, phase: String, item: String) -> Unit
): BackupRecord {
    // Capture Android/data, Android/obb, and Android/media via Shizuku or Root
    val extRoot = Environment.getExternalStorageDirectory()?.absolutePath ?: "/sdcard"
    for ((itemType, subDir) in listOf(
        BackupItemType.EXTERNAL to "$extRoot/Android/data/${app.packageName}",
        BackupItemType.OBB to "$extRoot/Android/obb/${app.packageName}",
        BackupItemType.MEDIA to "$extRoot/Android/media/${app.packageName}"
    )) {
        if (itemType in request.items && itemType.apiKey !in existingTypes) {
            val t0 = System.currentTimeMillis()
            val extExt = RevArchiveEngine.archiveExtensionForCodec(request.compression.apiKey, encryptData)
            val extArchiveName = "${itemType.apiKey}.$extExt"
            val extArchiveFile = File(backupDir, extArchiveName)
            val resolvedSubDir = RevPathResolver.resolvePrivilegedPath(
                rawPath = subDir,
                userId = request.userId,
                isRooted = (backend == com.revbackup.core.privilege.DaemonBackend.ROOT)
            )
            val partLimitMb = partLimits.limitMbForPart(itemType.apiKey)
            val estExtBytes = if (partLimitMb > 0 || needStrictSpaceEstimate) {
                RevDaemonClient.measurePathBytes(context, backend, resolvedSubDir)
            } else 0L
            if (partLimitMb > 0 && estExtBytes > partLimitMb.toLong() * 1024L * 1024L) {
                recordPart(
                    UnifiedBackupPart(
                        partId = itemType.apiKey,
                        status = PartStatus.SKIPPED,
                        errorCode = "ERR_PART_SIZE_LIMIT",
                        errorMessage = "Skipped: ${itemType.apiKey} (${RevVaultStore.formatBytes(estExtBytes)}) exceeds ${partLimitMb} MiB limit",
                        durationMs = System.currentTimeMillis() - t0,
                        sourcePath = subDir
                    )
                )
                continue
            }
            val extSpace = if (estExtBytes > 0L) store.checkFreeSpaceBytes(estExtBytes) else Result.success(0L)
            if (extSpace.isFailure) {
                recordPart(
                    UnifiedBackupPart(
                        partId = itemType.apiKey,
                        status = PartStatus.FAILED,
                        errorCode = "ERR_LOW_SPACE",
                        errorMessage = extSpace.exceptionOrNull()?.message ?: "ERR_LOW_SPACE",
                        durationMs = System.currentTimeMillis() - t0,
                        sourcePath = subDir
                    )
                )
                continue
            }
            val extRes = RevDaemonClient.backupAppDataTree(
                context = context,
                backend = backend,
                packageName = app.packageName,
                sourceDataDir = resolvedSubDir,
                sourceDeDataDir = "",
                outArchivePath = extArchiveFile.absolutePath,
                excludeCache = excludeCache,
                passphrase = if (encryptData) effectivePass else "",
                includeGlobs = includeGlobs,
                excludeGlobs = excludeGlobs,
                codecSpec = request.compression.apiKey
            )
            val dt = System.currentTimeMillis() - t0
            val extArchiveSize = extRes.optLong("archiveSize", -1L).let {
                if (it > 0L) it else if (extArchiveFile.exists()) extArchiveFile.length() else 0L
            }
            timer.record("ext_${itemType.apiKey}_pack", dt, extRes.optLong("bytes", extArchiveSize))
            if (extRes.optBoolean("ok", false) && !extRes.optBoolean("empty", false) && extArchiveSize > 0L) {
                totalSizeRef[0] += extArchiveSize
                val extSha = extRes.optString("sha256", "").ifBlank {
                    if (extArchiveFile.exists()) sha256OfFile(extArchiveFile) else ""
                }
                recordPart(
                    UnifiedBackupPart(
                        partId = itemType.apiKey,
                        archiveFile = extArchiveName,
                        sha256 = extSha,
                        sizeBytes = extArchiveSize,
                        status = PartStatus.SUCCESS,
                        durationMs = dt,
                        sourcePath = subDir
                    )
                )
            } else {
                extArchiveFile.delete()
                // Missing external dir is SKIPPED rather than hard failure
                val code = extRes.optString("code", "")
                val status = if (code == "ERR_NOT_FOUND" || extRes.optString("message").contains("not found", true)) {
                    PartStatus.SKIPPED
                } else {
                    PartStatus.FAILED
                }
                recordPart(
                    UnifiedBackupPart(
                        partId = itemType.apiKey,
                        status = status,
                        errorCode = code.ifBlank { "ERR_EXT_SKIPPED" },
                        errorMessage = extRes.optString("message", "Directory unavailable"),
                        durationMs = dt,
                        sourcePath = subDir
                    )
                )
            }
        }
    }

    // Capture ART Dex Profiles (/data/misc/profiles/cur/<userId>/<pkg> & ref/<pkg>) for zero-JIT fast launch
    if (BackupItemType.PROFILES in request.items &&
        backend == com.revbackup.core.privilege.DaemonBackend.ROOT &&
        BackupItemType.PROFILES.apiKey !in existingTypes
    ) {
        val t0 = System.currentTimeMillis()
        val profExt = RevArchiveEngine.archiveExtensionForCodec(request.compression.apiKey, encryptData)
        val profArchiveName = "profiles.$profExt"
        val profArchiveFile = File(backupDir, profArchiveName)
        val profRes = RevDaemonClient.backupArtProfiles(
            context = context,
            backend = backend,
            packageName = app.packageName,
            userId = request.userId,
            outArchivePath = profArchiveFile.absolutePath,
            passphrase = if (encryptData) effectivePass else ""
        )
        val dt = System.currentTimeMillis() - t0
        val profSize = profRes.optLong("archiveSize", -1L).let {
            if (it > 0L) it else if (profArchiveFile.exists()) profArchiveFile.length() else 0L
        }
        timer.record("profiles_pack", dt, profSize)
        if (profRes.optBoolean("ok", false) && profSize > 0L) {
            totalSizeRef[0] += profSize
            val profSha = profRes.optString("sha256", "").ifBlank {
                if (profArchiveFile.exists()) sha256OfFile(profArchiveFile) else ""
            }
            recordPart(
                UnifiedBackupPart(
                    partId = BackupItemType.PROFILES.apiKey,
                    archiveFile = profArchiveName,
                    sha256 = profSha,
                    sizeBytes = profSize,
                    status = PartStatus.SUCCESS,
                    durationMs = dt,
                    sourcePath = "/data/misc/profiles/cur/${request.userId}/${app.packageName}"
                )
            )
        } else {
            runCatching { profArchiveFile.delete() }
            val isEmptyProf = profRes.optBoolean("empty", false) || profRes.optString("code") == "ERR_EMPTY"
            recordPart(
                UnifiedBackupPart(
                    partId = BackupItemType.PROFILES.apiKey,
                    status = if (isEmptyProf) PartStatus.SKIPPED else PartStatus.FAILED,
                    errorCode = profRes.optString("code", "ERR_PROFILES"),
                    errorMessage = profRes.optString("message", if (isEmptyProf) "No ART profile generated yet" else "ART profile backup failed"),
                    durationMs = dt
                )
            )
        }
    }

    // Record shared libraries metadata
    val sharedLibs = app.sharedLibs.ifEmpty {
        runCatching {
            val ai = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                store.env.packageManager.getApplicationInfo(
                    app.packageName,
                    PackageManager.ApplicationInfoFlags.of(PackageManager.GET_SHARED_LIBRARY_FILES.toLong())
                )
            } else {
                @Suppress("DEPRECATION")
                store.env.packageManager.getApplicationInfo(app.packageName, PackageManager.GET_SHARED_LIBRARY_FILES)
            }
            ai.sharedLibraryFiles?.toList().orEmpty()
        }.getOrDefault(emptyList())
    }

    var appopsCount = 0
    var hasNotifXml = false
    var hasAcc = false
    var hasNotifListener = false
    var hasSsaid = false

    val extraFields = JSONObject(rawManifest.toString())
    if (sharedLibs.isNotEmpty()) {
        extraFields.put("shared_libs", JSONArray(sharedLibs))
    }
    extraFields.put("keystore_fingerprint", currentKeystoreFingerprint())
    extraFields.put("app_enabled_state", if (app.isEnabled) 1 else 3)

    // Run root/Shizuku metadata queries in parallel so per-app overhead stays ~150ms instead of 2s+
    val metaPermsStartNs = System.nanoTime()
    coroutineScope {
        val permsDeferred = if (BackupItemType.PERMISSIONS in request.items) {
            async(Dispatchers.IO) {
                val t0 = System.currentTimeMillis()
                runCatching {
                    if (systemManager != null) {
                        val opsD = async { systemManager.captureAppOpsBundle(app.packageName, backend, request.userId) }
                        val batD = async { systemManager.captureBatteryWhitelist(app.packageName, backend) }
                        val notifD = async { systemManager.captureNotificationPolicy(app.packageName, backend) }
                        val notifXmlD = async {
                            if (backend == com.revbackup.core.privilege.DaemonBackend.ROOT) systemManager.captureNotificationPolicyXml(app.packageName) else null
                        }
                        val notifChanD = async {
                            if (backend == com.revbackup.core.privilege.DaemonBackend.SHIZUKU) {
                                systemManager.captureNotificationChannelState(app.packageName, request.userId, backend)
                            } else null
                        }
                        val localesD = async {
                            systemManager.captureAppLocales(app.packageName, request.userId, backend)
                        }
                        val accD = async {
                            systemManager.capturePackageComponentSetting(app.packageName, "enabled_accessibility_services", backend)
                        }
                        val nlD = async {
                            systemManager.capturePackageComponentSetting(app.packageName, "enabled_notification_listeners", backend)
                        }
                        val opsBundle = opsD.await()
                        val bat = batD.await()
                        val notif = notifD.await()
                        val xmlBlock = notifXmlD.await()
                        val notifChan = notifChanD.await()
                        val appLocales = localesD.await()
                        val accServices = accD.await()
                        val notifListeners = nlD.await()
                        val extraMeta = Triple(xmlBlock, notifChan, appLocales)
                        Triple(Triple(opsBundle, bat, notif), Triple(extraMeta, accServices, notifListeners), System.currentTimeMillis() - t0)
                    } else null
                }
            }
        } else null

        val ssaidDeferred = if (request.includeSsaid && backend == com.revbackup.core.privilege.DaemonBackend.ROOT && systemManager != null) {
            async(Dispatchers.IO) {
                val t0 = System.currentTimeMillis()
                runCatching { systemManager.capturePackageSsaid(app.packageName, request.userId) } to (System.currentTimeMillis() - t0)
            }
        } else null

        val netpolicyDeferred = if (request.includeNetpolicy && backend == com.revbackup.core.privilege.DaemonBackend.ROOT && systemManager != null) {
            async(Dispatchers.IO) {
                val t0 = System.currentTimeMillis()
                val uid = if (request.userId == 0) {
                    runCatching { store.env.packageManager.getApplicationInfo(app.packageName, 0).uid }.getOrDefault(-1)
                } else {
                    RevDaemonClient.queryPackageState(context, backend, app.packageName, request.userId).optInt("uid", -1)
                }
                runCatching { systemManager.captureNetpolicy(uid) } to (System.currentTimeMillis() - t0)
            }
        } else null

        val magiskDeferred = if ((request.includeMagiskDenyList || cfg.includeMagiskDenyList) &&
            backend == com.revbackup.core.privilege.DaemonBackend.ROOT && systemManager != null
        ) {
            async(Dispatchers.IO) {
                val t0 = System.currentTimeMillis()
                runCatching { systemManager.captureMagiskDenyList(app.packageName) } to (System.currentTimeMillis() - t0)
            }
        } else null

        permsDeferred?.await()?.onSuccess { bundle ->
            if (bundle != null) {
                val (opsBundle, bat, notif) = bundle.first
                val (ops, uidOps) = opsBundle
                val (extraMeta, accServices, notifListeners) = bundle.second
                val (xmlBlock, notifChan, appLocales) = extraMeta
                if (ops.length() > 0) {
                    extraFields.put("appops", ops)
                    appopsCount = ops.length()
                }
                if (uidOps.length() > 0) {
                    extraFields.put("appops_uid", uidOps)
                    appopsCount += uidOps.length()
                }
                extraFields.put("battery_whitelist", bat)
                notif?.let { extraFields.put("notification_allowed", it.optBoolean("allowed", true)) }
                xmlBlock?.let {
                    extraFields.put("notification_policy_xml", it)
                    hasNotifXml = true
                }
                notifChan?.let { ch ->
                    val bubbles = ch.optInt("bubbles", -1)
                    if (bubbles in 0..2) extraFields.put("notification_bubbles", bubbles)
                    val chArr = ch.optJSONArray("channels")
                    if (chArr != null && chArr.length() > 0) {
                        extraFields.put("notification_channels_summary", ch)
                    }
                }
                appLocales?.let { extraFields.put("app_locales", it) }
                if (accServices.isNotEmpty()) {
                    extraFields.put("accessibility_services", JSONArray(accServices))
                    hasAcc = true
                }
                if (notifListeners.isNotEmpty()) {
                    extraFields.put("notification_listeners", JSONArray(notifListeners))
                    hasNotifListener = true
                }
                recordPart(UnifiedBackupPart(partId = "permissions", status = PartStatus.SUCCESS, durationMs = bundle.third))
            } else {
                recordPart(UnifiedBackupPart(partId = "permissions", status = PartStatus.SKIPPED, errorCode = "ERR_UNAVAILABLE", errorMessage = "System manager unavailable for permissions backup"))
            }
        }?.onFailure { err ->
            if (err is CancellationException) throw err
            recordPart(UnifiedBackupPart(partId = "permissions", status = PartStatus.FAILED, errorCode = "ERR_PERMISSIONS", errorMessage = err.message ?: "Permissions capture failed"))
        }

        ssaidDeferred?.await()?.let { (res, dt) ->
            res.onSuccess { ssaid ->
                if (ssaid != null) {
                    extraFields.put("ssaid", ssaid)
                    hasSsaid = true
                    recordPart(UnifiedBackupPart("ssaid", status = PartStatus.SUCCESS, durationMs = dt))
                } else {
                    recordPart(UnifiedBackupPart("ssaid", status = PartStatus.SKIPPED, errorMessage = "No SSAID entry found", durationMs = dt))
                }
            }.onFailure { err ->
                if (err is CancellationException) throw err
                recordPart(UnifiedBackupPart("ssaid", status = PartStatus.FAILED, errorCode = "ERR_SSAID", errorMessage = err.message ?: "SSAID capture failed", durationMs = dt))
            }
        }

        netpolicyDeferred?.await()?.let { (res, dt) ->
            res.onSuccess { np ->
                if (np != null) {
                    extraFields.put("netpolicy", np)
                    recordPart(UnifiedBackupPart("netpolicy", status = PartStatus.SUCCESS, durationMs = dt))
                } else {
                    recordPart(UnifiedBackupPart("netpolicy", status = PartStatus.SKIPPED, errorMessage = "No netpolicy overrides", durationMs = dt))
                }
            }.onFailure { err ->
                if (err is CancellationException) throw err
                recordPart(UnifiedBackupPart("netpolicy", status = PartStatus.FAILED, errorCode = "ERR_NETPOLICY", errorMessage = err.message ?: "Netpolicy capture failed", durationMs = dt))
            }
        }

        magiskDeferred?.await()?.let { (res, dt) ->
            res.onFailure { err -> if (err is CancellationException) throw err }
            res.onSuccess { entries ->
                if (entries.isNotEmpty()) {
                    extraFields.put("magisk_denylist", JSONArray(entries))
                    recordPart(UnifiedBackupPart("magisk_denylist", status = PartStatus.SUCCESS, durationMs = dt))
                }
            }
        }
    }
    timer.record("meta_perms_parallel", (System.nanoTime() - metaPermsStartNs) / 1_000_000L)

    extraFields.put("engine", "revcore-daemon")
    extraFields.put("items", JSONArray(existingTypes.toList()))
    extraFields.put("items_meta", itemsMeta)

        val prevMeta = existingUnified?.appMeta
        val hasEncryptedPayload = existingUnified?.encrypted == true ||
            (encryptData && request.mode != BackupMode.MIRROR)
        val mergedBackupSpans = linkedMapOf<String, Long>().apply {
            partsList.forEach { put(it.partId, it.durationMs) }
            putAll(timer.toDurationMap())
        }
        val commitStartNs = System.nanoTime()
        val committed = unified.commitBackup(
            dir = backupDir,
            manifest = (existingUnified ?: UnifiedManifest(
                backupId = backupDir.name,
                ref = backupDir.absolutePath,
                kind = BackupKind.APP,
                scopeId = app.packageName,
                title = app.label,
                createdAt = baseRecord.createdAt,
                createdAtMs = System.currentTimeMillis()
            )).copy(
                mode = request.mode.apiKey,
                compression = RevArchiveEngine.resolveCodecName(request.compression.apiKey),
                encrypted = hasEncryptedPayload,
                verified = true,
                sizeBytes = totalSizeRef[0],
                parts = partsList,
                timingSpans = mergedBackupSpans,
                appMeta = (prevMeta ?: UnifiedAppMeta(app.packageName, app.versionName, app.versionCode)).copy(
                    sharedLibs = sharedLibs,
                    deviceRoot = if (backend == com.revbackup.core.privilege.DaemonBackend.ROOT) "Root (RevCore)" else "Shizuku (RevCore)",
                    appopsCount = appopsCount,
                    hasSsaid = hasSsaid,
                    hasNotificationPolicyXml = hasNotifXml,
                    hasAccessibilityService = hasAcc,
                    hasNotificationListener = hasNotifListener
                )
            ),
            passphrase = if (hasEncryptedPayload) effectivePass else "",
            extraRawFields = extraFields,
            finalizeCommit = true
        )
        timer.record("manifest_commit", (System.nanoTime() - commitStartNs) / 1_000_000L)
        onFinalized()

        RevRecoveryKit.writeRecoveryKit(
            targetDir = backupDir,
            packageName = app.packageName,
            compression = request.compression.apiKey,
            encrypted = hasEncryptedPayload
        )
        runCatching { File(scopeDir, ".scan_marker").writeText(System.currentTimeMillis().toString()) }

        onProgress(100, "verified", committed.succeededPartIds.joinToString("+"))
        val finalSpans = linkedMapOf<String, Long>().apply {
            putAll(mergedBackupSpans)
            putAll(timer.toDurationMap())
        }
        return committed.toBackupRecord().copy(timingSpans = finalSpans)
}
