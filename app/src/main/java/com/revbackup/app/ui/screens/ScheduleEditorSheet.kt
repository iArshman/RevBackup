package com.revbackup.app.ui.screens

import android.text.format.DateFormat
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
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
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.revbackup.app.RevFeatureFlags
import com.revbackup.app.ui.components.*
import com.revbackup.app.ui.theme.LocalRevMotionScheme
import com.revbackup.app.ui.theme.emphasizedTypography
import com.revbackup.app.ui.theme.pressBounce
import com.revbackup.app.ui.theme.rememberPressMorphShape
import com.revbackup.app.ui.theme.rememberRevHaptics
import com.revbackup.core.api.SchedulePlannerMath
import com.revbackup.core.model.*
import java.util.Calendar
import kotlin.math.roundToInt

/**
 * Native Material 3 Expressive Schedule Creator & Editor sheet.
 * Uses M3 Expressive connected button groups, connected list items, shape-morphing day toggles,
 * a full M3 TimePicker dialog (with Clock Dial + Keyboard TimeInput toggle), and a sticky Save bar.
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
internal fun CreateScheduleSheet(
    initialJob: ScheduleJob? = null,
    initialCategory: String = "apps",
    isEditing: Boolean = false,
    destinations: List<DestinationConfig>,
    installedApps: List<AppEntry>,
    appTags: Map<String, List<String>> = emptyMap(),
    appLabelConfigs: List<AppLabelConfig> = emptyList(),
    users: List<AndroidUser>,
    isRooted: Boolean,
    isPrivileged: Boolean = isRooted,
    onOpenCloud: () -> Unit,
    onConfirm: (ScheduleJob) -> Unit,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    val cs = MaterialTheme.colorScheme
    val scheme = LocalRevMotionScheme.current
    val haptics = rememberRevHaptics()
    val use24Hour = remember(context) { DateFormat.is24HourFormat(context) }

    val defaultItems = remember(isRooted, isPrivileged) {
        when {
            isRooted -> setOf("apk", "data", "permissions")
            isPrivileged -> setOf("apk", "media", "permissions")
            else -> setOf("apk", "media")
        }
    }
    val everythingItems = remember(isRooted, isPrivileged) {
        when {
            isRooted -> setOf("apk", "data", "data_de", "media", "obb", "external", "permissions", "profiles")
            isPrivileged -> setOf("apk", "media", "obb", "external", "permissions")
            else -> setOf("apk", "media", "obb", "external")
        }
    }

    val rawStartCategory = initialJob?.category ?: initialCategory
    var uiTab by remember(initialJob, initialCategory) {
        mutableStateOf(
            when (rawStartCategory) {
                "folder" -> "folder"
                "phone_data", "wifi", "wallpapers" -> "phone_data"
                else -> "apps"
            }
        )
    }
    var appsTargetMode by remember(initialJob, initialCategory) {
        mutableStateOf(
            when {
                rawStartCategory == "app_config" -> "config"
                initialJob?.targetMode == "single" -> "set"
                else -> initialJob?.targetMode ?: "all"
            }
        )
    }
    var selectedConfigId by remember(initialJob, appLabelConfigs) {
        mutableStateOf(
            initialJob?.configId?.ifBlank { appLabelConfigs.firstOrNull()?.id.orEmpty() }
                ?: appLabelConfigs.firstOrNull()?.id.orEmpty()
        )
    }
    var selectedPackages by remember(initialJob) { mutableStateOf(initialJob?.packages?.toSet() ?: emptySet()) }
    var tagFilter by remember(initialJob) { mutableStateOf(initialJob?.tagFilter.orEmpty()) }

    var selectedSpecials by remember(initialJob, initialCategory) {
        mutableStateOf(
            when {
                rawStartCategory == "wifi" -> setOf("wifi")
                rawStartCategory == "wallpapers" -> setOf("wallpaper")
                !initialJob?.specialCategories.isNullOrEmpty() -> initialJob.specialCategories.toSet()
                else -> setOf("messages", "call_logs", "contacts")
            }
        )
    }

    var folderPath by remember(initialJob) {
        mutableStateOf(initialJob?.folderPath?.ifBlank { "/sdcard/Download" } ?: "/sdcard/Download")
    }
    var selectedItems by remember(initialJob) {
        mutableStateOf(initialJob?.items?.takeIf { it.isNotEmpty() }?.toSet() ?: defaultItems)
    }
    var backupMode by remember(initialJob) { mutableStateOf(initialJob?.mode ?: "full") }
    var action by remember(initialJob) { mutableStateOf(initialJob?.action ?: "backup") }
    var usersSpec by remember(initialJob) { mutableStateOf(initialJob?.usersSpec ?: if (users.size > 1) "all" else "0") }
    var cron by remember(initialJob) { mutableStateOf(initialJob?.cron ?: "daily") }
    var atTime by remember(initialJob) { mutableStateOf(initialJob?.atTime ?: "02:00") }

    val todayDow = remember { (Calendar.getInstance().get(Calendar.DAY_OF_WEEK) - 1).coerceIn(0, 6) }
    var selectedDays by remember(initialJob) {
        mutableStateOf(
            when {
                initialJob != null && initialJob.days.isNotEmpty() -> initialJob.days.filter { it in 0..6 }.toSet()
                initialJob?.cron == "weekly" -> setOf(todayDow)
                else -> setOf(0, 1, 2, 3, 4, 5, 6)
            }
        )
    }
    var destId by remember(initialJob) { mutableStateOf(initialJob?.destId ?: destinations.firstOrNull()?.id ?: "local") }
    var keepCount by remember(initialJob) { mutableIntStateOf(initialJob?.keepCount ?: 5) }
    var requireWifi by remember(initialJob) { mutableStateOf(initialJob?.requireWifi ?: true) }

    var batteryMode by remember(initialJob) {
        mutableStateOf(
            when (initialJob?.batteryCondition?.trim()?.lowercase()) {
                SchedulePlannerMath.BATTERY_CONDITION_NONE -> SchedulePlannerMath.BATTERY_CONDITION_NONE
                SchedulePlannerMath.BATTERY_CONDITION_CHARGING -> SchedulePlannerMath.BATTERY_CONDITION_CHARGING
                SchedulePlannerMath.BATTERY_CONDITION_MIN_PERCENT, "min_percent", "percent" -> SchedulePlannerMath.BATTERY_CONDITION_MIN_PERCENT
                else -> when {
                    initialJob == null -> SchedulePlannerMath.BATTERY_CONDITION_CHARGING
                    initialJob.requireCharging -> SchedulePlannerMath.BATTERY_CONDITION_CHARGING
                    initialJob.minBattery > 0 -> SchedulePlannerMath.BATTERY_CONDITION_MIN_PERCENT
                    else -> SchedulePlannerMath.BATTERY_CONDITION_NONE
                }
            }
        )
    }
    var minBattery by remember(initialJob) {
        mutableFloatStateOf((initialJob?.minBattery?.takeIf { it > 0 } ?: 30).coerceIn(10, 80).toFloat())
    }

    fun buildSuggestedName(tab: String, mode: String, freq: String): String {
        val freqPrefix = when (freq) {
            "weekly" -> "Weekly"
            "hourly" -> "Hourly"
            else -> "Nightly"
        }
        return when {
            tab == "apps" && mode == "config" -> "$freqPrefix Config Backup"
            tab == "folder" -> {
                val leaf = folderPath.trimEnd('/').substringAfterLast('/').ifBlank { "Folder" }
                "$freqPrefix $leaf Backup"
            }
            tab == "phone_data" -> when {
                selectedSpecials == setOf("wifi") -> "$freqPrefix Wi-Fi Backup"
                selectedSpecials == setOf("wallpaper") -> "$freqPrefix Wallpapers Backup"
                else -> "$freqPrefix Phone Data"
            }
            else -> "$freqPrefix Apps Backup"
        }
    }

    var name by remember(initialJob, initialCategory) {
        mutableStateOf(
            initialJob?.name?.ifBlank { buildSuggestedName(uiTab, appsTargetMode, cron) }
                ?: buildSuggestedName(uiTab, appsTargetMode, cron)
        )
    }
    var userEditedName by remember(initialJob) { mutableStateOf(isEditing) }

    var showAppPicker by remember { mutableStateOf(false) }
    var showTimePickerDialog by remember { mutableStateOf(false) }
    var showCustomItems by remember { mutableStateOf(false) }
    var showMoreOptions by remember { mutableStateOf(false) }

    val availableTags = remember(appTags) {
        appTags.values.flatten().distinct().sorted()
    }
    val dayShortLabels = listOf("Su", "Mo", "Tu", "We", "Th", "Fr", "Sa")
    val dayFullLabels = listOf("Sun", "Mon", "Tue", "Wed", "Thu", "Fri", "Sat")
    val timePresets = listOf("02:00", "04:00", "12:00", "22:00")

    fun refreshAutoName(tab: String = uiTab, mode: String = appsTargetMode, freq: String = cron) {
        if (!userEditedName) {
            name = buildSuggestedName(tab, mode, freq)
        }
    }

    fun formatDisplayTime(hhMm: String): String =
        if (use24Hour) hhMm else formatFriendly12h(hhMm)

    val weeklyCadenceText = remember(selectedDays, atTime, use24Hour) {
        val sorted = selectedDays.filter { it in 0..6 }.sorted()
        val timeStr = formatDisplayTime(atTime)
        when {
            sorted.size == 7 -> "Every day at $timeStr"
            sorted == listOf(1, 2, 3, 4, 5) -> "Weekdays (Mon–Fri) at $timeStr"
            sorted == listOf(0, 6) -> "Weekends (Sat & Sun) at $timeStr"
            sorted.isEmpty() -> "Pick at least one day"
            else -> "Every ${sorted.joinToString(", ") { dayFullLabels[it] }} at $timeStr"
        }
    }

    val destLabel = destinations.firstOrNull { it.id == destId }?.name
        ?: if (destId == "local") "This phone" else destId

    val liveSummary = buildString {
        append(
            when (uiTab) {
                "phone_data" -> {
                    val count = selectedSpecials.size
                    if (count == 0) "Select phone data"
                    else if (count == 1) phoneDataScheduleOptions.firstOrNull { it.key == selectedSpecials.first() }?.label ?: "1 item"
                    else "$count phone data items"
                }
                "folder" -> folderPath.trimEnd('/').substringAfterLast('/').ifBlank { "Custom folder" }
                else -> when (appsTargetMode) {
                    "config" -> appLabelConfigs.firstOrNull { it.id == selectedConfigId }?.name ?: "Label config"
                    "tag" -> if (tagFilter.isBlank()) "Pick a label" else "#$tagFilter"
                    "set" -> if (selectedPackages.isEmpty()) "Choose apps" else "${selectedPackages.size} app${if (selectedPackages.size == 1) "" else "s"}"
                    else -> "All user apps"
                }
            }
        )
        append(" · ")
        append(
            when (cron) {
                "hourly" -> "Every hour"
                "weekly" -> weeklyCadenceText
                else -> "Daily at ${formatDisplayTime(atTime)}"
            }
        )
        append(" · $destLabel")
    }

    val canSave = when (uiTab) {
        "phone_data" -> selectedSpecials.isNotEmpty()
        "folder" -> folderPath.isNotBlank()
        else -> when (appsTargetMode) {
            "config" -> selectedConfigId.isNotBlank()
            "set" -> selectedPackages.isNotEmpty()
            "tag" -> tagFilter.isNotBlank()
            else -> true
        }
    } && (cron != "weekly" || selectedDays.isNotEmpty())

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        containerColor = cs.surfaceContainerLow,
        shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp),
        dragHandle = { M3ExpressiveSheetDragHandle() },
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(max = 740.dp)
                .navigationBarsPadding()
        ) {
            // Sticky Expressive Header
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 20.dp, end = 12.dp, bottom = 12.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(
                        text = if (isEditing) "Edit schedule" else "New schedule",
                        style = MaterialTheme.emphasizedTypography.headlineSmall,
                        color = cs.onSurface
                    )
                    Text(
                        text = liveSummary,
                        style = MaterialTheme.typography.bodySmall,
                        color = cs.primary,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                IconButton(onClick = onDismiss) {
                    Icon(Icons.Rounded.Close, contentDescription = "Close editor")
                }
            }

            HorizontalDivider(color = cs.outlineVariant.copy(alpha = 0.28f))

            LazyColumn(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth(),
                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 16.dp),
                verticalArrangement = Arrangement.spacedBy(18.dp)
            ) {
                // SECTION 1: WHAT TO BACK UP
                item {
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
                                uiTab = key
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
                                                        appsTargetMode = k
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
                                                onClick = { showAppPicker = true },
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
                                                        onClick = { haptics.tick(); tagFilter = tag },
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
                                                            onClick = { haptics.tick(); selectedConfigId = cfg.id },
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
                                                    onClick = { showCustomItems = !showCustomItems },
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
                                                    selectedItems = when (id) {
                                                        "all" -> everythingItems
                                                        "apk" -> setOf("apk")
                                                        else -> defaultItems
                                                    }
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
                                                                if (next.isNotEmpty()) selectedItems = next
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
                                                        selectedSpecials = if (checked) selectedSpecials - opt.key else selectedSpecials + opt.key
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
                                                        folderPath = path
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
                                                folderPath = it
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

                // SECTION 2: WHEN TO RUN (Native M3 Expressive Frequency + Clock Time Tile + Morphing Day Pills)
                item {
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
                                cron = k
                                if (k == "weekly" && selectedDays.size == 7) {
                                    // Avoid confusing "Weekly with all 7 days selected" default
                                    selectedDays = setOf(todayDow)
                                } else if (k == "daily") {
                                    selectedDays = setOf(0, 1, 2, 3, 4, 5, 6)
                                }
                                refreshAutoName(freq = k)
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
                                        showTimePickerDialog = true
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
                                                    text = formatDisplayTime(atTime),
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
                                    onSelect = { atTime = it },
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
                                                    if (next.isNotEmpty()) selectedDays = next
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
                                            selectedDays = when (preset) {
                                                "weekdays" -> setOf(1, 2, 3, 4, 5)
                                                "weekends" -> setOf(0, 6)
                                                else -> setOf(0, 1, 2, 3, 4, 5, 6)
                                            }
                                        },
                                        height = 38.dp
                                    )
                                }
                            }
                        }
                    }
                }

                // SECTION 3: SAVE TO & RULES (Native M3 Expressive Connected Group Cards)
                item {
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
                                    onClick = { haptics.tick(); destId = d.id },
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
                                onToggleChange = { requireWifi = it }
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
                                        onSelect = { batteryMode = it },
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
                                                onValueChange = { minBattery = it },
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
                                            onClick = { if (keepCount > 1) { haptics.tick(); keepCount-- } },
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
                                            onClick = { if (keepCount < 30) { haptics.tick(); keepCount++ } },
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

                // SECTION 4: COLLAPSIBLE MORE OPTIONS
                item {
                    Surface(
                        shape = RoundedCornerShape(22.dp),
                        color = cs.surfaceContainer,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(modifier = Modifier.fillMaxWidth()) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable { haptics.tick(); showMoreOptions = !showMoreOptions }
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
                                        onValueChange = { name = it; userEditedName = true },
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
                                                    onClick = { usersSpec = "all" },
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
                                                        usersSpec = if (next.isEmpty()) "0" else next.sorted().joinToString(",")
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
                                            onSelect = { backupMode = it },
                                            height = 42.dp
                                        )
                                        M3ExpressiveConnectedButtonGroup(
                                            options = listOf(
                                                M3ConnectedOption("backup", "Auto-Backup"),
                                                M3ConnectedOption("restore", "Auto-Restore")
                                            ),
                                            selectedId = action,
                                            onSelect = { action = it },
                                            height = 42.dp
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }

            // Sticky Expressive Save Bar
            HorizontalDivider(color = cs.outlineVariant.copy(alpha = 0.28f))
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(cs.surfaceContainerLow)
                    .padding(horizontal = 16.dp, vertical = 12.dp)
            ) {
                M3ExpressiveButton(
                    text = if (isEditing) "Update schedule" else "Save schedule",
                    icon = Icons.Rounded.Check,
                    style = M3ButtonStyle.FILLED,
                    size = M3ButtonSize.MEDIUM,
                    enabled = canSave,
                    onClick = {
                        val resolvedCategory = when {
                            uiTab == "apps" && appsTargetMode == "config" -> "app_config"
                            uiTab == "folder" -> "folder"
                            uiTab == "phone_data" && selectedSpecials == setOf("wifi") -> "wifi"
                            uiTab == "phone_data" && selectedSpecials == setOf("wallpaper") -> "wallpapers"
                            uiTab == "phone_data" -> "phone_data"
                            else -> "apps"
                        }
                        val slug = name.trim().lowercase().replace(Regex("[^a-z0-9_-]"), "_").trim('_')
                            .ifBlank { "sched_${System.currentTimeMillis() % 10000}" }
                        val resolvedTargetMode = when {
                            resolvedCategory != "apps" -> "all"
                            appsTargetMode == "set" && selectedPackages.size == 1 -> "single"
                            else -> appsTargetMode
                        }
                        val resolvedCharging = batteryMode == SchedulePlannerMath.BATTERY_CONDITION_CHARGING
                        val resolvedMinBattery = when (batteryMode) {
                            SchedulePlannerMath.BATTERY_CONDITION_MIN_PERCENT -> minBattery.roundToInt()
                            else -> 0
                        }
                        val resolvedDays = when (cron) {
                            "weekly" -> selectedDays.filter { it in 0..6 }.sorted()
                            else -> listOf(0, 1, 2, 3, 4, 5, 6)
                        }
                        onConfirm(
                            ScheduleJob(
                                id = if (isEditing) (initialJob?.id ?: slug) else "${slug}_${System.currentTimeMillis() % 1000}",
                                name = name.trim().ifBlank { "Scheduled Backup" },
                                category = resolvedCategory,
                                action = if (resolvedCategory == "apps") action else "backup",
                                targetMode = resolvedTargetMode,
                                packages = if (resolvedCategory == "apps" && appsTargetMode == "set") selectedPackages.toList() else emptyList(),
                                tagFilter = if (resolvedCategory == "apps" && appsTargetMode == "tag") tagFilter else "",
                                specialCategories = when (resolvedCategory) {
                                    "phone_data" -> selectedSpecials.toList()
                                    "wifi" -> listOf("wifi")
                                    "wallpapers" -> listOf("wallpaper")
                                    else -> emptyList()
                                },
                                folderPath = if (resolvedCategory == "folder") folderPath.trim() else "",
                                usersSpec = usersSpec,
                                cron = cron,
                                atTime = atTime,
                                mode = backupMode,
                                destId = destId,
                                keepCount = keepCount,
                                items = selectedItems.toList(),
                                requireWifi = requireWifi,
                                requireCharging = resolvedCharging,
                                minBattery = resolvedMinBattery,
                                batteryCondition = batteryMode,
                                days = resolvedDays,
                                enabled = initialJob?.enabled ?: true,
                                lastRun = initialJob?.lastRun.orEmpty(),
                                sortOrder = initialJob?.sortOrder ?: 0,
                                configId = if (resolvedCategory == "app_config") selectedConfigId else ""
                            )
                        )
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("save_schedule_button")
                )
            }
        }
    }

    if (showTimePickerDialog) {
        ExpressiveTimePickerDialog(
            initialTime = atTime,
            is24Hour = use24Hour,
            onConfirm = { picked ->
                atTime = picked
                showTimePickerDialog = false
            },
            onDismiss = { showTimePickerDialog = false }
        )
    }

    if (showAppPicker) {
        AppPickerDialog(
            apps = installedApps,
            singleSelect = false,
            initialSelection = selectedPackages,
            onConfirm = { picked ->
                selectedPackages = picked
                showAppPicker = false
            },
            onDismiss = { showAppPicker = false }
        )
    }
}

/**
 * Full Material 3 TimePicker dialog supporting both Clock Dial and Keyboard TimeInput toggle,
 * sized cleanly so the dial never clips on compact screens.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ExpressiveTimePickerDialog(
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

@Composable
private fun ExpressiveSectionLabel(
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
