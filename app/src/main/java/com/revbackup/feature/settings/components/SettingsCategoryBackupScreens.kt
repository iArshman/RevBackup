package com.revbackup.app.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.revbackup.app.data.preferences.AppSwipeAction
import com.revbackup.app.ui.components.*
import com.revbackup.app.ui.theme.LocalIsM3Expressive
import com.revbackup.app.ui.theme.LocalVaultColors
import com.revbackup.app.ui.theme.MonoFontFamily
import com.revbackup.app.ui.theme.emphasizedTypography
import com.revbackup.core.api.RevFormatters
import com.revbackup.core.model.*


@Composable
fun MessagesBackupSettingsScreen(
    includeMms: Boolean,
    includeRcs: Boolean,
    portableJson: Boolean,
    maxCount: Int,
    @Suppress("UNUSED_PARAMETER") encrypt: Boolean = true,
    @Suppress("UNUSED_PARAMETER") isRooted: Boolean = false,
    encryptionStrategy: String = "standard",
    onOpenEncryption: () -> Unit = {},
    onSave: (includeMms: Boolean, includeRcs: Boolean, portableJson: Boolean, maxCount: Int, encrypt: Boolean) -> Unit,
    onBack: () -> Unit
) {
    BackHandler(onBack = onBack)
    val cs = MaterialTheme.colorScheme
    val navBottom = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()

    var mms by remember(includeMms) { mutableStateOf(includeMms) }
    var rcs by remember(includeRcs) { mutableStateOf(includeRcs) }
    val json by remember(portableJson) { mutableStateOf(portableJson) }
    var limit by remember(maxCount) { mutableIntStateOf(maxCount) }
    var showLimitDialog by remember { mutableStateOf(false) }

    fun persist() = onSave(mms, rcs, json, limit, true)

    val encSubtitle = if (encryptionStrategy.equals("advanced", ignoreCase = true)) {
        "Encrypted with AES-256-GCM · Advanced (user password)"
    } else {
        "Encrypted with AES-256-GCM by default"
    }

    Scaffold(
        containerColor = cs.background,
        topBar = {
            SubScreenTopBar(
                title = "Messages backups",
                onBack = onBack
            )
        }
    ) { pad ->
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(pad)
                .testTag("settings_messages_screen"),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 10.dp, bottom = navBottom + 28.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            item {
                ConnectedGroupItem(
                    title = "Maximum number of backups to keep",
                    subtitle = if (limit <= 0) "No limit" else "Keep last $limit backup(s)",
                    position = ConnectedGroupPosition.TOP,
                    onClick = { showLimitDialog = true }
                )
            }
            item {
                ConnectedGroupItem(
                    title = "Encrypt backups",
                    subtitle = encSubtitle,
                    position = ConnectedGroupPosition.MIDDLE,
                    enabled = false,
                    showChevron = false,
                    trailing = {
                        RevBackupSwitch(checked = true, onCheckedChange = null, enabled = false)
                    },
                    onClick = null
                )
            }
            item {
                ConnectedGroupItem(
                    title = "MMS/RCS messages",
                    subtitle = "RCS supported with Google Messages only",
                    position = ConnectedGroupPosition.BOTTOM,
                    toggleChecked = mms || rcs,
                    onToggleChange = { enabled ->
                        mms = enabled
                        rcs = enabled
                        persist()
                    }
                )
            }
        }
    }

    if (showLimitDialog) {
        BackupRetentionLimitDialog(
            title = "Maximum number of backups to keep",
            currentLimit = limit,
            onSelect = {
                limit = it
                persist()
                showLimitDialog = false
            },
            onDismiss = { showLimitDialog = false }
        )
    }
}

