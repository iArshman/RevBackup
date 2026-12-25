package com.revbackup.app.ui.screens

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateDpAsState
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
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.PlatformTextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.revbackup.app.R
import com.revbackup.app.RevFeatureFlags
import com.revbackup.app.ui.components.*
import com.revbackup.app.ui.theme.DisplayFontFamily
import com.revbackup.app.ui.theme.LocalIsM3Expressive
import com.revbackup.app.ui.theme.emphasizedTypography
import com.revbackup.app.ui.theme.pressBounce
import com.revbackup.app.ui.theme.rememberRevHaptics
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/**
 * Animated RevBackup Splash Screen.
 */
@Composable
fun SplashScreen(
    onFinished: () -> Unit
) {
    var revealed by remember { mutableStateOf(false) }
    val scale by animateFloatAsState(
        targetValue = if (revealed) 1f else 0.86f,
        animationSpec = spring(dampingRatio = Spring.DampingRatioMediumBouncy, stiffness = Spring.StiffnessLow),
        label = "splash_logo_scale"
    )
    val alpha by animateFloatAsState(
        targetValue = if (revealed) 1f else 0f,
        animationSpec = tween(durationMillis = 480),
        label = "splash_fade"
    )

    LaunchedEffect(Unit) {
        revealed = true
        delay(450L)
        onFinished()
    }

    val primary = MaterialTheme.colorScheme.primary
    val secondary = MaterialTheme.colorScheme.secondary

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .clickable(onClick = onFinished)
            .testTag("splash_screen")
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(
                    Brush.radialGradient(
                        colors = listOf(primary.copy(alpha = 0.14f), Color.Transparent),
                        radius = 700f
                    )
                )
        )
        ScallopShapeCanvas(
            color = primary.copy(alpha = 0.05f),
            lobes = 8,
            modifier = Modifier
                .size(220.dp)
                .align(Alignment.TopEnd)
                .offset(x = 64.dp, y = (-42).dp)
        )
        ScallopShapeCanvas(
            color = secondary.copy(alpha = 0.05f),
            lobes = 4,
            modifier = Modifier
                .size(200.dp)
                .align(Alignment.BottomStart)
                .offset(x = (-58).dp, y = 48.dp)
        )

        Column(
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .navigationBarsPadding()
                .padding(horizontal = 24.dp, vertical = 28.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.SpaceBetween
        ) {
            Spacer(Modifier.height(24.dp))

            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(16.dp),
                modifier = Modifier
                    .scale(scale)
                    .alpha(alpha)
            ) {
                Surface(
                    shape = RoundedCornerShape(30.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerHigh,
                    modifier = Modifier.size(112.dp)
                ) {
                    Image(
                        painter = painterResource(id = R.drawable.revbackup_logo),
                        contentDescription = "RevBackup logo",
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize()
                    )
                }

                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    val isExpSplash = LocalIsM3Expressive.current
                    Text(
                        text = "RevBackup",
                        style = if (isExpSplash) MaterialTheme.emphasizedTypography.displaySmall else MaterialTheme.typography.displaySmall.copy(fontWeight = FontWeight.ExtraBold),
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Text(
                        text = "Backup & restore, made effortless",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        textAlign = TextAlign.Center
                    )
                }
            }

            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(10.dp),
                modifier = Modifier.alpha(alpha)
            ) {
                if (LocalIsM3Expressive.current) {
                    M3ExpressiveWavyLinearProgress(
                        progress = 0.68f,
                        color = primary,
                        trackColor = MaterialTheme.colorScheme.secondaryContainer,
                        showStopIndicator = false,
                        modifier = Modifier.width(156.dp)
                    )
                } else {
                    WavyProgressBar(
                        progress = 0.68f,
                        waveColor = primary,
                        trackColor = MaterialTheme.colorScheme.surfaceContainerHighest,
                        animated = true,
                        modifier = Modifier.width(148.dp)
                    )
                }
                Text(
                    text = "RevBackup Vault",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}

internal fun groupedItemShape(index: Int, count: Int): RoundedCornerShape = when {
    count <= 1 -> RoundedCornerShape(24.dp)
    index == 0 -> RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp, bottomStart = 4.dp, bottomEnd = 4.dp)
    index == count - 1 -> RoundedCornerShape(topStart = 4.dp, topEnd = 4.dp, bottomStart = 24.dp, bottomEnd = 24.dp)
    else -> RoundedCornerShape(4.dp)
}

@Composable
internal fun expressiveGroupItemColor(): Color {
    val cs = MaterialTheme.colorScheme
    return if (isSystemInDarkTheme()) {
        cs.surfaceVariant.copy(alpha = 0.55f)
    } else {
        cs.surfaceContainerLow
    }
}

internal data class CollageTileConfig(
    val size: Dp,
    val tint: Color,
    val align: Alignment,
    val rotation: Float,
    val shape: Shape,
    val offsetX: Dp,
    val offsetY: Dp
)

internal data class CollageIcon(
    val icon: ImageVector,
    val tintOverride: Color? = null
)

/**
 * PixelMusic-inspired playful icon collage built with Material 3 rounded & circular tiles.
 * Supports subtle tap spring bounce and live tint highlights.
 */
@Composable
internal fun SetupIconCollage(
    icons: List<CollageIcon>,
    modifier: Modifier = Modifier,
    height: Dp = 200.dp,
    compact: Boolean = false
) {
    val cs = MaterialTheme.colorScheme
    val scope = rememberCoroutineScope()
    val haptics = rememberRevHaptics()
    val bounce = remember { Animatable(0f) }

    val baseSize = if (compact) 118.dp else minOf(200.dp, height)
    val xSpread = if (compact) 28.dp else 18.dp
    val ySpread = if (compact) 6.dp else 12.dp

    val configs = listOf(
        CollageTileConfig(
            size = baseSize * (if (compact) 0.68f else 0.72f),
            tint = cs.secondary,
            align = Alignment.Center,
            rotation = -12f,
            shape = RoundedCornerShape(if (compact) 20.dp else 28.dp),
            offsetX = 0.dp,
            offsetY = 0.dp
        ),
        CollageTileConfig(
            size = baseSize * (if (compact) 0.50f else 0.40f),
            tint = cs.onSurface.copy(alpha = 0.82f),
            align = if (compact) Alignment.CenterStart else Alignment.TopStart,
            rotation = 14f,
            shape = CircleShape,
            offsetX = xSpread,
            offsetY = if (compact) 4.dp else ySpread
        ),
        CollageTileConfig(
            size = baseSize * (if (compact) 0.50f else 0.42f),
            tint = cs.primary,
            align = if (compact) Alignment.CenterEnd else Alignment.BottomEnd,
            rotation = 7f,
            shape = if (compact) RoundedCornerShape(16.dp) else CircleShape,
            offsetX = -xSpread,
            offsetY = if (compact) (-4).dp else -ySpread
        ),
        CollageTileConfig(
            size = baseSize * 0.46f,
            tint = cs.onSurface.copy(alpha = 0.55f),
            align = Alignment.TopEnd,
            rotation = -18f,
            shape = RoundedCornerShape(22.dp),
            offsetX = (-26).dp,
            offsetY = 18.dp
        ),
        CollageTileConfig(
            size = baseSize * 0.36f,
            tint = cs.tertiary,
            align = Alignment.BottomStart,
            rotation = 11f,
            shape = RoundedCornerShape(16.dp),
            offsetX = 30.dp,
            offsetY = (-16).dp
        )
    )

    val springScale = 1f + 0.05f * bounce.value

    Box(
        modifier = modifier
            .fillMaxWidth()
            .height(height)
            .pointerInput(Unit) {
                detectTapGestures {
                    haptics.click()
                    scope.launch {
                        bounce.animateTo(1f, tween(120, easing = FastOutSlowInEasing))
                        bounce.animateTo(
                            0f,
                            spring(
                                dampingRatio = Spring.DampingRatioMediumBouncy,
                                stiffness = Spring.StiffnessLow
                            )
                        )
                    }
                }
            },
        contentAlignment = Alignment.Center
    ) {
        icons.take(5).forEachIndexed { index, item ->
            val cfg = configs[index]
            val animatedTint by animateColorAsState(
                targetValue = item.tintOverride ?: cfg.tint,
                animationSpec = tween(250),
                label = "collage_tint_$index"
            )
            Surface(
                shape = cfg.shape,
                color = cs.surfaceContainerHigh,
                tonalElevation = if (index == 0) 4.dp else 2.dp,
                modifier = Modifier
                    .align(cfg.align)
                    .offset(x = cfg.offsetX, y = cfg.offsetY)
                    .size(cfg.size)
                    .graphicsLayer {
                        rotationZ = cfg.rotation + (bounce.value * if (index % 2 == 0) 6f else -6f)
                        scaleX = springScale
                        scaleY = springScale
                    }
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(
                        imageVector = item.icon,
                        contentDescription = null,
                        tint = animatedTint,
                        modifier = Modifier.size(cfg.size * 0.44f)
                    )
                }
            }
        }
    }
}

