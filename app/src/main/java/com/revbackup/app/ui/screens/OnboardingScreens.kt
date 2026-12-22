package com.revbackup.app.ui.screens

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.PowerManager
import android.provider.Settings
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.ContentTransform
import androidx.compose.animation.SizeTransform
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
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.PagerState
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.ArrowForward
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.PlatformTextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.revbackup.app.BuildConfig
import com.revbackup.app.R
import com.revbackup.app.RevFeatureFlags
import com.revbackup.app.ui.components.*
import com.revbackup.app.ui.theme.DisplayFontFamily
import com.revbackup.app.ui.theme.LocalIsM3Expressive
import com.revbackup.app.ui.theme.LocalVaultColors
import com.revbackup.app.ui.theme.emphasizedTypography
import com.revbackup.app.ui.theme.pressBounce
import com.revbackup.app.ui.theme.rememberRevHaptics
import com.revbackup.core.model.EnvironmentOverview
import com.revbackup.core.model.ShizukuStatus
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

private fun groupedItemShape(index: Int, count: Int): RoundedCornerShape = when {
    count <= 1 -> RoundedCornerShape(24.dp)
    index == 0 -> RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp, bottomStart = 4.dp, bottomEnd = 4.dp)
    index == count - 1 -> RoundedCornerShape(topStart = 4.dp, topEnd = 4.dp, bottomStart = 24.dp, bottomEnd = 24.dp)
    else -> RoundedCornerShape(4.dp)
}

@Composable
private fun expressiveGroupItemColor(): Color {
    val cs = MaterialTheme.colorScheme
    return if (isSystemInDarkTheme()) {
        cs.surfaceVariant.copy(alpha = 0.55f)
    } else {
        cs.surfaceContainerLow
    }
}

private data class CollageTileConfig(
    val size: Dp,
    val tint: Color,
    val align: Alignment,
    val rotation: Float,
    val shape: Shape,
    val offsetX: Dp,
    val offsetY: Dp
)

private data class CollageIcon(
    val icon: ImageVector,
    val tintOverride: Color? = null
)

/**
 * PixelMusic-inspired playful icon collage built with Material 3 rounded & circular tiles.
 * Supports subtle tap spring bounce and live tint highlights.
 */
