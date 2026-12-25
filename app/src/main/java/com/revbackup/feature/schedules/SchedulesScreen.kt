package com.revbackup.app.ui.screens

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import android.text.format.DateFormat
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat
import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.revbackup.app.RevPlatformBridge
import com.revbackup.app.ui.components.*
import com.revbackup.app.ui.theme.LocalVaultColors
import com.revbackup.app.ui.theme.emphasizedTypography
import com.revbackup.app.ui.theme.pressBounce
import com.revbackup.app.ui.theme.rememberRevHaptics
import com.revbackup.core.api.SchedulePlannerMath
import com.revbackup.core.index.ScheduleNoticeEntity
import com.revbackup.core.model.*
import java.util.concurrent.TimeUnit

internal data class PhoneDataScheduleOption(
    val key: String,
    val label: String,
    val icon: ImageVector,
    val rootOnly: Boolean = false
)

internal val phoneDataScheduleOptions = listOf(
    PhoneDataScheduleOption("messages", "Messages", Icons.Rounded.Sms),
    PhoneDataScheduleOption("call_logs", "Call History", Icons.Rounded.Call),
    PhoneDataScheduleOption("contacts", "Contacts", Icons.Rounded.Contacts),
    PhoneDataScheduleOption("calendar", "Calendar", Icons.Rounded.Event),
    PhoneDataScheduleOption("wallpaper", "Wallpapers", Icons.Rounded.Wallpaper),
    PhoneDataScheduleOption("wifi", "Wi-Fi", Icons.Rounded.Wifi, rootOnly = true),
    PhoneDataScheduleOption("bluetooth", "Bluetooth", Icons.Rounded.Bluetooth, rootOnly = true),
    PhoneDataScheduleOption("settings", "Settings", Icons.Rounded.Tune, rootOnly = true)
)

internal fun formatFriendly12h(hhMm: String): String {
    val parts = hhMm.split(":")
    val hour24 = parts.getOrNull(0)?.toIntOrNull()?.coerceIn(0, 23) ?: 2
    val minute = parts.getOrNull(1)?.toIntOrNull()?.coerceIn(0, 59) ?: 0
    val amPm = if (hour24 < 12) "AM" else "PM"
    val hour12 = when {
        hour24 == 0 -> 12
        hour24 > 12 -> hour24 - 12
        else -> hour24
    }
    return "%d:%02d %s".format(hour12, minute, amPm)
}

internal fun formatRelativeNextRun(triggerAtMs: Long, nowMs: Long = System.currentTimeMillis()): String {
    val diffMs = (triggerAtMs - nowMs).coerceAtLeast(0L)
    val mins = TimeUnit.MILLISECONDS.toMinutes(diffMs)
    val hours = TimeUnit.MILLISECONDS.toHours(diffMs)
    val days = TimeUnit.MILLISECONDS.toDays(diffMs)
    return when {
        mins < 1 -> "in <1m"
        mins < 60 -> "in ${mins}m"
        hours < 24 -> {
            val remM = mins % 60
            if (remM == 0L) "in ${hours}h" else "in ${hours}h ${remM}m"
        }
        days == 1L -> "tomorrow"
        else -> "in ${days}d"
    }
}

internal fun formatFrequencyLabel(job: ScheduleJob): String = when (job.cron) {
    "hourly" -> "Every hour"
    "weekly" -> {
        val shortNames = listOf("Sun", "Mon", "Tue", "Wed", "Thu", "Fri", "Sat")
        val valid = job.days.distinct().sorted().filter { it in 0..6 }
        when {
            valid.size == 7 -> "Every day"
            valid == listOf(1, 2, 3, 4, 5) -> "Weekdays"
            valid == listOf(0, 6) -> "Weekends"
            valid.isEmpty() -> "Weekly"
            valid.size <= 3 -> valid.joinToString(", ") { shortNames[it] }
            else -> "${valid.size} days/wk"
        }
    }
    else -> "Every day"
}

