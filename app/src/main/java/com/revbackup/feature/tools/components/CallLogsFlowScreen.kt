package com.revbackup.app.ui.screens

import android.net.Uri
import android.provider.CallLog
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.CallMade
import androidx.compose.material.icons.automirrored.rounded.CallMissed
import androidx.compose.material.icons.automirrored.rounded.CallReceived
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Call
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.FilterChip
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.FolderOpen
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.Person
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material.icons.rounded.Wallpaper
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import kotlinx.coroutines.launch
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.revbackup.app.ui.components.DestructiveConfirmDialog
import com.revbackup.app.ui.components.M3ExpressiveLoadingIndicator
import com.revbackup.app.ui.components.VaultCard
import com.revbackup.app.ui.theme.LocalIsM3Expressive
import com.revbackup.app.ui.theme.LocalVaultColors
import com.revbackup.app.ui.theme.emphasizedTypography
import com.revbackup.core.api.RevFormatters
import com.revbackup.core.model.CallLogPreviewItem
import com.revbackup.core.model.SpecialBackupRecord
import com.revbackup.core.model.SpecialCategoryInfo


@Composable
internal fun CallLogsFlowScreen(
    categories: List<SpecialCategoryInfo>,
    backups: List<SpecialBackupRecord>,
    callLogPreviews: List<CallLogPreviewItem>,
    isLoadingPreviews: Boolean,
    hasCloudConnected: Boolean,
    onOpenCloudSetup: () -> Unit,
    onBack: () -> Unit,
    onLoadCallLogPreviews: () -> Unit,
    runWithPermissions: (Collection<String>, () -> Unit) -> Unit,
    onStartBackup: (List<String>, String, String, Boolean, Uri?) -> Unit,
    onStartRestore: (String, List<String>, String) -> Unit,
    onDeleteBackup: (String) -> Unit,
    onShareBackup: (String) -> Unit,
    onStartBackupFiltered: (List<String>, String, String, Boolean, Uri?, Set<String>) -> Unit = { c, p, d, j, u, _ ->
        onStartBackup(c, p, d, j, u)
    },
    onStartRestoreFiltered: (String, List<String>, String, Set<String>) -> Unit = { r, c, p, _ ->
        onStartRestore(r, c, p)
    }
) {
    val cs = MaterialTheme.colorScheme
    val vault = LocalVaultColors.current
    var mode by remember { mutableStateOf(CallLogsSubMode.DASHBOARD) }
    var selectedBackupForRestore by remember { mutableStateOf<SpecialBackupRecord?>(null) }
    var showLocationSheet by remember { mutableStateOf(false) }
    var pendingDeleteAll by remember { mutableStateOf(false) }
    var pendingDeleteSingle by remember { mutableStateOf<SpecialBackupRecord?>(null) }

    var selectedCalls by remember(callLogPreviews) {
        mutableStateOf(callLogPreviews.indices.toSet())
    }
    fun resolveSelectedCallKeys(): Set<String> =
        if (callLogPreviews.isNotEmpty() && selectedCalls.size < callLogPreviews.size) {
            selectedCalls.mapNotNull { callLogPreviews.getOrNull(it) }
                .map { "${it.dateMs}|${it.number}|${it.type}" }
                .toSet()
        } else emptySet()
    val totalCallCount = categories.firstOrNull { it.id == "call_logs" }?.itemCount ?: callLogPreviews.size

    BackHandler(enabled = mode != CallLogsSubMode.DASHBOARD) {
        mode = CallLogsSubMode.DASHBOARD
    }

    when (mode) {
        CallLogsSubMode.DASHBOARD -> {
            Scaffold(
                containerColor = cs.background,
                topBar = {
                    FlowScreenTopBar(
                        title = "Call logs backup",
                        onBack = onBack
                    )
                },
                floatingActionButton = {
                    ExtendedFloatingActionButton(
                        onClick = {
                            runWithPermissions(listOf("call_logs")) {
                                onLoadCallLogPreviews()
                                mode = CallLogsSubMode.SELECT_BACKUP
                            }
                        },
                        containerColor = cs.primary,
                        contentColor = cs.onPrimary,
                        shape = RoundedCornerShape(18.dp),
                        icon = { Icon(Icons.Rounded.Add, contentDescription = null) },
                        text = { Text("Create backup", fontWeight = FontWeight.SemiBold) },
                        modifier = Modifier.testTag("calls_create_backup_fab")
                    )
                }
            ) { pad ->
                LazyColumn(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(pad),
                    contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 96.dp),
                    verticalArrangement = Arrangement.spacedBy(16.dp)
                ) {
                    item {
                        VaultCard(
                            containerColor = cs.surfaceContainer,
                            contentPadding = PaddingValues(18.dp),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Column(
                                modifier = Modifier.fillMaxWidth(),
                                verticalArrangement = Arrangement.spacedBy(12.dp)
                            ) {
                                Text(
                                    text = if (backups.isEmpty()) "Device backups" else "Device backups (${backups.size})",
                                    style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold),
                                    color = cs.onSurface,
                                    textAlign = TextAlign.Center,
                                    modifier = Modifier.fillMaxWidth()
                                )

                                if (backups.isEmpty()) {
                                    Column(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(vertical = 14.dp),
                                        horizontalAlignment = Alignment.CenterHorizontally,
                                        verticalArrangement = Arrangement.spacedBy(8.dp)
                                    ) {
                                        Icon(
                                            imageVector = Icons.Rounded.FolderOpen,
                                            contentDescription = null,
                                            tint = cs.onSurfaceVariant.copy(alpha = 0.7f),
                                            modifier = Modifier.size(30.dp)
                                        )
                                        Text(
                                            text = "No local backups on device",
                                            style = MaterialTheme.typography.bodyMedium,
                                            color = cs.onSurfaceVariant
                                        )
                                    }
                                } else {
                                    backups.forEach { rec ->
                                        var menuOpen by remember(rec.ref) { mutableStateOf(false) }
                                        val errDetail = rec.partResults.firstOrNull { it.partId == "call_logs" && it.errorMessage.isNotBlank() }?.errorMessage
                                        val titleLine = errDetail
                                            ?: rec.summary.takeIf { it.isNotBlank() }
                                            ?: RevFormatters.formatBytes(rec.sizeBytes)
                                        Surface(
                                            onClick = {
                                                selectedBackupForRestore = rec
                                                runWithPermissions(listOf("call_logs")) {
                                                    if (callLogPreviews.isEmpty()) onLoadCallLogPreviews()
                                                }
                                                mode = CallLogsSubMode.SELECT_RESTORE
                                            },
                                            shape = RoundedCornerShape(16.dp),
                                            color = cs.surfaceContainerHigh,
                                            modifier = Modifier.fillMaxWidth()
                                        ) {
                                            Row(
                                                modifier = Modifier
                                                    .fillMaxWidth()
                                                    .padding(horizontal = 14.dp, vertical = 12.dp),
                                                verticalAlignment = Alignment.CenterVertically
                                            ) {
                                                Column(
                                                    modifier = Modifier.weight(1f),
                                                    verticalArrangement = Arrangement.spacedBy(3.dp)
                                                ) {
                                                    Text(
                                                        text = titleLine,
                                                        style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                                                        color = cs.onSurface
                                                    )
                                                    Text(
                                                        text = formatDateTime(rec.createdAt),
                                                        style = MaterialTheme.typography.bodySmall,
                                                        color = cs.onSurfaceVariant
                                                    )
                                                    val rel = formatRelativeAgo(rec.createdAt)
                                                    if (rel.isNotBlank()) {
                                                        Text(
                                                            text = rel,
                                                            style = MaterialTheme.typography.labelMedium,
                                                            color = cs.onSurfaceVariant.copy(alpha = 0.85f)
                                                        )
                                                    }
                                                }
                                                Box {
                                                    IconButton(onClick = { menuOpen = true }) {
                                                        Icon(Icons.Rounded.MoreVert, "Backup options", tint = cs.onSurfaceVariant)
                                                    }
                                                    DropdownMenu(
                                                        expanded = menuOpen,
                                                        onDismissRequest = { menuOpen = false }
                                                    ) {
                                                        DropdownMenuItem(
                                                            text = { Text("Restore") },
                                                            leadingIcon = { Icon(Icons.Rounded.History, null) },
                                                            onClick = {
                                                                menuOpen = false
                                                                selectedBackupForRestore = rec
                                                                mode = CallLogsSubMode.SELECT_RESTORE
                                                            }
                                                        )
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
                                                                pendingDeleteSingle = rec
                                                            }
                                                        )
                                                    }
                                                }
                                            }
                                        }
                                    }

                                    HorizontalDivider(color = cs.outlineVariant)

                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .clip(RoundedCornerShape(12.dp))
                                            .clickable { pendingDeleteAll = true }
                                            .padding(horizontal = 4.dp, vertical = 6.dp),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Text(
                                            text = "Delete all",
                                            style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Medium),
                                            color = cs.onSurface
                                        )
                                        Icon(
                                            imageVector = Icons.Rounded.DeleteOutline,
                                            contentDescription = "Delete all backups",
                                            tint = cs.error,
                                            modifier = Modifier.size(22.dp)
                                        )
                                    }
                                }
                            }
                        }
                    }

                    item {
                        CloudBackupsCard(
                            hasCloudConnected = hasCloudConnected,
                            onOpenCloudSetup = onOpenCloudSetup
                        )
                    }
                }
            }
        }

        CallLogsSubMode.SELECT_BACKUP, CallLogsSubMode.SELECT_RESTORE -> {
            val isRestore = mode == CallLogsSubMode.SELECT_RESTORE
            var callQuery by remember { mutableStateOf("") }
            var callDateWindowDays by remember { mutableIntStateOf(0) }
            val filteredCallIndices = remember(callLogPreviews, callQuery, callDateWindowDays) {
                val q = callQuery.trim().lowercase()
                val cutoffMs = if (callDateWindowDays > 0) System.currentTimeMillis() - callDateWindowDays.toLong() * 86_400_000L else 0L
                callLogPreviews.indices.filter { idx ->
                    val item = callLogPreviews[idx]
                    val matchDate = cutoffMs == 0L || item.dateMs >= cutoffMs
                    val matchQuery = q.isBlank() ||
                        item.cachedName.lowercase().contains(q) ||
                        item.number.lowercase().contains(q)
                    matchDate && matchQuery
                }
            }
            val allSelected = filteredCallIndices.isNotEmpty() && filteredCallIndices.all { it in selectedCalls }
            val countSub = if (callLogPreviews.isNotEmpty()) {
                val denom = totalCallCount.coerceAtLeast(callLogPreviews.size)
                val selDisplay = if (selectedCalls.size == callLogPreviews.size) denom else selectedCalls.size
                "$selDisplay/$denom selected"
            } else if (isLoadingPreviews) {
                "Loading call logs…"
            } else {
                "$totalCallCount Calls"
            }

            Scaffold(
                containerColor = cs.background,
                topBar = {
                    FlowScreenTopBar(
                        title = if (isRestore) "RESTORE CALL LOGS" else "BACKUP CALL LOGS",
                        subtitle = countSub,
                        onBack = { mode = CallLogsSubMode.DASHBOARD },
                        trailing = {
                            if (filteredCallIndices.isNotEmpty()) {
                                Checkbox(
                                    checked = allSelected,
                                    onCheckedChange = { c ->
                                        val shown = filteredCallIndices.toSet()
                                        selectedCalls = if (c) selectedCalls + shown else selectedCalls - shown
                                    },
                                    colors = CheckboxDefaults.colors(
                                        checkedColor = cs.primary,
                                        checkmarkColor = cs.onPrimary
                                    )
                                )
                            }
                        }
                    )
                },
                floatingActionButton = {
                    ExtendedFloatingActionButton(
                        onClick = {
                            if (isRestore) {
                                val rec = selectedBackupForRestore
                                if (rec != null) {
                                    runWithPermissions(listOf("call_logs")) {
                                        mode = CallLogsSubMode.DASHBOARD
                                        onStartRestoreFiltered(rec.ref, listOf("call_logs"), "", resolveSelectedCallKeys())
                                    }
                                }
                            } else {
                                showLocationSheet = true
                            }
                        },
                        containerColor = cs.primaryContainer,
                        contentColor = cs.onPrimaryContainer,
                        shape = RoundedCornerShape(18.dp),
                        icon = {
                            Icon(
                                imageVector = if (isRestore) Icons.Rounded.History else Icons.Rounded.Call,
                                contentDescription = null
                            )
                        },
                        text = {
                            Text(
                                text = if (isRestore) "Restore" else "Backup options",
                                fontWeight = FontWeight.SemiBold
                            )
                        }
                    )
                }
            ) { pad ->
                if (isLoadingPreviews && callLogPreviews.isEmpty()) {
                    Box(Modifier.fillMaxSize().padding(pad), contentAlignment = Alignment.Center) {
                        if (LocalIsM3Expressive.current) {
                            M3ExpressiveLoadingIndicator(size = 48.dp, contained = true)
                        } else {
                            CircularProgressIndicator(color = cs.primary)
                        }
                    }
                } else {
                    LazyColumn(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(pad),
                        contentPadding = PaddingValues(start = 14.dp, end = 14.dp, top = 6.dp, bottom = 96.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        item(key = "call_search_filter") {
                            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                OutlinedTextField(
                                    value = callQuery,
                                    onValueChange = { callQuery = it },
                                    placeholder = { Text("Search name or phone number…") },
                                    leadingIcon = { Icon(Icons.Rounded.Search, null, modifier = Modifier.size(18.dp)) },
                                    trailingIcon = if (callQuery.isNotEmpty()) {
                                        {
                                            IconButton(onClick = { callQuery = "" }) {
                                                Icon(Icons.Rounded.Close, "Clear search", modifier = Modifier.size(18.dp))
                                            }
                                        }
                                    } else null,
                                    singleLine = true,
                                    shape = RoundedCornerShape(16.dp),
                                    modifier = Modifier.fillMaxWidth().testTag("calls_picker_search")
                                )
                                LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    items(listOf(0 to "All dates", 7 to "7 days", 30 to "30 days", 365 to "1 year")) { (days, label) ->
                                        FilterChip(
                                            selected = callDateWindowDays == days,
                                            onClick = { callDateWindowDays = days },
                                            label = { Text(label) }
                                        )
                                    }
                                }
                            }
                        }
                        items(filteredCallIndices, key = { it }) { idx ->
                            val item = callLogPreviews[idx]
                            val checked = idx in selectedCalls
                            val (callIcon, callTint) = when (item.type) {
                                CallLog.Calls.OUTGOING_TYPE -> Icons.AutoMirrored.Rounded.CallMade to vault.cloudAccent
                                CallLog.Calls.MISSED_TYPE, CallLog.Calls.REJECTED_TYPE -> Icons.AutoMirrored.Rounded.CallMissed to cs.error
                                else -> Icons.AutoMirrored.Rounded.CallReceived to cs.primary
                            }
                            Surface(
                                onClick = {
                                    selectedCalls = if (checked) selectedCalls - idx else selectedCalls + idx
                                },
                                shape = RoundedCornerShape(18.dp),
                                color = if (checked) cs.secondaryContainer else cs.surfaceContainer,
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
                                            .size(40.dp)
                                            .clip(CircleShape)
                                            .background(cs.primary.copy(alpha = 0.22f)),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        Icon(
                                            imageVector = Icons.Rounded.Person,
                                            contentDescription = null,
                                            tint = cs.primary,
                                            modifier = Modifier.size(22.dp)
                                        )
                                    }
                                    Column(
                                        modifier = Modifier.weight(1f),
                                        verticalArrangement = Arrangement.spacedBy(2.dp)
                                    ) {
                                        Row(
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                                        ) {
                                            Text(
                                                text = item.cachedName.ifBlank { item.number.ifBlank { "Unknown" } },
                                                style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold),
                                                color = if (checked) cs.onSecondaryContainer else cs.onSurface,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis,
                                                modifier = Modifier.weight(1f, fill = false)
                                            )
                                            Icon(
                                                imageVector = callIcon,
                                                contentDescription = null,
                                                tint = callTint,
                                                modifier = Modifier.size(16.dp)
                                            )
                                        }
                                        if (item.number.isNotBlank()) {
                                            Text(
                                                text = item.number,
                                                style = MaterialTheme.typography.bodySmall,
                                                color = if (checked) cs.onSecondaryContainer.copy(alpha = 0.85f) else cs.onSurfaceVariant,
                                                maxLines = 1
                                            )
                                        }
                                        val d = formatShortDate(item.dateMs)
                                        if (d.isNotBlank()) {
                                            Text(
                                                text = d,
                                                style = MaterialTheme.typography.labelMedium,
                                                color = cs.primary
                                            )
                                        }
                                    }
                                    Checkbox(
                                        checked = checked,
                                        onCheckedChange = { c ->
                                            selectedCalls = if (c) selectedCalls + idx else selectedCalls - idx
                                        },
                                        colors = CheckboxDefaults.colors(
                                            checkedColor = cs.primary,
                                            checkmarkColor = cs.onPrimary
                                        )
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    if (showLocationSheet) {
        BackupLocationSheet(
            hasCloudConnected = hasCloudConnected,
            onOpenCloudSetup = onOpenCloudSetup,
            onConfirm = { destId, pass ->
                showLocationSheet = false
                mode = CallLogsSubMode.DASHBOARD
                onStartBackupFiltered(listOf("call_logs"), pass, destId, true, null, resolveSelectedCallKeys())
            },
            onDismiss = { showLocationSheet = false }
        )
    }

    pendingDeleteSingle?.let { rec ->
        DestructiveConfirmDialog(
            title = "Delete backup?",
            message = "Permanently delete this call logs backup from device?",
            confirmLabel = "Delete",
            onConfirm = {
                onDeleteBackup(rec.ref)
                pendingDeleteSingle = null
            },
            onDismiss = { pendingDeleteSingle = null }
        )
    }

    if (pendingDeleteAll) {
        DestructiveConfirmDialog(
            title = "Delete all call log backups?",
            message = "Permanently delete all ${backups.size} local call log backups?",
            confirmLabel = "Delete all",
            onConfirm = {
                backups.forEach { onDeleteBackup(it.ref) }
                pendingDeleteAll = false
            },
            onDismiss = { pendingDeleteAll = false }
        )
    }
}

/**
 * Wallpapers Dashboard + Full-Screen Wallpaper Preview & Set Dialog.
 */
