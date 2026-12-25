package com.revbackup.app.ui.components

import android.graphics.Matrix
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.asComposePath
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.graphics.shapes.CornerRounding
import androidx.graphics.shapes.Morph
import androidx.graphics.shapes.RoundedPolygon
import androidx.graphics.shapes.circle
import androidx.graphics.shapes.pill
import androidx.graphics.shapes.pillStar
import androidx.graphics.shapes.rectangle
import androidx.graphics.shapes.star
import androidx.graphics.shapes.toPath
import com.revbackup.app.ui.theme.LocalMotionBudget
import com.revbackup.app.ui.theme.LocalRevMotionScheme
import com.revbackup.app.ui.theme.MotionBudget
import com.revbackup.app.ui.theme.RevMotion
import kotlinx.coroutines.delay
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

// ============================================================================
// 1. Google Material 3 Expressive Shape Library (androidx.graphics.shapes)
//    Used ONLY on visual/emblem/loading/avatar elements — NEVER on text-heavy cards.
// ============================================================================

enum class M3ShapeKind {
    CIRCLE,
    SOFT_BURST,
    COOKIE_4_SIDED,
    COOKIE_7_SIDED,
    COOKIE_9_SIDED,
    COOKIE_12_SIDED,
    CLOVER_4_LEAF,
    CLOVER_8_LEAF,
    SUNNY,
    PENTAGON,
    GEM,
    PILL,
    OVAL,
    SQUIRCLE,
    ARCH
}

internal fun buildM3RoundedPolygon(kind: M3ShapeKind): RoundedPolygon {
    val poly = when (kind) {
        M3ShapeKind.CIRCLE -> RoundedPolygon.circle(numVertices = 12, radius = 1f)
        M3ShapeKind.SOFT_BURST -> RoundedPolygon.star(
            numVerticesPerRadius = 10,
            radius = 1f,
            innerRadius = 0.78f,
            rounding = CornerRounding(radius = 0.24f)
        )
        M3ShapeKind.COOKIE_4_SIDED -> RoundedPolygon.star(
            numVerticesPerRadius = 4,
            radius = 1f,
            innerRadius = 0.72f,
            rounding = CornerRounding(radius = 0.36f)
        )
        M3ShapeKind.COOKIE_7_SIDED -> RoundedPolygon.star(
            numVerticesPerRadius = 7,
            radius = 1f,
            innerRadius = 0.78f,
            rounding = CornerRounding(radius = 0.28f)
        )
        M3ShapeKind.COOKIE_9_SIDED -> RoundedPolygon.star(
            numVerticesPerRadius = 9,
            radius = 1f,
            innerRadius = 0.80f,
            rounding = CornerRounding(radius = 0.26f)
        )
        M3ShapeKind.COOKIE_12_SIDED -> RoundedPolygon.star(
            numVerticesPerRadius = 12,
            radius = 1f,
            innerRadius = 0.82f,
            rounding = CornerRounding(radius = 0.22f)
        )
        M3ShapeKind.CLOVER_4_LEAF -> RoundedPolygon.star(
            numVerticesPerRadius = 4,
            radius = 1f,
            innerRadius = 0.56f,
            rounding = CornerRounding(radius = 0.42f)
        )
        M3ShapeKind.CLOVER_8_LEAF -> RoundedPolygon.star(
            numVerticesPerRadius = 8,
            radius = 1f,
            innerRadius = 0.70f,
            rounding = CornerRounding(radius = 0.32f)
        )
        M3ShapeKind.SUNNY -> RoundedPolygon.star(
            numVerticesPerRadius = 8,
            radius = 1f,
            innerRadius = 0.76f,
            rounding = CornerRounding(radius = 0.16f)
        )
        M3ShapeKind.PENTAGON -> RoundedPolygon(
            numVertices = 5,
            radius = 1f,
            rounding = CornerRounding(radius = 0.30f)
        )
        M3ShapeKind.GEM -> RoundedPolygon(
            numVertices = 6,
            radius = 1f,
            rounding = CornerRounding(radius = 0.22f)
        )
        M3ShapeKind.PILL -> RoundedPolygon.pill(width = 1.92f, height = 1.32f)
        M3ShapeKind.OVAL -> RoundedPolygon.pillStar(
            width = 1.85f,
            height = 1.45f,
            numVerticesPerRadius = 8,
            innerRadiusRatio = 0.96f,
            rounding = CornerRounding(radius = 0.4f)
        )
        M3ShapeKind.SQUIRCLE -> RoundedPolygon.rectangle(
            width = 1.82f,
            height = 1.82f,
            rounding = CornerRounding(radius = 0.55f)
        )
        M3ShapeKind.ARCH -> RoundedPolygon(
            numVertices = 4,
            radius = 1f,
            perVertexRounding = listOf(
                CornerRounding(0.24f),
                CornerRounding(0.24f),
                CornerRounding(0.75f),
                CornerRounding(0.75f)
            )
        )
    }
    return poly.normalized()
}

