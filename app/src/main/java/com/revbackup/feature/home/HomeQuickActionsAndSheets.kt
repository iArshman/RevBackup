package com.revbackup.app.ui.screens

import com.revbackup.app.RevFeatureFlags
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.clickable
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.revbackup.core.model.BackupHealthReport
import com.revbackup.core.model.EnvironmentOverview
import com.revbackup.core.model.ShizukuStatus
import com.revbackup.app.ui.components.*
import com.revbackup.app.ui.theme.LocalVaultColors
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import androidx.compose.material.icons.automirrored.rounded.ArrowForward
import androidx.compose.foundation.LocalIndication
import androidx.compose.ui.graphics.vector.path
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.sp
import androidx.compose.foundation.interaction.MutableInteractionSource
import com.revbackup.app.ui.theme.LocalIsM3Expressive
import com.revbackup.app.ui.theme.emphasizedTypography
import com.revbackup.app.ui.theme.opticalInnerRadius
import com.revbackup.app.ui.theme.pressBounce
import com.revbackup.app.ui.theme.rememberPressMorphShape
import com.revbackup.app.ui.theme.rememberRevHaptics
import com.revbackup.app.ui.theme.tabular

@Composable
internal fun HomeAppsQuickActionsSection(
    isEmeraldTheme: Boolean,
    pinnedQuickActions: Set<String>,
    onNavigate: (HomeDestination) -> Unit,
    onRunPinnedAction: (String) -> Unit
) {
    val cs = MaterialTheme.colorScheme
    val vault = LocalVaultColors.current
    val haptics = rememberRevHaptics()
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(
            modifier = Modifier.padding(horizontal = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Icon(
                imageVector = Icons.Rounded.Android,
                contentDescription = null,
                tint = if (isEmeraldTheme) cs.onSurfaceVariant else vault.tintApps,
                modifier = Modifier.size(16.dp)
            )
            Text(
                text = "APPS QUICK ACTIONS",
                style = MaterialTheme.typography.labelMedium.copy(
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Medium,
                    letterSpacing = 0.72.sp
                ),
                color = cs.onSurfaceVariant
            )
        }

        Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
            // Top: Backup all apps
            val backupAllSource = remember { MutableInteractionSource() }
            Surface(
                onClick = {
                    haptics.click()
                    onNavigate(HomeDestination.BACKUP_ALL_APPS)
                },
                interactionSource = backupAllSource,
                shape = connectedGroupShape(ConnectedGroupPosition.TOP),
                color = cs.surfaceContainer,
                modifier = Modifier
                    .fillMaxWidth()
                    .pressBounce(backupAllSource, 0.98f)
                    .testTag("home_backup_all_button")
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 16.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                        Text(
                            text = "Backup all apps",
                            style = MaterialTheme.typography.titleMedium,
                            color = cs.onSurface
                        )
                        Text(
                            text = "Backup installed apps from this device",
                            style = MaterialTheme.typography.bodyMedium,
                            color = cs.onSurfaceVariant
                        )
                    }
                }
            }

            // Middle: Restore all apps + # Root + From device / From cloud
            Surface(
                shape = connectedGroupShape(ConnectedGroupPosition.MIDDLE),
                color = cs.surfaceContainer,
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 16.dp),
                    verticalArrangement = Arrangement.spacedBy(14.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.Top
                    ) {
                        Column(
                            modifier = Modifier.weight(1f),
                            verticalArrangement = Arrangement.spacedBy(3.dp)
                        ) {
                            Text(
                                text = "Restore all apps",
                                style = MaterialTheme.typography.titleMedium,
                                color = cs.onSurface
                            )
                            Text(
                                text = "Restore all backed up apps",
                                style = MaterialTheme.typography.bodyMedium,
                                color = cs.onSurfaceVariant
                            )
                        }
                        Text(
                            text = "#",
                            color = cs.primary,
                            fontSize = 18.sp,
                            fontWeight = FontWeight.Medium,
                            modifier = Modifier.padding(top = 1.dp, end = 2.dp)
                        )
                    }

                    ActionPillPair(
                        onDeviceClick = { onNavigate(HomeDestination.RESTORE_ALL_DEVICE) },
                        onCloudClick = { onNavigate(HomeDestination.RESTORE_ALL_CLOUD) },
                        deviceTag = "home_restore_button",
                        cloudTag = "home_restore_cloud_button"
                    )
                }
            }

            // Dynamically pinned quick actions from AppsQuickActionsScreen
            val extraPinned = remember(pinnedQuickActions) {
                listOf(
                    Triple("backup_pending", "Backup pending apps", Icons.Rounded.PendingActions),
                    Triple("backup_updated", "Backup updated apps", Icons.Rounded.SystemUpdate),
                    Triple("redo_existing", "Redo existing backups", Icons.Rounded.History),
                    Triple("sync_cloud", "Sync latest backups to cloud", Icons.Rounded.CloudSync),
                    Triple("restore_missing", "Restore missing apps", Icons.Rounded.DownloadForOffline),
                    Triple("restore_new", "Restore newer backup versions", Icons.Rounded.NewReleases),
                    Triple("delete_missing", "Clean uninstalled app backups", Icons.Rounded.DeleteSweep),
                    Triple("toggle_apps", "Enable / Disable apps", Icons.Rounded.ToggleOn)
                ).filter { it.first in pinnedQuickActions && (RevFeatureFlags.isCloudEnabled || it.first != "sync_cloud") }
            }
            extraPinned.forEach { (pinKey, pinTitle, pinIcon) ->
                val pinSource = remember { MutableInteractionSource() }
                Surface(
                    onClick = {
                        haptics.click()
                        onRunPinnedAction(pinKey)
                    },
                    interactionSource = pinSource,
                    shape = connectedGroupShape(ConnectedGroupPosition.MIDDLE),
                    color = cs.surfaceContainer,
                    modifier = Modifier
                        .fillMaxWidth()
                        .pressBounce(pinSource, 0.98f)
                        .testTag("home_pinned_$pinKey")
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Box(
                            modifier = Modifier
                                .size(36.dp)
                                .clip(CircleShape)
                                .background(cs.primaryContainer),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                imageVector = pinIcon,
                                contentDescription = null,
                                tint = cs.onPrimaryContainer,
                                modifier = Modifier.size(18.dp)
                            )
                        }
                        Text(
                            text = pinTitle,
                            style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Medium),
                            color = cs.onSurface,
                            modifier = Modifier.weight(1f)
                        )
                        Icon(
                            imageVector = Icons.Rounded.PushPin,
                            contentDescription = "Pinned shortcut",
                            tint = cs.primary.copy(alpha = 0.7f),
                            modifier = Modifier.size(16.dp)
                        )
                    }
                }
            }

            // Bottom: More quick actions
            val moreSource = remember { MutableInteractionSource() }
            Surface(
                onClick = {
                    haptics.click()
                    onNavigate(HomeDestination.APPS_QUICK_ACTIONS)
                },
                interactionSource = moreSource,
                shape = connectedGroupShape(ConnectedGroupPosition.BOTTOM),
                color = if (isEmeraldTheme) cs.surfaceContainer else cs.surfaceContainerHigh,
                modifier = Modifier
                    .fillMaxWidth()
                    .pressBounce(moreSource, 0.98f)
                    .testTag("home_more_quick_actions")
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 15.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "More quick actions",
                        style = MaterialTheme.typography.titleMedium.copy(
                            fontSize = 16.sp,
                            fontWeight = FontWeight.Medium
                        ),
                        color = cs.primary
                    )
                    if (isEmeraldTheme) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Rounded.ArrowForward,
                            contentDescription = "Open apps quick actions",
                            tint = cs.primary,
                            modifier = Modifier.size(20.dp)
                        )
                    } else {
                        Box(
                            modifier = Modifier
                                .size(32.dp)
                                .clip(CircleShape)
                                .background(cs.primary),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                imageVector = Icons.AutoMirrored.Rounded.ArrowForward,
                                contentDescription = "Open apps quick actions",
                                tint = cs.onPrimary,
                                modifier = Modifier.size(18.dp)
                            )
                        }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun HomeQuickBackupSheet(
    isEmeraldTheme: Boolean,
    overview: EnvironmentOverview,
    backedUpAppsCount: Int,
    pendingCount: Int,
    userAppsCount: Int,
    onDismiss: () -> Unit,
    onQuickBackup: (Boolean) -> Unit,
    onNavigate: (HomeDestination) -> Unit
) {
    val cs = MaterialTheme.colorScheme
    val vault = LocalVaultColors.current
    ModalBottomSheet(
        onDismissRequest = { onDismiss() },
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = cs.surfaceContainerLow,
        shape = RoundedCornerShape(topStart = if (isEmeraldTheme) 24.dp else 28.dp, topEnd = if (isEmeraldTheme) 24.dp else 28.dp),
        dragHandle = {
            if (isEmeraldTheme) BottomSheetDefaults.DragHandle() else M3ExpressiveSheetDragHandle()
        }
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(horizontal = 20.dp)
                .padding(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Text(
                text = "Quick backup",
                style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.Bold)
            )
            Text(
                text = if (overview.isRooted) {
                    "Choose what to save — apps include installers, app data & permissions."
                } else {
                    "Choose what to save — works natively without root."
                },
                style = MaterialTheme.typography.bodySmall,
                color = cs.onSurfaceVariant
            )

            GroupedListCard {
                if (backedUpAppsCount > 0 && pendingCount > 0) {
                    GroupedListRow(
                        title = "Back up $pendingCount new & updated apps",
                        subtitle = "Skips apps with up-to-date backups",
                        icon = Icons.Rounded.Bolt,
                        iconTint = cs.primary,
                        trailing = {
                            Icon(Icons.AutoMirrored.Rounded.KeyboardArrowRight, contentDescription = null, tint = cs.onSurfaceVariant)
                        },
                        onClick = {
                            onDismiss()
                            onQuickBackup(true)
                        }
                    )
                    SubtleRowDivider()
                }
                GroupedListRow(
                    title = "Back up all $userAppsCount user apps",
                    subtitle = "Fresh snapshot of every installed user app",
                    icon = Icons.Rounded.Apps,
                    iconTint = cs.primary,
                    trailing = {
                        Icon(Icons.AutoMirrored.Rounded.KeyboardArrowRight, contentDescription = null, tint = cs.onSurfaceVariant)
                    },
                    onClick = {
                        onDismiss()
                        onQuickBackup(false)
                    }
                )
                SubtleRowDivider()
                GroupedListRow(
                    title = "Messages",
                    subtitle = if (overview.isRooted) "SMS, MMS & RCS chats" else "SMS & MMS messages",
                    icon = Icons.Rounded.Sms,
                    iconTint = vault.tintMessages,
                    trailing = {
                        Icon(Icons.AutoMirrored.Rounded.KeyboardArrowRight, contentDescription = null, tint = cs.onSurfaceVariant)
                    },
                    onClick = {
                        onDismiss()
                        onNavigate(HomeDestination.SPECIAL_MESSAGES)
                    }
                )
                SubtleRowDivider()
                GroupedListRow(
                    title = "Call logs & Contacts",
                    subtitle = "Phonebook, call history & calendar",
                    icon = Icons.Rounded.Call,
                    iconTint = vault.tintContacts,
                    trailing = {
                        Icon(Icons.AutoMirrored.Rounded.KeyboardArrowRight, contentDescription = null, tint = cs.onSurfaceVariant)
                    },
                    onClick = {
                        onDismiss()
                        onNavigate(HomeDestination.SPECIAL_CONTACTS)
                    }
                )
                SubtleRowDivider()
                GroupedListRow(
                    title = "Folders & Files",
                    subtitle = "Bookmarked folders, Downloads & media",
                    icon = Icons.Rounded.FolderOpen,
                    iconTint = vault.tintPaths,
                    trailing = {
                        Icon(Icons.AutoMirrored.Rounded.KeyboardArrowRight, contentDescription = null, tint = cs.onSurfaceVariant)
                    },
                    onClick = {
                        onDismiss()
                        onNavigate(HomeDestination.PATHS)
                    }
                )
            }
        }
    }
}

