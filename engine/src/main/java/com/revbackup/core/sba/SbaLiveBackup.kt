package com.revbackup.core.sba

import android.content.Context
import android.content.pm.ApplicationInfo
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.os.Build
import android.os.Environment
import android.os.StatFs
import com.revbackup.core.archive.RevPosixFs
import com.revbackup.core.daemon.RevDaemonClient
import com.revbackup.core.engine.common.RevPrivilegedAppEngine
import com.revbackup.core.engine.vault.RevVaultStore
import com.revbackup.core.engine.common.StageTimer
import com.revbackup.core.installer.LocalPackageInstaller
import com.revbackup.core.model.AppEngineConfig
import com.revbackup.core.model.AppEntry
import com.revbackup.core.model.BackupItemType
import com.revbackup.core.model.BackupRecord
import com.revbackup.core.model.BackupRequest
import com.revbackup.core.model.CompressionCodec
import com.revbackup.core.model.OperationRunStatus
import com.revbackup.core.model.PartOutcome
import com.revbackup.core.model.PartOutcomeStatus
import com.revbackup.core.privilege.PrivilegeMode
import com.revbackup.core.security.RevSecurityGuards
import com.revbackup.core.store.BackupKind
import com.revbackup.core.system.RevSystemManager
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.RandomAccessFile
import java.security.MessageDigest


