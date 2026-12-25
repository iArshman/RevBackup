package com.revbackup.core.engine.vault

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.os.Environment
import android.os.StatFs
import androidx.core.content.ContextCompat
import com.revbackup.core.api.EngineEnvironment
import com.revbackup.core.index.RevIndexDatabase
import com.revbackup.core.index.RevIndexRepository
import com.revbackup.core.api.RevFormatters
import com.revbackup.core.archive.RevPosixFs
import com.revbackup.core.crypto.RevSecretBox
import com.revbackup.core.crypto.RevVaultCrypto
import com.revbackup.core.model.*
import com.revbackup.core.privilege.RootShell
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedInputStream
import java.io.File
import java.io.FileInputStream
import java.security.MessageDigest
import java.security.SecureRandom
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import com.revbackup.core.engine.common.StageTiming


internal suspend fun RevVaultStore.readDestinationsImpl(): List<DestinationConfig> = withContext(Dispatchers.IO) {
    val defaultLocal = DestinationConfig(
        id = "local",
        name = "Local Vault",
        type = "local",
        pathOrRemote = backupsRoot.absolutePath,
        lastTestStatus = "Ready"
    )
    if (!destsFile.exists()) return@withContext listOf(defaultLocal)
    val list = runCatching {
        val arr = JSONArray(destsFile.readText())
        (0 until arr.length()).map { i ->
            val o = arr.getJSONObject(i)
            DestinationConfig(
                id = o.optString("id"),
                name = o.optString("name"),
                type = o.optString("type"),
                pathOrRemote = o.optString("path"),
                host = o.optString("host"),
                port = o.optInt("port", 0),
                username = o.optString("username"),
                lastTestStatus = o.optString("last_test", "")
            )
        }
    }.getOrDefault(emptyList())
    if (list.none { it.id == "local" }) listOf(defaultLocal) + list else list
}

internal suspend fun RevVaultStore.saveDestinationImpl(dest: DestinationConfig) = withContext(Dispatchers.IO) {
    val updated = readDestinations().filterNot { it.id == dest.id } + dest
    val arr = JSONArray()
    updated.forEach { d ->
        arr.put(JSONObject().apply {
            put("id", d.id)
            put("name", d.name)
            put("type", d.type)
            put("path", d.pathOrRemote)
            put("host", d.host)
            put("port", d.port)
            put("username", d.username)
            put("last_test", d.lastTestStatus)
        })
    }
    writeAtomicStateText(destsFile, arr.toString(2))
    appendAudit("dest-add", dest.id, "ok", "Saved ${dest.type} destination '${dest.name}'", "ERR_NONE")
}

internal suspend fun RevVaultStore.deleteDestinationImpl(id: String) = withContext(Dispatchers.IO) {
    if (id == "local") return@withContext
    val updated = readDestinations().filterNot { it.id == id }
    val arr = JSONArray()
    updated.forEach { d ->
        arr.put(JSONObject().apply {
            put("id", d.id); put("name", d.name); put("type", d.type)
            put("path", d.pathOrRemote); put("host", d.host); put("port", d.port)
            put("username", d.username); put("last_test", d.lastTestStatus)
        })
    }
    writeAtomicStateText(destsFile, arr.toString(2))
    saveDestinationPassword(id, "")
    appendAudit("dest-del", id, "ok", "Deleted destination $id", "ERR_NONE")
}

internal suspend fun RevVaultStore.readRcloneRemotesImpl(): List<RcloneRemoteConfig> = withContext(Dispatchers.IO) {
    if (!remotesFile.exists()) return@withContext emptyList()
    runCatching {
        val arr = JSONArray(remotesFile.readText())
        (0 until arr.length()).map { i ->
            val o = arr.getJSONObject(i)
            RcloneRemoteConfig(
                name = o.optString("name"),
                backend = o.optString("backend"),
                summary = o.optString("summary")
            )
        }
    }.getOrDefault(emptyList())
}