@Composable
private fun SetupIconCollage(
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
private fun AnimatedSineWaveLine(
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

private fun buildWavyRingPath(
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
 * PixelMusic × ViviMusic hybrid 3-step setup wizard:
 * Page 0: Editorial Welcome + interactive wavy ring backdrop + Icon Collage + SineWaveLine
 * Page 1: Permissions (compact Icon Collage + Vivi-style 2.dp ListItem switches)
 * Page 2: Access Mode (Vivi-style morphing ListItem group + live verification card)
 * Docked rounded bottom bar with sliding step label & ONE morphing/rotating action FAB.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SetupWizardScreen(
    currentStep: Int,
    onStepChange: (Int) -> Unit,
    overview: EnvironmentOverview,
    shizukuStatus: ShizukuStatus = ShizukuStatus(),
    onRequestShizukuPermission: () -> Unit = {},
    onSelectMode: (String) -> Unit = {},
    onRecheck: () -> Unit,
    onGrantAllWithPrivilege: (() -> Unit) -> Unit = { it() },
    onSkip: () -> Unit,
    onComplete: (selectedMode: String) -> Unit
) {
    val cs = MaterialTheme.colorScheme
    val haptics = rememberRevHaptics()
    val scope = rememberCoroutineScope()

    val pagerState = rememberPagerState(
        initialPage = currentStep.coerceIn(0, 2),
        pageCount = { 3 }
    )

    // Keep external saved step in sync with swipe position
    LaunchedEffect(pagerState.currentPage) {
        if (pagerState.currentPage != currentStep) {
            onStepChange(pagerState.currentPage)
        }
    }

    // Access mode state hoisted so the docked FAB reflects live detection & readiness
    var selectedMode by rememberSaveable { mutableStateOf<String?>("auto") }
    var isDetecting by remember { mutableStateOf(false) }
    var hasDetectedForMode by rememberSaveable { mutableStateOf<String?>(null) }

    fun runDetectionFor(mode: String) {
        selectedMode = mode
        onSelectMode(mode)
        if (mode == "local") {
            isDetecting = false
            hasDetectedForMode = "local"
            return
        }
        scope.launch {
            isDetecting = true
            hasDetectedForMode = null
            onRecheck()
            delay(450L)
            isDetecting = false
            hasDetectedForMode = mode
        }
    }

    LaunchedEffect(pagerState.currentPage) {
        if (pagerState.currentPage == 2 && hasDetectedForMode == null && selectedMode != null) {
            runDetectionFor(selectedMode ?: "auto")
        }
    }

    val shizukuReady = shizukuStatus.running && shizukuStatus.permissionGranted
    val modeReady = when (selectedMode) {
        "auto" -> true
        "root" -> overview.isRooted
        "shizuku" -> shizukuReady
        "local", "standard" -> true
        else -> false
    }
    val finishEnabled = selectedMode != null && !isDetecting &&
        (selectedMode == "auto" || selectedMode == "local" || modeReady)

    BackHandler(enabled = pagerState.currentPage > 0) {
        haptics.click()
        scope.launch {
            pagerState.animateScrollToPage((pagerState.currentPage - 1).coerceAtLeast(0))
        }
    }

    val bgBounce = remember { Animatable(0f) }
    val welcomeBackdropAlpha = (1f - (pagerState.currentPage + pagerState.currentPageOffsetFraction))
        .coerceIn(0f, 1f)
    val primaryColor = cs.primary
    val secondaryColor = cs.secondary

    fun triggerBgBounce() {
        scope.launch {
            bgBounce.animateTo(
                targetValue = 1f,
                animationSpec = tween(durationMillis = 140, easing = FastOutSlowInEasing)
            )
            bgBounce.animateTo(
                targetValue = 0f,
                animationSpec = spring(
                    dampingRatio = Spring.DampingRatioMediumBouncy,
                    stiffness = Spring.StiffnessLow
                )
            )
        }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(cs.background)
    ) {
        if (welcomeBackdropAlpha > 0.01f) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .graphicsLayer { alpha = welcomeBackdropAlpha }
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(
                            Brush.radialGradient(
                                colors = listOf(primaryColor.copy(alpha = 0.14f), Color.Transparent),
                                radius = 780f
                            )
                        )
                )
                Canvas(modifier = Modifier.fillMaxSize()) {
                    val baseWidth = 390f
                    val scale = if (size.width > size.height) {
                        size.height / baseWidth
                    } else {
                        size.width / baseWidth
                    }
                    val bounceOffset = 42f * scale * bgBounce.value

                    val topRing = buildWavyRingPath(
                        cx = size.width - (60f * scale),
                        cy = (112f * scale) - bounceOffset,
                        radius = 162f * scale,
                        amplitude = (8f + 3.5f * bgBounce.value) * scale,
                        ripples = 12
                    )
                    val topInnerRing = buildWavyRingPath(
                        cx = size.width - (60f * scale),
                        cy = (112f * scale) - bounceOffset,
                        radius = 108f * scale,
                        amplitude = (5f + 2f * bgBounce.value) * scale,
                        ripples = 10
                    )
                    val bottomRing = buildWavyRingPath(
                        cx = 135f * scale,
                        cy = size.height - (210f * scale) + bounceOffset,
                        radius = 276f * scale,
                        amplitude = (12f + 4f * bgBounce.value) * scale,
                        ripples = 14,
                        startAngleDeg = 180f,
                        sweepAngleDeg = 180f,
                        isClosed = false
                    )
                    val outerStroke = Stroke(
                        width = 1.5.dp.toPx(),
                        join = StrokeJoin.Round,
                        cap = StrokeCap.Round
                    )
                    val innerStroke = Stroke(
                        width = 1.dp.toPx(),
                        join = StrokeJoin.Round,
                        cap = StrokeCap.Round
                    )
                    drawPath(path = topRing, color = primaryColor.copy(alpha = 0.45f), style = outerStroke)
                    drawPath(path = topInnerRing, color = secondaryColor.copy(alpha = 0.25f), style = innerStroke)
                    drawPath(path = bottomRing, color = primaryColor.copy(alpha = 0.36f), style = outerStroke)
                }
            }
        }

    Scaffold(
        containerColor = Color.Transparent,
        topBar = {
            Column(modifier = Modifier.fillMaxWidth()) {
                TopAppBar(
                    title = {},
                    navigationIcon = {
                        AnimatedVisibility(
                            visible = pagerState.currentPage > 0,
                            enter = fadeIn(tween(200)),
                            exit = fadeOut(tween(140))
                        ) {
                            IconButton(
                                onClick = {
                                    haptics.click()
                                    scope.launch {
                                        pagerState.animateScrollToPage((pagerState.currentPage - 1).coerceAtLeast(0))
                                    }
                                },
                                modifier = Modifier.testTag("onboarding_back_button")
                            ) {
                                Icon(
                                    imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                                    contentDescription = "Back",
                                    tint = cs.onBackground
                                )
                            }
                        }
                    },
                    actions = {
                        AnimatedVisibility(
                            visible = pagerState.currentPage == 1,
                            enter = fadeIn(tween(200)),
                            exit = fadeOut(tween(140))
                        ) {
                            TextButton(
                                onClick = {
                                    haptics.click()
                                    onSkip()
                                },
                                modifier = Modifier
                                    .defaultMinSize(minHeight = 48.dp)
                                    .padding(end = 8.dp)
                                    .testTag("onboarding_skip_button")
                            ) {
                                Text(
                                    text = "Skip",
                                    fontFamily = DisplayFontFamily,
                                    fontWeight = FontWeight.SemiBold,
                                    color = cs.onSurfaceVariant
                                )
                            }
                        }
                    },
                    colors = TopAppBarDefaults.topAppBarColors(containerColor = Color.Transparent)
                )

                // Real-time swipe-synced slim progress bar (hidden on page 0)
                val rawProgress = ((pagerState.currentPage + pagerState.currentPageOffsetFraction) / 2f)
                    .coerceIn(0f, 1f)
                val progressAlpha by animateFloatAsState(
                    targetValue = if (pagerState.currentPage > 0 || pagerState.currentPageOffsetFraction > 0.05f) 1f else 0f,
                    animationSpec = tween(220),
                    label = "wizard_progress_alpha"
                )
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .alpha(progressAlpha),
                    contentAlignment = Alignment.Center
                ) {
                    LinearProgressIndicator(
                        progress = { rawProgress },
                        modifier = Modifier
                            .widthIn(max = 560.dp)
                            .fillMaxWidth()
                            .padding(horizontal = 24.dp)
                            .height(5.dp)
                            .clip(CircleShape),
                        color = cs.primary,
                        trackColor = cs.surfaceContainerHighest
                    )
                }
            }
        },
        bottomBar = {
            SetupDockedBottomBar(
                pagerState = pagerState,
                isFinishEnabled = finishEnabled,
                isDetecting = isDetecting,
                selectedMode = selectedMode,
                onNextClicked = {
                    haptics.click()
                    scope.launch {
                        pagerState.animateScrollToPage((pagerState.currentPage + 1).coerceAtMost(2))
                    }
                },
                onFinishClicked = {
                    selectedMode?.let { mode ->
                        haptics.confirm()
                        onComplete(mode)
                    }
                }
            )
        }
    ) { innerPadding ->
        HorizontalPager(
            state = pagerState,
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
        ) { page ->
            when (page) {
                0 -> SetupWelcomePage(onBackgroundTap = { triggerBgBounce() })
                1 -> SetupPermissionsPage(
                    isPrivileged = overview.isPrivileged,
                    onGrantAllWithPrivilege = onGrantAllWithPrivilege
                )
                else -> SetupAccessModePage(
                    overview = overview,
                    shizukuStatus = shizukuStatus,
                    selectedMode = selectedMode,
                    isDetecting = isDetecting,
                    hasDetectedForMode = hasDetectedForMode,
                    modeReady = modeReady,
                    onSelectAndDetect = { mode ->
                        haptics.click()
                        runDetectionFor(mode)
                    },
                    onRequestShizukuPermission = {
                        haptics.click()
                        onRequestShizukuPermission()
                        runDetectionFor("shizuku")
                    }
                )
            }
        }
    }
    }
}

