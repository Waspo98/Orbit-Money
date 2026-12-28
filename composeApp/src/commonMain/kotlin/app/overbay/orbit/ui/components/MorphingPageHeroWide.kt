package app.overbay.orbit.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.overbay.orbit.theme.OrbitTheme
import kotlin.math.abs

internal class HeroCoordinatesHolder {
    var value: LayoutCoordinates? = null
    var rootX by mutableFloatStateOf(0f)
}

internal class HeroMetricsHolder(
    var textBlockHeightPx: Float,
    var titleTopInColumnPx: Float,
    var titleHeightPx: Float,
    var rawTitleWidthPx: Float
)

@Composable
internal fun Modifier.rememberOrbitHeroBackdrop(
    scrollState: HeroScrollState?,
    maxElevationPx: Float,
    coordinator: CanopyTransitionCoordinator?,
    screenKeyId: Any?,
    heroCoordinates: HeroCoordinatesHolder
): Modifier {
    val canopyColors = OrbitTheme.colors
    return this
        .let { if (scrollState != null) it.heroWheelExpandFallback(scrollState) else it }
        .stationaryCanopyBackdrop(
            canopyStart = canopyColors.canopyStart,
            canopyMid = canopyColors.canopyMid,
            canopyEnd = canopyColors.canopyEnd,
            canopyGlow = canopyColors.canopyGlow,
            elevationPxProvider = { (scrollState?.collapseFraction ?: 0f) * maxElevationPx },
            coordinator = coordinator,
            screenKeyId = screenKeyId,
            getHeroCoordinates = {
                @Suppress("UNUSED_VARIABLE")
                val trackedRootX = heroCoordinates.rootX
                heroCoordinates.value
            },
            setHeroCoordinates = { coords ->
                heroCoordinates.value = coords
                val rootX = coords.positionInRoot().x
                if (abs(rootX - heroCoordinates.rootX) > 0.01f) {
                    heroCoordinates.rootX = rootX
                }
            }
        )
}

/**
 * Sleeker single-row canopy rendered on unfolded foldables and tablets when no custom
 * [MorphingPageHero] `morphingContent` or `heroContent` slot is used. Reclaims ~60dp
 * vertically above the fold while preserving the seamless emerald canopy backdrop and
 * any [persistentBottomBar] strip below.
 */
@Composable
internal fun ColumnScope.WideSingleRowCanopy(
    title: String,
    collapsedTitle: String?,
    subtitle: String?,
    scrollState: HeroScrollState?,
    minBarHeightPx: Float,
    contentAlpha: Float,
    actions: @Composable RowScope.() -> Unit,
    canopyBar: (@Composable RowScope.(collapseFraction: Float, isCompact: Boolean, barHeight: androidx.compose.ui.unit.Dp) -> Unit)?
) {
    val canopyColors = OrbitTheme.colors

    SideEffect {
        scrollState?.updateMaxHeight(minBarHeightPx)
    }

    BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
        val isCompactBar = maxWidth < 720.dp
        val displayTitle = if (maxWidth < 680.dp && !collapsedTitle.isNullOrBlank()) {
            collapsedTitle
        } else {
            title
        }
        val maxTitleWidth = minOf(220.dp, maxWidth * 0.34f)

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 60.dp)
                .padding(horizontal = 20.dp, vertical = 10.dp)
                .graphicsLayer { alpha = contentAlpha },
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.widthIn(max = maxTitleWidth)) {
                Text(
                    text = displayTitle,
                    style = MaterialTheme.typography.titleLarge.copy(
                        fontSize = 20.sp,
                        lineHeight = 24.sp,
                        fontWeight = FontWeight.SemiBold,
                        letterSpacing = 0.sp
                    ),
                    color = canopyColors.onCanopy,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                if (!subtitle.isNullOrBlank()) {
                    Text(
                        text = subtitle,
                        style = MaterialTheme.typography.bodySmall.copy(
                            fontSize = 12.sp,
                            lineHeight = 15.sp
                        ),
                        color = canopyColors.onCanopy.copy(alpha = 0.80f),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }

            Spacer(modifier = Modifier.width(14.dp))

            if (canopyBar != null) {
                Row(
                    modifier = Modifier
                        .weight(1f)
                        .height(40.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    canopyBar(if (isCompactBar) 1f else 0f, isCompactBar, 40.dp)
                    actions()
                }
            } else {
                Row(
                    modifier = Modifier.weight(1f),
                    horizontalArrangement = Arrangement.End,
                    verticalAlignment = Alignment.CenterVertically,
                    content = actions
                )
            }
        }
    }
}
