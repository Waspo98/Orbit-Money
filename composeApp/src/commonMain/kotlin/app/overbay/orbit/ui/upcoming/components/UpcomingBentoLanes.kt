package app.overbay.orbit.ui.upcoming.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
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
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.overbay.orbit.data.model.Account
import app.overbay.orbit.data.model.Category
import app.overbay.orbit.data.model.RecurringCandidate
import app.overbay.orbit.data.model.UpcomingItem
import app.overbay.orbit.data.model.UpcomingKind
import app.overbay.orbit.domain.MoneyUtils
import app.overbay.orbit.domain.ProjectedAmountResult
import app.overbay.orbit.domain.UpcomingItemScheduleStatus
import app.overbay.orbit.domain.UpcomingScheduleHelper
import app.overbay.orbit.theme.OrbitTheme
import app.overbay.orbit.theme.TabularNumStyle
import app.overbay.orbit.ui.components.OrbitAccordionVisibility
import app.overbay.orbit.ui.components.OrbitAnimatedEntryColumn
import app.overbay.orbit.ui.components.OrbitSectionCard
import app.overbay.orbit.ui.components.rememberAnimatedExternalEntries
import app.overbay.orbit.util.LocalOrbitHaptics
import kotlin.math.abs

data class LaneConfig(
    val title: String,
    val kind: UpcomingKind,
    val items: List<UpcomingItem>
)

fun isGivingItem(item: UpcomingItem, categoryMap: Map<Long, Category>): Boolean {
    if (item.kind == UpcomingKind.GIVING) return true
    if (item.direction.lowercase() == "income" || item.kind == UpcomingKind.INCOME) return false
    val cat = categoryMap[item.categoryId]
    val text = "${item.name} ${item.merchant ?: ""} ${item.notes ?: ""} ${cat?.name ?: ""}".lowercase()
    return UpcomingScheduleHelper.GIVING_HINTS.any { text.contains(it) }
}