/**
 * PixelMusic-inspired docked rounded bottom bar with vertically sliding step label
 * and a single morphing + rotating action FAB (Circle -> Squircle -> Leaf).
 */
@Composable
private fun SetupDockedBottomBar(
    pagerState: PagerState,
    isFinishEnabled: Boolean,
    isDetecting: Boolean,
    selectedMode: String?,
    onNextClicked: () -> Unit,
    onFinishClicked: () -> Unit
) {
    val cs = MaterialTheme.colorScheme
    val isExpressive = LocalIsM3Expressive.current
    val page = pagerState.currentPage
    val isLastPage = page == pagerState.pageCount - 1

    val morphSpec = tween<Dp>(durationMillis = 550, easing = FastOutSlowInEasing)
    val targetCorners = when (page % 3) {
        0 -> listOf(30.dp, 30.dp, 30.dp, 30.dp)
        1 -> listOf(18.dp, 18.dp, 18.dp, 18.dp)
        else -> listOf(14.dp, 30.dp, 30.dp, 14.dp)
    }
    val topStart by animateDpAsState(targetCorners[0], morphSpec, label = "fab_ts")
    val topEnd by animateDpAsState(targetCorners[1], morphSpec, label = "fab_te")
    val bottomStart by animateDpAsState(targetCorners[2], morphSpec, label = "fab_bs")
    val bottomEnd by animateDpAsState(targetCorners[3], morphSpec, label = "fab_be")

    val animatedRotation by animateFloatAsState(
        targetValue = page * 360f,
        animationSpec = tween(durationMillis = 820, easing = FastOutSlowInEasing),
        label = "fab_rotation"
    )

    val actionEnabled = if (isLastPage) isFinishEnabled else true
    val fabContainerColor by animateColorAsState(
        targetValue = if (actionEnabled) cs.primaryContainer else cs.surfaceContainerHighest,
        animationSpec = tween(220),
        label = "fab_bg"
    )
    val fabContentColor by animateColorAsState(
        targetValue = if (actionEnabled) cs.onPrimaryContainer else cs.onSurface.copy(alpha = 0.45f),
        animationSpec = tween(220),
        label = "fab_fg"
    )

    val actionTestTag = when (page) {
        0 -> "onboarding_get_started_button"
        1 -> "onboarding_permissions_continue_button"
        else -> "onboarding_complete_button"
    }

    Surface(
        modifier = Modifier.fillMaxWidth(),
        color = cs.surfaceContainer,
        shadowElevation = 6.dp,
        shape = RoundedCornerShape(topStart = 32.dp, topEnd = 32.dp)
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding(),
            contentAlignment = Alignment.Center
        ) {
            Row(
                modifier = Modifier
                    .widthIn(max = 560.dp)
                    .fillMaxWidth()
                    .padding(start = 24.dp, end = 18.dp, top = 14.dp, bottom = 14.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                AnimatedContent(
                    targetState = Triple(page, isDetecting, isFinishEnabled),
                    modifier = Modifier.weight(1f),
                    transitionSpec = {
                        val forward = targetState.first >= initialState.first
                        if (forward) {
                            (slideInVertically { it } + fadeIn(tween(220))) togetherWith
                                (slideOutVertically { -it } + fadeOut(tween(150)))
                        } else {
                            (slideInVertically { -it } + fadeIn(tween(220))) togetherWith
                                (slideOutVertically { it } + fadeOut(tween(150)))
                        }.using(SizeTransform(clip = false))
                    },
                    label = "setup_step_label"
                ) { (activePage, detecting, ready) ->
                    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        when (activePage) {
                            0 -> {
                                Text(
                                    text = "Let's go",
                                    style = MaterialTheme.typography.titleLarge.copy(
                                        fontFamily = DisplayFontFamily,
                                        fontWeight = FontWeight.Bold
                                    ),
                                    color = cs.primary
                                )
                            }

                            1 -> {
                                Text(
                                    text = "Step 1 of 2",
                                    style = MaterialTheme.typography.titleMedium.copy(
                                        fontFamily = DisplayFontFamily,
                                        fontWeight = FontWeight.SemiBold
                                    ),
                                    color = cs.onSurface
                                )
                                Text(
                                    text = "Grant permissions",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = cs.onSurfaceVariant
                                )
                            }

                            else -> {
                                Text(
                                    text = "Step 2 of 2",
                                    style = MaterialTheme.typography.titleMedium.copy(
                                        fontFamily = DisplayFontFamily,
                                        fontWeight = FontWeight.SemiBold
                                    ),
                                    color = cs.onSurface
                                )
                                Text(
                                    text = when {
                                        detecting -> "Checking ${selectedMode?.replaceFirstChar { it.uppercase() }}..."
                                        ready -> "Ready to launch"
                                        else -> "Action needed"
                                    },
                                    style = MaterialTheme.typography.bodySmall,
                                    color = if (!detecting && ready) cs.primary else cs.onSurfaceVariant
                                )
                            }
                        }
                    }
                }

                Spacer(Modifier.width(12.dp))

                val interaction = remember { MutableInteractionSource() }
                Surface(
                    onClick = { if (isLastPage) onFinishClicked() else onNextClicked() },
                    enabled = actionEnabled,
                    interactionSource = interaction,
                    shape = RoundedCornerShape(
                        topStart = topStart,
                        topEnd = topEnd,
                        bottomStart = bottomStart,
                        bottomEnd = bottomEnd
                    ),
                    color = fabContainerColor,
                    contentColor = fabContentColor,
                    modifier = Modifier
                        .size(60.dp)
                        .rotate(animatedRotation)
                        .pressBounce(interaction, 0.92f)
                        .testTag(actionTestTag)
                ) {
                    Box(
                        modifier = Modifier.rotate(-animatedRotation),
                        contentAlignment = Alignment.Center
                    ) {
                        AnimatedContent(
                            targetState = Triple(isLastPage, isDetecting, isFinishEnabled),
                            transitionSpec = {
                                ContentTransform(
                                    targetContentEnter = fadeIn(tween(200, delayMillis = 60)) + scaleIn(initialScale = 0.85f),
                                    initialContentExit = fadeOut(tween(80)) + scaleOut(targetScale = 0.85f)
                                ).using(SizeTransform(clip = false))
                            },
                            label = "fab_icon_anim"
                        ) { (last, detecting, ready) ->
                            when {
                                last && detecting -> {
                                    if (isExpressive) {
                                        M3ExpressiveLoadingIndicator(size = 24.dp, indicatorColor = cs.primary)
                                    } else {
                                        CircularProgressIndicator(
                                            modifier = Modifier.size(22.dp),
                                            strokeWidth = 2.4.dp,
                                            color = cs.primary
                                        )
                                    }
                                }

                                !last -> {
                                    Icon(
                                        imageVector = Icons.AutoMirrored.Rounded.ArrowForward,
                                        contentDescription = "Next step",
                                        modifier = Modifier.size(26.dp)
                                    )
                                }

                                ready -> {
                                    Icon(
                                        imageVector = Icons.Rounded.Check,
                                        contentDescription = "Finish setup",
                                        modifier = Modifier.size(26.dp)
                                    )
                                }

                                else -> {
                                    Icon(
                                        imageVector = Icons.Rounded.Close,
                                        contentDescription = "Mode not ready",
                                        modifier = Modifier.size(24.dp)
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

/**
 * Page 0: PixelMusic editorial welcome with version badge, playful icon collage & animated sine wave.
 */
@Composable
private fun SetupWelcomePage(
    onBackgroundTap: () -> Unit = {}
) {
    val cs = MaterialTheme.colorScheme
    val editionLabel = "Backup & Restore"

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

            // Connected asymmetric version + mode pill (no theme switcher)
            Row(
                horizontalArrangement = Arrangement.spacedBy(3.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Surface(
                    shape = RoundedCornerShape(topStart = 20.dp, bottomStart = 20.dp, topEnd = 4.dp, bottomEnd = 4.dp),
                    color = cs.surfaceContainerHigh
                ) {
                    Text(
                        text = "v${BuildConfig.VERSION_NAME}",
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 6.dp),
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.Bold,
                        fontFamily = DisplayFontFamily,
                        color = cs.onSurfaceVariant
                    )
                }
                Surface(
                    shape = RoundedCornerShape(topStart = 4.dp, bottomStart = 4.dp, topEnd = 20.dp, bottomEnd = 20.dp),
                    color = cs.primaryContainer
                ) {
                    Text(
                        text = editionLabel,
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 6.dp),
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.SemiBold,
                        fontFamily = DisplayFontFamily,
                        color = cs.onPrimaryContainer
                    )
                }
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

/**
 * Page 1: Compact glowing icon collage + ViviMusic tight 2.dp ListItem permission switches.
 * Notifications are ONLY requested when the user taps the toggle/row.
 */
@Composable
private fun SetupPermissionsPage(
    isPrivileged: Boolean = false,
    onGrantAllWithPrivilege: (() -> Unit) -> Unit = { it() }
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val cs = MaterialTheme.colorScheme
    val vault = LocalVaultColors.current
    val haptics = rememberRevHaptics()
    var resumeTick by remember { mutableIntStateOf(0) }
    var grantingAll by remember { mutableStateOf(false) }

    var hasNotifications by remember {
        mutableStateOf(
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                ContextCompat.checkSelfPermission(
                    context,
                    Manifest.permission.POST_NOTIFICATIONS
                ) == PackageManager.PERMISSION_GRANTED
            } else true
        )
    }

    val notifPermLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        hasNotifications = granted
    }

    var batteryTick by remember { mutableIntStateOf(0) }
    val batteryLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { batteryTick++ }

    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                resumeTick++
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    hasNotifications = ContextCompat.checkSelfPermission(
                        context,
                        Manifest.permission.POST_NOTIFICATIONS
                    ) == PackageManager.PERMISSION_GRANTED
                }
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    val hasAllFiles = remember(resumeTick) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            runCatching { Environment.isExternalStorageManager() }.getOrDefault(false)
        } else {
            ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.WRITE_EXTERNAL_STORAGE
            ) == PackageManager.PERMISSION_GRANTED
        }
    }

    val ignoringBattery = remember(resumeTick, batteryTick) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            runCatching {
                val pm = context.getSystemService(Context.POWER_SERVICE) as? PowerManager
                pm?.isIgnoringBatteryOptimizations(context.packageName) ?: true
            }.getOrDefault(true)
        } else true
    }

    val toggleStorage = {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            runCatching {
                context.startActivity(
                    Intent(
                        Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION,
                        Uri.parse("package:${context.packageName}")
                    ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                )
            }
        }
    }

    val toggleNotifications = {
        if (hasNotifications) {
            runCatching {
                context.startActivity(
                    Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                        .putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                )
            }
        } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            notifPermLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
    }

    val toggleBattery = {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            runCatching {
                batteryLauncher.launch(
                    Intent(
                        Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
                        Uri.parse("package:${context.packageName}")
                    )
                )
            }.onFailure {
                runCatching {
                    batteryLauncher.launch(
                        Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)
                    )
                }
            }
        }
    }

    Box(
        modifier = Modifier.fillMaxSize(),
        contentAlignment = Alignment.TopCenter
    ) {
        Column(
            modifier = Modifier
                .widthIn(max = 560.dp)
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 24.dp, vertical = 12.dp)
        ) {
            Text(
                text = "Permissions",
                fontSize = 30.sp,
                lineHeight = 34.sp,
                fontWeight = FontWeight.Light,
                fontFamily = DisplayFontFamily,
                color = cs.onBackground
            )
            Text(
                text = "needed",
                fontSize = 40.sp,
                lineHeight = 44.sp,
                fontWeight = FontWeight.ExtraBold,
                fontFamily = DisplayFontFamily,
                color = cs.primary
            )

            Spacer(Modifier.height(8.dp))

            Text(
                text = "Grant access below so backups save straight to storage and keep running smoothly.",
                style = MaterialTheme.typography.bodyMedium,
                color = cs.onSurfaceVariant
            )

            Spacer(Modifier.height(10.dp))

            // Compact icon collage whose tiles light up as each permission is granted
            SetupIconCollage(
                height = 126.dp,
                compact = true,
                icons = listOf(
                    CollageIcon(
                        icon = Icons.Rounded.FolderOpen,
                        tintOverride = if (hasAllFiles) vault.verified else cs.onSurfaceVariant
                    ),
                    CollageIcon(
                        icon = Icons.Rounded.NotificationsActive,
                        tintOverride = if (hasNotifications) vault.verified else cs.onSurfaceVariant
                    ),
                    CollageIcon(
                        icon = Icons.Rounded.BatteryChargingFull,
                        tintOverride = if (ignoringBattery) vault.verified else cs.onSurfaceVariant
                    )
                )
            )

            Spacer(Modifier.height(14.dp))

            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                PermissionGroupRow(
                    icon = Icons.Rounded.FolderOpen,
                    title = "Storage access",
                    description = if (hasAllFiles) "Ready to save backups on device storage."
                    else "Store backups safely outside app cache.",
                    checked = hasAllFiles,
                    shape = groupedItemShape(0, 3),
                    onClick = {
                        haptics.click()
                        toggleStorage()
                    }
                )

                PermissionGroupRow(
                    icon = Icons.Rounded.NotificationsActive,
                    title = "Notifications",
                    description = if (hasNotifications) "Live backup progress alerts enabled."
                    else "Progress alerts and completion updates.",
                    checked = hasNotifications,
                    shape = groupedItemShape(1, 3),
                    onClick = {
                        haptics.click()
                        toggleNotifications()
                    }
                )

                PermissionGroupRow(
                    icon = Icons.Rounded.BatteryChargingFull,
                    title = "Unrestricted background",
                    description = if (ignoringBattery) "Large and scheduled backups stay active."
                    else "Optional · Keeps long backups running reliably.",
                    checked = ignoringBattery,
                    shape = groupedItemShape(2, 3),
                    onClick = {
                        haptics.click()
                        toggleBattery()
                    }
                )
            }

            if (isPrivileged) {
                Spacer(Modifier.height(14.dp))
                Button(
                    onClick = {
                        if (!grantingAll) {
                            haptics.click()
                            grantingAll = true
                            onGrantAllWithPrivilege {
                                grantingAll = false
                                resumeTick++
                                batteryTick++
                                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                                    hasNotifications = ContextCompat.checkSelfPermission(
                                        context,
                                        Manifest.permission.POST_NOTIFICATIONS
                                    ) == PackageManager.PERMISSION_GRANTED
                                }
                            }
                        }
                    },
                    enabled = !grantingAll,
                    shape = RoundedCornerShape(18.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 50.dp)
                        .testTag("onboarding_grant_all_privileged")
                ) {
                    if (grantingAll) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(18.dp),
                            strokeWidth = 2.dp,
                            color = cs.onPrimary
                        )
                        Spacer(Modifier.width(10.dp))
                    } else {
                        Icon(
                            imageVector = Icons.Rounded.VerifiedUser,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(Modifier.width(8.dp))
                    }
                    Text(
                        text = "Grant all with Root or Shizuku",
                        fontWeight = FontWeight.SemiBold
                    )
                }
            }

            Spacer(Modifier.height(20.dp))
        }
    }
}

