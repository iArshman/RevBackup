package com.revbackup.app.ui.viewmodel

import android.app.Application
import android.content.Intent
import android.net.Uri
import com.revbackup.app.data.preferences.AppSwipeAction
import com.revbackup.app.data.preferences.CustomAppLabel
import com.revbackup.core.api.*
import com.revbackup.core.model.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.withContext
import java.io.File

fun RevBackupViewModel.dismissWifiBatchNotice() {
    safeLaunch { prefsRepo.setWifiBatchNoticeDismissed(true) }
}

fun RevBackupViewModel.setSuppressIncompleteMessagesReminder(suppressed: Boolean) {
    safeLaunch { prefsRepo.setSuppressIncompleteMessagesReminder(suppressed) }
}

fun RevBackupViewModel.setSwipeActions(left: List<AppSwipeAction>, right: List<AppSwipeAction>) {
    safeLaunch {
        prefsRepo.setSwipeActions(left, right)
        engine.emitMessage("Updated app swipe actions")
    }
}

fun RevBackupViewModel.addOldPassword(password: String) {
    if (password.isBlank()) return
    safeLaunch {
        engine.vault.addOldPassword(password).onOk { list ->
            _automateState.update { it.copy(oldPasswords = list) }
            engine.emitMessage("Added historical password to keyring")
        }.onErr { engine.emitMessage(it.message) }
    }
}

fun RevBackupViewModel.removeOldPassword(index: Int) {
    safeLaunch {
        engine.vault.removeOldPassword(index).onOk { list ->
            _automateState.update { it.copy(oldPasswords = list) }
            engine.emitMessage("Removed password from keyring")
        }.onErr { engine.emitMessage(it.message) }
    }
}

fun RevBackupViewModel.clearOldPasswords() {
    safeLaunch {
        engine.vault.clearOldPasswords().onOk {
            _automateState.update { it.copy(oldPasswords = emptyList()) }
            engine.emitMessage("Cleared old passwords keyring")
        }
    }
}

fun RevBackupViewModel.bulkDeleteBackups(options: BulkDeleteOptions) {
    safeLaunch {
        engine.vault.bulkDeleteBackups(options).onOk { res ->
            engine.emitMessage(
                "Deleted ${res.deletedCount} snapshot(s) · Freed ${RevFormatters.formatBytes(res.freedBytes)} " +
                    "(kept ${res.keptLatestCount} latest, ${res.skippedProtectedCount} protected)"
            )
            refreshApps()
            refreshAutomate()
        }.onErr { engine.emitMessage(it.message) }
    }
}

fun RevBackupViewModel.saveAppLabelConfig(config: AppLabelConfig) {
    safeLaunch {
        engine.system.saveAppLabelConfig(config).onOk { saved ->
            _automateState.update { it.copy(config = saved) }
            engine.emitMessage("Saved App Config '${config.name}'")
        }.onErr { engine.emitMessage(it.message) }
    }
}

fun RevBackupViewModel.deleteAppLabelConfig(configId: String) {
    safeLaunch {
        engine.system.deleteAppLabelConfig(configId).onOk { saved ->
            _automateState.update { it.copy(config = saved) }
            engine.emitMessage("Deleted App Config")
        }.onErr { engine.emitMessage(it.message) }
    }
}

fun RevBackupViewModel.runAppLabelConfig(config: AppLabelConfig) {
    safeLaunch {
        engine.system.runAppLabelConfig(config, uiPreferences.value.appTags).onOk { msg ->
            engine.emitMessage(msg)
            if (activeOps.value.any { !it.done }) _showOpProgressOverlay.value = true
        }.onErr { engine.emitMessage(it.message) }
    }
}

fun RevBackupViewModel.deleteGmsFilesForApps(packages: List<String>) {
    safeLaunch {
        engine.system.deleteGmsFilesForApps(packages, _appsState.value.selectedUserId).onOk { res ->
            engine.emitMessage("Cleaned ${res.filesDeleted} GMS/FCM file(s) across ${res.packagesProcessed} app(s)")
        }.onErr { engine.emitMessage(it.message) }
    }
}

fun RevBackupViewModel.runRawPackageVisibilityDiagnostic() {
    safeLaunch {
        engine.system.collectRawPackageVisibility().onOk { report ->
            _automateState.update { it.copy(packageVisibilityReport = report) }
            engine.emitMessage("Detected ${report.totalVisible} packages (${report.userAppsCount} user, ${report.systemAppsCount} system)")
        }.onErr { engine.emitMessage(it.message) }
    }
}

fun RevBackupViewModel.runScanLocalAppBackups() {
    safeLaunch {
        engine.system.scanLocalAppBackupsDiagnostic().onOk { report ->
            _automateState.update { it.copy(localBackupScanReport = report) }
            engine.emitMessage("Completed local app backups scan")
        }.onErr { engine.emitMessage(it.message) }
    }
}