@Composable
internal fun HomeHealthScanSheet(
    healthReport: BackupHealthReport?,
    isScanningHealth: Boolean,
    overview: EnvironmentOverview,
    shizukuStatus: ShizukuStatus,
    onRunHealthScan: () -> Unit,
    onRequestShizuku: () -> Unit,
    onClearHealthReport: () -> Unit,
    onDismiss: () -> Unit,
    onNavigate: (HomeDestination) -> Unit
) {
    val context = LocalContext.current
    HealthScanModalSheet(
        report = healthReport,
        isScanning = isScanningHealth,
        onRescan = onRunHealthScan,
        onActionFix = { route ->
            onDismiss()
            when (route) {
                "backup_missing" -> onNavigate(HomeDestination.APPS_UNBACKED)
                "backup_updated" -> onNavigate(HomeDestination.APPS_UPDATED)
                "open_install_settings" -> {
                    val opened = runCatching {
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                            context.startActivity(
                                Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${context.packageName}"))
                            )
                            true
                        } else false
                    }.getOrDefault(false)
                    if (!opened) onNavigate(HomeDestination.SETTINGS)
                }
                "open_battery_settings" -> {
                    val opened = runCatching {
                        context.startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))
                        true
                    }.getOrDefault(false)
                    if (!opened) onNavigate(HomeDestination.SETTINGS)
                }
                "request_shizuku" -> {
                    if (shizukuStatus.running && !shizukuStatus.permissionGranted) onRequestShizuku()
                    else onNavigate(HomeDestination.SETTINGS)
                }
                "open_storage_location" -> onNavigate(HomeDestination.STORAGE_LOCATION)
                "open_cloud" -> if (RevFeatureFlags.isCloudEnabled) onNavigate(HomeDestination.CLOUD)
                else -> Unit
            }
        },
        onDismiss = {
            onDismiss()
            onClearHealthReport()
        }
    )
}