@Composable
private fun PermissionGroupRow(
    icon: ImageVector,
    title: String,
    description: String,
    checked: Boolean,
    shape: RoundedCornerShape,
    onClick: () -> Unit
) {
    val cs = MaterialTheme.colorScheme
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .animateContentSize(),
        shape = shape,
        color = expressiveGroupItemColor()
    ) {
        ListItem(
            modifier = Modifier.clickable(onClick = onClick),
            colors = ListItemDefaults.colors(containerColor = Color.Transparent),
            leadingContent = {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    tint = if (checked) cs.primary else cs.onSurfaceVariant,
                    modifier = Modifier.size(24.dp)
                )
            },
            headlineContent = {
                Text(
                    text = title,
                    fontWeight = FontWeight.SemiBold,
                    color = cs.onSurface
                )
            },
            supportingContent = {
                Text(
                    text = description,
                    color = cs.onSurfaceVariant
                )
            },
            trailingContent = {
                Switch(
                    checked = checked,
                    onCheckedChange = { onClick() },
                    thumbContent = {
                        Icon(
                            imageVector = if (checked) Icons.Rounded.Check else Icons.Rounded.Close,
                            contentDescription = if (checked) "Allowed" else "Not allowed",
                            modifier = Modifier.size(SwitchDefaults.IconSize)
                        )
                    }
                )
            }
        )
    }
}