/**
 * M3 Expressive Polygon Emblem / Avatar using authentic shapes from the 35-shape library.
 * Smoothly morphs between [restShape] and [activeShape] with expressive spatial spring physics.
 */
@Composable
fun M3ExpressiveShapeBadge(
    icon: ImageVector,
    shapeKind: M3ShapeKind,
    containerColor: Color,
    iconTint: Color,
    modifier: Modifier = Modifier,
    size: Dp = 44.dp,
    iconSize: Dp = 20.dp,
    activeShapeKind: M3ShapeKind = M3ShapeKind.CIRCLE,
    morphed: Boolean = false,
    contentDescription: String? = null
) {
    val budget = LocalMotionBudget.current
    val scheme = LocalRevMotionScheme.current
    val animatedContainer by animateColorAsState(
        targetValue = containerColor,
        animationSpec = scheme.defaultEffects(),
        label = "m3_shape_badge_bg"
    )
    val animatedTint by animateColorAsState(
        targetValue = iconTint,
        animationSpec = scheme.defaultEffects(),
        label = "m3_shape_badge_tint"
    )
    val morphFrac by animateFloatAsState(
        targetValue = if (morphed && budget != MotionBudget.Paused) 1f else 0f,
        animationSpec = scheme.fastSpatial(),
        label = "m3_shape_badge_morph"
    )
    val polyA = remember(shapeKind) { buildM3RoundedPolygon(shapeKind) }
    val polyB = remember(activeShapeKind) { buildM3RoundedPolygon(activeShapeKind) }
    val morph = remember(polyA, polyB) { Morph(polyA, polyB) }
    val path = remember { android.graphics.Path() }
    val matrix = remember { Matrix() }

    Box(
        modifier = modifier.size(size),
        contentAlignment = Alignment.Center
    ) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            val dim = this.size.minDimension * 0.94f
            path.reset()
            morph.toPath(morphFrac.coerceIn(0f, 1f), path)
            matrix.reset()
            matrix.setScale(dim, dim)
            matrix.postTranslate((this.size.width - dim) / 2f, (this.size.height - dim) / 2f)
            path.transform(matrix)
            drawPath(path = path.asComposePath(), color = animatedContainer)
        }
        Icon(
            imageVector = icon,
            contentDescription = contentDescription,
            tint = animatedTint,
            modifier = Modifier.size(iconSize)
        )
    }
}

// ============================================================================
// 2. M3 Expressive Loading Indicator (May 2025 official spec)
//    Token geometry: ContainerHeight/Width = 48.dp (CircleShape), ActiveSize = 38.dp
//    Continuously morphs & rotates across 7 iconic M3 Expressive shapes!
// ============================================================================

private val LoadingSequenceShapes = listOf(
    M3ShapeKind.SOFT_BURST,
    M3ShapeKind.COOKIE_9_SIDED,
    M3ShapeKind.PENTAGON,
    M3ShapeKind.PILL,
    M3ShapeKind.SUNNY,
    M3ShapeKind.COOKIE_4_SIDED,
    M3ShapeKind.OVAL
)

