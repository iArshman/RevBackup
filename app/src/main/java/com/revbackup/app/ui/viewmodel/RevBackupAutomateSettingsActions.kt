package com.revbackup.app.ui.viewmodel

import android.app.Application
import com.revbackup.app.BuildConfig
import com.revbackup.app.RevFeatureFlags
import com.revbackup.app.service.BootReceiverController
import com.revbackup.app.service.ExactScheduleAlarmScheduler
import com.revbackup.app.ui.theme.AppThemeStyle
import com.revbackup.app.ui.theme.ThemePreference
import com.revbackup.app.updater.AppReleaseInfo
import com.revbackup.app.updater.AppUpdateManager
import com.revbackup.app.updater.AppUpdateUiState
import com.revbackup.core.api.*
import com.revbackup.core.model.*
import com.revbackup.core.privilege.PrivilegeManager
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.update
import java.io.File

fun RevBackupViewModel.refreshAutomate() {
    safeLaunch {
        val schedules = engine.schedules.loadSchedules().getOrDefault(emptyList())
        val logs = engine.system.loadAuditLog().getOrDefault(emptyList())
        val cfg = engine.system.loadConfig().getOrDefault(AppEngineConfig())
        val exports = engine.system.listConfigExports().getOrDefault(emptyList())
        val prov = engine.system.readProvenanceJson().getOrDefault("")
        val passStatus = engine.vault.getPassphraseStatus().getOrDefault(PassphraseStatus())
        val oldPwds = engine.vault.readOldPasswords().getOrDefault(emptyList())
        val fgsQuota = engine.system.getFgsQuotaStatus().getOrDefault(FgsQuotaStatus(usedMsInLast24h = 0L))
        val savedApks = engine.vault.listSavedApks().getOrDefault(emptyList())
        val verifier = engine.system.checkVerifierHealth().getOrNull()
        val appCtx = getApplication<Application>().applicationContext
        ExactScheduleAlarmScheduler.syncAll(appCtx, schedules)
        BootReceiverController.syncWithSchedules(appCtx, schedules)
        _automateState.update {
            it.copy(
                schedules = schedules,
                auditLogs = logs,
                config = cfg,
                globalPassSet = passStatus.globalSet,
                oldPasswords = oldPwds,
                fgsQuota = fgsQuota,
                savedApks = savedApks,
                verifierHealth = verifier,
                configExports = exports,
                provenanceJson = prov
            )
        }
    }
}

fun RevBackupViewModel.saveSchedule(job: ScheduleJob) {
    safeLaunch {
        engine.schedules.saveSchedule(job).onOk { engine.emitMessage(it) }.onErr { engine.emitMessage(it.message) }
        refreshAutomate()
    }
}

fun RevBackupViewModel.deleteSchedule(id: String) {
    safeLaunch {
        if (engine.schedules.deleteSchedule(id).getOrDefault(false)) {
            engine.emitMessage("Deleted schedule")
            refreshAutomate()
        }
    }
}

fun RevBackupViewModel.reorderSchedules(orderedIds: List<String>) {
    safeLaunch {
        engine.schedules.reorderSchedules(orderedIds)
            .onOk { refreshAutomate() }
            .onErr { engine.emitMessage(it.message) }
    }
}

fun RevBackupViewModel.runScheduleNow(job: ScheduleJob) {
    safeLaunch {
        val msg = engine.schedules.runScheduleNow(job, uiPreferences.value.appTags).let {
            when (it) {
                is RevResult.Ok -> it.value
                is RevResult.Err -> it.error.message
            }
        }
        engine.emitMessage(msg)
        if (activeOps.value.any { !it.done }) _showOpProgressOverlay.value = true
        refreshAutomate()
    }
}

fun RevBackupViewModel.triggerSchedulerTick() {
    safeLaunch {
        val msg = engine.schedules.runScheduledTick(trigger = "manual").let {
            when (it) {
                is RevResult.Ok -> it.value.message
                is RevResult.Err -> it.error.message
            }
        }
        engine.emitMessage(msg)
        if (activeOps.value.any { !it.done }) _showOpProgressOverlay.value = true
        refreshAutomate()
    }
}

fun RevBackupViewModel.exportAuditReport() {
    safeLaunch {
        engine.system.exportAuditLogFile().onOk { file ->
            _automateState.update { it.copy(exportedReportFile = file) }
            engine.emitMessage("Exported audit log to ${file.name}")
        }.onErr {
            engine.emitMessage(it.message)
        }
    }
}

