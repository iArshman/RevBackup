package com.revbackup.app.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.material3.NavigationBar
import androidx.compose.animation.core.animateDpAsState
import com.revbackup.app.ui.theme.LocalDynamicColor
import com.revbackup.app.ui.theme.LocalIsM3Expressive
import com.revbackup.app.ui.theme.LocalRevMotionScheme
import com.revbackup.app.ui.theme.LocalThemeStyle
import com.revbackup.app.ui.theme.RevMotion
import com.revbackup.app.ui.theme.emphasizedTypography
import com.revbackup.app.ui.theme.pressBounce
import com.revbackup.app.ui.theme.rememberPressMorphShape
import com.revbackup.app.ui.theme.rememberRevHaptics
import com.revbackup.app.ui.theme.tabular
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.PlatformTextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.revbackup.app.ui.theme.LocalVaultColors
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import kotlin.math.sin

data class FloatingNavTab(
    val index: Int,
    val label: String,
    val selectedIcon: ImageVector,
    val unselectedIcon: ImageVector,
    val tag: String
)

/**
 * Formats ISO-8601 / compact engine timestamps (e.g. "2026-12-09T23:10:00Z" or "20261209_231000")
 * into calm, everyday strings ("Just now", "2h ago", "Today, 11:10 PM", "Dec 9 · 11:10 PM").
 */
fun formatFriendlyTimestamp(raw: String?): String {
    if (raw.isNullOrBlank()) return ""
    val trimmed = raw.trim()
    val millis = parseTimestampMillis(trimmed) ?: return trimmed.replace('T', ' ').removeSuffix("Z")
    val now = System.currentTimeMillis()
    val diff = now - millis
    if (diff in 0 until 60_000L) return "Just now"
    if (diff in 60_000L until 3_600_000L) {
        val m = diff / 60_000L
        return if (m == 1L) "1 minute ago" else "$m minutes ago"
    }
    val dayFmt = SimpleDateFormat("yyyyMMdd", Locale.getDefault())
    val sameDay = dayFmt.format(Date(now)) == dayFmt.format(Date(millis))
    if (diff in 3_600_000L until 86_400_000L && sameDay) {
        val h = diff / 3_600_000L
        return if (h == 1L) "1 hour ago" else "$h hours ago"
    }
    if (diff >= 0L) {
        val cal = java.util.Calendar.getInstance()
        val startOfToday = cal.apply {
            timeInMillis = now
            set(java.util.Calendar.HOUR_OF_DAY, 0); set(java.util.Calendar.MINUTE, 0)
            set(java.util.Calendar.SECOND, 0); set(java.util.Calendar.MILLISECOND, 0)
        }.timeInMillis
        val daysAgo = ((startOfToday - millis + 86_399_999L) / 86_400_000L).coerceAtLeast(1L)
        if (millis < startOfToday) {
            if (daysAgo == 1L) return "Yesterday"
            if (daysAgo < 30L) return "$daysAgo days ago"
        }
    }
    val outFmt = SimpleDateFormat("MMM d, yyyy", Locale.getDefault())
    return outFmt.format(Date(millis))
}

private fun parseTimestampMillis(raw: String): Long? {
    val patterns = listOf(
        "yyyy-MM-dd'T'HH:mm:ss'Z'" to true,
        "yyyy-MM-dd'T'HH:mm:ss.SSS'Z'" to true,
        "yyyy-MM-dd'T'HH:mm:ss" to false,
        "yyyy-MM-dd HH:mm:ss" to false,
        "yyyyMMdd_HHmmss" to false,
        "yyyyMMdd-HHmmss" to false,
        "yyyy-MM-dd" to false
    )
    for ((pattern, isUtc) in patterns) {
        val fmt = SimpleDateFormat(pattern, Locale.US).apply {
            isLenient = false
            if (isUtc) timeZone = TimeZone.getTimeZone("UTC")
        }
        val parsed = runCatching { fmt.parse(raw)?.time }.getOrNull()
        if (parsed != null) return parsed
    }
    return raw.toLongOrNull()?.let { if (it < 10_000_000_000L) it * 1000L else it }
}

/**
 * Material 3 Expressive Wavy Linear Progress Indicator.
 * Draws an animated sine-wave stroke for the completed progress fraction and a flat rounded track after it.
 */
