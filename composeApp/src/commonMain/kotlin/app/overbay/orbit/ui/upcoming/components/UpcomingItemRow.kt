package app.overbay.orbit.ui.upcoming.components

import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.overbay.orbit.data.model.Category
import app.overbay.orbit.data.model.UpcomingItem
import app.overbay.orbit.data.model.UpcomingKind
import app.overbay.orbit.data.model.displayEmoji
import app.overbay.orbit.data.model.labelWithEmoji
import app.overbay.orbit.domain.LocalDateUtils
import app.overbay.orbit.domain.MoneyUtils
import app.overbay.orbit.domain.ProjectedAmountResult
import app.overbay.orbit.domain.UpcomingItemScheduleStatus
import app.overbay.orbit.domain.UpcomingRowBadgeKind
import app.overbay.orbit.domain.UpcomingScheduleHelper
import app.overbay.orbit.theme.OrbitSprings
import app.overbay.orbit.theme.OrbitTheme
import app.overbay.orbit.theme.TabularNumStyle
import app.overbay.orbit.theme.toComposeColor
import app.overbay.orbit.ui.components.OrbitBadge
import app.overbay.orbit.util.LocalOrbitHaptics
import kotlin.math.abs

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun UpcomingItemRow(
    item: UpcomingItem,
    category: Category?,
    accountName: String?,
    projected: ProjectedAmountResult?,
    onClick: () -> Unit,
    onMarkPaid: () -> Unit,
    scheduleStatus: UpcomingItemScheduleStatus? = null,
    isInspected: Boolean = false,
    modifier: Modifier = Modifier
) {
    val haptics = LocalOrbitHaptics.current
    val isExpense = item.direction.lowercase() != "income" && item.kind != UpcomingKind.INCOME
    val amountColor = if (isExpense) OrbitTheme.colors.expense else OrbitTheme.colors.income
    val effectiveAmountCents = projected?.amountCents ?: item.amountCents
    val catColor = category?.color.toComposeColor(MaterialTheme.colorScheme.primary)
    val displayDate = scheduleStatus?.effectiveNextDate ?: item.nextDate
    val relDue = LocalDateUtils.formatRelativeDueLabel(displayDate)
    val badgeKind = scheduleStatus?.badgeKind ?: UpcomingRowBadgeKind.NONE

    val rowBgColor by animateColorAsState(
        targetValue = if (isInspected) {
            MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.22f)
        } else {
            MaterialTheme.colorScheme.surface
        },
        animationSpec = OrbitSprings.ColorEffectsDefault,
        label = "upcomingRowBgColor"
    )
    val rowBorderColor by animateColorAsState(
        targetValue = if (isInspected) {
            MaterialTheme.colorScheme.primary.copy(alpha = 0.65f)
        } else {
            MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)
        },
        animationSpec = OrbitSprings.ColorEffectsDefault,
        label = "upcomingRowBorderColor"
    )

    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(16.dp),
        color = rowBgColor,
        border = BorderStroke(if (isInspected) 1.5.dp else 1.dp, rowBorderColor),
        modifier = modifier.fillMaxWidth()
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.weight(1f)
            ) {
                Box(
                    modifier = Modifier
                        .size(12.dp)
                        .clip(CircleShape)
                        .background(catColor)
                )

                Spacer(modifier = Modifier.width(10.dp))

                val iconPrefix = category?.displayEmoji?.let { "$it " } ?: ""
                Column {
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Text(
                            text = "$iconPrefix${item.name.ifBlank { item.merchant ?: "Recurring Item" }}",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.onSurface
                        )

                        if (item.kind == UpcomingKind.GIVING || item.kind == UpcomingKind.SUBSCRIPTION) {
                            val kindLabel = if (item.kind == UpcomingKind.GIVING) "Giving" else "Sub"
                            OrbitBadge(
                                text = kindLabel,
                                containerColor = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.7f),
                                contentColor = MaterialTheme.colorScheme.onSecondaryContainer
                            )
                        }

                        when (badgeKind) {
                            UpcomingRowBadgeKind.PAID -> {
                                val paidIso = scheduleStatus?.latestMatchedOccurrence?.matchedAt
                                    ?: scheduleStatus?.latestMatchedOccurrence?.expectedDate
                                val shortDate = formatShortIsoDate(paidIso)
                                val label = (if (isExpense) "Paid" else "Received") +
                                    (shortDate?.let { " · $it" } ?: "")
                                OrbitBadge(
                                    text = label,
                                    containerColor = OrbitTheme.colors.income.copy(alpha = 0.14f),
                                    contentColor = OrbitTheme.colors.income
                                )
                            }
                            UpcomingRowBadgeKind.MISSED -> {
                                val missedIso = scheduleStatus?.latestMissedOccurrence?.expectedDate
                                val missedLabel = if (missedIso != null && missedIso != displayDate) {
                                    "Missed · ${formatShortIsoDate(missedIso) ?: missedIso}"
                                } else {
                                    "Missed"
                                }
                                OrbitBadge(
                                    text = missedLabel,
                                    containerColor = MaterialTheme.colorScheme.errorContainer,
                                    contentColor = MaterialTheme.colorScheme.onErrorContainer
                                )
                            }
                            UpcomingRowBadgeKind.NONE -> Unit
                        }
                    }

                    Spacer(modifier = Modifier.height(2.dp))

                    val scheduleText = UpcomingScheduleHelper.formatRecurrenceSchedule(item)
                    val catSuffix = category?.labelWithEmoji?.let { " • $it" } ?: ""
                    Text(
                        text = "$relDue ($displayDate) • $scheduleText$catSuffix${if (accountName != null) " • $accountName" else ""}",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )

                    if (projected?.isProjectedAverage == true) {
                        Spacer(modifier = Modifier.height(3.dp))
                        OrbitBadge(
                            text = "Projected from ${projected.sampleCount} transactions",
                            containerColor = MaterialTheme.colorScheme.surfaceContainerHighest,
                            contentColor = MaterialTheme.colorScheme.primary
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.width(10.dp))

            Column(horizontalAlignment = Alignment.End) {
                val prefix = if (isExpense) "-" else "+"
                Text(
                    text = "$prefix${MoneyUtils.formatCents(abs(effectiveAmountCents))}",
                    style = TabularNumStyle.copy(fontWeight = FontWeight.Bold, fontSize = 15.sp),
                    color = amountColor
                )
                Spacer(modifier = Modifier.height(4.dp))
                val actionLabel = when {
                    badgeKind == UpcomingRowBadgeKind.PAID -> "Reconcile"
                    isExpense -> "Mark Paid"
                    else -> "Mark Received"
                }
                OutlinedButton(
                    onClick = { haptics.confirm(); onMarkPaid() },
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                    modifier = Modifier.heightIn(min = 30.dp)
                ) {
                    Icon(Icons.Default.Check, contentDescription = actionLabel, modifier = Modifier.size(13.dp))
                    Spacer(modifier = Modifier.width(4.dp))
                    Text(actionLabel, style = MaterialTheme.typography.labelSmall.copy(fontSize = 11.sp))
                }
            }
        }
    }
}

internal fun formatShortIsoDate(isoDate: String?): String? {
    if (isoDate.isNullOrBlank()) return null
    return LocalDateUtils.parseIsoDate(isoDate)?.let { LocalDateUtils.formatShortDate(it) } ?: isoDate.take(10)
}