internal suspend fun RevVaultStore.saveRcloneRemoteImpl(remote: RcloneRemoteConfig) = withContext(Dispatchers.IO) {
    val updated = readRcloneRemotes().filterNot { it.name == remote.name } + remote
    val arr = JSONArray()
    updated.forEach { r ->
        arr.put(JSONObject().apply {
            put("name", r.name); put("backend", r.backend); put("summary", r.summary)
        })
    }
    writeAtomicStateText(remotesFile, arr.toString(2))
    appendAudit("remote-add", remote.name, "ok", "Added rclone backend ${remote.backend}", "ERR_NONE")
}

internal suspend fun RevVaultStore.deleteRcloneRemoteImpl(name: String) = withContext(Dispatchers.IO) {
    val updated = readRcloneRemotes().filterNot { it.name == name }
    val arr = JSONArray()
    updated.forEach { r ->
        arr.put(JSONObject().apply {
            put("name", r.name); put("backend", r.backend); put("summary", r.summary)
        })
    }
    writeAtomicStateText(remotesFile, arr.toString(2))
    appendAudit("remote-del", name, "ok", "Removed rclone remote $name", "ERR_NONE")
}

internal suspend fun RevVaultStore.readSchedulesImpl(): List<ScheduleJob> = withContext(Dispatchers.IO) {
    if (!schedulesFile.exists()) return@withContext emptyList()
    runCatching {
        val arr = JSONArray(schedulesFile.readText())
        (0 until arr.length()).map { i ->
            val o = arr.getJSONObject(i)
            val pkgs = mutableListOf<String>()
            o.optJSONArray("packages")?.let { a -> for (j in 0 until a.length()) pkgs.add(a.optString(j)) }
            val items = mutableListOf<String>()
            o.optJSONArray("items")?.let { a -> for (j in 0 until a.length()) items.add(a.optString(j)) }
            val days = mutableListOf<Int>()
            o.optJSONArray("days")?.let { a -> for (j in 0 until a.length()) days.add(a.optInt(j)) }
            val specialCats = mutableListOf<String>()
            o.optJSONArray("special_categories")?.let { a -> for (j in 0 until a.length()) specialCats.add(a.optString(j)) }
            val quickActionIds = mutableListOf<Int>()
            o.optJSONArray("quick_action_ids")?.let { a ->
                for (j in 0 until a.length()) {
                    val idVal = a.optInt(j, 0)
                    if (idVal > 0) quickActionIds.add(idVal)
                }
            }
            val allowedAppTypes = linkedSetOf<String>()
            o.optJSONArray("allowed_app_types")?.let { a ->
                for (j in 0 until a.length()) {
                    val t = a.optString(j).trim().lowercase(Locale.US)
                    if (t.isNotEmpty()) allowedAppTypes.add(t)
                }
            }
            ScheduleJob(
                id = o.optString("id"),
                name = o.optString("name", o.optString("id")),
                category = o.optString("category", "apps"),
                action = o.optString("action", "backup"),
                targetMode = o.optString("target_mode", "all"),
                packages = pkgs,
                tagFilter = o.optString("tag_filter", ""),
                specialCategories = specialCats,
                folderPath = o.optString("folder_path", ""),
                usersSpec = o.optString("users", "0"),
                cron = o.optString("cron", "daily"),
                atTime = o.optString("at", "02:30"),
                mode = o.optString("mode", "full"),
                destId = o.optString("dest", "local"),
                keepCount = o.optInt("keep", 5),
                items = items.ifEmpty { listOf("apk", "data") },
                requireWifi = o.optBoolean("require_wifi", true),
                requireCharging = o.optBoolean("require_charging", false),
                minBattery = o.optInt("min_battery", 20),
                days = days.ifEmpty { listOf(0, 1, 2, 3, 4, 5, 6) },
                enabled = o.optBoolean("enabled", true),
                lastRun = o.optString("last_run", ""),
                lastRunStatus = o.optString("last_run_status", ""),
                lastBlockReason = o.optString("last_block_reason", ""),
                consecutiveFailures = o.optInt("consecutive_failures", 0),
                nextRunAtMs = o.optLong("next_run_at_ms", 0L),
                sortOrder = o.optInt("sort_order", i),
                configId = o.optString("config_id", ""),
                batteryCondition = o.optString("battery_condition", ""),
                quickActionIds = quickActionIds,
                allowedAppTypes = allowedAppTypes
            )
        }.sortedWith(compareBy<ScheduleJob> { it.sortOrder }.thenBy { it.name.lowercase(Locale.US) })
    }.getOrDefault(emptyList())
}