@Composable
fun CallLogsBackupSettingsScreen(
    maxCount: Int,
    includeBlocked: Boolean,
    @Suppress("UNUSED_PARAMETER") encrypt: Boolean = true,
    encryptionStrategy: String = "standard",
    onOpenEncryption: () -> Unit = {},
    onSave: (maxCount: Int, includeBlocked: Boolean, encrypt: Boolean) -> Unit,
    onBack: () -> Unit
) {
    BackHandler(onBack = onBack)
    val cs = MaterialTheme.colorScheme
    val navBottom = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()

    var limit by remember(maxCount) { mutableIntStateOf(maxCount) }
    var blocked by remember(includeBlocked) { mutableStateOf(includeBlocked) }
    var showLimitDialog by remember { mutableStateOf(false) }

    fun persist() = onSave(limit, blocked, true)

    val encSubtitle = if (encryptionStrategy.equals("advanced", ignoreCase = true)) {
        "Encrypted with AES-256-GCM · Advanced (user password)"
    } else {
        "Encrypted with AES-256-GCM by default"
    }

    Scaffold(
        containerColor = cs.background,
        topBar = {
            SubScreenTopBar(
                title = "Call logs backups",
                onBack = onBack
            )
        }
    ) { pad ->
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(pad)
                .testTag("settings_call_logs_screen"),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 10.dp, bottom = navBottom + 28.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            item {
                ConnectedGroupItem(
                    title = "Maximum number of backups to keep",
                    subtitle = if (limit <= 0) "No limit" else "Keep last $limit backup(s)",
                    position = ConnectedGroupPosition.TOP,
                    onClick = { showLimitDialog = true }
                )
            }
            item {
                ConnectedGroupItem(
                    title = "Encrypt backups",
                    subtitle = encSubtitle,
                    position = ConnectedGroupPosition.MIDDLE,
                    enabled = false,
                    showChevron = false,
                    trailing = {
                        RevBackupSwitch(checked = true, onCheckedChange = null, enabled = false)
                    },
                    onClick = null
                )
            }
            item {
                ConnectedGroupItem(
                    title = "Include blocked calls",
                    subtitle = "Preserve rejected and blocked call log entries",
                    position = ConnectedGroupPosition.BOTTOM,
                    toggleChecked = blocked,
                    onToggleChange = { blocked = it; persist() }
                )
            }
        }
    }

    if (showLimitDialog) {
        BackupRetentionLimitDialog(
            title = "Maximum number of backups to keep",
            currentLimit = limit,
            onSelect = {
                limit = it
                persist()
                showLimitDialog = false
            },
            onDismiss = { showLimitDialog = false }
        )
    }
}

