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
fun AppBackupSettingsScreen(
    overview: EnvironmentOverview,
    config: AppEngineConfig,
    presets: List<BackupPreset>,
    showSystemApps: Boolean = false,
    showAlphabetFastScroller: Boolean = false,
    leftSwipeActions: List<AppSwipeAction> = emptyList(),
    rightSwipeActions: List<AppSwipeAction> = emptyList(),
    onSetShowSystemApps: (Boolean) -> Unit = {},
    onSetShowAlphabetFastScroller: (Boolean) -> Unit = {},
    onOpenSwipeActions: () -> Unit = {},
    onOpenManageLabels: () -> Unit = {},
    onOpenCustomConfigs: () -> Unit = {},
    onOpenBlacklist: () -> Unit = {},
    onOpenMultipleBackups: () -> Unit = {},
    onOpenEncryption: () -> Unit = {},
    onOpenRestoreSpecialData: () -> Unit = {},
    onOpenSizeLimits: () -> Unit = {},
    onUpdateConfig: ((AppEngineConfig) -> AppEngineConfig) -> Unit,
    onSavePreset: (String, List<String>) -> Unit = { _, _ -> },
    onDeletePreset: (String) -> Unit = {},
    onSaveProfile: (BackupConfigProfile) -> Unit = {},
    onDeleteProfile: (String) -> Unit = {},
    onBack: () -> Unit
) {
    BackHandler(onBack = onBack)
    val cs = MaterialTheme.colorScheme
    val vault = LocalVaultColors.current
    val navBottom = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()

    var showCompressionDialog by remember { mutableStateOf(false) }
    var showRuntimePermsDialog by remember { mutableStateOf(false) }
    var showSsaidNoteDialog by remember { mutableStateOf(false) }

    val swipeSummary = remember(leftSwipeActions, rightSwipeActions) {
        val r = rightSwipeActions.filter { it != AppSwipeAction.NONE }.joinToString(" / ") { it.label }.ifBlank { "None" }
        val l = leftSwipeActions.filter { it != AppSwipeAction.NONE }.joinToString(" / ") { it.label }.ifBlank { "None" }
        "Right: $r · Left: $l"
    }

    val multiStrategySummary = when (config.multipleBackupStrategy) {
        MultipleBackupStrategy.SINGLE -> "Single backup"
        MultipleBackupStrategy.DATED -> "New backup each time (max ${config.autoBackupKeep})"
        MultipleBackupStrategy.CONDITIONAL_APK -> "Conditional · APK changes (max ${config.autoBackupKeep})"
        MultipleBackupStrategy.CONDITIONAL_DATA -> "Conditional · Data changes (max ${config.autoBackupKeep})"
        MultipleBackupStrategy.CONDITIONAL_APK_OR_DATA -> "Conditional · APK or Data (max ${config.autoBackupKeep})"
    }

    val encryptionSummary = if (config.encryptionPasswordStrategy.equals("advanced", ignoreCase = true)) {
        "Encrypted by default · Advanced (user password)"
    } else {
        "Encrypted by default · Standard (portable AES-256-GCM)"
    }

    val compressionLabel = CompressionCodec.fromApiKey(config.compression).summaryLabel

    val runtimePermsLabel = when (config.runtimePermissionsRestoreMode.lowercase()) {
        "all" -> "Restore all permissions supported by the app"
        "none" -> "Don't restore permissions"
        else -> "Restore backed up permission choices"
    }

    val sizeLimitsSummary = remember(config) {
        val lim = config.perPartSizeLimits
        val parts = buildList {
            if (lim.dataMb > 0) add("Data ${lim.dataMb} MB")
            if (lim.externalMb > 0) add("Ext ${lim.externalMb} MB")
            if (lim.obbMb > 0) add("OBB ${lim.obbMb} MB")
            if (lim.mediaMb > 0) add("Media ${lim.mediaMb} MB")
        }
        if (parts.isEmpty()) "No limit" else parts.joinToString(" · ")
    }

    Scaffold(
        containerColor = cs.background,
        topBar = {
            SubScreenTopBar(
                title = "App backups",
                onBack = onBack
            )
        }
    ) { pad ->
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(pad)
                .testTag("settings_apps_screen"),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = navBottom + 28.dp),
            verticalArrangement = Arrangement.spacedBy(18.dp)
        ) {
            // 1. General
            item {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    SettingsSubSectionTitle("General")
                    ConnectedGroupItem(
                        title = "Show System Apps",
                        subtitle = "Include pre-installed system apps in the Apps list",
                        position = ConnectedGroupPosition.TOP,
                        toggleChecked = showSystemApps,
                        onToggleChange = onSetShowSystemApps,
                        modifier = Modifier.testTag("switch_show_system_apps")
                    )
                    ConnectedGroupItem(
                        title = "Show alphabet fast scroller",
                        subtitle = "Display A–Z index bar on the side of the Apps list",
                        position = ConnectedGroupPosition.MIDDLE,
                        toggleChecked = showAlphabetFastScroller,
                        onToggleChange = onSetShowAlphabetFastScroller,
                        modifier = Modifier.testTag("switch_show_alphabet_scroller")
                    )
                    ConnectedGroupItem(
                        title = "Swipe actions",
                        subtitle = swipeSummary,
                        position = ConnectedGroupPosition.MIDDLE,
                        onClick = onOpenSwipeActions,
                        modifier = Modifier.testTag("apps_settings_swipe_actions")
                    )
                    ConnectedGroupItem(
                        title = "Manage app labels",
                        subtitle = "Create and edit custom labels",
                        position = ConnectedGroupPosition.MIDDLE,
                        onClick = onOpenManageLabels,
                        modifier = Modifier.testTag("apps_settings_manage_labels")
                    )
                    ConnectedGroupItem(
                        title = "Custom configurations",
                        subtitle = if (config.appLabelConfigs.isNotEmpty()) "${config.appLabelConfigs.size} rule(s) · App-specific backup and restore rules" else "App-specific backup and restore rules",
                        position = ConnectedGroupPosition.MIDDLE,
                        onClick = onOpenCustomConfigs,
                        modifier = Modifier.testTag("apps_settings_custom_configs")
                    )
                    ConnectedGroupItem(
                        title = "Blacklist",
                        subtitle = if (config.excludedPackages.isNotEmpty()) "${config.excludedPackages.size} app(s) excluded · Hide apps or skip in batch" else "Hide apps or back up APKs only",
                        position = ConnectedGroupPosition.BOTTOM,
                        onClick = onOpenBlacklist,
                        modifier = Modifier.testTag("apps_settings_blacklist")
                    )
                }
            }

            // 2. Multiple backups
            item {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    SettingsSubSectionTitle("Multiple backups")
                    ConnectedGroupItem(
                        title = "Multiple backups strategy",
                        subtitle = multiStrategySummary,
                        position = ConnectedGroupPosition.SINGLE,
                        onClick = onOpenMultipleBackups,
                        modifier = Modifier.testTag("apps_settings_multiple_backups")
                    )
                }
            }

            // 3. Encryption & compression
            item {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    SettingsSubSectionTitle("Encryption & compression")
                    ConnectedGroupItem(
                        title = "Encrypt app data backups",
                        subtitle = encryptionSummary,
                        position = ConnectedGroupPosition.TOP,
                        enabled = false,
                        showChevron = false,
                        trailing = {
                            RevBackupSwitch(checked = true, onCheckedChange = null, enabled = false)
                        },
                        onClick = null,
                        modifier = Modifier.testTag("apps_settings_encrypt")
                    )
                    ConnectedGroupItem(
                        title = "Compression level",
                        subtitle = compressionLabel,
                        position = ConnectedGroupPosition.BOTTOM,
                        onClick = { showCompressionDialog = true },
                        modifier = Modifier.testTag("apps_settings_compression")
                    )
                }
            }

            // 4. APK
            item {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    SettingsSubSectionTitle("APK")
                    ConnectedGroupItem(
                        title = "Always use Play Store as installer",
                        subtitle = if (overview.isRooted) "Installs via Play Store UID when installed (falls back safely if missing)"
                        else "Root access needed",
                        position = ConnectedGroupPosition.TOP,
                        enabled = overview.isRooted,
                        toggleChecked = config.forcePlayStoreInstaller,
                        onToggleChange = { v ->
                            onUpdateConfig {
                                it.copy(forcePlayStoreInstaller = v, spoofInstallerDefault = v)
                            }
                        }
                    )
                    ConnectedGroupItem(
                        title = "APK downgrades in batch restores",
                        subtitle = "Allow installing older app versions during batch restore",
                        position = ConnectedGroupPosition.MIDDLE,
                        toggleChecked = config.allowBatchApkDowngrades,
                        onToggleChange = { v -> onUpdateConfig { it.copy(allowBatchApkDowngrades = v) } }
                    )
                    ConnectedGroupItem(
                        title = "In-place app downgrades",
                        subtitle = if (overview.isRooted) "Downgrade installed apps without uninstalling first"
                        else "Root access needed",
                        position = ConnectedGroupPosition.BOTTOM,
                        enabled = overview.isRooted,
                        toggleChecked = config.inPlaceApkDowngrades,
                        onToggleChange = { v -> onUpdateConfig { it.copy(inPlaceApkDowngrades = v) } }
                    )
                }
            }

            // 5. App data
            item {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    SettingsSubSectionTitle("App data")
                    ConnectedGroupItem(
                        title = "Restore runtime permissions",
                        subtitle = if (overview.isPrivileged) runtimePermsLabel else "Root or Shizuku needed",
                        position = ConnectedGroupPosition.TOP,
                        enabled = overview.isPrivileged,
                        onClick = if (overview.isPrivileged) ({ showRuntimePermsDialog = true }) else null,
                        modifier = Modifier.testTag("apps_settings_runtime_perms")
                    )
                    ConnectedGroupItem(
                        title = "Restore special data",
                        subtitle = if (!overview.isPrivileged) {
                            "Root or Shizuku needed"
                        } else if (config.restoreSpecialDataDefault) {
                            "Enabled · Notification channels, AppOps, battery & more"
                        } else {
                            "Disabled"
                        },
                        position = ConnectedGroupPosition.MIDDLE,
                        enabled = overview.isPrivileged,
                        onClick = if (overview.isPrivileged) onOpenRestoreSpecialData else null,
                        modifier = Modifier.testTag("apps_settings_special_data")
                    )
                    ConnectedGroupItem(
                        title = "Restore app SSAIDs",
                        subtitle = if (overview.isRooted) "Preserve per-app Android ID across ROM/factory resets"
                        else "Root access needed",
                        position = ConnectedGroupPosition.MIDDLE,
                        enabled = overview.isRooted,
                        toggleChecked = config.includeSsaidDefault,
                        onToggleChange = { v ->
                            onUpdateConfig { it.copy(includeSsaidDefault = v) }
                            if (v) showSsaidNoteDialog = true
                        },
                        modifier = Modifier.testTag("switch_restore_ssaid")
                    )
                    ConnectedGroupItem(
                        title = "App data backup size limits",
                        subtitle = sizeLimitsSummary,
                        position = ConnectedGroupPosition.MIDDLE,
                        onClick = onOpenSizeLimits,
                        modifier = Modifier.testTag("apps_settings_size_limits")
                    )
                    ConnectedGroupItem(
                        title = "Backup app cache",
                        subtitle = if (!overview.isRooted) {
                            "Root access needed"
                        } else if (config.includeCache) {
                            "Cache folders included in app data backups"
                        } else {
                            "Cache folders skipped for faster, smaller backups"
                        },
                        position = ConnectedGroupPosition.BOTTOM,
                        enabled = overview.isRooted,
                        toggleChecked = config.includeCache,
                        onToggleChange = { includeCache -> onUpdateConfig { it.copy(includeCache = includeCache) } }
                    )
                }
            }

        }
    }

    // 2-option Compression level dialog (No compression / Fastest (Default))
    if (showCompressionDialog) {
        CompressionLevelDialog(
            currentKey = config.compression,
            onSelect = { normalized ->
                onUpdateConfig { it.copy(compression = normalized) }
                showCompressionDialog = false
            },
            onDismiss = { showCompressionDialog = false }
        )
    }

    // Restore runtime permissions 3-radio dialog
    if (showRuntimePermsDialog) {
        var selectedMode by remember(config.runtimePermissionsRestoreMode) {
            mutableStateOf(config.runtimePermissionsRestoreMode)
        }
        val options = listOf(
            "backed_up" to "Restore backed up permission choices",
            "all" to "Restore all permissions supported by the app",
            "none" to "Don't restore permissions"
        )
        val isM3Expressive = LocalIsM3Expressive.current
        AlertDialog(
            onDismissRequest = { showRuntimePermsDialog = false },
            shape = RoundedCornerShape(28.dp),
            containerColor = if (isM3Expressive) cs.surfaceContainerHigh else AlertDialogDefaults.containerColor,
            title = {
                Text(
                    "Restore runtime permissions",
                    style = if (isM3Expressive) MaterialTheme.emphasizedTypography.titleLarge else MaterialTheme.typography.headlineSmall
                )
            },
            text = {
                Column(
                    modifier = Modifier.selectableGroup(),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    options.forEach { (key, title) ->
                        val active = selectedMode.equals(key, ignoreCase = true)
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(12.dp))
                                .selectable(
                                    selected = active,
                                    onClick = { selectedMode = key },
                                    role = Role.RadioButton
                                )
                                .padding(horizontal = 6.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            RadioButton(selected = active, onClick = null)
                            Text(title, style = MaterialTheme.typography.bodyLarge)
                        }
                    }
                }
            },
            dismissButton = { TextButton(onClick = { showRuntimePermsDialog = false }) { Text("Cancel") } },
            confirmButton = {
                TextButton(
                    onClick = {
                        onUpdateConfig { it.copy(runtimePermissionsRestoreMode = selectedMode) }
                        showRuntimePermsDialog = false
                    }
                ) { Text("OK", fontWeight = FontWeight.Medium) }
            }
        )
    }

    // SSAID Note dialog
    if (showSsaidNoteDialog) {
        val isM3Expressive = LocalIsM3Expressive.current
        AlertDialog(
            onDismissRequest = { showSsaidNoteDialog = false },
            shape = RoundedCornerShape(28.dp),
            containerColor = if (isM3Expressive) cs.surfaceContainerHigh else AlertDialogDefaults.containerColor,
            title = {
                Text(
                    "Note",
                    style = if (isM3Expressive) MaterialTheme.emphasizedTypography.titleLarge else MaterialTheme.typography.headlineSmall
                )
            },
            text = {
                Text(
                    "Apps can still detect a device change, factory reset or change of ROMs by many other ways. Proper data restore for such apps is not guaranteed.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = cs.onSurfaceVariant
                )
            },
            confirmButton = {
                TextButton(onClick = { showSsaidNoteDialog = false }) {
                    Text("OK", fontWeight = FontWeight.Medium)
                }
            }
        )
    }
}

