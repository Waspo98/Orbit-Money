package app.overbay.orbit.ui.components

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.util.lerp
import app.overbay.orbit.theme.OrbitSprings
import app.overbay.orbit.theme.OrbitTheme
import app.overbay.orbit.util.BackHandler
import app.overbay.orbit.util.LocalDevicePosture
import app.overbay.orbit.util.LocalOrbitHaptics
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * Shared state exposed by [OrbitMorphingSplitLayout] so descendant grids (e.g.
 * [OrbitMorphingTwoColumnGrid]) can synchronize their 2-column ↔ 1-column spatial flight
 * directly with the incoming detail pane without frame-by-frame recomposition.
 */
@Immutable
data class OrbitSplitLayoutState(
    val isInsideSplitLayout: Boolean = false,
    val restingMasterWidthPx: Int = 0,
    val openMasterWidthPx: Int = 0,
    val splitProgressProvider: () -> Float = { 0f }
)

val LocalOrbitSplitLayoutState = compositionLocalOf { OrbitSplitLayoutState() }

/**
 * Reusable morphing master-detail split layout template for unfolded phones, tablets, and desktops.
 *
 * - Uses [OrbitSprings.FloatSpatialDefault] (`DampingRatioLowBouncy = 0.85f, StiffnessLow = 200f`)
 *   without horizontal text distortion or out-of-bounds width overshoot on the master column.
 * - Preserves expressive GPU spring glide and uniform subtle scale on the floating detail card.
 */