@Composable
fun WavyProgressBar(
    progress: Float,
    modifier: Modifier = Modifier,
    waveColor: Color = MaterialTheme.colorScheme.primary,
    trackColor: Color = MaterialTheme.colorScheme.surfaceContainerHighest,
    animated: Boolean = true,
    strokeWidth: Dp = 4.dp,
    waveAmplitude: Dp = 3.dp
) {
    M3ExpressiveWavyLinearProgress(
        progress = progress,
        modifier = modifier,
        color = waveColor,
        trackColor = trackColor,
        strokeWidth = strokeWidth,
        amplitude = waveAmplitude,
        wavelength = 40.dp,
        showStopIndicator = LocalIsM3Expressive.current,
        animated = animated
    )
}

/**
 * Full-width docked bottom navigation bar:
 * - Emerald theme: 69dp docked bar
 * - M3 Expressive themes: Official May 2025 64dp shorter flexible navigation bar with fastSpatial pill overshoot & emphasized active label
 */
@Composable
fun FullWidthBottomNavBar(
    tabs: List<FloatingNavTab>,
    selectedIndex: Int,
    onSelect: (Int) -> Unit,
    modifier: Modifier = Modifier
) {
    if (LocalIsM3Expressive.current) {
        M3ExpressiveShortNavigationBar(
            tabs = tabs,
            selectedIndex = selectedIndex,
            onSelect = onSelect,
            modifier = modifier
        )
        return
    }
    val haptics = rememberRevHaptics()
    val cs = MaterialTheme.colorScheme
    val vault = LocalVaultColors.current
    val isEmerald = LocalThemeStyle.current.usesEmeraldDesign && !LocalDynamicColor.current
    val barColor = when {
        isEmerald && vault.navBarContainer != Color.Unspecified -> vault.navBarContainer
        else -> cs.surfaceContainer
    }

    Surface(
        modifier = modifier.fillMaxWidth(),
        color = barColor,
        contentColor = cs.onSurface,
        tonalElevation = 0.dp
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            if (!isEmerald) {
                HorizontalDivider(
                    thickness = 0.5.dp,
                    color = cs.outlineVariant.copy(alpha = 0.4f)
                )
            }
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .windowInsetsPadding(NavigationBarDefaults.windowInsets)
                    .height(69.dp),
                horizontalArrangement = Arrangement.SpaceEvenly,
                verticalAlignment = Alignment.CenterVertically
            ) {
                tabs.forEach { tab ->
                    val selected = selectedIndex == tab.index
                    val pillWidth by animateDpAsState(
                        targetValue = if (selected) 64.dp else 36.dp,
                        animationSpec = spring(
                            dampingRatio = Spring.DampingRatioNoBouncy,
                            stiffness = Spring.StiffnessMediumLow
                        ),
                        label = "nav_pill_w"
                    )
                    val pillColor by animateColorAsState(
                        targetValue = if (selected) cs.secondaryContainer else Color.Transparent,
                        animationSpec = tween(durationMillis = 180),
                        label = "nav_pill_c"
                    )
                    val iconTint = if (selected) cs.onSecondaryContainer else cs.onSurfaceVariant
                    val labelColor = if (selected) {
                        if (isEmerald) cs.onSecondaryContainer else cs.onSurface
                    } else {
                        cs.onSurfaceVariant
                    }
                    val tabInteraction = remember { MutableInteractionSource() }

                    Column(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxHeight()
                            .clickable(
                                interactionSource = tabInteraction,
                                indication = LocalIndication.current,
                                onClick = {
                                    if (!selected) haptics.tick()
                                    onSelect(tab.index)
                                }
                            )
                            .semantics {
                                role = Role.Tab
                                this.selected = selected
                            }
                            .padding(top = 7.dp, bottom = 8.dp)
                            .testTag(tab.tag),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.Top
                    ) {
                        Box(
                            modifier = Modifier
                                .size(width = 64.dp, height = 31.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(width = pillWidth, height = 31.dp)
                                    .clip(CircleShape)
                                    .background(pillColor)
                            )
                            Icon(
                                imageVector = if (selected) tab.selectedIcon else tab.unselectedIcon,
                                contentDescription = tab.label,
                                tint = iconTint,
                                modifier = Modifier.size(24.dp)
                            )
                        }
                        Spacer(Modifier.height(5.dp))
                        Text(
                            text = tab.label,
                            style = MaterialTheme.typography.labelMedium.copy(
                                fontSize = 13.sp,
                                lineHeight = 16.sp,
                                letterSpacing = 0.05.sp,
                                fontWeight = if (selected) FontWeight.Medium else FontWeight.Normal,
                                platformStyle = PlatformTextStyle(includeFontPadding = false)
                            ),
                            color = labelColor,
                            maxLines = 1,
                            softWrap = false,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }
        }
    }
}

@Composable
fun ExpressiveCheckCircle(
    checked: Boolean,
    modifier: Modifier = Modifier,
    size: Dp = 24.dp,
    onToggle: (() -> Unit)? = null
) {
    val haptics = rememberRevHaptics()
    val isExpressive = LocalIsM3Expressive.current
    val scheme = LocalRevMotionScheme.current
    val bg by animateColorAsState(
        targetValue = if (checked) MaterialTheme.colorScheme.primary else Color.Transparent,
        animationSpec = scheme.fastEffects(),
        label = "check_bg"
    )
    val borderColor by animateColorAsState(
        targetValue = if (checked) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline.copy(alpha = 0.65f),
        animationSpec = scheme.fastEffects(),
        label = "check_border"
    )
    val circleScale by animateFloatAsState(
        targetValue = if (checked) 1.06f else 1f,
        animationSpec = scheme.fastSpatial(),
        label = "check_scale"
    )
    val checkCorner by animateDpAsState(
        targetValue = if (isExpressive && checked) 8.dp else size / 2,
        animationSpec = scheme.fastSpatial(),
        label = "check_shape_morph"
    )
    val checkShape = RoundedCornerShape(checkCorner)
    val outerModifier = if (onToggle != null) {
        modifier
            .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
            .clip(CircleShape)
            .clickable {
                haptics.tick()
                onToggle()
            }
    } else {
        modifier
    }
    Box(
        modifier = outerModifier,
        contentAlignment = Alignment.Center
    ) {
        Box(
            modifier = Modifier
                .size(size)
                .scale(circleScale)
                .clip(checkShape)
                .background(bg)
                .border(1.8.dp, borderColor, checkShape),
            contentAlignment = Alignment.Center
        ) {
            AnimatedVisibility(
                visible = checked,
                enter = scaleIn(
                    initialScale = 0.4f,
                    animationSpec = scheme.fastSpatial()
                ) + fadeIn(scheme.fastEffects()),
                exit = scaleOut(targetScale = 0.5f, animationSpec = scheme.fastSpatial()) + fadeOut(scheme.fastEffects())
            ) {
                Icon(
                    imageVector = Icons.Rounded.Check,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onPrimary,
                    modifier = Modifier.size(15.dp)
                )
            }
        }
    }
}

@Composable
fun VaultCard(
    modifier: Modifier = Modifier,
    containerColor: Color = MaterialTheme.colorScheme.surfaceContainer,
    borderColor: Color? = null,
    shape: RoundedCornerShape? = null,
    onClick: (() -> Unit)? = null,
    contentPadding: PaddingValues = PaddingValues(18.dp),
    content: @Composable ColumnScope.() -> Unit
) {
    val isExpressive = LocalIsM3Expressive.current
    val resolvedShape = shape ?: RoundedCornerShape(if (isExpressive) 28.dp else 24.dp)
    val border = borderColor?.let { BorderStroke(1.dp, it) }
    if (onClick != null) {
        val haptics = rememberRevHaptics()
        val source = remember { MutableInteractionSource() }
        val cardShape = if (isExpressive && shape == null) {
            rememberPressMorphShape(source, restRadius = 28.dp, pressedRadius = 18.dp)
        } else {
            resolvedShape
        }
        Surface(
            onClick = {
                haptics.click()
                onClick()
            },
            interactionSource = source,
            modifier = modifier.pressScale(source).fillMaxWidth(),
            shape = cardShape,
            color = containerColor,
            border = border
        ) {
            Column(modifier = Modifier.padding(contentPadding), content = content)
        }
    } else {
        Surface(
            modifier = modifier.fillMaxWidth(),
            shape = resolvedShape,
            color = containerColor,
            border = border
        ) {
            Column(modifier = Modifier.padding(contentPadding), content = content)
        }
    }
}

@Composable
fun GroupedListCard(
    modifier: Modifier = Modifier,
    containerColor: Color = MaterialTheme.colorScheme.surfaceContainer,
    shape: RoundedCornerShape = RoundedCornerShape(20.dp),
    content: @Composable ColumnScope.() -> Unit
) {
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = shape,
        color = containerColor
    ) {
        Column(content = content)
    }
}

