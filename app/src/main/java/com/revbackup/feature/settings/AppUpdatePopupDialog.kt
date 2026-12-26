package com.revbackup.app.ui.screens

import android.content.Intent
import android.net.Uri
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowForward
import androidx.compose.material.icons.automirrored.rounded.OpenInNew
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.DownloadDone
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.InstallMobile
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.SystemUpdate
import androidx.compose.material.icons.rounded.Update
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.scale
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.revbackup.app.RevFeatureFlags
import com.revbackup.app.ui.components.M3ExpressiveShapeBadge
import com.revbackup.app.ui.components.M3ShapeKind
import com.revbackup.app.ui.components.StatusPill
import com.revbackup.app.ui.theme.LocalVaultColors
import com.revbackup.app.ui.theme.MonoFontFamily
import com.revbackup.app.ui.theme.emphasizedTypography
import com.revbackup.app.updater.AppReleaseInfo
import com.revbackup.app.updater.AppUpdateUiState
import com.revbackup.core.api.RevFormatters
import java.io.File
import java.text.SimpleDateFormat
import java.util.Locale
import java.util.TimeZone

internal sealed interface FormattedReleaseLine {
    data class Heading(val text: String) : FormattedReleaseLine
    data class Bullet(val text: String) : FormattedReleaseLine
    data class Body(val text: String) : FormattedReleaseLine
}

internal fun parseReleaseNotesLines(rawNotes: String): List<FormattedReleaseLine> {
    if (rawNotes.isBlank()) return emptyList()
    val result = mutableListOf<FormattedReleaseLine>()
    for (rawLine in rawNotes.lineSequence()) {
        val line = rawLine.trim()
        if (line.isBlank()) continue
        if (line.startsWith("---") || line.startsWith("___")) continue
        val cleaned = line
            .replace(Regex("\\*\\*([^*]+)\\*\\*"), "$1")
            .replace(Regex("__([^_]+)__"), "$1")
            .replace("`", "")
            .trim()
        when {
            cleaned.startsWith("### ") || cleaned.startsWith("## ") || cleaned.startsWith("# ") -> {
                val title = cleaned.trimStart('#').trim()
                if (title.isNotBlank()) result.add(FormattedReleaseLine.Heading(title))
            }
            cleaned.startsWith("- ") || cleaned.startsWith("* ") || cleaned.startsWith("• ") -> {
                val bullet = cleaned.drop(2).trim()
                if (bullet.isNotBlank()) result.add(FormattedReleaseLine.Bullet(bullet))
            }
            else -> result.add(FormattedReleaseLine.Body(cleaned))
        }
    }
    return result
}

internal fun formatReleaseDate(isoTimestamp: String): String? {
    val trimmed = isoTimestamp.trim()
    if (trimmed.length < 10) return null
    val patterns = listOf("yyyy-MM-dd'T'HH:mm:ss'Z'", "yyyy-MM-dd")
    for (pattern in patterns) {
        val parsed = runCatching {
            SimpleDateFormat(pattern, Locale.US).apply {
                timeZone = TimeZone.getTimeZone("UTC")
            }.parse(trimmed)
        }.getOrNull()
        if (parsed != null) {
            return SimpleDateFormat("MMM d, yyyy", Locale.getDefault()).format(parsed)
        }
    }
    return null
}

