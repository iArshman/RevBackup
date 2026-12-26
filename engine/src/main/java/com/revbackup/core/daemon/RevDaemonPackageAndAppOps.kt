package com.revbackup.core.daemon

import com.revbackup.core.archive.RevPosixFs
import com.revbackup.core.ipc.IRevProgressCallback
import com.revbackup.core.security.RevSecurityGuards
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.concurrent.TimeUnit

internal fun RevDaemonImpl.installApksWithOptionsImpl(
    packageName: String,
    apkPaths: Array<out String>?,
    installerPackage: String,
    userId: Int,
    allowDowngrade: Boolean,
    grantRuntimePermissions: Boolean
): String {
    enforceCallerAuthorized()
    if (!RevSecurityGuards.isValidPackageName(packageName) || userId < 0 || userId > 9999) {
        return errorJson("ERR_INVALID_PACKAGE", "Invalid package or user: $packageName ($userId)")
    }
    if (RevSecurityGuards.isProtectedDaemonTarget(packageName, modeLabel)) {
        return errorJson("ERR_SKIPPED_PACKAGE", "Refusing to overwrite protected package $packageName")
    }
    if (apkPaths.isNullOrEmpty()) return errorJson("ERR_NO_APKS", "No APK files supplied")
    val files = RevDaemonBinderFastOps.sortApkFilesBaseFirst(
        apkPaths.map { File(resolveBypassPath(it)) }
    )
    for (f in files) {
        if (!RevSecurityGuards.isAllowedReadPath(f.absolutePath) || !f.exists() || !f.isFile) {
            return errorJson("ERR_NOT_FOUND", "APK missing or unreadable: ${f.name}")
        }
    }
    return synchronized(apkInstallLock) {
        runCatching {
        var proxyWarning = ""
        if (isActualRootUid() && !allowDowngrade && installerPackage == InstallSourceVerifier.PLAY_STORE_PACKAGE) {
            val proxyStartNs = System.nanoTime()
            when (
                val proxyRes = RevDaemonInstallerProxyHelper.tryInstallAsInstallerUid(
                    packageName = packageName,
                    apkFiles = files,
                    installerPackage = installerPackage,
                    userId = userId,
                    allowDowngrade = allowDowngrade,
                    grantRuntimePermissions = grantRuntimePermissions,
                    hostApkClasspath = hostApkClasspath
                )
            ) {
                is RevDaemonInstallerProxyHelper.ProxyAttemptResult.Success -> {
                    val proxyMs = (System.nanoTime() - proxyStartNs) / 1_000_000L
                    return JSONObject()
                        .put("ok", true)
                        .put("via", "uid-proxy")
                        .put("message", proxyRes.message)
                        .put("timings", JSONObject().put("uid_proxy_ms", proxyMs))
                        .toString()
                }
                is RevDaemonInstallerProxyHelper.ProxyAttemptResult.PackageInstallerFailure -> {
                    val piMsg = proxyRes.message
                    if (userId > 0 && piMsg.contains("DOWNGRADE", ignoreCase = true)) {
                        val existRes = RevDaemonSystemOps.installExistingForUser(packageName, userId)
                        if (existRes.optBoolean("ok", false)) {
                            return JSONObject()
                                .put("ok", true)
                                .put("via", "install-existing-downgrade")
                                .put("warning", "Downgrade rejected for user $userId; kept existing package so data restore can proceed")
                                .put("message", "Kept existing $packageName for user $userId after downgrade rejection")
                                .toString()
                        }
                    }
                    return errorJson("ERR_INSTALL_COMMIT", piMsg)
                }
                is RevDaemonInstallerProxyHelper.ProxyAttemptResult.Fallback -> {
                    proxyWarning = proxyRes.reason
                }
            }
        }
        // Fast path: direct in-process IPackageInstaller Binder session
        // with ZERO `pm` subprocess spawns and ZERO subprocess stdin pipes!
        val binderTimings = linkedMapOf<String, Long>()
        val binderRes = RevDaemonSystemOps.withInstallVerifierGuard {
            RevDaemonBinderFastOps.installApksViaBinderFast(
                packageName = packageName,
                apkFiles = files,
                installerPackage = installerPackage,
                userId = userId,
                allowDowngrade = allowDowngrade,
                grantRuntimePermissions = grantRuntimePermissions,
                timingsOut = binderTimings
            )
        }
        if (binderRes != null) {
            val (ok, msg) = binderRes
            if (ok) {
                val tJson = JSONObject()
                binderTimings.forEach { (k, v) -> tJson.put(k, v) }
                val wb = binderTimings["bytes"] ?: 0L
                val wm = binderTimings["session_write"] ?: 0L
                if (wb > 0L && wm > 0L) {
                    tJson.put("mb_s", Math.round(((wb.toDouble() / 1_048_576.0) / (wm.toDouble() / 1000.0)) * 10.0) / 10.0)
                }
                return JSONObject()
                    .put("ok", true)
                    .put("message", "Installed $packageName silently ($modeLabel-binder, user $userId)")
                    .apply { if (proxyWarning.isNotBlank()) put("warning", proxyWarning) }
                    .put("timings", tJson)
                    .toString()
            }
            if (userId > 0 && msg.contains("DOWNGRADE", ignoreCase = true)) {
                val existRes = RevDaemonSystemOps.installExistingForUser(packageName, userId)
                if (existRes.optBoolean("ok", false)) {
                    return JSONObject()
                        .put("ok", true)
                        .put("via", "install-existing-downgrade")
                        .put("warning", "Downgrade rejected for user $userId; kept existing package so data restore can proceed")
                        .put("message", "Kept existing $packageName for user $userId after downgrade rejection")
                        .toString()
                }
            }
            val pkgState = RevDaemonSystemOps.queryPackageState(packageName, userId)
            if (pkgState.optBoolean("hidden", false) && !pkgState.optBoolean("installed", false)) {
                val existRes = RevDaemonSystemOps.installExistingForUser(packageName, userId)
                if (existRes.optBoolean("ok", false)) {
                    return JSONObject()
                        .put("ok", true)
                        .put("message", "Restored existing package $packageName for user $userId ($modeLabel)")
                        .toString()
                }
            }
            return errorJson("ERR_INSTALL_COMMIT", msg.ifBlank { "PackageInstaller commit failed" })
        }

        // Fallback path: prefer native C++ `cmd package` (~15ms) over shell-script `pm` (~350ms)
        val totalSize = files.sumOf { it.length() }
        fun buildCreateCmd(useNativeCmd: Boolean, includeModernFlags: Boolean): List<String> = buildList {
            if (useNativeCmd) {
                add("cmd")
                add("package")
            } else {
                add("pm")
            }
            add("install-create")
            add("-r")
            add("-t")
            if (allowDowngrade) add("-d")
            if (grantRuntimePermissions) add("-g")
            if (includeModernFlags && android.os.Build.VERSION.SDK_INT >= 34) {
                add("--bypass-low-target-sdk-block")
            }
            add("--user")
            add(userId.toString())
            add("-S")
            add(totalSize.toString())
            if (installerPackage.isNotBlank() && RevSecurityGuards.isValidPackageName(installerPackage)) {
                add("-i")
                add(installerPackage)
                if (includeModernFlags && installerPackage == "com.android.vending") {
                    if (android.os.Build.VERSION.SDK_INT >= 31) {
                        add("--install-reason")
                        add("4") // INSTALL_REASON_USER
                    }
                    if (android.os.Build.VERSION.SDK_INT >= 33) {
                        add("--package-source")
                        add("2") // PACKAGE_SOURCE_STORE
                    }
                }
            }
        }

        val shellCreateStartNs = System.nanoTime()
        var useNativeCmd = true
        var (createCode, createOut) = RevDaemonSystemOps.runFixedProcess(buildCreateCmd(true, true), 30)
        var sessionId = Regex("\\[(\\d+)]").find(createOut)?.groupValues?.get(1)
        if (sessionId == null && android.os.Build.VERSION.SDK_INT >= 31) {
            val retry = RevDaemonSystemOps.runFixedProcess(buildCreateCmd(true, false), 30)
            createCode = retry.first
            createOut = retry.second
            sessionId = Regex("\\[(\\d+)]").find(createOut)?.groupValues?.get(1)
        }
        if (sessionId == null) {
            useNativeCmd = false
            for (attempt in 0 until 3) {
                val retryPm = RevDaemonSystemOps.runFixedProcess(buildCreateCmd(false, false), 30)
                createCode = retryPm.first
                createOut = retryPm.second
                sessionId = Regex("\\[(\\d+)]").find(createOut)?.groupValues?.get(1)
                if (sessionId != null) break
                if (attempt < 2) runCatching { Thread.sleep(250L * (attempt + 1)) }
            }
        }
        if (sessionId == null) {
            return errorJson("ERR_INSTALL_CREATE", "install-create failed ($createCode): $createOut")
        }
        val shellCreateMs = (System.nanoTime() - shellCreateStartNs) / 1_000_000L
        val shellWriteStartNs = System.nanoTime()

        val toolPrefix = if (useNativeCmd) listOf("cmd", "package") else listOf("pm")
        for ((idx, apk) in files.withIndex()) {
            val stageName = RevDaemonBinderFastOps.resolveSessionStageName(idx, apk)
            val writeCmd = toolPrefix + listOf(
                "install-write", "-S", apk.length().toString(),
                sessionId, stageName, "-"
            )
            val writeProc = ProcessBuilder(writeCmd).redirectErrorStream(true).start()
            val writeOutHolder = java.util.concurrent.atomic.AtomicReference("")
            val readerThread = Thread({
                val txt = runCatching { writeProc.inputStream.bufferedReader().use { it.readText() } }.getOrDefault("")
                writeOutHolder.set(txt.trim())
            }, "RevDaemonPmWriteReader").apply {
                isDaemon = true
                start()
            }
            val streamErr = runCatching {
                apk.inputStream().use { inp ->
                    writeProc.outputStream.use { out -> inp.copyTo(out, 256 * 1024) }
                }
            }.exceptionOrNull()
            val finished = writeProc.waitFor(120, TimeUnit.SECONDS)
            if (!finished) {
                writeProc.destroyForcibly()
                runCatching { writeProc.inputStream.close() }
            }
            runCatching { readerThread.join(1_500L) }
            val writeOut = writeOutHolder.get()
            val ok = streamErr == null && finished && writeProc.exitValue() == 0
            if (!ok) {
                RevDaemonSystemOps.runFixedProcess(toolPrefix + listOf("install-abandon", sessionId), 10)
                val detail = when {
                    !finished -> "Timed out after 120s"
                    streamErr != null -> streamErr.message ?: "Stream write error"
                    else -> writeOut
                }
                return errorJson("ERR_INSTALL_WRITE", "install-write failed for ${apk.name}: $detail")
            }
        }
        val shellWriteMs = (System.nanoTime() - shellWriteStartNs) / 1_000_000L
        val shellCommitStartNs = System.nanoTime()

        val (commitCode, commitOut) = RevDaemonSystemOps.withInstallVerifierGuard {
            RevDaemonSystemOps.runFixedProcess(toolPrefix + listOf("install-commit", sessionId), 180)
        }
        val shellCommitMs = (System.nanoTime() - shellCommitStartNs) / 1_000_000L
        val shellTimings = JSONObject()
            .put("session_create", shellCreateMs)
            .put("session_write", shellWriteMs)
            .put("session_commit", shellCommitMs)
            .put("bytes", totalSize)
        if (commitCode == 0 && commitOut.contains("Success", ignoreCase = true)) {
            JSONObject()
                .put("ok", true)
                .put("message", "Installed $packageName silently ($modeLabel, user $userId)")
                .apply { if (proxyWarning.isNotBlank()) put("warning", proxyWarning) }
                .put("timings", shellTimings)
                .toString()
        } else {
            if (userId > 0 && commitOut.contains("DOWNGRADE", ignoreCase = true)) {
                val existRes = RevDaemonSystemOps.installExistingForUser(packageName, userId)
                if (existRes.optBoolean("ok", false)) {
                    return JSONObject()
                        .put("ok", true)
                        .put("via", "install-existing-downgrade")
                        .put("warning", "Downgrade rejected for user $userId; kept existing package so data restore can proceed")
                        .put("message", "Kept existing $packageName for user $userId after downgrade rejection")
                        .toString()
                }
            }
            val pkgState = RevDaemonSystemOps.queryPackageState(packageName, userId)
            if (pkgState.optBoolean("hidden", false) && !pkgState.optBoolean("installed", false)) {
                val existRes = RevDaemonSystemOps.installExistingForUser(packageName, userId)
                if (existRes.optBoolean("ok", false)) {
                    return JSONObject()
                        .put("ok", true)
                        .put("message", "Restored existing package $packageName for user $userId ($modeLabel)")
                        .toString()
                }
            }
            errorJson("ERR_INSTALL_COMMIT", commitOut.ifBlank { "install-commit failed (code $commitCode)" })
        }
    }.getOrElse { err ->
        errorJson("ERR_INSTALL", err.message ?: "Silent install failed")
    }
    }
}