@Composable
fun OrbitMorphingSplitLayout(
    isDetailOpen: Boolean,
    onDismissDetail: () -> Unit,
    modifier: Modifier = Modifier,
    masterWeightWhenOpen: Float = 0.55f,
    paneSpacing: Dp = 16.dp,
    maxContainerWidth: Dp = 1440.dp,
    handleBackPress: Boolean = true,
    alignToHinge: Boolean = true,
    masterContent: @Composable () -> Unit,
    detailContent: @Composable () -> Unit
) {
    val haptics = LocalOrbitHaptics.current
    val posture = LocalDevicePosture.current
    val effectiveMasterWeight = if (alignToHinge && posture.hasVerticalHinge) {
        posture.hingeSplitRatio ?: 0.50f
    } else {
        masterWeightWhenOpen
    }
    val effectivePaneSpacing = if (alignToHinge && posture.hasVerticalHinge) {
        maxOf(paneSpacing, posture.verticalHingeGutterDp.dp)
    } else {
        paneSpacing
    }

    BackHandler(enabled = handleBackPress && isDetailOpen) {
        haptics.tick()
        onDismissDetail()
    }

    val splitProgressState = animateFloatAsState(
        targetValue = if (isDetailOpen) 1f else 0f,
        animationSpec = OrbitSprings.FloatSpatialDefault,
        label = "orbitMorphingSplitProgress"
    )
    val showDetail by remember(isDetailOpen) {
        derivedStateOf { splitProgressState.value > 0.001f || isDetailOpen }
    }
    val density = LocalDensity.current

    BoxWithConstraints(
        modifier = modifier.fillMaxSize(),
        contentAlignment = Alignment.TopCenter
    ) {
        val containerWidthPx = with(density) { minOf(maxWidth, maxContainerWidth).roundToPx() }
        val minPanePx = with(density) { 320.dp.roundToPx() }
        val gutterPx = with(density) { 20.dp.roundToPx() }
        val spacingPx = with(density) { effectivePaneSpacing.roundToPx() }
        val restingClosedMasterPx = (containerWidthPx - gutterPx).coerceAtLeast(minPanePx).coerceAtMost(containerWidthPx)
        val effectiveOpenPx = (containerWidthPx - spacingPx - gutterPx).coerceAtLeast(minPanePx)
        val openMasterPx = (effectiveOpenPx * effectiveMasterWeight).toInt().coerceIn(1, containerWidthPx)

        val splitLayoutState = remember(restingClosedMasterPx, openMasterPx) {
            OrbitSplitLayoutState(
                isInsideSplitLayout = true,
                restingMasterWidthPx = restingClosedMasterPx,
                openMasterWidthPx = openMasterPx,
                splitProgressProvider = { splitProgressState.value }
            )
        }

        CompositionLocalProvider(LocalOrbitSplitLayoutState provides splitLayoutState) {
            Layout(
                modifier = Modifier
                    .widthIn(max = maxContainerWidth)
                    .fillMaxSize(),
                content = {
                    Box(modifier = Modifier.fillMaxSize()) {
                        masterContent()
                    }

                    if (showDetail) {
                        val dockInset = LocalFloatingBottomDockInset.current
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .padding(top = 8.dp, bottom = 16.dp + dockInset)
                                .graphicsLayer {
                                    val progress = splitProgressState.value
                                    alpha = progress.coerceIn(0f, 1f)
                                    val uniformScale = lerp(0.96f, 1f, progress.coerceIn(0f, 1.05f))
                                    scaleX = uniformScale
                                    scaleY = uniformScale
                                    translationX = (1f - progress) * (size.width * 0.35f)
                                }
                        ) {
                            Surface(
                                modifier = Modifier.fillMaxSize(),
                                shape = RoundedCornerShape(20.dp),
                                color = MaterialTheme.colorScheme.surface,
                                border = BorderStroke(1.dp, OrbitTheme.colors.cardBorder),
                                tonalElevation = 2.dp
                            ) {
                                detailContent()
                            }
                        }
                    }
                }
            ) { measurables, constraints ->
                val totalWidthPx = constraints.maxWidth
                val totalHeightPx = constraints.maxHeight
                val clampedProgress = splitProgressState.value.coerceIn(0f, 1f)

                val closedMaster = (totalWidthPx - gutterPx).coerceAtLeast(minPanePx).coerceAtMost(totalWidthPx)
                val openAvail = (totalWidthPx - spacingPx - gutterPx).coerceAtLeast(minPanePx)
                val openMaster = (openAvail * effectiveMasterWeight).toInt().coerceIn(1, totalWidthPx)
                val openDetail = (openAvail - openMaster).coerceAtLeast(1)

                val currentMasterPx = lerp(closedMaster, openMaster, clampedProgress).coerceIn(1, totalWidthPx)

                val masterPlaceable = measurables[0].measure(
                    Constraints.fixed(currentMasterPx, totalHeightPx)
                )
                val detailPlaceable = if (measurables.size > 1) {
                    measurables[1].measure(
                        Constraints.fixed(openDetail, totalHeightPx)
                    )
                } else null

                val detailOffsetX = currentMasterPx + (spacingPx * clampedProgress).toInt()

                layout(totalWidthPx, totalHeightPx) {
                    masterPlaceable.placeRelative(0, 0)
                    detailPlaceable?.placeRelative(detailOffsetX, 0)
                }
            }
        }
    }
}

/**
 * Shared 2-column ↔ 1-column spatial morphing grid primitive.
 *
 * Keeps every item mounted in a single stable slot so displaced right-column items physically
 * glide diagonally left into their new 1-column positions (and fly back right on dismiss)
 * frame-locked to [OrbitMorphingSplitLayout] without unmounting or hitchy fades.
 */
