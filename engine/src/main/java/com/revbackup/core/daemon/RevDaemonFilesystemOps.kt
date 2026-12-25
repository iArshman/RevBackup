package com.revbackup.core.daemon

import com.revbackup.core.archive.RevArchiveEngine
import com.revbackup.core.archive.RevPosixFs
import com.revbackup.core.ipc.IRevProgressCallback
import com.revbackup.core.security.RevSecurityGuards
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

internal fun RevDaemonImpl.statPathImpl(path: String): String {
    enforceCallerAuthorized()
    val resolved = resolveBypassPath(path)
    rejectIfRootRequiredForPath(resolved)?.let { return JSONObject().put("exists", false).put("code", "ERR_ROOT_REQUIRED").put("error", "ERR_ROOT_REQUIRED").toString() }
    if (!RevSecurityGuards.isAllowedReadPath(resolved)) {
        return JSONObject().put("exists", false).put("error", "ERR_PATH_REJECTED").toString()
    }
    val file = File(resolved)
    if (!RevPosixFs.isReadableLinkOrFile(file)) {
        return JSONObject().put("exists", false).toString()
    }
    return RevPosixFs.readFileAttributesJson(file)
}

internal fun RevDaemonImpl.listDirImpl(path: String): String {
    enforceCallerAuthorized()
    val resolved = resolveBypassPath(path)
    rejectIfRootRequiredForPath(resolved)?.let { return it }
    if (!RevSecurityGuards.isAllowedReadPath(resolved)) {
        return JSONObject().put("ok", false).put("code", "ERR_PATH_REJECTED").put("error", "ERR_PATH_REJECTED").toString()
    }
    val dir = File(resolved)
    if (!dir.exists() || !dir.isDirectory) {
        return JSONObject().put("ok", false).put("code", "ERR_NOT_FOUND").put("entries", JSONArray()).toString()
    }
    val allChildren = dir.listFiles()?.sortedBy { it.name }.orEmpty()
    val truncated = allChildren.size > RevDaemonImpl.MAX_INLINE_LIST_DIR_ENTRIES
    val arr = JSONArray()
    for (child in allChildren.take(RevDaemonImpl.MAX_INLINE_LIST_DIR_ENTRIES)) {
        val st = RevPosixFs.fastStat(child)
        arr.put(
            JSONObject()
                .put("name", child.name)
                .put("path", child.absolutePath)
                .put("kind", st.kind.name)
                .put("isDir", st.isDir)
                .put("isSymlink", st.isSymlink)
                .put("size", st.size)
                .put("mtime", st.mtimeSec)
        )
    }
    return JSONObject()
        .put("ok", true)
        .put("totalCount", allChildren.size)
        .put("truncated", truncated)
        .put("entries", arr)
        .toString()
}

internal fun RevDaemonImpl.measurePathBytesImpl(path: String): Long {
    enforceCallerAuthorized()
    val resolved = resolveBypassPath(path)
    if (rejectIfRootRequiredForPath(resolved) != null) return 0L
    if (!RevSecurityGuards.isAllowedReadPath(resolved)) return 0L
    val root = File(resolved)
    if (!RevPosixFs.isReadableLinkOrFile(root)) return 0L
    var total = 0L
    fun walk(f: File, depth: Int) {
        if (depth > 32) return
        val st = RevPosixFs.fastStat(f)
        if (st.isSymlink || st.isSpecial) return
        if (st.isDir) {
            f.listFiles()?.forEach { walk(it, depth + 1) }
        } else {
            total += st.size
        }
    }
    walk(root, 0)
    return total
}

