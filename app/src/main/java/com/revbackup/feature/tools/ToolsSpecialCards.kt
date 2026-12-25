package com.revbackup.app.ui.screens

import android.graphics.Bitmap
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.revbackup.core.model.*
import com.revbackup.app.ui.components.*
import com.revbackup.app.ui.theme.*

@Composable
internal fun ToolsWifiGridCard(
    wifiNetworks: List<WifiNetworkEntry>,
    isRooted: Boolean,
    onLoadWifiNetworks: () -> Unit,
    onOpenWifiNetworksSheet: () -> Unit,
    onCreateBackupClick: () -> Unit
) {
    val cs = MaterialTheme.colorScheme
    val vault = LocalVaultColors.current
    Surface(
        shape = RoundedCornerShape(24.dp),
        color = cs.surfaceContainer,
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(18.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "WiFi networks on device (${wifiNetworks.size})",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = cs.onSurface
                )
                IconButton(
                    onClick = {
                        onLoadWifiNetworks()
                        onOpenWifiNetworksSheet()
                    },
                    modifier = Modifier
                        .minimumInteractiveComponentSize()
                        .testTag("wifi_view_passwords_button")
                ) {
                    Icon(
                        imageVector = Icons.Rounded.WifiLock,
                        contentDescription = "View saved Wi-Fi networks and passwords",
                        tint = cs.primary
                    )
                }
            }

            if (wifiNetworks.isNotEmpty()) {
                val rows = wifiNetworks.take(8).chunked(4)
                Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
                    rows.forEach { rowItems ->
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            rowItems.forEach { entry ->
                                Column(
                                    modifier = Modifier
                                        .weight(1f)
                                        .clip(RoundedCornerShape(14.dp))
                                        .clickable { onOpenWifiNetworksSheet() }
                                        .padding(vertical = 4.dp),
                                    horizontalAlignment = Alignment.CenterHorizontally,
                                    verticalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .size(56.dp)
                                            .clip(CircleShape)
                                            .background(cs.secondaryContainer),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        Icon(
                                            imageVector = Icons.Rounded.Wifi,
                                            contentDescription = entry.ssid,
                                            tint = cs.primary,
                                            modifier = Modifier.size(26.dp)
                                        )
                                    }
                                    Text(
                                        text = entry.ssid,
                                        style = MaterialTheme.typography.labelSmall,
                                        fontFamily = MonoFontFamily,
                                        color = cs.onSurfaceVariant,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        textAlign = TextAlign.Center
                                    )
                                }
                            }
                            repeat(4 - rowItems.size) {
                                Spacer(Modifier.weight(1f))
                            }
                        }
                    }
                }
            } else {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(16.dp))
                        .background(cs.surfaceContainerHigh)
                        .clickable {
                            onLoadWifiNetworks()
                            onOpenWifiNetworksSheet()
                        }
                        .padding(14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .size(48.dp)
                            .clip(CircleShape)
                            .background(cs.secondaryContainer),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Wifi,
                            contentDescription = null,
                            tint = cs.primary,
                            modifier = Modifier.size(24.dp)
                        )
                    }
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = if (isRooted) "Tap to inspect saved Wi-Fi networks" else "Root unlocks saved Wi-Fi passwords",
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = FontWeight.Medium,
                            color = cs.onSurface
                        )
                        Text(
                            text = "Includes SSIDs, security keys & wallpapers",
                            style = MaterialTheme.typography.bodySmall,
                            color = cs.onSurfaceVariant
                        )
                    }
                }
            }

            Button(
                onClick = {
                    onCreateBackupClick()
                },
                shape = CircleShape,
                colors = ButtonDefaults.buttonColors(
                    containerColor = cs.secondaryContainer,
                    contentColor = cs.onSecondaryContainer
                ),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(48.dp)
                    .testTag("special_backup_button")
            ) {
                Text(
                    text = "Backup all",
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.SemiBold
                )
            }
        }
    }
}

