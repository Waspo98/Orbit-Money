package app.overbay.orbit.ui.transactions

import app.overbay.orbit.data.model.Account
import app.overbay.orbit.data.model.Category
import app.overbay.orbit.data.model.OrbitPreferences
import app.overbay.orbit.data.model.Transaction
import app.overbay.orbit.domain.Cents
import app.overbay.orbit.ui.components.TransactionFilterDraft

enum class QuickFilter(val label: String) {
    ALL("All"),
    EXPENSES("Expenses"),
    INCOME("Income"),
    TRANSFERS("Transfers"),
    UNCATEGORIZED("Uncategorized"),
    PENDING("Pending"),
    MHA("MHA")
}

enum class TransactionSortOption(val label: String) {
    DATE_DESC("Date: Newest"),
    DATE_ASC("Date: Oldest"),
    AMOUNT_DESC("Amount: High to Low"),
    AMOUNT_ASC("Amount: Low to High"),
    ABS_AMOUNT_DESC("Biggest First"),
    ABS_AMOUNT_ASC("Smallest First"),
    MERCHANT_ASC("Merchant: A to Z")
}

data class MonthTransactionGroup(
    val monthKey: String,
    val monthLabel: String,
    val count: Int,
    val transactions: List<Transaction>
)

data class PendingResetConfirm(
    val transactionId: Long,
    val fieldKey: String? = null
) {
    val fieldLabel: String?
        get() = when (fieldKey) {
            null -> null
            "merchant" -> "Merchant"
            "category" -> "Category"
            "amount" -> "Amount"
            "date" -> "Date"
            "transfer" -> "Transfer"
            "mha" -> "MHA"
            "ignored" -> "Ignored"
            else -> fieldKey.replaceFirstChar { it.uppercase() }
        }
}

internal data class TransactionsOverlayState(
    val isSearchActive: Boolean = false,
    val selectedIds: Set<Long> = emptySet(),
    val inspectingId: Long? = null,
    val expandedId: Long? = null,
    val showEditorSheet: Boolean = false,
    val showSplitSheet: Boolean = false,
    val showCsvImportSheet: Boolean = false,
    val isImportingCsv: Boolean = false,
    val csvImportError: String? = null,
    val showFilterSheet: Boolean = false,
    val showBatchDeleteConfirm: Boolean = false,
    val singleDeleteConfirmId: Long? = null,
    val pendingResetConfirm: PendingResetConfirm? = null,
    val showCategoryBatchPicker: Boolean = false,
    val logoFinderTransactionId: Long? = null,
    val ruleDraftTransactionId: Long? = null,
    val categoryPickerTransactionId: Long? = null,
    val showCustomizeActionsSheet: Boolean = false
)

internal data class TransactionsNavSnapshot(
    val searchQuery: String = "",
    val quickFilter: QuickFilter = QuickFilter.ALL,
    val filterDraft: TransactionFilterDraft = TransactionFilterDraft(),
    val sortOption: TransactionSortOption = TransactionSortOption.DATE_DESC,
    val isCompactView: Boolean = false,
    val currentPage: Int = 1,
    val isSearchActive: Boolean = false,
    val inspectingId: Long? = null,
    val expandedId: Long? = null,
    val showEditorSheet: Boolean = false
)

data class SyncSnackbarEvent(
    val id: Long,
    val message: String
)

internal fun formatSyncSummaryMessage(newTransactions: Int, newAccounts: Int): String {
    val parts = buildList {
        if (newTransactions > 0) {
            add("$newTransactions new ${if (newTransactions == 1) "transaction" else "transactions"}")
        }
        if (newAccounts > 0) {
            add("$newAccounts new ${if (newAccounts == 1) "account" else "accounts"}")
        }
    }
    return if (parts.isEmpty()) "No new transactions" else parts.joinToString(" and ")
}

