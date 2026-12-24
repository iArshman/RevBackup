package com.revbackup.app.ui.viewmodel

import android.app.Application
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import com.revbackup.core.api.*
import com.revbackup.core.model.*
import com.revbackup.core.privilege.PrivilegeManager
import com.revbackup.core.privilege.SecurityValidators
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.withContext
import java.io.File

fun RevBackupViewModel.togglePinnedQuickAction(key: String) {
    safeLaunch {
        val pinned = prefsRepo.togglePinnedQuickAction(key)
        engine.emitMessage(if (pinned) "Pinned shortcut to Home" else "Unpinned shortcut from Home")
    }
}

fun RevBackupViewModel.manageAppProcess(packageName: String, action: String) {
    val isPrivileged = overview.value.isPrivileged
    val isRooted = overview.value.isRooted
    if (!isPrivileged) {
        engine.emitMessage("Root access or Shizuku needed")
        return
    }
    val safePkg = packageName.trim()
    if (!SecurityValidators.isValidPackageName(safePkg)) return
    val userId = _appsState.value.selectedUserId
    if (userId < 0) return
    val ctx = getApplication<Application>().applicationContext
    safeLaunch {
        when (action) {
            "freeze", "unfreeze" -> {
                val enable = action == "unfreeze"
                val state = if (enable) {
                    android.content.pm.PackageManager.COMPONENT_ENABLED_STATE_ENABLED
                } else {
                    android.content.pm.PackageManager.COMPONENT_ENABLED_STATE_DISABLED_USER
                }
                val ok = withContext(Dispatchers.IO) {
                    val backend = PrivilegeManager.resolveDaemonBackend(ctx)
                    if (backend != null) {
                        com.revbackup.core.daemon.RevDaemonClient.setPackageEnabledState(ctx, backend, safePkg, userId, state)
                    } else if (isRooted) {
                        val cmd = if (enable) "pm enable --user $userId $safePkg" else "pm disable-user --user $userId $safePkg"
                        com.revbackup.core.privilege.RootShell.execRoot(cmd, timeoutSec = 20).ok
                    } else {
                        false
                    }
                }
                if (ok) {
                    engine.emitMessage(if (enable) "Unfrozen (enabled) $safePkg" else "Frozen (disabled) $safePkg")
                    refreshApps()
                } else {
                    engine.emitMessage("Action failed for $safePkg")
                }
            }
            "force_stop" -> {
                val ok = withContext(Dispatchers.IO) {
                    val backend = PrivilegeManager.resolveDaemonBackend(ctx)
                    if (backend != null) {
                        com.revbackup.core.daemon.RevDaemonClient.forceStop(ctx, backend, safePkg, userId).isSuccess
                    } else if (isRooted) {
                        com.revbackup.core.privilege.RootShell.execRoot("am force-stop --user $userId $safePkg", timeoutSec = 20).ok
                    } else {
                        false
                    }
                }
                if (ok) {
                    engine.emitMessage("Force-stopped $safePkg")
                    refreshApps()
                } else {
                    engine.emitMessage("Action failed for $safePkg")
                }
            }
            "clear_cache", "clear_data" -> {
                if (!isRooted) {
                    engine.emitMessage("Root access needed")
                    return@safeLaunch
                }
                val (cmd, successMsg) = if (action == "clear_cache") {
                    "rm -rf /data/user/$userId/$safePkg/cache/* /data/user/$userId/$safePkg/code_cache/* /sdcard/Android/data/$safePkg/cache/*" to "Cleared cache for $safePkg"
                } else {
                    "pm clear --user $userId $safePkg" to "Cleared all app data for $safePkg"
                }
                val res = withContext(Dispatchers.IO) {
                    com.revbackup.core.privilege.RootShell.execRoot(cmd, timeoutSec = 20)
                }
                if (res.ok) {
                    engine.emitMessage(successMsg)
                    refreshApps()
                } else {
                    engine.emitMessage(res.stderr.ifBlank { "Action failed for $safePkg" })
                }
            }
            else -> return@safeLaunch
        }
    }
}

