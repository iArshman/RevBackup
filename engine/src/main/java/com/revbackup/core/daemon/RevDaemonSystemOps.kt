package com.revbackup.core.daemon

import com.revbackup.core.archive.RevPosixFs
import com.revbackup.core.ipc.IRevProgressCallback
import com.revbackup.core.security.RevSecurityGuards
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.concurrent.TimeUnit

/**
 * Fixed, strictly-parameterized privileged system operations executed inside RevDaemonImpl.
 * No arbitrary shell or generic execArgs is exposed.
 */
object RevDaemonSystemOps {
    internal const val SYSMOUNT_MODULE_DIR = "/data/adb/modules/revbackup_sysmount"
    internal val ALLOWED_PHONE_CATEGORIES = setOf("wifi", "bluetooth", "rcs")
    private val HEX_16_REGEX = Regex("^[0-9a-fA-F]{8,64}$")
    private val LOCALES_CSV_REGEX = Regex("^[A-Za-z0-9,_-]{1,128}$")
    internal val RCLONE_SUBCOMMANDS = setOf(
        "version", "lsd", "lsjson", "lsf", "copy", "copyto", "sync", "mkdir", "deletefile", "purge", "about", "check"
    )

    fun runFixedProcess(argv: List<String>, timeoutSec: Int = 20): Pair<Int, String> =
        runFixedProcessWithEnv(argv, emptyMap(), timeoutSec)

    fun runFixedProcessWithEnv(
        argv: List<String>,
        extraEnv: Map<String, String>,
        timeoutSec: Int = 20
    ): Pair<Int, String> {
        return runCatching {
            val pb = ProcessBuilder(argv).redirectErrorStream(true)
            if (extraEnv.isNotEmpty()) {
                pb.environment().putAll(extraEnv)
            }
            val proc = pb.start()
            val outHolder = java.util.concurrent.atomic.AtomicReference("")
            val readerThread = Thread({
                val text = runCatching { proc.inputStream.bufferedReader().use { it.readText() } }.getOrDefault("")
                outHolder.set(text)
            }, "RevDaemonProcReader").apply {
                isDaemon = true
                start()
            }
            val boundedTimeout = timeoutSec.coerceIn(2, 3600).toLong()
            val finished = proc.waitFor(boundedTimeout, TimeUnit.SECONDS)
            if (!finished) {
                proc.destroyForcibly()
                runCatching { proc.inputStream.close() }
                runCatching { readerThread.join(1_000L) }
                return 124 to "ERR_TIMEOUT: Timed out after ${boundedTimeout}s"
            }
            runCatching { readerThread.join(2_000L) }
            proc.exitValue() to outHolder.get().trim()
        }.getOrElse { -1 to (it.message ?: "Process launch failed") }
    }

    /**
     * Queries installed/hidden state and current UID for [packageName] in [userId].
     * Uses ~0.5ms in-process IPackageManager Binder call first, falling back to `pm list packages`.
     */
    fun queryPackageState(packageName: String, userId: Int): JSONObject {
        val out = JSONObject()
        if (!RevSecurityGuards.isValidPackageName(packageName) || userId < 0 || userId > 9999) {
            return out.put("ok", false).put("installed", false).put("hidden", false).put("uid", -1)
        }
        RevDaemonBinderFastOps.queryPackageStateFast(packageName, userId)?.let { return it }

        val activeRes = runFixedProcess(listOf("pm", "list", "packages", "-U", "--user", userId.toString(), packageName), 12)
        val activeUid = parsePmPackageUid(activeRes.second, packageName)
        if (activeUid > 0) {
            return out
                .put("ok", true)
                .put("installed", true)
                .put("hidden", false)
                .put("enabled", true)
                .put("uid", activeUid)
        }
        val allRes = runFixedProcess(listOf("pm", "list", "packages", "-u", "-U", "--user", userId.toString(), packageName), 12)
        val hiddenUid = parsePmPackageUid(allRes.second, packageName)
        return out
            .put("ok", true)
            .put("installed", false)
            .put("hidden", hiddenUid >= 0)
            .put("enabled", false)
            .put("uid", hiddenUid)
    }

