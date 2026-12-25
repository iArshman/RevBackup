package com.revbackup.app.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.outlined.Folder
import androidx.compose.material.icons.outlined.FolderSpecial
import androidx.compose.material.icons.outlined.Movie
import androidx.compose.material.icons.outlined.SdStorage
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import com.revbackup.app.ui.theme.tabular
import androidx.compose.ui.unit.sp
import com.revbackup.core.api.RevFormatters
import com.revbackup.core.model.*
import com.revbackup.app.ui.components.*
import com.revbackup.app.ui.theme.LocalIsM3Expressive
import com.revbackup.app.ui.theme.LocalVaultColors
import com.revbackup.app.ui.theme.emphasizedTypography
import com.revbackup.app.ui.theme.rememberPressMorphShape

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun AppDetailDeviceBackupsCard(
    app: AppEntry,
    backups: List<BackupRecord>,
    latestBackup: BackupRecord?,
    isStandardStrategy: Boolean,
    cardCorner: androidx.compose.ui.unit.Dp,
    cardSurface: Color,
    onStartRestore: (RestoreRequest) -> Unit,
    onTogglePin: (String, Boolean) -> Unit,
    onToggleLock: (String, Boolean) -> Unit,
    onInspectBackup: (String, String) -> Unit,
    onShareBackupBundle: (String) -> Unit,
    onPrune: (Int) -> Unit,
    onSetPendingRestoreRecord: (BackupRecord) -> Unit,
    onSetPendingDeleteRecord: (BackupRecord) -> Unit,
    onSetEditingNoteRecord: (BackupRecord) -> Unit,
    onSetInspectingBackupRef: (String) -> Unit
) {
    val cs = MaterialTheme.colorScheme
    val vault = LocalVaultColors.current
    val isExpressive = LocalIsM3Expressive.current
    Surface(
        shape = RoundedCornerShape(cardCorner),
        color = cardSurface,
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            Column(
                modifier = Modifier.fillMaxWidth(),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                Text(
                    text = if (backups.isEmpty()) "Device backups" else "Device backups (${backups.size})",
                    style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold),
                    color = cs.onSurface
                )
                if (latestBackup != null) {
                    Text(
                        text = formatFriendlyTimestamp(latestBackup.createdAt).ifBlank { latestBackup.createdAt },
                        style = MaterialTheme.typography.labelLarge,
                        color = cs.onSurface
                    )
                    Text(
                        text = "Version: ${latestBackup.versionName}",
                        style = MaterialTheme.typography.labelSmall,
                        color = cs.onSurfaceVariant
                    )
                }
            }

            if (backups.isEmpty()) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 16.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    if (isExpressive) {
                        M3ExpressiveShapeBadge(
                            icon = Icons.Rounded.CreateNewFolder,
                            shapeKind = M3ShapeKind.COOKIE_7_SIDED,
                            containerColor = cs.secondaryContainer,
                            iconTint = cs.onSecondaryContainer,
                            size = 68.dp,
                            iconSize = 30.dp
                        )
                    } else {
                        Box(
                            modifier = Modifier
                                .size(64.dp)
                                .clip(CircleShape)
                                .background(cs.secondaryContainer),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.CreateNewFolder,
                                contentDescription = null,
                                tint = cs.primary,
                                modifier = Modifier.size(32.dp)
                            )
                        }
                    }
                    Text(
                        text = "No local backups on device",
                        style = MaterialTheme.typography.bodyMedium,
                        color = cs.onSurfaceVariant,
                        textAlign = TextAlign.Center
                    )
                }
            } else {
                var selectedSnapshotIdx by remember(backups) { mutableIntStateOf(0) }
                val safeIdx = selectedSnapshotIdx.coerceIn(0, backups.lastIndex)
                if (backups.size > 1) {
                    ScrollableTabRow(
                        selectedTabIndex = safeIdx,
                        edgePadding = 0.dp,
                        containerColor = cs.surfaceContainer,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("app_detail_snapshot_tabs")
                    ) {
                        backups.forEachIndexed { idx, snap ->
                            Tab(
                                selected = safeIdx == idx,
                                onClick = { selectedSnapshotIdx = idx },
                                text = {
                                    Text(
                                        text = if (idx == 0) "Latest (v${snap.versionName})" else "#${idx + 1} · v${snap.versionName}",
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                            )
                        }
                    }
                }
                val visibleBackups = if (backups.size > 1) listOf(backups[safeIdx]) else backups
                Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
                    visibleBackups.forEachIndexed { idx, rec ->
                        var recMenuOpen by remember(rec.ref) { mutableStateOf(false) }

                        if (idx > 0) {
                            HorizontalDivider(color = cs.outlineVariant.copy(alpha = 0.55f))
                        }

                        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Row(
                                    modifier = Modifier.weight(1f),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    Text(
                                        text = "${formatFriendlyTimestamp(rec.createdAt)} (${RevFormatters.formatBytes(rec.sizeBytes)})",
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = cs.onSurface,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.weight(1f, fill = false)
                                    )
                                    if (rec.locked) {
                                        Icon(
                                            Icons.Rounded.Shield,
                                            contentDescription = "Snapshot locked",
                                            tint = vault.verified,
                                            modifier = Modifier.size(16.dp)
                                        )
                                    }
                                    if (rec.pinned) {
                                        Icon(
                                            Icons.Rounded.PushPin,
                                            contentDescription = "Pinned",
                                            tint = cs.primary,
                                            modifier = Modifier.size(16.dp)
                                        )
                                    }
                                    if ((rec.encrypted && !isStandardStrategy) || !rec.metadataUnlocked) {
                                        Icon(
                                            Icons.Rounded.Lock,
                                            contentDescription = if (!rec.metadataUnlocked) "Locked · Password required" else "Encrypted",
                                            tint = if (!rec.metadataUnlocked) cs.error else vault.verified,
                                            modifier = Modifier.size(16.dp)
                                        )
                                    }
                                }
                                Box {
                                    IconButton(
                                        onClick = { recMenuOpen = true },
                                        modifier = Modifier.minimumInteractiveComponentSize()
                                    ) {
                                        Icon(
                                            Icons.Rounded.MoreVert,
                                            contentDescription = "Backup entry options",
                                            tint = cs.onSurfaceVariant
                                        )
                                    }
                                    DropdownMenu(expanded = recMenuOpen, onDismissRequest = { recMenuOpen = false }) {
                                        DropdownMenuItem(
                                            text = { Text("Inspect archive details") },
                                            leadingIcon = { Icon(Icons.Rounded.Info, contentDescription = null) },
                                            onClick = {
                                                recMenuOpen = false
                                                onSetInspectingBackupRef(rec.ref)
                                                onInspectBackup(rec.ref, "")
                                            }
                                        )
                                        DropdownMenuItem(
                                            text = { Text("Verify integrity (dry test)") },
                                            leadingIcon = { Icon(Icons.Rounded.VerifiedUser, contentDescription = null) },
                                            onClick = {
                                                recMenuOpen = false
                                                onStartRestore(
                                                    RestoreRequest(
                                                        ref = rec.ref,
                                                        packageName = rec.packageName,
                                                        testOnly = true
                                                    )
                                                )
                                            }
                                        )
                                        DropdownMenuItem(
                                            text = { Text(if (rec.pinned) "Unpin backup" else "Pin (protect from prune)") },
                                            leadingIcon = { Icon(Icons.Rounded.PushPin, contentDescription = null) },
                                            onClick = {
                                                recMenuOpen = false
                                                onTogglePin(rec.ref, !rec.pinned)
                                            }
                                        )
                                        DropdownMenuItem(
                                            text = { Text(if (rec.locked) "Unlock snapshot" else "Lock snapshot") },
                                            leadingIcon = { Icon(Icons.Rounded.Shield, contentDescription = null) },
                                            onClick = {
                                                recMenuOpen = false
                                                onToggleLock(rec.ref, !rec.locked)
                                            }
                                        )
                                        DropdownMenuItem(
                                            text = { Text("Share backup (.zip)") },
                                            leadingIcon = { Icon(Icons.Rounded.Share, contentDescription = null) },
                                            onClick = { recMenuOpen = false; onShareBackupBundle(rec.ref) }
                                        )
                                        DropdownMenuItem(
                                            text = { Text("Edit note & tags") },
                                            leadingIcon = { Icon(Icons.Rounded.EditNote, contentDescription = null) },
                                            onClick = { recMenuOpen = false; onSetEditingNoteRecord(rec) }
                                        )
                                        DropdownMenuItem(
                                            text = {
                                                Text(
                                                    if (rec.locked) "Delete backup (locked)" else "Delete backup",
                                                    color = if (rec.locked) cs.onSurfaceVariant else vault.danger
                                                )
                                            },
                                            leadingIcon = {
                                                Icon(
                                                    Icons.Rounded.DeleteOutline,
                                                    contentDescription = null,
                                                    tint = if (rec.locked) cs.onSurfaceVariant else vault.danger
                                                )
                                            },
                                            enabled = !rec.locked,
                                            onClick = { recMenuOpen = false; onSetPendingDeleteRecord(rec) }
                                        )
                                    }
                                }
                            }

                            if (rec.note.isNotBlank()) {
                                Surface(
                                    onClick = { onSetEditingNoteRecord(rec) },
                                    shape = RoundedCornerShape(16.dp),
                                    color = cs.primary.copy(alpha = 0.14f).compositeOver(cs.surfaceContainer),
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Row(
                                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 14.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(14.dp)
                                    ) {
                                        Icon(Icons.Rounded.Notes, contentDescription = null, tint = cs.primary, modifier = Modifier.size(22.dp))
                                        Text(
                                            text = rec.note.uppercase(),
                                            style = MaterialTheme.typography.bodyLarge,
                                            color = cs.onSurface,
                                            modifier = Modifier.weight(1f)
                                        )
                                        Icon(Icons.Rounded.Edit, contentDescription = "Edit note", tint = cs.primary, modifier = Modifier.size(20.dp))
                                    }
                                }
                            }
                            if (rec.tags.isNotEmpty()) {
                                Text(
                                    text = rec.tags.joinToString(", "),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = cs.primary
                                )
                            }

                            val hasApk = rec.items.any { it.equals("apk", true) }
                            val recTiles = buildList {
                                if (hasApk) add(Triple("APKs", "v${rec.versionName}", Icons.Rounded.Android))
                                rec.partResults.filter { it.status == PartOutcomeStatus.SUCCESS }.forEach { pr ->
                                    val (tileLabel, tileIcon) = when (pr.partId.lowercase()) {
                                        "data", "data_de" -> "Data" to Icons.Outlined.FolderSpecial
                                        "external", "extdat", "ext" -> "Ext. data" to Icons.Outlined.SdStorage
                                        "obb", "exp" -> "Expansion" to Icons.Outlined.Folder
                                        "media", "med" -> "Media" to Icons.Outlined.Movie
                                        else -> return@forEach
                                    }
                                    val existing = indexOfFirst { it.first == tileLabel }
                                    if (existing >= 0) {
                                        // merge CE + DE data into one tile
                                        val prev = get(existing)
                                        if (pr.bytesProcessed > 0L) set(existing, Triple(tileLabel, prev.second, prev.third))
                                    } else {
                                        add(Triple(tileLabel, if (pr.bytesProcessed > 0L) formatBytesTwoDecimals(pr.bytesProcessed) else "Included", tileIcon))
                                    }
                                }
                                if (none { it.first != "APKs" } && rec.items.any { !it.equals("apk", true) }) {
                                    add(Triple("Data", "Included", Icons.Outlined.FolderSpecial))
                                }
                            }
                            recTiles.chunked(2).forEach { pair ->
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    pair.forEach { (tileLabel, tileValue, tileIcon) ->
                                        Surface(
                                            shape = CircleShape,
                                            color = cs.surfaceContainerHigh,
                                            modifier = Modifier.weight(1f)
                                        ) {
                                            Row(
                                                modifier = Modifier.padding(start = 12.dp, end = 10.dp, top = 8.dp, bottom = 8.dp),
                                                verticalAlignment = Alignment.CenterVertically,
                                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                                            ) {
                                                Icon(
                                                    imageVector = tileIcon,
                                                    contentDescription = null,
                                                    tint = cs.primary,
                                                    modifier = Modifier.size(20.dp)
                                                )
                                                Column(modifier = Modifier.weight(1f)) {
                                                    Text(
                                                        text = tileLabel,
                                                        style = MaterialTheme.typography.labelLarge.copy(fontSize = 13.sp, lineHeight = 16.sp),
                                                        color = cs.primary,
                                                        fontWeight = FontWeight.Medium,
                                                        maxLines = 1,
                                                        softWrap = false,
                                                        overflow = TextOverflow.Ellipsis
                                                    )
                                                    Text(
                                                        text = tileValue,
                                                        style = MaterialTheme.typography.bodySmall.tabular().copy(fontSize = 11.5.sp, lineHeight = 14.sp),
                                                        color = cs.onSurface,
                                                        maxLines = 1,
                                                        softWrap = false,
                                                        overflow = TextOverflow.Ellipsis
                                                    )
                                                }
                                            }
                                        }
                                    }
                                    if (pair.size == 1) Spacer(Modifier.weight(1f))
                                }
                            }

                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.End
                            ) {
                                if (isExpressive) {
                                    M3ExpressiveButton(
                                        text = "Restore",
                                        onClick = { onSetPendingRestoreRecord(rec) },
                                        icon = Icons.Rounded.Restore,
                                        style = M3ButtonStyle.FILLED,
                                        size = M3ButtonSize.DEFAULT,
                                        modifier = if (idx == 0) Modifier.testTag("app_quick_restore_button") else Modifier
                                    )
                                } else {
                                    Button(
                                        onClick = { onSetPendingRestoreRecord(rec) },
                                        shape = CircleShape,
                                        contentPadding = PaddingValues(horizontal = 20.dp, vertical = 10.dp),
                                        modifier = (if (idx == 0) Modifier.testTag("app_quick_restore_button") else Modifier)
                                            .minimumInteractiveComponentSize()
                                            .height(42.dp)
                                    ) {
                                        Icon(Icons.Rounded.Restore, contentDescription = null, modifier = Modifier.size(18.dp))
                                        Spacer(Modifier.width(6.dp))
                                        Text(
                                            text = "Restore",
                                            style = MaterialTheme.typography.labelLarge.copy(fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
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

@Composable
internal fun AppDetailCloudBackupsCard(
    destinations: List<DestinationConfig>,
    cardCorner: androidx.compose.ui.unit.Dp,
    cardSurface: Color,
    onSelectDestId: (String) -> Unit,
    onOpenAdvancedSheet: () -> Unit,
    onOpenCloudSetup: () -> Unit
) {
    val cs = MaterialTheme.colorScheme
    val isExpressive = LocalIsM3Expressive.current
    val remoteDests = remember(destinations) { destinations.filter { it.id != "local" } }
    Surface(
        shape = RoundedCornerShape(cardCorner),
        color = cardSurface,
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            Text(
                text = "Cloud backups",
                style = if (isExpressive) MaterialTheme.emphasizedTypography.titleMedium else MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold),
                color = cs.onSurface,
                textAlign = TextAlign.Center,
                modifier = Modifier.fillMaxWidth()
            )
            if (remoteDests.isEmpty()) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 12.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    if (isExpressive) {
                        M3ExpressiveShapeBadge(
                            icon = Icons.Rounded.CloudOff,
                            shapeKind = M3ShapeKind.CLOVER_4_LEAF,
                            containerColor = cs.secondaryContainer,
                            iconTint = cs.onSecondaryContainer,
                            size = 68.dp,
                            iconSize = 28.dp
                        )
                    } else {
                        Box(
                            modifier = Modifier
                                .size(64.dp)
                                .clip(CircleShape)
                                .background(cs.secondaryContainer),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.CloudOff,
                                contentDescription = null,
                                tint = cs.primary,
                                modifier = Modifier.size(28.dp)
                            )
                        }
                    }
                    Text(
                        text = "RevBackup is not connected with a cloud service",
                        style = MaterialTheme.typography.bodyMedium,
                        color = cs.onSurfaceVariant,
                        textAlign = TextAlign.Center
                    )
                    FilledTonalButton(
                        onClick = onOpenCloudSetup,
                        shape = CircleShape,
                        colors = ButtonDefaults.filledTonalButtonColors(
                            containerColor = cs.secondaryContainer,
                            contentColor = cs.onSecondaryContainer
                        ),
                        contentPadding = PaddingValues(horizontal = 20.dp, vertical = 12.dp)
                    ) {
                        Text("Connect a cloud account", fontWeight = FontWeight.Medium)
                    }
                }
            } else {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    remoteDests.forEach { dest ->
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(dest.name, style = MaterialTheme.typography.titleSmall)
                                Text(
                                    text = "${dest.type.uppercase()} · ${dest.pathOrRemote.ifBlank { dest.host }}",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = cs.onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                            TonalPillButton(
                                text = "Send here",
                                onClick = {
                                    onSelectDestId(dest.id)
                                    onOpenAdvancedSheet()
                                }
                            )
                        }
                    }
                }
            }
        }
    }
}
