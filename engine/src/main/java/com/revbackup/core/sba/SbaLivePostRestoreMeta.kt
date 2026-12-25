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


internal suspend fun SbaLiveEngine.applyPostRestoreMetadataNonCancellable(
        store: RevVaultStore,
        meta: LocalMetadata,
        pkg: String,
        targetUserId: Int,
        backend: com.revbackup.core.privilege.DaemonBackend,
        isDaemonRoot: Boolean,
        wantedKeys: Set<String>,
        targetInstaller: String,
        includeSsaid: Boolean,
        cfg: AppEngineConfig,
        partOutcomes: MutableList<PartOutcome>
    ) {
        val context = store.context
        val sysMgr = RevSystemManager(context, store)

        if (targetInstaller.isNotBlank() && RevSecurityGuards.isValidPackageName(targetInstaller)) {
            val res = runCatching { RevDaemonClient.setInstallSource(context, backend, pkg, targetInstaller) }.getOrNull()
            val ok = res?.optBoolean("ok", false) == true
            logRestoreItem(store, if (ok) "INFO" else "WARN", pkg, "Set installer source ($targetInstaller): $ok")
        }

        if ("permissions" in wantedKeys) {
            val t0 = System.currentTimeMillis()
            val permMode = cfg.runtimePermissionsRestoreMode.lowercase()
            val (grants, revokes) = when (permMode) {
                "none" -> emptyList<String>() to emptyList()
                "all" -> {
                    val allRequested = collectRuntimePermissions(context, pkg).map { it.id }
                        .ifEmpty { meta.permissions.map { it.id } }
                    allRequested to emptyList()
                }
                else -> {
                    meta.permissions.filter { it.granted }.map { it.id } to
                        meta.permissions.filter { !it.granted }.map { it.id }
                }
            }
            val pkgOpsSpecs = if (cfg.restoreSpecialDataDefault) meta.appOps.map { "${it.op}=${it.mode}" } else emptyList()
            val uidOpsSpecs = if (cfg.restoreSpecialDataDefault) meta.uidAppOps.map { "${it.op}=${it.mode}" } else emptyList()
            var anyPermError = false

            if (grants.isNotEmpty() || revokes.isNotEmpty() || pkgOpsSpecs.isNotEmpty() || uidOpsSpecs.isNotEmpty()) {
                val batchRes = runCatching {
                    RevDaemonClient.applyPermissionsAndAppOpsBatch(
                        context = context,
                        backend = backend,
                        packageName = pkg,
                        userId = targetUserId,
                        grantPerms = grants,
                        revokePerms = revokes,
                        pkgOps = pkgOpsSpecs,
                        uidOps = uidOpsSpecs
                    )
                }.getOrNull()
                val grantedCount = batchRes?.optInt("granted", 0) ?: 0
                val appOpsApplied = batchRes?.optInt("opsApplied", batchRes.optInt("appOpsApplied", 0)) ?: 0
                batchRes?.optJSONArray("permResults")?.let { arr ->
                    for (idx in 0 until arr.length()) {
                        val item = arr.optJSONObject(idx) ?: continue
                        val p = item.optString("perm")
                        val st = item.optString("status", if (item.optBoolean("ok")) "Granted" else "Denied")
                        if (p.isNotBlank()) {
                            logRestoreItem(store, if (item.optBoolean("ok")) "INFO" else "WARN", pkg, "Permission restored: $p = $st")
                        }
                    }
                }
                batchRes?.optJSONArray("appOpResults")?.let { arr ->
                    for (idx in 0 until arr.length()) {
                        val item = arr.optJSONObject(idx) ?: continue
                        val op = item.optString("op")
                        val mode = item.optString("mode")
                        val ok = item.optBoolean("ok")
                        if (op.isNotBlank()) {
                            logRestoreItem(store, if (ok) "INFO" else "WARN", pkg, "AppOp restored: $op = $mode (${if (ok) item.optString("via", "ok") else "failed"})")
                        }
                    }
                }
                logRestoreItem(
                    store,
                    "INFO",
                    pkg,
                    "Restored runtime permissions (mode=$permMode, granted=$grantedCount/${grants.size}) and AppOps (special=${cfg.restoreSpecialDataDefault}, applied=$appOpsApplied/${pkgOpsSpecs.size + uidOpsSpecs.size})"
                )
            }

            if (cfg.restoreSpecialDataDefault) {
                val extrasReq = JSONObject()
                    .put("packageName", pkg)
                    .put("userId", targetUserId)
                var hasExtras = false
                if (meta.batteryWhitelisted) {
                    extrasReq.put("batteryWhitelist", true)
                    hasExtras = true
                }
                if (meta.notificationAllowed != null) {
                    extrasReq.put("notificationAllowed", meta.notificationAllowed)
                    hasExtras = true
                }
                if (isDaemonRoot && meta.notificationPolicyXml.isNotBlank()) {
                    extrasReq.put("notificationPolicyXml", meta.notificationPolicyXml)
                    hasExtras = true
                }
                if (meta.accessibilityComponents.isNotEmpty()) {
                    extrasReq.put("accessibilityServices", JSONArray(meta.accessibilityComponents))
                    hasExtras = true
                }
                if (meta.notificationAccessComponents.isNotEmpty()) {
                    extrasReq.put("notificationListeners", JSONArray(meta.notificationAccessComponents))
                    hasExtras = true
                }
                if (hasExtras) {
                    val extrasRes = runCatching {
                        RevDaemonClient.applyPostRestoreExtrasBatch(context, backend, extrasReq)
                    }.getOrNull()
                    if (extrasRes != null && extrasRes.optBoolean("ok", false)) {
                        val r = extrasRes.optJSONObject("results") ?: JSONObject()
                        if (meta.batteryWhitelisted) {
                            val bwOk = r.optBoolean("batteryWhitelist", false)
                            logRestoreItem(store, if (bwOk) "INFO" else "WARN", pkg, "Restored battery optimization whitelist: $bwOk")
                        }
                        if (meta.notificationAllowed != null) {
                            val npOk = r.optBoolean("notificationAllowed", false)
                            logRestoreItem(store, if (npOk) "INFO" else "WARN", pkg, "Restored notification allowance (${meta.notificationAllowed}): $npOk")
                        }
                        if (isDaemonRoot && meta.notificationPolicyXml.isNotBlank()) {
                            val chOk = r.optBoolean("notificationPolicyXml", false)
                            logRestoreItem(store, if (chOk) "INFO" else "WARN", pkg, "Restored notification channels XML: $chOk")
                            if (!chOk) anyPermError = true
                        }
                        if (meta.accessibilityComponents.isNotEmpty()) {
                            val accOk = r.optBoolean("accessibilityServices", false)
                            logRestoreItem(store, if (accOk) "INFO" else "WARN", pkg, "Restored accessibility services (${meta.accessibilityComponents.size}): $accOk")
                            if (!accOk) anyPermError = true
                        }
                        if (meta.notificationAccessComponents.isNotEmpty()) {
                            val nlOk = r.optBoolean("notificationListeners", false)
                            logRestoreItem(store, if (nlOk) "INFO" else "WARN", pkg, "Restored notification listeners (${meta.notificationAccessComponents.size}): $nlOk")
                            if (!nlOk) anyPermError = true
                        }
                    } else {
                        if (meta.batteryWhitelisted) {
                            val bwOk = runCatching { sysMgr.restoreBatteryWhitelist(pkg, true, backend) }.getOrDefault(false)
                            logRestoreItem(store, if (bwOk) "INFO" else "WARN", pkg, "Restored battery optimization whitelist: $bwOk")
                        }
                        val notifAllowed = meta.notificationAllowed
                        if (notifAllowed != null) {
                            val npOk = runCatching { sysMgr.restoreNotificationPolicy(pkg, notifAllowed, backend) }.getOrDefault(false)
                            logRestoreItem(store, if (npOk) "INFO" else "WARN", pkg, "Restored notification allowance ($notifAllowed): $npOk")
                        }
                        if (isDaemonRoot && meta.notificationPolicyXml.isNotBlank()) {
                            val chOk = runCatching { RevDaemonClient.writeNotificationPolicyPackage(context, backend, pkg, meta.notificationPolicyXml) }.getOrDefault(false)
                            logRestoreItem(store, if (chOk) "INFO" else "WARN", pkg, "Restored notification channels XML: $chOk")
                            if (!chOk) anyPermError = true
                        }
                        if (meta.accessibilityComponents.isNotEmpty()) {
                            val accOk = runCatching {
                                sysMgr.restorePackageComponentSetting("enabled_accessibility_services", meta.accessibilityComponents, backend)
                            }.getOrDefault(false)
                            logRestoreItem(store, if (accOk) "INFO" else "WARN", pkg, "Restored accessibility services (${meta.accessibilityComponents.size}): $accOk")
                            if (!accOk) anyPermError = true
                        }
                        if (meta.notificationAccessComponents.isNotEmpty()) {
                            val nlOk = runCatching {
                                sysMgr.restorePackageComponentSetting("enabled_notification_listeners", meta.notificationAccessComponents, backend)
                            }.getOrDefault(false)
                            logRestoreItem(store, if (nlOk) "INFO" else "WARN", pkg, "Restored notification listeners (${meta.notificationAccessComponents.size}): $nlOk")
                            if (!nlOk) anyPermError = true
                        }
                    }
                }
            }

            partOutcomes.add(
                PartOutcome(
                    partId = "permissions",
                    label = "Permissions",
                    status = if (anyPermError) PartOutcomeStatus.SKIPPED else PartOutcomeStatus.SUCCESS,
                    durationMs = System.currentTimeMillis() - t0,
                    errorCode = if (anyPermError) "ERR_PERMISSIONS_PARTIAL" else "",
                    errorMessage = if (anyPermError) "Some system component settings could not be restored" else ""
                )
            )
        }

        if ((includeSsaid || "ssaid" in wantedKeys) && meta.ssaid.isNotBlank()) {
            val t0 = System.currentTimeMillis()
            if (!isDaemonRoot) {
                logRestoreItem(store, "WARN", pkg, "Skipped SSAID restore: Root is required")
                partOutcomes.add(
                    PartOutcome("ssaid", "SSAID", PartOutcomeStatus.SKIPPED, durationMs = System.currentTimeMillis() - t0, errorCode = "ERR_ROOT_REQUIRED", errorMessage = "SSAID restore requires Root")
                )
            } else {
                val ssaidOk = runCatching {
                    RevDaemonClient.writePackageSsaid(context, backend, pkg, targetUserId, meta.ssaid)
                }.getOrDefault(false)
                if (!ssaidOk) {
                    logRestoreItem(store, "ERROR", pkg, "SSAID: ERR_SSAID: Failed to write SSAID")
                } else {
                    logRestoreItem(store, "INFO", pkg, "Restored SSAID: true")
                }
                partOutcomes.add(
                    PartOutcome(
                        partId = "ssaid",
                        label = "SSAID",
                        status = if (ssaidOk) PartOutcomeStatus.SUCCESS else PartOutcomeStatus.FAILED,
                        durationMs = System.currentTimeMillis() - t0,
                        errorCode = if (ssaidOk) "" else "ERR_SSAID",
                        errorMessage = if (ssaidOk) "" else "Failed to write SSAID"
                    )
                )
            }
        }

        if (meta.appEnabledState == 3) {
            val disOk = runCatching { RevDaemonClient.setPackageEnabledState(context, backend, pkg, targetUserId, 3) }.getOrDefault(false)
            logRestoreItem(store, if (disOk) "INFO" else "WARN", pkg, "Restored disabled package state: $disOk")
        }
    }
