package app.overbay.orbit.ui.components

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class HeroScrollStateTest {

    @Test
    fun unconsumedUpwardWheelScrollExpandsCollapsedHeader() = runTest {
        val state = HeroScrollState(
            initialMaxHeightPx = 160f,
            minHeightPx = 56f,
            coroutineScope = backgroundScope
        )
        // Collapse header via downward pre-scroll (simulates desktop Dashboard initial collapse)
        state.nestedScrollConnection.onPreScroll(
            available = Offset(0f, -120f),
            source = NestedScrollSource.UserInput
        )
        assertEquals(104f, state.scrollOffsetPx, 0.01f)
        assertEquals(1f, state.collapseFraction, 0.01f)

        // When LazyColumn fits after collapse (canScrollBackward == false), upward wheel ticks arrive unconsumed
        val consumed1 = state.consumeUnconsumedWheelScroll(deltaY = 64f)
        assertEquals(64f, consumed1, 0.01f)
        assertEquals(40f, state.scrollOffsetPx, 0.01f)

        val consumed2 = state.consumeUnconsumedWheelScroll(deltaY = 64f)
        assertEquals(40f, consumed2, 0.01f)
        assertEquals(0f, state.scrollOffsetPx, 0.01f)
        assertTrue(state.isFabVisible)
    }

    @Test
    fun unconsumedWheelScrollIgnoresDownwardOrAlreadyExpandedOrDisabled() = runTest {
        val state = HeroScrollState(
            initialMaxHeightPx = 160f,
            minHeightPx = 56f,
            coroutineScope = backgroundScope
        )
        // Already expanded: upward wheel should be a no-op
        assertEquals(0f, state.consumeUnconsumedWheelScroll(deltaY = 64f), 0.01f)
        // Downward unconsumed wheel on short page should NOT collapse header
        assertEquals(0f, state.consumeUnconsumedWheelScroll(deltaY = -64f), 0.01f)
        assertEquals(0f, state.scrollOffsetPx, 0.01f)

        // Disabled scroll should never mutate offset
        state.scrollOffsetPx = 80f
        state.scrollEnabled = false
        assertEquals(0f, state.consumeUnconsumedWheelScroll(deltaY = 64f), 0.01f)
        assertEquals(80f, state.scrollOffsetPx, 0.01f)
    }
}
