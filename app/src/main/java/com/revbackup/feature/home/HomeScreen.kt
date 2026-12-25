package com.revbackup.app.ui.screens

import android.os.Build
import android.os.Environment
import android.os.StatFs
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.clickable
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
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
import com.revbackup.core.model.OperationProgress
import com.revbackup.core.model.ShizukuStatus
import com.revbackup.core.model.SpecialBackupRecord
import com.revbackup.core.model.SpecialCategoryInfo
import com.revbackup.app.ui.components.*
import com.revbackup.app.ui.theme.LocalVaultColors
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.path
import androidx.compose.ui.text.PlatformTextStyle
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.sp
import androidx.compose.foundation.interaction.MutableInteractionSource
import com.revbackup.app.ui.theme.LocalDynamicColor
import com.revbackup.app.ui.theme.LocalThemeStyle
import com.revbackup.app.ui.theme.emphasizedTypography
import com.revbackup.app.ui.theme.opticalInnerRadius
import com.revbackup.app.ui.theme.pressBounce
import com.revbackup.app.ui.theme.rememberPressMorphShape
import com.revbackup.app.ui.theme.rememberRevHaptics
import com.revbackup.app.ui.theme.tabular

enum class HomeDestination {
    APPS,
    APPS_QUICK_ACTIONS,
    APPS_SEARCH,
    APPS_UPDATED,
    APPS_UNBACKED,
    APPS_NOT_INSTALLED,
    GLOBAL_SEARCH,
    BACKUP_ALL_APPS,
    RESTORE_ALL_DEVICE,
    RESTORE_ALL_CLOUD,
    SPECIAL_MESSAGES,
    SPECIAL_CONTACTS,
    SPECIAL_CALENDAR,
    SPECIAL_WALLPAPER,
    SPECIAL_WIFI,
    SPECIAL_DEVICE_BT,
    RESTORE_MESSAGES,
    RESTORE_CONTACTS,
    RESTORE_WALLPAPER,
    RESTORE_WIFI,
    RESTORE_FOLDERS,
    PATHS,
    ADB_TREE,
    SYS_MOUNT,
    MIGRATE,
    CLOUD,
    STORAGE_LOCATION,
    ACTIVITY_LOG,
    SETTINGS
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)
@Composable
fun HomeScreen(
    overview: EnvironmentOverview,
    userAppsCount: Int,
    backedUpAppsCount: Int,
    unbackedUserAppsCount: Int,
    notInstalledBackedUpCount: Int = 0,
    updatedAppsCount: Int = 0,
    destinationsCount: Int,
    mountsCount: Int,
    specialCategories: List<SpecialCategoryInfo> = emptyList(),
    specialBackups: List<SpecialBackupRecord> = emptyList(),
    lastBackupAt: String? = null,
    activeOps: List<OperationProgress>,
    shizukuStatus: ShizukuStatus = ShizukuStatus(),
    healthReport: BackupHealthReport? = null,
    isScanningHealth: Boolean = false,
    onRunHealthScan: () -> Unit = {},
    onClearHealthReport: () -> Unit = {},
    onRequestShizuku: () -> Unit = {},
    onRefresh: () -> Unit,
    onQuickBackup: (onlyMissing: Boolean) -> Unit,
    onVerifyAllBackups: () -> Unit = {},
    onNavigate: (HomeDestination) -> Unit,
    onCancelOp: (String) -> Unit,
    onDismissOp: (String) -> Unit,
    onInspectProgress: () -> Unit,
    pinnedQuickActions: Set<String> = emptySet(),
    onRunPinnedAction: (String) -> Unit = {},
    onAutoRequestShizukuOnce: () -> Unit = {}
) {
    val vault = LocalVaultColors.current
    val cs = MaterialTheme.colorScheme
    val context = LocalContext.current
    val haptics = rememberRevHaptics()
    val isEmeraldTheme = LocalThemeStyle.current.usesEmeraldDesign && !LocalDynamicColor.current
    val scope = rememberCoroutineScope()

    var isRefreshing by remember { mutableStateOf(false) }
    var showQuickBackupSheet by remember { mutableStateOf(false) }
    var showHealthSheet by remember { mutableStateOf(false) }

    val storageStats = remember(overview.freeStorageBytes) {
        runCatching {
            val stat = StatFs(Environment.getExternalStorageDirectory().path)
            val total = stat.totalBytes.coerceAtLeast(1L)
            val free = stat.availableBytes.coerceIn(0L, total)
            val used = (total - free).coerceAtLeast(0L)
            Triple(free, total, (used.toFloat() / total.toFloat()).coerceIn(0.02f, 0.98f))
        }.getOrElse {
            val free = overview.freeStorageBytes.coerceAtLeast(1L)
            Triple(free, (free * 2L).coerceAtLeast(1L), 0.5f)
        }
    }

    val usedPctLabel = remember(storageStats) {
        String.format(java.util.Locale.US, "%.1f%% used", storageStats.third * 100f)
    }
    val pendingCount = (unbackedUserAppsCount + updatedAppsCount).coerceAtLeast(0)

    LaunchedEffect(overview.abi, overview.isRooted, shizukuStatus.running, shizukuStatus.permissionGranted) {
        if (overview.abi.isNotBlank() && !overview.isRooted && shizukuStatus.running && !shizukuStatus.permissionGranted) {
            onAutoRequestShizukuOnce()
        }
    }

    PullToRefreshBox(
        isRefreshing = isRefreshing,
        onRefresh = {
            scope.launch {
                isRefreshing = true
                onRefresh()
                delay(420)
                isRefreshing = false
            }
        },
        modifier = Modifier.fillMaxSize()
    ) {
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .testTag("home_screen_list"),
            contentPadding = PaddingValues(
                start = if (isEmeraldTheme) 12.dp else 16.dp,
                end = if (isEmeraldTheme) 12.dp else 16.dp,
                top = 8.dp,
                bottom = 24.dp
            ),
            verticalArrangement = Arrangement.spacedBy(if (isEmeraldTheme) 20.dp else 22.dp)
        ) {
            // 1. Top App Bar: centered wordmark header, used by every theme
            run {
                item {
                    val badgeLabel = when {
                        overview.isRooted -> "ROOTED"
                        shizukuStatus.permissionGranted -> "SHIZUKU"
                        else -> "STANDARD"
                    }
                    Row(
                        modifier = Modifier
                            .animateItem()
                            .fillMaxWidth()
                            .padding(top = 4.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Spacer(modifier = Modifier.size(width = 52.dp, height = 40.dp))

                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(3.dp)
                        ) {
                            Text(
                                text = buildAnnotatedString {
                                    withStyle(
                                        SpanStyle(
                                            color = cs.onSurface,
                                            fontWeight = FontWeight.Bold
                                        )
                                    ) { append("REV") }
                                    withStyle(
                                        SpanStyle(
                                            color = cs.primary,
                                            fontWeight = FontWeight.Bold
                                        )
                                    ) { append("BACKUP") }
                                },
                                style = MaterialTheme.typography.titleLarge.copy(
                                    fontSize = 22.sp,
                                    lineHeight = 26.sp,
                                    letterSpacing = 0.5.sp,
                                    platformStyle = PlatformTextStyle(includeFontPadding = false)
                                ),
                                maxLines = 1
                            )
                            if (isEmeraldTheme) Surface(
                                shape = RoundedCornerShape(3.5.dp),
                                color = cs.primary,
                                modifier = Modifier.height(15.dp)
                            ) {
                                Box(
                                    contentAlignment = Alignment.Center,
                                    modifier = Modifier.padding(horizontal = 6.dp)
                                ) {
                                    Text(
                                        text = badgeLabel,
                                        color = cs.onPrimary,
                                        style = TextStyle(
                                            fontFamily = MaterialTheme.typography.labelSmall.fontFamily,
                                            fontSize = 8.5.sp,
                                            lineHeight = 9.5.sp,
                                            fontWeight = FontWeight.Bold,
                                            letterSpacing = 1.9.sp,
                                            platformStyle = PlatformTextStyle(includeFontPadding = false)
                                        ),
                                        maxLines = 1
                                    )
                                }
                            }
                        }

                        val searchSource = remember { MutableInteractionSource() }
                        Surface(
                            onClick = {
                                haptics.click()
                                onNavigate(HomeDestination.GLOBAL_SEARCH)
                            },
                            interactionSource = searchSource,
                            shape = CircleShape,
                            color = cs.surfaceContainer,
                            modifier = Modifier
                                .minimumInteractiveComponentSize()
                                .size(width = 52.dp, height = 40.dp)
                                .pressBounce(searchSource, 0.92f)
                                .testTag("home_search_button")
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Icon(
                                    imageVector = Icons.Rounded.Search,
                                    contentDescription = "Search apps, backups & settings",
                                    tint = cs.onSurface,
                                    modifier = Modifier.size(21.dp)
                                )
                            }
                        }
                    }
                }
            }

            // Active Operation Banner (only visible during active task)
            if (activeOps.isNotEmpty()) {
                item {
                    HomeActiveOperationBanner(
                        primaryOp = activeOps.first(),
                        isEmeraldTheme = isEmeraldTheme,
                        onInspectProgress = onInspectProgress,
                        onCancelOp = onCancelOp,
                        onDismissOp = onDismissOp,
                        modifier = Modifier.animateItem()
                    )
                }
            }

            // Shared category & status metadata
            val tiles = listOf(
                ExpressiveBentoTileSpec(
                    title = "Apps",
                    icon = Icons.Rounded.Android,
                    tint = vault.tintApps,
                    isCircleIcon = true,
                    tag = "cat_apps",
                    dest = HomeDestination.APPS
                ),
                ExpressiveBentoTileSpec(
                    title = "Messages",
                    icon = Icons.Rounded.Chat,
                    tint = vault.tintMessages,
                    isCircleIcon = false,
                    tag = "cat_messages",
                    dest = HomeDestination.SPECIAL_MESSAGES
                ),
                ExpressiveBentoTileSpec(
                    title = "Call Logs",
                    icon = if (isEmeraldTheme) CompactCallLogsIcon else Icons.Rounded.Call,
                    tint = vault.tintContacts,
                    isCircleIcon = true,
                    tag = "cat_contacts",
                    dest = HomeDestination.SPECIAL_CONTACTS
                ),
                ExpressiveBentoTileSpec(
                    title = "Folders",
                    icon = Icons.Rounded.Folder,
                    tint = vault.tintPaths,
                    isCircleIcon = false,
                    tag = "cat_folders",
                    dest = HomeDestination.PATHS
                ),
                ExpressiveBentoTileSpec(
                    title = "Wallpapers",
                    icon = if (isEmeraldTheme) Icons.Rounded.Image else Icons.Rounded.Wallpaper,
                    tint = vault.tintWallpaper,
                    isCircleIcon = true,
                    tag = "cat_wallpapers",
                    dest = HomeDestination.SPECIAL_WALLPAPER
                ),
                ExpressiveBentoTileSpec(
                    title = "WiFi",
                    icon = if (isEmeraldTheme) CompactWifiWedgeIcon else Icons.Rounded.Wifi,
                    tint = vault.tintWifi,
                    isCircleIcon = false,
                    tag = "cat_wifi",
                    dest = HomeDestination.SPECIAL_WIFI
                )
            )
            val rootStatusTitle = when {
                overview.isRooted -> "Granted"
                shizukuStatus.permissionGranted -> "Shizuku"
                overview.rootBinaryDenied -> "Denied"
                else -> "Root not available"
            }
            val rootStatusCode = when {
                overview.isRooted -> if (overview.rootVersion.isNotBlank()) {
                    "${overview.rootVersion}:${overview.rootBackend.displayName}"
                } else {
                    overview.rootBackend.displayName
                }
                shizukuStatus.permissionGranted -> "API v${shizukuStatus.apiVersion}:${shizukuStatus.privilegeMode.ifBlank { "Binder" }}"
                else -> "Android ${Build.VERSION.RELEASE}"
            }
            val statusAccent = when {
                overview.isRooted -> cs.primary
                shizukuStatus.permissionGranted -> cs.primary
                overview.rootBinaryDenied -> cs.error
                else -> cs.primary
            }


            // 2. OVERVIEW Card (unified borderless Overview card for Emerald theme)
            if (isEmeraldTheme) {
                item {
                    HomeEmeraldOverviewCard(
                        storageStats = storageStats,
                        usedPctLabel = usedPctLabel,
                        overview = overview,
                        shizukuStatus = shizukuStatus,
                        rootStatusTitle = rootStatusTitle,
                        rootStatusCode = rootStatusCode,
                        statusAccent = statusAccent,
                        tiles = tiles,
                        onNavigate = onNavigate,
                        modifier = Modifier.animateItem()
                    )
                }
            } else {
                // Pure Google M3 Expressive Bento Overview Hero Card (CornerExtraLarge 28dp + optical 16dp nested surfaces + wavy gauges)
                item {
                    HomeM3eOverviewCard(
                        userAppsCount = userAppsCount,
                        backedUpAppsCount = backedUpAppsCount,
                        storageStats = storageStats,
                        usedPctLabel = usedPctLabel,
                        overview = overview,
                        shizukuStatus = shizukuStatus,
                        rootStatusTitle = rootStatusTitle,
                        rootStatusCode = rootStatusCode,
                        statusAccent = statusAccent,
                        onNavigate = onNavigate,
                        modifier = Modifier.animateItem()
                    )
                }

                // 3. 6 Expressive Category Bento Tiles — Each with its own authentic M3 Expressive Shape Emblem!
                item {
                    HomeBentoCategoryTiles(
                        tiles = tiles,
                        onNavigate = onNavigate,
                        modifier = Modifier.animateItem()
                    )
                }
            }

            // 4. Apps Quick Actions Segmented Stack
            item {
                HomeAppsQuickActionsSection(
                    isEmeraldTheme = isEmeraldTheme,
                    pinnedQuickActions = pinnedQuickActions,
                    onNavigate = onNavigate,
                    onRunPinnedAction = onRunPinnedAction
                )
            }

            // 5. Messages Quick Actions Segmented Stack
            item {
                HomeQuickCategorySection(
                    sectionTitle = "MESSAGES QUICK ACTIONS",
                    sectionIcon = Icons.Rounded.Chat,
                    accentTint = if (isEmeraldTheme) cs.onSurfaceVariant else vault.tintMessages,
                    emeraldStyle = isEmeraldTheme,
                    backupTitle = "Backup messages",
                    backupSubtitle = "Create a new backup of all messages on this device",
                    restoreTitle = "Restore messages",
                    restoreSubtitle = "Restore messages from the most recent backup",
                    onBackupClick = { onNavigate(HomeDestination.SPECIAL_MESSAGES) },
                    onRestoreDeviceClick = { onNavigate(HomeDestination.RESTORE_MESSAGES) },
                    onRestoreCloudClick = { onNavigate(HomeDestination.CLOUD) }
                )
            }

            // 6. Call Logs Quick Actions Segmented Stack
            item {
                HomeQuickCategorySection(
                    sectionTitle = "CALL LOGS QUICK ACTIONS",
                    sectionIcon = if (isEmeraldTheme) CompactCallLogsIcon else Icons.Rounded.Call,
                    accentTint = if (isEmeraldTheme) cs.onSurfaceVariant else vault.tintContacts,
                    emeraldStyle = isEmeraldTheme,
                    backupTitle = "Backup call logs",
                    backupSubtitle = "Create a new backup of all call logs on this device",
                    restoreTitle = "Restore call logs",
                    restoreSubtitle = "Restore call logs from the most recent backup",
                    onBackupClick = { onNavigate(HomeDestination.SPECIAL_CONTACTS) },
                    onRestoreDeviceClick = { onNavigate(HomeDestination.RESTORE_CONTACTS) },
                    onRestoreCloudClick = { onNavigate(HomeDestination.CLOUD) }
                )
            }

            // 7. Folders Quick Actions Segmented Stack
            item {
                HomeQuickCategorySection(
                    sectionTitle = "FOLDERS QUICK ACTIONS",
                    sectionIcon = Icons.Rounded.Folder,
                    accentTint = if (isEmeraldTheme) cs.onSurfaceVariant else vault.tintPaths,
                    emeraldStyle = isEmeraldTheme,
                    backupTitle = "Backup folders",
                    backupSubtitle = "Create backups for folder setups on this device",
                    restoreTitle = "Restore folders",
                    restoreSubtitle = "Restore folders from the most recent backups",
                    onBackupClick = { onNavigate(HomeDestination.PATHS) },
                    onRestoreDeviceClick = { onNavigate(HomeDestination.RESTORE_FOLDERS) },
                    onRestoreCloudClick = { onNavigate(HomeDestination.CLOUD) }
                )
            }

            // 8. Tools & Diagnostics (Preserved access to Health Check, Migrate, Verify, Root tools, Activity)

        }
    }

    // Quick Backup Bottom Sheet
    if (showQuickBackupSheet) {
        HomeQuickBackupSheet(
            isEmeraldTheme = isEmeraldTheme,
            overview = overview,
            backedUpAppsCount = backedUpAppsCount,
            pendingCount = pendingCount,
            userAppsCount = userAppsCount,
            onDismiss = { showQuickBackupSheet = false },
            onQuickBackup = onQuickBackup,
            onNavigate = onNavigate
        )
    }

    if (showHealthSheet) {
        HomeHealthScanSheet(
            healthReport = healthReport,
            isScanningHealth = isScanningHealth,
            overview = overview,
            shizukuStatus = shizukuStatus,
            onRunHealthScan = onRunHealthScan,
            onRequestShizuku = onRequestShizuku,
            onClearHealthReport = onClearHealthReport,
            onDismiss = { showHealthSheet = false },
            onNavigate = onNavigate
        )
    }
}