fun RevBackupViewModel.clearAuditLogs() {
    safeLaunch {
        if (engine.system.clearAuditLog().getOrDefault(false)) {
            engine.emitMessage("Activity log cleared")
            refreshAutomate()
        } else {
            engine.emitMessage("Failed to clear log")
        }
    }
}

fun RevBackupViewModel.consumeExportedReportFile() {
    _automateState.update { it.copy(exportedReportFile = null) }
}

fun RevBackupViewModel.updateEngineConfig(transform: (AppEngineConfig) -> AppEngineConfig) {
    safeLaunch {
        val previous = _automateState.value.config
        val updated = transform(previous)
        _automateState.update { it.copy(config = updated) }
        engine.system.saveConfig(updated)
        if (updated.backupsDir != previous.backupsDir) {
            refreshAll()
        }
        engine.emitMessage("Configuration saved")
    }
}

fun RevBackupViewModel.setGlobalPassphrase(passphrase: String) {
    safeLaunch {
        val setNow = engine.vault.setGlobalPassphrase(passphrase).getOrDefault(false)
        val passStatus = engine.vault.getPassphraseStatus().getOrDefault(PassphraseStatus())
        val oldPwds = engine.vault.readOldPasswords().getOrDefault(emptyList())
        _automateState.update { it.copy(globalPassSet = passStatus.globalSet, oldPasswords = oldPwds) }
        engine.emitMessage(
            if (passphrase.isBlank()) "Removed active user password"
            else if (setNow) "Saved user password"
            else "Could not save user password"
        )
    }
}

fun RevBackupViewModel.cleanVerifierHealth() {
    safeLaunch {
        engine.system.cleanVerifierHealth().onOk { engine.emitMessage(it) }.onErr { engine.emitMessage(it.message) }
        refreshAutomate()
    }
}

fun RevBackupViewModel.checkModuleUpdate() {
    checkAppUpdate()
}

fun RevBackupViewModel.checkAppUpdate() {
    _autoUpdatePopupPending.value = false
    if (_appUpdateState.value is AppUpdateUiState.Checking || _appUpdateState.value is AppUpdateUiState.Downloading) return
    safeLaunch {
        _appUpdateState.value = AppUpdateUiState.Checking
        val result = AppUpdateManager.checkForUpdate()
        _appUpdateState.value = result
    }
}

fun RevBackupViewModel.checkAppUpdateSilently() {
    if (_appUpdateState.value !is AppUpdateUiState.Idle) return
    safeLaunch {
        val result = runCatching { AppUpdateManager.checkForUpdate() }.getOrNull()
        if (result is AppUpdateUiState.UpdateAvailable) {
            _appUpdateState.value = result
            _autoUpdatePopupPending.value = true
        }
    }
}

fun RevBackupViewModel.dismissAutoUpdatePopup() {
    _autoUpdatePopupPending.value = false
}

fun RevBackupViewModel.downloadAppUpdate(release: AppReleaseInfo) {
    appUpdateDownloadJob?.cancel()
    appUpdateDownloadJob = safeLaunch {
        _appUpdateState.value = AppUpdateUiState.Downloading(
            release = release,
            downloadedBytes = 0L,
            totalBytes = release.apkSizeBytes
        )
        val result = AppUpdateManager.downloadReleaseApk(
            context = getApplication<Application>().applicationContext,
            release = release,
            onProgress = { downloaded, total ->
                _appUpdateState.value = AppUpdateUiState.Downloading(
                    release = release,
                    downloadedBytes = downloaded,
                    totalBytes = total
                )
            }
        )
        result.onSuccess { apkFile ->
            _appUpdateState.value = AppUpdateUiState.ReadyToInstall(release, apkFile)
            val ctx = getApplication<Application>().applicationContext
            if (AppUpdateManager.canRequestPackageInstalls(ctx)) {
                AppUpdateManager.launchApkInstaller(ctx, apkFile).onFailure { err ->
                    engine.emitMessage(err.message ?: "Unable to open package installer")
                }
            }
        }.onFailure { err ->
            if (err is CancellationException) {
                _appUpdateState.value = AppUpdateUiState.UpdateAvailable(
                    currentVersion = BuildConfig.VERSION_NAME,
                    release = release
                )
            } else {
                _appUpdateState.value = AppUpdateUiState.Error(
                    message = err.message ?: "Failed to download update",
                    releaseUrl = release.htmlUrl
                )
            }
        }
    }
}

fun RevBackupViewModel.cancelAppUpdateDownload() {
    appUpdateDownloadJob?.cancel()
    appUpdateDownloadJob = null
}

