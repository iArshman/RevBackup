package com.revbackup.app.ui.screens

import com.revbackup.app.RevFeatureFlags
import android.content.Intent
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
import androidx.compose.material.icons.automirrored.rounded.OpenInNew
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Cloud
import androidx.compose.material.icons.rounded.CloudOff
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Folder
import androidx.compose.material.icons.rounded.FolderOpen
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.Share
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
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.TabRowDefaults.tabIndicatorOffset
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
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
import androidx.core.content.FileProvider
import com.revbackup.app.ui.components.VaultCard
import com.revbackup.app.ui.theme.LocalVaultColors
import com.revbackup.app.ui.theme.emphasizedTypography
import com.revbackup.core.api.RevFormatters
import com.revbackup.core.model.FolderBookmark
import com.revbackup.core.model.PathBackupRecord
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun FoldersDetailView(
    activeBookmark: FolderBookmark?,
    localSetups: List<FolderBookmark>,
    backups: List<PathBackupRecord>,
    hasCloudConnected: Boolean,
    showBackupStrategySheet: Boolean,
    pendingRestoreRecord: PathBackupRecord?,
    customRestoreLocation: String,
    onBackToList: () -> Unit,
    onClearActiveBookmark: () -> Unit,
    onRequestDeleteBookmark: (FolderBookmark) -> Unit,
    onOpenBackupStrategySheet: () -> Unit,
    onDismissBackupStrategySheet: () -> Unit,
    onRequestDeleteBackup: (PathBackupRecord) -> Unit,
    onCustomRestoreLocationChange: (String) -> Unit,
    onRequestRestoreRecord: (PathBackupRecord) -> Unit,
    onDismissRestoreRecord: () -> Unit,
    onOpenNativePickerForRestore: () -> Unit,
    onBackupBookmark: (FolderBookmark, String, String) -> Unit,
    onStartRestore: (String, String, String) -> Unit,
    onShareBackup: (String) -> Unit,
    primaryRoot: String,
    onBrowse: (String) -> Unit,
    onStartBackup: (String, String, String, String) -> Unit,
    onOpenCloudSetup: () -> Unit
) {
    val context = LocalContext.current
    val cs = MaterialTheme.colorScheme
    val vault = LocalVaultColors.current
    val bm = activeBookmark ?: localSetups.firstOrNull()
    if (bm == null) {
        onBackToList()
    } else {
        val folderBackups = remember(backups, bm) {
            backups.filter {
                it.sourcePath.trimEnd('/') == bm.uriOrPath.trimEnd('/') ||
                    it.sourcePath.endsWith("/${bm.name}")
            }
        }
        var liveStats by remember(bm.uriOrPath) { mutableStateOf(LiveFolderStats()) }
        LaunchedEffect(bm.uriOrPath) {
            liveStats = withContext(Dispatchers.IO) {
                val dir = File(bm.uriOrPath)
                if (!dir.exists()) LiveFolderStats()
                else {
                    var bytes = 0L
                    var count = 0
                    runCatching {
                        dir.walkTopDown().maxDepth(4).forEach { f ->
                            if (f.isFile) {
                                bytes += f.length()
                                count++
                            }
                        }
                    }
                    LiveFolderStats(
                        lastModifiedMs = dir.lastModified(),
                        totalBytes = bytes,
                        itemCount = count
                    )
                }
            }
        }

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
                        onClick = {
                            onBackToList()
                            onClearActiveBookmark()
                        },
                        shape = CircleShape,
                        color = cs.surfaceContainerHigh,
                        modifier = Modifier.size(42.dp)
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(Icons.AutoMirrored.Rounded.ArrowBack, "Back", tint = cs.onSurface, modifier = Modifier.size(20.dp))
                        }
                    }
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = bm.name,
                            style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.SemiBold),
                            color = cs.onSurface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            text = "Backup and Restore",
                            style = MaterialTheme.typography.bodySmall,
                            color = cs.onSurfaceVariant
                        )
                    }
                }
            }
        ) { pad ->
            LazyColumn(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(pad),
                contentPadding = PaddingValues(16.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp)
            ) {
                // Folder Overview Card
                item {
                    VaultCard(
                        containerColor = cs.surfaceContainer,
                        contentPadding = PaddingValues(18.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(14.dp)
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(48.dp)
                                        .clip(CircleShape)
                                        .background(cs.primaryContainer),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Icon(
                                        imageVector = Icons.Rounded.Folder,
                                        contentDescription = null,
                                        tint = cs.onPrimaryContainer,
                                        modifier = Modifier.size(24.dp)
                                    )
                                }
                                Column(modifier = Modifier.weight(1f)) {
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
                                        maxLines = 2,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                            }

                            // Clean single-line pills (NEVER wrap awkwardly!)
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                FilledTonalButton(
                                    onClick = {
                                        runCatching {
                                            val f = File(bm.uriOrPath)
                                            val uri = FileProvider.getUriForFile(
                                                context,
                                                "${context.packageName}.fileprovider",
                                                f
                                            )
                                            val intent = Intent(Intent.ACTION_VIEW).apply {
                                                setDataAndType(uri, "*/*")
                                                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                                            }
                                            context.startActivity(intent)
                                        }
                                    },
                                    shape = CircleShape,
                                    colors = ButtonDefaults.filledTonalButtonColors(
                                        containerColor = cs.primaryContainer,
                                        contentColor = cs.onPrimaryContainer
                                    ),
                                    contentPadding = PaddingValues(horizontal = 14.dp, vertical = 10.dp),
                                    modifier = Modifier
                                        .weight(1f)
                                        .height(42.dp)
                                ) {
                                    Icon(Icons.AutoMirrored.Rounded.OpenInNew, null, modifier = Modifier.size(16.dp))
                                    Spacer(Modifier.width(6.dp))
                                    Text("Open folder", maxLines = 1, overflow = TextOverflow.Ellipsis)
                                }

                                FilledTonalButton(
                                    onClick = { onRequestDeleteBookmark(bm) },
                                    shape = CircleShape,
                                    colors = ButtonDefaults.filledTonalButtonColors(
                                        containerColor = cs.errorContainer,
                                        contentColor = cs.onErrorContainer
                                    ),
                                    contentPadding = PaddingValues(horizontal = 14.dp, vertical = 10.dp),
                                    modifier = Modifier
                                        .weight(1f)
                                        .height(42.dp)
                                ) {
                                    Icon(Icons.Rounded.DeleteOutline, null, modifier = Modifier.size(16.dp))
                                    Spacer(Modifier.width(6.dp))
                                    Text("Remove setup", maxLines = 1, overflow = TextOverflow.Ellipsis)
                                }
                            }

                            HorizontalDivider(color = cs.outlineVariant)

                            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                Text(
                                    text = "LAST MODIFIED",
                                    style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
                                    color = cs.onSurfaceVariant
                                )
                                Text(
                                    text = formatFolderDate(liveStats.lastModifiedMs),
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = cs.onSurface
                                )
                            }

                            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                Text(
                                    text = "SIZE",
                                    style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
                                    color = cs.onSurfaceVariant
                                )
                                Text(
                                    text = "${RevFormatters.formatBytes(liveStats.totalBytes)} (${liveStats.itemCount} item${if (liveStats.itemCount == 1) "" else "s"})",
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = cs.onSurface
                                )
                            }

                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.End
                            ) {
                                Button(
                                    onClick = { onOpenBackupStrategySheet() },
                                    shape = CircleShape,
                                    colors = ButtonDefaults.buttonColors(
                                        containerColor = cs.primary,
                                        contentColor = cs.onPrimary
                                    ),
                                    contentPadding = PaddingValues(horizontal = 22.dp, vertical = 10.dp),
                                    modifier = Modifier
                                        .height(44.dp)
                                        .testTag("folder_detail_backup_button")
                                ) {
                                    Icon(Icons.Rounded.Add, null, modifier = Modifier.size(18.dp))
                                    Spacer(Modifier.width(6.dp))
                                    Text("Backup", fontWeight = FontWeight.SemiBold)
                                }
                            }
                        }
                    }
                }

                // Device Backups Card
                item {
                    VaultCard(
                        containerColor = cs.surfaceContainer,
                        contentPadding = PaddingValues(18.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                            Text(
                                text = "Device backups",
                                style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold),
                                color = cs.onSurface,
                                textAlign = TextAlign.Center,
                                modifier = Modifier.fillMaxWidth()
                            )
                            if (folderBackups.isEmpty()) {
                                Column(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(vertical = 10.dp),
                                    horizontalAlignment = Alignment.CenterHorizontally,
                                    verticalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    Icon(Icons.Rounded.FolderOpen, null, tint = cs.onSurfaceVariant, modifier = Modifier.size(28.dp))
                                    Text("No local backups on device", style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant)
                                }
                            } else {
                                folderBackups.forEachIndexed { idx, rec ->
                                    var menuOpen by remember(rec.ref) { mutableStateOf(false) }
                                    val rel = formatFolderRelAgo(rec.createdAt)
                                    val sizeLabel = RevFormatters.formatBytes(rec.sizeBytes)
                                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                                        Row(
                                            modifier = Modifier.fillMaxWidth(),
                                            horizontalArrangement = Arrangement.SpaceBetween,
                                            verticalAlignment = Alignment.CenterVertically
                                        ) {
                                            Text(
                                                text = "$rel ($sizeLabel)",
                                                style = MaterialTheme.typography.bodySmall,
                                                color = cs.onSurfaceVariant
                                            )
                                            Box {
                                                IconButton(onClick = { menuOpen = true }, modifier = Modifier.size(36.dp)) {
                                                    Icon(Icons.Rounded.MoreVert, "Backup options", tint = cs.onSurfaceVariant)
                                                }
                                                DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                                                    DropdownMenuItem(
                                                        text = { Text("Share") },
                                                        leadingIcon = { Icon(Icons.Rounded.Share, null) },
                                                        onClick = {
                                                            menuOpen = false
                                                            onShareBackup(rec.ref)
                                                        }
                                                    )
                                                    DropdownMenuItem(
                                                        text = { Text("Delete", color = cs.error) },
                                                        leadingIcon = { Icon(Icons.Rounded.DeleteOutline, null, tint = cs.error) },
                                                        onClick = {
                                                            menuOpen = false
                                                            onRequestDeleteBackup(rec)
                                                        }
                                                    )
                                                }
                                            }
                                        }
                                        Surface(
                                            shape = RoundedCornerShape(16.dp),
                                            color = cs.primaryContainer.copy(alpha = 0.72f),
                                            modifier = Modifier.fillMaxWidth()
                                        ) {
                                            Row(
                                                modifier = Modifier
                                                    .fillMaxWidth()
                                                    .padding(horizontal = 14.dp, vertical = 12.dp),
                                                verticalAlignment = Alignment.CenterVertically,
                                                horizontalArrangement = Arrangement.spacedBy(12.dp)
                                            ) {
                                                Box(
                                                    modifier = Modifier
                                                        .size(38.dp)
                                                        .clip(CircleShape)
                                                        .background(cs.primary.copy(alpha = 0.22f)),
                                                    contentAlignment = Alignment.Center
                                                ) {
                                                    Icon(Icons.Rounded.Folder, null, tint = cs.primary, modifier = Modifier.size(20.dp))
                                                }
                                                Column(modifier = Modifier.weight(1f)) {
                                                    Text(
                                                        text = if (idx == 0) "Base backup" else "Backup #${folderBackups.size - idx}",
                                                        style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                                                        color = cs.primary
                                                    )
                                                    Text(
                                                        text = "$rel ($sizeLabel)",
                                                        style = MaterialTheme.typography.bodySmall,
                                                        color = cs.onSurfaceVariant
                                                    )
                                                }
                                            }
                                        }
                                        Row(
                                            modifier = Modifier.fillMaxWidth(),
                                            horizontalArrangement = Arrangement.End
                                        ) {
                                            Button(
                                                onClick = {
                                                    onCustomRestoreLocationChange(bm.uriOrPath)
                                                    onRequestRestoreRecord(rec)
                                                },
                                                shape = CircleShape,
                                                colors = ButtonDefaults.buttonColors(
                                                    containerColor = cs.primary,
                                                    contentColor = cs.onPrimary
                                                ),
                                                contentPadding = PaddingValues(horizontal = 22.dp, vertical = 10.dp),
                                                modifier = Modifier.height(44.dp)
                                            ) {
                                                Icon(Icons.Rounded.History, null, modifier = Modifier.size(18.dp))
                                                Spacer(Modifier.width(6.dp))
                                                Text("Restore", fontWeight = FontWeight.SemiBold)
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }

                // Cloud Backups Card
                if (RevFeatureFlags.isCloudEnabled) item {
                    VaultCard(
                        containerColor = cs.surfaceContainer,
                        contentPadding = PaddingValues(18.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Text(
                                text = "Cloud backups",
                                style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold),
                                color = cs.onSurface
                            )
                            Icon(
                                imageVector = if (hasCloudConnected) Icons.Rounded.Cloud else Icons.Rounded.CloudOff,
                                contentDescription = null,
                                tint = cs.onSurfaceVariant,
                                modifier = Modifier.size(28.dp)
                            )
                            Text(
                                text = if (hasCloudConnected) "Select Cloud in Backup strategy to upload." else "No cloud storage configured",
                                style = MaterialTheme.typography.bodySmall,
                                color = cs.onSurfaceVariant,
                                textAlign = TextAlign.Center
                            )
                        }
                    }
                }
            }
        }

        FoldersDetailStrategySheets(
            bm = bm,
            primaryRoot = primaryRoot,
            hasCloudConnected = hasCloudConnected,
            showBackupStrategySheet = showBackupStrategySheet,
            pendingRestoreRecord = pendingRestoreRecord,
            customRestoreLocation = customRestoreLocation,
            onDismissBackupStrategySheet = onDismissBackupStrategySheet,
            onDismissRestoreRecord = onDismissRestoreRecord,
            onOpenNativePickerForRestore = onOpenNativePickerForRestore,
            onBrowse = onBrowse,
            onStartBackup = onStartBackup,
            onStartRestore = onStartRestore,
            onOpenCloudSetup = onOpenCloudSetup
        )
    }
}
