package app.overbay.orbit.ui.components

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.HorizontalDivider
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import app.overbay.orbit.theme.OrbitTheme
import app.overbay.orbit.util.DevicePosture

internal fun resolveTabletopTopWeight(
    hingeTopDp: Int,
    containerTopDp: Float,
    availableHeightDp: Float,
    fallbackTopWeight: Float
): Float {
    val raw = if (hingeTopDp > 0 && availableHeightDp > 0f) {
        (hingeTopDp - containerTopDp) / availableHeightDp
    } else {
        fallbackTopWeight
    }
    return raw.coerceIn(0.32f, 0.68f)
}

/**
 * Splits content cleanly across a horizontal hinge crease when a foldable is in Tabletop posture
 * (`HALF_OPENED` + `HORIZONTAL`). The top angled display holds visual content (charts, cards)
 * while the flat bottom surface holds interactive controls (triage buttons, sliders, pickers).
 */
@Composable
fun OrbitTabletopSplitLayout(
    posture: DevicePosture,
    topContent: @Composable BoxScope.() -> Unit,
    bottomContent: @Composable BoxScope.() -> Unit,
    modifier: Modifier = Modifier,
    fallbackTopWeight: Float = 0.48f
) {
    val density = LocalDensity.current
    var containerTopDp by remember { mutableFloatStateOf(0f) }
    val hingeGapDp = posture.hingeSizeDp.dp.coerceAtLeast(18.dp)

    BoxWithConstraints(
        modifier = modifier
            .fillMaxSize()
            .onGloballyPositioned { coords ->
                containerTopDp = coords.positionInWindow().y / density.density
            }
    ) {
        val topWeight = if (posture.isTabletop && posture.hingeTopDp > 0) {
            resolveTabletopTopWeight(
                hingeTopDp = posture.hingeTopDp,
                containerTopDp = containerTopDp,
                availableHeightDp = maxHeight.value,
                fallbackTopWeight = fallbackTopWeight
            )
        } else {
            fallbackTopWeight.coerceIn(0.32f, 0.68f)
        }

        Column(modifier = Modifier.fillMaxSize()) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(topWeight),
                content = topContent
            )
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(hingeGapDp),
                contentAlignment = Alignment.Center
            ) {
                HorizontalDivider(
                    thickness = 1.dp,
                    color = OrbitTheme.colors.cardBorder.copy(alpha = 0.5f)
                )
            }
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f - topWeight),
                content = bottomContent
            )
        }
    }
}
