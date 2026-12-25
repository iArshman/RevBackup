package com.revbackup.core.engine.backup

import com.revbackup.core.api.RevFormatters

import android.content.Context
import android.os.Build
import android.os.PowerManager
import com.revbackup.core.model.AppEntry
import com.revbackup.core.model.BackupHealthIssue
import com.revbackup.core.model.BackupHealthReport
import com.revbackup.core.model.BackupRecord
import com.revbackup.core.model.DestinationConfig
import com.revbackup.core.model.EnvironmentOverview
import com.revbackup.core.model.HealthSeverity
import com.revbackup.core.model.ShizukuStatus
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import com.revbackup.core.installer.LocalPackageInstaller
import java.io.File
import com.revbackup.core.engine.common.DataSyncFgsRuntimeLedger
import com.revbackup.core.engine.vault.RevVaultStore

/**
 * Backup Health Scanner:
 * Performs a 1-tap diagnostic across permissions, battery optimization, access mode,
 * unbacked/outdated user apps, archive integrity, and cloud readiness.
 */
object BackupHealthScanner {

    suspend fun scan(
        context: Context,
        overview: EnvironmentOverview,
        shizukuStatus: ShizukuStatus,
        apps: List<AppEntry>,
        backups: List<BackupRecord>,
        destinations: List<DestinationConfig>,
        installer: LocalPackageInstaller,
        store: RevVaultStore,
        inspector: RevAppInspectorEngine
    ): BackupHealthReport = withContext(Dispatchers.IO) {
        val issues = mutableListOf<BackupHealthIssue>()
        var score = 100

        // 1. Install permission check
        if (!installer.canInstallPackages()) {
            score -= 15
            issues.add(
                BackupHealthIssue(
                    id = "install_perm",
                    title = "Install permission disabled",
                    detail = "Allow 'Install unknown apps' so RevBackup can restore & install APK bundles seamlessly.",
                    severity = HealthSeverity.WARNING,
                    actionLabel = "Allow",
                    actionKey = "open_install_settings"
                )
            )
        } else {
            issues.add(
                BackupHealthIssue(
                    id = "install_perm_ok",
                    title = "APK restore permission granted",
                    detail = "PackageInstaller can restore apps and split bundles.",
                    severity = HealthSeverity.OK
                )
            )
        }

        // 2. Battery optimization check (crucial for scheduled background backups)
        val pm = context.getSystemService(Context.POWER_SERVICE) as PowerManager
        val ignoringBattery = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            pm.isIgnoringBatteryOptimizations(context.packageName)
        } else true
        if (!ignoringBattery) {
            score -= 10
            issues.add(
                BackupHealthIssue(
                    id = "battery_opt",
                    title = "Battery optimization active",
                    detail = "Scheduled nightly backups may be delayed by Android Doze unless RevBackup is exempted.",
                    severity = HealthSeverity.WARNING,
                    actionLabel = "Optimize",
                    actionKey = "open_battery_settings"
                )
            )
        }

        // 3. Access mode check (Root / Shizuku / Standard)
        when {
            overview.isRooted -> {
                issues.add(
                    BackupHealthIssue(
                        id = "access_mode_root",
                        title = "${overview.rootBackend.displayName} active",
                        detail = "Full app + private /data/data + silent restore enabled.",
                        severity = HealthSeverity.OK
                    )
                )
            }
            shizukuStatus.running && shizukuStatus.permissionGranted -> {
                issues.add(
                    BackupHealthIssue(
                        id = "access_mode_shizuku",
                        title = "Shizuku (${shizukuStatus.privilegeMode}) connected",
                        detail = "Elevated binder channel active (API v${shizukuStatus.apiVersion}).",
                        severity = HealthSeverity.OK
                    )
                )
            }
            shizukuStatus.running && !shizukuStatus.permissionGranted -> {
                score -= 5
                issues.add(
                    BackupHealthIssue(
                        id = "shizuku_perm",
                        title = "Shizuku running — permission needed",
                        detail = "Grant Shizuku authorization to unlock elevated device features without root.",
                        severity = HealthSeverity.WARNING,
                        actionLabel = "Authorize",
                        actionKey = "request_shizuku"
                    )
                )
            }
            else -> {
                issues.add(
                    BackupHealthIssue(
                        id = "access_mode_standard",
                        title = "Standard Mode (No Root)",
                        detail = "Backing up APKs, shared media, contacts, messages, call logs, and folders.",
                        severity = HealthSeverity.OK
                    )
                )
            }
        }

