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


    /**
     * Installs shared-library APKs from `<pkg>.libs` BEFORE installing `<pkg>.app` + `<pkg>.splits`.
     */
internal suspend fun SbaLiveEngine.restoreSharedLibsBeforeApk(
        store: RevVaultStore,
        apkDir: File,
        apkMeta: LocalMetadata,
        pkg: String,
        passphrase: String,
        installer: LocalPackageInstaller,
        silentBackend: com.revbackup.core.privilege.DaemonBackend?,
        targetUserId: Int,
        installMutex: Mutex?,
        stageParent: File,
        onProgress: (Int, String, String) -> Unit
    ) {
        val libsFile = SbaLayoutManager.findPartFile(apkDir, SbaContainerFormat.PART_LIBS, pkg) ?: return
        val stageDir = File(stageParent, ".sba_libs_${System.nanoTime()}").apply { mkdirs() }
        try {
            val libsPass = resolveCandidatePasswordForPart(
                store, pkg, passphrase, apkMeta.parts[SbaContainerFormat.PART_LIBS], libsFile
            ).ifEmpty { null }
            val libApks = extractApksFromSbaFile(libsFile, SbaContainerFormat.PART_LIBS, libsPass, stageDir)
            if (libApks.isEmpty()) return
            for ((libName, libFile) in libApks) {
                if (silentBackend != null) {
                    val block = suspend {
                        RevDaemonClient.installApks(
                            context = store.context,
                            backend = silentBackend,
                            packageName = "",
                            apkPaths = listOf(libFile.absolutePath),
                            installerPackage = "",
                            userId = targetUserId,
                            allowDowngrade = false,
                            grantRuntimePermissions = false
                        )
                    }
                    val res = if (installMutex != null) installMutex.withLock { block() } else block()
                    if (res.optBoolean("ok", false)) {
                        logRestoreItem(store, "INFO", pkg, "Installed shared library $libName before $pkg")
                    } else {
                        logRestoreItem(store, "WARN", pkg, "Shared library $libName install returned: ${res.optString("message")}")
                    }
                } else {
                    val block = suspend {
                        installer.installRawApkFiles(
                            packageName = "",
                            apkEntries = listOf(libName to libFile),
                            onProgress = onProgress
                        )
                    }
                    val res = if (installMutex != null) installMutex.withLock { block() } else block()
                    if (res.isSuccess) {
                        logRestoreItem(store, "INFO", pkg, "Installed shared library $libName before $pkg")
                    } else {
                        logRestoreItem(store, "WARN", pkg, "Shared library $libName install skipped: ${res.exceptionOrNull()?.message}")
                    }
                }
            }
        } finally {
            stageDir.deleteRecursively()
        }
    }

    /**
     * Clean root downgrade with `.downgrade` safety APK + CE/DE data backup,
     * `/Android/{data,obb,media}` rename safety, and rollback.
     */