fun RevBackupViewModel.uninstallAppSilently(packageName: String) {
    val safePkg = packageName.trim()
    if (!SecurityValidators.isValidPackageName(safePkg)) return
    val selfPkg = getApplication<Application>().packageName
    if (safePkg == selfPkg) return
    val ctx = getApplication<Application>().applicationContext
    if (!overview.value.isPrivileged) {
        runCatching {
            val intent = Intent(Intent.ACTION_DELETE, Uri.parse("package:$safePkg"))
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            ctx.startActivity(intent)
        }
        return
    }
    val userId = _appsState.value.selectedUserId
    if (userId < 0) return
    val isRooted = overview.value.isRooted
    safeLaunch {
        val ok = withContext(Dispatchers.IO) {
            val backend = PrivilegeManager.resolveDaemonBackend(ctx)
            if (backend != null) {
                com.revbackup.core.daemon.RevDaemonClient.uninstallPackage(ctx, backend, safePkg, userId) == 0
            } else if (isRooted) {
                com.revbackup.core.privilege.RootShell.execRoot("pm uninstall --user $userId $safePkg", timeoutSec = 45).ok
            } else {
                false
            }
        }
        refreshApps()
        if (ok) {
            engine.emitMessage("Uninstalled $safePkg")
        } else {
            engine.emitMessage("Failed to uninstall $safePkg")
        }
    }
}

fun RevBackupViewModel.applyWallpaperFromBackup(bitmap: Bitmap, flags: Int) {
    safeLaunch {
        val res = withContext(Dispatchers.IO) {
            runCatching {
                val wm = android.app.WallpaperManager.getInstance(getApplication<Application>().applicationContext)
                if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.N) {
                    wm.setBitmap(bitmap, null, true, flags)
                } else {
                    wm.setBitmap(bitmap)
                }
            }
        }
        res.onSuccess {
            val targetLabel = when (flags) {
                android.app.WallpaperManager.FLAG_SYSTEM -> "Home screen"
                android.app.WallpaperManager.FLAG_LOCK -> "Lock screen"
                else -> "Home & Lock screens"
            }
            engine.emitMessage("Applied wallpaper to $targetLabel")
        }.onFailure { err ->
            engine.emitMessage("Could not apply wallpaper: ${err.message ?: "unknown error"}")
        }
    }
}

fun RevBackupViewModel.exportOfflineThread(title: String, messages: List<OfflineChatMessage>, asJson: Boolean) {
    if (messages.isEmpty()) return
    safeLaunch {
        val safeName = title.replace(Regex("[^A-Za-z0-9._-]"), "_").take(32).ifBlank { "messages" }
        val ext = if (asJson) "json" else "txt"
        val file = withContext(Dispatchers.IO) {
            val out = File(getApplication<Application>().cacheDir, "revbackup_${safeName}_${System.currentTimeMillis()}.$ext")
            val content = if (asJson) {
                val arr = org.json.JSONArray()
                messages.forEach { m ->
                    arr.put(
                        org.json.JSONObject()
                            .put("address", m.address)
                            .put("dateMs", m.dateMs)
                            .put("isSent", m.isSent)
                            .put("typeCode", m.typeCode)
                            .put("body", m.body)
                    )
                }
                arr.toString(2)
            } else {
                buildString {
                    appendLine("RevBackup Conversation Export: $title")
                    appendLine("Messages: ${messages.size}")
                    appendLine("----------------------------------------")
                    val fmt = java.text.SimpleDateFormat("yyyy-MM-dd HH:mm", java.util.Locale.getDefault())
                    messages.forEach { m ->
                        val who = if (m.isSent) "Me" else m.address
                        val whenStr = if (m.dateMs > 0L) fmt.format(java.util.Date(m.dateMs)) else ""
                        appendLine("[$whenStr] $who: ${m.body}")
                    }
                }
            }
            out.writeText(content)
            out
        }
        _shareableBackupFile.value = file
        engine.emitMessage("Exported ${messages.size} message(s) as .${ext.uppercase()}")
    }
}

