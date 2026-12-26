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
internal fun RevBackupAppShell(
    vm: RevBackupViewModel,
    launchIntent: Intent? = null,
    onConsumeLaunchIntent: () -> Unit = {}
) {
    val context = LocalContext.current
    val clipboard = androidx.compose.ui.platform.LocalClipboardManager.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val overview by vm.overview.collectAsStateWithLifecycle()
    val activeOps by vm.activeOps.collectAsStateWithLifecycle()
    val showOpOverlay by vm.showOpProgressOverlay.collectAsStateWithLifecycle()
    val snackbarMsg by vm.snackbarMessage.collectAsStateWithLifecycle()
    val appsState by vm.appsState.collectAsStateWithLifecycle()
    val systemState by vm.systemState.collectAsStateWithLifecycle()
    val cloudState by vm.cloudState.collectAsStateWithLifecycle()
    val automateState by vm.automateState.collectAsStateWithLifecycle()
    val uiPrefs by vm.uiPreferences.collectAsStateWithLifecycle()
    val shareableBackupFile by vm.shareableBackupFile.collectAsStateWithLifecycle()
    val lastFailedBatchApps by vm.lastFailedBatchApps.collectAsStateWithLifecycle()
    val shizukuStatus by vm.shizukuStatus.collectAsStateWithLifecycle()
    val healthReport by vm.healthReport.collectAsStateWithLifecycle()
    val isScanningHealth by vm.isScanningHealth.collectAsStateWithLifecycle()
    val appUpdateState by vm.appUpdateState.collectAsStateWithLifecycle()
    val autoUpdatePopupPending by vm.autoUpdatePopupPending.collectAsStateWithLifecycle()
    val diagnosticLogs by vm.diagnosticLogs.collectAsStateWithLifecycle()
    val persistedTaskLogs by vm.persistedTaskLogs.collectAsStateWithLifecycle()
    val persistedTaskErrors by vm.persistedTaskErrors.collectAsStateWithLifecycle()
    var inspectedWallpaperBitmap by remember { mutableStateOf<android.graphics.Bitmap?>(null) }

    val snackbarHostState = remember { SnackbarHostState() }
    // Navigation state is saveable so returning from a system settings screen (battery,
    // all-files, notifications) or an activity recreation does not replay the splash or
    // reset onboarding / tab / sub-screen.
    var showSplash by rememberSaveable { mutableStateOf(true) }
    var onboardingStep by rememberSaveable { mutableIntStateOf(0) }
    var hasAutoCheckedUpdate by rememberSaveable { mutableStateOf(false) }
    var dismissedUpdateTag by rememberSaveable { mutableStateOf<String?>(null) }
    var currentTab by rememberSaveable { mutableIntStateOf(0) }
    if (!RevFeatureFlags.isCloudEnabled && currentTab == 1) {
        currentTab = 0
    }
    // Back stack of sub screens, so Back returns to where the user actually came from.
    var subStack by rememberSaveable { mutableStateOf(ArrayList<ActiveSubScreen>()) }
    val activeSubScreen = subStack.lastOrNull()
    fun navigate(sub: ActiveSubScreen) {
        if (
            !RevFeatureFlags.isCloudEnabled &&
            sub in setOf(
                ActiveSubScreen.TELEGRAM,
                ActiveSubScreen.CLOUD_ADD,
                ActiveSubScreen.CLOUD_SETUP,
                ActiveSubScreen.CLOUD_BROWSER
            )
        ) return
        val at = subStack.indexOf(sub)
        subStack = ArrayList(if (at >= 0) subStack.take(at + 1) else subStack + sub)
    }
    fun popSub() { subStack = ArrayList(subStack.dropLast(1)) }
    fun clearSubs() { subStack = ArrayList() }
    var selectedCloudProviderId by rememberSaveable { mutableStateOf<String?>(null) }
    var editingCloudDestination by remember { mutableStateOf<com.revbackup.core.model.DestinationConfig?>(null) }
    var browsingCloudDestId by rememberSaveable { mutableStateOf<String?>(null) }
    var pendingSafCloudLabel by remember { mutableStateOf<String?>(null) }
    val safCloudTreeLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocumentTree()
    ) { uri ->
        val label = pendingSafCloudLabel ?: "Synced Folder"
        pendingSafCloudLabel = null
        if (uri != null) {
            vm.addSafCloudDestination(label, uri)
            clearSubs()
        }
    }
    var specialFocus by rememberSaveable { mutableStateOf(SpecialFocusPreset.ALL) }
    var toolInitialTab by rememberSaveable { mutableIntStateOf(0) }
    // Keeps scroll positions / per-screen rememberSaveable state alive while a screen is
    // off-composition (e.g. Settings -> sub page -> back).
    val saveableHolder = rememberSaveableStateHolder()
    // Keeps the outgoing layer drawing its own screen while the back transition runs
    // (activeSubScreen is already null by then).
    var lastSubScreen by remember { mutableStateOf(ActiveSubScreen.APPS) }
    activeSubScreen?.let { if (lastSubScreen != it) lastSubScreen = it }
    var lastPausedMs by remember { mutableLongStateOf(0L) }

    fun handleHomeDestination(dest: HomeDestination) {
        when (dest) {
            HomeDestination.APPS -> {
                vm.updateAppFilter(if (uiPrefs.showSystemAppsByDefault) AppFilter.ALL else AppFilter.USER)
                vm.enterAppsMode(AppsScreenMode.LOCAL_APPS, openSearch = false)
                navigate(ActiveSubScreen.APPS)
            }
            HomeDestination.APPS_QUICK_ACTIONS -> {
                navigate(ActiveSubScreen.APPS_QUICK_ACTIONS)
            }
            HomeDestination.APPS_SEARCH -> {
                vm.updateAppFilter(AppFilter.USER)
                vm.enterAppsMode(AppsScreenMode.LOCAL_APPS, openSearch = true)
                navigate(ActiveSubScreen.APPS)
            }
            HomeDestination.APPS_UPDATED -> {
                vm.updateAppFilter(AppFilter.UPDATED)
                vm.enterAppsMode(AppsScreenMode.LOCAL_APPS, openSearch = false)
                navigate(ActiveSubScreen.APPS)
            }
            HomeDestination.APPS_UNBACKED -> {
                vm.updateAppFilter(AppFilter.NOT_BACKED_UP)
                vm.enterAppsMode(AppsScreenMode.LOCAL_APPS, openSearch = false)
                navigate(ActiveSubScreen.APPS)
            }
            HomeDestination.APPS_NOT_INSTALLED -> {
                vm.updateAppFilter(AppFilter.NOT_INSTALLED)
                vm.enterAppsMode(AppsScreenMode.LOCAL_APPS, openSearch = false)
                navigate(ActiveSubScreen.APPS)
            }
            HomeDestination.GLOBAL_SEARCH -> {
                navigate(ActiveSubScreen.GLOBAL_SEARCH)
            }
            HomeDestination.BACKUP_ALL_APPS -> {
                vm.enterAppsMode(AppsScreenMode.BACKUP_ALL_APPS)
                navigate(ActiveSubScreen.APPS)
            }
            HomeDestination.RESTORE_ALL_DEVICE -> {
                vm.enterAppsMode(AppsScreenMode.RESTORE_ALL_APPS)
                navigate(ActiveSubScreen.APPS)
            }
            HomeDestination.RESTORE_ALL_CLOUD -> {
                if (RevFeatureFlags.isCloudEnabled) {
                    clearSubs()
                    currentTab = 1
                } else {
                    vm.enterAppsMode(AppsScreenMode.RESTORE_ALL_APPS)
                    navigate(ActiveSubScreen.APPS)
                }
            }
            HomeDestination.CLOUD -> {
                if (RevFeatureFlags.isCloudEnabled) {
                    clearSubs()
                    currentTab = 1
                }
            }
            HomeDestination.SPECIAL_MESSAGES -> {
                specialFocus = SpecialFocusPreset.MESSAGES
                toolInitialTab = 0
                navigate(ActiveSubScreen.SPECIAL)
            }
            HomeDestination.SPECIAL_CONTACTS -> {
                specialFocus = SpecialFocusPreset.CONTACTS
                toolInitialTab = 0
                navigate(ActiveSubScreen.SPECIAL)
            }
            HomeDestination.SPECIAL_CALENDAR -> {
                specialFocus = SpecialFocusPreset.CALENDAR
                toolInitialTab = 0
                navigate(ActiveSubScreen.SPECIAL)
            }
            HomeDestination.SPECIAL_WALLPAPER -> {
                specialFocus = SpecialFocusPreset.WALLPAPERS
                toolInitialTab = 0
                navigate(ActiveSubScreen.SPECIAL)
            }
            HomeDestination.SPECIAL_WIFI -> {
                specialFocus = SpecialFocusPreset.WIFI
                toolInitialTab = 0
                navigate(ActiveSubScreen.SPECIAL)
            }
            HomeDestination.SPECIAL_DEVICE_BT -> {
                specialFocus = SpecialFocusPreset.DEVICE_BT
                toolInitialTab = 0
                navigate(ActiveSubScreen.SPECIAL)
            }
            HomeDestination.RESTORE_MESSAGES -> {
                specialFocus = SpecialFocusPreset.MESSAGES
                toolInitialTab = 1
                navigate(ActiveSubScreen.SPECIAL)
            }
            HomeDestination.RESTORE_CONTACTS -> {
                specialFocus = SpecialFocusPreset.CONTACTS
                toolInitialTab = 1
                navigate(ActiveSubScreen.SPECIAL)
            }
            HomeDestination.RESTORE_WALLPAPER -> {
                specialFocus = SpecialFocusPreset.WALLPAPERS
                toolInitialTab = 1
                navigate(ActiveSubScreen.SPECIAL)
            }
            HomeDestination.RESTORE_WIFI -> {
                specialFocus = SpecialFocusPreset.WIFI
                toolInitialTab = 1
                navigate(ActiveSubScreen.SPECIAL)
            }
            HomeDestination.PATHS -> {
                toolInitialTab = 0
                navigate(ActiveSubScreen.PATHS)
            }
            HomeDestination.RESTORE_FOLDERS -> {
                // Folders page: tab 0 = local folder setups (restore from device), tab 1 = Cloud backups.
                toolInitialTab = 0
                navigate(ActiveSubScreen.PATHS)
            }
            HomeDestination.ADB_TREE -> navigate(ActiveSubScreen.ADB)
            HomeDestination.SYS_MOUNT -> navigate(ActiveSubScreen.SYS_MOUNT)
            HomeDestination.MIGRATE -> navigate(ActiveSubScreen.MIGRATE)
            HomeDestination.STORAGE_LOCATION -> navigate(ActiveSubScreen.STORAGE_LOCATION)
            HomeDestination.ACTIVITY_LOG -> navigate(ActiveSubScreen.ACTIVITY_LOG)
            HomeDestination.SETTINGS -> {
                clearSubs()
                currentTab = 3
            }
        }
    }

    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_PAUSE -> lastPausedMs = System.currentTimeMillis()
                Lifecycle.Event.ON_RESUME -> {
                    val elapsed = System.currentTimeMillis() - lastPausedMs
                    if (lastPausedMs > 0L && elapsed > 1200L) {
                        vm.refreshAll()
                    }
                }
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    BackHandler(enabled = activeSubScreen != null || appsState.inspectedApp != null || currentTab != 0) {
        when {
            appsState.inspectedApp != null -> vm.inspectApp(null)
            activeSubScreen != null -> popSub()
            currentTab != 0 -> currentTab = 0
        }
    }

    LaunchedEffect(Unit) {
        kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            runCatching { com.revbackup.app.service.FgsTimeoutOverrideManager.revertIfActive(context) }
        }
    }

    LaunchedEffect(snackbarMsg, showOpOverlay) {
        snackbarMsg?.let { msg ->
            if (showOpOverlay) {
                // OperationProgressScreen already shows live status & completion cleanly.
                vm.clearMessage()
            } else {
                snackbarHostState.currentSnackbarData?.dismiss()
                snackbarHostState.showSnackbar(msg, duration = SnackbarDuration.Short)
                vm.clearMessage()
            }
        }
    }

    LaunchedEffect(automateState.exportedReportFile) {
        val file = automateState.exportedReportFile ?: return@LaunchedEffect
        runCatching {
            val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
            val shareIntent = Intent(Intent.ACTION_SEND).apply {
                type = "text/plain"
                putExtra(Intent.EXTRA_STREAM, uri)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            context.startActivity(Intent.createChooser(shareIntent, "Share RevBackup Report"))
        }
        vm.consumeExportedReportFile()
    }

    LaunchedEffect(shareableBackupFile) {
        val file = shareableBackupFile ?: return@LaunchedEffect
        runCatching {
            val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
            val mime = when (file.extension.lowercase()) {
                "apk" -> "application/vnd.android.package-archive"
                "json" -> "application/json"
                "csv" -> "text/csv"
                "txt" -> "text/plain"
                else -> "application/zip"
            }
            val shareIntent = Intent(Intent.ACTION_SEND).apply {
                type = mime
                putExtra(Intent.EXTRA_STREAM, uri)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            context.startActivity(Intent.createChooser(shareIntent, "Share Backup Bundle"))
        }
        vm.consumeShareableBackupFile()
    }

    LaunchedEffect(overview.isRooted) {
        if (!overview.isRooted) {
            if (activeSubScreen in setOf(ActiveSubScreen.ADB, ActiveSubScreen.SYS_MOUNT)) {
                clearSubs()
            }
        }
    }

    val tabs = remember {
        buildList {
            add(FloatingNavTab(0, "Backups", Icons.Rounded.Home, Icons.Outlined.Home, "nav_home"))
            if (RevFeatureFlags.isCloudEnabled) {
                add(FloatingNavTab(1, "Cloud", Icons.Rounded.Cloud, Icons.Outlined.CloudQueue, "nav_cloud"))
            }
            add(FloatingNavTab(2, "Schedules", Icons.Rounded.Schedule, Icons.Outlined.Schedule, "nav_schedules"))
            add(FloatingNavTab(3, "Settings", Icons.Rounded.Settings, Icons.Outlined.Settings, "nav_settings"))
        }
    }

    val licenseText = remember { vm.licenseText() }
    val latestBackupAt = remember(appsState.backups, automateState.auditLogs) {
        appsState.backups.maxByOrNull { it.createdAt }?.createdAt
            ?: automateState.auditLogs.firstOrNull { it.status == "ok" }?.timestamp
    }

    LaunchedEffect(launchIntent) {
        val intent = launchIntent ?: return@LaunchedEffect
        val openProgress = intent.getBooleanExtra(ShortcutsActivity.EXTRA_OPEN_PROGRESS, false)
        val shortcutAction = intent.getStringExtra(ShortcutsActivity.EXTRA_SHORTCUT_ACTION).orEmpty()
        if (openProgress) {
            showSplash = false
            vm.openOperationProgressOverlay()
            onConsumeLaunchIntent()
        } else if (shortcutAction.isNotBlank()) {
            showSplash = false
            when (shortcutAction) {
                "backup_all" -> handleHomeDestination(HomeDestination.BACKUP_ALL_APPS)
                "backup_unbacked" -> handleHomeDestination(HomeDestination.APPS_UNBACKED)
                "restore_apps" -> handleHomeDestination(HomeDestination.RESTORE_ALL_DEVICE)
                "messages" -> handleHomeDestination(HomeDestination.SPECIAL_MESSAGES)
                "folders" -> handleHomeDestination(HomeDestination.PATHS)
                "search" -> handleHomeDestination(HomeDestination.GLOBAL_SEARCH)
                "diagnostics" -> navigate(ActiveSubScreen.ACTIVITY_LOG)
                else -> Unit
            }
            onConsumeLaunchIntent()
        }
    }

    if (showSplash) {
        SplashScreen(onFinished = { showSplash = false })
        return
    }

    if (uiPrefs.loaded && !uiPrefs.onboardingCompleted) {
        SetupWizardScreen(
            currentStep = onboardingStep,
            onStepChange = { onboardingStep = it },
            overview = overview,
            shizukuStatus = shizukuStatus,
            onRequestShizukuPermission = vm::requestShizukuPermission,
            onSelectMode = vm::previewAccessMode,
            onRecheck = {
                vm.refreshAll()
                vm.refreshShizukuStatus()
            },
            onGrantAllWithPrivilege = { onDone -> vm.grantSelfPermissionsWithPrivilege(onDone) },
            onSkip = { vm.completeOnboarding("auto") },
            onComplete = { mode -> vm.completeOnboarding(mode) }
        )
        return
    }

    LaunchedEffect(showSplash, uiPrefs.loaded, uiPrefs.onboardingCompleted) {
        if (!showSplash && uiPrefs.loaded && uiPrefs.onboardingCompleted && !hasAutoCheckedUpdate) {
            hasAutoCheckedUpdate = true
            kotlinx.coroutines.delay(1_800L)
            vm.checkAppUpdateSilently()
        }
    }

    val activeLayer = when {
        showOpOverlay && activeOps.isNotEmpty() -> ShellLayer.OP_PROGRESS
        appsState.inspectedApp != null -> ShellLayer.APP_DETAIL
        activeSubScreen != null -> ShellLayer.SUB_SCREEN
        else -> ShellLayer.MAIN_TABS
    }

    val autoPopupReleaseTag: String? = if (autoUpdatePopupPending) {
        when (val st = appUpdateState) {
            is com.revbackup.app.updater.AppUpdateUiState.UpdateAvailable -> st.release.tagName
            is com.revbackup.app.updater.AppUpdateUiState.Downloading -> st.release.tagName
            is com.revbackup.app.updater.AppUpdateUiState.ReadyToInstall -> st.release.tagName
            else -> null
        }
    } else null
    if (autoPopupReleaseTag != null &&
        autoPopupReleaseTag != dismissedUpdateTag &&
        activeLayer != ShellLayer.OP_PROGRESS
    ) {
        AppUpdatePopupDialog(
            state = appUpdateState,
            isExpressive = LocalIsM3Expressive.current,
            onDismiss = {
                dismissedUpdateTag = autoPopupReleaseTag
                vm.dismissAutoUpdatePopup()
            },
            onCheck = vm::checkAppUpdate,
            onDownload = vm::downloadAppUpdate,
            onCancelDownload = vm::cancelAppUpdateDownload,
            onInstall = { apkFile ->
                vm.dismissAutoUpdatePopup()
                vm.installDownloadedUpdate(apkFile)
            }
        )
    }

    AnimatedContent(
        targetState = activeLayer,
        transitionSpec = {
            when {
                targetState == ShellLayer.OP_PROGRESS -> RevMotion.riseIn()
                initialState == ShellLayer.OP_PROGRESS -> RevMotion.sinkOut()
                else -> RevMotion.sharedAxisX(forward = targetState.ordinal > initialState.ordinal)
            }
        },
        modifier = Modifier.background(MaterialTheme.colorScheme.background),
        label = "shell_layer_transition"
    ) { layer ->
        saveableHolder.SaveableStateProvider(
            when (layer) {
            ShellLayer.OP_PROGRESS -> "layer_op"
            ShellLayer.APP_DETAIL -> "layer_app_" + (appsState.inspectedApp?.packageName ?: "")
            ShellLayer.SUB_SCREEN -> "layer_sub"
            else -> "layer_main"
        }
        ) {
        when (layer) {
            ShellLayer.OP_PROGRESS -> {
                Surface(
                    modifier = Modifier.fillMaxSize(),
                    color = MaterialTheme.colorScheme.background
                ) {
                    Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
                        Box(
                            modifier = Modifier
                                .fillMaxHeight()
                                .widthIn(max = 840.dp)
                                .fillMaxWidth()
                        ) {
                            OperationProgressScreen(
                                ops = activeOps,
                                failedBatchCount = lastFailedBatchApps.size,
                                diagnosticLogs = diagnosticLogs,
                                persistedErrors = persistedTaskErrors,
                                onDismissPersistedError = vm::dismissPersistedTaskError,
                                onClearPersistedErrors = vm::clearPersistedTaskErrors,
                                onCancel = vm::cancelOperation,
                                onCancelAll = vm::cancelAllOperations,
                                onRetryFailed = vm::retryLastFailedBatch,
                                onDone = {
                                    activeOps.filter { it.done }.forEach { vm.dismissCompletedOp(it.opid) }
                                    vm.closeOperationProgressOverlay()
                                },
                                onOpenLogs = {
                                    vm.closeOperationProgressOverlay()
                                    navigate(ActiveSubScreen.ACTIVITY_LOG)
                                }
                            )
                        }
                    }
                }
            }

            ShellLayer.APP_DETAIL -> {
                val app = appsState.inspectedApp
                if (app != null) {
                    val appBackups = remember(appsState.backups, app.packageName) {
                        appsState.backups.filter { it.packageName == app.packageName }
                    }
                    val iconBmp by produceState(
                        initialValue = vm.getCachedAppIcon(app.packageName),
                        key1 = app.packageName
                    ) {
                        if (value == null) value = vm.loadAppIconAsync(app.packageName)
                    }
                    Surface(
                        modifier = Modifier.fillMaxSize(),
                        color = MaterialTheme.colorScheme.background
                    ) {
                        Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
                            Box(
                                modifier = Modifier
                                    .fillMaxHeight()
                                    .widthIn(max = 840.dp)
                                    .fillMaxWidth()
                            ) {
                                AppDetailScreen(
                                    app = app,
                                    backups = appBackups,
                                    installSource = appsState.inspectedInstallSource,
                                    destinations = cloudState.destinations,
                                    isRooted = overview.isRooted,
                                    isPrivileged = overview.isPrivileged,
                                    engineConfig = automateState.config,
                                    presets = uiPrefs.backupPresets,
                                    appTags = uiPrefs.appTags[app.packageName].orEmpty(),
                                    passStatus = appsState.inspectedPassStatus,
                                    inspectedBackupInfo = appsState.inspectedBackupInfo,
                                    inspectedBackupInfoError = appsState.inspectedBackupInfoError,
                                    sizeBreakdown = appsState.inspectedSizeBreakdown,
                                    icon = iconBmp,
                                    onBack = { vm.inspectApp(null) },
                                    onStartBackup = { req -> vm.startSingleBackup(app, req) },
                                    onStartRestore = vm::startSingleRestore,
                                    onToggleExclude = { vm.toggleExcludeApp(app.packageName) },
                                    onTogglePin = vm::toggleBackupPinned,
                                    onToggleLock = vm::toggleBackupLocked,
                                    onSaveAppBackupRules = vm::saveAppBackupRules,
                                    onInspectBackup = vm::inspectBackupDetails,
                                    onClearInspectedBackup = vm::clearInspectedBackupDetails,
                                    onSaveAppDefaultItems = vm::saveAppDefaultItems,
                                    onSetAppPassphrase = vm::setAppDefaultPassphrase,
                                    onSetAppTags = { raw -> vm.setAppTags(app.packageName, raw) },
                                    onUpdateNote = vm::updateBackupNote,
                                    onDeleteBackup = vm::deleteBackup,
                                    onPrune = { keep -> vm.prunePackage(app.packageName, keep) },
                                    onApplyInstallSource = { mode -> vm.applyInstallSource(app.packageName, mode) },
                                    onMountApp = { priv -> vm.mountInstalledApp(app.packageName, priv) },
                                    onShareBackupBundle = vm::exportBackupForShare,
                                    onOpenCloudSetup = {
                                        vm.inspectApp(null)
                                        clearSubs()
                                        currentTab = 1
                                    }
                                )
                            }
                            if (LocalIsM3Expressive.current) {
                                M3ExpressiveSnackbarHost(
                                    hostState = snackbarHostState,
                                    modifier = Modifier
                                        .align(Alignment.BottomCenter)
                                        .navigationBarsPadding()
                                )
                            } else {
                                SnackbarHost(
                                    hostState = snackbarHostState,
                                    modifier = Modifier
                                        .align(Alignment.BottomCenter)
                                        .navigationBarsPadding()
                                )
                            }
                        }
                    }
                }
            }

            ShellLayer.SUB_SCREEN -> {
                val sub = activeSubScreen ?: lastSubScreen
                Surface(
                    modifier = Modifier.fillMaxSize(),
                    color = MaterialTheme.colorScheme.background
                ) {
                    Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
                        Box(
                            modifier = Modifier
                                .fillMaxHeight()
                                .widthIn(max = 840.dp)
                                .fillMaxWidth()
                        ) {
                            AnimatedContent(
                                targetState = sub to subStack.size,
                                transitionSpec = { RevMotion.sharedAxisX(forward = targetState.second >= initialState.second) },
                                contentKey = { it.first },
                                label = "sub_screen_transition"
                            ) { (sub, _) ->
                            saveableHolder.SaveableStateProvider("sub_" + sub.name) {
                            RevBackupSubScreensHost(
                                sub = sub,
                                vm = vm,
                                overview = overview,
                                appsState = appsState,
                                systemState = systemState,
                                cloudState = cloudState,
                                automateState = automateState,
                                uiPrefs = uiPrefs,
                                shizukuStatus = shizukuStatus,
                                healthReport = healthReport,
                                isScanningHealth = isScanningHealth,
                                persistedTaskLogs = persistedTaskLogs,
                                inspectedWallpaperBitmap = inspectedWallpaperBitmap,
                                selectedCloudProviderId = selectedCloudProviderId,
                                editingCloudDestination = editingCloudDestination,
                                browsingCloudDestId = browsingCloudDestId,
                                safCloudTreeLauncher = safCloudTreeLauncher,
                                specialFocus = specialFocus,
                                toolInitialTab = toolInitialTab,
                                licenseText = licenseText,
                                onNavigate = ::navigate,
                                onPopSub = ::popSub,
                                onClearSubs = ::clearSubs,
                                onSetCurrentTab = { currentTab = it },
                                onSetSpecialFocus = { specialFocus = it },
                                onSetToolInitialTab = { toolInitialTab = it },
                                onSetInspectedWallpaperBitmap = { inspectedWallpaperBitmap = it },
                                onSetPendingSafCloudLabel = { pendingSafCloudLabel = it },
                                onSetSelectedCloudProviderId = { selectedCloudProviderId = it },
                                onSetEditingCloudDestination = { editingCloudDestination = it },
                                onSetBrowsingCloudDestId = { browsingCloudDestId = it },
                                onHandleHomeDestination = ::handleHomeDestination
                            )
                            }
                            }
                        }
                        if (LocalIsM3Expressive.current) {
                            M3ExpressiveSnackbarHost(
                                hostState = snackbarHostState,
                                modifier = Modifier
                                    .align(Alignment.BottomCenter)
                                    .navigationBarsPadding()
                            )
                        } else {
                            SnackbarHost(
                                hostState = snackbarHostState,
                                modifier = Modifier
                                    .align(Alignment.BottomCenter)
                                    .navigationBarsPadding()
                                    .padding(horizontal = 16.dp, vertical = 8.dp)
                            ) { data ->
                                Snackbar(
                                    snackbarData = data,
                                    containerColor = MaterialTheme.colorScheme.surfaceContainerHighest,
                                    contentColor = MaterialTheme.colorScheme.onSurface,
                                    shape = RoundedCornerShape(14.dp)
                                )
                            }
                        }
                    }
                }
            }

            ShellLayer.MAIN_TABS -> {
                BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
                    val useRail = maxWidth >= 600.dp

                    Scaffold(
                        containerColor = MaterialTheme.colorScheme.background,
                        contentWindowInsets = WindowInsets(0, 0, 0, 0),
                        bottomBar = {
                            if (!useRail) {
                                FullWidthBottomNavBar(
                                    tabs = tabs,
                                    selectedIndex = currentTab,
                                    onSelect = { currentTab = it }
                                )
                            }
                        },
                        snackbarHost = {
                            if (LocalIsM3Expressive.current) {
                                M3ExpressiveSnackbarHost(hostState = snackbarHostState)
                            } else {
                                SnackbarHost(hostState = snackbarHostState) { data ->
                                    Snackbar(
                                        snackbarData = data,
                                        containerColor = MaterialTheme.colorScheme.surfaceContainerHighest,
                                        contentColor = MaterialTheme.colorScheme.onSurface,
                                        shape = RoundedCornerShape(14.dp)
                                    )
                                }
                            }
                        }
                    ) { innerPadding ->
                        val isExpressiveShell = LocalIsM3Expressive.current
                        Row(
                            modifier = Modifier
                                .fillMaxSize()
                                .padding(innerPadding)
                                .statusBarsPadding()
                        ) {
                            if (useRail) {
                                NavigationRail(
                                    containerColor = if (isExpressiveShell) {
                                        MaterialTheme.colorScheme.surfaceContainerLow
                                    } else {
                                        MaterialTheme.colorScheme.surfaceContainer
                                    }
                                ) {
                                    Spacer(Modifier.height(12.dp))
                                    tabs.forEach { tab ->
                                        val selected = currentTab == tab.index
                                        NavigationRailItem(
                                            selected = selected,
                                            onClick = { currentTab = tab.index },
                                            icon = {
                                                Icon(
                                                    imageVector = if (selected) tab.selectedIcon else tab.unselectedIcon,
                                                    contentDescription = tab.label
                                                )
                                            },
                                            label = {
                                                Text(
                                                    text = tab.label,
                                                    style = if (isExpressiveShell && selected) {
                                                        MaterialTheme.emphasizedTypography.labelMedium
                                                    } else {
                                                        MaterialTheme.typography.labelMedium
                                                    }
                                                )
                                            },
                                            modifier = Modifier.testTag(tab.tag)
                                        )
                                    }
                                }
                            }

                            Box(
                                modifier = Modifier
                                    .weight(1f)
                                    .fillMaxHeight(),
                                contentAlignment = Alignment.TopCenter
                            ) {
                                Column(
                                    modifier = Modifier
                                        .fillMaxHeight()
                                        .widthIn(max = 840.dp)
                                        .fillMaxWidth()
                                ) {
                                        if (currentTab != 0 && activeOps.isNotEmpty()) {
                                            ActiveOperationsBanner(
                                                ops = activeOps,
                                                onCancel = vm::cancelOperation,
                                                onDismiss = vm::dismissCompletedOp,
                                                onInspectProgress = vm::openOperationProgressOverlay
                                            )
                                        }

                                        Box(modifier = Modifier.weight(1f)) {
                                            AnimatedContent(
                                                targetState = currentTab,
                                                transitionSpec = { RevMotion.fadeThrough() },
                                                label = "tab_fade_through"
                                            ) { tab ->
                                                saveableHolder.SaveableStateProvider("tab_$tab") {
                                                RevBackupMainTabsContent(
                                                    tab = tab,
                                                    vm = vm,
                                                    overview = overview,
                                                    activeOps = activeOps,
                                                    appsState = appsState,
                                                    systemState = systemState,
                                                    cloudState = cloudState,
                                                    automateState = automateState,
                                                    uiPrefs = uiPrefs,
                                                    shizukuStatus = shizukuStatus,
                                                    healthReport = healthReport,
                                                    isScanningHealth = isScanningHealth,
                                                    appUpdateState = appUpdateState,
                                                    latestBackupAt = latestBackupAt,
                                                    onNavigate = ::navigate,
                                                    onClearSubs = ::clearSubs,
                                                    onSetCurrentTab = { currentTab = it },
                                                    onSetSpecialFocus = { specialFocus = it },
                                                    onSetToolInitialTab = { toolInitialTab = it },
                                                    onSetSelectedCloudProviderId = { selectedCloudProviderId = it },
                                                    onSetEditingCloudDestination = { editingCloudDestination = it },
                                                    onSetBrowsingCloudDestId = { browsingCloudDestId = it },
                                                    onHandleHomeDestination = ::handleHomeDestination
                                                )
                                                }
                                            }
                                        }
                                }
                            }
                        }
                    }
                }
            }
        }
        }
    }
}

