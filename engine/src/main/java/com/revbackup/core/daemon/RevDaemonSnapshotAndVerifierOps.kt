package com.revbackup.core.daemon

import com.revbackup.core.archive.RevMirrorEngine
import com.revbackup.core.archive.RevPosixFs
import com.revbackup.core.archive.RevSnapshotEngine
import com.revbackup.core.ipc.IRevProgressCallback
import com.revbackup.core.security.RevSecurityGuards
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

private fun resolveVerifierGuardFile(): File? = when (android.os.Process.myUid()) {
    0 -> File(RevDaemonSystemOps.VERIFIER_GUARD_FILE_ROOT)
    2000 -> File(RevDaemonSystemOps.VERIFIER_GUARD_FILE_SHELL)
    else -> null
}

/**
 * Batch install verifier & Auto-Backup guard:
 * Works under BOTH Root (`uid 0`) and Shizuku (`uid 2000`).
 * Temporarily disables:
 * 1. `package_verifier_enable` (if currently `1`)
 * 2. `verifier_verify_adb_installs` (if currently `1`)
 * 3. Android BackupManagerService (`bmgr enable false` if currently enabled) — prevents
 *    Google Cloud Auto-Backup from racing and overwriting local App Data right after install!
 */
private fun RevDaemonSystemOps.acquireVerifierGuardLocked(): Boolean {
    val guardFile = resolveVerifierGuardFile() ?: return false
    return runCatching {
        val prevVerifierEnable = getSystemSetting("global", "package_verifier_enable").optString("value", "").trim()
        val prevVerifyAdb = getSystemSetting("global", "verifier_verify_adb_installs").optString("value", "").trim()
        val prevConsent = getSystemSetting("global", "package_verifier_user_consent").optString("value", "").trim()
        val bmgrProbe = runFixedProcess(listOf("bmgr", "enabled"), 6)
        val bmgrWasEnabled = bmgrProbe.first == 0 && isBmgrCurrentlyEnabledOutput(bmgrProbe.second)

        val needToggleVerifier = prevVerifierEnable == "1"
        val needToggleAdb = prevVerifyAdb == "1"
        if (!needToggleVerifier && !needToggleAdb && !bmgrWasEnabled) {
            return false
        }

        guardFile.parentFile?.mkdirs()
        val payload = JSONObject()
            .put("toggled_package_verifier_enable", needToggleVerifier)
            .put("package_verifier_enable", prevVerifierEnable)
            .put("toggled_verifier_verify_adb_installs", needToggleAdb)
            .put("verifier_verify_adb_installs", prevVerifyAdb)
            .put("package_verifier_user_consent", prevConsent)
            .put("bmgr_was_enabled", bmgrWasEnabled)
            .put("ts", System.currentTimeMillis())
            .toString()
        guardFile.writeText(payload)
        runCatching { android.system.Os.chmod(guardFile.absolutePath, 0b110_000_000) }

        var anyChanged = false
        if (needToggleVerifier && putSystemSetting("global", "package_verifier_enable", "0")) {
            anyChanged = true
        }
        if (needToggleAdb && putSystemSetting("global", "verifier_verify_adb_installs", "0")) {
            anyChanged = true
        }
        if (bmgrWasEnabled && runFixedProcess(listOf("bmgr", "enable", "false"), 6).first == 0) {
            anyChanged = true
        }
        if (!anyChanged) {
            guardFile.delete()
        }
        anyChanged
    }.getOrDefault(false)
}

internal fun RevDaemonSystemOps.beginBatchVerifierGuardImpl(): Boolean = synchronized(verifierGuardLock) {
    if (resolveVerifierGuardFile() == null) return false
    if (batchVerifierDepth == 0) {
        batchVerifierToggled = acquireVerifierGuardLocked()
    }
    batchVerifierDepth++
    batchVerifierToggled
}

internal fun RevDaemonSystemOps.endBatchVerifierGuardImpl(): Boolean = synchronized(verifierGuardLock) {
    if (resolveVerifierGuardFile() == null) return false
    if (batchVerifierDepth > 0) {
        batchVerifierDepth--
    }
    if (batchVerifierDepth == 0 && batchVerifierToggled) {
        batchVerifierToggled = false
        return restoreVerifierGuardIfNeeded()
    }
    false
}

