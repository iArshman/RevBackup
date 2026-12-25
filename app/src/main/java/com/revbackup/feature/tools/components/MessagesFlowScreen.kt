package com.revbackup.app.ui.screens

import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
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
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Call
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.FilterChip
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.FolderOpen
import androidx.compose.material.icons.rounded.Forum
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.Person
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material.icons.rounded.Sms
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.FilledTonalButton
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
import androidx.compose.runtime.LaunchedEffect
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.revbackup.app.service.DefaultSmsRoleHelper
import com.revbackup.app.ui.components.DefaultSmsRoleStepperSheet
import com.revbackup.app.ui.components.DestructiveConfirmDialog
import com.revbackup.app.ui.components.EncryptedRcsExplainerSheet
import com.revbackup.app.ui.components.M3ExpressiveLoadingIndicator
import com.revbackup.app.ui.components.VaultCard
import com.revbackup.app.ui.theme.LocalIsM3Expressive
import com.revbackup.app.ui.theme.emphasizedTypography
import com.revbackup.core.api.RevFormatters
import com.revbackup.core.model.MessagePreviewItem
import com.revbackup.core.model.SpecialBackupRecord
import com.revbackup.core.model.SpecialCategoryInfo


@Composable
internal fun MessagesFlowScreen(
    categories: List<SpecialCategoryInfo>,
    backups: List<SpecialBackupRecord>,
    messagePreviews: List<MessagePreviewItem>,
    isLoadingPreviews: Boolean,
    isRooted: Boolean = false,
    isPrivileged: Boolean = isRooted,
    hasCloudConnected: Boolean,
    onOpenCloudSetup: () -> Unit,
    onBack: () -> Unit,
    onLoadMessagePreviews: () -> Unit,
    isDefaultSmsApp: () -> Boolean,
    runWithPermissions: (Collection<String>, () -> Unit) -> Unit,
    onStartBackup: (List<String>, String, String, Boolean, Uri?) -> Unit,
    onStartRestore: (String, List<String>, String) -> Unit,
    onDeleteBackup: (String) -> Unit,
    onShareBackup: (String) -> Unit,
    onGrantRcsAppOp: () -> Unit = {},
    onOpenOfflineMessages: () -> Unit = {},
    loadBackupMessagePreviews: suspend (String, String) -> Result<List<MessagePreviewItem>> = { _, _ -> Result.success(emptyList()) },
    onStartBackupFiltered: (List<String>, String, String, Boolean, Uri?, Set<String>) -> Unit = { c, p, d, j, u, _ ->
        onStartBackup(c, p, d, j, u)
    },
    onStartRestoreFiltered: (String, List<String>, String, Set<String>) -> Unit = { r, c, p, _ ->
        onStartRestore(r, c, p)
    }
) {
    val context = LocalContext.current
    val cs = MaterialTheme.colorScheme
    val scope = rememberCoroutineScope()
    var mode by remember { mutableStateOf(MessagesSubMode.DASHBOARD) }
    var selectedBackupForRestore by remember { mutableStateOf<SpecialBackupRecord?>(null) }
    var showLocationSheet by remember { mutableStateOf(false) }
    var showDefaultSmsNote by remember { mutableStateOf(false) }
    var showRcsExplainer by remember { mutableStateOf(false) }
    var pendingDeleteAll by remember { mutableStateOf(false) }
    var pendingDeleteSingle by remember { mutableStateOf<SpecialBackupRecord?>(null) }

    var backupPreviews by remember { mutableStateOf<List<MessagePreviewItem>>(emptyList()) }
    var backupPreviewsLoading by remember { mutableStateOf(false) }
    var backupPreviewsError by remember { mutableStateOf<String?>(null) }
    var backupPassInput by remember { mutableStateOf("") }
    var appliedRestorePass by remember { mutableStateOf("") }

    LaunchedEffect(mode, selectedBackupForRestore?.ref, appliedRestorePass) {
        val rec = selectedBackupForRestore
        if (mode == MessagesSubMode.SELECT_RESTORE && rec != null) {
            backupPreviewsLoading = true
            backupPreviewsError = null
            loadBackupMessagePreviews(rec.ref, appliedRestorePass)
                .onSuccess { items ->
                    backupPreviews = items
                    backupPreviewsError = null
                }
                .onFailure { err ->
                    backupPreviews = emptyList()
                    backupPreviewsError = err.message ?: "Unable to read backup messages"
                }
            backupPreviewsLoading = false
        }
    }

    val isRestoreMode = mode == MessagesSubMode.SELECT_RESTORE
    val activePreviews = if (isRestoreMode) backupPreviews else messagePreviews
    val activeLoading = if (isRestoreMode) backupPreviewsLoading else isLoadingPreviews

    val threads = remember(activePreviews) {
        activePreviews
            .groupBy { it.address.ifBlank { "Unknown" } }
            .map { (addr, msgs) ->
                val latest = msgs.maxByOrNull { it.dateMs }
                ConversationThread(
                    address = addr,
                    count = msgs.sumOf { it.count },
                    latestBody = latest?.body.orEmpty().trim(),
                    latestDateMs = latest?.dateMs ?: 0L
                )
            }
            .sortedByDescending { it.latestDateMs }
    }
    var selectedThreads by remember(mode, selectedBackupForRestore?.ref, threads) {
        mutableStateOf(threads.map { it.address }.toSet())
    }

    fun resolveRestoreCats(rec: SpecialBackupRecord): List<String> =
        if (isRooted && rec.categories.any { it.equals("rcs", ignoreCase = true) }) {
            listOf("messages", "rcs")
        } else {
            listOf("messages")
        }

    fun resolveSelectedAddresses(): Set<String> =
        if (threads.isNotEmpty() && selectedThreads.size < threads.size) selectedThreads else emptySet()

    val smsRoleLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { _ ->
        val rec = selectedBackupForRestore
        if (rec != null && isDefaultSmsApp()) {
            mode = MessagesSubMode.DASHBOARD
            onStartRestoreFiltered(rec.ref, resolveRestoreCats(rec), appliedRestorePass, resolveSelectedAddresses())
        }
    }

    val totalMessageCount = categories.firstOrNull { it.id == "messages" }?.itemCount ?: messagePreviews.size

    BackHandler(enabled = mode != MessagesSubMode.DASHBOARD) {
        mode = MessagesSubMode.DASHBOARD
    }

    when (mode) {
        MessagesSubMode.DASHBOARD -> {
            Scaffold(
                containerColor = cs.background,
                topBar = {
                    FlowScreenTopBar(
                        title = "Messages backup",
                        onBack = onBack,
                        trailing = {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                IconButton(
                                    onClick = onOpenOfflineMessages,
                                    modifier = Modifier.testTag("messages_open_offline_viewer")
                                ) {
                                    Icon(
                                        imageVector = Icons.Rounded.Forum,
                                        contentDescription = "Browse offline message backups",
                                        tint = cs.onSurfaceVariant
                                    )
                                }
                                IconButton(
                                    onClick = { showRcsExplainer = true },
                                    modifier = Modifier.testTag("messages_rcs_explainer_button")
                                ) {
                                    Icon(
                                        imageVector = Icons.Rounded.Info,
                                        contentDescription = "Why encrypted RCS needs restricted access",
                                        tint = cs.onSurfaceVariant
                                    )
                                }
                            }
                        }
                    )
                },
                floatingActionButton = {
                    ExtendedFloatingActionButton(
                        onClick = {
                            runWithPermissions(listOf("messages")) {
                                onLoadMessagePreviews()
                                mode = MessagesSubMode.SELECT_BACKUP
                            }
                        },
                        containerColor = cs.primary,
                        contentColor = cs.onPrimary,
                        shape = RoundedCornerShape(18.dp),
                        icon = { Icon(Icons.Rounded.Add, contentDescription = null) },
                        text = { Text("Create backup", fontWeight = FontWeight.SemiBold) },
                        modifier = Modifier.testTag("messages_create_backup_fab")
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
                                        val errDetail = rec.partResults.firstOrNull { it.partId == "messages" && it.errorMessage.isNotBlank() }?.errorMessage
                                        val detailText = errDetail
                                            ?: rec.summary.takeIf { it.isNotBlank() }
                                            ?: RevFormatters.formatBytes(rec.sizeBytes)
                                        val metaBadges = buildList {
                                            if (rec.summary.isNotBlank()) add(RevFormatters.formatBytes(rec.sizeBytes))
                                            if (rec.categories.any { it.equals("rcs", ignoreCase = true) }) add("RCS")
                                            if (rec.encrypted) add("Encrypted")
                                        }.joinToString(" · ")
                                        Surface(
                                            onClick = {
                                                selectedBackupForRestore = rec
                                                backupPassInput = ""
                                                appliedRestorePass = ""
                                                mode = MessagesSubMode.SELECT_RESTORE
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
                                                        text = detailText,
                                                        style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                                                        color = cs.onSurface
                                                    )
                                                    if (metaBadges.isNotBlank()) {
                                                        Text(
                                                            text = metaBadges,
                                                            style = MaterialTheme.typography.labelSmall,
                                                            color = cs.primary
                                                        )
                                                    }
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
                                                        Icon(
                                                            imageVector = Icons.Rounded.MoreVert,
                                                            contentDescription = "Backup options",
                                                            tint = cs.onSurfaceVariant
                                                        )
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
                                                                backupPassInput = ""
                                                                appliedRestorePass = ""
                                                                mode = MessagesSubMode.SELECT_RESTORE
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

        MessagesSubMode.SELECT_BACKUP, MessagesSubMode.SELECT_RESTORE -> {
            val isRestore = mode == MessagesSubMode.SELECT_RESTORE
            var threadQuery by remember { mutableStateOf("") }
            var dateWindowDays by remember { mutableIntStateOf(0) } // 0 = All, 7, 30, 365
            val filteredThreads = remember(threads, threadQuery, dateWindowDays) {
                val q = threadQuery.trim().lowercase()
                val cutoffMs = if (dateWindowDays > 0) System.currentTimeMillis() - dateWindowDays.toLong() * 86_400_000L else 0L
                threads.filter { t ->
                    val matchDate = cutoffMs == 0L || t.latestDateMs >= cutoffMs
                    val matchQuery = q.isBlank() ||
                        t.address.lowercase().contains(q) ||
                        t.latestBody.lowercase().contains(q)
                    matchDate && matchQuery
                }
            }
            val allSelected = filteredThreads.isNotEmpty() && filteredThreads.all { it.address in selectedThreads }
            val countSubtitle = if (threads.isNotEmpty()) {
                "${selectedThreads.size}/${threads.size} selected"
            } else if (!isRestore && totalMessageCount > 0) {
                "$totalMessageCount messages ready"
            } else {
                if (activeLoading) "Loading conversations…" else "Ready"
            }

            Scaffold(
                containerColor = cs.background,
                topBar = {
                    FlowScreenTopBar(
                        title = if (isRestore) "RESTORE MESSAGES" else "BACKUP MESSAGES",
                        subtitle = countSubtitle,
                        onBack = { mode = MessagesSubMode.DASHBOARD },
                        trailing = {
                            if (filteredThreads.isNotEmpty()) {
                                Checkbox(
                                    checked = allSelected,
                                    onCheckedChange = { checked ->
                                        val shownIds = filteredThreads.map { it.address }.toSet()
                                        selectedThreads = if (checked) selectedThreads + shownIds else selectedThreads - shownIds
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
                                    if (!isPrivileged && !isDefaultSmsApp()) {
                                        showDefaultSmsNote = true
                                    } else {
                                        mode = MessagesSubMode.DASHBOARD
                                        onStartRestoreFiltered(
                                            rec.ref,
                                            resolveRestoreCats(rec),
                                            appliedRestorePass,
                                            resolveSelectedAddresses()
                                        )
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
                                imageVector = if (isRestore) Icons.Rounded.History else Icons.Rounded.Sms,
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
                if (activeLoading && threads.isEmpty()) {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(pad),
                        contentAlignment = Alignment.Center
                    ) {
                        if (LocalIsM3Expressive.current) {
                            M3ExpressiveLoadingIndicator(size = 48.dp, contained = true)
                        } else {
                            CircularProgressIndicator(color = cs.primary)
                        }
                    }
                } else if (threads.isEmpty()) {
                    val rec = selectedBackupForRestore
                    val needsPassword = isRestore && rec?.encrypted == true && !backupPreviewsError.isNullOrBlank()
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(pad)
                            .padding(24.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        VaultCard(containerColor = cs.surfaceContainer, contentPadding = PaddingValues(20.dp)) {
                            Column(
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(10.dp),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Icon(
                                    imageVector = if (needsPassword) Icons.Rounded.Lock else Icons.Rounded.Sms,
                                    contentDescription = null,
                                    tint = cs.primary,
                                    modifier = Modifier.size(32.dp)
                                )
                                Text(
                                    text = when {
                                        needsPassword -> "Backup is encrypted"
                                        isRestore -> "Backup ready to restore"
                                        else -> "All device messages selected"
                                    },
                                    style = MaterialTheme.typography.titleMedium,
                                    color = cs.onSurface
                                )
                                Text(
                                    text = when {
                                        needsPassword -> "Enter the backup password to preview conversations or tap Restore below."
                                        isRestore -> backupPreviewsError ?: "Tap Restore below to restore conversations from this backup."
                                        else -> "Tap Backup options below to choose where to save your messages."
                                    },
                                    style = MaterialTheme.typography.bodySmall,
                                    color = cs.onSurfaceVariant,
                                    textAlign = TextAlign.Center
                                )
                                if (needsPassword && rec != null) {
                                    OutlinedTextField(
                                        value = backupPassInput,
                                        onValueChange = { backupPassInput = it },
                                        label = { Text("Backup Password") },
                                        singleLine = true,
                                        visualTransformation = androidx.compose.ui.text.input.PasswordVisualTransformation(),
                                        modifier = Modifier.fillMaxWidth()
                                    )
                                    FilledTonalButton(
                                        onClick = { appliedRestorePass = backupPassInput },
                                        shape = CircleShape
                                    ) { Text("Unlock preview") }
                                }
                            }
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
                        item(key = "msg_search_filter") {
                            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                OutlinedTextField(
                                    value = threadQuery,
                                    onValueChange = { threadQuery = it },
                                    placeholder = { Text("Search number or message…") },
                                    leadingIcon = { Icon(Icons.Rounded.Search, null, modifier = Modifier.size(18.dp)) },
                                    trailingIcon = if (threadQuery.isNotEmpty()) {
                                        {
                                            IconButton(onClick = { threadQuery = "" }) {
                                                Icon(Icons.Rounded.Close, "Clear search", modifier = Modifier.size(18.dp))
                                            }
                                        }
                                    } else null,
                                    singleLine = true,
                                    shape = RoundedCornerShape(16.dp),
                                    modifier = Modifier.fillMaxWidth().testTag("messages_picker_search")
                                )
                                LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    items(listOf(0 to "All dates", 7 to "7 days", 30 to "30 days", 365 to "1 year")) { (days, label) ->
                                        FilterChip(
                                            selected = dateWindowDays == days,
                                            onClick = { dateWindowDays = days },
                                            label = { Text(label) }
                                        )
                                    }
                                }
                            }
                        }
                        items(filteredThreads, key = { it.address }) { thread ->
                            val checked = thread.address in selectedThreads
                            Surface(
                                onClick = {
                                    selectedThreads = if (checked) selectedThreads - thread.address else selectedThreads + thread.address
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
                                        Text(
                                            text = "${thread.address} (${thread.count})",
                                            style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold),
                                            color = if (checked) cs.onSecondaryContainer else cs.onSurface,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                        if (thread.latestBody.isNotBlank()) {
                                            Text(
                                                text = thread.latestBody,
                                                style = MaterialTheme.typography.bodySmall,
                                                color = if (checked) cs.onSecondaryContainer.copy(alpha = 0.85f) else cs.onSurfaceVariant,
                                                maxLines = 2,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                        }
                                        val d = formatShortDate(thread.latestDateMs)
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
                                            selectedThreads = if (c) selectedThreads + thread.address else selectedThreads - thread.address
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
                mode = MessagesSubMode.DASHBOARD
                val backupCats = if (isRooted) listOf("messages", "rcs") else listOf("messages")
                onStartBackupFiltered(backupCats, pass, destId, true, null, resolveSelectedAddresses())
            },
            onDismiss = { showLocationSheet = false }
        )
    }

    if (showDefaultSmsNote) {
        DefaultSmsRoleStepperSheet(
            isCurrentlyDefault = isDefaultSmsApp(),
            onRequestRole = {
                val intent = DefaultSmsRoleHelper.createRequestRoleIntent(context)
                if (intent != null) {
                    runCatching { smsRoleLauncher.launch(intent) }
                }
            },
            onContinueRestore = {
                showDefaultSmsNote = false
                val rec = selectedBackupForRestore
                if (rec != null) {
                    mode = MessagesSubMode.DASHBOARD
                    onStartRestoreFiltered(
                        rec.ref,
                        resolveRestoreCats(rec),
                        appliedRestorePass,
                        resolveSelectedAddresses()
                    )
                }
            },
            onDismiss = { showDefaultSmsNote = false }
        )
    }

    if (showRcsExplainer) {
        EncryptedRcsExplainerSheet(
            canGrantPrivilegedAppOp = isPrivileged,
            onGrantAppOp = onGrantRcsAppOp,
            onDismiss = { showRcsExplainer = false }
        )
    }

    pendingDeleteSingle?.let { rec ->
        DestructiveConfirmDialog(
            title = "Delete backup?",
            message = "Permanently delete this messages backup from device?",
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
            title = "Delete all message backups?",
            message = "Permanently delete all ${backups.size} local message backups?",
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
 * Call Logs Dashboard + Selectable Backup / Restore Flows.
 */
