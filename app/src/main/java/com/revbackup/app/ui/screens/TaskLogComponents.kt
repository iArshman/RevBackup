package com.revbackup.app.ui.screens

import android.content.Intent
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateIntAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Android
import androidx.compose.material.icons.rounded.BugReport
import androidx.compose.material.icons.rounded.Call
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.CloudUpload
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.Folder
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material.icons.rounded.Sms
import androidx.compose.material.icons.rounded.Storage
import androidx.compose.material.icons.rounded.Wallpaper
import androidx.compose.material.icons.rounded.WarningAmber
import androidx.compose.material.icons.rounded.Wifi
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.revbackup.app.ui.components.ExpressiveShapeBadge
import com.revbackup.app.ui.components.M3ButtonSize
import com.revbackup.app.ui.components.M3ExpressiveButton
import com.revbackup.app.ui.components.M3ExpressiveLoadingIndicator
import com.revbackup.app.ui.components.M3ExpressiveShapeBadge
import com.revbackup.app.ui.components.M3ExpressiveWavyCircularProgress
import com.revbackup.app.ui.components.M3ExpressiveWavyLinearProgress
import com.revbackup.app.ui.components.M3ShapeKind
import com.revbackup.app.ui.components.VaultCard
import com.revbackup.app.ui.theme.CelebrationBurst
import com.revbackup.app.ui.theme.LocalIsM3Expressive
import com.revbackup.app.ui.theme.LocalVaultColors
import com.revbackup.app.ui.theme.emphasizedTypography
import com.revbackup.app.ui.theme.rememberRevHaptics
import com.revbackup.app.ui.theme.tabular
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import com.revbackup.app.ui.theme.MonoFontFamily
import com.revbackup.core.model.DiagnosticLogEntry
import com.revbackup.core.model.OperationProgress
import com.revbackup.core.model.OperationRunStatus
import com.revbackup.core.model.PartOutcomeStatus
import com.revbackup.core.model.PersistedTaskError
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale


fun formatTaskLogsPlainText(entries: List<DiagnosticLogEntry>): String {
    val shareTimeFmt = SimpleDateFormat("dd/MM/yy HH:mm:ss.SSS", Locale.getDefault())
    return entries.joinToString("\n") { e ->
        val ts = shareTimeFmt.format(Date(e.timestampMs))
        val detailSuffix = e.detail.takeIf { it.isNotBlank() }?.let { " | $it" } ?: ""
        "$ts  ${e.tag}: ${e.message}$detailSuffix"
    }
}

@Composable
fun TaskLogList(
    entries: List<DiagnosticLogEntry>,
    modifier: Modifier = Modifier,
    autoScrollToEnd: Boolean = true,
    testTag: String = "op_task_logs_list",
    emptyMessage: String = "Waiting for task log events…"
) {
    val cs = MaterialTheme.colorScheme
    val vault = LocalVaultColors.current
    val lineTimeFmt = remember { SimpleDateFormat("dd/MM/yy\nHH:mm:ss.SSS", Locale.getDefault()) }
    val logListState = rememberLazyListState()

    if (autoScrollToEnd) {
        LaunchedEffect(entries.size) {
            if (entries.isNotEmpty()) {
                logListState.animateScrollToItem(entries.lastIndex)
            }
        }
    }

    if (entries.isEmpty()) {
        Box(
            modifier = modifier,
            contentAlignment = Alignment.Center
        ) {
            Text(
                text = emptyMessage,
                style = MaterialTheme.typography.bodyMedium,
                color = cs.onSurfaceVariant
            )
        }
    } else {
        val rowKeys = remember(entries) {
            val seen = HashSet<String>(entries.size * 2)
            entries.mapIndexed { idx, it ->
                val base = if (it.id > 0L) {
                    "id_${it.id}_${it.timestampMs}"
                } else {
                    "ts_${it.timestampMs}_${it.tag.hashCode()}_${it.message.hashCode()}"
                }
                if (seen.add(base)) base else "${base}_$idx"
            }
        }
        LazyColumn(
            state = logListState,
            modifier = modifier.testTag(testTag),
            contentPadding = PaddingValues(vertical = 4.dp)
        ) {
            itemsIndexed(entries, key = { idx, _ -> rowKeys[idx] }) { _, entry ->
                val msgColor = when {
                    entry.level.equals("ERROR", ignoreCase = true) -> cs.error
                    entry.level.equals("WARN", ignoreCase = true) -> vault.warning
                    else -> cs.onSurface
                }
                SelectionContainer {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 8.dp, vertical = 5.dp),
                        verticalAlignment = Alignment.Top,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Text(
                            text = lineTimeFmt.format(Date(entry.timestampMs)),
                            style = MaterialTheme.typography.labelSmall.copy(
                                fontFamily = MonoFontFamily,
                                fontSize = 10.sp,
                                lineHeight = 13.sp
                            ).tabular(),
                            color = cs.onSurfaceVariant,
                            modifier = Modifier.width(68.dp)
                        )
                        Text(
                            text = "${entry.tag}: ${entry.message}",
                            style = MaterialTheme.typography.bodySmall.copy(
                                fontFamily = MonoFontFamily,
                                fontSize = 12.5.sp,
                                lineHeight = 16.5.sp
                            ),
                            color = msgColor,
                            modifier = Modifier.weight(1f)
                        )
                    }
                }
                HorizontalDivider(
                    thickness = 0.5.dp,
                    color = cs.outlineVariant.copy(alpha = 0.45f)
                )
            }
        }
    }
}