internal fun RevDaemonImpl.applyPermissionsAndAppOpsBatchImpl(
    packageName: String,
    userId: Int,
    grantPerms: Array<out String>?,
    revokePerms: Array<out String>?,
    pkgOps: Array<out String>?,
    uidOps: Array<out String>?
): String {
    enforceCallerAuthorized()
    if (!RevSecurityGuards.isValidPackageName(packageName) || userId < 0 || userId > 9999) {
        return errorJson("ERR_INVALID_PACKAGE", "Invalid package or user: $packageName ($userId)")
    }
    val permRegex = Regex("^[A-Za-z0-9_.]+$")
    val opRegex = Regex("^[A-Za-z0-9_:]+$")
    val allowedModes = setOf("allow", "ignore", "deny", "default", "foreground")

    var grantedCount = 0
    var revokedCount = 0
    var opsApplied = 0
    val failures = JSONArray()
    val permResults = JSONArray()
    val appOpResults = JSONArray()

    // Android 13+ Enhanced Confirmation Mode:
    // Lift ACCESS_RESTRICTED_SETTINGS before granting SMS/CallLog runtime permissions.
    val restrictedPerms = setOf(
        "android.permission.READ_SMS",
        "android.permission.SEND_SMS",
        "android.permission.RECEIVE_SMS",
        "android.permission.RECEIVE_MMS",
        "android.permission.RECEIVE_WAP_PUSH",
        "android.permission.READ_CALL_LOG",
        "android.permission.WRITE_CALL_LOG",
        "android.permission.PROCESS_OUTGOING_CALLS"
    )
    if (android.os.Build.VERSION.SDK_INT >= 33 && grantPerms.orEmpty().any { it in restrictedPerms }) {
        val ecmOk = RevDaemonBinderFastOps.setAppOpModeFast(packageName, "ACCESS_RESTRICTED_SETTINGS", "allow", userId)
        if (!ecmOk) {
            RevDaemonSystemOps.runFixedProcess(
                listOf("appops", "set", "--user", userId.toString(), packageName, "ACCESS_RESTRICTED_SETTINGS", "allow"),
                6
            )
        }
    }

    for (perm in grantPerms.orEmpty()) {
        if (!permRegex.matches(perm)) {
            failures.put("grant $perm")
            permResults.put(
                JSONObject().put("perm", perm).put("action", "grant").put("ok", false).put("status", "Denied")
            )
            continue
        }
        val fastOk = RevDaemonBinderFastOps.grantRuntimePermissionFast(packageName, perm, userId)
        val ok = fastOk || run {
            val cmd = if (userId > 0) listOf("pm", "grant", "--user", userId.toString(), packageName, perm)
            else listOf("pm", "grant", packageName, perm)
            RevDaemonSystemOps.runFixedProcess(cmd, 8).first == 0
        }
        if (ok) grantedCount++ else failures.put("grant $perm")
        permResults.put(
            JSONObject()
                .put("perm", perm)
                .put("action", "grant")
                .put("ok", ok)
                .put("status", if (ok) "Granted" else "Denied")
                .put("via", if (fastOk) "binder" else if (ok) "cli" else "fail")
        )
    }

    for (perm in revokePerms.orEmpty()) {
        if (!permRegex.matches(perm)) {
            failures.put("revoke $perm")
            permResults.put(
                JSONObject().put("perm", perm).put("action", "revoke").put("ok", false).put("status", "Error")
            )
            continue
        }
        val fastOk = RevDaemonBinderFastOps.revokeRuntimePermissionFast(packageName, perm, userId)
        val ok = fastOk || run {
            val cmd = if (userId > 0) listOf("pm", "revoke", "--user", userId.toString(), packageName, perm)
            else listOf("pm", "revoke", packageName, perm)
            RevDaemonSystemOps.runFixedProcess(cmd, 8).first == 0
        }
        if (ok) revokedCount++ else failures.put("revoke $perm")
        permResults.put(
            JSONObject()
                .put("perm", perm)
                .put("action", "revoke")
                .put("ok", ok)
                .put("status", if (ok) "Denied" else "Error")
                .put("via", if (fastOk) "binder" else if (ok) "cli" else "fail")
        )
    }

    val hasAnyOps = !pkgOps.isNullOrEmpty() || !uidOps.isNullOrEmpty()
    val cachedUid = if (hasAnyOps) RevDaemonBinderFastOps.resolvePackageUidFast(packageName, userId) else -1

    fun applyEncodedOp(encoded: String, uidMode: Boolean) {
        val sep = encoded.indexOf('=').takeIf { it > 0 } ?: encoded.lastIndexOf(':')
        if (sep <= 0 || sep >= encoded.length - 1) return
        val op = encoded.substring(0, sep).trim()
        val mode = encoded.substring(sep + 1).trim()
        if (!opRegex.matches(op) || mode !in allowedModes) {
            if (!uidMode) failures.put("appop $op=$mode")
            appOpResults.put(
                JSONObject().put("op", op).put("mode", mode).put("uidMode", uidMode).put("ok", false).put("via", "invalid")
            )
            return
        }
        val fastOk = if (cachedUid > 0) {
            RevDaemonBinderFastOps.setAppOpModeWithUidFast(packageName, cachedUid, op, mode, uidModeOnly = uidMode)
        } else {
            RevDaemonBinderFastOps.setAppOpModeFast(packageName, op, mode, userId, uidModeOnly = uidMode)
        }
        val ok = fastOk || run {
            val cmd = buildList {
                add("appops")
                add("set")
                add("--user")
                add(userId.toString())
                if (uidMode) add("--uid")
                add(packageName)
                add(op)
                add(mode)
            }
            RevDaemonSystemOps.runFixedProcess(cmd, 8).first == 0
        }
        if (ok) {
            opsApplied++
        } else if (!uidMode) {
            failures.put("appop $op=$mode")
        }
        appOpResults.put(
            JSONObject()
                .put("op", op)
                .put("mode", mode)
                .put("uidMode", uidMode)
                .put("ok", ok)
                .put("via", if (fastOk) "binder" else if (ok) "cli" else "fail")
        )
    }

    for (enc in pkgOps.orEmpty()) applyEncodedOp(enc, uidMode = false)
    for (enc in uidOps.orEmpty()) applyEncodedOp(enc, uidMode = true)

    return JSONObject()
        .put("ok", true)
        .put("granted", grantedCount)
        .put("revoked", revokedCount)
        .put("opsApplied", opsApplied)
        .put("appOpsApplied", opsApplied)
        .put("failures", failures)
        .put("permResults", permResults)
        .put("appOpResults", appOpResults)
        .toString()
}

