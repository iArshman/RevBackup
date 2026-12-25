package com.revbackup.app.ui.screens

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.revbackup.core.api.RevFormatters
import com.revbackup.core.model.EnvironmentOverview
import com.revbackup.core.model.ShizukuStatus
import com.revbackup.app.ui.components.*
import com.revbackup.app.ui.theme.LocalVaultColors
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import androidx.compose.foundation.LocalIndication
import androidx.compose.ui.graphics.vector.path
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.sp
import androidx.compose.foundation.interaction.MutableInteractionSource
import com.revbackup.app.ui.theme.MonoFontFamily
import com.revbackup.app.ui.theme.emphasizedTypography
import com.revbackup.app.ui.theme.opticalInnerRadius
import com.revbackup.app.ui.theme.pressBounce
import com.revbackup.app.ui.theme.rememberPressMorphShape
import com.revbackup.app.ui.theme.rememberRevHaptics
import com.revbackup.app.ui.theme.tabular

@Composable
internal fun HomeEmeraldOverviewCard(
    storageStats: Triple<Long, Long, Float>,
    usedPctLabel: String,
    overview: EnvironmentOverview,
    shizukuStatus: ShizukuStatus,
    rootStatusTitle: String,
    rootStatusCode: String,
    statusAccent: Color,
    tiles: List<ExpressiveBentoTileSpec>,
    onNavigate: (HomeDestination) -> Unit,
    modifier: Modifier = Modifier
) {
    val cs = MaterialTheme.colorScheme
    val vault = LocalVaultColors.current
    val haptics = rememberRevHaptics()
    Column(
        modifier = Modifier.then(modifier),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Text(
            text = "OVERVIEW",
            style = MaterialTheme.typography.labelMedium.copy(
                fontSize = 12.sp,
                fontWeight = FontWeight.Medium,
                letterSpacing = 0.72.sp
            ),
            color = cs.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = 8.dp)
        )

        Card(
            shape = RoundedCornerShape(20.dp),
            colors = CardDefaults.cardColors(
                containerColor = cs.surfaceContainer,
                contentColor = cs.onSurface
            ),
            elevation = CardDefaults.cardElevation(defaultElevation = 0.dp),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 16.dp),
                verticalArrangement = Arrangement.spacedBy(15.dp)
            ) {
                // Internal Storage
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(
                            modifier = Modifier.weight(1f),
                            verticalArrangement = Arrangement.spacedBy(3.dp)
                        ) {
                            Text(
                                text = "INTERNAL STORAGE",
                                style = MaterialTheme.typography.labelMedium.copy(
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.Medium,
                                    letterSpacing = 0.72.sp
                                ),
                                color = cs.onSurfaceVariant
                            )
                            Text(
                                text = buildAnnotatedString {
                                    withStyle(
                                        SpanStyle(
                                            fontWeight = FontWeight.Medium,
                                            fontSize = 22.sp,
                                            color = cs.primary
                                        )
                                    ) {
                                        append(RevFormatters.formatBytes(storageStats.first))
                                    }
                                    append(" ")
                                    withStyle(
                                        SpanStyle(
                                            fontWeight = FontWeight.Normal,
                                            fontSize = 14.sp,
                                            color = cs.onSurfaceVariant
                                        )
                                    ) {
                                        append("free of ${RevFormatters.formatBytes(storageStats.second)}")
                                    }
                                },
                                style = MaterialTheme.typography.bodyMedium.tabular(),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        val arrowSource = remember { MutableInteractionSource() }
                        Box(
                            contentAlignment = Alignment.CenterEnd,
                            modifier = Modifier
                                .size(48.dp)
                                .clip(CircleShape)
                                .clickable(
                                    interactionSource = arrowSource,
                                    indication = LocalIndication.current,
                                    onClick = {
                                        haptics.click()
                                        onNavigate(HomeDestination.STORAGE_LOCATION)
                                    }
                                )
                                .pressBounce(arrowSource, 0.9f)
                                .testTag("home_storage_strip")
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(34.dp)
                                    .clip(CircleShape)
                                    .background(vault.actionPillContainer),
                                contentAlignment = Alignment.Center
                            ) {
                                Icon(
                                    imageVector = Icons.AutoMirrored.Rounded.KeyboardArrowRight,
                                    contentDescription = "Storage details",
                                    tint = cs.primary,
                                    modifier = Modifier.size(19.dp)
                                )
                            }
                        }
                    }

                    val usedFrac = storageStats.third.coerceIn(0.12f, 0.88f)
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(5.dp)
                    ) {
                        Box(
                            modifier = Modifier
                                .weight(usedFrac)
                                .height(4.5.dp)
                                .clip(CircleShape)
                                .background(cs.primary)
                        )
                        Box(
                            modifier = Modifier
                                .weight(1f - usedFrac)
                                .height(4.5.dp)
                                .clip(CircleShape)
                                .background(vault.progressTrack),
                            contentAlignment = Alignment.CenterEnd
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(4.5.dp)
                                    .clip(CircleShape)
                                    .background(cs.primary)
                            )
                        }
                    }

                    Text(
                        text = usedPctLabel,
                        style = MaterialTheme.typography.bodyMedium.tabular(),
                        color = cs.onSurfaceVariant
                    )
                }

                HorizontalDivider(
                    thickness = 1.dp,
                    color = vault.subtleDivider
                )

                // Flat Root Status row inside unified Overview card
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 1.dp)
                        .testTag("home_mode_pill"),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column(
                        modifier = Modifier.weight(1f),
                        verticalArrangement = Arrangement.spacedBy(2.dp)
                    ) {
                        Text(
                            text = "ROOT STATUS",
                            style = MaterialTheme.typography.labelMedium.copy(
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Medium,
                                letterSpacing = 0.72.sp
                            ),
                            color = cs.onSurfaceVariant
                        )
                        Text(
                            text = rootStatusTitle,
                            style = MaterialTheme.typography.titleMedium.copy(
                                fontSize = 16.sp,
                                fontWeight = FontWeight.Medium
                            ),
                            color = statusAccent
                        )
                        Text(
                            text = rootStatusCode,
                            style = MaterialTheme.typography.bodyMedium.tabular(),
                            color = cs.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }

                    Box(
                        modifier = Modifier
                            .size(40.dp)
                            .clip(CircleShape)
                            .background(
                                if (overview.rootBinaryDenied) vault.dangerContainer else vault.actionPillContainer
                            ),
                        contentAlignment = Alignment.Center
                    ) {
                        ExpressiveShapeBadge(
                            icon = when {
                                overview.isRooted -> Icons.Rounded.Check
                                shizukuStatus.permissionGranted -> Icons.Rounded.Bolt
                                overview.rootBinaryDenied -> Icons.Rounded.GppBad
                                else -> Icons.Rounded.Shield
                            },
                            containerColor = if (overview.rootBinaryDenied) cs.error else vault.scallopAccent,
                            iconTint = if (overview.rootBinaryDenied) cs.onError else vault.actionPillContainer,
                            size = 24.dp,
                            iconSize = 14.dp,
                            lobes = 12
                        )
                    }
                }

                HorizontalDivider(
                    thickness = 1.dp,
                    color = vault.subtleDivider
                )

                // 6 Category Pills inside unified Overview Card (dark translucent circle + bright icon)
                BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
                    val perRow = if (maxWidth >= 600.dp) 3 else 2
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 2.dp),
                        verticalArrangement = Arrangement.spacedBy(11.dp),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        tiles.chunked(perRow).forEach { rowTiles ->
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                rowTiles.forEach { tile ->
                                    val pillSource = remember { MutableInteractionSource() }
                                    Surface(
                                        onClick = {
                                            haptics.tick()
                                            onNavigate(tile.dest)
                                        },
                                        interactionSource = pillSource,
                                        shape = CircleShape,
                                        color = tile.tint.copy(alpha = 0.07f),
                                        border = BorderStroke(1.dp, tile.tint.copy(alpha = 0.25f)),
                                        modifier = Modifier
                                            .minimumInteractiveComponentSize()
                                            .pressBounce(pillSource, 0.94f)
                                            .testTag(tile.tag)
                                    ) {
                                        Row(
                                            modifier = Modifier.padding(
                                                start = 6.dp,
                                                end = 15.dp,
                                                top = 5.dp,
                                                bottom = 5.dp
                                            ),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(9.dp)
                                        ) {
                                            Box(
                                                modifier = Modifier
                                                    .size(30.dp)
                                                    .clip(CircleShape)
                                                    .background(tile.tint.copy(alpha = 0.28f)),
                                                contentAlignment = Alignment.Center
                                            ) {
                                                Icon(
                                                    imageVector = tile.icon,
                                                    contentDescription = null,
                                                    tint = tile.tint,
                                                    modifier = Modifier.size(16.dp)
                                                )
                                            }
                                            Text(
                                                text = tile.title,
                                                style = MaterialTheme.typography.labelLarge.copy(
                                                    fontSize = 14.sp,
                                                    fontWeight = FontWeight.Medium
                                                ),
                                                color = cs.onSurface,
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
                }
            }
        }
    }
}

