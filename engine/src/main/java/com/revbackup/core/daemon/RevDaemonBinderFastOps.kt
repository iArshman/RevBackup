package com.revbackup.core.daemon

import android.app.AppOpsManager
import android.content.pm.ApplicationInfo
import android.os.Build
import android.os.IBinder
import android.os.LocaleList
import android.os.ParcelFileDescriptor
import android.os.Process
import com.revbackup.core.security.RevSecurityGuards
import org.json.JSONObject
import java.io.File
import java.lang.reflect.Method

/**
 * High-speed in-process Android Binder reflection fast-paths executed inside the privileged
 * `RevDaemon` process (`uid 0` root or `uid 2000` Shizuku).
 *
 * Spawning `ProcessBuilder("am"/"pm"/"appops")` costs ~200–400ms per invocation due to app_process
 * ART VM startup. Calling `ServiceManager.getService(...)` stubs directly inside the already-warm
 * daemon VM executes in ~0.5–2ms with automatic fallback to CLI when an OEM ROM alters a hidden
 * method signature.
 */
object RevDaemonBinderFastOps {

    private const val FLAG_INSTALLED = 1 shl 23 // ApplicationInfo.FLAG_INSTALLED (0x00800000)
    internal const val OP_ACCESS_RESTRICTED_SETTINGS = 119 // Android 13+ ECM restricted settings AppOp

    internal val smsAndCallLogPermissions = listOf(
        "android.permission.READ_SMS",
        "android.permission.SEND_SMS",
        "android.permission.RECEIVE_SMS",
        "android.permission.RECEIVE_MMS",
        "android.permission.RECEIVE_WAP_PUSH",
        "android.permission.READ_CALL_LOG",
        "android.permission.WRITE_CALL_LOG"
    )

    internal val smsAndCallLogAppOps = listOf(
        "READ_SMS",
        "WRITE_SMS",
        "SEND_SMS",
        "RECEIVE_SMS",
        "RECEIVE_MMS",
        "RECEIVE_WAP_PUSH",
        "READ_CALL_LOG",
        "WRITE_CALL_LOG"
    )

    @Volatile private var serviceManagerGetService: Method? = null
    @Volatile private var cachedAm: Any? = null
    @Volatile private var cachedAmForceStop: Method? = null

    @Volatile private var cachedPm: Any? = null
    @Volatile private var cachedPmGetAppInfoLong: Method? = null
    @Volatile private var cachedPmGetAppInfoInt: Method? = null
    @Volatile private var cachedPmGetPkgInfoLong: Method? = null
    @Volatile private var cachedPmGetPkgInfoInt: Method? = null
    @Volatile private var cachedPmSetInstaller: Method? = null
    @Volatile internal var cachedPmGrantPerm: Method? = null
    @Volatile internal var cachedPmRevokePerm: Method? = null

    @Volatile private var cachedPermMgr: Any? = null
    @Volatile internal var cachedPermMgrGrant: Method? = null
    @Volatile internal var cachedPermMgrRevoke: Method? = null

    @Volatile private var cachedAppOps: Any? = null
    @Volatile internal var cachedAppOpsSetMode: Method? = null
    @Volatile internal var cachedAppOpsSetUidMode: Method? = null

    @Volatile private var cachedNetPolicy: Any? = null
    @Volatile private var cachedNetPolicyGetUid: Method? = null
    @Volatile private var cachedNetPolicySetUid: Method? = null

    @Volatile private var cachedPmSetAppEnabled: Method? = null

    @Volatile private var cachedNotifMgr: Any? = null
    @Volatile private var cachedNotifGetBackupPayload: Method? = null
    @Volatile private var cachedNotifApplyRestore: Method? = null
    @Volatile private var cachedNotifAreEnabled: Method? = null

    @Volatile private var cachedDeviceIdle: Any? = null
    @Volatile private var cachedLocaleMgr: Any? = null
    @Volatile private var cachedPkgInstaller: Any? = null
    @Volatile internal var cachedAppOpsGetForPkg: Method? = null
    @Volatile internal var cachedAppOpsGetUidOps: Method? = null
    @Volatile internal var cachedOpToName: Method? = null
    @Volatile internal var cachedStrOpToOp: Method? = null
    @Volatile internal var cachedAppOpNameMap: Map<String, Int>? = null
    @Volatile internal var cachedAppOpsSetModeFailed = false

