package com.revbackup.app.ui.components

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBarDefaults
import androidx.compose.material3.SnackbarData
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.PlatformTextStyle
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.graphics.shapes.Morph
import androidx.graphics.shapes.pill
import androidx.graphics.shapes.star
import com.revbackup.app.ui.theme.LocalRevMotionScheme
import com.revbackup.app.ui.theme.LocalVaultColors
import com.revbackup.app.ui.theme.RevMotion
import com.revbackup.app.ui.theme.emphasizedTypography
import com.revbackup.app.ui.theme.pressBounce
import com.revbackup.app.ui.theme.rememberPressMorphShape
import com.revbackup.app.ui.theme.rememberRevHaptics

// ============================================================================
// 4. M3 Expressive Buttons (CornerFull -> CornerSmall/Medium press morph)
//    ButtonSmall = 40dp, ButtonMedium = 56dp, emphasized labelLarge
// ============================================================================

enum class M3ButtonStyle {
    FILLED,
    TONAL,
    OUTLINED,
    DESTRUCTIVE
}

typealias M3ExpressiveButtonStyle = M3ButtonStyle
typealias M3ExpressiveButtonSize = M3ButtonSize

enum class M3ButtonSize(val height: Dp, val horizontalPadding: Dp, val iconSize: Dp, val pressedRadius: Dp) {
    SMALL(40.dp, 16.dp, 20.dp, 8.dp),
    DEFAULT(48.dp, 20.dp, 20.dp, 10.dp),
    MEDIUM(56.dp, 24.dp, 24.dp, 12.dp)
}