    fun parsePmPackageUid(rawOutput: String, packageName: String): Int {
        val prefix = "package:$packageName"
        for (line in rawOutput.lineSequence()) {
            val trimmed = line.trim()
            if (trimmed == prefix || trimmed.startsWith("$prefix ")) {
                val m = Regex("uid:(\\d+)").find(trimmed)
                return m?.groupValues?.get(1)?.toIntOrNull() ?: 0
            }
        }
        return -1
    }

    fun installExistingForUser(packageName: String, userId: Int): JSONObject {
        if (!RevSecurityGuards.isValidPackageName(packageName) || userId < 0 || userId > 9999) {
            return JSONObject().put("ok", false).put("message", "Invalid package or user")
        }
        val (cmdCode, cmdOut) = runFixedProcess(
            listOf("cmd", "package", "install-existing", "--user", userId.toString(), packageName),
            20
        )
        if (cmdCode == 0 && (cmdOut.contains("installed for user", ignoreCase = true) || !cmdOut.contains("Failure", ignoreCase = true))) {
            val state = queryPackageState(packageName, userId)
            if (state.optBoolean("installed", false)) {
                return JSONObject().put("ok", true).put("output", cmdOut)
            }
        }
        val (pmCode, pmOut) = runFixedProcess(
            listOf("pm", "install-existing", "--user", userId.toString(), packageName),
            20
        )
        val nowInstalled = queryPackageState(packageName, userId).optBoolean("installed", false)
        return JSONObject()
            .put("ok", pmCode == 0 && nowInstalled)
            .put("output", pmOut.ifBlank { cmdOut })
    }

    fun setInstallSource(packageName: String, installerPackage: String): JSONObject {
        if (!RevSecurityGuards.isValidPackageName(packageName) ||
            !RevSecurityGuards.isValidPackageName(installerPackage)
        ) {
            return JSONObject().put("ok", false).put("message", "Invalid package name")
        }
        if (RevDaemonBinderFastOps.setInstallerPackageNameFast(packageName, installerPackage)) {
            return JSONObject().put("ok", true).put("exitCode", 0).put("output", "fast-binder")
        }
        val (code, out) = runFixedProcess(listOf("pm", "set-installer", packageName, installerPackage), 10)
        return JSONObject().put("ok", code == 0).put("exitCode", code).put("output", out)
    }

    fun listUsers(): JSONObject {
        val (code, out) = runFixedProcess(listOf("pm", "list", "users"), 10)
        return JSONObject().put("ok", code == 0).put("exitCode", code).put("output", out)
    }

    fun getAppOps(packageName: String): JSONObject = getAppOpsForUser(packageName, 0)

    fun getAppOpsForUser(packageName: String, userId: Int): JSONObject {
        if (!RevSecurityGuards.isValidPackageName(packageName) || userId < 0 || userId > 9999) {
            return JSONObject().put("ok", false).put("output", "").put("uidOutput", "")
        }
        RevDaemonBinderFastOps.getAppOpsForPackageFast(packageName, userId)?.let { (pkgOut, uidOut) ->
            return JSONObject()
                .put("ok", true)
                .put("exitCode", 0)
                .put("output", pkgOut)
                .put("uidOutput", uidOut)
        }
        val pkgArgs = if (userId > 0) {
            listOf("cmd", "appops", "get", "--user", userId.toString(), packageName)
        } else {
            listOf("cmd", "appops", "get", packageName)
        }
        var (code, out) = runFixedProcess(pkgArgs, 10)
        if (code != 0) {
            val fb = runFixedProcess(pkgArgs.drop(1), 10)
            code = fb.first; out = fb.second
        }
        val uidArgs = listOf("cmd", "appops", "get", "--user", userId.toString(), "--uid", packageName)
        var (uidCode, uidOut) = runFixedProcess(uidArgs, 10)
        if (uidCode != 0) {
            val fb = runFixedProcess(uidArgs.drop(1), 10)
            uidCode = fb.first; uidOut = fb.second
        }
        return JSONObject()
            .put("ok", code == 0 || uidCode == 0)
            .put("exitCode", if (code == 0) 0 else uidCode)
            .put("output", out)
            .put("uidOutput", if (uidCode == 0) uidOut else "")
    }

