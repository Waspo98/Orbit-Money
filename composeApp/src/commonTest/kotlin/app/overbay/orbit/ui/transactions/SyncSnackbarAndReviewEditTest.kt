package app.overbay.orbit.ui.transactions

import app.overbay.orbit.data.model.Account
import app.overbay.orbit.data.model.AccountType
import app.overbay.orbit.data.model.Category
import app.overbay.orbit.data.model.EditSource
import app.overbay.orbit.data.model.Transaction
import app.overbay.orbit.domain.ReviewQueueCandidate
import app.overbay.orbit.ui.dashboard.CategorizeReviewState
import app.overbay.orbit.ui.dashboard.DashboardAction
import app.overbay.orbit.ui.dashboard.DashboardReviewEditHelper
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class SyncSnackbarAndReviewEditTest {

    @Test
    fun formatSyncSummaryMessage_handlesAllCountCombinations() {
        assertEquals("No new transactions", formatSyncSummaryMessage(0, 0))
        assertEquals("1 new transaction", formatSyncSummaryMessage(1, 0))
        assertEquals("5 new transactions", formatSyncSummaryMessage(5, 0))
        assertEquals("1 new account", formatSyncSummaryMessage(0, 1))
        assertEquals("2 new accounts", formatSyncSummaryMessage(0, 2))
        assertEquals("2 new transactions and 1 new account", formatSyncSummaryMessage(2, 1))
        assertEquals("1 new transaction and 3 new accounts", formatSyncSummaryMessage(1, 3))
    }

    @Test
    fun dashboardReviewEditHelper_preservesProvenanceAndUpdatesCandidate() {
        val original = Transaction(
            id = 42L,
            accountId = 1L,
            accountName = "Chase Checking",
            originalDate = "2026-12-10",
            originalMerchant = "POS DEBIT 8823 TRADER JOE",
            originalAmountCents = -6450L,
            originalCategoryId = 10L
        )
        val edit = DashboardAction.SaveReviewTransactionEdit(
            id = 42L,
            merchant = "Trader Joe's",
            amountCents = -6450L,
            date = "2026-12-10",
            categoryId = 20L,
            notes = "Weekly groceries",
            isTransfer = false,
            isIgnored = false,
            mhaEligible = null,
            accountId = 1L
        )

        val updated = DashboardReviewEditHelper.applyUserEdit(original, edit)
        assertEquals("POS DEBIT 8823 TRADER JOE", updated.originalMerchant)
        assertEquals("Trader Joe's", updated.effectiveMerchant)
        assertEquals("user", updated.editedMerchantSource)
        assertEquals(20L, updated.effectiveCategoryId)
        assertEquals("user", updated.editedCategoryIdSource)
        assertEquals("Weekly groceries", updated.notes)
        assertEquals(EditSource.USER, updated.editSource)

        val candidate = ReviewQueueCandidate(
            id = 42L,
            merchant = original.originalMerchant,
            originalMerchant = original.originalMerchant,
            originalDescription = null,
            amountCents = -6450L,
            isExpense = true,
            formattedAmount = "-$64.50",
            dateIso = "2026-12-10",
            dateDisplay = "Dec 10",
            accountId = 1L,
            accountName = "Chase Checking",
            categoryId = 10L,
            categoryName = "Other",
            categoryColor = "#999999",
            categoryIcon = null,
            suggestedCategoryId = 20L,
            reviewReasons = listOf("noisy_merchant"),
            merchantLogoUrl = null
        )
        val categories = listOf(Category(id = 20L, name = "Groceries", color = "#22AA66", icon = "🛒"))
        val accounts = listOf(Account(id = 1L, name = "Chase Checking", type = AccountType.CHECKING))

        val nextState = DashboardReviewEditHelper.withUpdatedTransaction(
            state = CategorizeReviewState(isOpen = true, items = listOf(candidate), editingTransactionId = 42L),
            updated = updated,
            categories = categories,
            accounts = accounts
        )

        assertNull(nextState.editingTransactionId)
        assertEquals("Trader Joe's", nextState.currentTxn?.merchant)
        assertEquals(20L, nextState.currentTxn?.categoryId)
        assertEquals("Groceries", nextState.currentTxn?.categoryName)

        val afterDelete = DashboardReviewEditHelper.withDeletedTransaction(nextState, 42L)
        assertTrue(afterDelete.items.isEmpty())
        assertTrue(afterDelete.allDone)
    }
}
