package com.revbackup.core.daemon

import android.os.ParcelFileDescriptor
import com.revbackup.core.archive.RevArchiveEngine
import com.revbackup.core.ipc.IRevProgressCallback
import com.revbackup.core.security.RevSecurityGuards
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

internal fun RevDaemonImpl.openFileDescriptorImpl(path: String, mode: String): ParcelFileDescriptor? {
    enforceCallerAuthorized()
    val resolved = resolveBypassPath(path)
    if (rejectIfRootRequiredForPath(resolved) != null) return null
    val cleanMode = mode.trim().lowercase()
    val pfdMode = when (cleanMode) {
        "r" -> {
            if (!RevSecurityGuards.isAllowedReadPath(resolved)) return null
            ParcelFileDescriptor.MODE_READ_ONLY
        }
        "w", "wt" -> {
            if (!RevSecurityGuards.isAllowedWritePath(resolved)) return null
            File(resolved).parentFile?.mkdirs()
            ParcelFileDescriptor.MODE_WRITE_ONLY or
                ParcelFileDescriptor.MODE_CREATE or
                ParcelFileDescriptor.MODE_TRUNCATE
        }
        "wa" -> {
            if (!RevSecurityGuards.isAllowedWritePath(resolved)) return null
            File(resolved).parentFile?.mkdirs()
            ParcelFileDescriptor.MODE_WRITE_ONLY or
                ParcelFileDescriptor.MODE_CREATE or
                ParcelFileDescriptor.MODE_APPEND
        }
        "rw" -> {
            if (!RevSecurityGuards.isAllowedReadPath(resolved) || !RevSecurityGuards.isAllowedWritePath(resolved)) {
                return null
            }
            File(resolved).parentFile?.mkdirs()
            ParcelFileDescriptor.MODE_READ_WRITE or ParcelFileDescriptor.MODE_CREATE
        }
        else -> return null
    }
    return runCatching { ParcelFileDescriptor.open(File(resolved), pfdMode) }.getOrNull()
}