@Composable
private fun BackupRetentionLimitDialog(
    title: String,
    currentLimit: Int,
    onSelect: (Int) -> Unit,
    onDismiss: () -> Unit
) {
    val options = listOf(0 to "No limit", 1 to "1 backup", 3 to "3 backups", 5 to "5 backups", 10 to "10 backups", 20 to "20 backups")
    var picked by remember(currentLimit) { mutableIntStateOf(currentLimit) }
    val isM3Expressive = LocalIsM3Expressive.current
    val cs = MaterialTheme.colorScheme
    AlertDialog(
        onDismissRequest = onDismiss,
        shape = RoundedCornerShape(28.dp),
        containerColor = if (isM3Expressive) cs.surfaceContainerHigh else AlertDialogDefaults.containerColor,
        title = {
            Text(
                title,
                style = if (isM3Expressive) MaterialTheme.emphasizedTypography.titleLarge else MaterialTheme.typography.headlineSmall
            )
        },
        text = {
            Column(
                modifier = Modifier.selectableGroup(),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                options.forEach { (value, label) ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .defaultMinSize(minHeight = 48.dp)
                            .clip(RoundedCornerShape(12.dp))
                            .selectable(
                                selected = picked == value,
                                onClick = { picked = value },
                                role = Role.RadioButton
                            )
                            .padding(horizontal = 6.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        RadioButton(selected = picked == value, onClick = null)
                        Text(label, style = MaterialTheme.typography.bodyLarge)
                    }
                }
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
        confirmButton = {
            TextButton(onClick = { onSelect(picked) }) {
                Text("OK", fontWeight = FontWeight.Medium)
            }
        }
    )
}

@Composable
fun FolderBackupSettingsScreen(
    config: AppEngineConfig,
    includeHidden: Boolean,
    skipCache: Boolean,
    preserveTimestamps: Boolean,
    @Suppress("UNUSED_PARAMETER") encrypt: Boolean = true,
    onOpenEncryption: () -> Unit = {},
    onUpdateConfig: ((AppEngineConfig) -> AppEngineConfig) -> Unit,
    onSave: (includeHidden: Boolean, skipCache: Boolean, preserveTimestamps: Boolean, encrypt: Boolean) -> Unit,
    onBack: () -> Unit
) {
    BackHandler(onBack = onBack)
    val cs = MaterialTheme.colorScheme
    val navBottom = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()

    var hidden by remember(includeHidden) { mutableStateOf(includeHidden) }
    var noCache by remember(skipCache) { mutableStateOf(skipCache) }
    var keepTs by remember(preserveTimestamps) { mutableStateOf(preserveTimestamps) }
    var showCompressionDialog by remember { mutableStateOf(false) }

    fun persist() = onSave(hidden, noCache, keepTs, true)

    val folderCompressionLabel = CompressionCodec.fromApiKey(config.folderCompression).summaryLabel
    val encSubtitle = if (config.encryptionPasswordStrategy.equals("advanced", ignoreCase = true)) {
        "Encrypted with AES-256-GCM · Advanced (user password)"
    } else {
        "Encrypted with AES-256-GCM by default"
    }

    Scaffold(
        containerColor = cs.background,
        topBar = {
            SubScreenTopBar(
                title = "Folder backups",
                onBack = onBack
            )
        }
    ) { pad ->
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(pad)
                .testTag("settings_folders_screen"),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 10.dp, bottom = navBottom + 28.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            item {
                ConnectedGroupItem(
                    title = "Encrypt backups",
                    subtitle = encSubtitle,
                    position = ConnectedGroupPosition.TOP,
                    enabled = false,
                    showChevron = false,
                    trailing = {
                        RevBackupSwitch(checked = true, onCheckedChange = null, enabled = false)
                    },
                    onClick = null
                )
            }
            item {
                ConnectedGroupItem(
                    title = "Compression level",
                    subtitle = folderCompressionLabel,
                    position = ConnectedGroupPosition.MIDDLE,
                    onClick = { showCompressionDialog = true },
                    modifier = Modifier.testTag("folders_settings_compression")
                )
            }
            item {
                ConnectedGroupItem(
                    title = "Skip thumbnails & temp cache",
                    subtitle = "Exclude .thumbnails, cache, and temp files for faster runs",
                    position = ConnectedGroupPosition.MIDDLE,
                    toggleChecked = noCache,
                    onToggleChange = { noCache = it; persist() }
                )
            }
            item {
                ConnectedGroupItem(
                    title = "Include hidden files",
                    subtitle = "Back up files and folders starting with '.' (e.g. .nomedia)",
                    position = ConnectedGroupPosition.MIDDLE,
                    toggleChecked = hidden,
                    onToggleChange = { hidden = it; persist() }
                )
            }
            item {
                ConnectedGroupItem(
                    title = "Preserve file timestamps",
                    subtitle = "Keep original modified dates on photos and documents",
                    position = ConnectedGroupPosition.BOTTOM,
                    toggleChecked = keepTs,
                    onToggleChange = { keepTs = it; persist() }
                )
            }
        }
    }

    if (showCompressionDialog) {
        CompressionLevelDialog(
            currentKey = config.folderCompression,
            onSelect = { normalized ->
                onUpdateConfig { it.copy(folderCompression = normalized) }
                showCompressionDialog = false
            },
            onDismiss = { showCompressionDialog = false }
        )
    }
}
