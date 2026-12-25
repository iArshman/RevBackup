package com.revbackup.core.engine.schedule

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import java.util.UUID

import android.content.Context
import android.content.pm.ApplicationInfo
import android.Manifest
import android.content.pm.PackageManager
import android.net.Uri
import androidx.core.content.ContextCompat
import android.os.Build
import com.revbackup.core.api.EngineEnvironment
import com.revbackup.core.api.RevResult
import com.revbackup.core.api.RevScheduleFacade
import com.revbackup.core.api.SchedulePlannerMath
import com.revbackup.core.api.ScheduleTickSummary
import com.revbackup.core.model.*
import com.revbackup.core.phonedata.RevPhoneDataEngine
import com.revbackup.core.privilege.PrivilegeManager
import com.revbackup.core.privilege.SecurityValidators
import com.revbackup.core.system.RevSystemManager
import java.io.File
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Locale
import java.util.TimeZone
import java.util.concurrent.TimeUnit
import com.revbackup.core.engine.common.RevQuickActionsEngine


internal suspend fun RevScheduleRunner.triggerScheduledRestore(
        job: ScheduleJob,
        appTags: Map<String, List<String>>,
        favoritePackages: Set<String>,
        awaitCompletion: Boolean
    ): String {
        val globalPass = store.readGlobalPassphrase()
        when (job.category.lowercase(Locale.US)) {
            "phone_data" -> {
                val backups = phoneDataEngine.listSpecialBackupsLocal()
                val latest = backups.maxByOrNull { it.createdAt }
                    ?: error("ERR_NOT_FOUND: No local phone data backup available to restore for '${job.name}'")
                val cats = RevPhoneDataEngine.normalizeCategories(
                    job.items.ifEmpty { job.specialCategories }.ifEmpty { latest.categories }
                )
                val opid = specialCoordinator.startSpecialRestore(latest.ref, cats, globalPass)
                if (awaitCompletion) tracker.runningJobs[opid]?.join()
                else observeManualScheduleOp(job, opid, "Scheduled phone data restore")
                return "Running scheduled phone data restore (${cats.size} categories)…"
            }
            "wifi" -> {
                val backups = phoneDataEngine.listSpecialBackupsLocal().filter { "wifi" in RevPhoneDataEngine.normalizeCategories(it.categories) }
                val latest = backups.maxByOrNull { it.createdAt }
                    ?: error("ERR_NOT_FOUND: No local Wi-Fi backup available to restore for '${job.name}'")
                val opid = specialCoordinator.startSpecialRestore(latest.ref, listOf("wifi"), globalPass)
                if (awaitCompletion) tracker.runningJobs[opid]?.join()
                else observeManualScheduleOp(job, opid, "Scheduled Wi-Fi restore")
                return "Running scheduled Wi-Fi restore…"
            }
            "wallpapers", "wallpaper" -> {
                val backups = phoneDataEngine.listSpecialBackupsLocal().filter { "wallpaper" in RevPhoneDataEngine.normalizeCategories(it.categories) }
                val latest = backups.maxByOrNull { it.createdAt }
                    ?: error("ERR_NOT_FOUND: No local wallpapers backup available to restore for '${job.name}'")
                val opid = specialCoordinator.startSpecialRestore(latest.ref, listOf("wallpaper"), globalPass)
                if (awaitCompletion) tracker.runningJobs[opid]?.join()
                else observeManualScheduleOp(job, opid, "Scheduled wallpapers restore")
                return "Running scheduled wallpapers restore…"
            }
            "folders", "folder" -> {
                val targetPath = job.folderPath.trim()
                val allPaths = browser.listPathBackups()
                val latest = (if (targetPath.isNotBlank()) allPaths.filter { it.sourcePath == targetPath } else allPaths)
                    .maxByOrNull { it.createdAt }
                    ?: error("ERR_NOT_FOUND: No local folder backup found for '$targetPath'")
                val opid = specialCoordinator.startPathRestore(latest.ref, globalPass)
                if (awaitCompletion) tracker.runningJobs[opid]?.join()
                else observeManualScheduleOp(job, opid, "Scheduled folder restore ($targetPath)")
                return "Running scheduled folder restore for ${latest.sourcePath}…"
            }
            else -> {
                val localBackups = browser.listLocalBackups()
                val targets = RevScheduleRunner.selectTargetBackupsForRestore(localBackups, job, appTags, favoritePackages)
                if (targets.isEmpty()) {
                    return "No local app backups matched '${job.name}'."
                }
                val items = RevScheduleRunner.resolveItems(job.items, isRooted)
                val opid = backupCoordinator.startBatchRestore(
                    backups = targets,
                    items = items,
                    password = globalPass
                )
                if (awaitCompletion) tracker.runningJobs[opid]?.join()
                else observeManualScheduleOp(job, opid, "Scheduled restore '${job.name}'")
                return "Running scheduled restore '${job.name}' for ${targets.size} app(s)…"
            }
        }
    }