internal data class ExpressiveBentoTileSpec(
    val title: String,
    val icon: ImageVector,
    val tint: Color,
    val isCircleIcon: Boolean,
    val tag: String,
    val dest: HomeDestination
)

internal val CompactCallLogsIcon: ImageVector by lazy {
    ImageVector.Builder(
        name = "CompactCallLogs",
        defaultWidth = 24.dp,
        defaultHeight = 24.dp,
        viewportWidth = 24f,
        viewportHeight = 24f
    ).apply {
        // Phone handset on left/bottom + 3 horizontal log lines at top-right (Call Logs glyph)
        path(fill = SolidColor(Color.White)) {
            moveTo(13.5f, 4.5f)
            horizontalLineTo(20.5f)
            verticalLineTo(6.5f)
            horizontalLineTo(13.5f)
            close()
            moveTo(13.5f, 8.25f)
            horizontalLineTo(20.5f)
            verticalLineTo(10.25f)
            horizontalLineTo(13.5f)
            close()
            moveTo(13.5f, 12.0f)
            horizontalLineTo(20.5f)
            verticalLineTo(14.0f)
            horizontalLineTo(13.5f)
            close()
            moveTo(6.54f, 5.0f)
            curveTo(6.6f, 5.89f, 6.75f, 6.76f, 6.99f, 7.59f)
            lineTo(5.79f, 8.79f)
            curveTo(5.38f, 7.59f, 5.12f, 6.32f, 5.03f, 5.0f)
            horizontalLineTo(6.54f)
            moveTo(16.4f, 17.02f)
            curveTo(17.25f, 17.26f, 18.12f, 17.41f, 19.0f, 17.47f)
            verticalLineTo(18.96f)
            curveTo(17.68f, 18.87f, 16.41f, 18.61f, 15.2f, 18.21f)
            lineTo(16.4f, 17.02f)
            moveTo(7.5f, 3.0f)
            horizontalLineTo(4.0f)
            curveTo(3.45f, 3.0f, 3.0f, 3.45f, 3.0f, 4.0f)
            curveTo(3.0f, 13.39f, 10.61f, 21.0f, 20.0f, 21.0f)
            curveTo(20.55f, 21.0f, 21.0f, 20.55f, 21.0f, 20.0f)
            verticalLineTo(16.51f)
            curveTo(21.0f, 15.96f, 20.55f, 15.51f, 20.0f, 15.51f)
            curveTo(18.76f, 15.51f, 17.55f, 15.31f, 16.43f, 14.94f)
            curveTo(16.08f, 14.82f, 15.69f, 14.9f, 15.41f, 15.18f)
            lineTo(13.21f, 17.38f)
            curveTo(10.38f, 15.93f, 8.06f, 13.62f, 6.62f, 10.78f)
            lineTo(8.82f, 8.59f)
            curveTo(9.1f, 8.31f, 9.18f, 7.92f, 9.07f, 7.57f)
            curveTo(8.7f, 6.45f, 8.5f, 5.25f, 8.5f, 4.0f)
            curveTo(8.5f, 3.45f, 8.05f, 3.0f, 7.5f, 3.0f)
            close()
        }
    }.build()
}

internal val CompactWifiWedgeIcon: ImageVector by lazy {
    ImageVector.Builder(
        name = "CompactWifiWedge",
        defaultWidth = 24.dp,
        defaultHeight = 24.dp,
        viewportWidth = 24f,
        viewportHeight = 24f
    ).apply {
        // Solid filled Wi-Fi fan wedge (Wi-Fi pill glyph)
        path(fill = SolidColor(Color.White)) {
            moveTo(12.0f, 3.5f)
            curveTo(7.28f, 3.5f, 3.01f, 5.34f, 0.42f, 8.31f)
            lineTo(12.0f, 21.2f)
            lineTo(23.58f, 8.31f)
            curveTo(20.99f, 5.34f, 16.72f, 3.5f, 12.0f, 3.5f)
            close()
        }
    }.build()
}
