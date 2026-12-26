package app.overbay.orbit.ui.transactions

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.overbay.orbit.OrbitNavKey
import app.overbay.orbit.data.*
import app.overbay.orbit.data.engine.SyncResult
import app.overbay.orbit.data.model.EditSource
import app.overbay.orbit.data.model.RuleCondition
import app.overbay.orbit.data.model.Transaction
import app.overbay.orbit.data.model.TransactionRule
import app.overbay.orbit.data.network.MerchantLogoSearchResponseDto
import app.overbay.orbit.domain.Cents
import app.overbay.orbit.domain.RuleMatcherEngine
import app.overbay.orbit.ui.components.TransactionFilterDraft
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

class TransactionsViewModel(
    private val repository: OrbitRepository,
    private val computeDispatcher: CoroutineDispatcher = Dispatchers.Default
) : ViewModel() {

    val csvImport = CsvImportController()

    private val _searchQuery = MutableStateFlow("")
    var searchQueryInput by mutableStateOf("")
        private set
    private val _quickFilter = MutableStateFlow(QuickFilter.ALL)
    private val _filterDraft = MutableStateFlow(TransactionFilterDraft())
    private val _sortOption = MutableStateFlow(TransactionSortOption.DATE_DESC)
    private val _isCompactView = MutableStateFlow(false)
    private val _pageSize = MutableStateFlow(50)
    private val _currentPage = MutableStateFlow(1)
    private val _overlays = MutableStateFlow(TransactionsOverlayState())
    private val _isSyncing = MutableStateFlow(false)
    private var isSavingTxn = false
    private val _syncSnackbarEvent = MutableStateFlow<SyncSnackbarEvent?>(null)
    private var nextSyncSnackbarId = 0L

    init {
        viewModelScope.launch {
            repository.preferences.collect { prefs ->
                if (!prefs.mhaTrackerEnabled && _quickFilter.value == QuickFilter.MHA) {
                    _quickFilter.value = QuickFilter.ALL
                }
            }
        }
    }

    private val dataFlow = combine(
        repository.transactions,
        repository.categories,
        repository.accounts,
        repository.rules,
        repository.preferences
    ) { txns, categories, accounts, rules, preferences ->
        val nextPriority = (rules.maxOfOrNull { it.priority } ?: 0) + 10
        TransactionsFilterHelper.RepoSnapshot(txns, categories, accounts, nextPriority, preferences)
    }.distinctUntilChanged()

    private val filterFlow = combine(
        _searchQuery,
        _quickFilter,
        _filterDraft,
        _sortOption,
        _isCompactView
    ) { query, quick, draft, sort, compact ->
        TransactionsFilterHelper.FilterParams(query, quick, draft, sort, compact)
    }.distinctUntilChanged()

    private val paginationFlow = combine(
        _pageSize,
        _currentPage
    ) { size, page ->
        Pair(size, page)
    }.distinctUntilChanged()

    private val baseStateFlow = combine(
        dataFlow,
        filterFlow,
        paginationFlow
    ) { snapshot, filterParams, (pageSize, page) ->
        TransactionsFilterHelper.buildBaseUiState(snapshot, filterParams, pageSize, page)
    }.flowOn(computeDispatcher)

    val uiState: StateFlow<TransactionsUiState> = combine(
        baseStateFlow,
        _overlays,
        _isSyncing,
        _syncSnackbarEvent
    ) { base, overlays, isSyncing, syncSnackbarEvent ->
        base.copy(
            isSearchActive = overlays.isSearchActive,
            selectedTransactionIds = overlays.selectedIds,
            inspectingTransactionId = overlays.inspectingId,
            expandedTransactionId = overlays.expandedId,
            showEditorSheet = overlays.showEditorSheet,
            showSplitSheet = overlays.showSplitSheet,
            showCsvImportSheet = overlays.showCsvImportSheet,
            isImportingCsv = overlays.isImportingCsv,
            csvImportError = overlays.csvImportError,
            showFilterSheet = overlays.showFilterSheet,
            showBatchDeleteConfirm = overlays.showBatchDeleteConfirm,
            singleDeleteConfirmId = overlays.singleDeleteConfirmId,
            pendingResetConfirm = overlays.pendingResetConfirm,
            showCategoryBatchPicker = overlays.showCategoryBatchPicker,
            logoFinderTransactionId = overlays.logoFinderTransactionId,
            ruleDraftTransactionId = overlays.ruleDraftTransactionId,
            categoryPickerTransactionId = overlays.categoryPickerTransactionId,
            showCustomizeActionsSheet = overlays.showCustomizeActionsSheet,
            isSyncing = isSyncing,
            syncSnackbarEvent = syncSnackbarEvent
        )
    }.flowOn(computeDispatcher)
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5000),
            initialValue = TransactionsUiState(isLoading = true)
        )

    fun setSearchQuery(query: String) {
        searchQueryInput = query
        _searchQuery.value = query
    }
    fun setSearchActive(active: Boolean) {
        _overlays.update { it.copy(isSearchActive = active) }
        if (!active) setSearchQuery("")
    }
    fun setQuickFilter(filter: QuickFilter) { _quickFilter.value = filter }
    fun setSortOption(sort: TransactionSortOption) { _sortOption.value = sort }
    fun toggleCompactView() { _isCompactView.value = !_isCompactView.value }
    fun applyFilterDraft(draft: TransactionFilterDraft) { _filterDraft.value = draft }
    fun setShowBatchDeleteConfirm(show: Boolean) { _overlays.update { it.copy(showBatchDeleteConfirm = show) } }
    fun setSingleDeleteConfirmId(id: Long?) { _overlays.update { it.copy(singleDeleteConfirmId = id) } }
    fun setShowCategoryBatchPicker(show: Boolean) { _overlays.update { it.copy(showCategoryBatchPicker = show) } }

    fun setPageSize(size: Int) { _pageSize.value = size; _currentPage.value = 1 }
    fun setCurrentPage(page: Int) { _currentPage.value = page.coerceIn(1, uiState.value.totalPages) }
    fun nextPage() { val next = _currentPage.value + 1; if (next <= uiState.value.totalPages) _currentPage.value = next }
    fun prevPage() { val prev = _currentPage.value - 1; if (prev >= 1) _currentPage.value = prev }

    fun clearFilters() {
        setSearchQuery("")
        _quickFilter.value = QuickFilter.ALL
        _filterDraft.value = TransactionFilterDraft()
        _sortOption.value = TransactionSortOption.DATE_DESC
        _currentPage.value = 1
    }

    fun applyDeepLink(destination: OrbitNavKey.Transactions) {
        if (!destination.hasDeepLinkParams) return
        restoreNavSnapshot(
            TransactionsFilterHelper.buildDeepLinkNavSnapshot(
                destination = destination,
                isCompactView = _isCompactView.value
            )
        )
    }

    internal fun captureNavSnapshot(): TransactionsNavSnapshot {
        val overlays = _overlays.value
        return TransactionsNavSnapshot(
            searchQuery = _searchQuery.value,
            quickFilter = _quickFilter.value,
            filterDraft = _filterDraft.value,
            sortOption = _sortOption.value,
            isCompactView = _isCompactView.value,
            currentPage = _currentPage.value,
            isSearchActive = overlays.isSearchActive,
            inspectingId = overlays.inspectingId,
            expandedId = overlays.expandedId
        )
    }

    internal fun restoreNavSnapshot(snapshot: TransactionsNavSnapshot) {
        setSearchQuery(snapshot.searchQuery)
        _quickFilter.value = snapshot.quickFilter
        _filterDraft.value = snapshot.filterDraft
        _sortOption.value = snapshot.sortOption
        _isCompactView.value = snapshot.isCompactView
        _currentPage.value = snapshot.currentPage
        _overlays.update {
            it.copy(
                isSearchActive = snapshot.isSearchActive,
                inspectingId = snapshot.inspectingId,
                expandedId = snapshot.expandedId,
                showEditorSheet = snapshot.showEditorSheet,
                showSplitSheet = false
            )
        }
    }

    fun toggleTransactionSelection(id: Long) {
        _overlays.update { state ->
            val current = state.selectedIds
            state.copy(selectedIds = if (current.contains(id)) current - id else current + id)
        }
    }

    fun selectAll() {
        val visibleIds = uiState.value.filteredTransactions.map { it.id }.toSet()
        _overlays.update { it.copy(selectedIds = visibleIds) }
    }

    fun clearSelection() { _overlays.update { it.copy(selectedIds = emptySet()) } }

    fun toggleExpandTransaction(id: Long) {
        _overlays.update { it.copy(expandedId = if (it.expandedId == id) null else id) }
    }

    fun selectTransactionForInspect(id: Long?) {
        _overlays.update { state ->
            if (id != null && state.inspectingId == id && !state.showEditorSheet && !state.showSplitSheet) {
                state.copy(inspectingId = null)
            } else {
                state.copy(inspectingId = id, showEditorSheet = false, showSplitSheet = false)
            }
        }
    }

    fun dismissInspectorPane() {
        _overlays.update { it.copy(inspectingId = null, showEditorSheet = false, showSplitSheet = false) }
    }

    fun openTransactionEditor(id: Long? = null) {
        _overlays.update { it.copy(inspectingId = id, showEditorSheet = true) }
    }

    fun closeTransactionEditor() { _overlays.update { it.copy(showEditorSheet = false) } }
    fun openSplitSheet(id: Long) {
        _overlays.update { it.copy(inspectingId = id, showSplitSheet = true) }
    }
    fun closeSplitSheet() { _overlays.update { it.copy(showSplitSheet = false) } }
    fun openCsvImportSheet() {
        _overlays.update { it.copy(showCsvImportSheet = true, isImportingCsv = false, csvImportError = null) }
    }
    fun closeCsvImportSheet() {
        csvImport.reset()
        _overlays.update { it.copy(showCsvImportSheet = false, isImportingCsv = false, csvImportError = null) }
    }
    fun openFilterSheet() { _overlays.update { it.copy(showFilterSheet = true) } }
    fun closeFilterSheet() { _overlays.update { it.copy(showFilterSheet = false) } }
    fun openLogoFinder(transactionId: Long) { _overlays.update { it.copy(logoFinderTransactionId = transactionId) } }
    fun closeLogoFinder() { _overlays.update { it.copy(logoFinderTransactionId = null) } }
    fun openCategoryPicker(transactionId: Long) { _overlays.update { it.copy(categoryPickerTransactionId = transactionId) } }
    fun closeCategoryPicker() { _overlays.update { it.copy(categoryPickerTransactionId = null) } }
    fun openCustomizeActionsSheet() { _overlays.update { it.copy(showCustomizeActionsSheet = true) } }
    fun closeCustomizeActionsSheet() { _overlays.update { it.copy(showCustomizeActionsSheet = false) } }

    fun reportMerchantLogoStatus(merchantKey: String, status: String) {
        viewModelScope.launch(computeDispatcher) { repository.reportMerchantLogoStatus(merchantKey, status) }
    }

    fun useCategoryIconForTransaction(transactionId: Long) {
        viewModelScope.launch(computeDispatcher) { repository.overrideMerchantLogo(transactionId, useCategoryIcon = true) }
    }

    suspend fun searchMerchantLogos(transactionId: Long, query: String): Result<MerchantLogoSearchResponseDto> =
        repository.searchMerchantLogos(transactionId, query)

    suspend fun saveMerchantLogoOverride(
        transactionId: Long,
        logoUrl: String,
        scope: app.overbay.orbit.data.model.LogoOverrideScope? = null
    ): Result<Unit> =
        repository.overrideMerchantLogo(transactionId, logoUrl = logoUrl, useCategoryIcon = false, scope = scope).map {}

    suspend fun useCategoryIconSuspend(
        transactionId: Long,
        scope: app.overbay.orbit.data.model.LogoOverrideScope? = null
    ): Result<Unit> =
        repository.overrideMerchantLogo(transactionId, useCategoryIcon = true, scope = scope).map {}

    fun syncSimpleFin() {
        if (_isSyncing.value) return
        viewModelScope.launch(computeDispatcher) {
            _isSyncing.value = true
            val result = repository.sync(force = true)
            _isSyncing.value = false
            val message = when (result) {
                is SyncResult.Success -> formatSyncSummaryMessage(result.newTransactionsCount, result.newAccountsCount)
                is SyncResult.Error -> result.message
                SyncResult.NoOp -> "No new transactions"
            }
            nextSyncSnackbarId += 1L
            _syncSnackbarEvent.value = SyncSnackbarEvent(id = nextSyncSnackbarId, message = message)
        }
    }

    fun clearSyncSnackbar(eventId: Long) {
        if (_syncSnackbarEvent.value?.id == eventId) _syncSnackbarEvent.value = null
    }

    fun saveTransaction(
        id: Long,
        merchant: String,
        amountCents: Cents,
        date: String,
        categoryId: Long?,
        notes: String?,
        isTransfer: Boolean,
        isIgnored: Boolean,
        mhaEligible: Boolean?,
        accountId: Long? = null
    ) {
        if (repository.preferences.value.isReadOnlySession || isSavingTxn) return
        isSavingTxn = true
        viewModelScope.launch(computeDispatcher) {
            try {
                val existing = uiState.value.transactions.find { it.id == id }
                if (existing != null) {
                    val merchantChanged = merchant != existing.effectiveMerchant
                    val amountChanged = amountCents != existing.effectiveAmountCents
                    val dateChanged = date != existing.effectiveDate
                    val categoryChanged = categoryId != existing.effectiveCategoryId
                    val transferChanged = isTransfer != existing.effectiveIsTransfer
                    val ignoredChanged = isIgnored != existing.effectiveIsIgnored
                    val mhaChanged = mhaEligible != existing.effectiveMhaEligible
                    val anyFieldEdited = merchantChanged || amountChanged || dateChanged ||
                        categoryChanged || transferChanged || ignoredChanged || mhaChanged
                    val updated = existing.copy(
                        editedMerchant = if (merchantChanged) merchant else existing.editedMerchant,
                        editedMerchantSource = if (merchantChanged) "user" else existing.editedMerchantSource,
                        editedAmountCents = if (amountChanged) amountCents else existing.editedAmountCents,
                        editedDate = if (dateChanged) date else existing.editedDate,
                        editedCategoryId = if (categoryChanged) categoryId else existing.editedCategoryId,
                        editedCategoryIdSource = if (categoryChanged) "user" else existing.editedCategoryIdSource,
                        editedIsTransfer = if (transferChanged) isTransfer else existing.editedIsTransfer,
                        editedIsTransferSource = if (transferChanged) "user" else existing.editedIsTransferSource,
                        editedIsIgnored = if (ignoredChanged) isIgnored else existing.editedIsIgnored,
                        editedIsIgnoredSource = if (ignoredChanged) "user" else existing.editedIsIgnoredSource,
                        editedMhaEligible = if (mhaChanged) mhaEligible else existing.editedMhaEligible,
                        editedMhaEligibleSource = if (mhaChanged) "user" else existing.editedMhaEligibleSource,
                        notes = notes,
                        editSource = if (anyFieldEdited || existing.editSource == EditSource.USER) EditSource.USER else existing.editSource
                    )
                    repository.saveTransaction(updated)
                } else {
                    val resolvedAccountId = accountId ?: uiState.value.accounts.firstOrNull()?.id ?: 1L
                    val accountName = uiState.value.accounts.find { it.id == resolvedAccountId }?.name ?: ""
                    repository.saveTransaction(Transaction(
                        id = 0L, accountId = resolvedAccountId, accountName = accountName, originalDate = date,
                        originalMerchant = merchant, originalAmountCents = amountCents, originalCategoryId = categoryId,
                        notes = notes, isTransfer = isTransfer, isIgnored = isIgnored, source = "manual"
                    ))
                }
                closeTransactionEditor()
            } finally { isSavingTxn = false }
        }
    }

    fun toggleTransfer(id: Long) {
        if (repository.preferences.value.isReadOnlySession) return
        viewModelScope.launch(computeDispatcher) {
            val txn = uiState.value.transactions.find { it.id == id } ?: return@launch
            val updated = txn.copy(
                editedIsTransfer = !txn.effectiveIsTransfer,
                editedIsTransferSource = "user",
                editSource = EditSource.USER
            )
            repository.saveTransaction(updated)
        }
    }

    fun toggleIgnore(id: Long) {
        if (repository.preferences.value.isReadOnlySession) return
        viewModelScope.launch(computeDispatcher) {
            val txn = uiState.value.transactions.find { it.id == id } ?: return@launch
            repository.setTransactionIgnored(id, !txn.effectiveIsIgnored)
        }
    }

    fun toggleMha(id: Long) {
        if (repository.preferences.value.isReadOnlySession) return
        viewModelScope.launch(computeDispatcher) {
            val txn = uiState.value.transactions.find { it.id == id } ?: return@launch
            val isEligible = txn.effectiveMhaEligible == true
            val updated = txn.copy(
                editedMhaEligible = !isEligible,
                editedMhaEligibleSource = "user",
                editSource = EditSource.USER
            )
            repository.saveTransaction(updated)
        }
    }

    fun quickSetCategory(transactionId: Long, categoryId: Long?) {
        if (repository.preferences.value.isReadOnlySession) return
        closeCategoryPicker()
        viewModelScope.launch(computeDispatcher) {
            val txn = uiState.value.transactions.find { it.id == transactionId } ?: return@launch
            if (categoryId == txn.effectiveCategoryId &&
                (txn.editedCategoryIdSource == null || txn.editedCategoryIdSource == "user")
            ) {
                return@launch
            }
            val updated = txn.copy(
                editedCategoryId = categoryId,
                editedCategoryIdSource = "user",
                editSource = EditSource.USER
            )
            repository.saveTransaction(updated)
        }
    }

    fun saveTransactionQuickActions(pinnedIds: List<String>, orderIds: List<String>) {
        closeCustomizeActionsSheet()
        viewModelScope.launch(computeDispatcher) {
            val updated = repository.preferences.value.copy(
                transactionPinnedActions = pinnedIds,
                transactionActionOrder = orderIds
            )
            repository.updatePreferences(updated)
        }
    }

    fun requestResetField(id: Long, field: String) {
        _overlays.update { it.copy(pendingResetConfirm = PendingResetConfirm(id, field)) }
    }

    fun requestResetTransaction(id: Long) {
        _overlays.update { it.copy(pendingResetConfirm = PendingResetConfirm(id, null)) }
    }

    fun dismissPendingReset() {
        _overlays.update { it.copy(pendingResetConfirm = null) }
    }

    fun confirmPendingReset() {
        val pending = _overlays.value.pendingResetConfirm ?: return
        _overlays.update { it.copy(pendingResetConfirm = null) }
        if (pending.fieldKey != null) {
            resetField(pending.transactionId, pending.fieldKey)
        } else {
            resetTransaction(pending.transactionId)
        }
    }

    fun resetField(id: Long, field: String) {
        if (repository.preferences.value.isReadOnlySession) return
        viewModelScope.launch { repository.resetTransactionFields(id, listOf(field)) }
    }
    fun resetTransaction(id: Long) {
        if (repository.preferences.value.isReadOnlySession) return
        viewModelScope.launch { repository.resetTransaction(id); closeTransactionEditor() }
    }
    fun requestOpenRuleEditor(ruleId: Long?) = repository.requestOpenRuleEditor(ruleId)
    fun requestOpenBudgetMonth(month: String?) = repository.requestOpenBudgetMonth(month)

    fun deleteTransaction(id: Long) {
        if (repository.preferences.value.isReadOnlySession) return
        viewModelScope.launch(computeDispatcher) {
            repository.deleteTransaction(id)
            _overlays.update { state ->
                state.copy(
                    inspectingId = if (state.inspectingId == id) null else state.inspectingId,
                    expandedId = if (state.expandedId == id) null else state.expandedId,
                    showEditorSheet = false,
                    showSplitSheet = false
                )
            }
        }
    }

    fun splitTransaction(parentId: Long, splits: List<Pair<Cents, Long?>>) {
        if (repository.preferences.value.isReadOnlySession || isSavingTxn) return
        isSavingTxn = true
        viewModelScope.launch(computeDispatcher) {
            try {
                val ok = repository.splitTransaction(parentId, splits)
                if (ok) {
                    closeSplitSheet()
                } else {
                    nextSyncSnackbarId += 1L
                    _syncSnackbarEvent.value = SyncSnackbarEvent(
                        id = nextSyncSnackbarId,
                        message = "Failed to split transaction."
                    )
                }
            } finally { isSavingTxn = false }
        }
    }

    fun getImportBatches(): List<app.overbay.orbit.data.model.ImportBatchRecord> =
        repository.snapshot.value.importBatches

    fun importCsvPreview(
        fileName: String,
        preview: app.overbay.orbit.domain.CsvImportPreview,
        fallbackAccountId: Long?,
        includeRules: Boolean = true
    ) {
        if (_overlays.value.isImportingCsv) return
        _overlays.update { it.copy(isImportingCsv = true, csvImportError = null) }
        viewModelScope.launch(computeDispatcher) {
            val res = repository.importCsvPreview(
                fileName = fileName,
                preview = preview,
                fallbackAccountId = fallbackAccountId,
                includeRules = includeRules
            )
            if (res.isSuccess) {
                closeCsvImportSheet()
            } else {
                _overlays.update {
                    it.copy(
                        isImportingCsv = false,
                        csvImportError = res.exceptionOrNull()?.message ?: "CSV import failed."
                    )
                }
            }
        }
    }

    fun undoImportBatch(batchId: Long) {
        viewModelScope.launch(computeDispatcher) {
            repository.undoImportBatch(batchId)
        }
    }

    private inline fun runBatchAction(crossinline block: suspend (Set<Long>) -> Unit) {
        if (repository.preferences.value.isReadOnlySession) return
        val selected = _overlays.value.selectedIds
        if (selected.isEmpty()) return
        viewModelScope.launch(computeDispatcher) {
            block(selected)
            clearSelection()
        }
    }

    fun batchCategorize(categoryId: Long) = runBatchAction { repository.batchEditCategory(it, categoryId) }

    fun batchMarkTransfer(isTransfer: Boolean) = runBatchAction { repository.batchMarkTransfer(it, isTransfer) }

    fun batchToggleMha() = runBatchAction { selected ->
        val allEligible = uiState.value.transactions.filter { it.id in selected }.all { it.effectiveMhaEligible == true }
        repository.batchSetMhaEligible(selected, !allEligible)
    }

    fun batchMarkIgnored(isIgnored: Boolean) = runBatchAction { repository.batchSetIgnored(it, isIgnored) }

    fun batchDelete() = runBatchAction { repository.batchDeleteTransactions(it) }

    fun openCreateRuleModal(transactionId: Long) {
        _overlays.update { it.copy(showEditorSheet = false, ruleDraftTransactionId = transactionId) }
    }

    fun closeCreateRuleModal() { _overlays.update { it.copy(ruleDraftTransactionId = null) } }

    fun saveRuleFromTransaction(rule: TransactionRule) {
        if (repository.preferences.value.isReadOnlySession) return
        _overlays.update { it.copy(ruleDraftTransactionId = null) }
        viewModelScope.launch(computeDispatcher) { repository.saveRule(rule) }
    }

    fun previewRuleMatchCount(conditions: List<RuleCondition>): Int {
        if (conditions.isEmpty()) return 0
        return RuleMatcherEngine.countMatches(repository.transactions.value, conditions)
    }

    fun previewRuleMatches(conditions: List<RuleCondition>): List<Transaction> =
        RuleMatcherEngine.matchingTransactions(repository.transactions.value, conditions)

    fun markTransactionRecurring(transaction: Transaction) {
        if (repository.preferences.value.isReadOnlySession) return
        viewModelScope.launch(computeDispatcher) {
            repository.createUpcomingFromTransaction(transaction.id)
        }
    }

    fun linkTransactionToLoan(
        loanAccountId: Long,
        transaction: Transaction,
        paymentKind: app.overbay.orbit.data.model.LoanPaymentKind
    ) {
        if (repository.preferences.value.isReadOnlySession) return
        viewModelScope.launch(computeDispatcher) {
            repository.createOrLinkLoanPayment(
                loanAccountId = loanAccountId,
                sourceTransactionId = transaction.id,
                paymentKind = paymentKind,
                paymentDate = transaction.effectiveDate,
                totalPaidCents = kotlin.math.abs(transaction.effectiveAmountCents)
            )
        }
    }

    fun unlinkTransactionFromLoan(loanAccountId: Long, entryId: Long) {
        viewModelScope.launch(computeDispatcher) {
            repository.deleteOrUnlinkLoanPayment(loanAccountId, entryId)
        }
    }
}
