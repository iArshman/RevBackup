package com.revbackup.app.ui.screens

import com.revbackup.app.RevFeatureFlags
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.InsertDriveFile
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.revbackup.core.api.RevFormatters
import com.revbackup.core.model.*
import com.revbackup.app.ui.components.*
import com.revbackup.app.ui.theme.LocalVaultColors
import com.revbackup.app.ui.theme.MonoFontFamily

@Composable
internal fun AdbTreeScreen(
    isRooted: Boolean,
    currentPath: String,
    nodes: List<AdbTreeNode>,
    selectedPaths: Set<String>,
    sizeCache: Map<String, Long>,
    backups: List<AdbBackupRecord>,
    restoreIndex: List<String>,
    onBack: () -> Unit,
    onBrowse: (String) -> Unit,
    onToggleSelect: (String) -> Unit,
    onMeasure: (String) -> Unit,
    onLoadIndex: (String) -> Unit,
    onStartBackup: (String, Boolean, String) -> Unit,
    onStartRestore: (String, List<String>, String) -> Unit
) {
    val vault = LocalVaultColors.current
    var activeTab by remember { mutableIntStateOf(0) }
    var showBackupDialog by remember { mutableStateOf(false) }
    var pendingRestore by remember { mutableStateOf<AdbBackupRecord?>(null) }

    BackHandler(onBack = onBack)

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            SubScreenTopBar(
                title = "System & Root",
                subtitle = "Modules & startup scripts",
                onBack = onBack,
                actions = {
                    if (isRooted && currentPath != "/data/adb") {
                        CircularIconButton(
                            icon = Icons.Rounded.ArrowUpward,
                            contentDescription = "Up to parent",
                            onClick = {
                                val parent = currentPath.substringBeforeLast("/", "/data/adb").ifBlank { "/data/adb" }
                                onBrowse(parent)
                            }
                        )
                    }
                    StatusPill(
                        text = if (isRooted) "Root" else "Standard",
                        color = if (isRooted) vault.onWarningContainer else MaterialTheme.colorScheme.onSurfaceVariant,
                        containerColor = if (isRooted) vault.warningContainer else MaterialTheme.colorScheme.surfaceContainer
                    )
                }
            )
        },
        bottomBar = {
            if (isRooted && activeTab == 0) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .navigationBarsPadding()
                        .padding(horizontal = 16.dp, vertical = 14.dp)
                ) {
                    Button(
                        onClick = { showBackupDialog = true },
                        shape = CircleShape,
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(50.dp)
                    ) {
                        Text(
                            text = if (selectedPaths.isEmpty()) "Back up system files (/data/adb)"
                            else "Back up system files (${selectedPaths.size})",
                            style = MaterialTheme.typography.labelLarge
                        )
                    }
                }
            }
        }
    ) { pad ->
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(pad),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            if (!isRooted) {
                item {
                    EmptyVaultState(
                        icon = Icons.Rounded.Terminal,
                        title = "Root Required",
                        subtitle = "Back up and restore Magisk, KernelSU, and APatch modules while keeping all file permissions intact."
                    )
                }
            } else {
                // Native M3 Back Up / Restore Segmented Control
                item {
                    VaultModeSegmentedBar(
                        selectedIndex = activeTab,
                        onSelect = { activeTab = it },
                        backupLabel = "Back up",
                        restoreLabel = if (backups.isNotEmpty()) "Restore (${backups.size})" else "Restore",
                        backupTag = "adb_tab_backup",
                        restoreTag = "adb_tab_restore"
                    )
                }
                if (activeTab == 0) {
                // Friendly Explanation Banner (matches system_files_data_adb_picker)
                item {
                    VaultCard(
                        containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
                        shape = RoundedCornerShape(24.dp),
                        contentPadding = PaddingValues(18.dp)
                    ) {
                        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = currentPath,
                                    style = MaterialTheme.typography.titleMedium,
                                    color = MaterialTheme.colorScheme.primary
                                )
                                Text(
                                    text = "${nodes.size} item(s) · ${selectedPaths.size} selected",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            Text(
                                text = "Pick which root modules and scripts to back up. Permissions and SELinux labels are kept automatically.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }

                // Nodes checklist card
                item {
                    VaultCard(
                        containerColor = MaterialTheme.colorScheme.surfaceContainer,
                        shape = RoundedCornerShape(24.dp),
                        contentPadding = PaddingValues(18.dp)
                    ) {
                        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            nodes.forEach { node ->
                                val checked = selectedPaths.contains(node.relativePath)
                                val cachedSize = sizeCache[node.relativePath] ?: node.sizeBytes
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clickable {
                                            if (node.isDirectory) onBrowse("/data/adb/${node.relativePath}")
                                            else onToggleSelect(node.relativePath)
                                        }
                                        .padding(vertical = 4.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                                ) {
                                    Column(
                                        modifier = Modifier.weight(1f),
                                        verticalArrangement = Arrangement.spacedBy(2.dp)
                                    ) {
                                        Text(
                                            text = node.name,
                                            style = MaterialTheme.typography.bodyMedium,
                                            fontWeight = FontWeight.Medium,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                        if (cachedSize >= 0) {
                                            Text(
                                                text = RevFormatters.formatBytes(cachedSize),
                                                style = MaterialTheme.typography.bodySmall,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant
                                            )
                                        } else if (node.isDirectory) {
                                            Text(
                                                text = "Tap to open · Check size",
                                                style = MaterialTheme.typography.labelMedium,
                                                color = MaterialTheme.colorScheme.primary,
                                                modifier = Modifier
                                                    .clickable { onMeasure(node.relativePath) }
                                                    .padding(vertical = 2.dp)
                                            )
                                        } else {
                                            Text(
                                                text = "File",
                                                style = MaterialTheme.typography.bodySmall,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant
                                            )
                                        }
                                    }
                                    ExpressiveCheckCircle(
                                        checked = checked,
                                        onToggle = { onToggleSelect(node.relativePath) }
                                    )
                                }
                            }
                        }
                    }
                }

                } else {
                item { SectionHeader(title = "Saved Root Backups (${backups.size})") }
                if (backups.isEmpty()) {
                    item {
                        EmptyVaultState(
                            icon = Icons.Rounded.Restore,
                            title = "No root backups yet",
                            subtitle = "Back up /data/adb modules first so you can restore them anytime.",
                            actionLabel = "Go to Back up",
                            onAction = { activeTab = 0 }
                        )
                    }
                } else {
                    item {
                        GroupedListCard {
                            backups.forEachIndexed { idx, rec ->
                                GroupedListRow(
                                    title = formatFriendlyTimestamp(rec.createdAt),
                                    subtitle = "${rec.mode} · ${if (rec.paths.isEmpty()) "All modules" else rec.paths.joinToString(", ")}",
                                    icon = Icons.Rounded.Restore,
                                    iconTint = vault.tintAdb,
                                    trailing = {
                                        TonalPillButton(
                                            text = "Restore",
                                            onClick = { onLoadIndex(rec.ref); pendingRestore = rec }
                                        )
                                    }
                                )
                                if (idx < backups.lastIndex) SubtleRowDivider()
                            }
                        }
                    }
                }
                }
            }
        }
    }

    if (showBackupDialog) {
        var encrypt by remember { mutableStateOf(false) }
        var pass by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { showBackupDialog = false },
            title = { Text("Back Up Root Modules") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Keeps all root file permissions and SELinux labels intact.", style = MaterialTheme.typography.bodySmall)
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                        Text("Protect with password", style = MaterialTheme.typography.bodyMedium)
                        Switch(checked = encrypt, onCheckedChange = { encrypt = it })
                    }
                    if (encrypt) {
                        SecretTextField(value = pass, onValueChange = { pass = it }, label = "Backup Password")
                    }
                }
            },
            confirmButton = { Button(enabled = !encrypt || pass.isNotBlank(), onClick = { showBackupDialog = false; onStartBackup("zstd:1", encrypt, pass) }) { Text("Start Backup") } },
            dismissButton = { TextButton(onClick = { showBackupDialog = false }) { Text("Cancel") } }
        )
    }

    pendingRestore?.let { rec ->
        var pass by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { pendingRestore = null },
            title = { Text("Restore Root Modules") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Restores /data/adb files while preserving exact permissions and SELinux labels.", style = MaterialTheme.typography.bodySmall)
                    if (restoreIndex.isNotEmpty()) {
                        Text("${restoreIndex.size} files inside backup", style = MaterialTheme.typography.labelSmall, fontFamily = MonoFontFamily)
                    }
                    if (rec.encrypted) {
                        SecretTextField(value = pass, onValueChange = { pass = it }, label = "Backup Password")
                    }
                }
            },
            confirmButton = { Button(onClick = { onStartRestore(rec.ref, rec.paths, pass); pendingRestore = null }) { Text("Restore") } },
            dismissButton = { TextButton(onClick = { pendingRestore = null }) { Text("Cancel") } }
        )
    }
}

