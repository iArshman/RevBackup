package com.revbackup.app.ui.screens

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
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
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.revbackup.app.RevFeatureFlags
import com.revbackup.app.ui.components.*
import com.revbackup.app.ui.theme.emphasizedTypography
import com.revbackup.app.ui.theme.pressBounce
import com.revbackup.app.ui.theme.rememberPressMorphShape
import com.revbackup.app.ui.theme.rememberRevHaptics
import com.revbackup.core.api.SchedulePlannerMath
import com.revbackup.core.model.*
import kotlin.math.roundToInt

@Composable
internal fun ScheduleSaveToAndRulesSection(
    uiTab: String,
    destinations: List<DestinationConfig>,
    destId: String,
    requireWifi: Boolean,
    batteryMode: String,
    minBattery: Float,
    keepCount: Int,
    onDestIdChange: (String) -> Unit,
    onRequireWifiChange: (Boolean) -> Unit,
    onBatteryModeChange: (String) -> Unit,
    onMinBatteryChange: (Float) -> Unit,
    onKeepCountChange: (Int) -> Unit,
    onOpenCloud: () -> Unit
) {
    val cs = MaterialTheme.colorScheme
    val haptics = rememberRevHaptics()
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        ExpressiveSectionLabel("Save to & rules", Icons.Rounded.Tune)

        // Destinations strip
        LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            val visibleDests = if (RevFeatureFlags.isCloudEnabled) destinations else destinations.filter { it.id == "local" }
            val allDests = if (visibleDests.any { it.id == "local" }) visibleDests
            else listOf(DestinationConfig(id = "local", name = "This phone", type = "local", pathOrRemote = "")) + visibleDests
            items(allDests, key = { it.id }) { d ->
                val isLocal = d.id == "local"
                FilterChip(
                    selected = destId == d.id,
                    onClick = { haptics.tick(); onDestIdChange(d.id) },
                    shape = CircleShape,
                    leadingIcon = {
                        Icon(
                            imageVector = if (isLocal) Icons.Rounded.PhoneAndroid else Icons.Rounded.CloudQueue,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp)
                        )
                    },
                    label = { Text(if (isLocal) "This phone" else d.name) }
                )
            }
            if (RevFeatureFlags.isCloudEnabled) {
                item {
                    AssistChip(
                        onClick = onOpenCloud,
                        shape = CircleShape,
                        leadingIcon = { Icon(Icons.Rounded.Add, contentDescription = null, modifier = Modifier.size(16.dp)) },
                        label = { Text("Add cloud") }
                    )
                }
            }
        }

        // Expressive Connected Group (3dp inner gap, 20dp outer / 4dp inner radius)
        Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
            ConnectedGroupItem(
                title = "Wi-Fi only",
                subtitle = "Wait until connected to Wi-Fi",
                icon = Icons.Rounded.Wifi,
                iconBg = cs.primaryContainer,
                iconTint = cs.onPrimaryContainer,
                position = ConnectedGroupPosition.TOP,
                toggleChecked = requireWifi,
                onToggleChange = { onRequireWifiChange(it) }
            )

            Surface(
                shape = connectedGroupShape(ConnectedGroupPosition.MIDDLE),
                color = cs.surfaceContainer,
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 14.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Box(
                            modifier = Modifier
                                .size(40.dp)
                                .clip(RoundedCornerShape(14.dp))
                                .background(cs.secondaryContainer),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.BatteryChargingFull,
                                contentDescription = null,
                                tint = cs.onSecondaryContainer,
                                modifier = Modifier.size(20.dp)
                            )
                        }
                        Column {
                            Text(
                                text = "Power requirement",
                                style = MaterialTheme.typography.titleMedium,
                                color = cs.onSurface
                            )
                            Text(
                                text = when (batteryMode) {
                                    SchedulePlannerMath.BATTERY_CONDITION_CHARGING -> "Run only while plugged in"
                                    SchedulePlannerMath.BATTERY_CONDITION_MIN_PERCENT -> "Run only above ${minBattery.roundToInt()}% battery"
                                    else -> "Run on any battery level"
                                },
                                style = MaterialTheme.typography.bodySmall,
                                color = cs.onSurfaceVariant
                            )
                        }
                    }

                    M3ExpressiveConnectedButtonGroup(
                        options = listOf(
                            M3ConnectedOption(SchedulePlannerMath.BATTERY_CONDITION_NONE, "Any"),
                            M3ConnectedOption(SchedulePlannerMath.BATTERY_CONDITION_CHARGING, "Charging"),
                            M3ConnectedOption(SchedulePlannerMath.BATTERY_CONDITION_MIN_PERCENT, "Min %")
                        ),
                        selectedId = batteryMode,
                        onSelect = { onBatteryModeChange(it) },
                        height = 42.dp
                    )

                    AnimatedVisibility(visible = batteryMode == SchedulePlannerMath.BATTERY_CONDITION_MIN_PERCENT) {
                        Column(modifier = Modifier.padding(top = 2.dp)) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Text(
                                    "Minimum battery",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = cs.onSurfaceVariant
                                )
                                Text(
                                    "${minBattery.roundToInt()}%",
                                    style = MaterialTheme.emphasizedTypography.labelLarge,
                                    color = cs.primary
                                )
                            }
                            Slider(
                                value = minBattery,
                                onValueChange = { onMinBatteryChange(it) },
                                valueRange = 10f..80f,
                                steps = 6
                            )
                        }
                    }
                }
            }

            Surface(
                shape = connectedGroupShape(ConnectedGroupPosition.BOTTOM),
                color = cs.surfaceContainer,
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = 16.dp, end = 8.dp, top = 12.dp, bottom = 12.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(
                        modifier = Modifier.weight(1f),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Box(
                            modifier = Modifier
                                .size(40.dp)
                                .clip(RoundedCornerShape(14.dp))
                                .background(cs.tertiaryContainer),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.AutoDelete,
                                contentDescription = null,
                                tint = cs.onTertiaryContainer,
                                modifier = Modifier.size(20.dp)
                            )
                        }
                        Column(modifier = Modifier.weight(1f)) {
                            Text("Backups to keep", style = MaterialTheme.typography.titleMedium, color = cs.onSurface)
                            Text(
                                "Older copies auto-deleted",
                                style = MaterialTheme.typography.bodySmall,
                                color = cs.onSurfaceVariant
                            )
                        }
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        IconButton(
                            onClick = { if (keepCount > 1) { haptics.tick(); onKeepCountChange(keepCount - 1) } },
                            enabled = keepCount > 1
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(34.dp)
                                    .clip(CircleShape)
                                    .background(cs.surfaceContainerHighest),
                                contentAlignment = Alignment.Center
                            ) {
                                Icon(Icons.Rounded.Remove, contentDescription = "Decrease keep count", modifier = Modifier.size(18.dp))
                            }
                        }
                        Text(
                            text = "$keepCount",
                            style = MaterialTheme.emphasizedTypography.titleMedium,
                            modifier = Modifier.padding(horizontal = 4.dp)
                        )
                        IconButton(
                            onClick = { if (keepCount < 30) { haptics.tick(); onKeepCountChange(keepCount + 1) } },
                            enabled = keepCount < 30
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(34.dp)
                                    .clip(CircleShape)
                                    .background(cs.surfaceContainerHighest),
                                contentAlignment = Alignment.Center
                            ) {
                                Icon(Icons.Rounded.Add, contentDescription = "Increase keep count", modifier = Modifier.size(18.dp))
                            }
                        }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun ScheduleMoreOptionsSection(
    uiTab: String,
    appsTargetMode: String,
    isRooted: Boolean,
    showMoreOptions: Boolean,
    name: String,
    users: List<AndroidUser>,
    usersSpec: String,
    backupMode: String,
    action: String,
    onToggleMoreOptions: () -> Unit,
    onNameChange: (String) -> Unit,
    onUsersSpecChange: (String) -> Unit,
    onBackupModeChange: (String) -> Unit,
    onActionChange: (String) -> Unit
) {
    val cs = MaterialTheme.colorScheme
    val haptics = rememberRevHaptics()
    Surface(
        shape = RoundedCornerShape(22.dp),
        color = cs.surfaceContainer,
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { haptics.tick(); onToggleMoreOptions() }
                    .padding(horizontal = 16.dp, vertical = 14.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Box(
                        modifier = Modifier
                            .size(38.dp)
                            .clip(RoundedCornerShape(12.dp))
                            .background(cs.surfaceContainerHighest),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            Icons.Rounded.SettingsSuggest,
                            contentDescription = null,
                            tint = cs.onSurfaceVariant,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                    Column {
                        Text(
                            text = "More options",
                            style = MaterialTheme.emphasizedTypography.titleSmall,
                            color = cs.onSurface
                        )
                        Text(
                            text = "Name: $name",
                            style = MaterialTheme.typography.bodySmall,
                            color = cs.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
                Icon(
                    imageVector = if (showMoreOptions) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore,
                    contentDescription = null,
                    tint = cs.onSurfaceVariant
                )
            }

            AnimatedVisibility(visible = showMoreOptions) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = 16.dp, end = 16.dp, bottom = 16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    OutlinedTextField(
                        value = name,
                        onValueChange = { onNameChange(it) },
                        label = { Text("Schedule name") },
                        shape = RoundedCornerShape(16.dp),
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )

                    if (uiTab == "apps" && appsTargetMode != "config" && isRooted && users.size > 1) {
                        Text("Phone profiles", style = MaterialTheme.typography.labelLarge, color = cs.onSurfaceVariant)
                        LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            item {
                                FilterChip(
                                    selected = usersSpec == "all",
                                    onClick = { onUsersSpecChange("all") },
                                    shape = CircleShape,
                                    label = { Text("All profiles") }
                                )
                            }
                            items(users) { u ->
                                val selIds = if (usersSpec == "all") emptySet()
                                else usersSpec.split(",").mapNotNull { it.trim().toIntOrNull() }.toSet()
                                val isSel = usersSpec != "all" && selIds.contains(u.id)
                                FilterChip(
                                    selected = isSel,
                                    onClick = {
                                        val next = if (isSel) selIds - u.id else selIds + u.id
                                        onUsersSpecChange(if (next.isEmpty()) "0" else next.sorted().joinToString(","))
                                    },
                                    shape = CircleShape,
                                    label = { Text(u.name) }
                                )
                            }
                        }
                    }

                    if (uiTab == "apps" && appsTargetMode != "config" && isRooted) {
                        Text("Engine mode", style = MaterialTheme.typography.labelLarge, color = cs.onSurfaceVariant)
                        M3ExpressiveConnectedButtonGroup(
                            options = listOf(
                                M3ConnectedOption("full", "Full"),
                                M3ConnectedOption("snapshot", "Snapshot"),
                                M3ConnectedOption("mirror", "Mirror")
                            ),
                            selectedId = backupMode,
                            onSelect = { onBackupModeChange(it) },
                            height = 42.dp
                        )
                        M3ExpressiveConnectedButtonGroup(
                            options = listOf(
                                M3ConnectedOption("backup", "Auto-Backup"),
                                M3ConnectedOption("restore", "Auto-Restore")
                            ),
                            selectedId = action,
                            onSelect = { onActionChange(it) },
                            height = 42.dp
                        )
                    }
                }
            }
        }
    }
}

@Composable
internal fun ExpressiveSectionLabel(
    title: String,
    icon: ImageVector
) {
    val cs = MaterialTheme.colorScheme
    Row(
        modifier = Modifier.padding(horizontal = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = cs.primary,
            modifier = Modifier.size(18.dp)
        )
        Text(
            text = title,
            style = MaterialTheme.emphasizedTypography.titleSmall,
            color = cs.primary
        )
    }
}