internal fun RevDaemonSystemOps.restoreVerifierGuardIfNeededImpl(): Boolean = synchronized(verifierGuardLock) {
    val guardFile = resolveVerifierGuardFile() ?: return false
    batchVerifierDepth = 0
    batchVerifierToggled = false
    if (!guardFile.exists()) return false
    return runCatching {
        val json = JSONObject(guardFile.readText())
        if (json.optBoolean("toggled_package_verifier_enable", false)) {
            val prev = json.optString("package_verifier_enable", "1")
            if (prev.isNotBlank() && prev != "null") {
                putSystemSetting("global", "package_verifier_enable", prev)
            }
        }
        val toggledAdb = json.optBoolean("toggled_verifier_verify_adb_installs", true)
        if (toggledAdb) {
            val prevVerifyAdb = json.optString("verifier_verify_adb_installs", "")
            if (prevVerifyAdb.isNotBlank() && prevVerifyAdb != "null") {
                putSystemSetting("global", "verifier_verify_adb_installs", prevVerifyAdb)
            } else if (!json.has("toggled_verifier_verify_adb_installs")) {
                deleteSystemSetting("global", "verifier_verify_adb_installs")
            }
        }
        val prevConsent = json.optString("package_verifier_user_consent", "")
        if (prevConsent.isNotBlank() && prevConsent != "null") {
            putSystemSetting("global", "package_verifier_user_consent", prevConsent)
        }
        if (json.optBoolean("bmgr_was_enabled", false)) {
            runFixedProcess(listOf("bmgr", "enable", "true"), 6)
        }
        guardFile.delete()
        true
    }.getOrDefault(false)
}

internal fun <T> RevDaemonSystemOps.withInstallVerifierGuardImpl(block: () -> T): T {
    if (resolveVerifierGuardFile() == null) return block()
    var toggledSingle = false
    synchronized(verifierGuardLock) {
        if (batchVerifierDepth > 0) {
            // Already guarded once for the entire batch — skip per-app spawns!
        } else {
            toggledSingle = acquireVerifierGuardLocked()
        }
    }
    return try {
        block()
    } finally {
        if (toggledSingle) {
            restoreVerifierGuardIfNeeded()
        }
    }
}

internal fun createDaemonSnapshotImpl(
    sourceDir: String,
    repoDir: String,
    excludeCache: Boolean,
    includeGlobs: List<String>,
    excludeGlobs: List<String>,
    passphrase: String,
    dryRun: Boolean,
    callback: IRevProgressCallback?
): JSONObject {
    if (!RevSecurityGuards.isAllowedReadPath(sourceDir) || !RevSecurityGuards.isAllowedWritePath(repoDir)) {
        return JSONObject().put("ok", false).put("code", "ERR_PATH_REJECTED").put("message", "Snapshot path outside allowed roots")
    }
    val src = File(sourceDir)
    if (!src.exists() || !src.isDirectory) {
        return JSONObject().put("ok", false).put("code", "ERR_NOT_FOUND").put("message", "Snapshot source not found: $sourceDir")
    }
    return runCatching {
        val isAppDataSrc = sourceDir.startsWith("/data/user/") ||
            sourceDir.startsWith("/data/user_de/") ||
            sourceDir.startsWith("/data/data/")
        val res = RevSnapshotEngine.createSnapshot(
            sourceDir = src,
            repoDir = File(repoDir),
            passphrase = passphrase,
            excludeCache = excludeCache,
            includeGlobs = includeGlobs,
            excludeGlobs = excludeGlobs,
            dryRun = dryRun,
            isAppData = isAppDataSrc,
            onProgress = { pct, item ->
                runCatching { callback?.onProgress(pct, "snapshot", item, 0L, 0L) }
            }
        )
        JSONObject()
            .put("ok", true)
            .put("snapshotId", res.snapshotId)
            .put("filesProcessed", res.filesProcessed)
            .put("bytes", res.totalBytes)
            .put("newChunks", res.newChunksWritten)
            .put("reusedChunks", res.reusedChunks)
            .put("skippedSpecial", res.skippedSpecial)
            .put("dryRun", res.dryRun)
            .put("warnings", JSONArray(res.warnings))
    }.getOrElse { err ->
        JSONObject().put("ok", false).put("code", "ERR_SNAPSHOT").put("message", err.message ?: "Snapshot failed")
    }
}

