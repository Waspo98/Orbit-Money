package app.overbay.orbit.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.BottomSheetDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.SheetValue
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.overbay.orbit.util.LocalDevicePosture
import kotlinx.coroutines.launch
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.TimeMark
import kotlin.time.TimeSource

/**
 * Gates bottom-sheet drag-to-dismiss gestures on genuine downward release momentum so
 * accidental drags or drag-pause-release gestures snap back open, while intentional
 * downward flicks, backdrop scrim taps, Back, and Close/Cancel buttons dismiss normally.
 */
@OptIn(ExperimentalMaterial3Api::class)
internal class SheetDismissMomentumGate(
    private val minDismissVelocityPxPerSec: Float,
    private val minDownwardDragPx: Float,
    private val pauseCutoffMs: Long = 80L,
    private val velocityWindowMs: Long = 120L,
    private val decisionWindowMs: Long = 150L,
    private val timeSource: TimeSource = TimeSource.Monotonic
) {
    private data class OffsetSample(val timeMs: Long, val offsetPx: Float)

    private val samples = ArrayDeque<OffsetSample>()
    private var startOffsetPx: Float = 0f
    private var hasMovedDown: Boolean = false
    private var lastReleaseVelocityPxPerSec: Float = 0f
    private var lastDownwardDragPx: Float = 0f
    private var pendingDragDecision: Boolean = false
    private var lastDragEndMark: TimeMark? = null

    fun onGestureStart(timeMs: Long, offsetPx: Float?) {
        samples.clear()
        pendingDragDecision = false
        hasMovedDown = false
        lastReleaseVelocityPxPerSec = 0f
        lastDownwardDragPx = 0f
        if (offsetPx != null) {
            startOffsetPx = offsetPx
            samples.addLast(OffsetSample(timeMs, offsetPx))
        }
    }

    fun onGestureMove(timeMs: Long, offsetPx: Float?) {
        if (offsetPx == null) return
        if (samples.isEmpty()) {
            startOffsetPx = offsetPx
            samples.addLast(OffsetSample(timeMs, offsetPx))
            return
        }
        if (offsetPx > startOffsetPx + 1f) {
            hasMovedDown = true
        }
        val last = samples.last()
        if (timeMs > last.timeMs || offsetPx != last.offsetPx) {
            samples.addLast(OffsetSample(timeMs, offsetPx))
            while (samples.size > 2 && timeMs - samples[1].timeMs > velocityWindowMs) {
                samples.removeFirst()
            }
        }
    }

    fun onGestureEnd(timeMs: Long, offsetPx: Float?) {
        val endOffset = offsetPx ?: samples.lastOrNull()?.offsetPx ?: startOffsetPx
        if (endOffset > startOffsetPx + 1f) {
            hasMovedDown = true
        }
        if (!hasMovedDown) {
            pendingDragDecision = false
            return
        }

        val lastMotionTimeMs = findLastDownwardMotionTimeMs(timeMs, endOffset)
        val pausedBeforeRelease = lastMotionTimeMs == null || (timeMs - lastMotionTimeMs) >= pauseCutoffMs
        lastDownwardDragPx = (endOffset - startOffsetPx).coerceAtLeast(0f)

        lastReleaseVelocityPxPerSec = if (pausedBeforeRelease) {
            0f
        } else {
            computeDownwardVelocityPxPerSec(timeMs, endOffset)
        }
        pendingDragDecision = true
        lastDragEndMark = timeSource.markNow()
    }

    fun shouldAllowValueChange(targetValue: SheetValue): Boolean {
        if (targetValue != SheetValue.Hidden) return true
        val endMark = lastDragEndMark
        val isRecentSheetDrag = pendingDragDecision &&
            endMark != null &&
            endMark.elapsedNow() <= decisionWindowMs.milliseconds
        pendingDragDecision = false
        if (!isRecentSheetDrag) {
            // Backdrop scrim tap or non-drag dismissal: allow immediately.
            return true
        }
        return lastDownwardDragPx >= minDownwardDragPx &&
            lastReleaseVelocityPxPerSec >= minDismissVelocityPxPerSec
    }

    private fun findLastDownwardMotionTimeMs(endTimeMs: Long, endOffsetPx: Float): Long? {
        val lastSample = samples.lastOrNull()
        if (lastSample != null && endOffsetPx - lastSample.offsetPx > 0.5f) {
            return endTimeMs
        }
        for (i in samples.lastIndex downTo 1) {
            if (samples[i].offsetPx - samples[i - 1].offsetPx > 0.5f) {
                return samples[i].timeMs
            }
        }
        return null
    }

    private fun computeDownwardVelocityPxPerSec(endTimeMs: Long, endOffsetPx: Float): Float {
        if (samples.isEmpty()) return 0f
        val lastSample = samples.last()
        if (endOffsetPx < lastSample.offsetPx - 0.5f) return 0f
        if (samples.size >= 2) {
            val prev = samples[samples.lastIndex - 1]
            if (lastSample.offsetPx < prev.offsetPx - 0.5f && endOffsetPx <= lastSample.offsetPx + 0.5f) {
                return 0f
            }
        }
        var windowStartIdx = 0
        for (i in samples.indices) {
            if (endTimeMs - samples[i].timeMs <= velocityWindowMs) {
                windowStartIdx = i
                break
            }
        }
        for (i in samples.lastIndex downTo windowStartIdx + 1) {
            if (samples[i].offsetPx < samples[i - 1].offsetPx - 0.5f) {
                windowStartIdx = i
                break
            }
        }
        val windowStart = samples[windowStartIdx]
        val dtMs = (endTimeMs - windowStart.timeMs).coerceAtLeast(1L)
        val dyPx = endOffsetPx - windowStart.offsetPx
        return (dyPx / dtMs.toFloat()) * 1000f
    }
}

