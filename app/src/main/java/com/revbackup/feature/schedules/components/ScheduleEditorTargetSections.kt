package com.revbackup.app.ui.screens

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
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
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.revbackup.app.ui.components.*
import com.revbackup.app.ui.theme.LocalRevMotionScheme
import com.revbackup.app.ui.theme.emphasizedTypography
import com.revbackup.app.ui.theme.pressBounce
import com.revbackup.app.ui.theme.rememberPressMorphShape
import com.revbackup.app.ui.theme.rememberRevHaptics
import com.revbackup.core.model.*
import kotlin.math.roundToInt

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun ScheduleWhatToBackupSection(
    uiTab: String,
    appsTargetMode: String,
    cron: String,
    selectedConfigId: String,
    tagFilter: String,
    selectedPackages: Set<String>,
    selectedSpecials: Set<String>,
    folderPath: String,
    selectedItems: Set<String>,
    showCustomItems: Boolean,
    isRooted: Boolean,
    isPrivileged: Boolean,
    defaultItems: Set<String>,
    everythingItems: Set<String>,
    installedApps: List<AppEntry>,
    appLabelConfigs: List<AppLabelConfig>,
    availableTags: List<String>,
    onUiTabChange: (String) -> Unit,
    onAppsTargetModeChange: (String) -> Unit,
    onSelectedConfigIdChange: (String) -> Unit,
    onTagFilterChange: (String) -> Unit,
    onSelectedSpecialsChange: (Set<String>) -> Unit,
    onFolderPathChange: (String) -> Unit,
    onSelectedItemsChange: (Set<String>) -> Unit,
    onToggleCustomItems: () -> Unit,
    onOpenAppPicker: () -> Unit,
    onRefreshAutoName: (String, String, String) -> Unit
) {
    val cs = MaterialTheme.colorScheme
    val haptics = rememberRevHaptics()
    fun refreshAutoName(tab: String = uiTab, mode: String = appsTargetMode, freq: String = cron) =
        onRefreshAutoName(tab, mode, freq)
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        ExpressiveSectionLabel("What to back up", Icons.Rounded.Inventory2)

        M3ExpressiveConnectedButtonGroup(
            options = listOf(
                M3ConnectedOption("apps", "Apps", Icons.Rounded.Apps),
                M3ConnectedOption("phone_data", "Phone data", Icons.Rounded.Sms),
                M3ConnectedOption("folder", "Folders", Icons.Rounded.FolderCopy)
            ),
            selectedId = uiTab,
            onSelect = { key ->
                onUiTabChange(key)
                refreshAutoName(tab = key)
            },
            height = 48.dp
        )

        Surface(
            shape = RoundedCornerShape(24.dp),
            color = cs.surfaceContainer,
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                when (uiTab) {
                    "apps" -> {
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            val scopes = buildList {
                                add("all" to "All user apps")
                                add("set" to "Pick apps")
                                if (availableTags.isNotEmpty()) add("tag" to "By label")
                                if (appLabelConfigs.isNotEmpty() || appsTargetMode == "config") add("config" to "Label config")
                            }
                            scopes.forEach { (k, lbl) ->
                                FilterChip(
                                    selected = appsTargetMode == k,
                                    onClick = {
                                        haptics.tick()
                                        onAppsTargetModeChange(k)
                                        refreshAutoName(mode = k)
                                    },
                                    shape = CircleShape,
                                    label = { Text(lbl) }
                                )
                            }
                        }

                        if (appsTargetMode == "set") {
                            val previewText = when {
                                selectedPackages.isEmpty() -> "Choose apps to back up"
                                selectedPackages.size == 1 -> installedApps.firstOrNull { it.packageName == selectedPackages.first() }?.label ?: "1 app selected"
                                else -> "${selectedPackages.size} apps selected · Tap to edit"
                            }
                            M3ExpressiveButton(
                                text = previewText,
                                icon = Icons.Rounded.Checklist,
                                style = M3ButtonStyle.TONAL,
                                size = M3ButtonSize.DEFAULT,
                                onClick = { onOpenAppPicker() },
                                modifier = Modifier.fillMaxWidth()
                            )
                        }

                        if (appsTargetMode == "tag") {
                            FlowRow(
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                verticalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                availableTags.forEach { tag ->
                                    FilterChip(
                                        selected = tagFilter.equals(tag, ignoreCase = true),
                                        onClick = { haptics.tick(); onTagFilterChange(tag) },
                                        shape = CircleShape,
                                        label = { Text("#$tag") }
                                    )
                                }
                            }
                        }

                        if (appsTargetMode == "config") {
                            if (appLabelConfigs.isEmpty()) {
                                Text(
                                    text = "Create an App Label Config in Settings first.",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = cs.onSurfaceVariant
                                )
                            } else {
                                FlowRow(
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    verticalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    appLabelConfigs.forEach { cfg ->
                                        FilterChip(
                                            selected = selectedConfigId == cfg.id,
                                            onClick = { haptics.tick(); onSelectedConfigIdChange(cfg.id) },
                                            shape = CircleShape,
                                            label = { Text("${cfg.name} (${cfg.labelName})") }
                                        )
                                    }
                                }
                            }
                        }

                        if (appsTargetMode != "config") {
                            HorizontalDivider(color = cs.outlineVariant.copy(alpha = 0.28f))
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = "Include",
                                    style = MaterialTheme.emphasizedTypography.labelLarge,
                                    color = cs.onSurfaceVariant
                                )
                                TextButton(
                                    onClick = { onToggleCustomItems() },
                                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp)
                                ) {
                                    Text(
                                        if (showCustomItems) "Done" else "Customize",
                                        style = MaterialTheme.emphasizedTypography.labelMedium
                                    )
                                }
                            }

                            val defaultLabel = when {
                                isRooted -> "App + Data"
                                isPrivileged -> "App + Perms"
                                else -> "App + Media"
                            }
                            val activePresetId = when (selectedItems) {
                                defaultItems -> "default"
                                everythingItems -> "all"
                                setOf("apk") -> "apk"
                                else -> "custom"
                            }
                            M3ExpressiveConnectedButtonGroup(
                                options = listOf(
                                    M3ConnectedOption("default", defaultLabel),
                                    M3ConnectedOption("all", "Everything"),
                                    M3ConnectedOption("apk", "APK only")
                                ),
                                selectedId = activePresetId,
                                onSelect = { id ->
                                    onSelectedItemsChange(when (id) {
                                        "all" -> everythingItems
                                        "apk" -> setOf("apk")
                                        else -> defaultItems
                                    })
                                },
                                height = 42.dp
                            )

                            AnimatedVisibility(visible = showCustomItems) {
                                FlowRow(
                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                    verticalArrangement = Arrangement.spacedBy(6.dp),
                                    modifier = Modifier.padding(top = 4.dp)
                                ) {
                                    val itemPool = when {
                                        isRooted -> listOf(
                                            "apk" to "APK",
                                            "data" to "App Data",
                                            "data_de" to "Protected",
                                            "media" to "Media",
                                            "obb" to "OBB",
                                            "external" to "Android/data",
                                            "permissions" to "Permissions",
                                            "profiles" to "ART Profiles"
                                        )
                                        isPrivileged -> listOf(
                                            "apk" to "APK",
                                            "media" to "Media",
                                            "obb" to "OBB",
                                            "external" to "Android/data",
                                            "permissions" to "Permissions"
                                        )
                                        else -> listOf(
                                            "apk" to "APK",
                                            "media" to "Media",
                                            "obb" to "OBB",
                                            "external" to "External"
                                        )
                                    }
                                    itemPool.forEach { (key, lbl) ->
                                        val checked = selectedItems.contains(key)
                                        FilterChip(
                                            selected = checked,
                                            onClick = {
                                                haptics.tick()
                                                val next = if (checked) selectedItems - key else selectedItems + key
                                                if (next.isNotEmpty()) onSelectedItemsChange(next)
                                            },
                                            shape = CircleShape,
                                            label = { Text(lbl) }
                                        )
                                    }
                                }
                            }
                        }
                    }

                    "phone_data" -> {
                        val visibleOptions = phoneDataScheduleOptions.filter { isRooted || !it.rootOnly }
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            visibleOptions.forEach { opt ->
                                val checked = selectedSpecials.contains(opt.key)
                                FilterChip(
                                    selected = checked,
                                    onClick = {
                                        haptics.tick()
                                        onSelectedSpecialsChange(if (checked) selectedSpecials - opt.key else selectedSpecials + opt.key)
                                        refreshAutoName()
                                    },
                                    shape = CircleShape,
                                    leadingIcon = {
                                        Icon(opt.icon, contentDescription = null, modifier = Modifier.size(16.dp))
                                    },
                                    label = { Text(opt.label) }
                                )
                            }
                        }
                        if (!isRooted) {
                            Text(
                                text = "Wi-Fi passwords, Bluetooth & system settings unlock with root.",
                                style = MaterialTheme.typography.bodySmall,
                                color = cs.onSurfaceVariant
                            )
                        }
                    }

                    "folder" -> {
                        val commonFolders = listOf(
                            "Downloads" to "/sdcard/Download",
                            "Documents" to "/sdcard/Documents",
                            "Pictures" to "/sdcard/Pictures",
                            "Camera" to "/sdcard/DCIM/Camera",
                            "Music" to "/sdcard/Music"
                        )
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            commonFolders.forEach { (label, path) ->
                                FilterChip(
                                    selected = folderPath == path,
                                    onClick = {
                                        haptics.tick()
                                        onFolderPathChange(path)
                                        refreshAutoName()
                                    },
                                    shape = CircleShape,
                                    label = { Text(label) }
                                )
                            }
                        }
                        OutlinedTextField(
                            value = folderPath,
                            onValueChange = {
                                onFolderPathChange(it)
                                refreshAutoName()
                            },
                            label = { Text("Folder path") },
                            placeholder = { Text("/sdcard/Download") },
                            shape = RoundedCornerShape(16.dp),
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                }
            }
        }
    }
}