    private fun getServiceBinder(name: String): IBinder? = runCatching {
        val m = serviceManagerGetService ?: Class.forName("android.os.ServiceManager")
            .getMethod("getService", String::class.java)
            .also { serviceManagerGetService = it }
        m.invoke(null, name) as? IBinder
    }.getOrNull()

    private fun getActivityManager(): Any? {
        cachedAm?.let { return it }
        return runCatching {
            val binder = getServiceBinder("activity") ?: return null
            val stubCls = Class.forName("android.app.IActivityManager\$Stub")
            stubCls.getMethod("asInterface", IBinder::class.java).invoke(null, binder)
                ?.also { cachedAm = it }
        }.getOrNull()
    }

    internal fun getPackageManager(): Any? {
        cachedPm?.let { return it }
        return runCatching {
            val binder = getServiceBinder("package") ?: return null
            val stubCls = Class.forName("android.content.pm.IPackageManager\$Stub")
            stubCls.getMethod("asInterface", IBinder::class.java).invoke(null, binder)
                ?.also { cachedPm = it }
        }.getOrNull()
    }

    internal fun getPermissionManager(): Any? {
        cachedPermMgr?.let { return it }
        return runCatching {
            val binder = getServiceBinder("permissionmgr") ?: return null
            val stubCls = Class.forName("android.permission.IPermissionManager\$Stub")
            stubCls.getMethod("asInterface", IBinder::class.java).invoke(null, binder)
                ?.also { cachedPermMgr = it }
        }.getOrNull()
    }

    internal fun getAppOpsService(): Any? {
        cachedAppOps?.let { return it }
        return runCatching {
            val binder = getServiceBinder("appops") ?: return null
            val stubCls = Class.forName("com.android.internal.app.IAppOpsService\$Stub")
            stubCls.getMethod("asInterface", IBinder::class.java).invoke(null, binder)
                ?.also { cachedAppOps = it }
        }.getOrNull()
    }

    private fun getNetworkPolicyManager(): Any? {
        cachedNetPolicy?.let { return it }
        return runCatching {
            val binder = getServiceBinder("netpolicy") ?: return null
            val stubCls = Class.forName("android.net.INetworkPolicyManager\$Stub")
            stubCls.getMethod("asInterface", IBinder::class.java).invoke(null, binder)
                ?.also { cachedNetPolicy = it }
        }.getOrNull()
    }

    private fun getNotificationManager(): Any? {
        cachedNotifMgr?.let { return it }
        return runCatching {
            val binder = getServiceBinder("notification") ?: return null
            val stubCls = Class.forName("android.app.INotificationManager\$Stub")
            stubCls.getMethod("asInterface", IBinder::class.java).invoke(null, binder)
                ?.also { cachedNotifMgr = it }
        }.getOrNull()
    }

    private fun getDeviceIdleController(): Any? {
        cachedDeviceIdle?.let { return it }
        return runCatching {
            val binder = getServiceBinder("deviceidle") ?: return null
            val stubCls = Class.forName("android.os.IDeviceIdleController\$Stub")
            stubCls.getMethod("asInterface", IBinder::class.java).invoke(null, binder)
                ?.also { cachedDeviceIdle = it }
        }.getOrNull()
    }

    private fun getLocaleManager(): Any? {
        if (Build.VERSION.SDK_INT < 33) return null
        cachedLocaleMgr?.let { return it }
        return runCatching {
            val binder = getServiceBinder("locale") ?: return null
            val stubCls = Class.forName("android.app.ILocaleManager\$Stub")
            stubCls.getMethod("asInterface", IBinder::class.java).invoke(null, binder)
                ?.also { cachedLocaleMgr = it }
        }.getOrNull()
    }

    internal fun getPackageInstallerService(): Any? {
        cachedPkgInstaller?.let { return it }
        return runCatching {
            val pm = getPackageManager() ?: return null
            pm.javaClass.getMethod("getPackageInstaller").invoke(pm)
                ?.also { cachedPkgInstaller = it }
        }.getOrNull()
    }

    enum class OpenWriteDisposition {
        PLATFORM_SESSION,
        FILE_BRIDGE_STREAM,
        RAW_FD_STREAM,
        FALLBACK_TO_SHELL
    }