internal suspend fun RevVaultStore.saveScheduleImpl(job: ScheduleJob) = withContext(Dispatchers.IO) {
    val existing = readSchedules()
    val resolvedOrder = if (job.sortOrder == 0 && existing.none { it.id == job.id } && existing.isNotEmpty()) {
        (existing.maxOfOrNull { it.sortOrder } ?: 0) + 1
    } else {
        job.sortOrder
    }
    val updated = existing.filterNot { it.id == job.id } + job.copy(sortOrder = resolvedOrder)
    writeSchedules(updated.sortedBy { it.sortOrder })
    appendAudit("schedule-set", job.id, "ok", "${job.category}/${job.action} (${job.cron} @ ${job.atTime})", "ERR_NONE")
}

internal suspend fun RevVaultStore.reorderSchedulesImpl(orderedIds: List<String>) = withContext(Dispatchers.IO) {
    val current = readSchedules().associateBy { it.id }
    val reordered = orderedIds.mapIndexedNotNull { idx, id ->
        current[id]?.copy(sortOrder = idx)
    } + current.values.filterNot { it.id in orderedIds }.mapIndexed { idx, job ->
        job.copy(sortOrder = orderedIds.size + idx)
    }
    writeSchedules(reordered)
    appendAudit("schedule-reorder", "schedules", "ok", "Updated execution order for ${reordered.size} schedule(s)", "ERR_NONE")
}

internal suspend fun RevVaultStore.deleteScheduleImpl(id: String) = withContext(Dispatchers.IO) {
    writeSchedules(readSchedules().filterNot { it.id == id })
    appendAudit("schedule-delete", id, "ok", "Deleted schedule $id", "ERR_NONE")
}

internal fun RevVaultStore.writeSchedules(list: List<ScheduleJob>) {
    val arr = JSONArray()
    list.forEachIndexed { idx, j ->
        arr.put(JSONObject().apply {
            put("id", j.id)
            put("name", j.name)
            put("category", j.category)
            put("action", j.action)
            put("target_mode", j.targetMode)
            put("packages", JSONArray(j.packages))
            put("tag_filter", j.tagFilter)
            put("special_categories", JSONArray(j.specialCategories))
            put("folder_path", j.folderPath)
            put("users", j.usersSpec)
            put("cron", j.cron)
            put("at", j.atTime)
            put("mode", j.mode)
            put("dest", j.destId)
            put("keep", j.keepCount)
            put("items", JSONArray(j.items))
            put("require_wifi", j.requireWifi)
            put("require_charging", j.requireCharging)
            put("min_battery", j.minBattery)
            put("days", JSONArray(j.days))
            put("enabled", j.enabled)
            put("last_run", j.lastRun)
            put("last_run_status", j.lastRunStatus)
            put("last_block_reason", j.lastBlockReason)
            put("consecutive_failures", j.consecutiveFailures)
            put("next_run_at_ms", j.nextRunAtMs)
            put("sort_order", if (j.sortOrder >= 0) j.sortOrder else idx)
            put("config_id", j.configId)
            put("battery_condition", j.batteryCondition)
            put("quick_action_ids", JSONArray(j.quickActionIds))
            put("allowed_app_types", JSONArray(j.allowedAppTypes.toList()))
        })
    }
    writeAtomicStateText(schedulesFile, arr.toString(2))
}