/**
 * Animated sine wave accent inspired by PixelMusic's Welcome screen divider.
 */
@Composable
internal fun AnimatedSineWaveLine(
    modifier: Modifier = Modifier,
    color: Color = MaterialTheme.colorScheme.primary,
    strokeWidth: Dp = 3.5.dp,
    amplitude: Dp = 5.dp,
    waves: Float = 5.5f
) {
    val transition = rememberInfiniteTransition(label = "sine_wave")
    val phase by transition.animateFloat(
        initialValue = 0f,
        targetValue = (2f * PI).toFloat(),
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 2800, easing = LinearEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "sine_wave_phase"
    )

    Canvas(modifier = modifier.height(24.dp)) {
        val ampPx = amplitude.toPx()
        val strokePx = strokeWidth.toPx()
        val centerY = size.height / 2f
        val path = Path()
        val steps = 120
        for (i in 0..steps) {
            val t = i.toFloat() / steps.toFloat()
            val x = t * size.width
            val y = centerY + sin((t * waves * 2f * PI).toFloat() - phase) * ampPx
            if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
        }
        drawPath(
            path = path,
            color = color,
            style = Stroke(width = strokePx, cap = StrokeCap.Round, join = StrokeJoin.Round)
        )
    }
}

internal fun buildWavyRingPath(
    cx: Float,
    cy: Float,
    radius: Float,
    amplitude: Float,
    ripples: Int,
    startAngleDeg: Float = 0f,
    sweepAngleDeg: Float = 360f,
    isClosed: Boolean = true
): Path {
    val path = Path()
    val steps = (sweepAngleDeg * 1.5f).toInt().coerceAtLeast(36)
    val startRad = startAngleDeg * (PI / 180.0)
    val sweepRad = sweepAngleDeg * (PI / 180.0)

    for (i in 0..steps) {
        val fraction = i.toFloat() / steps.toFloat()
        val theta = startRad + fraction * sweepRad
        val r = radius + amplitude * sin(ripples * theta).toFloat()
        val x = cx + r * cos(theta).toFloat()
        val y = cy + r * sin(theta).toFloat()
        if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
    }
    if (isClosed) path.close()
    return path
}


