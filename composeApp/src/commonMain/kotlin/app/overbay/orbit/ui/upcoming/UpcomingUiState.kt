package app.overbay.orbit.ui.upcoming

import app.overbay.orbit.data.model.Account
import app.overbay.orbit.data.model.Category
import app.overbay.orbit.data.model.ProjectedOccurrence
import app.overbay.orbit.data.model.RecurringCandidate
import app.overbay.orbit.data.model.Transaction
import app.overbay.orbit.data.model.UpcomingItem
import app.overbay.orbit.data.model.UpcomingKind
import app.overbay.orbit.data.model.UpcomingStatus
import app.overbay.orbit.domain.CardCycleStatus
import app.overbay.orbit.domain.Cents
import app.overbay.orbit.domain.MatchedTransactionHistory
import app.overbay.orbit.domain.ProjectedAmountResult
import app.overbay.orbit.domain.UpcomingCashFlowSummary
import app.overbay.orbit.domain.UpcomingItemScheduleStatus

data class UpcomingSnackbarEvent(
    val id: Long,
    val message: String,
    val canUndo: Boolean = false
)

enum class UpcomingFilter(val label: String) {
    ALL("All"),
    SUGGESTIONS("Suggestions"),
    INCOME("Income"),
    BILLS("Bills"),
    SUBSCRIPTIONS("Subscriptions"),
    GIVING("Giving"),
    ANNUAL_FEES("Annual Fees")
}

typealias UpcomingFilterOption = UpcomingFilter

enum class UpcomingCashFlowPeriod {
    REST_OF_MONTH,
    NEXT_30_DAYS
}

data class UpcomingUiState(
    val cardPayments: List<CardCycleStatus> = emptyList(),
    val cardAnnualFees: List<CardCycleStatus> = emptyList(),
    val allCardAnnualFees: List<CardCycleStatus> = emptyList(),
    val items: List<UpcomingItem> = emptyList(),
    val occurrences: List<ProjectedOccurrence> = emptyList(),
    val scheduleStatuses: Map<Long, UpcomingItemScheduleStatus> = emptyMap(),
    val candidates: List<RecurringCandidate> = emptyList(),
    val categories: List<Category> = emptyList(),
    val accounts: List<Account> = emptyList(),
    val categoryMap: Map<Long, Category> = emptyMap(),
    val accountMap: Map<Long, Account> = emptyMap(),
    val selectedFilter: UpcomingFilter = UpcomingFilter.ALL,
    val selectedDateFilter: String? = null,
    val upcomingIncomeCents: Cents = 0L,
    val upcomingGivingCents: Cents = 0L,
    val upcomingBillsCents: Cents = 0L,
    val upcomingSubscriptionsCents: Cents = 0L,
    val upcomingAnnualFeesCents: Cents = 0L,
    val totalUpcomingExpenseCents: Cents = 0L,
    val totalUpcomingIncomeCents: Cents = 0L,
    val netCashflowProjectionCents: Cents = 0L,
    val cashFlowSummary: UpcomingCashFlowSummary = UpcomingCashFlowSummary(),
    val cashFlowPeriod: UpcomingCashFlowPeriod = UpcomingCashFlowPeriod.REST_OF_MONTH,
    val projectedAmounts: Map<Long, ProjectedAmountResult> = emptyMap(),
    val inspectingItemId: Long? = null,
    val editingItem: UpcomingItem? = null,
    val showEditorSheet: Boolean = false,
    val reconcilingItem: UpcomingItem? = null,
    val showReconcileDialog: Boolean = false,
    val historyItem: UpcomingItem? = null,
    val showHistoryModal: Boolean = false,
    val matchingHistory: List<MatchedTransactionHistory> = emptyList(),
    val showAddFromTxModal: Boolean = false,
    val recentTransactions: List<Transaction> = emptyList(),
    val candidatesByKind: Map<UpcomingKind, List<RecurringCandidate>> = emptyMap(),
    val highConfidenceCandidateCount: Int = 0,
    val showSuggestionsSheet: Boolean = false,
    val isSuggestionsBannerDismissed: Boolean = false,
    val snackbarEvent: UpcomingSnackbarEvent? = null,
    val lastAcceptedItemIds: List<Long> = emptyList(),
    val itemStableKeys: Map<Long, Long> = emptyMap(),
    val showFilterMenu: Boolean = false,
    val isLoading: Boolean = false
) {
    val snackbarMessage: String? get() = snackbarEvent?.message
    val filterOption: UpcomingFilter get() = selectedFilter
    val activeItems get() = items.filter { it.status == UpcomingStatus.ACTIVE }
    val inspectingItem: UpcomingItem?
        get() = items.find { it.id == inspectingItemId } ?: editingItem

    fun effectiveNextDateFor(item: UpcomingItem): String =
        scheduleStatuses[item.id]?.effectiveNextDate ?: item.nextDate
}
