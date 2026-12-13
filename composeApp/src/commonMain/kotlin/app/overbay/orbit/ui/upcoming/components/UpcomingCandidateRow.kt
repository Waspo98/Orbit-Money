package app.overbay.orbit.ui.upcoming.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.overbay.orbit.data.model.AmountStrategy
import app.overbay.orbit.data.model.Category
import app.overbay.orbit.data.model.RecurringCandidate
import app.overbay.orbit.data.model.UpcomingKind
import app.overbay.orbit.data.model.labelWithEmoji
import app.overbay.orbit.domain.LocalDateUtils
import app.overbay.orbit.domain.MoneyUtils
import app.overbay.orbit.theme.OrbitTheme
import app.overbay.orbit.theme.TabularNumStyle
import app.overbay.orbit.ui.components.OrbitBadge
import app.overbay.orbit.util.LocalOrbitHaptics
import kotlin.math.abs

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun UpcomingCandidateRow(
    candidate: RecurringCandidate,
    category: Category?,
    accountName: String?,
    onQuickAccept: () -> Unit,
    onReview: () -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier
) {
    val haptics = LocalOrbitHaptics.current
    val colors = OrbitTheme.colors
    val isIncome = candidate.direction.equals("income", ignoreCase = true) || candidate.kind == UpcomingKind.INCOME
    val amountColor = if (isIncome) colors.income else colors.expense
    val prefix = if (isIncome) "+" else "-"
    val relDue = LocalDateUtils.formatRelativeDueLabel(candidate.nextProjectedDate)
    val kindLabel = when (candidate.kind) {
        UpcomingKind.INCOME -> "Income"
        UpcomingKind.SUBSCRIPTION -> "Sub"
        UpcomingKind.GIVING -> "Giving"
        UpcomingKind.BILL -> "Bill"
    }
    val kindBg = when (candidate.kind) {
        UpcomingKind.INCOME -> colors.income.copy(alpha = 0.14f)
        UpcomingKind.SUBSCRIPTION -> MaterialTheme.colorScheme.secondaryContainer
        UpcomingKind.GIVING -> MaterialTheme.colorScheme.tertiaryContainer
        UpcomingKind.BILL -> colors.expense.copy(alpha = 0.14f)
    }
    val kindFg = when (candidate.kind) {
        UpcomingKind.INCOME -> colors.income
        UpcomingKind.SUBSCRIPTION -> MaterialTheme.colorScheme.onSecondaryContainer
        UpcomingKind.GIVING -> MaterialTheme.colorScheme.onTertiaryContainer
        UpcomingKind.BILL -> colors.expense
    }

    Surface(
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)),
        modifier = modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.fillMaxWidth().padding(14.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.Top
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Text(
                            text = candidate.merchant,
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.onSurface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f, fill = false)
                        )
                        OrbitBadge(text = kindLabel, containerColor = kindBg, contentColor = kindFg)
                    }
                    Spacer(modifier = Modifier.height(2.dp))
                    val detailParts = buildList {
                        add(candidate.reason.ifBlank { candidate.frequency.name.lowercase().replaceFirstChar { it.uppercase() } })
                        category?.labelWithEmoji?.let { add(it) }
                        if (!accountName.isNullOrBlank()) add(accountName)
                        add("Due $relDue")
                    }
                    Text(
                        text = detailParts.joinToString(" • "),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Spacer(modifier = Modifier.width(8.dp))
                Text(
                    text = "$prefix${MoneyUtils.formatCents(abs(candidate.amountCents))}",
                    style = TabularNumStyle.copy(fontWeight = FontWeight.Bold, fontSize = 16.sp),
                    color = amountColor
                )
            }

            Spacer(modifier = Modifier.height(10.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                    modifier = Modifier.weight(1f)
                ) {
                    if (candidate.isSingleHitDiscovery) {
                        OrbitBadge(
                            text = "New · 1 match",
                            containerColor = MaterialTheme.colorScheme.tertiaryContainer,
                            contentColor = MaterialTheme.colorScheme.onTertiaryContainer
                        )
                    } else {
                        OrbitBadge(
                            text = "${candidate.confidenceScore}% Match",
                            containerColor = MaterialTheme.colorScheme.primaryContainer,
                            contentColor = MaterialTheme.colorScheme.onPrimaryContainer
                        )
                        OrbitBadge(
                            text = "${candidate.transactionCount} hits",
                            containerColor = MaterialTheme.colorScheme.surfaceContainerHighest,
                            contentColor = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    if (candidate.suggestedAmountStrategy == AmountStrategy.HISTORY_AVERAGE) {
                        OrbitBadge(
                            text = "Variable avg",
                            containerColor = MaterialTheme.colorScheme.surfaceContainerHighest,
                            contentColor = MaterialTheme.colorScheme.primary
                        )
                    }
                }

                Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                    IconButton(
                        onClick = { haptics.tick(); onDismiss() },
                        modifier = Modifier.size(30.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.Close,
                            contentDescription = "Dismiss",
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(16.dp)
                        )
                    }
                    OutlinedButton(
                        onClick = { haptics.tick(); onReview() },
                        shape = CircleShape,
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 2.dp),
                        modifier = Modifier.height(30.dp)
                    ) {
                        Text("Edit", style = MaterialTheme.typography.labelSmall)
                    }
                    Button(
                        onClick = { haptics.confirm(); onQuickAccept() },
                        shape = CircleShape,
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 2.dp),
                        modifier = Modifier.height(30.dp)
                    ) {
                        Text("Add", style = MaterialTheme.typography.labelSmall)
                    }
                }
            }
        }
    }
}