/**
 * Page 2: Access mode selection & live backend verification in the same clean expressive group style.
 */
@Composable
private fun SetupAccessModePage(
    overview: EnvironmentOverview,
    shizukuStatus: ShizukuStatus,
    selectedMode: String?,
    isDetecting: Boolean,
    hasDetectedForMode: String?,
    modeReady: Boolean,
    onSelectAndDetect: (String) -> Unit,
    onRequestShizukuPermission: () -> Unit
) {
    val cs = MaterialTheme.colorScheme
    val vault = LocalVaultColors.current
    val isExpressive = LocalIsM3Expressive.current
    val shizukuReady = shizukuStatus.running && shizukuStatus.permissionGranted

    Box(
        modifier = Modifier.fillMaxSize(),
        contentAlignment = Alignment.TopCenter
    ) {
        Column(
            modifier = Modifier
                .widthIn(max = 560.dp)
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 24.dp, vertical = 12.dp)
        ) {
            Text(
                text = "Access",
                fontSize = 30.sp,
                lineHeight = 34.sp,
                fontWeight = FontWeight.Light,
                fontFamily = DisplayFontFamily,
                color = cs.onBackground
            )
            Text(
                text = "mode",
                fontSize = 40.sp,
                lineHeight = 44.sp,
                fontWeight = FontWeight.ExtraBold,
                fontFamily = DisplayFontFamily,
                color = cs.primary
            )

            Spacer(Modifier.height(8.dp))

            Text(
                text = "Pick how RevBackup accesses your apps. We verify your selection right away.",
                style = MaterialTheme.typography.bodyMedium,
                color = cs.onSurfaceVariant
            )

            Spacer(Modifier.height(20.dp))

            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                ModeGroupRow(
                    title = "Auto mode",
                    subtitle = "Uses Root or Shizuku when available, or Local mode.",
                    tag = "Recommended",
                    icon = Icons.Rounded.AutoAwesome,
                    selected = selectedMode == "auto",
                    shape = groupedItemShape(0, 4),
                    onClick = { onSelectAndDetect("auto") },
                    testTag = "mode_option_auto"
                )

                ModeGroupRow(
                    title = "Root mode",
                    subtitle = "Full app data, permissions, Wi-Fi and system backups.",
                    tag = "Full access",
                    icon = Icons.Rounded.AdminPanelSettings,
                    selected = selectedMode == "root",
                    shape = groupedItemShape(1, 4),
                    onClick = { onSelectAndDetect("root") },
                    testTag = "mode_option_root"
                )

                ModeGroupRow(
                    title = "Shizuku mode",
                    subtitle = "Silent installs and batch APK backups without root.",
                    tag = "Enhanced",
                    icon = Icons.Rounded.Bolt,
                    selected = selectedMode == "shizuku",
                    shape = groupedItemShape(2, 4),
                    onClick = { onSelectAndDetect("shizuku") },
                    testTag = "mode_option_shizuku"
                )

                ModeGroupRow(
                    title = "Local mode",
                    subtitle = "APKs, messages, contacts, wallpapers and folders.",
                    tag = "No root",
                    icon = Icons.Rounded.PhoneAndroid,
                    selected = selectedMode == "local",
                    shape = groupedItemShape(3, 4),
                    onClick = { onSelectAndDetect("local") },
                    testTag = "mode_option_standard"
                )
            }

            Spacer(Modifier.height(16.dp))

            // Live verification status card
            AnimatedVisibility(visible = selectedMode != null) {
                val mode = selectedMode ?: return@AnimatedVisibility
                val containerColor by animateColorAsState(
                    targetValue = when {
                        isDetecting -> expressiveGroupItemColor()
                        modeReady -> vault.verifiedContainer
                        else -> cs.errorContainer.copy(alpha = 0.72f)
                    },
                    label = "mode_status_bg"
                )
                val contentColor = when {
                    isDetecting -> cs.onSurface
                    modeReady -> vault.onVerifiedContainer
                    else -> cs.onErrorContainer
                }
                Surface(
                    shape = RoundedCornerShape(22.dp),
                    color = containerColor,
                    modifier = Modifier
                        .fillMaxWidth()
                        .animateContentSize()
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 14.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            if (isDetecting) {
                                if (isExpressive) {
                                    M3ExpressiveLoadingIndicator(size = 22.dp, indicatorColor = cs.primary)
                                } else {
                                    CircularProgressIndicator(
                                        modifier = Modifier.size(20.dp),
                                        strokeWidth = 2.2.dp,
                                        color = cs.primary
                                    )
                                }
                            } else {
                                Icon(
                                    imageVector = if (modeReady) Icons.Rounded.CheckCircle else Icons.Rounded.Info,
                                    contentDescription = null,
                                    tint = contentColor,
                                    modifier = Modifier.size(22.dp)
                                )
                            }
                            Column(
                                modifier = Modifier.weight(1f),
                                verticalArrangement = Arrangement.spacedBy(2.dp)
                            ) {
                                val statusTitle = when {
                                    isDetecting -> "Checking ${mode.replaceFirstChar { it.uppercase() }} access..."
                                    mode == "auto" && overview.isRooted ->
                                        "Auto selected Root (${overview.rootBackend.displayName})"
                                    mode == "auto" && shizukuReady ->
                                        "Auto selected Shizuku"
                                    mode == "auto" ->
                                        "Auto selected Local mode"
                                    mode == "root" && overview.isRooted ->
                                        "Root ready (${overview.rootBackend.displayName})"
                                    mode == "root" ->
                                        "Root access not detected"
                                    mode == "shizuku" && modeReady ->
                                        "Shizuku ready"
                                    mode == "shizuku" && shizukuStatus.running ->
                                        "Shizuku permission required"
                                    mode == "shizuku" ->
                                        "Shizuku service not running"
                                    else ->
                                        "Local mode ready"
                                }
                                val statusDesc = when {
                                    isDetecting -> "Verifying permissions and system bridge..."
                                    mode == "auto" && overview.isRooted ->
                                        "Full app data, permissions, and system backups unlocked."
                                    mode == "auto" && shizukuReady ->
                                        "Shizuku bridge active for silent installs & batch jobs."
                                    mode == "auto" ->
                                        "Ready now. Root or Shizuku auto-enables if granted later."
                                    mode == "root" && overview.isRooted ->
                                        "Full app data, permissions, and system backups unlocked."
                                    mode == "root" ->
                                        "Approve RevBackup in your root manager and retry, or use Local mode."
                                    mode == "shizuku" && modeReady ->
                                        "Shizuku bridge verified for silent installs and batch jobs."
                                    mode == "shizuku" && shizukuStatus.running ->
                                        "Grant permission to RevBackup inside Shizuku."
                                    mode == "shizuku" ->
                                        "Start Shizuku first and retry, or use Local mode."
                                    else ->
                                        "Ready for APKs, messages, contacts, wallpapers, and folders."
                                }
                                Text(
                                    text = statusTitle,
                                    style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                                    color = contentColor
                                )
                                Text(
                                    text = statusDesc,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = contentColor.copy(alpha = 0.85f)
                                )
                            }
                        }

                        if (!isDetecting && !modeReady && hasDetectedForMode == mode) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                if (mode == "shizuku" && shizukuStatus.running && !shizukuStatus.permissionGranted) {
                                    Button(
                                        onClick = onRequestShizukuPermission,
                                        shape = CircleShape,
                                        modifier = Modifier
                                            .weight(1f)
                                            .defaultMinSize(minHeight = 48.dp)
                                    ) {
                                        Text("Grant Shizuku", fontWeight = FontWeight.SemiBold)
                                    }
                                } else {
                                    Button(
                                        onClick = { onSelectAndDetect(mode) },
                                        shape = CircleShape,
                                        modifier = Modifier
                                            .weight(1f)
                                            .defaultMinSize(minHeight = 48.dp)
                                    ) {
                                        Icon(Icons.Rounded.Refresh, contentDescription = null, modifier = Modifier.size(16.dp))
                                        Spacer(Modifier.width(6.dp))
                                        Text("Retry", fontWeight = FontWeight.SemiBold)
                                    }
                                }
                                FilledTonalButton(
                                    onClick = { onSelectAndDetect("local") },
                                    shape = CircleShape,
                                    modifier = Modifier
                                        .weight(1f)
                                        .defaultMinSize(minHeight = 48.dp)
                                ) {
                                    Text("Use Local", fontWeight = FontWeight.Medium)
                                }
                            }
                        }
                    }
                }
            }

            Spacer(Modifier.height(20.dp))
        }
    }
}

