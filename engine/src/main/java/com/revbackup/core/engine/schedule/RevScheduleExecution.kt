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
import com.revbackup.core.engine.common.DataSyncFgsRuntimeLedger


internal suspend fun RevScheduleRunner.runScheduleNowImpl(
    job: ScheduleJob,
    appTags: Map<String, List<String>>
): String {
            val cfg = store.readConfig()
            val effectiveTags = appTags.ifEmpty { env.readHostPrefs().appTags }
            if (job.action.equals("restore", ignoreCase = true)) {
                return triggerScheduledRestore(job, effectiveTags, cfg.favoritePackages, awaitCompletion = false)
            }
            when (job.category.lowercase(Locale.US)) {
                "phone_data" -> {
                    val rawCats = job.items.ifEmpty { job.specialCategories }
                        .ifEmpty { listOf("messages", "contacts", "call_logs", "calendar", "wallpaper") }
                    val cats = RevPhoneDataEngine.normalizeCategories(rawCats)
                    val pass = if (cfg.encryptDataDefault) store.readGlobalPassphrase() else ""
                    val opid = specialCoordinator.startSpecialBackup(cats, pass, job.destId)
                    observeManualScheduleOp(job, opid, "Phone data backup") {
                        if (job.keepCount > 0) phoneDataEngine.pruneSpecialBackups(job.keepCount)
                    }
                    return "Running phone data backup (${cats.size} categories)…"
                }
                "wifi" -> {
                    val daemonBackend = runCatching { PrivilegeManager.resolveDaemonBackend(env.appContext) }.getOrNull()
                    if (!isRooted && daemonBackend == null) return "Wi-Fi backup requires Root or Shizuku access."
                    val pass = if (cfg.encryptDataDefault) store.readGlobalPassphrase() else ""
                    val opid = specialCoordinator.startSpecialBackup(listOf("wifi"), pass, job.destId)
                    observeManualScheduleOp(job, opid, "Scheduled Wi-Fi backup") {
                        if (job.keepCount > 0) phoneDataEngine.pruneSpecialBackups(job.keepCount)
                    }
                    return "Running Wi-Fi networks backup…"
                }
                "wallpapers", "wallpaper" -> {
                    val pass = if (cfg.encryptDataDefault) store.readGlobalPassphrase() else ""
                    val opid = specialCoordinator.startSpecialBackup(listOf("wallpaper"), pass, job.destId)
                    observeManualScheduleOp(job, opid, "Scheduled wallpapers backup") {
                        if (job.keepCount > 0) phoneDataEngine.pruneSpecialBackups(job.keepCount)
                    }
                    return "Running wallpapers backup…"
                }
                "folders", "folder" -> {
                    val path = job.folderPath.trim()
                    if (path.isBlank()) return "No folder configured on '${job.name}'."
                    val hostPrefs = runCatching { env.readHostPrefs() }.getOrDefault(com.revbackup.core.api.PhoneDataEnginePrefs())
                    val pass = if (cfg.foldersEncrypt && hostPrefs.foldersEncrypt) store.readGlobalPassphrase() else ""
                    val opid = if (path.startsWith("content://")) {
                        specialCoordinator.startSafPathBackup(Uri.parse(path), pass, job.destId)
                    } else {
                        val folderId = com.revbackup.core.store.UnifiedManifestCodec.computeFolderId(path)
                        val usesIncremental = store.unifiedStore.listFolderUnifiedBackups(folderId)
                            .any { it.folderMeta?.engine == "revcore-incremental" }
                        specialCoordinator.startPathBackup(
                            sourcePath = path,
                            compression = cfg.folderCompression,
                            password = pass,
                            destId = job.destId,
                            mode = if (usesIncremental) "incremental" else "full"
                        )
                    }
                    observeManualScheduleOp(job, opid, "Scheduled folder backup ($path)") {
                        if (job.keepCount > 0) {
                            browser.prunePathBackups(path, job.keepCount)
                        }
                    }
                    return "Running folder backup for $path…"
                }
                "app_config" -> {
                    val labelCfg = cfg.appLabelConfigs.firstOrNull { it.id == job.configId }
                        ?: cfg.appLabelConfigs.firstOrNull { it.labelName.equals(job.tagFilter, ignoreCase = true) }
                        ?: return "App Config '${job.configId.ifBlank { job.name }}' not found."
                    val apps = loadAppsForSchedule(job.usersSpec)
                    val targets = RevScheduleRunner.selectAppsForLabelConfig(apps, labelCfg, effectiveTags, cfg.favoritePackages)
                    if (targets.isEmpty()) return "No installed apps matched config '${labelCfg.name}'."
                    val opid = backupCoordinator.startBatchBackup(
                        apps = targets,
                        template = RevScheduleRunner.buildRequestFromLabelConfig(labelCfg, job.destId, cfg)
                    )
                    observeManualScheduleOp(job, opid, "App Config '${labelCfg.name}'") { op ->
                        if (labelCfg.maxBackups > 0) {
                            val cleanPkgs = op?.partResults
                                ?.filter { it.status == PartOutcomeStatus.SUCCESS }
                                ?.map { it.partId }
                                ?.toSet()
                                .orEmpty()
                            targets.filter { it.packageName in cleanPkgs }.forEach {
                                appEngine.prunePackageBackups(it.packageName, labelCfg.maxBackups)
                            }
                        }
                    }
                    return "Running config '${labelCfg.name}' for ${targets.size} app(s)…"
                }
                "quick_action", "quick_actions", "apps_quick_actions" -> {
                    val actionTokens = resolveQuickActionTokens(job)
                    if (actionTokens.isEmpty()) return "No quick action configured on '${job.name}'."
                    val startedAt = System.currentTimeMillis()
                    tracker.scope.launch {
                        val outcome = runScheduledQuickActionsSync(job, actionTokens)
                        recordCompletedScheduleRun(
                            job = job,
                            outcome = outcome,
                            durationMs = System.currentTimeMillis() - startedAt,
                            attempts = 1,
                            allowRetryScheduling = false
                        )
                    }
                    return "Running quick action(s) (${actionTokens.joinToString(", ")})…"
                }
            }
            val apps = loadAppsForSchedule(job.usersSpec)
            val targets = RevScheduleRunner.selectTargetApps(apps, job, effectiveTags, cfg.favoritePackages)
            if (targets.isEmpty()) return "No installed apps matched '${job.name}'."
            val (_, backend) = PrivilegeManager.resolveProviderAndBackend(env.appContext)
            val items = RevScheduleRunner.resolveItems(job.items, isRooted)
            val mode = if (backend != null) {
                BackupMode.entries.firstOrNull { it.apiKey.equals(job.mode, ignoreCase = true) } ?: BackupMode.FULL
            } else {
                BackupMode.FULL
            }
            val codec = CompressionCodec.fromApiKey(cfg.compression)
            val opid = backupCoordinator.startBatchBackup(
                apps = targets,
                template = BackupRequest(
                    packageName = "",
                    mode = mode,
                    compression = codec,
                    items = items,
                    destId = job.destId,
                    encryptData = cfg.encryptDataDefault,
                    verify = cfg.verifyByDefault,
                    manual = false,
                    multipleBackupStrategy = cfg.multipleBackupStrategy,
                    perPartSizeLimits = cfg.perPartSizeLimits,
                    includeMagiskDenyList = cfg.includeMagiskDenyList
                )
            )
            observeManualScheduleOp(job, opid, "Scheduled backup '${job.name}'") { op ->
                if (job.keepCount > 0) {
                    val cleanPkgs = op?.partResults
                        ?.filter { it.status == PartOutcomeStatus.SUCCESS }
                        ?.map { it.partId }
                        ?.toSet()
                        .orEmpty()
                    targets.filter { it.packageName in cleanPkgs }.forEach {
                        appEngine.prunePackageBackups(it.packageName, job.keepCount)
                    }
                }
            }
            return "Running '${job.name}' for ${targets.size} app(s)…"
}

