package app.overbay.orbit.ui.dashboard

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.overbay.orbit.data.OrbitRepository
import app.overbay.orbit.data.*
import app.overbay.orbit.data.engine.SyncResult
import app.overbay.orbit.data.model.DashboardWidgetConfig
import app.overbay.orbit.data.model.EditSource
import app.overbay.orbit.data.model.OrbitPreferences
import app.overbay.orbit.data.model.RuleCondition
import app.overbay.orbit.data.model.Transaction
import app.overbay.orbit.data.model.TransactionRule
import app.overbay.orbit.domain.LocalDateUtils
import app.overbay.orbit.domain.ReviewQueueEngine
import app.overbay.orbit.domain.RuleMatcherEngine
import app.overbay.orbit.domain.UpcomingEngine
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlin.math.abs

/**
 * ViewModel orchestrating data transformations and user mutations for the M3E Dashboard.
 * Delegates workspace snapshot transformation to [DashboardDataTransform].
 */
class DashboardViewModel(
    private val repository: OrbitRepository,
    private val computeDispatcher: CoroutineDispatcher = Dispatchers.Default
) : ViewModel() {

    private val currentMonth = LocalDateUtils.currentYearMonth()
    private val _selectedMonth = MutableStateFlow(currentMonth)
    private val _isRefreshing = MutableStateFlow(false)
    private val _isCustomizing = MutableStateFlow(false)
    private val _syncErrorMessage = MutableStateFlow<String?>(null)
    private val _hiddenBiggestIds = MutableStateFlow<Set<Long>>(repository.preferences.value.dashboardHiddenBiggestIds.toSet())
    private val _focusedGoalId = MutableStateFlow<Long?>(repository.preferences.value.dashboardFocusedGoalId)
    private val _retirementAge = MutableStateFlow(repository.preferences.value.dashboardRetirementAge)
    private val _retirementPreset = MutableStateFlow(repository.preferences.value.dashboardRetirementPreset.ifBlank { "balanced" })
    private val _reviewState = MutableStateFlow(CategorizeReviewState())
    private val _recentTxnOverlay = MutableStateFlow(RecentTransactionOverlayState())
    private val reviewPrefsMutex = Mutex()
    private val widgetPrefsMutex = Mutex()

    init {
        viewModelScope.launch(computeDispatcher) {
            repository.preferences.collect { prefs ->
                _hiddenBiggestIds.value = prefs.dashboardHiddenBiggestIds.toSet()
                _focusedGoalId.value = prefs.dashboardFocusedGoalId
                _retirementAge.value = prefs.dashboardRetirementAge
                _retirementPreset.value = prefs.dashboardRetirementPreset.ifBlank { "balanced" }
            }
        }
    }

    private val coreDashboardState = combine(
        combine(
            repository.snapshot,
            _selectedMonth,
            _isRefreshing,
            _isCustomizing,
            _syncErrorMessage
        ) { snapshot, selectedMonth, isRefreshing, isCustomizing, syncError ->
            TransformInput1(snapshot, selectedMonth, isRefreshing, isCustomizing, syncError)
        },
        combine(
            _hiddenBiggestIds,
            _focusedGoalId,
            _retirementAge,
            _retirementPreset
        ) { hiddenBiggestIds, focusedGoalId, retirementAge, retirementPreset ->
            TransformInput2(hiddenBiggestIds, focusedGoalId, retirementAge, retirementPreset)
        }
    ) { input1, input2 ->
        CoreDashboardSnapshot(
            snapshot = input1.snapshot,
            uiState = DashboardDataTransform.buildDashboardUiState(
                snapshot = input1.snapshot,
                selectedMonth = input1.selectedMonth,
                currentMonth = currentMonth,
                isRefreshing = input1.isRefreshing,
                isCustomizing = input1.isCustomizing,
                syncError = input1.syncError,
                hiddenBiggestIds = input2.hiddenBiggestIds,
                focusedGoalId = input2.focusedGoalId,
                retirementAge = input2.retirementAge,
                retirementPreset = input2.retirementPreset
            )
        )
    }.flowOn(computeDispatcher)

    val uiState: StateFlow<DashboardUiState> = combine(
        coreDashboardState,
        _reviewState,
        _recentTxnOverlay
    ) { core, reviewState, recentOverlay ->
        DashboardDataTransform.attachInteractiveOverlays(
            base = core.uiState,
            snapshot = core.snapshot,
            reviewState = reviewState,
            recentOverlay = recentOverlay
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5000),
        initialValue = DashboardUiState.initial()
    )

    // Period Navigation
    fun onPreviousMonth() { _selectedMonth.value = LocalDateUtils.addMonthsToYearMonth(_selectedMonth.value, -1) }

    fun onNextMonth() {
        val next = LocalDateUtils.addMonthsToYearMonth(_selectedMonth.value, 1)
        if (next <= currentMonth) _selectedMonth.value = next
    }

    fun onResetToCurrentMonth() { _selectedMonth.value = currentMonth }

    // Sync & Refresh
    fun refresh() {
        viewModelScope.launch(computeDispatcher) {
            _isRefreshing.value = true
            _syncErrorMessage.value = null
            when (val result = repository.sync(force = true)) {
                is SyncResult.Error -> _syncErrorMessage.value = result.message
                else -> {}
            }
            _isRefreshing.value = false
        }
    }

    fun dismissSyncError() { _syncErrorMessage.value = null }

    // Card Customization Actions
    fun openCustomization() {
        if (_reviewState.value.isOpen) _reviewState.value = CategorizeReviewState(isOpen = false)
        _isCustomizing.value = true
    }
    fun closeCustomization() { _isCustomizing.value = false }

    private fun normalizedWidgets(): MutableList<DashboardWidgetConfig> =
        normalizeDashboardWidgets(repository.preferences.value.dashboardWidgets)

    fun toggleCardVisibility(type: DashboardCardType, isVisible: Boolean? = null) {
        viewModelScope.launch(computeDispatcher) {
            widgetPrefsMutex.withLock {
                val widgets = normalizedWidgets()
                val index = widgets.indexOfFirst { DashboardCardType.fromWidgetId(it.widgetId) == type }
                if (index >= 0) {
                    val current = widgets[index]
                    val newVisibility = isVisible ?: !current.isVisible
                    widgets[index] = current.copy(isVisible = newVisibility)
                }
                val updated = repository.preferences.value.copy(dashboardWidgets = widgets)
                repository.updatePreferences(updated)
            }
        }
    }

    fun setCardWideSpan(type: DashboardCardType, wideSpan: Int) {
        viewModelScope.launch(computeDispatcher) {
            widgetPrefsMutex.withLock {
                val normalizedSpan = if (wideSpan == 2) 2 else 1
                val widgets = normalizedWidgets()
                val index = widgets.indexOfFirst { DashboardCardType.fromWidgetId(it.widgetId) == type }
                if (index >= 0) {
                    widgets[index] = widgets[index].copy(wideSpan = normalizedSpan)
                    val updated = repository.preferences.value.copy(dashboardWidgets = widgets)
                    repository.updatePreferences(updated)
                }
            }
        }
    }

    fun moveCard(fromIndex: Int, toIndex: Int) {
        viewModelScope.launch(computeDispatcher) {
            widgetPrefsMutex.withLock {
                val current = normalizedWidgets()
                val mhaEnabled = repository.preferences.value.mhaTrackerEnabled
                val reordered = moveVisibleDashboardWidget(current, mhaEnabled, fromIndex, toIndex)
                if (reordered != current) {
                    repository.updatePreferences(repository.preferences.value.copy(dashboardWidgets = reordered))
                }
            }
        }
    }

    fun reorderCards(orderedVisibleTypes: List<DashboardCardType>) {
        viewModelScope.launch(computeDispatcher) {
            widgetPrefsMutex.withLock {
                val current = normalizedWidgets()
                val reordered = reorderVisibleDashboardWidgets(current, orderedVisibleTypes)
                if (reordered != current) {
                    repository.updatePreferences(repository.preferences.value.copy(dashboardWidgets = reordered))
                }
            }
        }
    }

    fun resetCardsToDefault() {
        viewModelScope.launch(computeDispatcher) {
            widgetPrefsMutex.withLock {
                val updated = repository.preferences.value.copy(
                    dashboardWidgets = OrbitPreferences.defaultDashboardWidgets()
                )
                repository.updatePreferences(updated)
            }
        }
    }

    // -------------------------------------------------------------------------
    // Card-Specific Actions
    // -------------------------------------------------------------------------

    fun markUpcomingPaid(upcomingItemId: Long, occurrenceDate: String) {
        if (repository.preferences.value.isReadOnlySession) return
        viewModelScope.launch(computeDispatcher) {
            val item = repository.upcomingItems.value.find { it.id == upcomingItemId } ?: return@launch
            val isExpense = item.direction.lowercase() != "income"
            val signedAmount = if (isExpense) -abs(item.amountCents) else abs(item.amountCents)
            val fallbackAcct = item.accountId
                ?: repository.preferences.value.defaultAccountId
                ?: repository.accounts.value.firstOrNull { !it.isArchived }?.id
                ?: return@launch

            val paidTxn = Transaction(
                accountId = fallbackAcct,
                originalDate = occurrenceDate,
                originalMerchant = item.merchant ?: item.name,
                originalAmountCents = signedAmount,
                originalCategoryId = item.categoryId,
                source = "upcoming_reconcile",
                editSource = EditSource.SYSTEM
            )
            repository.saveTransaction(paidTxn)

            val nextDate = UpcomingEngine.advanceInterval(item, occurrenceDate)
            repository.saveUpcoming(item.copy(nextDate = nextDate))
        }
    }

    private fun updatePrefAsync(transform: (OrbitPreferences) -> OrbitPreferences) {
        viewModelScope.launch(computeDispatcher) {
            repository.updatePreferences(transform(repository.preferences.value))
        }
    }

    fun hideBiggestTransaction(transactionId: Long) {
        val updated = _hiddenBiggestIds.value + transactionId
        _hiddenBiggestIds.value = updated
        updatePrefAsync { it.copy(dashboardHiddenBiggestIds = updated.toList()) }
    }

    fun resetHiddenBiggestTransactions() {
        _hiddenBiggestIds.value = emptySet()
        updatePrefAsync { it.copy(dashboardHiddenBiggestIds = emptyList()) }
    }

    fun setGoalFocus(goalId: Long) {
        _focusedGoalId.value = goalId
        updatePrefAsync { it.copy(dashboardFocusedGoalId = goalId) }
    }

    fun setRetirementAge(age: Int) {
        val coerced = age.coerceIn(50, 80)
        _retirementAge.value = coerced
        updatePrefAsync { it.copy(dashboardRetirementAge = coerced) }
    }

    fun setRetirementPreset(preset: String) {
        _retirementPreset.value = preset
        updatePrefAsync { it.copy(dashboardRetirementPreset = preset) }
    }

    fun openCategorizeReview() { _isCustomizing.value = false; loadReviewQueue(funMode = false) }

    fun closeCategorizeReview() { _reviewState.value = CategorizeReviewState(isOpen = false) }

    private fun loadReviewQueue(
        funMode: Boolean,
        handledOverride: Set<Long>? = null
    ) {
        val snap = repository.snapshot.value
        val excluded = handledOverride ?: snap.preferences.handledReviewTransactionIds.toSet()
        val items = ReviewQueueEngine.buildReviewQueue(
            transactions = snap.transactions,
            categories = snap.categories,
            accounts = snap.accounts,
            excludedIds = excluded,
            funMode = funMode,
            limit = 10
        )
        _reviewState.value = CategorizeReviewState(
            isOpen = true,
            funMode = funMode,
            items = items,
            currentIndex = 0,
            batchReviewed = 0,
            allDone = items.isEmpty(),
            isCategoryPickerOpen = false,
            pendingConfirmCategoryId = null,
            ruleDraftTransaction = null
        )
    }

    private suspend fun recordHandledReviewId(transactionId: Long): Set<Long> = reviewPrefsMutex.withLock {
        val currentPrefs = repository.preferences.value
        val existing = currentPrefs.handledReviewTransactionIds
        val updatedIds = if (transactionId in existing) existing else existing + transactionId
        if (updatedIds != existing) {
            repository.updatePreferences(currentPrefs.copy(handledReviewTransactionIds = updatedIds))
        }
        updatedIds.toSet()
    }

    fun approveReviewTransaction() {
        val state = _reviewState.value
        val current = state.currentTxn ?: return
        viewModelScope.launch(computeDispatcher) {
            recordHandledReviewId(current.id)
        }
        _reviewState.value = state.copy(
            currentIndex = state.currentIndex + 1,
            batchReviewed = state.batchReviewed + 1,
            isCategoryPickerOpen = false,
            pendingConfirmCategoryId = null,
            ruleDraftTransaction = null
        )
    }

    fun rejectReviewTransaction() {
        val state = _reviewState.value
        if (state.currentTxn == null) return
        _reviewState.value = state.copy(
            isCategoryPickerOpen = true,
            pendingConfirmCategoryId = null
        )
    }

    fun closeReviewCategoryPicker() {
        val state = _reviewState.value
        _reviewState.value = state.copy(
            isCategoryPickerOpen = false,
            pendingConfirmCategoryId = null
        )
    }

    fun requestConfirmReviewCategory(categoryId: Long) {
        val state = _reviewState.value
        if (state.currentTxn == null) return
        _reviewState.value = state.copy(pendingConfirmCategoryId = categoryId)
    }

    fun cancelConfirmReviewCategory() {
        _reviewState.value = _reviewState.value.copy(pendingConfirmCategoryId = null)
    }

    fun confirmReviewCategory() {
        val state = _reviewState.value
        val current = state.currentTxn ?: return
        val categoryId = state.pendingConfirmCategoryId ?: return
        applyCategoryAndAdvance(current.id, categoryId)
    }

    private fun applyCategoryAndAdvance(transactionId: Long, categoryId: Long) {
        if (repository.preferences.value.isReadOnlySession) return
        val state = _reviewState.value
        val category = repository.categories.value.find { it.id == categoryId }
        val updatedItems = state.items.map { item ->
            if (item.id == transactionId) {
                item.copy(
                    categoryId = categoryId,
                    categoryName = category?.name ?: item.categoryName,
                    categoryColor = category?.color ?: item.categoryColor,
                    categoryIcon = category?.icon ?: item.categoryIcon
                )
            } else {
                item
            }
        }
        val shouldAdvance = state.currentTxn?.id == transactionId
        _reviewState.value = state.copy(
            items = updatedItems,
            currentIndex = if (shouldAdvance) state.currentIndex + 1 else state.currentIndex,
            batchReviewed = if (shouldAdvance) state.batchReviewed + 1 else state.batchReviewed,
            isCategoryPickerOpen = false,
            pendingConfirmCategoryId = null
        )
        viewModelScope.launch(computeDispatcher) {
            repository.editTransaction(id = transactionId, categoryId = categoryId)
            recordHandledReviewId(transactionId)
        }
    }

    fun skipReviewTransaction() {
        approveReviewTransaction()
    }

    fun goBackReviewTransaction() {
        val state = _reviewState.value
        if (state.currentIndex <= 0) return
        _reviewState.value = state.copy(
            currentIndex = (state.currentIndex - 1).coerceAtLeast(0),
            batchReviewed = (state.batchReviewed - 1).coerceAtLeast(0),
            isCategoryPickerOpen = false,
            pendingConfirmCategoryId = null
        )
    }

    fun loadMoreReviewTransactions() {
        loadReviewQueue(funMode = _reviewState.value.funMode)
    }

    fun startFunReviewMode() {
        loadReviewQueue(funMode = true)
    }

    fun openReviewRuleCreator() {
        val current = _reviewState.value.currentTxn ?: return
        _reviewState.value = _reviewState.value.copy(ruleDraftTransaction = current, editingTransactionId = null)
    }

    fun closeReviewRuleCreator() { _reviewState.value = _reviewState.value.copy(ruleDraftTransaction = null) }

    fun openReviewTransactionEditor() {
        val current = _reviewState.value.currentTxn ?: return
        _reviewState.value = _reviewState.value.copy(editingTransactionId = current.id, pendingDeleteTransactionId = null, ruleDraftTransaction = null)
    }
    fun closeReviewTransactionEditor() { _reviewState.value = _reviewState.value.copy(editingTransactionId = null, pendingDeleteTransactionId = null) }
    fun requestDeleteReviewTransaction(id: Long) { _reviewState.value = _reviewState.value.copy(pendingDeleteTransactionId = id) }
    fun cancelDeleteReviewTransaction() { _reviewState.value = _reviewState.value.copy(pendingDeleteTransactionId = null) }

    fun saveReviewTransactionEdit(edit: DashboardAction.SaveReviewTransactionEdit) {
        val snap = repository.snapshot.value
        val existing = snap.transactions.find { it.id == edit.id } ?: return
        val updated = DashboardReviewEditHelper.applyUserEdit(existing, edit)
        _reviewState.value = DashboardReviewEditHelper.withUpdatedTransaction(_reviewState.value, updated, snap.categories, snap.accounts)
        viewModelScope.launch(computeDispatcher) { repository.saveTransaction(updated) }
    }

    fun resetReviewTransactionToOriginal(id: Long) {
        _reviewState.value = _reviewState.value.copy(editingTransactionId = null)
        viewModelScope.launch(computeDispatcher) {
            repository.resetTransaction(id)
            val snap = repository.snapshot.value
            val refreshed = snap.transactions.find { it.id == id } ?: return@launch
            _reviewState.value = DashboardReviewEditHelper.withUpdatedTransaction(_reviewState.value, refreshed, snap.categories, snap.accounts)
        }
    }

    fun deleteReviewTransaction(id: Long) {
        _reviewState.value = DashboardReviewEditHelper.withDeletedTransaction(_reviewState.value, id)
        viewModelScope.launch(computeDispatcher) { repository.deleteTransaction(id) }
    }

    fun saveReviewRule(rule: TransactionRule) {
        val state = _reviewState.value
        val current = state.currentTxn
        _reviewState.value = state.copy(
            currentIndex = if (current != null) state.currentIndex + 1 else state.currentIndex,
            batchReviewed = if (current != null) state.batchReviewed + 1 else state.batchReviewed,
            ruleDraftTransaction = null,
            isCategoryPickerOpen = false,
            pendingConfirmCategoryId = null
        )
        viewModelScope.launch(computeDispatcher) {
            repository.saveRule(rule)
            if (current != null) {
                recordHandledReviewId(current.id)
            }
        }
    }

    fun previewRuleMatchCount(conditions: List<RuleCondition>): Int {
        if (conditions.isEmpty()) return 0
        return RuleMatcherEngine.countMatches(repository.transactions.value, conditions)
    }

    fun onAction(action: DashboardAction) {
        when (action) {
            DashboardAction.Refresh -> refresh()
            DashboardAction.PreviousMonth -> onPreviousMonth()
            DashboardAction.NextMonth -> onNextMonth()
            DashboardAction.OpenCustomizeSheet -> openCustomization()
            DashboardAction.CloseCustomizeSheet -> closeCustomization()
            is DashboardAction.ToggleCardVisibility -> toggleCardVisibility(action.cardType)
            is DashboardAction.SetCardWideSpan -> setCardWideSpan(action.cardType, action.wideSpan)
            is DashboardAction.MoveCard -> moveCard(action.fromIndex, action.toIndex)
            is DashboardAction.ReorderCards -> reorderCards(action.orderedTypes)
            DashboardAction.ResetCardsToDefault -> resetCardsToDefault()
            DashboardAction.DismissEmptyWorkspaceCard -> viewModelScope.launch(computeDispatcher) {
                repository.updatePreferences(repository.preferences.value.copy(dismissedEmptyWorkspaceCard = true))
            }
            is DashboardAction.MarkBillPaid -> markUpcomingPaid(action.upcomingItemId, action.dueDateIso)
            is DashboardAction.HideBiggestTransaction -> hideBiggestTransaction(action.transactionId)
            DashboardAction.ResetHiddenBiggestTransactions -> resetHiddenBiggestTransactions()
            is DashboardAction.SetGoalFocus -> setGoalFocus(action.goalId)
            is DashboardAction.SetRetirementAge -> setRetirementAge(action.age)
            is DashboardAction.SetRetirementPreset -> setRetirementPreset(action.presetKey)
            DashboardAction.OpenCategorizeReview -> openCategorizeReview()
            DashboardAction.CloseCategorizeReview -> closeCategorizeReview()
            DashboardAction.ApproveReviewTransaction -> approveReviewTransaction()
            DashboardAction.RejectReviewTransaction -> rejectReviewTransaction()
            DashboardAction.CloseReviewCategoryPicker -> closeReviewCategoryPicker()
            is DashboardAction.RequestConfirmReviewCategory -> requestConfirmReviewCategory(action.categoryId)
            DashboardAction.CancelConfirmReviewCategory -> cancelConfirmReviewCategory()
            DashboardAction.ConfirmReviewCategory -> confirmReviewCategory()
            DashboardAction.SkipReviewTransaction -> skipReviewTransaction()
            DashboardAction.GoBackReviewTransaction -> goBackReviewTransaction()
            DashboardAction.LoadMoreReviewTransactions -> loadMoreReviewTransactions()
            DashboardAction.StartFunReviewMode -> startFunReviewMode()
            DashboardAction.OpenReviewRuleCreator -> openReviewRuleCreator()
            DashboardAction.CloseReviewRuleCreator -> closeReviewRuleCreator()
            is DashboardAction.SaveReviewRule -> saveReviewRule(action.rule)
            DashboardAction.OpenReviewTransactionEditor -> openReviewTransactionEditor()
            DashboardAction.CloseReviewTransactionEditor -> closeReviewTransactionEditor()
            is DashboardAction.SaveReviewTransactionEdit -> saveReviewTransactionEdit(action)
            is DashboardAction.ResetReviewTransactionToOriginal -> resetReviewTransactionToOriginal(action.id)
            is DashboardAction.RequestDeleteReviewTransaction -> requestDeleteReviewTransaction(action.id)
            DashboardAction.CancelDeleteReviewTransaction -> cancelDeleteReviewTransaction()
            is DashboardAction.DeleteReviewTransaction -> deleteReviewTransaction(action.id)
            is DashboardAction.ToggleExpandRecentTransaction -> _recentTxnOverlay.value = _recentTxnOverlay.value.copy(expandedTransactionId = if (_recentTxnOverlay.value.expandedTransactionId == action.transactionId) null else action.transactionId)
            is DashboardAction.OpenRecentCategoryPicker -> _recentTxnOverlay.value = _recentTxnOverlay.value.copy(categoryPickerTransactionId = action.transactionId)
            DashboardAction.CloseRecentCategoryPicker -> _recentTxnOverlay.value = _recentTxnOverlay.value.copy(categoryPickerTransactionId = null)
            is DashboardAction.SetRecentTransactionCategory -> setRecentTransactionCategory(action.transactionId, action.categoryId)
            is DashboardAction.OpenRecentRuleCreator -> _recentTxnOverlay.value = _recentTxnOverlay.value.copy(ruleDraftTransactionId = action.transactionId)
            DashboardAction.CloseRecentRuleCreator -> _recentTxnOverlay.value = _recentTxnOverlay.value.copy(ruleDraftTransactionId = null)
            is DashboardAction.SaveRecentRule -> saveRecentRule(action.rule)
            is DashboardAction.ToggleTransactionTransfer -> viewModelScope.launch(computeDispatcher) { repository.batchMarkTransfer(setOf(action.transactionId), action.isTransfer) }
            is DashboardAction.ToggleTransactionIgnored -> {
                if (action.isIgnored && _recentTxnOverlay.value.expandedTransactionId == action.transactionId) _recentTxnOverlay.value = _recentTxnOverlay.value.copy(expandedTransactionId = null)
                viewModelScope.launch(computeDispatcher) { repository.setTransactionIgnored(action.transactionId, action.isIgnored) }
            }
            is DashboardAction.ToggleTransactionMha -> viewModelScope.launch(computeDispatcher) { repository.batchSetMhaEligible(setOf(action.transactionId), action.isEligible) }
            is DashboardAction.RequestRecentTransactionConfirm -> _recentTxnOverlay.value = _recentTxnOverlay.value.copy(pendingConfirm = RecentTransactionPendingConfirm(action.transactionId, action.merchant, action.kind))
            DashboardAction.DismissRecentTransactionConfirm -> _recentTxnOverlay.value = _recentTxnOverlay.value.copy(pendingConfirm = null)
            DashboardAction.ConfirmRecentTransactionAction -> confirmRecentTransactionAction()
            DashboardAction.DismissRecentTransactionError -> _recentTxnOverlay.value = _recentTxnOverlay.value.copy(actionErrorMessage = null)
            is DashboardAction.ReportMerchantLogoStatus -> viewModelScope.launch(computeDispatcher) {
                repository.reportMerchantLogoStatus(action.merchantKey, action.status)
            }
        }
    }

    private fun setRecentTransactionCategory(transactionId: Long, categoryId: Long?) {
        _recentTxnOverlay.value = _recentTxnOverlay.value.copy(categoryPickerTransactionId = null)
        viewModelScope.launch(computeDispatcher) {
            val txn = repository.transactions.value.find { it.id == transactionId } ?: return@launch
            if (categoryId == txn.effectiveCategoryId &&
                (txn.editedCategoryIdSource == null || txn.editedCategoryIdSource == "user")
            ) return@launch
            repository.saveTransaction(
                txn.copy(
                    editedCategoryId = categoryId,
                    editedCategoryIdSource = "user",
                    editSource = EditSource.USER
                )
            )
        }
    }

    private fun saveRecentRule(rule: TransactionRule) {
        _recentTxnOverlay.value = _recentTxnOverlay.value.copy(ruleDraftTransactionId = null)
        viewModelScope.launch(computeDispatcher) {
            repository.saveRule(rule)
        }
    }

    private fun confirmRecentTransactionAction() {
        val pending = _recentTxnOverlay.value.pendingConfirm ?: return
        _recentTxnOverlay.value = _recentTxnOverlay.value.copy(
            pendingConfirm = null,
            actionErrorMessage = null,
            expandedTransactionId = if (pending.kind == RecentTransactionConfirmKind.DELETE &&
                _recentTxnOverlay.value.expandedTransactionId == pending.transactionId
            ) null else _recentTxnOverlay.value.expandedTransactionId
        )
        viewModelScope.launch(computeDispatcher) {
            when (pending.kind) {
                RecentTransactionConfirmKind.DELETE -> repository.deleteTransaction(pending.transactionId)
                RecentTransactionConfirmKind.RESET_EDITS -> repository.resetTransaction(pending.transactionId)
                RecentTransactionConfirmKind.MARK_RECURRING -> {
                    repository.createUpcomingFromTransaction(pending.transactionId).onFailure { err ->
                        _recentTxnOverlay.value = _recentTxnOverlay.value.copy(
                            actionErrorMessage = err.message ?: "Failed to create recurring item."
                        )
                    }
                }
            }
        }
    }

    private data class TransformInput1(val snapshot: app.overbay.orbit.data.model.OrbitWorkspaceSnapshot, val selectedMonth: String, val isRefreshing: Boolean, val isCustomizing: Boolean, val syncError: String?)
    private data class TransformInput2(val hiddenBiggestIds: Set<Long>, val focusedGoalId: Long?, val retirementAge: Int, val retirementPreset: String)
    private data class CoreDashboardSnapshot(val snapshot: app.overbay.orbit.data.model.OrbitWorkspaceSnapshot, val uiState: DashboardUiState)
}
