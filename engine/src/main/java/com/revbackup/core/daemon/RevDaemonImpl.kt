package com.revbackup.core.daemon

import android.os.Binder
import android.os.ParcelFileDescriptor
import android.os.Process
import com.revbackup.core.ipc.IRevDaemon
import com.revbackup.core.ipc.IRevProgressCallback
import com.revbackup.core.privilege.RevPathResolver
import com.revbackup.core.security.RevSecurityGuards
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * Locked-down implementation of [IRevDaemon] hosted in either:
 * - [RevRootService] (libsu RootService, uid 0)
 * - [RevShizukuService] (Shizuku UserService, uid 2000 or uid 0)
 *
 * Security invariants:
 * - NO generic execArgs / shell method. Every Binder entry point is a fixed, validated operation.
 * - Every Binder entry point enforces [enforceCallerAuthorized] comparing `Binder.getCallingUid()`
 *   against the host RevBackup app UID.
 * - Generic file write/delete paths are restricted to [RevSecurityGuards.ALLOWED_WRITE_ROOTS]
 *   (excluding /data/adb, /data/system, /data/misc).
 */
class RevDaemonImpl(
    internal val modeLabel: String,
    expectedCallerUid: Int = resolveRevBackupUidFromPackagesList(),
    internal val hostApkClasspath: String = ""
) : IRevDaemon.Stub() {

    @Volatile
    internal var cachedExpectedAppId: Int = if (expectedCallerUid > 0) expectedCallerUid % 100_000 else -1

    internal fun isActualRootUid(): Boolean = Process.myUid() == 0

    internal fun resolveBypassPath(rawPath: String): String {
        // Only actual uid 0 (Root daemon or root-backed Shizuku) can access /data/media/<userId> directly;
        // ADB Shizuku (uid 2000 / shell) must remain on /storage/emulated/<userId> due to SELinux media_rw isolation.
        return RevPathResolver.resolvePrivilegedPath(rawPath, userId = 0, isRooted = isActualRootUid())
    }

    internal fun rejectIfRootRequiredForPath(rawOrResolvedPath: String): String? {
        if (!isActualRootUid() && RevSecurityGuards.isRootOnlyPath(rawOrResolvedPath)) {
            return errorJson(
                "ERR_ROOT_REQUIRED",
                "Root access (uid 0) is required to access $rawOrResolvedPath; Shizuku (ADB) cannot access private app or system directories"
            )
        }
        return null
    }

    // Serializes PackageInstaller sessions so concurrent batch restore workers can overlap
    // decrypt/unpack/permissions work with APK installation without PMS lock contention.
    internal val apkInstallLock = Any()

    internal fun enforceCallerAuthorized() {
        val callingUid = Binder.getCallingUid()
        val myUid = Process.myUid()
        // Only bypass appId check for genuine in-process calls (same UID AND same PID).
        // Under Shizuku (uid 2000), external shell/ADB processes also have uid 2000 with a different PID
        // and MUST NOT be allowed to invoke RevDaemon!
        if (callingUid == myUid && Binder.getCallingPid() == Process.myPid()) return
        var expectedAppId = cachedExpectedAppId
        if (expectedAppId < Process.FIRST_APPLICATION_UID) {
            val resolved = resolveRevBackupUidFromPackagesList()
            if (resolved >= Process.FIRST_APPLICATION_UID) {
                expectedAppId = resolved % 100_000
                cachedExpectedAppId = expectedAppId
            }
        }
        val callingAppId = callingUid % 100_000
        if (expectedAppId < Process.FIRST_APPLICATION_UID ||
            callingAppId < Process.FIRST_APPLICATION_UID ||
            callingAppId != expectedAppId
        ) {
            throw SecurityException(
                "ERR_UNAUTHORIZED_CALLER: UID $callingUid (appId $callingAppId) is not authorized to invoke RevDaemon (expected appId $expectedAppId)"
            )
        }
    }

    override fun ping(): String {
        enforceCallerAuthorized()
        return JSONObject()
            .put("ok", true)
            .put("mode", modeLabel)
            .put("uid", Process.myUid())
            .put("pid", Process.myPid())
            .put("protocol", 2)
            .toString()
    }

    override fun forceStop(packageName: String): Int = forceStopUser(packageName, 0)

    override fun forceStopUser(packageName: String, userId: Int): Int =
        forceStopUserImpl(packageName, userId)

    override fun queryPackageState(packageName: String, userId: Int): String {
        enforceCallerAuthorized()
        return RevDaemonSystemOps.queryPackageState(packageName, userId).toString()
    }

    override fun statPath(path: String): String = statPathImpl(path)

    override fun listDir(path: String): String = listDirImpl(path)

    override fun measurePathBytes(path: String): Long = measurePathBytesImpl(path)
    internal fun shouldExcludeSbaRelative(rel: String, excludeCache: Boolean): Boolean {
        if (rel == "code_cache" || rel.startsWith("code_cache/")) return true
        if (rel == "lib" || rel.startsWith("lib/")) return true
        if (excludeCache && (rel == "cache" || rel.startsWith("cache/"))) return true
        if (rel.startsWith("shared_prefs/com.google.android.gms.")) return true
        return false
    }
    override fun inspectDirectoryTree(path: String, excludeCache: Boolean): String =
        inspectDirectoryTreeImpl(path, excludeCache)

    override fun readTextFile(path: String): String = readTextFileImpl(path)

    override fun writeTextFile(path: String, content: String): Boolean = writeTextFileImpl(path, content)

    override fun mkdirs(path: String): Boolean = mkdirsImpl(path)

    override fun deletePath(path: String): Boolean = deletePathImpl(path)
    override fun packDirectory(
        sourceDir: String,
        outArchivePath: String,
        excludeCache: Boolean,
        passphrase: String,
        callback: IRevProgressCallback?
    ): String = packDirectoryFiltered(sourceDir, outArchivePath, excludeCache, emptyArray(), emptyArray(), passphrase, callback)

    override fun packDirectoryFiltered(
        sourceDir: String,
        outArchivePath: String,
        excludeCache: Boolean,
        includeGlobs: Array<out String>?,
        excludeGlobs: Array<out String>?,
        passphrase: String,
        callback: IRevProgressCallback?
    ): String = packDirectoryWithCodec(
        sourceDir, outArchivePath, excludeCache, includeGlobs, excludeGlobs, passphrase, "", callback
    )

    override fun packDirectoryWithCodec(
        sourceDir: String,
        outArchivePath: String,
        excludeCache: Boolean,
        includeGlobs: Array<out String>?,
        excludeGlobs: Array<out String>?,
        passphrase: String,
        codecSpec: String,
        callback: IRevProgressCallback?
    ): String = packDirectoryWithCodecImpl(
        sourceDir, outArchivePath, excludeCache, includeGlobs, excludeGlobs, passphrase, codecSpec, callback
    )

    override fun unpackDirectory(
        archivePath: String,
        targetDir: String,
        passphrase: String,
        callback: IRevProgressCallback?
    ): String = unpackDirectoryImpl(archivePath, targetDir, passphrase, callback)
    override fun backupAppDataTree(
        packageName: String,
        sourceDataDir: String,
        sourceDeDataDir: String,
        outArchivePath: String,
        excludeCache: Boolean,
        passphrase: String,
        callback: IRevProgressCallback?
    ): String = backupAppDataTreeFiltered(
        packageName, sourceDataDir, sourceDeDataDir, outArchivePath, excludeCache, emptyArray(), emptyArray(), passphrase, callback
    )

    override fun backupAppDataTreeFiltered(
        packageName: String,
        sourceDataDir: String,
        sourceDeDataDir: String,
        outArchivePath: String,
        excludeCache: Boolean,
        includeGlobs: Array<out String>?,
        excludeGlobs: Array<out String>?,
        passphrase: String,
        callback: IRevProgressCallback?
    ): String = backupAppDataTreeWithCodec(
        packageName, sourceDataDir, sourceDeDataDir, outArchivePath, excludeCache,
        includeGlobs, excludeGlobs, passphrase, "", callback
    )

    override fun backupAppDataTreeWithCodec(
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
    ): String = backupAppDataTreeWithCodecImpl(
        packageName, sourceDataDir, sourceDeDataDir, outArchivePath, excludeCache,
        includeGlobs, excludeGlobs, passphrase, codecSpec, callback
    )
    override fun restoreAppDataTree(
        packageName: String,
        archivePath: String,
        targetDataDir: String,
        targetDeDataDir: String,
        targetUid: Int,
        targetGid: Int,
        cacheGid: Int,
        restoreSelinux: Boolean,
        cleanRestore: Boolean,
        passphrase: String,
        callback: IRevProgressCallback?
    ): String = restoreAppDataTreeWithChecksum(
        packageName = packageName,
        archivePath = archivePath,
        expectedSha256 = "",
        targetDataDir = targetDataDir,
        targetDeDataDir = targetDeDataDir,
        targetUid = targetUid,
        targetGid = targetGid,
        cacheGid = cacheGid,
        restoreSelinux = restoreSelinux,
        cleanRestore = cleanRestore,
        passphrase = passphrase,
        callback = callback
    )

    override fun restoreAppDataTreeWithChecksum(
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
    ): String = restoreAppDataTreeWithChecksumImpl(
        packageName, archivePath, expectedSha256, targetDataDir, targetDeDataDir,
        targetUid, targetGid, cacheGid, restoreSelinux, cleanRestore, passphrase, callback
    )
    override fun installApks(
        packageName: String,
        apkPaths: Array<out String>?,
        installerPackage: String
    ): String = installApksWithOptions(
        packageName = packageName,
        apkPaths = apkPaths,
        installerPackage = installerPackage,
        userId = 0,
        allowDowngrade = false,
        grantRuntimePermissions = false
    )

    override fun installApksWithOptions(
        packageName: String,
        apkPaths: Array<out String>?,
        installerPackage: String,
        userId: Int,
        allowDowngrade: Boolean,
        grantRuntimePermissions: Boolean
    ): String = installApksWithOptionsImpl(
        packageName, apkPaths, installerPackage, userId, allowDowngrade, grantRuntimePermissions
    )
    override fun uninstallPackageKeepData(packageName: String, userId: Int): Int =
        uninstallPackageKeepDataImpl(packageName, userId)

    override fun uninstallPackage(packageName: String, userId: Int): Int =
        uninstallPackageImpl(packageName, userId)

    override fun setInstallSource(packageName: String, installerPackage: String): String {
        enforceCallerAuthorized()
        return RevDaemonSystemOps.setInstallSource(packageName, installerPackage).toString()
    }

    override fun grantPermissions(packageName: String, permissions: Array<out String>?): Int =
        grantPermissionsImpl(packageName, permissions)

    override fun grantPermission(packageName: String, permission: String): Int =
        grantPermissionForUser(packageName, permission, 0)

    override fun grantPermissionForUser(packageName: String, permission: String, userId: Int): Int =
        grantPermissionForUserImpl(packageName, permission, userId)

    override fun revokePermission(packageName: String, permission: String): Int =
        revokePermissionForUser(packageName, permission, 0)

    override fun revokePermissionForUser(packageName: String, permission: String, userId: Int): Int =
        revokePermissionForUserImpl(packageName, permission, userId)

    override fun setAppOp(packageName: String, op: String, mode: String): Int =
        setAppOpForUser(packageName, op, mode, 0, false)

    override fun setAppOpForUser(packageName: String, op: String, mode: String, userId: Int, uidMode: Boolean): Int =
        setAppOpForUserImpl(packageName, op, mode, userId, uidMode)

    override fun getAppOps(packageName: String): String = getAppOpsForUser(packageName, 0)

    override fun getAppOpsForUser(packageName: String, userId: Int): String {
        enforceCallerAuthorized()
        return RevDaemonSystemOps.getAppOpsForUser(packageName, userId).toString()
    }

    override fun listUsers(): String {
        enforceCallerAuthorized()
        return RevDaemonSystemOps.listUsers().toString()
    }

    override fun readPackageSsaid(packageName: String, userId: Int): String {
        enforceCallerAuthorized()
        if (!isActualRootUid()) return errorJson("ERR_ROOT_REQUIRED", "Reading SSAID requires root access (uid 0)")
        return RevDaemonSystemOps.readPackageSsaid(packageName, userId).toString()
    }

    override fun writePackageSsaid(packageName: String, userId: Int, ssaidHex: String): Boolean {
        enforceCallerAuthorized()
        if (!isActualRootUid()) return false
        if (RevSecurityGuards.isProtectedDaemonTarget(packageName, modeLabel)) return false
        return RevDaemonSystemOps.writePackageSsaid(packageName, userId, ssaidHex)
    }

    override fun getNetpolicy(uid: Int): String {
        enforceCallerAuthorized()
        return RevDaemonSystemOps.getNetpolicy(uid).toString()
    }

    override fun setNetpolicy(uid: Int, restrictBackground: Boolean, whitelist: Boolean): Boolean {
        enforceCallerAuthorized()
        return RevDaemonSystemOps.setNetpolicy(uid, restrictBackground, whitelist)
    }

    override fun setUidNetpolicyMask(uid: Int, policyMask: Int): Boolean {
        enforceCallerAuthorized()
        return RevDaemonSystemOps.setUidNetpolicyMask(uid, policyMask)
    }

    override fun setPackageEnabledState(packageName: String, userId: Int, enabledState: Int): Boolean {
        enforceCallerAuthorized()
        if (RevSecurityGuards.isProtectedDaemonTarget(packageName, modeLabel)) return false
        return RevDaemonSystemOps.setPackageEnabledState(packageName, userId, enabledState)
    }

    override fun restoreVerifierGuardIfNeeded(): Boolean {
        enforceCallerAuthorized()
        return RevDaemonSystemOps.restoreVerifierGuardIfNeeded()
    }

    override fun beginBatchVerifierGuard(): Boolean {
        enforceCallerAuthorized()
        return RevDaemonSystemOps.beginBatchVerifierGuard()
    }

    override fun endBatchVerifierGuard(): Boolean {
        enforceCallerAuthorized()
        return RevDaemonSystemOps.endBatchVerifierGuard()
    }

    override fun applyPermissionsAndAppOpsBatch(
        packageName: String,
        userId: Int,
        grantPerms: Array<out String>?,
        revokePerms: Array<out String>?,
        pkgOps: Array<out String>?,
        uidOps: Array<out String>?
    ): String = applyPermissionsAndAppOpsBatchImpl(
        packageName, userId, grantPerms, revokePerms, pkgOps, uidOps
    )
    override fun getBatteryWhitelist(packageName: String): Boolean {
        enforceCallerAuthorized()
        return RevDaemonSystemOps.getBatteryWhitelist(packageName)
    }

    override fun setBatteryWhitelist(packageName: String, whitelisted: Boolean): Boolean {
        enforceCallerAuthorized()
        return RevDaemonSystemOps.setBatteryWhitelist(packageName, whitelisted)
    }

    override fun getNotificationPolicy(packageName: String): String {
        enforceCallerAuthorized()
        return RevDaemonSystemOps.getNotificationPolicy(packageName).toString()
    }

    override fun setNotificationPolicy(packageName: String, allowed: Boolean): Boolean {
        enforceCallerAuthorized()
        return RevDaemonSystemOps.setNotificationPolicy(packageName, allowed)
    }

    override fun getSystemSetting(namespace: String, key: String): String {
        enforceCallerAuthorized()
        return RevDaemonSystemOps.getSystemSetting(namespace, key).toString()
    }

    override fun listSystemSettings(namespace: String): String {
        enforceCallerAuthorized()
        val res = RevDaemonSystemOps.listSystemSettings(namespace)
        val out = res.optString("output", "")
        if (out.length > MAX_INLINE_BINDER_JSON_CHARS) {
            res.put("output", out.substring(0, MAX_INLINE_BINDER_JSON_CHARS))
            res.put("truncated", true)
        }
        return res.toString()
    }

    override fun putSystemSetting(namespace: String, key: String, value: String): Boolean {
        enforceCallerAuthorized()
        return RevDaemonSystemOps.putSystemSetting(namespace, key, value)
    }

    override fun deleteSystemSetting(namespace: String, key: String): Boolean {
        enforceCallerAuthorized()
        return RevDaemonSystemOps.deleteSystemSetting(namespace, key)
    }

    override fun getDeviceConfig(namespace: String, key: String): String {
        enforceCallerAuthorized()
        return RevDaemonSystemOps.getDeviceConfig(namespace, key).toString()
    }

    override fun putDeviceConfig(namespace: String, key: String, value: String): Boolean {
        enforceCallerAuthorized()
        return RevDaemonSystemOps.putDeviceConfig(namespace, key, value)
    }

    override fun deleteDeviceConfig(namespace: String, key: String): Boolean {
        enforceCallerAuthorized()
        return RevDaemonSystemOps.deleteDeviceConfig(namespace, key)
    }

    override fun backupSystemPhoneData(category: String, outArchivePath: String, passphrase: String, callback: IRevProgressCallback?): String =
        backupSystemPhoneDataImpl(category, outArchivePath, passphrase, callback)

    override fun restoreSystemPhoneData(category: String, archivePath: String, passphrase: String, callback: IRevProgressCallback?): String =
        restoreSystemPhoneDataImpl(category, archivePath, passphrase, callback)

    override fun listSysMountEntries(): String {
        enforceCallerAuthorized()
        if (!isActualRootUid()) return errorJson("ERR_ROOT_REQUIRED", "SysMount requires root access (uid 0)")
        return RevDaemonSystemOps.listSysMountEntries().toString()
    }

    override fun mountSystemApp(
        packageName: String,
        apkPath: String,
        splitPaths: Array<out String>?,
        privApp: Boolean
    ): String {
        enforceCallerAuthorized()
        if (!isActualRootUid()) return errorJson("ERR_ROOT_REQUIRED", "SysMount requires root access (uid 0)")
        if (RevSecurityGuards.isProtectedDaemonTarget(packageName, modeLabel)) {
            return errorJson("ERR_SKIPPED_PACKAGE", "Refusing to system-mount protected package $packageName")
        }
        return RevDaemonSystemOps.mountSystemApp(
            packageName, apkPath, splitPaths?.toList().orEmpty(), privApp
        ).toString()
    }

    override fun unmountSystemApp(packageName: String): Boolean {
        enforceCallerAuthorized()
        if (!isActualRootUid()) return false
        if (RevSecurityGuards.isProtectedDaemonTarget(packageName, modeLabel)) return false
        return RevDaemonSystemOps.unmountSystemApp(packageName)
    }

    override fun runSysMountMaintenance(): String {
        enforceCallerAuthorized()
        if (!isActualRootUid()) return errorJson("ERR_ROOT_REQUIRED", "SysMount requires root access (uid 0)")
        return RevDaemonSystemOps.runSysMountMaintenance().toString()
    }

    override fun runRclone(configPath: String, args: Array<out String>?, timeoutSec: Int): String {
        enforceCallerAuthorized()
        if (!isActualRootUid()) return JSONObject().put("exitCode", -1).put("output", "ERR_ROOT_REQUIRED: rclone daemon execution requires root").toString()
        return RevDaemonSystemOps.runRclone(configPath, args?.toList().orEmpty(), timeoutSec).toString()
    }


    override fun backupAdbSubtree(adbSourcePath: String, outArchivePath: String, passphrase: String, callback: IRevProgressCallback?): String =
        backupAdbSubtreeImpl(adbSourcePath, outArchivePath, passphrase, callback)

    override fun restoreAdbSubtree(archivePath: String, adbTargetPath: String, passphrase: String, callback: IRevProgressCallback?): String =
        restoreAdbSubtreeImpl(archivePath, adbTargetPath, passphrase, callback)

    override fun readNotificationPolicyXml(): String {
        enforceCallerAuthorized()
        val xml = RevDaemonSystemOps.readNotificationPolicyXml()
        // Guard against Binder 1 MiB transaction limit; per-package callers should use readNotificationPolicyPackage.
        return if (xml.length <= MAX_INLINE_BINDER_JSON_CHARS) xml else ""
    }

    override fun writeNotificationPolicyPackage(packageName: String, packageBlockXml: String): Boolean {
        enforceCallerAuthorized()
        return RevDaemonSystemOps.writeNotificationPolicyPackage(packageName, packageBlockXml)
    }

    override fun createDaemonSnapshot(
        sourceDir: String,
        repoDir: String,
        excludeCache: Boolean,
        includeGlobs: Array<out String>?,
        excludeGlobs: Array<out String>?,
        passphrase: String,
        dryRun: Boolean,
        callback: IRevProgressCallback?
    ): String {
        enforceCallerAuthorized()
        return RevDaemonSystemOps.createDaemonSnapshot(
            resolveBypassPath(sourceDir), resolveBypassPath(repoDir), excludeCache,
            includeGlobs?.toList().orEmpty(),
            excludeGlobs?.toList().orEmpty(),
            passphrase, dryRun, callback
        ).toString()
    }

    override fun restoreDaemonSnapshot(
        repoDir: String,
        snapshotId: String,
        targetDir: String,
        targetUid: Int,
        targetGid: Int,
        restoreSelinux: Boolean,
        cleanRestore: Boolean,
        passphrase: String
    ): String {
        enforceCallerAuthorized()
        return RevDaemonSystemOps.restoreDaemonSnapshot(
            resolveBypassPath(repoDir), snapshotId, resolveBypassPath(targetDir), targetUid, targetGid, restoreSelinux, cleanRestore, passphrase
        ).toString()
    }

    override fun syncDaemonMirror(
        sourceDir: String,
        mirrorDir: String,
        excludeCache: Boolean,
        includeGlobs: Array<out String>?,
        excludeGlobs: Array<out String>?,
        deleteExtraneous: Boolean,
        dryRun: Boolean,
        targetUid: Int,
        targetGid: Int,
        restoreSelinux: Boolean
    ): String {
        enforceCallerAuthorized()
        return RevDaemonSystemOps.syncDaemonMirror(
            resolveBypassPath(sourceDir), resolveBypassPath(mirrorDir), excludeCache,
            includeGlobs?.toList().orEmpty(),
            excludeGlobs?.toList().orEmpty(),
            deleteExtraneous, dryRun, targetUid, targetGid, restoreSelinux
        ).toString()
    }

    override fun getAppLocales(packageName: String, userId: Int): String {
        enforceCallerAuthorized()
        return RevDaemonSystemOps.getAppLocales(packageName, userId).toString()
    }

    override fun setAppLocales(packageName: String, userId: Int, localesCsv: String): Boolean {
        enforceCallerAuthorized()
        return RevDaemonSystemOps.setAppLocales(packageName, userId, localesCsv)
    }

    override fun getNotificationChannelState(packageName: String, userId: Int): String {
        enforceCallerAuthorized()
        return RevDaemonSystemOps.getNotificationChannelState(packageName, userId).toString()
    }

    override fun setNotificationBubblePreference(packageName: String, userId: Int, bubblePref: Int): Boolean {
        enforceCallerAuthorized()
        return RevDaemonSystemOps.setNotificationBubblePreference(packageName, userId, bubblePref)
    }

    override fun openFileDescriptor(path: String, mode: String): ParcelFileDescriptor? =
        openFileDescriptorImpl(path, mode)

    override fun packArchiveToFd(
        requestJson: String,
        outFd: ParcelFileDescriptor?,
        callback: IRevProgressCallback?
    ): String = packArchiveToFdImpl(requestJson, outFd, callback)

    override fun unpackArchiveFromFd(
        inFd: ParcelFileDescriptor?,
        requestJson: String,
        callback: IRevProgressCallback?
    ): String = unpackArchiveFromFdImpl(inFd, requestJson, callback)

    override fun listArchiveEntriesPage(
        archivePath: String,
        passphrase: String,
        offset: Int,
        limit: Int
    ): String = listArchiveEntriesPageImpl(archivePath, passphrase, offset, limit)
    override fun ensureSmsPermissionAllowlisted(packageName: String, userId: Int): Boolean {
        enforceCallerAuthorized()
        return RevDaemonBinderFastOps.ensureSmsPermissionAllowlisted(packageName, userId)
    }

    override fun inspectInstallVerifierState(): String {
        enforceCallerAuthorized()
        return RevDaemonBinderFastOps.inspectInstallVerifierState().toString()
    }

    override fun readNotificationPolicyPackage(packageName: String): String {
        enforceCallerAuthorized()
        return RevDaemonSystemOps.readNotificationPolicyPackage(packageName)
    }

    override fun backupArtProfiles(packageName: String, userId: Int, outArchivePath: String, passphrase: String): String =
        backupArtProfilesImpl(packageName, userId, outArchivePath, passphrase)

    override fun restoreArtProfiles(
        packageName: String,
        userId: Int,
        targetUid: Int,
        archivePath: String,
        passphrase: String
    ): String = restoreArtProfilesWithChecksum(
        packageName = packageName,
        userId = userId,
        targetUid = targetUid,
        archivePath = archivePath,
        expectedSha256 = "",
        passphrase = passphrase
    )

    override fun restoreArtProfilesWithChecksum(packageName: String, userId: Int, targetUid: Int, archivePath: String, expectedSha256: String, passphrase: String): String =
        restoreArtProfilesWithChecksumImpl(packageName, userId, targetUid, archivePath, expectedSha256, passphrase)

    override fun setDefaultSmsRoleHolder(packageName: String, userId: Int): Boolean {
        enforceCallerAuthorized()
        return RevDaemonSystemOps.setDefaultSmsRoleHolder(packageName, userId)
    }

    override fun readPrivilegedWifiNetworks(): String {
        enforceCallerAuthorized()
        return RevDaemonSystemOps.readPrivilegedWifiNetworks().toString()
    }

    override fun exportSystemWallpapersToDir(userId: Int, destDir: String): String =
        exportSystemWallpapersToDirImpl(userId, destDir)

    override fun applyPostRestoreExtrasBatch(requestJson: String): String =
        applyPostRestoreExtrasBatchImpl(requestJson)
    internal fun errorJson(code: String, message: String): String =
        JSONObject().put("ok", false).put("code", code).put("message", message).toString()

    companion object {
        internal const val MAX_INLINE_TEXT_BYTES = 256 * 1024L
        internal const val MAX_INLINE_LIST_DIR_ENTRIES = 2_500
        private const val MAX_INLINE_BINDER_JSON_CHARS = 384 * 1024

        fun resolveRevBackupUidFromPackagesList(pkg: String = RevSecurityGuards.SELF_PACKAGE): Int {
            val fromFile = runCatching {
                File("/data/system/packages.list").useLines { lines ->
                    lines.firstNotNullOfOrNull { line ->
                        val parts = line.split(' ')
                        if (parts.size >= 2 && parts[0] == pkg) parts[1].toIntOrNull() else null
                    }
                }
            }.getOrNull()
            if (fromFile != null && fromFile > 0) return fromFile % 100_000

            for (statPath in listOf("/data/data/$pkg", "/data/user_de/0/$pkg")) {
                val stUid = runCatching { android.system.Os.stat(statPath).st_uid }.getOrNull()
                if (stUid != null && stUid > 0) return stUid % 100_000
            }

            val res = RevDaemonSystemOps.runFixedProcess(listOf("pm", "list", "packages", "-U", pkg), 6)
            val parsed = RevDaemonSystemOps.parsePmPackageUid(res.second, pkg)
            if (parsed > 0) return parsed % 100_000

            val allUsersRes = RevDaemonSystemOps.runFixedProcess(listOf("pm", "list", "packages", "-U", "--user", "all", pkg), 6)
            val allParsed = RevDaemonSystemOps.parsePmPackageUid(allUsersRes.second, pkg)
            return if (allParsed > 0) allParsed % 100_000 else -1
        }
    }
}