@Composable
internal fun ToolsWallpaperPreviewCard(
    wallpaperPreview: Bitmap?,
    wallpaperPickUri: Uri?,
    isRooted: Boolean,
    onPickWallpaper: () -> Unit
) {
    val cs = MaterialTheme.colorScheme
    Surface(
        shape = RoundedCornerShape(24.dp),
        color = cs.surfaceContainer,
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Text(
                text = "Wallpapers",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
                color = cs.onSurface
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .height(104.dp)
                        .clip(RoundedCornerShape(18.dp))
                        .background(cs.surfaceContainerHigh),
                    contentAlignment = Alignment.Center
                ) {
                    if (wallpaperPreview != null) {
                        Image(
                            bitmap = wallpaperPreview!!.asImageBitmap(),
                            contentDescription = "Current home screen wallpaper preview",
                            contentScale = ContentScale.Crop,
                            modifier = Modifier.fillMaxSize()
                        )
                        Box(
                            modifier = Modifier
                                .align(Alignment.BottomStart)
                                .padding(8.dp)
                                .clip(CircleShape)
                                .background(cs.surface)
                                .padding(horizontal = 10.dp, vertical = 3.dp)
                        ) {
                            Text(
                                text = "Home screen",
                                style = MaterialTheme.typography.labelSmall,
                                color = cs.onSurface
                            )
                        }
                    } else {
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Icon(Icons.Rounded.Wallpaper, contentDescription = null, tint = cs.primary, modifier = Modifier.size(22.dp))
                            Text("Home screen", style = MaterialTheme.typography.labelSmall, color = cs.onSurfaceVariant)
                        }
                    }
                }
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .height(104.dp)
                        .clip(RoundedCornerShape(18.dp))
                        .background(cs.surfaceContainerHigh),
                    contentAlignment = Alignment.Center
                ) {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Icon(Icons.Rounded.Lock, contentDescription = null, tint = cs.tertiary, modifier = Modifier.size(22.dp))
                        Text(
                            text = if (wallpaperPickUri != null) "Custom photo ready" else "Lock screen",
                            style = MaterialTheme.typography.labelSmall,
                            color = cs.onSurfaceVariant
                        )
                    }
                }
            }
            if (!isRooted) {
                FilledTonalButton(
                    onClick = {
                        onPickWallpaper()
                    },
                    shape = CircleShape,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(48.dp)
                        .testTag("pick_wallpaper_photo_button")
                ) {
                    Icon(Icons.Rounded.Image, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(8.dp))
                    Text(if (wallpaperPickUri != null) "Wallpaper photo selected" else "Pick wallpaper image")
                }
            }
        }
    }
}

@Composable
internal fun ToolsDeviceBtWarningBanner() {
    val vault = LocalVaultColors.current
    Surface(
        shape = RoundedCornerShape(20.dp),
        color = vault.warningContainer,
        contentColor = vault.onWarningContainer,
        modifier = Modifier.fillMaxWidth()
    ) {
        Row(
            modifier = Modifier.padding(16.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.Top
        ) {
            Icon(Icons.Rounded.WarningAmber, contentDescription = null, modifier = Modifier.size(20.dp))
            Text(
                text = "Only restore system preferences on the same Android version and ROM to avoid layout or theme glitches.",
                style = MaterialTheme.typography.bodySmall,
                color = vault.onWarningContainer
            )
        }
    }
}

@Composable
internal fun ToolsSmsRoleBanner(
    onRequestDefaultSms: () -> Unit
) {
    val cs = MaterialTheme.colorScheme
    val vault = LocalVaultColors.current
    Surface(
        shape = RoundedCornerShape(20.dp),
        color = vault.warningContainer,
        contentColor = vault.onWarningContainer,
        modifier = Modifier.fillMaxWidth()
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    text = "Temporary SMS role for restore",
                    style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold),
                    color = vault.onWarningContainer
                )
                Text(
                    text = "Android requires setting RevBackup as default SMS app temporarily to restore messages.",
                    style = MaterialTheme.typography.bodySmall,
                    color = vault.onWarningContainer.copy(alpha = 0.86f)
                )
            }
            Spacer(Modifier.width(8.dp))
            TonalPillButton(
                text = "Set default",
                containerColor = vault.onWarningContainer,
                tint = vault.warningContainer,
                onClick = onRequestDefaultSms
            )
        }
    }
}