@Composable
internal fun ScheduleWhenToRunSection(
    cron: String,
    atTime: String,
    selectedDays: Set<Int>,
    todayDow: Int,
    use24Hour: Boolean,
    weeklyCadenceText: String,
    dayShortLabels: List<String>,
    timePresets: List<String>,
    onCronChange: (String) -> Unit,
    onAtTimeChange: (String) -> Unit,
    onSelectedDaysChange: (Set<Int>) -> Unit,
    onOpenTimePicker: () -> Unit,
    onFormatDisplayTime: (String) -> String,
    onRefreshAutoNameForFreq: (String) -> Unit
) {
    val cs = MaterialTheme.colorScheme
    val haptics = rememberRevHaptics()
    val scheme = LocalRevMotionScheme.current
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        ExpressiveSectionLabel("When to run", Icons.Rounded.Schedule)

        M3ExpressiveConnectedButtonGroup(
            options = listOf(
                M3ConnectedOption("daily", "Daily"),
                M3ConnectedOption("weekly", "Weekly"),
                M3ConnectedOption("hourly", "Hourly")
            ),
            selectedId = cron,
            onSelect = { k ->
                onCronChange(k)
                if (k == "weekly" && selectedDays.size == 7) {
                    // Avoid confusing "Weekly with all 7 days selected" default
                    onSelectedDaysChange(setOf(todayDow))
                } else if (k == "daily") {
                    onSelectedDaysChange(setOf(0, 1, 2, 3, 4, 5, 6))
                }
                onRefreshAutoNameForFreq(k)
            },
            height = 46.dp
        )

        AnimatedVisibility(visible = cron != "hourly") {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                // Expressive Time Display Tile (Google Clock style)
                val timeSource = remember { MutableInteractionSource() }
                Surface(
                    onClick = {
                        haptics.click()
                        onOpenTimePicker()
                    },
                    interactionSource = timeSource,
                    shape = rememberPressMorphShape(timeSource, restRadius = 24.dp, pressedRadius = 16.dp),
                    color = cs.surfaceContainer,
                    modifier = Modifier
                        .fillMaxWidth()
                        .pressBounce(timeSource, 0.985f)
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 18.dp, vertical = 16.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(14.dp)
                        ) {
                            M3ExpressiveShapeBadge(
                                icon = Icons.Rounded.AccessTimeFilled,
                                shapeKind = M3ShapeKind.COOKIE_9_SIDED,
                                containerColor = cs.primaryContainer,
                                iconTint = cs.onPrimaryContainer,
                                size = 46.dp,
                                iconSize = 22.dp
                            )
                            Column {
                                Text(
                                    text = "Backup time",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = cs.onSurfaceVariant
                                )
                                Text(
                                    text = onFormatDisplayTime(atTime),
                                    style = MaterialTheme.emphasizedTypography.displaySmall,
                                    color = cs.onSurface
                                )
                            }
                        }
                        Surface(
                            shape = CircleShape,
                            color = cs.secondaryContainer
                        ) {
                            Text(
                                text = "Edit",
                                style = MaterialTheme.emphasizedTypography.labelMedium,
                                color = cs.onSecondaryContainer,
                                modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp)
                            )
                        }
                    }
                }

                // Quick time preset connected bar
                M3ExpressiveConnectedButtonGroup(
                    options = timePresets.map { t ->
                        val compactLabel = if (use24Hour) {
                            t
                        } else {
                            val h = t.substringBefore(":").toIntOrNull() ?: 2
                            val amPm = if (h < 12) "AM" else "PM"
                            val h12 = when {
                                h == 0 -> 12
                                h > 12 -> h - 12
                                else -> h
                            }
                            "$h12 $amPm"
                        }
                        M3ConnectedOption(t, compactLabel)
                    },
                    selectedId = atTime,
                    onSelect = onAtTimeChange,
                    height = 40.dp
                )
            }
        }

        // Weekly Day Selector Card with unambiguous 2-letter labels + quick day presets
        AnimatedVisibility(visible = cron == "weekly") {
            Surface(
                shape = RoundedCornerShape(24.dp),
                color = cs.surfaceContainer,
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "Repeat on",
                            style = MaterialTheme.emphasizedTypography.titleSmall,
                            color = cs.onSurface
                        )
                        Text(
                            text = weeklyCadenceText,
                            style = MaterialTheme.typography.labelSmall,
                            color = cs.primary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.padding(start = 8.dp)
                        )
                    }

                    // 7 expressive morphing day toggles (Circle when active, rounded squircle when inactive)
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        dayShortLabels.forEachIndexed { idx, label ->
                            val active = selectedDays.contains(idx)
                            val cornerR by animateDpAsState(
                                targetValue = if (active) 22.dp else 12.dp,
                                animationSpec = scheme.fastSpatial(),
                                label = "day_corner_$idx"
                            )
                            val bg by animateColorAsState(
                                targetValue = if (active) cs.primary else cs.surfaceContainerHigh,
                                animationSpec = scheme.fastEffects(),
                                label = "day_bg_$idx"
                            )
                            val fg by animateColorAsState(
                                targetValue = if (active) cs.onPrimary else cs.onSurfaceVariant,
                                animationSpec = scheme.fastEffects(),
                                label = "day_fg_$idx"
                            )
                            val daySource = remember { MutableInteractionSource() }
                            Surface(
                                onClick = {
                                    haptics.tick()
                                    val next = if (active) selectedDays - idx else selectedDays + idx
                                    if (next.isNotEmpty()) onSelectedDaysChange(next)
                                },
                                interactionSource = daySource,
                                shape = RoundedCornerShape(cornerR),
                                color = bg,
                                modifier = Modifier
                                    .weight(1f)
                                    .height(48.dp)
                                    .pressBounce(daySource, 0.92f)
                            ) {
                                Box(contentAlignment = Alignment.Center) {
                                    Text(
                                        text = label,
                                        style = if (active) MaterialTheme.emphasizedTypography.labelLarge
                                        else MaterialTheme.typography.labelMedium,
                                        color = fg,
                                        maxLines = 1,
                                        softWrap = false
                                    )
                                }
                            }
                        }
                    }

                    // 1-tap Weekdays / Weekends / Every day presets
                    val dayPresetId = when (selectedDays) {
                        setOf(1, 2, 3, 4, 5) -> "weekdays"
                        setOf(0, 6) -> "weekends"
                        setOf(0, 1, 2, 3, 4, 5, 6) -> "all"
                        else -> ""
                    }
                    M3ExpressiveConnectedButtonGroup(
                        options = listOf(
                            M3ConnectedOption("weekdays", "Weekdays"),
                            M3ConnectedOption("weekends", "Weekends"),
                            M3ConnectedOption("all", "Every day")
                        ),
                        selectedId = dayPresetId,
                        onSelect = { preset ->
                            onSelectedDaysChange(when (preset) {
                                "weekdays" -> setOf(1, 2, 3, 4, 5)
                                "weekends" -> setOf(0, 6)
                                else -> setOf(0, 1, 2, 3, 4, 5, 6)
                            })
                        },
                        height = 38.dp
                    )
                }
            }
        }
    }
}