internal fun RevDaemonImpl.inspectDirectoryTreeImpl(path: String, excludeCache: Boolean): String {
    enforceCallerAuthorized()
    val resolved = resolveBypassPath(path)
    if (rejectIfRootRequiredForPath(resolved) != null) {
        return JSONObject()
            .put("ok", true)
            .put("exists", false)
            .put("isDirectory", false)
            .put("readable", false)
            .put("fileCount", 0L)
            .put("dirCount", 0L)
            .put("totalBytes", 0L)
            .put("unreadableCount", 0L)
            .put("reason", "root_required")
            .put("path", resolved)
            .toString()
    }
    if (!RevSecurityGuards.isAllowedReadPath(resolved)) {
        return JSONObject()
            .put("ok", false)
            .put("code", "ERR_PATH_REJECTED")
            .put("exists", false)
            .put("isDirectory", false)
            .put("readable", false)
            .put("fileCount", 0L)
            .put("dirCount", 0L)
            .put("totalBytes", 0L)
            .put("unreadableCount", 0L)
            .put("reason", "path_rejected")
            .put("path", resolved)
            .toString()
    }
    val root = File(resolved)
    val exists = root.exists() || RevPosixFs.isReadableLinkOrFile(root)
    if (!exists) {
        return JSONObject()
            .put("ok", true)
            .put("exists", false)
            .put("isDirectory", false)
            .put("readable", false)
            .put("fileCount", 0L)
            .put("dirCount", 0L)
            .put("totalBytes", 0L)
            .put("unreadableCount", 0L)
            .put("reason", "not_found")
            .put("path", resolved)
            .toString()
    }
    if (!root.isDirectory) {
        return JSONObject()
            .put("ok", true)
            .put("exists", true)
            .put("isDirectory", false)
            .put("readable", false)
            .put("fileCount", 0L)
            .put("dirCount", 0L)
            .put("totalBytes", 0L)
            .put("unreadableCount", 0L)
            .put("reason", "not_directory")
            .put("path", resolved)
            .toString()
    }
    val topChildren = runCatching { root.listFiles() }.getOrNull()
    if (topChildren == null || !root.canRead()) {
        return JSONObject()
            .put("ok", true)
            .put("exists", true)
            .put("isDirectory", true)
            .put("readable", false)
            .put("fileCount", 0L)
            .put("dirCount", 0L)
            .put("totalBytes", 0L)
            .put("unreadableCount", 1L)
            .put("reason", "permission_denied")
            .put("path", resolved)
            .toString()
    }
    var fileCount = 0L
    var dirCount = 0L
    var totalBytes = 0L
    var unreadableCount = 0L
    fun walk(children: Array<File>, relPrefix: String, depth: Int) {
        if (depth > 64) return
        for (child in children) {
            val rel = if (relPrefix.isEmpty()) child.name else "$relPrefix/${child.name}"
            if (shouldExcludeSbaRelative(rel, excludeCache)) continue
            val st = RevPosixFs.fastStat(child)
            if (st.isSymlink || st.isSpecial) continue
            if (st.isDir) {
                dirCount++
                val sub = runCatching { child.listFiles() }.getOrNull()
                if (sub == null) {
                    unreadableCount++
                } else {
                    walk(sub, rel, depth + 1)
                }
            } else if (st.isRegularFile) {
                if (!child.canRead()) {
                    unreadableCount++
                } else {
                    fileCount++
                    totalBytes += st.size.coerceAtLeast(0L)
                }
            }
        }
    }
    walk(topChildren, "", 0)
    return JSONObject()
        .put("ok", true)
        .put("exists", true)
        .put("isDirectory", true)
        .put("readable", true)
        .put("fileCount", fileCount)
        .put("dirCount", dirCount)
        .put("totalBytes", totalBytes)
        .put("unreadableCount", unreadableCount)
        .put("reason", "")
        .put("path", resolved)
        .toString()
}

internal fun RevDaemonImpl.readTextFileImpl(path: String): String {
    enforceCallerAuthorized()
    val resolved = resolveBypassPath(path)
    if (rejectIfRootRequiredForPath(resolved) != null) return ""
    if (!RevSecurityGuards.isAllowedReadPath(resolved)) return ""
    val f = File(resolved)
    // Cap direct Binder String parcel at 256 KiB; larger files stream via openFileDescriptor in RevDaemonClient.
    if (!f.exists() || !f.isFile || f.length() > RevDaemonImpl.MAX_INLINE_TEXT_BYTES) return ""
    return runCatching { f.readText() }.getOrDefault("")
}

internal fun RevDaemonImpl.writeTextFileImpl(path: String, content: String): Boolean {
    enforceCallerAuthorized()
    if (content.length > RevDaemonImpl.MAX_INLINE_TEXT_BYTES) return false
    val resolved = resolveBypassPath(path)
    if (rejectIfRootRequiredForPath(resolved) != null) return false
    if (!RevSecurityGuards.isAllowedWritePath(resolved)) return false
    return runCatching {
        val f = File(resolved)
        val parent = f.parentFile?.apply { mkdirs() } ?: return false
        val tmp = File(parent, ".${f.name}.${System.nanoTime()}.tmp")
        try {
            java.io.FileOutputStream(tmp).use { fos ->
                fos.write(content.toByteArray(Charsets.UTF_8))
                fos.flush()
                runCatching { fos.fd.sync() }
            }
            RevPosixFs.atomicReplaceFile(tmp, f)
            RevPosixFs.alignMediaOwnership(f)
            true
        } finally {
            runCatching { if (tmp.exists()) tmp.delete() }
        }
    }.getOrDefault(false)
}

