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


@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun SettingsDialogsAndUpdateHost(
    uiPreferences: UiPreferences,
    configExports: List<ConfigExportEntry>,
    previewDark: Boolean,
    isExpressive: Boolean,
    appUpdateState: AppUpdateUiState,
    showColorThemeSheet: Boolean,
    onDismissColorThemeSheet: () -> Unit,
    showThemeModeDialog: Boolean,
    onDismissThemeModeDialog: () -> Unit,
    showAccessModeDialog: Boolean,
    onDismissAccessModeDialog: () -> Unit,
    showConfigPortabilityDialog: Boolean,
    onDismissConfigPortabilityDialog: () -> Unit,
    showAppUpdateDialog: Boolean,
    onDismissAppUpdateDialog: () -> Unit,
    onSetThemeStyle: (AppThemeStyle) -> Unit,
    onSetDynamicColor: (Boolean) -> Unit,
    onSetTheme: (ThemePreference) -> Unit,
    onSetPreferredAccessMode: (String) -> Unit,
    onExportConfig: (String) -> Unit,
    onImportConfig: (String, String) -> Unit,
    onCheckAppUpdate: () -> Unit,
    onDownloadAppUpdate: (AppReleaseInfo) -> Unit,
    onCancelAppUpdateDownload: () -> Unit,
    onInstallDownloadedUpdate: (File) -> Unit
) {
    val vault = LocalVaultColors.current
    val haptics = rememberRevHaptics()
    if (showColorThemeSheet) {
        ModalBottomSheet(
            onDismissRequest = { onDismissColorThemeSheet() },
            sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
            containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
            shape = RoundedCornerShape(topStart = if (isExpressive) 28.dp else 24.dp, topEnd = if (isExpressive) 28.dp else 24.dp),
            dragHandle = if (isExpressive) ({ M3ExpressiveSheetDragHandle() }) else ({ BottomSheetDefaults.DragHandle() })
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .navigationBarsPadding()
                    .padding(horizontal = 20.dp)
                    .padding(bottom = 24.dp)
                    .testTag("color_theme_sheet"),
                verticalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(
                        text = "Color theme",
                        style = if (isExpressive) MaterialTheme.emphasizedTypography.headlineSmall else MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.Bold)
                    )
                    Text(
                        text = "Pick a palette across Home, Apps, Schedules & Settings",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }

                AppThemeStyle.entries.chunked(2).forEach { rowStyles ->
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        rowStyles.forEach { style ->
                            val selected = !uiPreferences.dynamicColor && uiPreferences.themeStyle == style
                            val p1 = if (previewDark) style.previewPrimaryDark else style.previewPrimaryLight
                            val p2 = if (previewDark) style.previewSecondaryDark else style.previewSecondaryLight
                            val p3 = if (previewDark) style.previewTertiaryDark else style.previewTertiaryLight
                            val pSurface = if (previewDark) style.previewSurfaceDark else style.previewSurfaceLight
                            val cardSource = remember { MutableInteractionSource() }
                            val scheme = LocalRevMotionScheme.current
                            val cardRadius by animateDpAsState(
                                targetValue = if (isExpressive) (if (selected) 28.dp else 20.dp) else 22.dp,
                                animationSpec = scheme.fastSpatial(),
                                label = "theme_card_r_${style.name}"
                            )
                            Surface(
                                onClick = {
                                    haptics.confirm()
                                    onSetThemeStyle(style)
                                    onDismissColorThemeSheet()
                                },
                                interactionSource = cardSource,
                                shape = RoundedCornerShape(cardRadius),
                                color = if (selected) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceContainerHigh,
                                border = if (isExpressive) null else if (selected) BorderStroke(1.8.dp, MaterialTheme.colorScheme.primary)
                                else BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f)),
                                modifier = Modifier
                                    .weight(1f)
                                    .pressBounce(cardSource, 0.96f)
                                    .testTag("theme_style_${style.name.lowercase()}")
                            ) {
                                Column(
                                    modifier = Modifier.padding(14.dp),
                                    verticalArrangement = Arrangement.spacedBy(10.dp)
                                ) {
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Box(
                                            modifier = Modifier
                                                .clip(RoundedCornerShape(10.dp))
                                                .background(pSurface)
                                                .padding(horizontal = 8.dp, vertical = 6.dp)
                                        ) {
                                            Row(
                                                horizontalArrangement = Arrangement.spacedBy(4.dp),
                                                verticalAlignment = Alignment.CenterVertically
                                            ) {
                                                Box(Modifier.size(12.dp).clip(CircleShape).background(p1))
                                                Box(Modifier.size(10.dp).clip(CircleShape).background(p2))
                                                Box(Modifier.size(10.dp).clip(CircleShape).background(p3))
                                            }
                                        }
                                        if (selected) {
                                            Icon(
                                                imageVector = Icons.Rounded.CheckCircle,
                                                contentDescription = "${style.displayName} selected",
                                                tint = MaterialTheme.colorScheme.primary,
                                                modifier = Modifier.size(20.dp)
                                            )
                                        }
                                    }
                                    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                        Text(
                                            text = style.displayName,
                                            style = MaterialTheme.typography.titleMedium,
                                            fontWeight = FontWeight.SemiBold,
                                            color = if (selected) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurface,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                        Text(
                                            text = style.subtitle,
                                            style = MaterialTheme.typography.bodySmall,
                                            color = if (selected) MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.8f) else MaterialTheme.colorScheme.onSurfaceVariant,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    }
                                }
                            }
                        }
                    }
                }

                ConnectedGroupItem(
                    title = "Dynamic colors",
                    subtitle = "Match your system wallpaper palette",
                    icon = Icons.Rounded.ColorLens,
                    iconBg = MaterialTheme.colorScheme.secondaryContainer,
                    iconTint = MaterialTheme.colorScheme.onSecondaryContainer,
                    position = ConnectedGroupPosition.SINGLE,
                    toggleChecked = uiPreferences.dynamicColor,
                    onToggleChange = { checked ->
                        onSetDynamicColor(checked)
                        if (checked) onDismissColorThemeSheet()
                    }
                )
            }
        }
    }

    // Compact Dialogs
    if (showThemeModeDialog) {
        AlertDialog(
            onDismissRequest = { onDismissThemeModeDialog() },
            shape = RoundedCornerShape(if (isExpressive) 28.dp else 24.dp),
            containerColor = if (isExpressive) MaterialTheme.colorScheme.surfaceContainerHigh else AlertDialogDefaults.containerColor,
            icon = if (isExpressive) {
                {
                    M3ExpressiveShapeBadge(
                        icon = Icons.Rounded.BrightnessMedium,
                        shapeKind = M3ShapeKind.COOKIE_7_SIDED,
                        containerColor = MaterialTheme.colorScheme.secondaryContainer,
                        iconTint = MaterialTheme.colorScheme.onSecondaryContainer,
                        size = 48.dp,
                        iconSize = 22.dp
                    )
                }
            } else null,
            title = {
                Text(
                    "App theme mode",
                    style = if (isExpressive) MaterialTheme.emphasizedTypography.headlineSmall else MaterialTheme.typography.headlineSmall
                )
            },
            text = {
                Column(
                    modifier = Modifier.selectableGroup(),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    ThemePreference.entries.forEach { pref ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(14.dp))
                                .selectable(
                                    selected = uiPreferences.theme == pref,
                                    onClick = {
                                        onSetTheme(pref)
                                        onDismissThemeModeDialog()
                                    },
                                    role = Role.RadioButton
                                )
                                .padding(horizontal = 8.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            RadioButton(selected = uiPreferences.theme == pref, onClick = null)
                            Text(
                                text = when (pref) {
                                    ThemePreference.SYSTEM -> "System default"
                                    ThemePreference.DARK -> "Dark"
                                    ThemePreference.LIGHT -> "Light"
                                },
                                style = MaterialTheme.typography.bodyLarge
                            )
                        }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { onDismissThemeModeDialog() }) { Text("Close") } }
        )
    }

    if (showAccessModeDialog) {
        val accessModes = listOf(
            Triple("auto", "Auto (Recommended)", "Uses Root if available, then Shizuku, else Local mode"),
            Triple("root", "Root", "Full app data, SSAID, permissions, Wi-Fi & device settings"),
            Triple("shizuku", "Shizuku", "Enhanced non-root installs and system queries via Shizuku"),
            Triple("local", "Local only", "Standard Android permissions without Root or Shizuku")
        )
        AlertDialog(
            onDismissRequest = { onDismissAccessModeDialog() },
            shape = RoundedCornerShape(if (isExpressive) 28.dp else 24.dp),
            containerColor = if (isExpressive) MaterialTheme.colorScheme.surfaceContainerHigh else AlertDialogDefaults.containerColor,
            icon = if (isExpressive) {
                {
                    M3ExpressiveShapeBadge(
                        icon = Icons.Rounded.AdminPanelSettings,
                        shapeKind = M3ShapeKind.COOKIE_12_SIDED,
                        containerColor = MaterialTheme.colorScheme.primaryContainer,
                        iconTint = MaterialTheme.colorScheme.onPrimaryContainer,
                        size = 48.dp,
                        iconSize = 22.dp
                    )
                }
            } else null,
            title = {
                Text(
                    "Operation mode",
                    style = if (isExpressive) MaterialTheme.emphasizedTypography.headlineSmall else MaterialTheme.typography.headlineSmall
                )
            },
            text = {
                Column(
                    modifier = Modifier.selectableGroup(),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    accessModes.forEach { (key, title, desc) ->
                        val selected = uiPreferences.preferredAccessMode.equals(key, ignoreCase = true)
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(14.dp))
                                .selectable(
                                    selected = selected,
                                    onClick = {
                                        onSetPreferredAccessMode(key)
                                        onDismissAccessModeDialog()
                                    },
                                    role = Role.RadioButton
                                )
                                .padding(horizontal = 8.dp, vertical = 8.dp)
                                .testTag("access_mode_option_$key"),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            RadioButton(selected = selected, onClick = null)
                            Column(modifier = Modifier.weight(1f)) {
                                Text(title, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium)
                                Text(desc, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { onDismissAccessModeDialog() }) { Text("Close") } }
        )
    }

    if (showConfigPortabilityDialog) {
        var pass by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { onDismissConfigPortabilityDialog() },
            shape = RoundedCornerShape(if (isExpressive) 28.dp else 24.dp),
            containerColor = if (isExpressive) MaterialTheme.colorScheme.surfaceContainerHigh else AlertDialogDefaults.containerColor,
            icon = if (isExpressive) {
                {
                    M3ExpressiveShapeBadge(
                        icon = Icons.Rounded.ImportExport,
                        shapeKind = M3ShapeKind.SOFT_BURST,
                        containerColor = vault.verifiedContainer,
                        iconTint = vault.onVerifiedContainer,
                        size = 48.dp,
                        iconSize = 22.dp
                    )
                }
            } else null,
            title = {
                Text(
                    "Encrypted settings backup",
                    style = if (isExpressive) MaterialTheme.emphasizedTypography.headlineSmall else MaterialTheme.typography.headlineSmall
                )
            },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    SecretTextField(
                        value = pass,
                        onValueChange = { pass = it },
                        label = "Settings passphrase",
                        supportingText = "Minimum 8 characters for new exports"
                    )
                    if (isExpressive) {
                        M3ExpressiveButton(
                            text = "Export current settings",
                            onClick = { onExportConfig(pass) },
                            enabled = pass.length >= 8,
                            size = M3ButtonSize.DEFAULT,
                            modifier = Modifier.fillMaxWidth()
                        )
                    } else {
                        Button(
                            onClick = { onExportConfig(pass) },
                            enabled = pass.length >= 8,
                            shape = CircleShape,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text("Export current settings")
                        }
                    }
                    if (configExports.isNotEmpty()) {
                        HorizontalDivider()
                        configExports.forEach { exp ->
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(exp.name, style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    Text(RevFormatters.formatBytes(exp.sizeBytes), style = MaterialTheme.typography.labelSmall, fontFamily = MonoFontFamily)
                                }
                                TextButton(onClick = { onImportConfig(exp.ref, pass) }, enabled = pass.isNotBlank()) { Text("Import") }
                            }
                        }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { onDismissConfigPortabilityDialog() }) { Text("Done") } }
        )
    }

    if (showAppUpdateDialog) {
        NativeAppUpdateDialog(
            state = appUpdateState,
            isExpressive = isExpressive,
            onDismiss = { onDismissAppUpdateDialog() },
            onCheck = onCheckAppUpdate,
            onDownload = onDownloadAppUpdate,
            onCancelDownload = onCancelAppUpdateDownload,
            onInstall = onInstallDownloadedUpdate
        )
    }

}