    fun setPackageEnabledState(packageName: String, userId: Int, enabledState: Int): Boolean {
        if (!RevSecurityGuards.isValidPackageName(packageName) || userId < 0 || userId > 9999) return false
        if (RevSecurityGuards.isProtectedDaemonTarget(packageName)) return false
        val isDisabling = enabledState == android.content.pm.PackageManager.COMPONENT_ENABLED_STATE_DISABLED ||
            enabledState == android.content.pm.PackageManager.COMPONENT_ENABLED_STATE_DISABLED_USER
        var applied = RevDaemonBinderFastOps.setApplicationEnabledSettingFast(packageName, userId, enabledState)
        if (!applied) {
            val cmd = if (isDisabling) {
                listOf("pm", "disable-user", "--user", userId.toString(), packageName)
            } else {
                listOf("pm", "enable", "--user", userId.toString(), packageName)
            }
            applied = runFixedProcess(cmd, 10).first == 0
        }
        if (!isDisabling) {
            val postState = queryPackageState(packageName, userId)
            if (postState.has("enabled") && !postState.optBoolean("enabled", true)) {
                android.util.Log.w(
                    "RevDaemon",
                    "Failed to enable $packageName due to manufacturer restrictions. Executing a workaround..."
                )
                RevDaemonBinderFastOps.setApplicationEnabledSettingFast(
                    packageName,
                    userId,
                    android.content.pm.PackageManager.COMPONENT_ENABLED_STATE_ENABLED
                )
                runFixedProcess(listOf("cmd", "package", "default-state", "--user", userId.toString(), packageName), 10)
                val enableRes = runFixedProcess(listOf("cmd", "package", "enable", "--user", userId.toString(), packageName), 10)
                val verifyAfter = queryPackageState(packageName, userId)
                return verifyAfter.optBoolean("enabled", enableRes.first == 0)
            }
        }
        return applied
    }

    fun readPackageSsaid(packageName: String, userId: Int): JSONObject {
        if (!RevSecurityGuards.isValidPackageName(packageName) || userId < 0 || userId > 9999) {
            return JSONObject().put("ok", false).put("ssaid", "")
        }
        val ssaidPath = "/data/system/users/$userId/settings_ssaid.xml"
        val file = File(ssaidPath)
        if (!file.exists()) {
            return JSONObject().put("ok", false).put("message", "settings_ssaid.xml not found")
        }
        val abxRes = runFixedProcess(listOf("abx2xml", ssaidPath, "-"), 10)
        val xmlText = if (abxRes.first == 0 && abxRes.second.contains("<settings")) {
            abxRes.second
        } else {
            runCatching { file.readText() }.getOrDefault("")
        }
        val escaped = Regex.escape(packageName)
        val tag = Regex("<setting\\b[^>]*package=\"$escaped\"[^>]*>").find(xmlText)?.value
        val value = tag?.let { Regex("value=\"([^\"]+)\"").find(it)?.groupValues?.get(1) }.orEmpty()
        return JSONObject()
            .put("ok", value.isNotBlank())
            .put("ssaid", value)
            .put("abx", abxRes.first == 0)
    }