fun RevBackupViewModel.computeStorageBreakdown(): VaultSpaceBreakdown {
    val ov = overview.value
    val appsBackups = _appsState.value.backups
    val specialBackups = _systemState.value.specialBackups
    val pathBackups = _systemState.value.pathBackups

    val appsBytes = appsBackups.sumOf { it.sizeBytes.coerceAtLeast(0L) }
    val msgList = specialBackups.filter { rec -> rec.categories.any { it in listOf("messages", "rcs") } }
    val callList = specialBackups.filter { rec -> rec.categories.any { it in listOf("call_logs", "contacts", "calendar") } && rec !in msgList }
    val wallList = specialBackups.filter { rec -> rec.categories.any { it in listOf("wallpaper", "wallpapers") } && rec !in msgList && rec !in callList }
    val wifiList = specialBackups.filter { rec -> rec.categories.any { it == "wifi" } && rec !in msgList && rec !in callList && rec !in wallList }
    val otherSpecial = specialBackups.filter { it !in msgList && it !in callList && it !in wallList && it !in wifiList }

    fun estimateSpecialSize(list: List<SpecialBackupRecord>): Long {
        return list.sumOf { rec ->
            val f = File(rec.ref)
            if (f.exists()) folderByteSize(f) else 0L
        }
    }

    val msgBytes = estimateSpecialSize(msgList)
    val callBytes = estimateSpecialSize(callList)
    val wallBytes = estimateSpecialSize(wallList)
    val wifiBytes = estimateSpecialSize(wifiList)
    val otherSpecialBytes = estimateSpecialSize(otherSpecial)
    val foldersBytes = pathBackups.sumOf { it.sizeBytes.coerceAtLeast(0L) }
    val cacheBytes = folderByteSize(getApplication<Application>().cacheDir)

    val statPath = File(ov.backupsDirectory.ifBlank { "/storage/emulated/0" }).let {
        if (it.exists()) it else getApplication<Application>().filesDir
    }
    val (totalDev, freeDev) = runCatching {
        val sf = android.os.StatFs(statPath.absolutePath)
        sf.totalBytes to sf.availableBytes
    }.getOrDefault(0L to ov.freeStorageBytes)

    val categories = listOf(
        VaultSpaceCategory("apps", "Apps", "${appsBackups.size} snapshot(s)", appsBytes, appsBackups.size),
        VaultSpaceCategory("messages", "Messages", "${msgList.size} snapshot(s)", msgBytes, msgList.size),
        VaultSpaceCategory("calls", "Calls", "${callList.size} snapshot(s)", callBytes, callList.size),
        VaultSpaceCategory("folders", "Folders", "${pathBackups.size} backup(s)", foldersBytes, pathBackups.size),
        VaultSpaceCategory("wallpapers", "Wallpapers", "${wallList.size} snapshot(s)", wallBytes, wallList.size),
        VaultSpaceCategory("wifi", "WiFi networks", "${wifiList.size + otherSpecial.size} snapshot(s)", wifiBytes + otherSpecialBytes, wifiList.size + otherSpecial.size),
        VaultSpaceCategory("cache", "Temporary cache", "Safe to clear anytime", cacheBytes, if (cacheBytes > 0L) 1 else 0)
    )
    val installedPkgs = _appsState.value.apps.filter { it.isInstalled }.map { it.packageName }.toSet()
    val orphanSnapshots = appsBackups.filter { it.packageName !in installedPkgs }
    val orphanAppsCount = orphanSnapshots.map { it.packageName }.distinct().size
    val orphanBytes = orphanSnapshots.sumOf { it.sizeBytes.coerceAtLeast(0L) }
    val vaultTotal = (appsBytes + foldersBytes + msgBytes + callBytes + wallBytes + wifiBytes + otherSpecialBytes).coerceAtLeast(ov.backupsSizeBytes)
    return VaultSpaceBreakdown(
        totalDeviceBytes = totalDev,
        freeDeviceBytes = freeDev.coerceAtLeast(ov.freeStorageBytes),
        vaultTotalBytes = vaultTotal,
        cacheBytes = cacheBytes,
        categories = categories,
        orphanedAppsCount = orphanAppsCount,
        orphanedSnapshotsCount = orphanSnapshots.size,
        orphanedBytes = orphanBytes
    )
}

private fun folderByteSize(file: File): Long {
    if (!file.exists()) return 0L
    if (file.isFile) return file.length()
    return runCatching {
        file.walkTopDown().maxDepth(6).filter { it.isFile }.sumOf { it.length() }
    }.getOrDefault(0L)
}

fun RevBackupViewModel.clearAppCache() {
    safeLaunch {
        val freed = withContext(Dispatchers.IO) {
            val dir = getApplication<Application>().cacheDir
            val before = folderByteSize(dir)
            dir.listFiles()?.forEach { child -> runCatching { child.deleteRecursively() } }
            (before - folderByteSize(dir)).coerceAtLeast(0L)
        }
        engine.emitMessage("Cleared temporary cache (${RevFormatters.formatBytes(freed)} freed)")
        refreshAll()
    }
}