@Composable
internal fun HomeM3eOverviewCard(
    userAppsCount: Int,
    backedUpAppsCount: Int,
    storageStats: Triple<Long, Long, Float>,
    usedPctLabel: String,
    overview: EnvironmentOverview,
    shizukuStatus: ShizukuStatus,
    rootStatusTitle: String,
    rootStatusCode: String,
    statusAccent: Color,
    onNavigate: (HomeDestination) -> Unit,
    modifier: Modifier = Modifier
) {
    val cs = MaterialTheme.colorScheme
    val haptics = rememberRevHaptics()
    val coverageFrac = remember(userAppsCount, backedUpAppsCount) {
        val denom = userAppsCount.coerceAtLeast(backedUpAppsCount).coerceAtLeast(1)
        (backedUpAppsCount.toFloat() / denom.toFloat()).coerceIn(0f, 1f)
    }
    val coveragePct = (coverageFrac * 100f).toInt()
    Column(
        modifier = Modifier.then(modifier),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Surface(
            shape = RoundedCornerShape(28.dp),
            color = cs.secondaryContainer,
            contentColor = cs.onSecondaryContainer,
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(
                modifier = Modifier.padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                // Top Hero Row: expressive storage emblem + editorial storage metric
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    M3ExpressiveShapeBadge(
                        icon = Icons.Rounded.Storage,
                        shapeKind = M3ShapeKind.SUNNY,
                        containerColor = cs.primary,
                        iconTint = cs.onPrimary,
                        size = 48.dp,
                        iconSize = 22.dp
                    )
                    Spacer(Modifier.width(10.dp))
                    Column(
                        modifier = Modifier.weight(1f),
                        verticalArrangement = Arrangement.spacedBy(2.dp)
                    ) {
                        Text(
                            text = "INTERNAL STORAGE",
                            style = MaterialTheme.emphasizedTypography.labelSmall.copy(
                                letterSpacing = 0.85.sp
                            ),
                            color = cs.onSecondaryContainer.copy(alpha = 0.78f)
                        )
                        Text(
                            text = RevFormatters.formatBytes(storageStats.first),
                            style = MaterialTheme.emphasizedTypography.headlineLarge.tabular(),
                            color = cs.onSecondaryContainer,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            text = "free of ${RevFormatters.formatBytes(storageStats.second)} · $usedPctLabel",
                            style = MaterialTheme.typography.bodySmall.tabular(),
                            color = cs.onSecondaryContainer.copy(alpha = 0.82f),
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis
                        )
                    }

                    Spacer(Modifier.width(4.dp))

                    // Storage details entry (tappable -> Storage Details)
                    val arrowSource = remember { MutableInteractionSource() }
                    Icon(
                        imageVector = Icons.Rounded.ChevronRight,
                        contentDescription = "Storage details",
                        tint = cs.onSecondaryContainer,
                        modifier = Modifier
                            .clip(CircleShape)
                            .clickable(
                                interactionSource = arrowSource,
                                indication = LocalIndication.current,
                                onClick = {
                                    haptics.click()
                                    onNavigate(HomeDestination.STORAGE_LOCATION)
                                }
                            )
                            .pressBounce(arrowSource, 0.92f)
                            .padding(6.dp)
                            .size(24.dp)
                            .testTag("home_storage_strip")
                    )
                }

                // Official M3 Expressive Wavy Linear Progress Bar with 4dp Stop Indicator
                M3ExpressiveWavyLinearProgress(
                    progress = storageStats.third.coerceIn(0.08f, 0.94f),
                    color = cs.primary,
                    trackColor = cs.surface.copy(alpha = 0.65f),
                    animated = false
                )

                // Optical Nested Sub-Card (28dp outer - 12dp inner gap -> 16dp concentric radius)
                val nestedRadius = opticalInnerRadius(28.dp, 12.dp)
                Surface(
                    shape = RoundedCornerShape(nestedRadius),
                    color = cs.surface,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("home_mode_pill")
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 12.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        M3ExpressiveShapeBadge(
                            icon = when {
                                overview.isRooted -> Icons.Rounded.Verified
                                shizukuStatus.permissionGranted -> Icons.Rounded.Bolt
                                overview.rootBinaryDenied -> Icons.Rounded.GppBad
                                else -> Icons.Rounded.Shield
                            },
                            shapeKind = if (overview.rootBinaryDenied) M3ShapeKind.SOFT_BURST else M3ShapeKind.COOKIE_12_SIDED,
                            containerColor = if (overview.rootBinaryDenied) cs.errorContainer else cs.primaryContainer,
                            iconTint = if (overview.rootBinaryDenied) cs.onErrorContainer else cs.onPrimaryContainer,
                            size = 40.dp,
                            iconSize = 20.dp
                        )
                        Column(
                            modifier = Modifier.weight(1f),
                            verticalArrangement = Arrangement.spacedBy(0.dp)
                        ) {
                            Text(
                                text = "ROOT STATUS",
                                style = MaterialTheme.emphasizedTypography.labelSmall.copy(
                                    letterSpacing = 0.8.sp
                                ),
                                color = cs.onSurfaceVariant
                            )
                            Text(
                                text = rootStatusTitle,
                                style = MaterialTheme.emphasizedTypography.titleMedium,
                                color = statusAccent,
                                maxLines = 1
                            )
                            Text(
                                text = rootStatusCode,
                                style = MaterialTheme.typography.bodySmall.tabular().copy(fontFamily = MonoFontFamily),
                                color = cs.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        IconButton(
                            onClick = {
                                haptics.click()
                                onNavigate(HomeDestination.STORAGE_LOCATION)
                            },
                            modifier = Modifier.minimumInteractiveComponentSize()
                        ) {
                            Icon(
                                imageVector = Icons.AutoMirrored.Rounded.KeyboardArrowRight,
                                contentDescription = "Storage location",
                                tint = cs.onSurfaceVariant
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
internal fun HomeBentoCategoryTiles(
    tiles: List<ExpressiveBentoTileSpec>,
    onNavigate: (HomeDestination) -> Unit,
    modifier: Modifier = Modifier
) {
    val cs = MaterialTheme.colorScheme
    val haptics = rememberRevHaptics()
    val m3Shapes = remember {
        listOf(
            M3ShapeKind.COOKIE_9_SIDED,  // Apps
            M3ShapeKind.CLOVER_4_LEAF,   // Messages
            M3ShapeKind.ARCH,            // Call Logs
            M3ShapeKind.SOFT_BURST,      // Folders
            M3ShapeKind.SUNNY,           // Wallpapers
            M3ShapeKind.PILL             // WiFi
        )
    }
    BoxWithConstraints(modifier = Modifier.fillMaxWidth().then(modifier)) {
        val columns = if (maxWidth >= 680.dp) 6 else 3
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            tiles.chunked(columns).forEachIndexed { rowIdx, rowTiles ->
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    rowTiles.forEachIndexed { colIdx, tile ->
                        val globalIdx = rowIdx * columns + colIdx
                        val shapeKind = m3Shapes.getOrElse(globalIdx) { M3ShapeKind.SQUIRCLE }
                        val tileSource = remember { MutableInteractionSource() }
                        val tileShape = rememberPressMorphShape(
                            source = tileSource,
                            restRadius = 24.dp,
                            pressedRadius = 14.dp
                        )
                        Surface(
                            onClick = {
                                haptics.tick()
                                onNavigate(tile.dest)
                            },
                            interactionSource = tileSource,
                            shape = tileShape,
                            color = cs.surfaceContainerLow,
                            contentColor = cs.onSurface,
                            modifier = Modifier
                                .weight(1f)
                                .pressBounce(tileSource, 0.94f)
                                .testTag(tile.tag)
                        ) {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 4.dp, vertical = 14.dp),
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                M3ExpressiveShapeBadge(
                                    icon = tile.icon,
                                    shapeKind = shapeKind,
                                    containerColor = tile.tint.copy(alpha = 0.16f),
                                    iconTint = tile.tint,
                                    size = 48.dp,
                                    iconSize = 22.dp
                                )
                                Text(
                                    text = tile.title,
                                    style = MaterialTheme.emphasizedTypography.labelMedium.copy(
                                        fontSize = 12.sp,
                                        letterSpacing = 0.sp
                                    ),
                                    color = cs.onSurface,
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
    }
}
