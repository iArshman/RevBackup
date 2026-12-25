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
import com.revbackup.core.engine.backup.BackupPlanner
import com.revbackup.core.engine.backup.PlanPartStatus
import com.revbackup.core.engine.backup.RevAppBackupEngine
import com.revbackup.core.engine.common.RevPrivilegedAppEngine
import com.revbackup.core.engine.common.StageTimer


internal suspend fun RevAppBackupEngine.restoreAppLocalImpl(
    ref: String,
    passphrase: String,
    selectedItems: Set<BackupItemType>,
    installer: LocalPackageInstaller,
    silentBackend: com.revbackup.core.privilege.DaemonBackend? = null,
    installerPackage: String = "",
    allowDowngrade: Boolean = false,
    inPlaceDowngrade: Boolean = false,
    allowInteractiveFallback: Boolean = true,
    targetUserIdOverride: Int = -1,
    onProgress: (Int, String, String) -> Unit
): Result<String> {
    val outRes = restoreAppLocalWithOutcomes(
        ref = ref,
        passphrase = passphrase,
        selectedItems = selectedItems,
        installer = installer,
        silentBackend = silentBackend,
        installerPackage = installerPackage,
        allowDowngrade = allowDowngrade,
        inPlaceDowngrade = inPlaceDowngrade,
        allowInteractiveFallback = allowInteractiveFallback,
        targetUserIdOverride = targetUserIdOverride,
        onProgress = onProgress
    )
    return outRes.fold(
        onSuccess = { outcome ->
            if (outcome.runStatus == OperationRunStatus.FAILED) {
                val errMsg = outcome.partResults
                    .firstOrNull { it.status == PartOutcomeStatus.FAILED }
                    ?.errorMessage
                    ?.ifBlank { outcome.summary }
                    ?: outcome.summary
                Result.failure(IllegalStateException(errMsg))
            } else {
                Result.success(outcome.summary)
            }
        },
        onFailure = { Result.failure(it) }
    )
}