internal fun RevDaemonImpl.packArchiveToFdImpl(
    requestJson: String,
    outFd: ParcelFileDescriptor?,
    callback: IRevProgressCallback?
): String {
    enforceCallerAuthorized()
    if (outFd == null) return errorJson("ERR_INVALID_FD", "Missing output ParcelFileDescriptor")
    return try {
        val req = JSONObject(requestJson)
        if (req.optString("format") == "sba1" && com.revbackup.core.sba.RevNativeBridge.isAvailable) {
            val rootsArr = req.optJSONArray("roots") ?: JSONArray()
            val dirs = ArrayList<String>(rootsArr.length())
            val names = ArrayList<String>(rootsArr.length())
            for (i in 0 until rootsArr.length()) {
                val o = rootsArr.getJSONObject(i)
                val resolved = resolveBypassPath(o.getString("dir"))
                rejectIfRootRequiredForPath(resolved)?.let { return it }
                if (!RevSecurityGuards.isAllowedReadPath(resolved)) {
                    return errorJson("ERR_PATH_REJECTED", "Source path outside allowed read boundaries")
                }
                dirs.add(resolved)
                names.add(o.getString("entry"))
            }
            val handle = com.revbackup.core.sba.RevNativeBridge.nativeCreateProgressHandle()
            val startNs = System.nanoTime()
            try {
                val worker = Thread {
                    com.revbackup.core.sba.RevNativeBridge.nativePackTreeToFd(
                        outFd = outFd.fd,
                        sourceDirs = dirs.toTypedArray(),
                        entryNames = names.toTypedArray(),
                        excludeCache = req.optBoolean("excludeCache", true),
                        zstdLevel = req.optInt("zstdLevel", 1),
                        encMethod = req.optInt("encMethod", 0),
                        passphrase = req.optString("passphrase", "").ifEmpty { null },
                        argon2Iters = req.optInt("argon2Iters", 3),
                        argon2MemKib = req.optInt("argon2MemKib", 16384),
                        argon2Par = req.optInt("argon2Par", 1),
                        chunkSize = req.optInt("chunkSize", 1024 * 1024),
                        archiveMetaJson = req.optString("archiveMetaJson", "{}"),
                        progressHandle = handle
                    )
                }.apply { start() }
                var sleepMs = 20L
                while (true) {
                    val snap = com.revbackup.core.sba.RevNativeBridge.readProgress(handle)
                    try {
                        callback?.onProgress(50, "packing-sba-native", "", snap.bytesProcessed, snap.entriesProcessed)
                    } catch (_: android.os.DeadObjectException) {
                        com.revbackup.core.sba.RevNativeBridge.nativeCancelProgress(handle)
                    } catch (_: Throwable) {
                    }
                    if (snap.done) break
                    Thread.sleep(sleepMs)
                    sleepMs = (sleepMs * 2L).coerceAtMost(250L)
                }
                worker.join()
                val snap = com.revbackup.core.sba.RevNativeBridge.readProgress(handle)
                val errMsg = com.revbackup.core.sba.RevNativeBridge.nativeReadProgressError(handle)
                if (snap.errorCode != 0) {
                    val code = if (snap.errorCode == -125) "ERR_CANCELLED" else "ERR_SBA_PACK"
                    return errorJson(code, errMsg.ifBlank { "Native SBA pack failed: ${snap.errorCode}" })
                }
                val elapsedMs = (System.nanoTime() - startNs) / 1_000_000L
                return JSONObject()
                    .put("ok", true)
                    .put("native", true)
                    .put("entries", snap.entriesProcessed)
                    .put("bytes", snap.bytesProcessed)
                    .put("empty", snap.entriesProcessed == 0L)
                    .put("warnings", snap.warnings)
                    .put("durationMs", elapsedMs)
                    .toString()
            } finally {
                com.revbackup.core.sba.RevNativeBridge.nativeDestroyProgressHandle(handle)
            }
        }
        val passphrase = req.optString("passphrase", "")
        val codecSpec = req.optString("codec", "")
        val zstdLevel = req.optInt("zstdLevel", RevArchiveEngine.resolveZstdLevel(codecSpec, 1))
        val fileHint = req.optString("archiveFileNameHint", "data.tar.zst")
        val srcArray = req.optJSONArray("sources") ?: JSONArray()
        val sources = mutableListOf<RevArchiveEngine.TreeSource>()
        for (i in 0 until srcArray.length()) {
            val item = srcArray.getJSONObject(i)
            val resolvedRoot = resolveBypassPath(item.getString("rootDir"))
            rejectIfRootRequiredForPath(resolvedRoot)?.let { return it }
            if (!RevSecurityGuards.isAllowedReadPath(resolvedRoot)) {
                return errorJson("ERR_PATH_REJECTED", "Source path outside allowed read boundaries")
            }
            val dir = File(resolvedRoot)
            if (!dir.exists() || !dir.isDirectory) continue
            val incArr = item.optJSONArray("includeGlobs")
            val excArr = item.optJSONArray("excludeGlobs")
            val inc = buildList {
                if (incArr != null) for (j in 0 until incArr.length()) add(incArr.getString(j))
            }
            val exc = buildList {
                if (excArr != null) for (j in 0 until excArr.length()) add(excArr.getString(j))
            }
            val isAppData = item.optBoolean(
                "isAppData",
                resolvedRoot.startsWith("/data/user/") ||
                    resolvedRoot.startsWith("/data/user_de/") ||
                    resolvedRoot.startsWith("/data/data/")
            )
            sources.add(
                RevArchiveEngine.TreeSource(
                    rootDir = dir,
                    archivePrefix = item.optString("archivePrefix", ""),
                    excludeCache = item.optBoolean("excludeCache", true),
                    includeGlobs = inc,
                    excludeGlobs = exc,
                    isAppData = isAppData
                )
            )
        }
        if (sources.isEmpty()) {
            return JSONObject().put("ok", false).put("empty", true).put("code", "ERR_NOT_FOUND").toString()
        }
        val stats = ParcelFileDescriptor.AutoCloseOutputStream(outFd).use { rawOut ->
            RevArchiveEngine.packTreesToStream(
                sources = sources,
                rawOutputStream = rawOut,
                archiveFileNameHint = fileHint,
                passphrase = passphrase,
                zstdLevel = zstdLevel,
                codec = codecSpec,
                onProgress = { pct, item, done, total ->
                    runCatching { callback?.onProgress(pct, "packing-fd", item, done, total) }
                }
            )
        }
        JSONObject()
            .put("ok", true)
            .put("empty", stats.entriesProcessed == 0)
            .put("entries", stats.entriesProcessed)
            .put("bytes", stats.bytesProcessed)
            .put("encrypted", stats.encrypted)
            .put("sha256", stats.archiveSha256)
            .put("skippedSpecial", stats.skippedSpecial)
            .put("warnings", JSONArray(stats.warnings))
            .toString()
    } catch (err: Throwable) {
        errorJson("ERR_PACK_FD", err.message ?: "FD archive pack failed")
    } finally {
        runCatching { outFd.close() }
    }
}