fun RevBackupViewModel.installDownloadedUpdate(apkFile: File) {
    val ctx = getApplication<Application>().applicationContext
    if (!AppUpdateManager.canRequestPackageInstalls(ctx)) {
        AppUpdateManager.openInstallPermissionSettings(ctx)
        engine.emitMessage("Allow installing updates from RevBackup, then tap Install again.")
        return
    }
    AppUpdateManager.launchApkInstaller(ctx, apkFile).onFailure { err ->
        engine.emitMessage(err.message ?: "Unable to start package installer")
    }
}

fun RevBackupViewModel.resetEngineData(resetConfig: Boolean, resetBackups: Boolean) {
    safeLaunch {
        engine.system.resetEngineData(resetConfig, resetBackups).onOk { engine.emitMessage(it) }.onErr { engine.emitMessage(it.message) }
        refreshAll()
    }
}

fun RevBackupViewModel.generateKeypair() {
    safeLaunch {
        engine.system.generateAgeKeypair().onOk { engine.emitMessage(it) }.onErr { engine.emitMessage(it.message) }
        refreshAutomate()
    }
}

fun RevBackupViewModel.exportConfig(passphrase: String) {
    safeLaunch {
        engine.system.exportEncryptedConfig(passphrase).onOk { engine.emitMessage(it) }.onErr { engine.emitMessage(it.message) }
        refreshAutomate()
    }
}

fun RevBackupViewModel.importConfig(ref: String, passphrase: String) {
    safeLaunch {
        engine.system.importEncryptedConfig(ref, passphrase).onOk { engine.emitMessage(it) }.onErr { engine.emitMessage(it.message) }
        refreshAutomate()
        refreshCloud()
    }
}

fun RevBackupViewModel.runMaintenance(verb: String) {
    safeLaunch {
        engine.system.runMaintenanceVerb(verb).onOk { engine.emitMessage(it) }.onErr { engine.emitMessage(it.message) }
        refreshAutomate()
    }
}

fun RevBackupViewModel.setThemePreference(theme: ThemePreference) {
    safeLaunch { prefsRepo.setTheme(theme) }
}

fun RevBackupViewModel.setThemeStyle(style: AppThemeStyle) {
    safeLaunch { prefsRepo.setThemeStyle(style) }
}

fun RevBackupViewModel.setDynamicColor(enabled: Boolean) {
    safeLaunch { prefsRepo.setDynamicColor(enabled) }
}

fun RevBackupViewModel.setAmoledBlack(enabled: Boolean) {
    safeLaunch { prefsRepo.setAmoledBlack(enabled) }
}

fun RevBackupViewModel.setNotificationSounds(enabled: Boolean) {
    engine.setNotificationSoundsCached(enabled)
    safeLaunch { prefsRepo.setNotificationSounds(enabled) }
}

fun RevBackupViewModel.setReduceMotion(enabled: Boolean) {
    safeLaunch { prefsRepo.setReduceMotion(enabled) }
}

fun RevBackupViewModel.previewAccessMode(accessMode: String) {
    PrivilegeManager.setPreferredMode(accessMode)
    safeLaunch {
        engine.probeEnvironment()
        refreshShizukuStatus()
    }
}

fun RevBackupViewModel.completeOnboarding(accessMode: String) {
    PrivilegeManager.setPreferredMode(accessMode)
    safeLaunch {
        prefsRepo.completeOnboarding(accessMode)
        refreshAll()
    }
}

fun RevBackupViewModel.setPreferredAccessMode(accessMode: String) {
    PrivilegeManager.setPreferredMode(accessMode)
    safeLaunch {
        prefsRepo.completeOnboarding(accessMode)
        refreshAll()
    }
}

fun RevBackupViewModel.dismissSusfsHint() {
    safeLaunch { prefsRepo.setSusfsHintDismissed(true) }
}

fun RevBackupViewModel.setAutoCloudUpload(enabled: Boolean) {
    safeLaunch {
        val effective = RevFeatureFlags.isCloudEnabled && enabled
        prefsRepo.setAutoCloudUpload(effective)
        val updated = _automateState.value.config.copy(autoCloudUpload = effective)
        _automateState.update { it.copy(config = updated) }
        engine.system.saveConfig(updated)
        if (RevFeatureFlags.isCloudEnabled) {
            engine.emitMessage(if (effective) "New backups will auto-upload to cloud" else "Auto-upload paused")
        }
    }
}

fun RevBackupViewModel.setAutoCloudWifiOnly(enabled: Boolean) {
    safeLaunch {
        prefsRepo.setAutoCloudWifiOnly(enabled)
        val updated = _automateState.value.config.copy(autoCloudWifiOnly = enabled)
        _automateState.update { it.copy(config = updated) }
        engine.system.saveConfig(updated)
    }
}

