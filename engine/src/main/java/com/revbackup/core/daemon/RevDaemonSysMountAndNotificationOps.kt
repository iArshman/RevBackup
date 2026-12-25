package com.revbackup.core.daemon

import com.revbackup.core.archive.RevArchiveEngine
import com.revbackup.core.archive.RevPosixFs
import com.revbackup.core.ipc.IRevProgressCallback
import com.revbackup.core.security.RevSecurityGuards
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

internal fun RevDaemonSystemOps.listSysMountEntriesImpl(): JSONObject {
    val ksuProbe = runFixedProcess(listOf("uname", "-r"), 5)
    val isKsu = ksuProbe.second.contains("KSU", ignoreCase = true) || File("/data/adb/ksu").exists()
    val entries = JSONArray()
    for (sub in listOf("app", "priv-app")) {
        val dir = File("$SYSMOUNT_MODULE_DIR/system/$sub")
        dir.listFiles()?.filter { it.isDirectory }?.forEach { child ->
            entries.put(
                JSONObject()
                    .put("package", child.name)
                    .put("privApp", sub == "priv-app")
                    .put("path", child.absolutePath)
            )
        }
    }
    return JSONObject()
        .put("ok", true)
        .put("ksu", isKsu)
        .put("entries", entries)
}

internal fun RevDaemonSystemOps.mountSystemAppImpl(packageName: String, apkPath: String, splitPaths: List<String>, privApp: Boolean): JSONObject {
    if (!RevSecurityGuards.isValidPackageName(packageName)) {
        return JSONObject().put("ok", false).put("message", "Invalid package name")
    }
    if (RevSecurityGuards.isProtectedDaemonTarget(packageName)) {
        return JSONObject().put("ok", false).put("message", "Refusing to system-mount protected package $packageName")
    }
    if (!RevSecurityGuards.isAllowedReadPath(apkPath)) {
        return JSONObject().put("ok", false).put("message", "Invalid APK path")
    }
    val sub = if (privApp) "priv-app" else "app"
    val modRoot = File(SYSMOUNT_MODULE_DIR)
    val targetDir = File(modRoot, "system/$sub/$packageName")
    return runCatching {
        targetDir.mkdirs()
        val moduleProp = File(modRoot, "module.prop")
        if (!moduleProp.exists()) {
            moduleProp.writeText(
                "id=revbackup_sysmount\nname=RevBackup SysMount\nversion=v1\nversionCode=1\nauthor=RevBackup\ndescription=System app mount entries managed by RevBackup\n"
            )
        }
        val copiedApks = mutableListOf<File>()
        val baseDst = File(targetDir, "base.apk")
        File(apkPath).copyTo(baseDst, overwrite = true)
        copiedApks.add(baseDst)
        for (split in splitPaths) {
            if (RevSecurityGuards.isAllowedReadPath(split)) {
                val f = File(split)
                if (f.exists() && f.isFile) {
                    val splitDst = File(targetDir, f.name)
                    f.copyTo(splitDst, overwrite = true)
                    copiedApks.add(splitDst)
                }
            }
        }
        extractNativeLibsForSysMount(copiedApks, targetDir)
        enforceSysMountPermissions(modRoot)
        RevPosixFs.restoreconRecursive(modRoot)
        JSONObject().put("ok", true).put("message", "Mounted $packageName under system/$sub")
    }.getOrElse { err ->
        JSONObject().put("ok", false).put("message", err.message ?: "Mount failed")
    }
}

