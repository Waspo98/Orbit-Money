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
        ReconcileOccurrenceDialog(
            item = reconcilingItem,
            recentTransactions = state.recentTransactions,
            onMarkPaid = { id, date, matchedTxnId ->
                viewModel.reconcileOccurrencePaid(id, date, matchedTxnId)
            },
            onSkipMissed = { id, date ->
                viewModel.reconcileOccurrenceMissed(id, date)
            },
            onResetPending = { id ->
                viewModel.reconcileOccurrenceReset(id)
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
            candidates = state.candidates,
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
