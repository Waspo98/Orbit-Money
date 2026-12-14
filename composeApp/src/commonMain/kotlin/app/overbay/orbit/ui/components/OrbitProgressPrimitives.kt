package app.overbay.orbit.ui.components

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.overbay.orbit.theme.OrbitSprings
import app.overbay.orbit.theme.OrbitTheme
import app.overbay.orbit.ui.components.charts.rememberAnimatedFloatSeriesState
import kotlin.math.PI
import kotlin.math.sin

/**
 * Slim pill-shaped progress bar for budget pulse, goal funding, and category limits.
 * Animates fill ratio via [OrbitSprings.FloatSpatialDefault] and status color transitions
 * via [OrbitSprings.ColorEffectsDefault].
 */
@Composable
fun OrbitPillProgressBar(
    percent: Float,
    modifier: Modifier = Modifier,
    overBudget: Boolean = false,
    height: Dp = 10.dp,
    customFillColor: Color? = null,
    trackColor: Color = MaterialTheme.colorScheme.surfaceContainerHigh,
    paceMarkerFraction: Float? = null
) {
    val clampedPercent = percent.coerceIn(0f, 1f)
    val animatedPercent by animateFloatAsState(
        targetValue = clampedPercent,
        animationSpec = OrbitSprings.FloatSpatialDefault,
        label = "orbitPillProgress"
    )
    val targetFillColor = customFillColor ?: when {
        overBudget -> OrbitTheme.colors.expense
        percent >= 0.85f -> OrbitTheme.colors.warning
        else -> MaterialTheme.colorScheme.primary
    }
    val animatedFillColor by animateColorAsState(
        targetValue = targetFillColor,
        animationSpec = OrbitSprings.ColorEffectsDefault,
        label = "orbitPillProgressColor"
    )
    val markerColor = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.72f)

    Box(modifier = modifier.fillMaxWidth().height(height)) {
        LinearProgressIndicator(
            progress = { animatedPercent },
            modifier = Modifier.fillMaxSize().clip(CircleShape),
            color = animatedFillColor,
            trackColor = trackColor,
            strokeCap = StrokeCap.Round,
            gapSize = 0.dp,
            drawStopIndicator = {}
        )
        if (paceMarkerFraction != null) {
            Canvas(modifier = Modifier.fillMaxSize()) {
                drawPaceMarker(
                    fraction = paceMarkerFraction,
                    markerColor = markerColor,
                    overhangPx = 2.dp.toPx()
                )
            }
        }
    }
}

@Immutable
data class OrbitBarSegment(
    val key: Any,
    val fraction: Float,
    val color: Color
)

/**
 * Proportional multi-segment horizontal bar drawn in a single GPU [Canvas] with
 * spring-animated slice widths ([OrbitSprings.FloatSpatialDefault]) and an optional
 * day-of-month pace marker tick.
 */
@Composable
fun OrbitStackedSegmentBar(
    segments: List<OrbitBarSegment>,
    modifier: Modifier = Modifier,
    height: Dp = 8.dp,
    cornerRadius: Dp = 999.dp,
    normalizeToFullWidth: Boolean = false,
    trackColor: Color = MaterialTheme.colorScheme.surfaceContainerHigh,
    paceMarkerFraction: Float? = null
) {
    val rawFractions = if (normalizeToFullWidth) {
        val total = segments.sumOf { it.fraction.coerceAtLeast(0f).toDouble() }.toFloat()
        if (total > 0f) segments.map { it.fraction.coerceAtLeast(0f) / total } else segments.map { 0f }
    } else {
        segments.map { it.fraction.coerceIn(0f, 1f) }
    }
    val animatedState = rememberAnimatedFloatSeriesState(targets = rawFractions)
    val markerColor = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.72f)

    Box(modifier = modifier.fillMaxWidth().height(height)) {
        Canvas(
            modifier = Modifier
                .fillMaxSize()
                .clip(RoundedCornerShape(cornerRadius))
        ) {
            val w = size.width
            val h = size.height
            drawRect(color = trackColor, size = size)

            val animatedFractions = animatedState.sampleInDrawPhase(segments.size)
            var currentX = 0f
            segments.forEachIndexed { index, segment ->
                val frac = animatedFractions.getOrElse(index) { segment.fraction }.coerceAtLeast(0f)
                val sliceWidth = (frac * w).coerceAtMost((w - currentX).coerceAtLeast(0f))
                if (sliceWidth > 0.5f) {
                    drawRect(
                        color = segment.color,
                        topLeft = Offset(currentX, 0f),
                        size = Size(sliceWidth, h)
                    )
                    currentX += sliceWidth
                }
            }
        }
        if (paceMarkerFraction != null) {
            Canvas(modifier = Modifier.fillMaxSize()) {
                drawPaceMarker(
                    fraction = paceMarkerFraction,
                    markerColor = markerColor,
                    overhangPx = 2.dp.toPx()
                )
            }
        }
    }
}

private fun DrawScope.drawPaceMarker(
    fraction: Float,
    markerColor: Color,
    overhangPx: Float
) {
    val x = fraction.coerceIn(0.02f, 0.98f) * size.width
    drawLine(
        color = markerColor,
        start = Offset(x, -overhangPx),
        end = Offset(x, size.height + overhangPx),
        strokeWidth = 2.dp.toPx(),
        cap = StrokeCap.Round
    )
}