internal fun RevDaemonImpl.applyPostRestoreExtrasBatchImpl(requestJson: String): String {
    enforceCallerAuthorized()
    val req = runCatching { JSONObject(requestJson) }.getOrNull()
        ?: return errorJson("ERR_INVALID_REQUEST", "Invalid post-restore extras JSON")
    val pkg = req.optString("packageName").trim()
    val userId = req.optInt("userId", 0)
    if (!RevSecurityGuards.isValidPackageName(pkg) || userId < 0 || userId > 9999) {
        return errorJson("ERR_INVALID_PACKAGE", "Invalid package or user: $pkg ($userId)")
    }

    val results = JSONObject()
    val failures = JSONArray()
    var appliedCount = 0

    if (req.has("batteryWhitelist")) {
        val whitelisted = req.optBoolean("batteryWhitelist", false)
        val ok = RevDaemonSystemOps.setBatteryWhitelist(pkg, whitelisted)
        results.put("batteryWhitelist", ok)
        if (ok) appliedCount++ else failures.put("battery_whitelist")
    }

    if (req.has("notificationAllowed")) {
        val allowed = req.optBoolean("notificationAllowed", true)
        val ok = RevDaemonSystemOps.setNotificationPolicy(pkg, allowed)
        results.put("notificationAllowed", ok)
        if (ok) appliedCount++ else failures.put("notification_policy")
    }

    val xmlBlock = req.optString("notificationPolicyXml", "")
    if (xmlBlock.isNotBlank()) {
        val ok = if (isActualRootUid()) {
            RevDaemonSystemOps.writeNotificationPolicyPackage(pkg, xmlBlock, userId)
        } else {
            false
        }
        results.put("notificationPolicyXml", ok)
        if (ok) appliedCount++ else if (isActualRootUid()) failures.put("notification_channels_xml")
    }

    if (req.has("notificationBubbles")) {
        val bubbles = req.optInt("notificationBubbles", -1)
        if (bubbles in 0..2) {
            val ok = RevDaemonSystemOps.setNotificationBubblePreference(pkg, userId, bubbles)
            results.put("notificationBubbles", ok)
            if (ok) appliedCount++ else failures.put("notification_bubbles")
        }
    }

    val localesCsv = req.optString("appLocales", "").trim()
    if (localesCsv.isNotBlank()) {
        val ok = RevDaemonSystemOps.setAppLocales(pkg, userId, localesCsv)
        results.put("appLocales", ok)
        if (ok) appliedCount++ else failures.put("app_locales")
    }

    val accArr = req.optJSONArray("accessibilityServices")
    val nlArr = req.optJSONArray("notificationListeners")
    val hasAcc = accArr != null && accArr.length() > 0
    val hasNl = nlArr != null && nlArr.length() > 0

    if (req.optBoolean("allowRestrictedSettings", false) || (android.os.Build.VERSION.SDK_INT >= 33 && (hasAcc || hasNl))) {
        val ecmOk = RevDaemonBinderFastOps.setAppOpModeFast(pkg, "ACCESS_RESTRICTED_SETTINGS", "allow", userId) ||
            RevDaemonSystemOps.runFixedProcess(
                listOf("appops", "set", "--user", userId.toString(), pkg, "ACCESS_RESTRICTED_SETTINGS", "allow"),
                6
            ).first == 0
        results.put("accessRestrictedSettings", ecmOk)
    }

    fun applyComponentSetting(settingKey: String, arr: JSONArray): Boolean {
        val entries = ArrayList<String>(arr.length())
        for (i in 0 until arr.length()) {
            val v = arr.optString(i).trim()
            if (v.isNotEmpty() && !v.contains(' ')) entries.add(v)
        }
        if (entries.isEmpty()) return true
        val currentRes = RevDaemonSystemOps.getSystemSetting("secure", settingKey)
        if (!currentRes.optBoolean("ok", false)) return false
        val current = currentRes.optString("value", "")
        val base = if (current.isBlank() || current.equals("null", ignoreCase = true)) {
            emptyList()
        } else {
            current.split(':').map { it.trim() }.filter { it.isNotBlank() }
        }
        val merged = (base + entries).distinct().joinToString(":")
        if (merged.isBlank()) return false
        val wrote = if (merged == current) true else RevDaemonSystemOps.putSystemSetting("secure", settingKey, merged)
        if (wrote && settingKey == "enabled_accessibility_services") {
            runCatching { RevDaemonSystemOps.putSystemSetting("secure", "accessibility_enabled", "1") }
        }
        return wrote
    }

    if (hasAcc) {
        val ok = applyComponentSetting("enabled_accessibility_services", accArr!!)
        results.put("accessibilityServices", ok)
        if (ok) appliedCount++ else failures.put("accessibility_services")
    }

    if (hasNl) {
        val ok = applyComponentSetting("enabled_notification_listeners", nlArr!!)
        results.put("notificationListeners", ok)
        if (ok) appliedCount++ else failures.put("notification_listeners")
    }

    val npObj = req.optJSONObject("netpolicy")
    if (npObj != null && isActualRootUid()) {
        val uid = npObj.optInt("uid", -1)
        val mask = npObj.optInt("uid_policy_mask", -1)
        val ok = if (uid > 0) {
            (mask >= 0 && RevDaemonSystemOps.setUidNetpolicyMask(uid, mask)) || run {
                val restrictBg = npObj.optBoolean("restrict_background", npObj.optBoolean("restrict_background_blacklist", false))
                val whitelist = npObj.optBoolean("whitelist", npObj.optBoolean("restrict_background_whitelist", false))
                RevDaemonSystemOps.setNetpolicy(uid, restrictBg, whitelist)
            }
        } else {
            false
        }
        results.put("netpolicy", ok)
        if (ok) appliedCount++ else failures.put("netpolicy")
    }

    return JSONObject()
        .put("ok", true)
        .put("appliedCount", appliedCount)
        .put("results", results)
        .put("failures", failures)
        .toString()
}