        // 4. Local vault integrity verification (SHA-256 check across all local backups)
        val (okCnt, badCnt, errMsgs) = inspector.verifyAllLocalBackups { _, _, _ -> }
        val verified = okCnt
        val corrupted = badCnt
        if (badCnt > 0) {
            score -= 25
            issues.add(
                BackupHealthIssue(
                    id = "corrupt_archives",
                    title = "$badCnt corrupted snapshot(s) found",
                    detail = errMsgs.take(2).joinToString(" · ").ifBlank { "Checksum verification failed." },
                    severity = HealthSeverity.CRITICAL
                )
            )
        } else if (okCnt > 0) {
            issues.add(
                BackupHealthIssue(
                    id = "archives_ok",
                    title = "$okCnt backup(s) SHA-256 verified",
                    detail = "Every local snapshot archive matches its manifest checksum.",
                    severity = HealthSeverity.OK
                )
            )
        }

        // 5. Coverage summary: informational only (users intentionally choose which apps to back up)
        val userApps = apps.filter { !it.isSystem && it.isInstalled && !it.excluded }
        val backedUpCount = userApps.count { it.backupCount > 0 }
        val missingCount = userApps.size - backedUpCount
        val latestCodeByPkg = backups.groupBy { it.packageName }
            .mapValues { (_, list) -> list.maxByOrNull { it.createdAt }?.versionCode ?: -1L }
        val updatedCount = userApps.count { app ->
            val savedCode = latestCodeByPkg[app.packageName] ?: -1L
            savedCode > 0L && app.versionCode > savedCode
        }
        if (userApps.isNotEmpty()) {
            val title = when {
                backedUpCount == userApps.size && updatedCount == 0 -> "All ${userApps.size} user apps backed up"
                updatedCount > 0 -> "$backedUpCount backed up · $updatedCount updated"
                backedUpCount > 0 -> "$backedUpCount of ${userApps.size} user apps backed up"
                else -> "No user apps backed up yet"
            }
            val detail = when {
                updatedCount > 0 -> "$updatedCount backed-up app(s) have a newer installed version."
                missingCount > 0 -> "$missingCount installed user app(s) are not backed up."
                else -> "Every installed user app has an up-to-date backup."
            }
            issues.add(
                BackupHealthIssue(
                    id = "app_coverage_info",
                    title = title,
                    detail = detail,
                    severity = HealthSeverity.OK,
                    actionLabel = if (updatedCount > 0) "Back up updated" else "",
                    actionKey = if (updatedCount > 0) "backup_updated" else ""
                )
            )
        }

        // 6. Storage space & vault accessibility check
        val vaultDir = store.backupsRoot
        if (!vaultDir.exists() || !vaultDir.canRead()) {
            score -= 20
            issues.add(
                BackupHealthIssue(
                    id = "vault_inaccessible",
                    title = "Backup folder unavailable",
                    detail = "RevBackup cannot read ${vaultDir.absolutePath}. Re-grant All Files Access or choose a readable backup folder.",
                    severity = HealthSeverity.CRITICAL,
                    actionLabel = "Fix Folder",
                    actionKey = "open_storage_location"
                )
            )
        }
        if (overview.freeStorageBytes in 1L..(500L * 1024 * 1024)) {
            score -= 15
            issues.add(
                BackupHealthIssue(
                    id = "low_storage",
                    title = "Low free storage (${RevFormatters.formatBytes(overview.freeStorageBytes)})",
                    detail = "Move your backup vault or prune older snapshots to avoid failed backups.",
                    severity = HealthSeverity.CRITICAL,
                    actionLabel = "Locations",
                    actionKey = "open_storage_location"
                )
            )
        }

