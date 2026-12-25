package com.revbackup.app.ui.screens

import com.revbackup.app.RevFeatureFlags
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxHeight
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
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Cloud
import androidx.compose.material.icons.rounded.CloudOff
import androidx.compose.material.icons.rounded.Smartphone
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import kotlinx.coroutines.launch
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.revbackup.app.ui.components.M3ExpressiveSheetDragHandle
import com.revbackup.app.ui.components.VaultCard
import com.revbackup.app.ui.theme.LocalIsM3Expressive
import com.revbackup.app.ui.theme.emphasizedTypography
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale


internal enum class MessagesSubMode { DASHBOARD, SELECT_BACKUP, SELECT_RESTORE }
internal enum class CallLogsSubMode { DASHBOARD, SELECT_BACKUP, SELECT_RESTORE }

internal data class ConversationThread(
    val address: String,
    val count: Int,
    val latestBody: String,
    val latestDateMs: Long
)

internal fun formatShortDate(ms: Long): String {
    if (ms <= 0L) return ""
    return runCatching {
        SimpleDateFormat("MMM d, yyyy", Locale.getDefault()).format(Date(ms))
    }.getOrDefault("")
}

internal fun formatDateTime(iso: String): String {
    if (iso.isBlank()) return "Just now"
    return runCatching {
        val parsed = java.time.Instant.parse(iso)
        SimpleDateFormat("MMM d, yyyy h:mm a", Locale.getDefault()).format(Date.from(parsed))
    }.getOrElse { iso.replace('T', ' ').substringBefore('Z').take(16) }
}

internal fun formatRelativeAgo(iso: String): String {
    if (iso.isBlank()) return ""
    return runCatching {
        val parsed = java.time.Instant.parse(iso).toEpochMilli()
        val diffMin = ((System.currentTimeMillis() - parsed) / 60_000L).coerceAtLeast(0L)
        when {
            diffMin < 1L -> "0 minutes ago"
            diffMin < 60L -> "$diffMin minute${if (diffMin == 1L) "" else "s"} ago"
            diffMin < 1440L -> {
                val h = diffMin / 60L
                "$h hour${if (h == 1L) "" else "s"} ago"
            }
            else -> {
                val d = diffMin / 1440L
                "$d day${if (d == 1L) "" else "s"} ago"
            }
        }
    }.getOrDefault("")
}