internal fun RevDaemonImpl.forceStopUserImpl(packageName: String, userId: Int): Int {
    enforceCallerAuthorized()
    if (!RevSecurityGuards.isValidPackageName(packageName) || userId < 0 || userId > 9999) return -1
    if (RevSecurityGuards.isProtectedDaemonTarget(packageName, modeLabel)) return -1
    if (RevDaemonBinderFastOps.forceStopPackageFast(packageName, userId)) return 0
    val cmd = if (userId > 0) {
        listOf("am", "force-stop", "--user", userId.toString(), packageName)
    } else {
        listOf("am", "force-stop", packageName)
    }
    return RevDaemonSystemOps.runFixedProcess(cmd, 10).first
}

internal fun RevDaemonImpl.uninstallPackageKeepDataImpl(packageName: String, userId: Int): Int {
    enforceCallerAuthorized()
    if (!RevSecurityGuards.isValidPackageName(packageName) || userId < 0 || userId > 9999) return -1
    if (RevSecurityGuards.isProtectedDaemonTarget(packageName, modeLabel)) return -1
    val (code, out) = RevDaemonSystemOps.runFixedProcess(
        listOf("pm", "uninstall", "-k", "--user", userId.toString(), packageName),
        45
    )
    return if (code == 0 && out.contains("Success", ignoreCase = true)) 0 else (if (code != 0) code else -1)
}

