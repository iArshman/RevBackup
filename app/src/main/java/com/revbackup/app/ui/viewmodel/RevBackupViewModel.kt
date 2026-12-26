package com.revbackup.app.ui.viewmodel

import android.app.Application
import android.content.pm.PackageInstaller
import android.graphics.Bitmap
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.revbackup.app.RevFeatureFlags
import com.revbackup.app.data.preferences.AppPreferencesRepository
import com.revbackup.app.data.preferences.UiPreferences
import com.revbackup.app.service.AppEngineEnvironmentFactory
import com.revbackup.app.service.PackageChangeReceiver
import com.revbackup.app.service.ScheduleWorker
import com.revbackup.app.updater.AppUpdateUiState
import com.revbackup.core.api.*
import com.revbackup.core.installer.InstallResultBus
import com.revbackup.core.model.*
import com.revbackup.core.privilege.PrivilegeManager
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import javax.inject.Inject

@HiltViewModel
class RevBackupViewModel @Inject constructor(
    application: Application,
    internal val prefsRepo: AppPreferencesRepository,
    val engine: RevEngine
) : AndroidViewModel(application) {

    /** Launch that logs instead of crashing the app on an unexpected exception. */
    internal fun safeLaunch(block: suspend kotlinx.coroutines.CoroutineScope.() -> Unit) =
        viewModelScope.launch(
            kotlinx.coroutines.CoroutineExceptionHandler { _, t ->
                android.util.Log.e("RevVM", "Unhandled error", t)
            },
            block = block
        )

    val overview: StateFlow<EnvironmentOverview> = engine.overview
    val activeOps: StateFlow<List<OperationProgress>> = engine.observeProgress()
    val snackbarMessage: StateFlow<String?> = engine.lastMessage
    val persistedTaskErrors: StateFlow<List<PersistedTaskError>> = engine.system.observePersistedTaskErrors()
    val diagnosticLogs: StateFlow<List<DiagnosticLogEntry>> = engine.system.observeLiveTaskLogs()
    val persistedTaskLogs: StateFlow<List<DiagnosticLogEntry>> =
        engine.system.observeDiagnosticLogs(limit = 1000)
            .map { it.reversed() }
            .stateIn(
                scope = viewModelScope,
                started = SharingStarted.WhileSubscribed(5000),
                initialValue = emptyList()
            )

    val uiPreferences: StateFlow<UiPreferences> = prefsRepo.preferencesFlow.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5000),
        initialValue = UiPreferences()
    )

    internal val _appsState = MutableStateFlow(AppsUiState())
    val appsState: StateFlow<AppsUiState> = _appsState.asStateFlow()

    internal val _systemState = MutableStateFlow(SystemToolsUiState())
    val systemState: StateFlow<SystemToolsUiState> = _systemState.asStateFlow()

    internal val _cloudState = MutableStateFlow(CloudUiState())
    val cloudState: StateFlow<CloudUiState> = _cloudState.asStateFlow()
    internal var oauthPollJob: Job? = null

    internal val _automateState = MutableStateFlow(AutomateUiState())
    val automateState: StateFlow<AutomateUiState> = _automateState.asStateFlow()

    internal val _showOpProgressOverlay = MutableStateFlow(false)
    val showOpProgressOverlay: StateFlow<Boolean> = _showOpProgressOverlay.asStateFlow()

    internal val _shareableBackupFile = MutableStateFlow<File?>(null)
    val shareableBackupFile: StateFlow<File?> = _shareableBackupFile.asStateFlow()

    internal val _shizukuStatus = MutableStateFlow(ShizukuStatus())
    val shizukuStatus: StateFlow<ShizukuStatus> = _shizukuStatus.asStateFlow()

    internal val _healthReport = MutableStateFlow<BackupHealthReport?>(null)
    val healthReport: StateFlow<BackupHealthReport?> = _healthReport.asStateFlow()

    internal val _isScanningHealth = MutableStateFlow(false)
    val isScanningHealth: StateFlow<Boolean> = _isScanningHealth.asStateFlow()

    internal val _appUpdateState = MutableStateFlow<AppUpdateUiState>(AppUpdateUiState.Idle)
    val appUpdateState: StateFlow<AppUpdateUiState> = _appUpdateState.asStateFlow()
    internal val _autoUpdatePopupPending = MutableStateFlow(false)
    val autoUpdatePopupPending: StateFlow<Boolean> = _autoUpdatePopupPending.asStateFlow()
    internal var appUpdateDownloadJob: Job? = null

    private val processedCompletedOpIds = HashSet<String>()
    private var packageChangeReceiver: PackageChangeReceiver? = null
    private var hasAutoRequestedShizukuOnHome = false

    private val shizukuBinderReceivedListener = rikka.shizuku.Shizuku.OnBinderReceivedListener {
        PrivilegeManager.invalidateCache()
        refreshShizukuStatus()
        safeLaunch { engine.probeEnvironment(reattachOps = false) }
    }
    private val shizukuBinderDeadListener = rikka.shizuku.Shizuku.OnBinderDeadListener {
        PrivilegeManager.invalidateCache(clearDaemon = true)
        refreshShizukuStatus()
        safeLaunch { engine.probeEnvironment(reattachOps = false) }
    }
    private val shizukuPermissionResultListener = rikka.shizuku.Shizuku.OnRequestPermissionResultListener { _, _ ->
        PrivilegeManager.invalidateCache()
        refreshShizukuStatus()
        safeLaunch { engine.probeEnvironment(reattachOps = false) }
    }

    init {
        packageChangeReceiver = runCatching {
            PackageChangeReceiver.register(application.applicationContext)
        }.getOrNull()
        safeLaunch {
            PackageChangeReceiver.lastPackageEventMs.drop(1).collect {
                refreshApps()
            }
        }
        ScheduleWorker.enqueuePeriodicHeartbeat(application.applicationContext)
        safeLaunch {
            var initializedFilter = false
            prefsRepo.preferencesFlow.collect { ui ->
                PrivilegeManager.setPreferredMode(ui.preferredAccessMode)
                if (ui.loaded && !initializedFilter) {
                    initializedFilter = true
                    if (ui.showSystemAppsByDefault) {
                        _appsState.update { st ->
                            if (st.filter == AppFilter.USER) st.copy(filter = AppFilter.ALL) else st
                        }
                    }
                }
            }
        }
        safeLaunch {
            engine.vault.observeCachedBackups().collect { cached ->
                _appsState.update { st ->
                    if (cached.isEmpty() && st.isLoading) {
                        st
                    } else {
                        val visible = com.revbackup.core.store.BackupUserFilter.filter(getApplication<Application>(), cached, st.selectedUserId)
                        val grouped = visible.groupBy { it.packageName }
                        val updatedApps = if (st.apps.isEmpty()) st.apps else st.apps.map { app ->
                            val pkgBackups = grouped[app.packageName].orEmpty()
                            val latest = pkgBackups.maxByOrNull { it.createdAt }
                            app.copy(
                                backupCount = pkgBackups.size,
                                latestBackupAt = latest?.createdAt
                            )
                        }
                        val updatedInspected = st.inspectedApp?.let { curr ->
                            updatedApps.firstOrNull { it.packageName == curr.packageName } ?: curr
                        }
                        st.copy(backups = visible, apps = updatedApps, inspectedApp = updatedInspected)
                    }
                }
            }
        }
        safeLaunch {
            engine.observeProgress().collect { ops ->
                val newlyCompleted = ops.filter { it.done && processedCompletedOpIds.add(it.opid) }
                if (newlyCompleted.isNotEmpty()) {
                    refreshApps()
                    refreshSystemTools()
                    refreshCloud()
                    refreshAutomate()
                    engine.probeEnvironment(reattachOps = false)
                }
            }
        }
        safeLaunch {
            engine.vault.observeScheduleNotices().collect { notices ->
                _automateState.update { it.copy(scheduleNotices = notices) }
            }
        }
        refreshAll()
        safeLaunch {
            InstallResultBus.events.collect { ev ->
                if (ev.status == PackageInstaller.STATUS_SUCCESS) {
                    refreshApps()
                }
            }
        }
        runCatching {
            com.revbackup.core.privilege.ShizukuBridge.addBinderListeners(
                onReceived = shizukuBinderReceivedListener,
                onDead = shizukuBinderDeadListener
            )
            rikka.shizuku.Shizuku.addRequestPermissionResultListener(shizukuPermissionResultListener)
        }
    }

    val lastFailedBatchApps: StateFlow<List<AppEntry>> = engine.lastFailedBatchApps

    fun clearMessage() = engine.clearMessage()
    fun licenseText(): String = engine.system.licenseText()
    fun cancelOperation(opid: String) { safeLaunch { engine.cancel(opid) } }
    fun cancelAllOperations() { safeLaunch { engine.cancel(null) } }
    fun retryLastFailedBatch() {
        engine.retryLastFailedBatch()
        _showOpProgressOverlay.value = true
    }
    fun dismissCompletedOp(opid: String) {
        engine.dismissCompletedOp(opid)
        if (activeOps.value.none { !it.done }) {
            _showOpProgressOverlay.value = false
        }
    }
    fun openOperationProgressOverlay() {
        _showOpProgressOverlay.value = true
    }
    fun closeOperationProgressOverlay() {
        _showOpProgressOverlay.value = false
    }
    fun getAppIcon(packageName: String): Bitmap? = engine.getAppIcon(packageName)
    fun getCachedAppIcon(packageName: String): Bitmap? = engine.getCachedAppIcon(packageName)
    suspend fun loadWallpaperPreview(): Bitmap? = engine.vault.loadWallpaperPreview().getOrNull()

    suspend fun loadAppIconAsync(packageName: String): Bitmap? = withContext(Dispatchers.IO) {
        engine.getAppIcon(packageName) ?: run {
            val latestRef = _appsState.value.backups
                .filter { it.packageName == packageName }
                .maxByOrNull { it.createdAt }
                ?.ref
            if (!latestRef.isNullOrBlank()) engine.loadBackupIconBitmap(latestRef) else null
        }
    }

    fun exportBackupForShare(ref: String) {
        safeLaunch {
            engine.vault.exportBackupBundle(ref).onOk { file ->
                _shareableBackupFile.value = file
            }.onErr {
                engine.emitMessage(it.message)
            }
        }
    }

    fun exportDirectoryForShare(ref: String, prefix: String) {
        safeLaunch {
            engine.vault.exportDirectoryForShare(ref, prefix).onOk { file ->
                _shareableBackupFile.value = file
            }.onErr {
                engine.emitMessage(it.message)
            }
        }
    }

    fun consumeShareableBackupFile() {
        _shareableBackupFile.value = null
    }

    fun refreshAll() {
        // Start app list hydration immediately in parallel instead of waiting behind probeEnvironment()
        refreshApps()
        refreshShizukuStatus()
        safeLaunch {
            engine.probeEnvironment()
            refreshSystemTools()
            refreshCloud()
            refreshAutomate()
        }
    }

    fun refreshShizukuStatus() {
        _shizukuStatus.value = engine.system.probeShizukuStatus()
    }

    fun requestShizukuPermission() {
        val requested = engine.system.requestShizukuPermission()
        if (!requested) {
            engine.emitMessage("Start Shizuku app first, then tap Request Permission.")
        }
        refreshShizukuStatus()
    }

    fun maybeAutoRequestShizukuOnHomeStart() {
        if (hasAutoRequestedShizukuOnHome) return
        val ov = overview.value
        if (ov.abi.isBlank() || ov.isRooted) return
        val status = _shizukuStatus.value
        if (status.running && !status.permissionGranted) {
            hasAutoRequestedShizukuOnHome = true
            engine.system.requestShizukuPermission()
        }
    }

    fun grantSelfPermissionsWithPrivilege(onDone: () -> Unit = {}) {
        safeLaunch {
            engine.system.grantSelfPermissionsWithPrivilege().onOk { msg ->
                engine.probeEnvironment(reattachOps = false)
                engine.emitMessage(msg)
                onDone()
            }.onErr { err ->
                engine.emitMessage(err.message)
                onDone()
            }
        }
    }

    fun runBackupHealthScan() {
        if (_isScanningHealth.value) return
        safeLaunch {
            _isScanningHealth.value = true
            val report = engine.vault.runBackupHealthScan(
                apps = _appsState.value.apps,
                backups = _appsState.value.backups,
                destinations = if (RevFeatureFlags.isCloudEnabled) _cloudState.value.destinations else emptyList(),
                shizukuStatus = _shizukuStatus.value
            )
            _healthReport.value = report.getOrNull()
            _isScanningHealth.value = false
        }
    }

    fun clearHealthReport() {
        _healthReport.value = null
    }

    fun installApkBundleUri(uri: Uri) {
        safeLaunch { engine.vault.installApkBundleUri(uri) }
        _showOpProgressOverlay.value = true
    }

    override fun onCleared() {
        runCatching {
            com.revbackup.core.privilege.ShizukuBridge.removeBinderListeners(
                onReceived = shizukuBinderReceivedListener,
                onDead = shizukuBinderDeadListener
            )
            rikka.shizuku.Shizuku.removeRequestPermissionResultListener(shizukuPermissionResultListener)
        }
        runCatching {
            packageChangeReceiver?.let { getApplication<Application>().applicationContext.unregisterReceiver(it) }
        }
        packageChangeReceiver = null
        super.onCleared()
    }
}
