package com.revbackup.app.ui.screens

import com.revbackup.app.RevFeatureFlags
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Bolt
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Cloud
import androidx.compose.material.icons.rounded.CloudDownload
import androidx.compose.material.icons.rounded.CloudOff
import androidx.compose.material.icons.rounded.CreateNewFolder
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.Folder
import androidx.compose.material.icons.rounded.FolderOpen
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRow
import androidx.compose.material3.TabRowDefaults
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.revbackup.app.ui.components.M3ExpressiveSheetDragHandle
import com.revbackup.app.ui.theme.LocalIsM3Expressive
import com.revbackup.app.ui.theme.LocalVaultColors
import com.revbackup.app.ui.theme.emphasizedTypography
import com.revbackup.core.model.FolderBookmark
import com.revbackup.core.model.PathBackupRecord
import kotlinx.coroutines.withContext

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun FoldersListView(
    selectedTab: Int,
    localSetups: List<FolderBookmark>,
    backups: List<PathBackupRecord>,
    hasCloudConnected: Boolean,
    onBack: () -> Unit,
    onSelectTab: (Int) -> Unit,
    onOpenQuickSheet: () -> Unit,
    onOpenNewSetup: () -> Unit,
    onOpenDetail: (FolderBookmark) -> Unit,
    onStartDeleteSelect: (String) -> Unit,
    onBackupBookmark: (FolderBookmark, String, String) -> Unit,
    onOpenCloudSetup: () -> Unit
) {
    val context = LocalContext.current
    val cs = MaterialTheme.colorScheme
    val vault = LocalVaultColors.current
    var rowMenuId by remember { mutableStateOf<String?>(null) }
    Scaffold(
        containerColor = cs.background,
        floatingActionButton = {
            if (selectedTab == 0) {
                androidx.compose.material3.ExtendedFloatingActionButton(
                    onClick = { onOpenQuickSheet() },
                    containerColor = cs.primary,
                    contentColor = cs.onPrimary,
                    icon = { Icon(Icons.Rounded.Bolt, null) },
                    text = { Text("Quick actions", fontWeight = FontWeight.SemiBold) },
                    modifier = Modifier.testTag("folder_quick_actions_fab")
                )
            }
        },
        topBar = {
            Column(modifier = Modifier.statusBarsPadding()) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 10.dp),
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
                                .minimumInteractiveComponentSize()
                                .size(42.dp)
                                .testTag("folder_back_button")
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Icon(
                                    imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                                    contentDescription = "Back",
                                    tint = cs.onSurface,
                                    modifier = Modifier.size(20.dp)
                                )
                            }
                        }
                        Text(
                            text = "Folder backups",
                            style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.SemiBold),
                            color = cs.onSurface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    Surface(
                        onClick = {
                            onOpenNewSetup()
                        },
                        shape = CircleShape,
                        color = cs.surfaceContainerHigh,
                        modifier = Modifier
                            .minimumInteractiveComponentSize()
                            .size(40.dp)
                            .testTag("folder_add_bookmark_button")
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(
                                imageVector = Icons.Rounded.Add,
                                contentDescription = "New folder setup",
                                tint = cs.onSurface,
                                modifier = Modifier.size(22.dp)
                            )
                        }
                    }
                }

                TabRow(
                    selectedTabIndex = selectedTab,
                    containerColor = cs.background,
                    contentColor = cs.primary,
                    indicator = { tabPositions ->
                        TabRowDefaults.SecondaryIndicator(
                            modifier = Modifier.tabIndicatorOffset(tabPositions[selectedTab]),
                            color = cs.primary,
                            height = 2.5.dp
                        )
                    },
                    divider = { HorizontalDivider(color = cs.outlineVariant) }
                ) {
                    Tab(
                        selected = selectedTab == 0,
                        onClick = { onSelectTab(0) },
                        text = {
                            Text(
                                text = "Local folder setups",
                                style = MaterialTheme.typography.labelLarge,
                                fontWeight = if (selectedTab == 0) FontWeight.SemiBold else FontWeight.Normal,
                                maxLines = 1
                            )
                        },
                        selectedContentColor = cs.primary,
                        unselectedContentColor = cs.onSurfaceVariant
                    )
                    if (RevFeatureFlags.isCloudEnabled) {
                        Tab(
                            selected = selectedTab == 1,
                            onClick = { onSelectTab(1) },
                            text = {
                                Text(
                                    text = "Cloud backups",
                                    style = MaterialTheme.typography.labelLarge,
                                    fontWeight = if (selectedTab == 1) FontWeight.SemiBold else FontWeight.Normal,
                                    maxLines = 1
                                )
                            },
                            selectedContentColor = cs.primary,
                            unselectedContentColor = cs.onSurfaceVariant
                        )
                    }
                }
            }
        }
    ) { pad ->
        if (selectedTab == 0) {
            if (localSetups.isEmpty()) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(pad)
                        .padding(horizontal = 28.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(14.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.FolderOpen,
                            contentDescription = null,
                            tint = cs.onSurfaceVariant.copy(alpha = 0.7f),
                            modifier = Modifier.size(44.dp)
                        )
                        Text(
                            text = "No folder setups yet",
                            style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold),
                            color = cs.onSurface
                        )
                        Button(
                            onClick = {
                                onOpenNewSetup()
                            },
                            shape = CircleShape,
                            colors = ButtonDefaults.buttonColors(
                                containerColor = cs.primary,
                                contentColor = cs.onPrimary
                            ),
                            modifier = Modifier
                                .defaultMinSize(minHeight = 46.dp)
                                .testTag("folder_new_setup_button")
                        ) {
                            Icon(Icons.Rounded.CreateNewFolder, null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(8.dp))
                            Text("New folder setup", fontWeight = FontWeight.SemiBold)
                        }
                        if (RevFeatureFlags.isCloudEnabled) {
                            FilledTonalButton(
                                onClick = onOpenCloudSetup,
                                shape = CircleShape,
                                colors = ButtonDefaults.filledTonalButtonColors(
                                    containerColor = cs.primaryContainer,
                                    contentColor = cs.onPrimaryContainer
                                ),
                                modifier = Modifier.defaultMinSize(minHeight = 44.dp)
                            ) {
                                Icon(Icons.Rounded.CloudDownload, null, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.width(8.dp))
                                Text("Copy folder setups from cloud", fontWeight = FontWeight.Medium)
                            }
                        }
                    }
                }
            } else {
                LazyColumn(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(pad),
                    contentPadding = PaddingValues(16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    items(localSetups, key = { it.id }) { bm ->
                        val folderBackups = backups.filter {
                            it.sourcePath.trimEnd('/') == bm.uriOrPath.trimEnd('/') ||
                                it.sourcePath.endsWith("/${bm.name}")
                        }
                        Surface(
                            onClick = {
                                onOpenDetail(bm)
                            },
                            shape = RoundedCornerShape(18.dp),
                            color = cs.surfaceContainer,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 16.dp, vertical = 14.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(14.dp)
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(44.dp)
                                        .clip(CircleShape)
                                        .background(cs.primaryContainer),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Icon(
                                        imageVector = Icons.Rounded.Folder,
                                        contentDescription = null,
                                        tint = cs.onPrimaryContainer,
                                        modifier = Modifier.size(22.dp)
                                    )
                                }
                                Column(
                                    modifier = Modifier.weight(1f),
                                    verticalArrangement = Arrangement.spacedBy(2.dp)
                                ) {
                                    Text(
                                        text = bm.name,
                                        style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold),
                                        color = cs.onSurface,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    Text(
                                        text = bm.uriOrPath,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = cs.onSurfaceVariant,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    val bCount = folderBackups.size
                                    Text(
                                        text = if (bCount == 0) "No backups yet" else "$bCount device backup${if (bCount == 1) "" else "s"}",
                                        style = MaterialTheme.typography.labelMedium,
                                        color = if (bCount > 0) cs.primary else cs.onSurfaceVariant
                                    )
                                }
                                Box {
                                    androidx.compose.material3.IconButton(onClick = { rowMenuId = bm.id }) {
                                        Icon(Icons.Rounded.MoreVert, "Folder options", tint = cs.onSurfaceVariant)
                                    }
                                    DropdownMenu(expanded = rowMenuId == bm.id, onDismissRequest = { rowMenuId = null }) {
                                        DropdownMenuItem(
                                            text = { Text("Edit folder setup") },
                                            leadingIcon = { Icon(Icons.Rounded.Edit, null) },
                                            onClick = {
                                                rowMenuId = null
                                                onOpenDetail(bm)
                                            }
                                        )
                                        DropdownMenuItem(
                                            text = { Text("Delete local backup") },
                                            leadingIcon = { Icon(Icons.Rounded.DeleteOutline, null) },
                                            enabled = folderBackups.isNotEmpty(),
                                            onClick = {
                                                rowMenuId = null
                                                onStartDeleteSelect(bm.id)
                                            }
                                        )
                                    }
                                }
                            }
                        }
                    }
                    item { Spacer(Modifier.height(72.dp)) }
                }
            }
        } else {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(pad)
                    .padding(24.dp),
                contentAlignment = Alignment.Center
            ) {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Icon(
                        imageVector = if (hasCloudConnected) Icons.Rounded.Cloud else Icons.Rounded.CloudOff,
                        contentDescription = null,
                        tint = cs.onSurfaceVariant,
                        modifier = Modifier.size(40.dp)
                    )
                    Text(
                        text = if (hasCloudConnected) {
                            "Cloud storage connected"
                        } else {
                            "No cloud storage configured"
                        },
                        style = MaterialTheme.typography.titleMedium,
                        color = cs.onSurface
                    )
                    Text(
                        text = if (hasCloudConnected) {
                            "Select Cloud in Backup strategy inside any folder setup to upload backups."
                        } else {
                            "Connect a cloud destination in the Cloud tab to sync folder backups."
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = cs.onSurfaceVariant,
                        textAlign = TextAlign.Center
                    )
                    if (!hasCloudConnected) {
                        FilledTonalButton(
                            onClick = onOpenCloudSetup,
                            shape = CircleShape,
                            colors = ButtonDefaults.filledTonalButtonColors(
                                containerColor = cs.primaryContainer,
                                contentColor = cs.onPrimaryContainer
                            )
                        ) {
                            Text("Connect cloud", fontWeight = FontWeight.SemiBold)
                        }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun FoldersSelectView(
    selectAction: Int,
    selectedIds: Set<String>,
    localSetups: List<FolderBookmark>,
    backups: List<PathBackupRecord>,
    onSelectedIdsChange: (Set<String>) -> Unit,
    onBackToList: () -> Unit,
    onStartBackup: (String, String, String, String) -> Unit,
    onStartRestore: (String, String, String) -> Unit,
    onDeleteBackup: (String) -> Unit
) {
    val context = LocalContext.current
    val cs = MaterialTheme.colorScheme
    val vault = LocalVaultColors.current
    var showSelOptions by remember { mutableStateOf(false) }
    var selFull by remember { mutableStateOf(true) }
    fun backupsFor(bm: FolderBookmark) = backups.filter {
        it.sourcePath.trimEnd('/') == bm.uriOrPath.trimEnd('/') || it.sourcePath.endsWith("/${bm.name}")
    }
    val candidates = if (selectAction == 0) localSetups else localSetups.filter { backupsFor(it).isNotEmpty() }
    val title = when (selectAction) { 0 -> "BACKUP"; 1 -> "RESTORE"; else -> "DELETE LOCAL BACKUP" }
    val allSelected = candidates.isNotEmpty() && candidates.all { it.id in selectedIds }
    val chosen = candidates.filter { it.id in selectedIds }
    var confirmSel by remember { mutableStateOf(false) }
    Scaffold(
        containerColor = cs.background,
        topBar = {
            Row(
                modifier = Modifier.fillMaxWidth().statusBarsPadding().padding(horizontal = 12.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Surface(onClick = { onBackToList() }, shape = CircleShape, color = cs.surfaceContainerHigh, modifier = Modifier.size(42.dp)) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(Icons.AutoMirrored.Rounded.ArrowBack, "Back", tint = cs.onSurface, modifier = Modifier.size(20.dp))
                    }
                }
                Column(modifier = Modifier.weight(1f)) {
                    Text(title, style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold), color = cs.onSurface)
                    Text("${chosen.size}/${candidates.size} selected", style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant)
                }
                androidx.compose.material3.Checkbox(
                    checked = allSelected,
                    onCheckedChange = { onSelectedIdsChange(if (it) candidates.map { c -> c.id }.toSet() else emptySet()) }
                )
            }
        },
        floatingActionButton = {
            if (chosen.isNotEmpty()) {
                androidx.compose.material3.ExtendedFloatingActionButton(
                    onClick = { if (selectAction == 0) showSelOptions = true else confirmSel = true },
                    containerColor = if (selectAction == 2) cs.error else cs.primary,
                    contentColor = if (selectAction == 2) cs.onError else cs.onPrimary,
                    icon = { Icon(if (selectAction == 2) Icons.Rounded.DeleteOutline else Icons.Rounded.CheckCircle, null) },
                    text = {
                        Text(
                            when (selectAction) { 0 -> "Backup options"; 1 -> "Restore options"; else -> "Delete backup" },
                            fontWeight = FontWeight.SemiBold
                        )
                    }
                )
            }
        }
    ) { pad ->
        if (candidates.isEmpty()) {
            Box(Modifier.fillMaxSize().padding(pad), contentAlignment = Alignment.Center) {
                Text("Nothing to select", color = cs.onSurfaceVariant)
            }
        } else {
            LazyColumn(
                modifier = Modifier.fillMaxSize().padding(pad),
                contentPadding = PaddingValues(16.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                items(candidates, key = { it.id }) { bm ->
                    val checked = bm.id in selectedIds
                    val n = backupsFor(bm).size
                    Surface(
                        onClick = { onSelectedIdsChange(if (checked) selectedIds - bm.id else selectedIds + bm.id) },
                        shape = RoundedCornerShape(18.dp),
                        color = if (checked) cs.primaryContainer.copy(alpha = 0.5f) else cs.surfaceContainer,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            Icon(Icons.Rounded.Folder, null, tint = cs.primary)
                            Column(modifier = Modifier.weight(1f)) {
                                Text(bm.uriOrPath, style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Text(bm.name, style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold), color = cs.onSurface, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                val last = backupsFor(bm).maxOfOrNull { it.createdAt }.orEmpty()
                                Text(
                                    if (n == 0) "No backups yet" else "Last backup: ${formatFolderRelAgo(last).ifBlank { "unknown" }}",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = if (n == 0) cs.onSurfaceVariant else cs.primary
                                )
                            }
                            androidx.compose.material3.Checkbox(checked = checked, onCheckedChange = { onSelectedIdsChange(if (it) selectedIds + bm.id else selectedIds - bm.id) })
                        }
                    }
                }
                item { Spacer(Modifier.height(72.dp)) }
            }
        }
    }

    if (showSelOptions) {
        val isM3Expressive = LocalIsM3Expressive.current
        ModalBottomSheet(
            onDismissRequest = { showSelOptions = false },
            containerColor = cs.surfaceContainer,
            shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp),
            dragHandle = {
                if (isM3Expressive) M3ExpressiveSheetDragHandle()
                else androidx.compose.material3.BottomSheetDefaults.DragHandle()
            },
            sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
        ) {
            Column(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp).padding(bottom = 28.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Text(
                    "Backup strategy",
                    style = if (isM3Expressive) MaterialTheme.emphasizedTypography.titleLarge
                    else MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.SemiBold),
                    color = cs.onSurface,
                    modifier = Modifier.align(Alignment.CenterHorizontally)
                )
                Surface(
                    onClick = { selFull = true },
                    shape = RoundedCornerShape(18.dp),
                    color = Color.Transparent,
                    border = BorderStroke(if (selFull) 2.dp else 1.dp, if (selFull) cs.primary else cs.outlineVariant),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text("Single backup", style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold), color = if (selFull) cs.primary else cs.onSurface)
                        if (selFull) Text("Always maintain one complete backup. New backups replace the previous one entirely when folder contents change.", style = MaterialTheme.typography.bodyMedium, color = cs.onSurfaceVariant)
                    }
                }
                Surface(
                    onClick = { selFull = false },
                    shape = RoundedCornerShape(18.dp),
                    color = Color.Transparent,
                    border = BorderStroke(if (!selFull) 2.dp else 1.dp, if (!selFull) cs.primary else cs.outlineVariant),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text("Incremental backups", style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold), color = if (!selFull) cs.primary else cs.onSurface)
                        if (!selFull) Text("Keep a chain of backups; each one stores only what changed since the last.", style = MaterialTheme.typography.bodyMedium, color = cs.onSurfaceVariant)
                    }
                }
                Text("Select backup locations", style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold), color = cs.onSurface, modifier = Modifier.align(Alignment.CenterHorizontally).padding(top = 8.dp))
                Surface(
                    onClick = {},
                    shape = CircleShape,
                    color = cs.primaryContainer,
                    border = BorderStroke(1.2.dp, cs.primary),
                    modifier = Modifier.fillMaxWidth().height(46.dp)
                ) {
                    Row(Modifier.fillMaxSize(), horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Rounded.Check, null, tint = cs.onPrimaryContainer, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(8.dp))
                        Text("Device", fontWeight = FontWeight.SemiBold, color = cs.onPrimaryContainer)
                    }
                }
                Button(
                    onClick = {
                        showSelOptions = false
                        val modeArg = if (selFull) "full" else "incremental"
                        chosen.forEach { onStartBackup(it.uriOrPath, "", "", modeArg) }
                        onBackToList()
                    },
                    shape = CircleShape,
                    colors = ButtonDefaults.buttonColors(containerColor = cs.primary, contentColor = cs.onPrimary),
                    modifier = Modifier.fillMaxWidth().height(50.dp)
                ) {
                    Icon(Icons.Rounded.CheckCircle, null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(8.dp))
                    Text("BACKUP", fontWeight = FontWeight.Bold)
                }
            }
        }
    }
    if (confirmSel) {
        val isDelete = selectAction == 2
        val isM3Expressive = LocalIsM3Expressive.current
        androidx.compose.material3.AlertDialog(
            onDismissRequest = { confirmSel = false },
            shape = RoundedCornerShape(28.dp),
            containerColor = if (isM3Expressive) cs.surfaceContainerHigh else androidx.compose.material3.AlertDialogDefaults.containerColor,
            title = {
                Text(
                    if (isDelete) "Delete local backups?" else "Restore latest backups?",
                    style = if (isM3Expressive) MaterialTheme.emphasizedTypography.titleLarge else MaterialTheme.typography.headlineSmall
                )
            },
            text = {
                Text(
                    if (isDelete) "All local backups of ${chosen.size} selected folder setup(s) will be permanently deleted."
                    else "The latest backup of ${chosen.size} selected folder(s) will be restored to the original location."
                )
            },
            confirmButton = {
                androidx.compose.material3.TextButton(onClick = {
                    confirmSel = false
                    chosen.forEach { bm ->
                        val recs = backupsFor(bm)
                        if (isDelete) recs.forEach { onDeleteBackup(it.ref) }
                        else recs.maxByOrNull { it.createdAt }?.let { onStartRestore(it.ref, bm.uriOrPath, "") }
                    }
                    onBackToList()
                }) { Text(if (isDelete) "Delete" else "Restore") }
            },
            dismissButton = { androidx.compose.material3.TextButton(onClick = { confirmSel = false }) { Text("Cancel") } }
        )
    }
}