internal suspend fun RevScheduleRunner.executeScheduledRestoreSync(
        job: ScheduleJob,
        appTags: Map<String, List<String>>,
        favoritePackages: Set<String>
    ): ScheduledJobOutcome {
        val globalPass = store.readGlobalPassphrase()
        return when (job.category.lowercase(Locale.US)) {
            "phone_data" -> {
                val backups = phoneDataEngine.listSpecialBackupsLocal()
                val latest = backups.maxByOrNull { it.createdAt }
                    ?: return ScheduledJobOutcome(
                        OperationRunStatus.FAILED, 0, 1,
                        "No local phone data backup found", "ERR_NOT_FOUND: No local phone data backup"
                    )
                val cats = RevPhoneDataEngine.normalizeCategories(
                    job.items.ifEmpty { job.specialCategories }.ifEmpty { latest.categories }
                )
                val opid = specialCoordinator.startSpecialRestore(latest.ref, cats, globalPass)
                awaitOpOutcome(opid, "Phone data restore")
            }
            "wifi" -> {
                val backups = phoneDataEngine.listSpecialBackupsLocal().filter { "wifi" in RevPhoneDataEngine.normalizeCategories(it.categories) }
                val latest = backups.maxByOrNull { it.createdAt }
                    ?: return ScheduledJobOutcome(
                        OperationRunStatus.FAILED, 0, 1,
                        "No local Wi-Fi backup found", "ERR_NOT_FOUND: No local Wi-Fi backup"
                    )
                val opid = specialCoordinator.startSpecialRestore(latest.ref, listOf("wifi"), globalPass)
                awaitOpOutcome(opid, "Wi-Fi restore")
            }
            "wallpapers", "wallpaper" -> {
                val backups = phoneDataEngine.listSpecialBackupsLocal().filter { "wallpaper" in RevPhoneDataEngine.normalizeCategories(it.categories) }
                val latest = backups.maxByOrNull { it.createdAt }
                    ?: return ScheduledJobOutcome(
                        OperationRunStatus.FAILED, 0, 1,
                        "No local wallpapers backup found", "ERR_NOT_FOUND: No local wallpapers backup"
                    )
                val opid = specialCoordinator.startSpecialRestore(latest.ref, listOf("wallpaper"), globalPass)
                awaitOpOutcome(opid, "Wallpapers restore")
            }
            "folders", "folder" -> {
                val targetPath = job.folderPath.trim()
                val allPaths = browser.listPathBackups()
                val latest = (if (targetPath.isNotBlank()) allPaths.filter { it.sourcePath == targetPath } else allPaths)
                    .maxByOrNull { it.createdAt }
                    ?: return ScheduledJobOutcome(
                        OperationRunStatus.FAILED, 0, 1,
                        "No local folder backup found for '$targetPath'", "ERR_NOT_FOUND: No local folder backup"
                    )
                val opid = specialCoordinator.startPathRestore(latest.ref, globalPass)
                awaitOpOutcome(opid, "Folder restore ($targetPath)")
            }
            else -> {
                val localBackups = browser.listLocalBackups()
                val targets = RevScheduleRunner.selectTargetBackupsForRestore(localBackups, job, appTags, favoritePackages)
                if (targets.isEmpty()) {
                    return ScheduledJobOutcome(
                        OperationRunStatus.FAILED, 0, 1,
                        "No local app backups matched '${job.name}'", "No matching local app backups"
                    )
                }
                val items = RevScheduleRunner.resolveItems(job.items, isRooted)
                val opid = backupCoordinator.startBatchRestore(
                    backups = targets,
                    items = items,
                    password = globalPass
                )
                awaitOpOutcome(opid, "Scheduled restore '${job.name}'")
            }
        }
    }