private fun extractNativeLibsForSysMount(apks: List<File>, targetDir: File) {
    val supportedAbis = android.os.Build.SUPPORTED_ABIS.orEmpty().toList()
    if (supportedAbis.isEmpty()) return
    val abiToSysDir = mapOf(
        "arm64-v8a" to "arm64",
        "armeabi-v7a" to "arm",
        "armeabi" to "arm",
        "x86_64" to "x86_64",
        "x86" to "x86"
    )
    // Prefer primary device ABI that actually exists across the APK bundle
    for (abi in supportedAbis) {
        val sysAbiDir = abiToSysDir[abi] ?: continue
        var extractedAny = false
        val prefix = "lib/$abi/"
        for (apk in apks) {
            runCatching {
                java.util.zip.ZipFile(apk).use { zf ->
                    val entries = zf.entries()
                    while (entries.hasMoreElements()) {
                        val entry = entries.nextElement()
                        if (entry.isDirectory || !entry.name.startsWith(prefix) || !entry.name.endsWith(".so")) continue
                        val soName = entry.name.removePrefix(prefix)
                        if (soName.contains('/') || soName.contains("..")) continue
                        val outSo = File(File(targetDir, "lib/$sysAbiDir").apply { mkdirs() }, soName)
                        zf.getInputStream(entry).use { inp ->
                            outSo.outputStream().use { out -> inp.copyTo(out, 128 * 1024) }
                        }
                        extractedAny = true
                    }
                }
            }
        }
        if (extractedAny) break
    }
}

private fun enforceSysMountPermissions(root: File) {
    fun walk(f: File) {
        if (RevPosixFs.isSymlink(f)) return
        val isDir = f.isDirectory
        runCatching {
            android.system.Os.chown(f.absolutePath, 0, 0)
            android.system.Os.chmod(f.absolutePath, if (isDir) 0b111_101_101 else 0b110_100_100) // 0755 / 0644
        }
        if (isDir) {
            f.listFiles()?.forEach { walk(it) }
        }
    }
    if (root.exists()) walk(root)
}

internal fun RevDaemonSystemOps.unmountSystemAppImpl(packageName: String): Boolean {
    if (!RevSecurityGuards.isValidPackageName(packageName)) return false
    if (RevSecurityGuards.isProtectedDaemonTarget(packageName)) return false
    var deleted = false
    for (sub in listOf("app", "priv-app")) {
        val dir = File("$SYSMOUNT_MODULE_DIR/system/$sub/$packageName")
        if (dir.exists()) {
            if (RevPosixFs.deleteRecursivelyNoFollow(dir)) deleted = true
        }
    }
    return deleted
}

internal fun RevDaemonSystemOps.runSysMountMaintenanceImpl(): JSONObject {
    val modRoot = File(SYSMOUNT_MODULE_DIR)
    if (!modRoot.exists()) {
        return JSONObject().put("ok", true).put("message", "SysMount module not present")
    }
    enforceSysMountPermissions(modRoot)
    val ok = RevPosixFs.restoreconRecursive(modRoot)
    return JSONObject().put("ok", ok).put("message", if (ok) "SELinux labels refreshed" else "restorecon returned non-zero")
}

private fun isTrustedRootOwnedExecutable(path: String): Boolean {
    val f = File(path)
    if (!f.exists() || !f.isFile || !f.canExecute()) return false
    if (!com.revbackup.core.privilege.RootShell.isTrustedRootBinaryPath(path)) return false
    if (android.os.Process.myUid() == 0) {
        val st = RevPosixFs.fastStat(f)
        if (!st.isRegularFile || st.isSymlink) return false
        if (st.uid != 0) return false
        // Reject group-writable or world-writable root binaries (022)
        if ((st.mode and 0b000_010_010) != 0) return false
    }
    return true
}

internal fun RevDaemonSystemOps.runRcloneImpl(configPath: String, args: List<String>, timeoutSec: Int): JSONObject {
    if (args.isEmpty() || args.first() !in RCLONE_SUBCOMMANDS) {
        return JSONObject().put("exitCode", -1).put("output", "ERR_RCLONE_ARG: Unsupported rclone subcommand")
    }
    if (configPath.isNotBlank() && !RevSecurityGuards.isAllowedReadPath(configPath)) {
        return JSONObject().put("exitCode", -1).put("output", "ERR_PATH_REJECTED: Unsafe rclone config path")
    }
    if (args.any { it.indexOf('\u0000') >= 0 }) {
        return JSONObject().put("exitCode", -1).put("output", "ERR_RCLONE_ARG: Invalid null byte in argument")
    }
    val bin = listOf(
        "/data/adb/revbackup/bin/rclone",
        "/data/adb/ksu/bin/rclone",
        "/data/adb/ap/bin/rclone",
        "/data/adb/magisk/rclone",
        "/data/adb/modules/rclone/system/bin/rclone",
        "/system/bin/rclone",
        "/system/xbin/rclone",
        "/vendor/bin/rclone"
    ).firstOrNull { isTrustedRootOwnedExecutable(it) }
        ?: return JSONObject()
            .put("exitCode", 127)
            .put("output", "ERR_RCLONE_NOT_INSTALLED: Trusted root-owned rclone binary not found under /data/adb/revbackup/bin/rclone")

    val argv = buildList {
        add(bin)
        if (configPath.isNotBlank()) {
            add("--config")
            add(configPath)
        }
        addAll(args)
    }
    val rcloneHome = File("/data/adb/revbackup").apply { runCatching { mkdirs() } }.absolutePath
    val env = mapOf(
        "SSL_CERT_DIR" to "/system/etc/security/cacerts",
        "HOME" to rcloneHome
    )
    val (code, out) = runFixedProcessWithEnv(argv, env, timeoutSec.coerceIn(5, 3600))
    return JSONObject().put("exitCode", code).put("output", out)
}

