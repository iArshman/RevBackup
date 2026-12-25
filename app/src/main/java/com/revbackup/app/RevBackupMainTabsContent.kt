package com.revbackup.app

import androidx.compose.foundation.shape.RoundedCornerShape

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color as AndroidColor
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.foundation.background
import com.revbackup.app.ui.theme.RevMotion
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.CloudQueue
import androidx.compose.material.icons.outlined.Home
import androidx.compose.material.icons.outlined.Schedule
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.rounded.Cloud
import androidx.compose.material.icons.rounded.Home
import androidx.compose.material.icons.rounded.Schedule
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material3.*
import androidx.compose.runtime.*
import kotlinx.coroutines.launch
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.revbackup.app.ui.components.ActiveOperationsBanner
import com.revbackup.app.ui.components.FloatingNavTab
import com.revbackup.app.ui.components.FullWidthBottomNavBar
import com.revbackup.app.ui.components.M3ButtonSize
import com.revbackup.app.ui.components.M3ButtonStyle
import com.revbackup.app.ui.components.M3ExpressiveButton
import com.revbackup.app.ui.components.M3ExpressiveShapeBadge
import com.revbackup.app.ui.components.M3ExpressiveSnackbarHost
import com.revbackup.app.ui.components.M3ShapeKind
import com.revbackup.app.ui.screens.*
import com.revbackup.app.ui.theme.LocalIsM3Expressive
import com.revbackup.app.ui.theme.ThemePreference
import com.revbackup.app.ui.theme.RevBackupTheme
import com.revbackup.app.ui.theme.emphasizedTypography
import com.revbackup.app.ui.viewmodel.*


