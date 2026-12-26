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
 * Live SBA2 backup/restore orchestrator:
 * - On-disk layout `<backupRoot>/<pkg>/<yyyyMMdd-HHmmss-XX>/` ([SbaLayoutManager])
 * - Native fd-passing daemon pipeline ([SbaDaemonBridge] -> `sba_tar_fd.c`)
 * - Streaming container writer/reader ([SbaContainerWriter] / [SbaContainerReader])
 * - Real POSIX ustar/PAX/GNU tar inner streams ([SbaTarStream])
 * - Per-part SpaceChecker (`need = size + max(16 MiB, 1%)`, `available = free - 50 MiB`),
 *   per-part privilege & size-limit checks, shared-library `.apk` `.libs` install before APK,
 *   sibling-backup APK fallback, hidden-package detection, `force-stop` before restore,
 *   clean downgrade with `.downgrade` rollback, `disable-user` during `extdat` restore,
 *   and `finally (NonCancellable)` post-restore metadata with per-item logs.
 */
object SbaLiveEngine {
    fun resolveZstdLevel(codec: CompressionCodec): Int = codec.zstdLevel

    /**
     * Pre-flight free-space checker:
     * `available = free - 50 MiB` (fails immediately if `free <= 50 MiB`),
     * `need = size + max(16 MiB, size / 100)`.
     */
    fun checkPartSpace(
        targetPath: File,
        partBytes: Long,
        cfg: AppEngineConfig,
        partLabel: String
    ): Result<Unit> {
        if (cfg.skipSpaceChecks || !cfg.spacePreflight) return Result.success(Unit)
        var probe: File? = targetPath
        while (probe != null && !probe.exists()) {
            probe = probe.parentFile
        }
        val validProbe = probe ?: Environment.getDataDirectory()
        val freeBytes = runCatching { StatFs(validProbe.absolutePath).availableBytes }.getOrDefault(-1L)
        if (freeBytes < 0L) return Result.success(Unit)
        if (freeBytes <= SPACE_RESERVE_BYTES) {
            return Result.failure(
                IllegalStateException(
                    "ERR_LOW_SPACE: Very low storage space (${RevVaultStore.formatBytes(freeBytes)} available)"
                )
            )
        }
        val available = freeBytes - SPACE_RESERVE_BYTES
        val cleanSize = partBytes.coerceAtLeast(0L)
        val need = cleanSize + maxOf(SPACE_MIN_OVERHEAD_BYTES, cleanSize / 100L)
        if (available < need) {
            return Result.failure(
                IllegalStateException(
                    "ERR_LOW_SPACE: Insufficient storage space for $partLabel (need ${RevVaultStore.formatBytes(need + SPACE_RESERVE_BYTES)}, available ${RevVaultStore.formatBytes(freeBytes)})"
                )
            )
        }
        return Result.success(Unit)
    }

    fun hiddenPackageErrorMessage(pkg: String): String =
        "ERR_PACKAGE_HIDDEN: Package $pkg is hidden from PackageManager queries, but is visible through elevated verification. Stopping restore."

    /**
     * Pure path-candidate generator for app external storage parts (`type` in `"data"`, `"obb"`, `"media"`).
     * - Root (`isDaemonRoot == true`): kernel-direct `/data/media/<userId>/Android/<type>/<pkg>` (unchanged).
     * - Shizuku (`isDaemonRoot == false`, uid 2000): tries `/storage/emulated/<userId>/Android/<type>/<pkg>` first,
     *   then falls back to `/sdcard/Android/<type>/<pkg>`.
     */
    fun candidateExternalPartPaths(
        isDaemonRoot: Boolean,
        userId: Int,
        type: String,
        pkg: String
    ): List<String> {
        val cleanType = type.trim().trim('/')
        val cleanPkg = pkg.trim().trim('/')
        if (cleanType.isEmpty() || cleanPkg.isEmpty()) return emptyList()
        return if (isDaemonRoot) {
            listOf("/data/media/$userId/Android/$cleanType/$cleanPkg")
        } else {
            listOf(
                "/storage/emulated/$userId/Android/$cleanType/$cleanPkg",
                "/sdcard/Android/$cleanType/$cleanPkg"
            )
        }
    }

