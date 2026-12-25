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
internal fun RevBackupSubScreensHost(
    sub: ActiveSubScreen,
    vm: RevBackupViewModel,
    overview: com.revbackup.core.model.EnvironmentOverview,
    appsState: AppsUiState,
    systemState: SystemToolsUiState,
    cloudState: CloudUiState,
    automateState: AutomateUiState,
    uiPrefs: com.revbackup.app.data.preferences.UiPreferences,
    shizukuStatus: com.revbackup.core.model.ShizukuStatus,
    healthReport: com.revbackup.core.model.BackupHealthReport?,
    isScanningHealth: Boolean,
    persistedTaskLogs: List<com.revbackup.core.model.DiagnosticLogEntry>,
    inspectedWallpaperBitmap: android.graphics.Bitmap?,
    selectedCloudProviderId: String?,
    editingCloudDestination: com.revbackup.core.model.DestinationConfig?,
    browsingCloudDestId: String?,
    safCloudTreeLauncher: androidx.activity.result.ActivityResultLauncher<android.net.Uri?>,
    specialFocus: SpecialFocusPreset,
    toolInitialTab: Int,
    licenseText: String,
    onNavigate: (ActiveSubScreen) -> Unit,
    onPopSub: () -> Unit,
    onClearSubs: () -> Unit,
    onSetCurrentTab: (Int) -> Unit,
    onSetSpecialFocus: (SpecialFocusPreset) -> Unit,
    onSetToolInitialTab: (Int) -> Unit,
    onSetInspectedWallpaperBitmap: (android.graphics.Bitmap?) -> Unit,
    onSetPendingSafCloudLabel: (String?) -> Unit,
    onSetSelectedCloudProviderId: (String?) -> Unit,
    onSetEditingCloudDestination: (com.revbackup.core.model.DestinationConfig?) -> Unit,
    onSetBrowsingCloudDestId: (String?) -> Unit,
    onHandleHomeDestination: (HomeDestination) -> Unit
) {
    val context = LocalContext.current
    val clipboard = androidx.compose.ui.platform.LocalClipboardManager.current
                            when (sub) {
                        ActiveSubScreen.GLOBAL_SEARCH -> GlobalSearchScreen(
                            apps = appsState.apps,
                            backups = appsState.backups,
                            pathBackups = systemState.pathBackups,
                            specialBackups = systemState.specialBackups,
                            destinations = cloudState.destinations,
                            schedules = automateState.schedules,
                            appTags = uiPrefs.appTags,
                            isRooted = overview.isRooted,
                            getCachedAppIcon = vm::getCachedAppIcon,
                            loadAppIconAsync = vm::loadAppIconAsync,
                            onBack = { onPopSub() },
                            onInspectApp = { app ->
                                vm.inspectApp(app)
                            },
                            onNavigateHomeDest = onHandleHomeDestination,
                            onOpenSchedules = {
                                onClearSubs()
                                onSetCurrentTab(2)
                            }
                        )
                        ActiveSubScreen.APPS -> AppsScreen(
                            onOpenCloudSyncedApps = { onClearSubs(); onSetCurrentTab(1) },
                            state = appsState,
                            users = overview.users,
                            destinations = cloudState.destinations,
                            isRooted = overview.isRooted,
                            isPrivileged = overview.isPrivileged,
                            engineConfig = automateState.config,
                            presets = uiPrefs.backupPresets,
                            appTags = uiPrefs.appTags,
                            getCachedAppIcon = vm::getCachedAppIcon,
                            loadAppIconAsync = vm::loadAppIconAsync,
                            onBackFromMode = {
                                vm.clearSelection()
                                onPopSub()
                            },
                            onWorkModeTabChange = { tab ->
                                if (tab == 0) {
                                    vm.updateAppFilter(AppFilter.USER)
                                    vm.enterAppsMode(AppsScreenMode.LOCAL_APPS)
                                } else {
                                    vm.enterAppsMode(AppsScreenMode.RESTORE_ALL_APPS)
                                }
                            },
                            onSearchChange = vm::updateSearchQuery,
                            onSearchBarToggle = vm::setSearchBarOpen,
                            onFilterChange = vm::updateAppFilter,
                            onSortChange = vm::updateSortOrder,
                            onApplySortAndFilters = vm::applyAppsSortAndFilters,
                            onUserSelect = vm::refreshApps,
                            onRefresh = { vm.refreshApps() },
                            onToggleSelect = vm::toggleSelectPackage,
                            onSelectAll = vm::selectAllFiltered,
                            onSelectUnbacked = vm::selectUnbackedUpApps,
                            onClearSelection = vm::clearSelection,
                            onInspectApp = vm::inspectApp,
                            onStartBatchBackup = vm::startBatchBackup,
                            onStartBatchRestore = vm::startBatchRestoreForSelected,
                            onToggleExclude = vm::toggleExcludeApp,
                            onApplyInstallSource = vm::applyInstallSource,
                            onMountApp = vm::mountInstalledApp,
                            onSetAppTags = vm::setAppTags,
                            onSelectAppsByTag = vm::selectAppsByTag,
                            onInstallApkBundle = vm::installApkBundleUri,
                            leftSwipeActions = uiPrefs.leftSwipeActions,
                            rightSwipeActions = uiPrefs.rightSwipeActions,
                            customLabels = uiPrefs.customLabels,
                            onManageAppProcess = vm::manageAppProcess,
                            onUninstallAppSilently = vm::uninstallAppSilently,
                            onShareAppApk = vm::shareInstalledApk,
                            onOpenManageLabels = { onNavigate(ActiveSubScreen.MANAGE_APP_LABELS) },
                            onOpenSwipeActionsEditor = { onNavigate(ActiveSubScreen.SWIPE_ACTIONS) },
                            onQuickSwipeBackup = { app ->
                                vm.startSingleBackup(
                                    app,
                                    com.revbackup.core.model.BackupRequest(
                                        packageName = app.packageName,
                                        userId = app.userId,
                                        items = when {
                                            overview.isRooted -> setOf(
                                                com.revbackup.core.model.BackupItemType.APK,
                                                com.revbackup.core.model.BackupItemType.DATA
                                            )
                                            overview.isPrivileged -> setOf(
                                                com.revbackup.core.model.BackupItemType.APK,
                                                com.revbackup.core.model.BackupItemType.PERMISSIONS
                                            )
                                            else -> setOf(com.revbackup.core.model.BackupItemType.APK)
                                        }
                                    )
                                )
                            },
                            showAlphabetFastScroller = uiPrefs.showAlphabetFastScroller,
                            hasCloudConnected = cloudState.destinations.any { it.id != "local" } || cloudState.telegram.loggedIn,
                            onOpenCloudSetup = {
                                onClearSubs()
                                onSetCurrentTab(1)
                            },
                            onEnterBatchMode = { mode ->
                                vm.enterAppsMode(mode, fromBatchMenu = true)
                            },
                            onQuickSelectPackage = vm::startQuickSelectionWithPackage,
                            onExitBatchModeToLocal = vm::exitBatchModeToLocalApps,
                            onDeselectAll = vm::deselectAllFiltered,
                            onStartQuickBatchRestore = vm::startQuickBatchRestore,
                            onBatchDeleteLocalBackups = vm::deleteSelectedAppBackups,
                            onBatchUpdateAppLabels = vm::batchUpdateSelectedAppLabels,
                            onBatchSetAppsEnabled = vm::batchSetSelectedAppsEnabled,
                            onBatchUninstallApps = vm::batchUninstallSelectedApps,
                            onExportAppsList = vm::exportSelectedAppsList
                        )
                        ActiveSubScreen.APPS_QUICK_ACTIONS -> AppsQuickActionsScreen(
                            isRooted = overview.isRooted,
                            shizukuReady = shizukuStatus.permissionGranted,
                            destinations = cloudState.destinations,
                            engineConfig = automateState.config,
                            presets = uiPrefs.backupPresets,
                            unbackedCount = appsState.unbackedUserAppsCount,
                            updatedCount = appsState.updatedSinceBackupPackages.size,
                            backedUpCount = appsState.backedUpAppsCount,
                            missingBackedUpCount = appsState.notInstalledBackedUpCount,
                            onBack = { onPopSub() },
                            onOpenBackupAllApps = { onHandleHomeDestination(HomeDestination.BACKUP_ALL_APPS) },
                            onRunQuickBackup = { scope, destId, template ->
                                vm.startQuickAppActionBackup(scope, destId, template)
                            },
                            onOpenQuickBackupSelection = { scope, destId, asCloudSync ->
                                val count = vm.prepareQuickBackupApps(scope, destId, asCloudSync)
                                if (count == 0) {
                                    val msg = when {
                                        asCloudSync -> "No local app backups found to sync to cloud."
                                        scope == QuickAppsActionScope.PENDING -> "All user apps already have backups on this device."
                                        scope == QuickAppsActionScope.UPDATED -> "No apps have newer installed versions since their last backup."
                                        scope == QuickAppsActionScope.REDO_EXISTING -> "No existing app backups found to redo."
                                        else -> "No matching apps found."
                                    }
                                    vm.emitMessage(msg)
                                } else {
                                    onNavigate(ActiveSubScreen.APPS)
                                }
                            },
                            onRunQuickRestore = { scope, fromCloud ->
                                if (fromCloud && RevFeatureFlags.isCloudEnabled) {
                                    onClearSubs()
                                    onSetCurrentTab(1)
                                } else {
                                    if (vm.prepareQuickRestoreApps(scope) == 0) {
                                        vm.emitMessage("No matching backups found on this device.")
                                    } else {
                                        onNavigate(ActiveSubScreen.APPS)
                                    }
                                }
                            },
                            onDeleteMissingBackups = { fromCloud ->
                                if (fromCloud && RevFeatureFlags.isCloudEnabled) {
                                    onClearSubs()
                                    onSetCurrentTab(1)
                                } else {
                                    vm.deleteMissingAppBackups()
                                }
                            },
                            onOpenAppsList = { onHandleHomeDestination(HomeDestination.APPS) },
                            onOpenEnableDisableApps = {
                                vm.enterAppsMode(AppsScreenMode.ENABLE_DISABLE_APPS, fromBatchMenu = false)
                                onNavigate(ActiveSubScreen.APPS)
                            },
                            onOpenCloudSetup = {
                                onClearSubs()
                                onSetCurrentTab(1)
                            },
                            pinnedKeys = uiPrefs.pinnedQuickActions,
                            onTogglePin = vm::togglePinnedQuickAction
                        )
                        ActiveSubScreen.SPECIAL,
                        ActiveSubScreen.PATHS,
                        ActiveSubScreen.ADB,
                        ActiveSubScreen.SYS_MOUNT -> {
                            val toolPage = when (sub) {
                                ActiveSubScreen.SPECIAL -> SystemToolPage.SPECIAL
                                ActiveSubScreen.PATHS -> SystemToolPage.PATHS
                                ActiveSubScreen.ADB -> SystemToolPage.ADB
                                else -> SystemToolPage.SYS_MOUNT
                            }
                            SystemToolHostScreen(
                                page = toolPage,
                                specialFocus = specialFocus,
                                initialTab = toolInitialTab,
                                installedApps = appsState.apps,
                                state = systemState,
                                bookmarks = uiPrefs.folderBookmarks,
                                isRooted = overview.isRooted,
                                isPrivileged = overview.isPrivileged,
                                hasCloudConnected = cloudState.destinations.any { it.id != "local" } || cloudState.telegram.loggedIn,
                                onOpenCloudSetup = {
                                    onClearSubs()
                                    onSetCurrentTab(1)
                                },
                                onBack = { onPopSub() },
                                onRefresh = vm::refreshSystemTools,
                                onStartSpecialBackup = vm::startSpecialBackup,
                                onStartSpecialRestore = vm::startSpecialRestore,
                                loadBackupMessagePreviews = vm::loadBackupMessagePreviews,
                                onStartSpecialBackupFiltered = { cats, comp, pass, portable, pick, destId, addrs, calls ->
                                    vm.startSpecialBackup(cats, comp, pass, portable, pick, destId, addrs, calls)
                                },
                                onStartSpecialRestoreFiltered = { ref, cats, pass, addrs, calls ->
                                    vm.startSpecialRestore(ref, cats, pass, addrs, calls)
                                },
                                onDeleteSpecialBackup = vm::deleteSpecialBackup,
                                onShareSpecialBackup = { ref -> vm.exportDirectoryForShare(ref, "phone_data") },
                                onBrowseDirectory = vm::browseDirectory,
                                onCreateDirectory = vm::createDirectory,
                                onStartPathBackup = vm::startPathBackup,
                                onStartPathRestore = vm::startPathRestore,
                                onDeletePathBackup = vm::deletePathBackup,
                                onSharePathBackup = { ref -> vm.exportDirectoryForShare(ref, "folder_backup") },
                                onAddLocalBookmark = vm::addLocalFolderBookmark,
                                onRemoveBookmark = vm::removeFolderBookmark,
                                onBackupBookmark = vm::backupBookmarkedFolder,
                                onLoadMessagePreviews = vm::loadMessagePreviews,
                                onLoadCallLogPreviews = vm::loadCallLogPreviews,
                                onLoadWifiNetworks = vm::loadRootWifiNetworks,
                                isDefaultSmsApp = vm::isDefaultSmsApp,
                                onBrowseAdb = vm::browseAdbPath,
                                onToggleAdbSelection = vm::toggleAdbSelection,
                                onMeasureAdbPath = vm::measureAdbPath,
                                onLoadAdbIndex = vm::loadAdbIndex,
                                onStartAdbBackup = vm::startAdbBackup,
                                onStartAdbRestore = vm::startAdbRestore,
                                onMountInstalledApp = vm::mountInstalledApp,
                                onMountSideloadedApk = vm::mountSideloadedApk,
                                onUnmountApp = vm::unmountApp,
                                onSysMountMaintenance = vm::runSysMountMaintenance,
                                loadWallpaperPreview = vm::loadWallpaperPreview,
                                wifiBatchNoticeDismissed = uiPrefs.wifiBatchNoticeDismissed,
                                onDismissWifiBatchNotice = vm::dismissWifiBatchNotice,
                                onGrantRcsAppOp = vm::grantReadRestrictedMessagesAppOp,
                                onOpenOfflineMessages = { onNavigate(ActiveSubScreen.OFFLINE_MESSAGES) },
                                onOpenWallpaperViewer = { bmp ->
                                    onSetInspectedWallpaperBitmap(bmp)
                                    onNavigate(ActiveSubScreen.WALLPAPER_VIEWER)
                                },
                                pathsContent = {
                                    PathsExplorerScreen(
                                        initialTab = toolInitialTab,
                                        volumes = systemState.volumes,
                                        currentPath = systemState.currentBrowsePath,
                                        parentPath = systemState.parentBrowsePath,
                                        entries = systemState.directoryEntries,
                                        backups = systemState.pathBackups,
                                        bookmarks = uiPrefs.folderBookmarks,
                                        isRooted = overview.isRooted,
                                        hasCloudConnected = cloudState.destinations.any { it.id != "local" } || cloudState.telegram.loggedIn,
                                        onOpenCloudSetup = {
                                            onClearSubs()
                                            onSetCurrentTab(1)
                                        },
                                        onBack = { onPopSub() },
                                        onBrowse = vm::browseDirectory,
                                        onCreateDir = vm::createDirectory,
                                        onStartBackup = vm::startPathBackup,
                                        onStartRestore = vm::startPathRestore,
                                        onDeleteBackup = vm::deletePathBackup,
                                        onShareBackup = { ref -> vm.exportDirectoryForShare(ref, "folder_backup") },
                                        onAddLocalBookmark = vm::addLocalFolderBookmark,
                                        onRemoveBookmark = vm::removeFolderBookmark,
                                        onBackupBookmark = vm::backupBookmarkedFolder
                                    )
                                }
                            )
                        }
                        ActiveSubScreen.MIGRATE -> {
                            val messagesBackupsCount = systemState.specialBackups.count { rec ->
                                rec.categories.any { it == "messages" || it == "rcs" }
                            }
                            val contactsBackupsCount = systemState.specialBackups.count { rec ->
                                rec.categories.any { it == "contacts" || it == "call_logs" || it == "calendar" }
                            }
                            MigrateScreen(
                                backups = appsState.backups,
                                specialBackupsCount = systemState.specialBackups.size,
                                pathBackupsCount = systemState.pathBackups.size,
                                messagesBackupsCount = messagesBackupsCount,
                                contactsBackupsCount = contactsBackupsCount,
                                notInstalledCount = appsState.notInstalledBackedUpCount,
                                isRooted = overview.isRooted,
                                isPrivileged = overview.isPrivileged,
                                onBack = { onPopSub() },
                                onOpenRestoreApps = {
                                    vm.enterAppsMode(AppsScreenMode.RESTORE_ALL_APPS)
                                    onNavigate(ActiveSubScreen.APPS)
                                },
                                onOpenUninstalledApps = { onHandleHomeDestination(HomeDestination.APPS_NOT_INSTALLED) },
                                onOpenRestoreMessages = { onHandleHomeDestination(HomeDestination.RESTORE_MESSAGES) },
                                onOpenRestoreContacts = { onHandleHomeDestination(HomeDestination.RESTORE_CONTACTS) },
                                onOpenRestoreFolders = { onHandleHomeDestination(HomeDestination.RESTORE_FOLDERS) },
                                onOpenCloud = {
                                    onClearSubs()
                                    onSetCurrentTab(1)
                                },
                                onOpenPhoneData = {
                                    onSetSpecialFocus(SpecialFocusPreset.ALL)
                                    onSetToolInitialTab(1)
                                    onNavigate(ActiveSubScreen.SPECIAL)
                                },
                                onBatchRestoreLatest = { pass, spoof, newPhoneSafe ->
                                    val backedPkgs = appsState.backups.map { it.packageName }.toSet()
                                    backedPkgs.forEach { if (!appsState.selectedPackages.contains(it)) vm.toggleSelectPackage(it) }
                                    vm.startBatchRestoreForSelected(
                                        passphrase = pass,
                                        spoofInstaller = overview.isRooted && spoof,
                                        includeSsaid = overview.isRooted && !newPhoneSafe,
                                        includeNetpolicy = overview.isRooted && !newPhoneSafe
                                    )
                                    onClearSubs()
                                },
                                onInstallApkBundle = vm::installApkBundleUri
                            )
                        }
                        ActiveSubScreen.ACTIVITY_LOG -> ActivityLogScreen(
                            logs = automateState.auditLogs,
                            taskLogs = persistedTaskLogs,
                            onBack = { onPopSub() },
                            onExport = vm::exportAuditReport,
                            onExportTaskLogs = vm::exportDiagnosticLogsForShare,
                            onPrune = { vm.runMaintenance("log-prune") },
                            onClearLogs = vm::clearAuditLogs,
                            onClearTaskLogs = vm::clearDiagnosticLogs
                        )
                        ActiveSubScreen.CLOUD_ADD -> CloudUiBridge.CloudAddStorageRoute(
                            cloudState = cloudState,
                            onLaunchSafFolder = { label ->
                                onSetPendingSafCloudLabel(label)
                                runCatching { safCloudTreeLauncher.launch(null) }
                            },
                            onOpenTelegram = { onNavigate(ActiveSubScreen.TELEGRAM) },
                            onOpenProviderSetup = { providerId ->
                                onSetSelectedCloudProviderId(providerId)
                                onSetEditingCloudDestination(null)
                                vm.clearConnectionFlow()
                                onNavigate(ActiveSubScreen.CLOUD_SETUP)
                            },
                            onBack = { onPopSub() }
                        )
                        ActiveSubScreen.CLOUD_SETUP -> CloudUiBridge.CloudSetupRoute(
                            selectedProviderId = selectedCloudProviderId,
                            existingDest = editingCloudDestination,
                            cloudState = cloudState,
                            isRooted = overview.isRooted,
                            vm = vm,
                            onBack = { onPopSub() },
                            onDone = { onClearSubs() },
                            onLaunchSafFolder = { label ->
                                onSetPendingSafCloudLabel(label)
                                runCatching { safCloudTreeLauncher.launch(null) }
                            }
                        )
                        ActiveSubScreen.CLOUD_BROWSER -> CloudUiBridge.CloudBrowserRoute(
                            browsingDestId = browsingCloudDestId,
                            cloudState = cloudState,
                            vm = vm,
                            onOpenRestoreApps = { onNavigate(ActiveSubScreen.APPS) },
                            onBack = { onPopSub() }
                        )
                        ActiveSubScreen.TELEGRAM -> CloudUiBridge.TelegramRoute(
                            cloudState = cloudState,
                            vm = vm,
                            onBack = { onPopSub() }
                        )
                        ActiveSubScreen.STORAGE_LOCATION -> StorageLocationScreen(
                            currentPath = automateState.config.backupsDir.ifBlank { overview.backupsDirectory },
                            freeBytes = overview.freeStorageBytes,
                            volumes = systemState.volumes,
                            currentBrowsePath = systemState.currentBrowsePath,
                            parentBrowsePath = systemState.parentBrowsePath,
                            directoryEntries = systemState.directoryEntries,
                            onBrowseDirectory = vm::browseDirectory,
                            onCreateDirectory = vm::createDirectory,
                            onBack = { onPopSub() },
                            onSelectPath = { path ->
                                vm.updateEngineConfig { it.copy(backupsDir = path) }
                            },
                            vaultSizeBytes = overview.backupsSizeBytes,
                            totalBytes = overview.totalStorageBytes
                        )
                        ActiveSubScreen.ADVANCED_SETTINGS -> AdvancedSettingsScreen(
                            overview = overview,
                            config = automateState.config,
                            mountsCount = systemState.sysMounts.size,
                            binaryStatus = cloudState.binaryStatus,
                            isInstallingRclone = cloudState.isInstallingRclone,
                            verifierHealth = automateState.verifierHealth,
                            onBack = { onPopSub() },
                            onOpenSysMount = { onNavigate(ActiveSubScreen.SYS_MOUNT) },
                            onOpenAdbTree = { onNavigate(ActiveSubScreen.ADB) },
                            onOpenDeviceBt = {
                                onSetToolInitialTab(0)
                                onSetSpecialFocus(SpecialFocusPreset.DEVICE_BT)
                                onNavigate(ActiveSubScreen.SPECIAL)
                            },
                            onOpenStoragePicker = { onNavigate(ActiveSubScreen.STORAGE_LOCATION) },
                            onFetchCloudBinaries = vm::fetchCloudBinaries,
                            onInstallGdriveCompanion = vm::installGdriveCompanion,
                            onCleanVerifier = vm::cleanVerifierHealth,
                            onVerifyAllBackups = vm::startVerifyAllBackups,
                            cloudEnginesContent = {
                                CloudUiBridge.CloudEnginesSection(
                                    status = cloudState.binaryStatus,
                                    isInstallingRclone = cloudState.isInstallingRclone,
                                    onFetchCloudBinaries = vm::fetchCloudBinaries,
                                    onInstallGdriveCompanion = vm::installGdriveCompanion
                                )
                            }
                        )
                        ActiveSubScreen.UPDATES_ABOUT -> UpdatesAboutScreen(
                            overview = overview,
                            verifierHealth = automateState.verifierHealth,
                            moduleUpdateInfo = automateState.moduleUpdateInfo,
                            provenanceJson = automateState.provenanceJson,
                            licenseText = licenseText,
                            onBack = { onPopSub() },
                            onCheckUpdate = vm::checkModuleUpdate,
                            onCleanVerifier = vm::cleanVerifierHealth
                        )
                        ActiveSubScreen.SETTINGS_APPS -> AppBackupSettingsScreen(
                            overview = overview,
                            config = automateState.config,
                            presets = uiPrefs.backupPresets,
                            showSystemApps = uiPrefs.showSystemAppsByDefault,
                            showAlphabetFastScroller = uiPrefs.showAlphabetFastScroller,
                            leftSwipeActions = uiPrefs.leftSwipeActions,
                            rightSwipeActions = uiPrefs.rightSwipeActions,
                            onSetShowSystemApps = vm::setShowSystemAppsByDefault,
                            onSetShowAlphabetFastScroller = vm::setShowAlphabetFastScroller,
                            onOpenSwipeActions = { onNavigate(ActiveSubScreen.SWIPE_ACTIONS) },
                            onOpenManageLabels = { onNavigate(ActiveSubScreen.MANAGE_APP_LABELS) },
                            onOpenCustomConfigs = { onNavigate(ActiveSubScreen.APP_LABEL_CONFIGS) },
                            onOpenBlacklist = { onNavigate(ActiveSubScreen.BLACKLIST_SETTINGS) },
                            onOpenMultipleBackups = { onNavigate(ActiveSubScreen.MULTIPLE_BACKUPS) },
                            onOpenEncryption = { onNavigate(ActiveSubScreen.SETTINGS_ENCRYPTION) },
                            onOpenRestoreSpecialData = { onNavigate(ActiveSubScreen.SPECIAL_DATA_CATALOG) },
                            onOpenSizeLimits = { onNavigate(ActiveSubScreen.BACKUP_SIZE_LIMITS) },
                            onUpdateConfig = vm::updateEngineConfig,
                            onSavePreset = vm::saveBackupPreset,
                            onDeletePreset = vm::deleteBackupPreset,
                            onSaveProfile = vm::saveBackupConfigProfile,
                            onDeleteProfile = vm::deleteBackupConfigProfile,
                            onBack = { onPopSub() }
                        )
                        ActiveSubScreen.SETTINGS_MESSAGES -> MessagesBackupSettingsScreen(
                            includeMms = automateState.config.messagesIncludeMms,
                            includeRcs = automateState.config.messagesIncludeRcs,
                            portableJson = automateState.config.messagesPortableJson,
                            maxCount = automateState.config.messagesMaxBackups,
                            encrypt = true,
                            isRooted = overview.isRooted,
                            encryptionStrategy = automateState.config.encryptionPasswordStrategy,
                            onOpenEncryption = { onNavigate(ActiveSubScreen.SETTINGS_ENCRYPTION) },
                            onSave = vm::updateMessagesBackupSettings,
                            onBack = { onPopSub() }
                        )
                        ActiveSubScreen.SETTINGS_CALL_LOGS -> CallLogsBackupSettingsScreen(
                            maxCount = automateState.config.callLogsMaxBackups,
                            includeBlocked = automateState.config.callLogsIncludeBlocked,
                            encrypt = true,
                            encryptionStrategy = automateState.config.encryptionPasswordStrategy,
                            onOpenEncryption = { onNavigate(ActiveSubScreen.SETTINGS_ENCRYPTION) },
                            onSave = vm::updateCallLogsBackupSettings,
                            onBack = { onPopSub() }
                        )
                        ActiveSubScreen.SETTINGS_FOLDERS -> FolderBackupSettingsScreen(
                            config = automateState.config,
                            includeHidden = automateState.config.foldersIncludeHidden,
                            skipCache = automateState.config.foldersSkipCache,
                            preserveTimestamps = automateState.config.foldersPreserveTimestamps,
                            encrypt = true,
                            onOpenEncryption = { onNavigate(ActiveSubScreen.SETTINGS_ENCRYPTION) },
                            onUpdateConfig = vm::updateEngineConfig,
                            onSave = vm::updateFolderBackupSettings,
                            onBack = { onPopSub() }
                        )
                        ActiveSubScreen.SETTINGS_ENCRYPTION -> EncryptionSettingsScreen(
                            isRooted = overview.isRooted,
                            config = automateState.config,
                            globalPassSet = automateState.globalPassSet,
                            onUpdateConfig = vm::updateEngineConfig,
                            onSetGlobalPassphrase = vm::setGlobalPassphrase,
                            onGenerateKeypair = vm::generateKeypair,
                            onOpenKeyring = { onNavigate(ActiveSubScreen.ENCRYPTION_KEYRING) },
                            onBack = { onPopSub() }
                        )
                        ActiveSubScreen.SETTINGS_MANAGE_SPACE -> {
                            val spaceBreakdown = remember(
                                overview,
                                appsState.backups,
                                systemState.specialBackups,
                                systemState.pathBackups
                            ) {
                                vm.computeStorageBreakdown()
                            }
                            ManageSpaceScreen(
                                overview = overview,
                                config = automateState.config,
                                susfsHintDismissed = uiPrefs.susfsHintDismissed,
                                onDismissSusfsHint = vm::dismissSusfsHint,
                                onRunMaintenance = vm::runMaintenance,
                                onResetEngineData = vm::resetEngineData,
                                onBack = { onPopSub() },
                                breakdown = spaceBreakdown,
                                onCleanCategory = vm::cleanSpaceCategory,
                                onOpenBulkDelete = { onNavigate(ActiveSubScreen.MULTIPLE_BACKUPS) }
                            )
                        }
                        ActiveSubScreen.SETTINGS_HEALTH -> BackupHealthScreen(
                            report = healthReport,
                            isScanning = isScanningHealth,
                            onRescan = vm::runBackupHealthScan,
                            onActionFix = { route ->
                                onPopSub()
                                when (route) {
                                    "backup_missing" -> onHandleHomeDestination(HomeDestination.APPS_UNBACKED)
                                    "backup_updated" -> onHandleHomeDestination(HomeDestination.APPS_UPDATED)
                                    "open_install_settings" -> {
                                        runCatching {
                                            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                                                context.startActivity(
                                                    Intent(
                                                        android.provider.Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                                                        android.net.Uri.parse("package:${context.packageName}")
                                                    )
                                                )
                                            }
                                        }
                                    }
                                    "open_battery_settings" -> {
                                        runCatching {
                                            context.startActivity(Intent(android.provider.Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))
                                        }
                                    }
                                    "request_shizuku" -> {
                                        if (shizukuStatus.running && !shizukuStatus.permissionGranted) vm.requestShizukuPermission()
                                    }
                                    "open_storage_location" -> onNavigate(ActiveSubScreen.STORAGE_LOCATION)
                                    "open_cloud" -> {
                                        if (RevFeatureFlags.isCloudEnabled) {
                                            onClearSubs()
                                            onSetCurrentTab(1)
                                        }
                                    }
                                    else -> Unit
                                }
                            },
                            onCopyReport = {
                                healthReport?.let { rep ->
                                    clipboard.setText(androidx.compose.ui.text.AnnotatedString(vm.buildShareableHealthReport(rep)))
                                    vm.emitMessage("Health report copied to clipboard")
                                }
                            },
                            onShareReport = {
                                healthReport?.let { rep ->
                                    val text = vm.buildShareableHealthReport(rep)
                                    val send = Intent(Intent.ACTION_SEND).apply {
                                        type = "text/plain"
                                        putExtra(Intent.EXTRA_SUBJECT, "RevBackup Health Report")
                                        putExtra(Intent.EXTRA_TEXT, text)
                                    }
                                    runCatching { context.startActivity(Intent.createChooser(send, "Share diagnostic report")) }
                                }
                            },
                            onOpenStorageLocation = { onNavigate(ActiveSubScreen.STORAGE_LOCATION) },
                            onBack = { onPopSub() }
                        )
                        ActiveSubScreen.SWIPE_ACTIONS -> SwipeActionsEditorScreen(
                            leftActions = uiPrefs.leftSwipeActions,
                            rightActions = uiPrefs.rightSwipeActions,
                            onSave = { left, right ->
                                vm.setSwipeActions(left, right)
                            },
                            onBack = { onPopSub() }
                        )
                        ActiveSubScreen.OFFLINE_MESSAGES -> OfflineMessagesViewerScreen(
                            specialBackups = systemState.specialBackups,
                            threads = automateState.offlineMessageThreads,
                            messagesByThread = automateState.offlineMessagesByThread,
                            isLoading = automateState.offlineMessagesLoading,
                            error = automateState.offlineMessagesError,
                            onLoadBackup = vm::loadOfflineMessagesFromBackup,
                            onBack = { onPopSub() },
                            onExportThread = vm::exportOfflineThread
                        )
                        ActiveSubScreen.WALLPAPER_VIEWER -> WallpaperViewerScreen(
                            bitmap = inspectedWallpaperBitmap,
                            title = "Wallpaper Preview",
                            onBack = { onPopSub() },
                            onApplyWallpaper = vm::applyWallpaperFromBackup
                        )
                        ActiveSubScreen.ENCRYPTION_KEYRING -> EncryptionKeyringScreen(
                            globalPassSet = automateState.globalPassSet,
                            oldPasswords = automateState.oldPasswords,
                            config = automateState.config,
                            onSetGlobalPassphrase = vm::setGlobalPassphrase,
                            onAddOldPassword = vm::addOldPassword,
                            onRemoveOldPassword = vm::removeOldPassword,
                            onClearOldPasswords = vm::clearOldPasswords,
                            onUpdateConfig = vm::updateEngineConfig,
                            onBack = { onPopSub() }
                        )
                        ActiveSubScreen.MULTIPLE_BACKUPS -> MultipleBackupsStrategyScreen(
                            config = automateState.config,
                            totalBackupsCount = appsState.backups.size,
                            onUpdateConfig = vm::updateEngineConfig,
                            onBulkDelete = vm::bulkDeleteBackups,
                            onBack = { onPopSub() }
                        )
                        ActiveSubScreen.SPECIAL_DATA_CATALOG -> SpecialDataCatalogScreen(
                            config = automateState.config,
                            isRooted = overview.isRooted,
                            isPrivileged = overview.isPrivileged,
                            onUpdateConfig = vm::updateEngineConfig,
                            onBack = { onPopSub() }
                        )
                        ActiveSubScreen.BACKUP_SIZE_LIMITS -> BackupSizeLimitsScreen(
                            limits = automateState.config.perPartSizeLimits,
                            onSaveLimits = { lim ->
                                vm.updateEngineConfig { it.copy(perPartSizeLimits = lim) }
                                onPopSub()
                            },
                            onBack = { onPopSub() }
                        )
                        ActiveSubScreen.APP_LABEL_CONFIGS -> AppLabelConfigsScreen(
                            configs = automateState.config.appLabelConfigs,
                            availableLabels = (uiPrefs.customLabels.map { it.name } + uiPrefs.appTags.values.flatten())
                                .map { it.trim() }
                                .filter { it.isNotBlank() }
                                .distinctBy { it.lowercase() }
                                .sorted(),
                            isRooted = overview.isRooted,
                            onSaveConfig = vm::saveAppLabelConfig,
                            onDeleteConfig = vm::deleteAppLabelConfig,
                            onRunConfig = vm::runAppLabelConfig,
                            onBack = { onPopSub() }
                        )
                        ActiveSubScreen.LABS_TOOLS -> LabsToolsScreen(
                            isRooted = overview.isRooted,
                            isPrivileged = overview.isPrivileged,
                            config = automateState.config,
                            apps = appsState.apps,
                            savedApks = automateState.savedApks,
                            visibilityReport = automateState.packageVisibilityReport,
                            localScanReport = automateState.localBackupScanReport,
                            onUpdateConfig = vm::updateEngineConfig,
                            onRunVisibilityCheck = vm::runRawPackageVisibilityDiagnostic,
                            onScanLocalBackups = vm::runScanLocalAppBackups,
                            onClearLocalScanReport = vm::clearLocalBackupScanReport,
                            onDeleteGmsForApps = vm::deleteGmsFilesForApps,
                            onSaveApkBundle = vm::saveImportedApkBundle,
                            onInstallApkUri = vm::installApkBundleUri,
                            onDeleteSavedApk = vm::deleteSavedApk,
                            onExportSettingsJson = vm::exportPortableSettingsJson,
                            onImportSettingsJson = vm::importPortableSettingsJson,
                            onBack = { onPopSub() }
                        )
                        ActiveSubScreen.MANAGE_APP_LABELS -> ManageAppLabelsScreen(
                            customLabels = uiPrefs.customLabels,
                            appTags = uiPrefs.appTags,
                            apps = appsState.apps,
                            onSaveLabel = vm::saveCustomLabel,
                            onAssignAppsToLabel = vm::assignAppsToLabel,
                            onDeleteLabel = vm::deleteCustomLabel,
                            onDeleteAllLabels = vm::clearAllCustomLabels,
                            onBack = { onPopSub() }
                        )
                        ActiveSubScreen.BLACKLIST_SETTINGS -> BlacklistSettingsScreen(
                            apps = appsState.apps,
                            excludedPackages = automateState.config.excludedPackages,
                            onToggleExcluded = vm::toggleExcludeApp,
                            onBack = { onPopSub() }
                        )
                            }
}
