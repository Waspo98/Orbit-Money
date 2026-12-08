package app.overbay.orbit.ui.cardperks

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Star
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.overbay.orbit.domain.CreditCardStrategyEngine
import app.overbay.orbit.domain.SubProgressSummary
import app.overbay.orbit.domain.SubTrackerStatus
import app.overbay.orbit.theme.OrbitTheme
import app.overbay.orbit.theme.TabularNumStyle
import kotlin.math.PI
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * Active SUB filter shared by the top Spotlight Card and Card Wallet badges.
 *
 * - Always hides dismissed celebrations and expired bonuses.
 * - Keeps in-progress (`ON_TRACK` / `AT_RISK`) bonuses visible.
 * - Keeps `SPEND_MET` and `RECEIVED` bonuses visible in celebratory mode while inside
 *   the SUB earn window + 30-day payout grace window (`daysRemaining >= -30`).
 */
internal fun isActiveSubForTracker(sub: SubProgressSummary): Boolean {
    if (sub.celebrationDismissed) return false
    val withinGraceWindow = (sub.daysRemaining ?: 0) >= -CreditCardStrategyEngine.SUB_PAYOUT_GRACE_DAYS
    return when (sub.status) {
        SubTrackerStatus.ON_TRACK, SubTrackerStatus.AT_RISK -> true
        SubTrackerStatus.SPEND_MET, SubTrackerStatus.RECEIVED -> withinGraceWindow
        SubTrackerStatus.EXPIRED -> false
    }
}

internal fun isCelebratingSub(status: SubTrackerStatus): Boolean =
    status == SubTrackerStatus.SPEND_MET || status == SubTrackerStatus.RECEIVED

internal data class SubProgressPalette(
    val barColor: Color,
    val containerColor: Color,
    val onContainerColor: Color
)

@Composable
internal fun rememberSubProgressPalette(
    progressRatio: Float,
    status: SubTrackerStatus
): SubProgressPalette {
    val orbit = OrbitTheme.colors
    val scheme = MaterialTheme.colorScheme
    return when {
        isCelebratingSub(status) || progressRatio >= 0.80f -> SubProgressPalette(
            barColor = orbit.income,
            containerColor = orbit.incomeContainer,
            onContainerColor = orbit.onIncomeContainer
        )
        progressRatio >= 0.40f -> SubProgressPalette(
            barColor = scheme.primary,
            containerColor = scheme.primaryContainer,
            onContainerColor = scheme.onPrimaryContainer
        )
        else -> SubProgressPalette(
            barColor = orbit.warning,
            containerColor = orbit.warningContainer,
            onContainerColor = orbit.onWarningContainer
        )
    }
}

/**
 * Prominent progress-colored badge shown on Card Wallet tiles for actively tracked SUBs.
 */
@Composable
internal fun ActiveSubWalletBadge(
    progressRatio: Float,
    status: SubTrackerStatus,
    modifier: Modifier = Modifier
) {
    val palette = rememberSubProgressPalette(progressRatio, status)
    val isEarned = status == SubTrackerStatus.RECEIVED
    val isSpendMet = status == SubTrackerStatus.SPEND_MET
    val pct = (progressRatio * 100f).roundToInt().coerceIn(0, 100)
    val label = when {
        isEarned -> "SUB Earned!"
        isSpendMet -> "SUB Spend Met"
        else -> "SUB $pct%"
    }
    val icon = if (isCelebratingSub(status)) Icons.Filled.CheckCircle else Icons.Filled.Star

    Surface(
        shape = CircleShape,
        color = palette.containerColor,
        border = BorderStroke(1.dp, palette.barColor.copy(alpha = 0.5f)),
        modifier = modifier
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 9.dp, vertical = 3.5.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = palette.onContainerColor,
                modifier = Modifier.size(12.5.dp)
            )
            Text(
                text = label,
                style = TabularNumStyle.copy(
                    fontSize = 11.5.sp,
                    fontWeight = FontWeight.Bold
                ),
                color = palette.onContainerColor,
                maxLines = 1
            )
        }
    }
}

/**
 * Lightweight 60fps Canvas celebration backdrop with gently drifting confetti ribbons
 * and a soft shimmer sweep across unlocked/earned welcome bonus cards.
 */
@Composable
internal fun SubCelebrationBackdrop(
    accentColor: Color,
    modifier: Modifier = Modifier
) {
    val primary = MaterialTheme.colorScheme.primary
    val tertiary = MaterialTheme.colorScheme.tertiary
    val warning = OrbitTheme.colors.warning
    val palette = remember(accentColor, primary, tertiary, warning) {
        listOf(accentColor, primary, warning, tertiary)
    }

    val infinite = rememberInfiniteTransition(label = "subCelebration")
    val progress by infinite.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 4800, easing = LinearEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "confettiLoop"
    )
    val shimmer by infinite.animateFloat(
        initialValue = -0.4f,
        targetValue = 1.4f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 3200, easing = LinearEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "celebrationShimmer"
    )

    Canvas(modifier = modifier) {
        val w = size.width
        val h = size.height

        val sweepX = w * shimmer
        drawRect(
            brush = Brush.linearGradient(
                colors = listOf(
                    Color.Transparent,
                    accentColor.copy(alpha = 0.09f),
                    Color.Transparent
                ),
                start = Offset(sweepX - w * 0.35f, 0f),
                end = Offset(sweepX + w * 0.35f, h)
            )
        )

        for (i in 0 until 14) {
            val baseX = ((i * 73 + 19) % 100) / 100f
            val baseY = ((i * 41 + 7) % 100) / 100f
            val speed = 0.85f + (i % 3) * 0.2f
            val yFrac = (baseY + progress * speed) % 1f
            val sway = sin((progress * 2.0 * PI + i * 1.1)).toFloat() * 6.dp.toPx()
            val x = (baseX * w + sway).coerceIn(4f, (w - 4f).coerceAtLeast(4f))
            val y = yFrac * h
            val color = palette[i % palette.size].copy(alpha = 0.32f)
            val angle = (progress * 360f * (if (i % 2 == 0) 1f else -1f) + i * 29f) % 360f

            if (i % 3 == 0) {
                drawCircle(color = color, radius = 2.6.dp.toPx(), center = Offset(x, y))
            } else {
                rotate(degrees = angle, pivot = Offset(x, y)) {
                    drawRoundRect(
                        color = color,
                        topLeft = Offset(x - 3.5.dp.toPx(), y - 1.5.dp.toPx()),
                        size = Size(7.dp.toPx(), 3.dp.toPx()),
                        cornerRadius = CornerRadius(1.5.dp.toPx(), 1.5.dp.toPx())
                    )
                }
            }
        }
    }
}