internal fun restoreDaemonSnapshotImpl(
    repoDir: String,
    snapshotId: String,
    targetDir: String,
    targetUid: Int,
    targetGid: Int,
    restoreSelinux: Boolean,
    cleanRestore: Boolean,
    passphrase: String
): JSONObject {
    if (!RevSecurityGuards.isAllowedReadPath(repoDir) || !RevSecurityGuards.isAllowedWritePath(targetDir)) {
        return JSONObject().put("ok", false).put("code", "ERR_PATH_REJECTED").put("message", "Restore path outside allowed roots")
    }
    val isPrivateApp = targetDir.startsWith("/data/user/") || targetDir.startsWith("/data/user_de/") || targetDir.startsWith("/data/data/")
    if (isPrivateApp && targetUid <= 0) {
        return JSONObject().put("ok", false).put("code", "ERR_UID_NOT_FOUND").put("message", "ERR_UID_NOT_FOUND: Explicit current UID required")
    }
    val dst = File(targetDir)
    return runCatching {
        val effGid = if (targetGid > 0) targetGid else targetUid
        val count = RevSnapshotEngine.restoreSnapshot(
            repoDir = File(repoDir),
            snapshotId = snapshotId,
            targetDir = dst,
            passphrase = passphrase,
            cleanRestore = cleanRestore,
            targetUid = if (isPrivateApp) targetUid else -1,
            targetGid = if (isPrivateApp) effGid else -1
        )
        if (restoreSelinux) {
            RevPosixFs.restoreconRecursive(dst)
        }
        JSONObject().put("ok", true).put("entries", count)
    }.getOrElse { err ->
        val msg = err.message ?: "Snapshot restore failed"
        val code = if (com.revbackup.core.crypto.RevPasswordKeyring.isWrongPasswordError(err)) "ERR_WRONG_PASSWORD" else "ERR_SNAPSHOT_RESTORE"
        JSONObject().put("ok", false).put("code", code).put("message", msg)
    }
}

internal fun syncDaemonMirrorImpl(
    sourceDir: String,
    mirrorDir: String,
    excludeCache: Boolean,
    includeGlobs: List<String>,
    excludeGlobs: List<String>,
    deleteExtraneous: Boolean,
    dryRun: Boolean,
    targetUid: Int,
    targetGid: Int,
    restoreSelinux: Boolean
): JSONObject {
    if (!RevSecurityGuards.isAllowedReadPath(sourceDir) || !RevSecurityGuards.isAllowedWritePath(mirrorDir)) {
        return JSONObject().put("ok", false).put("code", "ERR_PATH_REJECTED").put("message", "Mirror path outside allowed roots")
    }
    val src = File(sourceDir)
    if (!src.exists() || !src.isDirectory) {
        return JSONObject().put("ok", false).put("code", "ERR_NOT_FOUND").put("message", "Mirror source not found: $sourceDir")
    }
    val dst = File(mirrorDir)
    return runCatching {
        val isAppDataSrc = sourceDir.startsWith("/data/user/") ||
            sourceDir.startsWith("/data/user_de/") ||
            sourceDir.startsWith("/data/data/")
        val stats = RevMirrorEngine.syncTree(
            sourceDir = src,
            mirrorDir = dst,
            excludeCache = excludeCache,
            includeGlobs = includeGlobs,
            excludeGlobs = excludeGlobs,
            deleteExtraneous = deleteExtraneous,
            dryRun = dryRun,
            isAppData = isAppDataSrc
        )
        if (!dryRun) {
            if (RevPosixFs.isDirectMediaBackingPath(dst)) {
                RevPosixFs.alignMediaOwnershipRecursive(dst, preferredGid = targetGid)
            } else if (targetUid > 0) {
                val effGid = if (targetGid > 0) targetGid else targetUid
                val cacheGid = if (RevPosixFs.isPrivateAppDataRoot(dst)) RevPosixFs.computeCacheGidForUid(targetUid) else -1
                RevPosixFs.chownRecursive(dst, targetUid, effGid, cacheGid)
                if (RevPosixFs.isPrivateAppDataRoot(dst)) {
                    RevPosixFs.chownTargetRootAndTopCacheDirs(dst, targetUid, effGid, cacheGid)
                }
            }
        }
        if (!dryRun && restoreSelinux) {
            RevPosixFs.restoreconRecursive(dst)
        }
        JSONObject()
            .put("ok", true)
            .put("copiedFiles", stats.copiedFiles)
            .put("skippedUnchanged", stats.skippedUnchanged)
            .put("deletedFiles", stats.deletedFiles)
            .put("skippedSpecial", stats.skippedSpecial)
            .put("bytes", stats.bytesCopied)
            .put("dryRun", stats.dryRun)
            .put("warnings", JSONArray(stats.warnings))
    }.getOrElse { err ->
        JSONObject().put("ok", false).put("code", "ERR_MIRROR").put("message", err.message ?: "Mirror sync failed")
    }
}