internal suspend fun SbaLiveEngine.executeCleanRootDowngradeSba(
        store: RevVaultStore,
        pkg: String,
        backupParentDir: File,
        installedSnap: SbaLiveEngine.InstalledAppSnapshot,
        targetVersionCode: Long,
        stagedNewApkPaths: List<String>,
        effectiveInstaller: String,
        targetUserId: Int,
        backend: com.revbackup.core.privilege.DaemonBackend,
        grantAllPerms: Boolean,
        willOverwriteCeData: Boolean,
        willOverwriteDeData: Boolean = false,
        cfg: AppEngineConfig,
        installMutex: Mutex?,
        onProgress: (Int, String, String) -> Unit
    ): Result<String> {
        val context = store.context
        RevDaemonClient.forceStop(context, backend, pkg, targetUserId)
        val safetyDir = File(backupParentDir, ".downgrade").apply {
            deleteRecursively()
            mkdirs()
        }
        val savedSafetyApks = runCatching {
            val currentFiles = buildList {
                if (installedSnap.sourceDir.isNotBlank()) add("base_${installedSnap.versionCode}.apk" to File(installedSnap.sourceDir))
                installedSnap.splitSourceDirs.forEachIndexed { idx, sp ->
                    if (sp.isNotBlank()) add("split_${idx}_${File(sp).name}" to File(sp))
                }
            }
            if (currentFiles.isEmpty()) emptyList()
            else currentFiles.map { (dstName, srcFile) ->
                require(srcFile.isFile && srcFile.canRead() && srcFile.length() > 0L) {
                    "Installed APK unreadable: ${srcFile.absolutePath}"
                }
                val dst = File(safetyDir, dstName)
                FileInputStream(srcFile).use { inp ->
                    FileOutputStream(dst).use { out ->
                        inp.copyTo(out, 256 * 1024)
                        out.flush()
                        runCatching { out.fd.sync() }
                    }
                }
                require(dst.isFile && dst.length() == srcFile.length()) {
                    "Safety APK copy incomplete: ${dst.absolutePath}"
                }
                dst
            }
        }.getOrElse { emptyList() }

        if (savedSafetyApks.isEmpty()) {
            safetyDir.deleteRecursively()
            return Result.failure(
                IllegalStateException("ERR_DOWNGRADE_NO_SAFETY_APK: Refusing clean downgrade for $pkg because installed APK(s) could not be saved.")
            )
        }

        val ceDataPath = "/data/user/$targetUserId/$pkg"
        val deDataPath = "/data/user_de/$targetUserId/$pkg"
        val safetyDataSba = File(safetyDir, "$pkg.downgrade.sba")
        val ceBytes = RevDaemonClient.measurePathBytes(context, backend, ceDataPath).coerceAtLeast(0L)
        val deBytes = RevDaemonClient.measurePathBytes(context, backend, deDataPath).coerceAtLeast(0L)
        val safetySources = buildList {
            if (ceBytes > 0L) add(SbaContainerFormat.DAT_ENTRY_CE to ceDataPath)
            if (deBytes > 0L) add(SbaContainerFormat.DAT_ENTRY_DE to deDataPath)
        }
        val totalSafetyDataBytes = ceBytes + deBytes
        var safetySnapshotOk = safetySources.isEmpty()
        if (safetySources.isNotEmpty() && checkPartSpace(safetyDir, totalSafetyDataBytes, cfg, "Downgrade safety snapshot").isSuccess) {
            onProgress(32, "downgrade-safety-backup", pkg)
            val packRes = SbaDaemonBridge.packTreesViaFd(
                context = context,
                backend = backend,
                sourceDirs = safetySources,
                outputArchiveFile = safetyDataSba,
                excludeCache = true,
                zstdLevel = SbaContainerFormat.CompressionPreset.FASTEST.zstdLevel,
                passphrase = "",
                archiveMetaJson = SbaContainerFormat.buildAppDataMetaJson(
                    packageName = pkg,
                    entries = safetySources.map { it.first },
                    encrypted = false,
                    compressionPreset = SbaContainerFormat.CompressionPreset.FASTEST,
                    backupCache = false,
                    versionCode = installedSnap.versionCode,
                    versionName = installedSnap.versionName
                )
            )
            safetySnapshotOk = packRes.isSuccess && safetyDataSba.isFile && safetyDataSba.length() > 0L
        }

        // Preserve /Android/{data,obb,media}/<pkg> via atomic rename before uninstall
        val renamedExtDirs = mutableListOf<Pair<String, String>>() // orig -> backup
        val bkpStamp = System.currentTimeMillis()
        if (RevSecurityGuards.isValidPackageName(pkg)) {
            val extRoots = listOf(
                "/data/media/$targetUserId/Android/data/$pkg",
                "/data/media/$targetUserId/Android/obb/$pkg",
                "/data/media/$targetUserId/Android/media/$pkg"
            )
            for (orig in extRoots) {
                val bkp = "$orig.revbkp_$bkpStamp"
                val qOrig = com.revbackup.core.privilege.RootShell.shellSingleQuote(orig)
                val qBkp = com.revbackup.core.privilege.RootShell.shellSingleQuote(bkp)
                val mvRes = com.revbackup.core.privilege.RootShell.execRoot(
                    "if [ -d $qOrig ] && [ ! -e $qBkp ]; then mv $qOrig $qBkp; fi",
                    timeoutSec = 8
                )
                if (mvRes.ok) {
                    val checkMoved = com.revbackup.core.privilege.RootShell.execRoot("test -d $qBkp", timeoutSec = 5)
                    if (checkMoved.ok) renamedExtDirs.add(orig to bkp)
                }
            }
        }

        suspend fun restoreRenamedExtDirs() {
            for ((orig, bkp) in renamedExtDirs) {
                val qOrig = com.revbackup.core.privilege.RootShell.shellSingleQuote(orig)
                val qBkp = com.revbackup.core.privilege.RootShell.shellSingleQuote(bkp)
                com.revbackup.core.privilege.RootShell.execRoot(
                    "if [ -d $qBkp ]; then rm -rf $qOrig && mv $qBkp $qOrig; fi",
                    timeoutSec = 10
                )
            }
        }

        suspend fun unpackSafetyDataIfNeeded(forceDe: Boolean) {
            if (!safetyDataSba.isFile || safetyDataSba.length() <= 0L) return
            val uidNow = RevDaemonClient.queryPackageState(context, backend, pkg, targetUserId).optInt("uid", -1)
            if (uidNow <= 0) return
            val targets = buildList {
                if (ceBytes > 0L && (!willOverwriteCeData || forceDe)) {
                    val curCe = RevDaemonClient.measurePathBytes(context, backend, ceDataPath)
                    if (curCe <= 4096L) add(SbaContainerFormat.DAT_ENTRY_CE to ceDataPath)
                }
                if (deBytes > 0L && (!willOverwriteDeData || forceDe)) {
                    val curDe = RevDaemonClient.measurePathBytes(context, backend, deDataPath)
                    if (curDe <= 4096L) add(SbaContainerFormat.DAT_ENTRY_DE to deDataPath)
                }
            }
            if (targets.isNotEmpty()) {
                SbaDaemonBridge.unpackTreesViaFd(
                    context = context,
                    backend = backend,
                    inputArchiveFile = safetyDataSba,
                    targets = targets,
                    passphrase = "",
                    targetUid = uidNow,
                    targetGid = uidNow,
                    cacheGid = RevPosixFs.computeCacheGidForUid(uidNow),
                    restoreSelinux = false
                )
            }
        }

        onProgress(38, "uninstalling-newer", pkg)
        // Full uninstall only when safety CE+DE snapshot succeeded (clears packages.xml versionCode on Android 14+);
        // otherwise use keep-data uninstall (-k) to protect existing user data.
        val uninstCode = if (safetySnapshotOk) {
            RevDaemonClient.uninstallPackage(context, backend, pkg, targetUserId)
        } else {
            RevDaemonClient.uninstallPackageKeepData(context, backend, pkg, targetUserId)
        }
        if (uninstCode != 0) {
            restoreRenamedExtDirs()
            safetyDir.deleteRecursively()
            return Result.failure(
                IllegalStateException("ERR_DOWNGRADE_UNINSTALL: Failed to uninstall $pkg for downgrade (exit $uninstCode)")
            )
        }

        onProgress(45, "installing-older", pkg)
        val installBlock = suspend {
            RevDaemonClient.installApks(
                context = context,
                backend = backend,
                packageName = pkg,
                apkPaths = stagedNewApkPaths,
                installerPackage = effectiveInstaller,
                userId = targetUserId,
                allowDowngrade = false,
                grantRuntimePermissions = grantAllPerms
            )
        }
        val installRes = if (installMutex != null) installMutex.withLock { installBlock() } else installBlock()
        val afterSnap = queryInstalledSnapshot(context, pkg, targetUserId, backend)
        if (installRes.optBoolean("ok", false) && afterSnap.installed &&
            (targetVersionCode <= 0L || afterSnap.versionCode <= 0L || afterSnap.versionCode == targetVersionCode)
        ) {
            runCatching { unpackSafetyDataIfNeeded(forceDe = false) }
            restoreRenamedExtDirs()
            safetyDir.deleteRecursively()
            logRestoreItem(store, "INFO", pkg, "Downgraded $pkg cleanly (v${installedSnap.versionCode} -> v$targetVersionCode)")
            return Result.success("App downgraded to v$targetVersionCode")
        }

        val installErr = installRes.optString("message", "downgrade install failed")
        onProgress(50, "rolling-back-downgrade", pkg)
        val rbBlock = suspend {
            RevDaemonClient.installApks(
                context = context,
                backend = backend,
                packageName = pkg,
                apkPaths = savedSafetyApks.map { it.absolutePath },
                installerPackage = effectiveInstaller,
                userId = targetUserId,
                allowDowngrade = true,
                grantRuntimePermissions = grantAllPerms
            )
        }
        val rbRes = if (installMutex != null) installMutex.withLock { rbBlock() } else rbBlock()
        val rbSnap = queryInstalledSnapshot(context, pkg, targetUserId, backend)
        return if (rbRes.optBoolean("ok", false) && rbSnap.installed) {
            runCatching { unpackSafetyDataIfNeeded(forceDe = true) }
            restoreRenamedExtDirs()
            safetyDir.deleteRecursively()
            logRestoreItem(store, "WARN", pkg, "Downgrade failed ($installErr); rolled back to v${installedSnap.versionCode}")
            Result.failure(
                IllegalStateException("ERR_DOWNGRADE_INSTALL: Downgrade of $pkg to v$targetVersionCode failed ($installErr); rolled back safely to v${installedSnap.versionCode}")
            )
        } else {
            restoreRenamedExtDirs()
            val rbErr = rbRes.optString("message", "rollback failed")
            logRestoreItem(store, "ERROR", pkg, "Downgrade failed ($installErr) and rollback failed ($rbErr); safety copy preserved at ${safetyDir.absolutePath}")
            Result.failure(
                IllegalStateException("ERR_DOWNGRADE_ROLLBACK_FAILED: Downgrade failed ($installErr) and rollback failed ($rbErr). Safety copy preserved at ${safetyDir.absolutePath}")
            )
        }
    }