private val SheetDismissMinVelocity = 400.dp
private val SheetDismissMinDragDistance = 24.dp

/**
 * Provided inside [OrbitModalSheet] so header close buttons, footer cancel buttons, and custom
 * sheet action buttons can play `sheetState.hide()` smoothly before mutating ViewModel state.
 * Remains `null` when components such as [OrbitModalFooter] render inside two-pane inspectors.
 */
val LocalOrbitSheetDismiss = compositionLocalOf<((afterHide: () -> Unit) -> Unit)?> { null }

/**
 * Standard Orbit bottom-up modal sheet that slides in from the bottom of the screen,
 * wraps content height for shorter forms, expands up to the status bar for tall views,
 * and pins an optional [footer] beneath the scrollable body.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun OrbitModalSheet(
    onDismissRequest: () -> Unit,
    modifier: Modifier = Modifier,
    containerColor: Color = MaterialTheme.colorScheme.surfaceContainerLow,
    sheetMaxWidth: Dp? = null,
    footer: (@Composable () -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit
) {
    val density = LocalDensity.current
    val posture = LocalDevicePosture.current
    val resolvedMaxWidth = sheetMaxWidth ?: if (posture.isUnfoldedOrWide) 600.dp else BottomSheetDefaults.SheetMaxWidth
    val momentumGate = remember(density) {
        with(density) {
            SheetDismissMomentumGate(
                minDismissVelocityPxPerSec = SheetDismissMinVelocity.toPx(),
                minDownwardDragPx = SheetDismissMinDragDistance.toPx()
            )
        }
    }
    val sheetState = rememberModalBottomSheetState(
        skipPartiallyExpanded = true,
        confirmValueChange = momentumGate::shouldAllowValueChange
    )
    val scope = rememberCoroutineScope()
    val animateAndDismiss: ((() -> Unit) -> Unit) = remember(sheetState, scope) {
        { afterHide ->
            scope.launch {
                try {
                    sheetState.hide()
                } finally {
                    afterHide()
                }
            }
        }
    }

    ModalBottomSheet(
        onDismissRequest = onDismissRequest,
        sheetState = sheetState,
        sheetMaxWidth = resolvedMaxWidth,
        shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp),
        containerColor = containerColor,
        dragHandle = { OrbitSheetDragHandle() },
        modifier = modifier
            .orbitTopSystemBarPadding()
            .pointerInput(momentumGate, sheetState) {
                awaitPointerEventScope {
                    var wasPressed = false
                    while (true) {
                        val initialEvent = awaitPointerEvent(PointerEventPass.Initial)
                        val primaryTimeMs = initialEvent.changes.firstOrNull()?.uptimeMillis ?: 0L
                        val anyPressed = initialEvent.changes.any { it.pressed }
                        val currentOffset = runCatching { sheetState.requireOffset() }.getOrNull()
                        if (anyPressed && !wasPressed) {
                            wasPressed = true
                            momentumGate.onGestureStart(primaryTimeMs, currentOffset)
                        } else if (!anyPressed && wasPressed) {
                            wasPressed = false
                            momentumGate.onGestureEnd(primaryTimeMs, currentOffset)
                        }
                        val finalEvent = awaitPointerEvent(PointerEventPass.Final)
                        if (wasPressed) {
                            val finalTimeMs = finalEvent.changes.firstOrNull()?.uptimeMillis ?: primaryTimeMs
                            val updatedOffset = runCatching { sheetState.requireOffset() }.getOrNull()
                            momentumGate.onGestureMove(finalTimeMs, updatedOffset)
                        }
                    }
                }
            }
    ) {
        CompositionLocalProvider(LocalOrbitSheetDismiss provides animateAndDismiss) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .navigationBarsPadding()
                    .imePadding()
            ) {
                Column(
                    modifier = Modifier
                        .weight(1f, fill = false)
                        .fillMaxWidth(),
                    content = content
                )
                footer?.invoke()
            }
        }
    }
}

/**
 * Confirm/Cancel bottom-up modal sheet primitive with a pinned [OrbitSheetHeader],
 * scrollable body, and always-visible [OrbitModalFooter] anchored beneath the page.
 */