internal suspend fun SbaLiveEngine.backupAppLocalSbaImpl(
        store: RevVaultStore,
        app: AppEntry,
        request: BackupRequest,
        onProgress: (percent: Int, phase: String, item: String) -> Unit
    ): Result<BackupRecord> = withContext(Dispatchers.IO) {
        val context = store.context
        val timer = StageTimer()
        var backupDir: File? = null
        try {
            coroutineContext.ensureActive()
            val skipReason = RevSecurityGuards.skipReasonForPackage(
                packageName = app.packageName,
                activeMode = PrivilegeMode.STANDARD,
                selfPackage = context.packageName
            )
            if (skipReason != null) error("ERR_SKIPPED_PACKAGE: $skipReason")

            val cfg = store.readConfig()
            val excludeCache = !(request.backupCacheOverride ?: cfg.includeCache)
            val maxSizeMb = if (request.maxSizeMb > 0) request.maxSizeMb else (cfg.appMaxSizeMb[app.packageName] ?: 0)
            val partLimits = request.perPartSizeLimits ?: cfg.perPartSizeLimits
            val nowMs = System.currentTimeMillis()
            val dir = SbaLayoutManager.allocateBackupDir(
                store.unifiedStore.kindRoot(BackupKind.APP, store.unifiedStore.userRoot(request.userId)),
                app.packageName,
                nowMs
            )
            backupDir = dir
            val zstdLevel = resolveZstdLevel(request.compression)
            val effectivePass = request.passphrase.ifBlank {
                store.resolvePassphraseForBackup(app.packageName, encryptionRequested = request.encryptApk || request.encryptData)
            }
            val apkPass = if (request.encryptApk && effectivePass.isNotBlank()) effectivePass else null
            val dataPass = if (request.encryptData && effectivePass.isNotBlank()) effectivePass else null
            val parts = linkedMapOf<String, SbaPartMetadata>()
            val partOutcomes = mutableListOf<PartOutcome>()
            val wantsApk = BackupItemType.APK in request.items || request.items.isEmpty()

            // Record explicit outcomes for privileged-only items requested in Standard mode
            for (privItem in listOf(BackupItemType.DATA, BackupItemType.DATA_DE, BackupItemType.PERMISSIONS, BackupItemType.SSAID, BackupItemType.PROFILES)) {
                if (privItem in request.items) {
                    partOutcomes.add(
                        PartOutcome(
                            partId = privItem.apiKey,
                            label = privItem.label,
                            status = PartOutcomeStatus.SKIPPED,
                            errorCode = "ERR_PRIVILEGE_REQUIRED",
                            errorMessage = "${privItem.label} requires Root or Shizuku"
                        )
                    )
                }
            }

            if (wantsApk) {
                coroutineContext.ensureActive()
                val baseLen = app.sourceDir.takeIf { it.isNotBlank() }?.let { File(it).length() } ?: app.apkSizeBytes
                val splitsLen = app.splitSourceDirs.sumOf { File(it).takeIf(File::isFile)?.length() ?: 0L }
                val libsLen = resolveSharedLibApkFiles(context, app).sumOf { it.length() }
                val totalApkBytes = (baseLen + splitsLen + libsLen).coerceAtLeast(app.apkSizeBytes)
                if (maxSizeMb > 0 && totalApkBytes > maxSizeMb.toLong() * 1024L * 1024L) {
                    error("ERR_SIZE_LIMIT: ${app.packageName} exceeds max size limit (${RevVaultStore.formatBytes(totalApkBytes)} > $maxSizeMb MiB)")
                }
                checkPartSpace(store.backupsRoot, totalApkBytes, cfg, "APK").getOrThrow()
                onProgress(15, "packing-sba-apk", app.packageName)
                val t0 = System.currentTimeMillis()
                timer.measure("apk") {
                    writeApkParts(context, dir, app, zstdLevel, apkPass, nowMs, parts)
                }
                partOutcomes.add(
                    PartOutcome(
                        partId = "apk",
                        label = "APK",
                        status = PartOutcomeStatus.SUCCESS,
                        bytesProcessed = parts[SbaContainerFormat.PART_APP]?.backupSize ?: 0L,
                        durationMs = System.currentTimeMillis() - t0
                    )
                )
            }

            val extRoot = Environment.getExternalStorageDirectory()
            if (extRoot != null) {
                val extras = listOf(
                    Triple(BackupItemType.EXTERNAL, SbaContainerFormat.PART_EXTDAT, "Android/data/${app.packageName}"),
                    Triple(BackupItemType.OBB, SbaContainerFormat.PART_EXP, "Android/obb/${app.packageName}"),
                    Triple(BackupItemType.MEDIA, SbaContainerFormat.PART_MED, "Android/media/${app.packageName}")
                )
                for ((itemType, partCode, relSub) in extras) {
                    coroutineContext.ensureActive()
                    if (itemType !in request.items) continue
                    // Android 11+ restricts Android/data and Android/obb without Root or Shizuku
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R &&
                        (itemType == BackupItemType.EXTERNAL || itemType == BackupItemType.OBB)
                    ) {
                        partOutcomes.add(
                            PartOutcome(
                                partId = itemType.apiKey,
                                label = partCode.uppercase(),
                                status = PartOutcomeStatus.SKIPPED,
                                errorCode = "ERR_PRIVILEGE_REQUIRED",
                                errorMessage = "Android 11+ restricts ${relSub.substringBeforeLast('/')}; enable Root or Shizuku"
                            )
                        )
                        continue
                    }
                    val src = File(extRoot, relSub)
                    if (!SbaTarStream.hasReadableDirectoryEntries(src, excludeCache = excludeCache)) {
                        partOutcomes.add(
                            PartOutcome(
                                partId = itemType.apiKey,
                                label = partCode.uppercase(),
                                status = PartOutcomeStatus.SKIPPED
                            )
                        )
                        continue
                    }
                    val estBytes = estimateLocalTreeBytes(src, excludeCache)
                    val limitMb = partLimits.limitMbForPart(itemType.apiKey)
                    if (limitMb > 0 && estBytes > limitMb.toLong() * 1024L * 1024L) {
                        partOutcomes.add(
                            PartOutcome(
                                partId = itemType.apiKey,
                                label = partCode.uppercase(),
                                status = PartOutcomeStatus.SKIPPED,
                                errorCode = "ERR_SIZE_LIMIT",
                                errorMessage = "${partCode.uppercase()} (${RevVaultStore.formatBytes(estBytes)}) exceeds $limitMb MiB limit"
                            )
                        )
                        continue
                    }
                    val spaceRes = checkPartSpace(store.backupsRoot, estBytes, cfg, partCode.uppercase())
                    if (spaceRes.isFailure) {
                        partOutcomes.add(
                            PartOutcome(
                                partId = itemType.apiKey,
                                label = partCode.uppercase(),
                                status = PartOutcomeStatus.FAILED,
                                errorCode = "ERR_LOW_SPACE",
                                errorMessage = spaceRes.exceptionOrNull()?.message.orEmpty()
                            )
                        )
                        continue
                    }
                    onProgress(55, "packing-sba-$partCode", app.packageName)
                    val t0 = System.currentTimeMillis()
                    val outFile = File(dir, SbaContainerFormat.partFileName(app.packageName, partCode))
                    val metaJson = SbaContainerFormat.buildAppDataMetaJson(
                        packageName = app.packageName,
                        entries = listOf(partCode),
                        encrypted = !dataPass.isNullOrEmpty(),
                        compressionPreset = SbaContainerFormat.CompressionPreset.fromLevel(zstdLevel),
                        backupCache = !excludeCache,
                        versionCode = app.versionCode,
                        versionName = app.versionName
                    )
                    val (hdr, rawSize) = writeStreamingDirectoryContainer(
                        outFile = outFile,
                        entryName = partCode,
                        sourceDir = src,
                        excludeCache = excludeCache,
                        zstdLevel = zstdLevel,
                        passphrase = dataPass,
                        archiveMetaJson = metaJson
                    )
                    parts[partCode] = SbaPartMetadata(
                        backupDate = nowMs,
                        backupSize = outFile.length(),
                        sizeMirrored = rawSize,
                        requiredMinAppVersion = app.versionCode,
                        isEncrypted = hdr.isEncrypted,
                        encryptionMethod = hdr.encryptionMethod
                    )
                    partOutcomes.add(
                        PartOutcome(
                            partId = itemType.apiKey,
                            label = partCode.uppercase(),
                            status = PartOutcomeStatus.SUCCESS,
                            bytesProcessed = outFile.length(),
                            durationMs = System.currentTimeMillis() - t0
                        )
                    )
                }
            }

            val metadata = LocalMetadata(
                packageName = app.packageName,
                name = app.label,
                versionCode = app.versionCode,
                versionName = app.versionName,
                installerPackage = app.installerPackage.orEmpty(),
                userId = request.userId,
                appEnabledState = if (!app.isEnabled) 3 else 0,
                note = request.note,
                dateBackup = nowMs,
                dateBackupUpdated = nowMs,
                parts = parts
            )
            val metaPass = dataPass?.takeIf { it.isNotBlank() }
                ?: apkPass?.takeIf { it.isNotBlank() }
                ?: if (request.encryptApk || request.encryptData) effectivePass else ""
            SbaLayoutManager.writeMetadataAtomic(dir, metadata, passphrase = metaPass)
            if (!SbaLayoutManager.isValidBackupDir(dir)) {
                SbaLayoutManager.cleanupIfInvalid(dir)
                val firstErr = partOutcomes.firstOrNull { it.errorMessage.isNotBlank() }?.errorMessage
                error(firstErr ?: "ERR_EMPTY_BACKUP: No valid SBA part files produced for ${app.packageName}")
            }
            val manifest = SbaLayoutManager.toUnifiedManifest(metadata, dir, usedUserPassword = metaPass.isNotBlank())
            runCatching { store.indexRepository.upsertUnifiedBackup(manifest) }
            onProgress(100, "done", app.packageName)
            val anyFailed = partOutcomes.any { it.status == PartOutcomeStatus.FAILED }
            Result.success(
                manifest.toBackupRecord().copy(
                    runStatus = if (anyFailed) OperationRunStatus.COMPLETED_WITH_ISSUES else OperationRunStatus.SUCCESS,
                    partResults = partOutcomes,
                    timingSpans = timer.toDurationMap()
                )
            )
        } catch (ce: CancellationException) {
            backupDir?.let { SbaLayoutManager.cleanupIfInvalid(it) }
            throw ce
        } catch (t: Throwable) {
            backupDir?.let { SbaLayoutManager.cleanupIfInvalid(it) }
            Result.failure(t)
        }
    }

