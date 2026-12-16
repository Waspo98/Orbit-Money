package app.overbay.orbit.ui.dashboard.dialogs

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutLinearInEasing
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import app.overbay.orbit.data.model.Category
import app.overbay.orbit.domain.ReviewQueueCandidate
import app.overbay.orbit.theme.OrbitTheme
import app.overbay.orbit.ui.dashboard.DashboardAction
import app.overbay.orbit.util.LocalOrbitHaptics
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.roundToInt

private val ReviewCardSnapBackSpring = spring<Float>(dampingRatio = 0.78f, stiffness = 620f, visibilityThreshold = 1f)
private val ReviewCardZoomInSpring = spring<Float>(dampingRatio = 0.72f, stiffness = 700f, visibilityThreshold = 0.002f)

/**
 * Interactive card-stack stage for "Categorize Recent Transactions".
 *
 * Renders up to 3 layered cards (active card, next card peeking behind, and a 3rd depth layer)
 * with zero-recomposition Draw-phase transforms, horizontal-priority gesture capture,
 * velocity-aware instant swipe exits, and a snappy zoom-in entrance for each new card.
 */
@Composable
internal fun ReviewSwipeStage(
    currentTxn: ReviewQueueCandidate,
    nextTxn: ReviewQueueCandidate?,
    hasThirdCard: Boolean,
    currentIndex: Int,
    batchReviewed: Int,
    category: Category?,
    nextCategory: Category?,
    isStageActive: Boolean,
    onAction: (DashboardAction) -> Unit
) {
    val haptics = LocalOrbitHaptics.current
    val colors = OrbitTheme.colors
    val density = LocalDensity.current
    val scope = rememberCoroutineScope()
    val canGoBack = currentIndex > 0
    val thresholdPx = with(density) { 96.dp.toPx() }
    val flickMinDragPx = with(density) { 28.dp.toPx() }
    val flickVelocityPx = with(density) { 550.dp.toPx() }
    val exitPx = with(density) { 420.dp.toPx() }
    val toneThresholdPx = with(density) { 18.dp.toPx() }
    val secondCardOffsetYPx = with(density) { 12.dp.toPx() }
    val thirdCardOffsetYPx = with(density) { 22.dp.toPx() }

    // Non-observable holder so card transitions do not mutate Compose state during composition.
    val lastExitWasSwipe = remember { BooleanArray(1) }

    val animOffsetX = remember(currentTxn.id, currentIndex) { Animatable(0f) }
    var isDragging by remember(currentTxn.id, currentIndex) { mutableStateOf(false) }
    var dragOffsetX by remember(currentTxn.id, currentIndex) { mutableFloatStateOf(0f) }
    var isExiting by remember(currentTxn.id, currentIndex) { mutableStateOf(false) }
    val activeExitJob = remember(currentTxn.id, currentIndex) { arrayOfNulls<Job>(1) }

    val startScale = remember(currentTxn.id, currentIndex) {
        val fromSwipe = lastExitWasSwipe[0]
        lastExitWasSwipe[0] = false
        if (fromSwipe) 0.94f else 0.88f
    }
    val enterScale = remember(currentTxn.id, currentIndex) { Animatable(startScale) }
    LaunchedEffect(currentTxn.id, currentIndex) {
        enterScale.animateTo(1f, ReviewCardZoomInSpring)
    }
    // Reset card if AnimatedContent reuses this composition on a fast Back from Category Picker.
    LaunchedEffect(isStageActive, currentTxn.id, currentIndex) {
        if (isStageActive && isExiting) {
            activeExitJob[0]?.cancel()
            activeExitJob[0] = null
            animOffsetX.snapTo(0f)
            dragOffsetX = 0f
            isDragging = false
            isExiting = false
            enterScale.snapTo(0.88f)
            enterScale.animateTo(1f, ReviewCardZoomInSpring)
        }
    }
    DisposableEffect(currentTxn.id, currentIndex) {
        onDispose {
            activeExitJob[0]?.cancel()
            activeExitJob[0] = null
        }
    }

    fun currentOffsetX(): Float = if (isDragging) dragOffsetX else animOffsetX.value

    fun exitDurationMs(startX: Float, targetX: Float, velocityX: Float): Int {
        val remaining = abs(targetX - startX)
        val speedBoost = (abs(velocityX) / exitPx).coerceIn(0f, 3f)
        val raw = (130f * (remaining / exitPx).coerceIn(0.45f, 1f)) - (speedBoost * 18f)
        return raw.roundToInt().coerceIn(70, 135)
    }

    fun launchExit(targetX: Float, startX: Float, velocityX: Float, action: DashboardAction) {
        activeExitJob[0] = scope.launch(start = CoroutineStart.UNDISPATCHED) {
            animOffsetX.snapTo(startX)
            isDragging = false
            // Directional off-screen fling accelerates out without bouncing back into the viewport
            animOffsetX.animateTo(
                targetValue = targetX,
                animationSpec = tween(
                    durationMillis = exitDurationMs(startX, targetX, velocityX),
                    easing = FastOutLinearInEasing
                )
            )
            onAction(action)
        }
    }

    fun triggerApprove(startX: Float = currentOffsetX(), velocityX: Float = 0f, fromSwipe: Boolean = false) {
        if (isExiting) return
        isExiting = true
        lastExitWasSwipe[0] = fromSwipe
        haptics.confirm()
        launchExit(exitPx, startX, velocityX, DashboardAction.ApproveReviewTransaction)
    }

    fun triggerReject(startX: Float = currentOffsetX(), velocityX: Float = 0f) {
        if (isExiting) return
        isExiting = true
        haptics.tick()
        launchExit(-exitPx, startX, velocityX, DashboardAction.RejectReviewTransaction)
    }

    fun snapBack(startX: Float) {
        scope.launch(start = CoroutineStart.UNDISPATCHED) {
            animOffsetX.snapTo(startX)
            isDragging = false
            animOffsetX.animateTo(0f, ReviewCardSnapBackSpring)
        }
    }

    val cardTone by remember(currentTxn.id, currentIndex, toneThresholdPx) {
        derivedStateOf {
            val x = currentOffsetX()
            when {
                x > toneThresholdPx -> "yes"
                x < -toneThresholdPx -> "no"
                else -> ""
            }
        }
    }

    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Surface(
                shape = CircleShape,
                color = MaterialTheme.colorScheme.surface,
                border = BorderStroke(1.dp, colors.cardBorder),
                modifier = Modifier
                    .size(30.dp)
                    .alpha(if (canGoBack) 1f else 0.36f)
                    .clip(CircleShape)
                    .clickable(enabled = canGoBack && !isExiting) {
                        haptics.tick()
                        onAction(DashboardAction.GoBackReviewTransaction)
                    }
            ) {
                Box(contentAlignment = Alignment.Center, modifier = Modifier.fillMaxSize()) {
                    Text("←", style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.ExtraBold, color = MaterialTheme.colorScheme.onSurface)
                }
            }
            Text("${minOf(batchReviewed + 1, 10)} of 10", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Text("Is this category correct?", style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onSurface)
    }

    Spacer(modifier = Modifier.height(14.dp))

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 4.dp, bottom = 22.dp),
        contentAlignment = Alignment.Center
    ) {
        // 3rd depth layer behind the next card in the stack.
        if (hasThirdCard) {
            ReviewStackDepthCard(
                modifier = Modifier
                    .widthIn(max = 390.dp)
                    .graphicsLayer {
                        val lift = (currentOffsetX() / thresholdPx).coerceIn(0f, 1f)
                        val scale = 0.88f + 0.05f * lift
                        scaleX = scale
                        scaleY = scale
                        translationY = thirdCardOffsetYPx - (thirdCardOffsetYPx - secondCardOffsetYPx) * lift
                        alpha = 0.45f + 0.27f * lift
                    }
            )
        }

        // Next card peeking behind the active card; rises and zooms up as you swipe right to confirm.
        if (nextTxn != null) {
            key(nextTxn.id, currentIndex + 1) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .graphicsLayer {
                            val rightProgress = (currentOffsetX() / thresholdPx).coerceIn(0f, 1f)
                            val scale = 0.93f + 0.055f * rightProgress
                            scaleX = scale
                            scaleY = scale
                            translationY = secondCardOffsetYPx * (1f - rightProgress)
                            alpha = 0.82f + 0.16f * rightProgress
                        },
                    contentAlignment = Alignment.Center
                ) {
                    ReviewTransactionCardContent(
                        txn = nextTxn,
                        category = nextCategory,
                        cardTone = "",
                        modifier = Modifier.widthIn(max = 390.dp)
                    )
                }
            }
        }

        // Active top card with horizontal-priority drag & snappy zoom-in entrance.
        key(currentTxn.id, currentIndex) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .pointerInput(currentTxn.id, currentIndex) {
                        detectReviewCardDrag(
                            isLocked = { isExiting },
                            onDragStart = {
                                scope.launch(start = CoroutineStart.UNDISPATCHED) {
                                    animOffsetX.stop()
                                }
                                dragOffsetX = animOffsetX.value
                                isDragging = true
                            },
                            onDragDelta = { dx ->
                                dragOffsetX += dx
                            },
                            onDragEnd = { velocityX ->
                                val x = dragOffsetX
                                when {
                                    x >= thresholdPx || (x > flickMinDragPx && velocityX >= flickVelocityPx) ->
                                        triggerApprove(x, velocityX, fromSwipe = true)
                                    x <= -thresholdPx || (x < -flickMinDragPx && velocityX <= -flickVelocityPx) ->
                                        triggerReject(x, velocityX)
                                    else -> snapBack(x)
                                }
                            },
                            onDragCancel = {
                                if (!isExiting) snapBack(dragOffsetX)
                            }
                        )
                    }
                    .graphicsLayer {
                        val x = currentOffsetX()
                        val zoom = enterScale.value
                        val entranceFraction = ((1f - zoom) / (1f - startScale).coerceAtLeast(0.01f))
                            .coerceIn(0f, 1f)
                        translationX = x
                        translationY = entranceFraction * secondCardOffsetYPx
                        scaleX = zoom
                        scaleY = zoom
                        rotationZ = (x / 48f).coerceIn(-7f, 7f)
                    },
                contentAlignment = Alignment.Center
            ) {
                ReviewTransactionCardContent(
                    txn = currentTxn,
                    category = category,
                    cardTone = cardTone,
                    modifier = Modifier.widthIn(max = 390.dp)
                )
            }
        }
    }

    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = "← Change",
            style = MaterialTheme.typography.labelMedium,
            fontWeight = FontWeight.Bold,
            color = colors.expense,
            modifier = Modifier
                .graphicsLayer {
                    val progress = (-currentOffsetX() / thresholdPx).coerceIn(0f, 1f)
                    val s = 1f + 0.14f * progress
                    scaleX = s
                    scaleY = s
                }
                .clip(RoundedCornerShape(8.dp))
                .clickable { triggerReject() }
                .padding(vertical = 4.dp, horizontal = 6.dp)
        )
        Surface(
            shape = CircleShape,
            color = MaterialTheme.colorScheme.surfaceContainerLow,
            border = BorderStroke(1.dp, colors.cardBorder)
        ) {
            Text(
                text = "‹  ›",
                style = MaterialTheme.typography.labelSmall,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp)
            )
        }
        Text(
            text = "Confirm →",
            style = MaterialTheme.typography.labelMedium,
            fontWeight = FontWeight.Bold,
            color = MaterialTheme.colorScheme.primary,
            modifier = Modifier
                .graphicsLayer {
                    val progress = (currentOffsetX() / thresholdPx).coerceIn(0f, 1f)
                    val s = 1f + 0.14f * progress
                    scaleX = s
                    scaleY = s
                }
                .clip(RoundedCornerShape(8.dp))
                .clickable { triggerApprove() }
                .padding(vertical = 4.dp, horizontal = 6.dp)
        )
    }

    Spacer(modifier = Modifier.height(14.dp))
    HorizontalDivider(color = colors.cardBorder)
    Spacer(modifier = Modifier.height(12.dp))

    Row(
        modifier = Modifier.fillMaxWidth().height(IntrinsicSize.Min),
        horizontalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        OutlinedButton(
            onClick = { haptics.tick(); onAction(DashboardAction.OpenReviewTransactionEditor) },
            enabled = !isExiting,
            shape = RoundedCornerShape(12.dp),
            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp),
            modifier = Modifier.weight(1f).fillMaxHeight().heightIn(min = 48.dp)
        ) {
            Text(
                text = "Edit Transaction",
                fontWeight = FontWeight.SemiBold,
                textAlign = androidx.compose.ui.text.style.TextAlign.Center
            )
        }
        OutlinedButton(
            onClick = { haptics.tick(); onAction(DashboardAction.OpenReviewRuleCreator) },
            enabled = !isExiting,
            shape = RoundedCornerShape(12.dp),
            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp),
            modifier = Modifier.weight(1f).fillMaxHeight().heightIn(min = 48.dp)
        ) {
            Text(
                text = "Create A Rule",
                fontWeight = FontWeight.SemiBold,
                textAlign = androidx.compose.ui.text.style.TextAlign.Center
            )
        }
    }
    Spacer(modifier = Modifier.height(10.dp))
    OutlinedButton(
        onClick = { haptics.tick(); onAction(DashboardAction.SkipReviewTransaction) },
        enabled = !isExiting, shape = RoundedCornerShape(12.dp), modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)
    ) { Text("Skip For Now", fontWeight = FontWeight.SemiBold) }
}
