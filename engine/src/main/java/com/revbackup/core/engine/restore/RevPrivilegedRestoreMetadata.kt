package com.revbackup.core.engine.restore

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
import com.revbackup.core.engine.common.RevPrivilegedAppEngine
import com.revbackup.core.engine.common.StageTimer


internal suspend fun RevPrivilegedAppEngine.restorePostInstallMetadataImpl(
    pkg: String,
    userId: Int,
    backend: com.revbackup.core.privilege.DaemonBackend,
    cfg: AppEngineConfig,
    manifest: JSONObject,
    systemManager: RevSystemManager?,
    wantedKeys: Set<String>,
    unavailableIds: Set<String>,
    spoofInstaller: Boolean,
    originalInstaller: String,
    includeSsaid: Boolean,
    includeNetpolicy: Boolean,
    deepSpoof: Boolean,
    asSystem: Boolean,
    includeMagiskDenyList: Boolean,
    savedEnabledState: Int,
    currentUid: Int,
    timer: StageTimer,
    extraSummary: MutableList<String>,
    partOutcomes: MutableList<PartOutcome>,
    timingSpans: LinkedHashMap<String, Long>
) {
    if ("permissions" in wantedKeys && "permissions" !in unavailableIds) {
        val t0 = System.currentTimeMillis()
        runCatching {
            val permMode = cfg.runtimePermissionsRestoreMode.lowercase()
            var appliedOkCount = 0
            val permFailures = mutableListOf<String>()

            if (cfg.testPdras) {
                store.logTask(
                    level = "DEBUG",
                    category = "pdra",
                    tag = "PermissionsHelper",
                    message = "$pkg: PDRA restore check: permMode=$permMode, restoreSpecialData=${cfg.restoreSpecialDataDefault}, backend=${backend.name}",
                    detail = "wantedKeys=${wantedKeys.joinToString(",")}"
                )
            }

            val grantBatch = mutableListOf<String>()
            val revokeBatch = mutableListOf<String>()
            if (permMode != "none") {
                val pi = runCatching {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                        context.packageManager.getPackageInfo(
                            pkg,
                            PackageManager.PackageInfoFlags.of(PackageManager.GET_PERMISSIONS.toLong())
                        )
                    } else {
                        @Suppress("DEPRECATION")
                        context.packageManager.getPackageInfo(pkg, PackageManager.GET_PERMISSIONS)
                    }
                }.getOrNull()

                val declaredPerms = pi?.requestedPermissions.orEmpty().toSet()
                val currentlyGranted = mutableSetOf<String>()
                val declaredRuntimePerms = mutableSetOf<String>()
                val changeablePerms = mutableSetOf<String>()
                if (pi != null) {
                    val reqNames = pi.requestedPermissions.orEmpty()
                    val reqFlags = pi.requestedPermissionsFlags ?: IntArray(0)
                    for (idx in reqNames.indices) {
                        val pName = reqNames[idx]
                        if (idx < reqFlags.size && (reqFlags[idx] and PackageInfo.REQUESTED_PERMISSION_GRANTED) != 0) {
                            currentlyGranted.add(pName)
                        }
                        val pInfo = runCatching { context.packageManager.getPermissionInfo(pName, 0) }.getOrNull()
                        if (pInfo != null) {
                            val isRuntime = (pInfo.protectionLevel and PermissionInfo.PROTECTION_MASK_BASE) == PermissionInfo.PROTECTION_DANGEROUS
                            val isDev = (pInfo.protectionLevel and PermissionInfo.PROTECTION_FLAG_DEVELOPMENT) != 0
                            if (isRuntime) declaredRuntimePerms.add(pName)
                            if (isRuntime || isDev) changeablePerms.add(pName)
                        }
                    }
                }

                val backedUpGranted = linkedSetOf<String>()
                val permsArr = manifest.optJSONArray("granted_permissions")
                if (permsArr != null) {
                    for (idx in 0 until permsArr.length()) {
                        permsArr.optString(idx)?.takeIf { it.isNotBlank() }?.let(backedUpGranted::add)
                    }
                }
                val backedUpDenied = linkedSetOf<String>()
                val deniedArr = manifest.optJSONArray("denied_permissions")
                if (deniedArr != null) {
                    for (idx in 0 until deniedArr.length()) {
                        deniedArr.optString(idx)?.takeIf { it.isNotBlank() }?.let(backedUpDenied::add)
                    }
                }

                val toGrant = linkedSetOf<String>().apply {
                    addAll(backedUpGranted)
                    if (permMode == "all") addAll(declaredRuntimePerms)
                }
                val toRevoke = linkedSetOf<String>().apply {
                    if (permMode != "all") {
                        addAll(backedUpDenied.filter { it in declaredRuntimePerms })
                        if (permsArr != null && deniedArr == null) {
                            addAll(declaredRuntimePerms - backedUpGranted)
                        }
                    }
                }

                for (perm in toGrant) {
                    if (declaredPerms.isNotEmpty() && perm !in declaredPerms) continue
                    if (perm in currentlyGranted && userId == 0) {
                        // Already granted in target user — skip redundant IPC
                        continue
                    }
                    grantBatch.add(perm)
                }
                for (perm in toRevoke) {
                    if (userId == 0 && perm !in currentlyGranted) {
                        // Already denied in target user — skip redundant IPC
                        continue
                    }
                    revokeBatch.add(perm)
                }
            }

            val pkgOpsBatch = mutableListOf<String>()
            val uidOpsBatch = mutableListOf<String>()
            if (cfg.restoreSpecialDataDefault) {
                val opsArr = manifest.optJSONArray("appops")
                if (opsArr != null) {
                    for (idx in 0 until opsArr.length()) {
                        val item = opsArr.optJSONObject(idx) ?: continue
                        val op = item.optString("op").trim()
                        val mode = item.optString("mode").trim()
                        if (op.isNotEmpty() && mode.isNotEmpty()) pkgOpsBatch.add("$op=$mode")
                    }
                }
                val uidOpsArr = manifest.optJSONArray("appops_uid")
                if (uidOpsArr != null) {
                    for (idx in 0 until uidOpsArr.length()) {
                        val item = uidOpsArr.optJSONObject(idx) ?: continue
                        val op = item.optString("op").trim()
                        val mode = item.optString("mode").trim()
                        if (op.isNotEmpty() && mode.isNotEmpty()) uidOpsBatch.add("$op=$mode")
                    }
                }
            }

            if (grantBatch.isNotEmpty() || revokeBatch.isNotEmpty() || pkgOpsBatch.isNotEmpty() || uidOpsBatch.isNotEmpty()) {
                val batchRes = RevDaemonClient.applyPermissionsAndAppOpsBatch(
                    context = context,
                    backend = backend,
                    packageName = pkg,
                    userId = userId,
                    grantPerms = grantBatch,
                    revokePerms = revokeBatch,
                    pkgOps = pkgOpsBatch,
                    uidOps = uidOpsBatch
                )
                if (batchRes.optBoolean("ok", false)) {
                    var grantedCount = batchRes.optInt("granted", 0)
                    var revokedCount = batchRes.optInt("revoked", 0)
                    val restoredOps = batchRes.optInt("opsApplied", 0)
                    val failArr = batchRes.optJSONArray("failures")
                    if (failArr != null) {
                        for (idx in 0 until failArr.length()) {
                            val entry = failArr.optString(idx)
                            if (entry.startsWith("grant ") && userId == 0) {
                                val perm = entry.removePrefix("grant ").trim()
                                if (context.packageManager.checkPermission(perm, pkg) == PackageManager.PERMISSION_GRANTED) {
                                    grantedCount++
                                    continue
                                }
                            } else if (entry.startsWith("revoke ") && userId == 0) {
                                val perm = entry.removePrefix("revoke ").trim()
                                if (context.packageManager.checkPermission(perm, pkg) == PackageManager.PERMISSION_DENIED) {
                                    revokedCount++
                                    continue
                                }
                            }
                            if (entry.isNotBlank()) permFailures.add(entry)
                        }
                    }
                    appliedOkCount += grantedCount + revokedCount + restoredOps
                    if (grantedCount > 0) extraSummary.add("$grantedCount permissions granted")
                    if (revokedCount > 0) extraSummary.add("$revokedCount permissions revoked")
                    if (restoredOps > 0) extraSummary.add("$restoredOps appops")
                    val permLines = ArrayList<String>()
                    batchRes.optJSONArray("permResults")?.let { arr ->
                        for (idx in 0 until arr.length()) {
                            val item = arr.optJSONObject(idx) ?: continue
                            val p = item.optString("perm")
                            val st = item.optString("status", if (item.optBoolean("ok")) "Granted" else "Denied")
                            if (p.isNotBlank()) permLines.add("Permission restored: $p = $st")
                        }
                    }
                    batchRes.optJSONArray("appOpResults")?.let { arr ->
                        for (idx in 0 until arr.length()) {
                            val item = arr.optJSONObject(idx) ?: continue
                            val op = item.optString("op")
                            val mode = item.optString("mode")
                            val ok = item.optBoolean("ok")
                            if (op.isNotBlank()) permLines.add("AppOp restored: $op = $mode (${if (ok) item.optString("via", "ok") else "failed"})")
                        }
                    }
                    val detailText = buildString {
                        if (permLines.isNotEmpty()) append(permLines.joinToString("\n"))
                        if (permFailures.isNotEmpty()) {
                            if (isNotEmpty()) append("\n")
                            append("failures=${permFailures.joinToString(", ")}")
                        }
                    }
                    store.logTask(
                        level = if (permFailures.isEmpty()) "INFO" else "WARN",
                        category = "perms",
                        tag = "PermissionsHelper",
                        message = "$pkg: Restored permissions/appops (user $userId): granted=$grantedCount, revoked=$revokedCount, appops=$restoredOps",
                        detail = detailText
                    )
                } else {
                    permFailures.add(batchRes.optString("message", "Batch permission/AppOp IPC failed"))
                }
            }

            if (cfg.restoreSpecialDataDefault) {
                val extrasReq = JSONObject()
                    .put("packageName", pkg)
                    .put("userId", userId)
                var hasExtras = false
                if (manifest.has("battery_whitelist")) {
                    extrasReq.put("batteryWhitelist", manifest.optBoolean("battery_whitelist", false))
                    hasExtras = true
                }
                if (manifest.has("notification_allowed")) {
                    extrasReq.put("notificationAllowed", manifest.optBoolean("notification_allowed", true))
                    hasExtras = true
                }
                val xmlBlock = manifest.optString("notification_policy_xml", "")
                if (xmlBlock.isNotBlank()) {
                    extrasReq.put("notificationPolicyXml", xmlBlock)
                    hasExtras = true
                }
                if (backend == com.revbackup.core.privilege.DaemonBackend.SHIZUKU) {
                    val bubbles = manifest.optInt("notification_bubbles", -1)
                    if (bubbles in 0..2) {
                        extrasReq.put("notificationBubbles", bubbles)
                        hasExtras = true
                    }
                }
                val savedLocales = manifest.optString("app_locales", "")
                if (savedLocales.isNotBlank()) {
                    extrasReq.put("appLocales", savedLocales)
                    hasExtras = true
                }
                val accArr = manifest.optJSONArray("accessibility_services")
                val nlArr = manifest.optJSONArray("notification_listeners")
                if (accArr != null && accArr.length() > 0) {
                    extrasReq.put("accessibilityServices", accArr)
                    hasExtras = true
                }
                if (nlArr != null && nlArr.length() > 0) {
                    extrasReq.put("notificationListeners", nlArr)
                    hasExtras = true
                }
                if (android.os.Build.VERSION.SDK_INT >= 33 &&
                    ((accArr != null && accArr.length() > 0) || (nlArr != null && nlArr.length() > 0))
                ) {
                    extrasReq.put("allowRestrictedSettings", true)
                    hasExtras = true
                }
                if (hasExtras) {
                    val extrasRes = runCatching {
                        RevDaemonClient.applyPostRestoreExtrasBatch(context, backend, extrasReq)
                    }.getOrNull()
                    if (extrasRes != null && extrasRes.optBoolean("ok", false)) {
                        val r = extrasRes.optJSONObject("results") ?: JSONObject()
                        appliedOkCount += extrasRes.optInt("appliedCount", 0)
                        if (r.optBoolean("batteryWhitelist", false) && extrasReq.optBoolean("batteryWhitelist", false)) {
                            extraSummary.add("battery whitelist")
                        }
                        if (r.optBoolean("notificationAllowed", false)) extraSummary.add("notification policy")
                        if (r.optBoolean("notificationPolicyXml", false)) extraSummary.add("notification channels")
                        if (r.optBoolean("notificationBubbles", false)) extraSummary.add("notification bubbles")
                        if (r.optBoolean("appLocales", false)) extraSummary.add("app language")
                        if (r.optBoolean("accessibilityServices", false)) extraSummary.add("accessibility")
                        if (r.optBoolean("notificationListeners", false)) extraSummary.add("notification listener")
                        extrasRes.optJSONArray("failures")?.let { fArr ->
                            for (idx in 0 until fArr.length()) {
                                val entry = fArr.optString(idx)
                                if (entry.isNotBlank()) permFailures.add(entry)
                            }
                        }
                    } else {
                        if (manifest.has("battery_whitelist")) {
                            val whitelisted = manifest.optBoolean("battery_whitelist", false)
                            if (systemManager?.restoreBatteryWhitelist(pkg, whitelisted, backend) == true) {
                                appliedOkCount++
                                if (whitelisted) extraSummary.add("battery whitelist")
                            } else permFailures.add("battery_whitelist")
                        }
                        if (manifest.has("notification_allowed")) {
                            val allowed = manifest.optBoolean("notification_allowed", true)
                            if (systemManager?.restoreNotificationPolicy(pkg, allowed, backend) == true) {
                                appliedOkCount++
                                extraSummary.add("notification policy")
                            } else permFailures.add("notification_policy")
                        }
                        if (xmlBlock.isNotBlank()) {
                            if (systemManager?.restoreNotificationPolicyXml(pkg, xmlBlock, backend) == true) {
                                appliedOkCount++
                                extraSummary.add("notification channels")
                            } else if (backend == com.revbackup.core.privilege.DaemonBackend.ROOT) permFailures.add("notification_channels_xml")
                        }
                        if (savedLocales.isNotBlank()) {
                            if (systemManager?.restoreAppLocales(pkg, userId, savedLocales, backend) == true) {
                                appliedOkCount++
                                extraSummary.add("app language")
                            } else permFailures.add("app_locales")
                        }
                        if (accArr != null && accArr.length() > 0) {
                            val entries = (0 until accArr.length()).map { accArr.getString(it) }
                            if (systemManager?.restorePackageComponentSetting("enabled_accessibility_services", entries, backend) == true) {
                                appliedOkCount++
                                extraSummary.add("accessibility")
                            } else permFailures.add("accessibility_services")
                        }
                        if (nlArr != null && nlArr.length() > 0) {
                            val entries = (0 until nlArr.length()).map { nlArr.getString(it) }
                            if (systemManager?.restorePackageComponentSetting("enabled_notification_listeners", entries, backend) == true) {
                                appliedOkCount++
                                extraSummary.add("notification listener")
                            } else permFailures.add("notification_listeners")
                        }
                    }
                }
            }

            val dt = System.currentTimeMillis() - t0
            timingSpans["permissions"] = dt
            timer.record("perms_appops", dt)
            if (permFailures.isEmpty()) {
                partOutcomes.add(PartOutcome("permissions", "Permissions", PartOutcomeStatus.SUCCESS, durationMs = dt))
            } else {
                val failDetail = "$appliedOkCount applied, ${permFailures.size} failed (${permFailures.take(3).joinToString(", ")})"
                partOutcomes.add(
                    PartOutcome(
                        partId = "permissions",
                        label = "Permissions",
                        status = PartOutcomeStatus.FAILED,
                        durationMs = dt,
                        errorCode = "ERR_PERMISSIONS_PARTIAL",
                        errorMessage = failDetail
                    )
                )
            }
        }.onFailure { err ->
            if (err is CancellationException) throw err
            val dt = System.currentTimeMillis() - t0
            partOutcomes.add(PartOutcome("permissions", "Permissions", PartOutcomeStatus.FAILED, durationMs = dt, errorCode = "ERR_PERMISSIONS", errorMessage = err.message ?: "Permissions restore failed"))
        }
    }
    if (deepSpoof && backend == com.revbackup.core.privilege.DaemonBackend.ROOT) {
        val t0 = System.currentTimeMillis()
        runCatching {
            val desiredInstaller = if (spoofInstaller) "com.android.vending" else originalInstaller.ifBlank { "com.android.vending" }
            val preMismatch = com.revbackup.core.daemon.InstallSourceVerifier.verifyInstalledSource(
                context.packageManager,
                pkg,
                desiredInstaller
            )
            if (preMismatch != null) {
                val res = RevDaemonClient.setInstallSource(context, backend, pkg, desiredInstaller)
                if (!res.optBoolean("ok", false)) {
                    error(res.optString("message", "Failed to set install source to $desiredInstaller"))
                }
                val postMismatch = com.revbackup.core.daemon.InstallSourceVerifier.verifyInstalledSource(
                    context.packageManager,
                    pkg,
                    desiredInstaller
                )
                if (postMismatch != null) {
                    store.logTask("AppRestoreTask", "$pkg: $postMismatch", level = "WARN", category = "restore")
                }
            }
            extraSummary.add("install-source")
        }.onSuccess {
            val dt = System.currentTimeMillis() - t0
            partOutcomes.add(PartOutcome("install_source", "Install Source", PartOutcomeStatus.SUCCESS, durationMs = dt))
        }.onFailure { err ->
            if (err is CancellationException) throw err
            val dt = System.currentTimeMillis() - t0
            partOutcomes.add(PartOutcome("install_source", "Install Source", PartOutcomeStatus.FAILED, durationMs = dt, errorCode = "ERR_INSTALL_SOURCE", errorMessage = err.message ?: "Install source failed"))
        }
    }
    if (includeSsaid && backend == com.revbackup.core.privilege.DaemonBackend.ROOT && "ssaid" !in unavailableIds) {
        val t0 = System.currentTimeMillis()
        runCatching {
            val ssaidVal = manifest.optString("ssaid", "")
            val dt = System.currentTimeMillis() - t0
            if (ssaidVal.isBlank()) {
                partOutcomes.add(PartOutcome("ssaid", "SSAID", PartOutcomeStatus.SKIPPED, durationMs = dt, errorMessage = "No SSAID in backup"))
            } else if (systemManager?.restorePackageSsaid(pkg, userId, ssaidVal) == true) {
                extraSummary.add("SSAID (reboot required)")
                partOutcomes.add(
                    PartOutcome(
                        partId = "ssaid",
                        label = "SSAID",
                        status = PartOutcomeStatus.SUCCESS,
                        durationMs = System.currentTimeMillis() - t0,
                        errorMessage = "Reboot required for SSAID change to take effect"
                    )
                )
            } else {
                partOutcomes.add(
                    PartOutcome(
                        partId = "ssaid",
                        label = "SSAID",
                        status = PartOutcomeStatus.FAILED,
                        durationMs = System.currentTimeMillis() - t0,
                        errorCode = "ERR_SSAID",
                        errorMessage = "Failed to write SSAID entry"
                    )
                )
            }
        }.onFailure { err ->
            if (err is CancellationException) throw err
            partOutcomes.add(PartOutcome("ssaid", "SSAID", PartOutcomeStatus.FAILED, durationMs = System.currentTimeMillis() - t0, errorCode = "ERR_SSAID", errorMessage = err.message ?: "SSAID failed"))
        }
    }
    if (includeNetpolicy && backend == com.revbackup.core.privilege.DaemonBackend.ROOT && "netpolicy" !in unavailableIds) {
        val t0 = System.currentTimeMillis()
        runCatching {
            val np = manifest.optJSONObject("netpolicy")
            if (np == null) {
                partOutcomes.add(PartOutcome("netpolicy", "Network Policy", PartOutcomeStatus.SKIPPED, durationMs = System.currentTimeMillis() - t0, errorMessage = "No network policy in backup"))
            } else if (currentUid <= 0) {
                partOutcomes.add(PartOutcome("netpolicy", "Network Policy", PartOutcomeStatus.FAILED, durationMs = System.currentTimeMillis() - t0, errorCode = "ERR_UID_NOT_FOUND", errorMessage = "Cannot resolve UID for network policy"))
            } else if (systemManager?.restoreNetpolicy(currentUid, np) == true) {
                extraSummary.add("netpolicy")
                partOutcomes.add(PartOutcome("netpolicy", "Network Policy", PartOutcomeStatus.SUCCESS, durationMs = System.currentTimeMillis() - t0))
            } else {
                partOutcomes.add(PartOutcome("netpolicy", "Network Policy", PartOutcomeStatus.FAILED, durationMs = System.currentTimeMillis() - t0, errorCode = "ERR_NETPOLICY", errorMessage = "Failed to apply network policy"))
            }
        }.onFailure { err ->
            if (err is CancellationException) throw err
            partOutcomes.add(PartOutcome("netpolicy", "Network Policy", PartOutcomeStatus.FAILED, durationMs = System.currentTimeMillis() - t0, errorCode = "ERR_NETPOLICY", errorMessage = err.message ?: "Netpolicy failed"))
        }
    }
    if ((includeMagiskDenyList || cfg.includeMagiskDenyList) && backend == com.revbackup.core.privilege.DaemonBackend.ROOT && systemManager != null) {
        val t0 = System.currentTimeMillis()
        runCatching {
            val denyArr = manifest.optJSONArray("magisk_denylist")
            if (denyArr != null && denyArr.length() > 0) {
                val entries = (0 until denyArr.length()).mapNotNull { denyArr.optString(it).takeIf(String::isNotBlank) }
                val restoredDeny = systemManager.restoreMagiskDenyList(pkg, entries)
                if (restoredDeny > 0) {
                    extraSummary.add("Magisk DenyList ($restoredDeny)")
                    partOutcomes.add(PartOutcome("magisk_denylist", "Magisk DenyList", PartOutcomeStatus.SUCCESS, durationMs = System.currentTimeMillis() - t0))
                }
            }
        }.onFailure { err ->
            if (err is CancellationException) throw err
            partOutcomes.add(PartOutcome("magisk_denylist", "Magisk DenyList", PartOutcomeStatus.FAILED, durationMs = System.currentTimeMillis() - t0, errorCode = "ERR_MAGISK_DENYLIST", errorMessage = err.message ?: "Magisk DenyList restore failed"))
        }
    }
    if (asSystem && backend == com.revbackup.core.privilege.DaemonBackend.ROOT && systemManager != null) {
        val t0 = System.currentTimeMillis()
        runCatching {
            systemManager.mountInstalledApp(pkg, privApp = false)
            extraSummary.add("sysmount")
            partOutcomes.add(PartOutcome("sysmount", "System Mount", PartOutcomeStatus.SUCCESS, durationMs = System.currentTimeMillis() - t0))
        }.onFailure { err ->
            if (err is CancellationException) throw err
            partOutcomes.add(PartOutcome("sysmount", "System Mount", PartOutcomeStatus.FAILED, durationMs = System.currentTimeMillis() - t0, errorCode = "ERR_SYSMOUNT", errorMessage = err.message ?: "SysMount failed"))
        }
    }
    if (savedEnabledState == 3) {
        if (RevDaemonClient.setPackageEnabledState(context, backend, pkg, userId, 3)) {
            extraSummary.add("disabled state")
        }
    }

}
