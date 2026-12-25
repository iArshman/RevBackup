package com.revbackup.app.ui.screens

import com.revbackup.app.RevFeatureFlags
import android.provider.Settings
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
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
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import com.revbackup.app.ui.theme.tabular
import androidx.compose.ui.unit.sp
import com.revbackup.core.api.RevFormatters
import com.revbackup.core.model.*
import com.revbackup.app.ui.components.*
import com.revbackup.app.ui.theme.LocalIsM3Expressive
import com.revbackup.app.ui.theme.LocalVaultColors
import com.revbackup.app.ui.theme.MonoFontFamily
import com.revbackup.app.ui.theme.emphasizedTypography
import com.revbackup.app.ui.theme.rememberPressMorphShape

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun AppDetailDialogsHost(
    app: AppEntry,
    destinations: List<DestinationConfig>,
    isRooted: Boolean,
    isPrivileged: Boolean,
    engineConfig: AppEngineConfig,
    appTags: List<String>,
    passStatus: PassphraseStatus,
    inspectedBackupInfo: BackupDetailInfo?,
    inspectedBackupInfoError: String?,
    sizeBreakdown: AppSizeBreakdown?,
    mode: BackupMode,
    selectedItems: Set<BackupItemType>,
    noteText: String,
    destId: String,
    showAdvancedSheet: Boolean,
    pendingRestoreRecord: BackupRecord?,
    pendingDeleteRecord: BackupRecord?,
    editingNoteRecord: BackupRecord?,
    confirmSsaidDialog: Boolean,
    showAppPassphraseDialog: Boolean,
    showEditTagsDialog: Boolean,
    showAppRulesDialog: Boolean,
    inspectingBackupRef: String?,
    onSelectedItemsChange: (Set<BackupItemType>) -> Unit,
    onNoteTextChange: (String) -> Unit,
    onDestIdChange: (String) -> Unit,
    onEnableSsaid: () -> Unit,
    onStartBackup: (BackupRequest) -> Unit,
    onStartRestore: (RestoreRequest) -> Unit,
    onSaveAppDefaultItems: (String, List<String>) -> Unit,
    onSaveAppBackupRules: (String, List<String>, List<String>, Int) -> Unit,
    onSetAppPassphrase: (String, String) -> Unit,
    onSetAppTags: (String) -> Unit,
    onUpdateNote: (String, String, String) -> Unit,
    onDeleteBackup: (String) -> Unit,
    onInspectBackup: (String, String) -> Unit,
    onClearInspectedBackup: () -> Unit,
    onOpenCloudSetup: () -> Unit,
    onDismissAdvancedSheet: () -> Unit,
    onDismissConfirmSsaid: () -> Unit,
    onDismissPendingDelete: () -> Unit,
    onDismissPendingRestore: () -> Unit,
    onDismissEditingNote: () -> Unit,
    onDismissAppPassphrase: () -> Unit,
    onDismissAppRules: () -> Unit,
    onDismissEditTags: () -> Unit,
    onDismissInspectingBackup: () -> Unit
) {
    val cs = MaterialTheme.colorScheme
    val vault = LocalVaultColors.current
    val isExpressive = LocalIsM3Expressive.current
    if (showAdvancedSheet) {
        var showPartsHelp by remember { mutableStateOf(false) }
        val backupSheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
        // Only list parts this app actually has (non-zero size).
        val availableParts = remember(isRooted, sizeBreakdown) {
            val sb = sizeBreakdown
            listOf(
                BackupItemType.APK to "APKs",
                BackupItemType.DATA to "Data",
                BackupItemType.EXTERNAL to "Ext. data",
                BackupItemType.OBB to "Expansion",
                BackupItemType.MEDIA to "Media"
            ).filter { (t, _) ->
                when {
                    !isRooted && t == BackupItemType.DATA -> false
                    t == BackupItemType.APK -> true
                    sb == null -> true
                    t == BackupItemType.DATA -> sb.dataBytes > 0L
                    t == BackupItemType.EXTERNAL -> sb.externalBytes > 0L
                    t == BackupItemType.OBB -> sb.obbBytes > 0L
                    t == BackupItemType.MEDIA -> sb.mediaBytes > 0L
                    else -> false
                }
            }
        }

        ModalBottomSheet(
            onDismissRequest = { onDismissAdvancedSheet() },
            sheetState = backupSheetState,
            containerColor = cs.surfaceContainerLow,
            shape = RoundedCornerShape(topStart = if (isExpressive) 28.dp else 24.dp, topEnd = if (isExpressive) 28.dp else 24.dp),
            dragHandle = {
                if (isExpressive) {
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
                // 1. User app parts (outlined 2-column pills)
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
                                contentDescription = "Help about user app parts",
                                onClick = { showPartsHelp = !showPartsHelp },
                                containerColor = cs.surfaceContainerHigh,
                                contentColor = cs.onSurfaceVariant,
                                size = 34.dp
                            )
                            val allSafe = availableParts.map { it.first }.toSet()
                            val allSelected = selectedItems.containsAll(allSafe)
                            CircularIconButton(
                                icon = Icons.Rounded.Check,
                                contentDescription = if (allSelected) "Select APKs only" else "Select all parts",
                                onClick = {
                                    onSelectedItemsChange(if (allSelected) setOf(BackupItemType.APK) else allSafe)
                                },
                                containerColor = if (allSelected) cs.primary else cs.surfaceContainerHigh,
                                contentColor = if (allSelected) cs.onPrimary else cs.onSurfaceVariant,
                                size = 34.dp
                            )
                        }
                    }

                    AnimatedVisibility(visible = showPartsHelp) {
                        Text(
                            text = if (isRooted) {
                                "Pick what to capture for ${app.label}. Compression and AES-256 encryption follow your centralized Settings."
                            } else {
                                "Non-root mode captures APK installers, media, OBB game resources, and public Android/data files."
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = cs.onSurfaceVariant
                        )
                    }

                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        availableParts.chunked(2).forEach { pair ->
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                pair.forEach { (itemPart, label) ->
                                    val checked = selectedItems.contains(itemPart)
                                    val partBytes = when (itemPart) {
                                        BackupItemType.APK -> sizeBreakdown?.apkBytes ?: app.apkSizeBytes
                                        BackupItemType.DATA -> sizeBreakdown?.dataBytes ?: 0L
                                        BackupItemType.EXTERNAL -> sizeBreakdown?.externalBytes ?: 0L
                                        BackupItemType.OBB -> sizeBreakdown?.obbBytes ?: 0L
                                        BackupItemType.MEDIA -> sizeBreakdown?.mediaBytes ?: 0L
                                        else -> 0L
                                    }
                                    SheetPartPill(
                                        title = label,
                                        subtitle = if (partBytes > 0L) RevFormatters.formatBytes(partBytes) else null,
                                        selected = checked,
                                        onClick = {
                                            onSelectedItemsChange(if (checked) selectedItems - itemPart else selectedItems + itemPart)
                                        },
                                        modifier = Modifier.weight(1f)
                                    )
                                }
                                if (pair.size == 1) Spacer(Modifier.weight(1f))
                            }
                        }
                    }
                }

                // 2. Select backup locations (2-Column Device / Cloud outlined pills)
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(
                        text = "Select backup locations",
                        style = MaterialTheme.typography.titleMedium.copy(fontSize = 15.5.sp, fontWeight = FontWeight.Medium),
                        color = cs.onSurface
                    )
                    val remoteDests = remember(destinations) {
                        if (RevFeatureFlags.isCloudEnabled) destinations.filter { it.id != "local" } else emptyList()
                    }
                    val rows = when {
                        !RevFeatureFlags.isCloudEnabled -> listOf(listOf(Triple("local", "Device", true)))
                        remoteDests.isEmpty() -> listOf(listOf(Triple("local", "Device", true), Triple("__link_cloud__", "Cloud", false)))
                        else -> (listOf(Triple("local", "Device", true)) + remoteDests.map {
                            Triple(it.id, if (remoteDests.size == 1) "Cloud" else it.name, true)
                        }).chunked(2)
                    }
                    rows.forEach { rowItems ->
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            rowItems.forEach { (id, label, enabled) ->
                                val selected = destId == id
                                SheetPartPill(
                                    title = label,
                                    subtitle = null,
                                    selected = selected,
                                    unselectedIcon = if (id == "local") Icons.Rounded.Smartphone else Icons.Rounded.CloudQueue,
                                    onClick = {
                                        if (enabled) onDestIdChange(id)
                                        else {
                                            onDismissAdvancedSheet()
                                            onOpenCloudSetup()
                                        }
                                    },
                                    modifier = Modifier.weight(1f)
                                )
                            }
                            if (rowItems.size == 1) Spacer(Modifier.weight(1f))
                        }
                    }
                }

                // 3. Optional backup note + Save parts default (encryption & engine centralized in Settings)
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    OutlinedTextField(
                        value = noteText,
                        onValueChange = { onNoteTextChange(it) },
                        label = { Text("Backup note (optional)", style = MaterialTheme.typography.bodySmall) },
                        placeholder = { Text("e.g. Before update", style = MaterialTheme.typography.bodySmall) },
                        textStyle = MaterialTheme.typography.bodyMedium,
                        shape = RoundedCornerShape(14.dp),
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.End
                    ) {
                        TextButton(
                            onClick = { onSaveAppDefaultItems(app.packageName, selectedItems.map { it.apiKey }) },
                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp)
                        ) {
                            Text(
                                text = "Save parts as default",
                                style = MaterialTheme.typography.labelMedium,
                                color = cs.primary
                            )
                        }
                    }
                }

                // 4. Primary full-width Backup CTA
                val confirmBackup: () -> Unit = {
                    onDismissAdvancedSheet()
                    val finalItems = buildSet {
                        addAll(selectedItems)
                        if (isRooted && selectedItems.contains(BackupItemType.DATA)) {
                            add(BackupItemType.DATA_DE)
                            add(BackupItemType.PERMISSIONS)
                        } else if (isPrivileged && !isRooted &&
                            (selectedItems.contains(BackupItemType.APK) || selectedItems.contains(BackupItemType.MEDIA))
                        ) {
                            add(BackupItemType.PERMISSIONS)
                        }
                    }
                    onStartBackup(
                        BackupRequest(
                            packageName = app.packageName,
                            userId = app.userId,
                            mode = mode,
                            compression = CompressionCodec.fromApiKey(engineConfig.compression),
                            items = finalItems.ifEmpty { setOf(BackupItemType.APK) },
                            encryptData = engineConfig.encryptDataDefault,
                            encryptApk = engineConfig.encryptApkDefault,
                            passphrase = "",
                            destId = destId,
                            verify = engineConfig.verifyByDefault,
                            dryRun = false,
                            includeSsaid = isRooted && engineConfig.includeSsaidDefault,
                            includeNetpolicy = isRooted && engineConfig.includeNetpolicyDefault,
                            note = noteText
                        )
                    )
                }
                if (isExpressive) {
                    M3ExpressiveButton(
                        text = "BACKUP",
                        onClick = confirmBackup,
                        enabled = selectedItems.isNotEmpty(),
                        icon = Icons.Rounded.Add,
                        style = M3ButtonStyle.FILLED,
                        size = M3ButtonSize.MEDIUM,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("single_backup_confirm_button")
                    )
                } else {
                    Button(
                        enabled = selectedItems.isNotEmpty(),
                        onClick = confirmBackup,
                        shape = CircleShape,
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(48.dp)
                            .testTag("single_backup_confirm_button")
                    ) {
                        Icon(Icons.Rounded.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(8.dp))
                        Text(
                            text = "BACKUP",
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

    if (confirmSsaidDialog) {
        DestructiveConfirmDialog(
            title = "Include Device SSAID?",
            message = "Restoring SSAID modifies the app's device ID and requires a reboot. Include it?",
            confirmLabel = "Enable SSAID",
            onConfirm = { onEnableSsaid(); onDismissConfirmSsaid() },
            onDismiss = { onDismissConfirmSsaid() }
        )
    }

    pendingDeleteRecord?.let { rec ->
        DestructiveConfirmDialog(
            title = "Delete Backup?",
            message = "Permanently delete v${rec.versionName} (${formatFriendlyTimestamp(rec.createdAt)}) backup for ${app.label}?",
            confirmLabel = "Delete",
            onConfirm = {
                onDeleteBackup(rec.ref)
                onDismissPendingDelete()
            },
            onDismiss = { onDismissPendingDelete() }
        )
    }

    pendingRestoreRecord?.let { rec ->
        AppRestoreBottomSheet(
            record = rec,
            isRooted = isRooted,
            isPrivileged = isPrivileged,
            engineConfig = engineConfig,
            passStatus = passStatus,
            onDismiss = { onDismissPendingRestore() },
            onConfirm = { req ->
                onDismissPendingRestore()
                onStartRestore(req)
            }
        )
    }

    editingNoteRecord?.let { rec ->
        var note by remember { mutableStateOf(rec.note) }
        var tags by remember { mutableStateOf(rec.tags.joinToString(", ")) }
        AlertDialog(
            onDismissRequest = { onDismissEditingNote() },
            title = { Text("Note & Tags") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    OutlinedTextField(value = note, onValueChange = { note = it }, label = { Text("Note") }, shape = RoundedCornerShape(14.dp), modifier = Modifier.fillMaxWidth())
                    OutlinedTextField(value = tags, onValueChange = { tags = it }, label = { Text("Tags (comma separated)") }, shape = RoundedCornerShape(14.dp), modifier = Modifier.fillMaxWidth())
                }
            },
            confirmButton = {
                Button(onClick = { onUpdateNote(rec.ref, note, tags); onDismissEditingNote() }) { Text("Save") }
            },
            dismissButton = { TextButton(onClick = { onDismissEditingNote() }) { Text("Cancel") } }
        )
    }

    if (showAppPassphraseDialog) {
        var newPass by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { onDismissAppPassphrase() },
            title = { Text("App Password (${app.label})") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(
                        text = if (passStatus.appSet) {
                            "A dedicated password is saved for ${app.label}. Enter a new password (at least 8 characters) to replace it, or clear it. If you lose this password, backups encrypted with it cannot be decrypted or restored."
                        } else {
                            "Save a dedicated password (at least 8 characters) used automatically when backing up or restoring ${app.label}. If you lose this password, those backups cannot be decrypted or restored."
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    SecretTextField(
                        value = newPass,
                        onValueChange = { newPass = it },
                        label = "App Default Password",
                        supportingText = if (newPass.isNotEmpty() && newPass.length < 8) "Minimum 8 characters" else null
                    )
                }
            },
            confirmButton = {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (passStatus.appSet) {
                        TextButton(onClick = {
                            onSetAppPassphrase(app.packageName, "")
                            onDismissAppPassphrase()
                        }) { Text("Clear", color = vault.danger) }
                    }
                    Button(
                        enabled = newPass.length >= 8,
                        onClick = {
                            onSetAppPassphrase(app.packageName, newPass)
                            onDismissAppPassphrase()
                        }
                    ) { Text("Save") }
                }
            },
            dismissButton = { TextButton(onClick = { onDismissAppPassphrase() }) { Text("Cancel") } }
        )
    }

    if (showAppRulesDialog) {
        var includeText by remember(app.packageName, engineConfig) {
            mutableStateOf(engineConfig.appIncludeGlobs[app.packageName].orEmpty().joinToString(", "))
        }
        var excludeText by remember(app.packageName, engineConfig) {
            mutableStateOf(engineConfig.appExcludeGlobs[app.packageName].orEmpty().joinToString(", "))
        }
        var maxSizeText by remember(app.packageName, engineConfig) {
            mutableStateOf((engineConfig.appMaxSizeMb[app.packageName] ?: 0).takeIf { it > 0 }?.toString().orEmpty())
        }
        AlertDialog(
            onDismissRequest = { onDismissAppRules() },
            title = { Text("Per-app filters & size limit") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(
                        "Comma-separated glob patterns (e.g. saves/**, *.db) and optional max size cap in MiB.",
                        style = MaterialTheme.typography.bodySmall,
                        color = cs.onSurfaceVariant
                    )
                    OutlinedTextField(
                        value = includeText,
                        onValueChange = { includeText = it },
                        label = { Text("Include globs (blank = all)") },
                        placeholder = { Text("saves/**, config/*.xml") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth().testTag("app_include_globs_input")
                    )
                    OutlinedTextField(
                        value = excludeText,
                        onValueChange = { excludeText = it },
                        label = { Text("Exclude globs") },
                        placeholder = { Text("cache/**, *.tmp, logs/**") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth().testTag("app_exclude_globs_input")
                    )
                    OutlinedTextField(
                        value = maxSizeText,
                        onValueChange = { maxSizeText = it.filter { ch -> ch.isDigit() } },
                        label = { Text("Max size limit (MiB, 0 = unlimited)") },
                        placeholder = { Text("e.g. 500") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth().testTag("app_max_size_mb_input")
                    )
                }
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        val inc = includeText.split(",").map { it.trim() }.filter { it.isNotBlank() }
                        val exc = excludeText.split(",").map { it.trim() }.filter { it.isNotBlank() }
                        val maxMb = maxSizeText.toIntOrNull() ?: 0
                        onSaveAppBackupRules(app.packageName, inc, exc, maxMb)
                        onDismissAppRules()
                    },
                    modifier = Modifier.testTag("app_rules_save_button")
                ) { Text("Save") }
            },
            dismissButton = {
                TextButton(onClick = { onDismissAppRules() }) { Text("Cancel") }
            }
        )
    }

    if (showEditTagsDialog) {
        var rawTags by remember(app.packageName, appTags) { mutableStateOf(appTags.joinToString(", ")) }
        AlertDialog(
            onDismissRequest = { onDismissEditTags() },
            title = { Text("Tags for ${app.label}") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        "Separate tags with commas to organize apps for batch selection and search.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    OutlinedTextField(
                        value = rawTags,
                        onValueChange = { rawTags = it },
                        label = { Text("Tags") },
                        placeholder = { Text("e.g. games, finance, daily") },
                        shape = RoundedCornerShape(14.dp),
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            },
            confirmButton = {
                Button(
                    shape = CircleShape,
                    onClick = {
                        onSetAppTags(rawTags)
                        onDismissEditTags()
                    }
                ) { Text("Save tags") }
            },
            dismissButton = {
                TextButton(onClick = { onDismissEditTags() }) { Text("Cancel") }
            }
        )
    }

    inspectingBackupRef?.let { ref ->
        var unlockPass by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = {
                onDismissInspectingBackup()
                onClearInspectedBackup()
            },
            shape = RoundedCornerShape(28.dp),
            containerColor = if (isExpressive) cs.surfaceContainerHigh else AlertDialogDefaults.containerColor,
            title = {
                Text(
                    text = "Backup Details",
                    style = if (isExpressive) MaterialTheme.emphasizedTypography.headlineSmall else MaterialTheme.typography.headlineSmall
                )
            },
            text = {
                val info = inspectedBackupInfo
                val err = inspectedBackupInfoError
                when {
                    info == null && err == null -> {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 24.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            if (isExpressive) {
                                M3ExpressiveLoadingIndicator(size = 48.dp, contained = true)
                            } else {
                                CircularProgressIndicator()
                            }
                        }
                    }
                    info == null -> {
                        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            Text(err.orEmpty(), style = MaterialTheme.typography.bodySmall, color = vault.danger)
                            SecretTextField(value = unlockPass, onValueChange = { unlockPass = it }, label = "Unlock with Password")
                            Button(
                                enabled = unlockPass.isNotBlank(),
                                onClick = { onInspectBackup(ref, unlockPass) },
                                modifier = Modifier.fillMaxWidth()
                            ) { Text("Unlock Details") }
                        }
                    }
                    else -> {
                        LazyColumn(
                            modifier = Modifier.heightIn(max = 360.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            item {
                                Text(
                                    "${info.label} · v${info.versionName} (${info.versionCode})",
                                    style = MaterialTheme.typography.titleSmall,
                                    fontWeight = FontWeight.SemiBold
                                )
                                Text(
                                    "Created: ${formatFriendlyTimestamp(info.createdAt)} · User ${info.userId} · ${info.mode.uppercase()}",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                                if (info.deviceSdk > 0 || info.deviceAbi.isNotBlank()) {
                                    Text(
                                        "Device: SDK ${info.deviceSdk} · ${info.deviceAbi} · ${info.deviceRoot.ifBlank { "standard" }}",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                                Text(
                                    "Permissions: ${info.grantedPermsCount}/${info.runtimePermsCount} runtime · ${info.appopsCount} appops" +
                                        if (info.hasSsaid) " · SSAID saved" else "",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.primary
                                )
                            }
                            if (!info.unlocked) {
                                item {
                                    Text(
                                        "Metadata is encrypted. Enter the backup password to unlock details.",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                    Spacer(Modifier.height(6.dp))
                                    SecretTextField(value = unlockPass, onValueChange = { unlockPass = it }, label = "Password to inspect manifest")
                                    Spacer(Modifier.height(6.dp))
                                    Button(
                                        enabled = unlockPass.isNotBlank(),
                                        onClick = { onInspectBackup(ref, unlockPass) },
                                        modifier = Modifier.fillMaxWidth()
                                    ) { Text("Unlock Manifest") }
                                }
                            } else {
                                item { HorizontalDivider() }
                                items(info.items) { part ->
                                    Column(modifier = Modifier.padding(vertical = 2.dp)) {
                                        Row(
                                            modifier = Modifier.fillMaxWidth(),
                                            horizontalArrangement = Arrangement.SpaceBetween
                                        ) {
                                            Text(part.type.uppercase(), style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold)
                                            Text(RevFormatters.formatBytes(part.sizeBytes), style = MaterialTheme.typography.labelSmall, fontFamily = MonoFontFamily)
                                        }
                                        if (part.archive.isNotBlank()) {
                                            Text(part.archive, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                        }
                                        if (part.sha256.isNotBlank()) {
                                            Text(
                                                "sha256: ${part.sha256.take(20)}…",
                                                style = MaterialTheme.typography.labelSmall,
                                                fontFamily = MonoFontFamily,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    onDismissInspectingBackup()
                    onClearInspectedBackup()
                }) { Text("Close") }
            }
        )
    }
}
