package com.revbackup.app.ui.screens

import com.revbackup.app.RevFeatureFlags
import com.revbackup.app.updater.AppReleaseInfo
import com.revbackup.app.updater.AppUpdateManager
import com.revbackup.app.updater.AppUpdateUiState
import android.content.Intent
import java.io.File
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.OpenInNew
import androidx.compose.material.icons.automirrored.rounded.ReceiptLong
import androidx.compose.material.icons.automirrored.rounded.Send
import androidx.compose.material.icons.automirrored.rounded.VolumeUp
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.revbackup.core.api.RevFormatters
import com.revbackup.core.model.*
import com.revbackup.app.data.preferences.UiPreferences
import com.revbackup.app.ui.components.*
import androidx.compose.animation.core.animateDpAsState
import com.revbackup.app.ui.theme.AppThemeStyle
import com.revbackup.app.ui.theme.LocalIsM3Expressive
import com.revbackup.app.ui.theme.LocalRevMotionScheme
import com.revbackup.app.ui.theme.LocalVaultColors
import com.revbackup.app.ui.theme.MonoFontFamily
import com.revbackup.app.ui.theme.ThemePreference
import com.revbackup.app.ui.theme.emphasizedTypography
import com.revbackup.app.ui.theme.pressBounce
import com.revbackup.app.ui.theme.rememberRevHaptics