private fun isAllowedAdbPath(rawPath: String): Boolean =
    RevSecurityGuards.isUnderAllowedRoots(rawPath, listOf(RevDaemonSystemOps.ADB_ROOT_PREFIX))

internal fun RevDaemonSystemOps.backupAdbSubtreeImpl(
    adbSourcePath: String,
    outArchivePath: String,
    passphrase: String,
    callback: IRevProgressCallback?
): JSONObject {
    if (!isAllowedAdbPath(adbSourcePath)) {
        return JSONObject().put("ok", false).put("code", "ERR_PATH_REJECTED").put("message", "Source must be inside /data/adb")
    }
    if (!RevSecurityGuards.isAllowedWritePath(outArchivePath)) {
        return JSONObject().put("ok", false).put("code", "ERR_PATH_REJECTED").put("message", "Archive output outside allowed storage roots")
    }
    val src = File(adbSourcePath)
    if (!src.exists() || !src.isDirectory) {
        return JSONObject().put("ok", false).put("code", "ERR_NOT_FOUND").put("message", "/data/adb subtree not found: $adbSourcePath")
    }
    return runCatching {
        val stats = RevArchiveEngine.packTreesToArchive(
            sources = listOf(RevArchiveEngine.TreeSource(src, "", excludeCache = false)),
            outArchiveFile = File(outArchivePath),
            passphrase = passphrase,
            onProgress = { pct, item, done, total ->
                runCatching { callback?.onProgress(pct, "packing-adb", item, done, total) }
            }
        )
        JSONObject()
            .put("ok", true)
            .put("entries", stats.entriesProcessed)
            .put("bytes", stats.bytesProcessed)
            .put("skippedSpecial", stats.skippedSpecial)
            .put("warnings", JSONArray(stats.warnings))
    }.getOrElse { err ->
        JSONObject().put("ok", false).put("code", "ERR_PACK").put("message", err.message ?: "/data/adb backup failed")
    }
}

internal fun RevDaemonSystemOps.restoreAdbSubtreeImpl(
    archivePath: String,
    adbTargetPath: String,
    passphrase: String,
    callback: IRevProgressCallback?
): JSONObject {
    if (!RevSecurityGuards.isAllowedReadPath(archivePath)) {
        return JSONObject().put("ok", false).put("code", "ERR_PATH_REJECTED").put("message", "Invalid archive path")
    }
    if (!isAllowedAdbPath(adbTargetPath)) {
        return JSONObject().put("ok", false).put("code", "ERR_PATH_REJECTED").put("message", "Target must be inside /data/adb")
    }
    val targetDir = File(adbTargetPath)
    return runCatching {
        val stats = RevArchiveEngine.unpackArchiveToTargets(
            archiveFile = File(archivePath),
            targets = listOf(
                RevArchiveEngine.RestoreTarget(
                    archivePrefix = "",
                    targetDir = targetDir,
                    restoreSelinux = true,
                    requireExplicitOwnership = false
                )
            ),
            passphrase = passphrase,
            cleanRestore = false,
            onProgress = { pct, item, done, total ->
                runCatching { callback?.onProgress(pct, "restoring-adb", item, done, total) }
            }
        )
        RevPosixFs.restoreconRecursive(targetDir)
        JSONObject()
            .put("ok", true)
            .put("entries", stats.entriesProcessed)
            .put("bytes", stats.bytesProcessed)
            .put("skippedSpecial", stats.skippedSpecial)
            .put("warnings", JSONArray(stats.warnings))
    }.getOrElse { err ->
        JSONObject().put("ok", false).put("code", "ERR_UNPACK").put("message", err.message ?: "/data/adb restore failed")
    }
}

