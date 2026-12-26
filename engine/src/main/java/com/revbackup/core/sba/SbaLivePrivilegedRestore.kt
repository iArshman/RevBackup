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


internal suspend fun SbaLiveEngine.restoreAppPrivilegedSbaImpl(
        store: RevVaultStore,
        dir: File,
        passphrase: String,
        selectedItems: Set<BackupItemType>,
        backend: com.revbackup.core.privilege.DaemonBackend,
        installer: LocalPackageInstaller,
        spoofInstaller: Boolean = false,
        systemManager: RevSystemManager? = null,
        includeSsaid: Boolean = false,
        includeNetpolicy: Boolean = false,
        deepSpoof: Boolean = false,
        asSystem: Boolean = false,
        cleanRestore: Boolean = false,
        allowDowngrade: Boolean = false,
        inPlaceDowngrade: Boolean = false,
        includeMagiskDenyList: Boolean = false,
        allowInteractiveFallback: Boolean = false,
        isBatchRestore: Boolean = false,
        targetUserIdOverride: Int = -1,
        installMutex: Mutex? = null,
        onProgress: (percent: Int, phase: String, item: String) -> Unit
    ): Result<RevPrivilegedAppEngine.RestoreExecutionOutcome> = withContext(Dispatchers.IO) {
        val context = store.context
        val timer = StageTimer()
        try {
            coroutineContext.ensureActive()
            val metaCandidates = store.resolveCandidatePasswords(dir.parentFile?.name.orEmpty(), passphrase)
            val meta = SbaLayoutManager.readMetadata(dir, passphrase = passphrase, candidatePassphrases = metaCandidates)
            val pkg = meta.packageName.ifBlank { dir.parentFile?.name.orEmpty() }
            val isDaemonRoot = RevDaemonClient.isDaemonRootUid(context, backend)
            val skipReason = RevSecurityGuards.skipReasonForPackage(
                packageName = pkg,
                activeMode = if (isDaemonRoot) PrivilegeMode.ROOT else PrivilegeMode.SHIZUKU,
                selfPackage = context.packageName,
                shizukuBackendActive = backend == com.revbackup.core.privilege.DaemonBackend.SHIZUKU
            )
            if (skipReason != null) error("ERR_SKIPPED_PACKAGE: $skipReason")

            val targetUserId = if (targetUserIdOverride >= 0) targetUserIdOverride else meta.userId
            val cfg = store.readConfig()
            val targetInstaller = if (deepSpoof && isDaemonRoot && !spoofInstaller && meta.installerPackage.isBlank()) {
                com.revbackup.core.daemon.InstallSourceVerifier.PLAY_STORE_PACKAGE
            } else {
                cfg.resolveTargetInstaller(spoofInstaller, meta.installerPackage)
            }
            val wantedKeys = (if (selectedItems.isEmpty()) setOf(BackupItemType.APK) else selectedItems)
                .map { it.apiKey }.toSet()
            val hasOtherParts = (wantedKeys - "apk").isNotEmpty() || includeSsaid || includeNetpolicy
            val partOutcomes = mutableListOf<PartOutcome>()
            var apkInstalledThisRun = false
            val summaryParts = mutableListOf<String>()

            // Pre-restore hidden-package check
            val preSnap = queryInstalledSnapshot(context, pkg, targetUserId, backend)
            if (targetUserId == 0 && preSnap.hidden && preSnap.installed) {
                error(hiddenPackageErrorMessage(pkg))
            }
            if (preSnap.hidden && !preSnap.installed && "apk" !in wantedKeys) {
                error(hiddenPackageErrorMessage(pkg))
            }
            val wasInstalledBefore = preSnap.installed

            // 1. APK / Splits / Shared-library APKs (.libs) + sibling-backup fallback + downgrade rollback
            if ("apk" in wantedKeys) {
                coroutineContext.ensureActive()
                val apkRes = restoreAppLocalSba(
                    store = store,
                    dir = dir,
                    passphrase = passphrase,
                    selectedItems = setOf(BackupItemType.APK),
                    installer = installer,
                    silentBackend = backend,
                    installerPackage = targetInstaller,
                    allowDowngrade = allowDowngrade || (isBatchRestore && cfg.allowBatchApkDowngrades),
                    inPlaceDowngrade = inPlaceDowngrade || cfg.inPlaceApkDowngrades,
                    deepSpoof = deepSpoof,
                    allowInteractiveFallback = allowInteractiveFallback,
                    isBatchRestore = isBatchRestore,
                    hasDependentParts = hasOtherParts,
                    targetUserId = targetUserId,
                    installMutex = installMutex,
                    onProgress = onProgress
                )
                apkRes.onSuccess { outcome ->
                    partOutcomes.addAll(outcome.partResults)
                    summaryParts.add(outcome.summary)
                    apkInstalledThisRun = outcome.partResults.any {
                        it.partId == "apk" && it.status == PartOutcomeStatus.SUCCESS
                    }
                }.onFailure { err ->
                    if (err is CancellationException) throw err
                    val rawMsg = err.message.orEmpty().ifBlank { "APK install failed (${err.javaClass.simpleName})" }
                    val code = if (rawMsg.startsWith("ERR_")) rawMsg.substringBefore(":") else "ERR_INSTALL"
                    val cleanMsg = rawMsg.removePrefix("$code:").trim().ifBlank { rawMsg }
                    summaryParts.add("APK: $code: $cleanMsg")
                    logRestoreItem(store, "ERROR", pkg, "APK: $code: $cleanMsg")
                    partOutcomes.add(PartOutcome("apk", "APK", PartOutcomeStatus.FAILED, 0L, 0L, code, rawMsg))
                }
            }

            // 2. Post-APK installed & hidden-package verification + fresh target UID + force-stop before data/ext restore
            val pkgState = RevDaemonClient.queryPackageState(context, backend, pkg, targetUserId)
            val isInstalledNow = pkgState.optBoolean("installed", false)
            val isHiddenNow = pkgState.optBoolean("hidden", false)
            if (isHiddenNow && !isInstalledNow) {
                error(hiddenPackageErrorMessage(pkg))
            }
            if (targetUserId == 0 && isInstalledNow) {
                val pmVisibleAfter = runCatching { context.packageManager.getApplicationInfo(pkg, 0).uid > 0 }.getOrDefault(false)
                if (!pmVisibleAfter) {
                    error(hiddenPackageErrorMessage(pkg))
                }
            }
            val targetUid = pkgState.optInt("uid", -1)
            val cacheGid = RevPosixFs.computeCacheGidForUid(targetUid)

            val wantsDataOrExt = wantedKeys.any { it in setOf("data", "data_de", "external", "obb", "media") }
            var disableForExt = false
            var pausedBmgr = false
            var cancelledDuringRestore: CancellationException? = null

            try {
                if (wantsDataOrExt && isInstalledNow) {
                    // Always force-stop target app BEFORE unpacking data/extdat/exp/med!
                    RevDaemonClient.forceStop(context, backend, pkg, targetUserId)
                }

                // 3. Restore CE ("data") + DE ("data_de") via native fd-passing.
                // Swift Backup parity: selecting Data restores BOTH CE (/data/user) and DE (/data/user_de)
                // whenever the archive contains them (never wiping user_de when restoring older CE-only backups).
                val wantsPrivateData = "data" in wantedKeys || "data_de" in wantedKeys
                if (wantsPrivateData) {
                    coroutineContext.ensureActive()
                    val datFile = SbaLayoutManager.findPartFile(dir, SbaContainerFormat.PART_DAT, pkg)
                    val archivedDatEntries: Set<String> = datFile?.let { file ->
                        runCatching { SbaContainerReader.readStructure(file).records.map { it.name }.toSet() }.getOrNull()
                    }.orEmpty()
                    val datTargets = resolveDatRestoreTargets(
                        wantedKeys = wantedKeys,
                        archivedEntries = archivedDatEntries,
                        targetUserId = targetUserId,
                        pkg = pkg
                    )
                    val t0 = System.currentTimeMillis()
                    when {
                        isBatchRestore && pkg == GMS_PACKAGE -> {
                            val gmsMsg = "Skipping Play services data in batch restore."
                            logRestoreItem(store, "INFO", pkg, gmsMsg)
                            summaryParts.add(gmsMsg)
                            partOutcomes.add(PartOutcome("data", "Data", PartOutcomeStatus.SKIPPED, durationMs = System.currentTimeMillis() - t0, errorCode = "ERR_GMS_BATCH_SKIP", errorMessage = gmsMsg))
                        }
                        !isDaemonRoot -> {
                            partOutcomes.add(
                                PartOutcome("data", "Data", PartOutcomeStatus.SKIPPED, durationMs = System.currentTimeMillis() - t0, errorCode = "ERR_ROOT_REQUIRED", errorMessage = "Shizuku (ADB uid 2000) cannot write /data/data; Root is required")
                            )
                        }
                        datFile == null || datTargets.isEmpty() -> {
                            partOutcomes.add(
                                PartOutcome("data", "Data", PartOutcomeStatus.SKIPPED, durationMs = System.currentTimeMillis() - t0, errorCode = "ERR_MISSING_PART", errorMessage = "No data archive in backup")
                            )
                        }
                        !isInstalledNow || targetUid <= 0 -> {
                            val msg = "Cannot restore data: $pkg is not installed (uid=$targetUid)"
                            summaryParts.add("Data: ERR_NOT_INSTALLED: $msg")
                            logRestoreItem(store, "ERROR", pkg, "Data: ERR_NOT_INSTALLED: $msg")
                            partOutcomes.add(
                                PartOutcome("data", "Data", PartOutcomeStatus.FAILED, durationMs = System.currentTimeMillis() - t0, errorCode = "ERR_NOT_INSTALLED", errorMessage = msg)
                            )
                        }
                        else -> {
                            val estDatSize = meta.parts[SbaContainerFormat.PART_DAT]?.sizeMirrored?.takeIf { it > 0L } ?: datFile.length()
                            val spaceRes = checkPartSpace(Environment.getDataDirectory(), estDatSize, cfg, "Data")
                            if (spaceRes.isFailure) {
                                val msg = spaceRes.exceptionOrNull()?.message.orEmpty()
                                    .removePrefix("ERR_LOW_SPACE:").trim()
                                    .ifBlank { "Insufficient free space for data" }
                                summaryParts.add("Data: ERR_LOW_SPACE: $msg")
                                logRestoreItem(store, "ERROR", pkg, "Data: ERR_LOW_SPACE: $msg")
                                partOutcomes.add(
                                    PartOutcome("data", "Data", PartOutcomeStatus.FAILED, 0L, System.currentTimeMillis() - t0, "ERR_LOW_SPACE", msg)
                                )
                            } else {
                                val datPass = resolveCandidatePasswordForPart(store, pkg, passphrase, meta.parts[SbaContainerFormat.PART_DAT], datFile)
                                onProgress(60, "unpacking-sba-dat", pkg)
                                store.logTask("AppRestoreTask", "Starting Data restore")
                                store.logTask("AppRestoreTask", "Restoring Data (${RevVaultStore.formatBytes(estDatSize)}, v6)")
                                if (cleanRestore) {
                                    val bmgrCheck = runCatching {
                                        com.revbackup.core.privilege.RootShell.execRoot("bmgr enabled", timeoutSec = 5)
                                    }.getOrNull()
                                    if (bmgrCheck != null && bmgrCheck.ok && bmgrCheck.stdout.contains("enabled", ignoreCase = true) &&
                                        !bmgrCheck.stdout.contains("disabled", ignoreCase = true)
                                    ) {
                                        val disableRes = runCatching {
                                            com.revbackup.core.privilege.RootShell.execRoot("bmgr enable false", timeoutSec = 5)
                                        }.getOrNull()
                                        if (disableRes?.ok == true) pausedBmgr = true
                                    }
                                }
                                store.logTask("SbaHelper", "Root extract: targets=${datTargets.joinToString { it.second }}")
                                val unpackRes = timer.measure("dat") {
                                    SbaDaemonBridge.unpackTreesViaFd(
                                        context = context,
                                        backend = backend,
                                        inputArchiveFile = datFile,
                                        targets = datTargets,
                                        passphrase = datPass,
                                        targetUid = targetUid,
                                        targetGid = targetUid,
                                        cacheGid = cacheGid,
                                        restoreSelinux = false,
                                        cleanRestore = cleanRestore
                                    )
                                }
                                unpackRes.onSuccess {
                                    // Force-stop once more after unpack so the app cold-starts cleanly from restored CE/DE data
                                    runCatching { RevDaemonClient.forceStop(context, backend, pkg, targetUserId) }
                                    store.logTask("AppRestoreTask", "Restored Data")
                                    partOutcomes.add(PartOutcome("data", "Data", PartOutcomeStatus.SUCCESS, datFile.length(), System.currentTimeMillis() - t0))
                                }.onFailure { err ->
                                    if (err is CancellationException) throw err
                                    val rawMsg = err.message.orEmpty().ifBlank { "SBA data unpack failed (${err.javaClass.simpleName})" }
                                    val code = if (rawMsg.startsWith("ERR_")) rawMsg.substringBefore(":") else "ERR_SBA_DAT"
                                    val cleanMsg = rawMsg.removePrefix("$code:").trim().ifBlank { rawMsg }
                                    summaryParts.add("Data: $code: $cleanMsg")
                                    logRestoreItem(store, "ERROR", pkg, "Data: $code: $cleanMsg")
                                    partOutcomes.add(PartOutcome("data", "Data", PartOutcomeStatus.FAILED, 0L, System.currentTimeMillis() - t0, code, rawMsg))
                                }
                            }
                        }
                    }
                }

                // 4. Restore extdat / exp / med onto /data/media (Root, AID_MEDIA_RW = 1023) or /storage/emulated (Shizuku uid 2000)
                val extSpecs = listOf(
                    Triple("external", SbaContainerFormat.PART_EXTDAT, "data"),
                    Triple("obb", SbaContainerFormat.PART_EXP, "obb"),
                    Triple("media", SbaContainerFormat.PART_MED, "media")
                )
                disableForExt = isInstalledNow && !wasInstalledBefore && ("external" in wantedKeys) &&
                    SbaLayoutManager.findPartFile(dir, SbaContainerFormat.PART_EXTDAT, pkg) != null
                if (disableForExt) {
                    runCatching { RevDaemonClient.setPackageEnabledState(context, backend, pkg, targetUserId, 3) }
                }
                for ((key, partCode, extType) in extSpecs) {
                    coroutineContext.ensureActive()
                    if (key !in wantedKeys) continue
                    val partFile = SbaLayoutManager.findPartFile(dir, partCode, pkg) ?: continue
                    val t0 = System.currentTimeMillis()
                    val metaPart = meta.parts[partCode]
                    val estSize = metaPart?.sizeMirrored?.takeIf { it > 0L } ?: partFile.length()
                    val spaceRes = checkPartSpace(Environment.getExternalStorageDirectory() ?: Environment.getDataDirectory(), estSize, cfg, partCode.uppercase())
                    if (spaceRes.isFailure) {
                        val msg = spaceRes.exceptionOrNull()?.message.orEmpty()
                            .removePrefix("ERR_LOW_SPACE:").trim()
                            .ifBlank { "Insufficient free space for ${partCode.uppercase()}" }
                        summaryParts.add("${partCode.uppercase()}: ERR_LOW_SPACE: $msg")
                        logRestoreItem(store, "ERROR", pkg, "${partCode.uppercase()}: ERR_LOW_SPACE: $msg")
                        partOutcomes.add(
                            PartOutcome(key, partCode.uppercase(), PartOutcomeStatus.FAILED, 0L, System.currentTimeMillis() - t0, "ERR_LOW_SPACE", msg)
                        )
                        continue
                    }
                    val partPass = resolveCandidatePasswordForPart(store, pkg, passphrase, metaPart, partFile)
                    onProgress(78, "unpacking-sba-$partCode", pkg)
                    val extLabelHuman = when (partCode) {
                        SbaContainerFormat.PART_EXTDAT -> "Ext Data"
                        SbaContainerFormat.PART_EXP -> "OBB"
                        SbaContainerFormat.PART_MED -> "Media"
                        else -> partCode.uppercase()
                    }
                    val candidates = candidateExternalPartPaths(isDaemonRoot, targetUserId, extType, pkg)
                    store.logTask("AppRestoreTask", "Starting $extLabelHuman restore")
                    store.logTask("AppRestoreTask", "Restoring $extLabelHuman (${RevVaultStore.formatBytes(estSize)}, v6)")
                    if (isDaemonRoot) {
                        val remoteDir = candidates.first()
                        store.logTask("SbaHelper", "Root extract: backing=$remoteDir")
                        val unpackRes = timer.measure(partCode) {
                            SbaDaemonBridge.unpackTreesViaFd(
                                context = context,
                                backend = backend,
                                inputArchiveFile = partFile,
                                targets = listOf(partCode to remoteDir),
                                passphrase = partPass,
                                targetUid = AID_MEDIA_RW,
                                targetGid = AID_MEDIA_RW,
                                cacheGid = -1,
                                restoreSelinux = false,
                                cleanRestore = false
                            )
                        }
                        unpackRes.onSuccess {
                            store.logTask("AppRestoreTask", "Restored $extLabelHuman")
                            partOutcomes.add(PartOutcome(key, partCode.uppercase(), PartOutcomeStatus.SUCCESS, partFile.length(), System.currentTimeMillis() - t0))
                        }.onFailure { err ->
                            if (err is CancellationException) throw err
                            val rawMsg = err.message.orEmpty().ifBlank { "SBA ${partCode.uppercase()} unpack failed (${err.javaClass.simpleName})" }
                            val code = if (rawMsg.startsWith("ERR_")) rawMsg.substringBefore(":") else "ERR_SBA_${partCode.uppercase()}"
                            val cleanMsg = rawMsg.removePrefix("$code:").trim().ifBlank { rawMsg }
                            summaryParts.add("${partCode.uppercase()}: $code: $cleanMsg")
                            logRestoreItem(store, "ERROR", pkg, "${partCode.uppercase()}: $code: $cleanMsg")
                            partOutcomes.add(PartOutcome(key, partCode.uppercase(), PartOutcomeStatus.FAILED, 0L, System.currentTimeMillis() - t0, code, rawMsg))
                        }
                    } else {
                        val structInfo = runCatching { SbaContainerReader.readStructure(partFile) }.getOrNull()
                        val indexFileCount = structInfo?.records?.firstOrNull { it.name == partCode }?.fileCount ?: 0L
                        val archiveBackupCache = structInfo?.archiveMetadata?.let {
                            runCatching { JSONObject(it).optBoolean("backupCache", false) }.getOrDefault(false)
                        } ?: false
                        val expectedFileCount = when {
                            indexFileCount > 0L -> indexFileCount
                            (metaPart?.fileCount ?: 0L) > 0L -> metaPart!!.fileCount
                            else -> 0L
                        }
                        val expectedContentBytes = metaPart?.contentBytes?.takeIf { it > 0L } ?: 0L

                        var chosenRemoteDir = candidates.first()
                        var unpackRes: Result<JSONObject> = Result.failure(IllegalStateException("No external restore path candidates"))
                        for ((candIdx, candDir) in candidates.withIndex()) {
                            chosenRemoteDir = candDir
                            store.logTask("SbaHelper", "Shizuku extract: backing=$candDir")
                            val attemptRes = timer.measure(partCode) {
                                SbaDaemonBridge.unpackTreesViaFd(
                                    context = context,
                                    backend = backend,
                                    inputArchiveFile = partFile,
                                    targets = listOf(partCode to candDir),
                                    passphrase = partPass,
                                    targetUid = -1,
                                    targetGid = -1,
                                    cacheGid = -1,
                                    restoreSelinux = false,
                                    cleanRestore = false
                                )
                            }
                            unpackRes = attemptRes
                            if (attemptRes.isSuccess) break
                            val err = attemptRes.exceptionOrNull()
                            if (err is CancellationException) throw err
                            val msg = err?.message.orEmpty()
                            if (err is SecurityException || msg.contains("ERR_WRONG_PASSWORD") || msg.contains("ERR_CANCELLED")) {
                                break
                            }
                            if (candIdx + 1 < candidates.size) {
                                store.logTask("AppRestoreTask", "Shizuku external restore path failed ($candDir), trying fallback", level = "WARN")
                            }
                        }

                        unpackRes.onSuccess {
                            store.logTask("AppRestoreTask", "Shizuku external path used: $chosenRemoteDir")
                            val postCheck = RevDaemonClient.inspectDirectoryTree(
                                context = context,
                                backend = backend,
                                path = chosenRemoteDir,
                                excludeCache = !archiveBackupCache
                            )
                            val verifyRes = verifyShizukuExternalRestore(
                                destExists = postCheck.exists,
                                destIsDirectory = postCheck.isDirectory,
                                destReadable = postCheck.readable,
                                actualFileCount = postCheck.fileCount,
                                actualTotalBytes = postCheck.totalBytes,
                                expectedFileCount = expectedFileCount,
                                expectedContentBytes = expectedContentBytes
                            )
                            if (verifyRes.state == SbaLiveEngine.RestoreVerifyState.OK) {
                                store.logTask(
                                    "AppRestoreTask",
                                    "Verified $extLabelHuman restore: ${postCheck.fileCount} files (${RevVaultStore.formatBytes(postCheck.totalBytes)})"
                                )
                                store.logTask("AppRestoreTask", "Restored $extLabelHuman")
                                partOutcomes.add(
                                    PartOutcome(key, partCode.uppercase(), PartOutcomeStatus.SUCCESS, partFile.length(), System.currentTimeMillis() - t0)
                                )
                            } else {
                                val statusTag = if (verifyRes.state == SbaLiveEngine.RestoreVerifyState.PARTIAL) "PARTIAL" else "FAILED"
                                summaryParts.add("${partCode.uppercase()}: $statusTag: ${verifyRes.reason}")
                                logRestoreItem(store, "ERROR", pkg, "${partCode.uppercase()}: ${verifyRes.errorCode}: ${verifyRes.reason}")
                                partOutcomes.add(
                                    PartOutcome(
                                        partId = key,
                                        label = partCode.uppercase(),
                                        status = PartOutcomeStatus.FAILED,
                                        bytesProcessed = if (verifyRes.state == SbaLiveEngine.RestoreVerifyState.PARTIAL) postCheck.totalBytes else 0L,
                                        durationMs = System.currentTimeMillis() - t0,
                                        errorCode = verifyRes.errorCode,
                                        errorMessage = verifyRes.reason
                                    )
                                )
                            }
                        }.onFailure { err ->
                            if (err is CancellationException) throw err
                            val rawMsg = err.message.orEmpty().ifBlank { "SBA ${partCode.uppercase()} unpack failed (${err.javaClass.simpleName})" }
                            val code = if (rawMsg.startsWith("ERR_")) rawMsg.substringBefore(":") else "ERR_SBA_${partCode.uppercase()}"
                            val cleanMsg = rawMsg.removePrefix("$code:").trim().ifBlank { rawMsg }
                            summaryParts.add("${partCode.uppercase()}: $code: $cleanMsg")
                            logRestoreItem(store, "ERROR", pkg, "${partCode.uppercase()}: $code: $cleanMsg")
                            partOutcomes.add(PartOutcome(key, partCode.uppercase(), PartOutcomeStatus.FAILED, 0L, System.currentTimeMillis() - t0, code, rawMsg))
                        }
                    }
                }
            } catch (ce: CancellationException) {
                cancelledDuringRestore = ce
            } finally {
                // 5. Post-restore re-enable + permissions/AppOps/SSAID/notification channels/accessibility
                // execute inside finally (NonCancellable) whenever the package is installed — even if cancelled mid-restore!
                withContext(NonCancellable) {
                    if (pausedBmgr) {
                        runCatching {
                            com.revbackup.core.privilege.RootShell.execRoot("bmgr enable true", timeoutSec = 5)
                        }
                    }
                    if (disableForExt) {
                        val reEnabled = runCatching { RevDaemonClient.setPackageEnabledState(context, backend, pkg, targetUserId, 0) }.getOrDefault(false)
                        logRestoreItem(store, if (reEnabled) "INFO" else "WARN", pkg, "Re-enable package after extdat restore: $reEnabled")
                    }
                    val postInstalled = isInstalledNow ||
                        runCatching { RevDaemonClient.queryPackageState(context, backend, pkg, targetUserId).optBoolean("installed", false) }.getOrDefault(false)
                    if (postInstalled) {
                        applyPostRestoreMetadataNonCancellable(
                            store = store,
                            meta = meta,
                            pkg = pkg,
                            targetUserId = targetUserId,
                            backend = backend,
                            isDaemonRoot = isDaemonRoot,
                            wantedKeys = wantedKeys,
                            targetInstaller = targetInstaller,
                            includeSsaid = includeSsaid,
                            includeNetpolicy = includeNetpolicy,
                            deepSpoof = deepSpoof,
                            asSystem = asSystem,
                            includeMagiskDenyList = includeMagiskDenyList,
                            systemManager = systemManager,
                            targetUid = targetUid,
                            skipSetInstallSource = apkInstalledThisRun && targetInstaller == "com.android.vending" && isDaemonRoot,
                            cfg = cfg,
                            partOutcomes = partOutcomes
                        )
                    }
                }
            }
            cancelledDuringRestore?.let { throw it }

            val anyFailed = partOutcomes.any { it.status == PartOutcomeStatus.FAILED }
            val anySucceeded = partOutcomes.any { it.status == PartOutcomeStatus.SUCCESS }
            if (cfg.relaunchApps && !isBatchRestore && !anyFailed && meta.appEnabledState != 3 && targetUserId == 0) {
                runCatching {
                    context.packageManager.getLaunchIntentForPackage(pkg)?.let { intent ->
                        intent.addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
                        context.startActivity(intent)
                        logRestoreItem(store, "INFO", pkg, "Relaunched $pkg after restore")
                    }
                }
            }
            val runStatus = when {
                anyFailed && !anySucceeded -> OperationRunStatus.FAILED
                anyFailed -> OperationRunStatus.COMPLETED_WITH_ISSUES
                else -> OperationRunStatus.SUCCESS
            }
            Result.success(
                RevPrivilegedAppEngine.RestoreExecutionOutcome(
                    summary = summaryParts.joinToString("; ").ifBlank { "SBA2 restore completed for $pkg" },
                    partResults = partOutcomes,
                    runStatus = runStatus,
                    timingSpans = timer.toDurationMap()
                )
            )
        } catch (ce: CancellationException) {
            throw ce
        } catch (t: Throwable) {
            Result.failure(t)
        }
    }

internal fun resolveDatRestoreTargets(
    wantedKeys: Set<String>,
    archivedEntries: Set<String>,
    targetUserId: Int,
    pkg: String
): List<Pair<String, String>> {
    val wantsPrivateData = "data" in wantedKeys || "data_de" in wantedKeys
    if (!wantsPrivateData) return emptyList()
    return buildList {
        val includeCe = "data" in wantedKeys &&
            (archivedEntries.isEmpty() || SbaContainerFormat.DAT_ENTRY_CE in archivedEntries)
        val includeDe = ("data_de" in wantedKeys && archivedEntries.isEmpty()) ||
            (wantsPrivateData && SbaContainerFormat.DAT_ENTRY_DE in archivedEntries)
        if (includeCe) add(SbaContainerFormat.DAT_ENTRY_CE to "/data/user/$targetUserId/$pkg")
        if (includeDe) add(SbaContainerFormat.DAT_ENTRY_DE to "/data/user_de/$targetUserId/$pkg")
    }
}
