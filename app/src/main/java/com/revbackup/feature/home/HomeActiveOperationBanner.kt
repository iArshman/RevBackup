package com.revbackup.app.ui.screens

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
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
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.revbackup.core.model.OperationProgress
import com.revbackup.app.ui.components.*
import com.revbackup.app.ui.theme.LocalVaultColors
import com.revbackup.app.ui.theme.RevMotion
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import androidx.compose.ui.graphics.vector.path
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.sp
import androidx.compose.foundation.interaction.MutableInteractionSource
import com.revbackup.app.ui.theme.emphasizedTypography
import com.revbackup.app.ui.theme.opticalInnerRadius
import com.revbackup.app.ui.theme.pressBounce
import com.revbackup.app.ui.theme.rememberPressMorphShape
import com.revbackup.app.ui.theme.rememberRevHaptics
import com.revbackup.app.ui.theme.tabular

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun HomeActiveOperationBanner(
    primaryOp: OperationProgress,
    isEmeraldTheme: Boolean,
    onInspectProgress: () -> Unit,
    onCancelOp: (String) -> Unit,
    onDismissOp: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    val cs = MaterialTheme.colorScheme
    val vault = LocalVaultColors.current
    val haptics = rememberRevHaptics()
    val isFailed = primaryOp.done && !primaryOp.ok
    val isSuccess = primaryOp.done && primaryOp.ok
    val accent by animateColorAsState(
        targetValue = when {
            isFailed -> vault.danger
            isSuccess -> vault.verified
            else -> cs.primary
        },
        animationSpec = RevMotion.defaultEffects(),
        label = "home_operation_accent"
    )
    val opSource = remember { MutableInteractionSource() }
    if (isEmeraldTheme) {
        OutlinedCard(
            onClick = {
                haptics.click()
                onInspectProgress()
            },
            interactionSource = opSource,
            shape = MaterialTheme.shapes.extraLarge,
            colors = CardDefaults.outlinedCardColors(containerColor = cs.surfaceContainer),
            border = BorderStroke(1.dp, accent.copy(alpha = 0.65f)),
            elevation = CardDefaults.outlinedCardElevation(),
            modifier = Modifier
                .then(modifier)
                .pressBounce(opSource, 0.98f)
                .fillMaxWidth()
                .testTag("home_active_op_banner")
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    AnimatedContent(
                        targetState = primaryOp.done,
                        transitionSpec = { RevMotion.fadeThrough() },
                        label = "home_operation_status"
                    ) { done ->
                        if (done) {
                            Icon(
                                imageVector = if (isSuccess) Icons.Rounded.CheckCircle else Icons.Rounded.ErrorOutline,
                                contentDescription = null,
                                tint = accent,
                                modifier = Modifier.size(20.dp)
                            )
                        } else {
                            CircularProgressIndicator(
                                modifier = Modifier.size(18.dp),
                                strokeWidth = 2.2.dp,
                                color = accent
                            )
                        }
                    }
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = primaryOp.title.ifBlank {
                                if (primaryOp.done) "Task finished" else "Backup in progress"
                            },
                            style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            text = primaryOp.phase.ifBlank { "Tap to view details" },
                            style = MaterialTheme.typography.bodySmall.tabular(),
                            color = cs.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    if (primaryOp.done) {
                        IconButton(
                            onClick = { onDismissOp(primaryOp.opid) },
                            modifier = Modifier.minimumInteractiveComponentSize()
                        ) {
                            Icon(Icons.Rounded.Close, contentDescription = "Dismiss", modifier = Modifier.size(18.dp))
                        }
                    } else {
                        TextButton(onClick = { onCancelOp(primaryOp.opid) }) {
                            Text("Cancel", color = vault.danger)
                        }
                    }
                }
                AnimatedVisibility(
                    visible = !primaryOp.done,
                    enter = expandVertically(animationSpec = RevMotion.defaultSpatial()) +
                        fadeIn(animationSpec = RevMotion.defaultEffects()),
                    exit = shrinkVertically(animationSpec = RevMotion.defaultSpatial()) +
                        fadeOut(animationSpec = RevMotion.fastEffects())
                ) {
                    WavyProgressBar(
                        progress = (primaryOp.percent.coerceIn(0, 100)) / 100f,
                        waveColor = accent,
                        trackColor = cs.surfaceContainerHighest,
                        animated = true
                    )
                }
            }
        }
    } else {
        // Pure Google M3 Expressive Active Task Card (borderless tonal container + morphing loader + wavy bar)
        val bannerContainer by animateColorAsState(
            targetValue = when {
                isFailed -> cs.errorContainer
                isSuccess -> vault.verifiedContainer
                else -> cs.primaryContainer
            },
            animationSpec = RevMotion.defaultEffects(),
            label = "m3e_op_container"
        )
        val bannerOnContainer = when {
            isFailed -> cs.onErrorContainer
            isSuccess -> vault.onVerifiedContainer
            else -> cs.onPrimaryContainer
        }
        val opMorphShape = rememberPressMorphShape(opSource, restRadius = 28.dp, pressedRadius = 18.dp)
        Surface(
            onClick = {
                haptics.click()
                onInspectProgress()
            },
            interactionSource = opSource,
            shape = opMorphShape,
            color = bannerContainer,
            contentColor = bannerOnContainer,
            modifier = Modifier
                .then(modifier)
                .pressBounce(opSource, 0.985f)
                .fillMaxWidth()
                .testTag("home_active_op_banner")
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(18.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(14.dp)
                ) {
                    AnimatedContent(
                        targetState = primaryOp.done,
                        transitionSpec = { RevMotion.fadeThrough() },
                        label = "m3e_home_operation_status"
                    ) { done ->
                        if (done) {
                            M3ExpressiveShapeBadge(
                                icon = if (isSuccess) Icons.Rounded.Check else Icons.Rounded.ErrorOutline,
                                shapeKind = if (isSuccess) M3ShapeKind.COOKIE_9_SIDED else M3ShapeKind.SOFT_BURST,
                                containerColor = accent,
                                iconTint = if (isFailed) cs.onError else cs.onPrimary,
                                size = 44.dp,
                                iconSize = 20.dp
                            )
                        } else {
                            M3ExpressiveLoadingIndicator(
                                size = 44.dp,
                                contained = true,
                                indicatorColor = cs.primary,
                                containerColor = cs.surface
                            )
                        }
                    }
                    Column(
                        modifier = Modifier.weight(1f),
                        verticalArrangement = Arrangement.spacedBy(2.dp)
                    ) {
                        Text(
                            text = primaryOp.title.ifBlank {
                                if (primaryOp.done) "Task finished" else "Backup in progress"
                            },
                            style = MaterialTheme.emphasizedTypography.titleSmall,
                            color = bannerOnContainer,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            text = primaryOp.phase.ifBlank { "Tap to inspect progress" },
                            style = MaterialTheme.typography.bodySmall.tabular(),
                            color = bannerOnContainer.copy(alpha = 0.82f),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    if (primaryOp.done) {
                        IconButton(
                            onClick = { onDismissOp(primaryOp.opid) },
                            modifier = Modifier.minimumInteractiveComponentSize()
                        ) {
                            Icon(
                                Icons.Rounded.Close,
                                contentDescription = "Dismiss",
                                tint = bannerOnContainer,
                                modifier = Modifier.size(20.dp)
                            )
                        }
                    } else {
                        Surface(
                            onClick = { onCancelOp(primaryOp.opid) },
                            shape = CircleShape,
                            color = cs.surface.copy(alpha = 0.72f),
                            modifier = Modifier.minimumInteractiveComponentSize()
                        ) {
                            Text(
                                text = "Cancel",
                                style = MaterialTheme.emphasizedTypography.labelMedium,
                                color = vault.danger,
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp)
                            )
                        }
                    }
                }
                AnimatedVisibility(
                    visible = !primaryOp.done,
                    enter = expandVertically(animationSpec = RevMotion.defaultSpatial()) +
                        fadeIn(animationSpec = RevMotion.defaultEffects()),
                    exit = shrinkVertically(animationSpec = RevMotion.defaultSpatial()) +
                        fadeOut(animationSpec = RevMotion.fastEffects())
                ) {
                    M3ExpressiveWavyLinearProgress(
                        progress = (primaryOp.percent.coerceIn(0, 100)) / 100f,
                        color = accent,
                        trackColor = cs.surface.copy(alpha = 0.5f),
                        animated = true
                    )
                }
            }
        }
    }
}