internal fun RevDaemonSystemOps.readNotificationPolicyXmlImpl(userId: Int = 0): String {
    val now = System.currentTimeMillis()
    // 1. Live Binder fast-path: reads current in-RAM channels
    val liveXml = RevDaemonBinderFastOps.getNotificationBackupPayloadFast(userId)
    if (!liveXml.isNullOrBlank()) {
        return liveXml
    }
    // 2. Disk fallback (`/data/system/notification_policy.xml`, ABX or plain XML)
    val file = File(NOTIFICATION_POLICY_PATH)
    if (!file.exists()) return ""
    val mtime = file.lastModified()
    val len = file.length()
    if (cachedNotifXmlText.isNotEmpty() &&
        mtime == cachedNotifXmlMtime &&
        len == cachedNotifXmlLen &&
        (now - cachedNotifXmlReadAtMs) < 15_000L
    ) {
        return cachedNotifXmlText
    }
    val abxRes = runFixedProcess(listOf("abx2xml", NOTIFICATION_POLICY_PATH, "-"), 10)
    val xml = if (abxRes.first == 0 && abxRes.second.contains("<notification-policy")) {
        abxRes.second
    } else {
        runCatching { file.readText() }.getOrDefault("")
    }
    if (xml.isNotEmpty()) {
        cachedNotifXmlText = xml
        cachedNotifXmlMtime = mtime
        cachedNotifXmlLen = len
        cachedNotifXmlReadAtMs = now
    }
    return xml
}

/**
 * Daemon-side package slice extraction: avoids transferring the entire 1+ MiB
 * `/data/system/notification_policy.xml` across Android's 1 MiB Binder IPC buffer,
 * and sanitizes app-private `content://` channel sound URIs for cross-ROM restore safety.
 */
internal fun RevDaemonSystemOps.readNotificationPolicyPackageImpl(packageName: String, userId: Int = 0): String {
    if (!RevSecurityGuards.isValidPackageName(packageName)) return ""
    val fullXml = readNotificationPolicyXml(userId)
    if (fullXml.isBlank()) return ""
    val slice = extractNotificationPolicyPackageBlock(fullXml, packageName).orEmpty()
    return com.revbackup.core.system.NotificationPolicySlicer.sanitizeNotificationSounds(slice)
}

