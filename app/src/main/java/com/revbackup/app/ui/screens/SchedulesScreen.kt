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
import androidx.compose.foundation.interaction.MutableInteractionSource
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.revbackup.app.ShortcutsActivity
import com.revbackup.app.service.ExactScheduleAlarmScheduler
import com.revbackup.app.ui.components.*
import com.revbackup.app.ui.theme.LocalRevMotionScheme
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

private fun formatRelativeNextRun(triggerAtMs: Long, nowMs: Long = System.currentTimeMillis()): String {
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

private fun formatFrequencyLabel(job: ScheduleJob): String = when (job.cron) {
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

private fun scheduleTargetSummary(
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

private fun scheduleCategoryIcon(job: ScheduleJob): ImageVector = when (job.category) {
    "app_config" -> Icons.Rounded.Bookmarks
    "wifi" -> Icons.Rounded.Wifi
    "wallpapers" -> Icons.Rounded.Wallpaper
    "phone_data" -> Icons.Rounded.Sms
    "folder" -> Icons.Rounded.FolderCopy
    else -> Icons.Rounded.Apps
}

private fun scheduleCategoryShape(job: ScheduleJob): M3ShapeKind = when (job.category) {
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
    var canExactAlarms by remember { mutableStateOf(ExactScheduleAlarmScheduler.canScheduleExact(context)) }
    var hasNotifications by remember { mutableStateOf(checkNotificationsGranted()) }

    fun refreshSchedulePermissions() {
        ignoringBatteryOpt = checkBatteryIgnoring()
        canExactAlarms = ExactScheduleAlarmScheduler.canScheduleExact(context)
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
                                ShortcutsActivity.requestPinShortcut(
                                    context = context,
                                    shortcutId = job.id,
                                    shortLabel = job.name.take(20),
                                    kind = ShortcutsActivity.KIND_SCHEDULE,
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

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SchedulePermissionsSheet(
    ignoringBattery: Boolean,
    canExactAlarms: Boolean,
    hasNotifications: Boolean,
    isPrivileged: Boolean,
    grantingPrivileged: Boolean,
    onAllowBattery: () -> Unit,
    onAllowExactAlarms: () -> Unit,
    onAllowNotifications: () -> Unit,
    onGrantAllPrivileged: () -> Unit,
    onDismiss: () -> Unit
) {
    val cs = MaterialTheme.colorScheme
    val vault = LocalVaultColors.current
    val haptics = rememberRevHaptics()

    val showExactRow = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S
    val showNotifRow = Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU
    val allGranted = ignoringBattery && (!showExactRow || canExactAlarms) && (!showNotifRow || hasNotifications)

    ModalBottomSheet(
        onDismissRequest = onDismiss,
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
                .testTag("schedules_permissions_sheet"),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                M3ExpressiveShapeBadge(
                    icon = if (allGranted) Icons.Rounded.CheckCircle else Icons.Rounded.VerifiedUser,
                    shapeKind = M3ShapeKind.SOFT_BURST,
                    containerColor = if (allGranted) vault.verifiedContainer else cs.primaryContainer,
                    iconTint = if (allGranted) vault.onVerifiedContainer else cs.onPrimaryContainer,
                    size = 48.dp,
                    iconSize = 24.dp
                )
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = if (allGranted) "All set for schedules" else "Schedule permissions",
                        style = MaterialTheme.emphasizedTypography.titleLarge,
                        color = cs.onSurface
                    )
                    Text(
                        text = if (allGranted) "Background backups can run on time."
                        else "Allow these so Android doesn't delay or skip scheduled backups.",
                        style = MaterialTheme.typography.bodySmall,
                        color = cs.onSurfaceVariant
                    )
                }
            }

            Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                val totalRows = 1 + (if (showExactRow) 1 else 0) + (if (showNotifRow) 1 else 0)
                var rowIdx = 0

                SchedulePermissionCheckRow(
                    icon = Icons.Rounded.BatteryChargingFull,
                    title = "Battery optimization",
                    subtitle = if (ignoringBattery) "Not optimized · Background runs allowed"
                    else "Set RevBackup to Unrestricted in battery settings",
                    granted = ignoringBattery,
                    position = groupPositionFor(rowIdx++, totalRows),
                    onClick = { haptics.click(); onAllowBattery() },
                    modifier = Modifier.testTag("schedules_allow_background_button")
                )

                if (showExactRow) {
                    SchedulePermissionCheckRow(
                        icon = Icons.Rounded.Alarm,
                        title = "Alarms & reminders",
                        subtitle = if (canExactAlarms) "Allowed · Exact schedule times enabled"
                        else "Required on Android 12+ for exact schedule times",
                        granted = canExactAlarms,
                        position = groupPositionFor(rowIdx++, totalRows),
                        onClick = { haptics.click(); onAllowExactAlarms() },
                        modifier = Modifier.testTag("schedules_grant_exact_alarm_button")
                    )
                }

                if (showNotifRow) {
                    SchedulePermissionCheckRow(
                        icon = Icons.Rounded.NotificationsActive,
                        title = "Notifications",
                        subtitle = if (hasNotifications) "Allowed · Progress & failure alerts active"
                        else "Show backup progress and error alerts",
                        granted = hasNotifications,
                        position = groupPositionFor(rowIdx, totalRows),
                        onClick = { haptics.click(); onAllowNotifications() }
                    )
                }
            }

            if (isPrivileged && !allGranted) {
                M3ExpressiveButton(
                    text = if (grantingPrivileged) "Granting…" else "Grant all with Root or Shizuku",
                    icon = Icons.Rounded.VerifiedUser,
                    style = M3ButtonStyle.FILLED,
                    size = M3ButtonSize.MEDIUM,
                    enabled = !grantingPrivileged,
                    onClick = { haptics.click(); onGrantAllPrivileged() },
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("schedules_grant_all_privileged_button")
                )
            }

            M3ExpressiveButton(
                text = if (allGranted) "Done" else "Not now",
                style = if (allGranted) M3ButtonStyle.FILLED else M3ButtonStyle.TONAL,
                size = M3ButtonSize.DEFAULT,
                onClick = onDismiss,
                modifier = Modifier.fillMaxWidth()
            )
        }
    }
}

@Composable
private fun SchedulePermissionCheckRow(
    icon: ImageVector,
    title: String,
    subtitle: String,
    granted: Boolean,
    position: ConnectedGroupPosition,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val cs = MaterialTheme.colorScheme
    val vault = LocalVaultColors.current
    Surface(
        shape = connectedGroupShape(position),
        color = cs.surfaceContainer,
        modifier = modifier
            .fillMaxWidth()
            .clickable(enabled = !granted, onClick = onClick)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            M3ExpressiveShapeBadge(
                icon = icon,
                shapeKind = M3ShapeKind.CIRCLE,
                containerColor = if (granted) vault.verifiedContainer else cs.secondaryContainer,
                iconTint = if (granted) vault.onVerifiedContainer else cs.onSecondaryContainer,
                size = 40.dp,
                iconSize = 20.dp
            )
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    text = title,
                    style = MaterialTheme.emphasizedTypography.titleSmall,
                    color = cs.onSurface
                )
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = cs.onSurfaceVariant
                )
            }
            if (granted) {
                Icon(
                    imageVector = Icons.Rounded.CheckCircle,
                    contentDescription = "Granted",
                    tint = vault.verified,
                    modifier = Modifier.size(22.dp)
                )
            } else {
                StatusPill(
                    text = "Allow",
                    color = cs.onPrimaryContainer,
                    containerColor = cs.primaryContainer
                )
            }
        }
    }
}