    fun isBaseApkFileName(name: String): Boolean {
        val n = name.lowercase()
        return n == "base.apk" || n == "base-master.apk" || n.startsWith("base_") || n.endsWith(".app")
    }

    fun sortApkFilesBaseFirst(files: List<File>): List<File> =
        files.sortedWith(
            compareBy<File> { if (isBaseApkFileName(it.name)) 0 else 1 }
                .thenBy { it.name }
        )

    fun resolveSessionStageName(index: Int, apkFile: File): String {
        val raw = apkFile.name.substringAfterLast('/').substringAfterLast('\\').trim()
        val normalized = when {
            raw.isBlank() || raw.endsWith(".app", ignoreCase = true) -> "base.apk"
            raw.endsWith(".apk", ignoreCase = true) -> raw
            else -> "$raw.apk"
        }
        return "${index}_$normalized"
    }

    fun classifyOpenWriteDisposition(
        hasPlatformSession: Boolean,
        isSocketFd: Boolean,
        hasFileBridgeStream: Boolean
    ): OpenWriteDisposition = when {
        hasPlatformSession -> OpenWriteDisposition.PLATFORM_SESSION
        isSocketFd && hasFileBridgeStream -> OpenWriteDisposition.FILE_BRIDGE_STREAM
        isSocketFd -> OpenWriteDisposition.FALLBACK_TO_SHELL
        else -> OpenWriteDisposition.RAW_FD_STREAM
    }

    fun isSocketFdMode(stMode: Int): Boolean =
        android.system.OsConstants.S_ISSOCK(stMode)


    fun installApksViaBinderFast(
        packageName: String,
        apkFiles: List<File>,
        installerPackage: String,
        userId: Int,
        allowDowngrade: Boolean,
        grantRuntimePermissions: Boolean,
        timingsOut: MutableMap<String, Long>? = null,
        strictInstallerCaller: Boolean = false,
        diagnosticOut: StringBuilder? = null
    ): Pair<Boolean, String>? = installApksViaBinderFastImpl(
        packageName, apkFiles, installerPackage, userId, allowDowngrade, grantRuntimePermissions, timingsOut, strictInstallerCaller, diagnosticOut
    )

    fun getAppOpsForPackageFast(packageName: String, userId: Int = 0): Pair<String, String>? =
        getAppOpsForPackageFastImpl(packageName, userId)

    /**
     * In-process `IDeviceIdleController.isPowerSaveWhitelistApp(packageName)` (~0.3ms vs `dumpsys deviceidle whitelist` ~250ms).
     */
    fun isBatteryWhitelistedFast(packageName: String): Boolean? {
        if (!RevSecurityGuards.isValidPackageName(packageName)) return null
        return runCatching {
            val idle = getDeviceIdleController() ?: return null
            idle.javaClass.getMethod("isPowerSaveWhitelistApp", String::class.java)
                .invoke(idle, packageName) as? Boolean
        }.getOrNull()
    }

    fun setBatteryWhitelistFast(packageName: String, whitelisted: Boolean): Boolean {
        if (!RevSecurityGuards.isValidPackageName(packageName)) return false
        return runCatching {
            val idle = getDeviceIdleController() ?: return false
            val methodName = if (whitelisted) "addPowerSaveWhitelistApp" else "removePowerSaveWhitelistApp"
            idle.javaClass.getMethod(methodName, String::class.java).invoke(idle, packageName)
            true
        }.getOrDefault(false)
    }

    /**
     * In-process `INotificationManager.areNotificationsEnabledForPackage(packageName, uid)` (~0.4ms vs `appops get` ~300ms).
     */
    fun areNotificationsEnabledFast(packageName: String, userId: Int = 0): Boolean? {
        if (!RevSecurityGuards.isValidPackageName(packageName)) return null
        val uid = resolvePackageUidFast(packageName, userId)
        if (uid <= 0) return null
        return runCatching {
            val nm = getNotificationManager() ?: return null
            val m = cachedNotifAreEnabled ?: nm.javaClass.getMethod(
                "areNotificationsEnabledForPackage",
                String::class.java,
                Int::class.javaPrimitiveType
            ).also { cachedNotifAreEnabled = it }
            m.invoke(nm, packageName, uid) as? Boolean
        }.getOrNull()
    }