@Composable
internal fun ActionPillPair(
    onDeviceClick: () -> Unit,
    onCloudClick: () -> Unit,
    deviceTag: String = "",
    cloudTag: String = ""
) {
    val cs = MaterialTheme.colorScheme
    val vault = LocalVaultColors.current
    val haptics = rememberRevHaptics()
    val isExpressive = LocalIsM3Expressive.current
    val pillBg = vault.actionPillContainer
    val pillFg = cs.primary

    if (isExpressive) {
        if (RevFeatureFlags.isCloudEnabled) {
            ConnectedSplitButtons(
                leftText = "From device",
                leftIcon = Icons.Rounded.Smartphone,
                onLeftClick = {
                    haptics.click()
                    onDeviceClick()
                },
                rightText = "From cloud",
                rightIcon = Icons.Rounded.CloudDownload,
                onRightClick = {
                    haptics.click()
                    onCloudClick()
                },
                leftContainer = cs.primaryContainer,
                leftContent = cs.onPrimaryContainer,
                rightContainer = cs.secondaryContainer,
                rightContent = cs.onSecondaryContainer,
                buttonHeight = 46.dp,
                leftTag = deviceTag,
                rightTag = cloudTag
            )
        } else {
            M3ExpressiveButton(
                text = "From device",
                onClick = {
                    haptics.click()
                    onDeviceClick()
                },
                icon = Icons.Rounded.Smartphone,
                style = M3ButtonStyle.TONAL,
                size = M3ButtonSize.DEFAULT,
                modifier = Modifier
                    .fillMaxWidth()
                    .then(if (deviceTag.isNotBlank()) Modifier.testTag(deviceTag) else Modifier)
            )
        }
        return
    }

    if (RevFeatureFlags.isCloudEnabled) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            val leftSource = remember { MutableInteractionSource() }
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .weight(1f)
                    .defaultMinSize(minHeight = 48.dp)
                    .clip(CircleShape)
                    .clickable(
                        interactionSource = leftSource,
                        indication = LocalIndication.current,
                        onClick = {
                            haptics.click()
                            onDeviceClick()
                        }
                    )
                    .pressBounce(leftSource, 0.95f)
                    .then(if (deviceTag.isNotBlank()) Modifier.testTag(deviceTag) else Modifier)
            ) {
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(38.dp)
                        .clip(CircleShape)
                        .background(pillBg)
                ) {
                    Text(
                        text = "From device",
                        color = pillFg,
                        style = MaterialTheme.typography.labelLarge.copy(
                            fontSize = 14.5.sp,
                            fontWeight = FontWeight.Medium
                        ),
                        maxLines = 1
                    )
                }
            }
            val rightSource = remember { MutableInteractionSource() }
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .weight(1f)
                    .defaultMinSize(minHeight = 48.dp)
                    .clip(CircleShape)
                    .clickable(
                        interactionSource = rightSource,
                        indication = LocalIndication.current,
                        onClick = {
                            haptics.click()
                            onCloudClick()
                        }
                    )
                    .pressBounce(rightSource, 0.95f)
                    .then(if (cloudTag.isNotBlank()) Modifier.testTag(cloudTag) else Modifier)
            ) {
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(38.dp)
                        .clip(CircleShape)
                        .background(pillBg)
                ) {
                    Text(
                        text = "From cloud",
                        color = pillFg,
                        style = MaterialTheme.typography.labelLarge.copy(
                            fontSize = 14.5.sp,
                            fontWeight = FontWeight.Medium
                        ),
                        maxLines = 1
                    )
                }
            }
        }
    } else {
        val singleSource = remember { MutableInteractionSource() }
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier
                .fillMaxWidth()
                .defaultMinSize(minHeight = 48.dp)
                .clip(CircleShape)
                .clickable(
                    interactionSource = singleSource,
                    indication = LocalIndication.current,
                    onClick = {
                        haptics.click()
                        onDeviceClick()
                    }
                )
                .pressBounce(singleSource, 0.96f)
                .then(if (deviceTag.isNotBlank()) Modifier.testTag(deviceTag) else Modifier)
        ) {
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(38.dp)
                    .clip(CircleShape)
                    .background(pillBg)
            ) {
                Text(
                    text = "From device",
                    color = pillFg,
                    style = MaterialTheme.typography.labelLarge.copy(
                        fontSize = 14.5.sp,
                        fontWeight = FontWeight.Medium
                    ),
                    maxLines = 1
                )
            }
        }
    }
}

