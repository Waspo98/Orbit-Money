package app.overbay.orbit.ui.dashboard.dialogs

import androidx.compose.animation.core.animateDpAsState
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.overbay.orbit.theme.OrbitSprings
import app.overbay.orbit.theme.OrbitTheme
import app.overbay.orbit.ui.components.DragReorderAutoScrollEffect
import app.overbay.orbit.ui.components.LocalOrbitSheetDismiss
import app.overbay.orbit.ui.components.OrbitActionChip
import app.overbay.orbit.ui.components.OrbitDragHandle
import app.overbay.orbit.ui.components.OrbitDragReorderState
import app.overbay.orbit.ui.components.OrbitModalFooter
import app.overbay.orbit.ui.components.OrbitSheetHeader
import app.overbay.orbit.ui.components.dragReorderItem
import app.overbay.orbit.ui.components.rememberDragReorderState
import app.overbay.orbit.util.LocalDevicePosture
import app.overbay.orbit.util.LocalOrbitHaptics

/**
 * Reusable drag-reorder & visibility customization body shared by both modal sheets
 * (compact phones) and live side inspector panes (unfolded foldables / tablets).
 */
@Composable
fun <K : Any> OrbitBentoCustomizeContent(
    title: String,
    items: List<OrbitBentoCustomizeItem<K>>,
    onToggleVisibility: (K) -> Unit,
    onSetWideSpan: (K, Int) -> Unit = { _, _ -> },
    onMoveItem: (Int, Int) -> Unit = { _, _ -> },
    onCommitOrder: ((List<K>) -> Unit)? = null,
    onReset: () -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
    showFooterDoneButton: Boolean = false,
    fillBody: Boolean = false,
    headerContent: (@Composable () -> Unit)? = null
) {
    val haptics = LocalOrbitHaptics.current
    val sheetDismiss = LocalOrbitSheetDismiss.current
    var draftItems by remember { mutableStateOf(items) }
    var pendingCommittedKeys by remember { mutableStateOf<List<K>?>(null) }

    val scrollState = rememberScrollState()
    var viewportTopRootY by remember { mutableFloatStateOf(0f) }
    var viewportBottomRootY by remember { mutableFloatStateOf(0f) }

    val reorderState = rememberDragReorderState(
        items = draftItems,
        keySelector = { it.key },
        onMove = { from, to ->
            val current = draftItems
            if (from in current.indices && to in current.indices && from != to) {
                val next = current.toMutableList()
                val moved = next.removeAt(from)
                next.add(to, moved)
                draftItems = next
                if (onCommitOrder == null) {
                    onMoveItem(from, to)
                }
            }
        },
        itemSpacingDp = 8.dp,
        onDragEnd = if (onCommitOrder != null) { orderedKeys ->
            pendingCommittedKeys = orderedKeys
            onCommitOrder(orderedKeys)
        } else null
    )

    LaunchedEffect(items, reorderState.draggingKey) {
        if (reorderState.draggingKey != null) return@LaunchedEffect
        val pending = pendingCommittedKeys
        val upstreamKeys = items.map { it.key }
        if (pending != null) {
            if (upstreamKeys == pending || upstreamKeys.toSet() != pending.toSet()) {
                pendingCommittedKeys = null
                draftItems = items
            } else {
                val byKey = items.associateBy { it.key }
                draftItems = draftItems.mapNotNull { byKey[it.key] }
            }
        } else {
            draftItems = items
        }
    }

    DragReorderAutoScrollEffect(
        state = reorderState,
        scrollState = scrollState,
        viewportTopRootYProvider = { viewportTopRootY },
        viewportBottomRootYProvider = { viewportBottomRootY }
    )

    val standardPlacements = remember(draftItems) { computeStandardPlacements(draftItems) }

    Column(modifier = modifier.fillMaxWidth()) {
        OrbitSheetHeader(
            title = title,
            onDismiss = onDismiss,
            trailingActions = {
                OrbitActionChip(
                    label = "Reset",
                    onClick = {
                        haptics.tick()
                        pendingCommittedKeys = null
                        onReset()
                    }
                )
            },
            modifier = Modifier.padding(horizontal = 20.dp, vertical = 12.dp)
        )

        HorizontalDivider(thickness = 1.dp, color = OrbitTheme.colors.cardBorder)

        OrbitBentoCustomizeListBody(
            draftItems = draftItems,
            reorderState = reorderState,
            scrollState = scrollState,
            standardPlacements = standardPlacements,
            fillBody = fillBody,
            headerContent = headerContent,
            onViewportBoundsChanged = { top, bottom ->
                viewportTopRootY = top
                viewportBottomRootY = bottom
            },
            onToggleVisibility = { k -> haptics.tap(); onToggleVisibility(k) },
            onWideSpanChange = { k, span -> haptics.tick(); onSetWideSpan(k, span) }
        )

        if (showFooterDoneButton) {
            OrbitModalFooter(
                confirmText = "Done",
                onDismiss = onDismiss,
                onConfirm = { sheetDismiss?.invoke(onDismiss) ?: onDismiss() },
                dismissText = null,
                containerColor = MaterialTheme.colorScheme.surface
            )
        }
    }
}