@Composable
internal fun RevBackupMainTabsContent(
    tab: Int,
    vm: RevBackupViewModel,
    overview: com.revbackup.core.model.EnvironmentOverview,
    activeOps: List<com.revbackup.core.model.OperationProgress>,
    appsState: AppsUiState,
    systemState: SystemToolsUiState,
    cloudState: CloudUiState,
    automateState: AutomateUiState,
    uiPrefs: com.revbackup.app.data.preferences.UiPreferences,
    shizukuStatus: com.revbackup.core.model.ShizukuStatus,
    healthReport: com.revbackup.core.model.BackupHealthReport?,
    isScanningHealth: Boolean,
    appUpdateState: com.revbackup.app.updater.AppUpdateUiState,
    latestBackupAt: String?,
    onNavigate: (ActiveSubScreen) -> Unit,
    onClearSubs: () -> Unit,
    onSetCurrentTab: (Int) -> Unit,
    onSetSpecialFocus: (SpecialFocusPreset) -> Unit,
    onSetToolInitialTab: (Int) -> Unit,
    onSetSelectedCloudProviderId: (String?) -> Unit,
    onSetEditingCloudDestination: (com.revbackup.core.model.DestinationConfig?) -> Unit,
    onSetBrowsingCloudDestId: (String?) -> Unit,
    onHandleHomeDestination: (HomeDestination) -> Unit
) {
    val context = LocalContext.current
when (tab) {
                                                    0 -> HomeScreen(
                                                        overview = overview,
                                                        userAppsCount = appsState.userAppsCount,
                                                        backedUpAppsCount = appsState.backedUpAppsCount,
                                                        unbackedUserAppsCount = appsState.unbackedUserAppsCount,
                                                        notInstalledBackedUpCount = appsState.notInstalledBackedUpCount,
                                                        updatedAppsCount = appsState.updatedSinceBackupPackages.size,
                                                        destinationsCount = cloudState.destinations.size,
                                                        mountsCount = systemState.sysMounts.size,
                                                        specialCategories = systemState.specialCategories,
                                                        specialBackups = systemState.specialBackups,
                                                        lastBackupAt = latestBackupAt,
                                                        activeOps = activeOps,
                                                        shizukuStatus = shizukuStatus,
                                                        healthReport = healthReport,
                                                        isScanningHealth = isScanningHealth,
                                                        onRunHealthScan = vm::runBackupHealthScan,
                                                        onClearHealthReport = vm::clearHealthReport,
                                                        onRequestShizuku = vm::requestShizukuPermission,
                                                        onAutoRequestShizukuOnce = vm::maybeAutoRequestShizukuOnHomeStart,
                                                        onRefresh = vm::refreshAll,
                                                        onQuickBackup = vm::startQuickBackupUserApps,
                                                        onNavigate = onHandleHomeDestination,
                                                        onCancelOp = vm::cancelOperation,
                                                        onDismissOp = vm::dismissCompletedOp,
                                                        onInspectProgress = vm::openOperationProgressOverlay,
                                                        onVerifyAllBackups = vm::startVerifyAllBackups,
                                                        pinnedQuickActions = uiPrefs.pinnedQuickActions,
                                                        onRunPinnedAction = { key ->
                                                            when (key) {
                                                                "backup_pending" -> onHandleHomeDestination(HomeDestination.APPS_UNBACKED)
                                                                "backup_updated" -> onHandleHomeDestination(HomeDestination.APPS_UPDATED)
                                                                "restore_missing" -> onHandleHomeDestination(HomeDestination.APPS_NOT_INSTALLED)
                                                                "delete_missing" -> vm.deleteMissingAppBackups()
                                                                "sync_cloud" -> { if (RevFeatureFlags.isCloudEnabled) onSetCurrentTab(1) }
                                                                else -> onNavigate(ActiveSubScreen.APPS_QUICK_ACTIONS)
                                                            }
                                                        }
                                                    )
                                                    1 -> if (RevFeatureFlags.isCloudEnabled) CloudUiBridge.CloudTabRoute(
                                                        cloudState = cloudState,
                                                        autoCloudUpload = uiPrefs.autoCloudUpload,
                                                        autoCloudWifiOnly = uiPrefs.autoCloudWifiOnly,
                                                        vm = vm,
                                                        onOpenAddCloud = { onNavigate(ActiveSubScreen.CLOUD_ADD) },
                                                        onEditDestination = { dest ->
                                                            onSetEditingCloudDestination(dest)
                                                            onSetSelectedCloudProviderId(null)
                                                            vm.clearConnectionFlow()
                                                            onNavigate(ActiveSubScreen.CLOUD_SETUP)
                                                        },
                                                        onOpenBrowser = { dest ->
                                                            onSetBrowsingCloudDestId(dest.id)
                                                            val isGdriveCompanion = dest.type.lowercase() in setOf("gdrive", "drive") &&
                                                                cloudState.binaryStatus.companionInstalled
                                                            if (isGdriveCompanion) vm.loadGdriveBackups(dest.id)
                                                            else vm.loadRcloneBackups(dest.id)
                                                            onNavigate(ActiveSubScreen.CLOUD_BROWSER)
                                                        },
                                                        onOpenTelegram = { onNavigate(ActiveSubScreen.TELEGRAM) }
                                                    )
                                                    2 -> SchedulesScreen(
                                                        schedules = automateState.schedules,
                                                        scheduleNotices = automateState.scheduleNotices,
                                                        destinations = cloudState.destinations,
                                                        installedApps = appsState.apps,
                                                        appTags = uiPrefs.appTags,
                                                        appLabelConfigs = automateState.config.appLabelConfigs,
                                                        users = overview.users,
                                                        isRooted = overview.isRooted,
                                                        isPrivileged = overview.isPrivileged,
                                                        config = automateState.config,
                                                        onSave = vm::saveSchedule,
                                                        onDelete = vm::deleteSchedule,
                                                        onRunNow = vm::runScheduleNow,
                                                        onReorderSchedules = vm::reorderSchedules,
                                                        onOpenCloud = { onSetCurrentTab(1) },
                                                        onGrantAllWithPrivilege = { onDone -> vm.grantSelfPermissionsWithPrivilege(onDone) },
                                                        onTriggerTick = vm::triggerSchedulerTick
                                                    )
                                                    3 -> SettingsScreen(
                                                        overview = overview,
                                                        config = automateState.config,
                                                        auditLogs = automateState.auditLogs,
                                                        globalPassSet = automateState.globalPassSet,
                                                        configExports = automateState.configExports,
                                                        uiPreferences = uiPrefs,
                                                        showBackButton = false,
                                                        healthReport = healthReport,
                                                        isScanningHealth = isScanningHealth,
                                                        backedUpAppsCount = appsState.backedUpAppsCount,
                                                        mountsCount = systemState.sysMounts.size,
                                                        shizukuStatus = shizukuStatus,
                                                        onRunHealthScan = vm::runBackupHealthScan,
                                                        onClearHealthReport = vm::clearHealthReport,
                                                        onVerifyAllBackups = vm::startVerifyAllBackups,
                                                        onOpenDeviceBt = {
                                                            onSetToolInitialTab(0)
                                                            onSetSpecialFocus(SpecialFocusPreset.DEVICE_BT)
                                                            onNavigate(ActiveSubScreen.SPECIAL)
                                                        },
                                                        onOpenAdbTree = { onNavigate(ActiveSubScreen.ADB) },
                                                        onOpenUnbackedApps = { onHandleHomeDestination(HomeDestination.APPS_UNBACKED) },
                                                        onOpenCloud = { onSetCurrentTab(1) },
                                                        onRequestShizuku = vm::requestShizukuPermission,
                                                        onSetPreferredAccessMode = vm::setPreferredAccessMode,
                                                        onOpenStoragePicker = { onNavigate(ActiveSubScreen.STORAGE_LOCATION) },
                                                        onOpenActivityLog = { onNavigate(ActiveSubScreen.ACTIVITY_LOG) },
                                                        onOpenSysMount = { onNavigate(ActiveSubScreen.SYS_MOUNT) },
                                                        onOpenAppsSettings = { onNavigate(ActiveSubScreen.SETTINGS_APPS) },
                                                        onOpenMessagesSettings = { onNavigate(ActiveSubScreen.SETTINGS_MESSAGES) },
                                                        onOpenCallLogsSettings = { onNavigate(ActiveSubScreen.SETTINGS_CALL_LOGS) },
                                                        onOpenFolderSettings = { onNavigate(ActiveSubScreen.SETTINGS_FOLDERS) },
                                                        onOpenEncryptionSettings = { onNavigate(ActiveSubScreen.SETTINGS_ENCRYPTION) },
                                                        onOpenManageSpace = { onNavigate(ActiveSubScreen.SETTINGS_MANAGE_SPACE) },
                                                        onOpenHealthCheck = { onNavigate(ActiveSubScreen.SETTINGS_HEALTH) },
                                                        onOpenAdvancedSettings = { onNavigate(ActiveSubScreen.ADVANCED_SETTINGS) },
                                                        onOpenUpdatesAbout = { onNavigate(ActiveSubScreen.UPDATES_ABOUT) },
                                                        onOpenMessagesBackup = {
                                                            onSetToolInitialTab(0)
                                                            onSetSpecialFocus(SpecialFocusPreset.MESSAGES)
                                                            onNavigate(ActiveSubScreen.SPECIAL)
                                                        },
                                                        onOpenFoldersBackup = {
                                                            onSetToolInitialTab(0)
                                                            onNavigate(ActiveSubScreen.PATHS)
                                                        },
                                                        onOpenTelegramCloud = { onNavigate(ActiveSubScreen.TELEGRAM) },
                                                        onUpdateConfig = vm::updateEngineConfig,
                                                        onSetGlobalPassphrase = vm::setGlobalPassphrase,
                                                        onGenerateKeypair = vm::generateKeypair,
                                                        onExportConfig = vm::exportConfig,
                                                        onImportConfig = vm::importConfig,
                                                        onRunMaintenance = vm::runMaintenance,
                                                        onResetEngineData = vm::resetEngineData,
                                                        onSetTheme = vm::setThemePreference,
                                                        onSetThemeStyle = vm::setThemeStyle,
                                                        onSetDynamicColor = vm::setDynamicColor,
                                                        onSetAmoledBlack = vm::setAmoledBlack,
                                                        onSetNotificationSounds = vm::setNotificationSounds,
                                                        onSaveBackupPreset = vm::saveBackupPreset,
                                                        onDeleteBackupPreset = vm::deleteBackupPreset,
                                                        onSaveBackupConfigProfile = vm::saveBackupConfigProfile,
                                                        onDeleteBackupConfigProfile = vm::deleteBackupConfigProfile,
                                                        onUpdateMessagesSettings = vm::updateMessagesBackupSettings,
                                                        onUpdateCallLogsSettings = vm::updateCallLogsBackupSettings,
                                                        onUpdateFolderSettings = vm::updateFolderBackupSettings,
                                                        onDismissSusfsHint = vm::dismissSusfsHint,
                                                        onRestartApp = {
                                                            val launch = context.packageManager.getLaunchIntentForPackage(context.packageName)
                                                            if (launch != null) {
                                                                launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)
                                                                context.startActivity(launch)
                                                            }
                                                        },
                                                        onOpenSwipeActions = { onNavigate(ActiveSubScreen.SWIPE_ACTIONS) },
                                                        onOpenAppLabelConfigs = { onNavigate(ActiveSubScreen.APP_LABEL_CONFIGS) },
                                                        onOpenMultipleBackups = { onNavigate(ActiveSubScreen.MULTIPLE_BACKUPS) },
                                                        onOpenBackupSizeLimits = { onNavigate(ActiveSubScreen.BACKUP_SIZE_LIMITS) },
                                                        onOpenSpecialDataCatalog = { onNavigate(ActiveSubScreen.SPECIAL_DATA_CATALOG) },
                                                        onOpenEncryptionKeyring = { onNavigate(ActiveSubScreen.ENCRYPTION_KEYRING) },
                                                        onOpenLabsTools = { onNavigate(ActiveSubScreen.LABS_TOOLS) },
                                                        onSetReduceMotion = vm::setReduceMotion,
                                                        appUpdateState = appUpdateState,
                                                        onCheckAppUpdate = vm::checkAppUpdate,
                                                        onDownloadAppUpdate = vm::downloadAppUpdate,
                                                        onCancelAppUpdateDownload = vm::cancelAppUpdateDownload,
                                                        onInstallDownloadedUpdate = vm::installDownloadedUpdate
                                                    )
                                                }
}