@Composable
internal fun FlowScreenTopBar(
    title: String,
    subtitle: String? = null,
    onBack: () -> Unit,
    trailing: @Composable () -> Unit = {}
) {
    val cs = MaterialTheme.colorScheme
    val isM3Expressive = LocalIsM3Expressive.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .statusBarsPadding()
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Row(
            modifier = Modifier.weight(1f),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Surface(
                onClick = onBack,
                shape = CircleShape,
                color = cs.surfaceContainerHigh,
                modifier = Modifier.size(42.dp)
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                        contentDescription = "Back",
                        tint = cs.onSurface,
                        modifier = Modifier.size(20.dp)
                    )
                }
            }
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = title,
                    style = if (isM3Expressive) MaterialTheme.emphasizedTypography.titleLarge
                    else MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.SemiBold),
                    color = cs.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                if (!subtitle.isNullOrBlank()) {
                    Text(
                        text = subtitle,
                        style = MaterialTheme.typography.bodySmall,
                        color = cs.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }
        trailing()
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun BackupLocationSheet(
    hasCloudConnected: Boolean,
    onOpenCloudSetup: () -> Unit,
    onConfirm: (destId: String, passphrase: String) -> Unit,
    onDismiss: () -> Unit
) {
    val cs = MaterialTheme.colorScheme
    val isM3Expressive = LocalIsM3Expressive.current
    var toDevice by remember { mutableStateOf(true) }
    var toCloud by remember { mutableStateOf(false) }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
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
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            Text(
                text = "Select backup locations",
                style = if (isM3Expressive) MaterialTheme.emphasizedTypography.titleLarge
                else MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold),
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
                    modifier = Modifier
                        .weight(1f)
                        .height(48.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxSize(),
                        horizontalArrangement = Arrangement.Center,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            imageVector = if (toDevice) Icons.Rounded.Check else Icons.Rounded.Smartphone,
                            contentDescription = null,
                            tint = if (toDevice) cs.onPrimaryContainer else cs.onSurfaceVariant,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(Modifier.width(8.dp))
                        Text(
                            text = "Device",
                            style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold),
                            color = if (toDevice) cs.onPrimaryContainer else cs.onSurface
                        )
                    }
                }

                if (RevFeatureFlags.isCloudEnabled) {
                    Surface(
                        onClick = {
                            if (hasCloudConnected) toCloud = !toCloud else {
                                onDismiss()
                                onOpenCloudSetup()
                            }
                        },
                        shape = CircleShape,
                        color = if (toCloud && hasCloudConnected) cs.primaryContainer else cs.surfaceContainer,
                        border = BorderStroke(
                            1.2.dp,
                            if (toCloud && hasCloudConnected) cs.primary else cs.outlineVariant
                        ),
                        modifier = Modifier
                            .weight(1f)
                            .height(48.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxSize(),
                            horizontalArrangement = Arrangement.Center,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(
                                imageVector = if (toCloud && hasCloudConnected) Icons.Rounded.Check else Icons.Rounded.Cloud,
                                contentDescription = null,
                                tint = if (toCloud && hasCloudConnected) cs.onPrimaryContainer else cs.onSurfaceVariant,
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(Modifier.width(8.dp))
                            Text(
                                text = "Cloud",
                                style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold),
                                color = if (toCloud && hasCloudConnected) cs.onPrimaryContainer else cs.onSurface
                            )
                        }
                    }
                }
            }

            Button(
                onClick = {
                    val dest = if (toCloud && hasCloudConnected) "auto" else "local"
                    onConfirm(dest, "")
                },
                enabled = toDevice || (toCloud && hasCloudConnected),
                shape = CircleShape,
                colors = ButtonDefaults.buttonColors(
                    containerColor = cs.primary,
                    contentColor = cs.onPrimary
                ),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(48.dp)
            ) {
                Icon(Icons.Rounded.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(8.dp))
                Text(
                    text = "BACKUP",
                    style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Bold)
                )
            }
        }
    }
}

@Composable
internal fun CloudBackupsCard(
    hasCloudConnected: Boolean,
    onOpenCloudSetup: () -> Unit
) {
    if (!RevFeatureFlags.isCloudEnabled) return
    val cs = MaterialTheme.colorScheme
    VaultCard(
        containerColor = cs.surfaceContainer,
        contentPadding = PaddingValues(18.dp),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier.fillMaxWidth(),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Text(
                text = "Cloud backups",
                style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold),
                color = cs.onSurface
            )
            Icon(
                imageVector = if (hasCloudConnected) Icons.Rounded.Cloud else Icons.Rounded.CloudOff,
                contentDescription = null,
                tint = cs.onSurfaceVariant.copy(alpha = 0.7f),
                modifier = Modifier.size(28.dp)
            )
            Text(
                text = if (hasCloudConnected) {
                    "Connected — select Cloud when creating a backup to sync."
                } else {
                    "No cloud storage configured"
                },
                style = MaterialTheme.typography.bodySmall,
                color = cs.onSurfaceVariant,
                textAlign = TextAlign.Center
            )
            if (!hasCloudConnected) {
                FilledTonalButton(
                    onClick = onOpenCloudSetup,
                    shape = CircleShape,
                    colors = ButtonDefaults.filledTonalButtonColors(
                        containerColor = cs.primaryContainer,
                        contentColor = cs.onPrimaryContainer
                    ),
                    modifier = Modifier.defaultMinSize(minHeight = 42.dp)
                ) {
                    Text("Connect cloud", fontWeight = FontWeight.SemiBold)
                }
            }
        }
    }
}

/**
 * Messages Dashboard + Selectable Backup / Restore Flows + Default SMS Dialog.
 */
