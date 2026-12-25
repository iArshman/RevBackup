package com.revbackup.core.engine.restore

import android.content.Context
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.content.pm.PermissionInfo
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.drawable.BitmapDrawable
import android.os.Build
import android.os.Environment
import android.os.StatFs
import com.revbackup.core.api.RevFormatters
import com.revbackup.core.archive.RevArchiveEngine
import com.revbackup.core.archive.RevPosixFs
import com.revbackup.core.crypto.RevPasswordKeyring
import com.revbackup.core.crypto.RevRecoveryKit
import com.revbackup.core.crypto.RevVaultCrypto
import com.revbackup.core.daemon.RevDaemonClient
import com.revbackup.core.installer.LocalPackageInstaller
import com.revbackup.core.model.*
import com.revbackup.core.privilege.PrivilegeProvider
import com.revbackup.core.privilege.RootShell
import com.revbackup.core.privilege.StandardPrivilegeProvider
import com.revbackup.core.sba.RevNativeBridge
import com.revbackup.core.sba.SbaLayoutManager
import com.revbackup.core.sba.SbaLiveEngine
import com.revbackup.core.security.RevSecurityGuards
import com.revbackup.core.store.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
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
import java.security.DigestOutputStream
import java.security.MessageDigest
import java.util.zip.Deflater
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream
import javax.crypto.AEADBadTagException
import com.revbackup.core.engine.backup.RevAppBackupEngine
import com.revbackup.core.engine.common.RevPrivilegedAppEngine
import com.revbackup.core.engine.common.StageTimer