internal fun scheduleTargetSummary(
    job: ScheduleJob,
    installedApps: List<AppEntry>,
    appLabelConfigs: List<AppLabelConfig> = emptyList()
): String = when (job.category) {
    "app_config" -> {
        val cfgName = appLabelConfigs.firstOrNull { it.id == job.configId }?.name
        if (!cfgName.isNullOrBlank()) "Config: $cfgName" else "App label config"
    }
    "wifi" -> "Saved Wi-Fi networks"
    "wallpapers" -> "Home & Lock wallpapers"
    "phone_data" -> {
        val labels = job.specialCategories.mapNotNull { key ->
            phoneDataScheduleOptions.firstOrNull { it.key == key }?.label
        }
        if (labels.isEmpty()) "Messages, Calls & Contacts"
        else if (labels.size <= 2) labels.joinToString(", ")
        else "${labels.take(2).joinToString(", ")} +${labels.size - 2}"
    }
    "folder" -> {
        val folderName = job.folderPath.trimEnd('/').substringAfterLast('/').ifBlank { "Custom folder" }
        "Folder: $folderName"
    }
    else -> when (job.targetMode) {
        "all" -> "All user apps"
        "tag" -> "#${job.tagFilter.ifBlank { "All" }}"
        "set" -> {
            val firstLabel = installedApps.firstOrNull { it.packageName == job.packages.firstOrNull() }?.label
            when {
                job.packages.isEmpty() -> "Selected apps"
                job.packages.size == 1 -> firstLabel ?: job.packages.first()
                firstLabel != null -> "$firstLabel +${job.packages.size - 1}"
                else -> "${job.packages.size} apps"
            }
        }
        else -> {
            val pkg = job.packages.firstOrNull().orEmpty()
            installedApps.firstOrNull { it.packageName == pkg }?.label ?: pkg.ifBlank { "1 app" }
        }
    }
}

internal fun scheduleCategoryIcon(job: ScheduleJob): ImageVector = when (job.category) {
    "app_config" -> Icons.Rounded.Bookmarks
    "wifi" -> Icons.Rounded.Wifi
    "wallpapers" -> Icons.Rounded.Wallpaper
    "phone_data" -> Icons.Rounded.Sms
    "folder" -> Icons.Rounded.FolderCopy
    else -> Icons.Rounded.Apps
}