@Composable
fun M3ExpressiveLoadingIndicator(
    modifier: Modifier = Modifier,
    contained: Boolean = false,
    size: Dp = if (contained) 48.dp else 38.dp,
    indicatorColor: Color = MaterialTheme.colorScheme.primary,
    containerColor: Color = MaterialTheme.colorScheme.primaryContainer
) {
    val budget = LocalMotionBudget.current
    val scheme = LocalRevMotionScheme.current
    val polygons = remember { LoadingSequenceShapes.map { buildM3RoundedPolygon(it) } }
    val morphs = remember(polygons) {
        List(polygons.size) { idx ->
            Morph(polygons[idx], polygons[(idx + 1) % polygons.size])
        }
    }

    var currentIndex by remember { mutableIntStateOf(0) }
    val morphProgress = remember { Animatable(0f) }

    LaunchedEffect(budget) {
        if (budget == MotionBudget.Paused) {
            morphProgress.snapTo(0f)
            return@LaunchedEffect
        }
        while (true) {
            morphProgress.snapTo(0f)
            morphProgress.animateTo(
                targetValue = 1f,
                animationSpec = scheme.defaultSpatial()
            )
            currentIndex = (currentIndex + 1) % morphs.size
            delay(140L)
        }
    }

    val rotationDeg = if (budget != MotionBudget.Paused) {
        val infinite = rememberInfiniteTransition(label = "m3_loader_rot")
        val rot by infinite.animateFloat(
            initialValue = 0f,
            targetValue = 360f,
            animationSpec = infiniteRepeatable(
                animation = tween(durationMillis = 4600, easing = LinearEasing),
                repeatMode = RepeatMode.Restart
            ),
            label = "m3_loader_angle"
        )
        rot
    } else {
        0f
    }

    val androidPath = remember { android.graphics.Path() }
    val matrix = remember { Matrix() }
    val activeSize = if (contained) size * (38f / 48f) else size

    Box(
        modifier = modifier
            .size(size)
            .then(
                if (contained) Modifier.clip(CircleShape).background(containerColor) else Modifier
            ),
        contentAlignment = Alignment.Center
    ) {
        Canvas(modifier = Modifier.size(activeSize)) {
            val dim = this.size.minDimension * 0.88f
            val activeMorph = morphs[currentIndex % morphs.size]
            androidPath.reset()
            activeMorph.toPath(morphProgress.value.coerceIn(0f, 1f), androidPath)
            matrix.reset()
            matrix.setScale(dim, dim)
            matrix.postTranslate((this.size.width - dim) / 2f, (this.size.height - dim) / 2f)
            androidPath.transform(matrix)
            rotate(degrees = rotationDeg, pivot = center) {
                drawPath(path = androidPath.asComposePath(), color = indicatorColor)
            }
        }
    }
}

// ============================================================================
// 3. M3 Expressive Wavy Linear & Circular Progress Indicators (Aug 2024 tokens)
//    Linear: ActiveThickness=4dp, WaveAmp=3dp, Wavelength=40dp (20dp indet),
//            TrackActiveSpace=4dp, StopSize=4dp rounded dot at track end.
//    Circular: Size=48dp, ActiveThickness=4dp, WaveAmp=1.6dp, Wavelength=15dp, Gap=4dp.
// ============================================================================