internal fun RevDaemonImpl.mkdirsImpl(path: String): Boolean {
    enforceCallerAuthorized()
    val resolved = resolveBypassPath(path)
    if (rejectIfRootRequiredForPath(resolved) != null) return false
    if (!RevSecurityGuards.isAllowedWritePath(resolved)) return false
    val f = File(resolved)
    return f.exists() || f.mkdirs()
}

internal fun RevDaemonImpl.deletePathImpl(path: String): Boolean {
    enforceCallerAuthorized()
    val resolved = resolveBypassPath(path)
    if (rejectIfRootRequiredForPath(resolved) != null) return false
    if (!RevSecurityGuards.isAllowedWritePath(resolved)) return false
    val canonical = runCatching { File(resolved).canonicalPath }.getOrNull() ?: return false
    if (RevSecurityGuards.ALLOWED_WRITE_ROOTS.any { it.trimEnd('/') == canonical }) return false
    return RevPosixFs.deleteRecursivelyNoFollow(File(resolved))
}

internal fun RevDaemonImpl.packDirectoryWithCodecImpl(
    sourceDir: String,
    outArchivePath: String,
    excludeCache: Boolean,
    includeGlobs: Array<out String>?,
    excludeGlobs: Array<out String>?,
    passphrase: String,
    codecSpec: String,
    callback: IRevProgressCallback?
): String {
    enforceCallerAuthorized()
    val resolvedSrc = resolveBypassPath(sourceDir)
    val resolvedOut = resolveBypassPath(outArchivePath)
    rejectIfRootRequiredForPath(resolvedSrc)?.let { return it }
    rejectIfRootRequiredForPath(resolvedOut)?.let { return it }
    if (!RevSecurityGuards.isAllowedReadPath(resolvedSrc) || !RevSecurityGuards.isAllowedWritePath(resolvedOut)) {
        return errorJson("ERR_PATH_REJECTED", "Source or output path is outside allowed boundaries")
    }
    val src = File(resolvedSrc)
    if (!src.exists() || !src.isDirectory) {
        return errorJson("ERR_NOT_FOUND", "Directory does not exist: $sourceDir")
    }
    return runCatching {
        val outFile = File(resolvedOut)
        val packStartNs = System.nanoTime()
        val stats = RevArchiveEngine.packTreesToArchive(
            sources = listOf(RevArchiveEngine.TreeSource(src, "", excludeCache, includeGlobs?.toList().orEmpty(), excludeGlobs?.toList().orEmpty())),
            outArchiveFile = outFile,
            passphrase = passphrase,
            zstdLevel = RevArchiveEngine.resolveZstdLevel(codecSpec, 1),
            codec = codecSpec,
            onProgress = { pct, item, done, total ->
                runCatching { callback?.onProgress(pct, "packing", item, done, total) }
            }
        )
        val packMs = (System.nanoTime() - packStartNs) / 1_000_000L
        RevPosixFs.alignMediaOwnership(outFile)
        val timings = JSONObject()
            .put("pack_total", packMs)
            .put("bytes", stats.bytesProcessed)
        if (packMs > 0L && stats.bytesProcessed > 0L) {
            timings.put("mb_s", Math.round(((stats.bytesProcessed.toDouble() / 1_048_576.0) / (packMs.toDouble() / 1000.0)) * 10.0) / 10.0)
        }
        JSONObject()
            .put("ok", true)
            .put("entries", stats.entriesProcessed)
            .put("bytes", stats.bytesProcessed)
            .put("archiveSize", outFile.length())
            .put("encrypted", stats.encrypted)
            .put("sha256", stats.archiveSha256)
            .put("skippedSpecial", stats.skippedSpecial)
            .put("warnings", JSONArray(stats.warnings))
            .put("timings", timings)
            .toString()
    }.getOrElse { err ->
        errorJson("ERR_PACK", err.message ?: "Pack directory failed")
    }
}

