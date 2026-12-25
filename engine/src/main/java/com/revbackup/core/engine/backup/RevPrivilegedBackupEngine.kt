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


internal suspend fun RevPrivilegedAppEngine.backupAppWithRevCoreImpl(
    app: AppEntry,
    request: BackupRequest,
    backend: com.revbackup.core.privilege.DaemonBackend,
    systemManager: RevSystemManager? = null,
    onProgress: (percent: Int, phase: String, item: String) -> Unit
): Result<BackupRecord> = withContext(Dispatchers.IO) {
    val skipReason = RevSecurityGuards.skipReasonForPackage(
        packageName = app.packageName,
        activeMode = privilegeModeForBackend(backend),
        selfPackage = context.packageName,
        shizukuBackendActive = backend == com.revbackup.core.privilege.DaemonBackend.SHIZUKU
    )
    if (skipReason != null) {
        return@withContext Result.failure(IllegalStateException("ERR_SKIPPED_PACKAGE: $skipReason"))
    }

    if (!request.dryRun && request.mode == BackupMode.FULL) {
        if (com.revbackup.core.sba.RevNativeBridge.isAvailable) {
            return@withContext com.revbackup.core.sba.SbaLiveEngine.backupAppPrivilegedSba(
                store = store,
                app = app,
                request = request,
                backend = backend,
                onProgress = onProgress
            )
        } else {
            com.revbackup.core.sba.SbaLayoutManager.logNativeFallbackOnce {
                android.util.Log.w("RevBackup", it)
            }
        }
    }

    val cfg = store.readConfig()
    val includeGlobs = request.includeGlobs.ifEmpty { cfg.appIncludeGlobs[app.packageName].orEmpty() }
    val excludeGlobs = request.excludeGlobs.ifEmpty { cfg.appExcludeGlobs[app.packageName].orEmpty() }
    val excludeCache = !(request.backupCacheOverride ?: cfg.includeCache)
    val maxSizeMb = if (request.maxSizeMb > 0) request.maxSizeMb else (cfg.appMaxSizeMb[app.packageName] ?: 0)
    val partLimits = request.perPartSizeLimits ?: cfg.perPartSizeLimits
    val effectivePass = request.passphrase.ifBlank {
        store.resolvePassphraseForBackup(app.packageName, encryptionRequested = request.encryptApk || request.encryptData)
    }
    val encryptData = request.encryptData && effectivePass.isNotBlank()

    var skipDataForLimit = false
    var preMeasuredCeBytes = -1L
    var preMeasuredDeBytes = -1L
    val needStrictSpaceEstimate = !cfg.skipSpaceChecks && cfg.spacePreflight
    val isDaemonRoot = RevDaemonClient.isDaemonRootUid(context, backend)

    val timer = StageTimer()
    if (isDaemonRoot &&
        (BackupItemType.DATA in request.items || BackupItemType.DATA_DE in request.items)
    ) {
        val dataLimitMb = partLimits.dataMb
        if (maxSizeMb > 0 || dataLimitMb > 0) {
            val cePath = if (BackupItemType.DATA in request.items) "/data/user/${request.userId}/${app.packageName}" else ""
            val dePath = if (BackupItemType.DATA_DE in request.items) "/data/user_de/${request.userId}/${app.packageName}" else ""
            timer.measure("size_measure") {
                preMeasuredCeBytes = if (cePath.isNotBlank()) RevDaemonClient.measurePathBytes(context, backend, cePath) else 0L
                preMeasuredDeBytes = if (dePath.isNotBlank()) RevDaemonClient.measurePathBytes(context, backend, dePath) else 0L
            }
            val dataBytes = preMeasuredCeBytes + preMeasuredDeBytes
            val estBytes = app.apkSizeBytes + dataBytes
            if (maxSizeMb > 0 && estBytes > maxSizeMb.toLong() * 1024L * 1024L) {
                return@withContext Result.failure(
                    IllegalStateException("ERR_SIZE_LIMIT: ${app.packageName} exceeds max size limit (${RevVaultStore.formatBytes(estBytes)} > $maxSizeMb MiB)")
                )
            }
            if (dataLimitMb > 0 && dataBytes > dataLimitMb.toLong() * 1024L * 1024L) {
                skipDataForLimit = true
            }
        }
    }

    val scopeDir = unified.scopeRoot(BackupKind.APP, app.packageName)

    if (request.dryRun) {
        val baseDry = appEngine.backupAppApk(app, request, onProgress).getOrElse { return@withContext Result.failure(it) }
        if (request.mode == BackupMode.SNAPSHOT && backend == com.revbackup.core.privilege.DaemonBackend.ROOT && BackupItemType.DATA in request.items) {
            val repoDir = File(store.backupsRoot, ".snapshot_repos/${app.packageName}")
            val snapDry = RevDaemonClient.createDaemonSnapshot(
                context = context,
                backend = backend,
                sourceDir = "/data/user/${request.userId}/${app.packageName}",
                repoDir = repoDir.absolutePath,
                excludeCache = excludeCache,
                includeGlobs = includeGlobs,
                excludeGlobs = excludeGlobs,
                passphrase = if (encryptData) effectivePass else "",
                dryRun = true
            )
            val note = "Dry run snapshot: ${snapDry.optInt("filesProcessed")} files (${snapDry.optInt("reusedChunks")} reused chunks)"
            return@withContext Result.success(baseDry.copy(mode = "dry-run", note = note))
        }
        if (request.mode == BackupMode.MIRROR && backend == com.revbackup.core.privilege.DaemonBackend.ROOT && BackupItemType.DATA in request.items) {
            val prevMirrorDir = scopeDir.listFiles()
                ?.filter { it.isDirectory && !it.name.startsWith(".") }
                ?.sortedByDescending { it.name }
                ?.firstNotNullOfOrNull { d -> File(d, "mirror_data/ce").takeIf { it.isDirectory } }
                ?: File(scopeDir, "mirror_latest/ce")
            val mirDry = RevDaemonClient.syncDaemonMirror(
                context = context,
                backend = backend,
                sourceDir = "/data/user/${request.userId}/${app.packageName}",
                mirrorDir = prevMirrorDir.absolutePath,
                excludeCache = excludeCache,
                includeGlobs = includeGlobs,
                excludeGlobs = excludeGlobs,
                deleteExtraneous = true,
                dryRun = true
            )
            val note = "Dry run mirror: ${mirDry.optInt("copiedFiles")} to sync, ${mirDry.optInt("skippedUnchanged")} unchanged, ${mirDry.optInt("deletedFiles")} prune"
            return@withContext Result.success(baseDry.copy(mode = "dry-run", note = note))
        }
        return@withContext Result.success(baseDry)
    }

    val privilegeProvider: PrivilegeProvider =
        if (backend == com.revbackup.core.privilege.DaemonBackend.ROOT) RootPrivilegeProvider(context)
        else ShizukuPrivilegeProvider(context)

    val apkStageStartNs = System.nanoTime()
    val baseResult = appEngine.backupAppApk(
        app = app,
        request = request,
        sealMetadata = false,
        skipExternalParts = true,
        privilegeProvider = privilegeProvider,
        finalizeCommit = false
    ) { pct, phase, item ->
        onProgress((pct * 45) / 100, phase, item)
    }
    val baseRecord = baseResult.getOrElse { return@withContext Result.failure(it) }
    timer.record("apk_stage", (System.nanoTime() - apkStageStartNs) / 1_000_000L, baseRecord.sizeBytes)

    var finalized = false
    try {
        val res = runCatching {
            val backupDir = File(baseRecord.ref)
            val existingUnified = unified.inspectBackup(baseRecord.ref, effectivePass, includePending = true)
            val manifestFile = File(backupDir, "manifest.json")
            val candidatePasses = store.resolveCandidatePasswords(app.packageName, effectivePass)
            val rawManifest = com.revbackup.core.crypto.RevSealedMetadata
                .readJsonFileOrNull(manifestFile, candidatePasses)?.json ?: JSONObject()
            val partsList = (existingUnified?.parts ?: emptyList()).toMutableList()
            val itemsMeta = rawManifest.optJSONArray("items_meta") ?: JSONArray()
            val existingTypes = partsList.filter { it.status == PartStatus.SUCCESS }.map { it.partId }.toMutableSet()

            fun recordPart(part: UnifiedBackupPart) {
                partsList.removeAll { it.partId == part.partId }
                partsList.add(part)
                if (part.status == PartStatus.SUCCESS) {
                    existingTypes.add(part.partId)
                    itemsMeta.put(JSONObject().apply {
                        put("type", part.partId)
                        put("part_id", part.partId)
                        put("archive", part.archiveFile)
                        put("sha256", part.sha256)
                        put("size", part.sizeBytes)
                        put("status", part.status.wireName)
                        if (part.sourcePath.isNotBlank()) put("source_path", part.sourcePath)
                        if (part.snapshotId.isNotBlank()) put("snapshot_id", part.snapshotId)
                        if (part.snapshotRepo.isNotBlank()) put("snapshot_repo", part.snapshotRepo)
                        if (part.mirrorDir.isNotBlank()) put("mirror_dir", part.mirrorDir)
                        put("daemon", when {
                            part.snapshotId.isNotBlank() -> "revcore-snapshot"
                            part.mirrorDir.isNotBlank() -> "revcore-mirror"
                            else -> "revcore"
                        })
                    })
                }
            }

            // Reuse BackupPlanner to record explicit SKIPPED/ERR_UNAVAILABLE outcomes for parts unsupported in this mode (e.g. Shizuku + DATA/DATA_DE/PROFILES/SSAID)
            val requestedWithExtras = buildSet {
                addAll(request.items)
                if (request.includeSsaid) add(BackupItemType.SSAID)
            }
            val backupPlan = BackupPlanner.planAppBackup(app, requestedWithExtras, privilegeProvider)
            for (planned in backupPlan.parts) {
                if (planned.status == PlanPartStatus.UNAVAILABLE_MODE) {
                    recordPart(
                        UnifiedBackupPart(
                            partId = planned.itemType.apiKey,
                            status = PartStatus.SKIPPED,
                            errorCode = "ERR_UNAVAILABLE",
                            errorMessage = planned.reason
                        )
                    )
                }
            }
            if (request.includeNetpolicy && backend != com.revbackup.core.privilege.DaemonBackend.ROOT) {
                recordPart(
                    UnifiedBackupPart(
                        partId = "netpolicy",
                        status = PartStatus.SKIPPED,
                        errorCode = "ERR_UNAVAILABLE",
                        errorMessage = "Capturing or restoring network policy requires Root."
                    )
                )
            }

            val totalSizeRef = longArrayOf(baseRecord.sizeBytes)
            val wantsPrivateData = (BackupItemType.DATA in request.items || BackupItemType.DATA_DE in request.items) &&
                backend == com.revbackup.core.privilege.DaemonBackend.ROOT

        if (wantsPrivateData && skipDataForLimit) {
            if (BackupItemType.DATA in request.items) {
                recordPart(UnifiedBackupPart("data", status = PartStatus.SKIPPED, errorCode = "ERR_PART_SIZE_LIMIT", errorMessage = "Skipped: app data exceeds ${partLimits.dataMb} MiB limit"))
            }
            if (BackupItemType.DATA_DE in request.items) {
                recordPart(UnifiedBackupPart("data_de", status = PartStatus.SKIPPED, errorCode = "ERR_PART_SIZE_LIMIT", errorMessage = "Skipped: DE data exceeds ${partLimits.dataMb} MiB limit"))
            }
        } else if (wantsPrivateData) {
            // Live non-disruptive backup: SQLite WAL/journal consistency is preserved
            // without killing active apps, VPN tunnels, or background sessions during backup.
            onProgress(60, "archiving-data", app.packageName)
            val cePath = if (BackupItemType.DATA in request.items) "/data/user/${request.userId}/${app.packageName}" else ""
            val dePath = if (BackupItemType.DATA_DE in request.items) "/data/user_de/${request.userId}/${app.packageName}" else ""

            val ceBytesEst = when {
                cePath.isBlank() -> 0L
                preMeasuredCeBytes >= 0L -> preMeasuredCeBytes
                needStrictSpaceEstimate -> RevDaemonClient.measurePathBytes(context, backend, cePath)
                else -> 0L
            }
            val deBytesEst = when {
                dePath.isBlank() -> 0L
                preMeasuredDeBytes >= 0L -> preMeasuredDeBytes
                needStrictSpaceEstimate -> RevDaemonClient.measurePathBytes(context, backend, dePath)
                else -> 0L
            }

            when (request.mode) {
                BackupMode.SNAPSHOT -> {
                    val repoDir = File(store.backupsRoot, ".snapshot_repos/${app.packageName}")
                    if (cePath.isNotBlank()) {
                        val t0 = System.currentTimeMillis()
                        val ceSpace = if (ceBytesEst > 0L) store.checkFreeSpaceBytes(ceBytesEst) else Result.success(0L)
                        if (ceSpace.isFailure) {
                            recordPart(
                                UnifiedBackupPart(
                                    partId = "data",
                                    status = PartStatus.FAILED,
                                    errorCode = "ERR_LOW_SPACE",
                                    errorMessage = ceSpace.exceptionOrNull()?.message ?: "ERR_LOW_SPACE",
                                    durationMs = System.currentTimeMillis() - t0,
                                    sourcePath = cePath
                                )
                            )
                        } else {
                            val snapRes = RevDaemonClient.createDaemonSnapshot(
                                context = context,
                                backend = backend,
                                sourceDir = cePath,
                                repoDir = repoDir.absolutePath,
                                excludeCache = excludeCache,
                                includeGlobs = includeGlobs,
                                excludeGlobs = excludeGlobs,
                                passphrase = if (encryptData) effectivePass else "",
                                dryRun = false
                            ) { pct, _, item, _, _ ->
                                onProgress(62 + (pct * 18) / 100, "snapshot-ce", item)
                            }
                            val dt = System.currentTimeMillis() - t0
                            if (snapRes.optBoolean("ok", false)) {
                                val bytes = snapRes.optLong("bytes", 0L)
                                totalSizeRef[0] += bytes
                                recordPart(
                                    UnifiedBackupPart(
                                        partId = "data",
                                        sizeBytes = bytes,
                                        status = PartStatus.SUCCESS,
                                        durationMs = dt,
                                        snapshotId = snapRes.optString("snapshotId"),
                                        snapshotRepo = repoDir.absolutePath,
                                        sourcePath = cePath
                                    )
                                )
                            } else {
                                recordPart(
                                    UnifiedBackupPart(
                                        partId = "data",
                                        status = PartStatus.FAILED,
                                        errorCode = snapRes.optString("code", "ERR_SNAPSHOT_CE"),
                                        errorMessage = snapRes.optString("message", "Snapshot CE backup failed"),
                                        durationMs = dt,
                                        sourcePath = cePath
                                    )
                                )
                            }
                        }
                    }
                    if (dePath.isNotBlank()) {
                        val t0 = System.currentTimeMillis()
                        val deSpace = if (deBytesEst > 0L) store.checkFreeSpaceBytes(deBytesEst) else Result.success(0L)
                        if (deSpace.isFailure) {
                            recordPart(
                                UnifiedBackupPart(
                                    partId = "data_de",
                                    status = PartStatus.FAILED,
                                    errorCode = "ERR_LOW_SPACE",
                                    errorMessage = deSpace.exceptionOrNull()?.message ?: "ERR_LOW_SPACE",
                                    durationMs = System.currentTimeMillis() - t0,
                                    sourcePath = dePath
                                )
                            )
                        } else {
                            val deRepoDir = File(store.backupsRoot, ".snapshot_repos/${app.packageName}_de")
                            val deSnap = RevDaemonClient.createDaemonSnapshot(
                                context = context,
                                backend = backend,
                                sourceDir = dePath,
                                repoDir = deRepoDir.absolutePath,
                                excludeCache = excludeCache,
                                includeGlobs = includeGlobs,
                                excludeGlobs = excludeGlobs,
                                passphrase = if (encryptData) effectivePass else "",
                                dryRun = false
                            )
                            val dt = System.currentTimeMillis() - t0
                            if (deSnap.optBoolean("ok", false)) {
                                val bytes = deSnap.optLong("bytes", 0L)
                                totalSizeRef[0] += bytes
                                recordPart(
                                    UnifiedBackupPart(
                                        partId = "data_de",
                                        sizeBytes = bytes,
                                        status = PartStatus.SUCCESS,
                                        durationMs = dt,
                                        snapshotId = deSnap.optString("snapshotId"),
                                        snapshotRepo = deRepoDir.absolutePath,
                                        sourcePath = dePath
                                    )
                                )
                            } else {
                                recordPart(
                                    UnifiedBackupPart(
                                        partId = "data_de",
                                        status = PartStatus.FAILED,
                                        errorCode = deSnap.optString("code", "ERR_SNAPSHOT_DE"),
                                        errorMessage = deSnap.optString("message", "Snapshot DE backup failed"),
                                        durationMs = dt,
                                        sourcePath = dePath
                                    )
                                )
                            }
                        }
                    }
                }

                BackupMode.MIRROR -> {
                    if (request.encryptData) {
                        store.logTask(
                            level = "WARN",
                            category = "mirror",
                            tag = "AppBackupTask",
                            message = "${app.packageName}: Mirror mode stores 1:1 file trees without container encryption; use Full or Snapshot mode for encrypted app data."
                        )
                    }
                    val mirrorRoot = File(backupDir, "mirror_data").apply { mkdirs() }
                    if (cePath.isNotBlank()) {
                        val t0 = System.currentTimeMillis()
                        val ceSpace = if (ceBytesEst > 0L) store.checkFreeSpaceBytes(ceBytesEst) else Result.success(0L)
                        if (ceSpace.isFailure) {
                            recordPart(
                                UnifiedBackupPart(
                                    partId = "data",
                                    status = PartStatus.FAILED,
                                    errorCode = "ERR_LOW_SPACE",
                                    errorMessage = ceSpace.exceptionOrNull()?.message ?: "ERR_LOW_SPACE",
                                    durationMs = System.currentTimeMillis() - t0,
                                    sourcePath = cePath
                                )
                            )
                        } else {
                            val ceMirror = File(mirrorRoot, "ce")
                            val res = RevDaemonClient.syncDaemonMirror(
                                context = context,
                                backend = backend,
                                sourceDir = cePath,
                                mirrorDir = ceMirror.absolutePath,
                                excludeCache = excludeCache,
                                includeGlobs = includeGlobs,
                                excludeGlobs = excludeGlobs,
                                deleteExtraneous = true,
                                dryRun = false,
                                restoreSelinux = false
                            )
                            val dt = System.currentTimeMillis() - t0
                            if (res.optBoolean("ok", false)) {
                                val mirBytes = store.calculateDirectorySize(ceMirror)
                                totalSizeRef[0] += mirBytes
                                recordPart(
                                    UnifiedBackupPart(
                                        partId = "data",
                                        sizeBytes = mirBytes,
                                        status = PartStatus.SUCCESS,
                                        durationMs = dt,
                                        mirrorDir = ceMirror.absolutePath,
                                        sourcePath = cePath
                                    )
                                )
                            } else {
                                recordPart(
                                    UnifiedBackupPart(
                                        partId = "data",
                                        status = PartStatus.FAILED,
                                        errorCode = res.optString("code", "ERR_MIRROR_CE"),
                                        errorMessage = res.optString("message", "Mirror CE sync failed"),
                                        durationMs = dt,
                                        sourcePath = cePath
                                    )
                                )
                            }
                        }
                    }
                    if (dePath.isNotBlank()) {
                        val t0 = System.currentTimeMillis()
                        val deSpace = if (deBytesEst > 0L) store.checkFreeSpaceBytes(deBytesEst) else Result.success(0L)
                        if (deSpace.isFailure) {
                            recordPart(
                                UnifiedBackupPart(
                                    partId = "data_de",
                                    status = PartStatus.FAILED,
                                    errorCode = "ERR_LOW_SPACE",
                                    errorMessage = deSpace.exceptionOrNull()?.message ?: "ERR_LOW_SPACE",
                                    durationMs = System.currentTimeMillis() - t0,
                                    sourcePath = dePath
                                )
                            )
                        } else {
                            val deMirror = File(mirrorRoot, "de")
                            val res = RevDaemonClient.syncDaemonMirror(
                                context = context,
                                backend = backend,
                                sourceDir = dePath,
                                mirrorDir = deMirror.absolutePath,
                                excludeCache = excludeCache,
                                includeGlobs = includeGlobs,
                                excludeGlobs = excludeGlobs,
                                deleteExtraneous = true,
                                dryRun = false,
                                restoreSelinux = false
                            )
                            val dt = System.currentTimeMillis() - t0
                            if (res.optBoolean("ok", false)) {
                                val mirBytes = store.calculateDirectorySize(deMirror)
                                totalSizeRef[0] += mirBytes
                                recordPart(
                                    UnifiedBackupPart(
                                        partId = "data_de",
                                        sizeBytes = mirBytes,
                                        status = PartStatus.SUCCESS,
                                        durationMs = dt,
                                        mirrorDir = deMirror.absolutePath,
                                        sourcePath = dePath
                                    )
                                )
                            } else {
                                recordPart(
                                    UnifiedBackupPart(
                                        partId = "data_de",
                                        status = PartStatus.FAILED,
                                        errorCode = res.optString("code", "ERR_MIRROR_DE"),
                                        errorMessage = res.optString("message", "Mirror DE sync failed"),
                                        durationMs = dt,
                                        sourcePath = dePath
                                    )
                                )
                            }
                        }
                    }
                }

                BackupMode.FULL -> {
                    val t0 = System.currentTimeMillis()
                    val totalDataEst = ceBytesEst + deBytesEst
                    val combinedSpace = if (totalDataEst > 0L) store.checkFreeSpaceBytes(totalDataEst) else Result.success(0L)
                    var effectiveCePath = cePath
                    var effectiveDePath = dePath
                    if (combinedSpace.isFailure) {
                        val errMsg = combinedSpace.exceptionOrNull()?.message ?: "ERR_LOW_SPACE: Low free space"
                        val dt = System.currentTimeMillis() - t0
                        val ceAloneFits = cePath.isNotBlank() && dePath.isNotBlank() &&
                            (ceBytesEst <= 0L || store.checkFreeSpaceBytes(ceBytesEst).isSuccess)
                        val deAloneFits = cePath.isNotBlank() && dePath.isNotBlank() && !ceAloneFits &&
                            (deBytesEst <= 0L || store.checkFreeSpaceBytes(deBytesEst).isSuccess)
                        if (ceAloneFits) {
                            effectiveDePath = ""
                            recordPart(UnifiedBackupPart("data_de", status = PartStatus.FAILED, errorCode = "ERR_LOW_SPACE", errorMessage = errMsg, durationMs = dt, sourcePath = dePath))
                        } else if (deAloneFits) {
                            effectiveCePath = ""
                            recordPart(UnifiedBackupPart("data", status = PartStatus.FAILED, errorCode = "ERR_LOW_SPACE", errorMessage = errMsg, durationMs = dt, sourcePath = cePath))
                        } else {
                            effectiveCePath = ""
                            effectiveDePath = ""
                            if (BackupItemType.DATA in request.items) {
                                recordPart(UnifiedBackupPart("data", status = PartStatus.FAILED, errorCode = "ERR_LOW_SPACE", errorMessage = errMsg, durationMs = dt, sourcePath = cePath))
                            }
                            if (BackupItemType.DATA_DE in request.items) {
                                recordPart(UnifiedBackupPart("data_de", status = PartStatus.FAILED, errorCode = "ERR_LOW_SPACE", errorMessage = errMsg, durationMs = dt, sourcePath = dePath))
                            }
                        }
                    }
                    if (effectiveCePath.isNotBlank() || effectiveDePath.isNotBlank()) {
                    val dataExt = RevArchiveEngine.archiveExtensionForCodec(request.compression.apiKey, encryptData)
                    val dataArchiveName = "data.$dataExt"
                    val dataArchiveFile = File(backupDir, dataArchiveName)

                    val daemonRes = RevDaemonClient.backupAppDataTree(
                        context = context,
                        backend = backend,
                        packageName = app.packageName,
                        sourceDataDir = effectiveCePath,
                        sourceDeDataDir = effectiveDePath,
                        outArchivePath = dataArchiveFile.absolutePath,
                        excludeCache = excludeCache,
                        passphrase = if (encryptData) effectivePass else "",
                        includeGlobs = includeGlobs,
                        excludeGlobs = excludeGlobs,
                        codecSpec = request.compression.apiKey
                    ) { pct, _, item, _, _ ->
                        onProgress(50 + (pct * 35) / 100, "archiving-data", item)
                    }
                    val dt = System.currentTimeMillis() - t0
                    val daemonArchiveSize = daemonRes.optLong("archiveSize", -1L).let {
                        if (it > 0L) it else if (dataArchiveFile.exists()) dataArchiveFile.length() else 0L
                    }
                    timer.record("data_pack", dt, daemonRes.optLong("bytes", daemonArchiveSize))
                    timer.mergeFromJson("data", daemonRes.optJSONObject("timings"))

                    if (daemonRes.optBoolean("ok", false) && daemonArchiveSize > 0L) {
                        val dataSize = daemonArchiveSize
                        totalSizeRef[0] += dataSize
                        val dataSha = daemonRes.optString("sha256", "").ifBlank {
                            if (dataArchiveFile.exists()) sha256OfFile(dataArchiveFile) else ""
                        }
                        if (effectiveCePath.isNotBlank() && "data" !in existingTypes) {
                            recordPart(
                                UnifiedBackupPart(
                                    partId = "data",
                                    archiveFile = dataArchiveName,
                                    sha256 = dataSha,
                                    sizeBytes = dataSize,
                                    status = PartStatus.SUCCESS,
                                    durationMs = dt,
                                    sourcePath = effectiveCePath
                                )
                            )
                        }
                        if (effectiveDePath.isNotBlank() && "data_de" !in existingTypes) {
                            recordPart(
                                UnifiedBackupPart(
                                    partId = "data_de",
                                    archiveFile = dataArchiveName,
                                    sha256 = dataSha,
                                    sizeBytes = dataSize,
                                    status = PartStatus.SUCCESS,
                                    durationMs = dt,
                                    sourcePath = effectiveDePath
                                )
                            )
                        }
                    } else {
                        runCatching { dataArchiveFile.delete() }
                        val errCode = daemonRes.optString("code", "ERR_DATA_ARCHIVE")
                        val isEmptyData = daemonRes.optBoolean("empty", false) || errCode == "ERR_NOT_FOUND"
                        val partStatus = if (isEmptyData) PartStatus.SKIPPED else PartStatus.FAILED
                        val errMsg = if (isEmptyData) {
                            "No app data stored yet"
                        } else {
                            daemonRes.optString("message", "App data backup failed; APK-only backup kept")
                        }
                        if (effectiveCePath.isNotBlank()) {
                            recordPart(UnifiedBackupPart("data", status = partStatus, errorCode = errCode, errorMessage = errMsg, durationMs = dt, sourcePath = effectiveCePath))
                        }
                        if (effectiveDePath.isNotBlank()) {
                            recordPart(UnifiedBackupPart("data_de", status = partStatus, errorCode = errCode, errorMessage = errMsg, durationMs = dt, sourcePath = effectiveDePath))
                        }
                    }
                    }
                }
            }
        }

            finalizePrivilegedExternalMetaAndCommit(
                app = app,
                request = request,
                backend = backend,
                systemManager = systemManager,
                cfg = cfg,
                effectivePass = effectivePass,
                encryptData = encryptData,
                excludeCache = excludeCache,
                includeGlobs = includeGlobs,
                excludeGlobs = excludeGlobs,
                needStrictSpaceEstimate = needStrictSpaceEstimate,
                partLimits = partLimits,
                scopeDir = scopeDir,
                backupDir = backupDir,
                baseRecord = baseRecord,
                existingUnified = existingUnified,
                rawManifest = rawManifest,
                partsList = partsList,
                itemsMeta = itemsMeta,
                existingTypes = existingTypes,
                recordPart = ::recordPart,
                totalSizeRef = totalSizeRef,
                timer = timer,
                onFinalized = { finalized = true },
                onProgress = onProgress
            )
        }
        res.onFailure { if (it is CancellationException) throw it }
        res
    } finally {
        if (!finalized) {
            runCatching { File(baseRecord.ref).deleteRecursively() }
        }
    }
}