internal suspend fun RevAppBackupEngine.restoreAppLocalWithOutcomesImpl(
    ref: String,
    passphrase: String,
    selectedItems: Set<BackupItemType>,
    installer: LocalPackageInstaller,
    silentBackend: com.revbackup.core.privilege.DaemonBackend? = null,
    installerPackage: String = "",
    allowDowngrade: Boolean = false,
    inPlaceDowngrade: Boolean = false,
    allowInteractiveFallback: Boolean = true,
    privilegeProvider: PrivilegeProvider = StandardPrivilegeProvider(),
    skipUnavailablePlanning: Boolean = false,
    targetUserIdOverride: Int = -1,
    preUnsealedManifestJson: JSONObject? = null,
    preMatchedPassphrase: String? = null,
    hasDependentParts: Boolean = false,
    installMutex: Mutex? = null,
    onProgress: (Int, String, String) -> Unit
): Result<RevPrivilegedAppEngine.RestoreExecutionOutcome> = withContext(Dispatchers.IO) {
    val timer = StageTimer()
    val res = runCatching {
        val dir = File(ref)
        if (preUnsealedManifestJson == null && SbaLayoutManager.isSbaBackupDir(dir) && !SbaLayoutManager.isLegacyBackupDir(dir)) {
            if (!RevNativeBridge.isAvailable) {
                SbaLayoutManager.logNativeFallbackOnce { android.util.Log.w("RevBackup", it) }
            }
            return@withContext SbaLiveEngine.restoreAppLocalSba(
                store = store,
                dir = dir,
                passphrase = passphrase,
                selectedItems = selectedItems,
                installer = installer,
                silentBackend = silentBackend,
                installerPackage = installerPackage,
                allowDowngrade = allowDowngrade,
                inPlaceDowngrade = inPlaceDowngrade,
                hasDependentParts = hasDependentParts,
                targetUserId = if (targetUserIdOverride >= 0) targetUserIdOverride else 0,
                installMutex = installMutex,
                onProgress = onProgress
            )
        }
        val unsealStartNs = System.nanoTime()
        val pkgHint = preUnsealedManifestJson?.optString("package", preUnsealedManifestJson.optString("scope_id", ""))
            ?.takeIf { it.isNotBlank() }
            ?: dir.parentFile?.name.orEmpty()
        val candidatePasswords = store.resolveCandidatePasswords(pkgHint, passphrase)
        val primaryPass = candidatePasswords.firstOrNull().orEmpty()
        val oldPasses = candidatePasswords.drop(1)
        val effectivePass: String
        val usedFallbackPass: Boolean
        val rawManifest: JSONObject
        val unifiedMf: UnifiedManifest
        val pkg: String
        if (preUnsealedManifestJson != null) {
            effectivePass = preMatchedPassphrase?.takeIf { it.isNotBlank() } ?: primaryPass
            usedFallbackPass = false
            rawManifest = preUnsealedManifestJson
            unifiedMf = UnifiedManifestCodec.fromJson(preUnsealedManifestJson, dir, BackupKind.APP)
            pkg = unifiedMf.appMeta?.packageName?.ifBlank { pkgHint } ?: pkgHint
        } else {
            val rawMfFile = File(dir, "manifest.json")
            if (!rawMfFile.exists()) error("ERR_BAD_REF: manifest.json missing")
            val decRes = RevPasswordKeyring.readEncryptedManifestWithFallback(
                dir = dir,
                primaryPassphrase = primaryPass,
                oldPasswords = oldPasses,
                strict = true
            ) ?: error("ERR_PASSPHRASE_REQUIRED: Failed to decrypt backup metadata")
            effectivePass = decRes.matchedPassphrase.ifBlank { primaryPass }
            usedFallbackPass = decRes.usedFallbackPassword
            rawManifest = decRes.manifest
            unifiedMf = UnifiedManifestCodec.fromJson(
                json = decRes.manifest,
                dir = dir,
                inferredKind = BackupKind.APP,
                metadataUnlocked = true,
                usedUserPassword = !decRes.usedAppObfuscationKey
            )
            pkg = unifiedMf.appMeta?.packageName?.ifBlank { pkgHint } ?: pkgHint
        }
        val skipReason = RevSecurityGuards.skipReasonForPackage(
            packageName = pkg,
            activeMode = privilegeProvider.mode,
            selfPackage = context.packageName
        )
        if (skipReason != null) {
            error("ERR_SKIPPED_PACKAGE: $skipReason")
        }
        timer.record("unseal", (System.nanoTime() - unsealStartNs) / 1_000_000L)

        val encrypted = unifiedMf.encrypted
        if (encrypted && candidatePasswords.isEmpty()) {
            error("ERR_PASSPHRASE_REQUIRED: Enter passphrase to decrypt backup")
        }
        var workingPass = effectivePass

        val cfg = store.readConfig()
        val effectiveUserId = if (targetUserIdOverride >= 0) targetUserIdOverride else unifiedMf.userId
        val effectiveItems = if (selectedItems.isEmpty()) setOf(BackupItemType.APK) else selectedItems
        val wantedKeys = effectiveItems.map { it.apiKey }.toSet()
        val effectiveHasDependentParts = hasDependentParts || (wantedKeys - "apk").isNotEmpty()
        val stageParent = if (silentBackend == com.revbackup.core.privilege.DaemonBackend.SHIZUKU) {
            resolveShizukuReadableStagingParent(store.backupsRoot)
        } else {
            context.cacheDir
        }
        val stageDir = File(stageParent, ".vdb_rest_${System.currentTimeMillis()}").apply { mkdirs() }
        val summaryParts = mutableListOf<String>()
        val partOutcomes = mutableListOf<PartOutcome>()
        val timingSpans = linkedMapOf<String, Long>()
        if (usedFallbackPass) {
            summaryParts.add("decrypted via keyring")
        }

        try {
            // 1. Restore & install APK FIRST (base + split APKs)
            if ("apk" in wantedKeys) {
                val workingPassRef = arrayOf(workingPass)
                val earlyApkFailure = restoreAppApkStage(
                    pkg = pkg,
                    dir = dir,
                    passphrase = passphrase,
                    oldPasses = oldPasses,
                    encrypted = encrypted,
                    unifiedMf = unifiedMf,
                    rawManifest = rawManifest,
                    cfg = cfg,
                    effectiveUserId = effectiveUserId,
                    effectiveHasDependentParts = effectiveHasDependentParts,
                    wantedKeys = wantedKeys,
                    installer = installer,
                    silentBackend = silentBackend,
                    installerPackage = installerPackage,
                    allowDowngrade = allowDowngrade,
                    inPlaceDowngrade = inPlaceDowngrade,
                    allowInteractiveFallback = allowInteractiveFallback,
                    installMutex = installMutex,
                    stageDir = stageDir,
                    timer = timer,
                    summaryParts = summaryParts,
                    partOutcomes = partOutcomes,
                    timingSpans = timingSpans,
                    workingPassRef = workingPassRef,
                    onProgress = onProgress
                )
                workingPass = workingPassRef[0]
                if (earlyApkFailure != null) {
                    return@runCatching earlyApkFailure
                }
            }
            // 2. If non-APK parts are requested, ensure target app is actually installed
            val nonApkKeys = wantedKeys - "apk"
            if (nonApkKeys.isNotEmpty()) {
                val pkgInstalled = (effectiveUserId == 0 && installer.isPackageInstalled(pkg, -1L)) || (
                    silentBackend != null &&
                        RevDaemonClient.queryPackageState(context, silentBackend, pkg, effectiveUserId).optBoolean("installed", false)
                )
                if (!pkgInstalled) {
                    for (remKey in nonApkKeys) {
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
                    val notInstMsg = "ERR_PACKAGE_NOT_INSTALLED: App must be installed to restore other data parts"
                    appendAudit("restore", pkg, "error", notInstMsg, "ERR_NOT_INSTALLED")
                    return@runCatching RevPrivilegedAppEngine.RestoreExecutionOutcome(
                        summary = notInstMsg,
                        partResults = partOutcomes,
                        runStatus = OperationRunStatus.FAILED,
                        timingSpans = timingSpans
                    )
                }
            }

            // 3. Record explicit SKIPPED/ERR_UNAVAILABLE outcomes for parts unavailable in current mode
            val unavailableIds = mutableSetOf<String>()
            if (!skipUnavailablePlanning && nonApkKeys.isNotEmpty()) {
                val plan = BackupPlanner.planAppRestore(
                    record = unifiedMf.toBackupRecord(),
                    requestedItems = effectiveItems,
                    provider = privilegeProvider
                )
                for (planned in plan.parts) {
                    if (planned.itemType != BackupItemType.APK && planned.status == PlanPartStatus.UNAVAILABLE_MODE) {
                        unavailableIds.add(planned.itemType.apiKey)
                        partOutcomes.add(
                            PartOutcome(
                                partId = planned.itemType.apiKey,
                                label = planned.itemType.label,
                                status = PartOutcomeStatus.SKIPPED,
                                errorCode = "ERR_UNAVAILABLE",
                                errorMessage = planned.reason
                            )
                        )
                    }
                }
            }

            // 4. Restore readable shared media/obb/external parts AFTER APK install
            for (part in unifiedMf.parts) {
                val type = part.partId
                if (type == "apk" || type !in wantedKeys || type in unavailableIds) continue
                if (part.status != PartStatus.SUCCESS || part.archiveFile.isBlank()) continue
                val partStart = System.currentTimeMillis()
                val partAttempt = runCatching {
                    val arcFile = File(dir, part.archiveFile)
                    val defaultSub = when (type) {
                        "external" -> "Android/data/$pkg"
                        "obb" -> "Android/obb/$pkg"
                        "media" -> "Android/media/$pkg"
                        else -> ""
                    }
                    val targetPath = part.sourcePath.ifBlank {
                        val extBase = Environment.getExternalStorageDirectory()?.absolutePath.orEmpty()
                        if (extBase.isNotBlank() && defaultSub.isNotBlank()) "$extBase/$defaultSub" else ""
                    }
                    if (!arcFile.exists()) error("ERR_MISSING_ARCHIVE: Archive ${part.archiveFile} not found for $type")
                    if (targetPath.isBlank()) error("ERR_INVALID_TARGET: Missing target path for $type")

                    onProgress(88, "extracting", type)
                    val targetDir = File(targetPath)
                    val estBytes = part.sizeBytes.takeIf { it > 0L } ?: arcFile.length()
                    checkTargetFreeSpace(targetDir, estBytes, cfg).getOrThrow()
                    if (!targetDir.exists() && !targetDir.mkdirs()) {
                        error("ERR_UNWRITABLE: Cannot create target directory $targetPath without privilege")
                    }

                    val baseArcName = part.archiveFile.lowercase().removeSuffix(".rvb2")
                    val isTarArchive = baseArcName.contains(".tar")
                    var restoredFiles = 0
                    if (isTarArchive) {
                        val isEncTar = encrypted || RevVaultCrypto.isEncryptedContainer(arcFile)
                        fun unpackTarWithPass(pass: String): RevArchiveEngine.ArchiveStats {
                            var s = RevArchiveEngine.unpackArchiveToTargets(
                                archiveFile = arcFile,
                                targets = listOf(
                                    RevArchiveEngine.RestoreTarget(
                                        archivePrefix = "ce",
                                        targetDir = targetDir,
                                        restoreSelinux = false,
                                        requireExplicitOwnership = false
                                    )
                                ),
                                passphrase = pass,
                                cleanRestore = false,
                                expectedSha256 = ""
                            )
                            if (s.entriesProcessed == 0) {
                                s = RevArchiveEngine.unpackArchiveToTargets(
                                    archiveFile = arcFile,
                                    targets = listOf(
                                        RevArchiveEngine.RestoreTarget(
                                            archivePrefix = "",
                                            targetDir = targetDir,
                                            restoreSelinux = false,
                                            requireExplicitOwnership = false
                                        )
                                    ),
                                    passphrase = pass,
                                    cleanRestore = false,
                                    expectedSha256 = ""
                                )
                            }
                            return s
                        }
                        val stats = if (!isEncTar) {
                            unpackTarWithPass("")
                        } else {
                            try {
                                unpackTarWithPass(workingPass)
                            } catch (e: Throwable) {
                                if (RevPasswordKeyring.isWrongPasswordError(e) && oldPasses.isNotEmpty()) {
                                    val fallbackPass = RevPasswordKeyring.resolveWorkingPassphrase(arcFile, oldPasses)?.first
                                        ?: throw e
                                    workingPass = fallbackPass
                                    unpackTarWithPass(fallbackPass)
                                } else {
                                    throw e
                                }
                            }
                        }
                        restoredFiles = stats.entriesProcessed
                    } else {
                        // Phase 2: direct merge-extract into targetDir using
                        // sibling temp file .<name>.root-<nanoTime> + atomic rename per file.
                        val canonicalTarget = targetDir.canonicalPath + File.separator
                        val isEncZip = encrypted || RevVaultCrypto.isEncryptedContainer(arcFile)
                        val rawBaseStream: InputStream = BufferedInputStream(FileInputStream(arcFile), 256 * 1024)
                        rawBaseStream.use { rawIn ->
                            val nonClosingRaw = RevAppBackupEngine.NonClosingStream(rawIn)
                            val partStream = try {
                                if (isEncZip) {
                                    val dec = RevPasswordKeyring.openDecryptingStreamOverRawWithFallback(
                                        fileForProbe = arcFile,
                                        rawStream = nonClosingRaw,
                                        primaryPassphrase = workingPass,
                                        oldPasswords = oldPasses
                                    )
                                    if (dec.matchedPassphrase.isNotBlank()) workingPass = dec.matchedPassphrase
                                    dec.stream
                                } else {
                                    nonClosingRaw
                                }
                            } catch (e: Throwable) {
                                if (RevPasswordKeyring.isWrongPasswordError(e)) {
                                    error("ERR_WRONG_PASSWORD: Wrong password or corrupted archive for $type")
                                }
                                throw e
                            }
                            try {
                                partStream.use { decOrRaw ->
                                    ZipInputStream(RevAppBackupEngine.NonClosingStream(decOrRaw)).use { zis ->
                                        val copyBuf = ByteArray(256 * 1024)
                                        var totalExtracted = 0L
                                        var entry = zis.nextEntry
                                        while (entry != null) {
                                            if (entry.name.contains("..") || entry.name.startsWith("/")) {
                                                error("ERR_UNSAFE_ARCHIVE: Unsafe entry '${entry.name}' in $type")
                                            }
                                            val out = File(targetDir, entry.name)
                                            if (!out.canonicalPath.startsWith(canonicalTarget)) {
                                                error("ERR_UNSAFE_ARCHIVE: Entry escapes target root in $type")
                                            }
                                            if (entry.isDirectory) {
                                                out.mkdirs()
                                            } else {
                                                out.parentFile?.mkdirs()
                                                val tmpOut = File(out.parentFile ?: targetDir, ".${out.name}.root-${System.nanoTime()}")
                                                var wroteOk = false
                                                try {
                                                    BufferedOutputStream(FileOutputStream(tmpOut), 256 * 1024).use { fos ->
                                                        while (true) {
                                                            val n = zis.read(copyBuf)
                                                            if (n <= 0) break
                                                            totalExtracted += n
                                                            if (totalExtracted > RevAppBackupEngine.MAX_ZIP_EXTRACT_BYTES) {
                                                                error("ERR_UNSAFE_ARCHIVE: Zip extraction exceeded safety limit in $type")
                                                            }
                                                            fos.write(copyBuf, 0, n)
                                                        }
                                                    }
                                                    if (entry.time > 0L) runCatching { tmpOut.setLastModified(entry.time) }
                                                    RevPosixFs.atomicReplaceFile(tmpOut, out, fsyncFile = false)
                                                    wroteOk = true
                                                    restoredFiles++
                                                } finally {
                                                    if (!wroteOk) tmpOut.delete()
                                                }
                                            }
                                            zis.closeEntry()
                                            entry = zis.nextEntry
                                        }
                                    }
                                    val aeadDrain = ByteArray(64 * 1024)
                                    while (decOrRaw.read(aeadDrain) >= 0) {
                                        // authenticate final AEAD chunk
                                    }
                                }
                            } catch (e: Throwable) {
                                if (RevPasswordKeyring.isWrongPasswordError(e)) {
                                    error("ERR_WRONG_PASSWORD: Wrong password or corrupted archive for $type")
                                }
                                throw e
                            }
                        }
                    }
                    if (restoredFiles == 0 && arcFile.length() > 0L) {
                        error("ERR_EMPTY_EXTRACT: Archive ${part.archiveFile} extracted 0 entries")
                    }
                    restoredFiles
                }
                val dt = System.currentTimeMillis() - partStart
                timingSpans[type] = dt
                timer.record("part_${type}_unpack", dt, part.sizeBytes)
                partAttempt.onSuccess { restoredFiles ->
                    summaryParts.add("$restoredFiles $type file(s)")
                    partOutcomes.add(
                        PartOutcome(
                            partId = type,
                            label = type.uppercase(),
                            status = PartOutcomeStatus.SUCCESS,
                            bytesProcessed = part.sizeBytes,
                            durationMs = dt
                        )
                    )
                }.onFailure { err ->
                    if (err is CancellationException) throw err
                    val errMsg = err.message ?: "$type restore failed"
                    val code = if (errMsg.startsWith("ERR_")) errMsg.substringBefore(":") else "ERR_${type.uppercase()}"
                    partOutcomes.add(
                        PartOutcome(
                            partId = type,
                            label = type.uppercase(),
                            status = PartOutcomeStatus.FAILED,
                            durationMs = dt,
                            errorCode = code,
                            errorMessage = errMsg
                        )
                    )
                }
            }

            val failedCount = partOutcomes.count { it.status == PartOutcomeStatus.FAILED }
            val succeededCount = partOutcomes.count { it.status == PartOutcomeStatus.SUCCESS }
            val hasUnavailableIssue = partOutcomes.any {
                it.status == PartOutcomeStatus.SKIPPED && it.errorCode in UnifiedBackupPart.ISSUE_SKIP_CODES
            }
            val runStatus = when {
                failedCount == 0 && !hasUnavailableIssue -> OperationRunStatus.SUCCESS
                succeededCount > 0 -> OperationRunStatus.COMPLETED_WITH_ISSUES
                failedCount > 0 -> OperationRunStatus.FAILED
                else -> OperationRunStatus.COMPLETED_WITH_ISSUES
            }
            val finalMsg = when {
                summaryParts.isNotEmpty() -> summaryParts.joinToString(" · ")
                runStatus == OperationRunStatus.FAILED ->
                    partOutcomes.firstOrNull { it.status == PartOutcomeStatus.FAILED }?.errorMessage ?: "Restore failed"
                else -> "Verified backup contents."
            }
            onProgress(100, if (runStatus == OperationRunStatus.FAILED) "failed" else "restored", pkg)
            val mergedSpans = linkedMapOf<String, Long>().apply {
                putAll(timingSpans)
                putAll(timer.toDurationMap())
            }
            appendAudit(
                op = "restore",
                target = pkg,
                status = when (runStatus) {
                    OperationRunStatus.SUCCESS -> "ok"
                    OperationRunStatus.COMPLETED_WITH_ISSUES -> "partial"
                    else -> "error"
                },
                detail = finalMsg,
                code = if (runStatus == OperationRunStatus.SUCCESS) "ERR_NONE" else "ERR_RESTORE",
                timingSpans = mergedSpans,
                stageTimings = timer.snapshot()
            )
            RevPrivilegedAppEngine.RestoreExecutionOutcome(
                summary = finalMsg,
                partResults = partOutcomes,
                runStatus = runStatus,
                timingSpans = mergedSpans
            )
        } finally {
            stageDir.deleteRecursively()
        }
    }
    res.onFailure { if (it is CancellationException) throw it }
    res
}