@Composable
internal fun SysMountScreen(
    isRooted: Boolean,
    installedApps: List<AppEntry>,
    status: SysMountStatus,
    mounts: List<SysMountEntry>,
    onBack: () -> Unit,
    onRefresh: () -> Unit,
    onMountInstalled: (String, Boolean) -> Unit,
    onMountApk: (String, String, Boolean, String) -> Unit,
    onUnmount: (String) -> Unit,
    onMaintenance: (String) -> Unit
) {
    val vault = LocalVaultColors.current
    var showMountSheet by remember { mutableStateOf(false) }

    BackHandler(onBack = onBack)

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            SubScreenTopBar(
                title = "System & Stealth",
                subtitle = if (status.liveCapable) "System apps & banking hide" else "Changes apply after reboot",
                onBack = onBack,
                actions = {
                    StatusPill(
                        text = "${mounts.size} mounted",
                        color = vault.onWarningContainer,
                        containerColor = vault.warningContainer
                    )
                    CircularIconButton(
                        icon = Icons.Rounded.Refresh,
                        contentDescription = "Refresh",
                        onClick = onRefresh
                    )
                }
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
            // Section header + Add app pill (matches system_mount_stealth_wizard)
            item {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 4.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "Mounted system apps",
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Button(
                        enabled = isRooted,
                        onClick = { showMountSheet = true },
                        shape = CircleShape,
                        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 6.dp),
                        modifier = Modifier.height(34.dp)
                    ) {
                        Text("+ Add app", style = MaterialTheme.typography.labelSmall)
                    }
                }
            }

            if (mounts.isEmpty()) {
                item {
                    EmptyVaultState(
                        icon = Icons.Rounded.Layers,
                        title = if (isRooted) "No system apps mounted" else "Root Required",
                        subtitle = "Install apps into /system/app or /system/priv-app without modifying system partitions."
                    )
                }
            } else {
                item {
                    VaultCard(
                        containerColor = MaterialTheme.colorScheme.surfaceContainer,
                        shape = RoundedCornerShape(24.dp),
                        contentPadding = PaddingValues(18.dp)
                    ) {
                        Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
                            mounts.forEach { m ->
                                val statusSummary = buildString {
                                    append("/system/${m.sub}")
                                    append(if (m.ctxOk) " · SELinux OK" else " · SELinux Issue")
                                    m.hmaHidden?.let { hidden ->
                                        append(if (hidden) " · Hidden in HMA" else " · Needs stealth setup")
                                    }
                                    if (m.rebootPending) append(" · Reboot needed")
                                }
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                        Text(
                                            text = m.packageName,
                                            style = MaterialTheme.typography.titleMedium,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                        Text(
                                            text = statusSummary,
                                            style = MaterialTheme.typography.bodySmall,
                                            color = when {
                                                !m.ctxOk -> vault.danger
                                                m.hmaHidden == false || m.rebootPending -> vault.warning
                                                else -> vault.verified
                                            }
                                        )
                                    }
                                    Spacer(Modifier.width(8.dp))
                                    Surface(
                                        onClick = { onUnmount(m.packageName) },
                                        shape = CircleShape,
                                        color = MaterialTheme.colorScheme.errorContainer,
                                        contentColor = MaterialTheme.colorScheme.onErrorContainer
                                    ) {
                                        Text(
                                            text = "Remove",
                                            style = MaterialTheme.typography.labelSmall,
                                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 7.dp)
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }

            // Friendly Stealth Wizard Card
            item {
                VaultCard(
                    containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
                    shape = RoundedCornerShape(24.dp),
                    contentPadding = PaddingValues(18.dp)
                ) {
                    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        Text(
                            text = "Keep apps hidden",
                            style = MaterialTheme.typography.titleMedium,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                            verticalAlignment = Alignment.Top
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(28.dp)
                                    .clip(CircleShape)
                                    .background(MaterialTheme.colorScheme.primaryContainer),
                                contentAlignment = Alignment.Center
                            ) {
                                Text("1", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onPrimaryContainer)
                            }
                            Column(modifier = Modifier.weight(1f)) {
                                Text("Hide from app list", style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
                                Text(
                                    "Banking & payment apps won't see mounted tools when HMA stealth is active.",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                            verticalAlignment = Alignment.Top
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(28.dp)
                                    .clip(CircleShape)
                                    .background(MaterialTheme.colorScheme.primaryContainer),
                                contentAlignment = Alignment.Center
                            ) {
                                Text("2", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onPrimaryContainer)
                            }
                            Column(modifier = Modifier.weight(1f)) {
                                Text("Hide system mount", style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
                                Text(
                                    "Keeps /system folder changes and SELinux contexts consistent across reboots.",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    }
                }
            }

            // Maintenance actions wired directly to backend sysmount verbs
            if (isRooted) {
                item {
                    GroupedListCard {
                        GroupedListRow(
                            title = "Clean unused mounts",
                            subtitle = "Remove orphaned system mount directories",
                            icon = Icons.Rounded.CleaningServices,
                            iconTint = MaterialTheme.colorScheme.primary,
                            trailing = {
                                TonalPillButton(text = "Clean", onClick = { onMaintenance("sysmount-gc") })
                            }
                        )
                        SubtleRowDivider()
                        GroupedListRow(
                            title = "Migrate older mounts",
                            subtitle = "Update legacy module mount metadata",
                            icon = Icons.Rounded.Upgrade,
                            iconTint = MaterialTheme.colorScheme.secondary,
                            trailing = {
                                TonalPillButton(text = "Migrate", onClick = { onMaintenance("sysmount-migrate") })
                            }
                        )
                    }
                }
            }
        }
    }

    if (showMountSheet) {
        var mode by remember { mutableIntStateOf(0) }
        var pkg by remember { mutableStateOf("") }
        var apk by remember { mutableStateOf("") }
        var splits by remember { mutableStateOf("") }
        var priv by remember { mutableStateOf(false) }
        var showAppPicker by remember { mutableStateOf(false) }

        AlertDialog(
            onDismissRequest = { showMountSheet = false },
            title = { Text("Add App to /system") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        FilterChip(selected = mode == 0, onClick = { mode = 0 }, label = { Text("Installed App") })
                        FilterChip(selected = mode == 1, onClick = { mode = 1 }, label = { Text("APK File") })
                    }
                    if (mode == 0 && installedApps.isNotEmpty()) {
                        FilledTonalButton(
                            onClick = { showAppPicker = true },
                            shape = RoundedCornerShape(14.dp),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Icon(Icons.Rounded.Apps, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(8.dp))
                            Text(if (pkg.isBlank()) "Pick an Installed App" else pkg)
                        }
                    }
                    OutlinedTextField(value = pkg, onValueChange = { pkg = it }, label = { Text("Package Name") }, shape = RoundedCornerShape(14.dp), singleLine = true, modifier = Modifier.fillMaxWidth())
                    if (mode == 1) {
                        OutlinedTextField(value = apk, onValueChange = { apk = it }, label = { Text("APK File Path") }, shape = RoundedCornerShape(14.dp), singleLine = true, modifier = Modifier.fillMaxWidth())
                        OutlinedTextField(value = splits, onValueChange = { splits = it }, label = { Text("Split APKs (comma-separated)") }, shape = RoundedCornerShape(14.dp), singleLine = true, modifier = Modifier.fillMaxWidth())
                    }
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                        Text("Privileged (/system/priv-app)", style = MaterialTheme.typography.bodyMedium)
                        Switch(checked = priv, onCheckedChange = { priv = it })
                    }
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        if (mode == 0) onMountInstalled(pkg.trim(), priv)
                        else onMountApk(apk.trim(), splits, priv, pkg.trim())
                        showMountSheet = false
                    },
                    enabled = if (mode == 0) pkg.isNotBlank() else apk.isNotBlank()
                ) { Text("Install") }
            },
            dismissButton = { TextButton(onClick = { showMountSheet = false }) { Text("Cancel") } }
        )

        if (showAppPicker) {
            AppPickerDialog(
                apps = installedApps,
                singleSelect = true,
                initialSelection = if (pkg.isBlank()) emptySet() else setOf(pkg),
                onConfirm = { picked ->
                    pkg = picked.firstOrNull().orEmpty()
                    showAppPicker = false
                },
                onDismiss = { showAppPicker = false }
            )
        }
    }
}
