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
import com.revbackup.core.engine.backup.RevAppBackupEngine
import com.revbackup.core.engine.common.RevCloudCoordinatorContract
import com.revbackup.core.engine.common.RevOperationTracker
import com.revbackup.core.engine.common.RevQuickActionsEngine
import com.revbackup.core.engine.vault.RevVaultBrowserEngine
import com.revbackup.core.engine.vault.RevVaultStore

internal data class ScheduledJobOutcome(
    val runStatus: OperationRunStatus,
    val succeededCount: Int,
    val failedCount: Int,
    val summary: String,
    val errorMessage: String = ""
)

/**
 * Owns ALL scheduled backup logic inside `:revcore`:
 * schedule CRUD, due-window calculation, charging/Wi-Fi/battery/thermal gating,
 * app/phone-data/folder scheduled runs, retention pruning, and auto-backup-on-install diffing.
 */
class RevScheduleRunner(
    internal val env: EngineEnvironment,
    internal val store: RevVaultStore,
    internal val browser: RevVaultBrowserEngine,
    internal val appEngine: RevAppBackupEngine,
    internal val phoneDataEngine: RevPhoneDataEngine,
    internal val systemManager: RevSystemManager,
    internal val cloudCoordinator: RevCloudCoordinatorContract,
    internal val backupCoordinator: ScheduleBackupDispatcher,
    internal val specialCoordinator: ScheduleSpecialDispatcher,
    internal val tracker: RevOperationTracker,
    internal val loadAppsProvider: suspend (Int) -> Pair<List<AppEntry>, List<BackupRecord>>,
    internal val isRootedProvider: () -> Boolean
) : RevScheduleFacade {

    internal val isRooted: Boolean get() = isRootedProvider()

    internal suspend fun loadAppsForSchedule(usersSpec: String): List<AppEntry> {
        val availableUserIds = if (isRooted) {
            runCatching { systemManager.listUsers().map { it.id } }.getOrDefault(listOf(0))
        } else {
            listOf(0)
        }
        val targetUserIds = parseUsersSpec(usersSpec, availableUserIds)
        return targetUserIds.flatMap { uid ->
            loadAppsProvider(uid).first.map { app ->
                if (app.userId == uid) app else app.copy(userId = uid)
            }
        }
    }

    internal suspend fun awaitOpOutcome(opid: String, defaultLabel: String): ScheduledJobOutcome {
        if (opid.isBlank()) {
            return ScheduledJobOutcome(
                runStatus = OperationRunStatus.FAILED,
                succeededCount = 0,
                failedCount = 1,
                summary = "$defaultLabel failed to start",
                errorMessage = "Operation failed to start"
            )
        }
        tracker.runningJobs[opid]?.join()
        val op = tracker.activeOps.value.firstOrNull { it.opid == opid }
            ?: return ScheduledJobOutcome(
                runStatus = OperationRunStatus.FAILED,
                succeededCount = 0,
                failedCount = 1,
                summary = "$defaultLabel lost progress state",
                errorMessage = "Missing operation result"
            )
        val failCount = op.fails.values.sum().let { f ->
            if (f > 0) f else op.partResults.count { it.status == PartOutcomeStatus.FAILED }
        }
        val okCount = if (op.of > 0) {
            op.n
        } else {
            op.partResults.count { it.status == PartOutcomeStatus.SUCCESS }.let { c ->
                if (c > 0) c else if (op.ok) 1 else 0
            }
        }
        val status = when {
            op.runStatus == OperationRunStatus.CANCELLED || op.phase == "cancelled" -> OperationRunStatus.FAILED
            op.runStatus == OperationRunStatus.FAILED || !op.ok -> OperationRunStatus.FAILED
            op.runStatus == OperationRunStatus.COMPLETED_WITH_ISSUES -> OperationRunStatus.COMPLETED_WITH_ISSUES
            else -> OperationRunStatus.SUCCESS
        }
        val err = op.errorMessage.ifBlank { if (status == OperationRunStatus.FAILED) op.summaryDetail else "" }
        return ScheduledJobOutcome(
            runStatus = status,
            succeededCount = okCount,
            failedCount = if (status == OperationRunStatus.FAILED) maxOf(1, failCount) else failCount,
            summary = op.summaryDetail.ifBlank { defaultLabel },
            errorMessage = err
        )
    }

    override suspend fun loadScheduleRuns(limit: Int): RevResult<List<ScheduleRunRecord>> = RevResult.catching {
        store.readScheduleRuns(limit)
    }

    override suspend fun loadSchedules(): RevResult<List<ScheduleJob>> =
        RevResult.catching { store.readSchedules() }

    internal suspend fun syncHostAlarmState() {
        runCatching { env.foregroundBridge.onSchedulesChanged(store.readSchedules()) }
    }

    override suspend fun saveSchedule(job: ScheduleJob): RevResult<String> = RevResult.catching {
        val nextAt = SchedulePlannerMath.nextTriggerTimeMillis(job) ?: 0L
        store.saveSchedule(job.copy(nextRunAtMs = nextAt))
        syncHostAlarmState()
        "Saved schedule '${job.name}'"
    }

    override suspend fun deleteSchedule(id: String): RevResult<Boolean> = RevResult.catching {
        store.deleteSchedule(id)
        syncHostAlarmState()
        true
    }

    override suspend fun reorderSchedules(orderedIds: List<String>): RevResult<Boolean> = RevResult.catching {
        store.reorderSchedules(orderedIds)
        syncHostAlarmState()
        true
    }

    internal suspend fun recordCompletedScheduleRun(
        job: ScheduleJob,
        outcome: ScheduledJobOutcome,
        durationMs: Long,
        attempts: Int = 1,
        allowRetryScheduling: Boolean = true
    ): Boolean {
        val nowIsoStr = store.nowIso()
        val latestJob = store.readSchedules().firstOrNull { it.id == job.id } ?: job
        return when (outcome.runStatus) {
            OperationRunStatus.SUCCESS -> {
                val updated = latestJob.copy(
                    lastRun = nowIsoStr,
                    lastRunStatus = "ok",
                    lastBlockReason = "",
                    consecutiveFailures = 0
                )
                val nextAt = SchedulePlannerMath.nextTriggerTimeMillis(updated, System.currentTimeMillis()) ?: 0L
                store.saveSchedule(updated.copy(nextRunAtMs = nextAt))
                syncHostAlarmState()
                val doneDetail = "${outcome.summary} (${durationMs}ms)"
                runCatching {
                    store.indexRepository.recordScheduleNotice(
                        scheduleId = latestJob.id,
                        title = latestJob.name,
                        status = "ok",
                        blockReason = "",
                        detail = doneDetail
                    )
                }
                if (allowRetryScheduling) {
                    runCatching { env.foregroundBridge.onScheduleNotice("Scheduled: ${latestJob.name}", outcome.summary) }
                }
                store.appendAudit("schedule-run", latestJob.name, "SUCCESS", outcome.summary, "ERR_NONE")
                store.appendScheduleRun(
                    ScheduleRunRecord(
                        id = "run-${UUID.randomUUID().toString().take(8)}",
                        scheduleId = latestJob.id,
                        scheduleName = latestJob.name,
                        timestamp = nowIsoStr,
                        status = "ok",
                        attempts = attempts,
                        succeededCount = maxOf(1, outcome.succeededCount).takeIf { outcome.succeededCount > 0 } ?: 0,
                        failedCount = 0,
                        durationMs = durationMs,
                        summary = doneDetail
                    )
                )
                true
            }

            OperationRunStatus.COMPLETED_WITH_ISSUES -> {
                val updated = latestJob.copy(
                    lastRun = nowIsoStr,
                    lastRunStatus = "partial",
                    lastBlockReason = outcome.errorMessage.take(120),
                    consecutiveFailures = 0
                )
                val nextAt = SchedulePlannerMath.nextTriggerTimeMillis(updated, System.currentTimeMillis()) ?: 0L
                store.saveSchedule(updated.copy(nextRunAtMs = nextAt))
                syncHostAlarmState()
                runCatching {
                    store.indexRepository.recordScheduleNotice(
                        scheduleId = latestJob.id,
                        title = latestJob.name,
                        status = "partial",
                        blockReason = outcome.errorMessage.take(80),
                        detail = outcome.summary
                    )
                }
                runCatching {
                    env.foregroundBridge.onScheduleNotice(
                        "Schedule completed with issues: ${latestJob.name}",
                        outcome.errorMessage.ifBlank { outcome.summary }
                    )
                }
                store.appendAudit("schedule-run", latestJob.name, "COMPLETED_WITH_ISSUES", outcome.summary, "ERR_PARTIAL")
                store.appendScheduleRun(
                    ScheduleRunRecord(
                        id = "run-${UUID.randomUUID().toString().take(8)}",
                        scheduleId = latestJob.id,
                        scheduleName = latestJob.name,
                        timestamp = nowIsoStr,
                        status = "partial",
                        attempts = attempts,
                        succeededCount = outcome.succeededCount,
                        failedCount = outcome.failedCount,
                        durationMs = durationMs,
                        summary = "${outcome.summary} (${durationMs}ms)"
                    )
                )
                true
            }

            else -> {
                val fails = if (allowRetryScheduling) latestJob.consecutiveFailures + 1 else latestJob.consecutiveFailures
                val retryPending = allowRetryScheduling && fails < SchedulePlannerMath.MAX_RETRY_ATTEMPTS
                val status = if (retryPending) "retry_pending" else "failed"
                val errText = outcome.errorMessage.ifBlank { outcome.summary }.ifBlank { "Scheduled run failed" }
                val updated = latestJob.copy(
                    lastRun = nowIsoStr,
                    lastRunStatus = status,
                    lastBlockReason = errText.take(120),
                    consecutiveFailures = fails
                )
                val nextAt = SchedulePlannerMath.nextTriggerTimeMillis(updated, System.currentTimeMillis()) ?: 0L
                store.saveSchedule(updated.copy(nextRunAtMs = nextAt))
                syncHostAlarmState()
                val failDetail = if (retryPending) "Retry scheduled in 15m ($errText)" else "Failed: $errText"
                runCatching {
                    store.indexRepository.recordScheduleNotice(
                        scheduleId = latestJob.id,
                        title = latestJob.name,
                        status = status,
                        blockReason = errText.take(80),
                        detail = failDetail
                    )
                }
                runCatching {
                    env.foregroundBridge.onScheduleNotice("Schedule failed: ${latestJob.name}", failDetail)
                }
                store.appendAudit("schedule-fail", latestJob.name, "FAILED", errText, "ERR_SCHEDULE_FAIL")
                store.appendScheduleRun(
                    ScheduleRunRecord(
                        id = "run-${UUID.randomUUID().toString().take(8)}",
                        scheduleId = latestJob.id,
                        scheduleName = latestJob.name,
                        timestamp = nowIsoStr,
                        status = "failed",
                        attempts = attempts,
                        succeededCount = outcome.succeededCount,
                        failedCount = maxOf(1, outcome.failedCount),
                        durationMs = durationMs,
                        summary = "Failed: $errText"
                    )
                )
                false
            }
        }
    }

    internal fun observeManualScheduleOp(
        job: ScheduleJob,
        opid: String,
        label: String,
        onAfterSuccess: (suspend (OperationProgress?) -> Unit)? = null
    ) {
        val startedAt = System.currentTimeMillis()
        tracker.scope.launch {
            val outcome = awaitOpOutcome(opid, label)
            val op = tracker.activeOps.value.firstOrNull { it.opid == opid }
            if (outcome.runStatus == OperationRunStatus.SUCCESS) {
                runCatching { onAfterSuccess?.invoke(op) }
            }
            recordCompletedScheduleRun(
                job = job,
                outcome = outcome,
                durationMs = System.currentTimeMillis() - startedAt,
                attempts = 1,
                allowRetryScheduling = false
            )
        }
    }


    override suspend fun runScheduleNow(job: ScheduleJob, appTags: Map<String, List<String>>): RevResult<String> =
        RevResult.catching { runScheduleNowImpl(job, appTags) }

    override suspend fun runScheduledTick(
        isCharging: Boolean,
        isOnWifi: Boolean,
        batteryPercent: Int,
        trigger: String,
        tempTenthsC: Int
    ): RevResult<ScheduleTickSummary> = RevResult.catching {
        runScheduledTickImpl(isCharging, isOnWifi, batteryPercent, trigger, tempTenthsC)
    }

    override suspend fun runQuickAction(
        actionKeyOrId: String,
        allowedAppTypes: Set<String>,
        enableTargetState: Boolean?,
        destId: String
    ): RevResult<String> = RevResult.catching {
        runQuickActionImpl(actionKeyOrId, allowedAppTypes, enableTargetState, destId)
    }

    companion object {
        internal const val PREFS_PKG_SNAPSHOT = "revbackup_pkg_snapshot"
        internal const val KEY_INITIALIZED = "initialized"

        fun selectAppsForLabelConfig(
            apps: List<AppEntry>,
            config: AppLabelConfig,
            appTags: Map<String, List<String>> = emptyMap(),
            favoritePackages: Set<String> = emptySet()
        ): List<AppEntry> {
            val lbl = config.labelName.trim()
            return when {
                lbl.isBlank() || lbl.equals("All User Apps", ignoreCase = true) ->
                    apps.filter { !it.isSystem && !it.excluded && it.isInstalled }
                lbl.equals("Favorites", ignoreCase = true) ->
                    apps.filter { it.isInstalled && !it.excluded && it.packageName in favoritePackages }
                else -> apps.filter { app ->
                    app.isInstalled && !app.excluded &&
                        appTags[app.packageName].orEmpty().any { it.equals(lbl, ignoreCase = true) }
                }
            }
        }

        fun buildRequestFromLabelConfig(
            config: AppLabelConfig,
            destId: String,
            globalConfig: AppEngineConfig
        ): BackupRequest {
            val resolvedItems = config.items
                .mapNotNull { key -> BackupItemType.entries.firstOrNull { it.apiKey == key } }
                .toMutableSet()
                .apply {
                    if (isEmpty()) addAll(listOf(BackupItemType.APK, BackupItemType.DATA))
                    if (config.includeRuntimePerms || config.includeSpecialData) add(BackupItemType.PERMISSIONS)
                    if (config.includeSsaid) add(BackupItemType.SSAID)
                }
            val mode = BackupMode.entries.firstOrNull { it.apiKey.equals(config.mode, ignoreCase = true) } ?: BackupMode.FULL
            val codec = CompressionCodec.fromApiKey(config.compression)
            return BackupRequest(
                packageName = "",
                mode = mode,
                compression = codec,
                items = resolvedItems,
                destId = destId,
                encryptData = config.encryptData,
                verify = globalConfig.verifyByDefault,
                includeSsaid = config.includeSsaid,
                manual = false,
                multipleBackupStrategy = config.multipleBackupStrategy,
                backupCacheOverride = config.backupCache,
                perPartSizeLimits = config.sizeLimits,
                includeMagiskDenyList = config.includeMagiskDenyList
            )
        }

        fun selectTargetApps(
            apps: List<AppEntry>,
            job: ScheduleJob,
            appTags: Map<String, List<String>> = emptyMap(),
            favoritePackages: Set<String> = emptySet()
        ): List<AppEntry> {
            val raw = when {
                job.allowedAppTypes.isNotEmpty() || job.targetMode.equals("union", ignoreCase = true) ->
                    apps.filter { app ->
                        app.isInstalled && !app.excluded &&
                            RevQuickActionsEngine.matchesAllowedAppTypes(
                                isSystem = app.isSystem,
                                packageName = app.packageName,
                                allowedTypes = job.allowedAppTypes,
                                favoritePackages = favoritePackages
                            )
                    }
                job.targetMode.equals("all", ignoreCase = true) ->
                    apps.filter { !it.isSystem && !it.excluded && it.isInstalled }
                job.targetMode.equals("system", ignoreCase = true) ->
                    apps.filter { it.isSystem && !it.excluded && it.isInstalled }
                job.targetMode.equals("favorites", ignoreCase = true) ->
                    apps.filter { it.isInstalled && !it.excluded && it.packageName in favoritePackages }
                job.targetMode.equals("tag", ignoreCase = true) ->
                    apps.filter { app ->
                        app.isInstalled && !app.excluded &&
                            appTags[app.packageName].orEmpty().any { t -> t.equals(job.tagFilter, ignoreCase = true) }
                    }
                else ->
                    apps.filter { job.packages.contains(it.packageName) && it.isInstalled }
            }
            return RevQuickActionsEngine.deduplicateAndSortApps(raw)
        }

        fun parseUsersSpec(usersSpec: String, availableUserIds: List<Int> = listOf(0)): List<Int> {
            val trimmed = usersSpec.trim()
            val fallback = availableUserIds.filter { it >= 0 }.distinct().sorted().ifEmpty { listOf(0) }
            if (trimmed.isBlank()) return listOf(0)
            if (trimmed.equals("all", ignoreCase = true) || trimmed == "*") return fallback
            val parsed = trimmed.split(',', ';', ' ')
                .mapNotNull { token -> token.trim().toIntOrNull()?.takeIf { it >= 0 } }
                .distinct()
                .sorted()
            return parsed.ifEmpty { listOf(0) }
        }

        /**
         * Selects the newest local [BackupRecord] per (userId, package) matching [job]'s target mode
         * for scheduled restore jobs (`action == "restore"`).
         */
        fun selectTargetBackupsForRestore(
            backups: List<BackupRecord>,
            job: ScheduleJob,
            appTags: Map<String, List<String>> = emptyMap(),
            favoritePackages: Set<String> = emptySet()
        ): List<BackupRecord> {
            val allUsers = job.usersSpec.trim().let { it.equals("all", ignoreCase = true) || it == "*" }
            val allowedUsers = if (allUsers) emptySet() else parseUsersSpec(job.usersSpec).toSet()
            val userFiltered = if (allUsers) backups else backups.filter { it.userId in allowedUsers }
            val newestPerPkg = userFiltered
                .groupBy { "${it.userId}:${it.packageName}" }
                .values
                .mapNotNull { list -> list.maxByOrNull { it.createdAt } }
            return when {
                job.allowedAppTypes.isNotEmpty() || job.targetMode.equals("union", ignoreCase = true) ->
                    newestPerPkg.filter { rec ->
                        RevQuickActionsEngine.matchesAllowedAppTypes(
                            isSystem = false,
                            packageName = rec.packageName,
                            allowedTypes = job.allowedAppTypes,
                            favoritePackages = favoritePackages
                        )
                    }
                job.targetMode.equals("all", ignoreCase = true) -> newestPerPkg
                job.targetMode.equals("favorites", ignoreCase = true) -> newestPerPkg.filter { it.packageName in favoritePackages }
                job.targetMode.equals("tag", ignoreCase = true) -> newestPerPkg.filter { rec ->
                    val tagsForPkg = appTags[rec.packageName].orEmpty() + rec.tags
                    tagsForPkg.any { t -> t.equals(job.tagFilter, ignoreCase = true) }
                }
                else -> newestPerPkg.filter { job.packages.contains(it.packageName) }
            }.sortedWith(
                Comparator<BackupRecord> { a, b ->
                    val cmp = String.CASE_INSENSITIVE_ORDER.compare(a.label.ifBlank { a.packageName }, b.label.ifBlank { b.packageName })
                    if (cmp != 0) cmp else a.packageName.compareTo(b.packageName)
                }.thenBy { it.userId }
            )
        }

        fun resolveItems(keys: List<String>, isRooted: Boolean): Set<BackupItemType> =
            keys.mapNotNull { key -> BackupItemType.entries.firstOrNull { it.apiKey == key } }
                .toSet()
                .ifEmpty {
                    if (isRooted) setOf(BackupItemType.APK, BackupItemType.DATA, BackupItemType.DATA_DE, BackupItemType.PERMISSIONS)
                    else setOf(BackupItemType.APK, BackupItemType.MEDIA)
                }

        fun isScheduleDue(job: ScheduleJob, nowCal: Calendar): Boolean {
            val dayOfWeek = nowCal.get(Calendar.DAY_OF_WEEK) - 1
            if (job.days.isNotEmpty() && !job.days.contains(dayOfWeek)) return false
            val lastMs = parseIsoMillis(job.lastRun)
            val elapsedMs = if (lastMs > 0L) (nowCal.timeInMillis - lastMs) else Long.MAX_VALUE
            val isSingleDayWeekly = job.cron.equals("weekly", ignoreCase = true) && job.days.distinct().size <= 1
            val minIntervalMs = when {
                job.cron.equals("hourly", ignoreCase = true) -> TimeUnit.MINUTES.toMillis(55)
                isSingleDayWeekly -> TimeUnit.DAYS.toMillis(6)
                else -> TimeUnit.HOURS.toMillis(20)
            }
            if (elapsedMs < minIntervalMs) return false
            if (job.cron.equals("hourly", ignoreCase = true)) return true
            val parts = job.atTime.split(":")
            val targetHour = parts.getOrNull(0)?.toIntOrNull()?.coerceIn(0, 23) ?: 2
            val targetMin = parts.getOrNull(1)?.toIntOrNull()?.coerceIn(0, 59) ?: 30
            val nowMinutes = nowCal.get(Calendar.HOUR_OF_DAY) * 60 + nowCal.get(Calendar.MINUTE)
            val targetMinutes = targetHour * 60 + targetMin
            val lateNightCatchup = targetMinutes >= 23 * 60 && nowMinutes < 90
            return nowMinutes >= targetMinutes || lateNightCatchup
        }

        private fun parseIsoMillis(iso: String): Long {
            if (iso.isBlank()) return 0L
            return runCatching {
                SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", Locale.US).apply {
                    timeZone = TimeZone.getTimeZone("UTC")
                }.parse(iso)?.time ?: 0L
            }.getOrDefault(0L)
        }
    }
}