/**
 * Full Material 3 TimePicker dialog supporting both Clock Dial and Keyboard TimeInput toggle,
 * sized cleanly so the dial never clips on compact screens.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ExpressiveTimePickerDialog(
    initialTime: String,
    is24Hour: Boolean,
    onConfirm: (String) -> Unit,
    onDismiss: () -> Unit
) {
    val cs = MaterialTheme.colorScheme
    val parts = initialTime.split(":")
    val initHour = parts.getOrNull(0)?.toIntOrNull()?.coerceIn(0, 23) ?: 2
    val initMin = parts.getOrNull(1)?.toIntOrNull()?.coerceIn(0, 59) ?: 0
    val pickerState = rememberTimePickerState(
        initialHour = initHour,
        initialMinute = initMin,
        is24Hour = is24Hour
    )
    var useKeyboardInput by remember { mutableStateOf(false) }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Surface(
            shape = RoundedCornerShape(28.dp),
            color = cs.surfaceContainerHigh,
            tonalElevation = 6.dp,
            modifier = Modifier
                .padding(horizontal = 16.dp)
                .widthIn(min = 310.dp, max = 380.dp)
        ) {
            Column(
                modifier = Modifier.padding(24.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Text(
                    text = if (useKeyboardInput) "Enter time" else "Select time",
                    style = MaterialTheme.emphasizedTypography.labelLarge,
                    color = cs.onSurfaceVariant,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(bottom = 18.dp)
                )

                AnimatedContent(
                    targetState = useKeyboardInput,
                    label = "time_picker_mode"
                ) { keyboard ->
                    if (keyboard) {
                        TimeInput(state = pickerState)
                    } else {
                        TimePicker(state = pickerState)
                    }
                }

                Spacer(Modifier.height(12.dp))

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    IconButton(onClick = { useKeyboardInput = !useKeyboardInput }) {
                        Icon(
                            imageVector = if (useKeyboardInput) Icons.Rounded.Schedule else Icons.Rounded.Keyboard,
                            contentDescription = if (useKeyboardInput) "Switch to clock dial" else "Switch to keyboard input",
                            tint = cs.onSurfaceVariant
                        )
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        TextButton(onClick = onDismiss) {
                            Text("Cancel")
                        }
                        M3ExpressiveButton(
                            text = "Set time",
                            style = M3ButtonStyle.FILLED,
                            size = M3ButtonSize.SMALL,
                            onClick = {
                                onConfirm("%02d:%02d".format(pickerState.hour, pickerState.minute))
                            }
                        )
                    }
                }
            }
        }
    }
}