internal fun RevDaemonImpl.uninstallPackageImpl(packageName: String, userId: Int): Int {
    enforceCallerAuthorized()
    if (!RevSecurityGuards.isValidPackageName(packageName) || userId < 0 || userId > 9999) return -1
    if (RevSecurityGuards.isProtectedDaemonTarget(packageName, modeLabel)) return -1
    val (code, out) = RevDaemonSystemOps.runFixedProcess(
        listOf("pm", "uninstall", "--user", userId.toString(), packageName),
        45
    )
    return if (code == 0 && out.contains("Success", ignoreCase = true)) 0 else (if (code != 0) code else -1)
}

internal fun RevDaemonImpl.grantPermissionsImpl(packageName: String, permissions: Array<out String>?): Int {
    enforceCallerAuthorized()
    if (!RevSecurityGuards.isValidPackageName(packageName) || permissions.isNullOrEmpty()) return 0
    var granted = 0
    for (perm in permissions) {
        if (grantPermission(packageName, perm) == 0) granted++
    }
    return granted
}

internal fun RevDaemonImpl.grantPermissionForUserImpl(packageName: String, permission: String, userId: Int): Int {
    enforceCallerAuthorized()
    if (!RevSecurityGuards.isValidPackageName(packageName) || userId < 0 || userId > 9999) return -1
    if (!permission.matches(Regex("^[A-Za-z0-9_.]+$"))) return -1
    if (RevDaemonBinderFastOps.grantRuntimePermissionFast(packageName, permission, userId)) return 0
    val cmd = if (userId > 0) {
        listOf("pm", "grant", "--user", userId.toString(), packageName, permission)
    } else {
        listOf("pm", "grant", packageName, permission)
    }
    return RevDaemonSystemOps.runFixedProcess(cmd, 8).first
}