internal suspend fun RevAppBackupEngine.restoreAppApkStage(
    pkg: String,
    dir: File,
    passphrase: String,
    oldPasses: List<String>,
    encrypted: Boolean,
    unifiedMf: UnifiedManifest,
    rawManifest: JSONObject,
    cfg: AppEngineConfig,
    effectiveUserId: Int,
    effectiveHasDependentParts: Boolean,
    wantedKeys: Set<String>,
    installer: LocalPackageInstaller,
    silentBackend: com.revbackup.core.privilege.DaemonBackend?,
    installerPackage: String,
    allowDowngrade: Boolean,
    inPlaceDowngrade: Boolean,
    allowInteractiveFallback: Boolean,
    installMutex: Mutex?,
    stageDir: File,
    timer: StageTimer,
    summaryParts: MutableList<String>,
    partOutcomes: MutableList<PartOutcome>,
    timingSpans: LinkedHashMap<String, Long>,
    workingPassRef: Array<String>,
    onProgress: (Int, String, String) -> Unit
): RevPrivilegedAppEngine.RestoreExecutionOutcome? {
        val apkStart = System.currentTimeMillis()
        val installedInTargetUser = if (effectiveUserId != 0 && silentBackend != null) {
            RevDaemonClient.queryPackageState(context, silentBackend, pkg, effectiveUserId).optBoolean("installed", false)
        } else {
            true
        }
        val installedPi = if (!installedInTargetUser) {
            null
        } else {
            runCatching {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    store.env.packageManager.getPackageInfo(pkg, PackageManager.PackageInfoFlags.of(0L))
                } else {
                    @Suppress("DEPRECATION")
                    store.env.packageManager.getPackageInfo(pkg, 0)
                }
            }.getOrNull()
        }
        val installedVc = if (installedPi == null) {
            -1L
        } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            installedPi.longVersionCode
        } else {
            @Suppress("DEPRECATION")
            installedPi.versionCode.toLong()
        }
        val isInstalledSystemApp = installedPi?.applicationInfo?.let { ai ->
            (ai.flags and android.content.pm.ApplicationInfo.FLAG_SYSTEM) != 0
        } ?: false
        val backupVc = unifiedMf.appMeta?.versionCode ?: 0L
        val backupApkSize = rawManifest.optLong("apk_size_bytes", 0L)
        val installedApkSize = installedPi?.applicationInfo?.sourceDir
            ?.takeIf { it.isNotBlank() }
            ?.let { runCatching { File(it).length() }.getOrDefault(0L) } ?: 0L
        val isSameVersion = installedVc > 0L && backupVc > 0L && installedVc == backupVc &&
            (backupApkSize <= 0L || installedApkSize <= 0L || backupApkSize == installedApkSize)
        val isDowngrade = installedVc > 0L && backupVc > 0L && backupVc < installedVc

        // Skip APK install when the exact same version (+ size when known) is already installed.
        if (isSameVersion && !inPlaceDowngrade) {
            val skipMsg = "Skipped APK installation: same version (v$installedVc) is already installed"
            val apkDt = System.currentTimeMillis() - apkStart
            timingSpans["apk"] = apkDt
            timer.record("apk_same_version_skip", apkDt)
            summaryParts.add(0, skipMsg)
            partOutcomes.add(
                PartOutcome(
                    partId = "apk",
                    label = "APK",
                    status = PartOutcomeStatus.SKIPPED,
                    durationMs = apkDt,
                    errorCode = "ERR_SAME_VERSION",
                    errorMessage = skipMsg
                )
            )
        // Never downgrade system apps, and when restoring APK + Data onto a newer
        // installed version with downgrade disabled, skip APK extraction/install and continue data restore.
        } else if (isDowngrade && isInstalledSystemApp) {
            val skipMsg = "Skipped APK installation: system apps must not be downgraded (installed v$installedVc > backup v$backupVc)"
            val apkDt = System.currentTimeMillis() - apkStart
            timingSpans["apk"] = apkDt
            summaryParts.add(0, skipMsg)
            partOutcomes.add(
                PartOutcome(
                    partId = "apk",
                    label = "APK",
                    status = PartOutcomeStatus.SKIPPED,
                    durationMs = apkDt,
                    errorCode = "ERR_SYSTEM_APP_DOWNGRADE",
                    errorMessage = skipMsg
                )
            )
        } else if (isDowngrade && !allowDowngrade && effectiveHasDependentParts) {
            val skipMsg = "APK restore skipped because installed version ($installedVc) is newer than backup ($backupVc)"
            val apkDt = System.currentTimeMillis() - apkStart
            timingSpans["apk"] = apkDt
            summaryParts.add(0, skipMsg)
            partOutcomes.add(
                PartOutcome(
                    partId = "apk",
                    label = "APK",
                    status = PartOutcomeStatus.SKIPPED,
                    durationMs = apkDt,
                    errorCode = "ERR_APK_DOWNGRADE_SKIPPED",
                    errorMessage = skipMsg
                )
            )
        } else {
        val apkAttempt = runCatching {
            if (isDowngrade && !allowDowngrade) {
                error("ERR_APK_DOWNGRADE: Installed version ($installedVc) is newer than backup ($backupVc). Enable APK downgrade in Restore options to proceed.")
            }
            val apkPart = unifiedMf.parts.firstOrNull { it.partId == "apk" }
            val archiveName = apkPart?.archiveFile?.ifBlank { null }
                ?: rawManifest.optString("archive_file", "apk.zip")
            var archiveFile = File(dir, archiveName)
            if (!archiveFile.exists()) {
                val fallbackDir = SbaLayoutManager.findFallbackApkBackupDir(store.allBackupRoots(), pkg, dir)
                if (fallbackDir != null) {
                    if (SbaLayoutManager.isSbaBackupDir(fallbackDir) && !SbaLayoutManager.isLegacyBackupDir(fallbackDir)) {
                        val fbMsg = "No APK in backup ${dir.name}. Installing APK from backup ${fallbackDir.name}"
                        store.logTask(tag = "AppRestoreTask", message = "$pkg: $fbMsg", category = "restore")
                        val sbaFb = SbaLiveEngine.restoreAppLocalSba(
                            store = store,
                            dir = fallbackDir,
                            passphrase = passphrase,
                            selectedItems = setOf(BackupItemType.APK),
                            installer = installer,
                            silentBackend = silentBackend,
                            installerPackage = installerPackage,
                            allowDowngrade = allowDowngrade,
                            inPlaceDowngrade = inPlaceDowngrade,
                            hasDependentParts = effectiveHasDependentParts,
                            targetUserId = effectiveUserId,
                            installMutex = installMutex,
                            onProgress = onProgress
                        ).getOrThrow()
                        val fbApkPart = sbaFb.partResults.firstOrNull { it.partId == "apk" }
                        if (fbApkPart?.status == PartOutcomeStatus.FAILED) {
                            error(fbApkPart.errorMessage.ifBlank { sbaFb.summary })
                        }
                        return@runCatching "$fbMsg (${sbaFb.summary})" to (fbApkPart?.bytesProcessed ?: 0L)
                    } else if (File(fallbackDir, "apk.zip").isFile) {
                        val fbMsg = "No APK in backup ${dir.name}. Installing APK from backup ${fallbackDir.name}"
                        store.logTask(tag = "AppRestoreTask", message = "$pkg: $fbMsg", category = "restore")
                        summaryParts.add(fbMsg)
                        archiveFile = File(fallbackDir, "apk.zip")
                    }
                }
            }
            if (!archiveFile.exists()) error("ERR_MISSING_ARCHIVE: $archiveName not found")

            val apkSizeEst = (apkPart?.sizeBytes?.takeIf { it > 0L } ?: archiveFile.length()).coerceAtLeast(1L)
            timer.measure("space_check") {
                checkTargetFreeSpace(Environment.getDataDirectory(), apkSizeEst, cfg).getOrThrow()
            }

            val effectiveInstaller = if (installerPackage.isNotBlank()) {
                installerPackage
            } else {
                cfg.resolveTargetInstaller(false, unifiedMf.appMeta?.installerPackage.orEmpty())
            }

            val isEncApk = encrypted || RevVaultCrypto.isEncryptedContainer(archiveFile)

            // Phase 2 fast path: for standard PackageInstaller sessions,
            // stream APKs straight from the archive into PackageInstaller.Session.openWrite
            // with zero temp APK files and zero separate whole-file SHA pass.
            if (silentBackend == null && !isDowngrade) {
                onProgress(45, "streaming-apk", "apk")
                val streamStartNs = System.nanoTime()
                val localInstallTimings = linkedMapOf<String, Long>()
                suspend fun runStreamInstall(): String {
                    val rawBaseStream = BufferedInputStream(FileInputStream(archiveFile), 256 * 1024)
                    return rawBaseStream.use { rawIn ->
                        val nonClosingRaw = RevAppBackupEngine.NonClosingStream(rawIn)
                        val apkStream = try {
                            if (isEncApk) {
                                val dec = RevPasswordKeyring.openDecryptingStreamOverRawWithFallback(
                                    fileForProbe = archiveFile,
                                    rawStream = nonClosingRaw,
                                    primaryPassphrase = workingPassRef[0],
                                    oldPasswords = oldPasses
                                )
                                if (dec.matchedPassphrase.isNotBlank()) workingPassRef[0] = dec.matchedPassphrase
                                dec.stream
                            } else {
                                nonClosingRaw
                            }
                        } catch (e: Throwable) {
                            if (RevPasswordKeyring.isWrongPasswordError(e)) {
                                error("ERR_WRONG_PASSWORD: Wrong password or corrupted archive")
                            }
                            throw e
                        }
                        try {
                            apkStream.use { decOrRaw ->
                                ZipInputStream(RevAppBackupEngine.NonClosingStream(decOrRaw)).use { zis ->
                                    installer.installApksFromZipStream(
                                        packageName = pkg,
                                        zipInputStream = zis,
                                        totalSizeHint = apkSizeEst,
                                        installerPackage = effectiveInstaller,
                                        onProgress = onProgress,
                                        expectedVersionCode = backupVc,
                                        timingsOut = localInstallTimings,
                                        afterStreamDrain = {
                                            val aeadDrain = ByteArray(64 * 1024)
                                            while (decOrRaw.read(aeadDrain) >= 0) {
                                                // authenticate final AEAD chunk before commit
                                            }
                                        }
                                    ).getOrThrow()
                                }
                            }
                        } catch (e: Throwable) {
                            if (RevPasswordKeyring.isWrongPasswordError(e)) {
                                error("ERR_WRONG_PASSWORD: Wrong password or corrupted archive")
                            }
                            throw e
                        }
                    }
                }
                val streamedMsg = if (installMutex != null) {
                    installMutex.withLock { runStreamInstall() }
                } else {
                    runStreamInstall()
                }
                val lb = localInstallTimings["bytes"] ?: apkSizeEst
                localInstallTimings.forEach { (k, v) ->
                    if (k != "bytes") timer.record("apk_$k", v, if (k == "session_write") lb else 0L)
                }
                timer.record("apk_install", (System.nanoTime() - streamStartNs) / 1_000_000L, lb)
                return@runCatching streamedMsg to lb
            }

            timer.measure("space_check_stage") {
                checkTargetFreeSpace(stageDir, apkSizeEst, cfg).getOrThrow()
            }

            onProgress(45, "extracting", "apk")
            val apkExtractStartNs = System.nanoTime()
            val apkStage = File(stageDir, "apks").apply { mkdirs() }
            val canonicalRoot = apkStage.canonicalPath + File.separator
            val extractedApks = mutableListOf<File>()
            val rawBaseStream: InputStream = BufferedInputStream(FileInputStream(archiveFile), 256 * 1024)

            rawBaseStream.use { rawIn ->
                val nonClosingRaw = RevAppBackupEngine.NonClosingStream(rawIn)
                val apkStream = try {
                    if (isEncApk) {
                        val dec = RevPasswordKeyring.openDecryptingStreamOverRawWithFallback(
                            fileForProbe = archiveFile,
                            rawStream = nonClosingRaw,
                            primaryPassphrase = workingPassRef[0],
                            oldPasswords = oldPasses
                        )
                        if (dec.matchedPassphrase.isNotBlank()) workingPassRef[0] = dec.matchedPassphrase
                        dec.stream
                    } else {
                        nonClosingRaw
                    }
                } catch (e: Throwable) {
                    if (RevPasswordKeyring.isWrongPasswordError(e)) {
                        error("ERR_WRONG_PASSWORD: Wrong password or corrupted archive")
                    }
                    throw e
                }

                try {
                    apkStream.use { decOrRaw ->
                        ZipInputStream(RevAppBackupEngine.NonClosingStream(decOrRaw)).use { zis ->
                            val copyBuf = ByteArray(256 * 1024)
                            var totalExtracted = 0L
                            var entry = zis.nextEntry
                            while (entry != null) {
                                val name = entry.name
                                if (name.startsWith("/") || name.contains("..")) {
                                    error("ERR_UNSAFE_ARCHIVE: Unsafe entry '$name'")
                                }
                                val out = File(apkStage, name)
                                if (!out.canonicalPath.startsWith(canonicalRoot)) {
                                    error("ERR_UNSAFE_ARCHIVE: Entry escapes staging root")
                                }
                                if (!entry.isDirectory) {
                                    out.parentFile?.mkdirs()
                                    FileOutputStream(out).use { fos ->
                                        while (true) {
                                            val n = zis.read(copyBuf)
                                            if (n <= 0) break
                                            totalExtracted += n
                                            if (totalExtracted > RevAppBackupEngine.MAX_ZIP_EXTRACT_BYTES) {
                                                error("ERR_UNSAFE_ARCHIVE: Zip extraction exceeded safety limit")
                                            }
                                            fos.write(copyBuf, 0, n)
                                        }
                                    }
                                    if (entry.time > 0L) runCatching { out.setLastModified(entry.time) }
                                    if (out.name.endsWith(".apk", ignoreCase = true)) extractedApks.add(out)
                                }
                                zis.closeEntry()
                                entry = zis.nextEntry
                            }
                        }
                        // Drain remaining ZIP central directory bytes through AEAD stream so final tag is always verified
                        val aeadDrain = ByteArray(64 * 1024)
                        while (decOrRaw.read(aeadDrain) >= 0) {
                            // authenticate final chunk
                        }
                    }
                } catch (e: Throwable) {
                    if (RevPasswordKeyring.isWrongPasswordError(e)) {
                        error("ERR_WRONG_PASSWORD: Wrong password or corrupted archive")
                    }
                    throw e
                }
            }
            val extractedApkTotalBytes = extractedApks.sumOf { it.length() }
            timer.record("apk_extract", (System.nanoTime() - apkExtractStartNs) / 1_000_000L, extractedApkTotalBytes)
            if (extractedApks.isEmpty()) {
                error("ERR_NO_APK: No APK files extracted from $archiveName")
            }
            extractedApks.sortWith(
                compareBy<File> {
                    val n = it.name.lowercase()
                    if (n == "base.apk" || n == "base-master.apk" || n.startsWith("base_")) 0 else 1
                }.thenBy { it.name }
            )

            suspend fun isInstalledAtVersion(expectedVc: Long): Boolean {
                return if (effectiveUserId == 0) {
                    installer.isPackageInstalled(pkg, expectedVc) || (
                        silentBackend != null &&
                            RevDaemonClient.queryPackageState(context, silentBackend, pkg, 0).optBoolean("installed", false)
                        )
                } else {
                    silentBackend != null &&
                        RevDaemonClient.queryPackageState(context, silentBackend, pkg, effectiveUserId).optBoolean("installed", false)
                }
            }

            var downgradeInstallMsg: String? = null
            if (isDowngrade && silentBackend != null && extractedApks.isNotEmpty()) {
                val userId = effectiveUserId
                val isDaemonRoot = RevDaemonClient.isDaemonRootUid(context, silentBackend)
                if (inPlaceDowngrade || !isDaemonRoot) {
                    onProgress(72, "downgrading-inplace", pkg)
                    val dRes = RevDaemonClient.installApks(
                        context = context,
                        backend = silentBackend,
                        packageName = pkg,
                        apkPaths = extractedApks.map { it.absolutePath },
                        installerPackage = effectiveInstaller,
                        userId = userId,
                        allowDowngrade = true
                    )
                    if (dRes.optBoolean("ok", false) && isInstalledAtVersion(backupVc)) {
                        downgradeInstallMsg = "Downgraded $pkg in-place (v$installedVc -> v$backupVc)"
                    } else {
                        val detail = dRes.optString("message", dRes.optString("code", "in-place downgrade failed"))
                        error("ERR_DOWNGRADE_INPLACE: In-place downgrade failed for $pkg: $detail")
                    }
                } else {
                    // Capture verified restorable pre-uninstall safety copy of ALL currently installed APKs (base + splits)
                    onProgress(68, "safety-snapshot", pkg)
                    val safetyDir = File(unified.scopeRoot(BackupKind.APP, pkg), ".downgrade").apply {
                        deleteRecursively()
                        mkdirs()
                    }
                    val savedSafetyApks = runCatching {
                        val currentAi = store.env.packageManager.getApplicationInfo(pkg, 0)
                        val currentPaths = buildList {
                            if (!currentAi.sourceDir.isNullOrBlank()) add("base_${installedVc}.apk" to File(currentAi.sourceDir))
                            currentAi.splitSourceDirs?.forEachIndexed { idx, sp ->
                                if (sp.isNotBlank()) add("split_${idx}_${File(sp).name}" to File(sp))
                            }
                        }
                        if (currentPaths.isEmpty()) emptyList()
                        else currentPaths.map { (dstName, srcFile) ->
                            if (!srcFile.exists() || !srcFile.canRead() || srcFile.length() <= 0L) {
                                error("Installed APK unreadable: ${srcFile.absolutePath}")
                            }
                            val dst = File(safetyDir, dstName)
                            srcFile.copyTo(dst, overwrite = true)
                            if (!dst.exists() || dst.length() != srcFile.length()) {
                                error("Safety APK copy incomplete: ${dst.absolutePath}")
                            }
                            dst
                        }
                    }.getOrElse { emptyList() }
                    if (savedSafetyApks.isEmpty()) {
                        runCatching { safetyDir.deleteRecursively() }
                        error("ERR_DOWNGRADE_NO_SAFETY_APK: Refusing clean downgrade for $pkg because a restorable copy of the installed APK(s) could not be saved.")
                    }
                    // Snapshot private CE data tarball via RevCore daemon before pm uninstall -k (no artificial 64 MiB cap)
                    val ceDataPath = "/data/user/$userId/$pkg"
                    val safetyDataTar = File(safetyDir, "pre_downgrade_data.tar.zst")
                    val ceSize = RevDaemonClient.measurePathBytes(context, silentBackend, ceDataPath)
                    if (ceSize > 0L && checkTargetFreeSpace(safetyDir, ceSize, cfg).isSuccess) {
                        runCatching {
                            RevDaemonClient.backupAppDataTree(
                                context = context,
                                backend = silentBackend,
                                packageName = pkg,
                                sourceDataDir = ceDataPath,
                                sourceDeDataDir = "",
                                outArchivePath = safetyDataTar.absolutePath,
                                excludeCache = true,
                                codecSpec = "zstd:1"
                            )
                        }
                    }
                    File(safetyDir, "meta.txt").writeText("pkg=$pkg\nuser=$userId\nfrom_vc=$installedVc\nto_vc=$backupVc\nts=${store.nowIso()}\n")

                    suspend fun restoreSafetyDataIfWiped() {
                        if (!safetyDataTar.exists() || safetyDataTar.length() <= 0L) return
                        val resolvedUid = if (userId == 0) {
                            runCatching { store.env.packageManager.getApplicationInfo(pkg, 0).uid }.getOrDefault(-1)
                        } else {
                            RevDaemonClient.queryPackageState(context, silentBackend, pkg, userId).optInt("uid", -1)
                        }
                        if (resolvedUid <= 0) return
                        val curBytes = RevDaemonClient.measurePathBytes(context, silentBackend, ceDataPath)
                        if (curBytes <= 4096L) {
                            val cacheGid = if (resolvedUid >= 10_000 && (resolvedUid % 100_000) in 10_000..19_999) resolvedUid + 10_000 else -1
                            runCatching {
                                RevDaemonClient.restoreAppDataTree(
                                    context = context,
                                    backend = silentBackend,
                                    packageName = pkg,
                                    archivePath = safetyDataTar.absolutePath,
                                    targetDataDir = ceDataPath,
                                    targetDeDataDir = "",
                                    targetUid = resolvedUid,
                                    targetGid = resolvedUid,
                                    cacheGid = cacheGid,
                                    restoreSelinux = true,
                                    cleanRestore = false
                                )
                            }
                        }
                    }

                    onProgress(74, "uninstalling-newer", pkg)
                    val uninstCode = RevDaemonClient.uninstallPackageKeepData(context, silentBackend, pkg, userId)
                    if (uninstCode != 0) {
                        runCatching { safetyDir.deleteRecursively() }
                        error("ERR_DOWNGRADE_UNINSTALL: Aborting downgrade; failed to uninstall $pkg with -k (data kept intact): exit $uninstCode")
                    }

                    onProgress(82, "installing-older", pkg)
                    val installRes = RevDaemonClient.installApks(
                        context = context,
                        backend = silentBackend,
                        packageName = pkg,
                        apkPaths = extractedApks.map { it.absolutePath },
                        installerPackage = effectiveInstaller,
                        userId = userId,
                        allowDowngrade = true
                    )
                    if (installRes.optBoolean("ok", false) && isInstalledAtVersion(backupVc)) {
                        restoreSafetyDataIfWiped()
                        runCatching { safetyDir.deleteRecursively() }
                        downgradeInstallMsg = "Downgraded $pkg cleanly while keeping data (v$installedVc -> v$backupVc)"
                    } else {
                        val installErr = installRes.optString("message", "install session failed")
                        onProgress(88, "rolling-back-apk", pkg)
                        val rollbackRes = RevDaemonClient.installApks(
                            context = context,
                            backend = silentBackend,
                            packageName = pkg,
                            apkPaths = savedSafetyApks.map { it.absolutePath },
                            installerPackage = effectiveInstaller,
                            userId = userId,
                            allowDowngrade = true
                        )
                        if (rollbackRes.optBoolean("ok", false) && isInstalledAtVersion(installedVc)) {
                            restoreSafetyDataIfWiped()
                            runCatching { safetyDir.deleteRecursively() }
                            error("ERR_DOWNGRADE_INSTALL: Downgrade install of $pkg v$backupVc failed ($installErr); reinstalled original v$installedVc safely with data intact.")
                        } else {
                            val rbErr = rollbackRes.optString("message", "rollback failed")
                            error("ERR_DOWNGRADE_ROLLBACK_FAILED: Downgrade install failed ($installErr) and automatic reinstall of original v$installedVc failed ($rbErr). Safety copy kept at ${safetyDir.absolutePath}")
                        }
                    }
                }
            }

            val apkInstallStartNs = System.nanoTime()
            val localInstallTimings = linkedMapOf<String, Long>()
            suspend fun executeInstall(): String = when {
                downgradeInstallMsg != null -> downgradeInstallMsg
                silentBackend != null -> {
                    onProgress(75, "installing", pkg)
                    val dRes = RevDaemonClient.installApks(
                        context = context,
                        backend = silentBackend,
                        packageName = pkg,
                        apkPaths = extractedApks.map { it.absolutePath },
                        installerPackage = effectiveInstaller,
                        userId = effectiveUserId
                    )
                    timer.mergeFromJson("apk", dRes.optJSONObject("timings"))
                    val verifiedSilent = dRes.optBoolean("ok", false) && isInstalledAtVersion(backupVc)
                    if (verifiedSilent) {
                        "Installed $pkg silently via RevCore"
                    } else {
                        val silentErr = dRes.optString("message", dRes.optString("code", "Silent install failed")).ifBlank { "Silent install could not be verified" }
                        if (!allowInteractiveFallback || effectiveUserId != 0) {
                            error("ERR_SILENT_INSTALL: $silentErr")
                        }
                        val fbMsg = installer.installApks(
                            packageName = pkg,
                            apkFiles = extractedApks,
                            onProgress = onProgress,
                            expectedVersionCode = backupVc,
                            timingsOut = localInstallTimings,
                            installerPackage = effectiveInstaller
                        ).getOrElse { fbErr ->
                            error("ERR_INSTALL: ${fbErr.message} (silent install failed: $silentErr)")
                        }
                        "$fbMsg (silent install failed: $silentErr)"
                    }
                }
                else -> {
                    installer.installApks(
                        packageName = pkg,
                        apkFiles = extractedApks,
                        onProgress = onProgress,
                        expectedVersionCode = backupVc,
                        timingsOut = localInstallTimings,
                        installerPackage = effectiveInstaller
                    ).getOrThrow()
                }
            }
            val installMsg = if (installMutex != null) {
                installMutex.withLock { executeInstall() }
            } else {
                executeInstall()
            }
            if (localInstallTimings.isNotEmpty()) {
                val lb = localInstallTimings["bytes"] ?: 0L
                localInstallTimings.forEach { (k, v) ->
                    if (k != "bytes") timer.record("apk_$k", v, if (k == "session_write") lb else 0L)
                }
            }
            timer.record("apk_install", (System.nanoTime() - apkInstallStartNs) / 1_000_000L, extractedApkTotalBytes)
            installMsg to extractedApkTotalBytes
        }
        val apkDt = System.currentTimeMillis() - apkStart
        timingSpans["apk"] = apkDt
        apkAttempt.onSuccess { (installMsg, bytes) ->
            summaryParts.add(0, installMsg)
            partOutcomes.add(
                PartOutcome(
                    partId = "apk",
                    label = "APK",
                    status = PartOutcomeStatus.SUCCESS,
                    bytesProcessed = bytes,
                    durationMs = apkDt
                )
            )
        }.onFailure { err ->
            if (err is CancellationException) throw err
            val errMsg = err.message ?: "APK restore failed"
            val code = if (errMsg.startsWith("ERR_")) errMsg.substringBefore(":") else "ERR_APK_RESTORE"
            partOutcomes.add(
                PartOutcome(
                    partId = "apk",
                    label = "APK",
                    status = PartOutcomeStatus.FAILED,
                    durationMs = apkDt,
                    errorCode = code,
                    errorMessage = errMsg
                )
            )
            val stillInstalledForData = code.contains("DOWNGRADE") && (wantedKeys - "apk").isNotEmpty() && (
                (effectiveUserId == 0 && installer.isPackageInstalled(pkg, -1L)) ||
                    (silentBackend != null && RevDaemonClient.queryPackageState(context, silentBackend, pkg, effectiveUserId).optBoolean("installed", false))
                )
            if (!stillInstalledForData) {
                for (remKey in (wantedKeys - "apk")) {
                    partOutcomes.add(
                        PartOutcome(
                            partId = remKey,
                            label = remKey.uppercase(),
                            status = PartOutcomeStatus.SKIPPED,
                            errorCode = "ERR_NOT_INSTALLED",
                            errorMessage = "App must be installed to restore other data parts"
                        )
                    )
                }
                appendAudit("restore", pkg, "error", errMsg, code)
                return@restoreAppApkStage RevPrivilegedAppEngine.RestoreExecutionOutcome(
                    summary = errMsg,
                    partResults = partOutcomes,
                    runStatus = OperationRunStatus.FAILED,
                    timingSpans = timingSpans
                )
            } else {
                summaryParts.add(0, "APK downgrade failed; continuing data restore on installed app")
            }
        }
        }

    return null
}
