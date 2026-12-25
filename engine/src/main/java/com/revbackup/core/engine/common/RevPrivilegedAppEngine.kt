package com.revbackup.core.engine.common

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
import com.revbackup.core.engine.backup.RevAppBackupEngine
import com.revbackup.core.engine.backup.backupAppWithRevCoreImpl
import com.revbackup.core.engine.restore.restoreAppWithOutcomesImpl
import com.revbackup.core.engine.vault.RevVaultStore


/**
 * Privileged Root & Shizuku backup/restore pipeline powered by RevCore daemon + [UnifiedBackupStore].
 *
 * Features:
 * - Full archives (TAR + Zstd + Argon2id/AES-256-GCM), deduplicated Snapshots,
 *   and 1:1 delta Mirrors across private CE/DE data and External/OBB/Media folders.
 * - Per-part failure isolation: keeps APK-only backups (`RunStatus.COMPLETED_WITH_ISSUES`) if DATA fails.
 * - Change detection (`hasAppChangedSinceBackup`) using APK versionCode/mtime + `.scan_marker` `find -newer`.
 * - Pre-restore installed + hidden-package verification and current UID/GID lookup + SELinux restorecon.
 */
class RevPrivilegedAppEngine(
    internal val store: RevVaultStore,
    internal val appEngine: RevAppBackupEngine
) {
    internal val context: Context get() = store.context
    internal val unified: UnifiedBackupStore get() = store.unifiedStore
    internal fun resolvePassphrase(pkg: String): String = store.resolvePassphrase(pkg)
    internal fun sha256OfFile(f: File): String = store.sha256Public(f)

    data class RestoreExecutionOutcome(
        val summary: String,
        val partResults: List<PartOutcome>,
        val runStatus: OperationRunStatus,
        val timingSpans: Map<String, Long> = emptyMap(),
        val stageTimings: List<StageTiming> = emptyList()
    )

    internal fun privilegeModeForBackend(backend: com.revbackup.core.privilege.DaemonBackend): PrivilegeMode =
        if (backend == com.revbackup.core.privilege.DaemonBackend.ROOT) PrivilegeMode.ROOT else PrivilegeMode.SHIZUKU

    internal fun currentKeystoreFingerprint(): String =
        "${Build.MANUFACTURER}|${Build.MODEL}|${Build.VERSION.SDK_INT}|${Build.FINGERPRINT.hashCode()}"

    internal fun checkDestinationSpace(targetPath: String, requiredBytes: Long, cfg: AppEngineConfig): Result<Long> {
        if (cfg.skipSpaceChecks || !cfg.spacePreflight || requiredBytes <= 0L) return Result.success(Long.MAX_VALUE)
        var probe: File? = File(targetPath)
        while (probe != null && !probe.exists()) {
            probe = probe.parentFile
        }
        val dir = probe ?: Environment.getDataDirectory()
        val freeBytes = runCatching { StatFs(dir.absolutePath).availableBytes }.getOrDefault(-1L)
        if (freeBytes < 0L) return Result.success(freeBytes)
        val reserveBytes = 50L * 1024L * 1024L
        if (freeBytes <= reserveBytes) {
            return Result.failure(
                IllegalStateException(
                    "ERR_LOW_SPACE: Very low storage space (${RevVaultStore.formatBytes(freeBytes)} available)"
                )
            )
        }
        val reqClean = requiredBytes.coerceAtLeast(0L)
        val overhead = maxOf(16L * 1024L * 1024L, reqClean / 100L)
        val needed = reqClean + overhead
        val avail = freeBytes - reserveBytes
        if (avail < needed) {
            return Result.failure(
                IllegalStateException(
                    "ERR_LOW_SPACE: Need ${RevVaultStore.formatBytes(needed + reserveBytes)} free space, only ${RevVaultStore.formatBytes(freeBytes)} available"
                )
            )
        }
        return Result.success(freeBytes)
    }

    /**
     * Checks whether an installed app has changed since its last backup (APK version/splits/libs OR
     * private data modified newer than `.scan_marker`). Used by Quick Action 103 ("Backup updated").
     */
    suspend fun hasAppChangedSinceBackup(
        app: AppEntry,
        latestBackup: BackupRecord?,
        userId: Int = 0,
        backend: com.revbackup.core.privilege.DaemonBackend? = null
    ): Boolean = withContext(Dispatchers.IO) {
        if (latestBackup == null) return@withContext true
        if (latestBackup.versionCode > 0L && app.versionCode != latestBackup.versionCode) {
            return@withContext true
        }
        if (latestBackup.versionName.isNotBlank() && app.versionName.isNotBlank() && app.versionName != latestBackup.versionName) {
            return@withContext true
        }
        val latestDir = File(latestBackup.ref)
        val sbaMeta = if (com.revbackup.core.sba.SbaLayoutManager.isSbaBackupDir(latestDir) &&
            !com.revbackup.core.sba.SbaLayoutManager.isLegacyBackupDir(latestDir)
        ) {
            runCatching { com.revbackup.core.sba.SbaLayoutManager.readMetadata(latestDir) }.getOrNull()
        } else null

        val baseApkFile = File(app.sourceDir).takeIf { it.isFile }
        if (sbaMeta != null) {
            val savedBaseSize = sbaMeta.parts[com.revbackup.core.sba.SbaContainerFormat.PART_APP]?.sizeMirrored ?: 0L
            if (savedBaseSize > 0L && baseApkFile != null && baseApkFile.length() != savedBaseSize) {
                return@withContext true
            }
            val backupHasSplits = com.revbackup.core.sba.SbaLayoutManager.findPartFile(
                latestDir, com.revbackup.core.sba.SbaContainerFormat.PART_SPLITS, app.packageName
            ) != null
            if (app.splitSourceDirs.isNotEmpty() != backupHasSplits) return@withContext true
            val backupHasLibs = com.revbackup.core.sba.SbaLayoutManager.findPartFile(
                latestDir, com.revbackup.core.sba.SbaContainerFormat.PART_LIBS, app.packageName
            ) != null
            val currentHasApkLibs = app.sharedLibs.any { it.endsWith(".apk", ignoreCase = true) }
            if (currentHasApkLibs != backupHasLibs) return@withContext true
        }

        val latestMs = sbaMeta?.dateBackupUpdated?.takeIf { it > 0L }
            ?: UnifiedManifestCodec.parseIsoToMs(latestBackup.createdAt)
        val apkMtime = baseApkFile?.lastModified() ?: 0L
        if (latestMs > 0L && apkMtime > latestMs) return@withContext true
        if (latestMs > 0L && app.lastUpdateTimeMs > latestMs) return@withContext true
        if (latestMs > 0L && app.splitSourceDirs.any { File(it).takeIf(File::exists)?.lastModified()?.let { m -> m > latestMs } == true }) {
            return@withContext true
        }

        if (backend != null) {
            val isDaemonRoot = RevDaemonClient.isDaemonRootUid(context, backend)
            if (sbaMeta != null) {
                if (isDaemonRoot) {
                    val savedDatMirrored = sbaMeta.parts[com.revbackup.core.sba.SbaContainerFormat.PART_DAT]?.sizeMirrored ?: -1L
                    if (savedDatMirrored >= 0L) {
                        val ceBytes = RevDaemonClient.measurePathBytes(context, backend, "/data/user/$userId/${app.packageName}").coerceAtLeast(0L)
                        val deBytes = RevDaemonClient.measurePathBytes(context, backend, "/data/user_de/$userId/${app.packageName}").coerceAtLeast(0L)
                        // sizeMirrored tracks exact packed file payload; any mismatch indicates modified app data
                        if (ceBytes != savedDatMirrored && (ceBytes + deBytes) != savedDatMirrored) {
                            return@withContext true
                        }
                    }
                }
                val extChecks = listOf(
                    com.revbackup.core.sba.SbaContainerFormat.PART_EXTDAT to "/data/media/$userId/Android/data/${app.packageName}",
                    com.revbackup.core.sba.SbaContainerFormat.PART_EXP to "/data/media/$userId/Android/obb/${app.packageName}",
                    com.revbackup.core.sba.SbaContainerFormat.PART_MED to "/data/media/$userId/Android/media/${app.packageName}"
                )
                for ((code, remotePath) in extChecks) {
                    val savedMirrored = sbaMeta.parts[code]?.sizeMirrored ?: continue
                    val liveBytes = RevDaemonClient.measurePathBytes(context, backend, remotePath).coerceAtLeast(0L)
                    if (liveBytes != savedMirrored) return@withContext true
                }
            } else if (isDaemonRoot) {
                val ceBytes = RevDaemonClient.measurePathBytes(context, backend, "/data/user/$userId/${app.packageName}").coerceAtLeast(0L)
                if (app.dataSizeBytes > 0L && ceBytes != app.dataSizeBytes) return@withContext true
            }
        }
        false
    }


    suspend fun backupAppWithRevCore(
        app: AppEntry,
        request: BackupRequest,
        backend: com.revbackup.core.privilege.DaemonBackend,
        systemManager: RevSystemManager? = null,
        onProgress: (percent: Int, phase: String, item: String) -> Unit
    ): Result<BackupRecord> = backupAppWithRevCoreImpl(app, request, backend, systemManager, onProgress)

    internal suspend fun verifyInstalledAndResolveUid(
        pkg: String,
        userId: Int,
        backend: com.revbackup.core.privilege.DaemonBackend
    ): Int {
        val pmUid = if (userId == 0) {
            runCatching { store.env.packageManager.getApplicationInfo(pkg, 0).uid }.getOrDefault(-1)
        } else -1
        if (userId == 0 && pmUid > 0) return pmUid

        val state = RevDaemonClient.queryPackageState(context, backend, pkg, userId)
        val installed = state.optBoolean("installed", false)
        val hidden = state.optBoolean("hidden", false)
        val daemonUid = state.optInt("uid", -1)

        if ((userId == 0 && pmUid <= 0 && installed) || (hidden && !installed)) {
            error("ERR_PACKAGE_HIDDEN: Package $pkg is hidden from PackageManager queries, but is visible through elevated verification. Stopping restore.")
        }
        if (!installed) {
            error("ERR_PACKAGE_NOT_INSTALLED: Package $pkg is not installed for user $userId. Install the APK first.")
        }
        if (daemonUid <= 0) {
            error("ERR_UID_NOT_FOUND: Cannot resolve current UID for installed package $pkg.")
        }
        return daemonUid
    }

    internal suspend fun waitForAppDataDir(
        pkg: String,
        userId: Int,
        backend: com.revbackup.core.privilege.DaemonBackend
    ) {
        if (backend != com.revbackup.core.privilege.DaemonBackend.ROOT) return
        val ceDir = "/data/user/$userId/$pkg"
        repeat(12) { attempt ->
            val listed = RevDaemonClient.listDir(context, backend, ceDir)
            if (listed.optBoolean("ok", false)) return
            if (attempt < 11) delay(200)
        }
    }

    internal fun appendSkippedDependentParts(
        wantedKeys: Set<String>,
        includeSsaid: Boolean,
        includeNetpolicy: Boolean,
        partOutcomes: MutableList<PartOutcome>
    ) {
        val rem = buildSet {
            addAll(wantedKeys - "apk")
            if (includeSsaid) add("ssaid")
            if (includeNetpolicy) add("netpolicy")
        }
        for (key in rem) {
            if (partOutcomes.none { it.partId == key }) {
                partOutcomes.add(
                    PartOutcome(
                        partId = key,
                        label = key.uppercase(),
                        status = PartOutcomeStatus.SKIPPED,
                        errorCode = "ERR_NOT_INSTALLED",
                        errorMessage = "App must be installed to restore other data parts"
                    )
                )
            }
        }
    }

    suspend fun restoreAppWithRevCore(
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
        targetUserIdOverride: Int = -1,
        onProgress: (percent: Int, phase: String, item: String) -> Unit
    ): Result<String> = restoreAppWithOutcomes(
        ref = ref,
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
        targetUserIdOverride = targetUserIdOverride,
        onProgress = onProgress
    ).fold(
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


    suspend fun restoreAppWithOutcomes(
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
    ): Result<RestoreExecutionOutcome> = restoreAppWithOutcomesImpl(
        ref, passphrase, selectedItems, backend, installer, spoofInstaller, systemManager,
        includeSsaid, includeNetpolicy, deepSpoof, asSystem, cleanRestore, allowDowngrade,
        inPlaceDowngrade, includeMagiskDenyList, allowInteractiveFallback, isBatchRestore,
        targetUserIdOverride, installMutex, onProgress
    )
}