    data class ExternalPathProbe(
        val path: String,
        val exists: Boolean,
        val isDirectory: Boolean,
        val readable: Boolean,
        val fileCount: Long = 0L,
        val dirCount: Long = 0L,
        val totalBytes: Long = 0L,
        val reason: String = ""
    )

    data class ExternalPathSelection(
        val selectedPath: String?,
        val fileCount: Long = 0L,
        val dirCount: Long = 0L,
        val totalBytes: Long = 0L,
        val skipCode: String = "",
        val skipReason: String = ""
    )

    fun selectAccessibleExternalPath(
        type: String,
        probes: List<ExternalPathProbe>
    ): ExternalPathSelection {
        val accessible = probes.firstOrNull { it.exists && it.isDirectory && it.readable }
        if (accessible != null) {
            return ExternalPathSelection(
                selectedPath = accessible.path,
                fileCount = accessible.fileCount,
                dirCount = accessible.dirCount,
                totalBytes = accessible.totalBytes
            )
        }
        val anyDenied = probes.any {
            it.reason == "permission_denied" ||
                it.reason == "root_required" ||
                (it.exists && it.isDirectory && !it.readable)
        }
        return when {
            anyDenied -> ExternalPathSelection(
                selectedPath = null,
                skipCode = "ERR_EXT_INACCESSIBLE",
                skipReason = "Android/$type not accessible without root"
            )
            type == "data" || type == "obb" -> ExternalPathSelection(
                selectedPath = null,
                skipCode = "ERR_EXT_UNAVAILABLE",
                skipReason = "Android/$type not found or not accessible without root"
            )
            else -> ExternalPathSelection(
                selectedPath = null,
                skipCode = "ERR_EXT_NOT_FOUND",
                skipReason = "Android/$type folder not found"
            )
        }
    }

    enum class RestoreVerifyState {
        OK,
        PARTIAL,
        FAILED
    }

    data class RestoreVerificationResult(
        val state: RestoreVerifyState,
        val errorCode: String = "",
        val reason: String = ""
    )

    fun verifyShizukuExternalRestore(
        destExists: Boolean,
        destIsDirectory: Boolean,
        destReadable: Boolean,
        actualFileCount: Long,
        actualTotalBytes: Long,
        expectedFileCount: Long,
        expectedContentBytes: Long
    ): RestoreVerificationResult {
        val expFilesStr = if (expectedFileCount > 0L) "$expectedFileCount files" else "unknown files"
        val expBytesStr = if (expectedContentBytes > 0L) "$expectedContentBytes bytes" else "unknown bytes"
        if (!destExists || !destIsDirectory) {
            return RestoreVerificationResult(
                state = RestoreVerifyState.FAILED,
                errorCode = "ERR_RESTORE_DIR_MISSING",
                reason = "Destination folder missing after restore (expected $expFilesStr, $expBytesStr; actual missing)"
            )
        }
        if (!destReadable) {
            return RestoreVerificationResult(
                state = RestoreVerifyState.FAILED,
                errorCode = "ERR_RESTORE_UNREADABLE",
                reason = "Destination folder unreadable after restore (expected $expFilesStr, $expBytesStr; actual unreadable)"
            )
        }
        val fileCountMismatch = expectedFileCount > 0L && actualFileCount != expectedFileCount
        val bytesMismatch = expectedContentBytes > 0L && actualTotalBytes != expectedContentBytes
        if (fileCountMismatch || bytesMismatch) {
            val isPartial = actualFileCount > 0L || actualTotalBytes > 0L
            val prefix = if (isPartial) "Partial restore" else "Restore verification failed"
            return RestoreVerificationResult(
                state = if (isPartial) RestoreVerifyState.PARTIAL else RestoreVerifyState.FAILED,
                errorCode = if (isPartial) "ERR_RESTORE_PARTIAL" else "ERR_RESTORE_VERIFY",
                reason = "$prefix: expected $expFilesStr ($expBytesStr), actual $actualFileCount files ($actualTotalBytes bytes)"
            )
        }
        return RestoreVerificationResult(state = RestoreVerifyState.OK)
    }