@Composable
fun AppUpdatePopupDialog(
    state: AppUpdateUiState,
    isExpressive: Boolean,
    onDismiss: () -> Unit,
    onCheck: () -> Unit,
    onDownload: (AppReleaseInfo) -> Unit,
    onCancelDownload: () -> Unit,
    onInstall: (File) -> Unit
) {
    val context = LocalContext.current
    val cs = MaterialTheme.colorScheme
    val vault = LocalVaultColors.current
    val currentVersion = RevFeatureFlags.versionName

    var entered by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { entered = true }
    val badgeScale by animateFloatAsState(
        targetValue = if (entered) 1f else 0.78f,
        animationSpec = spring(
            dampingRatio = Spring.DampingRatioMediumBouncy,
            stiffness = Spring.StiffnessMediumLow
        ),
        label = "update_badge_scale"
    )

    val release: AppReleaseInfo? = when (state) {
        is AppUpdateUiState.UpdateAvailable -> state.release
        is AppUpdateUiState.Downloading -> state.release
        is AppUpdateUiState.ReadyToInstall -> state.release
        else -> null
    }

    val isPositiveAccent = state is AppUpdateUiState.ReadyToInstall || state is AppUpdateUiState.UpToDate
    val isErrorAccent = state is AppUpdateUiState.Error

    val heroStart = when {
        isErrorAccent -> vault.dangerContainer
        isPositiveAccent -> vault.verifiedContainer
        else -> cs.primaryContainer
    }
    val heroMid = when {
        isErrorAccent -> cs.errorContainer.copy(alpha = 0.65f)
        isPositiveAccent -> cs.secondaryContainer.copy(alpha = 0.75f)
        else -> cs.tertiaryContainer.copy(alpha = 0.85f)
    }
    val heroRingColor = when {
        isErrorAccent -> vault.onDangerContainer.copy(alpha = 0.08f)
        isPositiveAccent -> vault.onVerifiedContainer.copy(alpha = 0.08f)
        else -> cs.onPrimaryContainer.copy(alpha = 0.08f)
    }
    val badgeBg = when {
        isErrorAccent -> cs.error
        isPositiveAccent -> vault.verified
        else -> cs.primary
    }
    val badgeFg = when {
        isErrorAccent -> cs.onError
        isPositiveAccent -> vault.onVerified
        else -> cs.onPrimary
    }

    val eyebrowText = when (state) {
        is AppUpdateUiState.UpdateAvailable -> "NEW UPDATE AVAILABLE"
        is AppUpdateUiState.Downloading -> "DOWNLOADING UPDATE"
        is AppUpdateUiState.ReadyToInstall -> "READY TO INSTALL"
        is AppUpdateUiState.UpToDate -> "UP TO DATE"
        is AppUpdateUiState.Checking -> "CHECKING RELEASES"
        is AppUpdateUiState.Error -> "UPDATE CHECK FAILED"
        is AppUpdateUiState.Idle -> "APP UPDATES"
    }

    val headlineText = when (state) {
        is AppUpdateUiState.UpdateAvailable -> {
            val t = state.release.title.trim()
            if (t.isNotBlank() && !t.equals(state.release.tagName, ignoreCase = true)) t
            else "RevBackup v${state.release.versionName}"
        }
        is AppUpdateUiState.Downloading -> "Downloading v${state.release.versionName}"
        is AppUpdateUiState.ReadyToInstall -> "v${state.release.versionName} is ready"
        is AppUpdateUiState.UpToDate -> "You're on the latest"
        is AppUpdateUiState.Checking -> "Checking for updates"
        is AppUpdateUiState.Error -> "Couldn't check updates"
        is AppUpdateUiState.Idle -> "RevBackup Updates"
    }

    Dialog(
        onDismissRequest = {
            if (state !is AppUpdateUiState.Downloading) onDismiss()
        },
        properties = DialogProperties(
            usePlatformDefaultWidth = false,
            dismissOnBackPress = state !is AppUpdateUiState.Downloading,
            dismissOnClickOutside = state !is AppUpdateUiState.Downloading
        )
    ) {
        Surface(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp, vertical = 24.dp)
                .widthIn(max = 420.dp)
                .testTag("app_update_popup_dialog"),
            shape = RoundedCornerShape(if (isExpressive) 30.dp else 26.dp),
            color = cs.surfaceContainerHigh,
            tonalElevation = 8.dp,
            shadowElevation = 12.dp,
            border = BorderStroke(1.dp, cs.outlineVariant.copy(alpha = 0.55f))
        ) {
            Column(modifier = Modifier.fillMaxWidth()) {
                // Atmospheric gradient hero header with concentric rings
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(
                            Brush.linearGradient(
                                colors = listOf(heroStart, heroMid, cs.surfaceContainerHigh)
                            )
                        )
                        .drawBehind {
                            val center = Offset(size.width * 0.88f, size.height * 0.22f)
                            drawCircle(
                                color = heroRingColor,
                                radius = size.minDimension * 0.42f,
                                center = center,
                                style = Stroke(width = 1.5.dp.toPx())
                            )
                            drawCircle(
                                color = heroRingColor,
                                radius = size.minDimension * 0.72f,
                                center = center,
                                style = Stroke(width = 1.dp.toPx())
                            )
                        }
                        .padding(start = 22.dp, end = 12.dp, top = 16.dp, bottom = 18.dp)
                ) {
                    if (state !is AppUpdateUiState.Downloading) {
                        IconButton(
                            onClick = onDismiss,
                            modifier = Modifier
                                .align(Alignment.TopEnd)
                                .testTag("update_popup_close_button")
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Close,
                                contentDescription = "Dismiss update dialog",
                                tint = cs.onSurfaceVariant
                            )
                        }
                    }

                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(end = 32.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(14.dp)
                        ) {
                            Box(modifier = Modifier.scale(badgeScale)) {
                                M3ExpressiveShapeBadge(
                                    icon = when (state) {
                                        is AppUpdateUiState.UpdateAvailable -> Icons.Rounded.SystemUpdate
                                        is AppUpdateUiState.Downloading -> Icons.Rounded.Download
                                        is AppUpdateUiState.ReadyToInstall -> Icons.Rounded.DownloadDone
                                        is AppUpdateUiState.UpToDate -> Icons.Rounded.CheckCircle
                                        is AppUpdateUiState.Error -> Icons.Rounded.ErrorOutline
                                        else -> Icons.Rounded.Update
                                    },
                                    shapeKind = if (state is AppUpdateUiState.UpdateAvailable) {
                                        M3ShapeKind.SOFT_BURST
                                    } else {
                                        M3ShapeKind.COOKIE_9_SIDED
                                    },
                                    containerColor = badgeBg,
                                    iconTint = badgeFg,
                                    size = 58.dp,
                                    iconSize = 26.dp
                                )
                            }

                            Column(
                                modifier = Modifier.weight(1f),
                                verticalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                Surface(
                                    shape = CircleShape,
                                    color = cs.surface.copy(alpha = 0.72f)
                                ) {
                                    Row(
                                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(5.dp)
                                    ) {
                                        if (state is AppUpdateUiState.UpdateAvailable) {
                                            Icon(
                                                imageVector = Icons.Rounded.AutoAwesome,
                                                contentDescription = null,
                                                tint = cs.primary,
                                                modifier = Modifier.size(12.dp)
                                            )
                                        }
                                        Text(
                                            text = eyebrowText,
                                            style = MaterialTheme.typography.labelSmall.copy(
                                                letterSpacing = 0.8.sp,
                                                fontWeight = FontWeight.Bold
                                            ),
                                            color = when {
                                                isErrorAccent -> cs.error
                                                isPositiveAccent -> vault.verified
                                                else -> cs.primary
                                            }
                                        )
                                    }
                                }
                                Text(
                                    text = headlineText,
                                    style = if (isExpressive) {
                                        MaterialTheme.emphasizedTypography.headlineSmall
                                    } else {
                                        MaterialTheme.typography.headlineSmall.copy(fontWeight = FontWeight.Bold)
                                    },
                                    color = cs.onSurface,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }

                        // Version comparison & release metadata chips
                        if (release != null) {
                            val dateLabel = remember(release.publishedAt) {
                                formatReleaseDate(release.publishedAt)
                            }
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Surface(
                                    shape = RoundedCornerShape(10.dp),
                                    color = cs.surface.copy(alpha = 0.85f),
                                    border = BorderStroke(1.dp, cs.outlineVariant.copy(alpha = 0.45f))
                                ) {
                                    Row(
                                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                                    ) {
                                        Text(
                                            text = "v$currentVersion",
                                            style = MaterialTheme.typography.labelMedium,
                                            fontFamily = MonoFontFamily,
                                            color = cs.onSurfaceVariant
                                        )
                                        Icon(
                                            imageVector = Icons.AutoMirrored.Rounded.ArrowForward,
                                            contentDescription = null,
                                            tint = cs.primary,
                                            modifier = Modifier.size(14.dp)
                                        )
                                        Text(
                                            text = "v${release.versionName}",
                                            style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Bold),
                                            fontFamily = MonoFontFamily,
                                            color = cs.primary
                                        )
                                    }
                                }
                                if (release.apkSizeBytes > 0L) {
                                    StatusPill(
                                        text = RevFormatters.formatBytes(release.apkSizeBytes),
                                        color = cs.onSecondaryContainer,
                                        containerColor = cs.secondaryContainer.copy(alpha = 0.85f)
                                    )
                                }
                                if (dateLabel != null) {
                                    Text(
                                        text = dateLabel,
                                        style = MaterialTheme.typography.labelSmall,
                                        color = cs.onSurfaceVariant,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                            }
                        }
                    }
                }

                // Smoothly animated body for every update state
                AnimatedContent(
                    targetState = state,
                    transitionSpec = { fadeIn() togetherWith fadeOut() },
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 22.dp, vertical = 12.dp),
                    label = "update_popup_body"
                ) { s ->
                    Column(
                        modifier = Modifier.fillMaxWidth(),
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        when (s) {
                            is AppUpdateUiState.Idle -> {
                                Text(
                                    text = "Currently running RevBackup v$currentVersion. Check GitHub releases for the newest build.",
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = cs.onSurfaceVariant
                                )
                            }

                            is AppUpdateUiState.Checking -> {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(vertical = 10.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(14.dp)
                                ) {
                                    CircularProgressIndicator(
                                        modifier = Modifier.size(22.dp),
                                        strokeWidth = 2.5.dp
                                    )
                                    Text(
                                        text = "Checking for the latest RevBackup release...",
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = cs.onSurfaceVariant
                                    )
                                }
                            }

                            is AppUpdateUiState.UpToDate -> {
                                Surface(
                                    shape = RoundedCornerShape(18.dp),
                                    color = vault.verifiedContainer.copy(alpha = 0.55f),
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Text(
                                        text = "RevBackup v${s.currentVersion} is already the latest version.",
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = vault.onVerifiedContainer,
                                        modifier = Modifier.padding(14.dp)
                                    )
                                }
                            }

                            is AppUpdateUiState.UpdateAvailable -> {
                                val parsedLines = remember(s.release.releaseNotes) {
                                    parseReleaseNotesLines(s.release.releaseNotes)
                                }
                                if (parsedLines.isNotEmpty()) {
                                    Text(
                                        text = "What's new",
                                        style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold),
                                        color = cs.onSurface
                                    )
                                    Surface(
                                        shape = RoundedCornerShape(18.dp),
                                        color = cs.surfaceContainerLow,
                                        border = BorderStroke(1.dp, cs.outlineVariant.copy(alpha = 0.45f)),
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .heightIn(max = 220.dp)
                                    ) {
                                        LazyColumn(
                                            contentPadding = PaddingValues(14.dp),
                                            verticalArrangement = Arrangement.spacedBy(7.dp)
                                        ) {
                                            items(parsedLines) { line ->
                                                when (line) {
                                                    is FormattedReleaseLine.Heading -> {
                                                        Text(
                                                            text = line.text,
                                                            style = MaterialTheme.typography.labelLarge.copy(
                                                                fontWeight = FontWeight.Bold
                                                            ),
                                                            color = cs.onSurface,
                                                            modifier = Modifier.padding(top = 2.dp)
                                                        )
                                                    }
                                                    is FormattedReleaseLine.Bullet -> {
                                                        Row(
                                                            horizontalArrangement = Arrangement.spacedBy(9.dp),
                                                            verticalAlignment = Alignment.Top
                                                        ) {
                                                            Box(
                                                                modifier = Modifier
                                                                    .padding(top = 7.dp)
                                                                    .size(5.dp)
                                                                    .clip(CircleShape)
                                                                    .background(cs.primary)
                                                            )
                                                            Text(
                                                                text = line.text,
                                                                style = MaterialTheme.typography.bodySmall,
                                                                color = cs.onSurfaceVariant,
                                                                modifier = Modifier.weight(1f)
                                                            )
                                                        }
                                                    }
                                                    is FormattedReleaseLine.Body -> {
                                                        Text(
                                                            text = line.text,
                                                            style = MaterialTheme.typography.bodySmall,
                                                            color = cs.onSurfaceVariant
                                                        )
                                                    }
                                                }
                                            }
                                        }
                                    }
                                } else {
                                    Text(
                                        text = "A newer version of RevBackup is available with improvements and fixes.",
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = cs.onSurfaceVariant
                                    )
                                }

                                if (s.release.htmlUrl.isNotBlank()) {
                                    TextButton(
                                        onClick = {
                                            runCatching {
                                                context.startActivity(
                                                    Intent(Intent.ACTION_VIEW, Uri.parse(s.release.htmlUrl))
                                                )
                                            }
                                        },
                                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp),
                                        modifier = Modifier.heightIn(min = 48.dp)
                                    ) {
                                        Text(
                                            text = "View release on GitHub",
                                            style = MaterialTheme.typography.labelMedium
                                        )
                                        Spacer(Modifier.width(6.dp))
                                        Icon(
                                            imageVector = Icons.AutoMirrored.Rounded.OpenInNew,
                                            contentDescription = null,
                                            modifier = Modifier.size(15.dp)
                                        )
                                    }
                                }
                            }

                            is AppUpdateUiState.Downloading -> {
                                val rawProgress = s.progress
                                val animatedProgress by animateFloatAsState(
                                    targetValue = rawProgress ?: 0f,
                                    animationSpec = spring(stiffness = Spring.StiffnessMediumLow),
                                    label = "update_dl_progress"
                                )
                                Surface(
                                    shape = RoundedCornerShape(18.dp),
                                    color = cs.surfaceContainerLow,
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Column(
                                        modifier = Modifier.padding(16.dp),
                                        verticalArrangement = Arrangement.spacedBy(10.dp)
                                    ) {
                                        Row(
                                            modifier = Modifier.fillMaxWidth(),
                                            horizontalArrangement = Arrangement.SpaceBetween,
                                            verticalAlignment = Alignment.CenterVertically
                                        ) {
                                            Text(
                                                text = if (rawProgress != null) {
                                                    "${RevFormatters.formatBytes(s.downloadedBytes)} / ${RevFormatters.formatBytes(s.totalBytes)}"
                                                } else {
                                                    RevFormatters.formatBytes(s.downloadedBytes)
                                                },
                                                style = MaterialTheme.typography.labelMedium,
                                                fontFamily = MonoFontFamily,
                                                color = cs.onSurfaceVariant
                                            )
                                            if (rawProgress != null) {
                                                Text(
                                                    text = "${(rawProgress * 100f).toInt()}%",
                                                    style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold),
                                                    fontFamily = MonoFontFamily,
                                                    color = cs.primary
                                                )
                                            }
                                        }
                                        if (rawProgress != null) {
                                            LinearProgressIndicator(
                                                progress = { animatedProgress },
                                                modifier = Modifier
                                                    .fillMaxWidth()
                                                    .height(10.dp)
                                                    .clip(CircleShape),
                                                strokeCap = StrokeCap.Round
                                            )
                                        } else {
                                            LinearProgressIndicator(
                                                modifier = Modifier
                                                    .fillMaxWidth()
                                                    .height(10.dp)
                                                    .clip(CircleShape),
                                                strokeCap = StrokeCap.Round
                                            )
                                        }
                                        Text(
                                            text = "Verifying package before installation...",
                                            style = MaterialTheme.typography.bodySmall,
                                            color = cs.onSurfaceVariant
                                        )
                                    }
                                }
                            }

                            is AppUpdateUiState.ReadyToInstall -> {
                                Surface(
                                    shape = RoundedCornerShape(18.dp),
                                    color = vault.verifiedContainer.copy(alpha = 0.65f),
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Text(
                                        text = "RevBackup v${s.release.versionName} is downloaded and verified. Tap Install now to update.",
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = vault.onVerifiedContainer,
                                        modifier = Modifier.padding(14.dp)
                                    )
                                }
                            }

                            is AppUpdateUiState.Error -> {
                                Surface(
                                    shape = RoundedCornerShape(18.dp),
                                    color = vault.dangerContainer.copy(alpha = 0.5f),
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Text(
                                        text = s.message,
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = vault.onDangerContainer,
                                        modifier = Modifier.padding(14.dp)
                                    )
                                }
                            }
                        }
                    }
                }

                // Bottom action buttons (all >= 48.dp touch targets)
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = 22.dp, end = 22.dp, top = 6.dp, bottom = 20.dp),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    when (state) {
                        is AppUpdateUiState.UpdateAvailable -> {
                            FilledTonalButton(
                                onClick = onDismiss,
                                shape = RoundedCornerShape(16.dp),
                                modifier = Modifier
                                    .weight(0.85f)
                                    .heightIn(min = 50.dp)
                                    .testTag("update_popup_later_button")
                            ) {
                                Text("Later")
                            }
                            if (state.release.apkDownloadUrl != null) {
                                Button(
                                    onClick = { onDownload(state.release) },
                                    shape = RoundedCornerShape(16.dp),
                                    modifier = Modifier
                                        .weight(1.35f)
                                        .heightIn(min = 50.dp)
                                        .testTag("update_popup_download_button")
                                ) {
                                    Icon(
                                        imageVector = Icons.Rounded.Download,
                                        contentDescription = null,
                                        modifier = Modifier.size(18.dp)
                                    )
                                    Spacer(Modifier.width(8.dp))
                                    Text("Update now")
                                }
                            } else {
                                Button(
                                    onClick = {
                                        runCatching {
                                            context.startActivity(
                                                Intent(Intent.ACTION_VIEW, Uri.parse(state.release.htmlUrl))
                                            )
                                        }
                                        onDismiss()
                                    },
                                    shape = RoundedCornerShape(16.dp),
                                    modifier = Modifier
                                        .weight(1.35f)
                                        .heightIn(min = 50.dp)
                                        .testTag("update_popup_open_release_button")
                                ) {
                                    Text("Open release")
                                }
                            }
                        }

                        is AppUpdateUiState.Downloading -> {
                            FilledTonalButton(
                                onClick = onCancelDownload,
                                shape = RoundedCornerShape(16.dp),
                                modifier = Modifier
                                    .weight(1f)
                                    .heightIn(min = 50.dp)
                                    .testTag("update_popup_cancel_button")
                            ) {
                                Text("Cancel")
                            }
                            Button(
                                onClick = onDismiss,
                                shape = RoundedCornerShape(16.dp),
                                colors = ButtonDefaults.filledTonalButtonColors(),
                                modifier = Modifier
                                    .weight(1f)
                                    .heightIn(min = 50.dp)
                                    .testTag("update_popup_hide_button")
                            ) {
                                Text("Hide")
                            }
                        }

                        is AppUpdateUiState.ReadyToInstall -> {
                            FilledTonalButton(
                                onClick = onDismiss,
                                shape = RoundedCornerShape(16.dp),
                                modifier = Modifier
                                    .weight(0.85f)
                                    .heightIn(min = 50.dp)
                                    .testTag("update_popup_later_button")
                            ) {
                                Text("Later")
                            }
                            Button(
                                onClick = { onInstall(state.apkFile) },
                                shape = RoundedCornerShape(16.dp),
                                modifier = Modifier
                                    .weight(1.35f)
                                    .heightIn(min = 50.dp)
                                    .testTag("update_popup_install_button")
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.InstallMobile,
                                    contentDescription = null,
                                    modifier = Modifier.size(18.dp)
                                )
                                Spacer(Modifier.width(8.dp))
                                Text("Install now")
                            }
                        }

                        is AppUpdateUiState.Error -> {
                            FilledTonalButton(
                                onClick = onDismiss,
                                shape = RoundedCornerShape(16.dp),
                                modifier = Modifier
                                    .weight(1f)
                                    .heightIn(min = 50.dp)
                            ) {
                                Text("Close")
                            }
                            Button(
                                onClick = onCheck,
                                shape = RoundedCornerShape(16.dp),
                                modifier = Modifier
                                    .weight(1.2f)
                                    .heightIn(min = 50.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.Refresh,
                                    contentDescription = null,
                                    modifier = Modifier.size(18.dp)
                                )
                                Spacer(Modifier.width(6.dp))
                                Text("Retry")
                            }
                        }

                        is AppUpdateUiState.Idle -> {
                            FilledTonalButton(
                                onClick = onDismiss,
                                shape = RoundedCornerShape(16.dp),
                                modifier = Modifier
                                    .weight(1f)
                                    .heightIn(min = 50.dp)
                            ) {
                                Text("Close")
                            }
                            Button(
                                onClick = onCheck,
                                shape = RoundedCornerShape(16.dp),
                                modifier = Modifier
                                    .weight(1.2f)
                                    .heightIn(min = 50.dp)
                            ) {
                                Text("Check now")
                            }
                        }

                        is AppUpdateUiState.Checking -> {
                            FilledTonalButton(
                                onClick = onDismiss,
                                shape = RoundedCornerShape(16.dp),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .heightIn(min = 50.dp)
                            ) {
                                Text("Hide")
                            }
                        }

                        is AppUpdateUiState.UpToDate -> {
                            Button(
                                onClick = onDismiss,
                                shape = RoundedCornerShape(16.dp),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .heightIn(min = 50.dp)
                            ) {
                                Text("Done")
                            }
                        }
                    }
                }
            }
        }
    }
}