@Composable
fun M3ExpressiveWavyLinearProgress(
    progress: Float?,
    modifier: Modifier = Modifier,
    color: Color = MaterialTheme.colorScheme.primary,
    trackColor: Color = MaterialTheme.colorScheme.secondaryContainer,
    strokeWidth: Dp = 4.dp,
    amplitude: Dp = 3.dp,
    wavelength: Dp = if (progress == null) 20.dp else 40.dp,
    showStopIndicator: Boolean = true,
    animated: Boolean = true,
    flattenAtEnds: Boolean = true
) {
    val budget = LocalMotionBudget.current
    val scheme = LocalRevMotionScheme.current
    val isIndeterminate = progress == null
    val clampedTarget = (progress ?: 0.42f).coerceIn(0f, 1f)
    val smoothProgress by animateFloatAsState(
        targetValue = clampedTarget,
        animationSpec = scheme.defaultSpatial(),
        label = "m3_wavy_linear_prog"
    )

    // Authentic M3 Expressive behavior: wave flattens smoothly at 0% and 100%
    val targetAmpFraction = when {
        isIndeterminate -> 1f
        clampedTarget <= 0.01f -> 0f
        flattenAtEnds && clampedTarget >= 0.99f -> 0f
        else -> 1f
    }
    val ampFraction by animateFloatAsState(
        targetValue = targetAmpFraction,
        animationSpec = scheme.defaultSpatial(),
        label = "m3_wavy_amp_collapse"
    )

    val phase = if (animated && budget != MotionBudget.Paused) {
        val infinite = rememberInfiniteTransition(label = "m3_wavy_linear_phase")
        val shift by infinite.animateFloat(
            initialValue = 0f,
            targetValue = (2f * PI).toFloat(),
            animationSpec = infiniteRepeatable(
                animation = tween(durationMillis = 1200, easing = LinearEasing),
                repeatMode = RepeatMode.Restart
            ),
            label = "m3_wave_shift"
        )
        shift
    } else 0f

    val indetOffset = if (isIndeterminate && budget != MotionBudget.Paused) {
        val infinite = rememberInfiniteTransition(label = "m3_wavy_indet")
        val off by infinite.animateFloat(
            initialValue = -0.35f,
            targetValue = 1.05f,
            animationSpec = infiniteRepeatable(
                animation = tween(durationMillis = 1450, easing = LinearEasing),
                repeatMode = RepeatMode.Restart
            ),
            label = "m3_indet_off"
        )
        off
    } else 0f

    val canvasHeight = (amplitude * 2 + strokeWidth + 2.dp).coerceAtLeast(10.dp)
    Canvas(
        modifier = modifier
            .fillMaxWidth()
            .height(canvasHeight)
    ) {
        val strokePx = strokeWidth.toPx()
        val gapPx = 4.dp.toPx()
        val stopRadius = strokePx / 2f
        val maxAmpPx = amplitude.toPx().coerceAtMost((size.height - strokePx) / 2f) * ampFraction
        val centerY = size.height / 2f
        val wavePx = wavelength.toPx().coerceAtLeast(12f)

        val segStart = if (isIndeterminate) (indetOffset * size.width).coerceIn(0f, size.width) else 0f
        val segEnd = if (isIndeterminate) ((indetOffset + 0.38f) * size.width).coerceIn(0f, size.width) else (size.width * smoothProgress)

        // Inactive leading track (indeterminate only)
        if (isIndeterminate && segStart > gapPx + strokePx) {
            drawLine(
                color = trackColor,
                start = Offset(stopRadius, centerY),
                end = Offset((segStart - gapPx).coerceAtLeast(stopRadius), centerY),
                strokeWidth = strokePx,
                cap = StrokeCap.Round
            )
        }

        // Inactive trailing track with 4dp TrackActiveSpace gap
        val trailingStart = if (segEnd > 1f) (segEnd + gapPx).coerceAtMost(size.width - stopRadius) else stopRadius
        if (trailingStart < size.width - stopRadius) {
            drawLine(
                color = trackColor,
                start = Offset(trailingStart, centerY),
                end = Offset(size.width - stopRadius, centerY),
                strokeWidth = strokePx,
                cap = StrokeCap.Round
            )
        }

        // Stop indicator dot (exact M3 Expressive 4dp StopSize at trailing end of determinate track)
        if (showStopIndicator && !isIndeterminate && clampedTarget < 0.985f) {
            drawCircle(
                color = color,
                radius = stopRadius,
                center = Offset(size.width - stopRadius, centerY)
            )
        }

        // Active sinusoidal wavy stroke
        if (segEnd - segStart > 2f) {
            val path = Path()
            val step = 2.dp.toPx().coerceAtLeast(2f)
            var x = segStart.coerceAtLeast(stopRadius)
            val endX = segEnd.coerceAtMost(size.width - stopRadius)
            var first = true
            while (x <= endX) {
                val distStart = x - segStart
                val distEnd = endX - x
                val env = minOf(distStart / 8f, distEnd / 8f, 1f).coerceIn(0f, 1f)
                val y = centerY + sin((x / wavePx) * 2f * PI.toFloat() - phase) * maxAmpPx * env
                if (first) {
                    path.moveTo(x, y)
                    first = false
                } else {
                    path.lineTo(x, y)
                }
                x += step
            }
            path.lineTo(endX, centerY)
            drawPath(
                path = path,
                color = color,
                style = Stroke(width = strokePx, cap = StrokeCap.Round, join = StrokeJoin.Round)
            )
        }
    }
}

