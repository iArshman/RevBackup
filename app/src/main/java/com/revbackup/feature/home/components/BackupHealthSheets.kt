package com.revbackup.app.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.CallMade
import androidx.compose.material.icons.automirrored.rounded.CallMissed
import androidx.compose.material.icons.automirrored.rounded.CallReceived
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.revbackup.core.model.*
import com.revbackup.app.ui.components.*
import com.revbackup.app.ui.theme.LocalIsM3Expressive
import com.revbackup.app.ui.theme.LocalVaultColors
import com.revbackup.app.ui.theme.MonoFontFamily
import com.revbackup.app.ui.theme.emphasizedTypography
import com.revbackup.app.ui.theme.tabular


@Composable
fun BackupHealthScreen(
    report: BackupHealthReport?,
    isScanning: Boolean,
    onRescan: () -> Unit,
    onActionFix: (String?) -> Unit,
    onCopyReport: () -> Unit = {},
    onShareReport: () -> Unit = {},
    onOpenStorageLocation: () -> Unit = {},
    onBack: () -> Unit
) {
    BackHandler(onBack = onBack)
    val cs = MaterialTheme.colorScheme
    val vault = LocalVaultColors.current
    val isExpressive = LocalIsM3Expressive.current
    val navBottom = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
    var showGuidedFix by remember { mutableStateOf(false) }

    Scaffold(
        containerColor = cs.surface,
        topBar = {
            SubScreenTopBar(
                title = "Backup health",
                subtitle = when {
                    isScanning -> "Verifying backups, permissions & storage…"
                    report == null -> "Tap scan to verify backups and readiness"
                    else -> {
                        val crit = report.issues.count { it.severity == HealthSeverity.CRITICAL }
                        val warn = report.issues.count { it.severity == HealthSeverity.WARNING }
                        when {
                            crit > 0 && warn > 0 -> "$crit critical · $warn warning(s)"
                            crit > 0 -> "$crit critical issue(s)"
                            warn > 0 -> "$warn warning(s)"
                            else -> "All checks passed"
                        }
                    }
                },
                onBack = onBack,
                actions = {
                    FilledTonalIconButton(
                        onClick = onRescan,
                        enabled = !isScanning,
                        modifier = Modifier.testTag("health_screen_rescan_btn")
                    ) {
                        Icon(Icons.Rounded.Refresh, contentDescription = "Re-scan backup health")
                    }
                }
            )
        }
    ) { pad ->
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(pad)
                .testTag("settings_health_screen"),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = navBottom + 28.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            if (isScanning) {
                item {
                    VaultCard(contentPadding = PaddingValues(24.dp)) {
                        Column(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            if (isExpressive) {
                                M3ExpressiveLoadingIndicator(contained = true, size = 56.dp)
                            } else {
                                CircularProgressIndicator(strokeWidth = 3.dp)
                            }
                            Text(
                                text = "Scanning manifests, storage & permissions…",
                                style = MaterialTheme.typography.bodyMedium,
                                color = cs.onSurfaceVariant
                            )
                        }
                    }
                }
            } else if (report == null) {
                item {
                    VaultCard(contentPadding = PaddingValues(20.dp)) {
                        Column(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            if (isExpressive) {
                                M3ExpressiveShapeBadge(
                                    icon = Icons.Rounded.HealthAndSafety,
                                    shapeKind = M3ShapeKind.COOKIE_9_SIDED,
                                    containerColor = cs.primaryContainer,
                                    iconTint = cs.onPrimaryContainer,
                                    size = 64.dp,
                                    iconSize = 30.dp
                                )
                            } else {
                                ExpressiveIconBadge(
                                    icon = Icons.Rounded.HealthAndSafety,
                                    shape = ExpressiveBadgeShape.SCALLOP_8,
                                    containerColor = cs.primaryContainer,
                                    iconTint = cs.onPrimaryContainer,
                                    size = 56.dp,
                                    iconSize = 28.dp
                                )
                            }
                            Text(
                                text = "Ready to inspect your vault",
                                style = if (isExpressive) MaterialTheme.emphasizedTypography.titleMedium else MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.SemiBold
                            )
                            if (isExpressive) {
                                M3ExpressiveButton(
                                    text = "Run health check",
                                    onClick = onRescan,
                                    icon = Icons.Rounded.HealthAndSafety,
                                    size = M3ButtonSize.DEFAULT
                                )
                            } else {
                                Button(
                                    onClick = onRescan,
                                    shape = CircleShape,
                                    modifier = Modifier.height(48.dp)
                                ) {
                                    Text("Run health check", fontWeight = FontWeight.SemiBold)
                                }
                            }
                        }
                    }
                }
            } else {
                item {
                    val criticalCount = report.issues.count { it.severity == HealthSeverity.CRITICAL }
                    val warningCount = report.issues.count { it.severity == HealthSeverity.WARNING }
                    val hasIssues = criticalCount > 0 || warningCount > 0
                    val statusTitle = when {
                        criticalCount > 0 -> "Action required"
                        warningCount > 0 -> "Needs attention"
                        else -> "All backups healthy"
                    }
                    val statusSubtitle = buildList {
                        if (report.verifiedSnapshots > 0) add("${report.verifiedSnapshots} verified")
                        if (report.corruptedSnapshots > 0) add("${report.corruptedSnapshots} corrupted")
                        if (report.updatedAppsCount > 0) add("${report.updatedAppsCount} updated")
                        if (isEmpty()) add("No local backups yet")
                    }.joinToString(" · ")
                    val (badgeContainer, badgeInk, badgeIcon) = when {
                        criticalCount > 0 -> Triple(vault.dangerContainer, vault.onDangerContainer, Icons.Rounded.ErrorOutline)
                        warningCount > 0 -> Triple(vault.warningContainer, vault.onWarningContainer, Icons.Rounded.WarningAmber)
                        else -> Triple(vault.verifiedContainer, vault.onVerifiedContainer, Icons.Rounded.Verified)
                    }
                    VaultCard(contentPadding = PaddingValues(if (isExpressive) 20.dp else 18.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                Text(
                                    text = statusTitle,
                                    style = (if (isExpressive) MaterialTheme.emphasizedTypography.titleLarge else MaterialTheme.typography.titleLarge).tabular(),
                                    fontWeight = FontWeight.Bold,
                                    color = cs.onSurface
                                )
                                Text(
                                    text = statusSubtitle,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = cs.onSurfaceVariant
                                )
                            }
                            Spacer(Modifier.width(12.dp))
                            if (isExpressive) {
                                M3ExpressiveShapeBadge(
                                    icon = badgeIcon,
                                    shapeKind = if (hasIssues) M3ShapeKind.SOFT_BURST else M3ShapeKind.COOKIE_9_SIDED,
                                    containerColor = badgeContainer,
                                    iconTint = badgeInk,
                                    size = 56.dp,
                                    iconSize = 26.dp
                                )
                            } else {
                                ExpressiveIconBadge(
                                    icon = badgeIcon,
                                    shape = ExpressiveBadgeShape.SCALLOP_8,
                                    containerColor = badgeContainer,
                                    iconTint = badgeInk,
                                    size = 52.dp,
                                    iconSize = 24.dp
                                )
                            }
                        }
                        if (hasIssues) {
                            Spacer(Modifier.height(12.dp))
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                if (isExpressive) {
                                    M3ExpressiveButton(
                                        text = "Guided recovery",
                                        onClick = { showGuidedFix = true },
                                        icon = Icons.Rounded.BuildCircle,
                                        size = M3ButtonSize.DEFAULT,
                                        containerColor = cs.secondaryContainer,
                                        contentColor = cs.onSecondaryContainer,
                                        modifier = Modifier
                                            .weight(1f)
                                            .testTag("health_guided_recovery_button")
                                    )
                                } else {
                                    FilledTonalButton(
                                        onClick = { showGuidedFix = true },
                                        shape = RoundedCornerShape(14.dp),
                                        modifier = Modifier
                                            .weight(1f)
                                            .heightIn(min = 48.dp)
                                            .testTag("health_guided_recovery_button")
                                    ) {
                                        Icon(Icons.Rounded.BuildCircle, contentDescription = null, modifier = Modifier.size(18.dp))
                                        Spacer(Modifier.width(6.dp))
                                        Text("Guided recovery", maxLines = 1)
                                    }
                                }
                                OutlinedButton(
                                    onClick = onShareReport,
                                    shape = if (isExpressive) CircleShape else RoundedCornerShape(14.dp),
                                    modifier = Modifier
                                        .heightIn(min = 48.dp)
                                        .testTag("health_share_report_button")
                                ) {
                                    Icon(Icons.Rounded.Share, contentDescription = "Share health report", modifier = Modifier.size(18.dp))
                                }
                            }
                        }
                    }
                }

                items(report.issues, key = { it.id }) { issue ->
                    val (badgeBg, badgeInk, badgeIcon) = when (issue.severity) {
                        HealthSeverity.CRITICAL -> Triple(vault.dangerContainer, vault.onDangerContainer, Icons.Rounded.ErrorOutline)
                        HealthSeverity.WARNING -> Triple(vault.warningContainer, vault.onWarningContainer, Icons.Rounded.WarningAmber)
                        HealthSeverity.OK -> Triple(vault.verifiedContainer, vault.onVerifiedContainer, Icons.Rounded.CheckCircleOutline)
                    }
                    Surface(
                        shape = RoundedCornerShape(20.dp),
                        color = cs.surfaceContainerLow,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(14.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.Top,
                                horizontalArrangement = Arrangement.spacedBy(12.dp)
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(38.dp)
                                        .clip(CircleShape)
                                        .background(badgeBg),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Icon(badgeIcon, contentDescription = null, tint = badgeInk, modifier = Modifier.size(20.dp))
                                }
                                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                                    Text(
                                        text = issue.title,
                                        style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                                        color = cs.onSurface
                                    )
                                    Text(
                                        text = issue.detail,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = cs.onSurfaceVariant
                                    )
                                }
                            }
                            if (issue.actionLabel.isNotBlank()) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.End
                                ) {
                                    TonalPillButton(
                                        text = issue.actionLabel,
                                        onClick = { onActionFix(issue.actionKey) }
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    if (showGuidedFix && report != null) {
        BackupScanGuidedFixSheet(
            report = report,
            onOpenStorageLocation = onOpenStorageLocation,
            onCopyReport = onCopyReport,
            onShareReport = onShareReport,
            onDismiss = { showGuidedFix = false }
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HealthScanModalSheet(
    report: BackupHealthReport?,
    isScanning: Boolean,
    onRescan: () -> Unit,
    onActionFix: (String?) -> Unit,
    onCopyReport: () -> Unit = {},
    onShareReport: () -> Unit = {},
    onOpenStorageLocation: () -> Unit = {},
    onDismiss: () -> Unit
) {
    val cs = MaterialTheme.colorScheme
    val vault = LocalVaultColors.current
    val isExpressive = LocalIsM3Expressive.current
    var showGuidedFix by remember { mutableStateOf(false) }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = cs.surfaceContainerLow,
        shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp),
        dragHandle = if (isExpressive) ({ M3ExpressiveSheetDragHandle() }) else ({ BottomSheetDefaults.DragHandle() })
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(horizontal = 20.dp)
                .padding(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    modifier = Modifier.weight(1f)
                ) {
                    ExpressiveIconBadge(
                        icon = Icons.Rounded.HealthAndSafety,
                        shape = ExpressiveBadgeShape.SCALLOP_8,
                        containerColor = cs.primaryContainer,
                        iconTint = cs.onPrimaryContainer,
                        size = 46.dp,
                        iconSize = 22.dp
                    )
                    Column {
                        Text(
                            text = "Backup health",
                            style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.Bold),
                            color = cs.onSurface
                        )
                        Text(
                            text = when {
                                isScanning -> "Verifying backups, permissions & storage…"
                                report == null -> "Tap scan to verify backups and readiness"
                                report.issues.none { it.severity != HealthSeverity.OK } -> "All checks passed"
                                else -> {
                                    val crit = report.issues.count { it.severity == HealthSeverity.CRITICAL }
                                    val warn = report.issues.count { it.severity == HealthSeverity.WARNING }
                                    when {
                                        crit > 0 && warn > 0 -> "$crit critical · $warn warning(s)"
                                        crit > 0 -> "$crit critical issue(s)"
                                        else -> "$warn warning(s)"
                                    }
                                }
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = cs.onSurfaceVariant
                        )
                    }
                }
                IconButton(
                    onClick = onRescan,
                    enabled = !isScanning,
                    modifier = Modifier.testTag("health_scan_refresh_button")
                ) {
                    Icon(Icons.Rounded.Refresh, contentDescription = "Rescan backup health")
                }
            }

            if (isScanning) {
                Surface(
                    shape = RoundedCornerShape(22.dp),
                    color = cs.surfaceContainer,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier.padding(22.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        if (isExpressive) {
                            M3ExpressiveLoadingIndicator(contained = true, size = 48.dp)
                        } else {
                            CircularProgressIndicator(modifier = Modifier.size(32.dp), strokeWidth = 3.dp)
                        }
                        Text(
                            text = "Checking SHA-256 digests, permissions & storage…",
                            style = MaterialTheme.typography.bodySmall,
                            color = cs.onSurfaceVariant
                        )
                    }
                }
            } else if (report != null) {
                // Summary metrics card
                val hasCritical = report.corruptedSnapshots > 0 || report.issues.any { it.severity == HealthSeverity.CRITICAL }
                val hasWarning = report.issues.any { it.severity == HealthSeverity.WARNING }
                val isHealthy = !hasCritical && !hasWarning
                val checkedTotal = report.verifiedSnapshots + report.corruptedSnapshots
                val containerBg = when {
                    hasCritical -> vault.dangerContainer
                    hasWarning -> vault.warningContainer
                    else -> vault.verifiedContainer
                }
                val contentInk = when {
                    hasCritical -> vault.onDangerContainer
                    hasWarning -> vault.onWarningContainer
                    else -> vault.onVerifiedContainer
                }
                Surface(
                    shape = RoundedCornerShape(22.dp),
                    color = containerBg,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 14.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text(
                                text = when {
                                    hasCritical -> "Action required"
                                    hasWarning -> "Needs attention"
                                    else -> "All backups healthy"
                                },
                                style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold),
                                color = contentInk
                            )
                            Text(
                                text = if (checkedTotal > 0) "${report.verifiedSnapshots} verified · ${report.corruptedSnapshots} failed" else "No local backups checked yet",
                                style = MaterialTheme.typography.bodySmall,
                                color = contentInk.copy(alpha = 0.85f)
                            )
                        }
                        StatusPill(
                            text = when {
                                hasCritical -> "Critical"
                                hasWarning -> "Warning"
                                else -> "Healthy"
                            },
                            color = contentInk,
                            containerColor = cs.surfaceContainerHigh
                        )
                    }
                }

                LazyColumn(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 360.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    items(report.issues, key = { it.id }) { issue ->
                        val (badgeBg, badgeInk, badgeIcon) = when (issue.severity) {
                            HealthSeverity.CRITICAL -> Triple(vault.dangerContainer, vault.danger, Icons.Rounded.ErrorOutline)
                            HealthSeverity.WARNING -> Triple(vault.warningContainer, vault.onWarningContainer, Icons.Rounded.WarningAmber)
                            HealthSeverity.OK -> Triple(vault.verifiedContainer, vault.onVerifiedContainer, Icons.Rounded.CheckCircleOutline)
                        }
                        Surface(
                            shape = RoundedCornerShape(20.dp),
                            color = cs.surfaceContainer,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(14.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(12.dp)
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(38.dp)
                                        .clip(CircleShape)
                                        .background(badgeBg),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Icon(badgeIcon, contentDescription = null, tint = badgeInk, modifier = Modifier.size(20.dp))
                                }
                                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                    Text(
                                        text = issue.title,
                                        style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                                        color = cs.onSurface
                                    )
                                    Text(
                                        text = issue.detail,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = cs.onSurfaceVariant
                                    )
                                }
                                if (issue.actionLabel.isNotBlank()) {
                                    TonalPillButton(
                                        text = issue.actionLabel,
                                        onClick = { onActionFix(issue.actionKey) }
                                    )
                                }
                            }
                        }
                    }
                }
            }

            if (report != null && report.issues.any { it.severity != HealthSeverity.OK }) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    FilledTonalButton(
                        onClick = { showGuidedFix = true },
                        shape = CircleShape,
                        modifier = Modifier
                            .weight(1f)
                            .heightIn(min = 48.dp)
                            .testTag("health_sheet_guided_recovery_button")
                    ) {
                        Icon(Icons.Rounded.BuildCircle, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Guided recovery")
                    }
                    OutlinedButton(
                        onClick = onShareReport,
                        shape = CircleShape,
                        modifier = Modifier.heightIn(min = 48.dp)
                    ) {
                        Icon(Icons.Rounded.Share, contentDescription = "Share diagnostic report", modifier = Modifier.size(18.dp))
                    }
                }
            }

            if (isExpressive) {
                M3ExpressiveButton(
                    text = "Done",
                    onClick = onDismiss,
                    size = M3ButtonSize.DEFAULT,
                    modifier = Modifier.fillMaxWidth()
                )
            } else {
                Button(
                    onClick = onDismiss,
                    shape = CircleShape,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(48.dp)
                ) {
                    Text("Done", fontWeight = FontWeight.SemiBold)
                }
            }
        }
    }

    if (showGuidedFix && report != null) {
        BackupScanGuidedFixSheet(
            report = report,
            onOpenStorageLocation = {
                showGuidedFix = false
                onDismiss()
                onOpenStorageLocation()
            },
            onCopyReport = onCopyReport,
            onShareReport = onShareReport,
            onDismiss = { showGuidedFix = false }
        )
    }
}