    /**
     * In-process `ILocaleManager.getApplicationLocales(packageName, userId)` on Android 13+ (~0.3ms vs `cmd locale`).
     */
    fun getAppLocalesFast(packageName: String, userId: Int = 0): String? {
        if (Build.VERSION.SDK_INT < 33) return ""
        if (!RevSecurityGuards.isValidPackageName(packageName) || userId < 0 || userId > 9999) return null
        return runCatching {
            val lm = getLocaleManager() ?: return null
            val m = lm.javaClass.getMethod("getApplicationLocales", String::class.java, Int::class.javaPrimitiveType)
            val list = m.invoke(lm, packageName, userId) as? LocaleList ?: return ""
            list.toLanguageTags()
        }.getOrNull()
    }

    /**
     * Notification policy Binder proxy helper:
     * reads live in-memory notification channels/ranking XML directly from `NotificationManagerService`
     * via `INotificationManager.getBackupPayload(userId)`.
     */
    fun getNotificationBackupPayloadFast(userId: Int = 0): String? {
        if (userId < 0 || userId > 9999) return null
        return runCatching {
            val nm = getNotificationManager() ?: return null
            val m = cachedNotifGetBackupPayload ?: nm.javaClass.getMethod(
                "getBackupPayload",
                Int::class.javaPrimitiveType
            ).also { cachedNotifGetBackupPayload = it }
            val bytes = m.invoke(nm, userId) as? ByteArray ?: return null
            if (bytes.isEmpty()) return null
            val xml = String(bytes, Charsets.UTF_8)
            xml.takeIf { it.contains("<notification-policy") }
        }.getOrNull()
    }

    /**
     * Notification policy Binder proxy helper:
     * applies restored notification channels LIVE in RAM via `INotificationManager.applyRestore(bytes, userId)`
     * so channels take effect immediately without a reboot and are not overwritten by `system_server`.
     */
    fun applyNotificationRestoreFast(payloadXml: String, userId: Int = 0): Boolean {
        if (payloadXml.isBlank() || userId < 0 || userId > 9999) return false
        return runCatching {
            val nm = getNotificationManager() ?: return false
            val m = cachedNotifApplyRestore ?: nm.javaClass.getMethod(
                "applyRestore",
                ByteArray::class.java,
                Int::class.javaPrimitiveType
            ).also { cachedNotifApplyRestore = it }
            m.invoke(nm, payloadXml.toByteArray(Charsets.UTF_8), userId)
            true
        }.getOrDefault(false)
    }

    /**
     * In-process `IActivityManager.forceStopPackage(packageName, userId)`.
     * Returns true if succeeded in-process (~1ms), false if caller should fall back to `am force-stop`.
     */
    fun forceStopPackageFast(packageName: String, userId: Int = 0): Boolean {
        if (!RevSecurityGuards.isValidPackageName(packageName) || userId < 0 || userId > 9999) return false
        return runCatching {
            val am = getActivityManager() ?: return false
            val method = cachedAmForceStop ?: am.javaClass
                .getMethod("forceStopPackage", String::class.java, Int::class.javaPrimitiveType)
                .also { cachedAmForceStop = it }
            method.invoke(am, packageName, userId)
            true
        }.getOrDefault(false)
    }