@Composable
private fun ScheduleRoutineCard(
    job: ScheduleJob,
    position: ConnectedGroupPosition,
    jobIndex: Int,
    totalCount: Int,
    use24Hour: Boolean,
    destinations: List<DestinationConfig>,
    installedApps: List<AppEntry>,
    appLabelConfigs: List<AppLabelConfig>,
    onEdit: () -> Unit,
    onToggleEnabled: (Boolean) -> Unit,
    onRunNow: () -> Unit,
    onDuplicate: () -> Unit,
    onPinShortcut: () -> Unit,
    onMoveUp: (() -> Unit)?,
    onMoveDown: (() -> Unit)?,
    onDelete: () -> Unit
) {
    val cs = MaterialTheme.colorScheme
    val vault = LocalVaultColors.current
    val scheme = LocalRevMotionScheme.current
    val haptics = rememberRevHaptics()
    var menuOpen by remember { mutableStateOf(false) }

    val cardBg by animateColorAsState(
        targetValue = if (job.enabled) cs.surfaceContainerHigh else cs.surfaceContainerLow,
        animationSpec = scheme.defaultEffects(),
        label = "schedule_card_bg"
    )
    val destName = destinations.firstOrNull { it.id == job.destId }?.name
        ?: if (job.destId == "local") "This phone" else job.destId
    val catIcon = scheduleCategoryIcon(job)
    val catShape = scheduleCategoryShape(job)

    val iconContainer = when {
        !job.enabled -> cs.surfaceContainerHighest
        job.category == "phone_data" -> cs.secondaryContainer
        job.category == "folder" -> cs.tertiaryContainer
        else -> cs.primaryContainer
    }
    val iconTint = when {
        !job.enabled -> cs.onSurfaceVariant
        job.category == "phone_data" -> cs.onSecondaryContainer
        job.category == "folder" -> cs.onTertiaryContainer
        else -> cs.onPrimaryContainer
    }

    val nextTriggerMs = remember(job) { SchedulePlannerMath.nextTriggerTimeMillis(job) }
    val timeText = when {
        job.cron == "hourly" -> "Hourly"
        use24Hour -> job.atTime
        else -> formatFriendly12h(job.atTime)
    }

    val summaryParts = buildList {
        add(scheduleTargetSummary(job, installedApps, appLabelConfigs))
        if (job.category == "apps" && job.items.isNotEmpty()) {
            add(
                when {
                    job.items.size >= 5 -> "Full"
                    job.items.contains("data") -> "App + Data"
                    job.items == listOf("apk") -> "APK only"
                    else -> "${job.items.size} items"
                }
            )
        }
        add(destName)
        add("Keep ${job.keepCount}")
    }.joinToString(" · ")

    val conditionSummary = buildList {
        if (job.requireWifi) add("Wi-Fi")
        val rawBat = job.batteryCondition.trim().lowercase()
        when {
            rawBat == SchedulePlannerMath.BATTERY_CONDITION_CHARGING || (rawBat.isEmpty() && job.requireCharging) -> add("Charging")
            rawBat == SchedulePlannerMath.BATTERY_CONDITION_MIN_PERCENT || (rawBat.isEmpty() && job.minBattery > 0) -> {
                add("${job.minBattery.coerceAtLeast(10)}%+ battery")
            }
        }
    }.joinToString(" · ")

    val statusInfo: Triple<String, Color, Color>? = when {
        job.lastRunStatus == "ok" -> Triple(
            if (job.lastRun.isNotBlank()) "OK · ${formatFriendlyTimestamp(job.lastRun)}" else "Last run OK",
            vault.onVerifiedContainer,
            vault.verifiedContainer
        )
        job.lastRunStatus == "partial" -> Triple("Completed with issues", vault.onWarningContainer, vault.warningContainer)
        job.lastRunStatus == "blocked" -> Triple(
            SchedulePlannerMath.humanizeBlockReason(job.lastBlockReason).ifBlank { "Skipped" },
            vault.onWarningContainer,
            vault.warningContainer
        )
        job.lastRunStatus == "retry_pending" -> Triple("Retry in 15m", vault.onWarningContainer, vault.warningContainer)
        job.lastRunStatus.isNotBlank() -> Triple("Last run failed", vault.onDangerContainer, vault.dangerContainer)
        job.enabled && nextTriggerMs != null -> Triple(
            "Next ${formatRelativeNextRun(nextTriggerMs)}",
            cs.onPrimaryContainer,
            cs.primaryContainer.copy(alpha = 0.72f)
        )
        !job.enabled -> Triple("Paused", cs.onSurfaceVariant, cs.surfaceContainerHighest)
        else -> null
    }

    val cardSource = remember { MutableInteractionSource() }
    Surface(
        onClick = {
            haptics.click()
            onEdit()
        },
        interactionSource = cardSource,
        shape = connectedGroupShape(position),
        color = cardBg,
        modifier = Modifier
            .fillMaxWidth()
            .pressBounce(cardSource, 0.985f)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 16.dp, end = 12.dp, top = 16.dp, bottom = 10.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            // Row 1: Morphing Expressive Shape Badge + Clock-style Time + Frequency + Switch
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    modifier = Modifier.weight(1f),
                    horizontalArrangement = Arrangement.spacedBy(14.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    M3ExpressiveShapeBadge(
                        icon = catIcon,
                        shapeKind = catShape,
                        activeShapeKind = M3ShapeKind.CIRCLE,
                        morphed = !job.enabled,
                        containerColor = iconContainer,
                        iconTint = iconTint,
                        size = 46.dp,
                        iconSize = 21.dp
                    )
                    Column(
                        modifier = Modifier
                            .weight(1f)
                            .alpha(if (job.enabled) 1f else 0.58f)
                    ) {
                        Row(
                            verticalAlignment = Alignment.Bottom,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Text(
                                text = timeText,
                                style = MaterialTheme.emphasizedTypography.headlineSmall,
                                color = cs.onSurface,
                                maxLines = 1
                            )
                            if (job.cron != "hourly") {
                                Text(
                                    text = formatFrequencyLabel(job),
                                    style = MaterialTheme.emphasizedTypography.labelMedium,
                                    color = cs.primary,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.padding(bottom = 3.dp)
                                )
                            }
                        }
                        Text(
                            text = job.name,
                            style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                            color = cs.onSurface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
                Spacer(Modifier.width(8.dp))
                RevBackupSwitch(
                    checked = job.enabled,
                    onCheckedChange = onToggleEnabled
                )
            }

            // Row 2: Plain-English summary
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(end = 4.dp),
                verticalArrangement = Arrangement.spacedBy(2.dp)
            ) {
                Text(
                    text = summaryParts,
                    style = MaterialTheme.typography.bodySmall,
                    color = cs.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                if (conditionSummary.isNotBlank()) {
                    Text(
                        text = conditionSummary,
                        style = MaterialTheme.typography.labelSmall,
                        color = cs.onSurfaceVariant.copy(alpha = 0.8f),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }

            // Row 3: Compact Footer — Status Pill + Mini Week Chips + Run & Overflow (48dp touch targets)
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    modifier = Modifier.weight(1f),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    statusInfo?.let { (label, fg, bg) ->
                        StatusPill(
                            text = label,
                            color = fg,
                            containerColor = bg
                        )
                    }
                    if (job.cron == "weekly" && job.days.isNotEmpty()) {
                        MiniWeekDots(activeDays = job.days.toSet(), enabled = job.enabled)
                    }
                }

                Row(verticalAlignment = Alignment.CenterVertically) {
                    IconButton(
                        onClick = { haptics.click(); onRunNow() },
                        modifier = Modifier.testTag(if (jobIndex == 0) "schedule_tick_button" else "schedule_run_${job.id}")
                    ) {
                        Box(
                            modifier = Modifier
                                .size(36.dp)
                                .clip(CircleShape)
                                .background(cs.primaryContainer),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.PlayArrow,
                                contentDescription = "Run ${job.name} now",
                                tint = cs.onPrimaryContainer,
                                modifier = Modifier.size(18.dp)
                            )
                        }
                    }

                    Box {
                        IconButton(onClick = { haptics.tick(); menuOpen = true }) {
                            Icon(
                                imageVector = Icons.Rounded.MoreVert,
                                contentDescription = "More options for ${job.name}",
                                tint = cs.onSurfaceVariant,
                                modifier = Modifier.size(20.dp)
                            )
                        }
                        DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                            DropdownMenuItem(
                                text = { Text("Edit schedule") },
                                leadingIcon = { Icon(Icons.Rounded.Edit, contentDescription = null) },
                                onClick = { menuOpen = false; onEdit() }
                            )
                            DropdownMenuItem(
                                text = { Text("Run now") },
                                leadingIcon = { Icon(Icons.Rounded.PlayArrow, contentDescription = null) },
                                onClick = { menuOpen = false; onRunNow() }
                            )
                            DropdownMenuItem(
                                text = { Text("Duplicate") },
                                leadingIcon = { Icon(Icons.Rounded.ContentCopy, contentDescription = null) },
                                onClick = { menuOpen = false; onDuplicate() }
                            )
                            DropdownMenuItem(
                                text = { Text("Pin Home shortcut") },
                                leadingIcon = { Icon(Icons.Rounded.PushPin, contentDescription = null) },
                                onClick = { menuOpen = false; onPinShortcut() }
                            )
                            if (totalCount > 1) {
                                HorizontalDivider()
                                onMoveUp?.let { moveUp ->
                                    DropdownMenuItem(
                                        text = { Text("Move up") },
                                        leadingIcon = { Icon(Icons.Rounded.KeyboardArrowUp, contentDescription = null) },
                                        onClick = { menuOpen = false; moveUp() },
                                        modifier = Modifier.testTag("schedule_move_up_${job.id}")
                                    )
                                }
                                onMoveDown?.let { moveDown ->
                                    DropdownMenuItem(
                                        text = { Text("Move down") },
                                        leadingIcon = { Icon(Icons.Rounded.KeyboardArrowDown, contentDescription = null) },
                                        onClick = { menuOpen = false; moveDown() },
                                        modifier = Modifier.testTag("schedule_move_down_${job.id}")
                                    )
                                }
                            }
                            HorizontalDivider()
                            DropdownMenuItem(
                                text = { Text("Delete", color = vault.danger) },
                                leadingIcon = { Icon(Icons.Rounded.DeleteOutline, contentDescription = null, tint = vault.danger) },
                                onClick = { menuOpen = false; onDelete() }
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun MiniWeekDots(
    activeDays: Set<Int>,
    enabled: Boolean
) {
    val cs = MaterialTheme.colorScheme
    Row(horizontalArrangement = Arrangement.spacedBy(3.dp), verticalAlignment = Alignment.CenterVertically) {
        (0..6).forEach { day ->
            val lit = enabled && activeDays.contains(day)
            Box(
                modifier = Modifier
                    .size(if (lit) 7.dp else 5.dp)
                    .clip(CircleShape)
                    .background(if (lit) cs.primary else cs.outlineVariant.copy(alpha = 0.5f))
            )
        }
    }
}

@Composable
internal fun AppPickerDialog(
    apps: List<AppEntry>,
    singleSelect: Boolean = false,
    initialSelection: Set<String> = emptySet(),
    onConfirm: (Set<String>) -> Unit,
    onDismiss: () -> Unit
) {
    val cs = MaterialTheme.colorScheme
    var search by remember { mutableStateOf("") }
    var selection by remember(initialSelection) { mutableStateOf(initialSelection) }
    val filtered = remember(apps, search) {
        apps.filter { app ->
            !app.isSystem && (search.isBlank() || app.label.contains(search, true) || app.packageName.contains(search, true))
        }
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        shape = RoundedCornerShape(28.dp),
        containerColor = cs.surfaceContainerHigh,
        title = {
            Text(
                if (singleSelect) "Choose app" else "Choose apps (${selection.size})",
                style = MaterialTheme.emphasizedTypography.titleLarge
            )
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = search,
                    onValueChange = { search = it },
                    placeholder = { Text("Search apps…") },
                    leadingIcon = { Icon(Icons.Rounded.Search, contentDescription = null) },
                    singleLine = true,
                    shape = RoundedCornerShape(16.dp),
                    modifier = Modifier.fillMaxWidth()
                )
                LazyColumn(modifier = Modifier.heightIn(max = 320.dp)) {
                    items(filtered, key = { it.packageName }) { app ->
                        val isSel = selection.contains(app.packageName)
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable {
                                    selection = if (singleSelect) {
                                        setOf(app.packageName)
                                    } else {
                                        if (isSel) selection - app.packageName else selection + app.packageName
                                    }
                                }
                                .padding(vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            if (singleSelect) {
                                RadioButton(selected = isSel, onClick = null)
                            } else {
                                Checkbox(checked = isSel, onCheckedChange = null)
                            }
                            Column(modifier = Modifier.weight(1f)) {
                                Text(app.label, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodyMedium)
                                Text(app.packageName, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.labelSmall, color = cs.onSurfaceVariant)
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            M3ExpressiveButton(
                text = "Done",
                style = M3ButtonStyle.FILLED,
                size = M3ButtonSize.SMALL,
                onClick = { onConfirm(selection) }
            )
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancel") }
        }
    )
}
