package app.overbay.orbit.util

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import kotlin.math.roundToInt

@OptIn(ExperimentalComposeUiApi::class)
@Composable
actual fun rememberDevicePosture(): DevicePosture {
    val windowInfo = LocalWindowInfo.current
    val density = LocalDensity.current.density.coerceAtLeast(1f)
    val containerSize = windowInfo.containerSize
    val widthDp = (containerSize.width / density).roundToInt()
    val heightDp = (containerSize.height / density).roundToInt()
    val isLandscape = widthDp > heightDp

    return remember(widthDp, heightDp, isLandscape) {
        DevicePosture(
            isFoldable = false,
            isFolded = false,
            isLandscape = isLandscape,
            screenWidthDp = widthDp,
            screenHeightDp = heightDp,
            isInMultiWindowMode = false
        )
    }
}