internal fun RevScheduleRunner.resolveQuickActionTokens(job: ScheduleJob): List<String> {
        if (job.quickActionIds.isNotEmpty()) {
            return job.quickActionIds.map { it.toString() }
        }
        if (job.configId.isNotBlank()) {
            return job.configId.split(',', ';').map { it.trim() }.filter { it.isNotEmpty() }
        }
        return job.items.filter { tok ->
            RevQuickActionsEngine.resolveAppQuickActionId(tok) != null ||
                tok.trim().uppercase(Locale.US).startsWith("ID_")
        }
    }

internal suspend fun RevScheduleRunner.runScheduledQuickActionsSync(
        job: ScheduleJob,
        actionTokens: List<String>
    ): ScheduledJobOutcome {
        val allowedTypes = job.allowedAppTypes.ifEmpty { setOf(RevQuickActionsEngine.FILTER_USER) }
        val apps = loadAppsForSchedule(job.usersSpec)
        val backups = browser.listLocalBackups()
        var totalOk = 0
        var totalFail = 0
        val summaries = mutableListOf<String>()
        val errors = mutableListOf<String>()

        for (tok in actionTokens) {
            val enableTarget = when (job.mode.lowercase(Locale.US)) {
                "enable" -> true
                "disable" -> false
                else -> null
            }
            val res = RevQuickActionsEngine.executeQuickAction(
                actionKeyOrId = tok,
                allowedTypes = allowedTypes,
                enableTargetState = enableTarget,
                destId = job.destId,
                awaitCompletion = true,
                env = env,
                store = store,
                browser = browser,
                appEngine = appEngine,
                phoneDataEngine = phoneDataEngine,
                backupCoordinator = backupCoordinator,
                specialCoordinator = specialCoordinator,
                tracker = tracker,
                apps = apps,
                backups = backups,
                isRooted = isRooted
            )
            totalOk += res.succeededCount
            totalFail += res.failedCount
            summaries.add(res.summary)
            if (res.errorMessage.isNotBlank()) errors.add(res.errorMessage)
        }

        val overallStatus = when {
            totalFail == 0 -> OperationRunStatus.SUCCESS
            totalOk > 0 -> OperationRunStatus.COMPLETED_WITH_ISSUES
            else -> OperationRunStatus.FAILED
        }
        return ScheduledJobOutcome(
            runStatus = overallStatus,
            succeededCount = totalOk,
            failedCount = totalFail,
            summary = summaries.joinToString("; ").ifBlank { "Quick action completed" },
            errorMessage = errors.joinToString("; ")
        )
    }