internal fun RevVaultStore.checkFreeSpaceBytesImpl(requiredBytes: Long, minReserveBytes: Long = 50L * 1024L * 1024L): Result<Long> {
    val (freeBytes, _) = getStorageStats()
    val skipSpace = runCatching {
        if (configFile.exists()) {
            val o = JSONObject(configFile.readText())
            o.optBoolean("skip_space_checks", false) || !o.optBoolean("space_preflight", true)
        } else false
    }.getOrDefault(false)
    if (skipSpace) {
        return Result.success(freeBytes)
    }
    if (freeBytes <= 0L) return Result.success(freeBytes)
    val reserveBytes = minReserveBytes.coerceAtLeast(0L)
    if (reserveBytes > 0L && freeBytes <= reserveBytes) {
        return Result.failure(
            IllegalStateException("ERR_LOW_SPACE: Very low storage space (${RevVaultStore.formatBytes(freeBytes)} free)")
        )
    }
    val reqClean = requiredBytes.coerceAtLeast(0L)
    val overheadMargin = if (reserveBytes > 0L) {
        maxOf(16L * 1024L * 1024L, reqClean / 100L)
    } else 0L
    val needed = reqClean + overheadMargin
    val availableAfterReserve = freeBytes - reserveBytes
    return if (availableAfterReserve < needed) {
        Result.failure(
            IllegalStateException(
                "ERR_LOW_SPACE: Need ${RevVaultStore.formatBytes(needed + reserveBytes)} free space, only ${RevVaultStore.formatBytes(freeBytes)} available"
            )
        )
    } else {
        Result.success(freeBytes)
    }
}

internal suspend fun RevVaultStore.appendAuditImpl(
    op: String,
    target: String,
    status: String,
    detail: String,
    code: String = "",
    timingSpans: Map<String, Long> = emptyMap(),
    stageTimings: List<StageTiming> = emptyList()
) =
    withContext(Dispatchers.IO) {
        runCatching {
            val effectiveSpans = if (timingSpans.isNotEmpty()) {
                timingSpans
            } else {
                stageTimings.associate { it.name to it.durationMs }
            }
            val spanSuffix = when {
                stageTimings.isNotEmpty() -> " [" + stageTimings.joinToString(", ") { it.formatCompact() } + "]"
                effectiveSpans.isNotEmpty() -> " [" + effectiveSpans.entries.joinToString(", ") { "${it.key}=${it.value}ms" } + "]"
                else -> ""
            }
            val fullDetail = detail + spanSuffix
            val obj = JSONObject().apply {
                put("ts", nowIso())
                put("op", op)
                put("target", target)
                put("status", status)
                put("detail", fullDetail)
                put("code", code)
                if (effectiveSpans.isNotEmpty()) {
                    put("timing_spans", JSONObject(effectiveSpans))
                }
                if (stageTimings.isNotEmpty()) {
                    val arr = org.json.JSONArray()
                    stageTimings.forEach { arr.put(it.toJson()) }
                    put("stage_timings", arr)
                }
            }
            synchronized(stateLock) {
                auditFile.parentFile?.mkdirs()
                auditFile.appendText(obj.toString() + "\n")
            }
            val level = when (status.lowercase(Locale.US)) {
                "error", "failed", "fail" -> "ERROR"
                "warn", "warning", "skipped", "partial", "blocked" -> "WARN"
                else -> "INFO"
            }
            val category = when {
                op.contains("schedule", ignoreCase = true) -> "schedule"
                op.contains("restore", ignoreCase = true) -> "restore"
                op.contains("backup", ignoreCase = true) -> "backup"
                op.contains("key", ignoreCase = true) || op.contains("pass", ignoreCase = true) -> "crypto"
                op.contains("root", ignoreCase = true) || op.contains("magisk", ignoreCase = true) || op.contains("sys", ignoreCase = true) -> "system"
                else -> "engine"
            }
            indexRepository.logDiagnostic(
                level = level,
                category = category,
                tag = op,
                message = "$target: $fullDetail",
                detail = code
            )
        }
    }


internal suspend fun RevVaultStore.appendScheduleRunImpl(record: ScheduleRunRecord) = withContext(Dispatchers.IO) {
    val line = JSONObject().apply {
        put("id", record.id)
        put("schedule_id", record.scheduleId)
        put("schedule_name", record.scheduleName)
        put("timestamp", record.timestamp)
        put("status", record.status)
        put("attempts", record.attempts)
        put("succeeded", record.succeededCount)
        put("failed", record.failedCount)
        put("duration_ms", record.durationMs)
        put("summary", record.summary)
    }.toString()
    synchronized(stateLock) {
        scheduleRunsFile.parentFile?.mkdirs()
        scheduleRunsFile.appendText(line + "\n")
        runCatching {
            val lines = scheduleRunsFile.readLines().filter { it.isNotBlank() }
            if (lines.size > 100) {
                writeAtomicStateText(scheduleRunsFile, lines.takeLast(100).joinToString("\n") + "\n")
            }
        }
    }
}