@Composable
fun <T> OrbitMorphingTwoColumnGrid(
    items: List<T>,
    itemKey: (T) -> Any,
    isTwoColumnWhenClosed: Boolean,
    modifier: Modifier = Modifier,
    horizontalSpacing: Dp = 10.dp,
    verticalSpacing: Dp = 10.dp,
    collapseWhenSplitOpen: Boolean = true,
    expandSingleItemInTwoColumn: Boolean = true,
    itemContent: @Composable (T) -> Unit
) {
    val splitState = LocalOrbitSplitLayoutState.current
    val canPairInTwoCols = isTwoColumnWhenClosed && (items.size > 1 || !expandSingleItemInTwoColumn)
    val manualCollapseState = animateFloatAsState(
        targetValue = if (canPairInTwoCols) 0f else 1f,
        animationSpec = OrbitSprings.FloatSpatialDefault,
        label = "orbitMorphingGridCollapse"
    )

    Layout(
        modifier = modifier.fillMaxWidth(),
        content = {
            items.forEach { item ->
                key(itemKey(item)) {
                    Box { itemContent(item) }
                }
            }
        }
    ) { measurables, constraints ->
        val count = measurables.size
        if (count == 0) {
            return@Layout layout(constraints.maxWidth.coerceAtLeast(0), 0) {}
        }

        val totalW = constraints.maxWidth.coerceAtLeast(1)
        val hGap = horizontalSpacing.roundToPx()
        val vGap = verticalSpacing.roundToPx()

        val manualT = manualCollapseState.value
        if (!canPairInTwoCols && manualT >= 0.999f) {
            val childConstraints = Constraints(
                minWidth = totalW,
                maxWidth = totalW,
                minHeight = 0,
                maxHeight = Constraints.Infinity
            )
            val placeables = measurables.map { it.measure(childConstraints) }
            var cursorY = 0
            val yPos = IntArray(count)
            for (i in 0 until count) {
                yPos[i] = cursorY
                cursorY += placeables[i].height + vGap
            }
            val totalH = (cursorY - vGap).coerceIn(constraints.minHeight, constraints.maxHeight)
            return@Layout layout(totalW, totalH) {
                for (i in 0 until count) {
                    placeables[i].placeRelative(x = 0, y = yPos[i])
                }
            }
        }

        val splitT = if (collapseWhenSplitOpen && splitState.isInsideSplitLayout) {
            splitState.splitProgressProvider()
        } else 0f
        val splitTClamped = splitT.coerceIn(0f, 1f)
        val t = (if (canPairInTwoCols) max(manualT, splitT) else 1f).coerceIn(0f, 1f)

        val splitDeltaW = if (
            collapseWhenSplitOpen &&
            splitState.isInsideSplitLayout &&
            splitTClamped > 0.001f &&
            splitState.restingMasterWidthPx > splitState.openMasterWidthPx
        ) {
            splitState.restingMasterWidthPx - splitState.openMasterWidthPx
        } else 0

        val estimatedClosedW = (totalW + (splitDeltaW * splitTClamped).roundToInt()).coerceAtLeast(totalW)
        val closedColW = ((estimatedClosedW - hGap) / 2).coerceAtLeast(1)
        val estimatedOpenW = (estimatedClosedW - splitDeltaW).coerceAtLeast(1)
        val itemW = lerp(closedColW, estimatedOpenW, t).coerceIn(1, totalW)

        val childConstraints = Constraints(
            minWidth = itemW,
            maxWidth = itemW,
            minHeight = 0,
            maxHeight = Constraints.Infinity
        )
        val placeables = measurables.map { it.measure(childConstraints) }

        val y2 = IntArray(count)
        var cursorY2 = 0
        var idx = 0
        while (idx < count) {
            val leftH = placeables[idx].height
            val rightH = if (idx + 1 < count) placeables[idx + 1].height else 0
            val rowH = max(leftH, rightH)
            y2[idx] = cursorY2
            if (idx + 1 < count) y2[idx + 1] = cursorY2
            cursorY2 += rowH + vGap
            idx += 2
        }
        val totalH2 = (cursorY2 - vGap).coerceAtLeast(0)

        val y1 = IntArray(count)
        var cursorY1 = 0
        for (i in 0 until count) {
            y1[i] = cursorY1
            cursorY1 += placeables[i].height + vGap
        }
        val totalH1 = (cursorY1 - vGap).coerceAtLeast(0)

        val layoutH = lerp(totalH2, totalH1, t).coerceIn(
            constraints.minHeight,
            constraints.maxHeight
        )
        val rightColX = (totalW - itemW).coerceAtLeast(0)
        val isInFlight = t > 0.001f && t < 0.999f

        layout(totalW, layoutH) {
            for (i in 0 until count) {
                val isRightCol = (i % 2) == 1
                val x = if (isRightCol) rightColX else 0
                val y = lerp(y2[i], y1[i], t)
                placeables[i].placeRelative(
                    x = x,
                    y = y,
                    zIndex = if (isRightCol && isInFlight) 1f else 0f
                )
            }
        }
    }
}