internal suspend fun RevScheduleRunner.runQuickActionImpl(
    actionKeyOrId: String,
    allowedAppTypes: Set<String>,
    enableTargetState: Boolean?,
    destId: String
): String {
        val startedAt = System.currentTimeMillis()
        val (apps, backups) = loadAppsProvider(0)
        val localBackups = backups.ifEmpty { browser.listLocalBackups() }
        val res = RevQuickActionsEngine.executeQuickAction(
            actionKeyOrId = actionKeyOrId,
            allowedTypes = allowedAppTypes,
            enableTargetState = enableTargetState,
            destId = destId,
            awaitCompletion = false,
            env = env,
            store = store,
            browser = browser,
            appEngine = appEngine,
            phoneDataEngine = phoneDataEngine,
            backupCoordinator = backupCoordinator,
            specialCoordinator = specialCoordinator,
            tracker = tracker,
            apps = apps,
            backups = localBackups,
            isRooted = isRooted
        )
        if (res.opid.isNotBlank()) {
            tracker.scope.launch {
                val finalOut = awaitOpOutcome(res.opid, "Quick Action ($actionKeyOrId)")
                val dur = System.currentTimeMillis() - startedAt
                val statusStr = when (finalOut.runStatus) {
                    OperationRunStatus.SUCCESS -> "ok"
                    OperationRunStatus.COMPLETED_WITH_ISSUES -> "partial"
                    else -> "failed"
                }
                store.appendScheduleRun(
                    ScheduleRunRecord(
                        id = "qa-${UUID.randomUUID().toString().take(8)}",
                        scheduleId = "quick_action:$actionKeyOrId",
                        scheduleName = "Quick Action ($actionKeyOrId)",
                        timestamp = store.nowIso(),
                        status = statusStr,
                        attempts = 1,
                        succeededCount = finalOut.succeededCount,
                        failedCount = finalOut.failedCount,
                        durationMs = dur,
                        summary = finalOut.summary
                    )
                )
                store.appendAudit("quick-action", actionKeyOrId, statusStr, finalOut.summary, if (finalOut.runStatus == OperationRunStatus.SUCCESS) "ERR_NONE" else "ERR_QUICK_ACTION")
                runCatching { env.foregroundBridge.onScheduleNotice("Quick Action ($actionKeyOrId)", finalOut.summary) }
            }
        } else {
            val dur = System.currentTimeMillis() - startedAt
            val statusStr = when (res.runStatus) {
                OperationRunStatus.SUCCESS -> "ok"
                OperationRunStatus.COMPLETED_WITH_ISSUES -> "partial"
                else -> "failed"
            }
            store.appendScheduleRun(
                ScheduleRunRecord(
                    id = "qa-${UUID.randomUUID().toString().take(8)}",
                    scheduleId = "quick_action:$actionKeyOrId",
                    scheduleName = "Quick Action ($actionKeyOrId)",
                    timestamp = store.nowIso(),
                    status = statusStr,
                    attempts = 1,
                    succeededCount = res.succeededCount,
                    failedCount = res.failedCount,
                    durationMs = dur,
                    summary = res.summary
                )
            )
            store.appendAudit("quick-action", actionKeyOrId, statusStr, res.summary, if (res.runStatus == OperationRunStatus.SUCCESS) "ERR_NONE" else "ERR_QUICK_ACTION")
            runCatching { env.foregroundBridge.onScheduleNotice("Quick Action ($actionKeyOrId)", res.summary) }
            if (res.runStatus == OperationRunStatus.FAILED) {
                error(res.errorMessage.ifBlank { res.summary })
            }
        }
        return res.summary
}

    /**
     * Replaces manifest PACKAGE_ADDED receivers blocked on Android 8+.
     * Diffs installed user package versions and backs up newly installed or updated apps.
     */
