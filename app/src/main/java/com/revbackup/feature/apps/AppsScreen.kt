package com.revbackup.app.ui.screens

import android.graphics.Bitmap
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.Label
import androidx.compose.material.icons.automirrored.rounded.Sort
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.revbackup.app.RevFeatureFlags
import com.revbackup.app.data.preferences.AppSwipeAction
import com.revbackup.app.data.preferences.CustomAppLabel
import com.revbackup.app.ui.components.*
import com.revbackup.app.ui.theme.LocalIsM3Expressive
import com.revbackup.app.ui.theme.LocalVaultColors
import com.revbackup.app.ui.theme.RevMotion
import com.revbackup.app.ui.theme.emphasizedTypography
import com.revbackup.app.ui.theme.tabular
import com.revbackup.app.ui.viewmodel.AppFilter
import com.revbackup.app.ui.viewmodel.AppSortOrder
import com.revbackup.app.ui.viewmodel.AppsScreenMode
import com.revbackup.app.ui.viewmodel.AppsUiState
import com.revbackup.app.ui.viewmodel.BatchLabelUpdateMode
import com.revbackup.app.ui.viewmodel.FavoritesFilter
import com.revbackup.app.ui.viewmodel.LabelsFilter
import com.revbackup.core.model.*
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

@OptIn(ExperimentalFoundationApi::class, ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun AppsScreen(
    state: AppsUiState,
    users: List<AndroidUser>,
    destinations: List<DestinationConfig>,
    isRooted: Boolean,
    isPrivileged: Boolean = isRooted,
    engineConfig: AppEngineConfig = AppEngineConfig(),
    presets: List<BackupPreset> = emptyList(),
    appTags: Map<String, List<String>> = emptyMap(),
    getCachedAppIcon: (String) -> Bitmap?,
    loadAppIconAsync: suspend (String) -> Bitmap?,
    onBackFromMode: () -> Unit,
    onWorkModeTabChange: (Int) -> Unit = {},
    onOpenCloudSyncedApps: () -> Unit = {},
    onSearchChange: (String) -> Unit,
    onSearchBarToggle: (Boolean) -> Unit,
    onFilterChange: (AppFilter) -> Unit,
    onSortChange: (AppSortOrder) -> Unit,
    onUserSelect: (Int) -> Unit,
    onApplySortAndFilters: (
        filter: AppFilter,
        sortOrder: AppSortOrder,
        sortAscending: Boolean,
        favoritesFilter: FavoritesFilter,
        labelsFilter: LabelsFilter,
        selectedLabels: Set<String>,
        selectedUserId: Int
    ) -> Unit = { filter, sort, _, _, _, _, userId ->
        onFilterChange(filter)
        onSortChange(sort)
        onUserSelect(userId)
    },
    onRefresh: () -> Unit,
    onToggleSelect: (String) -> Unit,
    onSelectAll: () -> Unit,
    onSelectUnbacked: () -> Unit,
    onClearSelection: () -> Unit,
    onInspectApp: (AppEntry?) -> Unit,
    onStartBatchBackup: (BackupRequest) -> Unit,
    onStartBatchRestore: (
        passphrase: String,
        spoofInstaller: Boolean,
        includeSsaid: Boolean,
        ssaidPackages: List<String>,
        includeNetpolicy: Boolean,
        dataOnly: Boolean
    ) -> Unit = { _, _, _, _, _, _ -> },
    onToggleExclude: (String) -> Unit,
    onApplyInstallSource: (String, String) -> Unit,
    onMountApp: (String, Boolean) -> Unit,
    onSetAppTags: (String, String) -> Unit = { _, _ -> },
    onSelectAppsByTag: (String) -> Unit = {},
    onInstallApkBundle: (Uri) -> Unit = {},
    leftSwipeActions: List<AppSwipeAction> = listOf(AppSwipeAction.NONE),
    rightSwipeActions: List<AppSwipeAction> = listOf(AppSwipeAction.NONE),
    customLabels: List<CustomAppLabel> = emptyList(),
    onManageAppProcess: (String, String) -> Unit = { _, _ -> },
    onUninstallAppSilently: (String) -> Unit = {},
    onShareAppApk: (String) -> Unit = {},
    onOpenManageLabels: () -> Unit = {},
    onOpenSwipeActionsEditor: () -> Unit = {},
    onQuickSwipeBackup: (AppEntry) -> Unit = {},
    showAlphabetFastScroller: Boolean = false,
    hasCloudConnected: Boolean = false,
    onOpenCloudSetup: () -> Unit = {},
    onEnterBatchMode: (AppsScreenMode) -> Unit = {},
    onQuickSelectPackage: (String) -> Unit = {},
    onExitBatchModeToLocal: () -> Unit = {},
    onDeselectAll: () -> Unit = {},
    onStartQuickBatchRestore: (Set<BackupItemType>) -> Unit = {},
    onBatchDeleteLocalBackups: (Boolean) -> Unit = {},
    onBatchUpdateAppLabels: (BatchLabelUpdateMode, List<String>) -> Unit = { _, _ -> },
    onBatchSetAppsEnabled: (Boolean) -> Unit = {},
    onBatchUninstallApps: () -> Unit = {},
    onExportAppsList: (String) -> Unit = {}
) {
    val vault = LocalVaultColors.current
    val appContext = LocalContext.current
    val scope = rememberCoroutineScope()
    val listState = rememberLazyListState()
    var isRefreshing by remember { mutableStateOf(false) }

    var showBatchActionsMenu by remember { mutableStateOf(false) }
    var showBatchBackupSheet by remember { mutableStateOf(false) }
    var showBatchRestoreSheet by remember { mutableStateOf(false) }
    var showDeleteBackupSheet by remember { mutableStateOf(false) }
    var showSetLabelsSheet by remember { mutableStateOf(false) }
    var showEnableDisableSheet by remember { mutableStateOf(false) }
    var showUninstallSheet by remember { mutableStateOf(false) }
    var showExportListSheet by remember { mutableStateOf(false) }

    var overflowExpanded by remember { mutableStateOf(false) }
    var showFilterSheet by remember { mutableStateOf(false) }
    var actionMenuApp by remember { mutableStateOf<AppEntry?>(null) }
    var showModeMenu by remember { mutableStateOf(false) }
    var editingTagsForApp by remember { mutableStateOf<AppEntry?>(null) }
    var pendingSwipeChoice by remember { mutableStateOf<Pair<AppEntry, List<AppSwipeAction>>?>(null) }

    val activeLeftSwipes = remember(leftSwipeActions) {
        leftSwipeActions.filter { it != AppSwipeAction.NONE }.distinct()
    }
    val activeRightSwipes = remember(rightSwipeActions) {
        rightSwipeActions.filter { it != AppSwipeAction.NONE }.distinct()
    }

    fun executeSwipeAction(target: AppEntry, action: AppSwipeAction) {
        when (action) {
            AppSwipeAction.BACKUP -> onQuickSwipeBackup(target)
            AppSwipeAction.RESTORE -> onInspectApp(target)
            AppSwipeAction.LABELS -> editingTagsForApp = target
            AppSwipeAction.FAVORITE -> {
                val cur = appTags[target.packageName].orEmpty().toMutableList()
                if (cur.any { it.equals("Favorites", true) }) {
                    cur.removeAll { it.equals("Favorites", true) }
                } else {
                    cur.add("Favorites")
                }
                onSetAppTags(target.packageName, cur.joinToString(", "))
            }
            AppSwipeAction.LAUNCH -> {
                val launchIntent = runCatching {
                    appContext.packageManager.getLaunchIntentForPackage(target.packageName)
                }.getOrNull()
                if (launchIntent != null) {
                    runCatching { appContext.startActivity(launchIntent) }
                } else {
                    onInspectApp(target)
                }
            }
            AppSwipeAction.ENABLE_DISABLE -> {
                onManageAppProcess(target.packageName, if (target.isEnabled) "freeze" else "unfreeze")
            }
            AppSwipeAction.FORCE_STOP -> onManageAppProcess(target.packageName, "force_stop")
            AppSwipeAction.CLEAR_DATA -> onManageAppProcess(target.packageName, "clear_data")
            AppSwipeAction.UNINSTALL -> {
                runCatching {
                    val i = android.content.Intent(
                        android.content.Intent.ACTION_DELETE,
                        Uri.parse("package:${target.packageName}")
                    ).addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
                    appContext.startActivity(i)
                }
            }
            AppSwipeAction.PLAY_STORE -> {
                runCatching {
                    val i = android.content.Intent(
                        android.content.Intent.ACTION_VIEW,
                        Uri.parse("market://details?id=${target.packageName}")
                    ).addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
                    appContext.startActivity(i)
                }.onFailure {
                    runCatching {
                        val web = android.content.Intent(
                            android.content.Intent.ACTION_VIEW,
                            Uri.parse("https://play.google.com/store/apps/details?id=${target.packageName}")
                        ).addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
                        appContext.startActivity(web)
                    }
                }
            }
            AppSwipeAction.APP_INFO -> {
                runCatching {
                    val i = android.content.Intent(
                        android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                        Uri.parse("package:${target.packageName}")
                    ).addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
                    appContext.startActivity(i)
                }
            }
            AppSwipeAction.SHARE_APK -> onShareAppApk(target.packageName)
            AppSwipeAction.DETAILS -> onInspectApp(target)
            AppSwipeAction.NONE -> Unit
        }
    }

    val apkBundlePicker = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) onInstallApkBundle(uri)
    }

    val allTags = remember(appTags, customLabels) {
        (customLabels.map { it.name } + appTags.values.flatten())
            .map { it.trim() }
            .filter { it.isNotBlank() }
            .distinctBy { it.lowercase() }
            .sorted()
    }

    val inSelectionMode = state.screenMode.isSelectionMode
    val isDestructiveMode = state.screenMode.isDestructiveRedFab
    val filtered = remember(
        state.apps,
        state.backups,
        state.filter,
        state.searchQuery,
        state.sortOrder,
        state.sortAscending,
        state.favoritesFilter,
        state.labelsFilter,
        state.selectedFilterLabels,
        appTags
    ) {
        state.filteredAppsWithTags(appTags)
    }
    val shownSelectedCount = remember(filtered, state.selectedPackages) {
        filtered.count { it.packageName in state.selectedPackages }
    }
    val allVisibleSelected = filtered.isNotEmpty() && shownSelectedCount == filtered.size
    val hasActiveNonDefaultFilter = state.filter != AppFilter.USER ||
        state.sortOrder != AppSortOrder.NAME ||
        !state.sortAscending ||
        state.favoritesFilter != FavoritesFilter.ALL ||
        state.labelsFilter != LabelsFilter.ALL
    val encryptedPackages = remember(state.backups) {
        state.backups.filter { it.encrypted }.map { it.packageName }.toSet()
    }
    val selectedEstimatedBytes = remember(state.selectedPackages, state.apps) {
        state.apps.filter { state.selectedPackages.contains(it.packageName) }.sumOf { it.apkSizeBytes }
    }

    val handleBackNavigation: () -> Unit = {
        when {
            state.searchBarOpen && state.searchQuery.isNotEmpty() -> onSearchChange("")
            state.searchBarOpen -> onSearchBarToggle(false)
            state.screenMode != AppsScreenMode.LOCAL_APPS && state.enteredFromBatchMenu -> onExitBatchModeToLocal()
            else -> onBackFromMode()
        }
    }

    BackHandler(onBack = handleBackNavigation)

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        contentWindowInsets = WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal)
    ) { pad ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(pad)
        ) {
            val cs = MaterialTheme.colorScheme
            val isExpressive = LocalIsM3Expressive.current
            Column(modifier = Modifier.fillMaxSize()) {
                // Top Bar (Emerald theme compact bar; clean borderless M3E tonal header otherwise)
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(if (isExpressive) cs.background else cs.surface)
                        .padding(start = 12.dp, end = 12.dp, top = 10.dp, bottom = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            modifier = Modifier.weight(1f)
                        ) {
                            CircularIconButton(
                                icon = Icons.AutoMirrored.Rounded.ArrowBack,
                                contentDescription = if (state.screenMode != AppsScreenMode.LOCAL_APPS && state.enteredFromBatchMenu) {
                                    "Back to Local apps"
                                } else {
                                    "Back"
                                },
                                onClick = handleBackNavigation,
                                containerColor = cs.surfaceContainerHigh,
                                contentColor = cs.onSurface,
                                size = 40.dp
                            )

                            val headerTitle = state.screenMode.headerTitle
                            val headerSub = if (inSelectionMode) {
                                val hidden = (state.selectedPackages.size - shownSelectedCount).coerceAtLeast(0)
                                "$shownSelectedCount/${filtered.size} selected" + if (hidden > 0) " · +$hidden hidden" else ""
                            } else {
                                val baseCount = "${filtered.size} app${if (filtered.size == 1) "" else "s"}"
                                if (state.filter != AppFilter.USER) "$baseCount · ${state.filter.label}" else baseCount
                            }
                            val subColor = when {
                                inSelectionMode && isDestructiveMode && state.selectedPackages.isNotEmpty() -> cs.error
                                inSelectionMode -> cs.primary
                                else -> cs.onSurfaceVariant
                            }

                            Column(
                                modifier = Modifier
                                    .weight(1f)
                                    .clip(RoundedCornerShape(10.dp))
                                    .clickable(enabled = state.screenMode == AppsScreenMode.LOCAL_APPS && RevFeatureFlags.isCloudEnabled) {
                                        showModeMenu = true
                                    }
                                    .padding(horizontal = 4.dp, vertical = 2.dp),
                                verticalArrangement = Arrangement.spacedBy(1.dp)
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(2.dp)
                                ) {
                                    Text(
                                        text = headerTitle,
                                        style = MaterialTheme.typography.titleLarge.copy(
                                            fontSize = 17.sp,
                                            lineHeight = 20.sp,
                                            fontWeight = FontWeight.Bold,
                                            letterSpacing = 0.2.sp
                                        ),
                                        color = cs.onSurface,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.weight(1f, fill = false)
                                    )
                                    if (state.screenMode == AppsScreenMode.LOCAL_APPS && RevFeatureFlags.isCloudEnabled) {
                                        Icon(
                                            imageVector = Icons.Rounded.ArrowDropDown,
                                            contentDescription = "Choose app list",
                                            tint = cs.primary,
                                            modifier = Modifier.size(20.dp)
                                        )
                                        DropdownMenu(
                                            expanded = showModeMenu,
                                            onDismissRequest = { showModeMenu = false }
                                        ) {
                                            DropdownMenuItem(
                                                text = { Text("Local apps") },
                                                leadingIcon = { Icon(Icons.Rounded.Check, contentDescription = null) },
                                                onClick = { showModeMenu = false }
                                            )
                                            DropdownMenuItem(
                                                text = { Text("Cloud synced apps") },
                                                onClick = {
                                                    showModeMenu = false
                                                    onOpenCloudSyncedApps()
                                                }
                                            )
                                        }
                                    }
                                }
                                Text(
                                    text = headerSub,
                                    style = MaterialTheme.typography.bodySmall.copy(
                                        fontSize = 13.5.sp,
                                        lineHeight = 16.sp
                                    ),
                                    color = subColor,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }

                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(2.dp)
                        ) {
                            CircularIconButton(
                                icon = Icons.Rounded.Search,
                                contentDescription = if (state.searchBarOpen) "Hide search" else "Search apps",
                                onClick = {
                                    if (state.searchBarOpen) {
                                        onSearchChange("")
                                        onSearchBarToggle(false)
                                    } else {
                                        onSearchBarToggle(true)
                                    }
                                },
                                containerColor = if (state.searchBarOpen) cs.primary else Color.Transparent,
                                contentColor = if (state.searchBarOpen) cs.onPrimary else cs.onSurface,
                                size = 38.dp,
                                modifier = Modifier.testTag("apps_toggle_search_button")
                            )

                            CircularIconButton(
                                icon = Icons.Rounded.FilterList,
                                contentDescription = "Sort and filter apps",
                                onClick = { showFilterSheet = true },
                                containerColor = if (hasActiveNonDefaultFilter) cs.primary.copy(alpha = 0.16f) else Color.Transparent,
                                contentColor = if (hasActiveNonDefaultFilter) cs.primary else cs.onSurface,
                                size = 38.dp,
                                modifier = Modifier.testTag("apps_filter_sheet_button")
                            )

                            if (inSelectionMode) {
                                Checkbox(
                                    checked = allVisibleSelected,
                                    onCheckedChange = {
                                        if (allVisibleSelected) onDeselectAll() else onSelectAll()
                                    },
                                    colors = CheckboxDefaults.colors(
                                        checkedColor = if (isDestructiveMode) cs.error else cs.primary,
                                        checkmarkColor = if (isDestructiveMode) cs.onError else cs.onPrimary
                                    ),
                                    modifier = Modifier.testTag("apps_top_select_all_checkbox")
                                )
                            } else {
                                Box {
                                    CircularIconButton(
                                        icon = Icons.Rounded.MoreVert,
                                        contentDescription = "More options",
                                        onClick = { overflowExpanded = true },
                                        containerColor = Color.Transparent,
                                        contentColor = cs.onSurface,
                                        size = 38.dp,
                                        modifier = Modifier.testTag("apps_sort_button")
                                    )
                                    DropdownMenu(
                                        expanded = overflowExpanded,
                                        onDismissRequest = { overflowExpanded = false }
                                    ) {
                                        DropdownMenuItem(
                                            text = { Text("Install APK / Bundle (.apks/.xapk)") },
                                            leadingIcon = { Icon(Icons.Rounded.InstallMobile, contentDescription = null) },
                                            onClick = {
                                                overflowExpanded = false
                                                apkBundlePicker.launch(
                                                    arrayOf(
                                                        "application/vnd.android.package-archive",
                                                        "application/zip",
                                                        "application/octet-stream",
                                                        "*/*"
                                                    )
                                                )
                                            }
                                        )
                                        DropdownMenuItem(
                                            text = { Text("Customize swipe actions") },
                                            leadingIcon = { Icon(Icons.Rounded.Swipe, contentDescription = null) },
                                            onClick = {
                                                overflowExpanded = false
                                                onOpenSwipeActionsEditor()
                                            }
                                        )
                                        DropdownMenuItem(
                                            text = { Text("Manage app labels") },
                                            leadingIcon = { Icon(Icons.AutoMirrored.Rounded.Label, contentDescription = null) },
                                            onClick = {
                                                overflowExpanded = false
                                                onOpenManageLabels()
                                            }
                                        )
                                        DropdownMenuItem(
                                            text = { Text("Refresh app list") },
                                            leadingIcon = { Icon(Icons.Rounded.Refresh, contentDescription = null) },
                                            onClick = {
                                                overflowExpanded = false
                                                onRefresh()
                                            }
                                        )
                                    }
                                }
                            }
                        }
                    }

                    // Expandable Search Pill (M3E 52dp CircleShape contained bar vs Emerald 48dp rounded)
                    AnimatedVisibility(visible = state.searchBarOpen || state.searchQuery.isNotEmpty()) {
                        Surface(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 4.dp)
                                .height(if (isExpressive) 52.dp else 48.dp)
                                .testTag("apps_search_input"),
                            shape = if (isExpressive) CircleShape else RoundedCornerShape(14.dp),
                            color = if (isExpressive) cs.surfaceContainerHighest else cs.surfaceContainerHigh
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .padding(start = 16.dp, end = 4.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                Icon(
                                    Icons.Rounded.Search,
                                    contentDescription = null,
                                    tint = cs.onSurfaceVariant,
                                    modifier = Modifier.size(19.dp)
                                )
                                Box(modifier = Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
                                    if (state.searchQuery.isEmpty()) {
                                        Text(
                                            text = "Search apps, package or label",
                                            style = MaterialTheme.typography.bodyMedium,
                                            color = cs.onSurfaceVariant,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    }
                                    BasicTextField(
                                        value = state.searchQuery,
                                        onValueChange = onSearchChange,
                                        singleLine = true,
                                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                                        textStyle = MaterialTheme.typography.bodyMedium.copy(color = cs.onSurface),
                                        cursorBrush = SolidColor(cs.primary),
                                        modifier = Modifier.fillMaxWidth()
                                    )
                                }
                                IconButton(
                                    onClick = {
                                        onSearchChange("")
                                        onSearchBarToggle(false)
                                    }
                                ) {
                                    Icon(
                                        Icons.Rounded.Clear,
                                        contentDescription = "Close search",
                                        modifier = Modifier.size(18.dp)
                                    )
                                }
                            }
                        }
                    }
                }

                if (!isExpressive) {
                    HorizontalDivider(
                        thickness = 0.5.dp,
                        color = cs.outlineVariant.copy(alpha = 0.35f)
                    )
                }

                PullToRefreshBox(
                    isRefreshing = isRefreshing,
                    onRefresh = {
                        scope.launch {
                            isRefreshing = true
                            onRefresh()
                            delay(450)
                            isRefreshing = false
                        }
                    },
                    modifier = Modifier.weight(1f)
                ) {
                    val listUiState = when {
                        state.isLoading -> 0
                        filtered.isEmpty() -> 1
                        else -> 2
                    }
                    AnimatedContent(
                        targetState = listUiState,
                        transitionSpec = { RevMotion.fadeThrough() },
                        label = "apps_list_state_transition"
                    ) { uiState ->
                        AppsListBody(
                            uiState = uiState,
                            isExpressive = isExpressive,
                            state = state,
                            filtered = filtered,
                            inSelectionMode = inSelectionMode,
                            isDestructiveMode = isDestructiveMode,
                            activeLeftSwipes = activeLeftSwipes,
                            activeRightSwipes = activeRightSwipes,
                            encryptedPackages = encryptedPackages,
                            engineConfig = engineConfig,
                            appTags = appTags,
                            customLabels = customLabels,
                            showAlphabetFastScroller = showAlphabetFastScroller,
                            listState = listState,
                            getCachedAppIcon = getCachedAppIcon,
                            loadAppIconAsync = loadAppIconAsync,
                            onSearchChange = onSearchChange,
                            onFilterChange = onFilterChange,
                            onToggleSelect = onToggleSelect,
                            onInspectApp = onInspectApp,
                            onQuickSelectPackage = onQuickSelectPackage,
                            onSetActionMenuApp = { actionMenuApp = it },
                            onExecuteSwipeAction = ::executeSwipeAction,
                            onSetPendingSwipeChoice = { pendingSwipeChoice = it }
                        )
                    }
                }
            }

            AppsContextualDock(
                state = state,
                filtered = filtered,
                isExpressive = isExpressive,
                isDestructiveMode = isDestructiveMode,
                onClearSelection = onClearSelection,
                onShowBatchActionsMenu = { showBatchActionsMenu = true },
                onShowBatchBackupSheet = { showBatchBackupSheet = true },
                onShowBatchRestoreSheet = { showBatchRestoreSheet = true },
                onShowDeleteBackupSheet = { showDeleteBackupSheet = true },
                onShowSetLabelsSheet = { showSetLabelsSheet = true },
                onShowEnableDisableSheet = { showEnableDisableSheet = true },
                onShowUninstallSheet = { showUninstallSheet = true },
                onShowExportListSheet = { showExportListSheet = true },
                modifier = Modifier.align(if (isExpressive && state.screenMode != AppsScreenMode.LOCAL_APPS) Alignment.BottomCenter else Alignment.BottomEnd)
            )
        }
    }

    AppsScreenModalsHost(
        state = state,
        allTags = allTags,
        users = users,
        destinations = destinations,
        isRooted = isRooted,
        isPrivileged = isPrivileged,
        engineConfig = engineConfig,
        presets = presets,
        appTags = appTags,
        customLabels = customLabels,
        hasCloudConnected = hasCloudConnected,
        selectedEstimatedBytes = selectedEstimatedBytes,
        showFilterSheet = showFilterSheet,
        actionMenuApp = actionMenuApp,
        showBatchActionsMenu = showBatchActionsMenu,
        showBatchBackupSheet = showBatchBackupSheet,
        showBatchRestoreSheet = showBatchRestoreSheet,
        showDeleteBackupSheet = showDeleteBackupSheet,
        showSetLabelsSheet = showSetLabelsSheet,
        showEnableDisableSheet = showEnableDisableSheet,
        showUninstallSheet = showUninstallSheet,
        showExportListSheet = showExportListSheet,
        pendingSwipeChoice = pendingSwipeChoice,
        editingTagsForApp = editingTagsForApp,
        getCachedAppIcon = getCachedAppIcon,
        onApplySortAndFilters = onApplySortAndFilters,
        onExecuteSwipeAction = ::executeSwipeAction,
        onInspectApp = onInspectApp,
        onToggleExclude = onToggleExclude,
        onUninstallAppSilently = onUninstallAppSilently,
        onShareAppApk = onShareAppApk,
        onEnterBatchMode = onEnterBatchMode,
        onOpenCloudSetup = onOpenCloudSetup,
        onStartBatchBackup = onStartBatchBackup,
        onStartQuickBatchRestore = onStartQuickBatchRestore,
        onBatchDeleteLocalBackups = onBatchDeleteLocalBackups,
        onBatchUpdateAppLabels = onBatchUpdateAppLabels,
        onOpenManageLabels = onOpenManageLabels,
        onBatchSetAppsEnabled = onBatchSetAppsEnabled,
        onBatchUninstallApps = onBatchUninstallApps,
        onExportAppsList = onExportAppsList,
        onSetAppTags = onSetAppTags,
        onSetEditingTagsForApp = { editingTagsForApp = it },
        onDismissFilterSheet = { showFilterSheet = false },
        onDismissActionMenuApp = { actionMenuApp = null },
        onDismissBatchActionsMenu = { showBatchActionsMenu = false },
        onDismissBatchBackupSheet = { showBatchBackupSheet = false },
        onDismissBatchRestoreSheet = { showBatchRestoreSheet = false },
        onDismissDeleteBackupSheet = { showDeleteBackupSheet = false },
        onDismissSetLabelsSheet = { showSetLabelsSheet = false },
        onDismissEnableDisableSheet = { showEnableDisableSheet = false },
        onDismissUninstallSheet = { showUninstallSheet = false },
        onDismissExportListSheet = { showExportListSheet = false },
        onDismissPendingSwipeChoice = { pendingSwipeChoice = null },
        onDismissEditingTagsForApp = { editingTagsForApp = null }
    )
}