internal fun RevDaemonSystemOps.writeNotificationPolicyPackageImpl(packageName: String, packageBlockXml: String, userId: Int = 0): Boolean {
    if (!RevSecurityGuards.isValidPackageName(packageName) || packageBlockXml.isBlank()) return false
    if (packageBlockXml.length > com.revbackup.core.system.NotificationPolicySlicer.MAX_PACKAGE_BLOCK_CHARS ||
        packageBlockXml.indexOf('\u0000') >= 0
    ) return false

    val targetUid = RevDaemonBinderFastOps.resolvePackageUidFast(packageName, userId)
        .let { if (it > 0) it else queryPackageState(packageName, userId).optInt("uid", -1) }

    // 1. Live Binder fast-path (applyRestore):
    // Updates NotificationManagerService immediately in RAM without needing a reboot or risking
    // disk edits being overwritten by system_server.
    val livePayload = com.revbackup.core.system.NotificationPolicySlicer.wrapAsNotificationPolicyPayload(
        packageBlockXml = packageBlockXml,
        packageName = packageName,
        targetUid = targetUid
    )
    if (!livePayload.isNullOrBlank() &&
        RevDaemonBinderFastOps.applyNotificationRestoreFast(livePayload, userId)
    ) {
        cachedNotifXmlText = ""
        cachedNotifXmlReadAtMs = 0L
        return true
    }

    // 2. Fallback: atomic merge into `/data/system/notification_policy.xml` (root only)
    val file = File(NOTIFICATION_POLICY_PATH)
    if (!file.exists()) return false
    val abxRes = runFixedProcess(listOf("abx2xml", NOTIFICATION_POLICY_PATH, "-"), 10)
    val isAbx = abxRes.first == 0 && abxRes.second.contains("<notification-policy")
    val fullXml = if (isAbx) abxRes.second else runCatching { file.readText() }.getOrNull() ?: return false

    val sanitizedBlock = com.revbackup.core.system.NotificationPolicySlicer.sanitizeNotificationSounds(packageBlockXml)
    val merged = com.revbackup.core.system.NotificationPolicySlicer.mergePackageBlock(
        fullXml = fullXml,
        packageName = packageName,
        packageBlockXml = sanitizedBlock,
        targetUid = targetUid
    ) ?: return false

    // Keep atomic .xml.bak safety backup before mutating system notification policy
    runCatching { file.copyTo(File("$NOTIFICATION_POLICY_PATH.bak"), overwrite = true) }

    val parentDir = file.parentFile ?: return false
    val stamp = System.nanoTime()
    val tmpXml = File(parentDir, ".notification_policy.$stamp.xml.tmp")
    val tmpOut = File(parentDir, ".notification_policy.$stamp.out.tmp")
    return try {
        tmpXml.writeText(merged)
        val stagedFile = if (isAbx) {
            val (code, _) = runFixedProcess(listOf("xml2abx", tmpXml.absolutePath, tmpOut.absolutePath), 10)
            if (code != 0 || !tmpOut.exists() || tmpOut.length() <= 0L) return false
            val verify = runFixedProcess(listOf("abx2xml", tmpOut.absolutePath, "-"), 10)
            if (verify.first != 0 || !verify.second.contains("<notification-policy")) {
                return false
            }
            tmpOut
        } else {
            tmpXml
        }
        runCatching {
            android.system.Os.chown(stagedFile.absolutePath, 1000, 1000)
            android.system.Os.chmod(stagedFile.absolutePath, 0b110_000_000) // 0600
        }
        RevPosixFs.atomicReplaceFile(stagedFile, file)
        cachedNotifXmlText = ""
        cachedNotifXmlReadAtMs = 0L
        RevPosixFs.restoreconRecursive(file)
        true
    } catch (_: Throwable) {
        false
    } finally {
        runCatching { if (tmpXml.exists()) tmpXml.delete() }
        runCatching { if (tmpOut.exists()) tmpOut.delete() }
    }
}

/**
 * Parameterized ART Dex Profile backup (`/data/misc/profiles/cur/<userId>/<pkg>` and
 * `/data/misc/profiles/ref/<pkg>`) so restored apps launch immediately without JIT warmup lag.
 */
internal fun RevDaemonSystemOps.backupArtProfilesImpl(
    packageName: String,
    userId: Int,
    outArchivePath: String,
    passphrase: String
): JSONObject {
    if (!RevSecurityGuards.isValidPackageName(packageName) || userId < 0 || userId > 9999) {
        return JSONObject().put("ok", false).put("code", "ERR_INVALID_PACKAGE").put("message", "Invalid package/user")
    }
    if (!RevSecurityGuards.isAllowedWritePath(outArchivePath)) {
        return JSONObject().put("ok", false).put("code", "ERR_PATH_REJECTED").put("message", "Invalid archive path")
    }
    val curDir = File("/data/misc/profiles/cur/$userId/$packageName")
    val refDir = File("/data/misc/profiles/ref/$packageName")
    val sources = buildList {
        if (curDir.exists() && curDir.isDirectory && curDir.listFiles()?.isNotEmpty() == true) {
            add(RevArchiveEngine.TreeSource(curDir, "cur", excludeCache = false))
        }
        if (refDir.exists() && refDir.isDirectory && refDir.listFiles()?.isNotEmpty() == true) {
            add(RevArchiveEngine.TreeSource(refDir, "ref", excludeCache = false))
        }
    }
    if (sources.isEmpty()) {
        return JSONObject().put("ok", false).put("empty", true).put("code", "ERR_EMPTY").put("message", "No ART profiles present")
    }
    return runCatching {
        val outFile = File(outArchivePath)
        val stats = RevArchiveEngine.packTreesToArchive(
            sources = sources,
            outArchiveFile = outFile,
            passphrase = passphrase
        )
        if (stats.entriesProcessed <= 0) {
            outFile.delete()
            return@runCatching JSONObject().put("ok", false).put("empty", true).put("code", "ERR_EMPTY")
        }
        JSONObject()
            .put("ok", true)
            .put("entries", stats.entriesProcessed)
            .put("bytes", stats.bytesProcessed)
            .put("archiveSize", outFile.length())
            .put("sha256", stats.archiveSha256)
    }.getOrElse { err ->
        JSONObject().put("ok", false).put("code", "ERR_PACK").put("message", err.message ?: "ART profile backup failed")
    }
}