@Composable
fun UpcomingLaneCard(
    title: String,
    laneKind: UpcomingKind,
    items: List<UpcomingItem>,
    categoryMap: Map<Long, Category>,
    accountMap: Map<Long, Account>,
    projectedAmounts: Map<Long, ProjectedAmountResult>,
    scheduleStatuses: Map<Long, UpcomingItemScheduleStatus> = emptyMap(),
    itemStableKeys: Map<Long, Long> = emptyMap(),
    inspectingItemId: Long?,
    onItemClick: (UpcomingItem) -> Unit,
    onMarkPaid: (UpcomingItem) -> Unit,
    onAddClick: (UpcomingKind) -> Unit,
    suggestedCandidates: List<RecurringCandidate> = emptyList(),
    onQuickAcceptCandidate: (RecurringCandidate) -> Unit = {},
    onReviewCandidate: (RecurringCandidate) -> Unit = {},
    onDismissCandidate: (RecurringCandidate) -> Unit = {},
    onSeeMoreSuggestions: () -> Unit = {},
    modifier: Modifier = Modifier
) {
    val colors = OrbitTheme.colors
    val totalCents = items.sumOf { projectedAmounts[it.id]?.amountCents ?: it.amountCents }
    val isIncome = laneKind == UpcomingKind.INCOME
    val laneColor = if (isIncome) colors.income else when (laneKind) {
        UpcomingKind.GIVING -> MaterialTheme.colorScheme.tertiary
        UpcomingKind.SUBSCRIPTION -> MaterialTheme.colorScheme.secondary
        else -> colors.expense
    }

    OrbitSectionCard(
        title = title,
        action = {
            Text(
                text = "${if (isIncome) "+" else "-"}${MoneyUtils.formatCents(totalCents, showCents = false)}",
                style = TabularNumStyle.copy(fontWeight = FontWeight.Bold, fontSize = 15.sp),
                color = laneColor
            )
        },
        modifier = modifier.fillMaxWidth().padding(bottom = 6.dp)
    ) {
        val (itemEntries, onItemRemoveFinished) = rememberAnimatedExternalEntries(
            items = items,
            itemKey = { itemStableKeys[it.id] ?: it.id }
        )
        val visibleSuggestions = suggestedCandidates.take(3)
        val (suggestionEntries, onSuggestionRemoveFinished) = rememberAnimatedExternalEntries(
            items = visibleSuggestions,
            itemKey = { it.key.ifBlank { "${it.merchant}_${it.direction}" } }
        )
        Column(modifier = Modifier.fillMaxWidth()) {
            OrbitAccordionVisibility(visible = items.isEmpty() && suggestionEntries.isEmpty()) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(vertical = 6.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "No ${title.lowercase()} saved.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    OutlinedButton(
                        onClick = { onAddClick(laneKind) },
                        shape = CircleShape,
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 2.dp),
                        modifier = Modifier.height(28.dp)
                    ) {
                        Text("Add", style = MaterialTheme.typography.labelSmall)
                    }
                }
            }
            OrbitAnimatedEntryColumn(
                entries = itemEntries,
                onRemoveFinished = onItemRemoveFinished,
                minActiveCount = 0,
                itemSpacing = 8.dp,
                bringIntoViewOnAdd = false
            ) { entry, _, _ ->
                val item = entry.value
                UpcomingItemRow(
                    item = item,
                    category = item.categoryId?.let { categoryMap[it] },
                    accountName = item.accountId?.let { accountMap[it]?.name },
                    projected = projectedAmounts[item.id],
                    scheduleStatus = scheduleStatuses[item.id],
                    isInspected = item.id == inspectingItemId,
                    onClick = { onItemClick(item) },
                    onMarkPaid = { onMarkPaid(item) }
                )
            }

            OrbitAccordionVisibility(visible = suggestionEntries.isNotEmpty()) {
                Column(modifier = Modifier.fillMaxWidth()) {
                    if (items.isNotEmpty()) Spacer(modifier = Modifier.height(10.dp))
                    Text(
                        text = "Suggested (${suggestedCandidates.size})",
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.padding(bottom = 6.dp)
                    )
                    OrbitAnimatedEntryColumn(
                        entries = suggestionEntries,
                        onRemoveFinished = onSuggestionRemoveFinished,
                        minActiveCount = 0,
                        itemSpacing = 6.dp,
                        bringIntoViewOnAdd = false
                    ) { entry, _, _ ->
                        val candidate = entry.value
                        InlineSuggestedRow(
                            candidate = candidate,
                            onTrack = { onQuickAcceptCandidate(candidate) },
                            onEdit = { onReviewCandidate(candidate) },
                            onDismiss = { onDismissCandidate(candidate) }
                        )
                    }
                    OrbitAccordionVisibility(visible = suggestedCandidates.size > 3) {
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                            TextButton(
                                onClick = onSeeMoreSuggestions,
                                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp),
                                modifier = Modifier.height(30.dp)
                            ) {
                                Text(
                                    text = "View ${suggestedCandidates.size - 3} more",
                                    style = MaterialTheme.typography.labelSmall,
                                    fontWeight = FontWeight.SemiBold
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun InlineSuggestedRow(
    candidate: RecurringCandidate,
    onTrack: () -> Unit,
    onEdit: () -> Unit,
    onDismiss: () -> Unit
) {
    val haptics = LocalOrbitHaptics.current
    val colors = OrbitTheme.colors
    val isIncome = candidate.direction.equals("income", ignoreCase = true) || candidate.kind == UpcomingKind.INCOME
    val amountColor = if (isIncome) colors.income else colors.expense
    val prefix = if (isIncome) "+" else "-"

    Surface(
        onClick = onEdit,
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.25f)),
        modifier = Modifier.fillMaxWidth()
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = candidate.merchant,
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = candidate.reason.ifBlank {
                        candidate.frequency.name.lowercase().replaceFirstChar { it.uppercase() }
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            Spacer(modifier = Modifier.width(8.dp))
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                Text(
                    text = "$prefix${MoneyUtils.formatCents(abs(candidate.amountCents), showCents = false)}",
                    style = TabularNumStyle.copy(fontWeight = FontWeight.Bold, fontSize = 14.sp),
                    color = amountColor
                )
                OutlinedButton(
                    onClick = { haptics.confirm(); onTrack() },
                    shape = CircleShape,
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 0.dp),
                    modifier = Modifier.height(28.dp)
                ) {
                    Icon(imageVector = Icons.Default.Add, contentDescription = null, modifier = Modifier.size(13.dp))
                    Spacer(modifier = Modifier.width(2.dp))
                    Text("Track", style = MaterialTheme.typography.labelSmall)
                }
                IconButton(
                    onClick = { haptics.tick(); onDismiss() },
                    modifier = Modifier.size(26.dp)
                ) {
                    Icon(
                        imageVector = Icons.Default.Close,
                        contentDescription = "Dismiss ${candidate.merchant}",
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(14.dp)
                    )
                }
            }
        }
    }
}