fun RevBackupViewModel.cleanSpaceCategory(categoryId: String) {
    when (categoryId) {
        "cache" -> clearAppCache()
        "apps" -> bulkDeleteBackups(
            BulkDeleteOptions(
                keepLatest = true,
                keepProtected = true
            )
        )
        "apps_keep_2" -> bulkDeleteBackups(
            BulkDeleteOptions(
                keepLatest = true,
                keepProtected = true,
                keepMaxPerApp = 2
            )
        )
        "orphans" -> {
            val installedPkgs = _appsState.value.apps.filter { it.isInstalled }.map { it.packageName }.toSet()
            val orphanPkgs = _appsState.value.backups.map { it.packageName }.toSet() - installedPkgs
            if (orphanPkgs.isEmpty()) {
                engine.emitMessage("No backups of uninstalled apps found")
            } else {
                bulkDeleteBackups(
                    BulkDeleteOptions(
                        keepLatest = false,
                        keepProtected = true,
                        packageFilter = orphanPkgs
                    )
                )
            }
        }
        "folders" -> safeLaunch {
            val items = _systemState.value.pathBackups
            var removed = 0
            items.forEach { rec ->
                if (engine.vault.deleteBackup(rec.ref).getOrDefault(false)) removed++
            }
            engine.emitMessage("Deleted $removed folder backup(s)")
            refreshSystemTools()
            refreshAll()
        }
        "messages", "calls", "special" -> safeLaunch {
            val all = _systemState.value.specialBackups
            val targets = when (categoryId) {
                "messages" -> all.filter { r -> r.categories.any { it in listOf("messages", "rcs") } }
                "calls" -> all.filter { r -> r.categories.any { it in listOf("call_logs", "contacts", "calendar") } }
                else -> all.filter { r -> r.categories.none { it in listOf("messages", "rcs", "call_logs", "contacts", "calendar") } }
            }
            var removed = 0
            targets.forEach { rec ->
                if (engine.vault.deleteBackup(rec.ref).getOrDefault(false)) removed++
            }
            engine.emitMessage("Cleaned $removed backup snapshot(s)")
            refreshSystemTools()
            refreshAll()
        }
    }
}

fun RevBackupViewModel.deleteSelectedAppBackups(keepLatest: Boolean = false) {
    val selectedPkgs = _appsState.value.selectedPackages
    if (selectedPkgs.isEmpty()) return
    safeLaunch {
        val byPkg = _appsState.value.backups
            .filter { it.packageName in selectedPkgs }
            .groupBy { it.packageName }
        val targets = byPkg.values.flatMap { list ->
            val sorted = list.sortedByDescending { it.createdAt }
            val candidates = if (keepLatest) sorted.drop(1) else sorted
            candidates.filter { !it.pinned && !it.locked && it.metadataUnlocked }
        }
        if (targets.isEmpty()) {
            val msg = if (keepLatest) {
                "No older backups to delete (latest backups kept for ${selectedPkgs.size} app(s))"
            } else {
                "No unlocked backups found for selected app(s)"
            }
            clearSelection()
            engine.emitMessage(msg)
            return@safeLaunch
        }
        var deleted = 0
        targets.forEach { rec ->
            if (engine.vault.deleteBackup(rec.ref).getOrDefault(false)) deleted++
        }
        clearSelection()
        refreshApps()
        engine.emitMessage(
            if (keepLatest) "Deleted $deleted older backup(s) across ${selectedPkgs.size} app(s) (kept latest)"
            else "Deleted $deleted backup(s) for ${selectedPkgs.size} app(s)"
        )
    }
}

fun RevBackupViewModel.batchUpdateSelectedAppLabels(mode: BatchLabelUpdateMode, labels: List<String>) {
    val selectedPkgs = _appsState.value.selectedPackages
    if (selectedPkgs.isEmpty()) return
    val cleaned = labels.map { it.trim() }.filter { it.isNotBlank() }.distinct()
    safeLaunch {
        val curr = uiPreferences.value.appTags.toMutableMap()
        when (mode) {
            BatchLabelUpdateMode.SET -> {
                selectedPkgs.forEach { pkg ->
                    if (cleaned.isEmpty()) curr.remove(pkg) else curr[pkg] = cleaned
                }
            }
            BatchLabelUpdateMode.ADD -> {
                selectedPkgs.forEach { pkg ->
                    val existing = curr[pkg].orEmpty()
                    val merged = (existing + cleaned).distinctBy { it.lowercase() }
                    if (merged.isNotEmpty()) curr[pkg] = merged
                }
            }
            BatchLabelUpdateMode.CLEAR -> {
                selectedPkgs.forEach { pkg -> curr.remove(pkg) }
            }
        }
        prefsRepo.saveAppTags(curr)
        val count = selectedPkgs.size
        clearSelection()
        val msg = when (mode) {
            BatchLabelUpdateMode.CLEAR -> "Cleared labels from $count app(s)"
            BatchLabelUpdateMode.SET -> "Set labels on $count app(s)"
            BatchLabelUpdateMode.ADD -> "Added labels to $count app(s)"
        }
        engine.emitMessage(msg)
    }
}

