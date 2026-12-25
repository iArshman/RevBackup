package com.revbackup.app.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Cloud
import androidx.compose.material.icons.rounded.CreateNewFolder
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Folder
import androidx.compose.material.icons.rounded.History
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.TabRowDefaults.tabIndicatorOffset
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.revbackup.app.ui.components.DestructiveConfirmDialog
import com.revbackup.app.ui.components.M3ExpressiveSheetDragHandle
import com.revbackup.app.ui.components.RevNativeFolderPickerDialog
import com.revbackup.app.ui.theme.LocalIsM3Expressive
import com.revbackup.app.ui.theme.LocalVaultColors
import com.revbackup.app.ui.theme.emphasizedTypography
import com.revbackup.core.api.RevFormatters
import com.revbackup.core.model.DirectoryEntry
import com.revbackup.core.model.FolderBookmark
import com.revbackup.core.model.PathBackupRecord
import com.revbackup.core.model.StorageVolumeInfo
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

internal enum class FolderScreenMode { LIST, NEW_SETUP, DETAIL, SELECT }

internal data class LiveFolderStats(
    val lastModifiedMs: Long = 0L,
    val totalBytes: Long = 0L,
    val itemCount: Int = 0
)

internal fun formatFolderDate(ms: Long): String {
    if (ms <= 0L) return "Unknown"
    return runCatching {
        SimpleDateFormat("EEEE, MMMM d, yyyy h:mm a", Locale.getDefault()).format(Date(ms))
    }.getOrDefault("Unknown")
}

internal fun formatFolderRelAgo(iso: String): String {
    if (iso.isBlank()) return ""
    return runCatching {
        val parsed = java.time.Instant.parse(iso).toEpochMilli()
        val mins = ((System.currentTimeMillis() - parsed) / 60_000L).coerceAtLeast(0L)
        when {
            mins < 1L -> "0 minutes ago"
            mins < 60L -> "$mins minute${if (mins == 1L) "" else "s"} ago"
            mins < 1440L -> "${mins / 60L} hour${if (mins / 60L == 1L) "" else "s"} ago"
            else -> "${mins / 1440L} day${if (mins / 1440L == 1L) "" else "s"} ago"
        }
    }.getOrDefault("")
}

