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
fun ManageSpaceScreen(
    overview: EnvironmentOverview,
    config: AppEngineConfig,
    susfsHintDismissed: Boolean,
    onDismissSusfsHint: () -> Unit,
    onRunMaintenance: (String) -> Unit,
    onResetEngineData: (Boolean, Boolean) -> Unit,
    onBack: () -> Unit,
    breakdown: com.revbackup.app.ui.viewmodel.VaultSpaceBreakdown? = null,
    onCleanCategory: (String) -> Unit = {},
    onOpenBulkDelete: () -> Unit = {}
) {
    BackHandler(onBack = onBack)
    val cs = MaterialTheme.colorScheme
    val navBottom = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()

    val vaultBytes = breakdown?.vaultTotalBytes ?: overview.backupsSizeBytes
    val cacheBytes = breakdown?.cacheBytes ?: 0L
    val backupCategories = breakdown?.categories?.filter { it.id != "cache" } ?: listOf(
        com.revbackup.app.ui.viewmodel.VaultSpaceCategory("apps", "Apps", "", overview.backupsSizeBytes, 0),
        com.revbackup.app.ui.viewmodel.VaultSpaceCategory("messages", "Messages", "", 0L, 0),
        com.revbackup.app.ui.viewmodel.VaultSpaceCategory("calls", "Calls", "", 0L, 0),
        com.revbackup.app.ui.viewmodel.VaultSpaceCategory("folders", "Folders", "", 0L, 0),
        com.revbackup.app.ui.viewmodel.VaultSpaceCategory("wallpapers", "Wallpapers", "", 0L, 0),
        com.revbackup.app.ui.viewmodel.VaultSpaceCategory("wifi", "WiFi networks", "", 0L, 0)
    )

    var confirmResetApp by remember { mutableStateOf(false) }
    var confirmClearCache by remember { mutableStateOf(false) }
    var confirmDeleteBackups by remember { mutableStateOf(false) }
    var confirmDeleteAll by remember { mutableStateOf(false) }
    var confirmCleanOrphans by remember { mutableStateOf(false) }
    var confirmKeepLast2 by remember { mutableStateOf(false) }
    var confirmCleanCat by remember { mutableStateOf<com.revbackup.app.ui.viewmodel.VaultSpaceCategory?>(null) }
    val orphanAppsCount = breakdown?.orphanedAppsCount ?: 0
    val orphanSnapshotsCount = breakdown?.orphanedSnapshotsCount ?: 0
    val orphanBytes = breakdown?.orphanedBytes ?: 0L

    Scaffold(
        containerColor = cs.background,
        topBar = {
            SubScreenTopBar(
                title = "Manage space",
                onBack = onBack,
                actions = {
                    TextButton(onClick = onOpenBulkDelete) {
                        Text("Bulk prune", color = cs.primary, fontWeight = FontWeight.SemiBold)
                    }
                }
            )
        }
    ) { pad ->
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(pad)
                .testTag("settings_manage_space_screen"),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 10.dp, bottom = navBottom + 28.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            // 1. Backup folder location card (matches 19-00-33)
            item {
                Surface(
                    shape = RoundedCornerShape(18.dp),
                    color = cs.surfaceContainerLow,
                    border = BorderStroke(1.dp, cs.outlineVariant.copy(alpha = 0.4f)),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier.padding(16.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(14.dp)
                    ) {
                        Surface(
                            shape = RoundedCornerShape(12.dp),
                            color = cs.primaryContainer,
                            modifier = Modifier.size(42.dp)
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Icon(Icons.Rounded.Folder, null, tint = cs.onPrimaryContainer)
                            }
                        }
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "Local backups directory",
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.SemiBold
                            )
                            Text(
                                text = overview.backupsDirectory.ifBlank { "/storage/emulated/0/RevBackup" },
                                style = MaterialTheme.typography.bodySmall,
                                fontFamily = MonoFontFamily,
                                color = cs.onSurfaceVariant,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }
            }

            // 2. Reset app card
            item {
                Surface(
                    shape = RoundedCornerShape(20.dp),
                    color = cs.surfaceContainerLow,
                    border = BorderStroke(1.dp, cs.outlineVariant.copy(alpha = 0.4f)),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier.padding(18.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Text(
                            text = "Reset app",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold
                        )
                        Text(
                            text = "Clears saved preferences, schedules, and configuration without deleting your local backup files.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = cs.onSurfaceVariant
                        )
                        Button(
                            onClick = { confirmResetApp = true },
                            shape = CircleShape,
                            colors = ButtonDefaults.buttonColors(
                                containerColor = cs.errorContainer,
                                contentColor = cs.onErrorContainer
                            ),
                            modifier = Modifier.testTag("manage_space_reset_app")
                        ) {
                            Text("Reset app", fontWeight = FontWeight.SemiBold)
                        }
                    }
                }
            }

            // 3. Delete cloud cache card
            item {
                Surface(
                    shape = RoundedCornerShape(20.dp),
                    color = cs.surfaceContainerLow,
                    border = BorderStroke(1.dp, cs.outlineVariant.copy(alpha = 0.4f)),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier.padding(18.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Text(
                            text = "Clear temporary cache (${RevFormatters.formatBytes(cacheBytes)})",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold
                        )
                        Text(
                            text = "Removes local staging files, preview thumbnails, and cached indexes. Your backups remain intact.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = cs.onSurfaceVariant
                        )
                        Button(
                            onClick = { confirmClearCache = true },
                            shape = CircleShape,
                            colors = ButtonDefaults.buttonColors(
                                containerColor = cs.secondaryContainer,
                                contentColor = cs.onSecondaryContainer
                            ),
                            modifier = Modifier.testTag("manage_space_delete_cache")
                        ) {
                            Text("Clear temporary cache", fontWeight = FontWeight.SemiBold)
                        }
                    }
                }
            }

            // 3b. Smart backup retention & orphaned apps cleaner
            item {
                Surface(
                    shape = RoundedCornerShape(20.dp),
                    color = cs.surfaceContainerLow,
                    border = BorderStroke(1.dp, cs.outlineVariant.copy(alpha = 0.45f)),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier.padding(18.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Text(
                            text = "Smart backup retention",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold,
                            color = cs.onSurface
                        )
                        Text(
                            text = if (orphanAppsCount > 0) {
                                "$orphanAppsCount uninstalled app(s) have $orphanSnapshotsCount leftover backup(s) (${RevFormatters.formatBytes(orphanBytes)}). Protected/locked snapshots are always preserved."
                            } else {
                                "No leftover backups for uninstalled apps. Trim older snapshots per app while keeping protected ones safe."
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = cs.onSurfaceVariant
                        )
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            FilledTonalButton(
                                onClick = { confirmCleanOrphans = true },
                                enabled = orphanSnapshotsCount > 0,
                                shape = CircleShape,
                                modifier = Modifier
                                    .weight(1f)
                                    .testTag("manage_space_clean_orphans")
                            ) {
                                Text("Clean uninstalled", maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                            OutlinedButton(
                                onClick = { confirmKeepLast2 = true },
                                shape = CircleShape,
                                modifier = Modifier
                                    .weight(1f)
                                    .testTag("manage_space_keep_last_2")
                            ) {
                                Text("Keep last 2 / app", maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                        }
                    }
                }
            }

            // 4. Delete backup files card (Material 3 errorContainer + per-category clean)
            item {
                Surface(
                    shape = RoundedCornerShape(20.dp),
                    color = cs.errorContainer,
                    border = BorderStroke(1.dp, cs.error.copy(alpha = 0.35f)),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier.padding(18.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Text(
                            text = "Delete backup files (${RevFormatters.formatBytes(vaultBytes)})",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold,
                            color = cs.onErrorContainer
                        )
                        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            backupCategories.forEach { cat ->
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text(
                                        text = cat.title,
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = cs.onErrorContainer.copy(alpha = 0.9f),
                                        modifier = Modifier.weight(1f)
                                    )
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                                    ) {
                                        Text(
                                            text = RevFormatters.formatBytes(cat.bytes),
                                            style = MaterialTheme.typography.bodyMedium,
                                            fontFamily = MonoFontFamily,
                                            fontWeight = FontWeight.Medium,
                                            color = cs.onErrorContainer
                                        )
                                        if (cat.bytes > 0L) {
                                            IconButton(
                                                onClick = { confirmCleanCat = cat },
                                                modifier = Modifier
                                                    .minimumInteractiveComponentSize()
                                                    .testTag("manage_space_clean_${cat.id}")
                                            ) {
                                                Icon(
                                                    imageVector = Icons.Rounded.DeleteOutline,
                                                    contentDescription = "Delete ${cat.title} backups",
                                                    tint = cs.error,
                                                    modifier = Modifier.size(18.dp)
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                        }
                        Spacer(Modifier.height(4.dp))
                        Button(
                            onClick = { confirmDeleteBackups = true },
                            shape = CircleShape,
                            colors = ButtonDefaults.buttonColors(
                                containerColor = cs.error,
                                contentColor = cs.onError
                            ),
                            modifier = Modifier.testTag("manage_space_delete_backups")
                        ) {
                            Text("Delete all backup files", fontWeight = FontWeight.Bold)
                        }
                    }
                }
            }

            // 5. Delete all data card (Material 3 error surface)
            item {
                Surface(
                    shape = RoundedCornerShape(20.dp),
                    color = cs.error,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier.padding(18.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Text(
                            text = "Delete all data",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold,
                            color = cs.onError
                        )
                        Text(
                            text = "Permanently deletes all local backup files, cached data, and app settings.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = cs.onError.copy(alpha = 0.9f)
                        )
                        Button(
                            onClick = { confirmDeleteAll = true },
                            shape = CircleShape,
                            colors = ButtonDefaults.buttonColors(
                                containerColor = cs.onError,
                                contentColor = cs.error
                            ),
                            modifier = Modifier.testTag("manage_space_delete_all")
                        ) {
                            Text("Delete all data", fontWeight = FontWeight.Bold)
                        }
                    }
                }
            }
        }
    }

    if (confirmResetApp) {
        DestructiveConfirmDialog(
            title = "Reset app configuration?",
            message = "Resets engine settings and schedules. Local backup files will be kept.",
            confirmLabel = "Reset app",
            onConfirm = {
                onResetEngineData(true, false)
                confirmResetApp = false
            },
            onDismiss = { confirmResetApp = false }
        )
    }

    if (confirmCleanOrphans) {
        DestructiveConfirmDialog(
            title = "Clean uninstalled app backups?",
            message = "Deletes $orphanSnapshotsCount unprotected backup(s) across $orphanAppsCount uninstalled app(s) (${RevFormatters.formatBytes(orphanBytes)}). Locked or pinned snapshots remain safe.",
            confirmLabel = "Clean uninstalled",
            onConfirm = {
                onCleanCategory("orphans")
                confirmCleanOrphans = false
            },
            onDismiss = { confirmCleanOrphans = false }
        )
    }

    if (confirmKeepLast2) {
        DestructiveConfirmDialog(
            title = "Keep only last 2 backups per app?",
            message = "Deletes older unprotected app snapshots beyond the newest 2 per app. Locked or pinned snapshots are never deleted.",
            confirmLabel = "Trim older backups",
            onConfirm = {
                onCleanCategory("apps_keep_2")
                confirmKeepLast2 = false
            },
            onDismiss = { confirmKeepLast2 = false }
        )
    }

    if (confirmClearCache) {
        DestructiveConfirmDialog(
            title = "Clear temporary cache?",
            message = "Frees ${RevFormatters.formatBytes(cacheBytes)} of temporary cache. Your backups remain safe.",
            confirmLabel = "Clear cache",
            onConfirm = {
                onCleanCategory("cache")
                confirmClearCache = false
            },
            onDismiss = { confirmClearCache = false }
        )
    }

    confirmCleanCat?.let { cat ->
        DestructiveConfirmDialog(
            title = "Delete ${cat.title} backups?",
            message = "Permanently removes ${RevFormatters.formatBytes(cat.bytes)} of local ${cat.title.lowercase()} backups.",
            confirmLabel = "Delete ${cat.title}",
            onConfirm = {
                onCleanCategory(cat.id)
                confirmCleanCat = null
            },
            onDismiss = { confirmCleanCat = null }
        )
    }

    if (confirmDeleteBackups) {
        DestructiveConfirmDialog(
            title = "Delete all local backup files?",
            message = "This permanently removes ${RevFormatters.formatBytes(vaultBytes)} of local backups across Apps, Messages, Calls, Folders, Wallpapers, and Wi-Fi.",
            confirmLabel = "Delete backup files",
            onConfirm = {
                onResetEngineData(false, true)
                confirmDeleteBackups = false
            },
            onDismiss = { confirmDeleteBackups = false }
        )
    }

    if (confirmDeleteAll) {
        DestructiveConfirmDialog(
            title = "Delete all RevBackup data?",
            message = "Permanently wipes all local backups, cache, and configuration. This cannot be undone.",
            confirmLabel = "Delete everything",
            onConfirm = {
                onCleanCategory("cache")
                onResetEngineData(true, true)
                confirmDeleteAll = false
            },
            onDismiss = { confirmDeleteAll = false }
        )
    }
}

