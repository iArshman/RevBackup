package com.revbackup.app.ui.screens

import android.text.format.DateFormat
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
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
                    ScheduleWhatToBackupSection(
                        uiTab = uiTab,
                        appsTargetMode = appsTargetMode,
                        cron = cron,
                        selectedConfigId = selectedConfigId,
                        tagFilter = tagFilter,
                        selectedPackages = selectedPackages,
                        selectedSpecials = selectedSpecials,
                        folderPath = folderPath,
                        selectedItems = selectedItems,
                        showCustomItems = showCustomItems,
                        isRooted = isRooted,
                        isPrivileged = isPrivileged,
                        defaultItems = defaultItems,
                        everythingItems = everythingItems,
                        installedApps = installedApps,
                        appLabelConfigs = appLabelConfigs,
                        availableTags = availableTags,
                        onUiTabChange = { uiTab = it },
                        onAppsTargetModeChange = { appsTargetMode = it },
                        onSelectedConfigIdChange = { selectedConfigId = it },
                        onTagFilterChange = { tagFilter = it },
                        onSelectedSpecialsChange = { selectedSpecials = it },
                        onFolderPathChange = { folderPath = it },
                        onSelectedItemsChange = { selectedItems = it },
                        onToggleCustomItems = { showCustomItems = !showCustomItems },
                        onOpenAppPicker = { showAppPicker = true },
                        onRefreshAutoName = ::refreshAutoName
                    )
                }

                // SECTION 2: WHEN TO RUN
                item {
                    ScheduleWhenToRunSection(
                        cron = cron,
                        atTime = atTime,
                        selectedDays = selectedDays,
                        todayDow = todayDow,
                        use24Hour = use24Hour,
                        weeklyCadenceText = weeklyCadenceText,
                        dayShortLabels = dayShortLabels,
                        timePresets = timePresets,
                        onCronChange = { cron = it },
                        onAtTimeChange = { atTime = it },
                        onSelectedDaysChange = { selectedDays = it },
                        onOpenTimePicker = { showTimePickerDialog = true },
                        onFormatDisplayTime = ::formatDisplayTime,
                        onRefreshAutoNameForFreq = { k -> refreshAutoName(freq = k) }
                    )
                }

                // SECTION 3: SAVE TO & RULES
                item {
                    ScheduleSaveToAndRulesSection(
                        uiTab = uiTab,
                        destinations = destinations,
                        destId = destId,
                        requireWifi = requireWifi,
                        batteryMode = batteryMode,
                        minBattery = minBattery,
                        keepCount = keepCount,
                        onDestIdChange = { destId = it },
                        onRequireWifiChange = { requireWifi = it },
                        onBatteryModeChange = { batteryMode = it },
                        onMinBatteryChange = { minBattery = it },
                        onKeepCountChange = { keepCount = it },
                        onOpenCloud = onOpenCloud
                    )
                }

                // SECTION 4: COLLAPSIBLE MORE OPTIONS
                item {
                    ScheduleMoreOptionsSection(
                        uiTab = uiTab,
                        appsTargetMode = appsTargetMode,
                        isRooted = isRooted,
                        showMoreOptions = showMoreOptions,
                        name = name,
                        users = users,
                        usersSpec = usersSpec,
                        backupMode = backupMode,
                        action = action,
                        onToggleMoreOptions = { showMoreOptions = !showMoreOptions },
                        onNameChange = { name = it; userEditedName = true },
                        onUsersSpecChange = { usersSpec = it },
                        onBackupModeChange = { backupMode = it },
                        onActionChange = { action = it }
                    )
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