@Composable
fun M3ExpressiveButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    icon: ImageVector? = null,
    enabled: Boolean = true,
    size: M3ButtonSize = M3ButtonSize.DEFAULT,
    style: M3ButtonStyle? = null,
    containerColor: Color = MaterialTheme.colorScheme.primary,
    contentColor: Color = MaterialTheme.colorScheme.onPrimary,
    border: BorderStroke? = null
) {
    val cs = MaterialTheme.colorScheme
    val resolvedContainer = when (style) {
        M3ButtonStyle.FILLED -> cs.primary
        M3ButtonStyle.TONAL -> cs.secondaryContainer
        M3ButtonStyle.OUTLINED -> Color.Transparent
        M3ButtonStyle.DESTRUCTIVE -> cs.error
        null -> containerColor
    }
    val resolvedContent = when (style) {
        M3ButtonStyle.FILLED -> cs.onPrimary
        M3ButtonStyle.TONAL -> cs.onSecondaryContainer
        M3ButtonStyle.OUTLINED -> cs.primary
        M3ButtonStyle.DESTRUCTIVE -> cs.onError
        null -> contentColor
    }
    val resolvedBorder = when {
        border != null -> border
        style == M3ButtonStyle.OUTLINED -> BorderStroke(1.dp, cs.outline)
        else -> null
    }
    val haptics = rememberRevHaptics()
    val scheme = LocalRevMotionScheme.current
    val interaction = remember { MutableInteractionSource() }
    val bg by animateColorAsState(
        targetValue = if (enabled) resolvedContainer else cs.onSurface.copy(alpha = 0.10f),
        animationSpec = scheme.fastEffects(),
        label = "m3_btn_bg"
    )
    val fg by animateColorAsState(
        targetValue = if (enabled) resolvedContent else cs.onSurface.copy(alpha = 0.38f),
        animationSpec = scheme.fastEffects(),
        label = "m3_btn_fg"
    )
    val shape = rememberPressMorphShape(
        source = interaction,
        restRadius = size.height / 2,
        pressedRadius = size.pressedRadius
    )
    Surface(
        onClick = {
            haptics.click()
            onClick()
        },
        enabled = enabled,
        interactionSource = interaction,
        shape = shape,
        color = bg,
        contentColor = fg,
        border = resolvedBorder,
        modifier = modifier
            .minimumInteractiveComponentSize()
            .height(size.height)
            .pressBounce(interaction, 0.965f)
    ) {
        Row(
            modifier = Modifier.padding(horizontal = size.horizontalPadding),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally)
        ) {
            if (icon != null) {
                Icon(icon, contentDescription = null, modifier = Modifier.size(size.iconSize))
            }
            Text(
                text = text,
                style = MaterialTheme.emphasizedTypography.labelLarge,
                maxLines = 1,
                softWrap = false,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

// ============================================================================
// 5. M3 Expressive Split Button (May 2025 official spec)
//    Leading primary action + 2dp inner gap + trailing chevron rotating 180°
// ============================================================================

@Composable
fun M3ExpressiveSplitButton(
    primaryText: String,
    primaryIcon: ImageVector?,
    onPrimaryClick: () -> Unit,
    onTrailingClick: () -> Unit,
    modifier: Modifier = Modifier,
    expanded: Boolean = false,
    trailingIcon: ImageVector = Icons.Rounded.KeyboardArrowDown,
    trailingContentDescription: String = "More options",
    containerColor: Color = MaterialTheme.colorScheme.primary,
    contentColor: Color = MaterialTheme.colorScheme.onPrimary,
    height: Dp = 48.dp,
    primaryTag: String = "",
    trailingTag: String = ""
) {
    val haptics = rememberRevHaptics()
    val scheme = LocalRevMotionScheme.current
    val leadSource = remember { MutableInteractionSource() }
    val trailSource = remember { MutableInteractionSource() }
    val leadPressed by leadSource.collectIsPressedAsState()
    val trailPressed by trailSource.collectIsPressedAsState()

    val innerRadiusLead by animateDpAsState(if (leadPressed) 12.dp else 4.dp, scheme.fastSpatial(), label = "split_lead_r")
    val innerRadiusTrail by animateDpAsState(if (trailPressed || expanded) height / 2 else 4.dp, scheme.fastSpatial(), label = "split_trail_r")
    val chevronRot by animateFloatAsState(if (expanded) 180f else 0f, scheme.fastSpatial(), label = "split_chev_rot")

    Row(
        modifier = modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(2.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Surface(
            onClick = {
                haptics.click()
                onPrimaryClick()
            },
            interactionSource = leadSource,
            shape = RoundedCornerShape(
                topStart = height / 2,
                bottomStart = height / 2,
                topEnd = innerRadiusLead,
                bottomEnd = innerRadiusLead
            ),
            color = containerColor,
            contentColor = contentColor,
            modifier = Modifier
                .weight(1f)
                .height(height)
                .pressBounce(leadSource, 0.97f)
                .then(if (primaryTag.isNotBlank()) Modifier.testTag(primaryTag) else Modifier)
        ) {
            Row(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(horizontal = 18.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally)
            ) {
                if (primaryIcon != null) {
                    Icon(primaryIcon, contentDescription = null, modifier = Modifier.size(20.dp))
                }
                Text(
                    text = primaryText,
                    style = MaterialTheme.emphasizedTypography.labelLarge,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
        Surface(
            onClick = {
                haptics.tick()
                onTrailingClick()
            },
            interactionSource = trailSource,
            shape = RoundedCornerShape(
                topStart = innerRadiusTrail,
                bottomStart = innerRadiusTrail,
                topEnd = height / 2,
                bottomEnd = height / 2
            ),
            color = containerColor,
            contentColor = contentColor,
            modifier = Modifier
                .minimumInteractiveComponentSize()
                .size(width = 50.dp, height = height)
                .pressBounce(trailSource, 0.94f)
                .then(if (trailingTag.isNotBlank()) Modifier.testTag(trailingTag) else Modifier)
        ) {
            Box(contentAlignment = Alignment.Center) {
                Icon(
                    imageVector = trailingIcon,
                    contentDescription = trailingContentDescription,
                    modifier = Modifier
                        .size(22.dp)
                        .rotate(chevronRot)
                )
            }
        }
    }
}

// ============================================================================
// 6. M3 Expressive Connected Button Group (May 2025 — replaces segmented buttons)
//    2dp BetweenSpace, CornerFull outer corners, 8dp inner unselected corners,
//    Selected segment morphs to full 50% pill via fastSpatial spring!
// ============================================================================

data class M3ConnectedOption(
    val id: String,
    val label: String,
    val icon: ImageVector? = null,
    val tag: String = ""
)

@Composable
fun M3ExpressiveConnectedButtonGroup(
    options: List<M3ConnectedOption>,
    selectedId: String,
    onSelect: (String) -> Unit,
    modifier: Modifier = Modifier,
    height: Dp = 44.dp
) {
    val cs = MaterialTheme.colorScheme
    val haptics = rememberRevHaptics()
    val scheme = LocalRevMotionScheme.current

    Row(
        modifier = modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(2.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        options.forEachIndexed { idx, opt ->
            val isSelected = opt.id == selectedId
            val source = remember { MutableInteractionSource() }
            val pressed by source.collectIsPressedAsState()
            val fullR = height / 2
            val isFirst = idx == 0
            val isLast = idx == options.lastIndex

            val startR by animateDpAsState(
                targetValue = when {
                    isFirst -> fullR
                    isSelected -> fullR
                    pressed -> 12.dp
                    else -> 8.dp
                },
                animationSpec = scheme.fastSpatial(),
                label = "cbg_start_$idx"
            )
            val endR by animateDpAsState(
                targetValue = when {
                    isLast -> fullR
                    isSelected -> fullR
                    pressed -> 12.dp
                    else -> 8.dp
                },
                animationSpec = scheme.fastSpatial(),
                label = "cbg_end_$idx"
            )
            val bg by animateColorAsState(
                targetValue = if (isSelected) cs.primaryContainer else cs.surfaceContainerHigh,
                animationSpec = scheme.fastEffects(),
                label = "cbg_bg_$idx"
            )
            val fg by animateColorAsState(
                targetValue = if (isSelected) cs.onPrimaryContainer else cs.onSurfaceVariant,
                animationSpec = scheme.fastEffects(),
                label = "cbg_fg_$idx"
            )

            Surface(
                onClick = {
                    if (!isSelected) haptics.tick()
                    onSelect(opt.id)
                },
                interactionSource = source,
                shape = RoundedCornerShape(
                    topStart = startR,
                    bottomStart = startR,
                    topEnd = endR,
                    bottomEnd = endR
                ),
                color = bg,
                contentColor = fg,
                modifier = Modifier
                    .weight(if (isSelected) 1.12f else 1f)
                    .minimumInteractiveComponentSize()
                    .height(height)
                    .pressBounce(source, 0.96f)
                    .then(if (opt.tag.isNotBlank()) Modifier.testTag(opt.tag) else Modifier)
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(horizontal = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterHorizontally)
                ) {
                    val iconVec = if (isSelected) Icons.Rounded.Check else opt.icon
                    if (iconVec != null) {
                        Icon(iconVec, contentDescription = null, modifier = Modifier.size(17.dp))
                    }
                    Text(
                        text = opt.label,
                        style = if (isSelected) MaterialTheme.emphasizedTypography.labelLarge else MaterialTheme.typography.labelLarge,
                        maxLines = 1,
                        softWrap = false,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }
    }
}

// ============================================================================
// 7. M3 Expressive Floating Toolbar (May 2025 official spec)
//    64dp height, CornerFull pill, Level 3 elevation (6dp), 16dp margins, 4dp slot gap
// ============================================================================

@Composable
fun M3ExpressiveFloatingToolbar(
    modifier: Modifier = Modifier,
    vibrant: Boolean = false,
    containerColor: Color? = null,
    content: @Composable RowScope.() -> Unit
) {
    val cs = MaterialTheme.colorScheme
    val container = containerColor ?: if (vibrant) cs.primaryContainer else cs.surfaceContainerHigh
    val contentCol = if (vibrant) cs.onPrimaryContainer else cs.onSurface
    Surface(
        shape = CircleShape,
        color = container,
        contentColor = contentCol,
        shadowElevation = 6.dp,
        tonalElevation = 3.dp,
        modifier = modifier
            .height(64.dp)
            .widthIn(min = 120.dp)
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
            content = content
        )
    }
}

// ============================================================================
// 8. M3 Expressive Shorter Flexible Navigation Bar (May 2025 — 64dp)
//    ContainerHeight = 64dp, ActiveIndicator = 56dp x 32dp pill, fastSpatial overshoot,
//    Emphasized Bold label when selected, zero harsh divider.
// ============================================================================

@Composable
fun M3ExpressiveShortNavigationBar(
    tabs: List<FloatingNavTab>,
    selectedIndex: Int,
    onSelect: (Int) -> Unit,
    modifier: Modifier = Modifier
) {
    val haptics = rememberRevHaptics()
    val cs = MaterialTheme.colorScheme
    val scheme = LocalRevMotionScheme.current

    Surface(
        modifier = modifier.fillMaxWidth(),
        color = cs.surfaceContainer,
        contentColor = cs.onSurface,
        tonalElevation = 0.dp
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .windowInsetsPadding(NavigationBarDefaults.windowInsets)
                .height(64.dp)
                .padding(horizontal = 8.dp),
            horizontalArrangement = Arrangement.SpaceEvenly,
            verticalAlignment = Alignment.CenterVertically
        ) {
            tabs.forEach { tab ->
                val selected = selectedIndex == tab.index
                val pillWidth by animateDpAsState(
                    targetValue = if (selected) 56.dp else 28.dp,
                    animationSpec = scheme.fastSpatial(),
                    label = "m3_nav_pill_w"
                )
                val pillColor by animateColorAsState(
                    targetValue = if (selected) cs.secondaryContainer else Color.Transparent,
                    animationSpec = scheme.defaultEffects(),
                    label = "m3_nav_pill_c"
                )
                val iconTint by animateColorAsState(
                    targetValue = if (selected) cs.onSecondaryContainer else cs.onSurfaceVariant,
                    animationSpec = scheme.defaultEffects(),
                    label = "m3_nav_icon_c"
                )
                val labelColor by animateColorAsState(
                    targetValue = if (selected) cs.onSurface else cs.onSurfaceVariant,
                    animationSpec = scheme.defaultEffects(),
                    label = "m3_nav_label_c"
                )
                val iconScale by animateFloatAsState(
                    targetValue = if (selected) 1.06f else 1f,
                    animationSpec = scheme.fastSpatial(),
                    label = "m3_nav_icon_s"
                )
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
                        .padding(vertical = 6.dp)
                        .testTag(tab.tag),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center
                ) {
                    Box(
                        modifier = Modifier.size(width = 56.dp, height = 32.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Box(
                            modifier = Modifier
                                .size(width = pillWidth, height = 32.dp)
                                .clip(CircleShape)
                                .background(pillColor)
                        )
                        Icon(
                            imageVector = if (selected) tab.selectedIcon else tab.unselectedIcon,
                            contentDescription = tab.label,
                            tint = iconTint,
                            modifier = Modifier
                                .size(24.dp)
                                .graphicsLayer {
                                    scaleX = iconScale
                                    scaleY = iconScale
                                }
                        )
                    }
                    Spacer(Modifier.height(3.dp))
                    Text(
                        text = tab.label,
                        style = (if (selected) MaterialTheme.emphasizedTypography.labelMedium else MaterialTheme.typography.labelMedium).copy(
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

// ============================================================================
// 9. M3 Expressive Contained Search Bar (Feb 2025 — 56dp CircleShape, borderless)
// ============================================================================

@Composable
fun M3ExpressiveSearchTriggerBar(
    placeholder: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    trailing: (@Composable () -> Unit)? = null
) {
    val cs = MaterialTheme.colorScheme
    val haptics = rememberRevHaptics()
    val source = remember { MutableInteractionSource() }
    Surface(
        onClick = {
            haptics.click()
            onClick()
        },
        interactionSource = source,
        shape = rememberPressMorphShape(source, restRadius = 28.dp, pressedRadius = 18.dp),
        color = cs.surfaceContainerHigh,
        modifier = modifier
            .fillMaxWidth()
            .height(52.dp)
            .pressBounce(source, 0.985f)
    ) {
        Row(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 16.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Icon(
                imageVector = Icons.Rounded.Search,
                contentDescription = null,
                tint = cs.onSurfaceVariant,
                modifier = Modifier.size(22.dp)
            )
            Text(
                text = placeholder,
                style = MaterialTheme.typography.bodyLarge,
                color = cs.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f)
            )
            trailing?.invoke()
        }
    }
}

// ============================================================================
// 10. M3 Expressive Floating Notification Snackbar Host
// ============================================================================

@Composable
fun M3ExpressiveSnackbarHost(
    hostState: SnackbarHostState,
    modifier: Modifier = Modifier
) {
    val cs = MaterialTheme.colorScheme
    val vault = LocalVaultColors.current
    SnackbarHost(
        hostState = hostState,
        modifier = modifier.padding(horizontal = 16.dp, vertical = 12.dp)
    ) { data: SnackbarData ->
        val msg = data.visuals.message
        val lower = msg.lowercase()
        val isError = lower.contains("fail") || lower.contains("error") || lower.contains("denied") || lower.contains("unable")
        val isSuccess = lower.contains("saved") || lower.contains("copied") || lower.contains("completed") || lower.contains("done") || lower.contains("enabled") || lower.contains("restored") || lower.contains("exported")
        val badgeIcon = when {
            isError -> Icons.Rounded.ErrorOutline
            isSuccess -> Icons.Rounded.CheckCircle
            else -> Icons.Rounded.Info
        }
        val badgeBg = when {
            isError -> vault.dangerContainer
            isSuccess -> vault.verifiedContainer
            else -> cs.primaryContainer
        }
        val badgeFg = when {
            isError -> vault.danger
            isSuccess -> vault.verified
            else -> cs.primary
        }

        Surface(
            shape = RoundedCornerShape(20.dp),
            color = cs.inverseSurface,
            contentColor = cs.inverseOnSurface,
            shadowElevation = 6.dp,
            modifier = Modifier.fillMaxWidth()
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .defaultMinSize(minHeight = 52.dp)
                    .padding(horizontal = 14.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                M3ExpressiveShapeBadge(
                    icon = badgeIcon,
                    shapeKind = if (isError) M3ShapeKind.SOFT_BURST else M3ShapeKind.COOKIE_9_SIDED,
                    containerColor = badgeBg,
                    iconTint = badgeFg,
                    size = 32.dp,
                    iconSize = 16.dp
                )
                Text(
                    text = msg,
                    style = MaterialTheme.typography.bodyMedium,
                    color = cs.inverseOnSurface,
                    maxLines = 3,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
                data.visuals.actionLabel?.let { actionText ->
                    TextButton(onClick = { data.performAction() }) {
                        Text(
                            text = actionText,
                            style = MaterialTheme.emphasizedTypography.labelLarge,
                            color = cs.inversePrimary
                        )
                    }
                }
            }
        }
    }
}

// ============================================================================
// 11. M3 Expressive Dialog & Bottom Sheet Primitives (28dp ExtraLarge / Drag Handle)
// ============================================================================

@Composable
fun M3ExpressiveDialog(
    title: String,
    onDismiss: () -> Unit,
    icon: ImageVector? = null,
    iconShape: M3ShapeKind = M3ShapeKind.SOFT_BURST,
    iconContainerColor: Color = MaterialTheme.colorScheme.primaryContainer,
    iconTint: Color = MaterialTheme.colorScheme.onPrimaryContainer,
    confirmLabel: String,
    onConfirm: () -> Unit,
    confirmDestructive: Boolean = false,
    dismissLabel: String? = "Cancel",
    confirmTag: String = "",
    body: @Composable ColumnScope.() -> Unit
) {
    val cs = MaterialTheme.colorScheme
    AlertDialog(
        onDismissRequest = onDismiss,
        shape = RoundedCornerShape(28.dp),
        containerColor = cs.surfaceContainerHigh,
        tonalElevation = 6.dp,
        icon = icon?.let { vec ->
            {
                M3ExpressiveShapeBadge(
                    icon = vec,
                    shapeKind = iconShape,
                    containerColor = iconContainerColor,
                    iconTint = iconTint,
                    size = 52.dp,
                    iconSize = 24.dp
                )
            }
        },
        title = {
            Text(
                text = title,
                style = MaterialTheme.emphasizedTypography.headlineSmall,
                color = cs.onSurface
            )
        },
        text = {
            Column(
                verticalArrangement = Arrangement.spacedBy(10.dp),
                content = body
            )
        },
        confirmButton = {
            M3ExpressiveButton(
                text = confirmLabel,
                onClick = onConfirm,
                size = M3ButtonSize.SMALL,
                containerColor = if (confirmDestructive) cs.errorContainer else cs.primary,
                contentColor = if (confirmDestructive) cs.onErrorContainer else cs.onPrimary,
                modifier = if (confirmTag.isNotBlank()) Modifier.testTag(confirmTag) else Modifier
            )
        },
        dismissButton = dismissLabel?.let { lbl ->
            {
                TextButton(onClick = onDismiss) {
                    Text(
                        text = lbl,
                        style = MaterialTheme.emphasizedTypography.labelLarge
                    )
                }
            }
        }
    )
}

@Composable
fun M3ExpressiveSheetDragHandle(modifier: Modifier = Modifier) {
    Box(
        modifier = modifier
            .fillMaxWidth()
            .padding(top = 12.dp, bottom = 8.dp),
        contentAlignment = Alignment.Center
    ) {
        Box(
            modifier = Modifier
                .size(width = 32.dp, height = 4.dp)
                .clip(CircleShape)
                .background(MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.42f))
        )
    }
}