@Composable
fun M3ExpressiveWavyCircularProgress(
    progress: Float?,
    modifier: Modifier = Modifier,
    size: Dp = 48.dp,
    color: Color = MaterialTheme.colorScheme.primary,
    trackColor: Color = MaterialTheme.colorScheme.secondaryContainer,
    strokeWidth: Dp = 4.dp,
    amplitude: Dp = 1.8.dp,
    wavelength: Dp = 15.dp,
    animated: Boolean = true
) {
    val budget = LocalMotionBudget.current
    val scheme = LocalRevMotionScheme.current
    val isIndeterminate = progress == null
    val smoothProgress by animateFloatAsState(
        targetValue = (progress ?: 0.65f).coerceIn(0.02f, 1f),
        animationSpec = scheme.defaultSpatial(),
        label = "m3_wavy_circ_prog"
    )
    val spinDeg = if (animated && budget != MotionBudget.Paused) {
        val infinite = rememberInfiniteTransition(label = "m3_wavy_circ_spin")
        val deg by infinite.animateFloat(
            initialValue = 0f,
            targetValue = 360f,
            animationSpec = infiniteRepeatable(
                animation = tween(durationMillis = if (isIndeterminate) 1400 else 3600, easing = LinearEasing),
                repeatMode = RepeatMode.Restart
            ),
            label = "m3_wavy_circ_angle"
        )
        deg
    } else 0f

    Canvas(modifier = modifier.size(size)) {
        val strokePx = strokeWidth.toPx()
        val ampPx = amplitude.toPx()
        val radius = (this.size.minDimension / 2f) - strokePx - ampPx
        val cx = this.size.width / 2f
        val cy = this.size.height / 2f
        val circumference = (2f * PI.toFloat() * radius).coerceAtLeast(1f)
        val waveCount = (circumference / wavelength.toPx().coerceAtLeast(8f)).toInt().coerceIn(8, 24)
        val gapDeg = ((4.dp.toPx() + strokePx) / circumference) * 360f
        val startAngleDeg = if (isIndeterminate) spinDeg - 90f else -90f
        val sweepDeg = (360f * smoothProgress).coerceIn(8f, 360f)

        // Inactive circular track with 4dp gap on both ends
        val trackSweep = (360f - sweepDeg - gapDeg * 2f).coerceAtLeast(0f)
        if (trackSweep > 2f) {
            drawArc(
                color = trackColor,
                startAngle = startAngleDeg + sweepDeg + gapDeg,
                sweepAngle = trackSweep,
                useCenter = false,
                topLeft = Offset(cx - radius, cy - radius),
                size = Size(radius * 2f, radius * 2f),
                style = Stroke(width = strokePx, cap = StrokeCap.Round)
            )
        }

        // Active sinusoidal wavy circular arc
        val steps = (sweepDeg * 1.4f).toInt().coerceIn(24, 360)
        val phaseRad = (spinDeg / 360f) * 2f * PI.toFloat() * 2f
        val activePath = Path()
        for (i in 0..steps) {
            val frac = i.toFloat() / steps
            val angleDeg = startAngleDeg + sweepDeg * frac
            val angleRad = angleDeg * (PI.toFloat() / 180f)
            val env = minOf(frac * 10f, (1f - frac) * 10f, 1f).coerceIn(0f, 1f)
            val r = radius + sin(angleRad * waveCount - phaseRad) * ampPx * env
            val px = cx + r * cos(angleRad)
            val py = cy + r * sin(angleRad)
            if (i == 0) activePath.moveTo(px, py) else activePath.lineTo(px, py)
        }
        drawPath(
            path = activePath,
            color = color,
            style = Stroke(width = strokePx, cap = StrokeCap.Round, join = StrokeJoin.Round)
        )
    }
}