        // 7. Incomplete PC / USB copy & orphaned backup folder detection
        val incompleteDirs = detectIncompleteBackupFolders(store)
        if (incompleteDirs.isNotEmpty()) {
            score -= 12
            val preview = incompleteDirs.take(3).joinToString(", ")
            issues.add(
                BackupHealthIssue(
                    id = "incomplete_copy",
                    title = "${incompleteDirs.size} incomplete backup folder(s) detected",
                    detail = "Possible interrupted PC/USB copy or missing manifest/archive files ($preview). Re-copy the entire RevBackup folder or remove broken snapshots.",
                    severity = HealthSeverity.WARNING,
                    actionLabel = "Guided Fix",
                    actionKey = "open_guided_fix"
                )
            )
        }

        // 8. Android 15+ 6-hour dataSync FGS quota check
        val fgsQuota = DataSyncFgsRuntimeLedger(store.stateDir).computeQuotaStatus()
        if (fgsQuota.exhausted || fgsQuota.nearLimit) {
            score -= if (fgsQuota.exhausted) 12 else 5
            val minsLeft = (fgsQuota.remainingMs / 60_000L).coerceAtLeast(0L)
            issues.add(
                BackupHealthIssue(
                    id = "fgs_quota",
                    title = if (fgsQuota.exhausted) "Background 6h FGS quota reached" else "Background FGS quota low (${minsLeft}m left)",
                    detail = "Android limits dataSync foreground services to 6 hours per 24h. Pause heavy scheduled batches or review RevLogger.",
                    severity = if (fgsQuota.exhausted) HealthSeverity.CRITICAL else HealthSeverity.WARNING,
                    actionLabel = "Logs",
                    actionKey = "open_activity_log"
                )
            )
        }

        // 9. Cloud offsite redundancy check (informational)
        val hasCloud = destinations.any { it.id != "local" }
        if (!hasCloud) {
            issues.add(
                BackupHealthIssue(
                    id = "local_vault_ok",
                    title = "Local vault mode active",
                    detail = "${backups.size} local snapshot(s) stored at ${vaultDir.absolutePath}.",
                    severity = HealthSeverity.OK
                )
            )
        } else {
            issues.add(
                BackupHealthIssue(
                    id = "cloud_ok",
                    title = "Offsite sync configured",
                    detail = "${destinations.count { it.id != "local" }} remote destination(s) ready.",
                    severity = HealthSeverity.OK
                )
            )
        }

