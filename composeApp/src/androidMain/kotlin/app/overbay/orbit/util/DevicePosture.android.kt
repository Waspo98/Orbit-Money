package app.overbay.orbit.util

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.content.res.Configuration
import androidx.activity.ComponentActivity
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.core.app.MultiWindowModeChangedInfo
import androidx.core.util.Consumer
import androidx.window.layout.FoldingFeature
import androidx.window.layout.WindowInfoTracker
import kotlinx.coroutines.CancellationException
import kotlin.math.roundToInt

private tailrec fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> {
        val next = baseContext
        if (next == null || next === this) null else next.findActivity()
    }
    else -> null
}

@Composable
actual fun rememberDevicePosture(): DevicePosture {
    val context = LocalContext.current
    val configuration = LocalConfiguration.current
    val density = LocalDensity.current.density.coerceAtLeast(1f)
    val activity = remember(context) { context.findActivity() }
    val isLandscape = configuration.orientation == Configuration.ORIENTATION_LANDSCAPE
    val widthDp = configuration.screenWidthDp
    val heightDp = configuration.screenHeightDp

    var listenerMultiWindowMode by remember(activity) {
        mutableStateOf(activity?.isInMultiWindowMode == true)
    }

    var foldingFeature by remember(activity) {
        mutableStateOf<FoldingFeature?>(null)
    }

    DisposableEffect(activity) {
        val componentActivity = activity as? ComponentActivity
        if (componentActivity != null) {
            listenerMultiWindowMode = componentActivity.isInMultiWindowMode
            val listener = Consumer<MultiWindowModeChangedInfo> { info ->
                listenerMultiWindowMode = info.isInMultiWindowMode
            }
            componentActivity.addOnMultiWindowModeChangedListener(listener)
            onDispose {
                componentActivity.removeOnMultiWindowModeChangedListener(listener)
            }
        } else {
            onDispose {}
        }
    }

    LaunchedEffect(activity) {
        if (activity != null) {
            try {
                WindowInfoTracker.getOrCreate(activity)
                    .windowLayoutInfo(activity)
                    .collect { info ->
                        foldingFeature = info.displayFeatures
                            .filterIsInstance<FoldingFeature>()
                            .firstOrNull()
                    }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Throwable) {
                // Ignore unsupported WindowManager providers on non-standard OEM builds
            }
        }
    }

    val isInMultiWindowMode = if (activity is ComponentActivity) {
        listenerMultiWindowMode
    } else {
        remember(activity, configuration) { activity?.isInMultiWindowMode == true }
    }

    val feature = foldingFeature
    val hingeOrientation = when (feature?.orientation) {
        FoldingFeature.Orientation.VERTICAL -> HingeOrientation.VERTICAL
        FoldingFeature.Orientation.HORIZONTAL -> HingeOrientation.HORIZONTAL
        else -> HingeOrientation.NONE
    }
    val hingeState = when (feature?.state) {
        FoldingFeature.State.HALF_OPENED -> HingeState.HALF_OPENED
        FoldingFeature.State.FLAT -> HingeState.FLAT
        else -> HingeState.NONE
    }
    val hingeCenterDp = when (feature?.orientation) {
        FoldingFeature.Orientation.VERTICAL -> (feature.bounds.centerX() / density).roundToInt()
        FoldingFeature.Orientation.HORIZONTAL -> (feature.bounds.centerY() / density).roundToInt()
        else -> 0
    }
    val hingeSizeDp = when (feature?.orientation) {
        FoldingFeature.Orientation.VERTICAL -> (feature.bounds.width() / density).roundToInt()
        FoldingFeature.Orientation.HORIZONTAL -> (feature.bounds.height() / density).roundToInt()
        else -> 0
    }
    val hingeTopDp = if (feature?.orientation == FoldingFeature.Orientation.HORIZONTAL) {
        (feature.bounds.top / density).roundToInt()
    } else 0

    val isFoldableHardware = remember(context) { FoldableDetector.isFoldableDevice(context) }
    val isFoldable = isFoldableHardware || feature != null || (widthDp in 550..900 && !isLandscape)
    val isFolded = isFoldable && widthDp < 600

    return remember(
        widthDp,
        heightDp,
        isLandscape,
        isFoldable,
        isFolded,
        isInMultiWindowMode,
        hingeOrientation,
        hingeState,
        hingeCenterDp,
        hingeSizeDp,
        hingeTopDp
    ) {
        DevicePosture(
            isFoldable = isFoldable,
            isFolded = isFolded,
            isLandscape = isLandscape,
            screenWidthDp = widthDp,
            screenHeightDp = heightDp,
            isInMultiWindowMode = isInMultiWindowMode,
            hingeOrientation = hingeOrientation,
            hingeState = hingeState,
            hingeCenterDp = hingeCenterDp,
            hingeSizeDp = hingeSizeDp,
            hingeTopDp = hingeTopDp
        )
    }
}
