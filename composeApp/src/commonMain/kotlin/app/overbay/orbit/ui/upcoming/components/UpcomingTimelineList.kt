package app.overbay.orbit.ui.upcoming.components

import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import app.overbay.orbit.OrbitNavKey
import app.overbay.orbit.data.model.Account
import app.overbay.orbit.data.model.Category
import app.overbay.orbit.data.model.RecurringCandidate
import app.overbay.orbit.data.model.UpcomingItem
import app.overbay.orbit.data.model.UpcomingKind
import app.overbay.orbit.domain.CardCycleStatus
import app.overbay.orbit.domain.ProjectedAmountResult
import app.overbay.orbit.domain.UpcomingItemScheduleStatus
import app.overbay.orbit.theme.OrbitSprings
import app.overbay.orbit.ui.components.EmptyStateCard
import app.overbay.orbit.ui.upcoming.UpcomingFilter

fun LazyListScope.upcomingTimelineItems(
    items: List<UpcomingItem>,
    candidates: List<RecurringCandidate>,
    candidatesByKind: Map<UpcomingKind, List<RecurringCandidate>>,
    categoryMap: Map<Long, Category>,
    accountMap: Map<Long, Account>,
    selectedFilter: UpcomingFilter,
    selectedDateFilter: String?,
    onItemClick: (UpcomingItem) -> Unit,
    onMarkPaid: (UpcomingItem) -> Unit,
    onAddClick: (UpcomingKind) -> Unit,
    onQuickAcceptCandidate: (RecurringCandidate) -> Unit,
    onReviewCandidate: (RecurringCandidate) -> Unit,
    onDismissCandidate: (RecurringCandidate) -> Unit,
    onOpenSuggestionsSheet: () -> Unit,
    cardAnnualFees: List<CardCycleStatus> = emptyList(),
    onNavigate: (OrbitNavKey) -> Unit = {},
    projectedAmounts: Map<Long, ProjectedAmountResult> = emptyMap(),
    scheduleStatuses: Map<Long, UpcomingItemScheduleStatus> = emptyMap(),
    itemStableKeys: Map<Long, Long> = emptyMap(),
    inspectingItemId: Long? = null
) {
    if (selectedFilter == UpcomingFilter.ANNUAL_FEES) {
        if (cardAnnualFees.isEmpty()) {
            item(key = "upcoming_annual_fees_empty", contentType = "empty_state") {
                EmptyStateCard(
                    title = "No Card Annual Fees",
                    description = "Credit cards with an annual fee configured in Accounts / Card Perks automatically appear here.",
                    actionButtonText = "Open Cards",
                    onActionClick = { onNavigate(OrbitNavKey.Accounts()) },
                    modifier = Modifier.animateItem(OrbitSprings.FloatEffectsDefault, OrbitSprings.IntOffsetSpatialDefault, OrbitSprings.FloatEffectsFast)
                )
            }
        } else {
            items(items = cardAnnualFees, key = { "card_annual_fee_${it.accountId}" }, contentType = { "card_annual_fee_row" }) { card ->
                CardAnnualFeeRow(
                    card = card,
                    onClick = { onNavigate(OrbitNavKey.Accounts(card.accountId)) },
                    modifier = Modifier.animateItem(OrbitSprings.FloatEffectsDefault, OrbitSprings.IntOffsetSpatialDefault, OrbitSprings.FloatEffectsFast)
                )
            }
        }
        return
    }
    if (selectedFilter == UpcomingFilter.SUGGESTIONS) {
        if (candidates.isEmpty()) {
            item(key = "upcoming_suggestions_empty", contentType = "empty_state") {
                EmptyStateCard(
                    title = "No Suggestions Right Now",
                    description = "We automatically detect recurring subscriptions, utility bills, and paychecks from past transactions.",
                    actionButtonText = "+ Add Recurring Item",
                    onActionClick = { onAddClick(UpcomingKind.BILL) },
                    modifier = Modifier.animateItem(
                        fadeInSpec = OrbitSprings.FloatEffectsDefault,
                        placementSpec = OrbitSprings.IntOffsetSpatialDefault,
                        fadeOutSpec = OrbitSprings.FloatEffectsFast
                    )
                )
            }
        } else {
            items(
                items = candidates,
                key = { "candidate_${it.key.ifBlank { "${it.merchant}_${it.direction}" }}" },
                contentType = { "upcoming_candidate_row" }
            ) { candidate ->
                UpcomingCandidateRow(
                    candidate = candidate,
                    category = candidate.suggestedCategoryId?.let { categoryMap[it] },
                    accountName = candidate.suggestedAccountId?.let { accountMap[it]?.name },
                    onQuickAccept = { onQuickAcceptCandidate(candidate) },
                    onReview = { onReviewCandidate(candidate) },
                    onDismiss = { onDismissCandidate(candidate) },
                    modifier = Modifier.animateItem(
                        fadeInSpec = OrbitSprings.FloatEffectsDefault,
                        placementSpec = OrbitSprings.IntOffsetSpatialDefault,
                        fadeOutSpec = OrbitSprings.FloatEffectsFast
                    )
                )
            }
        }
        return
    }

    if (selectedFilter == UpcomingFilter.ALL && selectedDateFilter == null) {
        val incomeItems = items.filter { it.direction.lowercase() == "income" || it.kind == UpcomingKind.INCOME }
        val givingItems = items.filter { !it.direction.lowercase().equals("income") && isGivingItem(it, categoryMap) }
        val subItems = items.filter { !it.direction.lowercase().equals("income") && !isGivingItem(it, categoryMap) && it.kind == UpcomingKind.SUBSCRIPTION }
        val billItems = items.filter { !it.direction.lowercase().equals("income") && !isGivingItem(it, categoryMap) && it.kind == UpcomingKind.BILL }

        val lanes = listOf(
            LaneConfig("Income", UpcomingKind.INCOME, incomeItems),
            LaneConfig("Giving", UpcomingKind.GIVING, givingItems),
            LaneConfig("Subscriptions", UpcomingKind.SUBSCRIPTION, subItems),
            LaneConfig("Bills", UpcomingKind.BILL, billItems)
        )

        lanes.forEach { lane ->
            item(key = "upcoming_lane_${lane.kind.name}", contentType = "bento_lane") {
                UpcomingLaneCard(
                    title = lane.title, laneKind = lane.kind, items = lane.items,
                    categoryMap = categoryMap, accountMap = accountMap, projectedAmounts = projectedAmounts,
                    scheduleStatuses = scheduleStatuses, itemStableKeys = itemStableKeys, inspectingItemId = inspectingItemId,
                    onItemClick = onItemClick, onMarkPaid = onMarkPaid, onAddClick = onAddClick,
                    suggestedCandidates = candidatesByKind[lane.kind].orEmpty(),
                    onQuickAcceptCandidate = onQuickAcceptCandidate, onReviewCandidate = onReviewCandidate,
                    onDismissCandidate = onDismissCandidate, onSeeMoreSuggestions = onOpenSuggestionsSheet,
                    modifier = Modifier.animateItem(OrbitSprings.FloatEffectsDefault, OrbitSprings.IntOffsetSpatialDefault, OrbitSprings.FloatEffectsFast)
                )
            }
        }
        item(key = "upcoming_lane_ANNUAL_FEES", contentType = "bento_lane") {
            UpcomingAnnualFeesLaneCard(
                cardAnnualFees = cardAnnualFees,
                onNavigate = onNavigate,
                modifier = Modifier.animateItem(OrbitSprings.FloatEffectsDefault, OrbitSprings.IntOffsetSpatialDefault, OrbitSprings.FloatEffectsFast)
            )
        }
        return
    }

    val filterKind = when (selectedFilter) {
        UpcomingFilter.INCOME -> UpcomingKind.INCOME
        UpcomingFilter.GIVING -> UpcomingKind.GIVING
        UpcomingFilter.SUBSCRIPTIONS -> UpcomingKind.SUBSCRIPTION
        UpcomingFilter.BILLS -> UpcomingKind.BILL
        else -> null
    }
    val matchingSuggestions = if (selectedDateFilter == null && filterKind != null) {
        candidatesByKind[filterKind].orEmpty()
    } else {
        emptyList()
    }

    val dateMatchedAnnualFees = if (selectedDateFilter != null && selectedFilter == UpcomingFilter.ALL) cardAnnualFees else emptyList()

    if (items.isEmpty() && matchingSuggestions.isEmpty() && dateMatchedAnnualFees.isEmpty()) {
        item(key = "upcoming_empty_state", contentType = "empty_state") {
            EmptyStateCard(
                title = "No Upcoming Items",
                description = "Track recurring subscriptions, utility bills, and paychecks to forecast cashflow.",
                actionButtonText = "+ Add Recurring Item",
                onActionClick = { onAddClick(filterKind ?: UpcomingKind.BILL) },
                modifier = Modifier.animateItem(
                    fadeInSpec = OrbitSprings.FloatEffectsDefault,
                    placementSpec = OrbitSprings.IntOffsetSpatialDefault,
                    fadeOutSpec = OrbitSprings.FloatEffectsFast
                )
            )
        }
    } else {
        items(
            items = items,
            key = { "upcoming_${itemStableKeys[it.id] ?: it.id}" },
            contentType = { "upcoming_item_row" }
        ) { item ->
            UpcomingItemRow(
                item = item, category = item.categoryId?.let { categoryMap[it] },
                accountName = item.accountId?.let { accountMap[it]?.name }, projected = projectedAmounts[item.id],
                scheduleStatus = scheduleStatuses[item.id],
                isInspected = item.id == inspectingItemId, onClick = { onItemClick(item) }, onMarkPaid = { onMarkPaid(item) },
                modifier = Modifier.animateItem(OrbitSprings.FloatEffectsDefault, OrbitSprings.IntOffsetSpatialDefault, OrbitSprings.FloatEffectsFast)
            )
        }

        if (dateMatchedAnnualFees.isNotEmpty()) {
            items(items = dateMatchedAnnualFees, key = { "date_annual_fee_${it.accountId}" }, contentType = { "card_annual_fee_row" }) { card ->
                CardAnnualFeeRow(
                    card = card,
                    onClick = { onNavigate(OrbitNavKey.Accounts(card.accountId)) },
                    modifier = Modifier.animateItem(OrbitSprings.FloatEffectsDefault, OrbitSprings.IntOffsetSpatialDefault, OrbitSprings.FloatEffectsFast)
                )
            }
        }

        if (matchingSuggestions.isNotEmpty()) {
            item(key = "upcoming_filter_suggestions_header", contentType = "section_header") {
                Text(
                    text = "Suggested ${selectedFilter.label} (${matchingSuggestions.size})",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.padding(top = 6.dp, bottom = 2.dp)
                )
            }
            items(
                items = matchingSuggestions,
                key = { "filter_candidate_${it.key.ifBlank { "${it.merchant}_${it.direction}" }}" },
                contentType = { "upcoming_candidate_row" }
            ) { candidate ->
                UpcomingCandidateRow(
                    candidate = candidate,
                    category = candidate.suggestedCategoryId?.let { categoryMap[it] },
                    accountName = candidate.suggestedAccountId?.let { accountMap[it]?.name },
                    onQuickAccept = { onQuickAcceptCandidate(candidate) },
                    onReview = { onReviewCandidate(candidate) },
                    onDismiss = { onDismissCandidate(candidate) },
                    modifier = Modifier.animateItem(
                        fadeInSpec = OrbitSprings.FloatEffectsDefault,
                        placementSpec = OrbitSprings.IntOffsetSpatialDefault,
                        fadeOutSpec = OrbitSprings.FloatEffectsFast
                    )
                )
            }
        }
    }
}