    /**
     * Fast in-process `IPackageManager.getApplicationInfo(packageName, MATCH_UNINSTALLED_PACKAGES, userId)`.
     * Eliminates TWO `pm list packages` CLI spawns (~600ms -> <1ms).
     */
    fun queryPackageStateFast(packageName: String, userId: Int): JSONObject? {
        if (!RevSecurityGuards.isValidPackageName(packageName) || userId < 0 || userId > 9999) return null
        return runCatching {
            val pm = getPackageManager() ?: return null
            val matchUninstalled = 0x00002000 // PackageManager.MATCH_UNINSTALLED_PACKAGES
            val getSharedLibs = 0x00000400 // PackageManager.GET_SHARED_LIBRARY_FILES
            val flags = matchUninstalled or getSharedLibs
            val pkgInfo: android.content.pm.PackageInfo? = runCatching {
                if (Build.VERSION.SDK_INT >= 33) {
                    val m = cachedPmGetPkgInfoLong ?: runCatching {
                        pm.javaClass.getMethod(
                            "getPackageInfo",
                            String::class.java,
                            Long::class.javaPrimitiveType,
                            Int::class.javaPrimitiveType
                        ).also { cachedPmGetPkgInfoLong = it }
                    }.getOrNull()
                    if (m != null) {
                        m.invoke(pm, packageName, flags.toLong(), userId) as? android.content.pm.PackageInfo
                    } else {
                        val mInt = cachedPmGetPkgInfoInt ?: pm.javaClass.getMethod(
                            "getPackageInfo",
                            String::class.java,
                            Int::class.javaPrimitiveType,
                            Int::class.javaPrimitiveType
                        ).also { cachedPmGetPkgInfoInt = it }
                        mInt.invoke(pm, packageName, flags, userId) as? android.content.pm.PackageInfo
                    }
                } else {
                    val mInt = cachedPmGetPkgInfoInt ?: pm.javaClass.getMethod(
                        "getPackageInfo",
                        String::class.java,
                        Int::class.javaPrimitiveType,
                        Int::class.javaPrimitiveType
                    ).also { cachedPmGetPkgInfoInt = it }
                    mInt.invoke(pm, packageName, flags, userId) as? android.content.pm.PackageInfo
                }
            }.getOrNull()

            val appInfo: ApplicationInfo? = pkgInfo?.applicationInfo ?: if (Build.VERSION.SDK_INT >= 33) {
                val m = cachedPmGetAppInfoLong ?: runCatching {
                    pm.javaClass.getMethod(
                        "getApplicationInfo",
                        String::class.java,
                        Long::class.javaPrimitiveType,
                        Int::class.javaPrimitiveType
                    ).also { cachedPmGetAppInfoLong = it }
                }.getOrNull()
                if (m != null) {
                    m.invoke(pm, packageName, flags.toLong(), userId) as? ApplicationInfo
                } else {
                    val mInt = cachedPmGetAppInfoInt ?: pm.javaClass.getMethod(
                        "getApplicationInfo",
                        String::class.java,
                        Int::class.javaPrimitiveType,
                        Int::class.javaPrimitiveType
                    ).also { cachedPmGetAppInfoInt = it }
                    mInt.invoke(pm, packageName, flags, userId) as? ApplicationInfo
                }
            } else {
                val mInt = cachedPmGetAppInfoInt ?: pm.javaClass.getMethod(
                    "getApplicationInfo",
                    String::class.java,
                    Int::class.javaPrimitiveType,
                    Int::class.javaPrimitiveType
                ).also { cachedPmGetAppInfoInt = it }
                mInt.invoke(pm, packageName, flags, userId) as? ApplicationInfo
            }

            if (appInfo == null) {
                JSONObject()
                    .put("ok", true)
                    .put("installed", false)
                    .put("hidden", false)
                    .put("uid", -1)
            } else {
                val srcFile = File(appInfo.sourceDir.orEmpty())
                val isInstalled = (appInfo.flags and FLAG_INSTALLED) != 0 && srcFile.exists()
                val vc = if (pkgInfo == null) {
                    0L
                } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                    pkgInfo.longVersionCode
                } else {
                    @Suppress("DEPRECATION")
                    pkgInfo.versionCode.toLong()
                }
                val splits = appInfo.splitSourceDirs?.filter { it.isNotBlank() }.orEmpty()
                val sharedApkLibs = appInfo.sharedLibraryFiles
                    ?.filter { it.endsWith(".apk", ignoreCase = true) }
                    .orEmpty()
                JSONObject()
                    .put("ok", true)
                    .put("installed", isInstalled)
                    .put("hidden", !isInstalled && appInfo.uid > 0)
                    .put("enabled", appInfo.enabled)
                    .put("isSystem", (appInfo.flags and ApplicationInfo.FLAG_SYSTEM) != 0)
                    .put("uid", appInfo.uid)
                    .put("versionCode", vc)
                    .put("versionName", pkgInfo?.versionName.orEmpty())
                    .put("apkSize", if (srcFile.isFile) srcFile.length() else 0L)
                    .put("sourceDir", appInfo.sourceDir.orEmpty())
                    .put("splitSourceDirs", org.json.JSONArray(splits))
                    .put("sharedLibraryFiles", org.json.JSONArray(sharedApkLibs))
                    .put("hasSplits", splits.isNotEmpty())
                    .put("hasSharedLibs", sharedApkLibs.isNotEmpty())
            }
        }.getOrNull()
    }

    fun resolvePackageUidFast(packageName: String, userId: Int = 0): Int {
        queryPackageStateFast(packageName, userId)?.let { json ->
            val uid = json.optInt("uid", -1)
            if (uid > 0) return uid
        }
        if (userId == 0) {
            runCatching {
                File("/data/system/packages.list").useLines { lines ->
                    lines.firstNotNullOfOrNull { line ->
                        val parts = line.split(' ')
                        if (parts.size >= 2 && parts[0] == packageName) parts[1].toIntOrNull() else null
                    }
                }
            }.getOrNull()?.let { if (it > 0) return it }
        }
        return -1
    }

    fun setInstallerPackageNameFast(targetPackage: String, installerPackage: String): Boolean {
        if (!RevSecurityGuards.isValidPackageName(targetPackage) ||
            !RevSecurityGuards.isValidPackageName(installerPackage)
        ) return false
        return runCatching {
            val pm = getPackageManager() ?: return false
            val m = cachedPmSetInstaller ?: pm.javaClass.getMethod(
                "setInstallerPackageName",
                String::class.java,
                String::class.java
            ).also { cachedPmSetInstaller = it }
            m.invoke(pm, targetPackage, installerPackage)
            true
        }.getOrDefault(false)
    }

    fun grantRuntimePermissionFast(packageName: String, permission: String, userId: Int = 0): Boolean =
        grantRuntimePermissionFastImpl(packageName, permission, userId)

    fun revokeRuntimePermissionFast(packageName: String, permission: String, userId: Int = 0): Boolean =
        revokeRuntimePermissionFastImpl(packageName, permission, userId)

    fun appOpModeToInt(mode: String): Int = when (mode.lowercase()) {
        "allow" -> AppOpsManager.MODE_ALLOWED
        "ignore" -> AppOpsManager.MODE_IGNORED
        "deny", "errored" -> AppOpsManager.MODE_ERRORED
        "default" -> AppOpsManager.MODE_DEFAULT
        "foreground" -> 4 // AppOpsManager.MODE_FOREGROUND
        else -> -1
    }

    fun resolveAppOpCode(op: String): Int = resolveAppOpCodeImpl(op)

    fun setAppOpModeFast(packageName: String, op: String, mode: String, userId: Int = 0, uidModeOnly: Boolean = false): Boolean =
        setAppOpModeFastImpl(packageName, op, mode, userId, uidModeOnly)

    fun setAppOpModeWithUidFast(
        packageName: String,
        uid: Int,
        op: String,
        mode: String,
        uidModeOnly: Boolean = false
    ): Boolean = setAppOpModeWithUidFastImpl(packageName, uid, op, mode, uidModeOnly)

    /**
     * Reads the live per-UID `INetworkPolicyManager.getUidPolicy(uid)` bitmask (e.g. `POLICY_NONE=0`,
     * `POLICY_REJECT_METERED_BACKGROUND=1`, `POLICY_ALLOW_METERED_BACKGROUND=4`, OEM Wi-Fi/cellular
     * firewall flags). Returns `-1` if unavailable.
     */
    fun getUidNetPolicyMaskFast(uid: Int): Int {
        if (uid <= 0) return -1
        return runCatching {
            val np = getNetworkPolicyManager() ?: return -1
            val m = cachedNetPolicyGetUid ?: np.javaClass.getMethod(
                "getUidPolicy",
                Int::class.javaPrimitiveType
            ).also { cachedNetPolicyGetUid = it }
            (m.invoke(np, uid) as? Int) ?: -1
        }.getOrDefault(-1)
    }

    /**
     * Applies and verifies the live per-UID `INetworkPolicyManager.setUidPolicy(uid, policyMask)` bitmask.
     */
    fun setUidNetPolicyMaskFast(uid: Int, policyMask: Int): Boolean {
        if (uid <= 0 || policyMask < 0) return false
        return runCatching {
            val np = getNetworkPolicyManager() ?: return false
            val m = cachedNetPolicySetUid ?: np.javaClass.getMethod(
                "setUidPolicy",
                Int::class.javaPrimitiveType,
                Int::class.javaPrimitiveType
            ).also { cachedNetPolicySetUid = it }
            m.invoke(np, uid, policyMask)
            val verify = getUidNetPolicyMaskFast(uid)
            verify < 0 || verify == policyMask
        }.getOrDefault(false)
    }

    /**
     * In-process `IPackageManager.setApplicationEnabledSetting(packageName, newState, flags, userId, callingPackage)`.
     */
    fun setApplicationEnabledSettingFast(packageName: String, userId: Int, enabledState: Int): Boolean {
        if (!RevSecurityGuards.isValidPackageName(packageName) || userId < 0 || userId > 9999) return false
        if (enabledState !in 0..4) return false
        val pm = getPackageManager() ?: return false
        val m = runCatching {
            cachedPmSetAppEnabled ?: pm.javaClass.getMethod(
                "setApplicationEnabledSetting",
                String::class.java,
                Int::class.javaPrimitiveType,
                Int::class.javaPrimitiveType,
                Int::class.javaPrimitiveType,
                String::class.java
            ).also { cachedPmSetAppEnabled = it }
        }.getOrNull() ?: return false
        // Android 14/15 PackageManagerService validates callingPackage against Binder.getCallingUid():
        // uid 2000 owns "com.android.shell", whereas uid 0 must pass null / "root" (passing "com.android.shell" as uid 0 throws SecurityException).
        val callerCandidates = if (Process.myUid() == 2000) {
            listOf<String?>("com.android.shell")
        } else {
            listOf<String?>(null, "root", "com.android.shell")
        }
        for (caller in callerCandidates) {
            val ok = runCatching {
                m.invoke(pm, packageName, enabledState, 0, userId, caller)
                true
            }.getOrDefault(false)
            if (ok) return true
        }
        return false
    }

    fun ensureSmsPermissionAllowlisted(packageName: String, userId: Int = 0): Boolean =
        ensureSmsPermissionAllowlistedImpl(packageName, userId)

    /**
     * Checks whether Google Play Protect / Package Verifier is configured to block or stall
     * silent ADB/Shizuku session installs (`verifier_verify_adb_installs=1` & `package_verifier_enable=1`).
     */
    fun inspectInstallVerifierState(): JSONObject {
        val settingsGlobal = File("/data/system/users/0/settings_global.xml")
        var verifierEnable = -1
        var verifyAdb = -1
        if (settingsGlobal.exists() && settingsGlobal.canRead()) {
            // Fast direct check when plain XML; fallback to `settings get global` when ABX binary XML
            val headBytes = runCatching {
                settingsGlobal.inputStream().use { inp ->
                    val b = ByteArray(16)
                    val n = inp.read(b)
                    if (n > 0) b.copyOf(n) else ByteArray(0)
                }
            }.getOrDefault(ByteArray(0))
            val isAbx = headBytes.size >= 4 &&
                headBytes[0] == 'A'.code.toByte() &&
                headBytes[1] == 'B'.code.toByte() &&
                headBytes[2] == 'X'.code.toByte()
            if (!isAbx) {
                val text = runCatching { settingsGlobal.readText() }.getOrDefault("")
                Regex("""name="package_verifier_enable"[^>]*value="(\d+)"""").find(text)?.groupValues?.get(1)?.toIntOrNull()?.let {
                    verifierEnable = it
                }
                Regex("""name="verifier_verify_adb_installs"[^>]*value="(\d+)"""").find(text)?.groupValues?.get(1)?.toIntOrNull()?.let {
                    verifyAdb = it
                }
            }
        }
        if (verifierEnable < 0) {
            verifierEnable = RevDaemonSystemOps.getSystemSetting("global", "package_verifier_enable")
                .optString("value", "1").trim().toIntOrNull() ?: 1
        }
        if (verifyAdb < 0) {
            verifyAdb = RevDaemonSystemOps.getSystemSetting("global", "verifier_verify_adb_installs")
                .optString("value", "0").trim().toIntOrNull() ?: 0
        }
        val mayStall = verifierEnable == 1 && verifyAdb == 1
        return JSONObject()
            .put("ok", true)
            .put("package_verifier_enable", verifierEnable)
            .put("verifier_verify_adb_installs", verifyAdb)
            .put("may_stall_batch_installs", mayStall)
    }
}