@Composable
private fun <K : Any> ColumnScope.OrbitBentoCustomizeListBody(
    draftItems: List<OrbitBentoCustomizeItem<K>>,
    reorderState: OrbitDragReorderState<K>,
    scrollState: androidx.compose.foundation.ScrollState,
    standardPlacements: Map<K, Boolean>,
    fillBody: Boolean,
    headerContent: (@Composable () -> Unit)?,
    onViewportBoundsChanged: (top: Float, bottom: Float) -> Unit,
    onToggleVisibility: (K) -> Unit,
    onWideSpanChange: (K, Int) -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .weight(1f, fill = fillBody)
            .onGloballyPositioned { coords ->
                val top = coords.positionInRoot().y
                onViewportBoundsChanged(top, top + coords.size.height)
            }
            .verticalScroll(scrollState, enabled = reorderState.draggingKey == null)
            .padding(horizontal = 20.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        headerContent?.invoke()
        draftItems.forEach { config ->
            key(config.key) {
                CustomizeCardRow(
                    config = config,
                    reorderState = reorderState,
                    isRightPlacement = standardPlacements[config.key] == true,
                    onToggle = { onToggleVisibility(config.key) },
                    onWideSpanChange = { span -> onWideSpanChange(config.key, span) }
                )
            }
        }
    }
}

@Composable
private fun <K : Any> CustomizeCardRow(
    config: OrbitBentoCustomizeItem<K>,
    reorderState: OrbitDragReorderState<K>,
    isRightPlacement: Boolean,
    onToggle: () -> Unit,
    onWideSpanChange: (Int) -> Unit
) {
    val isDragging = reorderState.isDragging(config.key)
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .dragReorderItem(reorderState, config.key),
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        border = BorderStroke(1.dp, if (isDragging) MaterialTheme.colorScheme.primary else OrbitTheme.colors.cardBorder)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            OrbitDragHandle(state = reorderState, key = config.key)
            Spacer(modifier = Modifier.width(8.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = config.title,
                    style = MaterialTheme.typography.bodyLarge,
                    fontSize = 15.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = if (config.isVisible) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.6f)
                )
                if (config.description.isNotBlank()) {
                    Text(
                        text = config.description,
                        style = MaterialTheme.typography.bodySmall,
                        fontSize = 12.5.sp,
                        lineHeight = 16.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = if (config.isVisible) 0.85f else 0.45f)
                    )
                }
            }
            Spacer(modifier = Modifier.width(10.dp))
            val supportsTwoPane = LocalDevicePosture.current.supportsTwoPane
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                if (supportsTwoPane) {
                    DashboardColumnWidthPicker(
                        wideSpan = config.wideSpan,
                        isRightPlacement = isRightPlacement,
                        onWideSpanChange = onWideSpanChange
                    )
                }
                Switch(checked = config.isVisible, onCheckedChange = { onToggle() })
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun DashboardColumnWidthPicker(
    wideSpan: Int,
    isRightPlacement: Boolean,
    onWideSpanChange: (Int) -> Unit
) {
    val activeColor = MaterialTheme.colorScheme.primary
    val inactiveColor = MaterialTheme.colorScheme.onSurfaceVariant
    SingleChoiceSegmentedButtonRow(modifier = Modifier.height(34.dp)) {
        SegmentedButton(
            selected = wideSpan == 1,
            onClick = { onWideSpanChange(1) },
            shape = SegmentedButtonDefaults.itemShape(index = 0, count = 2),
            icon = {},
            label = { DashboardWidthIcon(isWide = false, isRightPlacement = isRightPlacement, tint = if (wideSpan == 1) activeColor else inactiveColor) }
        )
        SegmentedButton(
            selected = wideSpan == 2,
            onClick = { onWideSpanChange(2) },
            shape = SegmentedButtonDefaults.itemShape(index = 1, count = 2),
            icon = {},
            label = { DashboardWidthIcon(isWide = true, isRightPlacement = false, tint = if (wideSpan == 2) activeColor else inactiveColor) }
        )
    }
}

@Composable
private fun DashboardWidthIcon(isWide: Boolean, isRightPlacement: Boolean, tint: Color) {
    val pillOffsetX by animateDpAsState(
        targetValue = if (!isWide && isRightPlacement) 16.dp else 3.dp,
        animationSpec = OrbitSprings.DpSpatialDefault,
        label = "dashboardWidthIconOffset"
    )
    val pillWidth by animateDpAsState(
        targetValue = if (isWide) 22.dp else 9.dp,
        animationSpec = OrbitSprings.DpSpatialDefault,
        label = "dashboardWidthIconWidth"
    )
    Box(
        modifier = Modifier
            .size(width = 28.dp, height = 18.dp)
            .border(1.5.dp, tint.copy(alpha = 0.92f), RoundedCornerShape(5.dp))
    ) {
        Box(
            modifier = Modifier
                .align(Alignment.Center)
                .width(1.dp)
                .fillMaxHeight()
                .alpha(0.36f)
                .background(tint)
        )
        Box(
            modifier = Modifier
                .offset { IntOffset(pillOffsetX.roundToPx(), 3.dp.roundToPx()) }
                .size(width = pillWidth, height = 12.dp)
                .clip(RoundedCornerShape(3.dp))
                .background(tint)
        )
    }
}

private fun <K : Any> computeStandardPlacements(cards: List<OrbitBentoCustomizeItem<K>>): Map<K, Boolean> {
    val placements = mutableMapOf<K, Boolean>()
    var filledColumns = 0
    for (item in cards) {
        val isRight = filledColumns != 0
        placements[item.key] = isRight
        if (!item.isVisible) continue
        filledColumns = if (item.wideSpan == 2) 0 else if (!isRight) 1 else 0
    }
    return placements
}
