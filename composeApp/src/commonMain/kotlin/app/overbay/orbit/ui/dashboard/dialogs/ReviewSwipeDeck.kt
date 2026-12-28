package app.overbay.orbit.ui.dashboard.dialogs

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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import app.overbay.orbit.theme.OrbitTheme
import app.overbay.orbit.ui.dashboard.DashboardAction
import app.overbay.orbit.util.LocalOrbitHaptics

@Composable
internal fun ReviewSwipeStageHeader(
    canGoBack: Boolean,
    isExiting: Boolean,
    batchReviewed: Int,
    onBack: () -> Unit
) {
    val haptics = LocalOrbitHaptics.current
    val colors = OrbitTheme.colors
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
                        onBack()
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
}

@Composable
internal fun ReviewSwipeHintsRow(
    currentOffsetX: () -> Float,
    thresholdPx: Float,
    onReject: () -> Unit,
    onApprove: () -> Unit
) {
    val colors = OrbitTheme.colors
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
                    val s = 1f + 0.14f * (-currentOffsetX() / thresholdPx).coerceIn(0f, 1f)
                    scaleX = s; scaleY = s
                }
                .clip(RoundedCornerShape(8.dp))
                .clickable(onClick = onReject)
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
                    val s = 1f + 0.14f * (currentOffsetX() / thresholdPx).coerceIn(0f, 1f)
                    scaleX = s; scaleY = s
                }
                .clip(RoundedCornerShape(8.dp))
                .clickable(onClick = onApprove)
                .padding(vertical = 4.dp, horizontal = 6.dp)
        )
    }
}

@Composable
internal fun ReviewActionDeck(
    isExiting: Boolean,
    onAction: (DashboardAction) -> Unit
) {
    val haptics = LocalOrbitHaptics.current
    Row(
        modifier = Modifier.fillMaxWidth().height(IntrinsicSize.Min),
        horizontalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        val actionPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp)
        val actionModifier = Modifier.weight(1f).fillMaxHeight().heightIn(min = 48.dp)
        OutlinedButton(
            onClick = { haptics.tick(); onAction(DashboardAction.OpenReviewTransactionEditor) },
            enabled = !isExiting, shape = RoundedCornerShape(12.dp), contentPadding = actionPadding, modifier = actionModifier
        ) { Text("Edit Transaction", fontWeight = FontWeight.SemiBold, textAlign = TextAlign.Center) }
        OutlinedButton(
            onClick = { haptics.tick(); onAction(DashboardAction.OpenReviewRuleCreator) },
            enabled = !isExiting, shape = RoundedCornerShape(12.dp), contentPadding = actionPadding, modifier = actionModifier
        ) { Text("Create A Rule", fontWeight = FontWeight.SemiBold, textAlign = TextAlign.Center) }
    }
    Spacer(modifier = Modifier.height(10.dp))
    OutlinedButton(
        onClick = { haptics.tick(); onAction(DashboardAction.SkipReviewTransaction) },
        enabled = !isExiting, shape = RoundedCornerShape(12.dp), modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)
    ) { Text("Skip For Now", fontWeight = FontWeight.SemiBold) }
}
