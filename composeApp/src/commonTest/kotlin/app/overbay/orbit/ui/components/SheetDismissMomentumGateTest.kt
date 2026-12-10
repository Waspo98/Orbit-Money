package app.overbay.orbit.ui.components

import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.SheetValue
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.TestTimeSource

@OptIn(ExperimentalMaterial3Api::class)
class SheetDismissMomentumGateTest {

    private fun createGate(timeSource: TestTimeSource): SheetDismissMomentumGate =
        SheetDismissMomentumGate(
            minDismissVelocityPxPerSec = 1000f,
            minDownwardDragPx = 60f,
            pauseCutoffMs = 80L,
            velocityWindowMs = 120L,
            decisionWindowMs = 150L,
            timeSource = timeSource
        )

    @Test
    fun dragDownPauseAndRelease_isBlocked() {
        val clock = TestTimeSource()
        val gate = createGate(clock)

        gate.onGestureStart(timeMs = 0L, offsetPx = 0f)
        gate.onGestureMove(timeMs = 40L, offsetPx = 120f)
        gate.onGestureMove(timeMs = 80L, offsetPx = 240f)
        // User pauses for 180ms at 240px before lifting finger
        gate.onGestureEnd(timeMs = 260L, offsetPx = 240f)

        assertFalse(gate.shouldAllowValueChange(SheetValue.Hidden))
    }

    @Test
    fun slowDownwardCreepWithoutMomentum_isBlocked() {
        val clock = TestTimeSource()
        val gate = createGate(clock)

        gate.onGestureStart(timeMs = 0L, offsetPx = 0f)
        gate.onGestureMove(timeMs = 100L, offsetPx = 40f)
        gate.onGestureMove(timeMs = 200L, offsetPx = 80f)
        gate.onGestureMove(timeMs = 300L, offsetPx = 120f) // 400 px/s < 1000 px/s
        gate.onGestureEnd(timeMs = 320L, offsetPx = 128f)

        assertFalse(gate.shouldAllowValueChange(SheetValue.Hidden))
    }

    @Test
    fun intentionalFastDownwardFlick_isAllowed() {
        val clock = TestTimeSource()
        val gate = createGate(clock)

        gate.onGestureStart(timeMs = 0L, offsetPx = 0f)
        gate.onGestureMove(timeMs = 20L, offsetPx = 50f)
        gate.onGestureMove(timeMs = 40L, offsetPx = 120f)
        gate.onGestureEnd(timeMs = 56L, offsetPx = 180f) // ~3200 px/s >= 1000 px/s

        assertTrue(gate.shouldAllowValueChange(SheetValue.Hidden))
    }

    @Test
    fun singleFrameFastDownwardFlickDeliveredOnEnd_isAllowed() {
        val clock = TestTimeSource()
        val gate = createGate(clock)

        gate.onGestureStart(timeMs = 0L, offsetPx = 0f)
        gate.onGestureEnd(timeMs = 30L, offsetPx = 120f) // 4000 px/s >= 1000 px/s

        assertTrue(gate.shouldAllowValueChange(SheetValue.Hidden))
    }

    @Test
    fun dragDownThenNudgeBackUp_isBlocked() {
        val clock = TestTimeSource()
        val gate = createGate(clock)

        gate.onGestureStart(timeMs = 0L, offsetPx = 0f)
        gate.onGestureMove(timeMs = 40L, offsetPx = 200f)
        gate.onGestureMove(timeMs = 80L, offsetPx = 170f)
        gate.onGestureEnd(timeMs = 100L, offsetPx = 150f)

        assertFalse(gate.shouldAllowValueChange(SheetValue.Hidden))
    }

    @Test
    fun backdropScrimTapWithoutDrag_isAllowed() {
        val clock = TestTimeSource()
        val gate = createGate(clock)

        // No pointer drag occurred on the sheet surface before scrim tap
        assertTrue(gate.shouldAllowValueChange(SheetValue.Hidden))
    }

    @Test
    fun backdropScrimTapAfterBlockedDrag_isAllowedImmediately() {
        val clock = TestTimeSource()
        val gate = createGate(clock)

        gate.onGestureStart(timeMs = 0L, offsetPx = 0f)
        gate.onGestureMove(timeMs = 50L, offsetPx = 180f)
        gate.onGestureEnd(timeMs = 200L, offsetPx = 180f)

        // First call from sheet settle is blocked and consumes the drag gate
        assertFalse(gate.shouldAllowValueChange(SheetValue.Hidden))
        // Subsequent scrim tap is allowed right away
        assertTrue(gate.shouldAllowValueChange(SheetValue.Hidden))
    }

    @Test
    fun backdropScrimTapAfterDecisionWindowExpires_isAllowed() {
        val clock = TestTimeSource()
        val gate = createGate(clock)

        gate.onGestureStart(timeMs = 0L, offsetPx = 0f)
        gate.onGestureMove(timeMs = 30L, offsetPx = 40f)
        gate.onGestureEnd(timeMs = 60L, offsetPx = 40f)
        // Small drag never triggered settle(Hidden); user taps scrim 200ms later
        clock += 200.milliseconds

        assertTrue(gate.shouldAllowValueChange(SheetValue.Hidden))
    }

    @Test
    fun nonHiddenTransitions_areAlwaysAllowed() {
        val clock = TestTimeSource()
        val gate = createGate(clock)

        assertTrue(gate.shouldAllowValueChange(SheetValue.Expanded))
        assertTrue(gate.shouldAllowValueChange(SheetValue.PartiallyExpanded))
    }
}
