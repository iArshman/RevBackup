package com.revbackup.app.ui.screens

import com.revbackup.app.RevFeatureFlags
import android.graphics.Bitmap
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.outlined.Folder
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import com.revbackup.app.ui.theme.tabular
import androidx.compose.ui.unit.sp
import com.revbackup.core.model.*
import com.revbackup.app.ui.components.*
import com.revbackup.app.ui.theme.LocalIsM3Expressive
import com.revbackup.app.ui.theme.LocalVaultColors
import com.revbackup.app.ui.theme.emphasizedTypography
import com.revbackup.app.ui.theme.rememberPressMorphShape

internal fun BackupItemType.compactShortLabel(): String = when (this) {
    BackupItemType.APK -> "APKs"
    BackupItemType.DATA -> "Data"
    BackupItemType.DATA_DE -> "Protected data"
    BackupItemType.EXTERNAL -> "Ext. data"
    BackupItemType.OBB -> "Expansion"
    BackupItemType.MEDIA -> "Media"
    BackupItemType.PERMISSIONS -> "Permissions"
    BackupItemType.PROFILES -> "Profiles"
    BackupItemType.SSAID -> "SSAID"
}

internal fun BackupItemType.shortPillLabel(): String = when (this) {
    BackupItemType.APK -> "App installer"
    BackupItemType.DATA -> "App data & login"
    BackupItemType.DATA_DE -> "Protected app data"
    BackupItemType.EXTERNAL -> "Android/data files"
    BackupItemType.OBB -> "Game files (OBB)"
    BackupItemType.MEDIA -> "Media & downloads"
    BackupItemType.PERMISSIONS -> "Permissions & grants"
    BackupItemType.PROFILES -> "Fast-launch profiles"
    BackupItemType.SSAID -> "Device ID (SSAID)"
}

internal fun BackupItemType.itemDescription(): String = when (this) {
    BackupItemType.APK -> "Base & split packages · Keeps Play Store link"
    BackupItemType.DATA -> "Keeps you signed in & app settings"
    BackupItemType.DATA_DE -> "Notifications & device-protected keys"
    BackupItemType.EXTERNAL -> "Public app storage folder"
    BackupItemType.OBB -> "Large game resource packs"
    BackupItemType.MEDIA -> "Photos, voice notes & downloads"
    BackupItemType.PERMISSIONS -> "Restore camera, mic & storage grants"
    BackupItemType.PROFILES -> "ART compiler profiles so apps open fast right away"
    BackupItemType.SSAID -> "Per-app Android ID (requires reboot)"
}