        BackupHealthReport(
            scannedAt = store.nowIso(),
            score = score.coerceIn(0, 100),
            verifiedSnapshots = verified,
            corruptedSnapshots = corrupted,
            missingAppsCount = missingCount,
            updatedAppsCount = updatedCount,
            issues = issues
        )
    }

    fun detectIncompleteBackupFolders(store: RevVaultStore): List<String> {
        val incomplete = mutableListOf<String>()
        val roots = store.allBackupRoots().flatMap { store.unifiedStore.withUserRoots(it) }
            .filter { it.exists() && it.isDirectory }
        val v3KindDirs = setOf("apps", "folders")
        val v3FlatKindDirs = setOf(
            "adb",
            "messages", "call_logs", "contacts", "calendar",
            "wallpapers", "wallpaper", "wifi", "bluetooth",
            "rcs", "dns", "settings", "system_settings",
            "bundle", "special"
        )
        val ignoredTopDirs = setOf("saved_apks", "exports", "cloud_stage", "revbackup_apk")
        val nowMs = System.currentTimeMillis()

        fun inspectSnapshotDir(snap: File, labelPath: String) {
            val pendingMarker = File(snap, ".pending_backup")
            if (pendingMarker.exists()) {
                val ageMs = nowMs - maxOf(snap.lastModified(), pendingMarker.lastModified())
                if (ageMs >= 2L * 3600_000L) {
                    incomplete.add(labelPath)
                }
                return
            }
            val mfFile = File(snap, "manifest.json")
            val sbaMetaFile = File(snap, com.revbackup.core.sba.SbaLayoutManager.METADATA_FILE_NAME)
            val hasAnyManifest = com.revbackup.core.crypto.RevSealedMetadata.isEncryptedMetadataFile(mfFile) ||
                com.revbackup.core.crypto.RevSealedMetadata.isEncryptedMetadataFile(sbaMetaFile)
            val hasArchiveFile = snap.listFiles()?.any { f ->
                f.isFile && f.length() > 0L &&
                    f.name != "manifest.json" &&
                    f.name != com.revbackup.core.sba.SbaLayoutManager.METADATA_FILE_NAME && (
                    f.name.endsWith(".apk") ||
                        f.name.endsWith(".zip") ||
                        f.name.endsWith(".tar") ||
                        f.name.endsWith(".zst") ||
                        f.name.endsWith(".lz4") ||
                        f.name.endsWith(".gz") ||
                        f.name.endsWith(".rvb2") ||
                        f.name.endsWith(".app") ||
                        f.name.endsWith(".dat") ||
                        f.name.endsWith(".extdat") ||
                        f.name.endsWith(".exp") ||
                        f.name.endsWith(".med") ||
                        f.name.endsWith(".splits") ||
                        f.name.endsWith(".libs") ||
                        f.name.endsWith(".extra")
                    )
            } == true
            val hasMirrorOrSnapshotPayload = File(snap, "mirror_data").isDirectory ||
                File(snap, "mirror_tree").isDirectory ||
                snap.name == "mirror_latest" ||
                runCatching {
                    store.unifiedStore.inspectBackupWithStoredKeys(snap)?.parts?.any { p ->
                        (p.snapshotRepo.isNotBlank() && File(p.snapshotRepo).isDirectory) ||
                            (p.mirrorDir.isNotBlank() && File(p.mirrorDir).isDirectory)
                    } == true
                }.getOrDefault(false)
            if (!hasAnyManifest || (!hasArchiveFile && !hasMirrorOrSnapshotPayload)) {
                incomplete.add(labelPath)
            }
        }

        for (root in roots) {
            val topDirs = root.listFiles()?.filter {
                it.isDirectory && !it.name.startsWith("_") && !it.name.startsWith(".") && it.name !in ignoredTopDirs
            }.orEmpty()
            for (top in topDirs) {
                when (top.name) {
                    in v3KindDirs -> {
                        val scopeDirs = top.listFiles()?.filter { it.isDirectory && !it.name.startsWith(".") }.orEmpty()
                        for (scope in scopeDirs) {
                            val snaps = scope.listFiles()?.filter { it.isDirectory && !it.name.startsWith(".") }.orEmpty()
                            for (snap in snaps) {
                                inspectSnapshotDir(snap, "${top.name}/${scope.name}/${snap.name}")
                            }
                        }
                    }
                    in v3FlatKindDirs -> {
                        val snaps = top.listFiles()?.filter { it.isDirectory && !it.name.startsWith(".") }.orEmpty()
                        for (snap in snaps) {
                            inspectSnapshotDir(snap, "${top.name}/${snap.name}")
                        }
                    }
                    else -> Unit
                }
            }
        }
        return incomplete.distinct()
    }

    fun buildShareableReport(report: BackupHealthReport, vaultPath: String = ""): String = buildString {
        val criticals = report.issues.count { it.severity == HealthSeverity.CRITICAL }
        val warnings = report.issues.count { it.severity == HealthSeverity.WARNING }
        val statusLabel = when {
            criticals > 0 -> "Action required ($criticals critical, $warnings warning)"
            warnings > 0 -> "Needs attention ($warnings warning)"
            else -> "All backups healthy"
        }
        appendLine("=== RevBackup Health Report ===")
        appendLine("Scanned: ${report.scannedAt}")
        appendLine("Status: $statusLabel")
        if (vaultPath.isNotBlank()) appendLine("Vault: $vaultPath")
        appendLine("Verified: ${report.verifiedSnapshots} | Corrupted: ${report.corruptedSnapshots}")
        appendLine("Unbacked User Apps: ${report.missingAppsCount} | Outdated: ${report.updatedAppsCount}")
        appendLine("Device: ${Build.MANUFACTURER} ${Build.MODEL} (Android ${Build.VERSION.RELEASE}, API ${Build.VERSION.SDK_INT})")
        appendLine("------------------------------------")
        report.issues.forEach { issue ->
            appendLine("[${issue.severity.name}] ${issue.title}")
            appendLine("  ${issue.detail}")
        }
    }
}

