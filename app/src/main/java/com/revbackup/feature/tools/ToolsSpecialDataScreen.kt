package com.revbackup.app.ui.screens

import com.revbackup.app.RevFeatureFlags
import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import com.revbackup.core.model.*
import com.revbackup.app.ui.components.*
import com.revbackup.app.ui.theme.*
import com.revbackup.app.ui.viewmodel.SystemToolsUiState


@Composable
internal fun SpecialDataScreen(
    focusPreset: SpecialFocusPreset,
    initialTab: Int = 0,
    categories: List<SpecialCategoryInfo>,
    backups: List<SpecialBackupRecord>,
    messagePreviews: List<MessagePreviewItem> = emptyList(),
    callLogPreviews: List<CallLogPreviewItem> = emptyList(),
    wifiNetworks: List<WifiNetworkEntry> = emptyList(),
    isLoadingPreviews: Boolean = false,
    isRooted: Boolean,
    isPrivileged: Boolean = isRooted,
    hasCloudConnected: Boolean = false,
    onOpenCloudSetup: () -> Unit = {},
    onBack: () -> Unit,
    onRefresh: () -> Unit,
    loadWallpaperPreview: suspend () -> Bitmap?,
    onLoadMessagePreviews: () -> Unit = {},
    onLoadCallLogPreviews: () -> Unit = {},
    onLoadWifiNetworks: () -> Unit = {},
    isDefaultSmsApp: () -> Boolean = { false },
    onStartBackup: (List<String>, String, String, Boolean, Uri?) -> Unit,
    onStartRestore: (String, List<String>, String) -> Unit,
    onDeleteBackup: (String) -> Unit = {},
    onShareBackup: (String) -> Unit = {},
    wifiBatchNoticeDismissed: Boolean = false,
    onDismissWifiBatchNotice: () -> Unit = {},
    onGrantRcsAppOp: () -> Unit = {},
    onOpenOfflineMessages: () -> Unit = {},
    onOpenWallpaperViewer: (Bitmap?) -> Unit = {},
    loadBackupMessagePreviews: suspend (String, String) -> Result<List<MessagePreviewItem>> = { _, _ -> Result.success(emptyList()) },
    onStartBackupFiltered: (List<String>, String, String, Boolean, Uri?, Set<String>, Set<String>) -> Unit = { c, p, d, j, u, _, _ ->
        onStartBackup(c, p, d, j, u)
    },
    onStartRestoreFiltered: (String, List<String>, String, Set<String>, Set<String>) -> Unit = { r, c, p, _, _ ->
        onStartRestore(r, c, p)
    }
) {
    val context = LocalContext.current
    val cs = MaterialTheme.colorScheme
    val vault = LocalVaultColors.current
    val listState = rememberLazyListState()
    var showOverflowMenu by remember { mutableStateOf(false) }
    val scopedCategories = remember(categories, focusPreset) {
        val filtered = if (focusPreset.scopedIds.isEmpty()) {
            categories
        } else {
            categories.filter { it.id in focusPreset.scopedIds }
        }
        filtered.sortedByDescending { focusPreset.preselectedIds.contains(it.id) }
    }
    val unlockedCategories = remember(scopedCategories, isRooted) {
        scopedCategories.filter { isRooted || it.available }
    }
    val lockedRootCategories = remember(scopedCategories, isRooted) {
        if (isRooted) emptyList() else scopedCategories.filter { !it.available }
    }
    val availableIds = remember(unlockedCategories) {
        unlockedCategories.map { it.id }.toSet()
    }
    val scopedBackups = remember(backups, focusPreset) {
        if (focusPreset.scopedIds.isEmpty()) {
            backups
        } else {
            backups.filter { rec -> rec.categories.any { it in focusPreset.scopedIds } }
        }
    }
    val showPortableJsonOption = remember(unlockedCategories) {
        unlockedCategories.any { it.supportsPortableJson }
    }

    var selectedIds by remember(focusPreset, availableIds) {
        val initial = focusPreset.preselectedIds.filter { availableIds.isEmpty() || availableIds.contains(it) }.toSet()
        val fallback = unlockedCategories.filter { !it.destructiveOptIn }.map { it.id }.toSet()
        mutableStateOf(initial.ifEmpty { fallback })
    }
    var confirmSystemSettings by remember { mutableStateOf(false) }
    var showBackupOptionsDialog by remember { mutableStateOf(false) }
    var pendingRestore by remember { mutableStateOf<SpecialBackupRecord?>(null) }
    var pendingDeleteBackup by remember { mutableStateOf<SpecialBackupRecord?>(null) }
    var wallpaperPickUri by remember { mutableStateOf<Uri?>(null) }
    var pendingActionAfterPerms by remember { mutableStateOf<(() -> Unit)?>(null) }
    var portableJson by remember { mutableStateOf(true) }
    var showRootOnlyCategories by remember { mutableStateOf(false) }
    var showMessagePreviewSheet by remember { mutableStateOf(false) }
    var showCallLogPreviewSheet by remember { mutableStateOf(false) }
    var showWifiNetworksSheet by remember { mutableStateOf(false) }
    var showPermissionHelp by remember { mutableStateOf(false) }
    var showRootRequiredNotice by remember { mutableStateOf(false) }
    var afterSmsRole by remember { mutableStateOf<(() -> Unit)?>(null) }
    val restoreSmsRoleLauncher = androidx.activity.compose.rememberLauncherForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.StartActivityForResult()
    ) { _ ->
        val next = afterSmsRole
        afterSmsRole = null
        next?.invoke()
    }

    LaunchedEffect(focusPreset) {
        if (focusPreset == SpecialFocusPreset.WIFI) {
            onLoadWifiNetworks()
        }
    }

    val wallpaperPreview by produceState<Bitmap?>(initialValue = null, key1 = focusPreset) {
        if (focusPreset == SpecialFocusPreset.WALLPAPERS || focusPreset == SpecialFocusPreset.WIFI) {
            value = loadWallpaperPreview()
        }
    }

    val permLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { grants ->
        if (grants.isNotEmpty() && grants.values.all { it }) {
            onRefresh()
            pendingActionAfterPerms?.invoke()
        } else if (isPrivileged) {
            // Root or Shizuku can lift the "restricted settings" block and grant the permission
            // (done in the engine), so continue instead of stopping the user.
            onRefresh()
            pendingActionAfterPerms?.invoke()
        } else {
            // Denied (or blocked by Android's "restricted settings" for sideloaded apps):
            // tell the user exactly where to allow it instead of failing silently.
            showPermissionHelp = true
        }
        pendingActionAfterPerms = null
    }

    val wallpaperPicker = rememberLauncherForActivityResult(
        ActivityResultContracts.PickVisualMedia()
    ) { uri ->
        if (uri != null) wallpaperPickUri = uri
    }

    fun runWithPermissions(cats: Collection<String>, action: () -> Unit) {
        // Root does not exempt RevBackup from runtime permissions: contacts/SMS/call-log/calendar
        // are read through ContentProviders, which still check the app's own grants.
        val needed = buildList {
            if ("contacts" in cats) {
                add(Manifest.permission.READ_CONTACTS)
                add(Manifest.permission.WRITE_CONTACTS)
            }
            if ("calendar" in cats) {
                add(Manifest.permission.READ_CALENDAR)
                add(Manifest.permission.WRITE_CALENDAR)
            }
            if ("messages" in cats) {
                add(Manifest.permission.READ_SMS)
            }
            if ("call_logs" in cats) {
                add(Manifest.permission.READ_CALL_LOG)
                add(Manifest.permission.WRITE_CALL_LOG)
            }
        }.filter {
            ContextCompat.checkSelfPermission(context, it) != PackageManager.PERMISSION_GRANTED
        }
        if (needed.isEmpty()) {
            action()
        } else {
            pendingActionAfterPerms = action
            permLauncher.launch(needed.toTypedArray())
        }
    }

    if (showPermissionHelp) {
        val isM3Expressive = LocalIsM3Expressive.current
        AlertDialog(
            onDismissRequest = { showPermissionHelp = false },
            shape = RoundedCornerShape(28.dp),
            containerColor = if (isM3Expressive) MaterialTheme.colorScheme.surfaceContainerHigh else AlertDialogDefaults.containerColor,
            title = {
                Text(
                    "Permission needed",
                    style = if (isM3Expressive) MaterialTheme.emphasizedTypography.titleLarge else MaterialTheme.typography.headlineSmall
                )
            },
            text = {
                Text(
                    "Android didn't allow this permission, so the backup can't read it.\n\n" +
                        "1. Tap \"Open app settings\" below.\n" +
                        "2. Open \"Permissions\" and allow Contacts, Calendar, SMS and Call logs as needed.\n" +
                        "3. If a permission is greyed out: tap the ⋮ menu (top right) and choose " +
                        "\"Allow restricted settings\", then try again.\n\n" +
                        "Then come back and tap Backup again."
                )
            },
            confirmButton = {
                Button(onClick = {
                    showPermissionHelp = false
                    runCatching {
                        context.startActivity(
                            Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS)
                                .setData(Uri.fromParts("package", context.packageName, null))
                        )
                    }
                }) { Text("Open app settings") }
            },
            dismissButton = { TextButton(onClick = { showPermissionHelp = false }) { Text("Not now") } }
        )
    }

    BackHandler(onBack = onBack)

    val stitchHeaderTitle = when (focusPreset) {
        SpecialFocusPreset.MESSAGES -> "Messages backup"
        SpecialFocusPreset.CONTACTS -> "Call logs backup"
        SpecialFocusPreset.WIFI -> "WiFi networks backup"
        SpecialFocusPreset.WALLPAPERS -> "Wallpapers backup"
        SpecialFocusPreset.CALENDAR -> "Calendar backup"
        SpecialFocusPreset.DEVICE_BT -> "Device settings"
        SpecialFocusPreset.ALL -> "Phone data backup"
    }

    Scaffold(
        containerColor = cs.surface,
        topBar = {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .statusBarsPadding()
                    .padding(horizontal = 16.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(
                    modifier = Modifier.weight(1f),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Surface(
                        onClick = onBack,
                        shape = CircleShape,
                        color = cs.surfaceContainerHigh,
                        modifier = Modifier
                            .size(44.dp)
                            .testTag("special_back_button")
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(
                                imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                                contentDescription = "Back",
                                tint = cs.onSurface,
                                modifier = Modifier.size(22.dp)
                            )
                        }
                    }
                    Text(
                        text = stitchHeaderTitle,
                        fontSize = 21.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = cs.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }

                Box {
                    Surface(
                        onClick = { showOverflowMenu = true },
                        shape = CircleShape,
                        color = cs.surfaceContainerHigh,
                        modifier = Modifier
                            .size(44.dp)
                            .testTag("special_more_button")
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(
                                imageVector = Icons.Rounded.MoreVert,
                                contentDescription = "More options",
                                tint = cs.onSurface,
                                modifier = Modifier.size(22.dp)
                            )
                        }
                    }

                    DropdownMenu(
                        expanded = showOverflowMenu,
                        onDismissRequest = { showOverflowMenu = false }
                    ) {
                        val safeAll = unlockedCategories.filter { !it.destructiveOptIn }.map { it.id }.toSet()
                        if (safeAll.size > 1) {
                            val allSelected = selectedIds.size >= safeAll.size
                            DropdownMenuItem(
                                text = { Text(if (allSelected) "Clear selection" else "Select all items") },
                                leadingIcon = {
                                    Icon(
                                        if (allSelected) Icons.Rounded.Deselect else Icons.Rounded.SelectAll,
                                        contentDescription = null
                                    )
                                },
                                onClick = {
                                    selectedIds = if (allSelected) emptySet() else safeAll
                                    showOverflowMenu = false
                                }
                            )
                        }
                        if (focusPreset == SpecialFocusPreset.MESSAGES || focusPreset == SpecialFocusPreset.ALL) {
                            DropdownMenuItem(
                                text = { Text("Preview live messages") },
                                leadingIcon = { Icon(Icons.Rounded.Visibility, contentDescription = null) },
                                onClick = {
                                    showOverflowMenu = false
                                    runWithPermissions(listOf("messages")) {
                                        onLoadMessagePreviews()
                                        showMessagePreviewSheet = true
                                    }
                                }
                            )
                        }
                        if (focusPreset == SpecialFocusPreset.CONTACTS || focusPreset == SpecialFocusPreset.ALL) {
                            DropdownMenuItem(
                                text = { Text("Preview recent calls") },
                                leadingIcon = { Icon(Icons.Rounded.History, contentDescription = null) },
                                onClick = {
                                    showOverflowMenu = false
                                    runWithPermissions(listOf("call_logs")) {
                                        onLoadCallLogPreviews()
                                        showCallLogPreviewSheet = true
                                    }
                                }
                            )
                        }
                        if (focusPreset == SpecialFocusPreset.WIFI) {
                            DropdownMenuItem(
                                text = { Text("View Wi-Fi passwords") },
                                leadingIcon = { Icon(Icons.Rounded.WifiLock, contentDescription = null) },
                                onClick = {
                                    showOverflowMenu = false
                                    onLoadWifiNetworks()
                                    showWifiNetworksSheet = true
                                }
                            )
                        }
                        DropdownMenuItem(
                            text = { Text("Refresh counts") },
                            leadingIcon = { Icon(Icons.Rounded.Refresh, contentDescription = null) },
                            onClick = {
                                showOverflowMenu = false
                                onRefresh()
                                if (focusPreset == SpecialFocusPreset.WIFI) onLoadWifiNetworks()
                            }
                        )
                    }
                }
            }
        },
        floatingActionButton = {
            if (focusPreset != SpecialFocusPreset.WIFI) {
                ExtendedFloatingActionButton(
                    onClick = {
                        if (selectedIds.isEmpty() && unlockedCategories.isNotEmpty()) {
                            selectedIds = unlockedCategories.filter { !it.destructiveOptIn }.map { it.id }.toSet()
                        }
                        if (selectedIds.isNotEmpty()) {
                            showBackupOptionsDialog = true
                        } else if (!isRooted && lockedRootCategories.isNotEmpty()) {
                            showRootRequiredNotice = true
                        }
                    },
                    shape = RoundedCornerShape(22.dp),
                    containerColor = cs.primary,
                    contentColor = cs.onPrimary,
                    modifier = Modifier
                        .navigationBarsPadding()
                        .testTag("special_backup_button")
                ) {
                    Icon(Icons.Rounded.Add, contentDescription = null, modifier = Modifier.size(20.dp))
                    Spacer(Modifier.width(8.dp))
                    Text(
                        text = "Create backup",
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.SemiBold
                    )
                }
            }
        }
    ) { pad ->
        // "Restore ..." entry points open this page scrolled to the saved backups.
        LaunchedEffect(initialTab, focusPreset) {
            if (initialTab == 1) {
                val cardsAbove = listOf(
                    focusPreset == SpecialFocusPreset.WIFI,
                    focusPreset == SpecialFocusPreset.WALLPAPERS ||
                        (focusPreset == SpecialFocusPreset.WIFI && wallpaperPreview != null),
                    focusPreset == SpecialFocusPreset.DEVICE_BT,
                    focusPreset == SpecialFocusPreset.MESSAGES && !isRooted && !isDefaultSmsApp()
                ).count { it }
                listState.animateScrollToItem(cardsAbove)
            }
        }
        LazyColumn(
            state = listState,
            modifier = Modifier
                .fillMaxSize()
                .padding(pad),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 6.dp, bottom = 104.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            // WiFi Networks Grid Card (Stitch revbackup_wifi_networks_backup)
            // WiFi Networks Grid Card
            if (focusPreset == SpecialFocusPreset.WIFI) {
                item {
                    ToolsWifiGridCard(
                        wifiNetworks = wifiNetworks,
                        isRooted = isRooted,
                        onLoadWifiNetworks = onLoadWifiNetworks,
                        onOpenWifiNetworksSheet = { showWifiNetworksSheet = true },
                        onCreateBackupClick = {
                            if (selectedIds.isEmpty()) {
                                selectedIds = unlockedCategories.filter { !it.destructiveOptIn }.map { it.id }.toSet()
                            }
                            if (selectedIds.isNotEmpty()) {
                                showBackupOptionsDialog = true
                            } else if (!isRooted && lockedRootCategories.isNotEmpty()) {
                                showRootRequiredNotice = true
                            }
                        }
                    )
                }
            }

            // Wallpapers Preview Card
            if (focusPreset == SpecialFocusPreset.WALLPAPERS || (focusPreset == SpecialFocusPreset.WIFI && wallpaperPreview != null)) {
                item {
                    ToolsWallpaperPreviewCard(
                        wallpaperPreview = wallpaperPreview,
                        wallpaperPickUri = wallpaperPickUri,
                        isRooted = isRooted,
                        onPickWallpaper = {
                            wallpaperPicker.launch(
                                PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
                            )
                        }
                    )
                }
            }

            // Warning banner for Device Settings
            if (focusPreset == SpecialFocusPreset.DEVICE_BT) {
                item { ToolsDeviceBtWarningBanner() }
            }

            // Non-root SMS default helper banner
            if (focusPreset == SpecialFocusPreset.MESSAGES && !isRooted && !isDefaultSmsApp()) {
                item {
                    ToolsSmsRoleBanner(
                        onRequestDefaultSms = {
                            runCatching {
                                val intent = com.revbackup.app.service.DefaultSmsRoleHelper.createRequestRoleIntent(context)
                                if (intent != null) {
                                    afterSmsRole = { onRefresh() }
                                    restoreSmsRoleLauncher.launch(intent)
                                }
                            }
                        }
                    )
                }
            }

            // Card: Device backups
            item {
                ToolsDeviceBackupsCard(
                    focusPreset = focusPreset,
                    scopedBackups = scopedBackups,
                    onRunWithPermissions = ::runWithPermissions,
                    onLoadMessagePreviews = onLoadMessagePreviews,
                    onOpenMessagePreviewSheet = { showMessagePreviewSheet = true },
                    onLoadCallLogPreviews = onLoadCallLogPreviews,
                    onOpenCallLogPreviewSheet = { showCallLogPreviewSheet = true },
                    onRequestRestore = { pendingRestore = it },
                    onRequestDeleteBackup = { pendingDeleteBackup = it },
                    onShareBackup = onShareBackup
                )
            }

            // Card: Cloud backups
            if (RevFeatureFlags.isCloudEnabled) item {
                ToolsCloudBackupsCard(
                    hasCloudConnected = hasCloudConnected,
                    onOpenCloudSetup = onOpenCloudSetup
                )
            }

            // Choose what to save checklist + JSON format card
            item {
                ToolsChecklistAndJsonCard(
                    unlockedCategories = unlockedCategories,
                    lockedRootCategories = lockedRootCategories,
                    selectedIds = selectedIds,
                    showRootOnlyCategories = showRootOnlyCategories,
                    showPortableJsonOption = showPortableJsonOption,
                    portableJson = portableJson,
                    onConfirmSystemSettings = { confirmSystemSettings = true },
                    onSelectedIdsChange = { selectedIds = it },
                    onToggleRootOnlyCategories = { showRootOnlyCategories = !showRootOnlyCategories },
                    onPortableJsonChange = { portableJson = it }
                )
            }
        }
    }

    when (focusPreset) {
        SpecialFocusPreset.MESSAGES -> {
            MessagesFlowScreen(
                categories = scopedCategories,
                backups = scopedBackups,
                messagePreviews = messagePreviews,
                isLoadingPreviews = isLoadingPreviews,
                isRooted = isRooted,
                isPrivileged = isPrivileged,
                hasCloudConnected = hasCloudConnected,
                onOpenCloudSetup = onOpenCloudSetup,
                onBack = onBack,
                onLoadMessagePreviews = onLoadMessagePreviews,
                isDefaultSmsApp = isDefaultSmsApp,
                runWithPermissions = ::runWithPermissions,
                onStartBackup = onStartBackup,
                onStartRestore = onStartRestore,
                onDeleteBackup = onDeleteBackup,
                onShareBackup = onShareBackup,
                onGrantRcsAppOp = onGrantRcsAppOp,
                onOpenOfflineMessages = onOpenOfflineMessages,
                loadBackupMessagePreviews = loadBackupMessagePreviews,
                onStartBackupFiltered = { c, p, d, j, u, addrs -> onStartBackupFiltered(c, p, d, j, u, addrs, emptySet()) },
                onStartRestoreFiltered = { r, c, p, addrs -> onStartRestoreFiltered(r, c, p, addrs, emptySet()) }
            )
            return
        }
        SpecialFocusPreset.CONTACTS -> {
            CallLogsFlowScreen(
                categories = scopedCategories,
                backups = scopedBackups,
                callLogPreviews = callLogPreviews,
                isLoadingPreviews = isLoadingPreviews,
                hasCloudConnected = hasCloudConnected,
                onOpenCloudSetup = onOpenCloudSetup,
                onBack = onBack,
                onLoadCallLogPreviews = onLoadCallLogPreviews,
                runWithPermissions = ::runWithPermissions,
                onStartBackup = onStartBackup,
                onStartRestore = onStartRestore,
                onDeleteBackup = onDeleteBackup,
                onShareBackup = onShareBackup,
                onStartBackupFiltered = { c, p, d, j, u, calls -> onStartBackupFiltered(c, p, d, j, u, emptySet(), calls) },
                onStartRestoreFiltered = { r, c, p, calls -> onStartRestoreFiltered(r, c, p, emptySet(), calls) }
            )
            return
        }
        SpecialFocusPreset.WALLPAPERS -> {
            WallpapersFlowScreen(
                backups = scopedBackups,
                wallpaperPreview = wallpaperPreview,
                isRooted = isRooted,
                hasCloudConnected = hasCloudConnected,
                onOpenCloudSetup = onOpenCloudSetup,
                onBack = onBack,
                onRefresh = onRefresh,
                onStartBackup = onStartBackup,
                onStartRestore = onStartRestore,
                onDeleteBackup = onDeleteBackup,
                onOpenWallpaperViewer = onOpenWallpaperViewer
            )
            return
        }
        SpecialFocusPreset.WIFI -> {
            WifiFlowScreen(
                backups = scopedBackups,
                wifiNetworks = wifiNetworks,
                isRooted = isRooted,
                hasCloudConnected = hasCloudConnected,
                wifiBatchNoticeDismissed = wifiBatchNoticeDismissed,
                onDismissWifiBatchNotice = onDismissWifiBatchNotice,
                onOpenCloudSetup = onOpenCloudSetup,
                onBack = onBack,
                onLoadWifiNetworks = onLoadWifiNetworks,
                onStartBackup = onStartBackup,
                onStartRestore = onStartRestore,
                onDeleteBackup = onDeleteBackup
            )
            return
        }
        else -> Unit
    }

    ToolsDialogsAndSheetsHost(
        focusPreset = focusPreset,
        isRooted = isRooted,
        selectedIds = selectedIds,
        showPortableJsonOption = showPortableJsonOption,
        portableJson = portableJson,
        wallpaperPickUri = wallpaperPickUri,
        showRootRequiredNotice = showRootRequiredNotice,
        confirmSystemSettings = confirmSystemSettings,
        showBackupOptionsDialog = showBackupOptionsDialog,
        pendingRestore = pendingRestore,
        pendingDeleteBackup = pendingDeleteBackup,
        showMessagePreviewSheet = showMessagePreviewSheet,
        showCallLogPreviewSheet = showCallLogPreviewSheet,
        showWifiNetworksSheet = showWifiNetworksSheet,
        messagePreviews = messagePreviews,
        callLogPreviews = callLogPreviews,
        wifiNetworks = wifiNetworks,
        isLoadingPreviews = isLoadingPreviews,
        isDefaultSmsApp = isDefaultSmsApp,
        onRunWithPermissions = ::runWithPermissions,
        onStartBackup = onStartBackup,
        onStartRestore = onStartRestore,
        onDeleteBackup = onDeleteBackup,
        onIncludeSystemSettings = { selectedIds = selectedIds + "system_settings" },
        onSetAfterSmsRole = { afterSmsRole = it },
        onLaunchSmsRole = { intent -> restoreSmsRoleLauncher.launch(intent) },
        onDismissRootRequiredNotice = { showRootRequiredNotice = false },
        onDismissConfirmSystemSettings = { confirmSystemSettings = false },
        onDismissBackupOptionsDialog = { showBackupOptionsDialog = false },
        onDismissPendingRestore = { pendingRestore = null },
        onDismissPendingDeleteBackup = { pendingDeleteBackup = null },
        onDismissMessagePreviewSheet = { showMessagePreviewSheet = false },
        onDismissCallLogPreviewSheet = { showCallLogPreviewSheet = false },
        onDismissWifiNetworksSheet = { showWifiNetworksSheet = false }
    )
}