fun RevBackupViewModel.batchSetSelectedAppsEnabled(enable: Boolean) {
    val selectedPkgs = _appsState.value.selectedPackages
    if (selectedPkgs.isEmpty()) return
    if (!overview.value.isPrivileged) {
        engine.emitMessage("Root access or Shizuku needed")
        return
    }
    val userId = _appsState.value.selectedUserId
    if (userId < 0) return
    val isRooted = overview.value.isRooted
    val ctx = getApplication<Application>().applicationContext
    val state = if (enable) {
        android.content.pm.PackageManager.COMPONENT_ENABLED_STATE_ENABLED
    } else {
        android.content.pm.PackageManager.COMPONENT_ENABLED_STATE_DISABLED_USER
    }
    safeLaunch {
        val safePkgs = selectedPkgs
            .map { it.trim() }
            .filter { SecurityValidators.isValidPackageName(it) }
        if (safePkgs.isEmpty()) return@safeLaunch
        val succeeded = withContext(Dispatchers.IO) {
            val backend = PrivilegeManager.resolveDaemonBackend(ctx)
            if (backend != null) {
                safePkgs.count { pkg ->
                    com.revbackup.core.daemon.RevDaemonClient.setPackageEnabledState(ctx, backend, pkg, userId, state)
                }
            } else if (isRooted) {
                val subCmd = safePkgs.joinToString(" ; ") { pkg ->
                    if (enable) "pm enable --user $userId $pkg" else "pm disable-user --user $userId $pkg"
                }
                if (com.revbackup.core.privilege.RootShell.execRoot(subCmd, timeoutSec = 45).ok) safePkgs.size else 0
            } else {
                0
            }
        }
        clearSelection()
        refreshApps()
        if (succeeded == safePkgs.size) {
            engine.emitMessage("${if (enable) "Enabled" else "Disabled"} ${safePkgs.size} app(s)")
        } else if (succeeded > 0) {
            engine.emitMessage("${if (enable) "Enabled" else "Disabled"} $succeeded/${safePkgs.size} app(s)")
        } else {
            engine.emitMessage("Some apps could not be ${if (enable) "enabled" else "disabled"}")
        }
    }
}

fun RevBackupViewModel.batchUninstallSelectedApps() {
    val selectedPkgs = _appsState.value.selectedPackages
    if (selectedPkgs.isEmpty()) return
    val selfPkg = getApplication<Application>().packageName
    val targets = _appsState.value.apps.filter {
        it.packageName in selectedPkgs && it.isInstalled && !it.isSystem && it.packageName != selfPkg
    }
    if (targets.isEmpty()) {
        engine.emitMessage("Select at least one installed user app to uninstall")
        return
    }
    val ctx = getApplication<Application>().applicationContext
    if (overview.value.isPrivileged) {
        val userId = _appsState.value.selectedUserId
        if (userId < 0) return
        val isRooted = overview.value.isRooted
        safeLaunch {
            val safePkgs = targets
                .map { it.packageName.trim() }
                .filter { SecurityValidators.isValidPackageName(it) }
            if (safePkgs.isEmpty()) return@safeLaunch
            val succeeded = withContext(Dispatchers.IO) {
                val backend = PrivilegeManager.resolveDaemonBackend(ctx)
                if (backend != null) {
                    safePkgs.count { pkg ->
                        com.revbackup.core.daemon.RevDaemonClient.uninstallPackage(ctx, backend, pkg, userId) == 0
                    }
                } else if (isRooted) {
                    val cmd = safePkgs.joinToString(" ; ") { pkg -> "pm uninstall --user $userId $pkg" }
                    if (com.revbackup.core.privilege.RootShell.execRoot(cmd, timeoutSec = 60).ok) safePkgs.size else 0
                } else {
                    0
                }
            }
            clearSelection()
            refreshApps()
            if (succeeded == safePkgs.size) {
                engine.emitMessage("Uninstalled ${safePkgs.size} user app(s)")
            } else if (succeeded > 0) {
                engine.emitMessage("Uninstalled $succeeded/${safePkgs.size} user app(s)")
            } else {
                engine.emitMessage("Completed uninstall with warnings")
            }
        }
    } else {
        targets.forEach { app ->
            runCatching {
                val intent = Intent(Intent.ACTION_DELETE, Uri.parse("package:${app.packageName}"))
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                ctx.startActivity(intent)
            }
        }
        clearSelection()
    }
}