/**
 * Clean Folder Backups experience:
 * - 2-tab layout (`Local folder setups` | `Cloud backups`)
 * - Full-screen `New folder setup` with native folder picker (ZERO SAF!) + Display name (0/30)
 * - Clean `Folder Detail` screen (`Open folder` / `Delete setup` single-line pills, LAST MODIFIED,
 *   SIZE, `+ Backup`, `Device backups` with Base backup & `Restore`, `Cloud backups`)
 * - `Backup strategy` & `Restore strategy` bottom sheets
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun FoldersScreen(
    volumes: List<StorageVolumeInfo>,
    currentPath: String,
    parentPath: String?,
    entries: List<DirectoryEntry>,
    backups: List<PathBackupRecord>,
    bookmarks: List<FolderBookmark>,
    initialTab: Int = 0,
    hasCloudConnected: Boolean = false,
    onOpenCloudSetup: () -> Unit = {},
    onBack: () -> Unit,
    onBrowse: (String) -> Unit,
    onCreateDir: (String) -> Unit,
    onStartBackup: (String, String, String, String) -> Unit,
    onStartRestore: (String, String, String) -> Unit,
    onDeleteBackup: (String) -> Unit = {},
    onShareBackup: (String) -> Unit = {},
    onAddLocalBookmark: (String) -> Unit = {},
    onRemoveBookmark: (String) -> Unit = {},
    onBackupBookmark: (FolderBookmark, String, String) -> Unit = { _, _, _ -> }
) {
    val context = LocalContext.current
    val cs = MaterialTheme.colorScheme
    val vault = LocalVaultColors.current

    var selectedTab by remember(initialTab) { mutableIntStateOf(initialTab.coerceIn(0, 1)) }
    var screenMode by remember { mutableStateOf(FolderScreenMode.LIST) }
    var activeBookmark by remember { mutableStateOf<FolderBookmark?>(null) }

    // Quick actions / batch selection (0 = backup, 1 = restore, 2 = delete local backups)
    var showQuickSheet by remember { mutableStateOf(false) }
    var selectAction by remember { mutableIntStateOf(0) }
    var selectedIds by remember { mutableStateOf(setOf<String>()) }

    // New setup state
    var setupPickedPath by remember { mutableStateOf("") }
    var setupDisplayName by remember { mutableStateOf("") }
    var showNativePickerForSetup by remember { mutableStateOf(false) }

    // Detail screen strategy sheets
    var showBackupStrategySheet by remember { mutableStateOf(false) }
    var pendingRestoreRecord by remember { mutableStateOf<PathBackupRecord?>(null) }
    var customRestoreLocation by remember { mutableStateOf("") }
    var showNativePickerForRestore by remember { mutableStateOf(false) }
    var pendingDeleteBookmark by remember { mutableStateOf<FolderBookmark?>(null) }
    var pendingDeleteBackup by remember { mutableStateOf<PathBackupRecord?>(null) }

    val primaryRoot = remember(volumes) {
        volumes.firstOrNull()?.path?.trimEnd('/') ?: "/storage/emulated/0"
    }

    // Merge bookmarks + any backed-up folder paths not yet in bookmarks so user always sees their folders
    val localSetups = remember(bookmarks, backups) {
        val existingPaths = bookmarks.map { it.uriOrPath.trimEnd('/') }.toSet()
        val inferred = backups
            .map { it.sourcePath.trimEnd('/') }
            .filter { it.startsWith("/") && it !in existingPaths }
            .distinct()
            .map { path ->
                FolderBookmark(
                    id = "inferred:$path",
                    name = path.substringAfterLast('/').ifBlank { path },
                    uriOrPath = path,
                    isSafUri = false
                )
            }
        bookmarks + inferred
    }

    BackHandler(enabled = screenMode != FolderScreenMode.LIST) {
        screenMode = FolderScreenMode.LIST
        activeBookmark = null
    }

    when (screenMode) {
        FolderScreenMode.LIST -> {
            FoldersListView(
                selectedTab = selectedTab,
                localSetups = localSetups,
                backups = backups,
                hasCloudConnected = hasCloudConnected,
                onBack = onBack,
                onSelectTab = { selectedTab = it },
                onOpenQuickSheet = { showQuickSheet = true },
                onOpenNewSetup = {
                    setupPickedPath = ""
                    setupDisplayName = ""
                    screenMode = FolderScreenMode.NEW_SETUP
                },
                onOpenDetail = {
                    activeBookmark = it
                    screenMode = FolderScreenMode.DETAIL
                },
                onStartDeleteSelect = { id ->
                    selectAction = 2
                    selectedIds = setOf(id)
                    screenMode = FolderScreenMode.SELECT
                },
                onBackupBookmark = onBackupBookmark,
                onOpenCloudSetup = onOpenCloudSetup
            )
        }

        FolderScreenMode.SELECT -> {
            FoldersSelectView(
                selectAction = selectAction,
                selectedIds = selectedIds,
                localSetups = localSetups,
                backups = backups,
                onSelectedIdsChange = { selectedIds = it },
                onBackToList = { screenMode = FolderScreenMode.LIST },
                onStartBackup = onStartBackup,
                onStartRestore = onStartRestore,
                onDeleteBackup = onDeleteBackup
            )
        }

        FolderScreenMode.NEW_SETUP -> {
            Scaffold(
                containerColor = cs.background,
                topBar = {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .statusBarsPadding()
                            .padding(horizontal = 12.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Surface(
                            onClick = { screenMode = FolderScreenMode.LIST },
                            shape = CircleShape,
                            color = cs.surfaceContainerHigh,
                            modifier = Modifier.size(42.dp)
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Icon(Icons.AutoMirrored.Rounded.ArrowBack, "Back", tint = cs.onSurface, modifier = Modifier.size(20.dp))
                            }
                        }
                        Text(
                            text = "New folder setup",
                            style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.SemiBold),
                            color = cs.onSurface
                        )
                    }
                },
                bottomBar = {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .navigationBarsPadding()
                            .padding(horizontal = 20.dp, vertical = 16.dp),
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        TextButton(
                            onClick = { screenMode = FolderScreenMode.LIST },
                            modifier = Modifier.height(48.dp)
                        ) {
                            Text("Cancel", style = MaterialTheme.typography.titleSmall)
                        }
                        Button(
                            onClick = {
                                if (setupPickedPath.isNotBlank()) {
                                    onAddLocalBookmark(setupPickedPath)
                                    val created = FolderBookmark(
                                        id = "local:$setupPickedPath",
                                        name = setupDisplayName.trim().ifBlank {
                                            setupPickedPath.substringAfterLast('/').ifBlank { "Folder" }
                                        },
                                        uriOrPath = setupPickedPath,
                                        isSafUri = false
                                    )
                                    activeBookmark = created
                                    screenMode = FolderScreenMode.DETAIL
                                }
                            },
                            enabled = setupPickedPath.isNotBlank(),
                            shape = CircleShape,
                            colors = ButtonDefaults.buttonColors(
                                containerColor = cs.primary,
                                contentColor = cs.onPrimary
                            ),
                            modifier = Modifier
                                .weight(1f)
                                .height(48.dp)
                                .testTag("folder_save_setup_button")
                        ) {
                            Text("SAVE", fontWeight = FontWeight.Bold)
                        }
                    }
                }
            ) { pad ->
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(pad)
                        .padding(horizontal = 20.dp, vertical = 14.dp),
                    verticalArrangement = Arrangement.spacedBy(18.dp)
                ) {
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(
                            text = "Folder to backup",
                            style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Medium),
                            color = cs.onSurfaceVariant
                        )
                        Surface(
                            onClick = {
                                onBrowse(setupPickedPath.ifBlank { primaryRoot })
                                showNativePickerForSetup = true
                            },
                            shape = RoundedCornerShape(14.dp),
                            color = cs.surfaceContainer,
                            border = BorderStroke(1.dp, cs.outline),
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("folder_pick_path_field")
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 16.dp, vertical = 16.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(12.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.Folder,
                                    contentDescription = null,
                                    tint = cs.primary
                                )
                                Text(
                                    text = setupPickedPath.ifBlank { "Tap to browse folders on device…" },
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = if (setupPickedPath.isBlank()) cs.onSurfaceVariant else cs.onSurface,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f)
                                )
                            }
                        }
                    }

                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(
                            text = "Display name",
                            style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Medium),
                            color = cs.onSurfaceVariant
                        )
                        OutlinedTextField(
                            value = setupDisplayName,
                            onValueChange = { if (it.length <= 30) setupDisplayName = it },
                            placeholder = { Text("e.g. Alarms, Documents, Photos") },
                            singleLine = true,
                            supportingText = {
                                Text(
                                    text = "${setupDisplayName.length}/30",
                                    modifier = Modifier.fillMaxWidth(),
                                    textAlign = TextAlign.End
                                )
                            },
                            shape = RoundedCornerShape(14.dp),
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                }
            }
        }


        FolderScreenMode.DETAIL -> {
            FoldersDetailView(
                activeBookmark = activeBookmark,
                localSetups = localSetups,
                backups = backups,
                hasCloudConnected = hasCloudConnected,
                showBackupStrategySheet = showBackupStrategySheet,
                pendingRestoreRecord = pendingRestoreRecord,
                customRestoreLocation = customRestoreLocation,
                onBackToList = { screenMode = FolderScreenMode.LIST },
                onClearActiveBookmark = { activeBookmark = null },
                onRequestDeleteBookmark = { pendingDeleteBookmark = it },
                onOpenBackupStrategySheet = { showBackupStrategySheet = true },
                onDismissBackupStrategySheet = { showBackupStrategySheet = false },
                onRequestDeleteBackup = { pendingDeleteBackup = it },
                onCustomRestoreLocationChange = { customRestoreLocation = it },
                onRequestRestoreRecord = { pendingRestoreRecord = it },
                onDismissRestoreRecord = { pendingRestoreRecord = null },
                onOpenNativePickerForRestore = { showNativePickerForRestore = true },
                onBackupBookmark = onBackupBookmark,
                onStartRestore = onStartRestore,
                onShareBackup = onShareBackup,
                primaryRoot = primaryRoot,
                onBrowse = onBrowse,
                onStartBackup = onStartBackup,
                onOpenCloudSetup = onOpenCloudSetup
            )
        }
    }

    if (showNativePickerForSetup) {
        RevNativeFolderPickerDialog(
            title = "Select folder to backup",
            confirmLabel = "Select this folder",
            initialPath = setupPickedPath.ifBlank { primaryRoot },
            volumes = volumes,
            currentPath = currentPath,
            parentPath = parentPath,
            entries = entries,
            onBrowse = onBrowse,
            onCreateDir = onCreateDir,
            onConfirm = { picked ->
                setupPickedPath = picked
                if (setupDisplayName.isBlank()) {
                    setupDisplayName = picked.substringAfterLast('/').take(30)
                }
                showNativePickerForSetup = false
            },
            onDismiss = { showNativePickerForSetup = false }
        )
    }

    if (showNativePickerForRestore) {
        RevNativeFolderPickerDialog(
            title = "Select restore destination",
            confirmLabel = "Restore here",
            initialPath = customRestoreLocation.ifBlank { primaryRoot },
            volumes = volumes,
            currentPath = currentPath,
            parentPath = parentPath,
            entries = entries,
            onBrowse = onBrowse,
            onCreateDir = onCreateDir,
            onConfirm = { picked ->
                customRestoreLocation = picked
                showNativePickerForRestore = false
            },
            onDismiss = { showNativePickerForRestore = false }
        )
    }

    if (showQuickSheet) {
        val isM3Expressive = LocalIsM3Expressive.current
        ModalBottomSheet(
            onDismissRequest = { showQuickSheet = false },
            sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
            containerColor = cs.surfaceContainer,
            shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp),
            dragHandle = {
                if (isM3Expressive) M3ExpressiveSheetDragHandle()
                else androidx.compose.material3.BottomSheetDefaults.DragHandle()
            }
        ) {
            Column(modifier = Modifier.fillMaxWidth().navigationBarsPadding().padding(horizontal = 20.dp).padding(bottom = 28.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(
                    "Quick actions",
                    style = if (isM3Expressive) MaterialTheme.emphasizedTypography.titleLarge
                    else MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                    color = cs.onSurface,
                    modifier = Modifier.padding(bottom = 8.dp)
                )
                @Composable
                fun QRow(icon: androidx.compose.ui.graphics.vector.ImageVector, label: String, onClick: () -> Unit) {
                    Row(
                        modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).clickable(onClick = onClick).padding(horizontal = 8.dp, vertical = 14.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(16.dp)
                    ) {
                        Icon(icon, null, tint = cs.primary)
                        Text(label, style = MaterialTheme.typography.bodyLarge, color = cs.onSurface)
                    }
                }
                QRow(Icons.Rounded.CreateNewFolder, "New folder setup") {
                    showQuickSheet = false
                    setupPickedPath = ""
                    setupDisplayName = ""
                    screenMode = FolderScreenMode.NEW_SETUP
                }
                QRow(Icons.Rounded.CheckCircle, "Backup") {
                    showQuickSheet = false
                    selectAction = 0
                    selectedIds = localSetups.map { it.id }.toSet()
                    screenMode = FolderScreenMode.SELECT
                }
                QRow(Icons.Rounded.History, "Restore") {
                    showQuickSheet = false
                    selectAction = 1
                    selectedIds = emptySet()
                    screenMode = FolderScreenMode.SELECT
                }
                QRow(Icons.Rounded.DeleteOutline, "Delete local backup") {
                    showQuickSheet = false
                    selectAction = 2
                    selectedIds = emptySet()
                    screenMode = FolderScreenMode.SELECT
                }
            }
        }
    }

    pendingDeleteBookmark?.let { bm ->
        DestructiveConfirmDialog(
            title = "Remove folder setup?",
            message = "Remove '${bm.name}' from folder setups? Your actual files on device are not deleted.",
            confirmLabel = "Remove",
            onConfirm = {
                onRemoveBookmark(bm.id)
                pendingDeleteBookmark = null
                activeBookmark = null
                screenMode = FolderScreenMode.LIST
            },
            onDismiss = { pendingDeleteBookmark = null }
        )
    }

    pendingDeleteBackup?.let { rec ->
        DestructiveConfirmDialog(
            title = "Delete folder backup?",
            message = "Permanently delete this local folder backup (${RevFormatters.formatBytes(rec.sizeBytes)})?",
            confirmLabel = "Delete",
            onConfirm = {
                onDeleteBackup(rec.ref)
                pendingDeleteBackup = null
            },
            onDismiss = { pendingDeleteBackup = null }
        )
    }
}
