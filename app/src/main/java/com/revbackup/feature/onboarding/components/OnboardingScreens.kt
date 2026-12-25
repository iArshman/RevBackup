package com.revbackup.app.ui.screens

import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.ContentTransform
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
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
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.revbackup.app.ui.components.*
import com.revbackup.app.ui.theme.DisplayFontFamily
import com.revbackup.app.ui.theme.LocalIsM3Expressive
import com.revbackup.app.ui.theme.emphasizedTypography
import com.revbackup.app.ui.theme.pressBounce
import com.revbackup.app.ui.theme.rememberRevHaptics
import com.revbackup.core.model.EnvironmentOverview
import com.revbackup.core.model.ShizukuStatus
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.cos
import kotlin.math.sin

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
                        cx = size.width + (48f * scale),
                        cy = (68f * scale) - bounceOffset,
                        radius = 132f * scale,
                        amplitude = (7.5f + 3.5f * bgBounce.value) * scale,
                        ripples = 12
                    )
                    val topInnerRing = buildWavyRingPath(
                        cx = size.width + (48f * scale),
                        cy = (68f * scale) - bounceOffset,
                        radius = 88f * scale,
                        amplitude = (5f + 2f * bgBounce.value) * scale,
                        ripples = 10
                    )
                    val bottomRing = buildWavyRingPath(
                        cx = 42f * scale,
                        cy = size.height - (185f * scale) + bounceOffset,
                        radius = 232f * scale,
                        amplitude = (10f + 4f * bgBounce.value) * scale,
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
                    drawPath(path = topRing, color = primaryColor.copy(alpha = 0.36f), style = outerStroke)
                    drawPath(path = topInnerRing, color = secondaryColor.copy(alpha = 0.22f), style = innerStroke)
                    drawPath(path = bottomRing, color = primaryColor.copy(alpha = 0.28f), style = outerStroke)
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
                    M3ExpressiveWavyLinearProgress(
                        progress = rawProgress,
                        color = cs.primary,
                        trackColor = cs.surfaceContainerHighest,
                        strokeWidth = 4.dp,
                        amplitude = 3.2.dp,
                        wavelength = 32.dp,
                        showStopIndicator = true,
                        animated = progressAlpha > 0.01f,
                        flattenAtEnds = false,
                        modifier = Modifier
                            .widthIn(max = 560.dp)
                            .fillMaxWidth()
                            .padding(horizontal = 24.dp)
                            .testTag("onboarding_step_progress")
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
internal fun SetupDockedBottomBar(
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