internal fun RevDaemonImpl.unpackArchiveFromFdImpl(
    inFd: ParcelFileDescriptor?,
    requestJson: String,
    callback: IRevProgressCallback?
): String {
    enforceCallerAuthorized()
    if (inFd == null) return errorJson("ERR_INVALID_FD", "Missing input ParcelFileDescriptor")
    return try {
        val req = JSONObject(requestJson)
        if (req.optString("format") == "sba1" && com.revbackup.core.sba.RevNativeBridge.isAvailable) {
            val rootsArr = req.optJSONArray("roots") ?: JSONArray()
            val names = ArrayList<String>(rootsArr.length())
            val dirs = ArrayList<String>(rootsArr.length())
            for (i in 0 until rootsArr.length()) {
                val o = rootsArr.getJSONObject(i)
                val resolved = resolveBypassPath(o.getString("dir"))
                rejectIfRootRequiredForPath(resolved)?.let { return it }
                if (!RevSecurityGuards.isAllowedWritePath(resolved)) {
                    return errorJson("ERR_PATH_REJECTED", "Target path outside allowed write boundaries")
                }
                names.add(o.getString("entry"))
                dirs.add(resolved)
            }
            if (req.optBoolean("cleanRestore", false)) {
                val allowedPrefixes = listOf(
                    "/data/user/", "/data/user_de/", "/data/data/",
                    "/data/media/", "/storage/emulated/"
                )
                for (targetPath in dirs) {
                    val safePrefix = allowedPrefixes.any { targetPath.startsWith(it) && targetPath.length > it.length + 3 }
                    if (!safePrefix) continue
                    val targetDir = File(targetPath)
                    val isPrivateAppRoot = targetPath.startsWith("/data/user/") ||
                        targetPath.startsWith("/data/user_de/") ||
                        targetPath.startsWith("/data/data/")
                    if (targetDir.isDirectory && !com.revbackup.core.archive.RevPosixFs.isSymlink(targetDir)) {
                        targetDir.listFiles()?.forEach { child ->
                            // Never wipe installd-created native lib symlink inside private app data roots
                            if (isPrivateAppRoot && child.name == "lib") return@forEach
                            runCatching { deletePathNoFollow(child) }
                        }
                    }
                }
            }
            val handle = com.revbackup.core.sba.RevNativeBridge.nativeCreateProgressHandle()
            val startNs = System.nanoTime()
            try {
                val worker = Thread {
                    com.revbackup.core.sba.RevNativeBridge.nativeUnpackFdToTree(
                        inFd = inFd.fd,
                        entryNames = names.toTypedArray(),
                        targetDirs = dirs.toTypedArray(),
                        passphrase = req.optString("passphrase", "").ifEmpty { null },
                        targetUid = req.optInt("targetUid", -1),
                        targetGid = req.optInt("targetGid", -1),
                        cacheGid = req.optInt("cacheGid", -1),
                        restoreSelinux = req.optBoolean("restoreSelinux", true),
                        progressHandle = handle
                    )
                }.apply { start() }
                var sleepMs = 20L
                while (true) {
                    val snap = com.revbackup.core.sba.RevNativeBridge.readProgress(handle)
                    try {
                        callback?.onProgress(50, "unpacking-sba-native", "", snap.bytesProcessed, snap.entriesProcessed)
                    } catch (_: android.os.DeadObjectException) {
                        com.revbackup.core.sba.RevNativeBridge.nativeCancelProgress(handle)
                    } catch (_: Throwable) {
                    }
                    if (snap.done) break
                    Thread.sleep(sleepMs)
                    sleepMs = (sleepMs * 2L).coerceAtMost(250L)
                }
                worker.join()
                val snap = com.revbackup.core.sba.RevNativeBridge.readProgress(handle)
                val errMsg = com.revbackup.core.sba.RevNativeBridge.nativeReadProgressError(handle)
                if (snap.errorCode != 0) {
                    val isWrongPwd = snap.errorCode == -13 ||
                        errMsg.contains("Wrong password", ignoreCase = true) ||
                        errMsg.contains("authentication failed", ignoreCase = true)
                    val code = when {
                        isWrongPwd -> "ERR_WRONG_PASSWORD"
                        snap.errorCode == -125 -> "ERR_CANCELLED"
                        else -> "ERR_SBA_UNPACK"
                    }
                    val msgOut = if (isWrongPwd && !errMsg.contains("ERR_WRONG_PASSWORD")) {
                        "ERR_WRONG_PASSWORD: ${errMsg.ifBlank { "Wrong password" }}"
                    } else {
                        errMsg.ifBlank { "Native SBA unpack failed: ${snap.errorCode}" }
                    }
                    return errorJson(code, msgOut)
                }
                val elapsedMs = (System.nanoTime() - startNs) / 1_000_000L
                return JSONObject()
                    .put("ok", true)
                    .put("native", true)
                    .put("entries", snap.entriesProcessed)
                    .put("bytes", snap.bytesProcessed)
                    .put("warnings", snap.warnings)
                    .put("durationMs", elapsedMs)
                    .toString()
            } finally {
                com.revbackup.core.sba.RevNativeBridge.nativeDestroyProgressHandle(handle)
            }
        }
        val passphrase = req.optString("passphrase", "")
        val cleanRestore = req.optBoolean("cleanRestore", false)
        val skipExisting = req.optBoolean("skipExisting", false)
        val dstArray = req.optJSONArray("targets") ?: JSONArray()
        val targets = mutableListOf<RevArchiveEngine.RestoreTarget>()
        for (i in 0 until dstArray.length()) {
            val item = dstArray.getJSONObject(i)
            val resolvedTarget = resolveBypassPath(item.getString("targetDir"))
            rejectIfRootRequiredForPath(resolvedTarget)?.let { return it }
            if (!RevSecurityGuards.isAllowedWritePath(resolvedTarget)) {
                return errorJson("ERR_PATH_REJECTED", "Target path outside allowed write boundaries")
            }
            val isPrivate = resolvedTarget.startsWith("/data/user/") ||
                resolvedTarget.startsWith("/data/user_de/") ||
                resolvedTarget.startsWith("/data/data/")
            targets.add(
                RevArchiveEngine.RestoreTarget(
                    archivePrefix = item.optString("archivePrefix", ""),
                    targetDir = File(resolvedTarget),
                    targetUid = item.optInt("targetUid", -1),
                    targetGid = item.optInt("targetGid", -1),
                    cacheGid = item.optInt("cacheGid", -1),
                    restoreSelinux = item.optBoolean("restoreSelinux", isPrivate),
                    requireExplicitOwnership = item.optBoolean("requireExplicitOwnership", isPrivate)
                )
            )
        }
        if (targets.isEmpty()) {
            return errorJson("ERR_INVALID_TARGET", "No restore targets specified")
        }
        val stats = ParcelFileDescriptor.AutoCloseInputStream(inFd).use { rawIn ->
            RevArchiveEngine.unpackStreamToTargets(
                rawInputStream = rawIn,
                targets = targets,
                passphrase = passphrase,
                cleanRestore = cleanRestore,
                skipExisting = skipExisting,
                onProgress = { pct, item, done, total ->
                    runCatching { callback?.onProgress(pct, "unpacking-fd", item, done, total) }
                }
            )
        }
        JSONObject()
            .put("ok", true)
            .put("entries", stats.entriesProcessed)
            .put("bytes", stats.bytesProcessed)
            .put("skippedSpecial", stats.skippedSpecial)
            .put("warnings", JSONArray(stats.warnings))
            .toString()
    } catch (err: Throwable) {
        val msg = err.message ?: "FD archive unpack failed"
        val code = when {
            msg.contains("ERR_UID_NOT_FOUND") -> "ERR_UID_NOT_FOUND"
            msg.contains("ERR_WRONG_PASSWORD") -> "ERR_WRONG_PASSWORD"
            else -> "ERR_UNPACK_FD"
        }
        errorJson(code, msg)
    } finally {
        runCatching { inFd.close() }
    }
}