internal fun RevDaemonImpl.unpackDirectoryImpl(
    archivePath: String,
    targetDir: String,
    passphrase: String,
    callback: IRevProgressCallback?
): String {
    enforceCallerAuthorized()
    val resolvedArchive = resolveBypassPath(archivePath)
    val resolvedTarget = resolveBypassPath(targetDir)
    rejectIfRootRequiredForPath(resolvedArchive)?.let { return it }
    rejectIfRootRequiredForPath(resolvedTarget)?.let { return it }
    if (!RevSecurityGuards.isAllowedReadPath(resolvedArchive) || !RevSecurityGuards.isAllowedWritePath(resolvedTarget)) {
        return errorJson("ERR_PATH_REJECTED", "Archive or target path is outside allowed boundaries")
    }
    return runCatching {
        val unpackStartNs = System.nanoTime()
        val stats = RevArchiveEngine.unpackArchiveToTargets(
            archiveFile = File(resolvedArchive),
            targets = listOf(
                RevArchiveEngine.RestoreTarget(
                    archivePrefix = "",
                    targetDir = File(resolvedTarget),
                    restoreSelinux = false,
                    requireExplicitOwnership = false
                )
            ),
            passphrase = passphrase,
            cleanRestore = false,
            onProgress = { pct, item, done, total ->
                runCatching { callback?.onProgress(pct, "unpacking", item, done, total) }
            }
        )
        val unpackMs = (System.nanoTime() - unpackStartNs) / 1_000_000L
        val timings = JSONObject()
            .put("unpack_total", unpackMs)
            .put("bytes", stats.bytesProcessed)
        if (unpackMs > 0L && stats.bytesProcessed > 0L) {
            timings.put("mb_s", Math.round(((stats.bytesProcessed.toDouble() / 1_048_576.0) / (unpackMs.toDouble() / 1000.0)) * 10.0) / 10.0)
        }
        JSONObject()
            .put("ok", true)
            .put("entries", stats.entriesProcessed)
            .put("bytes", stats.bytesProcessed)
            .put("skippedSpecial", stats.skippedSpecial)
            .put("warnings", JSONArray(stats.warnings))
            .put("timings", timings)
            .toString()
    }.getOrElse { err ->
        errorJson("ERR_UNPACK", err.message ?: "Unpack directory failed")
    }
}