@Composable
internal fun HomeQuickCategorySection(
    sectionTitle: String,
    sectionIcon: ImageVector,
    accentTint: Color,
    emeraldStyle: Boolean = false,
    backupTitle: String,
    backupSubtitle: String,
    restoreTitle: String,
    restoreSubtitle: String,
    onBackupClick: () -> Unit,
    onRestoreDeviceClick: () -> Unit,
    onRestoreCloudClick: () -> Unit
) {
    val cs = MaterialTheme.colorScheme
    val haptics = rememberRevHaptics()
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(
            modifier = Modifier.padding(horizontal = if (emeraldStyle) 8.dp else 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Icon(
                imageVector = sectionIcon,
                contentDescription = null,
                tint = accentTint,
                modifier = Modifier.size(16.dp)
            )
            Text(
                text = sectionTitle,
                style = MaterialTheme.typography.labelMedium.copy(
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Medium,
                    letterSpacing = 0.72.sp
                ),
                color = cs.onSurfaceVariant
            )
        }

        Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
            val backupSource = remember { MutableInteractionSource() }
            Surface(
                onClick = {
                    haptics.click()
                    onBackupClick()
                },
                interactionSource = backupSource,
                shape = connectedGroupShape(ConnectedGroupPosition.TOP),
                color = cs.surfaceContainer,
                modifier = Modifier
                    .fillMaxWidth()
                    .pressBounce(backupSource, 0.98f)
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 16.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                        Text(
                            text = backupTitle,
                            style = MaterialTheme.typography.titleMedium,
                            color = cs.onSurface
                        )
                        Text(
                            text = backupSubtitle,
                            style = MaterialTheme.typography.bodyMedium,
                            color = cs.onSurfaceVariant
                        )
                    }
                }
            }

            Surface(
                shape = connectedGroupShape(ConnectedGroupPosition.BOTTOM),
                color = cs.surfaceContainer,
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 14.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                        Text(
                            text = restoreTitle,
                            style = MaterialTheme.typography.titleMedium,
                            color = cs.onSurface
                        )
                        Text(
                            text = restoreSubtitle,
                            style = MaterialTheme.typography.bodyMedium,
                            color = cs.onSurfaceVariant
                        )
                    }

                    ActionPillPair(
                        onDeviceClick = onRestoreDeviceClick,
                        onCloudClick = onRestoreCloudClick
                    )
                }
            }
        }
    }
}
