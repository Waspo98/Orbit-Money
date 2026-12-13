package app.overbay.orbit.ui.dashboard

import app.overbay.orbit.data.model.Account
import app.overbay.orbit.data.model.Category
import app.overbay.orbit.data.model.EditSource
import app.overbay.orbit.data.model.Transaction
import app.overbay.orbit.domain.LocalDateUtils
import app.overbay.orbit.domain.MoneyUtils
import app.overbay.orbit.domain.ReviewQueueCandidate

internal object DashboardReviewEditHelper {

    fun applyUserEdit(
        existing: Transaction,
        edit: DashboardAction.SaveReviewTransactionEdit
    ): Transaction {
        val merchantChanged = edit.merchant != existing.effectiveMerchant
        val amountChanged = edit.amountCents != existing.effectiveAmountCents
        val dateChanged = edit.date != existing.effectiveDate
        val categoryChanged = edit.categoryId != existing.effectiveCategoryId
        val transferChanged = edit.isTransfer != existing.effectiveIsTransfer
        val ignoredChanged = edit.isIgnored != existing.effectiveIsIgnored
        val mhaChanged = edit.mhaEligible != existing.effectiveMhaEligible
        val anyFieldEdited = merchantChanged || amountChanged || dateChanged ||
            categoryChanged || transferChanged || ignoredChanged || mhaChanged

        return existing.copy(
            editedMerchant = if (merchantChanged) edit.merchant else existing.editedMerchant,
            editedMerchantSource = if (merchantChanged) "user" else existing.editedMerchantSource,
            editedAmountCents = if (amountChanged) edit.amountCents else existing.editedAmountCents,
            editedDate = if (dateChanged) edit.date else existing.editedDate,
            editedCategoryId = if (categoryChanged) edit.categoryId else existing.editedCategoryId,
            editedCategoryIdSource = if (categoryChanged) "user" else existing.editedCategoryIdSource,
            editedIsTransfer = if (transferChanged) edit.isTransfer else existing.editedIsTransfer,
            editedIsTransferSource = if (transferChanged) "user" else existing.editedIsTransferSource,
            editedIsIgnored = if (ignoredChanged) edit.isIgnored else existing.editedIsIgnored,
            editedIsIgnoredSource = if (ignoredChanged) "user" else existing.editedIsIgnoredSource,
            editedMhaEligible = if (mhaChanged) edit.mhaEligible else existing.editedMhaEligible,
            editedMhaEligibleSource = if (mhaChanged) "user" else existing.editedMhaEligibleSource,
            notes = edit.notes,
            editSource = if (anyFieldEdited || existing.editSource == EditSource.USER) {
                EditSource.USER
            } else {
                existing.editSource
            }
        )
    }

    fun updateCandidateFromTransaction(
        candidate: ReviewQueueCandidate,
        txn: Transaction,
        categories: List<Category>,
        accounts: List<Account>
    ): ReviewQueueCandidate {
        val cat = txn.effectiveCategoryId?.let { id -> categories.find { it.id == id } }
        val acct = accounts.find { it.id == txn.accountId }
        val effectiveDate = txn.effectiveDate
        val dateDisplay = LocalDateUtils.parseIsoDate(effectiveDate)?.let {
            LocalDateUtils.formatDisplayDate(it)
        } ?: effectiveDate
        val amt = txn.effectiveAmountCents
        return candidate.copy(
            merchant = txn.effectiveMerchant,
            amountCents = amt,
            isExpense = amt < 0L,
            formattedAmount = MoneyUtils.formatCents(amt, signed = true),
            dateIso = effectiveDate,
            dateDisplay = dateDisplay,
            accountId = txn.accountId,
            accountName = acct?.name ?: txn.accountName,
            categoryId = txn.effectiveCategoryId,
            categoryName = cat?.name,
            categoryColor = cat?.color,
            categoryIcon = cat?.icon
        )
    }

    fun withUpdatedTransaction(
        state: CategorizeReviewState,
        updated: Transaction,
        categories: List<Category>,
        accounts: List<Account>
    ): CategorizeReviewState = state.copy(
        items = state.items.map { item ->
            if (item.id == updated.id) updateCandidateFromTransaction(item, updated, categories, accounts) else item
        },
        editingTransactionId = null
    )

    fun withDeletedTransaction(state: CategorizeReviewState, transactionId: Long): CategorizeReviewState {
        val nextItems = state.items.filterNot { it.id == transactionId }
        val nextIndex = state.currentIndex.coerceIn(0, nextItems.size)
        return state.copy(
            items = nextItems,
            currentIndex = nextIndex,
            allDone = nextItems.isEmpty(),
            isCategoryPickerOpen = false,
            pendingConfirmCategoryId = null,
            editingTransactionId = null,
            pendingDeleteTransactionId = null,
            ruleDraftTransaction = state.ruleDraftTransaction?.takeUnless { it.id == transactionId }
        )
    }
}