@Composable
private fun NativeAppUpdateDialog(
    state: AppUpdateUiState,
    isExpressive: Boolean,
    onDismiss: () -> Unit,
    onCheck: () -> Unit,
    onDownload: (AppReleaseInfo) -> Unit,
    onCancelDownload: () -> Unit,
    onInstall: (File) -> Unit
) {
    val vault = LocalVaultColors.current
    val currentVersion = RevFeatureFlags.versionName

    AlertDialog(
        onDismissRequest = {
            if (state !is AppUpdateUiState.Downloading) onDismiss()
        },
        shape = RoundedCornerShape(if (isExpressive) 28.dp else 24.dp),
        containerColor = if (isExpressive) MaterialTheme.colorScheme.surfaceContainerHigh else AlertDialogDefaults.containerColor,
        icon = {
            M3ExpressiveShapeBadge(
                icon = when (state) {
                    is AppUpdateUiState.UpToDate -> Icons.Rounded.CheckCircle
                    is AppUpdateUiState.UpdateAvailable, is AppUpdateUiState.ReadyToInstall -> Icons.Rounded.SystemUpdate
                    is AppUpdateUiState.Error -> Icons.Rounded.ErrorOutline
                    else -> Icons.Rounded.Update
                },
                shapeKind = M3ShapeKind.COOKIE_9_SIDED,
                containerColor = when (state) {
                    is AppUpdateUiState.UpToDate, is AppUpdateUiState.UpdateAvailable, is AppUpdateUiState.ReadyToInstall -> vault.verifiedContainer
                    is AppUpdateUiState.Error -> vault.dangerContainer
                    else -> MaterialTheme.colorScheme.primaryContainer
                },
                iconTint = when (state) {
                    is AppUpdateUiState.UpToDate, is AppUpdateUiState.UpdateAvailable, is AppUpdateUiState.ReadyToInstall -> vault.onVerifiedContainer
                    is AppUpdateUiState.Error -> vault.onDangerContainer
                    else -> MaterialTheme.colorScheme.onPrimaryContainer
                },
                size = 48.dp,
                iconSize = 22.dp
            )
        },
        title = {
            Text(
                text = when (state) {
                    is AppUpdateUiState.Checking -> "Checking for updates"
                    is AppUpdateUiState.UpToDate -> "You're up to date"
                    is AppUpdateUiState.UpdateAvailable -> "Update available"
                    is AppUpdateUiState.Downloading -> "Downloading update"
                    is AppUpdateUiState.ReadyToInstall -> "Ready to install"
                    is AppUpdateUiState.Error -> "Update check failed"
                    is AppUpdateUiState.Idle -> "App updates"
                },
                style = if (isExpressive) MaterialTheme.emphasizedTypography.headlineSmall else MaterialTheme.typography.headlineSmall
            )
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                when (state) {
                    is AppUpdateUiState.Idle -> {
                        Text(
                            text = "Installed version: v$currentVersion",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    is AppUpdateUiState.Checking -> {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            CircularProgressIndicator(modifier = Modifier.size(20.dp), strokeWidth = 2.5.dp)
                            Text(
                                text = "Checking for updates...",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                    is AppUpdateUiState.UpToDate -> {
                        Text(
                            text = "RevBackup v${state.currentVersion} is up to date.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    is AppUpdateUiState.UpdateAvailable -> {
                        val rel = state.release
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            StatusPill(
                                text = "v${state.currentVersion} → v${rel.versionName}",
                                color = vault.onVerifiedContainer,
                                containerColor = vault.verifiedContainer
                            )
                            if (rel.apkSizeBytes > 0L) {
                                Text(
                                    text = RevFormatters.formatBytes(rel.apkSizeBytes),
                                    style = MaterialTheme.typography.labelMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                        if (rel.releaseNotes.isNotBlank()) {
                            Surface(
                                shape = RoundedCornerShape(14.dp),
                                color = MaterialTheme.colorScheme.surfaceContainerLow,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .heightIn(max = 200.dp)
                            ) {
                                LazyColumn(contentPadding = PaddingValues(12.dp)) {
                                    item {
                                        Text(
                                            text = rel.releaseNotes,
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }
                                }
                            }
                        }
                    }
                    is AppUpdateUiState.Downloading -> {
                        val progress = state.progress
                        Text(
                            text = "Downloading RevBackup v${state.release.versionName}",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        if (progress != null) {
                            LinearProgressIndicator(
                                progress = { progress },
                                modifier = Modifier.fillMaxWidth()
                            )
                            Text(
                                text = "${RevFormatters.formatBytes(state.downloadedBytes)} / ${RevFormatters.formatBytes(state.totalBytes)}",
                                style = MaterialTheme.typography.labelSmall,
                                fontFamily = MonoFontFamily,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        } else {
                            LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                            Text(
                                text = RevFormatters.formatBytes(state.downloadedBytes),
                                style = MaterialTheme.typography.labelSmall,
                                fontFamily = MonoFontFamily,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                    is AppUpdateUiState.ReadyToInstall -> {
                        Text(
                            text = "RevBackup v${state.release.versionName} has been downloaded. Tap Install to update now.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    is AppUpdateUiState.Error -> {
                        Text(
                            text = state.message,
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
        },
        dismissButton = when (state) {
            is AppUpdateUiState.Idle, is AppUpdateUiState.Error -> ({
                TextButton(onClick = onDismiss) { Text("Close") }
            })
            is AppUpdateUiState.UpdateAvailable, is AppUpdateUiState.ReadyToInstall -> ({
                TextButton(onClick = onDismiss) { Text("Later") }
            })
            is AppUpdateUiState.Downloading -> ({
                TextButton(onClick = onCancelDownload) { Text("Cancel") }
            })
            else -> null
        },
        confirmButton = {
            when (state) {
                is AppUpdateUiState.Idle -> {
                    Button(onClick = onCheck) { Text("Check") }
                }
                is AppUpdateUiState.Error -> {
                    Button(onClick = onCheck) { Text("Retry") }
                }
                is AppUpdateUiState.Checking -> {
                    TextButton(onClick = onDismiss) { Text("Close") }
                }
                is AppUpdateUiState.UpToDate -> {
                    Button(onClick = onDismiss) { Text("OK") }
                }
                is AppUpdateUiState.UpdateAvailable -> {
                    if (state.release.apkDownloadUrl != null) {
                        Button(onClick = { onDownload(state.release) }) { Text("Download & install") }
                    } else {
                        Button(onClick = onDismiss) { Text("OK") }
                    }
                }
                is AppUpdateUiState.Downloading -> {
                    TextButton(onClick = onDismiss) { Text("Hide") }
                }
                is AppUpdateUiState.ReadyToInstall -> {
                    Button(onClick = { onInstall(state.apkFile) }) { Text("Install") }
                }
            }
        }
    )
}