fun RevBackupViewModel.clearLocalBackupScanReport() {
    _automateState.update { it.copy(localBackupScanReport = null) }
}

fun RevBackupViewModel.setShowSystemAppsByDefault(enabled: Boolean) {
    safeLaunch {
        prefsRepo.setShowSystemAppsByDefault(enabled)
        val updated = _automateState.value.config.copy(showSystemApps = enabled)
        _automateState.update { it.copy(config = updated) }
        engine.system.saveConfig(updated)
        _appsState.update { st ->
            val nextFilter = when {
                enabled && st.filter == AppFilter.USER -> AppFilter.ALL
                !enabled && st.filter == AppFilter.ALL -> AppFilter.USER
                else -> st.filter
            }
            st.copy(filter = nextFilter)
        }
    }
}

fun RevBackupViewModel.setShowAlphabetFastScroller(enabled: Boolean) {
    safeLaunch {
        prefsRepo.setShowAlphabetFastScroller(enabled)
    }
}

fun RevBackupViewModel.saveCustomLabel(label: CustomAppLabel, previousName: String? = null) {
    safeLaunch {
        prefsRepo.upsertCustomLabel(label, previousName)
        engine.emitMessage("Saved label '${label.name}'")
    }
}

fun RevBackupViewModel.deleteCustomLabel(labelId: String, fallbackName: String? = null) {
    safeLaunch {
        prefsRepo.deleteCustomLabel(labelId, fallbackName)
        engine.emitMessage("Deleted label")
    }
}

fun RevBackupViewModel.assignAppsToLabel(labelName: String, selectedPackages: Set<String>) {
    safeLaunch {
        prefsRepo.assignAppsToLabel(labelName, selectedPackages)
        engine.emitMessage("Assigned '${labelName}' to ${selectedPackages.size} app(s)")
    }
}

fun RevBackupViewModel.clearAllCustomLabels() {
    safeLaunch {
        prefsRepo.clearAllCustomLabels()
        engine.emitMessage("Deleted all labels")
    }
}

fun RevBackupViewModel.toggleAppLabel(packageName: String, labelName: String) {
    safeLaunch {
        val clean = labelName.trim()
        if (clean.isBlank()) return@safeLaunch
        val curr = uiPreferences.value.appTags.toMutableMap()
        val list = curr[packageName].orEmpty().toMutableList()
        val existingIdx = list.indexOfFirst { it.equals(clean, ignoreCase = true) }
        if (existingIdx >= 0) {
            list.removeAt(existingIdx)
        } else {
            list.add(clean)
        }
        if (list.isEmpty()) curr.remove(packageName) else curr[packageName] = list
        prefsRepo.saveAppTags(curr)
    }
}

fun RevBackupViewModel.shareInstalledApk(packageName: String) {
    safeLaunch {
        val res = withContext(Dispatchers.IO) {
            runCatching {
                val pm = getApplication<Application>().packageManager
                val ai = pm.getApplicationInfo(packageName, 0)
                val src = File(ai.sourceDir)
                if (!src.exists()) error("APK file not accessible")
                val safe = packageName.replace(Regex("[^A-Za-z0-9._-]"), "_")
                val out = File(getApplication<Application>().cacheDir, "${safe}.apk")
                src.inputStream().use { inp -> out.outputStream().use { outp -> inp.copyTo(outp, 128 * 1024) } }
                out
            }
        }
        res.onSuccess { apkFile ->
            _shareableBackupFile.value = apkFile
        }.onFailure { err ->
            engine.emitMessage("Could not share APK: ${err.message ?: "unknown error"}")
        }
    }
}

fun RevBackupViewModel.saveImportedApkBundle(uri: Uri) {
    safeLaunch {
        engine.vault.saveImportedApkBundle(uri).onOk { entry ->
            engine.emitMessage("Saved ${entry.fileName} to Saved APKs")
            refreshAutomate()
        }.onErr { engine.emitMessage(it.message) }
    }
}

fun RevBackupViewModel.deleteSavedApk(absolutePath: String) {
    safeLaunch {
        engine.vault.deleteSavedApk(absolutePath).onOk {
            engine.emitMessage("Removed saved APK")
            refreshAutomate()
        }
    }
}

fun RevBackupViewModel.exportPortableSettingsJson() {
    safeLaunch {
        val prefs = uiPreferences.value
        val hostJson = org.json.JSONObject().apply {
            put("theme", prefs.theme.name)
            put("theme_style", prefs.themeStyle.name)
            put("amoled_black", prefs.amoledBlack)
            put("app_tags", org.json.JSONObject(prefs.appTags.mapValues { org.json.JSONArray(it.value) }))
        }.toString()
        engine.system.exportPortableSettingsJson(hostJson).onOk { file ->
            _shareableBackupFile.value = file
            engine.emitMessage("Exported settings JSON: ${file.name}")
        }.onErr { engine.emitMessage(it.message) }
    }
}