@Composable
fun OrbitModalSheet(
    onDismissRequest: () -> Unit,
    confirmText: String,
    onConfirm: () -> Unit,
    modifier: Modifier = Modifier,
    title: String? = null,
    subtitle: String? = null,
    onNavigateBack: (() -> Unit)? = null,
    headerTrailingActions: (@Composable RowScope.() -> Unit)? = null,
    showHeaderDivider: Boolean = false,
    dismissText: String? = "Cancel",
    onSecondaryAction: (() -> Unit)? = null,
    confirmEnabled: Boolean = true,
    isSaving: Boolean = false,
    errorBannerText: String? = null,
    onErrorClick: (() -> Unit)? = null,
    containerColor: Color = MaterialTheme.colorScheme.surfaceContainerLow,
    sheetMaxWidth: Dp? = null,
    bodyPadding: PaddingValues = PaddingValues(horizontal = 20.dp, vertical = 12.dp),
    bodySpacing: Dp = 14.dp,
    scrollable: Boolean = true,
    content: @Composable ColumnScope.() -> Unit
) {
    OrbitModalSheet(
        onDismissRequest = { if (!isSaving) onDismissRequest() },
        modifier = modifier,
        containerColor = containerColor,
        sheetMaxWidth = sheetMaxWidth
    ) {
        OrbitModalScaffold(
            onDismiss = onDismissRequest,
            confirmText = confirmText,
            onConfirm = onConfirm,
            title = title,
            subtitle = subtitle,
            onNavigateBack = onNavigateBack,
            headerTrailingActions = headerTrailingActions,
            showHeaderDivider = showHeaderDivider,
            dismissText = dismissText,
            onSecondaryAction = onSecondaryAction,
            confirmEnabled = confirmEnabled,
            isSaving = isSaving,
            errorBannerText = errorBannerText,
            onErrorClick = onErrorClick,
            footerContainerColor = containerColor,
            bodyPadding = bodyPadding,
            bodySpacing = bodySpacing,
            scrollable = scrollable,
            content = content
        )
    }
}

@Composable
private fun OrbitSheetDragHandle() {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 12.dp, bottom = 6.dp),
        contentAlignment = Alignment.Center
    ) {
        Box(
            modifier = Modifier
                .width(36.dp)
                .height(4.dp)
                .clip(CircleShape)
                .background(MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.65f))
        )
    }
}