data class TransactionsUiState(
    val transactions: List<Transaction> = emptyList(),
    val filteredTransactions: List<Transaction> = emptyList(),
    val paginatedTransactions: List<Transaction> = emptyList(),
    val groupedTransactions: List<MonthTransactionGroup> = emptyList(),
    val categories: List<Category> = emptyList(),
    val accounts: List<Account> = emptyList(),
    val categoryMap: Map<Long, Category> = emptyMap(),
    val accountMap: Map<Long, Account> = emptyMap(),
    val searchQuery: String = "",
    val isSearchActive: Boolean = false,
    val quickFilter: QuickFilter = QuickFilter.ALL,
    val filterDraft: TransactionFilterDraft = TransactionFilterDraft(),
    val sortOption: TransactionSortOption = TransactionSortOption.DATE_DESC,
    val isCompactView: Boolean = false,
    val pageSize: Int = 50,
    val currentPage: Int = 1,
    val selectedTransactionIds: Set<Long> = emptySet(),
    val inspectingTransactionId: Long? = null,
    val expandedTransactionId: Long? = null,
    val monthlyTransactionCount: Int = 0,
    val showEditorSheet: Boolean = false,
    val showSplitSheet: Boolean = false,
    val showCsvImportSheet: Boolean = false,
    val isImportingCsv: Boolean = false,
    val csvImportError: String? = null,
    val showFilterSheet: Boolean = false,
    val showBatchDeleteConfirm: Boolean = false,
    val singleDeleteConfirmId: Long? = null,
    val pendingResetConfirm: PendingResetConfirm? = null,
    val showCategoryBatchPicker: Boolean = false,
    val logoFinderTransactionId: Long? = null,
    val ruleDraftTransactionId: Long? = null,
    val categoryPickerTransactionId: Long? = null,
    val showCustomizeActionsSheet: Boolean = false,
    val nextRulePriority: Int = 10,
    val isLoading: Boolean = false,
    val isSyncing: Boolean = false,
    val syncSnackbarEvent: SyncSnackbarEvent? = null,
    val totalExpenseCents: Cents = 0L,
    val totalIncomeCents: Cents = 0L,
    val netCashflowCents: Cents = 0L,
    val mhaEnabled: Boolean = false,
    val transactionPinnedActions: List<String> = OrbitPreferences.defaultTransactionPinnedActions(),
    val transactionActionOrder: List<String> = OrbitPreferences.defaultTransactionActionOrder()
) {
    val isSelectionMode: Boolean get() = selectedTransactionIds.isNotEmpty()
    val selectedCount: Int get() = selectedTransactionIds.size

    val inspectingTransaction: Transaction?
        get() = transactions.find { it.id == inspectingTransactionId }

    val logoFinderTransaction: Transaction?
        get() = transactions.find { it.id == logoFinderTransactionId }

    val ruleDraftTransaction: Transaction?
        get() = transactions.find { it.id == ruleDraftTransactionId }

    val categoryPickerTransaction: Transaction?
        get() = transactions.find { it.id == categoryPickerTransactionId }

    val totalPages: Int
        get() = if (pageSize <= 0) 1 else ((filteredTransactions.size + pageSize - 1) / pageSize).coerceAtLeast(1)

    val hasActiveFilters: Boolean
        get() = searchQuery.isNotBlank() ||
                quickFilter != QuickFilter.ALL ||
                filterDraft.type != "all" ||
                filterDraft.datePreset != "all" ||
                filterDraft.accountId != null ||
                filterDraft.categoryId != null ||
                filterDraft.accountIds.isNotEmpty() ||
                filterDraft.categoryIds.isNotEmpty() ||
                filterDraft.uncategorizedOnly ||
                filterDraft.startDate != null ||
                filterDraft.endDate != null ||
                filterDraft.minAmountCents != null ||
                filterDraft.maxAmountCents != null ||
                filterDraft.hasEditsFilter != "any" ||
                !filterDraft.includeTransfers ||
                !filterDraft.includeIgnored
}
