package com.revbackup.app.ui.screens

import android.graphics.Bitmap
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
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
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.FolderOpen
import androidx.compose.material.icons.rounded.Fullscreen
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.PhotoLibrary
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Wallpaper
import androidx.compose.material.icons.rounded.Wifi
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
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
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.revbackup.app.ui.components.DestructiveConfirmDialog
import com.revbackup.app.ui.components.VaultCard
import com.revbackup.app.ui.components.WifiBatchRestoreNoticeCard
import com.revbackup.app.ui.theme.LocalIsM3Expressive
import com.revbackup.app.ui.theme.emphasizedTypography
import com.revbackup.core.api.RevFormatters
import com.revbackup.core.model.SpecialBackupRecord
import com.revbackup.core.model.WifiNetworkEntry


@Composable
internal fun WallpapersFlowScreen(
    backups: List<SpecialBackupRecord>,
    wallpaperPreview: Bitmap?,
    isRooted: Boolean,
    hasCloudConnected: Boolean,
    onOpenCloudSetup: () -> Unit,
    onBack: () -> Unit,
    onRefresh: () -> Unit,
    onStartBackup: (List<String>, String, String, Boolean, Uri?) -> Unit,
    onStartRestore: (String, List<String>, String) -> Unit,
    onDeleteBackup: (String) -> Unit,
    onOpenWallpaperViewer: (Bitmap?) -> Unit = {}
) {
    val cs = MaterialTheme.colorScheme
    var inspectedBackup by remember { mutableStateOf<SpecialBackupRecord?>(null) }
    var showSetDialog by remember { mutableStateOf(false) }
    var showBackupSheet by remember { mutableStateOf(false) }
    var pickedUri by remember { mutableStateOf<Uri?>(null) }
    var pendingDelete by remember { mutableStateOf<SpecialBackupRecord?>(null) }

    val photoPicker = rememberLauncherForActivityResult(
        ActivityResultContracts.PickVisualMedia()
    ) { uri ->
        if (uri != null) {
            pickedUri = uri
            showBackupSheet = true
        }
    }

    BackHandler(enabled = inspectedBackup != null) {
        inspectedBackup = null
    }

    if (inspectedBackup != null) {
        val rec = inspectedBackup!!
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Color.Black)
        ) {
            if (wallpaperPreview != null) {
                Image(
                    bitmap = wallpaperPreview.asImageBitmap(),
                    contentDescription = "Wallpaper backup preview",
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize()
                )
            } else {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(
                            Brush.verticalGradient(
                                listOf(cs.primaryContainer, cs.background)
                            )
                        ),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Wallpaper,
                        contentDescription = null,
                        tint = cs.primary,
                        modifier = Modifier.size(64.dp)
                    )
                }
            }

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .statusBarsPadding()
                    .padding(16.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Surface(
                    onClick = { inspectedBackup = null },
                    shape = CircleShape,
                    color = cs.surface.copy(alpha = 0.72f),
                    modifier = Modifier.size(44.dp)
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(Icons.AutoMirrored.Rounded.ArrowBack, "Close preview", tint = cs.onSurface)
                    }
                }
                Surface(
                    onClick = { pendingDelete = rec },
                    shape = CircleShape,
                    color = cs.errorContainer.copy(alpha = 0.85f),
                    modifier = Modifier.size(44.dp)
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(Icons.Rounded.DeleteOutline, "Delete wallpaper", tint = cs.onErrorContainer)
                    }
                }
            }

            FloatingActionButton(
                onClick = { showSetDialog = true },
                containerColor = cs.primary,
                contentColor = cs.onPrimary,
                shape = CircleShape,
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .navigationBarsPadding()
                    .padding(24.dp)
            ) {
                Icon(Icons.Rounded.Check, contentDescription = "Set wallpaper")
            }
        }

        if (showSetDialog) {
            val isM3Expressive = LocalIsM3Expressive.current
            AlertDialog(
                onDismissRequest = { showSetDialog = false },
                shape = RoundedCornerShape(28.dp),
                containerColor = if (isM3Expressive) cs.surfaceContainerHigh else cs.surfaceContainerLow,
                title = {
                    Text(
                        text = "Set wallpaper",
                        style = if (isM3Expressive) MaterialTheme.emphasizedTypography.titleLarge
                        else MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.SemiBold)
                    )
                },
                text = {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        listOf("Home screen", "Lock screen", "Both").forEach { target ->
                            Surface(
                                onClick = {
                                    showSetDialog = false
                                    inspectedBackup = null
                                    onStartRestore(rec.ref, listOf("wallpaper"), "")
                                },
                                shape = RoundedCornerShape(14.dp),
                                color = cs.surfaceContainerHigh,
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Text(
                                    text = target,
                                    style = MaterialTheme.typography.bodyLarge,
                                    color = cs.onSurface,
                                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 14.dp)
                                )
                            }
                        }
                    }
                },
                confirmButton = {},
                dismissButton = {
                    TextButton(onClick = { showSetDialog = false }) { Text("Cancel") }
                }
            )
        }
    } else {
        Scaffold(
            containerColor = cs.background,
            topBar = {
                FlowScreenTopBar(
                    title = "Wallpapers backup",
                    onBack = onBack,
                    trailing = {
                        IconButton(
                            onClick = { onOpenWallpaperViewer(wallpaperPreview) },
                            modifier = Modifier.testTag("wallpaper_open_fullscreen_viewer")
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Fullscreen,
                                contentDescription = "Open fullscreen wallpaper viewer",
                                tint = cs.onSurfaceVariant
                            )
                        }
                    }
                )
            }
        ) { pad ->
            LazyColumn(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(pad),
                contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 32.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp)
            ) {
                // Split Home | Lock Currently Applied Preview Card
                item {
                    VaultCard(
                        containerColor = cs.surfaceContainer,
                        contentPadding = PaddingValues(18.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(14.dp),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Box(
                                modifier = Modifier
                                    .width(196.dp)
                                    .aspectRatio(0.68f)
                                    .clip(RoundedCornerShape(20.dp))
                                    .border(1.5.dp, cs.outlineVariant, RoundedCornerShape(20.dp))
                                    .background(cs.surfaceContainerHigh)
                            ) {
                                if (wallpaperPreview != null) {
                                    Image(
                                        bitmap = wallpaperPreview.asImageBitmap(),
                                        contentDescription = "Current wallpaper preview",
                                        contentScale = ContentScale.Crop,
                                        modifier = Modifier.fillMaxSize()
                                    )
                                } else {
                                    Box(
                                        modifier = Modifier
                                            .fillMaxSize()
                                            .background(
                                                Brush.linearGradient(
                                                    listOf(cs.primaryContainer, cs.surfaceContainerHighest)
                                                )
                                            ),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        Icon(
                                            imageVector = Icons.Rounded.Wallpaper,
                                            contentDescription = null,
                                            tint = cs.primary,
                                            modifier = Modifier.size(44.dp)
                                        )
                                    }
                                }
                                // Subtle center split divider
                                Box(
                                    modifier = Modifier
                                        .align(Alignment.Center)
                                        .width(1.5.dp)
                                        .fillMaxHeight()
                                        .background(Color.White.copy(alpha = 0.45f))
                                )
                                Row(
                                    modifier = Modifier
                                        .align(Alignment.TopCenter)
                                        .fillMaxWidth()
                                        .padding(top = 10.dp),
                                    horizontalArrangement = Arrangement.SpaceEvenly
                                ) {
                                    Surface(shape = CircleShape, color = Color.Black.copy(alpha = 0.5f)) {
                                        Text(
                                            text = "Home",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = Color.White,
                                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                                        )
                                    }
                                    Surface(shape = CircleShape, color = Color.Black.copy(alpha = 0.5f)) {
                                        Text(
                                            text = "Lock",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = Color.White,
                                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                                        )
                                    }
                                }
                            }

                            Text(
                                text = "Currently applied",
                                style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold),
                                color = cs.onSurface
                            )

                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                FilledTonalButton(
                                    onClick = onRefresh,
                                    shape = CircleShape,
                                    colors = ButtonDefaults.filledTonalButtonColors(
                                        containerColor = cs.primaryContainer,
                                        contentColor = cs.onPrimaryContainer
                                    ),
                                    modifier = Modifier
                                        .weight(1f)
                                        .height(44.dp)
                                ) {
                                    Icon(Icons.Rounded.Refresh, null, modifier = Modifier.size(16.dp))
                                    Spacer(Modifier.width(6.dp))
                                    Text("Refresh", fontWeight = FontWeight.SemiBold, maxLines = 1)
                                }
                                FilledTonalButton(
                                    onClick = {
                                        if (isRooted || wallpaperPreview != null) {
                                            pickedUri = null
                                            showBackupSheet = true
                                        } else {
                                            photoPicker.launch(
                                                PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
                                            )
                                        }
                                    },
                                    shape = CircleShape,
                                    colors = ButtonDefaults.filledTonalButtonColors(
                                        containerColor = cs.primaryContainer,
                                        contentColor = cs.onPrimaryContainer
                                    ),
                                    modifier = Modifier
                                        .weight(1f)
                                        .height(44.dp)
                                ) {
                                    Icon(Icons.Rounded.Add, null, modifier = Modifier.size(16.dp))
                                    Spacer(Modifier.width(6.dp))
                                    Text("Backup", fontWeight = FontWeight.SemiBold, maxLines = 1)
                                }
                            }

                            if (!isRooted) {
                                TextButton(
                                    onClick = {
                                        photoPicker.launch(
                                            PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
                                        )
                                    }
                                ) {
                                    Icon(Icons.Rounded.PhotoLibrary, null, modifier = Modifier.size(16.dp))
                                    Spacer(Modifier.width(6.dp))
                                    Text("Pick image from gallery")
                                }
                            }
                        }
                    }
                }

                // Device backups card with thumbnail + Manage
                item {
                    VaultCard(
                        containerColor = cs.surfaceContainer,
                        contentPadding = PaddingValues(18.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                            Text(
                                text = "Device backups (${backups.size})",
                                style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold),
                                color = cs.onSurface,
                                textAlign = TextAlign.Center,
                                modifier = Modifier.fillMaxWidth()
                            )
                            if (backups.isEmpty()) {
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
                                LazyRow(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                    items(backups, key = { it.ref }) { rec ->
                                        Box(
                                            modifier = Modifier
                                                .size(width = 78.dp, height = 112.dp)
                                                .clip(RoundedCornerShape(14.dp))
                                                .background(cs.surfaceContainerHigh)
                                                .clickable { inspectedBackup = rec },
                                            contentAlignment = Alignment.Center
                                        ) {
                                            if (wallpaperPreview != null) {
                                                Image(
                                                    bitmap = wallpaperPreview.asImageBitmap(),
                                                    contentDescription = "Saved wallpaper",
                                                    contentScale = ContentScale.Crop,
                                                    modifier = Modifier.fillMaxSize()
                                                )
                                            } else {
                                                Icon(Icons.Rounded.Wallpaper, null, tint = cs.primary, modifier = Modifier.size(28.dp))
                                            }
                                            Surface(
                                                color = Color.Black.copy(alpha = 0.55f),
                                                shape = RoundedCornerShape(topStart = 8.dp),
                                                modifier = Modifier.align(Alignment.BottomEnd)
                                            ) {
                                                Text(
                                                    text = RevFormatters.formatBytes(rec.sizeBytes),
                                                    style = MaterialTheme.typography.labelSmall,
                                                    color = Color.White,
                                                    modifier = Modifier.padding(horizontal = 5.dp, vertical = 2.dp)
                                                )
                                            }
                                        }
                                    }
                                }
                                HorizontalDivider(color = cs.outlineVariant)
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clip(RoundedCornerShape(10.dp))
                                        .clickable { inspectedBackup = backups.first() }
                                        .padding(vertical = 6.dp),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text(
                                        text = "Manage",
                                        style = MaterialTheme.typography.titleSmall,
                                        color = cs.onSurface
                                    )
                                    Icon(Icons.AutoMirrored.Rounded.KeyboardArrowRight, null, tint = cs.onSurfaceVariant)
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

    if (showBackupSheet) {
        BackupLocationSheet(
            hasCloudConnected = hasCloudConnected,
            onOpenCloudSetup = onOpenCloudSetup,
            onConfirm = { destId, pass ->
                showBackupSheet = false
                onStartBackup(listOf("wallpaper"), pass, destId, true, pickedUri)
            },
            onDismiss = { showBackupSheet = false }
        )
    }

    pendingDelete?.let { rec ->
        DestructiveConfirmDialog(
            title = "Delete wallpaper backup?",
            message = "Permanently delete this wallpaper backup from device?",
            confirmLabel = "Delete",
            onConfirm = {
                onDeleteBackup(rec.ref)
                if (inspectedBackup?.ref == rec.ref) inspectedBackup = null
                pendingDelete = null
            },
            onDismiss = { pendingDelete = null }
        )
    }
}

/**
 * Wi-Fi Networks Backup & Restore Dashboard.
 */

@Composable
internal fun WifiFlowScreen(
    backups: List<SpecialBackupRecord>,
    wifiNetworks: List<WifiNetworkEntry>,
    isRooted: Boolean,
    hasCloudConnected: Boolean,
    wifiBatchNoticeDismissed: Boolean = false,
    onDismissWifiBatchNotice: () -> Unit = {},
    onOpenCloudSetup: () -> Unit,
    onBack: () -> Unit,
    onLoadWifiNetworks: () -> Unit,
    onStartBackup: (List<String>, String, String, Boolean, Uri?) -> Unit,
    onStartRestore: (String, List<String>, String) -> Unit,
    onDeleteBackup: (String) -> Unit
) {
    val cs = MaterialTheme.colorScheme
    var showBackupSheet by remember { mutableStateOf(false) }
    var pendingDeleteAll by remember { mutableStateOf(false) }

    LaunchedEffect(isRooted) {
        if (isRooted) onLoadWifiNetworks()
    }

    Scaffold(
        containerColor = cs.background,
        topBar = {
            FlowScreenTopBar(
                title = "WiFi networks backup",
                onBack = onBack
            )
        }
    ) { pad ->
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(pad),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 32.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            if (!isRooted && !wifiBatchNoticeDismissed) {
                item(key = "wifi_batch_notice") {
                    WifiBatchRestoreNoticeCard(
                        onDismiss = onDismissWifiBatchNotice
                    )
                }
            }

            // WiFi networks on device card
            item {
                VaultCard(
                    containerColor = cs.surfaceContainer,
                    contentPadding = PaddingValues(18.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(14.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(
                            text = "WiFi networks on device (${wifiNetworks.size})",
                            style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold),
                            color = cs.onSurface,
                            textAlign = TextAlign.Center
                        )

                        if (!isRooted) {
                            Text(
                                text = "Root access is required on Android to read and restore saved Wi-Fi credentials.",
                                style = MaterialTheme.typography.bodySmall,
                                color = cs.onSurfaceVariant,
                                textAlign = TextAlign.Center
                            )
                        } else if (wifiNetworks.isNotEmpty()) {
                            LazyRow(
                                horizontalArrangement = Arrangement.spacedBy(14.dp),
                                contentPadding = PaddingValues(horizontal = 4.dp)
                            ) {
                                items(wifiNetworks, key = { it.ssid + "_" + it.security }) { net ->
                                    Column(
                                        horizontalAlignment = Alignment.CenterHorizontally,
                                        verticalArrangement = Arrangement.spacedBy(6.dp),
                                        modifier = Modifier.width(68.dp)
                                    ) {
                                        Box(
                                            modifier = Modifier
                                                .size(48.dp)
                                                .clip(CircleShape)
                                                .background(cs.primary),
                                            contentAlignment = Alignment.Center
                                        ) {
                                            Icon(
                                                imageVector = Icons.Rounded.Wifi,
                                                contentDescription = net.ssid,
                                                tint = cs.onPrimary,
                                                modifier = Modifier.size(24.dp)
                                            )
                                        }
                                        Text(
                                            text = net.ssid.ifBlank { "Hidden" },
                                            style = MaterialTheme.typography.labelMedium,
                                            color = cs.onSurface,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                            textAlign = TextAlign.Center
                                        )
                                    }
                                }
                            }
                        } else {
                            Text(
                                text = "Tap Backup all to read saved Wi-Fi configs from system store.",
                                style = MaterialTheme.typography.bodySmall,
                                color = cs.onSurfaceVariant,
                                textAlign = TextAlign.Center
                            )
                        }

                        FilledTonalButton(
                            onClick = { showBackupSheet = true },
                            enabled = isRooted,
                            shape = CircleShape,
                            colors = ButtonDefaults.filledTonalButtonColors(
                                containerColor = cs.primaryContainer,
                                contentColor = cs.onPrimaryContainer
                            ),
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(46.dp)
                        ) {
                            Text("Backup all", fontWeight = FontWeight.SemiBold)
                        }
                    }
                }
            }

            // Device backups card
            item {
                VaultCard(
                    containerColor = cs.surfaceContainer,
                    contentPadding = PaddingValues(18.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(14.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(
                            text = "Device backups (${backups.size})",
                            style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold),
                            color = cs.onSurface
                        )
                        if (backups.isEmpty()) {
                            Icon(Icons.Rounded.FolderOpen, null, tint = cs.onSurfaceVariant, modifier = Modifier.size(28.dp))
                            Text(
                                text = "No local backups on device",
                                style = MaterialTheme.typography.bodySmall,
                                color = cs.onSurfaceVariant
                            )
                        } else {
                            val latest = backups.first()
                            Text(
                                text = "${formatDateTime(latest.createdAt)} · ${RevFormatters.formatBytes(latest.sizeBytes)}",
                                style = MaterialTheme.typography.bodySmall,
                                color = cs.onSurfaceVariant
                            )
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                FilledTonalButton(
                                    onClick = { pendingDeleteAll = true },
                                    shape = CircleShape,
                                    colors = ButtonDefaults.filledTonalButtonColors(
                                        containerColor = cs.errorContainer,
                                        contentColor = cs.onErrorContainer
                                    ),
                                    modifier = Modifier
                                        .weight(1f)
                                        .height(44.dp)
                                ) {
                                    Text("Delete all", fontWeight = FontWeight.SemiBold, maxLines = 1)
                                }
                                FilledTonalButton(
                                    onClick = { onStartRestore(latest.ref, listOf("wifi"), "") },
                                    enabled = isRooted,
                                    shape = CircleShape,
                                    colors = ButtonDefaults.filledTonalButtonColors(
                                        containerColor = cs.primaryContainer,
                                        contentColor = cs.onPrimaryContainer
                                    ),
                                    modifier = Modifier
                                        .weight(1f)
                                        .height(44.dp)
                                ) {
                                    Text("Restore all", fontWeight = FontWeight.SemiBold, maxLines = 1)
                                }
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

    if (showBackupSheet) {
        BackupLocationSheet(
            hasCloudConnected = hasCloudConnected,
            onOpenCloudSetup = onOpenCloudSetup,
            onConfirm = { destId, pass ->
                showBackupSheet = false
                onStartBackup(listOf("wifi"), pass, destId, true, null)
            },
            onDismiss = { showBackupSheet = false }
        )
    }

    if (pendingDeleteAll) {
        DestructiveConfirmDialog(
            title = "Delete all Wi-Fi backups?",
            message = "Permanently delete all ${backups.size} local Wi-Fi backups?",
            confirmLabel = "Delete all",
            onConfirm = {
                backups.forEach { onDeleteBackup(it.ref) }
                pendingDeleteAll = false
            },
            onDismiss = { pendingDeleteAll = false }
        )
    }
}