    fun writePackageSsaid(packageName: String, userId: Int, ssaidHex: String): Boolean {
        if (!RevSecurityGuards.isValidPackageName(packageName) || userId < 0 || userId > 9999) return false
        if (RevSecurityGuards.isProtectedDaemonTarget(packageName)) return false
        if (!HEX_16_REGEX.matches(ssaidHex.trim())) return false
        val ssaidPath = "/data/system/users/$userId/settings_ssaid.xml"
        val file = File(ssaidPath)
        if (!file.exists()) return false
        val parentDir = file.parentFile ?: return false
        val abxRes = runFixedProcess(listOf("abx2xml", ssaidPath, "-"), 10)
        val isAbx = abxRes.first == 0 && abxRes.second.contains("<settings")
        val xmlText = if (isAbx) abxRes.second else runCatching { file.readText() }.getOrNull() ?: return false

        val cleanHex = ssaidHex.trim()
        val appUid = RevDaemonBinderFastOps.resolvePackageUidFast(packageName, userId)
            .let { if (it > 0) it else queryPackageState(packageName, userId).optInt("uid", -1) }
        val patchedXml = com.revbackup.core.system.RevSystemManager.patchSsaidInXml(
            xml = xmlText,
            packageName = packageName,
            newValue = cleanHex,
            appUid = appUid
        ) ?: return false

        // Preserve crash-safe .bak copy before mutating SSAID registry
        runCatching { file.copyTo(File("$ssaidPath.bak"), overwrite = true) }

        val stamp = System.nanoTime()
        val tmpXml = File(parentDir, ".settings_ssaid.$stamp.xml.tmp")
        val tmpOut = File(parentDir, ".settings_ssaid.$stamp.out.tmp")
        return try {
            tmpXml.writeText(patchedXml)
            val stagedFile = if (isAbx) {
                val (code, _) = runFixedProcess(listOf("xml2abx", tmpXml.absolutePath, tmpOut.absolutePath), 10)
                if (code != 0 || !tmpOut.exists() || tmpOut.length() <= 0L) return false
                val verify = runFixedProcess(listOf("abx2xml", tmpOut.absolutePath, "-"), 10)
                if (verify.first != 0 || !verify.second.contains("<settings") || !verify.second.contains(cleanHex)) {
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
            RevPosixFs.restoreconRecursive(file)
            // Post-commit verification
            val postRead = readPackageSsaid(packageName, userId).optString("ssaid", "")
            postRead.equals(cleanHex, ignoreCase = true)
        } catch (_: Throwable) {
            false
        } finally {
            runCatching { if (tmpXml.exists()) tmpXml.delete() }
            runCatching { if (tmpOut.exists()) tmpOut.delete() }
        }
    }

    fun getNetpolicy(uid: Int): JSONObject {
        if (uid <= 0) return JSONObject().put("ok", false)
        val mask = RevDaemonBinderFastOps.getUidNetPolicyMaskFast(uid)
        if (mask >= 0) {
            // Live INetworkPolicyManager.getUidPolicy(uid) already contains restrict-background (bit 0)
            // and allow-background-whitelist (bit 2) — skip spawning two `cmd netpolicy` subprocesses!
            return JSONObject()
                .put("ok", true)
                .put("restrict_background", (mask and 1) != 0)
                .put("whitelist", (mask and 4) != 0)
                .put("uid_policy_mask", mask)
        }
        val bl = runFixedProcess(listOf("cmd", "netpolicy", "list", "restrict-background-blacklist"), 8)
        val wl = runFixedProcess(listOf("cmd", "netpolicy", "list", "restrict-background-whitelist"), 8)
        val uidStr = uid.toString()
        val blSet = Regex("\\b\\d+\\b").findAll(bl.second).map { it.value }.toSet()
        val wlSet = Regex("\\b\\d+\\b").findAll(wl.second).map { it.value }.toSet()
        return JSONObject()
            .put("ok", bl.first == 0 || wl.first == 0)
            .put("restrict_background", uidStr in blSet)
            .put("whitelist", uidStr in wlSet)
            .put("uid_policy_mask", -1)
    }

    fun setNetpolicy(uid: Int, restrictBackground: Boolean, whitelist: Boolean): Boolean {
        if (uid <= 0) return false
        var ok = true
        val blAction = if (restrictBackground) "add" else "remove"
        val r1 = runFixedProcess(listOf("cmd", "netpolicy", blAction, "restrict-background-blacklist", uid.toString()), 8)
        if (r1.first != 0) ok = false
        val wlAction = if (whitelist) "add" else "remove"
        val r2 = runFixedProcess(listOf("cmd", "netpolicy", wlAction, "restrict-background-whitelist", uid.toString()), 8)
        if (r2.first != 0) ok = false
        return ok
    }

    fun setUidNetpolicyMask(uid: Int, policyMask: Int): Boolean {
        if (uid <= 0 || policyMask < 0) return false
        if (RevDaemonBinderFastOps.setUidNetPolicyMaskFast(uid, policyMask)) return true
        val restrictBg = (policyMask and 1) != 0
        val whitelist = (policyMask and 4) != 0
        return setNetpolicy(uid, restrictBg, whitelist)
    }

    @Volatile private var batteryWhitelistCacheSet: Set<String>? = null
    @Volatile private var batteryWhitelistCacheTs: Long = 0L

    fun getBatteryWhitelist(packageName: String): Boolean {
        if (!RevSecurityGuards.isValidPackageName(packageName)) return false
        RevDaemonBinderFastOps.isBatteryWhitelistedFast(packageName)?.let { return it }
        val now = System.currentTimeMillis()
        val cached = batteryWhitelistCacheSet
        if (cached != null && (now - batteryWhitelistCacheTs) < 15_000L) {
            return packageName in cached
        }
        val (code, out) = runFixedProcess(listOf("dumpsys", "deviceidle", "whitelist"), 8)
        if (code != 0) return false
        val set = out.lineSequence().mapNotNull { line ->
            val parts = line.split(',')
            if (parts.size >= 2) parts[1].trim() else null
        }.toHashSet()
        batteryWhitelistCacheSet = set
        batteryWhitelistCacheTs = now
        return packageName in set
    }

    fun setBatteryWhitelist(packageName: String, whitelisted: Boolean): Boolean {
        if (!RevSecurityGuards.isValidPackageName(packageName)) return false
        batteryWhitelistCacheSet = null
        if (RevDaemonBinderFastOps.setBatteryWhitelistFast(packageName, whitelisted)) {
            return true
        }
        val arg = if (whitelisted) "+$packageName" else "-$packageName"
        val (code, _) = runFixedProcess(listOf("dumpsys", "deviceidle", "whitelist", arg), 8)
        return code == 0
    }

    fun getNotificationPolicy(packageName: String): JSONObject {
        if (!RevSecurityGuards.isValidPackageName(packageName)) return JSONObject().put("ok", false)
        RevDaemonBinderFastOps.areNotificationsEnabledFast(packageName)?.let { allowed ->
            return JSONObject().put("ok", true).put("allowed", allowed).put("raw", if (allowed) "allow" else "ignore")
        }
        var (code, out) = runFixedProcess(listOf("cmd", "appops", "get", packageName, "POST_NOTIFICATION"), 8)
        if (code != 0) {
            val fb = runFixedProcess(listOf("appops", "get", packageName, "POST_NOTIFICATION"), 8)
            code = fb.first; out = fb.second
        }
        val allowed = !out.contains("ignore", ignoreCase = true) && !out.contains("deny", ignoreCase = true)
        return JSONObject().put("ok", code == 0).put("allowed", allowed).put("raw", out)
    }

    fun setNotificationPolicy(packageName: String, allowed: Boolean): Boolean {
        if (!RevSecurityGuards.isValidPackageName(packageName)) return false
        val mode = if (allowed) "allow" else "ignore"
        if (RevDaemonBinderFastOps.setAppOpModeFast(packageName, "POST_NOTIFICATION", mode)) {
            return true
        }
        val (code, _) = runFixedProcess(listOf("cmd", "appops", "set", packageName, "POST_NOTIFICATION", mode), 8)
        if (code == 0) return true
        return runFixedProcess(listOf("appops", "set", packageName, "POST_NOTIFICATION", mode), 8).first == 0
    }

    fun getSystemSetting(namespace: String, key: String): JSONObject {
        if (!RevSecurityGuards.isValidSettingNamespace(namespace) || !RevSecurityGuards.isValidSettingKey(key)) {
            return JSONObject().put("ok", false).put("value", "")
        }
        // Native C++ `cmd settings` is ~20x faster than `/system/bin/settings` (app_process JVM script)
        val (cmdCode, cmdOut) = runFixedProcess(listOf("cmd", "settings", "get", namespace, key), 6)
        if (cmdCode == 0) {
            return JSONObject().put("ok", true).put("value", cmdOut)
        }
        val (code, out) = runFixedProcess(listOf("settings", "get", namespace, key), 6)
        return JSONObject().put("ok", code == 0).put("value", out)
    }

    fun listSystemSettings(namespace: String): JSONObject {
        if (!RevSecurityGuards.isValidSettingNamespace(namespace)) {
            return JSONObject().put("ok", false).put("output", "")
        }
        val (cmdCode, cmdOut) = runFixedProcess(listOf("cmd", "settings", "list", namespace), 10)
        if (cmdCode == 0) {
            return JSONObject().put("ok", true).put("output", cmdOut)
        }
        val (code, out) = runFixedProcess(listOf("settings", "list", namespace), 10)
        return JSONObject().put("ok", code == 0).put("output", out)
    }

    fun putSystemSetting(namespace: String, key: String, value: String): Boolean {
        if (!RevSecurityGuards.isValidSettingNamespace(namespace) || !RevSecurityGuards.isValidSettingKey(key)) {
            return false
        }
        if (value.length > 1024 || value.indexOf('\u0000') >= 0) return false
        if (runFixedProcess(listOf("cmd", "settings", "put", namespace, key, value), 6).first == 0) {
            return true
        }
        val (code, _) = runFixedProcess(listOf("settings", "put", namespace, key, value), 6)
        return code == 0
    }

    fun deleteSystemSetting(namespace: String, key: String): Boolean {
        if (!RevSecurityGuards.isValidSettingNamespace(namespace) || !RevSecurityGuards.isValidSettingKey(key)) {
            return false
        }
        if (runFixedProcess(listOf("cmd", "settings", "delete", namespace, key), 6).first == 0) {
            return true
        }
        val (code, _) = runFixedProcess(listOf("settings", "delete", namespace, key), 6)
        return code == 0
    }

    fun getDeviceConfig(namespace: String, key: String): JSONObject {
        if (!RevSecurityGuards.isValidDeviceConfigNamespace(namespace) || !RevSecurityGuards.isValidDeviceConfigKey(key)) {
            return JSONObject().put("ok", false).put("value", "")
        }
        val (code, out) = runFixedProcess(listOf("device_config", "get", namespace, key), 6)
        return JSONObject().put("ok", code == 0).put("value", out.trim())
    }

    fun putDeviceConfig(namespace: String, key: String, value: String): Boolean {
        if (!RevSecurityGuards.isValidDeviceConfigNamespace(namespace) || !RevSecurityGuards.isValidDeviceConfigKey(key)) {
            return false
        }
        if (value.isBlank() || value.length > 256 || value.indexOf('\u0000') >= 0) return false
        val (code, _) = runFixedProcess(listOf("device_config", "put", namespace, key, value), 6)
        return code == 0
    }

    fun deleteDeviceConfig(namespace: String, key: String): Boolean {
        if (!RevSecurityGuards.isValidDeviceConfigNamespace(namespace) || !RevSecurityGuards.isValidDeviceConfigKey(key)) {
            return false
        }
        val (code, _) = runFixedProcess(listOf("device_config", "delete", namespace, key), 6)
        return code == 0
    }

    fun getAppLocales(packageName: String, userId: Int): JSONObject {
        if (!RevSecurityGuards.isValidPackageName(packageName) || userId < 0 || userId > 9999) {
            return JSONObject().put("ok", false).put("locales", "")
        }
        RevDaemonBinderFastOps.getAppLocalesFast(packageName, userId)?.let { fast ->
            return JSONObject().put("ok", true).put("locales", fast)
        }
        val (code, out) = runFixedProcess(
            listOf("cmd", "locale", "get-app-locales", packageName, "--user", userId.toString()),
            8
        )
        if (code != 0) {
            return JSONObject().put("ok", false).put("locales", "")
        }
        val bracket = Regex("\\[([^\\]]*)\\]").find(out)?.groupValues?.get(1).orEmpty()
        val cleaned = bracket.split(',').map { it.trim() }.filter { it.isNotBlank() }.joinToString(",")
        return JSONObject().put("ok", true).put("locales", cleaned)
    }

    fun setAppLocales(packageName: String, userId: Int, localesCsv: String): Boolean {
        if (!RevSecurityGuards.isValidPackageName(packageName) || userId < 0 || userId > 9999) return false
        val clean = localesCsv.split(',').map { it.trim() }.filter { it.isNotBlank() }.joinToString(",")
        if (clean.isBlank() || !LOCALES_CSV_REGEX.matches(clean)) return false
        val (code, _) = runFixedProcess(
            listOf("cmd", "locale", "set-app-locales", packageName, "--user", userId.toString(), "--locales", clean),
            8
        )
        return code == 0
    }

    fun getNotificationChannelState(packageName: String, userId: Int): JSONObject {
        if (!RevSecurityGuards.isValidPackageName(packageName) || userId < 0 || userId > 9999) {
            return JSONObject().put("ok", false)
        }
        var (code, out) = runFixedProcess(listOf("dumpsys", "notification", "--noredact"), 12)
        if (code != 0 || out.isBlank()) {
            val fb = runFixedProcess(listOf("dumpsys", "notification"), 12)
            code = fb.first
            out = fb.second
        }
        if (code != 0 || out.isBlank()) {
            return JSONObject().put("ok", false)
        }
        val channels = JSONArray()
        val muted = JSONArray()
        var bubbles = -1
        var inPkg = false
        val pkgMarker = "AppSettings: $packageName "
        out.lineSequence().forEach { raw ->
            val line = raw.trim()
            if (line.startsWith("AppSettings: ")) {
                inPkg = line.startsWith(pkgMarker)
                if (inPkg) {
                    Regex("(?:bubblePreference|bubbles)=(\\d+)").find(line)?.groupValues?.get(1)?.toIntOrNull()?.let {
                        bubbles = it
                    }
                }
            } else if (inPkg) {
                if (line.startsWith("NotificationChannel{")) {
                    val id = Regex("mId='([^']*)'").find(line)?.groupValues?.get(1).orEmpty()
                    val name = Regex("mName=([^,}]*)").find(line)?.groupValues?.get(1).orEmpty().trim()
                    val imp = Regex("mImportance=(\\d+)").find(line)?.groupValues?.get(1)?.toIntOrNull() ?: -1
                    if (id.isNotBlank()) {
                        channels.put(JSONObject().put("id", id).put("name", name).put("importance", imp))
                        if (imp == 0) muted.put(id)
                    }
                } else if (line.startsWith("NotificationChannelGroup{") || line.startsWith("AggregatedStats") || line.startsWith("Notification History")) {
                    inPkg = false
                }
            }
        }
        return JSONObject()
            .put("ok", true)
            .put("bubbles", bubbles)
            .put("channels", channels)
            .put("muted_channels", muted)
    }

    fun setNotificationBubblePreference(packageName: String, userId: Int, bubblePref: Int): Boolean {
        if (!RevSecurityGuards.isValidPackageName(packageName) || userId < 0 || userId > 9999) return false
        if (bubblePref !in 0..2) return false
        val (code, _) = runFixedProcess(
            listOf("cmd", "notification", "set_bubbles", packageName, bubblePref.toString(), userId.toString()),
            8
        )
        return code == 0
    }

    internal const val VERIFIER_GUARD_FILE_ROOT = "/data/adb/revbackup/.verifier_guard.json"
    internal const val VERIFIER_GUARD_FILE_SHELL = "/data/local/tmp/.revbackup_verifier_guard.json"
    internal val verifierGuardLock = Any()
    internal var batchVerifierDepth = 0
    internal var batchVerifierToggled = false

    internal const val NOTIFICATION_POLICY_PATH = "/data/system/notification_policy.xml"
    internal const val ADB_ROOT_PREFIX = "/data/adb"

    @Volatile internal var cachedNotifXmlText: String = ""
    @Volatile internal var cachedNotifXmlMtime: Long = -1L
    @Volatile internal var cachedNotifXmlLen: Long = -1L
    @Volatile internal var cachedNotifXmlReadAtMs: Long = 0L

    fun isBmgrCurrentlyEnabledOutput(output: String): Boolean =
        output.contains("currently enabled", ignoreCase = true)

    fun extractNotificationPolicyPackageBlock(fullXml: String, packageName: String): String? =
        com.revbackup.core.system.NotificationPolicySlicer.extractPackageBlock(fullXml, packageName)

    fun mergeNotificationPolicyPackageBlock(
        fullXml: String,
        packageName: String,
        packageBlockXml: String
    ): String? = com.revbackup.core.system.NotificationPolicySlicer.mergePackageBlock(
        fullXml = fullXml,
        packageName = packageName,
        packageBlockXml = packageBlockXml,
        targetUid = -1
    )

    fun backupSystemPhoneData(
        category: String,
        outArchivePath: String,
        passphrase: String,
        callback: IRevProgressCallback?
    ): JSONObject = backupSystemPhoneDataImpl(category, outArchivePath, passphrase, callback)

    fun restoreSystemPhoneData(
        category: String,
        archivePath: String,
        passphrase: String,
        callback: IRevProgressCallback?
    ): JSONObject = restoreSystemPhoneDataImpl(category, archivePath, passphrase, callback)

    fun setDefaultSmsRoleHolder(packageName: String, userId: Int = 0): Boolean =
        setDefaultSmsRoleHolderImpl(packageName, userId)

    fun exportSystemWallpapersToDir(userId: Int, destDir: String, callerUid: Int): JSONObject =
        exportSystemWallpapersToDirImpl(userId, destDir, callerUid)

    fun readPrivilegedWifiNetworks(): JSONObject = readPrivilegedWifiNetworksImpl()

    fun listSysMountEntries(): JSONObject = listSysMountEntriesImpl()

    fun mountSystemApp(packageName: String, apkPath: String, splitPaths: List<String>, privApp: Boolean): JSONObject =
        mountSystemAppImpl(packageName, apkPath, splitPaths, privApp)

    fun unmountSystemApp(packageName: String): Boolean = unmountSystemAppImpl(packageName)

    fun runSysMountMaintenance(): JSONObject = runSysMountMaintenanceImpl()

    fun beginBatchVerifierGuard(): Boolean = beginBatchVerifierGuardImpl()

    fun endBatchVerifierGuard(): Boolean = endBatchVerifierGuardImpl()

    fun restoreVerifierGuardIfNeeded(): Boolean = restoreVerifierGuardIfNeededImpl()

    fun <T> withInstallVerifierGuard(block: () -> T): T = withInstallVerifierGuardImpl(block)

    fun runRclone(configPath: String, args: List<String>, timeoutSec: Int): JSONObject =
        runRcloneImpl(configPath, args, timeoutSec)

    fun backupAdbSubtree(
        adbSourcePath: String,
        outArchivePath: String,
        passphrase: String,
        callback: IRevProgressCallback?
    ): JSONObject = backupAdbSubtreeImpl(adbSourcePath, outArchivePath, passphrase, callback)

    fun restoreAdbSubtree(
        archivePath: String,
        adbTargetPath: String,
        passphrase: String,
        callback: IRevProgressCallback?
    ): JSONObject = restoreAdbSubtreeImpl(archivePath, adbTargetPath, passphrase, callback)

    fun readNotificationPolicyXml(userId: Int = 0): String = readNotificationPolicyXmlImpl(userId)

    fun readNotificationPolicyPackage(packageName: String, userId: Int = 0): String =
        readNotificationPolicyPackageImpl(packageName, userId)

    fun writeNotificationPolicyPackage(packageName: String, packageBlockXml: String, userId: Int = 0): Boolean =
        writeNotificationPolicyPackageImpl(packageName, packageBlockXml, userId)

    fun backupArtProfiles(
        packageName: String,
        userId: Int,
        outArchivePath: String,
        passphrase: String
    ): JSONObject = backupArtProfilesImpl(packageName, userId, outArchivePath, passphrase)

    fun restoreArtProfiles(
        packageName: String,
        userId: Int,
        targetUid: Int,
        archivePath: String,
        passphrase: String,
        expectedSha256: String = ""
    ): JSONObject = restoreArtProfilesImpl(packageName, userId, targetUid, archivePath, passphrase, expectedSha256)

    fun createDaemonSnapshot(
        sourceDir: String,
        repoDir: String,
        excludeCache: Boolean,
        includeGlobs: List<String>,
        excludeGlobs: List<String>,
        passphrase: String,
        dryRun: Boolean,
        callback: IRevProgressCallback?
    ): JSONObject = createDaemonSnapshotImpl(
        sourceDir, repoDir, excludeCache, includeGlobs, excludeGlobs, passphrase, dryRun, callback
    )

    fun restoreDaemonSnapshot(
        repoDir: String,
        snapshotId: String,
        targetDir: String,
        targetUid: Int,
        targetGid: Int,
        restoreSelinux: Boolean,
        cleanRestore: Boolean,
        passphrase: String
    ): JSONObject = restoreDaemonSnapshotImpl(
        repoDir, snapshotId, targetDir, targetUid, targetGid, restoreSelinux, cleanRestore, passphrase
    )

    fun syncDaemonMirror(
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
    ): JSONObject = syncDaemonMirrorImpl(
        sourceDir, mirrorDir, excludeCache, includeGlobs, excludeGlobs,
        deleteExtraneous, dryRun, targetUid, targetGid, restoreSelinux
    )
}