internal fun RevDaemonImpl.revokePermissionForUserImpl(packageName: String, permission: String, userId: Int): Int {
    enforceCallerAuthorized()
    if (!RevSecurityGuards.isValidPackageName(packageName) || userId < 0 || userId > 9999) return -1
    if (!permission.matches(Regex("^[A-Za-z0-9_.]+$"))) return -1
    if (RevDaemonBinderFastOps.revokeRuntimePermissionFast(packageName, permission, userId)) return 0
    val cmd = if (userId > 0) {
        listOf("pm", "revoke", "--user", userId.toString(), packageName, permission)
    } else {
        listOf("pm", "revoke", packageName, permission)
    }
    return RevDaemonSystemOps.runFixedProcess(cmd, 8).first
}

internal fun RevDaemonImpl.setAppOpForUserImpl(packageName: String, op: String, mode: String, userId: Int, uidMode: Boolean): Int {
    enforceCallerAuthorized()
    if (!RevSecurityGuards.isValidPackageName(packageName) || userId < 0 || userId > 9999) return -1
    if (!op.matches(Regex("^[A-Za-z0-9_:]+$"))) return -1
    if (mode !in setOf("allow", "ignore", "deny", "default", "foreground")) return -1
    if (RevDaemonBinderFastOps.setAppOpModeFast(packageName, op, mode, userId, uidModeOnly = uidMode)) return 0
    val cmd = buildList {
        add("appops")
        add("set")
        add("--user")
        add(userId.toString())
        if (uidMode) add("--uid")
        add(packageName)
        add(op)
        add(mode)
    }
    return RevDaemonSystemOps.runFixedProcess(cmd, 8).first
}

