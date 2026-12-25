package com.revbackup.app.ui.screens

import android.content.Intent
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.revbackup.core.model.*
import com.revbackup.app.ui.components.*
import com.revbackup.app.ui.theme.*

@Composable
internal fun ToolsChecklistAndJsonCard(
    unlockedCategories: List<SpecialCategoryInfo>,
    lockedRootCategories: List<SpecialCategoryInfo>,
    selectedIds: Set<String>,
    showRootOnlyCategories: Boolean,
    showPortableJsonOption: Boolean,
    portableJson: Boolean,
    onConfirmSystemSettings: () -> Unit,
    onSelectedIdsChange: (Set<String>) -> Unit,
    onToggleRootOnlyCategories: () -> Unit,
    onPortableJsonChange: (Boolean) -> Unit
) {
    val cs = MaterialTheme.colorScheme
    val vault = LocalVaultColors.current
    Surface(
        shape = RoundedCornerShape(24.dp),
        color = cs.surfaceContainer,
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Text(
                text = "Choose what to save",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
                color = cs.onSurface
            )
            unlockedCategories.forEach { cat ->
                val checked = selectedIds.contains(cat.id)
                val countLabel = cat.itemCount?.let { count ->
                    when (cat.id) {
                        "contacts" -> "$count contact${if (count == 1) "" else "s"}"
                        "messages" -> "$count message${if (count == 1) "" else "s"}"
                        "call_logs" -> "$count call${if (count == 1) "" else "s"}"
                        "calendar" -> "$count event${if (count == 1) "" else "s"}"
                        else -> "$count item${if (count == 1) "" else "s"}"
                    }
                }
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(14.dp))
                        .clickable {
                            if (cat.destructiveOptIn && !checked) onConfirmSystemSettings()
                            else onSelectedIdsChange(if (checked) selectedIds - cat.id else selectedIds + cat.id)
                        }
                        .padding(vertical = 6.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(
                        modifier = Modifier.weight(1f),
                        verticalArrangement = Arrangement.spacedBy(2.dp)
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Text(
                                text = cat.title,
                                style = MaterialTheme.typography.bodyMedium,
                                fontWeight = FontWeight.Medium,
                                color = if (cat.destructiveOptIn) vault.danger else cs.onSurface
                            )
                            if (countLabel != null) {
                                StatusPill(
                                    text = countLabel,
                                    color = cs.onSecondaryContainer,
                                    containerColor = cs.secondaryContainer
                                )
                            }
                        }
                        Text(
                            text = cat.subtitle,
                            style = MaterialTheme.typography.bodySmall,
                            color = cs.onSurfaceVariant
                        )
                    }
                    Spacer(Modifier.width(8.dp))
                    ExpressiveCheckCircle(checked = checked)
                }
            }

            if (lockedRootCategories.isNotEmpty()) {
                SubtleRowDivider(startIndent = 0.dp)
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .clickable { onToggleRootOnlyCategories() }
                        .padding(vertical = 6.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "More with Root (${lockedRootCategories.size})",
                        style = MaterialTheme.typography.labelLarge,
                        color = cs.onSurfaceVariant
                    )
                    Icon(
                        imageVector = if (showRootOnlyCategories) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore,
                        contentDescription = if (showRootOnlyCategories) "Hide root items" else "Show root items",
                        tint = cs.onSurfaceVariant
                    )
                }
                AnimatedVisibility(visible = showRootOnlyCategories) {
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        lockedRootCategories.forEach { cat ->
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(vertical = 4.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column(
                                    modifier = Modifier.weight(1f),
                                    verticalArrangement = Arrangement.spacedBy(2.dp)
                                ) {
                                    Text(
                                        text = cat.title,
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = cs.onSurfaceVariant
                                    )
                                    Text(
                                        text = cat.subtitle,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = cs.onSurfaceVariant.copy(alpha = 0.8f)
                                    )
                                }
                                Spacer(Modifier.width(8.dp))
                                StatusPill(
                                    text = "Root",
                                    color = vault.onWarningContainer,
                                    containerColor = vault.warningContainer,
                                    icon = Icons.Rounded.Lock
                                )
                            }
                        }
                    }
                }
            }

            if (showPortableJsonOption) {
                SubtleRowDivider(startIndent = 0.dp)
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("Universal format (JSON)", style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
                        Text(
                            "Safe cross-ROM restore & duplicate prevention",
                            style = MaterialTheme.typography.bodySmall,
                            color = cs.onSurfaceVariant
                        )
                    }
                    Spacer(Modifier.width(12.dp))
                    RevBackupSwitch(checked = portableJson, onCheckedChange = { onPortableJsonChange(it) })
                }
            }
        }
    }
}