internal suspend fun RevScheduleRunner.checkNewInstalledPackages(): Int = runCatching {
        val cfg = store.readConfig()
        val prefs = env.appContext.getSharedPreferences(RevScheduleRunner.PREFS_PKG_SNAPSHOT, Context.MODE_PRIVATE)
        @Suppress("DEPRECATION")
        val installed = env.packageManager.getInstalledPackages(0)
            .filter { pkgInfo ->
                val flags = pkgInfo.applicationInfo?.flags ?: 0
                (flags and ApplicationInfo.FLAG_SYSTEM) == 0 &&
                    pkgInfo.packageName != env.appContext.packageName
            }
        val currentMap = installed.associate { pkgInfo ->
            val vc = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                pkgInfo.longVersionCode
            } else {
                @Suppress("DEPRECATION")
                pkgInfo.versionCode.toLong()
            }
            pkgInfo.packageName to vc
        }
        if (!prefs.getBoolean(RevScheduleRunner.KEY_INITIALIZED, false)) {
            prefs.edit().apply {
                putBoolean(RevScheduleRunner.KEY_INITIALIZED, true)
                currentMap.forEach { (pkg, vc) -> putLong("pkg_$pkg", vc) }
                apply()
            }
            return@runCatching 0
        }
        val changedPkgs = if (cfg.autoBackupOnInstall) {
            currentMap.filter { (pkg, vc) ->
                !cfg.excludedPackages.contains(pkg) &&
                    SecurityValidators.isValidPackageName(pkg) &&
                    (!prefs.contains("pkg_$pkg") || prefs.getLong("pkg_$pkg", -1L) != vc)
            }.keys.toList()
        } else emptyList()

        var backedUpCount = 0
        val succeededChangedPkgs = mutableSetOf<String>()
        if (changedPkgs.isNotEmpty()) {
            val (apps, _) = loadAppsProvider(0)
            val targetApps = apps.filter { it.packageName in changedPkgs && it.isInstalled }
            val (privilege, backend) = PrivilegeManager.resolveProviderAndBackend(env.appContext)
            val codec = CompressionCodec.fromApiKey(cfg.compression)
            for (app in targetApps) {
                val configuredKeys = cfg.appItems[app.packageName].orEmpty()
                val items = RevScheduleRunner.resolveItems(configuredKeys, isRooted)
                val req = BackupRequest(
                    packageName = app.packageName,
                    compression = codec,
                    items = items,
                    encryptData = cfg.encryptDataDefault,
                    verify = cfg.verifyByDefault,
                    manual = false,
                    multipleBackupStrategy = cfg.multipleBackupStrategy,
                    perPartSizeLimits = cfg.perPartSizeLimits,
                    includeMagiskDenyList = cfg.includeMagiskDenyList
                )
                if (backend != null) {
                    val opid = backupCoordinator.startAppBackup(app, req)
                    val out = awaitOpOutcome(opid, app.label)
                    if (out.runStatus != OperationRunStatus.FAILED) {
                        backedUpCount++
                        succeededChangedPkgs.add(app.packageName)
                    }
                } else {
                    val res = appEngine.backupAppApk(
                        app = app,
                        request = req,
                        sealMetadata = true,
                        skipExternalParts = false,
                        privilegeProvider = privilege,
                        finalizeCommit = true
                    ) { _, _, _ -> }
                    if (res.isSuccess && res.getOrNull()?.runStatus != OperationRunStatus.FAILED) {
                        backedUpCount++
                        succeededChangedPkgs.add(app.packageName)
                    }
                }
            }
            val failedAuto = targetApps.size - backedUpCount
            store.appendAudit(
                op = "auto-backup-install",
                target = "${targetApps.size} app(s)",
                status = when {
                    failedAuto == 0 -> "ok"
                    backedUpCount > 0 -> "partial"
                    else -> "error"
                },
                detail = "Auto-backed up $backedUpCount/${targetApps.size} updated/new apps (${changedPkgs.take(5).joinToString(", ")})",
                code = if (failedAuto == 0) "ERR_NONE" else "ERR_PARTIAL"
            )
        }
        val changedSet = changedPkgs.toSet()
        val prevSnapshot = currentMap.keys.mapNotNull { pkg ->
            if (prefs.contains("pkg_$pkg")) pkg to prefs.getLong("pkg_$pkg", -1L) else null
        }.toMap()
        prefs.edit().apply {
            clear()
            putBoolean(RevScheduleRunner.KEY_INITIALIZED, true)
            currentMap.forEach { (pkg, vc) ->
                if (pkg !in changedSet || pkg in succeededChangedPkgs) {
                    putLong("pkg_$pkg", vc)
                } else {
                    prevSnapshot[pkg]?.let { oldVc -> putLong("pkg_$pkg", oldVc) }
                }
            }
            apply()
        }
        backedUpCount
    }.getOrDefault(0)