@Composable
internal fun CompressionLevelDialog(
    currentKey: String,
    onSelect: (String) -> Unit,
    onDismiss: () -> Unit
) {
    var picked by remember(currentKey) { mutableStateOf(CompressionCodec.normalizeKey(currentKey)) }
    val isM3Expressive = LocalIsM3Expressive.current
    val cs = MaterialTheme.colorScheme
    AlertDialog(
        onDismissRequest = onDismiss,
        shape = RoundedCornerShape(28.dp),
        containerColor = if (isM3Expressive) cs.surfaceContainerHigh else AlertDialogDefaults.containerColor,
        title = {
            Text(
                "Compression level",
                style = if (isM3Expressive) MaterialTheme.emphasizedTypography.titleLarge else MaterialTheme.typography.headlineSmall
            )
        },
        text = {
            Column(
                modifier = Modifier.selectableGroup(),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                CompressionCodec.selectableLevels.forEach { codec ->
                    val selected = picked.equals(codec.apiKey, ignoreCase = true)
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .defaultMinSize(minHeight = 48.dp)
                            .clip(RoundedCornerShape(12.dp))
                            .selectable(
                                selected = selected,
                                onClick = { picked = codec.apiKey },
                                role = Role.RadioButton
                            )
                            .padding(horizontal = 6.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        RadioButton(selected = selected, onClick = null)
                        Text(codec.dialogLabel, style = MaterialTheme.typography.bodyLarge)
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
internal fun SettingsSubSectionTitle(title: String) {
    Text(
        text = title,
        style = MaterialTheme.typography.titleSmall,
        color = MaterialTheme.colorScheme.primary,
        modifier = Modifier.padding(start = 6.dp, bottom = 4.dp)
    )
}

@Composable
fun EncryptionSettingsScreen(
    @Suppress("UNUSED_PARAMETER") isRooted: Boolean,
    config: AppEngineConfig,
    globalPassSet: Boolean,
    onUpdateConfig: ((AppEngineConfig) -> AppEngineConfig) -> Unit,
    @Suppress("UNUSED_PARAMETER") onSetGlobalPassphrase: (String) -> Unit,
    @Suppress("UNUSED_PARAMETER") onGenerateKeypair: () -> Unit,
    onOpenKeyring: () -> Unit = {},
    onBack: () -> Unit
) {
    BackHandler(onBack = onBack)
    val cs = MaterialTheme.colorScheme
    val vault = LocalVaultColors.current
    val navBottom = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()

    val isAdvanced = config.encryptionPasswordStrategy.equals("advanced", ignoreCase = true) && globalPassSet

    // Advanced mode is only valid once a user password exists; otherwise fall back to Standard.
    androidx.compose.runtime.LaunchedEffect(globalPassSet, config.encryptionPasswordStrategy) {
        if (!globalPassSet && config.encryptionPasswordStrategy.equals("advanced", ignoreCase = true)) {
            onUpdateConfig { it.copy(encryptionPasswordStrategy = "standard", encryptDataDefault = true) }
        }
    }

    Scaffold(
        containerColor = cs.background,
        topBar = {
            SubScreenTopBar(
                title = "Encryption password strategy",
                onBack = onBack
            )
        }
    ) { pad ->
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(pad)
                .testTag("settings_encryption_screen"),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 10.dp, bottom = navBottom + 28.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            // 1. Standard strategy card
            item {
                StrategyRadioCard(
                    title = "Standard",
                    description = "All backups (App data, Messages, Call logs, and Folders) are encrypted automatically with Argon2id + AES-256-GCM using RevBackup's portable standard key, so backups remain restorable after a factory reset or on a new phone.\n\nThe Standard key is common to all users, not unique — use Advanced for a private password.",
                    selected = !isAdvanced,
                    onClick = {
                        onUpdateConfig {
                            it.copy(
                                encryptionPasswordStrategy = "standard",
                                encryptDataDefault = true
                            )
                        }
                    }
                )
            }

            // 2. Advanced strategy card with Set user password button inside
            item {
                StrategyRadioCard(
                    title = "Advanced",
                    description = "Encrypt backups using your own custom user password. You will need your password to decrypt and restore backups after a factory reset or on another device. If you lose your password, those backups cannot be decrypted or restored.",
                    selected = isAdvanced,
                    onClick = {
                        if (globalPassSet) {
                            onUpdateConfig {
                                it.copy(
                                    encryptionPasswordStrategy = "advanced",
                                    encryptDataDefault = true
                                )
                            }
                        } else {
                            // No password yet: ask for one first. Advanced is enabled only after saving it.
                            onOpenKeyring()
                        }
                    },
                    extraContent = {
                        Spacer(Modifier.height(14.dp))
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(start = 12.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            StatusPill(
                                text = if (globalPassSet) "Active password set" else "No active password",
                                color = if (globalPassSet) vault.onVerifiedContainer else cs.onSurfaceVariant,
                                containerColor = if (globalPassSet) vault.verifiedContainer else cs.surfaceContainerHighest
                            )
                            FilledTonalButton(
                                onClick = { onOpenKeyring() },
                                shape = CircleShape,
                                modifier = Modifier
                                    .defaultMinSize(minHeight = 48.dp)
                                    .testTag("set_user_password_button")
                            ) {
                                Text(
                                    text = "Set user password",
                                    style = MaterialTheme.typography.labelLarge
                                )
                            }
                        }
                    }
                )
            }
        }
    }
}

@Composable
private fun StrategyRadioCard(
    title: String,
    description: String,
    selected: Boolean,
    onClick: () -> Unit,
    extraContent: (@Composable ColumnScope.() -> Unit)? = null
) {
    val cs = MaterialTheme.colorScheme
    Surface(
        shape = RoundedCornerShape(20.dp),
        color = if (selected) cs.primaryContainer.copy(alpha = 0.25f) else cs.surfaceContainerLow,
        border = BorderStroke(
            width = if (selected) 1.6.dp else 1.dp,
            color = if (selected) cs.primary else cs.outlineVariant.copy(alpha = 0.45f)
        ),
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(20.dp))
            .selectable(
                selected = selected,
                onClick = onClick,
                role = Role.RadioButton
            )
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                RadioButton(
                    selected = selected,
                    onClick = null,
                    colors = RadioButtonDefaults.colors(selectedColor = cs.primary)
                )
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = cs.onSurface
                )
            }
            Text(
                text = description,
                style = MaterialTheme.typography.bodyMedium,
                color = cs.onSurfaceVariant,
                modifier = Modifier.padding(start = 12.dp, top = 4.dp)
            )
            if (extraContent != null) {
                extraContent()
            }
        }
    }
}

