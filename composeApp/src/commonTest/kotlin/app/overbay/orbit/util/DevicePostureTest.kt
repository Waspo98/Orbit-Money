package app.overbay.orbit.util

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class DevicePostureTest {

    @Test
    fun verticalHingeSplitRatioComputesAndClamps() {
        val flat = DevicePosture(
            isFoldable = true,
            isFolded = false,
            screenWidthDp = 800,
            screenHeightDp = 840,
            hingeOrientation = HingeOrientation.VERTICAL,
            hingeState = HingeState.FLAT,
            hingeCenterDp = 400,
            hingeSizeDp = 0
        )
        assertTrue(flat.hasVerticalHinge)
        assertFalse(flat.isBookPosture)
        assertEquals(0.5f, flat.hingeSplitRatio)
        assertEquals(20, flat.verticalHingeGutterDp)

        val offCenterLow = flat.copy(hingeCenterDp = 120)
        assertEquals(0.35f, offCenterLow.hingeSplitRatio)

        val offCenterHigh = flat.copy(hingeCenterDp = 700)
        assertEquals(0.65f, offCenterHigh.hingeSplitRatio)

        val wideHinge = flat.copy(hingeSizeDp = 32)
        assertEquals(32, wideHinge.verticalHingeGutterDp)
    }

    @Test
    fun verticalHingeIgnoredWhenFoldedOrMultiWindow() {
        val folded = DevicePosture(
            isFoldable = true,
            isFolded = true,
            screenWidthDp = 412,
            hingeOrientation = HingeOrientation.VERTICAL,
            hingeState = HingeState.FLAT,
            hingeCenterDp = 206
        )
        assertFalse(folded.hasVerticalHinge)
        assertNull(folded.hingeSplitRatio)
        assertEquals(14, folded.verticalHingeGutterDp)

        val multiWindow = folded.copy(
            isFolded = false,
            isInMultiWindowMode = true,
            screenWidthDp = 800,
            hingeCenterDp = 400
        )
        assertFalse(multiWindow.hasVerticalHinge)
        assertNull(multiWindow.hingeSplitRatio)
    }

    @Test
    fun bookPostureDetectedForVerticalHalfOpened() {
        val book = DevicePosture(
            isFoldable = true,
            isFolded = false,
            screenWidthDp = 800,
            hingeOrientation = HingeOrientation.VERTICAL,
            hingeState = HingeState.HALF_OPENED,
            hingeCenterDp = 400
        )
        assertTrue(book.isBookPosture)
        assertTrue(book.hasVerticalHinge)
        assertFalse(book.isTabletop)
    }

    @Test
    fun tabletopDetectedOnlyForHorizontalHalfOpenedOutsideMultiWindow() {
        val tabletop = DevicePosture(
            isFoldable = true,
            isFolded = false,
            screenWidthDp = 800,
            screenHeightDp = 700,
            hingeOrientation = HingeOrientation.HORIZONTAL,
            hingeState = HingeState.HALF_OPENED,
            hingeTopDp = 350,
            hingeCenterDp = 350
        )
        assertTrue(tabletop.isTabletop)
        assertEquals(0.5f, tabletop.tabletopTopFraction)

        val clampedLow = tabletop.copy(hingeTopDp = 100)
        assertEquals(0.32f, clampedLow.tabletopTopFraction)

        val clampedHigh = tabletop.copy(hingeTopDp = 620)
        assertEquals(0.68f, clampedHigh.tabletopTopFraction)

        val flatHorizontal = tabletop.copy(hingeState = HingeState.FLAT)
        assertFalse(flatHorizontal.isTabletop)
        assertNull(flatHorizontal.tabletopTopFraction)

        val multiWindow = tabletop.copy(isInMultiWindowMode = true)
        assertFalse(multiWindow.isTabletop)
        assertNull(multiWindow.tabletopTopFraction)
    }
}
