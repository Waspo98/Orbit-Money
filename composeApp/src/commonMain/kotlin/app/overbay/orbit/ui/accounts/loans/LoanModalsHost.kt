package app.overbay.orbit.ui.accounts.loans

import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue

/**
 * Hosts all loan modals & sheets (Schedule & What-If, Link Transaction, Log Manual Payment,
 * Edit Payment Split, and Annual Reset Override) driven by [LoanController]'s StateFlow.
 */
@Composable
fun LoanModalsHost(controller: LoanController) {
    val state by controller.state.collectAsState()
    val accounts by controller.accounts.collectAsState()
    val transactions by controller.transactions.collectAsState()

    state.scheduleAccountId?.let { acctId ->
        val acct = accounts.firstOrNull { it.id == acctId }
        val profile = acct?.loanProfile
        if (acct != null && profile != null) {
            LoanScheduleAndWhatIfSheet(
                account = acct,
                profile = profile,
                extraMonthlyCents = state.whatIfExtraMonthlyCents,
                oneTimeLumpSumCents = state.whatIfLumpSumCents,
                scheduleByYear = state.scheduleByYear,
                onExtraMonthlyChange = controller::setWhatIfExtraMonthly,
                onLumpSumChange = controller::setWhatIfLumpSum,
                onToggleScheduleByYear = controller::setScheduleByYear,
                onDismiss = controller::closeSchedule
            )
        }
    }

    state.linkTransactionAccountId?.let { acctId ->
        val acct = accounts.firstOrNull { it.id == acctId }
        val profile = acct?.loanProfile
        if (acct != null && profile != null) {
            LinkLoanTransactionDialog(
                loanAccount = acct,
                profile = profile,
                allTransactions = transactions,
                searchQuery = state.linkSearchQuery,
                selectedTxnId = state.linkSelectedTxnId,
                paymentKind = state.linkPaymentKind,
                onSearchQueryChange = controller::setLinkSearchQuery,
                onSelectTxnId = controller::setLinkSelectedTxnId,
                onPaymentKindChange = controller::setLinkPaymentKind,
                isSaving = state.isSaving,
                errorMessage = state.errorMessage,
                onLink = { txn, kind -> controller.linkTransaction(acct.id, txn, kind) },
                onDismiss = controller::closeLinkTransaction
            )
        }
    }

    state.logManualPaymentAccountId?.let { acctId ->
        val acct = accounts.firstOrNull { it.id == acctId }
        val profile = acct?.loanProfile
        if (acct != null && profile != null) {
            LogManualLoanPaymentDialog(
                loanAccount = acct,
                defaultExtraPrincipal = state.logManualDefaultExtra,
                defaultAmountCents = profile.scheduledPaymentCents,
                isSaving = state.isSaving,
                errorMessage = state.errorMessage,
                onSave = { date, total, kind, override, principal, interest, escrow, notes ->
                    controller.logManualPayment(
                        loanAccountId = acct.id,
                        paymentDate = date,
                        totalPaidCents = total,
                        paymentKind = kind,
                        isUserOverride = override,
                        principalCents = principal,
                        interestCents = interest,
                        escrowCents = escrow,
                        notes = notes
                    )
                },
                onDismiss = controller::closeLogManualPayment
            )
        }
    }

    val editAcctId = state.editingEntryAccountId
    val editEntry = state.editingEntry
    if (editAcctId != null && editEntry != null) {
        EditLoanPaymentDialog(
            entry = editEntry,
            isSaving = state.isSaving,
            errorMessage = state.errorMessage,
            onSave = { kind, date, total, principal, interest, escrow, override, notes ->
                controller.updatePaymentEntry(
                    loanAccountId = editAcctId,
                    entryId = editEntry.id,
                    paymentKind = kind,
                    paymentDate = date,
                    totalPaidCents = total,
                    principalCents = principal,
                    interestCents = interest,
                    escrowCents = escrow,
                    isUserOverride = override,
                    notes = notes
                )
            },
            onUnlinkOrDelete = { controller.unlinkOrDeleteEntry(editAcctId, editEntry.id) },
            onDismiss = controller::closeEditEntry
        )
    }

    val resetAcctId = state.resetOverrideAccountId
    val resetYear = state.resetOverrideYear
    if (resetAcctId != null && resetYear != null) {
        val profile = accounts.firstOrNull { it.id == resetAcctId }?.loanProfile
        if (profile != null) {
            EditAnnualResetOverrideDialog(
                year = resetYear,
                existingOverride = profile.annualResetOverrides[resetYear.toString()],
                defaultAprBps = profile.aprBps,
                isSaving = state.isSaving,
                errorMessage = state.errorMessage,
                onSave = { override -> controller.saveAnnualResetOverride(resetAcctId, resetYear, override) },
                onDismiss = controller::closeAnnualResetOverride
            )
        }
    }
}