/**
 * Page 0: PixelMusic editorial welcome with version badge, playful icon collage & animated sine wave.
 */
@Composable
internal fun SetupWelcomePage(
    onBackgroundTap: () -> Unit = {}
) {
    val cs = MaterialTheme.colorScheme

    Box(
        modifier = Modifier
            .fillMaxSize()
            .pointerInput(Unit) {
                detectTapGestures { onBackgroundTap() }
            },
        contentAlignment = Alignment.Center
    ) {
        Column(
            modifier = Modifier
                .widthIn(max = 560.dp)
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 24.dp, vertical = 16.dp),
            verticalArrangement = Arrangement.Center
        ) {
            Text(
                text = "Welcome to",
                fontSize = 34.sp,
                lineHeight = 38.sp,
                fontWeight = FontWeight.Medium,
                fontFamily = DisplayFontFamily,
                color = cs.onBackground,
                style = LocalTextStyle.current.copy(platformStyle = PlatformTextStyle(includeFontPadding = false))
            )
            Text(
                text = "RevBackup",
                fontSize = 46.sp,
                lineHeight = 50.sp,
                fontWeight = FontWeight.ExtraBold,
                fontFamily = DisplayFontFamily,
                letterSpacing = (-0.8).sp,
                color = cs.primary,
                style = LocalTextStyle.current.copy(platformStyle = PlatformTextStyle(includeFontPadding = false))
            )

            Spacer(Modifier.height(12.dp))

            Surface(
                shape = CircleShape,
                color = cs.surfaceContainerHigh
            ) {
                Text(
                    text = "v${RevFeatureFlags.versionName}",
                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 6.dp),
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.Bold,
                    fontFamily = DisplayFontFamily,
                    color = cs.onSurfaceVariant
                )
            }

            Spacer(Modifier.height(22.dp))

            // Playful RevBackup icon collage (tap to bounce!)
            SetupIconCollage(
                height = 236.dp,
                icons = listOf(
                    CollageIcon(Icons.Rounded.Backup),
                    CollageIcon(Icons.Rounded.Apps),
                    CollageIcon(Icons.Rounded.Shield),
                    CollageIcon(Icons.Rounded.FolderOpen),
                    CollageIcon(Icons.Rounded.Sms)
                )
            )

            Spacer(Modifier.height(8.dp))

            // PixelMusic animated sine-wave accent
            AnimatedSineWaveLine(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 6.dp),
                color = cs.primary.copy(alpha = 0.85f),
                strokeWidth = 3.5.dp,
                amplitude = 4.5.dp,
                waves = 5.5f
            )

            Spacer(Modifier.height(16.dp))

            Text(
                text = "Back up and restore your apps, messages, call logs, contacts, wallpapers, and Wi-Fi networks.",
                style = MaterialTheme.typography.bodyLarge.copy(lineHeight = 24.sp),
                color = cs.onSurfaceVariant
            )

            Spacer(Modifier.height(16.dp))
        }
    }
}

