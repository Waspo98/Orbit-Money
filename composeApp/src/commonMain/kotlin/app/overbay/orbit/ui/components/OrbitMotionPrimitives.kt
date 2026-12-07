package app.overbay.orbit.ui.components

import androidx.compose.animation.AnimatedContentTransitionScope
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.AnimatedVisibilityScope
import androidx.compose.animation.ContentTransform
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.expandHorizontally
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.shrinkHorizontally
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.interaction.InteractionSource
import androidx.compose.foundation.interaction.PressInteraction
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.SuspendingPointerInputModifierNode
import androidx.compose.ui.layout.Measurable
import androidx.compose.ui.layout.MeasureResult
import androidx.compose.ui.layout.MeasureScope
import androidx.compose.ui.node.DelegatingNode
import androidx.compose.ui.node.LayoutModifierNode
import androidx.compose.ui.node.ModifierNodeElement
import androidx.compose.ui.platform.InspectorInfo
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.overbay.orbit.theme.OrbitSprings
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/**
 * Tactile M3E press feedback modifier powered by [OrbitSprings.TactilePressSpring].
 * Implemented as a zero-subcomposition [Modifier.Node] with zero idle GPU layer allocation:
 * only applies a scale layer while actively pressed/animating.
 */
fun Modifier.orbitTactilePress(
    enabled: Boolean = true,
    pressedScale: Float = 0.975f,
    interactionSource: InteractionSource? = null
): Modifier = if (!enabled) {
    this
} else {
    this then OrbitTactilePressElement(
        pressedScale = pressedScale,
        interactionSource = interactionSource
    )
}

private data class OrbitTactilePressElement(
    val pressedScale: Float,
    val interactionSource: InteractionSource?
) : ModifierNodeElement<OrbitTactilePressNode>() {
    override fun create(): OrbitTactilePressNode =
        OrbitTactilePressNode(pressedScale = pressedScale, interactionSource = interactionSource)

    override fun update(node: OrbitTactilePressNode) {
        node.updateParams(pressedScale = pressedScale, interactionSource = interactionSource)
    }

    override fun InspectorInfo.inspectableProperties() {
        name = "orbitTactilePress"
        properties["pressedScale"] = pressedScale
    }
}

private class OrbitTactilePressNode(
    private var pressedScale: Float,
    private var interactionSource: InteractionSource?
) : DelegatingNode(), LayoutModifierNode {

    private val scaleAnim = Animatable(1f)
    private var interactionJob: Job? = null
    private var animJob: Job? = null
    private var passivePointerNode: SuspendingPointerInputModifierNode? = null

    override fun onAttach() {
        if (scaleAnim.value != 1f) {
            animJob?.cancel()
            animJob = coroutineScope.launch { scaleAnim.snapTo(1f) }
        }
        syncObservationMode()
    }

    override fun onDetach() {
        interactionJob?.cancel()
        interactionJob = null
        animJob?.cancel()
        animJob = null
    }

    fun updateParams(pressedScale: Float, interactionSource: InteractionSource?) {
        val sourceChanged = this.interactionSource !== interactionSource
        this.pressedScale = pressedScale
        this.interactionSource = interactionSource
        if (isAttached && sourceChanged) {
            animatePressed(false)
            syncObservationMode()
        }
    }

    private fun animatePressed(pressed: Boolean) {
        if (!isAttached) return
        val target = if (pressed) pressedScale else 1f
        if (scaleAnim.targetValue == target && !scaleAnim.isRunning) return
        animJob?.cancel()
        animJob = coroutineScope.launch {
            scaleAnim.animateTo(
                targetValue = target,
                animationSpec = OrbitSprings.TactilePressSpring
            )
        }
    }

    private fun syncObservationMode() {
        interactionJob?.cancel()
        interactionJob = null
        val source = interactionSource
        if (source != null) {
            passivePointerNode?.let { undelegate(it) }
            passivePointerNode = null
            interactionJob = coroutineScope.launch {
                val activePresses = mutableListOf<PressInteraction.Press>()
                source.interactions.collect { interaction ->
                    when (interaction) {
                        is PressInteraction.Press -> activePresses.add(interaction)
                        is PressInteraction.Release -> activePresses.remove(interaction.press)
                        is PressInteraction.Cancel -> activePresses.remove(interaction.press)
                    }
                    animatePressed(activePresses.isNotEmpty())
                }
            }
        } else if (passivePointerNode == null) {
            passivePointerNode = delegate(
                SuspendingPointerInputModifierNode {
                    val touchSlop = viewConfiguration.touchSlop
                    awaitEachGesture {
                        val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                        var abortedBeforePress = false
                        withTimeoutOrNull(85L) {
                            while (true) {
                                val event = awaitPointerEvent(PointerEventPass.Final)
                                val change = event.changes.firstOrNull { it.id == down.id }
                                    ?: event.changes.firstOrNull()
                                if (change == null ||
                                    !change.pressed ||
                                    (change.position - down.position).getDistance() > touchSlop
                                ) {
                                    abortedBeforePress = true
                                    break
                                }
                            }
                        }
                        if (!abortedBeforePress) {
                            animatePressed(true)
                            try {
                                while (true) {
                                    val event = awaitPointerEvent(PointerEventPass.Final)
                                    val change = event.changes.firstOrNull { it.id == down.id }
                                        ?: event.changes.firstOrNull()
                                    if (change == null ||
                                        !change.pressed ||
                                        (change.position - down.position).getDistance() > touchSlop
                                    ) {
                                        break
                                    }
                                }
                            } finally {
                                animatePressed(false)
                            }
                        }
                    }
                }
            )
        }
    }

    override fun MeasureScope.measure(
        measurable: Measurable,
        constraints: Constraints
    ): MeasureResult {
        val placeable = measurable.measure(constraints)
        return layout(placeable.width, placeable.height) {
            val s = scaleAnim.value
            if (s == 1f) {
                placeable.place(0, 0)
            } else {
                placeable.placeWithLayer(0, 0) {
                    scaleX = s
                    scaleY = s
                }
            }
        }
    }
}