fun RevBackupViewModel.importPortableSettingsJson(rawJsonText: String) {
    safeLaunch {
        engine.system.importPortableSettingsJson(rawJsonText).onOk { hostPrefsRaw ->
            runCatching {
                val obj = org.json.JSONObject(hostPrefsRaw)
                obj.optJSONObject("app_tags")?.let { tagsObj ->
                    val map = mutableMapOf<String, List<String>>()
                    val keys = tagsObj.keys()
                    while (keys.hasNext()) {
                        val k = keys.next()
                        val arr = tagsObj.optJSONArray(k) ?: continue
                        val list = (0 until arr.length()).mapNotNull { arr.optString(it).takeIf(String::isNotBlank) }
                        if (list.isNotEmpty()) map[k] = list
                    }
                    if (map.isNotEmpty()) prefsRepo.saveAppTags(map)
                }
            }
            refreshAutomate()
            refreshApps()
            engine.emitMessage("Imported settings bundle")
        }.onErr { engine.emitMessage(it.message) }
    }
}

fun RevBackupViewModel.grantReadRestrictedMessagesAppOp() {
    safeLaunch {
        engine.system.grantReadRestrictedMessagesAppOp()
            .onOk { engine.emitMessage(it) }
            .onErr { engine.emitMessage(it.message) }
    }
}

fun RevBackupViewModel.clearDiagnosticLogs() {
    safeLaunch {
        engine.system.clearDiagnosticLogs()
        engine.emitMessage("Logs cleared")
    }
}

fun RevBackupViewModel.exportDiagnosticLogsForShare() {
    safeLaunch {
        engine.system.exportDiagnosticLogsText(1500).onOk { text ->
            val outFile = File(getApplication<Application>().cacheDir, "revbackup-logs-${System.currentTimeMillis()}.txt")
            outFile.writeText(text)
            _shareableBackupFile.value = outFile
        }.onErr { engine.emitMessage(it.message) }
    }
}

fun RevBackupViewModel.buildShareableHealthReport(report: BackupHealthReport): String =
    engine.vault.buildShareableHealthReport(report)

fun RevBackupViewModel.dismissPersistedTaskError(id: String) = engine.system.dismissPersistedTaskError(id)

fun RevBackupViewModel.clearPersistedTaskErrors() = engine.system.clearPersistedTaskErrors()

fun RevBackupViewModel.loadOfflineMessagesFromBackup(backupRef: String, passphrase: String = "") {
    safeLaunch {
        _automateState.update { it.copy(offlineMessagesLoading = true, offlineMessagesError = null) }
        engine.vault.loadOfflineMessagesFromBackup(backupRef, passphrase).onOk { (threads, byThread) ->
            _automateState.update {
                it.copy(
                    offlineMessageThreads = threads,
                    offlineMessagesByThread = byThread,
                    offlineMessagesLoading = false,
                    offlineMessagesError = null
                )
            }
        }.onErr { err ->
            _automateState.update {
                it.copy(
                    offlineMessagesLoading = false,
                    offlineMessagesError = err.message
                )
            }
        }
    }
}

suspend fun RevBackupViewModel.loadBackupMessagePreviews(
    backupRef: String,
    passphrase: String = ""
): Result<List<MessagePreviewItem>> {
    return when (val res = engine.vault.loadOfflineMessagesFromBackup(backupRef, passphrase)) {
        is RevResult.Ok -> {
            val (threads, byThread) = res.value
            val items = threads.map { t ->
                val latest = byThread[t.threadId]?.lastOrNull()
                MessagePreviewItem(
                    address = t.address.ifBlank { "Unknown" },
                    body = latest?.body ?: t.snippet,
                    dateMs = t.lastDateMs,
                    isSent = latest?.isSent == true,
                    count = t.messageCount.coerceAtLeast(1)
                )
            }
            Result.success(items)
        }
        is RevResult.Err -> {
            Result.failure(IllegalStateException(res.error.message))
        }
    }
}

fun RevBackupViewModel.launchInstalledApp(packageName: String) {
    val ctx = getApplication<Application>().applicationContext
    val intent = ctx.packageManager.getLaunchIntentForPackage(packageName)
    if (intent != null) {
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        runCatching { ctx.startActivity(intent) }
            .onFailure { engine.emitMessage("Could not launch $packageName") }
    } else {
        engine.emitMessage("No launchable activity for $packageName")
    }
}