@Composable
internal fun ToolsDialogsAndSheetsHost(
    focusPreset: SpecialFocusPreset,
    isRooted: Boolean,
    selectedIds: Set<String>,
    showPortableJsonOption: Boolean,
    portableJson: Boolean,
    wallpaperPickUri: Uri?,
    showRootRequiredNotice: Boolean,
    confirmSystemSettings: Boolean,
    showBackupOptionsDialog: Boolean,
    pendingRestore: SpecialBackupRecord?,
    pendingDeleteBackup: SpecialBackupRecord?,
    showMessagePreviewSheet: Boolean,
    showCallLogPreviewSheet: Boolean,
    showWifiNetworksSheet: Boolean,
    messagePreviews: List<MessagePreviewItem>,
    callLogPreviews: List<CallLogPreviewItem>,
    wifiNetworks: List<WifiNetworkEntry>,
    isLoadingPreviews: Boolean,
    isDefaultSmsApp: () -> Boolean,
    onRunWithPermissions: (Collection<String>, () -> Unit) -> Unit,
    onStartBackup: (List<String>, String, String, Boolean, Uri?) -> Unit,
    onStartRestore: (String, List<String>, String) -> Unit,
    onDeleteBackup: (String) -> Unit,
    onIncludeSystemSettings: () -> Unit,
    onSetAfterSmsRole: ((() -> Unit)?) -> Unit,
    onLaunchSmsRole: (Intent) -> Unit,
    onDismissRootRequiredNotice: () -> Unit,
    onDismissConfirmSystemSettings: () -> Unit,
    onDismissBackupOptionsDialog: () -> Unit,
    onDismissPendingRestore: () -> Unit,
    onDismissPendingDeleteBackup: () -> Unit,
    onDismissMessagePreviewSheet: () -> Unit,
    onDismissCallLogPreviewSheet: () -> Unit,
    onDismissWifiNetworksSheet: () -> Unit
) {
    val context = LocalContext.current
    if (showRootRequiredNotice) {
        val isM3Expressive = LocalIsM3Expressive.current
        AlertDialog(
            onDismissRequest = { onDismissRootRequiredNotice() },
            shape = RoundedCornerShape(28.dp),
            containerColor = if (isM3Expressive) MaterialTheme.colorScheme.surfaceContainerHigh else AlertDialogDefaults.containerColor,
            title = {
                Text(
                    "Root access required",
                    style = if (isM3Expressive) MaterialTheme.emphasizedTypography.titleLarge else MaterialTheme.typography.headlineSmall
                )
            },
            text = {
                Text(
                    "Android blocks reading ${focusPreset.title} without Root privileges. Grant Root in Magisk/KernelSU or switch to Root mode in Settings -> Privilege Mode.",
                    style = MaterialTheme.typography.bodyMedium
                )
            },
            confirmButton = {
                Button(shape = CircleShape, onClick = { onDismissRootRequiredNotice() }) { Text("Got it") }
            }
        )
    }

    if (confirmSystemSettings) {
        DestructiveConfirmDialog(
            title = "Include Device Settings?",
            message = "Restoring device settings replaces your current system settings and requires a reboot. Include it anyway?",
            confirmLabel = "Include",
            onConfirm = { onIncludeSystemSettings(); onDismissConfirmSystemSettings() },
            onDismiss = { onDismissConfirmSystemSettings() }
        )
    }

    if (showBackupOptionsDialog) {
        var passphrase by remember { mutableStateOf("") }
        val selectedNames = remember(selectedIds) {
            selectedIds.joinToString(", ") { friendlySpecialCategoryLabel(it) }
        }
        val isM3Expressive = LocalIsM3Expressive.current
        AlertDialog(
            onDismissRequest = { onDismissBackupOptionsDialog() },
            shape = RoundedCornerShape(28.dp),
            containerColor = if (isM3Expressive) MaterialTheme.colorScheme.surfaceContainerHigh else AlertDialogDefaults.containerColor,
            title = {
                Text(
                    "Back up ${focusPreset.title}",
                    style = if (isM3Expressive) MaterialTheme.emphasizedTypography.titleLarge else MaterialTheme.typography.headlineSmall
                )
            },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(
                        text = buildString {
                            append("Saving: $selectedNames.")
                            if (showPortableJsonOption) {
                                append(if (portableJson) " Using universal JSON format for safe cross-ROM restore." else " Using raw database format.")
                            }
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    SecretTextField(
                        value = passphrase,
                        onValueChange = { passphrase = it },
                        label = "Password (optional)"
                    )
                }
            },
            confirmButton = {
                Button(
                    shape = CircleShape,
                    onClick = {
                        val cats = selectedIds.toList()
                        val pick = wallpaperPickUri
                        onDismissBackupOptionsDialog()
                        onRunWithPermissions(cats) {
                            onStartBackup(cats, "zstd:1", passphrase, if (showPortableJsonOption) portableJson else false, pick)
                        }
                    }
                ) { Text("Start Backup") }
            },
            dismissButton = { TextButton(onClick = { onDismissBackupOptionsDialog() }) { Text("Cancel") } }
        )
    }

    pendingRestore?.let { rec ->
        var pass by remember { mutableStateOf("") }
        val restoreCats = remember(rec, focusPreset) {
            if (focusPreset.scopedIds.isEmpty()) rec.categories
            else rec.categories.filter { it in focusPreset.scopedIds }.ifEmpty { rec.categories }
        }
        val restoreLabels = remember(restoreCats) {
            restoreCats.joinToString(", ") { friendlySpecialCategoryLabel(it) }
        }
        val isM3Expressive = LocalIsM3Expressive.current
        AlertDialog(
            onDismissRequest = { onDismissPendingRestore() },
            shape = RoundedCornerShape(28.dp),
            containerColor = if (isM3Expressive) MaterialTheme.colorScheme.surfaceContainerHigh else AlertDialogDefaults.containerColor,
            title = {
                Text(
                    "Restore ${focusPreset.title}",
                    style = if (isM3Expressive) MaterialTheme.emphasizedTypography.titleLarge else MaterialTheme.typography.headlineSmall
                )
            },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = "Restores $restoreLabels cleanly without creating duplicates.${if (isRooted) " A reboot is recommended afterwards." else ""}",
                        style = MaterialTheme.typography.bodySmall
                    )
                    if (rec.encrypted) {
                        SecretTextField(value = pass, onValueChange = { pass = it }, label = "Backup Password")
                    }
                }
            },
            confirmButton = {
                Button(
                    shape = CircleShape,
                    onClick = {
                        val targetRef = rec.ref
                        val cats = restoreCats
                        val enteredPass = pass
                        onDismissPendingRestore()
                        val go = { onRunWithPermissions(cats) { onStartRestore(targetRef, cats, enteredPass) } }
                        val needsSmsRole = "messages" in cats && !isRooted && !isDefaultSmsApp()
                        val roleIntent = if (needsSmsRole) {
                            runCatching { com.revbackup.app.service.DefaultSmsRoleHelper.createRequestRoleIntent(context) }.getOrNull()
                        } else null
                        if (roleIntent != null) {
                            // Android only lets the default SMS app write messages: ask for the role first,
                            // then continue the restore automatically.
                            onSetAfterSmsRole(go)
                            runCatching { onLaunchSmsRole(roleIntent) }.onFailure { onSetAfterSmsRole(null); go() }
                        } else go()
                    }
                ) { Text("Restore") }
            },
            dismissButton = { TextButton(onClick = { onDismissPendingRestore() }) { Text("Cancel") } }
        )
    }

    pendingDeleteBackup?.let { rec ->
        val labels = rec.categories.joinToString(", ") { friendlySpecialCategoryLabel(it) }
        DestructiveConfirmDialog(
            title = "Delete Backup?",
            message = "Permanently remove the $labels backup from ${formatFriendlyTimestamp(rec.createdAt)}?",
            confirmLabel = "Delete",
            onConfirm = {
                onDeleteBackup(rec.ref)
                onDismissPendingDeleteBackup()
            },
            onDismiss = { onDismissPendingDeleteBackup() }
        )
    }

    if (showMessagePreviewSheet) {
        MessagePreviewBottomSheet(
            messages = messagePreviews,
            isLoading = isLoadingPreviews,
            onDismiss = { onDismissMessagePreviewSheet() }
        )
    }

    if (showCallLogPreviewSheet) {
        CallLogPreviewBottomSheet(
            calls = callLogPreviews,
            isLoading = isLoadingPreviews,
            onDismiss = { onDismissCallLogPreviewSheet() }
        )
    }

    if (showWifiNetworksSheet) {
        WifiNetworksModalSheet(
            networks = wifiNetworks,
            isLoading = isLoadingPreviews,
            isRooted = isRooted,
            onDismiss = { onDismissWifiNetworksSheet() }
        )
    }
}
