package com.revbackup.app.ui.screens

import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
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
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.revbackup.app.ui.components.*
import com.revbackup.app.ui.theme.LocalRevMotionScheme
import com.revbackup.app.ui.theme.LocalVaultColors
import com.revbackup.app.ui.theme.emphasizedTypography
import com.revbackup.app.ui.theme.pressBounce
import com.revbackup.app.ui.theme.rememberRevHaptics
import com.revbackup.core.api.SchedulePlannerMath
import com.revbackup.core.model.*

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun SchedulePermissionsSheet(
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
internal fun SchedulePermissionCheckRow(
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
internal fun ScheduleRoutineCard(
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
internal fun MiniWeekDots(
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