/**
 * Clean, responsive Material 3 Expressive Settings screen with 5 visual themes,
 * AMOLED black toggle, dedicated per-category backup settings, and direct Telegram contact.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(
    overview: EnvironmentOverview,
    config: AppEngineConfig,
    auditLogs: List<AuditLogEntry> = emptyList(),
    globalPassSet: Boolean = false,
    configExports: List<ConfigExportEntry>,
    uiPreferences: UiPreferences,
    showBackButton: Boolean = false,
    onBack: () -> Unit = {},
    onOpenStoragePicker: () -> Unit = {},
    healthReport: BackupHealthReport? = null,
    isScanningHealth: Boolean = false,
    backedUpAppsCount: Int = 0,
    mountsCount: Int = 0,
    shizukuStatus: ShizukuStatus = ShizukuStatus(),
    onRunHealthScan: () -> Unit = {},
    onClearHealthReport: () -> Unit = {},
    onVerifyAllBackups: () -> Unit = {},
    onOpenDeviceBt: () -> Unit = {},
    onOpenAdbTree: () -> Unit = {},
    onOpenUnbackedApps: () -> Unit = {},
    onOpenCloud: () -> Unit = {},
    onRequestShizuku: () -> Unit = {},
    onSetPreferredAccessMode: (String) -> Unit = {},
    onOpenActivityLog: () -> Unit = {},
    onOpenSysMount: () -> Unit = {},
    onOpenAppsSettings: () -> Unit = {},
    onOpenMessagesSettings: () -> Unit = {},
    onOpenCallLogsSettings: () -> Unit = {},
    onOpenFolderSettings: () -> Unit = {},
    onOpenEncryptionSettings: () -> Unit = {},
    onOpenManageSpace: () -> Unit = {},
    onOpenHealthCheck: () -> Unit = {},
    onOpenAdvancedSettings: () -> Unit = {},
    onOpenUpdatesAbout: () -> Unit = {},
    onOpenMessagesBackup: () -> Unit = {},
    onOpenFoldersBackup: () -> Unit = {},
    onOpenTelegramCloud: () -> Unit = {},
    onUpdateConfig: ((AppEngineConfig) -> AppEngineConfig) -> Unit,
    onSetGlobalPassphrase: (String) -> Unit = {},
    onGenerateKeypair: () -> Unit,
    onExportConfig: (String) -> Unit,
    onImportConfig: (String, String) -> Unit,
    onRunMaintenance: (String) -> Unit,
    onResetEngineData: (Boolean, Boolean) -> Unit = { _, _ -> },
    onSetTheme: (ThemePreference) -> Unit,
    onSetThemeStyle: (AppThemeStyle) -> Unit = {},
    onSetDynamicColor: (Boolean) -> Unit,
    onSetAmoledBlack: (Boolean) -> Unit = {},
    onSetNotificationSounds: (Boolean) -> Unit = {},
    onSaveBackupPreset: (String, List<String>) -> Unit = { _, _ -> },
    onDeleteBackupPreset: (String) -> Unit = {},
    onSaveBackupConfigProfile: (BackupConfigProfile) -> Unit = {},
    onDeleteBackupConfigProfile: (String) -> Unit = {},
    onUpdateMessagesSettings: (Boolean, Boolean, Boolean, Int, Boolean) -> Unit = { _, _, _, _, _ -> },
    onUpdateCallLogsSettings: (Int, Boolean, Boolean) -> Unit = { _, _, _ -> },
    onUpdateFolderSettings: (Boolean, Boolean, Boolean, Boolean) -> Unit = { _, _, _, _ -> },
    onDismissSusfsHint: () -> Unit = {},
    onRestartApp: () -> Unit = {},
    onOpenSwipeActions: () -> Unit = {},
    onOpenAppLabelConfigs: () -> Unit = {},
    onOpenMultipleBackups: () -> Unit = {},
    onOpenBackupSizeLimits: () -> Unit = {},
    onOpenSpecialDataCatalog: () -> Unit = {},
    onOpenEncryptionKeyring: () -> Unit = {},
    onOpenLabsTools: () -> Unit = {},
    onSetReduceMotion: (Boolean) -> Unit = {},
    appUpdateState: AppUpdateUiState = AppUpdateUiState.Idle,
    onCheckAppUpdate: () -> Unit = {},
    onDownloadAppUpdate: (AppReleaseInfo) -> Unit = {},
    onCancelAppUpdateDownload: () -> Unit = {},
    onInstallDownloadedUpdate: (File) -> Unit = {}
) {
    val context = LocalContext.current
    val vault = LocalVaultColors.current
    val isExpressive = LocalIsM3Expressive.current
    val groupGap = if (isExpressive) 2.dp else 5.dp
    val systemDark = isSystemInDarkTheme()
    val previewDark = when (uiPreferences.theme) {
        ThemePreference.DARK -> true
        ThemePreference.LIGHT -> false
        ThemePreference.SYSTEM -> systemDark
    }

    val haptics = rememberRevHaptics()
    var showThemeModeDialog by remember { mutableStateOf(false) }
    var showColorThemeSheet by remember { mutableStateOf(false) }
    var showAccessModeDialog by remember { mutableStateOf(false) }
    var showConfigPortabilityDialog by remember { mutableStateOf(false) }
    var showAppUpdateDialog by remember { mutableStateOf(false) }

    val themeModeLabel = when (uiPreferences.theme) {
        ThemePreference.SYSTEM -> "System default"
        ThemePreference.DARK -> "Dark"
        ThemePreference.LIGHT -> "Light"
    }
    val encryptionSummary = if (config.encryptionPasswordStrategy.equals("advanced", ignoreCase = true)) {
        "Advanced"
    } else {
        "Standard"
    }
    val navBottom = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .testTag("settings_screen_list"),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = navBottom + 24.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        // Header
        item {
            Row(
                modifier = Modifier.padding(vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                if (showBackButton) {
                    IconButton(
                        onClick = onBack,
                        modifier = Modifier
                            .minimumInteractiveComponentSize()
                            .testTag("subscreen_back_button")
                    ) {
                        Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "Back")
                    }
                }
                Text(
                    text = "Settings",
                    style = if (isExpressive) MaterialTheme.emphasizedTypography.headlineMedium else MaterialTheme.typography.titleLarge,
                    color = MaterialTheme.colorScheme.onSurface
                )
            }
        }

        // 1. Appearance (Color theme card + tactile motion/theme controls)
        item {
            val activeStyle = uiPreferences.themeStyle
            val curP1 = if (uiPreferences.dynamicColor) MaterialTheme.colorScheme.primary else if (previewDark) activeStyle.previewPrimaryDark else activeStyle.previewPrimaryLight
            val curP2 = if (uiPreferences.dynamicColor) MaterialTheme.colorScheme.secondary else if (previewDark) activeStyle.previewSecondaryDark else activeStyle.previewSecondaryLight
            val curP3 = if (uiPreferences.dynamicColor) MaterialTheme.colorScheme.tertiary else if (previewDark) activeStyle.previewTertiaryDark else activeStyle.previewTertiaryLight
            val curSurface = if (uiPreferences.dynamicColor) MaterialTheme.colorScheme.surfaceContainerHigh else if (previewDark) activeStyle.previewSurfaceDark else activeStyle.previewSurfaceLight

            Column(verticalArrangement = Arrangement.spacedBy(groupGap)) {
                SettingsGroupHeader("Appearance")

                ConnectedGroupItem(
                    title = "Color theme",
                    subtitle = if (uiPreferences.dynamicColor) "Dynamic colors" else activeStyle.displayName,
                    icon = Icons.Rounded.Palette,
                    iconBg = MaterialTheme.colorScheme.primaryContainer,
                    iconTint = MaterialTheme.colorScheme.onPrimaryContainer,
                    position = ConnectedGroupPosition.TOP,
                    trailing = {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Box(
                                modifier = Modifier
                                    .clip(RoundedCornerShape(10.dp))
                                    .background(curSurface)
                                    .padding(horizontal = 8.dp, vertical = 6.dp)
                            ) {
                                Row(
                                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Box(Modifier.size(10.dp).clip(CircleShape).background(curP1))
                                    Box(Modifier.size(8.dp).clip(CircleShape).background(curP2))
                                    Box(Modifier.size(8.dp).clip(CircleShape).background(curP3))
                                }
                            }
                            Icon(
                                imageVector = Icons.Rounded.ChevronRight,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.65f),
                                modifier = Modifier.size(20.dp)
                            )
                        }
                    },
                    onClick = { showColorThemeSheet = true },
                    modifier = Modifier.testTag("settings_color_theme")
                )
                ConnectedGroupItem(
                    title = "App theme",
                    subtitle = themeModeLabel,
                    icon = Icons.Rounded.BrightnessMedium,
                    iconBg = MaterialTheme.colorScheme.secondaryContainer,
                    iconTint = MaterialTheme.colorScheme.onSecondaryContainer,
                    position = ConnectedGroupPosition.MIDDLE,
                    onClick = { showThemeModeDialog = true },
                    modifier = Modifier.testTag("settings_app_theme")
                )
                ConnectedGroupItem(
                    title = "Dynamic colors",
                    subtitle = "System theme colors",
                    icon = Icons.Rounded.ColorLens,
                    iconBg = MaterialTheme.colorScheme.tertiaryContainer,
                    iconTint = MaterialTheme.colorScheme.onTertiaryContainer,
                    position = ConnectedGroupPosition.MIDDLE,
                    toggleChecked = uiPreferences.dynamicColor,
                    onToggleChange = onSetDynamicColor,
                    modifier = Modifier.testTag("settings_dynamic_colors_switch")
                )
                ConnectedGroupItem(
                    title = "AMOLED black backgrounds",
                    subtitle = "Pure black in dark theme",
                    icon = Icons.Rounded.DarkMode,
                    iconBg = MaterialTheme.colorScheme.surfaceContainerHighest,
                    iconTint = MaterialTheme.colorScheme.onSurface,
                    position = ConnectedGroupPosition.BOTTOM,
                    toggleChecked = uiPreferences.amoledBlack,
                    onToggleChange = onSetAmoledBlack,
                    modifier = Modifier.testTag("settings_amoled_switch")
                )
            }
        }

        // 2. Access & privileges
        item {
            val activeModeLabel = when {
                overview.isRooted -> "Root"
                shizukuStatus.running && shizukuStatus.permissionGranted -> "Shizuku"
                else -> "Local"
            }
            val preferredLabel = when (uiPreferences.preferredAccessMode.lowercase()) {
                "root" -> "Root"
                "shizuku" -> "Shizuku"
                "local" -> "Local"
                else -> "Auto"
            }
            Column(verticalArrangement = Arrangement.spacedBy(groupGap)) {
                SettingsGroupHeader("Access & privileges")

                ConnectedGroupItem(
                    title = "Operation mode",
                    subtitle = "$preferredLabel · $activeModeLabel",
                    icon = Icons.Rounded.AdminPanelSettings,
                    iconBg = if (overview.isRooted) vault.verifiedContainer else MaterialTheme.colorScheme.primaryContainer,
                    iconTint = if (overview.isRooted) vault.onVerifiedContainer else MaterialTheme.colorScheme.onPrimaryContainer,
                    position = ConnectedGroupPosition.SINGLE,
                    trailing = {
                        StatusPill(
                            text = activeModeLabel,
                            color = if (overview.isRooted) vault.onVerifiedContainer else MaterialTheme.colorScheme.onPrimaryContainer,
                            containerColor = if (overview.isRooted) vault.verifiedContainer else MaterialTheme.colorScheme.primaryContainer
                        )
                    },
                    onClick = { showAccessModeDialog = true },
                    modifier = Modifier.testTag("settings_access_mode")
                )
            }
        }

        // 3. Backup content
        item {
            Column(verticalArrangement = Arrangement.spacedBy(groupGap)) {
                SettingsGroupHeader("Backup content")

                ConnectedGroupItem(
                    title = "App backups",
                    subtitle = "Labels, configs, backup rules, restore options",
                    icon = Icons.Rounded.Apps,
                    iconBg = MaterialTheme.colorScheme.primaryContainer,
                    iconTint = MaterialTheme.colorScheme.onPrimaryContainer,
                    position = ConnectedGroupPosition.TOP,
                    onClick = onOpenAppsSettings,
                    modifier = Modifier.testTag("settings_app_backups")
                )
                ConnectedGroupItem(
                    title = "Messages backups",
                    subtitle = "MMS, backup limits, encryption",
                    icon = Icons.Rounded.ChatBubbleOutline,
                    iconBg = vault.verifiedContainer,
                    iconTint = vault.onVerifiedContainer,
                    position = ConnectedGroupPosition.MIDDLE,
                    onClick = onOpenMessagesSettings,
                    modifier = Modifier.testTag("settings_messages_backups")
                )
                ConnectedGroupItem(
                    title = "Call logs backups",
                    subtitle = "Backup limits, encryption",
                    icon = Icons.Rounded.Call,
                    iconBg = vault.warningContainer,
                    iconTint = vault.onWarningContainer,
                    position = ConnectedGroupPosition.MIDDLE,
                    onClick = onOpenCallLogsSettings,
                    modifier = Modifier.testTag("settings_call_logs_backups")
                )
                ConnectedGroupItem(
                    title = "Folder backups",
                    subtitle = "Encryption, compression",
                    icon = Icons.Rounded.FolderOpen,
                    iconBg = MaterialTheme.colorScheme.tertiaryContainer,
                    iconTint = MaterialTheme.colorScheme.onTertiaryContainer,
                    position = ConnectedGroupPosition.BOTTOM,
                    onClick = onOpenFolderSettings,
                    modifier = Modifier.testTag("settings_folder_backups")
                )
            }
        }

        // 4. Storage and security
        item {
            Column(verticalArrangement = Arrangement.spacedBy(groupGap)) {
                SettingsGroupHeader("Storage and security")

                val effectiveBackupDir = config.backupsDir.ifBlank { overview.backupsDirectory.ifBlank { "/sdcard/RevBackup" } }
                val storageKindLabel = when {
                    effectiveBackupDir.startsWith("/sdcard") || effectiveBackupDir.startsWith("/storage/emulated") -> "Internal storage"
                    effectiveBackupDir.startsWith("/storage/") -> "External storage"
                    else -> "Custom folder"
                }
                ConnectedGroupItem(
                    title = "Storage for your local backups",
                    subtitle = storageKindLabel,
                    icon = Icons.Rounded.Storage,
                    iconBg = vault.verifiedContainer,
                    iconTint = vault.onVerifiedContainer,
                    position = ConnectedGroupPosition.TOP,
                    onClick = onOpenStoragePicker,
                    modifier = Modifier.testTag("settings_storage_location")
                )
                ConnectedGroupItem(
                    title = "Encryption password strategy",
                    subtitle = encryptionSummary,
                    icon = Icons.Rounded.Lock,
                    iconBg = vault.warningContainer,
                    iconTint = vault.onWarningContainer,
                    position = ConnectedGroupPosition.MIDDLE,
                    onClick = onOpenEncryptionSettings,
                    modifier = Modifier.testTag("settings_encryption_strategy")
                )
                ConnectedGroupItem(
                    title = "Manage space",
                    subtitle = "Backup storage usage",
                    icon = Icons.Rounded.DonutLarge,
                    iconBg = MaterialTheme.colorScheme.secondaryContainer,
                    iconTint = MaterialTheme.colorScheme.onSecondaryContainer,
                    position = ConnectedGroupPosition.BOTTOM,
                    onClick = onOpenManageSpace,
                    modifier = Modifier.testTag("settings_manage_space")
                )
            }
        }

        // 5. Notifications
        item {
            Column(verticalArrangement = Arrangement.spacedBy(groupGap)) {
                SettingsGroupHeader("Notifications")

                ConnectedGroupItem(
                    title = "Manage notifications",
                    subtitle = "Notification channels",
                    icon = Icons.Rounded.NotificationsActive,
                    iconBg = vault.warningContainer,
                    iconTint = vault.onWarningContainer,
                    position = ConnectedGroupPosition.TOP,
                    onClick = {
                        runCatching {
                            val intent = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                                Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).apply {
                                    putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
                                }
                            } else {
                                Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
                                    data = Uri.fromParts("package", context.packageName, null)
                                }
                            }
                            context.startActivity(intent)
                        }
                    }
                )
                ConnectedGroupItem(
                    title = "Play notification sounds",
                    subtitle = "Task success and failure",
                    icon = Icons.AutoMirrored.Rounded.VolumeUp,
                    iconBg = vault.warningContainer,
                    iconTint = vault.onWarningContainer,
                    position = ConnectedGroupPosition.BOTTOM,
                    toggleChecked = uiPreferences.notificationSounds,
                    onToggleChange = onSetNotificationSounds,
                    modifier = Modifier.testTag("settings_notif_sounds_switch")
                )
            }
        }

        // 6. Tools
        item {
            val showAdvancedSettings = overview.isRooted || RevFeatureFlags.isCloudEnabled
            val healthCriticals = healthReport?.issues?.count { it.severity == HealthSeverity.CRITICAL } ?: 0
            val healthWarnings = healthReport?.issues?.count { it.severity == HealthSeverity.WARNING } ?: 0
            val healthIssuesTotal = healthCriticals + healthWarnings
            val healthSubtitle = when {
                healthReport == null -> "Verify backups and storage status"
                healthCriticals > 0 -> "$healthCriticals critical issue(s)"
                healthWarnings > 0 -> "$healthWarnings warning(s)"
                else -> "All backups healthy"
            }
            Column(verticalArrangement = Arrangement.spacedBy(groupGap)) {
                SettingsGroupHeader("Tools")

                ConnectedGroupItem(
                    title = "Backup health",
                    subtitle = healthSubtitle,
                    icon = Icons.Rounded.HealthAndSafety,
                    iconBg = MaterialTheme.colorScheme.primaryContainer,
                    iconTint = MaterialTheme.colorScheme.onPrimaryContainer,
                    position = ConnectedGroupPosition.TOP,
                    trailing = healthReport?.let {
                        {
                            StatusPill(
                                text = if (healthIssuesTotal == 0) "Healthy" else "$healthIssuesTotal issue${if (healthIssuesTotal == 1) "" else "s"}",
                                color = when {
                                    healthCriticals > 0 -> vault.onDangerContainer
                                    healthWarnings > 0 -> vault.onWarningContainer
                                    else -> vault.onVerifiedContainer
                                },
                                containerColor = when {
                                    healthCriticals > 0 -> vault.dangerContainer
                                    healthWarnings > 0 -> vault.warningContainer
                                    else -> vault.verifiedContainer
                                }
                            )
                        }
                    },
                    onClick = {
                        onRunHealthScan()
                        onOpenHealthCheck()
                    },
                    modifier = Modifier.testTag("settings_health_check")
                )
                ConnectedGroupItem(
                    title = "Settings backup",
                    subtitle = "Export and import preferences",
                    icon = Icons.Rounded.ImportExport,
                    iconBg = vault.verifiedContainer,
                    iconTint = vault.onVerifiedContainer,
                    position = ConnectedGroupPosition.MIDDLE,
                    onClick = { showConfigPortabilityDialog = true },
                    modifier = Modifier.testTag("settings_portability")
                )
                ConnectedGroupItem(
                    title = "RevLogger",
                    subtitle = "Logs for bug reports",
                    icon = Icons.AutoMirrored.Rounded.ReceiptLong,
                    iconBg = vault.dangerContainer,
                    iconTint = vault.onDangerContainer,
                    position = ConnectedGroupPosition.MIDDLE,
                    onClick = onOpenActivityLog,
                    modifier = Modifier.testTag("settings_revlogger")
                )
                ConnectedGroupItem(
                    title = "Rev Labs",
                    subtitle = "Experimental and repair tools",
                    icon = Icons.Rounded.Science,
                    iconBg = MaterialTheme.colorScheme.tertiaryContainer,
                    iconTint = MaterialTheme.colorScheme.onTertiaryContainer,
                    position = if (showAdvancedSettings) ConnectedGroupPosition.MIDDLE else ConnectedGroupPosition.BOTTOM,
                    onClick = onOpenLabsTools,
                    modifier = Modifier.testTag("settings_labs_tools")
                )
                if (showAdvancedSettings) {
                    ConnectedGroupItem(
                        title = "Advanced settings",
                        subtitle = if (overview.isRooted) "Root utilities and system tools" else "Cloud CLI engines",
                        icon = Icons.Rounded.Tune,
                        iconBg = MaterialTheme.colorScheme.secondaryContainer,
                        iconTint = MaterialTheme.colorScheme.onSecondaryContainer,
                        position = ConnectedGroupPosition.BOTTOM,
                        onClick = onOpenAdvancedSettings,
                        modifier = Modifier.testTag("settings_advanced_button")
                    )
                }
            }
        }

        // 7. Contact & info
        item {
            val updateSubtitle = when (val state = appUpdateState) {
                is AppUpdateUiState.Idle -> "Check for app updates"
                is AppUpdateUiState.Checking -> "Checking for updates..."
                is AppUpdateUiState.UpToDate -> "Up to date · v${state.currentVersion}"
                is AppUpdateUiState.UpdateAvailable -> "v${state.release.versionName} available"
                is AppUpdateUiState.Downloading -> {
                    val pct = state.progress?.let { "${(it * 100).toInt()}%" } ?: "..."
                    "Downloading update ($pct)"
                }
                is AppUpdateUiState.ReadyToInstall -> "Ready to install v${state.release.versionName}"
                is AppUpdateUiState.Error -> "Check for app updates"
            }

            Column(verticalArrangement = Arrangement.spacedBy(groupGap)) {
                SettingsGroupHeader("Help and info")

                ConnectedGroupItem(
                    title = "Contact",
                    subtitle = "Telegram",
                    icon = Icons.AutoMirrored.Rounded.Send,
                    iconBg = MaterialTheme.colorScheme.secondaryContainer,
                    iconTint = MaterialTheme.colorScheme.onSecondaryContainer,
                    position = ConnectedGroupPosition.TOP,
                    trailing = {
                        Icon(
                            imageVector = Icons.AutoMirrored.Rounded.OpenInNew,
                            contentDescription = "Open Telegram @iarshman",
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(18.dp)
                        )
                    },
                    onClick = {
                        runCatching {
                            context.startActivity(
                                Intent(Intent.ACTION_VIEW, Uri.parse("https://t.me/iarshman"))
                            )
                        }
                    },
                    modifier = Modifier.testTag("settings_contact_telegram")
                )
                ConnectedGroupItem(
                    title = "App updates",
                    subtitle = updateSubtitle,
                    icon = Icons.Rounded.SystemUpdate,
                    iconBg = MaterialTheme.colorScheme.primaryContainer,
                    iconTint = MaterialTheme.colorScheme.onPrimaryContainer,
                    position = ConnectedGroupPosition.MIDDLE,
                    trailing = when (val state = appUpdateState) {
                        is AppUpdateUiState.Checking, is AppUpdateUiState.Downloading -> ({
                            CircularProgressIndicator(
                                modifier = Modifier.size(18.dp),
                                strokeWidth = 2.dp
                            )
                        })
                        is AppUpdateUiState.UpdateAvailable -> ({
                            StatusPill(
                                text = "v${state.release.versionName}",
                                color = vault.onVerifiedContainer,
                                containerColor = vault.verifiedContainer
                            )
                        })
                        is AppUpdateUiState.ReadyToInstall -> ({
                            StatusPill(
                                text = "Install",
                                color = vault.onVerifiedContainer,
                                containerColor = vault.verifiedContainer
                            )
                        })
                        else -> null
                    },
                    onClick = {
                        showAppUpdateDialog = true
                        if (appUpdateState is AppUpdateUiState.Idle ||
                            appUpdateState is AppUpdateUiState.Error ||
                            appUpdateState is AppUpdateUiState.UpToDate
                        ) {
                            onCheckAppUpdate()
                        }
                    },
                    modifier = Modifier.testTag("settings_app_updates")
                )
                ConnectedGroupItem(
                    title = "About",
                    subtitle = "Version, privacy, license",
                    icon = Icons.Rounded.Info,
                    iconBg = vault.warningContainer,
                    iconTint = vault.onWarningContainer,
                    position = ConnectedGroupPosition.BOTTOM,
                    onClick = onOpenUpdatesAbout,
                    modifier = Modifier.testTag("settings_about")
                )
            }
        }
    }


    SettingsDialogsAndUpdateHost(
        uiPreferences = uiPreferences,
        configExports = configExports,
        previewDark = previewDark,
        isExpressive = isExpressive,
        appUpdateState = appUpdateState,
        showColorThemeSheet = showColorThemeSheet,
        onDismissColorThemeSheet = { showColorThemeSheet = false },
        showThemeModeDialog = showThemeModeDialog,
        onDismissThemeModeDialog = { showThemeModeDialog = false },
        showAccessModeDialog = showAccessModeDialog,
        onDismissAccessModeDialog = { showAccessModeDialog = false },
        showConfigPortabilityDialog = showConfigPortabilityDialog,
        onDismissConfigPortabilityDialog = { showConfigPortabilityDialog = false },
        showAppUpdateDialog = showAppUpdateDialog,
        onDismissAppUpdateDialog = { showAppUpdateDialog = false },
        onSetThemeStyle = onSetThemeStyle,
        onSetDynamicColor = onSetDynamicColor,
        onSetTheme = onSetTheme,
        onSetPreferredAccessMode = onSetPreferredAccessMode,
        onExportConfig = onExportConfig,
        onImportConfig = onImportConfig,
        onCheckAppUpdate = onCheckAppUpdate,
        onDownloadAppUpdate = onDownloadAppUpdate,
        onCancelAppUpdateDownload = onCancelAppUpdateDownload,
        onInstallDownloadedUpdate = onInstallDownloadedUpdate
    )
}

@Composable
private fun SettingsGroupHeader(title: String) {
    val isExpressive = LocalIsM3Expressive.current
    Text(
        text = title,
        style = if (isExpressive) MaterialTheme.emphasizedTypography.titleSmall else MaterialTheme.typography.titleSmall,
        color = MaterialTheme.colorScheme.primary,
        modifier = Modifier.padding(horizontal = 4.dp, vertical = 2.dp)
    )
}