internal fun scheduleCategoryShape(job: ScheduleJob): M3ShapeKind = when (job.category) {
    "phone_data", "wifi", "wallpapers" -> M3ShapeKind.CLOVER_4_LEAF
    "folder" -> M3ShapeKind.SOFT_BURST
    else -> M3ShapeKind.COOKIE_9_SIDED
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SchedulesScreen(
    schedules: List<ScheduleJob>,
    scheduleNotices: List<ScheduleNoticeEntity> = emptyList(),
    destinations: List<DestinationConfig>,
    installedApps: List<AppEntry>,
    appTags: Map<String, List<String>> = emptyMap(),
    appLabelConfigs: List<AppLabelConfig> = emptyList(),
    users: List<AndroidUser> = listOf(AndroidUser(0, "Owner (User 0)")),
    isRooted: Boolean,
    isPrivileged: Boolean = isRooted,
    config: AppEngineConfig = AppEngineConfig(),
    onSave: (ScheduleJob) -> Unit,
    onDelete: (String) -> Unit,
    onRunNow: (ScheduleJob) -> Unit = {},
    onReorderSchedules: (List<String>) -> Unit = {},
    onOpenCloud: () -> Unit = {},
    onGrantAllWithPrivilege: (() -> Unit) -> Unit = { it() },
    onTriggerTick: () -> Unit
) {
    val vault = LocalVaultColors.current
    val cs = MaterialTheme.colorScheme
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val haptics = rememberRevHaptics()
    val use24Hour = remember(context) { DateFormat.is24HourFormat(context) }

    var showCreateSheet by remember { mutableStateOf(false) }
    var editingJob by remember { mutableStateOf<ScheduleJob?>(null) }
    var pendingDeleteJob by remember { mutableStateOf<ScheduleJob?>(null) }
    var showOverflowMenu by remember { mutableStateOf(false) }
    var showHistorySheet by remember { mutableStateOf(false) }
    var showPermissionsSheet by remember { mutableStateOf(false) }
    var grantingPrivileged by remember { mutableStateOf(false) }

    fun checkBatteryIgnoring(): Boolean =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            runCatching {
                val pm = context.getSystemService(Context.POWER_SERVICE) as? PowerManager
                pm?.isIgnoringBatteryOptimizations(context.packageName) ?: true
            }.getOrDefault(true)
        } else true

    fun checkNotificationsGranted(): Boolean =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.POST_NOTIFICATIONS
            ) == PackageManager.PERMISSION_GRANTED
        } else true

    var ignoringBatteryOpt by remember { mutableStateOf(checkBatteryIgnoring()) }
    var canExactAlarms by remember { mutableStateOf(RevPlatformBridge.canScheduleExactAlarms(context)) }
    var hasNotifications by remember { mutableStateOf(checkNotificationsGranted()) }

    fun refreshSchedulePermissions() {
        ignoringBatteryOpt = checkBatteryIgnoring()
        canExactAlarms = RevPlatformBridge.canScheduleExactAlarms(context)
        hasNotifications = checkNotificationsGranted()
    }

    val notificationPermLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        hasNotifications = granted || checkNotificationsGranted()
    }

    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                refreshSchedulePermissions()
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    val activeSchedules = remember(schedules) { schedules.filter { it.enabled } }
    val soonestNextMs = remember(activeSchedules) {
        activeSchedules.mapNotNull { SchedulePlannerMath.nextTriggerTimeMillis(it) }.minOrNull()
    }
    val needsBatteryPermission = !ignoringBatteryOpt
    val needsExactAlarmPermission = !canExactAlarms && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S
    val needsNotificationPermission = !hasNotifications && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU
    val hasMissingSchedulePermissions = needsBatteryPermission || needsExactAlarmPermission || needsNotificationPermission

    val headerSubtitle = when {
        schedules.isEmpty() -> "Automatic backups on your schedule"
        activeSchedules.isEmpty() -> "All ${schedules.size} schedule${if (schedules.size == 1) "" else "s"} paused"
        soonestNextMs != null -> "${activeSchedules.size} active · Next ${formatRelativeNextRun(soonestNextMs)}"
        else -> "${activeSchedules.size} active schedule${if (activeSchedules.size == 1) "" else "s"}"
    }

    Box(modifier = Modifier.fillMaxSize()) {
        Column(modifier = Modifier.fillMaxSize()) {
            // Native M3 Expressive Top Header
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 20.dp, end = 12.dp, top = 12.dp, bottom = 8.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Schedules",
                        style = MaterialTheme.emphasizedTypography.headlineMedium,
                        color = cs.onSurface
                    )
                    Text(
                        text = headerSubtitle,
                        style = MaterialTheme.typography.bodySmall,
                        color = if (activeSchedules.isNotEmpty()) cs.primary else cs.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(top = 2.dp)
                    )
                }

                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (activeSchedules.isNotEmpty() && hasMissingSchedulePermissions) {
                        IconButton(
                            onClick = { haptics.tick(); showPermissionsSheet = true },
                            modifier = Modifier.testTag("schedules_permissions_button")
                        ) {
                            BadgedBox(badge = { Badge(containerColor = vault.warning) }) {
                                Icon(
                                    imageVector = Icons.Rounded.VerifiedUser,
                                    contentDescription = "Schedule permissions",
                                    tint = cs.onSurfaceVariant
                                )
                            }
                        }
                    }

                    if (scheduleNotices.isNotEmpty()) {
                        IconButton(
                            onClick = { haptics.tick(); showHistorySheet = true },
                            modifier = Modifier.testTag("schedules_history_button")
                        ) {
                            BadgedBox(badge = { Badge(containerColor = cs.primary) }) {
                                Icon(
                                    imageVector = Icons.Rounded.History,
                                    contentDescription = "Recent schedule runs",
                                    tint = cs.onSurfaceVariant
                                )
                            }
                        }
                    }

                    if (schedules.isNotEmpty()) {
                        val allEnabled = schedules.all { it.enabled }
                        Box {
                            IconButton(
                                onClick = { haptics.tick(); showOverflowMenu = true },
                                modifier = Modifier.testTag("schedules_overflow_menu")
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.MoreVert,
                                    contentDescription = "Schedule actions",
                                    tint = cs.onSurfaceVariant
                                )
                            }
                            DropdownMenu(
                                expanded = showOverflowMenu,
                                onDismissRequest = { showOverflowMenu = false }
                            ) {
                                DropdownMenuItem(
                                    text = { Text("Run due schedules now") },
                                    leadingIcon = { Icon(Icons.Rounded.PlayCircleOutline, contentDescription = null) },
                                    onClick = {
                                        showOverflowMenu = false
                                        onTriggerTick()
                                    },
                                    modifier = Modifier.testTag("schedules_run_due_button")
                                )
                                DropdownMenuItem(
                                    text = { Text(if (allEnabled) "Pause all schedules" else "Resume all schedules") },
                                    leadingIcon = {
                                        Icon(
                                            if (allEnabled) Icons.Rounded.PauseCircleOutline else Icons.Rounded.PlayArrow,
                                            contentDescription = null
                                        )
                                    },
                                    onClick = {
                                        showOverflowMenu = false
                                        val target = !allEnabled
                                        schedules.forEach { job ->
                                            if (job.enabled != target) onSave(job.copy(enabled = target))
                                        }
                                    },
                                    modifier = Modifier.testTag("schedules_master_switch")
                                )
                                if (scheduleNotices.isNotEmpty()) {
                                    DropdownMenuItem(
                                        text = { Text("Recent activity (${scheduleNotices.size})") },
                                        leadingIcon = { Icon(Icons.Rounded.History, contentDescription = null) },
                                        onClick = {
                                            showOverflowMenu = false
                                            showHistorySheet = true
                                        }
                                    )
                                }
                            }
                        }
                    }
                }
            }

            if (schedules.isEmpty()) {
                // Clean, Calm Material 3 Expressive Empty State (no suggested templates)
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .padding(horizontal = 24.dp)
                        .testTag("schedules_screen_list"),
                    contentAlignment = Alignment.Center
                ) {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(14.dp),
                        modifier = Modifier.widthIn(max = 360.dp)
                    ) {
                        M3ExpressiveShapeBadge(
                            icon = Icons.Rounded.EventRepeat,
                            shapeKind = M3ShapeKind.SUNNY,
                            containerColor = cs.primaryContainer,
                            iconTint = cs.onPrimaryContainer,
                            size = 88.dp,
                            iconSize = 38.dp
                        )
                        Text(
                            text = "No schedules yet",
                            style = MaterialTheme.emphasizedTypography.headlineSmall,
                            color = cs.onSurface,
                            textAlign = TextAlign.Center
                        )
                        Text(
                            text = "Create an automatic backup schedule for your apps, messages, or folders.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = cs.onSurfaceVariant,
                            textAlign = TextAlign.Center
                        )
                        Spacer(Modifier.height(6.dp))
                        M3ExpressiveButton(
                            text = "New schedule",
                            icon = Icons.Rounded.Add,
                            style = M3ButtonStyle.FILLED,
                            size = M3ButtonSize.MEDIUM,
                            onClick = { showCreateSheet = true },
                            modifier = Modifier.testTag("create_schedule_button")
                        )
                    }
                }
            } else {
                LazyColumn(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .testTag("schedules_screen_list"),
                    contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 96.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    itemsIndexed(schedules, key = { _, job -> job.id }) { idx, job ->
                        ScheduleRoutineCard(
                            job = job,
                            position = groupPositionFor(idx, schedules.size),
                            jobIndex = idx,
                            totalCount = schedules.size,
                            use24Hour = use24Hour,
                            destinations = destinations,
                            installedApps = installedApps,
                            appLabelConfigs = appLabelConfigs,
                            onEdit = { editingJob = job },
                            onToggleEnabled = { enabled ->
                                onSave(job.copy(enabled = enabled))
                                if (enabled && hasMissingSchedulePermissions) {
                                    showPermissionsSheet = true
                                }
                            },
                            onRunNow = { onRunNow(job) },
                            onDuplicate = {
                                onSave(
                                    job.copy(
                                        id = "sched_${System.currentTimeMillis()}",
                                        name = "${job.name} (Copy)",
                                        lastRun = "",
                                        lastRunStatus = ""
                                    )
                                )
                            },
                            onPinShortcut = {
                                RevPlatformBridge.requestPinShortcut(
                                    context = context,
                                    shortcutId = job.id,
                                    shortLabel = job.name.take(20),
                                    kind = RevPlatformBridge.KIND_SCHEDULE,
                                    targetId = job.id
                                )
                            },
                            onMoveUp = if (idx > 0) {
                                {
                                    val ids = schedules.map { it.id }.toMutableList()
                                    val moved = ids.removeAt(idx)
                                    ids.add(idx - 1, moved)
                                    onReorderSchedules(ids)
                                }
                            } else null,
                            onMoveDown = if (idx in 0 until schedules.lastIndex) {
                                {
                                    val ids = schedules.map { it.id }.toMutableList()
                                    val moved = ids.removeAt(idx)
                                    ids.add(idx + 1, moved)
                                    onReorderSchedules(ids)
                                }
                            } else null,
                            onDelete = { pendingDeleteJob = job }
                        )
                    }
                }
            }
        }

        // Expressive Floating Action Pill (populated state)
        if (schedules.isNotEmpty()) {
            M3ExpressiveButton(
                text = "New schedule",
                icon = Icons.Rounded.Add,
                containerColor = cs.primaryContainer,
                contentColor = cs.onPrimaryContainer,
                size = M3ButtonSize.MEDIUM,
                onClick = { showCreateSheet = true },
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .padding(end = 16.dp, bottom = 16.dp)
                    .testTag("create_schedule_button")
            )
        }
    }

    if (showCreateSheet || editingJob != null) {
        val isEditing = editingJob != null
        CreateScheduleSheet(
            initialJob = editingJob,
            initialCategory = editingJob?.category ?: "apps",
            isEditing = isEditing,
            destinations = destinations,
            installedApps = installedApps,
            appTags = appTags,
            appLabelConfigs = appLabelConfigs,
            users = users,
            isRooted = isRooted,
            isPrivileged = isPrivileged,
            onOpenCloud = {
                showCreateSheet = false
                editingJob = null
                onOpenCloud()
            },
            onConfirm = { job ->
                onSave(job)
                showCreateSheet = false
                editingJob = null
                if (job.enabled && hasMissingSchedulePermissions) {
                    showPermissionsSheet = true
                }
            },
            onDismiss = {
                showCreateSheet = false
                editingJob = null
            }
        )
    }

    if (showHistorySheet) {
        ModalBottomSheet(
            onDismissRequest = { showHistorySheet = false },
            containerColor = cs.surfaceContainerLow,
            shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp),
            dragHandle = { M3ExpressiveSheetDragHandle() }
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .navigationBarsPadding()
                    .padding(horizontal = 20.dp)
                    .padding(bottom = 24.dp)
                    .testTag("schedules_recent_notices_card"),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Text(
                    text = "Recent schedule runs",
                    style = MaterialTheme.emphasizedTypography.titleLarge,
                    color = cs.onSurface
                )
                if (scheduleNotices.isEmpty()) {
                    Text(
                        text = "No schedule runs recorded yet.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = cs.onSurfaceVariant,
                        modifier = Modifier.padding(vertical = 12.dp)
                    )
                } else {
                    val notices = scheduleNotices.take(12)
                    LazyColumn(
                        modifier = Modifier.heightIn(max = 360.dp),
                        verticalArrangement = Arrangement.spacedBy(3.dp)
                    ) {
                        itemsIndexed(notices) { idx, notice ->
                            val badgeColor = when (notice.status) {
                                "ok" -> vault.verified
                                "partial", "blocked", "retry_pending" -> vault.warning
                                else -> vault.danger
                            }
                            Surface(
                                shape = connectedGroupShape(groupPositionFor(idx, notices.size)),
                                color = cs.surfaceContainer,
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(14.dp),
                                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .size(10.dp)
                                            .clip(CircleShape)
                                            .background(badgeColor)
                                    )
                                    Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                        Text(
                                            text = notice.title,
                                            style = MaterialTheme.typography.labelLarge,
                                            color = cs.onSurface,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                        Text(
                                            text = if (notice.blockReason.isNotBlank()) {
                                                "${SchedulePlannerMath.humanizeBlockReason(notice.blockReason).ifBlank { "Skipped" }} · ${notice.detail}"
                                            } else notice.detail,
                                            style = MaterialTheme.typography.bodySmall,
                                            color = cs.onSurfaceVariant,
                                            maxLines = 2,
                                            overflow = TextOverflow.Ellipsis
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

    if (showPermissionsSheet) {
        SchedulePermissionsSheet(
            ignoringBattery = ignoringBatteryOpt,
            canExactAlarms = canExactAlarms,
            hasNotifications = hasNotifications,
            isPrivileged = isPrivileged,
            grantingPrivileged = grantingPrivileged,
            onAllowBattery = {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                    runCatching {
                        context.startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))
                    }.onFailure {
                        runCatching {
                            context.startActivity(
                                Intent(
                                    Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                                    Uri.parse("package:${context.packageName}")
                                )
                            )
                        }
                    }
                }
            },
            onAllowExactAlarms = {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                    runCatching {
                        context.startActivity(
                            Intent(
                                Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM,
                                Uri.parse("package:${context.packageName}")
                            )
                        )
                    }
                }
            },
            onAllowNotifications = {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    notificationPermLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                }
            },
            onGrantAllPrivileged = {
                if (!grantingPrivileged) {
                    grantingPrivileged = true
                    onGrantAllWithPrivilege {
                        grantingPrivileged = false
                        refreshSchedulePermissions()
                    }
                }
            },
            onDismiss = { showPermissionsSheet = false }
        )
    }

    pendingDeleteJob?.let { job ->
        DestructiveConfirmDialog(
            title = "Delete schedule?",
            message = "Remove '${job.name}'? Existing backups will not be deleted.",
            confirmLabel = "Delete",
            onConfirm = { onDelete(job.id); pendingDeleteJob = null },
            onDismiss = { pendingDeleteJob = null }
        )
    }
}