internal fun RevDaemonImpl.backupSystemPhoneDataImpl(
    category: String,
    outArchivePath: String,
    passphrase: String,
    callback: IRevProgressCallback?
): String {
    enforceCallerAuthorized()
    if (!isActualRootUid() && category != "wifi") {
        return errorJson("ERR_ROOT_REQUIRED", "Backing up $category system data requires root access (uid 0)")
    }
    val resolvedOut = resolveBypassPath(outArchivePath)
    val res = RevDaemonSystemOps.backupSystemPhoneData(category, resolvedOut, passphrase, callback)
    if (isActualRootUid()) {
        RevPosixFs.alignMediaOwnership(File(resolvedOut))
    }
    return res.toString()
}

internal fun RevDaemonImpl.restoreSystemPhoneDataImpl(
    category: String,
    archivePath: String,
    passphrase: String,
    callback: IRevProgressCallback?
): String {
    enforceCallerAuthorized()
    if (!isActualRootUid() && category != "wifi") {
        return errorJson("ERR_ROOT_REQUIRED", "Restoring $category system data requires root access (uid 0)")
    }
    val resolvedIn = resolveBypassPath(archivePath)
    return RevDaemonSystemOps.restoreSystemPhoneData(category, resolvedIn, passphrase, callback).toString()
}