internal fun RevDaemonImpl.backupAppDataTreeWithCodecImpl(
    packageName: String,
    sourceDataDir: String,
    sourceDeDataDir: String,
    outArchivePath: String,
    excludeCache: Boolean,
    includeGlobs: Array<out String>?,
    excludeGlobs: Array<out String>?,
    passphrase: String,
    codecSpec: String,
    callback: IRevProgressCallback?
): String {
    enforceCallerAuthorized()
    if (!RevSecurityGuards.isValidPackageName(packageName)) {
        return errorJson("ERR_INVALID_PACKAGE", "Invalid package name: $packageName")
    }
    if (RevSecurityGuards.isProtectedDaemonTarget(packageName, modeLabel)) {
        return errorJson("ERR_SKIPPED_PACKAGE", "Protected package cannot be archived via daemon: $packageName")
    }
    val resolvedOutArchive = resolveBypassPath(outArchivePath)
    if (!RevSecurityGuards.isAllowedWritePath(resolvedOutArchive)) {
        return errorJson("ERR_PATH_REJECTED", "Invalid archive output path")
    }
    val sources = mutableListOf<RevArchiveEngine.TreeSource>()
    fun resolveExistingDir(rawPath: String, altLegacyPath: String? = null): File? {
        val candidates = buildList {
            add(resolveBypassPath(rawPath))
            if (altLegacyPath != null) add(altLegacyPath)
        }.distinct()
        for (cand in candidates) {
            if (!RevSecurityGuards.isAllowedReadPath(cand)) continue
            val f = File(cand)
            val statOk = runCatching { android.system.OsConstants.S_ISDIR(android.system.Os.stat(cand).st_mode) }.getOrDefault(false)
            if (statOk || (f.exists() && f.isDirectory)) return f
        }
        return null
    }
    if (sourceDataDir.isNotBlank()) {
        val resolvedCe = resolveBypassPath(sourceDataDir)
        rejectIfRootRequiredForPath(resolvedCe)?.let { return it }
        if (!RevSecurityGuards.isAllowedReadPath(resolvedCe)) {
            return errorJson("ERR_PATH_REJECTED", "Disallowed source data path")
        }
        val legacyAlt = if (resolvedCe.startsWith("/data/user/0/")) "/data/data/$packageName" else null
        val isPrivateCe = resolvedCe.startsWith("/data/user/") || resolvedCe.startsWith("/data/data/")
        resolveExistingDir(resolvedCe, legacyAlt)?.let { ceDir ->
            sources.add(
                RevArchiveEngine.TreeSource(
                    rootDir = ceDir,
                    archivePrefix = "ce",
                    excludeCache = excludeCache,
                    includeGlobs = includeGlobs?.toList().orEmpty(),
                    excludeGlobs = excludeGlobs?.toList().orEmpty(),
                    isAppData = isPrivateCe
                )
            )
        }
    }
    if (sourceDeDataDir.isNotBlank()) {
        val resolvedDe = resolveBypassPath(sourceDeDataDir)
        rejectIfRootRequiredForPath(resolvedDe)?.let { return it }
        if (!RevSecurityGuards.isAllowedReadPath(resolvedDe)) {
            return errorJson("ERR_PATH_REJECTED", "Disallowed source DE path")
        }
        resolveExistingDir(resolvedDe)?.let { deDir ->
            sources.add(
                RevArchiveEngine.TreeSource(
                    rootDir = deDir,
                    archivePrefix = "de",
                    excludeCache = excludeCache,
                    includeGlobs = includeGlobs?.toList().orEmpty(),
                    excludeGlobs = excludeGlobs?.toList().orEmpty(),
                    isAppData = true
                )
            )
        }
    }
    if (sources.isEmpty()) {
        return JSONObject()
            .put("ok", false)
            .put("empty", true)
            .put("code", "ERR_NOT_FOUND")
            .put("message", "No app data directory found for $packageName")
            .toString()
    }
    return runCatching {
        val outFile = File(resolvedOutArchive)
        outFile.parentFile?.let { parent ->
            if (!parent.exists()) {
                parent.mkdirs()
                RevPosixFs.alignMediaOwnership(parent)
            }
        }
        val packStartNs = System.nanoTime()
        val stats = RevArchiveEngine.packTreesToArchive(
            sources = sources,
            outArchiveFile = outFile,
            passphrase = passphrase,
            zstdLevel = RevArchiveEngine.resolveZstdLevel(codecSpec, 1),
            codec = codecSpec,
            onProgress = { pct, item, done, total ->
                runCatching { callback?.onProgress(pct, "packing-data", item, done, total) }
            }
        )
        val packMs = (System.nanoTime() - packStartNs) / 1_000_000L
        RevPosixFs.alignMediaOwnership(outFile)
        val timings = JSONObject()
            .put("pack_total", packMs)
            .put("bytes", stats.bytesProcessed)
        if (packMs > 0L && stats.bytesProcessed > 0L) {
            timings.put("mb_s", Math.round(((stats.bytesProcessed.toDouble() / 1_048_576.0) / (packMs.toDouble() / 1000.0)) * 10.0) / 10.0)
        }
        JSONObject()
            .put("ok", true)
            .put("empty", stats.entriesProcessed == 0)
            .put("entries", stats.entriesProcessed)
            .put("bytes", stats.bytesProcessed)
            .put("archiveSize", outFile.length())
            .put("encrypted", stats.encrypted)
            .put("sha256", stats.archiveSha256)
            .put("skippedSpecial", stats.skippedSpecial)
            .put("warnings", JSONArray(stats.warnings))
            .put("timings", timings)
            .toString()
    }.getOrElse { err ->
        errorJson("ERR_PACK", err.message ?: "App data backup failed")
    }
}

