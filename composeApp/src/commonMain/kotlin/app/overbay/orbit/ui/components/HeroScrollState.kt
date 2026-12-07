package app.overbay.orbit.ui.components

import androidx.compose.animation.core.Animatable
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.Velocity
import androidx.compose.ui.unit.dp
import app.overbay.orbit.theme.OrbitSprings
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.abs

/**
 * Scroll state for [MorphingPageHero] implementing ExitUntilCollapsed physics,
 * velocity-aware bounded spring snapping to collapsed or expanded state,
 * immediate touch cancellation of in-flight snap animations, and hysteresis-filtered FAB visibility.
 */
class HeroScrollState(
    initialMaxHeightPx: Float,
    val minHeightPx: Float,
    private val coroutineScope: CoroutineScope,
    private val fabSlopPx: Float = 36f
) {
    var maxHeightPx: Float = initialMaxHeightPx
    var scrollOffsetPx by mutableFloatStateOf(0f)
    var isFabVisible by mutableStateOf(true)
    var scrollEnabled by mutableStateOf(true)

    private var snapJob: Job? = null
    private var wheelSettleJob: Job? = null
    private var fabScrollDeltaPx: Float = 0f

    val maxCollapsePx: Float
        get() = (maxHeightPx - minHeightPx).coerceAtLeast(0f)

    val collapseFraction: Float
        get() = if (maxCollapsePx > 0f) (scrollOffsetPx / maxCollapsePx).coerceIn(0f, 1f) else 0f

    private fun cancelSnap() {
        snapJob?.cancel()
        snapJob = null
        wheelSettleJob?.cancel()
        wheelSettleJob = null
    }

    /**
     * Handles unconsumed desktop mouse-wheel / trackpad scroll deltas (in content-direction px,
     * where positive [deltaY] = wheel rolled up = expand header).
     * Fixes the desktop deadlock where a collapsed header makes a LazyColumn fit without overflow
     * (or reaches top with `canScrollBackward == false`), causing Compose's MouseWheelScrollingLogic
     * to drop upward wheel events before reaching [NestedScrollConnection.onPostScroll].
     */
    fun consumeUnconsumedWheelScroll(deltaY: Float): Float {
        if (!scrollEnabled || deltaY <= 0f || scrollOffsetPx <= 0f) return 0f
        cancelSnap()
        recordFabScrollDelta(deltaY)
        val newOffset = (scrollOffsetPx - deltaY).coerceIn(0f, maxCollapsePx)
        val consumedY = scrollOffsetPx - newOffset
        if (consumedY == 0f) return 0f
        scrollOffsetPx = newOffset
        if (scrollOffsetPx <= 2f) {
            isFabVisible = true
            fabScrollDeltaPx = 0f
        } else {
            scheduleWheelSettleSnap()
        }
        return consumedY
    }

    private fun scheduleWheelSettleSnap() {
        wheelSettleJob?.cancel()
        wheelSettleJob = coroutineScope.launch {
            delay(140L)
            if (scrollEnabled && collapseFraction in 0.01f..0.99f) {
                val target = if (collapseFraction < 0.5f) 0f else maxCollapsePx
                snapJob?.cancel()
                snapJob = coroutineScope.launch {
                    animateTo(target = target)
                }
            }
        }
    }

    private fun recordFabScrollDelta(dy: Float) {
        if ((dy > 0f && fabScrollDeltaPx < 0f) || (dy < 0f && fabScrollDeltaPx > 0f)) {
            fabScrollDeltaPx = 0f
        }
        fabScrollDeltaPx += dy
        if (fabScrollDeltaPx <= -fabSlopPx) {
            isFabVisible = false
            fabScrollDeltaPx = 0f
        } else if (fabScrollDeltaPx >= fabSlopPx) {
            isFabVisible = true
            fabScrollDeltaPx = 0f
        }
    }

    val nestedScrollConnection = object : NestedScrollConnection {
        override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset {
            if (!scrollEnabled) return Offset.Zero
            if (source == NestedScrollSource.UserInput && available.y != 0f) {
                cancelSnap()
                recordFabScrollDelta(available.y)
            }
            if (available.y < 0f && scrollOffsetPx < maxCollapsePx) {
                val newOffset = (scrollOffsetPx - available.y).coerceIn(0f, maxCollapsePx)
                val consumedY = scrollOffsetPx - newOffset
                scrollOffsetPx = newOffset
                return Offset(0f, consumedY)
            }
            return Offset.Zero
        }

        override fun onPostScroll(consumed: Offset, available: Offset, source: NestedScrollSource): Offset {
            if (!scrollEnabled) return Offset.Zero
            if (source == NestedScrollSource.UserInput && available.y != 0f) {
                cancelSnap()
            }
            if (available.y > 0f && scrollOffsetPx > 0f) {
                val newOffset = (scrollOffsetPx - available.y).coerceIn(0f, maxCollapsePx)
                val consumedY = scrollOffsetPx - newOffset
                scrollOffsetPx = newOffset
                if (scrollOffsetPx <= 2f) {
                    isFabVisible = true
                    fabScrollDeltaPx = 0f
                }
                return Offset(0f, consumedY)
            }
            return Offset.Zero
        }

        override suspend fun onPostFling(consumed: Velocity, available: Velocity): Velocity {
            if (scrollEnabled && collapseFraction in 0.01f..0.99f) {
                val target = if (collapseFraction < 0.5f) 0f else maxCollapsePx
                cancelSnap()
                snapJob = coroutineScope.launch {
                    animateTo(target = target, initialVelocity = -available.y)
                }
            }
            return super.onPostFling(consumed, available)
        }
    }

    suspend fun animateTo(target: Float, initialVelocity: Float = 0f) {
        val upper = maxCollapsePx
        val clampedTarget = target.coerceIn(0f, upper)
        val anim = Animatable(scrollOffsetPx.coerceIn(0f, upper))
        anim.updateBounds(lowerBound = 0f, upperBound = upper)
        anim.animateTo(
            targetValue = clampedTarget,
            initialVelocity = initialVelocity,
            animationSpec = OrbitSprings.FloatSpatialDefault
        ) {
            scrollOffsetPx = value
        }
    }

    suspend fun expand() {
        cancelSnap()
        isFabVisible = true
        fabScrollDeltaPx = 0f
        animateTo(0f)
    }

    suspend fun collapse() {
        cancelSnap()
        animateTo(maxCollapsePx)
    }

    fun updateMaxHeight(newMaxPx: Float) {
        val coerced = newMaxPx.coerceAtLeast(minHeightPx)
        if (abs(coerced - maxHeightPx) > 1f) {
            maxHeightPx = coerced
            scrollOffsetPx = scrollOffsetPx.coerceIn(0f, maxCollapsePx)
        }
    }
}