internal fun RevDaemonImpl.backupAdbSubtreeImpl(
    adbSourcePath: String,
    outArchivePath: String,
    passphrase: String,
    callback: IRevProgressCallback?
): String {
    enforceCallerAuthorized()
    if (!isActualRootUid()) return errorJson("ERR_ROOT_REQUIRED", "/data/adb backup requires root access (uid 0)")
    val resolvedOut = resolveBypassPath(outArchivePath)
    val res = RevDaemonSystemOps.backupAdbSubtree(adbSourcePath, resolvedOut, passphrase, callback)
    RevPosixFs.alignMediaOwnership(File(resolvedOut))
    return res.toString()
}

internal fun RevDaemonImpl.restoreAdbSubtreeImpl(
    archivePath: String,
    adbTargetPath: String,
    passphrase: String,
    callback: IRevProgressCallback?
): String {
    enforceCallerAuthorized()
    if (!isActualRootUid()) return errorJson("ERR_ROOT_REQUIRED", "/data/adb restore requires root access (uid 0)")
    val resolvedIn = resolveBypassPath(archivePath)
    return RevDaemonSystemOps.restoreAdbSubtree(resolvedIn, adbTargetPath, passphrase, callback).toString()
}

internal fun RevDaemonImpl.backupArtProfilesImpl(
    packageName: String,
    userId: Int,
    outArchivePath: String,
    passphrase: String
): String {
    enforceCallerAuthorized()
    if (!isActualRootUid()) return errorJson("ERR_ROOT_REQUIRED", "ART profile backup requires root access (uid 0)")
    val resolvedOut = resolveBypassPath(outArchivePath)
    val res = RevDaemonSystemOps.backupArtProfiles(packageName, userId, resolvedOut, passphrase)
    RevPosixFs.alignMediaOwnership(File(resolvedOut))
    return res.toString()
}

internal fun RevDaemonImpl.restoreArtProfilesWithChecksumImpl(
    packageName: String,
    userId: Int,
    targetUid: Int,
    archivePath: String,
    expectedSha256: String,
    passphrase: String
): String {
    enforceCallerAuthorized()
    if (!isActualRootUid()) return errorJson("ERR_ROOT_REQUIRED", "ART profile restore requires root access (uid 0)")
    val resolvedIn = resolveBypassPath(archivePath)
    return RevDaemonSystemOps.restoreArtProfiles(
        packageName = packageName,
        userId = userId,
        targetUid = targetUid,
        archivePath = resolvedIn,
        passphrase = passphrase,
        expectedSha256 = expectedSha256
    ).toString()
}

internal fun RevDaemonImpl.exportSystemWallpapersToDirImpl(userId: Int, destDir: String): String {
    enforceCallerAuthorized()
    if (!isActualRootUid()) {
        return errorJson("ERR_ROOT_REQUIRED", "Reading /data/system/users wallpapers requires root access (uid 0)")
    }
    val resolvedDest = resolveBypassPath(destDir)
    if (!RevSecurityGuards.isAllowedWritePath(resolvedDest)) {
        return errorJson("ERR_PATH_REJECTED", "Invalid wallpaper export directory")
    }
    val callerAppUid = RevDaemonImpl.resolveRevBackupUidFromPackagesList().let { base ->
        if (base > 0) userId.coerceAtLeast(0) * 100_000 + base else -1
    }
    return RevDaemonSystemOps.exportSystemWallpapersToDir(userId, resolvedDest, callerAppUid).toString()
}