/**
 * Material 3 Expressive wavy-spring horizontal progress indicator for high-emphasis goals
 * such as active credit card sign-up bonuses.
 *
 * Sweeps smoothly from `0f` to [percent] on initial mount via [OrbitSprings.spatialSlow],
 * renders an animated M3E sinusoidal wave while in progress, and smoothly flattens into
 * a crisp solid rounded track upon completion.
 */
@Composable
fun OrbitExpressiveProgressBar(
    percent: Float,
    fillColor: Color,
    modifier: Modifier = Modifier,
    trackColor: Color = MaterialTheme.colorScheme.surfaceContainerHigh,
    isComplete: Boolean = false,
    animateOnEnter: Boolean = true,
    height: Dp = 12.dp
) {
    val clampedTarget = percent.coerceIn(0f, 1f)
    var hasEntered by remember { mutableStateOf(!animateOnEnter) }
    LaunchedEffect(Unit) {
        hasEntered = true
    }

    val animatedPercent by animateFloatAsState(
        targetValue = if (hasEntered) clampedTarget else 0f,
        animationSpec = OrbitSprings.spatialSlow(),
        label = "expressiveProgressFill"
    )
    val animatedFillColor by animateColorAsState(
        targetValue = fillColor,
        animationSpec = OrbitSprings.ColorEffectsDefault,
        label = "expressiveProgressColor"
    )

    val showWave = !isComplete && clampedTarget in 0.02f..0.995f
    val waveAmplitudeFactor by animateFloatAsState(
        targetValue = if (showWave) 1f else 0f,
        animationSpec = OrbitSprings.FloatEffectsDefault,
        label = "expressiveWaveAmp"
    )

    val animPhaseState: State<Float>? = if (waveAmplitudeFactor > 0.01f) {
        val infinite = rememberInfiniteTransition(label = "expressiveWavePhase")
        infinite.animateFloat(
            initialValue = 0f,
            targetValue = (2.0 * PI).toFloat(),
            animationSpec = infiniteRepeatable(
                animation = tween(durationMillis = 1900, easing = LinearEasing),
                repeatMode = RepeatMode.Restart
            ),
            label = "expressivePhaseShift"
        )
    } else {
        null
    }

    val density = LocalDensity.current
    val waveStroke = remember(density) {
        Stroke(
            width = with(density) { 4.5.dp.toPx() },
            cap = StrokeCap.Round,
            join = StrokeJoin.Round
        )
    }
    val wavePath = remember { Path() }

    Canvas(
        modifier = modifier
            .fillMaxWidth()
            .height(height)
    ) {
        val phase = animPhaseState?.value ?: 0f
        val strokePx = waveStroke.width
        val halfStroke = strokePx / 2f
        val centerY = size.height / 2f
        val usableWidth = (size.width - strokePx).coerceAtLeast(1f)
        val activeEndX = halfStroke + (usableWidth * animatedPercent.coerceIn(0f, 1f))
        val gapPx = 7.dp.toPx()

        // Remaining recessed track with M3E gap + rounded stop dot
        val trackStartX = if (animatedPercent > 0.005f) {
            (activeEndX + gapPx).coerceAtMost(size.width - halfStroke)
        } else {
            halfStroke
        }
        if (trackStartX < size.width - halfStroke) {
            drawLine(
                color = trackColor,
                start = Offset(trackStartX, centerY),
                end = Offset(size.width - halfStroke, centerY),
                strokeWidth = strokePx,
                cap = StrokeCap.Round
            )
            // M3E end-stop indicator dot
            drawCircle(
                color = animatedFillColor.copy(alpha = 0.65f),
                radius = 2.dp.toPx(),
                center = Offset(size.width - halfStroke, centerY)
            )
        }

        // Active segment: wavy M3E stroke while in progress, flat crisp pill at 100%
        if (animatedPercent > 0.005f) {
            val maxAmpPx = ((size.height - strokePx) / 2f).coerceAtMost(2.5.dp.toPx())
            val ampPx = maxAmpPx * waveAmplitudeFactor
            val wavelengthPx = 22.dp.toPx()

            if (ampPx > 0.25f && activeEndX - halfStroke > 4f) {
                wavePath.rewind()
                val stepPx = 2.dp.toPx().coerceAtLeast(2f)
                var x = halfStroke
                var first = true
                while (x <= activeEndX) {
                    // Gently taper wave near start and active head for clean rounded caps
                    val distFromStart = (x - halfStroke) / 10.dp.toPx()
                    val distFromEnd = (activeEndX - x) / 10.dp.toPx()
                    val edgeTaper = minOf(1f, distFromStart, distFromEnd).coerceIn(0f, 1f)
                    val angle = ((x - halfStroke) / wavelengthPx) * (2.0 * PI).toFloat() - phase
                    val y = centerY + sin(angle) * ampPx * edgeTaper
                    if (first) {
                        wavePath.moveTo(x, y)
                        first = false
                    } else {
                        wavePath.lineTo(x, y)
                    }
                    if (x == activeEndX) break
                    x = (x + stepPx).coerceAtMost(activeEndX)
                }
                drawPath(
                    path = wavePath,
                    color = animatedFillColor,
                    style = waveStroke
                )
            } else {
                drawLine(
                    color = animatedFillColor,
                    start = Offset(halfStroke, centerY),
                    end = Offset(activeEndX, centerY),
                    strokeWidth = strokePx,
                    cap = StrokeCap.Round
                )
            }
        }
    }
}