@Composable
internal fun ToolsDeviceBackupsCard(
    focusPreset: SpecialFocusPreset,
    scopedBackups: List<SpecialBackupRecord>,
    onRunWithPermissions: (Collection<String>, () -> Unit) -> Unit,
    onLoadMessagePreviews: () -> Unit,
    onOpenMessagePreviewSheet: () -> Unit,
    onLoadCallLogPreviews: () -> Unit,
    onOpenCallLogPreviewSheet: () -> Unit,
    onRequestRestore: (SpecialBackupRecord) -> Unit,
    onRequestDeleteBackup: (SpecialBackupRecord) -> Unit,
    onShareBackup: (String) -> Unit
) {
    val cs = MaterialTheme.colorScheme
    val vault = LocalVaultColors.current
                    Surface(
    shape = RoundedCornerShape(24.dp),
    color = cs.surfaceContainer,
    modifier = Modifier.fillMaxWidth()
                    ) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = if (scopedBackups.isEmpty()) "Device backups" else "Device backups (${scopedBackups.size})",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
                color = cs.onSurface
            )
            if (focusPreset == SpecialFocusPreset.MESSAGES || focusPreset == SpecialFocusPreset.ALL) {
                TextButton(
                    onClick = {
                        onRunWithPermissions(listOf("messages")) {
                            onLoadMessagePreviews()
                            onOpenMessagePreviewSheet()
                        }
                    },
                    modifier = Modifier.testTag("messages_preview_button")
                ) {
                    Icon(Icons.Rounded.Visibility, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(4.dp))
                    Text("Preview", style = MaterialTheme.typography.labelMedium)
                }
            } else if (focusPreset == SpecialFocusPreset.CONTACTS) {
                TextButton(
                    onClick = {
                        onRunWithPermissions(listOf("call_logs")) {
                            onLoadCallLogPreviews()
                            onOpenCallLogPreviewSheet()
                        }
                    },
                    modifier = Modifier.testTag("call_logs_preview_button")
                ) {
                    Icon(Icons.Rounded.History, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(4.dp))
                    Text("Preview", style = MaterialTheme.typography.labelMedium)
                }
            }
        }

        if (scopedBackups.isEmpty()) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 22.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                Box(
                    modifier = Modifier
                        .size(80.dp)
                        .clip(CircleShape)
                        .background(cs.secondaryContainer),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = Icons.Rounded.CreateNewFolder,
                        contentDescription = null,
                        tint = cs.primary,
                        modifier = Modifier.size(36.dp)
                    )
                }
                Text(
                    text = "No local backups on device",
                    style = MaterialTheme.typography.bodyMedium,
                    color = cs.onSurfaceVariant,
                    textAlign = TextAlign.Center
                )
            }
        } else {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                scopedBackups.forEachIndexed { idx, rec ->
                    val relevantCats = if (focusPreset.scopedIds.isEmpty()) {
                        rec.categories
                    } else {
                        rec.categories.filter { it in focusPreset.scopedIds }.ifEmpty { rec.categories }
                    }
                    val friendlyTime = formatFriendlyTimestamp(rec.createdAt).ifBlank { rec.createdAt.ifBlank { "Saved backup" } }
                    val subtitleText = buildString {
                        append(relevantCats.joinToString(", ") { friendlySpecialCategoryLabel(it) })
                        if (rec.encrypted) append(" · Encrypted")
                    }
                    Surface(
                        shape = RoundedCornerShape(18.dp),
                        color = cs.surfaceContainerHigh,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(14.dp),
                            verticalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(12.dp)
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(42.dp)
                                        .clip(RoundedCornerShape(12.dp))
                                        .background(cs.secondaryContainer),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Icon(
                                        imageVector = if (rec.encrypted) Icons.Rounded.Lock else Icons.Rounded.Restore,
                                        contentDescription = null,
                                        tint = cs.onSecondaryContainer,
                                        modifier = Modifier.size(21.dp)
                                    )
                                }
                                Column(
                                    modifier = Modifier.weight(1f),
                                    verticalArrangement = Arrangement.spacedBy(2.dp)
                                ) {
                                    Text(
                                        text = friendlyTime,
                                        style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                                        color = cs.onSurface,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    Text(
                                        text = subtitleText,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = cs.onSurfaceVariant,
                                        maxLines = 2,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                            }
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Button(
                                    onClick = { onRequestRestore(rec) },
                                    shape = CircleShape,
                                    modifier = Modifier
                                        .weight(1f)
                                        .height(44.dp)
                                        .testTag("special_restore_backup_${idx}")
                                ) {
                                    Icon(Icons.Rounded.Restore, contentDescription = null, modifier = Modifier.size(18.dp))
                                    Spacer(Modifier.width(6.dp))
                                    Text("Restore", fontWeight = FontWeight.SemiBold)
                                }
                                FilledTonalIconButton(
                                    onClick = { onShareBackup(rec.ref) },
                                    colors = IconButtonDefaults.filledTonalIconButtonColors(
                                        containerColor = cs.surfaceContainerHighest,
                                        contentColor = cs.onSurface
                                    ),
                                    modifier = Modifier
                                        .size(48.dp)
                                        .testTag("special_share_backup_${idx}")
                                ) {
                                    Icon(
                                        imageVector = Icons.Rounded.Share,
                                        contentDescription = "Export or share backup ZIP",
                                        modifier = Modifier.size(20.dp)
                                    )
                                }
                                FilledTonalIconButton(
                                    onClick = { onRequestDeleteBackup(rec) },
                                    colors = IconButtonDefaults.filledTonalIconButtonColors(
                                        containerColor = cs.errorContainer,
                                        contentColor = cs.onErrorContainer
                                    ),
                                    modifier = Modifier
                                        .size(48.dp)
                                        .testTag("special_delete_backup_${idx}")
                                ) {
                                    Icon(
                                        imageVector = Icons.Rounded.DeleteOutline,
                                        contentDescription = "Delete backup snapshot",
                                        modifier = Modifier.size(20.dp)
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
internal fun ToolsCloudBackupsCard(
    hasCloudConnected: Boolean,
    onOpenCloudSetup: () -> Unit
) {
    val cs = MaterialTheme.colorScheme
    Surface(
        shape = RoundedCornerShape(24.dp),
        color = cs.surfaceContainer,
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
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
                color = cs.onSurface
            )
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 14.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                Box(
                    modifier = Modifier
                        .size(80.dp)
                        .clip(CircleShape)
                        .background(cs.secondaryContainer),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = if (hasCloudConnected) Icons.Rounded.CloudDone else Icons.Rounded.Cloud,
                        contentDescription = null,
                        tint = cs.primary,
                        modifier = Modifier.size(36.dp)
                    )
                }
                Text(
                    text = if (hasCloudConnected) {
                        "Cloud service connected for off-device backup sync"
                    } else {
                        "RevBackup is not connected with a cloud service"
                    },
                    style = MaterialTheme.typography.bodyMedium,
                    color = cs.onSurfaceVariant,
                    textAlign = TextAlign.Center
                )
                Button(
                    onClick = onOpenCloudSetup,
                    shape = CircleShape,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = cs.secondaryContainer,
                        contentColor = cs.onSecondaryContainer
                    ),
                    modifier = Modifier
                        .height(48.dp)
                        .testTag("special_connect_cloud_button")
                ) {
                    Text(
                        text = if (hasCloudConnected) "Manage cloud accounts" else "Connect a cloud account",
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.SemiBold
                    )
                }
            }
        }
    }
}