fun RevBackupViewModel.saveBackupPreset(name: String, items: List<String>) {
    val cleanName = name.trim()
    if (cleanName.isBlank() || items.isEmpty()) return
    safeLaunch {
        val curr = uiPreferences.value.backupPresets
        val next = curr + BackupPreset(
            id = "preset_${System.currentTimeMillis()}",
            name = cleanName,
            items = items.distinct()
        )
        prefsRepo.saveBackupPresets(next)
        engine.emitMessage("Saved backup preset '$cleanName'")
    }
}

fun RevBackupViewModel.saveBackupConfigProfile(profile: BackupConfigProfile) {
    safeLaunch {
        val saved = engine.system.saveBackupProfile(profile).getOrNull()
        if (saved != null) {
            _automateState.update { it.copy(config = saved) }
            engine.emitMessage("Saved backup profile '${profile.name}'")
        }
    }
}

fun RevBackupViewModel.deleteBackupConfigProfile(profileId: String) {
    safeLaunch {
        val saved = engine.system.deleteBackupProfile(profileId).getOrNull()
        if (saved != null) {
            _automateState.update { it.copy(config = saved) }
            engine.emitMessage("Deleted backup profile")
        }
    }
}

fun RevBackupViewModel.deleteBackupPreset(id: String) {
    safeLaunch {
        val next = uiPreferences.value.backupPresets.filterNot { it.id == id }
        prefsRepo.saveBackupPresets(next)
        engine.emitMessage("Removed backup preset")
    }
}

fun RevBackupViewModel.setAppTags(packageName: String, tagsRaw: String) {
    safeLaunch {
        val parsed = tagsRaw.split(",").map { it.trim() }.filter { it.isNotBlank() }.distinct()
        val curr = uiPreferences.value.appTags.toMutableMap()
        if (parsed.isEmpty()) curr.remove(packageName) else curr[packageName] = parsed
        prefsRepo.saveAppTags(curr)
        engine.emitMessage(if (parsed.isEmpty()) "Cleared app tags" else "Saved tags: ${parsed.joinToString(", ")}")
    }
}

fun RevBackupViewModel.selectAppsByTag(tag: String) {
    val pkgs = uiPreferences.value.appTags
        .filterValues { list -> list.any { it.equals(tag, ignoreCase = true) } }
        .keys
    if (pkgs.isEmpty()) {
        engine.emitMessage("No apps tagged #$tag")
        return
    }
    _appsState.update { st ->
        st.copy(
            filter = AppFilter.ALL,
            selectedPackages = pkgs.intersect(st.apps.map { it.packageName }.toSet())
        )
    }
    engine.emitMessage("Selected ${pkgs.size} app(s) tagged #$tag")
}

fun RevBackupViewModel.updateMessagesBackupSettings(
    includeMms: Boolean,
    includeRcs: Boolean,
    portableJson: Boolean,
    maxCount: Int,
    encrypt: Boolean = true
) {
    safeLaunch {
        prefsRepo.updateMessagesBackupSettings(includeMms, includeRcs, portableJson, maxCount, true)
        val updated = _automateState.value.config.copy(
            messagesIncludeMms = includeMms,
            messagesIncludeRcs = includeRcs,
            messagesPortableJson = portableJson,
            messagesMaxBackups = maxCount,
            encryptDataDefault = true
        )
        _automateState.update { it.copy(config = updated) }
        engine.system.saveConfig(updated)
    }
}

fun RevBackupViewModel.updateCallLogsBackupSettings(
    maxCount: Int,
    includeBlocked: Boolean,
    encrypt: Boolean = true
) {
    safeLaunch {
        prefsRepo.updateCallLogsBackupSettings(maxCount, includeBlocked, true)
        val updated = _automateState.value.config.copy(
            callLogsMaxBackups = maxCount,
            callLogsIncludeBlocked = includeBlocked,
            encryptDataDefault = true
        )
        _automateState.update { it.copy(config = updated) }
        engine.system.saveConfig(updated)
    }
}

fun RevBackupViewModel.updateFolderBackupSettings(
    includeHidden: Boolean,
    skipCache: Boolean,
    preserveTimestamps: Boolean,
    encrypt: Boolean = true
) {
    safeLaunch {
        prefsRepo.updateFolderBackupSettings(includeHidden, skipCache, preserveTimestamps, true)
        val updated = _automateState.value.config.copy(
            foldersIncludeHidden = includeHidden,
            foldersSkipCache = skipCache,
            foldersPreserveTimestamps = preserveTimestamps,
            encryptDataDefault = true
        )
        _automateState.update { it.copy(config = updated) }
        engine.system.saveConfig(updated)
    }
}