internal suspend fun SbaLiveEngine.backupAppPrivilegedSbaImpl(
        store: RevVaultStore,
        app: AppEntry,
        request: BackupRequest,
        backend: com.revbackup.core.privilege.DaemonBackend,
        onProgress: (percent: Int, phase: String, item: String) -> Unit
    ): Result<BackupRecord> = withContext(Dispatchers.IO) {
        val context = store.context
        val timer = StageTimer()
        var backupDir: File? = null
        try {
            coroutineContext.ensureActive()
            val isDaemonRoot = RevDaemonClient.isDaemonRootUid(context, backend)
            val skipReason = RevSecurityGuards.skipReasonForPackage(
                packageName = app.packageName,
                activeMode = if (isDaemonRoot) PrivilegeMode.ROOT else PrivilegeMode.SHIZUKU,
                selfPackage = context.packageName,
                shizukuBackendActive = backend == com.revbackup.core.privilege.DaemonBackend.SHIZUKU
            )
            if (skipReason != null) error("ERR_SKIPPED_PACKAGE: $skipReason")

            val cfg = store.readConfig()
            val excludeCache = !(request.backupCacheOverride ?: cfg.includeCache)
            val maxSizeMb = if (request.maxSizeMb > 0) request.maxSizeMb else (cfg.appMaxSizeMb[app.packageName] ?: 0)
            val partLimits = request.perPartSizeLimits ?: cfg.perPartSizeLimits
            val nowMs = System.currentTimeMillis()
            val dir = SbaLayoutManager.allocateBackupDir(
                store.unifiedStore.kindRoot(BackupKind.APP, store.unifiedStore.userRoot(request.userId)),
                app.packageName,
                nowMs
            )
            backupDir = dir
            val zstdLevel = resolveZstdLevel(request.compression)
            val effectivePass = request.passphrase.ifBlank {
                store.resolvePassphraseForBackup(app.packageName, encryptionRequested = request.encryptApk || request.encryptData)
            }
            val apkPass = if (request.encryptApk && effectivePass.isNotBlank()) effectivePass else null
            val dataPass = if (request.encryptData && effectivePass.isNotBlank()) effectivePass else ""
            val parts = linkedMapOf<String, SbaPartMetadata>()
            val partOutcomes = mutableListOf<PartOutcome>()
            val daemonPkgState = RevDaemonClient.queryPackageState(context, backend, app.packageName, request.userId)
            if (request.userId != 0 && daemonPkgState.optBoolean("ok", false) && !daemonPkgState.optBoolean("installed", false)) {
                error("ERR_PACKAGE_NOT_INSTALLED: ${app.packageName} is not installed in user ${request.userId}")
            }

            // 1. APK / Splits / Shared-library APKs (.libs) with SpaceChecker preflight
            if (BackupItemType.APK in request.items || request.items.isEmpty()) {
                coroutineContext.ensureActive()
                onProgress(15, "packing-sba-apk", app.packageName)
                val t0 = System.currentTimeMillis()
                try {
                    val baseLen = app.sourceDir.takeIf { it.isNotBlank() && File(it).isFile }?.let { File(it).length() }
                        ?: daemonPkgState.optLong("apkSize", app.apkSizeBytes)
                    val splitsLen = app.splitSourceDirs.sumOf { File(it).takeIf(File::isFile)?.length() ?: 0L }
                    val libsLen = resolveSharedLibApkFiles(context, app).sumOf { it.length() }
                    val totalApkBytes = (baseLen + splitsLen + libsLen).coerceAtLeast(1L)
                    if (maxSizeMb > 0 && totalApkBytes > maxSizeMb.toLong() * 1024L * 1024L) {
                        error("ERR_SIZE_LIMIT: ${app.packageName} APK exceeds max size limit (${RevVaultStore.formatBytes(totalApkBytes)} > $maxSizeMb MiB)")
                    }
                    checkPartSpace(store.backupsRoot, totalApkBytes, cfg, "APK").getOrThrow()
                    store.logTask("AppBackupTask", "Saving app (~${RevVaultStore.formatBytes(totalApkBytes)})")
                    timer.measure("apk") {
                        writeApkParts(context, dir, app, zstdLevel, apkPass, nowMs, parts, daemonPkgState)
                    }
                    store.logTask("AppBackupTask", "Apk saved")
                    partOutcomes.add(
                        PartOutcome(
                            partId = "apk",
                            label = "APK",
                            status = PartOutcomeStatus.SUCCESS,
                            bytesProcessed = parts[SbaContainerFormat.PART_APP]?.backupSize ?: 0L,
                            durationMs = System.currentTimeMillis() - t0
                        )
                    )
                } catch (ce: CancellationException) {
                    throw ce
                } catch (err: Throwable) {
                    partOutcomes.add(
                        PartOutcome(
                            partId = "apk",
                            label = "APK",
                            status = PartOutcomeStatus.FAILED,
                            durationMs = System.currentTimeMillis() - t0,
                            errorCode = if (err.message?.startsWith("ERR_") == true) err.message!!.substringBefore(":") else "ERR_APK_PACK",
                            errorMessage = err.message.orEmpty()
                        )
                    )
                }
            }

            // 2. CE ("data") + DE ("data_de") together in one `dat` archive via native fd-passing (Root / uid 0 only).
            // Swift Backup parity: selecting Data always backs up BOTH CE (/data/user) and DE (/data/user_de)
            // and force-stops the app first so SQLite WAL / SharedPreferences flush cleanly without torn reads.
            val wantsCeData = BackupItemType.DATA in request.items
            val wantsDeData = wantsCeData || BackupItemType.DATA_DE in request.items
            if (wantsCeData || wantsDeData) {
                coroutineContext.ensureActive()
                if (!isDaemonRoot) {
                    partOutcomes.add(
                        PartOutcome(
                            partId = "data",
                            label = "Data",
                            status = PartOutcomeStatus.SKIPPED,
                            errorCode = "ERR_ROOT_REQUIRED",
                            errorMessage = "Shizuku (ADB uid 2000) cannot read /data/data; Root is required"
                        )
                    )
                } else {
                    if (app.packageName != context.packageName && !RevSecurityGuards.isProtectedDaemonTarget(app.packageName)) {
                        runCatching {
                            RevDaemonClient.forceStop(context, backend, app.packageName, request.userId)
                        }
                    }
                    val datRoots = buildList {
                        if (wantsCeData) add(SbaContainerFormat.DAT_ENTRY_CE to "/data/user/${request.userId}/${app.packageName}")
                        if (wantsDeData) add(SbaContainerFormat.DAT_ENTRY_DE to "/data/user_de/${request.userId}/${app.packageName}")
                    }
                    val t0 = System.currentTimeMillis()
                    val dataBytesEst = timer.measure("dat_measure") {
                        datRoots.sumOf { (_, path) -> RevDaemonClient.measurePathBytes(context, backend, path).coerceAtLeast(0L) }
                    }
                    val dataLimitMb = partLimits.dataMb
                    val apkBytesSoFar = parts[SbaContainerFormat.PART_APP]?.backupSize ?: app.apkSizeBytes
                    if (maxSizeMb > 0 && (apkBytesSoFar + dataBytesEst) > maxSizeMb.toLong() * 1024L * 1024L) {
                        error("ERR_SIZE_LIMIT: ${app.packageName} exceeds max size limit (${RevVaultStore.formatBytes(apkBytesSoFar + dataBytesEst)} > $maxSizeMb MiB)")
                    }
                    if (dataLimitMb > 0 && dataBytesEst > dataLimitMb.toLong() * 1024L * 1024L) {
                        partOutcomes.add(
                            PartOutcome(
                                partId = "data",
                                label = "Data",
                                status = PartOutcomeStatus.SKIPPED,
                                durationMs = System.currentTimeMillis() - t0,
                                errorCode = "ERR_SIZE_LIMIT",
                                errorMessage = "Data (${RevVaultStore.formatBytes(dataBytesEst)}) exceeds $dataLimitMb MiB limit"
                            )
                        )
                    } else {
                        val spaceRes = checkPartSpace(store.backupsRoot, dataBytesEst, cfg, "Data")
                        if (spaceRes.isFailure) {
                            partOutcomes.add(
                                PartOutcome(
                                    partId = "data",
                                    label = "Data",
                                    status = PartOutcomeStatus.FAILED,
                                    durationMs = System.currentTimeMillis() - t0,
                                    errorCode = "ERR_LOW_SPACE",
                                    errorMessage = spaceRes.exceptionOrNull()?.message.orEmpty()
                                )
                            )
                        } else {
                            onProgress(40, "packing-sba-dat", app.packageName)
                            store.logTask("AppBackupTask", "Starting Data backup")
                            store.logTask("AppBackupTask", "Backing up Data (${RevVaultStore.formatBytes(dataBytesEst)}, v6)")
                            val datFile = File(dir, SbaContainerFormat.partFileName(app.packageName, SbaContainerFormat.PART_DAT))
                            val packRes = timer.measure("dat") {
                                SbaDaemonBridge.packTreesViaFd(
                                    context = context,
                                    backend = backend,
                                    sourceDirs = datRoots,
                                    outputArchiveFile = datFile,
                                    excludeCache = excludeCache,
                                    zstdLevel = zstdLevel,
                                    passphrase = dataPass,
                                    archiveMetaJson = SbaContainerFormat.buildAppDataMetaJson(
                                        packageName = app.packageName,
                                        entries = datRoots.map { it.first },
                                        encrypted = dataPass.isNotEmpty(),
                                        compressionPreset = SbaContainerFormat.CompressionPreset.fromLevel(zstdLevel),
                                        backupCache = !excludeCache,
                                        includeDeviceProtectedData = wantsDeData,
                                        versionCode = app.versionCode,
                                        versionName = app.versionName
                                    )
                                ) { _, bytes, _ -> onProgress(50, "packing-sba-dat", RevVaultStore.formatBytes(bytes)) }
                            }
                            packRes.onSuccess { json ->
                                if (json.optBoolean("empty", false) || !datFile.isFile || datFile.length() == 0L) {
                                    datFile.delete()
                                    partOutcomes.add(PartOutcome("data", "Data", PartOutcomeStatus.SKIPPED, durationMs = System.currentTimeMillis() - t0))
                                } else {
                                    store.logTask("AppBackupTask", "Saved Data (${RevVaultStore.formatBytes(datFile.length())})")
                                    parts[SbaContainerFormat.PART_DAT] = SbaPartMetadata(
                                        backupDate = nowMs,
                                        backupSize = datFile.length(),
                                        sizeMirrored = json.optLong("bytes", 0L),
                                        requiredMinAppVersion = app.versionCode,
                                        isEncrypted = dataPass.isNotEmpty(),
                                        encryptionMethod = if (dataPass.isNotEmpty()) SbaContainerFormat.ENC_AEGIS_256 else SbaContainerFormat.ENC_NONE
                                    )
                                    partOutcomes.add(
                                        PartOutcome("data", "Data", PartOutcomeStatus.SUCCESS, datFile.length(), System.currentTimeMillis() - t0)
                                    )
                                }
                            }.onFailure { err ->
                                if (err is CancellationException) throw err
                                datFile.delete()
                                partOutcomes.add(
                                    PartOutcome("data", "Data", PartOutcomeStatus.FAILED, 0L, System.currentTimeMillis() - t0, "ERR_SBA_DAT", err.message.orEmpty())
                                )
                            }
                        }
                    }
                }
            }

            // 3. Independent external parts: extdat, exp (obb), med (media) with per-part limits & SpaceChecker
            // Root (uid 0) uses /data/media/<userId> directly (unchanged); Shizuku (uid 2000) probes
            // /storage/emulated/<userId>/Android/<type>/<pkg> then falls back to /sdcard/Android/<type>/<pkg>.
            val extParts = listOf(
                Triple(BackupItemType.EXTERNAL, SbaContainerFormat.PART_EXTDAT, "data"),
                Triple(BackupItemType.OBB, SbaContainerFormat.PART_EXP, "obb"),
                Triple(BackupItemType.MEDIA, SbaContainerFormat.PART_MED, "media")
            )
            for ((itemType, partCode, extType) in extParts) {
                coroutineContext.ensureActive()
                if (itemType !in request.items) continue
                val t0 = System.currentTimeMillis()
                val partLabelHuman = when (partCode) {
                    SbaContainerFormat.PART_EXTDAT -> "Ext Data"
                    SbaContainerFormat.PART_EXP -> "OBB"
                    SbaContainerFormat.PART_MED -> "Media"
                    else -> partCode.uppercase()
                }
                val candidates = candidateExternalPartPaths(isDaemonRoot, request.userId, extType, app.packageName)
                val remoteDir: String
                val extEstBytes: Long
                val probedFileCount: Long
                if (isDaemonRoot) {
                    remoteDir = candidates.first()
                    extEstBytes = RevDaemonClient.measurePathBytes(context, backend, remoteDir).coerceAtLeast(0L)
                    probedFileCount = 0L
                } else {
                    val probes = mutableListOf<SbaLiveEngine.ExternalPathProbe>()
                    for (cand in candidates) {
                        val insp = RevDaemonClient.inspectDirectoryTree(context, backend, cand, excludeCache = excludeCache)
                        val probe = SbaLiveEngine.ExternalPathProbe(
                            path = cand,
                            exists = insp.exists,
                            isDirectory = insp.isDirectory,
                            readable = insp.readable,
                            fileCount = insp.fileCount,
                            dirCount = insp.dirCount,
                            totalBytes = insp.totalBytes,
                            reason = insp.reason
                        )
                        probes.add(probe)
                        if (probe.exists && probe.isDirectory && probe.readable) break
                    }
                    val selection = selectAccessibleExternalPath(extType, probes)
                    if (selection.selectedPath == null) {
                        store.logTask("AppBackupTask", "Skipped $partLabelHuman: ${selection.skipReason}", level = "WARN")
                        partOutcomes.add(
                            PartOutcome(
                                partId = itemType.apiKey,
                                label = partCode.uppercase(),
                                status = PartOutcomeStatus.SKIPPED,
                                bytesProcessed = 0L,
                                durationMs = System.currentTimeMillis() - t0,
                                errorCode = selection.skipCode,
                                errorMessage = selection.skipReason
                            )
                        )
                        continue
                    }
                    remoteDir = selection.selectedPath
                    extEstBytes = selection.totalBytes
                    probedFileCount = selection.fileCount
                    store.logTask("AppBackupTask", "Shizuku external path used: $remoteDir")
                    if (selection.fileCount == 0L && selection.totalBytes == 0L) {
                        val emptyReason = "Android/$extType is empty (0 files)"
                        store.logTask("AppBackupTask", "Skipped $partLabelHuman: $emptyReason", level = "WARN")
                        partOutcomes.add(
                            PartOutcome(
                                partId = itemType.apiKey,
                                label = partCode.uppercase(),
                                status = PartOutcomeStatus.SKIPPED,
                                bytesProcessed = 0L,
                                durationMs = System.currentTimeMillis() - t0,
                                errorCode = "ERR_EXT_EMPTY",
                                errorMessage = emptyReason
                            )
                        )
                        continue
                    }
                }
                val limitMb = partLimits.limitMbForPart(itemType.apiKey)
                if (limitMb > 0 && extEstBytes > limitMb.toLong() * 1024L * 1024L) {
                    val limitMsg = "${partCode.uppercase()} (${RevVaultStore.formatBytes(extEstBytes)}) exceeds $limitMb MiB limit"
                    if (!isDaemonRoot) {
                        store.logTask("AppBackupTask", "Skipped $partLabelHuman: $limitMsg", level = "WARN")
                    }
                    partOutcomes.add(
                        PartOutcome(
                            partId = itemType.apiKey,
                            label = partCode.uppercase(),
                            status = PartOutcomeStatus.SKIPPED,
                            durationMs = System.currentTimeMillis() - t0,
                            errorCode = "ERR_SIZE_LIMIT",
                            errorMessage = limitMsg
                        )
                    )
                    continue
                }
                val spaceRes = checkPartSpace(store.backupsRoot, extEstBytes, cfg, partCode.uppercase())
                if (spaceRes.isFailure) {
                    val spaceMsg = spaceRes.exceptionOrNull()?.message.orEmpty()
                    if (!isDaemonRoot) {
                        store.logTask("AppBackupTask", "Failed $partLabelHuman: $spaceMsg", level = "ERROR")
                    }
                    partOutcomes.add(
                        PartOutcome(
                            partId = itemType.apiKey,
                            label = partCode.uppercase(),
                            status = PartOutcomeStatus.FAILED,
                            durationMs = System.currentTimeMillis() - t0,
                            errorCode = "ERR_LOW_SPACE",
                            errorMessage = spaceMsg
                        )
                    )
                    continue
                }
                val outFile = File(dir, SbaContainerFormat.partFileName(app.packageName, partCode))
                onProgress(65, "packing-sba-$partCode", app.packageName)
                if (extEstBytes > 0L) {
                    store.logTask("AppBackupTask", "Starting $partLabelHuman backup")
                    store.logTask("AppBackupTask", "Backing up $partLabelHuman (${RevVaultStore.formatBytes(extEstBytes)}, v6)")
                }
                val packRes = timer.measure(partCode) {
                    SbaDaemonBridge.packTreesViaFd(
                        context = context,
                        backend = backend,
                        sourceDirs = listOf(partCode to remoteDir),
                        outputArchiveFile = outFile,
                        excludeCache = excludeCache,
                        zstdLevel = zstdLevel,
                        passphrase = dataPass,
                        archiveMetaJson = SbaContainerFormat.buildAppDataMetaJson(
                            packageName = app.packageName,
                            entries = listOf(partCode),
                            encrypted = dataPass.isNotEmpty(),
                            compressionPreset = SbaContainerFormat.CompressionPreset.fromLevel(zstdLevel),
                            backupCache = !excludeCache,
                            versionCode = app.versionCode,
                            versionName = app.versionName
                        )
                    )
                }
                packRes.onSuccess { json ->
                    if (json.optBoolean("empty", false) || !outFile.isFile || outFile.length() == 0L) {
                        outFile.delete()
                        if (isDaemonRoot) {
                            partOutcomes.add(PartOutcome(itemType.apiKey, partCode.uppercase(), PartOutcomeStatus.SKIPPED, durationMs = System.currentTimeMillis() - t0))
                        } else {
                            val emptyReason = "Android/$extType produced 0 bytes"
                            store.logTask("AppBackupTask", "Skipped $partLabelHuman: $emptyReason", level = "WARN")
                            partOutcomes.add(
                                PartOutcome(
                                    partId = itemType.apiKey,
                                    label = partCode.uppercase(),
                                    status = PartOutcomeStatus.SKIPPED,
                                    bytesProcessed = 0L,
                                    durationMs = System.currentTimeMillis() - t0,
                                    errorCode = "ERR_EXT_EMPTY",
                                    errorMessage = emptyReason
                                )
                            )
                        }
                    } else {
                        store.logTask("AppBackupTask", "Saved $partLabelHuman (${RevVaultStore.formatBytes(outFile.length())})")
                        val archivedFileCount = if (!isDaemonRoot) {
                            runCatching {
                                SbaContainerReader.readStructure(outFile).records
                                    .firstOrNull { it.name == partCode }?.fileCount
                            }.getOrNull()?.takeIf { it > 0L } ?: probedFileCount
                        } else {
                            0L
                        }
                        parts[partCode] = SbaPartMetadata(
                            backupDate = nowMs,
                            backupSize = outFile.length(),
                            sizeMirrored = json.optLong("bytes", 0L),
                            requiredMinAppVersion = app.versionCode,
                            isEncrypted = dataPass.isNotEmpty(),
                            encryptionMethod = if (dataPass.isNotEmpty()) SbaContainerFormat.ENC_AEGIS_256 else SbaContainerFormat.ENC_NONE,
                            fileCount = archivedFileCount,
                            contentBytes = if (!isDaemonRoot) extEstBytes else 0L
                        )
                        partOutcomes.add(
                            PartOutcome(itemType.apiKey, partCode.uppercase(), PartOutcomeStatus.SUCCESS, outFile.length(), System.currentTimeMillis() - t0)
                        )
                    }
                }.onFailure { err ->
                    if (err is CancellationException) throw err
                    outFile.delete()
                    val errMsg = err.message.orEmpty().ifBlank { "SBA ${partCode.uppercase()} pack failed" }
                    if (!isDaemonRoot) {
                        store.logTask("AppBackupTask", "Failed $partLabelHuman: $errMsg", level = "ERROR")
                    }
                    partOutcomes.add(
                        PartOutcome(itemType.apiKey, partCode.uppercase(), PartOutcomeStatus.FAILED, 0L, System.currentTimeMillis() - t0, "ERR_SBA_${partCode.uppercase()}", errMsg)
                    )
                }
            }

            // 4. Collect LocalMetadata (SSAID, permissions, AppOps, battery whitelist, notification channels, accessibility, notification listeners)
            val sysMgr = RevSystemManager(context, store)
            // Always capture SSAID on rooted backups (read-only) so every backup preserves ANDROID_ID if needed.
            val wantsSsaid = isDaemonRoot || request.includeSsaid || BackupItemType.SSAID in request.items || cfg.includeSsaidDefault
            val ssaid = if (wantsSsaid && isDaemonRoot) {
                try {
                    RevDaemonClient.readPackageSsaid(context, backend, app.packageName, request.userId)
                        .optString("ssaid", "")
                } catch (ce: CancellationException) {
                    throw ce
                } catch (_: Throwable) {
                    ""
                }
            } else {
                ""
            }
            val capturePermsMeta = BackupItemType.PERMISSIONS in request.items || BackupItemType.DATA in request.items
            val perms = if (capturePermsMeta) {
                collectRuntimePermissions(context, app.packageName)
            } else {
                emptyList()
            }
            val (pkgOpsList, uidOpsList) = if (capturePermsMeta) {
                try {
                    val (pkgArr, uidArr) = sysMgr.captureAppOpsBundle(app.packageName, backend, request.userId)
                    fun toStates(arr: org.json.JSONArray): List<SbaAppOpState> = buildList {
                        for (i in 0 until arr.length()) {
                            val o = arr.optJSONObject(i) ?: continue
                            val op = o.optString("op")
                            val mode = o.optString("mode")
                            if (op.isNotBlank() && mode.isNotBlank()) add(SbaAppOpState(op, mode))
                        }
                    }
                    toStates(pkgArr) to toStates(uidArr)
                } catch (ce: CancellationException) {
                    throw ce
                } catch (_: Throwable) {
                    emptyList<SbaAppOpState>() to emptyList()
                }
            } else {
                emptyList<SbaAppOpState>() to emptyList()
            }
            val batteryWhitelisted = if (capturePermsMeta) {
                runCatching { sysMgr.captureBatteryWhitelist(app.packageName, backend) }.getOrDefault(false)
            } else false
            val notifAllowed = if (capturePermsMeta) {
                runCatching { sysMgr.captureNotificationPolicy(app.packageName, backend)?.optBoolean("allowed") }.getOrNull()
            } else null
            val notifPolicyXml = if (capturePermsMeta && isDaemonRoot) {
                runCatching {
                    RevDaemonClient.readNotificationPolicyPackage(context, backend, app.packageName)
                        .takeIf { it.isNotBlank() && it.length <= MAX_NOTIF_POLICY_XML_CHARS }
                        .orEmpty()
                }.getOrDefault("")
            } else ""
            val accessibilityList = runCatching {
                sysMgr.capturePackageComponentSetting(app.packageName, "enabled_accessibility_services", backend)
            }.getOrDefault(emptyList())
            val notifListenerList = runCatching {
                sysMgr.capturePackageComponentSetting(app.packageName, "enabled_notification_listeners", backend)
            }.getOrDefault(emptyList())
            val enabledNow = daemonPkgState.optBoolean("enabled", app.isEnabled)
            val resolvedBackupUid = daemonPkgState.optInt("uid", -1).takeIf { it > 0 } ?: runCatching { context.packageManager.getApplicationInfo(app.packageName, 0).uid }.getOrDefault(-1)
            val wantsNetpolicy = request.includeNetpolicy || cfg.includeNetpolicyDefault || cfg.restoreSpecialDataDefault
            val netpolicyObj = if (wantsNetpolicy && isDaemonRoot && resolvedBackupUid > 0) {
                runCatching { sysMgr.captureNetpolicy(resolvedBackupUid) }.getOrNull()
            } else null
            val magiskDenyList = if (isDaemonRoot && (capturePermsMeta || cfg.includeMagiskDenyList)) {
                runCatching { sysMgr.captureMagiskDenyList(app.packageName) }.getOrDefault(emptyList())
            } else emptyList()

            val metadata = LocalMetadata(
                packageName = app.packageName,
                name = app.label,
                versionCode = app.versionCode,
                versionName = app.versionName,
                installerPackage = app.installerPackage.orEmpty(),
                userId = request.userId,
                ssaid = ssaid,
                permissions = perms,
                appOps = pkgOpsList,
                uidAppOps = uidOpsList,
                batteryWhitelisted = batteryWhitelisted,
                notificationAllowed = notifAllowed,
                notificationPolicyXml = notifPolicyXml,
                appEnabledState = if (!enabledNow) 3 else 0,
                accessibilityComponents = accessibilityList,
                notificationAccessComponents = notifListenerList,
                netpolicyRestrictBackground = netpolicyObj?.takeIf { it.has("restrict_background") }?.optBoolean("restrict_background"),
                netpolicyWhitelist = netpolicyObj?.takeIf { it.has("whitelist") }?.optBoolean("whitelist"),
                netpolicyUidMask = netpolicyObj?.takeIf { it.has("uid_policy_mask") }?.optInt("uid_policy_mask"),
                magiskDenyList = magiskDenyList,
                note = request.note,
                dateBackup = nowMs,
                dateBackupUpdated = nowMs,
                parts = parts
            )
            val metaPass = dataPass.ifBlank { apkPass.orEmpty() }
                .ifBlank { if (request.encryptApk || request.encryptData) effectivePass else "" }
            SbaLayoutManager.writeMetadataAtomic(dir, metadata, passphrase = metaPass)
            if (!SbaLayoutManager.isValidBackupDir(dir)) {
                SbaLayoutManager.cleanupIfInvalid(dir)
                val firstErr = partOutcomes.firstOrNull { it.errorMessage.isNotBlank() }?.errorMessage
                error(firstErr ?: "ERR_EMPTY_BACKUP: No valid SBA part files produced for ${app.packageName}")
            }
            val manifest = SbaLayoutManager.toUnifiedManifest(metadata, dir, usedUserPassword = metaPass.isNotBlank())
            runCatching { store.indexRepository.upsertUnifiedBackup(manifest) }
            onProgress(100, "done", app.packageName)
            val anyFailed = partOutcomes.any { it.status == PartOutcomeStatus.FAILED }
            Result.success(
                manifest.toBackupRecord().copy(
                    runStatus = if (anyFailed) OperationRunStatus.COMPLETED_WITH_ISSUES else OperationRunStatus.SUCCESS,
                    partResults = partOutcomes,
                    timingSpans = timer.toDurationMap()
                )
            )
        } catch (ce: CancellationException) {
            backupDir?.let { SbaLayoutManager.cleanupIfInvalid(it) }
            throw ce
        } catch (t: Throwable) {
            backupDir?.let { SbaLayoutManager.cleanupIfInvalid(it) }
            Result.failure(t)
        }
    }