internal suspend fun RevScheduleRunner.runScheduledTickImpl(
    isCharging: Boolean,
    isOnWifi: Boolean,
    batteryPercent: Int,
    trigger: String,
    tempTenthsC: Int
): ScheduleTickSummary {
        val autoBackedUp = checkNewInstalledPackages()
        val enabled = store.readSchedules().filter {
            it.enabled && (it.action.equals("backup", ignoreCase = true) || it.action.equals("restore", ignoreCase = true))
        }.sortedBy { it.sortOrder }
        if (trigger == "manual") {
            if (enabled.isEmpty()) {
                return ScheduleTickSummary(0, 0, 0, autoBackedUp, "No active schedule found. Turn on a schedule first.")
            }
            val msg = runScheduleNow(enabled.first()).getOrNull() ?: "Triggered schedule"
            return ScheduleTickSummary(1, 1, 0, autoBackedUp, msg)
        }

        val cfg = store.readConfig()
        val nowCal = Calendar.getInstance()
        val nowMs = nowCal.timeInMillis
        val dayOfWeek = nowCal.get(Calendar.DAY_OF_WEEK) - 1
        var ran = 0
        var skipped = 0

        for (job in enabled) {
            val retryDue = SchedulePlannerMath.isRetryDue(job, nowMs)
            val dayMatches = job.days.isEmpty() || job.days.contains(dayOfWeek)
            if (!retryDue && (!dayMatches || !RevScheduleRunner.isScheduleDue(job, nowCal))) continue

            val normCat = job.category.lowercase(Locale.US)
            val normSpecialItems = RevPhoneDataEngine.normalizeCategories(
                job.items.ifEmpty { job.specialCategories }
                    .ifEmpty {
                        if (normCat == "phone_data") listOf("messages", "contacts", "call_logs", "calendar", "wallpaper")
                        else emptyList()
                    }
            )
            val daemonBackend = runCatching { PrivilegeManager.resolveDaemonBackend(env.appContext) }.getOrNull()
            val batteryBlock = SchedulePlannerMath.evaluateBatteryBlock(job, isCharging, batteryPercent)
            val fgsQuotaExhausted = Build.VERSION.SDK_INT >= 35 &&
                !cfg.extendScheduleDataSyncTimeout &&
                runCatching { DataSyncFgsRuntimeLedger(env.stateDir).computeQuotaStatus(nowMs).exhausted }.getOrDefault(false)
            val missingPermMsg = if (normCat == "phone_data") checkMissingPhoneDataPermission(normSpecialItems) else null

            val blockPair: Pair<String, String>? = when {
                fgsQuotaExhausted ->
                    SchedulePlannerMath.BLOCK_FGS_QUOTA to "Android 6h/24h dataSync foreground quota exhausted"
                cfg.thermalThrottle && tempTenthsC >= 440 ->
                    SchedulePlannerMath.BLOCK_HOT_DEVICE to "Device temperature ${tempTenthsC / 10.0}°C exceeds safe backup threshold"
                job.requireWifi && !isOnWifi ->
                    SchedulePlannerMath.BLOCK_NO_WIFI to "Waiting for Wi-Fi connection"
                batteryBlock != null -> batteryBlock
                (normCat == "wifi" || (normCat == "phone_data" && "wifi" in normSpecialItems)) && !isRooted && daemonBackend == null ->
                    SchedulePlannerMath.BLOCK_WIFI_PRIVILEGED to "Wi-Fi backup requires Root or Shizuku access"
                missingPermMsg != null ->
                    SchedulePlannerMath.BLOCK_MISSING_PERMISSIONS to missingPermMsg
                else -> null
            }
            if (blockPair != null) {
                val (blockCode, detail) = blockPair
                val nextAt = SchedulePlannerMath.nextTriggerTimeMillis(job, nowMs) ?: 0L
                store.saveSchedule(
                    job.copy(
                        lastRunStatus = "blocked",
                        lastBlockReason = blockCode,
                        nextRunAtMs = nextAt
                    )
                )
                syncHostAlarmState()
                runCatching {
                    store.indexRepository.recordScheduleNotice(
                        scheduleId = job.id,
                        title = job.name,
                        status = "blocked",
                        blockReason = blockCode,
                        detail = detail
                    )
                }
                runCatching {
                    env.foregroundBridge.onScheduleNotice(
                        "Schedule paused: ${job.name}",
                        detail
                    )
                }
                store.appendAudit("scheduler-gated", job.name, "skipped", "Deferred ($blockCode: $detail)", "ERR_GATED")
                skipped++
                continue
            }

            val startedAt = System.currentTimeMillis()
            val attempts = 1
            val outcome = try {
                executeScheduledJobSync(job)
            } catch (ce: CancellationException) {
                throw ce
            } catch (err: Throwable) {
                ScheduledJobOutcome(
                    runStatus = OperationRunStatus.FAILED,
                    succeededCount = 0,
                    failedCount = 1,
                    summary = err.message ?: "Scheduled run failed",
                    errorMessage = err.message ?: "Scheduled run failed"
                )
            }
            val durationMs = System.currentTimeMillis() - startedAt
            val ok = recordCompletedScheduleRun(job, outcome, durationMs, attempts, allowRetryScheduling = true)
            if (ok) ran++ else skipped++
        }
        return ScheduleTickSummary(
            evaluatedCount = enabled.size,
            ranCount = ran,
            skippedCount = skipped,
            autoBackedUpNewApps = autoBackedUp,
            message = "Evaluated ${enabled.size} schedule(s): $ran ran, $skipped deferred, $autoBackedUp auto-backed-up"
        )
}

