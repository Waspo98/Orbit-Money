package app.overbay.orbit.ui.cardperks

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.overbay.orbit.domain.CardHistoryEntry
import app.overbay.orbit.domain.CardSubHistoryStatus
import app.overbay.orbit.domain.CreditCardStrategyEngine
import app.overbay.orbit.domain.MoneyUtils
import app.overbay.orbit.theme.OrbitTheme
import app.overbay.orbit.theme.TabularNumStyle
import app.overbay.orbit.ui.accounts.AccountsUiState
import app.overbay.orbit.ui.accounts.CardHistoryFilter
import app.overbay.orbit.ui.accounts.cards.CardEditorTab
import app.overbay.orbit.ui.accounts.cards.CardFormat
import app.overbay.orbit.ui.accounts.cards.CardStatusPill
import app.overbay.orbit.ui.accounts.cards.CardStatusTone
import app.overbay.orbit.ui.components.OrbitActionChip
import app.overbay.orbit.ui.components.OrbitBadge
import app.overbay.orbit.ui.components.OrbitSectionCard
import app.overbay.orbit.util.LocalOrbitHaptics
import kotlinx.datetime.LocalDate

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun CardHistoryBentoCard(
    uiState: AccountsUiState,
    actions: CardPerksBentoActions,
    modifier: Modifier = Modifier
) {
    val haptics = LocalOrbitHaptics.current
    val summary = uiState.cardHistorySummary
    val visibleBase = remember(summary.entries, uiState.showClosedCardsInHistory) {
        if (uiState.showClosedCardsInHistory) summary.entries
        else summary.entries.filterNot { it.isClosed }
    }
    val earnedCount = remember(visibleBase) { visibleBase.count { it.subStatus == CardSubHistoryStatus.EARNED } }
    val activeCount = remember(visibleBase) {
        visibleBase.count {
            it.subStatus == CardSubHistoryStatus.IN_PROGRESS || it.subStatus == CardSubHistoryStatus.SPEND_MET
        }
    }
    val missingDateCount = remember(visibleBase) { visibleBase.count { it.openedDate == null } }

    val filteredEntries = remember(visibleBase, uiState.cardHistoryFilter) {
        when (uiState.cardHistoryFilter) {
            CardHistoryFilter.ALL -> visibleBase
            CardHistoryFilter.SUB_EARNED -> visibleBase.filter { it.subStatus == CardSubHistoryStatus.EARNED }
            CardHistoryFilter.ACTIVE_SUB -> visibleBase.filter {
                it.subStatus == CardSubHistoryStatus.IN_PROGRESS || it.subStatus == CardSubHistoryStatus.SPEND_MET
            }
            CardHistoryFilter.MISSING_DATE -> visibleBase.filter { it.openedDate == null }
        }
    }

    val subtitleParts = buildList {
        add("${visibleBase.size} card${if (visibleBase.size == 1) "" else "s"}")
        if (earnedCount > 0) add("$earnedCount SUB${if (earnedCount == 1) "" else "s"} earned")
        if (missingDateCount > 0) add("$missingDateCount missing open date")
    }
    val showCardholder = uiState.selectedCardPlayer == CreditCardStrategyEngine.ALL_PLAYERS &&
        uiState.cardPortfolioSummary.availablePlayers.size > 1

    OrbitSectionCard(
        title = "Account & SUB History",
        subtitle = if (visibleBase.isNotEmpty() || summary.closedCardCount > 0) subtitleParts.joinToString(" \u00B7 ") else null,
        actionText = when {
            summary.closedCardCount == 0 -> null
            uiState.showClosedCardsInHistory -> "Hide Closed"
            else -> "Show ${summary.closedCardCount} Closed"
        },
        onActionClick = if (summary.closedCardCount == 0) null else {
            {
                haptics.tick()
                actions.onToggleShowClosedHistory()
            }
        },
        modifier = modifier
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            if (visibleBase.size > 1 || uiState.cardHistoryFilter != CardHistoryFilter.ALL) {
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    CardHistoryFilter.entries.forEach { option ->
                        val countForOption = when (option) {
                            CardHistoryFilter.ALL -> visibleBase.size
                            CardHistoryFilter.SUB_EARNED -> earnedCount
                            CardHistoryFilter.ACTIVE_SUB -> activeCount
                            CardHistoryFilter.MISSING_DATE -> missingDateCount
                        }
                        if (option != CardHistoryFilter.ALL && countForOption == 0 && uiState.cardHistoryFilter != option) {
                            return@forEach
                        }
                        val selected = uiState.cardHistoryFilter == option
                        val chipLabel = if (option == CardHistoryFilter.ALL) option.label else "${option.label} ($countForOption)"
                        Surface(
                            shape = RoundedCornerShape(50),
                            color = if (selected) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceContainerLow,
                            border = BorderStroke(1.dp, if (selected) MaterialTheme.colorScheme.primary else OrbitTheme.colors.cardBorder),
                            modifier = Modifier
                                .minimumInteractiveComponentSize()
                                .clip(RoundedCornerShape(50))
                                .clickable {
                                    haptics.tick()
                                    actions.onSelectHistoryFilter(option)
                                }
                        ) {
                            Text(
                                text = chipLabel,
                                style = TabularNumStyle.copy(
                                    fontSize = 12.sp,
                                    fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium
                                ),
                                color = if (selected) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp)
                            )
                        }
                    }
                }
            }

            if (filteredEntries.isEmpty()) {
                Text(
                    text = if (visibleBase.isEmpty()) {
                        "No card history yet \u00B7 Add opening dates and welcome bonuses in any card's History tab."
                    } else {
                        "No cards match \"${uiState.cardHistoryFilter.label}\"."
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.outline,
                    modifier = Modifier.padding(vertical = 4.dp)
                )
            } else {
                filteredEntries.forEach { entry ->
                    CardHistoryRow(
                        entry = entry,
                        today = uiState.todayDate,
                        showCardholder = showCardholder,
                        onInspect = { actions.onInspectAccount(entry.accountId) },
                        onSetHistory = { actions.onOpenCardSetup(entry.accountId, CardEditorTab.STRATEGY, false) }
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun CardHistoryRow(
    entry: CardHistoryEntry,
    today: LocalDate,
    showCardholder: Boolean,
    onInspect: () -> Unit,
    onSetHistory: () -> Unit
) {
    val haptics = LocalOrbitHaptics.current
    val ageLabel = CardFormat.formatAccountAge(entry.openedDate, today, entry.closedDate)

    Surface(
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        border = BorderStroke(1.dp, OrbitTheme.colors.cardBorder),
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .clickable {
                haptics.tick()
                onInspect()
            }
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 10.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Text(
                        text = entry.cardTitle,
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false)
                    )
                    if (entry.isClosed) {
                        OrbitBadge(
                            text = "Closed",
                            containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                            contentColor = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    if (entry.isBusinessCard) {
                        OrbitBadge(
                            text = "Biz",
                            containerColor = MaterialTheme.colorScheme.secondaryContainer,
                            contentColor = MaterialTheme.colorScheme.onSecondaryContainer
                        )
                    }
                }

                // Opened / Closed / Cardholder timeline line
                val lifecycleParts = buildList {
                    if (entry.openedDate != null) {
                        val ageSuffix = ageLabel?.let { " ($it)" }.orEmpty()
                        add("Opened ${CardFormat.formatMilestoneDate(entry.openedDate)}$ageSuffix")
                    }
                    if (entry.closedDate != null) {
                        add("Closed ${CardFormat.formatMilestoneDate(entry.closedDate)}")
                    }
                    if (showCardholder && !entry.cardholder.isNullOrBlank()) {
                        add(entry.cardholder)
                    }
                }
                if (lifecycleParts.isNotEmpty()) {
                    Text(
                        text = lifecycleParts.joinToString(" \u00B7 "),
                        style = TabularNumStyle.copy(fontSize = 12.sp),
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }

                // Welcome Bonus (SUB) & Eligibility line
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    when (entry.subStatus) {
                        CardSubHistoryStatus.EARNED -> {
                            val earnedDetail = listOfNotNull(
                                entry.subRewardText,
                                entry.subReceivedDate?.let { CardFormat.formatMilestoneDate(it) }
                            ).joinToString(" \u00B7 ")
                            CardStatusPill(
                                text = if (earnedDetail.isNotBlank()) "SUB Earned \u00B7 $earnedDetail" else "SUB Earned",
                                tone = CardStatusTone.POSITIVE
                            )
                        }
                        CardSubHistoryStatus.SPEND_MET -> {
                            CardStatusPill(
                                text = entry.subRewardText?.let { "Spend Met \u00B7 $it" } ?: "Spend Met: Awaiting Bonus",
                                tone = CardStatusTone.POSITIVE
                            )
                        }
                        CardSubHistoryStatus.IN_PROGRESS -> {
                            val progressText = entry.subProgress?.let { p ->
                                "${MoneyUtils.formatCents(p.currentSpendCents, showCents = false)} / ${MoneyUtils.formatCents(p.targetSpendCents, showCents = false)}"
                            }
                            val label = listOfNotNull("SUB Active", entry.subRewardText, progressText).joinToString(" \u00B7 ")
                            val tone = if (entry.subProgress?.status == app.overbay.orbit.domain.SubTrackerStatus.AT_RISK) {
                                CardStatusTone.CRITICAL
                            } else {
                                CardStatusTone.WARNING
                            }
                            CardStatusPill(text = label, tone = tone)
                        }
                        CardSubHistoryStatus.EXPIRED -> {
                            CardStatusPill(
                                text = entry.subRewardText?.let { "SUB Expired \u00B7 $it" } ?: "SUB Expired",
                                tone = CardStatusTone.NEUTRAL
                            )
                        }
                        CardSubHistoryStatus.NONE -> {
                            if (entry.openedDate != null) {
                                Text(
                                    text = "No welcome bonus logged",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.outline
                                )
                            }
                        }
                    }

                    entry.subEligibility?.takeIf {
                        entry.subStatus == CardSubHistoryStatus.EARNED || entry.openedDate != null
                    }?.let { elig ->
                        OrbitBadge(
                            text = elig.statusLabel,
                            containerColor = if (elig.isEligibleNow) {
                                OrbitTheme.colors.incomeContainer.copy(alpha = 0.7f)
                            } else {
                                MaterialTheme.colorScheme.surfaceContainerHigh
                            },
                            contentColor = if (elig.isEligibleNow) {
                                OrbitTheme.colors.onIncomeContainer
                            } else {
                                MaterialTheme.colorScheme.onSurfaceVariant
                            }
                        )
                    }

                    if (entry.openedDate == null) {
                        OrbitActionChip(
                            label = "Set Opened Date",
                            onClick = {
                                haptics.tick()
                                onSetHistory()
                            }
                        )
                    }
                }
            }

            Icon(
                imageVector = Icons.AutoMirrored.Filled.KeyboardArrowRight,
                contentDescription = "Inspect Card",
                tint = MaterialTheme.colorScheme.outline,
                modifier = Modifier.padding(start = 6.dp).size(18.dp)
            )
        }
    }
}