internal suspend fun RevVaultStore.readScheduleRunsImpl(limit: Int = 50): List<ScheduleRunRecord> = withContext(Dispatchers.IO) {
    if (!scheduleRunsFile.exists()) return@withContext emptyList()
    scheduleRunsFile.readLines()
        .filter { it.isNotBlank() }
        .takeLast(limit)
        .reversed()
        .mapNotNull { line ->
            runCatching {
                val o = JSONObject(line)
                ScheduleRunRecord(
                    id = o.optString("id"),
                    scheduleId = o.optString("schedule_id"),
                    scheduleName = o.optString("schedule_name"),
                    timestamp = o.optString("timestamp"),
                    status = o.optString("status", "ok"),
                    attempts = o.optInt("attempts", 1),
                    succeededCount = o.optInt("succeeded", 0),
                    failedCount = o.optInt("failed", 0),
                    durationMs = o.optLong("duration_ms", 0L),
                    summary = o.optString("summary", "")
                )
            }.getOrNull()
        }
}

internal suspend fun RevVaultStore.readAuditLogImpl(limit: Int = 200): List<AuditLogEntry> = withContext(Dispatchers.IO) {
    if (!auditFile.exists()) return@withContext emptyList()
    runCatching {
        auditFile.readLines()
            .filter { it.isNotBlank() }
            .takeLast(limit)
            .reversed()
            .mapNotNull { line ->
                runCatching {
                    val o = JSONObject(line)
                    AuditLogEntry(
                        timestamp = o.optString("ts"),
                        op = o.optString("op"),
                        target = o.optString("target"),
                        status = o.optString("status", "ok"),
                        detail = o.optString("detail"),
                        code = o.optString("code")
                    )
                }.getOrNull()
            }
    }.getOrDefault(emptyList())
}

internal suspend fun RevVaultStore.pruneAuditLogImpl(maxEntries: Int = 100): Int = withContext(Dispatchers.IO) {
    synchronized(stateLock) {
        if (!auditFile.exists()) return@withContext 0
        val lines = auditFile.readLines().filter { it.isNotBlank() }
        val removed = (lines.size - maxEntries).coerceAtLeast(0)
        if (removed > 0) {
            writeAtomicStateText(auditFile, lines.takeLast(maxEntries).joinToString("\n") + "\n")
        }
        removed
    }
}

internal suspend fun RevVaultStore.clearAuditLogImpl(): Boolean = withContext(Dispatchers.IO) {
    runCatching {
        writeAtomicStateText(auditFile, "")
        appendAudit("log-clear", "vault", "ok", "Cleared activity log", "ERR_NONE")
        true
    }.getOrDefault(false)
}

internal suspend fun RevVaultStore.exportAuditReportImpl(): File = withContext(Dispatchers.IO) {
    val outFile = File(logsDir, "revbackup-report-${stampFormat.format(Date())}.txt")
    val entries = readAuditLog(500)
    val header = buildString {
        appendLine("=== RevBackup Diagnostic & Audit Report ===")
        appendLine("Generated: ${nowIso()}")
        appendLine("Device: ${Build.MANUFACTURER} ${Build.MODEL} (Android ${Build.VERSION.RELEASE}, API ${Build.VERSION.SDK_INT})")
        appendLine("ABI: ${RootShell.primaryAbi()}")
        appendLine("Entries: ${entries.size}")
        appendLine("===========================================")
        appendLine()
        entries.forEach { e ->
            appendLine("[${e.timestamp}] ${e.op.uppercase(Locale.US)} | ${e.target} | ${e.status} ${e.code} — ${e.detail}")
        }
    }
    outFile.writeText(header)
    outFile
}

