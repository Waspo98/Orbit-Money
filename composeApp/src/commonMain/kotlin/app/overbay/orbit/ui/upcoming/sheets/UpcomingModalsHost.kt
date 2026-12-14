package app.overbay.orbit.ui.upcoming.sheets

import androidx.compose.runtime.Composable
import app.overbay.orbit.ui.upcoming.UpcomingUiState
import app.overbay.orbit.ui.upcoming.UpcomingViewModel

@Composable
fun UpcomingModalsHost(
    state: UpcomingUiState,
    viewModel: UpcomingViewModel
) {
    val reconcilingItem = state.reconcilingItem
    if (state.showReconcileDialog && reconcilingItem != null) {
        val scheduleStatus = state.scheduleStatuses[reconcilingItem.id]
        ReconcileOccurrenceDialog(
            item = reconcilingItem,
            recentTransactions = state.recentTransactions,
            scheduleStatus = scheduleStatus,
            matchedTransaction = state.reconcilingMatchedTransaction,
            onMarkPaid = { id, date, txnId ->
                viewModel.reconcileOccurrencePaid(id, date, txnId)
            },
            onSkipMissed = { id, date ->
                viewModel.reconcileOccurrenceMissed(id, date)
            },
            onResetPending = { id, date ->
                viewModel.reconcileOccurrenceReset(id, date)
            },
            onDismiss = { viewModel.closeReconcileDialog() }
        )
    }

    if (state.showAddFromTxModal) {
        AddFromTransactionSheet(
            transactions = state.recentTransactions,
            categoryMap = state.categoryMap,
            accountMap = state.accountMap,
            onSelectTransaction = { viewModel.createFromTransaction(it) },
            onDismiss = { viewModel.closeAddFromTxModal() }
        )
    }

    val histItem = state.historyItem
    if (state.showHistoryModal && histItem != null) {
        RecurringHistoryModal(
            item = histItem,
            matches = state.matchingHistory,
            categoryMap = state.categoryMap,
            accountMap = state.accountMap,
            onDismiss = { viewModel.closeHistoryModal() }
        )
    }

    if (state.showSuggestionsSheet) {
        UpcomingSuggestionsSheet(
            candidatesByKind = state.candidatesByKind,
            highConfidenceCount = state.highConfidenceCandidateCount,
            categoryMap = state.categoryMap,
            accountMap = state.accountMap,
            onQuickAccept = { viewModel.acceptCandidate(it) },
            onTrackHighConfidence = { viewModel.acceptHighConfidenceCandidates() },
            onReviewCandidate = { viewModel.reviewCandidate(it) },
            onDismissCandidate = { viewModel.dismissCandidate(it) },
            onAddFromTransaction = { viewModel.openAddFromTxModal() },
            onDismiss = { viewModel.closeSuggestionsSheet() }
        )
    }
}
