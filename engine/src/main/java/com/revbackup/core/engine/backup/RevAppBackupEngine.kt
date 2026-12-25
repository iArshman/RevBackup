package com.revbackup.core.engine.backup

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
import com.revbackup.core.engine.common.RevPrivilegedAppEngine
import com.revbackup.core.engine.common.StageTimer
import com.revbackup.core.engine.common.StageTiming
import com.revbackup.core.engine.restore.restoreAppLocalImpl
import com.revbackup.core.engine.restore.restoreAppLocalWithOutcomesImpl
import com.revbackup.core.engine.vault.RevVaultBrowserEngine
import com.revbackup.core.engine.vault.RevVaultStore


/**
 * Standard/local APK + split + external-data backup/restore and retention pruning,
 * unified through [UnifiedBackupStore].
 */
class RevAppBackupEngine(
    internal val store: RevVaultStore,
    private val browser: RevVaultBrowserEngine
) {
    internal val context: Context get() = store.context
    internal val backupsRoot: File get() = store.backupsRoot
    internal val unified: UnifiedBackupStore get() = store.unifiedStore
    internal fun getStorageStats(dir: File = backupsRoot): Pair<Long, Long> = store.getStorageStats(dir)
    internal fun formatBytes(bytes: Long): String = RevFormatters.formatBytes(bytes)
    internal fun calculateDirectorySize(dir: File): Long = store.calculateDirectorySize(dir)
    internal fun resolvePassphrase(pkg: String): String = store.resolvePassphrase(pkg)
    internal fun decryptFileAesGcm(input: File, out: File, pass: String) = store.decryptFileAesGcmPublic(input, out, pass)
    internal fun sha256OfFile(f: File): String = store.sha256Public(f)
    internal suspend fun appendAudit(
        op: String,
        target: String,
        status: String,
        detail: String,
        code: String = "",
        timingSpans: Map<String, Long> = emptyMap(),
        stageTimings: List<StageTiming> = emptyList()
    ) = store.appendAudit(op, target, status, detail, code, timingSpans, stageTimings)

    internal fun checkTargetFreeSpace(
        targetDir: File,
        requiredBytes: Long,
        cfg: AppEngineConfig,
        minReserveBytes: Long = 50L * 1024L * 1024L
    ): Result<Long> {
        if (cfg.skipSpaceChecks || !cfg.spacePreflight) return Result.success(Long.MAX_VALUE)
        var probe: File? = targetDir
        while (probe != null && !probe.exists()) {
            probe = probe.parentFile
        }
        val validProbe = probe ?: return Result.success(Long.MAX_VALUE)
        val freeBytes = runCatching { StatFs(validProbe.absolutePath).availableBytes }.getOrDefault(0L)
        if (freeBytes <= 0L) return Result.success(freeBytes)
        if (freeBytes <= minReserveBytes) {
            return Result.failure(
                IllegalStateException(
                    "ERR_LOW_SPACE: Very low storage space (${formatBytes(freeBytes)} available)"
                )
            )
        }
        val reqClean = requiredBytes.coerceAtLeast(0L)
        val overhead = maxOf(16L * 1024L * 1024L, reqClean / 100L)
        val needed = reqClean + overhead
        val avail = freeBytes - minReserveBytes
        return if (avail < needed) {
            Result.failure(
                IllegalStateException(
                    "ERR_LOW_SPACE: Need ${formatBytes(needed + minReserveBytes)} free space, only ${formatBytes(freeBytes)} available"
                )
            )
        } else {
            Result.success(freeBytes)
        }
    }

    suspend fun backupAppApk(
        app: AppEntry,
        request: BackupRequest,
        onProgress: (percent: Int, phase: String, item: String) -> Unit
    ): Result<BackupRecord> = backupAppApk(
        app = app,
        request = request,
        sealMetadata = true,
        skipExternalParts = false,
        privilegeProvider = StandardPrivilegeProvider(),
        finalizeCommit = true,
        onProgress = onProgress
    )

    suspend fun backupAppApk(
        app: AppEntry,
        request: BackupRequest,
        sealMetadata: Boolean,
        skipExternalParts: Boolean = false,
        privilegeProvider: PrivilegeProvider = StandardPrivilegeProvider(),
        finalizeCommit: Boolean = true,
        onProgress: (percent: Int, phase: String, item: String) -> Unit
    ): Result<BackupRecord> = withContext(Dispatchers.IO) {
        var allocatedDir: File? = null
        var commitFinished = false
        val timer = StageTimer()
        try {
            val res = runCatching {
                val skipReason = RevSecurityGuards.skipReasonForPackage(
                    packageName = app.packageName,
                    activeMode = privilegeProvider.mode,
                    selfPackage = context.packageName
                )
                if (skipReason != null) {
                    error("ERR_SKIPPED_PACKAGE: $skipReason")
                }
                if (finalizeCommit && !skipExternalParts && !request.dryRun && request.mode == BackupMode.FULL) {
                    if (RevNativeBridge.isAvailable) {
                        return@withContext SbaLiveEngine.backupAppLocalSba(store, app, request, onProgress)
                    } else {
                        SbaLayoutManager.logNativeFallbackOnce { android.util.Log.w("RevBackup", it) }
                    }
                }
                val unavailableParts = mutableListOf<UnifiedBackupPart>()
                if (!skipExternalParts) {
                    val requestedWithExtras = buildSet {
                        addAll(request.items)
                        if (request.includeSsaid) add(BackupItemType.SSAID)
                    }
                    val plan = BackupPlanner.planAppBackup(app, requestedWithExtras, privilegeProvider)
                    if (request.items.isNotEmpty() && BackupItemType.APK !in request.items && plan.includedItems.isEmpty()) {
                        val reason = plan.parts.firstOrNull()?.reason?.ifBlank { plan.blockReason } ?: plan.blockReason
                        error("ERR_UNAVAILABLE: $reason")
                    }
                    for (planned in plan.parts) {
                        if (planned.status == PlanPartStatus.UNAVAILABLE_MODE) {
                            unavailableParts.add(
                                UnifiedBackupPart(
                                    partId = planned.itemType.apiKey,
                                    status = PartStatus.SKIPPED,
                                    errorCode = "ERR_UNAVAILABLE",
                                    errorMessage = planned.reason
                                )
                            )
                        }
                    }
                    if (request.includeNetpolicy) {
                        unavailableParts.add(
                            UnifiedBackupPart(
                                partId = "netpolicy",
                                status = PartStatus.SKIPPED,
                                errorCode = "ERR_UNAVAILABLE",
                                errorMessage = "Capturing or restoring network policy requires Root."
                            )
                        )
                    }
                }
                val unavailableIds = unavailableParts.map { it.partId }.toSet()

                val wantsApk = BackupItemType.APK in request.items || request.items.isEmpty()
                val sourceFiles = if (wantsApk) {
                    buildList {
                        if (app.sourceDir.isNotBlank()) {
                            val f = File(app.sourceDir)
                            if (f.exists() && f.canRead()) add("base.apk" to f)
                        }
                        app.splitSourceDirs.forEachIndexed { idx, path ->
                            val f = File(path)
                            if (f.exists() && f.canRead()) add("split_${idx}_${f.name}" to f)
                        }
                    }
                } else {
                    emptyList()
                }
                if (wantsApk && sourceFiles.isEmpty()) {
                    error("ERR_NO_APK: Cannot read APK files for ${app.packageName}")
                }

                val extRoot = Environment.getExternalStorageDirectory()
                val readableExtras = linkedMapOf<BackupItemType, File>()
                if (!skipExternalParts && extRoot != null) {
                    for ((itemType, relSub) in listOf(
                        BackupItemType.MEDIA to "Android/media/${app.packageName}",
                        BackupItemType.OBB to "Android/obb/${app.packageName}",
                        BackupItemType.EXTERNAL to "Android/data/${app.packageName}"
                    )) {
                        if (itemType !in request.items || itemType.apiKey in unavailableIds) continue
                        val dir = File(extRoot, relSub)
                        if (!dir.exists()) {
                            // On Android 11+, scoped storage may hide or block Android/data and Android/obb
                            if ((itemType == BackupItemType.EXTERNAL || itemType == BackupItemType.OBB) &&
                                Build.VERSION.SDK_INT >= Build.VERSION_CODES.R
                            ) {
                                unavailableParts.add(
                                    UnifiedBackupPart(
                                        partId = itemType.apiKey,
                                        status = PartStatus.SKIPPED,
                                        errorCode = "ERR_UNAVAILABLE",
                                        errorMessage = "Android 11+ restricts ${relSub.substringBeforeLast('/')}; enable Shizuku or Root.",
                                        sourcePath = dir.absolutePath
                                    )
                                )
                            }
                        } else if (!dir.canRead() || dir.listFiles() == null) {
                            unavailableParts.add(
                                UnifiedBackupPart(
                                    partId = itemType.apiKey,
                                    status = PartStatus.SKIPPED,
                                    errorCode = "ERR_UNAVAILABLE",
                                    errorMessage = "Cannot read $relSub without Shizuku or Root access.",
                                    sourcePath = dir.absolutePath
                                )
                            )
                        } else {
                            readableExtras[itemType] = dir
                        }
                    }
                }

                val apkBytes = if (wantsApk) sourceFiles.sumOf { it.second.length() } else 0L
                val cfg = store.readConfig()
                val partLimits = request.perPartSizeLimits ?: cfg.perPartSizeLimits
                val maxSizeMb = if (request.maxSizeMb > 0) request.maxSizeMb else (cfg.appMaxSizeMb[app.packageName] ?: 0)
                if (wantsApk && maxSizeMb > 0 && apkBytes > maxSizeMb.toLong() * 1024L * 1024L) {
                    error("ERR_SIZE_LIMIT: ${app.packageName} APK exceeds max size limit (${formatBytes(apkBytes)} > $maxSizeMb MiB)")
                }
                val extraPartSizes = linkedMapOf<BackupItemType, Long>()
                val iterator = readableExtras.entries.iterator()
                while (iterator.hasNext()) {
                    val (etype, edir) = iterator.next()
                    val sz = calculateDirectorySize(edir)
                    val limitMb = partLimits.limitMbForPart(etype.apiKey)
                    if (limitMb > 0 && sz > limitMb.toLong() * 1024L * 1024L) {
                        unavailableParts.add(
                            UnifiedBackupPart(
                                partId = etype.apiKey,
                                status = PartStatus.SKIPPED,
                                errorCode = "ERR_SIZE_LIMIT",
                                errorMessage = "${etype.label} (${formatBytes(sz)}) exceeds $limitMb MiB limit",
                                sourcePath = edir.absolutePath
                            )
                        )
                        iterator.remove()
                        continue
                    }
                    extraPartSizes[etype] = sz
                }
                val totalBytes = apkBytes + extraPartSizes.values.sum()
                if (!request.dryRun) {
                    if (apkBytes > 0L) {
                        checkTargetFreeSpace(backupsRoot, apkBytes, cfg).getOrThrow()
                    }
                    for ((_, pBytes) in extraPartSizes) {
                        if (pBytes > 0L) {
                            checkTargetFreeSpace(backupsRoot, pBytes, cfg).getOrThrow()
                        }
                    }
                }

                val backedItems = buildList {
                    if (wantsApk) add("apk")
                    readableExtras.keys.forEach { add(it.apiKey) }
                }

            if (request.dryRun) {
                onProgress(100, "dry-run", "apk")
                appendAudit("backup-dry-run", app.packageName, "ok", "Estimated ${formatBytes(totalBytes)} (${sourceFiles.size} APK files, ${backedItems.size} parts)")
                return@runCatching BackupRecord(
                    ref = "dry-run://${app.packageName}",
                    packageName = app.packageName,
                    label = app.label,
                    versionName = app.versionName,
                    versionCode = app.versionCode,
                    createdAt = store.nowIso(),
                    mode = "dry-run",
                    compression = request.compression.apiKey,
                    sizeBytes = totalBytes,
                    note = "Dry run estimate: ${sourceFiles.size} APK file(s)",
                    items = backedItems
                )
            }

            val backupDir = unified.allocateBackupDir(
                kind = BackupKind.APP,
                scopeId = app.packageName,
                suffixHint = app.versionCode.toString(),
                baseRoot = unified.userRoot(request.userId)
            )
            allocatedDir = backupDir

            // Save app icon locally so uninstalled backups retain their icon cleanly (reuse cached icon.png for same versionCode)
            timer.measure("icon") {
                runCatching {
                    val targetIcon = File(backupDir, "icon.png")
                    val vcSuffix = "_${app.versionCode}"
                    val reusableIcon = unified.scopeRoot(BackupKind.APP, app.packageName)
                        .listFiles()
                        ?.firstOrNull { sibling ->
                            sibling.isDirectory &&
                                sibling != backupDir &&
                                sibling.name.endsWith(vcSuffix) &&
                                File(sibling, "icon.png").let { it.isFile && it.length() > 64L }
                        }
                        ?.let { File(it, "icon.png") }
                    if (reusableIcon != null) {
                        reusableIcon.copyTo(targetIcon, overwrite = true)
                    } else {
                        val drawable = store.env.packageManager.getApplicationIcon(app.packageName)
                        val bmp = if (drawable is BitmapDrawable && drawable.bitmap != null) {
                            drawable.bitmap
                        } else {
                            Bitmap.createBitmap(
                                drawable.intrinsicWidth.coerceIn(48, 128),
                                drawable.intrinsicHeight.coerceIn(48, 128),
                                Bitmap.Config.ARGB_8888
                            ).also { b ->
                                val c = Canvas(b)
                                drawable.setBounds(0, 0, c.width, c.height)
                                drawable.draw(c)
                            }
                        }
                        FileOutputStream(targetIcon).use { bmp.compress(Bitmap.CompressFormat.PNG, 95, it) }
                    }
                }
            }

            var requestedPermCount = 0
            val (grantedPerms, deniedPerms) = timer.measure("perms_query") {
                runCatching {
                    val pi = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                        store.env.packageManager.getPackageInfo(
                            app.packageName,
                            PackageManager.PackageInfoFlags.of(PackageManager.GET_PERMISSIONS.toLong())
                        )
                    } else {
                        @Suppress("DEPRECATION")
                        store.env.packageManager.getPackageInfo(app.packageName, PackageManager.GET_PERMISSIONS)
                    }
                    val names = pi.requestedPermissions.orEmpty()
                    requestedPermCount = names.size
                    val flags = pi.requestedPermissionsFlags ?: IntArray(0)
                    val granted = mutableListOf<String>()
                    val denied = mutableListOf<String>()
                    for (idx in names.indices) {
                        val permName = names[idx]
                        val isGranted = idx < flags.size && (flags[idx] and PackageInfo.REQUESTED_PERMISSION_GRANTED) != 0
                        if (isGranted) {
                            granted.add(permName)
                        } else {
                            val pInfo = runCatching { store.env.packageManager.getPermissionInfo(permName, 0) }.getOrNull()
                            val isRuntime = pInfo != null &&
                                ((pInfo.protectionLevel and PermissionInfo.PROTECTION_MASK_BASE) == PermissionInfo.PROTECTION_DANGEROUS)
                            if (isRuntime) denied.add(permName)
                        }
                    }
                    granted to denied
                }.getOrDefault(emptyList<String>() to emptyList<String>())
            }

            val sharedLibs = app.sharedLibs.ifEmpty {
                runCatching {
                    val ai = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                        store.env.packageManager.getApplicationInfo(app.packageName, PackageManager.ApplicationInfoFlags.of(PackageManager.GET_SHARED_LIBRARY_FILES.toLong()))
                    } else {
                        @Suppress("DEPRECATION")
                        store.env.packageManager.getApplicationInfo(app.packageName, PackageManager.GET_SHARED_LIBRARY_FILES)
                    }
                    ai.sharedLibraryFiles?.toList().orEmpty()
                }.getOrDefault(emptyList())
            }

            val effectivePass = request.passphrase.ifBlank {
                store.resolvePassphraseForBackup(app.packageName, encryptionRequested = request.encryptApk || request.encryptData)
            }
            val shouldEncrypt = (request.encryptApk || request.encryptData) && effectivePass.isNotBlank()

            val partsList = mutableListOf<UnifiedBackupPart>()
            var totalArchiveSize = 0L
            var apkSha = ""
            var finalApkArchive: File? = null

            if (wantsApk) {
                val targetApkArchive = File(backupDir, if (shouldEncrypt) "apk.zip.rvb2" else "apk.zip")
                finalApkArchive = targetApkArchive
                // Write temp file in the SAME directory as targetApkArchive so atomicReplaceFile() is zero-copy.
                val apkTmp = File(backupDir, ".${targetApkArchive.name}.root-${System.nanoTime()}")
                val apkStartMs = System.currentTimeMillis()
                val apkDigest = MessageDigest.getInstance("SHA-256")
                var apkOk = false
                onProgress(15, if (shouldEncrypt) "archiving+encrypting" else "archiving", "apk")
                try {
                    FileOutputStream(apkTmp).use { rawFos ->
                        val digestOut = DigestOutputStream(BufferedOutputStream(rawFos, 512 * 1024), apkDigest)
                        val baseOut = if (shouldEncrypt) {
                            RevVaultCrypto.openEncryptingStream(
                                rawOut = digestOut,
                                passphrase = effectivePass,
                                role = RevVaultCrypto.ROLE_APP_ARCHIVE,
                                useSessionSubkey = true
                            )
                        } else {
                            digestOut
                        }
                        ZipOutputStream(baseOut).use { zos ->
                            // APKs are already ZIP-compressed; level 0 avoids 10-30x wasted single-thread DEFLATE CPU.
                            zos.setLevel(Deflater.NO_COMPRESSION)
                            val copyBuf = ByteArray(512 * 1024)
                            sourceFiles.forEachIndexed { index, (entryName, srcFile) ->
                                val ze = ZipEntry(entryName).apply {
                                    val mt = srcFile.lastModified()
                                    if (mt > 0L) time = mt
                                }
                                zos.putNextEntry(ze)
                                FileInputStream(srcFile).use { fis ->
                                    while (true) {
                                        val n = fis.read(copyBuf)
                                        if (n <= 0) break
                                        zos.write(copyBuf, 0, n)
                                    }
                                }
                                zos.closeEntry()
                                val pct = 15 + (((index + 1) * 40) / sourceFiles.size)
                                onProgress(pct, "archiving", entryName)
                            }
                        }
                        digestOut.flush()
                    }
                    RevPosixFs.atomicReplaceFile(apkTmp, targetApkArchive, fsyncFile = false)
                    apkOk = true
                } finally {
                    if (!apkOk) apkTmp.delete()
                }
                apkSha = apkDigest.digest().joinToString("") { "%02x".format(it) }
                val apkPackMs = System.currentTimeMillis() - apkStartMs
                timer.record("apk_pack", apkPackMs, apkBytes)
                partsList.add(
                    UnifiedBackupPart(
                        partId = "apk",
                        archiveFile = targetApkArchive.name,
                        sha256 = apkSha,
                        sizeBytes = targetApkArchive.length(),
                        status = PartStatus.SUCCESS,
                        durationMs = apkPackMs
                    )
                )
                totalArchiveSize += targetApkArchive.length()
            }

            RevRecoveryKit.writeRecoveryKit(
                targetDir = backupDir,
                packageName = app.packageName,
                compression = request.compression.apiKey,
                encrypted = shouldEncrypt
            )

            // Archive readable shared media/obb/external folders independently per part
            val excludeCache = !(request.backupCacheOverride ?: cfg.includeCache)
            readableExtras.entries.forEachIndexed { idx, (itemType, srcDir) ->
                val partStart = System.currentTimeMillis()
                val estPartBytes = extraPartSizes[itemType] ?: calculateDirectorySize(srcDir)
                val spaceCheck = checkTargetFreeSpace(backupsRoot, estPartBytes, cfg)
                if (spaceCheck.isFailure) {
                    partsList.add(
                        UnifiedBackupPart(
                            partId = itemType.apiKey,
                            status = PartStatus.FAILED,
                            errorCode = "ERR_LOW_SPACE",
                            errorMessage = spaceCheck.exceptionOrNull()?.message ?: "ERR_LOW_SPACE",
                            durationMs = System.currentTimeMillis() - partStart,
                            sourcePath = srcDir.absolutePath
                        )
                    )
                    return@forEachIndexed
                }
                val finalPart = File(backupDir, if (shouldEncrypt) "${itemType.apiKey}.zip.rvb2" else "${itemType.apiKey}.zip")
                val partTmp = File(backupDir, ".${finalPart.name}.root-${System.nanoTime()}")
                val basePct = 60 + (idx * 8)
                onProgress(basePct, "archiving", itemType.apiKey)
                var partEntries = 0
                var partOk = false
                val partDigest = MessageDigest.getInstance("SHA-256")
                runCatching {
                    try {
                        FileOutputStream(partTmp).use { rawFos ->
                            val digestOut = DigestOutputStream(BufferedOutputStream(rawFos, 256 * 1024), partDigest)
                            val baseOut = if (shouldEncrypt) {
                                RevVaultCrypto.openEncryptingStream(
                                    rawOut = digestOut,
                                    passphrase = effectivePass,
                                    role = RevVaultCrypto.ROLE_APP_ARCHIVE,
                                    useSessionSubkey = true
                                )
                            } else {
                                digestOut
                            }
                            ZipOutputStream(baseOut).use { zos ->
                                zos.setLevel(
                                    if (request.compression == CompressionCodec.NONE) Deflater.NO_COMPRESSION
                                    else Deflater.BEST_SPEED
                                )
                                val partCopyBuf = ByteArray(256 * 1024)
                                srcDir.walkTopDown().filter { it.isFile && it.canRead() }.forEach { file ->
                                    val rel = file.relativeTo(srcDir).path.replace('\\', '/')
                                    if (excludeCache && (rel == "cache" || rel.startsWith("cache/") || rel == "code_cache" || rel.startsWith("code_cache/"))) {
                                        return@forEach
                                    }
                                    if (request.excludeGlobs.any { RevSecurityGuards.matchesGlob(rel, it) }) return@forEach
                                    if (request.includeGlobs.isNotEmpty() &&
                                        request.includeGlobs.none { RevSecurityGuards.matchesGlob(rel, it) }
                                    ) return@forEach
                                    val ze = ZipEntry(rel).apply {
                                        val mt = file.lastModified()
                                        if (mt > 0L) time = mt
                                    }
                                    zos.putNextEntry(ze)
                                    FileInputStream(file).use { fis ->
                                        while (true) {
                                            val n = fis.read(partCopyBuf)
                                            if (n <= 0) break
                                            zos.write(partCopyBuf, 0, n)
                                        }
                                    }
                                    zos.closeEntry()
                                    partEntries++
                                }
                            }
                            digestOut.flush()
                        }
                        if (partEntries > 0) {
                            RevPosixFs.atomicReplaceFile(partTmp, finalPart, fsyncFile = false)
                            partOk = true
                        }
                    } finally {
                        if (!partOk) partTmp.delete()
                    }
                    if (partOk && finalPart.exists()) {
                        val partPackMs = System.currentTimeMillis() - partStart
                        val partSha = partDigest.digest().joinToString("") { "%02x".format(it) }
                        timer.record("part_${itemType.apiKey}_pack", partPackMs, finalPart.length())
                        totalArchiveSize += finalPart.length()
                        partsList.add(
                            UnifiedBackupPart(
                                partId = itemType.apiKey,
                                archiveFile = finalPart.name,
                                sha256 = partSha,
                                sizeBytes = finalPart.length(),
                                status = PartStatus.SUCCESS,
                                durationMs = System.currentTimeMillis() - partStart,
                                sourcePath = srcDir.absolutePath
                            )
                        )
                    } else {
                        partsList.add(
                            UnifiedBackupPart(
                                partId = itemType.apiKey,
                                status = PartStatus.SKIPPED,
                                errorCode = "ERR_EMPTY_PART",
                                errorMessage = "No matching files in ${srcDir.name}",
                                durationMs = System.currentTimeMillis() - partStart,
                                sourcePath = srcDir.absolutePath
                            )
                        )
                    }
                }.onFailure { err ->
                    if (err is CancellationException) throw err
                    partsList.add(
                        UnifiedBackupPart(
                            partId = itemType.apiKey,
                            status = PartStatus.FAILED,
                            errorCode = "ERR_PART_FAILED",
                            errorMessage = err.message ?: "Failed to archive ${itemType.apiKey}",
                            durationMs = System.currentTimeMillis() - partStart,
                            sourcePath = srcDir.absolutePath
                        )
                    )
                }
            }

            for (unavail in unavailableParts) {
                if (partsList.none { it.partId == unavail.partId }) {
                    partsList.add(unavail)
                }
            }

            // Phase 2: no post-write read-back SHA-256 verification;
            // checksums were computed inline during write via DigestOutputStream.

            val nowMs = System.currentTimeMillis()
            val createdIso = UnifiedManifestCodec.formatMsToIso(nowMs)
            val extraRaw = JSONObject().apply {
                put("engine", "revbackup-native")
                put("apk_last_modified", File(app.sourceDir).takeIf { it.exists() }?.lastModified() ?: 0L)
                put("apk_size_bytes", app.apkSizeBytes)
                put("encryption_scheme", if (shouldEncrypt) "rvb2-v3-argon2id-aes256gcm" else "none")
                put("items", JSONArray(partsList.filter { it.status == PartStatus.SUCCESS }.map { it.partId }))
            }

            val commitStartNs = System.nanoTime()
            val committed = unified.commitBackup(
                dir = backupDir,
                manifest = UnifiedManifest(
                    backupId = backupDir.name,
                    ref = backupDir.absolutePath,
                    kind = BackupKind.APP,
                    scopeId = app.packageName,
                    title = app.label,
                    createdAt = createdIso,
                    createdAtMs = nowMs,
                    mode = request.mode.apiKey,
                    compression = request.compression.apiKey,
                    encrypted = shouldEncrypt,
                    verified = finalizeCommit,
                    sizeBytes = totalArchiveSize,
                    dest = request.destId,
                    userId = request.userId,
                    parts = partsList,
                    note = request.note,
                    timingSpans = timer.toDurationMap(),
                    appMeta = UnifiedAppMeta(
                        packageName = app.packageName,
                        versionName = app.versionName,
                        versionCode = app.versionCode,
                        installerPackage = app.installerPackage.orEmpty(),
                        isSplitApk = app.isSplitApk,
                        splitCount = app.splitCount,
                        sharedLibs = sharedLibs,
                        deviceSdk = Build.VERSION.SDK_INT,
                        deviceAbi = RootShell.primaryAbi(),
                        deviceRoot = "Standard Mode",
                        grantedPermissions = grantedPerms,
                        deniedPermissions = deniedPerms,
                        requestedPermissionsCount = requestedPermCount
                    )
                ),
                passphrase = if (sealMetadata && shouldEncrypt) effectivePass else "",
                extraRawFields = extraRaw,
                finalizeCommit = finalizeCommit
            )
            timer.record("manifest_commit", (System.nanoTime() - commitStartNs) / 1_000_000L)
            commitFinished = true

            if (finalizeCommit) {
                // Update scan marker for fast change detection
                runCatching {
                    File(unified.scopeRoot(BackupKind.APP, app.packageName), ".scan_marker").writeText(nowMs.toString())
                }

                val finalBackedTypes = committed.succeededPartIds
                onProgress(100, "verified", finalBackedTypes.joinToString("+"))
                appendAudit(
                    op = "backup",
                    target = app.packageName,
                    status = if (committed.runStatus == RunStatus.COMPLETED_WITH_ISSUES) "partial" else "ok",
                    detail = "Saved ${finalBackedTypes.joinToString("+")} (${formatBytes(committed.sizeBytes)}${if (shouldEncrypt) ", encrypted" else ""})",
                    code = "ERR_NONE",
                    timingSpans = timer.toDurationMap(),
                    stageTimings = timer.snapshot()
                )
            }

            committed.toBackupRecord().copy(timingSpans = timer.toDurationMap())
            }
            res.onFailure { if (it is CancellationException) throw it }
            res
        } finally {
            if (!commitFinished) {
                allocatedDir?.let { dir -> runCatching { dir.deleteRecursively() } }
            }
        }
    }



    suspend fun restoreAppLocal(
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
    ): Result<String> = restoreAppLocalImpl(
        ref, passphrase, selectedItems, installer, silentBackend, installerPackage,
        allowDowngrade, inPlaceDowngrade, allowInteractiveFallback, targetUserIdOverride, onProgress
    )

    internal class NonClosingStream(private val delegate: InputStream) : InputStream() {
        override fun read(): Int = delegate.read()
        override fun read(b: ByteArray, off: Int, len: Int): Int = delegate.read(b, off, len)
        override fun available(): Int = delegate.available()
        override fun close() {
            // Keep underlying DigestInputStream open so trailing bytes can be drained before SHA-256 check
        }
    }

    fun resolveShizukuReadableStagingParent(backupsRootDir: File = backupsRoot): File {
        return context.externalCacheDir?.takeIf {
            it.exists() || runCatching { it.mkdirs() }.getOrDefault(false)
        }?.takeIf {
            RevSecurityGuards.isAllowedReadPath(it.absolutePath)
        } ?: backupsRootDir.takeIf {
            (it.exists() || runCatching { it.mkdirs() }.getOrDefault(false)) &&
                RevSecurityGuards.isAllowedReadPath(it.absolutePath)
        } ?: context.cacheDir
    }

    suspend fun restoreAppLocalWithOutcomes(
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
    ): Result<RevPrivilegedAppEngine.RestoreExecutionOutcome> = restoreAppLocalWithOutcomesImpl(
        ref, passphrase, selectedItems, installer, silentBackend, installerPackage,
        allowDowngrade, inPlaceDowngrade, allowInteractiveFallback, privilegeProvider,
        skipUnavailablePlanning, targetUserIdOverride, preUnsealedManifestJson,
        preMatchedPassphrase, hasDependentParts, installMutex, onProgress
    )

    suspend fun deleteBackup(ref: String): Boolean = unified.deleteBackup(ref)

    suspend fun prunePackageBackups(packageName: String, keep: Int): Int =
        unified.applyRetention(BackupKind.APP, packageName, BackupRetentionStrategy.Conditional(keep))

    companion object {
        internal const val MAX_ZIP_EXTRACT_BYTES = 64L * 1024L * 1024L * 1024L
    }
}