internal fun BackupItemType.pillIcon() = when (this) {
    BackupItemType.APK -> Icons.Rounded.Android
    BackupItemType.DATA -> Icons.Rounded.Folder
    BackupItemType.DATA_DE -> Icons.Rounded.EnhancedEncryption
    BackupItemType.EXTERNAL -> Icons.Rounded.SdCard
    BackupItemType.OBB -> Icons.Rounded.Extension
    BackupItemType.MEDIA -> Icons.Rounded.PermMedia
    BackupItemType.PERMISSIONS -> Icons.Rounded.VerifiedUser
    BackupItemType.PROFILES -> Icons.Rounded.Speed
    BackupItemType.SSAID -> Icons.Rounded.Fingerprint
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun AppDetailScreen(
    app: AppEntry,
    backups: List<BackupRecord>,
    installSource: InstallSourceInfo?,
    destinations: List<DestinationConfig>,
    isRooted: Boolean,
    isPrivileged: Boolean = isRooted,
    engineConfig: AppEngineConfig = AppEngineConfig(),
    presets: List<BackupPreset> = emptyList(),
    appTags: List<String> = emptyList(),
    passStatus: PassphraseStatus = PassphraseStatus(),
    inspectedBackupInfo: BackupDetailInfo? = null,
    inspectedBackupInfoError: String? = null,
    sizeBreakdown: AppSizeBreakdown? = null,
    icon: Bitmap?,
    onBack: () -> Unit,
    onStartBackup: (BackupRequest) -> Unit,
    onStartRestore: (RestoreRequest) -> Unit,
    onToggleExclude: () -> Unit,
    onTogglePin: (String, Boolean) -> Unit,
    onToggleLock: (String, Boolean) -> Unit = { _, _ -> },
    onSaveAppBackupRules: (String, List<String>, List<String>, Int) -> Unit = { _, _, _, _ -> },
    onInspectBackup: (String, String) -> Unit,
    onClearInspectedBackup: () -> Unit,
    onSaveAppDefaultItems: (String, List<String>) -> Unit,
    onSetAppPassphrase: (String, String) -> Unit,
    onSetAppTags: (String) -> Unit = {},
    onUpdateNote: (String, String, String) -> Unit,
    onDeleteBackup: (String) -> Unit,
    onPrune: (Int) -> Unit,
    onApplyInstallSource: (String) -> Unit,
    onMountApp: (Boolean) -> Unit,
    onShareBackupBundle: (String) -> Unit = {},
    onOpenCloudSetup: () -> Unit
) {
    val context = LocalContext.current
    val vault = LocalVaultColors.current
    var menuExpanded by remember { mutableStateOf(false) }

    var mode by remember(app.packageName, engineConfig.defaultBackupMode) {
        mutableStateOf(
            BackupMode.entries.firstOrNull { it.apiKey == engineConfig.defaultBackupMode } ?: BackupMode.FULL
        )
    }
    var codec by remember(app.packageName, engineConfig.compression) {
        mutableStateOf(CompressionCodec.fromApiKey(engineConfig.compression))
    }
    var selectedItems by remember(app.packageName, engineConfig.appItems, isRooted, isPrivileged) {
        val custom = engineConfig.appItems[app.packageName]
            ?.mapNotNull { key -> BackupItemType.entries.firstOrNull { it.apiKey == key } }
            ?.toSet()
            ?.ifEmpty { null }
        mutableStateOf(
            custom ?: if (isRooted) {
                setOf(BackupItemType.APK, BackupItemType.DATA)
            } else {
                setOf(BackupItemType.APK, BackupItemType.MEDIA)
            }
        )
    }
    var encryptData by remember(app.packageName) { mutableStateOf(engineConfig.encryptDataDefault) }
    var encryptApk by remember(app.packageName) { mutableStateOf(engineConfig.encryptApkDefault) }
    var passphrase by remember { mutableStateOf("") }
    var noteText by remember { mutableStateOf("") }
    var destId by remember { mutableStateOf(destinations.firstOrNull()?.id ?: "local") }
    LaunchedEffect(destinations) {
        if (destinations.none { it.id == destId }) {
            destId = destinations.firstOrNull()?.id ?: "local"
        }
    }
    var verify by remember(app.packageName) { mutableStateOf(engineConfig.verifyByDefault) }
    var includeSsaid by remember(app.packageName) { mutableStateOf(isRooted && engineConfig.includeSsaidDefault) }
    var includeNetpolicy by remember(app.packageName) { mutableStateOf(isRooted && engineConfig.includeNetpolicyDefault) }

    var showAdvancedSheet by remember { mutableStateOf(false) }
    var pendingRestoreRecord by remember { mutableStateOf<BackupRecord?>(null) }
    var pendingDeleteRecord by remember { mutableStateOf<BackupRecord?>(null) }
    var editingNoteRecord by remember { mutableStateOf<BackupRecord?>(null) }
    var confirmSsaidDialog by remember { mutableStateOf(false) }
    var showAppPassphraseDialog by remember { mutableStateOf(false) }
    var showEditTagsDialog by remember { mutableStateOf(false) }
    var showAppRulesDialog by remember { mutableStateOf(false) }
    var inspectingBackupRef by remember { mutableStateOf<String?>(null) }

    val isStandardStrategy = !engineConfig.encryptionPasswordStrategy.equals("advanced", ignoreCase = true)
    val hasSavedPass = isStandardStrategy || passStatus.appSet || passStatus.globalSet
    val encryptionNeedsPassphrase = (encryptData || encryptApk) && passphrase.isBlank() && !hasSavedPass

    BackHandler(onBack = onBack)

    val latestBackup = remember(backups) { backups.firstOrNull() }
    val cs = MaterialTheme.colorScheme
    val isExpressive = LocalIsM3Expressive.current
    val cardCorner = if (isExpressive) 28.dp else 24.dp
    val cardSurface = if (isExpressive) cs.surfaceContainerLow else cs.surfaceContainer
    Scaffold(
        containerColor = if (isExpressive) cs.background else cs.surface,
        contentWindowInsets = WindowInsets.safeDrawing,
        topBar = {
            SubScreenTopBar(
                title = app.label,
                subtitle = "Backup and Restore",
                onBack = onBack,
            )
        }
    ) { pad ->
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(pad),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 32.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            // Card 1: App Overview & Backup Card
            // Card 1: App Overview & Backup Card
            item {
                AppDetailOverviewCard(
                    app = app,
                    backups = backups,
                    latestBackup = latestBackup,
                    installSource = installSource,
                    sizeBreakdown = sizeBreakdown,
                    appTags = appTags,
                    passStatus = passStatus,
                    icon = icon,
                    isRooted = isRooted,
                    isPrivileged = isPrivileged,
                    mode = mode,
                    codec = codec,
                    selectedItems = selectedItems,
                    encryptData = encryptData,
                    encryptApk = encryptApk,
                    passphrase = passphrase,
                    destId = destId,
                    verify = verify,
                    includeSsaid = includeSsaid,
                    includeNetpolicy = includeNetpolicy,
                    noteText = noteText,
                    cardCorner = cardCorner,
                    cardSurface = cardSurface,
                    onStartBackup = onStartBackup,
                    onToggleExclude = onToggleExclude,
                    onApplyInstallSource = onApplyInstallSource,
                    onMountApp = onMountApp,
                    onPrune = onPrune,
                    onOpenEditTagsDialog = { showEditTagsDialog = true },
                    onOpenAppRulesDialog = { showAppRulesDialog = true },
                    onOpenAdvancedSheet = { showAdvancedSheet = true }
                )
            }

            // Card 2: Device Backups Card
            item {
                AppDetailDeviceBackupsCard(
                    app = app,
                    backups = backups,
                    latestBackup = latestBackup,
                    isStandardStrategy = isStandardStrategy,
                    cardCorner = cardCorner,
                    cardSurface = cardSurface,
                    onStartRestore = onStartRestore,
                    onTogglePin = onTogglePin,
                    onToggleLock = onToggleLock,
                    onInspectBackup = onInspectBackup,
                    onShareBackupBundle = onShareBackupBundle,
                    onPrune = onPrune,
                    onSetPendingRestoreRecord = { pendingRestoreRecord = it },
                    onSetPendingDeleteRecord = { pendingDeleteRecord = it },
                    onSetEditingNoteRecord = { editingNoteRecord = it },
                    onSetInspectingBackupRef = { inspectingBackupRef = it }
                )
            }

            // Card 3: Cloud Backups Card
            if (RevFeatureFlags.isCloudEnabled) item {
                AppDetailCloudBackupsCard(
                    destinations = destinations,
                    cardCorner = cardCorner,
                    cardSurface = cardSurface,
                    onSelectDestId = { destId = it },
                    onOpenAdvancedSheet = { showAdvancedSheet = true },
                    onOpenCloudSetup = onOpenCloudSetup
                )
            }
        }
    }

    AppDetailDialogsHost(
        app = app,
        destinations = destinations,
        isRooted = isRooted,
        isPrivileged = isPrivileged,
        engineConfig = engineConfig,
        appTags = appTags,
        passStatus = passStatus,
        inspectedBackupInfo = inspectedBackupInfo,
        inspectedBackupInfoError = inspectedBackupInfoError,
        sizeBreakdown = sizeBreakdown,
        mode = mode,
        selectedItems = selectedItems,
        noteText = noteText,
        destId = destId,
        showAdvancedSheet = showAdvancedSheet,
        pendingRestoreRecord = pendingRestoreRecord,
        pendingDeleteRecord = pendingDeleteRecord,
        editingNoteRecord = editingNoteRecord,
        confirmSsaidDialog = confirmSsaidDialog,
        showAppPassphraseDialog = showAppPassphraseDialog,
        showEditTagsDialog = showEditTagsDialog,
        showAppRulesDialog = showAppRulesDialog,
        inspectingBackupRef = inspectingBackupRef,
        onSelectedItemsChange = { selectedItems = it },
        onNoteTextChange = { noteText = it },
        onDestIdChange = { destId = it },
        onEnableSsaid = { includeSsaid = true },
        onStartBackup = onStartBackup,
        onStartRestore = onStartRestore,
        onSaveAppDefaultItems = onSaveAppDefaultItems,
        onSaveAppBackupRules = onSaveAppBackupRules,
        onSetAppPassphrase = onSetAppPassphrase,
        onSetAppTags = onSetAppTags,
        onUpdateNote = onUpdateNote,
        onDeleteBackup = onDeleteBackup,
        onInspectBackup = onInspectBackup,
        onClearInspectedBackup = onClearInspectedBackup,
        onOpenCloudSetup = onOpenCloudSetup,
        onDismissAdvancedSheet = { showAdvancedSheet = false },
        onDismissConfirmSsaid = { confirmSsaidDialog = false },
        onDismissPendingDelete = { pendingDeleteRecord = null },
        onDismissPendingRestore = { pendingRestoreRecord = null },
        onDismissEditingNote = { editingNoteRecord = null },
        onDismissAppPassphrase = { showAppPassphraseDialog = false },
        onDismissAppRules = { showAppRulesDialog = false },
        onDismissEditTags = { showEditTagsDialog = false },
        onDismissInspectingBackup = { inspectingBackupRef = null }
    )
}
