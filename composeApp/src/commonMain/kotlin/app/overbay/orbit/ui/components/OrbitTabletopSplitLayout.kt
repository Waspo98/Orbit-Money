package app.overbay.orbit.ui.components

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.HorizontalDivider
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import app.overbay.orbit.theme.OrbitTheme
import app.overbay.orbit.util.DevicePosture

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
    val topWeight = (posture.tabletopTopFraction ?: fallbackTopWeight).coerceIn(0.32f, 0.68f)
    val hingeGapDp = posture.hingeSizeDp.dp.coerceAtLeast(18.dp)

    Column(modifier = modifier.fillMaxSize()) {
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
