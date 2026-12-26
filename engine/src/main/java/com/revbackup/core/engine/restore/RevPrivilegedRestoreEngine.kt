package com.revbackup.core.engine.restore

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


internal suspend fun RevPrivilegedAppEngine.restoreAppWithOutcomesImpl(
    ref: String,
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
    allowInteractiveFallback: Boolean = true,
    isBatchRestore: Boolean = false,
    targetUserIdOverride: Int = -1,
    installMutex: Mutex? = null,
    onProgress: (percent: Int, phase: String, item: String) -> Unit
): Result<RevPrivilegedAppEngine.RestoreExecutionOutcome> = withContext(Dispatchers.IO) {
    val timer = StageTimer()
    val unsealStartNs = System.nanoTime()
    val dir = File(ref)
    if (com.revbackup.core.sba.SbaLayoutManager.isSbaBackupDir(dir) &&
        !com.revbackup.core.sba.SbaLayoutManager.isLegacyBackupDir(dir)
    ) {
        if (!com.revbackup.core.sba.RevNativeBridge.isAvailable) {
            com.revbackup.core.sba.SbaLayoutManager.logNativeFallbackOnce {
                android.util.Log.w("RevBackup", it)
            }
        }
        return@withContext com.revbackup.core.sba.SbaLiveEngine.restoreAppPrivilegedSba(
            store = store,
            dir = dir,
            passphrase = passphrase,
            selectedItems = selectedItems,
            backend = backend,
            installer = installer,
            spoofInstaller = spoofInstaller,
            systemManager = systemManager,
            includeSsaid = includeSsaid,
            includeNetpolicy = includeNetpolicy,
            deepSpoof = deepSpoof,
            asSystem = asSystem,
            cleanRestore = cleanRestore,
            allowDowngrade = allowDowngrade,
            inPlaceDowngrade = inPlaceDowngrade,
            includeMagiskDenyList = includeMagiskDenyList,
            allowInteractiveFallback = allowInteractiveFallback,
            isBatchRestore = isBatchRestore,
            targetUserIdOverride = targetUserIdOverride,
            installMutex = installMutex,
            onProgress = onProgress
        )
    }
    val mf = File(dir, "manifest.json")
    if (!mf.exists()) return@withContext Result.failure(IllegalStateException("ERR_BAD_REF: Missing manifest.json"))
    val pkgHint = dir.parentFile?.name.orEmpty()
    val candidatePasswords = store.resolveCandidatePasswords(pkgHint, passphrase)
    val primaryPass = candidatePasswords.firstOrNull().orEmpty()
    val oldPasses = candidatePasswords.drop(1)
    val unsealRes = runCatching {
        RevPasswordKeyring.readEncryptedManifestWithFallback(dir, primaryPass, oldPasses, strict = true)
            ?: error("ERR_PASSPHRASE_REQUIRED: Failed to decrypt backup metadata")
    }.getOrElse { return@withContext Result.failure(it) }
    val manifest = unsealRes.manifest
    val pkg = manifest.optString("package", manifest.optString("scope_id", pkgHint))
    val resolvedPassphrase = unsealRes.matchedPassphrase.ifBlank { primaryPass }
    timer.record("unseal", (System.nanoTime() - unsealStartNs) / 1_000_000L)

    val skipReason = RevSecurityGuards.skipReasonForPackage(
        packageName = pkg,
        activeMode = privilegeModeForBackend(backend),
        selfPackage = context.packageName,
        shizukuBackendActive = backend == com.revbackup.core.privilege.DaemonBackend.SHIZUKU
    )
    if (skipReason != null) {
        return@withContext Result.failure(IllegalStateException("ERR_SKIPPED_PACKAGE: $skipReason"))
    }

    val cfg = store.readConfig()
    val resolvedTargetUserId = if (targetUserIdOverride >= 0) {
        targetUserIdOverride
    } else {
        manifest.optInt("user_id", manifest.optInt("user", 0))
    }
    val originalInstaller = manifest.optString("installer_package", "")
    val targetInstaller = if (deepSpoof && backend == com.revbackup.core.privilege.DaemonBackend.ROOT && !spoofInstaller && originalInstaller.isBlank()) {
        com.revbackup.core.daemon.InstallSourceVerifier.PLAY_STORE_PACKAGE
    } else {
        cfg.resolveTargetInstaller(spoofInstaller, originalInstaller)
    }
    val effectiveSelectedItems = if (selectedItems.isEmpty()) setOf(BackupItemType.APK) else selectedItems
    val wantedKeys = effectiveSelectedItems.map { it.apiKey }.toSet()

    val partOutcomes = mutableListOf<PartOutcome>()
    val timingSpans = linkedMapOf<String, Long>()
    var baseMsg = "Data-only restore for $pkg"

    val hasOtherRequestedParts = (wantedKeys - "apk").isNotEmpty() || includeSsaid || includeNetpolicy
    val wasInstalledBeforeApk = runCatching {
        verifyInstalledAndResolveUid(pkg, resolvedTargetUserId, backend) > 0
    }.getOrDefault(false)

    // 1. Install APK FIRST (without touching external/obb/media yet)
    if ("apk" in wantedKeys) {
        val apkStart = System.currentTimeMillis()
        val apkRes = appEngine.restoreAppLocalWithOutcomes(
            ref = ref,
            passphrase = resolvedPassphrase,
            selectedItems = setOf(BackupItemType.APK),
            installer = installer,
            silentBackend = backend,
            installerPackage = targetInstaller,
            allowDowngrade = allowDowngrade || (isBatchRestore && cfg.allowBatchApkDowngrades),
            inPlaceDowngrade = inPlaceDowngrade || cfg.inPlaceApkDowngrades,
            allowInteractiveFallback = allowInteractiveFallback,
            skipUnavailablePlanning = true,
            targetUserIdOverride = resolvedTargetUserId,
            preUnsealedManifestJson = manifest,
            preMatchedPassphrase = resolvedPassphrase,
            hasDependentParts = hasOtherRequestedParts,
            installMutex = installMutex
        ) { pct, phase, item ->
            onProgress((pct * 60) / 100, phase, item)
        }
        val apkElapsed = System.currentTimeMillis() - apkStart
        val apkOutcome = apkRes.getOrElse { err ->
            if (err is CancellationException) throw err
            val errMsg = err.message ?: "APK restore failed"
            partOutcomes.add(
                PartOutcome(
                    partId = "apk",
                    label = "APK",
                    status = PartOutcomeStatus.FAILED,
                    durationMs = apkElapsed,
                    errorCode = "ERR_APK_RESTORE",
                    errorMessage = errMsg
                )
            )
            appendSkippedDependentParts(wantedKeys, includeSsaid, includeNetpolicy, partOutcomes)
            return@withContext Result.success(
                RevPrivilegedAppEngine.RestoreExecutionOutcome(
                    summary = errMsg,
                    partResults = partOutcomes,
                    runStatus = OperationRunStatus.FAILED,
                    timingSpans = mapOf("apk" to apkElapsed)
                )
            )
        }
        timingSpans["apk"] = apkElapsed
        timer.record("apk_restore", apkElapsed)
        timer.recordAll(apkOutcome.stageTimings)
        val apkPart = apkOutcome.partResults.firstOrNull { it.partId == "apk" }
        val apkFailed = apkOutcome.runStatus == OperationRunStatus.FAILED || apkPart?.status == PartOutcomeStatus.FAILED
        if (apkFailed) {
            val failMsg = apkPart?.errorMessage?.ifBlank { apkOutcome.summary } ?: apkOutcome.summary
            val recordedFailPart = apkPart ?: PartOutcome(
                partId = "apk",
                label = "APK",
                status = PartOutcomeStatus.FAILED,
                durationMs = apkElapsed,
                errorCode = "ERR_APK_RESTORE",
                errorMessage = failMsg
            )
            partOutcomes.add(recordedFailPart)
            val canContinueOnInstalledApp = hasOtherRequestedParts &&
                recordedFailPart.errorCode.contains("DOWNGRADE") &&
                runCatching { verifyInstalledAndResolveUid(pkg, resolvedTargetUserId, backend) }.getOrDefault(-1) > 0
            if (!canContinueOnInstalledApp) {
                appendSkippedDependentParts(wantedKeys, includeSsaid, includeNetpolicy, partOutcomes)
                return@withContext Result.success(
                    RevPrivilegedAppEngine.RestoreExecutionOutcome(
                        summary = failMsg,
                        partResults = partOutcomes,
                        runStatus = OperationRunStatus.FAILED,
                        timingSpans = timingSpans
                    )
                )
            }
            baseMsg = "APK downgrade failed; continuing data restore for $pkg"
        } else {
            partOutcomes.add(
                apkPart ?: PartOutcome(
                    partId = "apk",
                    label = "APK",
                    status = PartOutcomeStatus.SUCCESS,
                    durationMs = apkElapsed
                )
            )
            baseMsg = apkOutcome.summary
        }
    }

    val outRes = runCatching {
        val userId = resolvedTargetUserId
        var workingPass = resolvedPassphrase.ifBlank { resolvePassphrase(pkg) }
        val itemsMeta = manifest.optJSONArray("items_meta") ?: manifest.optJSONArray("parts") ?: JSONArray()
        val extraSummary = mutableListOf<String>()

        val nonApkKeys = wantedKeys - "apk"
        val needsInstalledPackage = nonApkKeys.isNotEmpty() || includeSsaid || includeNetpolicy || deepSpoof || asSystem
        val uidResult = if (needsInstalledPackage) {
            timer.measure("uid_check") {
                runCatching { verifyInstalledAndResolveUid(pkg, userId, backend) }
            }
        } else {
            Result.success(-1)
        }
        if (needsInstalledPackage && uidResult.isFailure) {
            val notInstErr = uidResult.exceptionOrNull()?.message
                ?: "ERR_PACKAGE_NOT_INSTALLED: App must be installed to restore other data parts"
            appendSkippedDependentParts(wantedKeys, includeSsaid, includeNetpolicy, partOutcomes)
            return@runCatching RevPrivilegedAppEngine.RestoreExecutionOutcome(
                summary = notInstErr,
                partResults = partOutcomes,
                runStatus = OperationRunStatus.FAILED,
                timingSpans = timingSpans,
                stageTimings = timer.snapshot()
            )
        }
        if ("apk" in wantedKeys && needsInstalledPackage && backend == com.revbackup.core.privilege.DaemonBackend.ROOT) {
            timer.measure("wait_data_dir") {
                waitForAppDataDir(pkg, userId, backend)
            }
        }
        val currentUid = uidResult.getOrDefault(-1)
        val currentCacheGid = if (currentUid >= 10_000 && (currentUid % 100_000) in 10_000..19_999) {
            currentUid + 10_000
        } else {
            -1
        }


        val unavailableIds = mutableSetOf<String>()
        val savedEnabledState = manifest.optInt("app_enabled_state", 1)
        val workingPassRef = arrayOf(workingPass)
        val cancelledDuringParts = restorePrivilegedDataAndExternalParts(
            pkg = pkg,
            dir = dir,
            userId = userId,
            backend = backend,
            cfg = cfg,
            manifest = manifest,
            itemsMeta = itemsMeta,
            effectiveSelectedItems = effectiveSelectedItems,
            wantedKeys = wantedKeys,
            oldPasses = oldPasses,
            currentUid = currentUid,
            currentCacheGid = currentCacheGid,
            wasInstalledBeforeApk = wasInstalledBeforeApk,
            includeSsaid = includeSsaid,
            includeNetpolicy = includeNetpolicy,
            cleanRestore = cleanRestore,
            isBatchRestore = isBatchRestore,
            savedEnabledState = savedEnabledState,
            unavailableIds = unavailableIds,
            extraSummary = extraSummary,
            partOutcomes = partOutcomes,
            timingSpans = timingSpans,
            timer = timer,
            workingPassRef = workingPassRef,
            onProgress = onProgress
        )
        var postMetaApplied = false
        suspend fun restorePostInstallMetadata() {
            if (postMetaApplied) return
            postMetaApplied = true
            restorePostInstallMetadataImpl(
                pkg = pkg,
                userId = userId,
                backend = backend,
                cfg = cfg,
                manifest = manifest,
                systemManager = systemManager,
                wantedKeys = wantedKeys,
                unavailableIds = unavailableIds,
                spoofInstaller = spoofInstaller,
                originalInstaller = originalInstaller,
                includeSsaid = includeSsaid,
                includeNetpolicy = includeNetpolicy,
                deepSpoof = deepSpoof,
                asSystem = asSystem,
                includeMagiskDenyList = includeMagiskDenyList,
                savedEnabledState = savedEnabledState,
                currentUid = currentUid,
                timer = timer,
                extraSummary = extraSummary,
                partOutcomes = partOutcomes,
                timingSpans = timingSpans
            )
        }
        if (currentUid > 0 || runCatching { verifyInstalledAndResolveUid(pkg, userId, backend) > 0 }.getOrDefault(false)) {
            withContext(NonCancellable) {
                restorePostInstallMetadata()
            }
        } else if (cancelledDuringParts == null) {
            restorePostInstallMetadata()
        }
        if (cancelledDuringParts != null) throw cancelledDuringParts

        val savedKsFp = manifest.optString("keystore_fingerprint", "")
        val restoredPrivateData = partOutcomes.any {
            (it.partId == "data" || it.partId == "data_de") && it.status == PartOutcomeStatus.SUCCESS
        }
        if (restoredPrivateData && savedKsFp.isNotBlank() && savedKsFp != currentKeystoreFingerprint()) {
            extraSummary.add("cross-device KeyStore: app re-login may be needed")
            store.logTask(
                level = "INFO",
                category = "keystore",
                tag = "AppRestoreTask",
                message = "$pkg: Cross-device/ROM KeyStore hardware keys cannot migrate; apps using AndroidKeyStore tokens may prompt for re-login."
            )
        }
        onProgress(100, "restored", pkg)
        val failedCount = partOutcomes.count { it.status == PartOutcomeStatus.FAILED }
        val succeededCount = partOutcomes.count { it.status == PartOutcomeStatus.SUCCESS }
        val hasIssueSkips = partOutcomes.any {
            it.status == PartOutcomeStatus.SKIPPED && it.errorCode in UnifiedBackupPart.ISSUE_SKIP_CODES
        }
        val runStatus = when {
            failedCount == 0 && !hasIssueSkips && succeededCount > 0 -> OperationRunStatus.SUCCESS
            failedCount == 0 && hasIssueSkips && succeededCount > 0 -> OperationRunStatus.COMPLETED_WITH_ISSUES
            succeededCount > 0 -> OperationRunStatus.COMPLETED_WITH_ISSUES
            failedCount == 0 && partOutcomes.isNotEmpty() && partOutcomes.all { it.status == PartOutcomeStatus.SKIPPED } ->
                OperationRunStatus.COMPLETED_WITH_ISSUES
            else -> OperationRunStatus.FAILED
        }
        if (cfg.relaunchApps && !isBatchRestore && runStatus != OperationRunStatus.FAILED && savedEnabledState != 3 && resolvedTargetUserId == 0) {
            runCatching {
                context.packageManager.getLaunchIntentForPackage(pkg)?.let { intent ->
                    intent.addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
                    context.startActivity(intent)
                }
            }
        }
        val mergedSpans = linkedMapOf<String, Long>().apply {
            putAll(timingSpans)
            putAll(timer.toDurationMap())
        }
        val summary = if (extraSummary.isEmpty()) baseMsg else "$baseMsg + ${extraSummary.joinToString(", ")}"
        RevPrivilegedAppEngine.RestoreExecutionOutcome(
            summary = summary,
            partResults = partOutcomes,
            runStatus = runStatus,
            timingSpans = mergedSpans,
            stageTimings = timer.snapshot()
        )
    }
    outRes.onFailure { if (it is CancellationException) throw it }
    outRes
}
