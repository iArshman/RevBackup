package com.revbackup.app.ui.screens

import com.revbackup.app.RevFeatureFlags
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Bolt
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Cloud
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.Smartphone
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.TabRowDefaults.tabIndicatorOffset
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.revbackup.app.ui.components.M3ExpressiveSheetDragHandle
import com.revbackup.app.ui.theme.LocalIsM3Expressive
import com.revbackup.app.ui.theme.LocalVaultColors
import com.revbackup.app.ui.theme.emphasizedTypography
import com.revbackup.core.model.FolderBookmark
import com.revbackup.core.model.PathBackupRecord
import kotlinx.coroutines.withContext

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun FoldersDetailStrategySheets(
    bm: FolderBookmark,
    primaryRoot: String,
    hasCloudConnected: Boolean,
    showBackupStrategySheet: Boolean,
    pendingRestoreRecord: PathBackupRecord?,
    customRestoreLocation: String,
    onDismissBackupStrategySheet: () -> Unit,
    onDismissRestoreRecord: () -> Unit,
    onOpenNativePickerForRestore: () -> Unit,
    onBrowse: (String) -> Unit,
    onStartBackup: (String, String, String, String) -> Unit,
    onStartRestore: (String, String, String) -> Unit,
    onOpenCloudSetup: () -> Unit
) {
    val cs = MaterialTheme.colorScheme
    val vault = LocalVaultColors.current
    // Backup Strategy Bottom Sheet
    if (showBackupStrategySheet) {
        var strategyIdx by remember { mutableIntStateOf(0) }
        var toDevice by remember { mutableStateOf(true) }
        var toCloud by remember { mutableStateOf(false) }

        val isM3Expressive = LocalIsM3Expressive.current
        ModalBottomSheet(
            onDismissRequest = { onDismissBackupStrategySheet() },
            containerColor = cs.surfaceContainerLow,
            shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp),
            dragHandle = {
                if (isM3Expressive) M3ExpressiveSheetDragHandle()
                else androidx.compose.material3.BottomSheetDefaults.DragHandle()
            },
            sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .navigationBarsPadding()
                    .padding(horizontal = 20.dp)
                    .padding(bottom = 24.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                Text(
                    text = "Backup strategy",
                    style = if (isM3Expressive) MaterialTheme.emphasizedTypography.titleLarge
                    else MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.SemiBold),
                    color = cs.onSurface,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.fillMaxWidth()
                )

                Surface(
                    onClick = { strategyIdx = 0 },
                    shape = RoundedCornerShape(16.dp),
                    color = if (strategyIdx == 0) cs.primaryContainer.copy(alpha = 0.65f) else cs.surfaceContainer,
                    border = BorderStroke(if (strategyIdx == 0) 1.5.dp else 1.dp, if (strategyIdx == 0) cs.primary else cs.outlineVariant),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier.padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Text(
                            text = "Single backup",
                            style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold),
                            color = if (strategyIdx == 0) cs.primary else cs.onSurface
                        )
                        Text(
                            text = "Always maintain one complete backup. New backups replace the previous one when folder contents change.",
                            style = MaterialTheme.typography.bodySmall,
                            color = cs.onSurfaceVariant
                        )
                    }
                }

                Surface(
                    onClick = { strategyIdx = 1 },
                    shape = RoundedCornerShape(16.dp),
                    color = if (strategyIdx == 1) cs.primaryContainer.copy(alpha = 0.65f) else cs.surfaceContainer,
                    border = BorderStroke(if (strategyIdx == 1) 1.5.dp else 1.dp, if (strategyIdx == 1) cs.primary else cs.outlineVariant),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(16.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Text(
                                text = "Incremental backups",
                                style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold),
                                color = if (strategyIdx == 1) cs.primary else cs.onSurface
                            )
                            if (strategyIdx == 1) {
                                Text(
                                    text = "Keep versioned backup snapshots alongside your base backup.",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = cs.onSurfaceVariant
                                )
                            }
                        }
                        Icon(Icons.Rounded.Bolt, null, tint = vault.warning, modifier = Modifier.size(20.dp))
                    }
                }

                Text(
                    text = "Select backup locations",
                    style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold),
                    color = cs.onSurface,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.fillMaxWidth()
                )

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Surface(
                        onClick = { toDevice = !toDevice },
                        shape = CircleShape,
                        color = if (toDevice) cs.primaryContainer else cs.surfaceContainer,
                        border = BorderStroke(1.2.dp, if (toDevice) cs.primary else cs.outlineVariant),
                        modifier = Modifier.weight(1f).height(46.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxSize(),
                            horizontalArrangement = Arrangement.Center,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(if (toDevice) Icons.Rounded.Check else Icons.Rounded.Smartphone, null, tint = if (toDevice) cs.onPrimaryContainer else cs.onSurfaceVariant, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(8.dp))
                            Text("Device", fontWeight = FontWeight.SemiBold, color = if (toDevice) cs.onPrimaryContainer else cs.onSurface)
                        }
                    }
                    if (RevFeatureFlags.isCloudEnabled) {
                        Surface(
                            onClick = {
                                if (hasCloudConnected) toCloud = !toCloud else {
                                    onDismissBackupStrategySheet()
                                    onOpenCloudSetup()
                                }
                            },
                            shape = CircleShape,
                            color = if (toCloud && hasCloudConnected) cs.primaryContainer else cs.surfaceContainer,
                            border = BorderStroke(1.2.dp, if (toCloud && hasCloudConnected) cs.primary else cs.outlineVariant),
                            modifier = Modifier.weight(1f).height(46.dp)
                        ) {
                            Row(
                                modifier = Modifier.fillMaxSize(),
                                horizontalArrangement = Arrangement.Center,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Icon(if (toCloud && hasCloudConnected) Icons.Rounded.Check else Icons.Rounded.Cloud, null, tint = if (toCloud && hasCloudConnected) cs.onPrimaryContainer else cs.onSurfaceVariant, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.width(8.dp))
                                Text("Cloud", fontWeight = FontWeight.SemiBold, color = if (toCloud && hasCloudConnected) cs.onPrimaryContainer else cs.onSurface)
                            }
                        }
                    }
                }

                Button(
                    onClick = {
                        onDismissBackupStrategySheet()
                        val dest = if (toCloud && hasCloudConnected) "auto" else "local"
                        val modeArg = if (strategyIdx == 1) "incremental" else "full"
                        onStartBackup(bm.uriOrPath, "", "", modeArg)
                    },
                    enabled = toDevice || (toCloud && hasCloudConnected),
                    shape = CircleShape,
                    colors = ButtonDefaults.buttonColors(containerColor = cs.primary, contentColor = cs.onPrimary),
                    modifier = Modifier.fillMaxWidth().height(50.dp)
                ) {
                    Icon(Icons.Rounded.CheckCircle, null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(8.dp))
                    Text("BACKUP", fontWeight = FontWeight.Bold)
                }
            }
        }
    }

    // Restore Strategy Bottom Sheet
    pendingRestoreRecord?.let { rec ->
        var restoreStrategyIdx by remember { mutableIntStateOf(0) }
        val isM3Expressive = LocalIsM3Expressive.current
        ModalBottomSheet(
            onDismissRequest = { onDismissRestoreRecord() },
            containerColor = cs.surfaceContainerLow,
            shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp),
            dragHandle = {
                if (isM3Expressive) M3ExpressiveSheetDragHandle()
                else androidx.compose.material3.BottomSheetDefaults.DragHandle()
            },
            sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .navigationBarsPadding()
                    .padding(horizontal = 20.dp)
                    .padding(bottom = 24.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Text(
                    text = "Restore strategy",
                    style = if (isM3Expressive) MaterialTheme.emphasizedTypography.titleLarge
                    else MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.SemiBold),
                    color = cs.onSurface,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.fillMaxWidth()
                )

                val strategies = listOf(
                    "Restore missing files only" to "Only restore files that do not exist on your device. Do not modify existing files.",
                    "Overwrite changed files" to "Replace files that differ from the backup while keeping other files untouched.",
                    "Full restore" to "Restore all backed up files into the target folder."
                )
                strategies.forEachIndexed { idx, (label, desc) ->
                    val sel = restoreStrategyIdx == idx
                    Surface(
                        onClick = { restoreStrategyIdx = idx },
                        shape = RoundedCornerShape(16.dp),
                        color = if (sel) cs.primaryContainer.copy(alpha = 0.65f) else cs.surfaceContainer,
                        border = BorderStroke(if (sel) 1.5.dp else 1.dp, if (sel) cs.primary else cs.outlineVariant),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Text(
                                text = label,
                                style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                                color = if (sel) cs.primary else cs.onSurface
                            )
                            if (sel) {
                                Text(text = desc, style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant)
                            }
                        }
                    }
                }

                Text(
                    text = "Restore location",
                    style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold),
                    color = cs.onSurface,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.fillMaxWidth()
                )

                Surface(
                    onClick = {
                        onBrowse(customRestoreLocation.ifBlank { primaryRoot })
                        onOpenNativePickerForRestore()
                    },
                    shape = RoundedCornerShape(16.dp),
                    color = cs.surfaceContainer,
                    border = BorderStroke(1.dp, cs.outlineVariant),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 14.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text(
                                text = if (customRestoreLocation == bm.uriOrPath) "ORIGINAL LOCATION" else "CUSTOM LOCATION",
                                style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
                                color = cs.onSurfaceVariant
                            )
                            Text(
                                text = customRestoreLocation.ifBlank { bm.uriOrPath },
                                style = MaterialTheme.typography.bodyMedium,
                                color = cs.onSurface,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        Icon(Icons.Rounded.Edit, "Change location", tint = cs.onSurfaceVariant, modifier = Modifier.size(20.dp))
                    }
                }

                if (restoreStrategyIdx == 2 && customRestoreLocation.isNotBlank() && customRestoreLocation != bm.uriOrPath) {
                    com.revbackup.app.ui.components.CustomLocationDestructiveWarningBanner(
                        targetPath = customRestoreLocation,
                        modifier = Modifier.testTag("folder_custom_restore_warning_banner")
                    )
                }

                Button(
                    onClick = {
                        val target = customRestoreLocation.ifBlank { bm.uriOrPath }
                        val ref = rec.ref
                        onDismissRestoreRecord()
                        onStartRestore(ref, target, "")
                    },
                    shape = CircleShape,
                    colors = ButtonDefaults.buttonColors(containerColor = cs.primary, contentColor = cs.onPrimary),
                    modifier = Modifier.fillMaxWidth().height(50.dp)
                ) {
                    Icon(Icons.Rounded.History, null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(8.dp))
                    Text("RESTORE", fontWeight = FontWeight.Bold)
                }
            }
        }
    }
}