@Composable
fun GroupedListRow(
    title: String,
    subtitle: String? = null,
    icon: ImageVector? = null,
    iconTint: Color = MaterialTheme.colorScheme.primary,
    trailing: (@Composable () -> Unit)? = null,
    onClick: (() -> Unit)? = null
) {
    val haptics = rememberRevHaptics()
    val source = remember { MutableInteractionSource() }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .defaultMinSize(minHeight = 60.dp)
            .then(
                if (onClick != null) {
                    Modifier
                        .pressBounce(source, 0.98f)
                        .clickable(
                            interactionSource = source,
                            indication = LocalIndication.current,
                            onClick = {
                                haptics.click()
                                onClick()
                            }
                        )
                } else Modifier
            )
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        if (icon != null) {
            Box(
                modifier = Modifier
                    .size(38.dp)
                    .clip(RoundedCornerShape(11.dp))
                    .background(iconTint.copy(alpha = 0.13f).compositeOver(MaterialTheme.colorScheme.surfaceContainer)),
                contentAlignment = Alignment.Center
            ) {
                Icon(icon, contentDescription = null, tint = iconTint, modifier = Modifier.size(20.dp))
            }
        }
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
            if (!subtitle.isNullOrBlank()) {
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 3,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
        trailing?.invoke()
    }
}

