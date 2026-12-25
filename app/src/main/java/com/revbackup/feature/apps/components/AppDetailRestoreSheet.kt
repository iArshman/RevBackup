package com.revbackup.app.ui.screens

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import com.revbackup.app.ui.theme.tabular
import androidx.compose.ui.unit.sp
import com.revbackup.core.model.*
import com.revbackup.app.ui.components.*
import com.revbackup.app.ui.theme.LocalIsM3Expressive
import com.revbackup.app.ui.theme.emphasizedTypography
import com.revbackup.app.ui.theme.rememberPressMorphShape

@Composable
internal fun SheetPartPill(
    title: String,
    subtitle: String?,
    selected: Boolean,
    unselectedIcon: androidx.compose.ui.graphics.vector.ImageVector = Icons.Rounded.Add,
    enabled: Boolean = true,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val cs = MaterialTheme.colorScheme
    val isExpressive = LocalIsM3Expressive.current
    val pillRadius by androidx.compose.animation.core.animateDpAsState(
        targetValue = if (!isExpressive || selected) 28.dp else 16.dp,
        animationSpec = com.revbackup.app.ui.theme.RevMotion.fastSpatial(),
        label = "m3e_part_pill_radius"
    )
    val borderColor = when {
        !enabled -> cs.outlineVariant.copy(alpha = 0.28f)
        selected -> cs.primary
        else -> cs.outlineVariant.copy(alpha = 0.65f)
    }
    val container = when {
        !enabled -> cs.surfaceContainer.copy(alpha = 0.45f)
        selected && isExpressive -> cs.primaryContainer
        selected -> cs.primary.copy(alpha = 0.14f).compositeOver(cs.surfaceContainerLow)
        isExpressive -> cs.surfaceContainer
        else -> Color.Transparent
    }
    val contentTint = when {
        !enabled -> cs.onSurfaceVariant.copy(alpha = 0.45f)
        selected && isExpressive -> cs.onPrimaryContainer
        selected -> cs.primary
        else -> cs.onSurface
    }
    Surface(
        onClick = onClick,
        enabled = enabled,
        shape = RoundedCornerShape(pillRadius),
        color = container,
        contentColor = contentTint,
        border = if (isExpressive && selected) null else BorderStroke(if (selected) 1.3.dp else 1.dp, borderColor),
        modifier = modifier
            .minimumInteractiveComponentSize()
            .heightIn(min = if (subtitle != null) 54.dp else 46.dp)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 9.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Icon(
                imageVector = if (selected) Icons.Rounded.Check else unselectedIcon,
                contentDescription = null,
                tint = contentTint,
                modifier = Modifier.size(18.dp)
            )
            Column(verticalArrangement = Arrangement.spacedBy(1.dp)) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.labelLarge.copy(
                        fontSize = 14.sp,
                        fontWeight = FontWeight.Medium
                    ),
                    color = contentTint,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                if (!subtitle.isNullOrBlank()) {
                    Text(
                        text = subtitle,
                        style = MaterialTheme.typography.bodySmall.copy(fontSize = 12.sp),
                        color = if (selected) cs.onSurface else cs.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }
    }
}

@Composable
internal fun CompactAdvancedSwitchRow(
    title: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
    emphasized: Boolean = false
) {
    val cs = MaterialTheme.colorScheme
    Row(
        modifier = modifier
            .fillMaxWidth()
            .defaultMinSize(minHeight = 42.dp)
            .clickable { onCheckedChange(!checked) }
            .padding(vertical = 3.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = title,
            style = MaterialTheme.typography.bodySmall.copy(
                fontSize = 12.5.sp,
                lineHeight = 16.sp,
                fontWeight = if (emphasized) FontWeight.Medium else FontWeight.Normal
            ),
            color = cs.onSurface,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier
                .weight(1f)
                .padding(end = 12.dp)
        )
        RevBackupSwitch(
            checked = checked,
            onCheckedChange = null
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
internal fun AppRestoreBottomSheet(
    record: BackupRecord,
    isRooted: Boolean,
    isPrivileged: Boolean = isRooted,
    engineConfig: AppEngineConfig = AppEngineConfig(),
    passStatus: PassphraseStatus = PassphraseStatus(),
    onDismiss: () -> Unit,
    onConfirm: (RestoreRequest) -> Unit
) {
    val cs = MaterialTheme.colorScheme
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    var passphrase by remember { mutableStateOf("") }
    var testOnly by remember { mutableStateOf(false) }
    var dataOnly by remember { mutableStateOf(false) }
    var spoofInstaller by remember(engineConfig.forcePlayStoreInstaller) { mutableStateOf(engineConfig.forcePlayStoreInstaller) }
    var deepSpoof by remember { mutableStateOf(false) }
    var cleanRestore by remember { mutableStateOf(false) }
    var asSystem by remember { mutableStateOf(false) }
    var includeSsaid by remember { mutableStateOf(false) }
    var includeNetpolicy by remember { mutableStateOf(false) }
    var allowDowngrade by remember { mutableStateOf(false) }
    var inPlaceDowngrade by remember { mutableStateOf(false) }
    var includeMagiskDenyList by remember { mutableStateOf(true) }
    var showAdvanced by remember { mutableStateOf(false) }
    var showPartsHelp by remember { mutableStateOf(false) }

    fun isItemSelectableInMode(item: BackupItemType): Boolean =
        isRooted ||
            item in setOf(BackupItemType.APK, BackupItemType.MEDIA, BackupItemType.OBB, BackupItemType.EXTERNAL) ||
            (isPrivileged && item == BackupItemType.PERMISSIONS)

    val availableRestoreItems = remember(record.ref) {
        BackupItemType.entries.filter { record.items.contains(it.apiKey) || it == BackupItemType.APK }
    }
    var selectedItems by remember(record.ref, isRooted, isPrivileged) {
        mutableStateOf(
            record.items.mapNotNull { key -> BackupItemType.entries.firstOrNull { it.apiKey == key } }
                .filter { isItemSelectableInMode(it) }
                .toSet()
                .ifEmpty { setOf(BackupItemType.APK) }
        )
    }

    val isStandardStrategy = !engineConfig.encryptionPasswordStrategy.equals("advanced", ignoreCase = true)
    val needsManualPassInput = !record.metadataUnlocked ||
        (record.encrypted && !isStandardStrategy && !passStatus.globalSet && !passStatus.appSet)

    val isExpressiveSheet = LocalIsM3Expressive.current
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = cs.surfaceContainerLow,
        shape = RoundedCornerShape(topStart = if (isExpressiveSheet) 28.dp else 24.dp, topEnd = if (isExpressiveSheet) 28.dp else 24.dp),
        dragHandle = {
            if (isExpressiveSheet) {
                M3ExpressiveSheetDragHandle()
            } else {
                Box(
                    modifier = Modifier
                        .padding(top = 12.dp, bottom = 4.dp)
                        .width(36.dp)
                        .height(4.dp)
                        .clip(CircleShape)
                        .background(cs.outlineVariant)
                )
            }
        }
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .imePadding()
                .verticalScroll(rememberScrollState())
                .navigationBarsPadding()
                .padding(horizontal = 20.dp)
                .padding(top = 6.dp, bottom = 22.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            // 1. User app parts 2-column outlined pill grid
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "User app parts",
                        style = MaterialTheme.typography.titleMedium.copy(fontSize = 15.5.sp, fontWeight = FontWeight.Medium),
                        color = cs.onSurface
                    )
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        CircularIconButton(
                            icon = Icons.Rounded.HelpOutline,
                            contentDescription = "Help about restore parts",
                            onClick = { showPartsHelp = !showPartsHelp },
                            containerColor = cs.surfaceContainerHigh,
                            contentColor = cs.onSurfaceVariant,
                            size = 34.dp
                        )
                        val selectableAll = availableRestoreItems.filter { isItemSelectableInMode(it) }.toSet()
                        val allSelected = selectableAll.isNotEmpty() && selectedItems.containsAll(selectableAll)
                        CircularIconButton(
                            icon = Icons.Rounded.Check,
                            contentDescription = if (allSelected) "Select APKs only" else "Select all parts",
                            onClick = {
                                selectedItems = if (allSelected) setOf(BackupItemType.APK) else selectableAll
                            },
                            containerColor = if (allSelected) cs.primary else cs.surfaceContainerHigh,
                            contentColor = if (allSelected) cs.onPrimary else cs.onSurfaceVariant,
                            size = 34.dp
                        )
                    }
                }

                AnimatedVisibility(visible = showPartsHelp) {
                    Text(
                        text = when {
                            isRooted -> "Choose which backed-up parts to restore. Encrypted backups unlock automatically with your centralized encryption settings."
                            isPrivileged -> "Restores saved APKs + Split bundles, permissions, and accessible external files."
                            else -> "Restores saved APKs + Split bundles and accessible external files."
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = cs.onSurfaceVariant
                    )
                }

                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    availableRestoreItems.chunked(2).forEach { pair ->
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            pair.forEach { item ->
                                val availableInMode = isItemSelectableInMode(item)
                                val active = selectedItems.contains(item) && availableInMode
                                SheetPartPill(
                                    title = if (availableInMode) item.compactShortLabel() else "${item.compactShortLabel()} (Root)",
                                    subtitle = null,
                                    selected = active,
                                    enabled = availableInMode,
                                    onClick = {
                                        if (availableInMode) {
                                            selectedItems = if (active) selectedItems - item else selectedItems + item
                                        }
                                    },
                                    modifier = Modifier.weight(1f)
                                )
                            }
                            if (pair.size == 1) Spacer(Modifier.weight(1f))
                        }
                    }
                }
            }

            if (needsManualPassInput) {
                SecretTextField(
                    value = passphrase,
                    onValueChange = { passphrase = it },
                    label = "Backup password",
                    supportingText = "Enter the password used to encrypt this backup"
                )
            }

            // 2. Compact collapsible Advanced options (crisp smaller typography, zero switch overlap!)
            Surface(
                shape = RoundedCornerShape(18.dp),
                color = cs.surfaceContainer,
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.fillMaxWidth()) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .defaultMinSize(minHeight = 52.dp)
                            .clickable { showAdvanced = !showAdvanced }
                            .padding(horizontal = 14.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Box(
                            modifier = Modifier
                                .size(32.dp)
                                .clip(RoundedCornerShape(9.dp))
                                .background(cs.primary.copy(alpha = 0.14f).compositeOver(cs.surfaceContainer)),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Tune,
                                contentDescription = null,
                                tint = cs.primary,
                                modifier = Modifier.size(17.dp)
                            )
                        }
                        Column(
                            modifier = Modifier.weight(1f),
                            verticalArrangement = Arrangement.spacedBy(1.dp)
                        ) {
                            Text(
                                text = "Advanced options",
                                style = MaterialTheme.typography.titleSmall.copy(
                                    fontSize = 13.5.sp,
                                    fontWeight = FontWeight.Medium
                                ),
                                color = cs.onSurface
                            )
                            Text(
                                text = when {
                                    testOnly -> "Verify archive only"
                                    !isRooted -> "Standard APK & media restore"
                                    dataOnly -> "Data-only (keep current APK)"
                                    cleanRestore -> "Clean wipe & restore"
                                    spoofInstaller -> "Play Store installer"
                                    else -> "Standard restore"
                                },
                                style = MaterialTheme.typography.bodySmall.copy(fontSize = 11.5.sp),
                                color = cs.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        Icon(
                            imageVector = if (showAdvanced) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore,
                            contentDescription = if (showAdvanced) "Collapse advanced options" else "Expand advanced options",
                            tint = cs.onSurfaceVariant,
                            modifier = Modifier.size(20.dp)
                        )
                    }

                    AnimatedVisibility(visible = showAdvanced) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(start = 14.dp, end = 14.dp, bottom = 12.dp),
                            verticalArrangement = Arrangement.spacedBy(2.dp)
                        ) {
                            HorizontalDivider(
                                modifier = Modifier.padding(bottom = 6.dp),
                                thickness = 0.5.dp,
                                color = cs.outlineVariant.copy(alpha = 0.4f)
                            )
                            CompactAdvancedSwitchRow(
                                title = "Verify backup only (no changes)",
                                checked = testOnly,
                                onCheckedChange = { testOnly = it },
                                emphasized = true
                            )
                            if (isRooted && !testOnly) {
                                CompactAdvancedSwitchRow(
                                    title = "Data-only (keep current APK)",
                                    checked = dataOnly,
                                    onCheckedChange = { dataOnly = it },
                                    modifier = Modifier.testTag("restore_data_only_switch")
                                )
                                CompactAdvancedSwitchRow(
                                    title = "Clean restore (wipe existing data first)",
                                    checked = cleanRestore,
                                    onCheckedChange = { cleanRestore = it },
                                    modifier = Modifier.testTag("restore_clean_switch")
                                )
                                CompactAdvancedSwitchRow(
                                    title = "Set Play Store as installer",
                                    checked = spoofInstaller,
                                    onCheckedChange = { spoofInstaller = it }
                                )
                                CompactAdvancedSwitchRow(
                                    title = "Full Play Store match",
                                    checked = deepSpoof,
                                    onCheckedChange = { deepSpoof = it }
                                )
                                CompactAdvancedSwitchRow(
                                    title = "Install as System App",
                                    checked = asSystem,
                                    onCheckedChange = { asSystem = it }
                                )
                                CompactAdvancedSwitchRow(
                                    title = "Restore Network Policy",
                                    checked = includeNetpolicy,
                                    onCheckedChange = { includeNetpolicy = it },
                                    modifier = Modifier.testTag("restore_netpolicy_switch")
                                )
                                CompactAdvancedSwitchRow(
                                    title = "Restore App Device ID (SSAID)",
                                    checked = includeSsaid,
                                    onCheckedChange = { includeSsaid = it },
                                    modifier = Modifier.testTag("restore_ssaid_switch")
                                )
                                CompactAdvancedSwitchRow(
                                    title = "Allow APK downgrade (older version)",
                                    checked = allowDowngrade,
                                    onCheckedChange = {
                                        allowDowngrade = it
                                        if (!it) inPlaceDowngrade = false
                                    },
                                    modifier = Modifier.testTag("restore_allow_downgrade_switch")
                                )
                                if (allowDowngrade) {
                                    CompactAdvancedSwitchRow(
                                        title = "In-place downgrade (pm install -r -d)",
                                        checked = inPlaceDowngrade,
                                        onCheckedChange = { inPlaceDowngrade = it },
                                        modifier = Modifier.testTag("restore_inplace_downgrade_switch")
                                    )
                                }
                                CompactAdvancedSwitchRow(
                                    title = "Restore Magisk DenyList state",
                                    checked = includeMagiskDenyList,
                                    onCheckedChange = { includeMagiskDenyList = it },
                                    modifier = Modifier.testTag("restore_magisk_denylist_switch")
                                )
                            }
                        }
                    }
                }
            }

            // 3. Primary full-width Restore CTA
            val confirmRestore: () -> Unit = {
                onConfirm(
                    RestoreRequest(
                        ref = record.ref,
                        packageName = record.packageName,
                        items = selectedItems,
                        testOnly = testOnly,
                        passphrase = passphrase,
                        includeSsaid = isRooted && includeSsaid,
                        includeNetpolicy = isRooted && includeNetpolicy,
                        spoofInstaller = isRooted && spoofInstaller,
                        deepSpoof = isRooted && deepSpoof,
                        asSystem = isRooted && asSystem,
                        dataOnly = isRooted && dataOnly,
                        cleanRestore = isRooted && cleanRestore,
                        allowDowngrade = allowDowngrade,
                        inPlaceDowngrade = isRooted && inPlaceDowngrade,
                        includeMagiskDenyList = isRooted && includeMagiskDenyList
                    )
                )
            }
            if (isExpressiveSheet) {
                M3ExpressiveButton(
                    text = if (testOnly) "VERIFY SNAPSHOT" else "RESTORE",
                    onClick = confirmRestore,
                    enabled = selectedItems.isNotEmpty(),
                    icon = Icons.Rounded.Restore,
                    style = M3ButtonStyle.FILLED,
                    size = M3ButtonSize.MEDIUM,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("single_restore_confirm_button")
                )
            } else {
                Button(
                    enabled = selectedItems.isNotEmpty(),
                    onClick = confirmRestore,
                    shape = CircleShape,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(48.dp)
                        .testTag("single_restore_confirm_button")
                ) {
                    Icon(Icons.Rounded.Restore, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(8.dp))
                    Text(
                        text = if (testOnly) "VERIFY SNAPSHOT" else "RESTORE",
                        style = MaterialTheme.typography.labelLarge.copy(
                            fontSize = 14.sp,
                            fontWeight = FontWeight.Bold,
                            letterSpacing = 0.5.sp
                        )
                    )
                }
            }
        }
    }
}


internal fun formatBytesTwoDecimals(bytes: Long): String {
    if (bytes < 1024L) return "$bytes B"
    val kb = bytes / 1024.0
    if (kb < 1024.0) return String.format(java.util.Locale.US, "%.2f KB", kb)
    val mb = kb / 1024.0
    if (mb < 1024.0) return String.format(java.util.Locale.US, "%.2f MB", mb)
    return String.format(java.util.Locale.US, "%.2f GB", mb / 1024.0)
}