/**
 * Rotating accordion chevron standardized on [OrbitSprings.FloatSpatialFast].
 */
@Composable
fun OrbitExpandableChevron(
    expanded: Boolean,
    modifier: Modifier = Modifier,
    size: Dp = 18.dp,
    tint: Color = MaterialTheme.colorScheme.onSurfaceVariant,
    contentDescription: String? = null
) {
    val rotation by animateFloatAsState(
        targetValue = if (expanded) 180f else 0f,
        animationSpec = OrbitSprings.FloatSpatialFast,
        label = "orbitChevronRotation"
    )
    Icon(
        imageVector = Icons.Default.KeyboardArrowDown,
        contentDescription = contentDescription,
        tint = tint,
        modifier = modifier
            .size(size)
            .graphicsLayer { rotationZ = rotation }
    )
}

/**
 * Standardized M3E vertical accordion container pairing snappy spatial expansion
 * with critically-damped opacity fade (~200ms open/close).
 */
@Composable
fun OrbitAccordionVisibility(
    visible: Boolean,
    modifier: Modifier = Modifier,
    content: @Composable AnimatedVisibilityScope.() -> Unit
) {
    AnimatedVisibility(
        visible = visible,
        enter = expandVertically(animationSpec = OrbitSprings.IntSizeAccordionFast) +
            fadeIn(animationSpec = OrbitSprings.FloatEffectsFast),
        exit = shrinkVertically(animationSpec = OrbitSprings.IntSizeAccordionFast) +
            fadeOut(animationSpec = OrbitSprings.FloatEffectsFast),
        modifier = modifier,
        content = content
    )
}

/**
 * Standardized horizontal M3E reveal pairing snappy spatial expand/shrink with fast fade.
 */
@Composable
fun OrbitHorizontalReveal(
    visible: Boolean,
    modifier: Modifier = Modifier,
    expandFrom: Alignment.Horizontal = Alignment.End,
    content: @Composable AnimatedVisibilityScope.() -> Unit
) {
    AnimatedVisibility(
        visible = visible,
        enter = expandHorizontally(
            animationSpec = OrbitSprings.IntSizeSpatialFast,
            expandFrom = expandFrom
        ) + fadeIn(animationSpec = OrbitSprings.FloatEffectsFast),
        exit = shrinkHorizontally(
            animationSpec = OrbitSprings.IntSizeSpatialFast,
            shrinkTowards = expandFrom
        ) + fadeOut(animationSpec = OrbitSprings.FloatEffectsFast),
        modifier = modifier,
        content = content
    )
}

/**
 * Standardized bouncy badge/stamp/icon reveal pairing [OrbitSprings.FloatSpatialFast] scale with
 * critically damped fade.
 */
@Composable
fun OrbitScaleBadgeVisibility(
    visible: Boolean,
    modifier: Modifier = Modifier,
    initialScale: Float = 0.8f,
    content: @Composable AnimatedVisibilityScope.() -> Unit
) {
    AnimatedVisibility(
        visible = visible,
        enter = scaleIn(
            animationSpec = OrbitSprings.FloatSpatialFast,
            initialScale = initialScale
        ) + fadeIn(animationSpec = OrbitSprings.FloatEffectsFast),
        exit = scaleOut(
            animationSpec = OrbitSprings.FloatSpatialFast,
            targetScale = initialScale
        ) + fadeOut(animationSpec = OrbitSprings.FloatEffectsFast),
        modifier = modifier,
        content = content
    )
}

/**
 * M3E [ContentTransform] for form/card mode switches that change height while swapping content.
 */
fun AnimatedContentTransitionScope<*>.orbitMorphContentTransform(
    clip: Boolean = true
): ContentTransform =
    ((fadeIn(animationSpec = OrbitSprings.FloatEffectsFast) +
        expandVertically(
            animationSpec = OrbitSprings.IntSizeAccordionFast,
            expandFrom = Alignment.Top
        )) togetherWith
        (fadeOut(animationSpec = OrbitSprings.FloatEffectsFast) +
            shrinkVertically(
                animationSpec = OrbitSprings.IntSizeAccordionFast,
                shrinkTowards = Alignment.Top
            ))).using(SizeTransform(clip = clip) { _, _ -> OrbitSprings.IntSizeSpatialDefault })

/**
 * M3E critically-damped crossfade [ContentTransform] for loading, empty-state, and tab swaps.
 */
fun AnimatedContentTransitionScope<*>.orbitFadeContentTransform(): ContentTransform =
    fadeIn(animationSpec = OrbitSprings.FloatEffectsDefault) togetherWith
        fadeOut(animationSpec = OrbitSprings.FloatEffectsFast)
