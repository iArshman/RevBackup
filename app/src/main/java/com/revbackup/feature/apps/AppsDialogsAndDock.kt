package com.revbackup.app.ui.screens

import android.graphics.Bitmap
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Label
import androidx.compose.material.icons.automirrored.rounded.PlaylistAddCheck
import androidx.compose.material.icons.automirrored.rounded.Sort
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.revbackup.app.data.preferences.AppSwipeAction
import com.revbackup.app.data.preferences.CustomAppLabel
import com.revbackup.app.ui.components.*
import com.revbackup.app.ui.theme.LocalIsM3Expressive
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

@Composable
internal fun AppsContextualDock(
    state: AppsUiState,
    filtered: List<AppEntry>,
    isExpressive: Boolean,
    isDestructiveMode: Boolean,
    onClearSelection: () -> Unit,
    onShowBatchActionsMenu: () -> Unit,
    onShowBatchBackupSheet: () -> Unit,
    onShowBatchRestoreSheet: () -> Unit,
    onShowDeleteBackupSheet: () -> Unit,
    onShowSetLabelsSheet: () -> Unit,
    onShowEnableDisableSheet: () -> Unit,
    onShowUninstallSheet: () -> Unit,
    onShowExportListSheet: () -> Unit,
    modifier: Modifier = Modifier
) {
    val csDock = MaterialTheme.colorScheme
    Box(
        modifier = modifier
            .navigationBarsPadding()
            .padding(horizontal = 16.dp, vertical = 20.dp)
    ) {
        if (state.screenMode == AppsScreenMode.LOCAL_APPS) {
            if (filtered.isNotEmpty()) {
                if (isExpressive) {
                    M3ExpressiveButton(
                        text = "Batch actions",
                        onClick = { onShowBatchActionsMenu() },
                        icon = Icons.AutoMirrored.Rounded.PlaylistAddCheck,
                        style = M3ButtonStyle.FILLED,
                        size = M3ButtonSize.MEDIUM,
                        modifier = Modifier.testTag("apps_batch_actions_fab")
                    )
                } else {
                    ExtendedFloatingActionButton(
                        onClick = { onShowBatchActionsMenu() },
                        shape = RoundedCornerShape(24.dp),
                        containerColor = csDock.primary,
                        contentColor = csDock.onPrimary,
                        elevation = FloatingActionButtonDefaults.elevation(defaultElevation = 8.dp),
                        modifier = Modifier.testTag("apps_batch_actions_fab"),
                        icon = {
                            Icon(
                                imageVector = Icons.AutoMirrored.Rounded.PlaylistAddCheck,
                                contentDescription = null
                            )
                        },
                        text = {
                            Text("Batch actions", fontWeight = FontWeight.SemiBold)
                        }
                    )
                }
            }
        } else {
            AnimatedVisibility(
                visible = state.selectedPackages.isNotEmpty(),
                enter = fadeIn(RevMotion.fastEffects()) + slideInVertically(RevMotion.defaultSpatial()) { it / 2 },
                exit = fadeOut(RevMotion.fastEffects()) + slideOutVertically(RevMotion.fastSpatial()) { it / 2 }
            ) {
                val fabContainer = if (isDestructiveMode) csDock.error else csDock.primary
                val fabContent = if (isDestructiveMode) csDock.onError else csDock.onPrimary
                val (fabLabel, fabIcon) = when {
                    state.screenMode.isBackupFamily -> "Backup options" to Icons.Rounded.Backup
                    state.screenMode.isRestoreFamily -> "Restore options" to Icons.Rounded.Restore
                    state.screenMode == AppsScreenMode.DELETE_LOCAL_BACKUP -> "Delete backup" to Icons.Rounded.DeleteOutline
                    state.screenMode == AppsScreenMode.SET_APP_LABELS -> "Batch actions" to Icons.AutoMirrored.Rounded.Label
                    state.screenMode == AppsScreenMode.ENABLE_DISABLE_APPS -> "Batch actions" to Icons.Rounded.ToggleOn
                    state.screenMode == AppsScreenMode.UNINSTALL_USER_APPS -> "Uninstall" to Icons.Rounded.DeleteForever
                    state.screenMode == AppsScreenMode.EXPORT_APPS_LIST -> "Export list" to Icons.Rounded.IosShare
                    else -> "Batch actions" to Icons.AutoMirrored.Rounded.PlaylistAddCheck
                }
                val triggerPrimaryBatch: () -> Unit = {
                    when {
                        state.screenMode.isBackupFamily -> onShowBatchBackupSheet()
                        state.screenMode.isRestoreFamily -> onShowBatchRestoreSheet()
                        state.screenMode == AppsScreenMode.DELETE_LOCAL_BACKUP -> onShowDeleteBackupSheet()
                        state.screenMode == AppsScreenMode.SET_APP_LABELS -> onShowSetLabelsSheet()
                        state.screenMode == AppsScreenMode.ENABLE_DISABLE_APPS -> onShowEnableDisableSheet()
                        state.screenMode == AppsScreenMode.UNINSTALL_USER_APPS -> onShowUninstallSheet()
                        state.screenMode == AppsScreenMode.EXPORT_APPS_LIST -> onShowExportListSheet()
                    }
                }
                if (isExpressive) {
                    M3ExpressiveFloatingToolbar(
                        containerColor = if (isDestructiveMode) csDock.errorContainer else csDock.surfaceContainerHigh
                    ) {
                        IconButton(
                            onClick = onClearSelection,
                            modifier = Modifier.minimumInteractiveComponentSize()
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Close,
                                contentDescription = "Clear selection",
                                tint = if (isDestructiveMode) csDock.onErrorContainer else csDock.onSurface
                            )
                        }
                        Surface(
                            shape = CircleShape,
                            color = if (isDestructiveMode) csDock.error.copy(alpha = 0.16f) else csDock.secondaryContainer
                        ) {
                            Text(
                                text = "${state.selectedPackages.size} selected",
                                style = MaterialTheme.emphasizedTypography.labelLarge.tabular(),
                                color = if (isDestructiveMode) csDock.onErrorContainer else csDock.onSecondaryContainer,
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp)
                            )
                        }
                        M3ExpressiveButton(
                            text = fabLabel,
                            onClick = triggerPrimaryBatch,
                            icon = fabIcon,
                            style = if (isDestructiveMode) M3ButtonStyle.DESTRUCTIVE else M3ButtonStyle.FILLED,
                            size = M3ButtonSize.DEFAULT,
                            modifier = Modifier.testTag("batch_backup_button")
                        )
                    }
                } else {
                    ExtendedFloatingActionButton(
                        onClick = triggerPrimaryBatch,
                        shape = RoundedCornerShape(24.dp),
                        containerColor = fabContainer,
                        contentColor = fabContent,
                        elevation = FloatingActionButtonDefaults.elevation(defaultElevation = 8.dp),
                        modifier = Modifier.testTag("batch_backup_button"),
                        icon = {
                            Icon(imageVector = fabIcon, contentDescription = null)
                        },
                        text = {
                            Text(
                                text = fabLabel,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1,
                                softWrap = false
                            )
                        }
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class, ExperimentalMaterial3Api::class)
@Composable
internal fun AppsScreenModalsHost(
    state: AppsUiState,
    allTags: List<String>,
    users: List<AndroidUser>,
    destinations: List<DestinationConfig>,
    isRooted: Boolean,
    isPrivileged: Boolean,
    engineConfig: AppEngineConfig,
    presets: List<BackupPreset>,
    appTags: Map<String, List<String>>,
    customLabels: List<CustomAppLabel>,
    hasCloudConnected: Boolean,
    selectedEstimatedBytes: Long,
    showFilterSheet: Boolean,
    actionMenuApp: AppEntry?,
    showBatchActionsMenu: Boolean,
    showBatchBackupSheet: Boolean,
    showBatchRestoreSheet: Boolean,
    showDeleteBackupSheet: Boolean,
    showSetLabelsSheet: Boolean,
    showEnableDisableSheet: Boolean,
    showUninstallSheet: Boolean,
    showExportListSheet: Boolean,
    pendingSwipeChoice: Pair<AppEntry, List<AppSwipeAction>>?,
    editingTagsForApp: AppEntry?,
    getCachedAppIcon: (String) -> Bitmap?,
    onApplySortAndFilters: (AppFilter, AppSortOrder, Boolean, FavoritesFilter, LabelsFilter, Set<String>, Int) -> Unit,
    onExecuteSwipeAction: (AppEntry, AppSwipeAction) -> Unit,
    onInspectApp: (AppEntry?) -> Unit,
    onToggleExclude: (String) -> Unit,
    onUninstallAppSilently: (String) -> Unit,
    onShareAppApk: (String) -> Unit,
    onEnterBatchMode: (AppsScreenMode) -> Unit,
    onOpenCloudSetup: () -> Unit,
    onStartBatchBackup: (BackupRequest) -> Unit,
    onStartQuickBatchRestore: (Set<BackupItemType>) -> Unit,
    onBatchDeleteLocalBackups: (Boolean) -> Unit,
    onBatchUpdateAppLabels: (BatchLabelUpdateMode, List<String>) -> Unit,
    onOpenManageLabels: () -> Unit,
    onBatchSetAppsEnabled: (Boolean) -> Unit,
    onBatchUninstallApps: () -> Unit,
    onExportAppsList: (String) -> Unit,
    onSetAppTags: (String, String) -> Unit,
    onSetEditingTagsForApp: (AppEntry?) -> Unit,
    onDismissFilterSheet: () -> Unit,
    onDismissActionMenuApp: () -> Unit,
    onDismissBatchActionsMenu: () -> Unit,
    onDismissBatchBackupSheet: () -> Unit,
    onDismissBatchRestoreSheet: () -> Unit,
    onDismissDeleteBackupSheet: () -> Unit,
    onDismissSetLabelsSheet: () -> Unit,
    onDismissEnableDisableSheet: () -> Unit,
    onDismissUninstallSheet: () -> Unit,
    onDismissExportListSheet: () -> Unit,
    onDismissPendingSwipeChoice: () -> Unit,
    onDismissEditingTagsForApp: () -> Unit
) {
    // Combined Sort + Filter Bottom Sheet
    if (showFilterSheet) {
        AppsSortFilterBottomSheet(
            state = state,
            allTags = allTags,
            users = users,
            onApply = onApplySortAndFilters,
            onDismiss = { onDismissFilterSheet() }
        )
    }

    // Per-App 3-Dot & Long-Press Action Sheet
    actionMenuApp?.let { target ->
        val tagsForTarget = appTags[target.packageName].orEmpty()
        val isFav = tagsForTarget.any { it.equals("Favorites", ignoreCase = true) }
        val iconBmp = remember(target.packageName) { getCachedAppIcon(target.packageName) }
        AppRowActionSheet(
            app = target,
            iconBitmap = iconBmp,
            isFavorite = isFav,
            isPrivileged = isPrivileged,
            onToggleFavorite = { onExecuteSwipeAction(target, AppSwipeAction.FAVORITE) },
            onOpenBackupRestore = { onInspectApp(target) },
            onSetLabels = { onSetEditingTagsForApp(target) },
            onToggleBlacklist = { onToggleExclude(target.packageName) },
            onToggleEnableDisable = { onExecuteSwipeAction(target, AppSwipeAction.ENABLE_DISABLE) },
            onUninstallSilent = { onUninstallAppSilently(target.packageName) },
            onShareApk = { onShareAppApk(target.packageName) },
            onDismiss = { onDismissActionMenuApp() }
        )
    }

    // Action-First Batch Menu & Contextual Bottom Sheets
    if (showBatchActionsMenu) {
        AppsBatchActionsMenuSheet(
            hasCloudConnected = hasCloudConnected,
            isPrivileged = isPrivileged,
            onSelectMode = { mode ->
                onDismissBatchActionsMenu()
                onEnterBatchMode(mode)
            },
            onOpenCloudSetup = {
                onDismissBatchActionsMenu()
                onOpenCloudSetup()
            },
            onDismiss = { onDismissBatchActionsMenu() }
        )
    }

    if (showBatchBackupSheet) {
        BatchBackupOptionsSheet(
            count = state.selectedPackages.size,
            estimatedSizeBytes = selectedEstimatedBytes,
            destinations = destinations,
            isRooted = isRooted,
            isPrivileged = isPrivileged,
            engineConfig = engineConfig,
            presets = presets,
            initialDestId = state.batchTargetDestId,
            onConfirm = { template ->
                onDismissBatchBackupSheet()
                onStartBatchBackup(template)
            },
            onDismiss = { onDismissBatchBackupSheet() }
        )
    }

    if (showBatchRestoreSheet) {
        AppsBatchRestoreOptionsSheet(
            count = state.selectedPackages.size,
            isRooted = isRooted,
            isPrivileged = isPrivileged,
            onConfirm = { parts ->
                onDismissBatchRestoreSheet()
                onStartQuickBatchRestore(parts)
            },
            onDismiss = { onDismissBatchRestoreSheet() }
        )
    }

    if (showDeleteBackupSheet) {
        DeleteLocalBackupSheet(
            selectedAppsCount = state.selectedPackages.size,
            onConfirmDelete = { keepLatest ->
                onDismissDeleteBackupSheet()
                onBatchDeleteLocalBackups(keepLatest)
            },
            onDismiss = { onDismissDeleteBackupSheet() }
        )
    }

    if (showSetLabelsSheet) {
        SetAppLabelsSheet(
            selectedPackages = state.selectedPackages,
            appTags = appTags,
            customLabels = customLabels,
            onApplyLabels = { mode, labels ->
                onDismissSetLabelsSheet()
                onBatchUpdateAppLabels(mode, labels)
            },
            onOpenManageLabels = {
                onDismissSetLabelsSheet()
                onOpenManageLabels()
            },
            onDismiss = { onDismissSetLabelsSheet() }
        )
    }

    if (showEnableDisableSheet) {
        EnableDisableAppsSheet(
            selectedCount = state.selectedPackages.size,
            onSetEnabled = { enable ->
                onDismissEnableDisableSheet()
                onBatchSetAppsEnabled(enable)
            },
            onDismiss = { onDismissEnableDisableSheet() }
        )
    }

    if (showUninstallSheet) {
        UninstallUserAppsSheet(
            selectedCount = state.selectedPackages.size,
            onConfirmUninstall = {
                onDismissUninstallSheet()
                onBatchUninstallApps()
            },
            onDismiss = { onDismissUninstallSheet() }
        )
    }

    if (showExportListSheet) {
        ExportAppsListSheet(
            selectedCount = state.selectedPackages.size,
            onExportFormat = { fmt ->
                onDismissExportListSheet()
                onExportAppsList(fmt)
            },
            onDismiss = { onDismissExportListSheet() }
        )
    }

    pendingSwipeChoice?.let { (targetApp, actions) ->
        val isExpressiveDialog = LocalIsM3Expressive.current
        AlertDialog(
            onDismissRequest = { onDismissPendingSwipeChoice() },
            shape = RoundedCornerShape(28.dp),
            containerColor = if (isExpressiveDialog) MaterialTheme.colorScheme.surfaceContainerHigh else AlertDialogDefaults.containerColor,
            title = {
                Text(
                    text = targetApp.label,
                    style = if (isExpressiveDialog) MaterialTheme.emphasizedTypography.headlineSmall else MaterialTheme.typography.headlineSmall,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    actions.forEachIndexed { idx, act ->
                        val isPrimary = idx == 0
                        if (isExpressiveDialog) {
                            M3ExpressiveButton(
                                text = act.label,
                                onClick = {
                                    onDismissPendingSwipeChoice()
                                    onExecuteSwipeAction(targetApp, act)
                                },
                                icon = swipeActionIcon(act),
                                style = if (isPrimary) M3ButtonStyle.FILLED else M3ButtonStyle.TONAL,
                                size = M3ButtonSize.DEFAULT,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag(if (isPrimary) "swipe_choice_primary_${act.name}" else "swipe_choice_secondary_${act.name}")
                            )
                        } else if (isPrimary) {
                            Button(
                                onClick = {
                                    onDismissPendingSwipeChoice()
                                    onExecuteSwipeAction(targetApp, act)
                                },
                                shape = CircleShape,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(48.dp)
                                    .testTag("swipe_choice_primary_${act.name}")
                            ) {
                                Icon(swipeActionIcon(act), contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.width(8.dp))
                                Text(act.label, fontWeight = FontWeight.SemiBold)
                            }
                        } else {
                            FilledTonalButton(
                                onClick = {
                                    onDismissPendingSwipeChoice()
                                    onExecuteSwipeAction(targetApp, act)
                                },
                                shape = CircleShape,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(48.dp)
                                    .testTag("swipe_choice_secondary_${act.name}")
                            ) {
                                Icon(swipeActionIcon(act), contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.width(8.dp))
                                Text(act.label, fontWeight = FontWeight.SemiBold)
                            }
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { onDismissPendingSwipeChoice() }) { Text("Cancel") }
            }
        )
    }

    editingTagsForApp?.let { targetApp ->
        val isExpressiveDialog = LocalIsM3Expressive.current
        var rawTags by remember(targetApp.packageName) {
            mutableStateOf(appTags[targetApp.packageName].orEmpty().joinToString(", "))
        }
        val activeSet = remember(rawTags) {
            rawTags.split(",").map { it.trim().lowercase() }.filter { it.isNotBlank() }.toSet()
        }
        AlertDialog(
            onDismissRequest = { onDismissEditingTagsForApp() },
            shape = RoundedCornerShape(28.dp),
            containerColor = if (isExpressiveDialog) MaterialTheme.colorScheme.surfaceContainerHigh else AlertDialogDefaults.containerColor,
            title = {
                Text(
                    text = "Labels for ${targetApp.label}",
                    style = if (isExpressiveDialog) MaterialTheme.emphasizedTypography.headlineSmall else MaterialTheme.typography.headlineSmall
                )
            },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    if (customLabels.isNotEmpty()) {
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            customLabels.forEach { lbl ->
                                val picked = activeSet.contains(lbl.name.lowercase())
                                val bg = Color(lbl.colorHex)
                                val fg = if (isLightColor(bg)) Color(0xFF121417) else Color.White
                                Surface(
                                    shape = if (isExpressiveDialog && picked) CircleShape else RoundedCornerShape(10.dp),
                                    color = if (picked) bg else bg.copy(alpha = 0.22f),
                                    border = if (picked) null else BorderStroke(1.dp, bg.copy(alpha = 0.6f)),
                                    modifier = Modifier
                                        .minimumInteractiveComponentSize()
                                        .clip(if (isExpressiveDialog && picked) CircleShape else RoundedCornerShape(10.dp))
                                        .clickable {
                                            val curr = rawTags.split(",").map { it.trim() }.filter { it.isNotBlank() }.toMutableList()
                                            if (picked) {
                                                curr.removeAll { it.equals(lbl.name, ignoreCase = true) }
                                            } else {
                                                curr.add(lbl.name)
                                            }
                                            rawTags = curr.joinToString(", ")
                                        }
                                ) {
                                    Row(
                                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                                    ) {
                                        if (picked) {
                                            Icon(Icons.Rounded.Check, null, tint = fg, modifier = Modifier.size(14.dp))
                                        }
                                        Text(
                                            text = lbl.name,
                                            style = MaterialTheme.typography.labelMedium,
                                            fontWeight = FontWeight.SemiBold,
                                            color = if (picked) fg else MaterialTheme.colorScheme.onSurface
                                        )
                                    }
                                }
                            }
                        }
                    }
                    OutlinedTextField(
                        value = rawTags,
                        onValueChange = { rawTags = it },
                        label = { Text("Labels") },
                        placeholder = { Text("e.g. Work, Games, Banking") },
                        shape = RoundedCornerShape(16.dp),
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    TextButton(
                        onClick = {
                            onDismissEditingTagsForApp()
                            onOpenManageLabels()
                        },
                        contentPadding = PaddingValues(0.dp)
                    ) {
                        Icon(Icons.Rounded.Edit, null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Manage app labels")
                    }
                }
            },
            confirmButton = {
                if (isExpressiveDialog) {
                    M3ExpressiveButton(
                        text = "Save labels",
                        onClick = {
                            onSetAppTags(targetApp.packageName, rawTags)
                            onDismissEditingTagsForApp()
                        },
                        size = M3ButtonSize.SMALL
                    )
                } else {
                    Button(
                        shape = CircleShape,
                        onClick = {
                            onSetAppTags(targetApp.packageName, rawTags)
                            onDismissEditingTagsForApp()
                        }
                    ) { Text("Save labels") }
                }
            },
            dismissButton = {
                TextButton(onClick = { onDismissEditingTagsForApp() }) { Text("Cancel") }
            }
        )
    }
}