internal fun RevDaemonImpl.restoreAppDataTreeWithChecksumImpl(
    packageName: String,
    archivePath: String,
    expectedSha256: String,
    targetDataDir: String,
    targetDeDataDir: String,
    targetUid: Int,
    targetGid: Int,
    cacheGid: Int,
    restoreSelinux: Boolean,
    cleanRestore: Boolean,
    passphrase: String,
    callback: IRevProgressCallback?
): String {
    enforceCallerAuthorized()
    if (!RevSecurityGuards.isValidPackageName(packageName)) {
        return errorJson("ERR_INVALID_PACKAGE", "Invalid package name: $packageName")
    }
    if (RevSecurityGuards.isProtectedDaemonTarget(packageName, modeLabel)) {
        return errorJson("ERR_SKIPPED_PACKAGE", "Protected package cannot be restored via daemon: $packageName")
    }
    val resolvedArchivePath = resolveBypassPath(archivePath)
    if (!RevSecurityGuards.isAllowedReadPath(resolvedArchivePath)) {
        return errorJson("ERR_PATH_REJECTED", "Disallowed archive path")
    }
    val targets = mutableListOf<RevArchiveEngine.RestoreTarget>()
    if (targetDataDir.isNotBlank()) {
        val resolvedTarget = resolveBypassPath(targetDataDir)
        rejectIfRootRequiredForPath(resolvedTarget)?.let { return it }
        if (!RevSecurityGuards.isAllowedWritePath(resolvedTarget)) {
            return errorJson("ERR_PATH_REJECTED", "Disallowed target data path")
        }
        val isPrivateAppData = resolvedTarget.startsWith("/data/user/") || resolvedTarget.startsWith("/data/data/")
        val existingStat = if (!isPrivateAppData) {
            runCatching { android.system.Os.stat(resolvedTarget) }.getOrNull()
        } else null
        val effUid = if (targetUid > 0) targetUid else (existingStat?.st_uid ?: -1)
        val effGid = if (!isPrivateAppData && existingStat != null && existingStat.st_gid > 0) {
            existingStat.st_gid
        } else {
            targetGid
        }
        targets.add(
            RevArchiveEngine.RestoreTarget(
                archivePrefix = "ce",
                targetDir = File(resolvedTarget),
                targetUid = effUid,
                targetGid = effGid,
                cacheGid = cacheGid,
                restoreSelinux = restoreSelinux,
                requireExplicitOwnership = isPrivateAppData
            )
        )
    }
    if (targetDeDataDir.isNotBlank()) {
        val resolvedDeTarget = resolveBypassPath(targetDeDataDir)
        rejectIfRootRequiredForPath(resolvedDeTarget)?.let { return it }
        if (!RevSecurityGuards.isAllowedWritePath(resolvedDeTarget)) {
            return errorJson("ERR_PATH_REJECTED", "Disallowed target DE data path")
        }
        targets.add(
            RevArchiveEngine.RestoreTarget(
                archivePrefix = "de",
                targetDir = File(resolvedDeTarget),
                targetUid = targetUid,
                targetGid = targetGid,
                cacheGid = cacheGid,
                restoreSelinux = restoreSelinux,
                requireExplicitOwnership = true
            )
        )
    }
    if (targets.isEmpty()) {
        return errorJson("ERR_INVALID_TARGET", "No restore targets specified")
    }
    return runCatching {
        val unpackStartNs = System.nanoTime()
        val stats = RevArchiveEngine.unpackArchiveToTargets(
            archiveFile = File(resolvedArchivePath),
            targets = targets,
            passphrase = passphrase,
            cleanRestore = cleanRestore,
            expectedSha256 = expectedSha256,
            onProgress = { pct, item, done, total ->
                runCatching { callback?.onProgress(pct, "restoring-data", item, done, total) }
            }
        )
        val unpackMs = (System.nanoTime() - unpackStartNs) / 1_000_000L
        val timings = JSONObject()
            .put("unpack_total", unpackMs)
            .put("bytes", stats.bytesProcessed)
        if (unpackMs > 0L && stats.bytesProcessed > 0L) {
            timings.put("mb_s", Math.round(((stats.bytesProcessed.toDouble() / 1_048_576.0) / (unpackMs.toDouble() / 1000.0)) * 10.0) / 10.0)
        }
        JSONObject()
            .put("ok", true)
            .put("entries", stats.entriesProcessed)
            .put("bytes", stats.bytesProcessed)
            .put("sha256", stats.archiveSha256)
            .put("skippedSpecial", stats.skippedSpecial)
            .put("warnings", JSONArray(stats.warnings))
            .put("timings", timings)
            .toString()
    }.getOrElse { err ->
        val msg = err.message ?: "App data restore failed"
        val code = when {
            msg.contains("ERR_UID_NOT_FOUND") -> "ERR_UID_NOT_FOUND"
            msg.contains("ERR_VERIFY") || msg.contains("ERR_CHECKSUM_MISMATCH") -> "ERR_VERIFY"
            com.revbackup.core.crypto.RevPasswordKeyring.isWrongPasswordError(err) -> "ERR_WRONG_PASSWORD"
            else -> "ERR_UNPACK"
        }
        errorJson(code, msg)
    }
}