internal suspend fun SbaLiveEngine.restoreAppLocalSbaImpl(
        store: RevVaultStore,
        dir: File,
        passphrase: String,
        selectedItems: Set<BackupItemType>,
        installer: LocalPackageInstaller,
        silentBackend: com.revbackup.core.privilege.DaemonBackend? = null,
        installerPackage: String = "",
        allowDowngrade: Boolean = false,
        inPlaceDowngrade: Boolean = false,
        deepSpoof: Boolean = false,
        allowInteractiveFallback: Boolean = false,
        isBatchRestore: Boolean = false,
        hasDependentParts: Boolean = false,
        targetUserId: Int = 0,
        installMutex: Mutex? = null,
        onProgress: (Int, String, String) -> Unit
    ): Result<RevPrivilegedAppEngine.RestoreExecutionOutcome> = withContext(Dispatchers.IO) {
        val context = store.context
        val timer = StageTimer()
        try {
            coroutineContext.ensureActive()
            val metaCandidates = store.resolveCandidatePasswords(dir.parentFile?.name.orEmpty(), passphrase)
            val meta = SbaLayoutManager.readMetadata(dir, passphrase = passphrase, candidatePassphrases = metaCandidates)
            val pkg = meta.packageName.ifBlank { dir.parentFile?.name.orEmpty() }
            val isDaemonRoot = silentBackend != null && RevDaemonClient.isDaemonRootUid(context, silentBackend)
            val skipReason = RevSecurityGuards.skipReasonForPackage(
                packageName = pkg,
                activeMode = when {
                    isDaemonRoot -> PrivilegeMode.ROOT
                    silentBackend != null -> PrivilegeMode.SHIZUKU
                    else -> PrivilegeMode.STANDARD
                },
                selfPackage = context.packageName,
                shizukuBackendActive = silentBackend == com.revbackup.core.privilege.DaemonBackend.SHIZUKU
            )
            if (skipReason != null) error("ERR_SKIPPED_PACKAGE: $skipReason")

            val cfg = store.readConfig()
            val wantedKeys = (if (selectedItems.isEmpty()) setOf(BackupItemType.APK) else selectedItems)
                .map { it.apiKey }.toSet()
            val effectiveHasOtherParts = hasDependentParts || (wantedKeys - "apk").isNotEmpty()
            val partOutcomes = mutableListOf<PartOutcome>()
            val summaryParts = mutableListOf<String>()

            // Check hidden package before touching APK or data when elevated verification is available
            val installedSnap = queryInstalledSnapshot(context, pkg, targetUserId, silentBackend)
            if (silentBackend != null && targetUserId == 0 && installedSnap.hidden && installedSnap.installed) {
                error(hiddenPackageErrorMessage(pkg))
            }

            if (silentBackend == null) {
                for (privKey in listOf("data", "data_de", "permissions", "ssaid", "profiles")) {
                    if (privKey in wantedKeys) {
                        partOutcomes.add(
                            PartOutcome(
                                partId = privKey,
                                label = privKey.uppercase(),
                                status = PartOutcomeStatus.SKIPPED,
                                errorCode = "ERR_PRIVILEGE_REQUIRED",
                                errorMessage = "${privKey.uppercase()} restore requires Root or Shizuku"
                            )
                        )
                    }
                }
            }

            if ("apk" in wantedKeys) {
                coroutineContext.ensureActive()
                val t0 = System.currentTimeMillis()
                var apkSourceDir = dir
                var apkSourceMeta = meta
                var appFile = SbaLayoutManager.findPartFile(dir, SbaContainerFormat.PART_APP, pkg)
                var legacyFallbackZip: File? = null

                // When chosen backup has no APK, locate newest sibling backup with an APK!
                if (appFile == null) {
                    val fallbackDir = SbaLayoutManager.findFallbackApkBackupDir(store.allBackupRoots(), pkg, dir)
                    if (fallbackDir != null) {
                        if (SbaLayoutManager.isSbaBackupDir(fallbackDir) && !SbaLayoutManager.isLegacyBackupDir(fallbackDir)) {
                            appFile = SbaLayoutManager.findPartFile(fallbackDir, SbaContainerFormat.PART_APP, pkg)
                            if (appFile != null) {
                                apkSourceDir = fallbackDir
                                apkSourceMeta = runCatching {
                                    SbaLayoutManager.readMetadata(fallbackDir, passphrase = passphrase, candidatePassphrases = metaCandidates)
                                }.getOrDefault(meta)
                            }
                        } else if (File(fallbackDir, "apk.zip").isFile) {
                            legacyFallbackZip = File(fallbackDir, "apk.zip")
                            apkSourceDir = fallbackDir
                        }
                        if (appFile != null || legacyFallbackZip != null) {
                            val fbMsg = "No APK in backup ${dir.name}. Installing APK from backup ${fallbackDir.name}"
                            logRestoreItem(store, "INFO", pkg, fbMsg)
                            summaryParts.add(fbMsg)
                        }
                    }
                }

                if (appFile == null && legacyFallbackZip == null) {
                    if (installedSnap.installed && effectiveHasOtherParts) {
                        val msg = "No APK in backup; continuing restore onto installed $pkg"
                        summaryParts.add(msg)
                        partOutcomes.add(PartOutcome("apk", "APK", PartOutcomeStatus.SKIPPED, durationMs = System.currentTimeMillis() - t0, errorCode = "ERR_MISSING_PART", errorMessage = msg))
                    } else {
                        partOutcomes.add(
                            PartOutcome("apk", "APK", PartOutcomeStatus.FAILED, durationMs = System.currentTimeMillis() - t0, errorCode = "ERR_MISSING_PART", errorMessage = "No APK found in ${dir.name} or any other backup of $pkg")
                        )
                    }
                } else {
                    val backupVc = apkSourceMeta.versionCode
                    val isSameApk = appFile != null && isSameInstalledApk(installedSnap, apkSourceDir, apkSourceMeta, pkg, appFile)
                    val isDowngrade = installedSnap.installed && installedSnap.versionCode > 0L && backupVc > 0L && backupVc < installedSnap.versionCode
                    val effAllowDowngrade = allowDowngrade || (isBatchRestore && cfg.allowBatchApkDowngrades)
                    val effInPlaceDowngrade = inPlaceDowngrade || cfg.inPlaceApkDowngrades
                    val grantAllOnInstall = silentBackend != null && cfg.runtimePermissionsRestoreMode.equals("all", ignoreCase = true)
                    val effInstaller = when {
                        installerPackage.isNotBlank() -> installerPackage
                        deepSpoof && isDaemonRoot -> com.revbackup.core.daemon.InstallSourceVerifier.PLAY_STORE_PACKAGE
                        else -> cfg.resolveTargetInstaller(
                            spoofInstallerRequested = false,
                            fallbackInstaller = apkSourceMeta.installerPackage
                        )
                    }
                    val playSourceMismatchOnSameApk = isSameApk &&
                        isDaemonRoot &&
                        targetUserId == 0 &&
                        effInstaller == com.revbackup.core.daemon.InstallSourceVerifier.PLAY_STORE_PACKAGE &&
                        com.revbackup.core.daemon.InstallSourceVerifier.verifyInstalledSource(
                            context.packageManager,
                            pkg,
                            effInstaller
                        ) != null
                    if (playSourceMismatchOnSameApk) {
                        logRestoreItem(store, "INFO", pkg, "Installed APK install source does not match $effInstaller; reinstalling via installer proxy")
                    }

                    if (isSameApk && !effInPlaceDowngrade && !playSourceMismatchOnSameApk) {
                        val msg = "Skipped APK install: identical version & size already installed (v$backupVc)"
                        store.logTask("AppRestoreTask", msg)
                        summaryParts.add(msg)
                        partOutcomes.add(
                            PartOutcome("apk", "APK", PartOutcomeStatus.SKIPPED, durationMs = System.currentTimeMillis() - t0, errorCode = "ERR_SAME_VERSION", errorMessage = msg)
                        )
                    } else if (isDowngrade && installedSnap.isSystem) {
                        val msg = "Skipped APK installation. System apps must not be downgraded!"
                        logRestoreItem(store, "WARN", pkg, msg)
                        summaryParts.add(msg)
                        partOutcomes.add(
                            PartOutcome("apk", "APK", PartOutcomeStatus.SKIPPED, durationMs = System.currentTimeMillis() - t0, errorCode = "ERR_SYSTEM_APP_DOWNGRADE", errorMessage = msg)
                        )
                    } else if (isDowngrade && !effAllowDowngrade) {
                        val msg = "Skipped APK install: installed v${installedSnap.versionCode} is newer than backup v$backupVc"
                        store.logTask("AppRestoreTask", msg, level = "WARN")
                        if (effectiveHasOtherParts) {
                            summaryParts.add(msg)
                            partOutcomes.add(
                                PartOutcome("apk", "APK", PartOutcomeStatus.SKIPPED, durationMs = System.currentTimeMillis() - t0, errorCode = "ERR_APK_DOWNGRADE_SKIPPED", errorMessage = msg)
                            )
                        } else {
                            partOutcomes.add(
                                PartOutcome("apk", "APK", PartOutcomeStatus.FAILED, durationMs = System.currentTimeMillis() - t0, errorCode = "ERR_APK_DOWNGRADE", errorMessage = "$msg. Enable APK downgrade to proceed.")
                            )
                        }
                    } else {
                        val stageParent = resolveShizukuReadableStageParent(store, silentBackend)
                        val splitsFile = if (legacyFallbackZip == null) SbaLayoutManager.findPartFile(apkSourceDir, SbaContainerFormat.PART_SPLITS, pkg) else null
                        val estApkBytes = (appFile?.length() ?: legacyFallbackZip?.length() ?: 0L) + (splitsFile?.length() ?: 0L)
                        store.logTask("AppRestoreTask", "Restoring app (~${RevVaultStore.formatBytes(estApkBytes)})")
                        checkPartSpace(Environment.getDataDirectory(), estApkBytes, cfg, "APK").getOrThrow()

                        // 1a. Shared library APKs (<pkg>.libs) BEFORE main APK
                        if (legacyFallbackZip == null) {
                            restoreSharedLibsBeforeApk(
                                store = store,
                                apkDir = apkSourceDir,
                                apkMeta = apkSourceMeta,
                                pkg = pkg,
                                passphrase = passphrase,
                                installer = installer,
                                silentBackend = silentBackend,
                                targetUserId = targetUserId,
                                installMutex = installMutex,
                                stageParent = stageParent,
                                onProgress = onProgress
                            )
                        }

                        val isRawApk = appFile != null && SbaLayoutManager.hasApkZipMagic(appFile)
                        val shizukuCanReadDirect = silentBackend != com.revbackup.core.privilege.DaemonBackend.SHIZUKU ||
                            !appFile?.absolutePath.orEmpty().startsWith("/data/user/")

                        val installResult: Result<String> = if (isRawApk && appFile != null && splitsFile == null && !isDowngrade && shizukuCanReadDirect) {
                            // Fast path: stream raw <pkg>.app straight into PackageInstaller session!
                            if (silentBackend == null) {
                                val block = suspend {
                                    installer.installRawApkFiles(
                                        packageName = pkg,
                                        apkEntries = listOf("base.apk" to appFile),
                                        onProgress = onProgress,
                                        expectedVersionCode = backupVc,
                                        installerPackage = effInstaller
                                    )
                                }
                                if (installMutex != null) installMutex.withLock { block() } else block()
                            } else {
                                val block = suspend {
                                    RevDaemonClient.installApks(
                                        context = context,
                                        backend = silentBackend,
                                        packageName = pkg,
                                        apkPaths = listOf(appFile.absolutePath),
                                        installerPackage = effInstaller,
                                        userId = targetUserId,
                                        allowDowngrade = false,
                                        grantRuntimePermissions = grantAllOnInstall
                                    )
                                }
                                val daemonRes = if (installMutex != null) installMutex.withLock { block() } else block()
                                val warnMsg = daemonRes.optString("warning", "")
                                if (warnMsg.isNotBlank()) logRestoreItem(store, "WARN", pkg, warnMsg)
                                if (daemonRes.optBoolean("ok", false)) {
                                    val via = daemonRes.optString("via", "").ifBlank { "binder" }
                                    logRestoreItem(store, "INFO", pkg, "Installed $pkg silently via $via (raw APK, installer=$effInstaller)")
                                    Result.success("App installed")
                                } else {
                                    val baseErr = daemonRes.optString("message", "Silent APK install failed")
                                    val abiNote = if (baseErr.contains("NO_MATCHING_ABIS", ignoreCase = true)) {
                                        com.revbackup.core.installer.ApkRestoreDiagnostics.formatAbiMismatchDetail(
                                            listOf(appFile),
                                            Build.SUPPORTED_ABIS.toList()
                                        )?.let { " [$it]" }.orEmpty()
                                    } else ""
                                    val finalErr = "$baseErr$abiNote"
                                    if (allowInteractiveFallback && targetUserId == 0) {
                                        logRestoreItem(store, "WARN", pkg, "Silent install failed ($finalErr); trying interactive installer fallback")
                                        installer.installRawApkFiles(
                                            packageName = pkg,
                                            apkEntries = listOf("base.apk" to appFile),
                                            onProgress = onProgress,
                                            expectedVersionCode = backupVc,
                                            installerPackage = effInstaller
                                        )
                                    } else {
                                        Result.failure(IllegalStateException(finalErr))
                                    }
                                }
                            }
                        } else {
                            checkPartSpace(stageParent, estApkBytes, cfg, "APK staging").getOrThrow()
                            val stageDir = File(stageParent, ".sba_apk_${System.nanoTime()}").apply { mkdirs() }
                            try {
                                val stagedApkFiles = mutableListOf<Pair<String, File>>()
                                if (legacyFallbackZip != null) {
                                    stagedApkFiles.addAll(extractLegacyZipApks(legacyFallbackZip, stageDir))
                                } else if (appFile != null) {
                                    if (isRawApk && shizukuCanReadDirect) {
                                        stagedApkFiles.add("base.apk" to appFile)
                                    } else if (isRawApk) {
                                        val copied = File(stageDir, "base.apk")
                                        appFile.copyTo(copied, overwrite = true)
                                        stagedApkFiles.add("base.apk" to copied)
                                    } else {
                                        val appPass = resolveCandidatePasswordForPart(
                                            store, pkg, passphrase, apkSourceMeta.parts[SbaContainerFormat.PART_APP], appFile
                                        ).ifEmpty { null }
                                        stagedApkFiles.addAll(extractApksFromSbaFile(appFile, SbaContainerFormat.PART_APP, appPass, stageDir))
                                    }
                                    if (splitsFile != null) {
                                        val spPass = resolveCandidatePasswordForPart(
                                            store, pkg, passphrase, apkSourceMeta.parts[SbaContainerFormat.PART_SPLITS], splitsFile
                                        ).ifEmpty { null }
                                        stagedApkFiles.addAll(extractApksFromSbaFile(splitsFile, SbaContainerFormat.PART_SPLITS, spPass, stageDir))
                                    }
                                }
                                // Filter out split APKs whose versionCode differs from base APK (Swift Backup parity)
                                if (stagedApkFiles.size > 1 && backupVc > 0L) {
                                    val baseEntry = stagedApkFiles.first()
                                    val splitEntries = stagedApkFiles.drop(1)
                                    val (keptSplits, splitWarnings) = com.revbackup.core.installer.ApkRestoreDiagnostics.filterMismatchedVersionSplits(
                                        baseVersionCode = backupVc,
                                        splitEntries = splitEntries,
                                        readVersionCode = { f ->
                                            runCatching {
                                                val info = context.packageManager.getPackageArchiveInfo(f.absolutePath, 0)
                                                if (info == null) null
                                                else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) info.longVersionCode
                                                else @Suppress("DEPRECATION") info.versionCode.toLong()
                                            }.getOrNull()
                                        }
                                    )
                                    for (w in splitWarnings) {
                                        logRestoreItem(store, "WARN", pkg, w)
                                    }
                                    if (keptSplits.size != splitEntries.size) {
                                        stagedApkFiles.clear()
                                        stagedApkFiles.add(baseEntry)
                                        stagedApkFiles.addAll(keptSplits)
                                    }
                                }
                                if (stagedApkFiles.isEmpty()) {
                                    Result.failure(IllegalStateException("ERR_NO_APK: No APK files extracted for $pkg"))
                                } else if (silentBackend == null) {
                                    val block = suspend {
                                        installer.installRawApkFiles(
                                            packageName = pkg,
                                            apkEntries = stagedApkFiles,
                                            onProgress = onProgress,
                                            expectedVersionCode = backupVc,
                                            installerPackage = effInstaller
                                        )
                                    }
                                    if (installMutex != null) installMutex.withLock { block() } else block()
                                } else if (isDowngrade && isDaemonRoot && !effInPlaceDowngrade) {
                                    executeCleanRootDowngradeSba(
                                        store = store,
                                        pkg = pkg,
                                        backupParentDir = dir.parentFile ?: store.backupsRoot,
                                        installedSnap = installedSnap,
                                        targetVersionCode = backupVc,
                                        stagedNewApkPaths = stagedApkFiles.map { it.second.absolutePath },
                                        effectiveInstaller = effInstaller,
                                        targetUserId = targetUserId,
                                        backend = silentBackend,
                                        grantAllPerms = grantAllOnInstall,
                                        willOverwriteCeData = "data" in wantedKeys && SbaLayoutManager.findPartFile(dir, SbaContainerFormat.PART_DAT, pkg) != null,
                                        willOverwriteDeData = "data_de" in wantedKeys && SbaLayoutManager.findPartFile(dir, SbaContainerFormat.PART_DAT, pkg) != null,
                                        cfg = cfg,
                                        installMutex = installMutex,
                                        onProgress = onProgress
                                    )
                                } else {
                                    suspend fun runSilentInstall(entries: List<Pair<String, File>>): org.json.JSONObject {
                                        val paths = entries.map { it.second.absolutePath }
                                        val block = suspend {
                                            RevDaemonClient.installApks(
                                                context = context,
                                                backend = silentBackend,
                                                packageName = pkg,
                                                apkPaths = paths,
                                                installerPackage = effInstaller,
                                                userId = targetUserId,
                                                allowDowngrade = isDowngrade && effAllowDowngrade,
                                                grantRuntimePermissions = grantAllOnInstall
                                            )
                                        }
                                        return if (installMutex != null) installMutex.withLock { block() } else block()
                                    }
                                    var activeEntries = stagedApkFiles.toList()
                                    var daemonRes = runSilentInstall(activeEntries)
                                    if (!daemonRes.optBoolean("ok", false) && activeEntries.size > 1) {
                                        val firstErr = daemonRes.optString("message", "")
                                        val badSplit = com.revbackup.core.installer.ApkRestoreDiagnostics.extractFailingSplitName(
                                            errorMessage = firstErr,
                                            stagedSplitNames = activeEntries.drop(1).map { it.first }
                                        )
                                        if (badSplit != null) {
                                            logRestoreItem(store, "WARN", pkg, "Excluding failing split $badSplit and retrying install once")
                                            activeEntries = activeEntries.filterNot { it.first == badSplit }
                                            daemonRes = runSilentInstall(activeEntries)
                                        }
                                    }
                                    val warnMsg = daemonRes.optString("warning", "")
                                    if (warnMsg.isNotBlank()) logRestoreItem(store, "WARN", pkg, warnMsg)
                                    if (daemonRes.optBoolean("ok", false)) {
                                        val via = daemonRes.optString("via", "").ifBlank { "binder" }
                                        logRestoreItem(store, "INFO", pkg, "Installed $pkg silently via $via (${activeEntries.size} APK(s), installer=$effInstaller)")
                                        Result.success(if (activeEntries.size > 1) "App installed (${activeEntries.size} APKs)" else "App installed")
                                    } else {
                                        val baseErr = daemonRes.optString("message", "Silent APK install failed")
                                        val abiNote = if (baseErr.contains("NO_MATCHING_ABIS", ignoreCase = true)) {
                                            com.revbackup.core.installer.ApkRestoreDiagnostics.formatAbiMismatchDetail(
                                                activeEntries.map { it.second },
                                                Build.SUPPORTED_ABIS.toList()
                                            )?.let { " [$it]" }.orEmpty()
                                        } else ""
                                        val finalErr = "$baseErr$abiNote"
                                        if (allowInteractiveFallback && targetUserId == 0) {
                                            logRestoreItem(store, "WARN", pkg, "Silent install failed ($finalErr); trying interactive installer fallback")
                                            installer.installRawApkFiles(
                                                packageName = pkg,
                                                apkEntries = activeEntries,
                                                onProgress = onProgress,
                                                expectedVersionCode = backupVc,
                                                installerPackage = effInstaller
                                            )
                                        } else {
                                            Result.failure(IllegalStateException(finalErr))
                                        }
                                    }
                                }
                            } finally {
                                stageDir.deleteRecursively()
                            }
                        }
                        val processedLen = appFile?.length() ?: legacyFallbackZip?.length() ?: 0L
                        installResult.onSuccess { msg ->
                            store.logTask("AppRestoreTask", "App installed")
                            summaryParts.add(msg)
                            partOutcomes.add(PartOutcome("apk", "APK", PartOutcomeStatus.SUCCESS, processedLen, System.currentTimeMillis() - t0))
                        }.onFailure { err ->
                            if (err is CancellationException) throw err
                            val rawMsg = err.message.orEmpty().ifBlank { "APK install failed (${err.javaClass.simpleName})" }
                            val code = if (rawMsg.startsWith("ERR_")) rawMsg.substringBefore(":") else "ERR_INSTALL"
                            val cleanMsg = rawMsg.removePrefix("$code:").trim().ifBlank { rawMsg }
                            summaryParts.add("APK: $code: $cleanMsg")
                            logRestoreItem(store, "ERROR", pkg, "APK: $code: $cleanMsg")
                            partOutcomes.add(PartOutcome("apk", "APK", PartOutcomeStatus.FAILED, 0L, System.currentTimeMillis() - t0, code, rawMsg))
                        }
                    }
                }
            }

            // Local non-daemon restore of external / obb / media when requested directly
            if (silentBackend == null) {
                val extRoot = Environment.getExternalStorageDirectory()
                if (extRoot != null) {
                    val localExtras = listOf(
                        Triple("external", SbaContainerFormat.PART_EXTDAT, "Android/data/$pkg"),
                        Triple("obb", SbaContainerFormat.PART_EXP, "Android/obb/$pkg"),
                        Triple("media", SbaContainerFormat.PART_MED, "Android/media/$pkg")
                    )
                    for ((key, partCode, relSub) in localExtras) {
                        coroutineContext.ensureActive()
                        if (key !in wantedKeys) continue
                        val partFile = SbaLayoutManager.findPartFile(dir, partCode, pkg) ?: continue
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R && (key == "external" || key == "obb")) {
                            partOutcomes.add(
                                PartOutcome(
                                    partId = key,
                                    label = partCode.uppercase(),
                                    status = PartOutcomeStatus.SKIPPED,
                                    errorCode = "ERR_PRIVILEGE_REQUIRED",
                                    errorMessage = "Android 11+ restricts ${relSub.substringBeforeLast('/')}; enable Root or Shizuku"
                                )
                            )
                            continue
                        }
                        val t0 = System.currentTimeMillis()
                        val estRaw = meta.parts[partCode]?.sizeMirrored?.takeIf { it > 0L } ?: partFile.length()
                        val spaceRes = checkPartSpace(extRoot, estRaw, cfg, partCode.uppercase())
                        if (spaceRes.isFailure) {
                            val msg = spaceRes.exceptionOrNull()?.message.orEmpty()
                                .removePrefix("ERR_LOW_SPACE:").trim()
                                .ifBlank { "Insufficient free space" }
                            summaryParts.add("${partCode.uppercase()}: ERR_LOW_SPACE: $msg")
                            logRestoreItem(store, "ERROR", pkg, "${partCode.uppercase()}: ERR_LOW_SPACE: $msg")
                            partOutcomes.add(
                                PartOutcome(key, partCode.uppercase(), PartOutcomeStatus.FAILED, 0L, System.currentTimeMillis() - t0, "ERR_LOW_SPACE", msg)
                            )
                            continue
                        }
                        val partPass = resolveCandidatePasswordForPart(store, pkg, passphrase, meta.parts[partCode], partFile)
                            .ifEmpty { null }
                        val dstDir = File(extRoot, relSub)
                        onProgress(75, "unpacking-sba-$partCode", pkg)
                        try {
                            timer.measure(partCode) {
                                SbaContainerReader.streamEntry(partFile, partCode, partPass) { _, tarStream ->
                                    SbaTarStream.extractStreamToDirectory(tarStream, dstDir)
                                }
                            }
                            partOutcomes.add(
                                PartOutcome(key, partCode.uppercase(), PartOutcomeStatus.SUCCESS, partFile.length(), System.currentTimeMillis() - t0)
                            )
                        } catch (ce: CancellationException) {
                            throw ce
                        } catch (err: Throwable) {
                            val code = "ERR_SBA_${partCode.uppercase()}"
                            val msg = err.message.orEmpty().ifBlank { "Failed to unpack ${partCode.uppercase()} (${err.javaClass.simpleName})" }
                            summaryParts.add("${partCode.uppercase()}: $code: $msg")
                            logRestoreItem(store, "ERROR", pkg, "${partCode.uppercase()}: $code: $msg")
                            partOutcomes.add(
                                PartOutcome(key, partCode.uppercase(), PartOutcomeStatus.FAILED, 0L, System.currentTimeMillis() - t0, code, msg)
                            )
                        }
                    }
                }
            }

            val anyFailed = partOutcomes.any { it.status == PartOutcomeStatus.FAILED }
            val anySucceeded = partOutcomes.any { it.status == PartOutcomeStatus.SUCCESS }
            val status = when {
                anyFailed && !anySucceeded -> OperationRunStatus.FAILED
                anyFailed -> OperationRunStatus.COMPLETED_WITH_ISSUES
                else -> OperationRunStatus.SUCCESS
            }
            Result.success(
                RevPrivilegedAppEngine.RestoreExecutionOutcome(
                    summary = summaryParts.joinToString("; ").ifBlank { "SBA restore completed for $pkg" },
                    partResults = partOutcomes,
                    runStatus = status,
                    timingSpans = timer.toDurationMap()
                )
            )
        } catch (ce: CancellationException) {
            throw ce
        } catch (t: Throwable) {
            Result.failure(t)
        }
    }