internal suspend fun RevScheduleRunner.executeScheduledJobSync(job: ScheduleJob): ScheduledJobOutcome {
        val cfg = store.readConfig()
        val prefs = env.readHostPrefs()
        if (job.action.equals("restore", ignoreCase = true)) {
            return executeScheduledRestoreSync(job, prefs.appTags, cfg.favoritePackages)
        }
        val uploadTarget = cloudCoordinator.resolveUploadDestination(job.destId, autoCloudUpload = false, autoCloudWifiOnly = true)

        when (job.category.lowercase(Locale.US)) {
            "phone_data" -> {
                val rawCats = job.items.ifEmpty { job.specialCategories }
                    .ifEmpty { listOf("messages", "contacts", "call_logs", "calendar", "wallpaper") }
                val cats = RevPhoneDataEngine.normalizeCategories(rawCats)
                val categoryGroups = buildList {
                    val msgGroup = cats.filter { it == "messages" || it == "rcs" }
                    if (msgGroup.isNotEmpty()) add(msgGroup)
                    cats.filterNot { it == "messages" || it == "rcs" }.forEach { cat -> add(listOf(cat)) }
                }.ifEmpty { listOf(cats) }
                if ("messages" in cats && !prefs.suppressIncompleteMessagesReminder) {
                    val hasSmsPerm = ContextCompat.checkSelfPermission(
                        env.appContext,
                        Manifest.permission.READ_SMS
                    ) == PackageManager.PERMISSION_GRANTED
                    if (!hasSmsPerm) {
                        env.foregroundBridge.onIncompleteMessagesReminder(
                            "Scheduled messages backup incomplete",
                            "Grant SMS permission in RevBackup so scheduled jobs can back up messages."
                        )
                    }
                    // Encrypted RCS (`android:read_restricted_messages` on Android 17+) reminder is
                    // already emitted accurately inside phoneDataEngine.backupSpecialLocal via isRestrictedMessagesReadable().
                }
                val succeededCategories = mutableListOf<String>()
                val issues = mutableListOf<String>()
                var okParts = 0
                var failParts = 0
                var anyPartial = false
                var anySuccess = false
                var anyCloudFailure = false

                for (groupCats in categoryGroups) {
                    val shouldEncrypt = when {
                        groupCats.all { it == "messages" || it == "rcs" } -> prefs.messagesEncrypt
                        groupCats == listOf("call_logs") -> prefs.callLogsEncrypt
                        else -> cfg.encryptDataDefault
                    }
                    val pass = if (shouldEncrypt) store.readGlobalPassphrase() else ""
                    val res = phoneDataEngine.backupSpecialLocal(
                        categories = groupCats,
                        passphrase = pass,
                        includeMms = cfg.messagesIncludeMms && prefs.messagesIncludeMms,
                        messagesMaxCount = cfg.messagesMaxCount.takeIf { it > 0 } ?: prefs.messagesMaxCount,
                        portableJson = cfg.messagesPortableJson && prefs.messagesPortableJson,
                        callLogsMaxCount = cfg.callLogsMaxCount.takeIf { it > 0 } ?: prefs.callLogsMaxCount,
                        callLogsIncludeBlocked = cfg.callLogsIncludeBlocked && prefs.callLogsIncludeBlocked,
                        systemManager = systemManager,
                        isRooted = isRooted,
                        onProgress = { _, _, _ -> }
                    )
                    res.fold(
                        onSuccess = { rec ->
                            anySuccess = true
                            succeededCategories.addAll(rec.categories)
                            if (rec.runStatus == OperationRunStatus.COMPLETED_WITH_ISSUES) anyPartial = true
                            if (rec.runStatus == OperationRunStatus.FAILED) failParts++
                            if (uploadTarget != null && rec.runStatus != OperationRunStatus.FAILED) {
                                val catSubdir = File(rec.ref).parentFile?.name?.ifBlank { "_special" } ?: "_special"
                                val upRes = cloudCoordinator.uploadDirToDestination(uploadTarget.first, uploadTarget.second, catSubdir, File(rec.ref))
                                if (upRes.isFailure) {
                                    anyCloudFailure = true
                                    failParts++
                                    issues.add("Cloud upload failed: ${upRes.exceptionOrNull()?.message ?: "unknown error"}")
                                }
                            }
                            if (rec.runStatus == OperationRunStatus.SUCCESS) {
                                phoneDataEngine.applyPhoneDataRetention(
                                    categoriesBackedUp = rec.categories,
                                    messagesMaxBackups = cfg.messagesMaxBackups.takeIf { it > 0 } ?: prefs.messagesMaxBackups,
                                    callLogsMaxBackups = cfg.callLogsMaxBackups.takeIf { it > 0 } ?: prefs.callLogsMaxBackups
                                )
                            }
                            okParts += rec.partResults.count { it.status == PartOutcomeStatus.SUCCESS }
                                .let { if (it > 0) it else rec.categories.size }
                            val groupFailed = rec.partResults.count { it.status == PartOutcomeStatus.FAILED }
                            if (groupFailed > 0) failParts += groupFailed
                            rec.partResults
                                .firstOrNull { it.status == PartOutcomeStatus.FAILED || (it.status == PartOutcomeStatus.SKIPPED && it.errorMessage.isNotBlank()) }
                                ?.errorMessage?.takeIf { it.isNotBlank() }?.let { issues.add(it) }
                        },
                        onFailure = { err ->
                            if (err is CancellationException) throw err
                            failParts++
                            issues.add(err.message ?: "${groupCats.joinToString(",")} backup failed")
                        }
                    )
                }
                if (anySuccess && job.keepCount > 0) {
                    phoneDataEngine.pruneSpecialBackups(job.keepCount)
                }
                if (!anySuccess) {
                    val msg = issues.firstOrNull().orEmpty().ifBlank { "Phone data backup failed" }
                    return ScheduledJobOutcome(OperationRunStatus.FAILED, 0, failParts.coerceAtLeast(1), msg, msg)
                }
                val effectiveStatus = when {
                    anyPartial || failParts > 0 || anyCloudFailure -> OperationRunStatus.COMPLETED_WITH_ISSUES
                    else -> OperationRunStatus.SUCCESS
                }
                return ScheduledJobOutcome(
                    runStatus = effectiveStatus,
                    succeededCount = okParts,
                    failedCount = failParts,
                    summary = "Phone data backup (${succeededCategories.distinct().joinToString(", ")})",
                    errorMessage = issues.joinToString("; ")
                )
            }
            "wifi" -> {
                val daemonBackend = runCatching {
                    com.revbackup.core.privilege.PrivilegeManager.resolveDaemonBackend(env.appContext)
                }.getOrNull()
                if (!isRooted && daemonBackend == null) {
                    val msg = "${SchedulePlannerMath.BLOCK_WIFI_PRIVILEGED}: Root or Shizuku access required for Wi-Fi backup"
                    return ScheduledJobOutcome(OperationRunStatus.FAILED, 0, 1, msg, msg)
                }
                val pass = if (cfg.encryptDataDefault) store.readGlobalPassphrase() else ""
                val res = phoneDataEngine.backupSpecialLocal(
                    categories = listOf("wifi"),
                    passphrase = pass,
                    systemManager = systemManager,
                    isRooted = isRooted,
                    onProgress = { _, _, _ -> }
                )
                return res.fold(
                    onSuccess = { rec ->
                        var effectiveStatus = rec.runStatus
                        var cloudErr = ""
                        if (uploadTarget != null && rec.runStatus != OperationRunStatus.FAILED) {
                            val catSubdir = File(rec.ref).parentFile?.name?.ifBlank { "_special" } ?: "_special"
                            val upRes = cloudCoordinator.uploadDirToDestination(uploadTarget.first, uploadTarget.second, catSubdir, File(rec.ref))
                            if (upRes.isFailure) {
                                cloudErr = "Cloud upload failed: ${upRes.exceptionOrNull()?.message ?: "unknown error"}"
                                if (effectiveStatus == OperationRunStatus.SUCCESS) {
                                    effectiveStatus = OperationRunStatus.COMPLETED_WITH_ISSUES
                                }
                            }
                        }
                        if (job.keepCount > 0 && rec.runStatus == OperationRunStatus.SUCCESS) {
                            phoneDataEngine.pruneSpecialBackups(job.keepCount)
                        }
                        val failMsg = listOfNotNull(
                            rec.partResults.firstOrNull { it.status != PartOutcomeStatus.SUCCESS }?.errorMessage?.takeIf { it.isNotBlank() },
                            cloudErr.takeIf { it.isNotBlank() }
                        ).joinToString("; ")
                        ScheduledJobOutcome(
                            runStatus = effectiveStatus,
                            succeededCount = if (rec.runStatus == OperationRunStatus.FAILED) 0 else 1,
                            failedCount = if (rec.runStatus == OperationRunStatus.FAILED || cloudErr.isNotBlank()) 1 else 0,
                            summary = "Scheduled Wi-Fi backup",
                            errorMessage = failMsg
                        )
                    },
                    onFailure = { err ->
                        if (err is CancellationException) throw err
                        val msg = err.message ?: "Wi-Fi backup failed"
                        ScheduledJobOutcome(OperationRunStatus.FAILED, 0, 1, msg, msg)
                    }
                )
            }
            "wallpapers", "wallpaper" -> {
                val pass = if (cfg.encryptDataDefault) store.readGlobalPassphrase() else ""
                val res = phoneDataEngine.backupSpecialLocal(
                    categories = listOf("wallpaper"),
                    passphrase = pass,
                    systemManager = systemManager,
                    isRooted = isRooted,
                    onProgress = { _, _, _ -> }
                )
                return res.fold(
                    onSuccess = { rec ->
                        var effectiveStatus = rec.runStatus
                        var cloudErr = ""
                        if (uploadTarget != null && rec.runStatus != OperationRunStatus.FAILED) {
                            val catSubdir = File(rec.ref).parentFile?.name?.ifBlank { "_special" } ?: "_special"
                            val upRes = cloudCoordinator.uploadDirToDestination(uploadTarget.first, uploadTarget.second, catSubdir, File(rec.ref))
                            if (upRes.isFailure) {
                                cloudErr = "Cloud upload failed: ${upRes.exceptionOrNull()?.message ?: "unknown error"}"
                                if (effectiveStatus == OperationRunStatus.SUCCESS) {
                                    effectiveStatus = OperationRunStatus.COMPLETED_WITH_ISSUES
                                }
                            }
                        }
                        if (job.keepCount > 0 && rec.runStatus == OperationRunStatus.SUCCESS) {
                            phoneDataEngine.pruneSpecialBackups(job.keepCount)
                        }
                        val failMsg = listOfNotNull(
                            rec.partResults.firstOrNull { it.status != PartOutcomeStatus.SUCCESS }?.errorMessage?.takeIf { it.isNotBlank() },
                            cloudErr.takeIf { it.isNotBlank() }
                        ).joinToString("; ")
                        ScheduledJobOutcome(
                            runStatus = effectiveStatus,
                            succeededCount = if (rec.runStatus == OperationRunStatus.FAILED) 0 else 1,
                            failedCount = if (rec.runStatus == OperationRunStatus.FAILED || cloudErr.isNotBlank()) 1 else 0,
                            summary = "Scheduled wallpapers backup",
                            errorMessage = failMsg
                        )
                    },
                    onFailure = { err ->
                        if (err is CancellationException) throw err
                        val msg = err.message ?: "Wallpapers backup failed"
                        ScheduledJobOutcome(OperationRunStatus.FAILED, 0, 1, msg, msg)
                    }
                )
            }
            "app_config" -> {
                val cfg = store.readConfig()
                val labelCfg = cfg.appLabelConfigs.firstOrNull { it.id == job.configId }
                    ?: cfg.appLabelConfigs.firstOrNull { it.labelName.equals(job.tagFilter, ignoreCase = true) }
                    ?: return ScheduledJobOutcome(
                        OperationRunStatus.FAILED, 0, 1,
                        "App Config '${job.configId.ifBlank { job.name }}' not found",
                        "ERR_NOT_FOUND: App Config not found"
                    )
                val apps = loadAppsForSchedule(job.usersSpec)
                val targets = RevScheduleRunner.selectAppsForLabelConfig(apps, labelCfg, prefs.appTags, cfg.favoritePackages)
                if (targets.isEmpty()) {
                    return ScheduledJobOutcome(OperationRunStatus.SUCCESS, 0, 0, "No installed apps matched '${labelCfg.name}'")
                }
                val opid = backupCoordinator.startBatchBackup(
                    apps = targets,
                    template = RevScheduleRunner.buildRequestFromLabelConfig(labelCfg, job.destId, cfg)
                )
                val batchOut = awaitOpOutcome(opid, "App Config '${labelCfg.name}'")
                if (labelCfg.maxBackups > 0) {
                    val op = tracker.activeOps.value.firstOrNull { it.opid == opid }
                    val cleanPkgs = op?.partResults
                        ?.filter { it.status == PartOutcomeStatus.SUCCESS }
                        ?.map { it.partId }
                        ?.toSet()
                        .orEmpty()
                    targets.filter { it.packageName in cleanPkgs }.forEach {
                        appEngine.prunePackageBackups(it.packageName, labelCfg.maxBackups)
                    }
                }
                return batchOut
            }
            "folders", "folder" -> {
                val path = job.folderPath.trim()
                if (path.isBlank()) {
                    val msg = "No folder path configured on '${job.name}'"
                    return ScheduledJobOutcome(OperationRunStatus.FAILED, 0, 1, msg, msg)
                }
                val pass = if (cfg.foldersEncrypt && prefs.foldersEncrypt) store.readGlobalPassphrase() else ""
                var incrementalNoChanges = false
                val res = if (path.startsWith("content://")) {
                    phoneDataEngine.backupSafFolderTree(
                        treeUri = Uri.parse(path),
                        passphrase = pass,
                        includeHidden = cfg.foldersIncludeHidden,
                        skipCache = cfg.foldersSkipCache,
                        preserveTimestamps = cfg.foldersPreserveTimestamps,
                        compression = cfg.folderCompression
                    )
                } else {
                    val folderId = com.revbackup.core.store.UnifiedManifestCodec.computeFolderId(path)
                    val usesIncremental = store.unifiedStore.listFolderUnifiedBackups(folderId)
                        .any { it.folderMeta?.engine == "revcore-incremental" }
                    val srcDir = File(path)
                    if (usesIncremental && srcDir.isDirectory && srcDir.canRead()) {
                        runCatching {
                            val inc = com.revbackup.core.archive.RevFolderIncrementalEngine.createUnifiedIncrementalBackup(
                                sourceDir = srcDir,
                                unifiedStore = store.unifiedStore,
                                passphrase = pass,
                                candidatePassphrases = store.resolveCandidatePasswords(folderId, pass),
                                compression = cfg.folderCompression,
                                includeHidden = cfg.foldersIncludeHidden,
                                excludeCache = cfg.foldersSkipCache,
                                preserveTimestamps = cfg.foldersPreserveTimestamps
                            )
                            incrementalNoChanges = inc.noChanges
                            inc.manifest?.toPathBackupRecord() ?: PathBackupRecord(
                                ref = inc.outDir.absolutePath,
                                sourcePath = path,
                                createdAt = store.nowIso(),
                                sizeBytes = inc.archiveFile?.length() ?: 0L,
                                encrypted = pass.isNotBlank(),
                                compression = cfg.folderCompression,
                                mode = if (inc.isDelta) "incremental" else "base",
                                chainId = inc.baseRef
                            )
                        }.onFailure { if (it is CancellationException) throw it }
                    } else {
                        browser.backupPath(
                            sourcePath = path, passphrase = pass,
                            includeHidden = cfg.foldersIncludeHidden, skipCache = cfg.foldersSkipCache,
                            preserveTimestamps = cfg.foldersPreserveTimestamps,
                            compression = cfg.folderCompression
                        ) { _, _, _ -> }
                    }
                }
                return res.fold(
                    onSuccess = { rec ->
                        var effectiveStatus = rec.runStatus
                        var cloudErr = ""
                        if (!incrementalNoChanges && uploadTarget != null && rec.runStatus != OperationRunStatus.FAILED) {
                            val upRes = cloudCoordinator.uploadDirToDestination(uploadTarget.first, uploadTarget.second, "_paths", File(rec.ref))
                            if (upRes.isFailure) {
                                cloudErr = "Cloud upload failed: ${upRes.exceptionOrNull()?.message ?: "unknown error"}"
                                if (effectiveStatus == OperationRunStatus.SUCCESS) {
                                    effectiveStatus = OperationRunStatus.COMPLETED_WITH_ISSUES
                                }
                            }
                        }
                        if (!incrementalNoChanges && job.keepCount > 0 && rec.runStatus == OperationRunStatus.SUCCESS) {
                            browser.prunePathBackups(path, job.keepCount)
                        }
                        val errMsg = listOfNotNull(
                            rec.partResults.firstOrNull { it.status != PartOutcomeStatus.SUCCESS }?.errorMessage?.takeIf { it.isNotBlank() },
                            cloudErr.takeIf { it.isNotBlank() }
                        ).joinToString("; ")
                        ScheduledJobOutcome(
                            runStatus = effectiveStatus,
                            succeededCount = if (rec.runStatus == OperationRunStatus.FAILED) 0 else 1,
                            failedCount = if (rec.runStatus == OperationRunStatus.FAILED || cloudErr.isNotBlank()) 1 else 0,
                            summary = if (incrementalNoChanges) "Scheduled folder backup ($path): no changes"
                            else "Scheduled folder backup ($path)",
                            errorMessage = errMsg
                        )
                    },
                    onFailure = { err ->
                        if (err is CancellationException) throw err
                        val msg = err.message ?: "Folder backup failed ($path)"
                        ScheduledJobOutcome(OperationRunStatus.FAILED, 0, 1, msg, msg)
                    }
                )
            }
            "quick_action", "quick_actions", "apps_quick_actions" -> {
                val tokens = resolveQuickActionTokens(job)
                if (tokens.isEmpty()) {
                    val msg = "No quick action ID configured on '${job.name}'"
                    return ScheduledJobOutcome(OperationRunStatus.FAILED, 0, 1, msg, msg)
                }
                return runScheduledQuickActionsSync(job, tokens)
            }
        }

        val apps = loadAppsForSchedule(job.usersSpec)
        val targets = RevScheduleRunner.selectTargetApps(apps, job, prefs.appTags, cfg.favoritePackages)
        if (targets.isEmpty()) {
            return ScheduledJobOutcome(OperationRunStatus.SUCCESS, 0, 0, "No installed apps matched '${job.name}'")
        }
        val (_, backend) = PrivilegeManager.resolveProviderAndBackend(env.appContext)
        val items = RevScheduleRunner.resolveItems(job.items, isRooted)
        val mode = if (backend != null) {
            BackupMode.entries.firstOrNull { it.apiKey.equals(job.mode, ignoreCase = true) } ?: BackupMode.FULL
        } else {
            BackupMode.FULL
        }
        val codec = CompressionCodec.fromApiKey(cfg.compression)
        val opid = backupCoordinator.startBatchBackup(
            apps = targets,
            template = BackupRequest(
                packageName = "",
                mode = mode,
                compression = codec,
                items = items,
                destId = job.destId,
                encryptData = cfg.encryptDataDefault,
                verify = cfg.verifyByDefault,
                manual = false,
                multipleBackupStrategy = cfg.multipleBackupStrategy,
                perPartSizeLimits = cfg.perPartSizeLimits,
                includeMagiskDenyList = cfg.includeMagiskDenyList
            )
        )
        val batchOut = awaitOpOutcome(opid, "Scheduled backup '${job.name}'")
        if (job.keepCount > 0) {
            val op = tracker.activeOps.value.firstOrNull { it.opid == opid }
            val cleanPkgs = op?.partResults
                ?.filter { it.status == PartOutcomeStatus.SUCCESS }
                ?.map { it.partId }
                ?.toSet()
                .orEmpty()
            targets.filter { it.packageName in cleanPkgs }.forEach {
                appEngine.prunePackageBackups(it.packageName, job.keepCount)
            }
        }
        return batchOut
    }

internal fun RevScheduleRunner.checkMissingPhoneDataPermission(normCategories: List<String>): String? {
        if ("messages" in normCategories &&
            ContextCompat.checkSelfPermission(env.appContext, Manifest.permission.READ_SMS) != PackageManager.PERMISSION_GRANTED
        ) {
            return "Grant SMS permission in RevBackup to run scheduled messages backup"
        }
        if ("call_logs" in normCategories &&
            ContextCompat.checkSelfPermission(env.appContext, Manifest.permission.READ_CALL_LOG) != PackageManager.PERMISSION_GRANTED
        ) {
            return "Grant Call Log permission in RevBackup to run scheduled call log backup"
        }
        if ("contacts" in normCategories &&
            ContextCompat.checkSelfPermission(env.appContext, Manifest.permission.READ_CONTACTS) != PackageManager.PERMISSION_GRANTED
        ) {
            return "Grant Contacts permission in RevBackup to run scheduled contacts backup"
        }
        if ("calendar" in normCategories &&
            ContextCompat.checkSelfPermission(env.appContext, Manifest.permission.READ_CALENDAR) != PackageManager.PERMISSION_GRANTED
        ) {
            return "Grant Calendar permission in RevBackup to run scheduled calendar backup"
        }
        return null
    }