fun RevBackupViewModel.exportSelectedAppsList(format: String = "txt") {
    val selectedPkgs = _appsState.value.selectedPackages
    val apps = _appsState.value.apps
        .filter { it.packageName in selectedPkgs }
        .sortedBy { it.label.lowercase() }
    if (apps.isEmpty()) {
        engine.emitMessage("Select at least one app to export")
        return
    }
    val tagsMap = uiPreferences.value.appTags
    safeLaunch {
        val ext = format.lowercase().let { if (it in setOf("csv", "json", "txt")) it else "txt" }
        val outFile = withContext(Dispatchers.IO) {
            val file = File(
                getApplication<Application>().cacheDir,
                "revbackup-apps-list-${System.currentTimeMillis()}.$ext"
            )
            val body = when (ext) {
                "json" -> {
                    val arr = org.json.JSONArray()
                    apps.forEach { app ->
                        arr.put(
                            org.json.JSONObject()
                                .put("label", app.label)
                                .put("packageName", app.packageName)
                                .put("versionName", app.versionName)
                                .put("versionCode", app.versionCode)
                                .put("installed", app.isInstalled)
                                .put("system", app.isSystem)
                                .put("backedUp", app.backupCount > 0)
                                .put("labels", org.json.JSONArray(tagsMap[app.packageName].orEmpty()))
                        )
                    }
                    arr.toString(2)
                }
                "csv" -> buildString {
                    appendLine("App Name,Package Name,Version,Version Code,Installed,Backed Up,Labels")
                    apps.forEach { app ->
                        val lbls = tagsMap[app.packageName].orEmpty().joinToString(";")
                        fun esc(s: String) = "\"${s.replace("\"", "\"\"")}\""
                        appendLine(
                            listOf(
                                esc(app.label),
                                esc(app.packageName),
                                esc(app.versionName),
                                app.versionCode.toString(),
                                app.isInstalled.toString(),
                                (app.backupCount > 0).toString(),
                                esc(lbls)
                            ).joinToString(",")
                        )
                    }
                }
                else -> buildString {
                    appendLine("RevBackup Apps List (${apps.size} apps)")
                    appendLine("========================================")
                    apps.forEachIndexed { i, app ->
                        val lbls = tagsMap[app.packageName].orEmpty()
                        val tagSuffix = if (lbls.isNotEmpty()) " [${lbls.joinToString(", ")}]" else ""
                        appendLine("${i + 1}. ${app.label} (${app.packageName}) v${app.versionName}$tagSuffix")
                    }
                }
            }
            file.writeText(body)
            file
        }
        clearSelection()
        _shareableBackupFile.value = outFile
        engine.emitMessage("Exported ${apps.size} app(s) as .${ext.uppercase()}")
    }
}

fun RevBackupViewModel.batchApplyTagsToSelected(tagsRaw: String) {
    val parsed = tagsRaw.split(",").map { it.trim() }.filter { it.isNotBlank() }.distinct()
    batchUpdateSelectedAppLabels(BatchLabelUpdateMode.ADD, parsed)
}

fun RevBackupViewModel.batchToggleExcludeSelected() {
    val selectedPkgs = _appsState.value.selectedPackages
    if (selectedPkgs.isEmpty()) return
    safeLaunch {
        var updatedCfg = _automateState.value.config
        selectedPkgs.forEach { pkg ->
            updatedCfg = engine.system.toggleExcludedPackage(pkg).getOrDefault(updatedCfg)
        }
        _automateState.update { it.copy(config = updatedCfg) }
        clearSelection()
        refreshApps()
        engine.emitMessage("Updated exclusion status for ${selectedPkgs.size} app(s)")
    }
}