/**
 * Restores ART Dex Profiles into `/data/misc/profiles/cur/<userId>/<pkg>` (owned by [targetUid])
 * and `/data/misc/profiles/ref/<pkg>` (owned by `system`/1000:targetUid, mode 0640) + triggers
 * `cmd package compile -m speed-profile <pkg>` asynchronously/fast so ART compiles native oat code.
 */
internal fun RevDaemonSystemOps.restoreArtProfilesImpl(
    packageName: String,
    userId: Int,
    targetUid: Int,
    archivePath: String,
    passphrase: String,
    expectedSha256: String = ""
): JSONObject {
    if (!RevSecurityGuards.isValidPackageName(packageName) || userId < 0 || userId > 9999) {
        return JSONObject().put("ok", false).put("code", "ERR_INVALID_PACKAGE").put("message", "Invalid package/user")
    }
    if (!RevSecurityGuards.isAllowedReadPath(archivePath)) {
        return JSONObject().put("ok", false).put("code", "ERR_PATH_REJECTED").put("message", "Invalid archive path")
    }
    val effUid = if (targetUid > 0) targetUid else queryPackageState(packageName, userId).optInt("uid", -1)
    if (effUid <= 0) {
        return JSONObject().put("ok", false).put("code", "ERR_UID_NOT_FOUND").put("message", "Target package UID not found")
    }
    val curDir = File("/data/misc/profiles/cur/$userId/$packageName").apply { mkdirs() }
    val refDir = File("/data/misc/profiles/ref/$packageName").apply { mkdirs() }
    return runCatching {
        val stats = RevArchiveEngine.unpackArchiveToTargets(
            archiveFile = File(archivePath),
            targets = listOf(
                RevArchiveEngine.RestoreTarget(
                    archivePrefix = "cur",
                    targetDir = curDir,
                    targetUid = effUid,
                    targetGid = effUid,
                    restoreSelinux = true,
                    requireExplicitOwnership = true
                ),
                RevArchiveEngine.RestoreTarget(
                    archivePrefix = "ref",
                    targetDir = refDir,
                    targetUid = 1000, // system
                    targetGid = effUid,
                    restoreSelinux = true,
                    requireExplicitOwnership = false
                )
            ),
            passphrase = passphrase,
            cleanRestore = false,
            expectedSha256 = expectedSha256
        )
        RevPosixFs.restoreconBatch(listOf(curDir, refDir))
        // Trigger profile-guided dexopt compilation (non-fatal if skipped by ROM)
        val (compileCode, _) = runFixedProcess(
            listOf("cmd", "package", "compile", "-m", "speed-profile", packageName),
            25
        )
        JSONObject()
            .put("ok", true)
            .put("entries", stats.entriesProcessed)
            .put("bytes", stats.bytesProcessed)
            .put("compiled", compileCode == 0)
    }.getOrElse { err ->
        val msg = err.message ?: "ART profile restore failed"
        val code = when {
            msg.contains("ERR_VERIFY") || msg.contains("ERR_CHECKSUM_MISMATCH") -> "ERR_VERIFY"
            com.revbackup.core.crypto.RevPasswordKeyring.isWrongPasswordError(err) -> "ERR_WRONG_PASSWORD"
            else -> "ERR_UNPACK"
        }
        JSONObject().put("ok", false).put("code", code).put("message", msg)
    }
}