@Composable
private fun ModeGroupRow(
    title: String,
    subtitle: String,
    tag: String,
    icon: ImageVector,
    selected: Boolean,
    shape: RoundedCornerShape,
    onClick: () -> Unit,
    testTag: String
) {
    val cs = MaterialTheme.colorScheme
    val interaction = remember { MutableInteractionSource() }

    val selectedRadius by animateDpAsState(
        targetValue = if (selected) 24.dp else 0.dp,
        animationSpec = spring(stiffness = Spring.StiffnessMediumLow),
        label = "mode_row_radius"
    )
    val rowColor by animateColorAsState(
        targetValue = if (selected) cs.primaryContainer else expressiveGroupItemColor(),
        animationSpec = tween(200),
        label = "mode_row_color"
    )
    val contentTint = if (selected) cs.onPrimaryContainer else cs.onSurface
    val subtleTint = if (selected) cs.onPrimaryContainer.copy(alpha = 0.8f) else cs.onSurfaceVariant

    Surface(
        onClick = onClick,
        interactionSource = interaction,
        shape = if (selected) RoundedCornerShape(selectedRadius) else shape,
        color = rowColor,
        modifier = Modifier
            .fillMaxWidth()
            .pressBounce(interaction, 0.985f)
            .animateContentSize()
            .testTag(testTag)
    ) {
        ListItem(
            colors = ListItemDefaults.colors(containerColor = Color.Transparent),
            leadingContent = {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    tint = if (selected) cs.primary else cs.onSurfaceVariant,
                    modifier = Modifier.size(24.dp)
                )
            },
            headlineContent = {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text(
                        text = title,
                        fontWeight = FontWeight.SemiBold,
                        color = contentTint,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = tag,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = if (selected) cs.primary else cs.onSurfaceVariant
                    )
                }
            },
            supportingContent = {
                Text(
                    text = subtitle,
                    color = subtleTint
                )
            },
            trailingContent = {
                RadioButton(
                    selected = selected,
                    onClick = onClick
                )
            }
        )
    }
}