internal fun RevDaemonImpl.listArchiveEntriesPageImpl(
    archivePath: String,
    passphrase: String,
    offset: Int,
    limit: Int
): String {
    enforceCallerAuthorized()
    val resolved = resolveBypassPath(archivePath)
    if (!RevSecurityGuards.isAllowedReadPath(resolved)) {
        return errorJson("ERR_PATH_REJECTED", "Archive path outside allowed read boundaries")
    }
    val file = File(resolved)
    if (!file.exists() || !file.isFile) {
        return errorJson("ERR_NOT_FOUND", "Archive not found: $archivePath")
    }
    return runCatching {
        val page = RevArchiveEngine.listArchiveEntriesPage(
            archiveFile = file,
            passphrase = passphrase,
            offset = offset,
            limit = limit.coerceIn(1, 1000)
        )
        val arr = JSONArray()
        for (e in page.entries) {
            arr.put(
                JSONObject()
                    .put("path", e.path)
                    .put("size", e.sizeBytes)
                    .put("isDir", e.isDir)
                    .put("isSymlink", e.isSymlink)
            )
        }
        JSONObject()
            .put("ok", true)
            .put("totalCount", page.totalCount)
            .put("offset", page.offset)
            .put("limit", page.limit)
            .put("hasMore", page.hasMore)
            .put("entries", arr)
            .toString()
    }.getOrElse { err ->
        val msg = err.message ?: "Archive listing failed"
        val code = if (msg.contains("ERR_WRONG_PASSWORD") || err is javax.crypto.AEADBadTagException) {
            "ERR_WRONG_PASSWORD"
        } else {
            "ERR_LIST_ARCHIVE"
        }
        errorJson(code, msg)
    }
}

private fun deletePathNoFollow(target: File) {
    if (com.revbackup.core.archive.RevPosixFs.isSymlink(target) || !target.isDirectory) {
        target.delete()
        return
    }
    target.listFiles()?.forEach { child ->
        deletePathNoFollow(child)
    }
    target.delete()
}