@Composable
fun SubtleRowDivider(startIndent: Dp = 68.dp) {
    HorizontalDivider(
        modifier = Modifier.padding(start = startIndent),
        thickness = 0.5.dp,
        color = MaterialTheme.colorScheme.outlineVariant
    )
}

@Composable
fun CircularIconButton(
    icon: ImageVector,
    contentDescription: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    containerColor: Color = Color.Transparent,
    iconTint: Color = MaterialTheme.colorScheme.onSurface,
    contentColor: Color = iconTint,
    size: Dp = 40.dp
) {
    val isExpressive = LocalIsM3Expressive.current
    val isTinted = containerColor != Color.Transparent
    if (isTinted) {
        val source = remember { MutableInteractionSource() }
        val haptics = rememberRevHaptics()
        val shape = if (isExpressive) {
            rememberPressMorphShape(source, restRadius = size / 2, pressedRadius = 10.dp)
        } else {
            CircleShape
        }
        Surface(
            onClick = {
                haptics.click()
                onClick()
            },
            interactionSource = source,
            shape = shape,
            color = containerColor,
            modifier = modifier
                .minimumInteractiveComponentSize()
                .size(size)
                .then(if (isExpressive) Modifier.pressBounce(source, 0.92f) else Modifier)
        ) {
            Box(contentAlignment = Alignment.Center) {
                Icon(
                    icon,
                    contentDescription = contentDescription,
                    tint = contentColor,
                    modifier = Modifier.size((size.value * 0.5f).dp)
                )
            }
        }
    } else {
        IconButton(
            onClick = onClick,
            modifier = modifier.minimumInteractiveComponentSize()
        ) {
            Icon(icon, contentDescription = contentDescription, tint = contentColor, modifier = Modifier.size(22.dp))
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SubScreenTopBar(
    title: String,
    subtitle: String? = null,
    onBack: () -> Unit,
    actions: @Composable RowScope.() -> Unit = {}
) {
    val cs = MaterialTheme.colorScheme
    val isExpressive = LocalIsM3Expressive.current
    val haptics = rememberRevHaptics()
    val backSource = remember { MutableInteractionSource() }
    TopAppBar(
        title = {
            Column(verticalArrangement = Arrangement.spacedBy(1.dp)) {
                Text(
                    text = title,
                    style = if (isExpressive) {
                        MaterialTheme.emphasizedTypography.titleLarge
                    } else {
                        MaterialTheme.typography.titleLarge.copy(
                            fontSize = 18.sp,
                            lineHeight = 22.sp,
                            fontWeight = FontWeight.Medium
                        )
                    },
                    color = cs.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                if (!subtitle.isNullOrBlank()) {
                    Text(
                        text = subtitle,
                        style = if (isExpressive) {
                            MaterialTheme.typography.bodySmall
                        } else {
                            MaterialTheme.typography.bodySmall.copy(
                                fontSize = 13.sp,
                                lineHeight = 16.sp
                            )
                        },
                        color = cs.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        },
        navigationIcon = {
            Box(
                modifier = Modifier
                    .padding(start = 8.dp, end = 4.dp)
                    .minimumInteractiveComponentSize(),
                contentAlignment = Alignment.Center
            ) {
                Surface(
                    onClick = {
                        haptics.click()
                        onBack()
                    },
                    interactionSource = backSource,
                    shape = if (isExpressive) {
                        rememberPressMorphShape(backSource, restRadius = 20.dp, pressedRadius = 10.dp)
                    } else {
                        CircleShape
                    },
                    color = cs.surfaceContainerHigh,
                    modifier = Modifier
                        .size(40.dp)
                        .then(if (isExpressive) Modifier.pressBounce(backSource, 0.92f) else Modifier)
                        .testTag("subscreen_back_button")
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
            }
        },
        actions = actions,
        colors = TopAppBarDefaults.topAppBarColors(
            containerColor = if (isExpressive) cs.surface else cs.background
        )
    )
}

