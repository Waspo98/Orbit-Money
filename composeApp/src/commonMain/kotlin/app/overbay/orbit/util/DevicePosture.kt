package app.overbay.orbit.util

import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.compositionLocalOf

enum class PostureMode {
    COMPACT_PHONE,
    UNFOLDED_FOLDABLE,
    TABLET_DESKTOP
}

enum class HingeOrientation {
    NONE,
    VERTICAL,
    HORIZONTAL
}

enum class HingeState {
    NONE,
    FLAT,
    HALF_OPENED
}

@Immutable
data class DevicePosture(
    val isFoldable: Boolean = false,
    val isFolded: Boolean = false,
    val isLandscape: Boolean = false,
    val screenWidthDp: Int = 360,
    val screenHeightDp: Int = 640,
    val isInMultiWindowMode: Boolean = false,
    val hingeOrientation: HingeOrientation = HingeOrientation.NONE,
    val hingeState: HingeState = HingeState.NONE,
    val hingeCenterDp: Int = 0,
    val hingeSizeDp: Int = 0,
    val hingeTopDp: Int = 0,
    val hingeIsSeparating: Boolean = false
) {
    val mode: PostureMode
        get() = when {
            screenWidthDp >= 1100 || (screenWidthDp >= 840 && isLandscape) -> PostureMode.TABLET_DESKTOP
            isFoldable && !isFolded -> PostureMode.UNFOLDED_FOLDABLE
            screenWidthDp >= 600 -> PostureMode.UNFOLDED_FOLDABLE
            else -> PostureMode.COMPACT_PHONE
        }

    val isTabletOrDesktop: Boolean get() = mode == PostureMode.TABLET_DESKTOP
    val isUnfoldedOrWide: Boolean get() = mode != PostureMode.COMPACT_PHONE
    val supportsTwoPane: Boolean get() = isUnfoldedOrWide

    val isTabletop: Boolean
        get() = hingeState == HingeState.HALF_OPENED &&
            hingeOrientation == HingeOrientation.HORIZONTAL &&
            !isInMultiWindowMode

    val isBookPosture: Boolean
        get() = hingeState == HingeState.HALF_OPENED &&
            hingeOrientation == HingeOrientation.VERTICAL &&
            !isInMultiWindowMode

    val hasVerticalHinge: Boolean
        get() = hingeOrientation == HingeOrientation.VERTICAL &&
            !isFolded &&
            !isInMultiWindowMode

    val hingeSplitRatio: Float?
        get() = if (hasVerticalHinge && screenWidthDp > 0 && hingeCenterDp > 0) {
            (hingeCenterDp.toFloat() / screenWidthDp.toFloat()).coerceIn(0.35f, 0.65f)
        } else null

    val tabletopTopFraction: Float?
        get() = if (isTabletop && screenHeightDp > 0 && hingeTopDp > 0) {
            (hingeTopDp.toFloat() / screenHeightDp.toFloat()).coerceIn(0.32f, 0.68f)
        } else null

    val verticalHingeGutterDp: Int
        get() = if (hasVerticalHinge) maxOf(hingeSizeDp, 20) else 14
}

val LocalDevicePosture = compositionLocalOf { DevicePosture() }

@Composable
expect fun rememberDevicePosture(): DevicePosture