    data class InstalledAppSnapshot(
        val installed: Boolean,
        val hidden: Boolean,
        val isSystem: Boolean,
        val versionCode: Long,
        val versionName: String,
        val baseApkSize: Long,
        val hasSplits: Boolean,
        val hasSharedLibs: Boolean,
        val sourceDir: String,
        val splitSourceDirs: List<String>
    )

    /**
     * Unchanged-APK check (used for skip-install on restore):
     * compares `versionCode`, `versionName`, base APK `sizeMirrored`, `splits` presence, and `libs` presence.
     */
    fun isSameInstalledApk(
        snap: InstalledAppSnapshot,
        apkDir: File,
        apkMeta: LocalMetadata,
        pkg: String,
        appFile: File
    ): Boolean {
        if (!snap.installed || snap.versionCode <= 0L || apkMeta.versionCode <= 0L) return false
        if (snap.versionCode != apkMeta.versionCode) return false
        if (snap.versionName.isNotBlank() && apkMeta.versionName.isNotBlank() && snap.versionName != apkMeta.versionName) {
            return false
        }
        val backupBaseSize = apkMeta.parts[SbaContainerFormat.PART_APP]?.sizeMirrored?.takeIf { it > 0L }
            ?: if (SbaLayoutManager.hasApkZipMagic(appFile)) appFile.length() else 0L
        if (backupBaseSize > 0L && snap.baseApkSize > 0L && backupBaseSize != snap.baseApkSize) {
            return false
        }
        val backupHasSplits = SbaLayoutManager.findPartFile(apkDir, SbaContainerFormat.PART_SPLITS, pkg) != null
        if (snap.hasSplits != backupHasSplits) return false
        val backupHasLibs = SbaLayoutManager.findPartFile(apkDir, SbaContainerFormat.PART_LIBS, pkg) != null
        if (backupHasLibs && !snap.hasSharedLibs) return false
        return true
    }

    suspend fun backupAppLocalSba(
        store: RevVaultStore,
        app: AppEntry,
        request: BackupRequest,
        onProgress: (percent: Int, phase: String, item: String) -> Unit
    ): Result<BackupRecord> = backupAppLocalSbaImpl(store, app, request, onProgress)

    suspend fun backupAppPrivilegedSba(
        store: RevVaultStore,
        app: AppEntry,
        request: BackupRequest,
        backend: com.revbackup.core.privilege.DaemonBackend,
        onProgress: (percent: Int, phase: String, item: String) -> Unit
    ): Result<BackupRecord> = backupAppPrivilegedSbaImpl(store, app, request, backend, onProgress)

    suspend fun restoreAppLocalSba(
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
    ): Result<RevPrivilegedAppEngine.RestoreExecutionOutcome> = restoreAppLocalSbaImpl(
        store, dir, passphrase, selectedItems, installer, silentBackend, installerPackage,
        allowDowngrade, inPlaceDowngrade, deepSpoof, allowInteractiveFallback, isBatchRestore,
        hasDependentParts, targetUserId, installMutex, onProgress
    )

    suspend fun restoreAppPrivilegedSba(
        store: RevVaultStore,
        dir: File,
        passphrase: String,
        selectedItems: Set<BackupItemType>,
        backend: com.revbackup.core.privilege.DaemonBackend,
        installer: LocalPackageInstaller,
        spoofInstaller: Boolean = false,
        systemManager: com.revbackup.core.system.RevSystemManager? = null,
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
    ): Result<RevPrivilegedAppEngine.RestoreExecutionOutcome> = restoreAppPrivilegedSbaImpl(
        store, dir, passphrase, selectedItems, backend, installer, spoofInstaller,
        systemManager, includeSsaid, includeNetpolicy, deepSpoof, asSystem, cleanRestore,
        allowDowngrade, inPlaceDowngrade, includeMagiskDenyList, allowInteractiveFallback,
        isBatchRestore, targetUserIdOverride, installMutex, onProgress
    )
}

internal const val AID_MEDIA_RW = 1023
internal const val SPACE_RESERVE_BYTES = 50L * 1024L * 1024L
internal const val SPACE_MIN_OVERHEAD_BYTES = 16L * 1024L * 1024L
internal const val MAX_NOTIF_POLICY_XML_CHARS = 48 * 1024
internal const val GMS_PACKAGE = "com.google.android.gms"