@Composable
fun rememberHeroScrollState(maxHeight: Dp = 112.dp, minHeight: Dp = 56.dp): HeroScrollState {
    val ownerScroll = LocalScreenScrollState.current
    val density = LocalDensity.current
    val maxPx = with(density) { maxHeight.toPx() }
    val minPx = with(density) { minHeight.toPx() }
    val slopPx = with(density) { 14.dp.toPx() }
    val scope = rememberCoroutineScope()
    val initialMaxPx = ownerScroll?.savedHeroMaxHeightPx?.takeIf { it >= minPx } ?: maxPx
    val state = remember(minPx, ownerScroll) {
        HeroScrollState(initialMaxPx, minPx, scope, slopPx).apply {
            if (ownerScroll != null) {
                scrollOffsetPx = ownerScroll.savedHeroOffsetPx.coerceIn(0f, maxCollapsePx)
                isFabVisible = ownerScroll.savedHeroFabVisible
            }
        }
    }

    if (ownerScroll != null) {
        var handledScrollToTopId by remember(ownerScroll) {
            mutableIntStateOf(ownerScroll.scrollToTopRequestId)
        }

        LaunchedEffect(ownerScroll, state) {
            snapshotFlow {
                Triple(state.scrollOffsetPx, state.maxHeightPx, state.isFabVisible)
            }.collect { (offsetPx, currentMaxPx, fabVisible) ->
                ownerScroll.savedHeroOffsetPx = offsetPx
                ownerScroll.savedHeroMaxHeightPx = currentMaxPx
                ownerScroll.savedHeroFabVisible = fabVisible
            }
        }

        LaunchedEffect(ownerScroll, ownerScroll.scrollToTopRequestId) {
            val reqId = ownerScroll.scrollToTopRequestId
            if (reqId > handledScrollToTopId) {
                handledScrollToTopId = reqId
                state.expand()
            }
        }

        DisposableEffect(ownerScroll, state) {
            onDispose {
                ownerScroll.savedHeroOffsetPx = state.scrollOffsetPx
                ownerScroll.savedHeroMaxHeightPx = state.maxHeightPx
                ownerScroll.savedHeroFabVisible = state.isFabVisible
            }
        }
    }

    return state
}

/**
 * Attaches [HeroScrollState.nestedScrollConnection] together with a desktop mouse-wheel fallback
 * on [PointerEventPass.Final]. When a child LazyColumn cannot scroll backward (at top or short
 * content that fits once collapsed), unconsumed upward wheel ticks expand the hero header cleanly.
 */
fun Modifier.heroScrollHost(state: HeroScrollState): Modifier = this
    .nestedScroll(state.nestedScrollConnection)
    .heroWheelExpandFallback(state)

/**
 * Expands a collapsed [HeroScrollState] when unconsumed upward desktop mouse-wheel ticks arrive
 * on [PointerEventPass.Final] (e.g., over a short/top-pinned LazyColumn or directly over the header).
 */
fun Modifier.heroWheelExpandFallback(state: HeroScrollState): Modifier = this
    .pointerInput(state) {
        val wheelStepPx = 64.dp.toPx()
        awaitPointerEventScope {
            while (true) {
                val event = awaitPointerEvent(PointerEventPass.Final)
                if (event.type == PointerEventType.Scroll &&
                    event.changes.none { it.isConsumed }
                ) {
                    var scrollDeltaY = 0f
                    event.changes.forEach { change ->
                        scrollDeltaY += change.scrollDelta.y
                    }
                    // Compose scrollDelta.y < 0 means wheel scrolled UP -> positive content delta
                    val contentDeltaY = -scrollDeltaY * wheelStepPx
                    if (contentDeltaY > 0f && state.consumeUnconsumedWheelScroll(contentDeltaY) > 0f) {
                        event.changes.forEach { it.consume() }
                    }
                }
            }
        }
    }
