package app.overbay.orbit.ui.upcoming

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.overbay.orbit.data.*
import app.overbay.orbit.data.model.Account
import app.overbay.orbit.data.model.AmountStrategy
import app.overbay.orbit.data.model.Category
import app.overbay.orbit.data.model.EditSource
import app.overbay.orbit.data.model.OccurrenceStatus
import app.overbay.orbit.data.model.ProjectedOccurrence
import app.overbay.orbit.data.model.RecurringCandidate
import app.overbay.orbit.data.model.Transaction
import app.overbay.orbit.data.model.UpcomingItem
import app.overbay.orbit.data.model.UpcomingKind
import app.overbay.orbit.data.model.UpcomingStatus
import app.overbay.orbit.domain.CardCycleStatus
import app.overbay.orbit.domain.CreditCardCycleEngine
import app.overbay.orbit.domain.LocalDateUtils
import app.overbay.orbit.domain.ProjectedAmountResult
import app.overbay.orbit.domain.RecurringEstimatePreview
import app.overbay.orbit.domain.UpcomingCashFlowSummary
import app.overbay.orbit.domain.UpcomingEngine
import app.overbay.orbit.domain.UpcomingItemScheduleStatus
import app.overbay.orbit.domain.UpcomingReconciliationEngine
import app.overbay.orbit.domain.UpcomingScheduleHelper
import app.overbay.orbit.domain.UpcomingSuggestionEngine
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.datetime.LocalDate
import kotlin.math.abs

class UpcomingViewModel(
    private val repository: OrbitRepository,
    private val computeDispatcher: CoroutineDispatcher = Dispatchers.Default,
    todayFlow: Flow<LocalDate>? = null
) : ViewModel() {

    private val _filterOption = MutableStateFlow(UpcomingFilter.ALL)
    private val _showFilterMenu = MutableStateFlow(false)
    private val _selectedDateFilter = MutableStateFlow<String?>(null)
    private val _inspectingItemId = MutableStateFlow<Long?>(null)
    private val _editingItem = MutableStateFlow<UpcomingItem?>(null)
    private val _showEditorSheet = MutableStateFlow(false)
    private val _reconcilingItem = MutableStateFlow<UpcomingItem?>(null)
    private val _showReconcileDialog = MutableStateFlow(false)
    private val _dismissedKeys = MutableStateFlow<Set<String>>(emptySet())
    private val _suppressedAutoMatchKeys = MutableStateFlow<Set<Pair<Long, String>>>(emptySet())
    private val _cashFlowPeriod = MutableStateFlow(UpcomingCashFlowPeriod.REST_OF_MONTH)
    private val _showHistoryModal = MutableStateFlow(false)
    private val _historyItem = MutableStateFlow<UpcomingItem?>(null)
    private val _showAddFromTxModal = MutableStateFlow(false)
    private val _showSuggestionsSheet = MutableStateFlow(false)
    private val _isSuggestionsBannerDismissed = MutableStateFlow(false)
    private val _snackbarEvent = MutableStateFlow<UpcomingSnackbarEvent?>(null)
    private val _lastAcceptedItemIds = MutableStateFlow<List<Long>>(emptyList())
    private val _inFlightAcceptKeys = MutableStateFlow<Set<String>>(emptySet())
    private val _itemStableKeys = MutableStateFlow<Map<Long, Long>>(emptyMap())
    private var nextSnackbarEventId = 0L
    private var cachedProjTxns: List<Transaction>? = null
    private var cachedProjToday: String? = null
    private val projectedAmountCache = mutableMapOf<UpcomingItem, ProjectedAmountResult>()

    private val resolvedTodayFlow = todayFlow ?: flow {
        while (true) {
            emit(LocalDateUtils.todayLocalDate())
            delay(60_000)
        }
    }.flowOn(Dispatchers.Default).distinctUntilChanged()

    private val rawDetectedCandidatesFlow = combine(
        repository.transactions,
        repository.categories,
        resolvedTodayFlow
    ) { transactions, categories, today ->
        val todayIso = LocalDateUtils.formatIsoDate(today)
        val categoryMap = categories.associateBy { it.id }
        UpcomingEngine.detectRecurringCandidates(
            transactions = transactions,
            existingMerchants = emptySet(),
            todayDate = todayIso,
            categoryMap = categoryMap,
            maxCandidates = null
        )
    }.distinctUntilChanged().flowOn(computeDispatcher)

    private val recentTxnsFlow = repository.transactions.map { txns ->
        txns.filter { !it.effectiveIsIgnored && !it.effectiveIsTransfer }
            .sortedByDescending { it.effectiveDate }
            .take(60)
    }.distinctUntilChanged().flowOn(computeDispatcher)

    private val derivedTxDataFlow = combine(
        rawDetectedCandidatesFlow,
        recentTxnsFlow
    ) { rawDetected, recentTxns -> rawDetected to recentTxns }

    private val householdMembersFlow = repository.snapshot.map { it.householdMembers }.distinctUntilChanged()

    private val cardCycleBundleFlow = combine(
        repository.accounts,
        repository.transactions,
        resolvedTodayFlow,
        householdMembersFlow
    ) { accounts, transactions, today, members ->
        val statuses = CreditCardCycleEngine.summarize(accounts, transactions, today, members).second
        val payments = statuses
            .filter { it.daysUntilDue != null && it.daysUntilDue in 0..35 }
            .sortedBy { it.daysUntilDue }
        val annualFees = statuses
            .filter { it.annualFeeCents > 0L }
            .sortedWith(compareBy<CardCycleStatus> { it.daysUntilAnnualFee ?: Int.MAX_VALUE }.thenBy { it.cardTitle })
        payments to annualFees
    }.distinctUntilChanged().flowOn(computeDispatcher)

    private val persistedOccurrencesFlow = repository.snapshot.map { it.upcomingOccurrences }.distinctUntilChanged()
    private val dataFlow = combine(
        repository.upcomingItems, repository.transactions, repository.categories, repository.accounts, persistedOccurrencesFlow
    ) { items, txns, cats, accts, persisted -> UpcomingDataBundle(items, txns, cats, accts, persisted) }
    private val userOverridesFlow = combine(_dismissedKeys, _suppressedAutoMatchKeys) { d, s -> d to s }

    private val computedCoreFlow = combine(
        dataFlow, userOverridesFlow, derivedTxDataFlow, cardCycleBundleFlow, resolvedTodayFlow
    ) { data, overrides, derivedTx, cardCycleBundle, today ->
        val (localDismissed, suppressedAutoMatchKeys) = overrides
        val (rawDetected, recentTxns) = derivedTx
        val (cardPayments, cardAnnualFees) = cardCycleBundle
        val todayIso = LocalDateUtils.formatIsoDate(today)
        val categoryMap = data.categories.associateBy { it.id }
        val accountMap = data.accounts.associateBy { it.id }

        if (cachedProjTxns !== data.transactions || cachedProjToday != todayIso) {
            projectedAmountCache.clear()
            cachedProjTxns = data.transactions
            cachedProjToday = todayIso
        }
        val projectedAmounts = data.items.associate { item ->
            item.id to projectedAmountCache.getOrPut(item) { UpcomingScheduleHelper.computeProjectedAmount(item, data.transactions, todayIso) }
        }
        val recon = UpcomingReconciliationEngine.reconcileAndResolve(
            items = data.items, transactions = data.transactions, todayDate = todayIso,
            persistedOccurrences = data.persistedOccurrences, projectedAmounts = projectedAmounts,
            suppressedResetKeys = suppressedAutoMatchKeys
        )
        val blockedKeys = data.items.flatMap { item ->
            val label = item.merchant?.takeIf { it.isNotBlank() } ?: item.name
            listOfNotNull(
                label.lowercase().trim().takeIf { it.isNotEmpty() },
                UpcomingSuggestionEngine.canonicalMerchantKey(label).takeIf { it.isNotEmpty() },
                UpcomingSuggestionEngine.canonicalSuggestionKey(label, item.direction).takeIf { it.isNotBlank() }
            )
        }.toSet() + repository.preferences.value.dismissedRecurringKeys + localDismissed
        val detected = rawDetected.filterNot { UpcomingSuggestionEngine.matchesExistingOrDismissed(it.merchant, it.direction, blockedKeys) }
        val snapshotSuggestions = repository.snapshot.value.upcomingSuggestions.filterNot {
            it.confidenceScore < UpcomingSuggestionEngine.MIN_CONFIDENCE ||
                UpcomingSuggestionEngine.matchesExistingOrDismissed(it.merchant, it.direction, blockedKeys)
        }
        val mergedSuggestions = (detected + snapshotSuggestions)
            .distinctBy { UpcomingSuggestionEngine.canonicalSuggestionKey(it.merchant, it.direction) }
            .sortedWith(compareByDescending<RecurringCandidate> { it.confidenceScore }.thenByDescending { it.transactionCount }.thenBy { it.nextProjectedDate })
        val cashFlow = UpcomingScheduleHelper.calculateCashFlow(
            items = data.items, transactions = data.transactions, todayDate = todayIso, categoryMap = categoryMap,
            precomputedAmounts = projectedAmounts, cardAnnualFees = cardAnnualFees,
            matchedDatesByItemId = recon.scheduleStatuses.mapValues { it.value.matchedDates }
        )
        UpcomingComputedCore(
            data, categoryMap, accountMap, recon.occurrences, recon.scheduleStatuses, mergedSuggestions,
            projectedAmounts, cashFlow, recentTxns, cardPayments, cardAnnualFees
        )
    }.flowOn(computeDispatcher)

    private val controlFlow = combine(_filterOption, _selectedDateFilter, _editingItem, _showEditorSheet, _reconcilingItem) { f, d, e, s, r ->
        UpcomingControlBundle(f, d, e, s, r)
    }
    private val suggestionsUiFlow = combine(_showSuggestionsSheet, _isSuggestionsBannerDismissed, _snackbarEvent, _lastAcceptedItemIds, _itemStableKeys) { s, b, e, l, k ->
        UpcomingSuggestionsUiBundle(s, b, e, l, k)
    }

    val uiState: StateFlow<UpcomingUiState> = combine(
        computedCoreFlow,
        controlFlow,
        _inspectingItemId,
        _showReconcileDialog,
        _cashFlowPeriod,
        _showHistoryModal,
        _historyItem,
        _showAddFromTxModal,
        suggestionsUiFlow
    ) { args ->
        val core = args[0] as UpcomingComputedCore
        val control = args[1] as UpcomingControlBundle
        val inspectingId = args[2] as Long?
        val showReconcile = args[3] as Boolean
        val cfPeriod = args[4] as UpcomingCashFlowPeriod
        val showHistory = args[5] as Boolean
        val histItem = args[6] as UpcomingItem?
        val showAddFromTx = args[7] as Boolean
        val suggestionsUi = args[8] as UpcomingSuggestionsUiBundle

        val data = core.data

        val filtered = data.items.filter { item ->
            val cat = core.categoryMap[item.categoryId]
            val text = "${item.name} ${item.merchant ?: ""} ${item.notes ?: ""} ${cat?.name ?: ""}".lowercase()
            val isInc = item.direction.lowercase() == "income" || item.kind == UpcomingKind.INCOME
            val isGiving = !isInc && (item.kind == UpcomingKind.GIVING || UpcomingScheduleHelper.GIVING_HINTS.any { text.contains(it) })
            val isSub = !isInc && !isGiving && item.kind == UpcomingKind.SUBSCRIPTION
            val isBill = !isInc && !isGiving && !isSub

            val matchesFilter = when (control.filter) {
                UpcomingFilter.ALL -> true
                UpcomingFilter.INCOME -> isInc
                UpcomingFilter.GIVING -> isGiving
                UpcomingFilter.SUBSCRIPTIONS -> isSub
                UpcomingFilter.BILLS -> isBill
                UpcomingFilter.SUGGESTIONS -> true
                UpcomingFilter.ANNUAL_FEES -> false
            }
            if (!matchesFilter) return@filter false
            if (control.date != null) {
                val status = core.scheduleStatuses[item.id]
                val effectiveDate = status?.effectiveNextDate ?: item.nextDate
                val matchedDates = status?.matchedDates.orEmpty()
                val matchesDate = control.date !in matchedDates && (
                    effectiveDate == control.date ||
                        UpcomingEngine.generateDates(item, control.date, control.date).contains(control.date)
                    )
                if (!matchesDate) return@filter false
            }
            true
        }.sortedBy { core.scheduleStatuses[it.id]?.effectiveNextDate ?: it.nextDate }

        val matchingHistory = if (histItem != null) {
            UpcomingScheduleHelper.findMatchingTransactions(histItem, data.transactions)
        } else {
            emptyList()
        }

        val filteredAnnualFees = if (control.date != null) {
            core.cardAnnualFees.filter { fee ->
                fee.nextAnnualFeeDate?.let { LocalDateUtils.formatIsoDate(it) } == control.date
            }
        } else {
            core.cardAnnualFees
        }

        val isRom = cfPeriod == UpcomingCashFlowPeriod.REST_OF_MONTH
        val periodIncome = if (isRom) core.cashFlow.restOfMonthIncomeCents else core.cashFlow.next30DaysIncomeCents
        val periodExpense = if (isRom) core.cashFlow.restOfMonthExpenseCents else core.cashFlow.next30DaysExpenseCents
        val periodGiving = if (isRom) core.cashFlow.restOfMonthGivingCents else core.cashFlow.next30DaysGivingCents
        val periodBills = if (isRom) core.cashFlow.restOfMonthBillsCents else core.cashFlow.next30DaysBillsCents
        val periodSubs = if (isRom) core.cashFlow.restOfMonthSubscriptionsCents else core.cashFlow.next30DaysSubscriptionsCents
        val periodAnnualFees = if (isRom) core.cashFlow.restOfMonthAnnualFeesCents else core.cashFlow.next30DaysAnnualFeesCents
        val periodNet = if (isRom) core.cashFlow.restOfMonthNetCents else core.cashFlow.next30DaysNetCents

        UpcomingUiState(
            cardPayments = core.cardPayments,
            cardAnnualFees = filteredAnnualFees,
            allCardAnnualFees = core.cardAnnualFees,
            items = filtered,
            occurrences = core.effectiveOccurrences,
            scheduleStatuses = core.scheduleStatuses,
            candidates = core.mergedSuggestions,
            categories = data.categories,
            accounts = data.accounts,
            categoryMap = core.categoryMap,
            accountMap = core.accountMap,
            selectedFilter = control.filter,
            selectedDateFilter = control.date,
            upcomingIncomeCents = periodIncome,
            upcomingGivingCents = periodGiving,
            upcomingBillsCents = periodBills,
            upcomingSubscriptionsCents = periodSubs,
            upcomingAnnualFeesCents = periodAnnualFees,
            totalUpcomingExpenseCents = periodExpense,
            totalUpcomingIncomeCents = periodIncome,
            netCashflowProjectionCents = periodNet,
            cashFlowSummary = core.cashFlow,
            cashFlowPeriod = cfPeriod,
            projectedAmounts = core.projectedAmounts,
            inspectingItemId = inspectingId,
            editingItem = control.editing,
            showEditorSheet = control.showSheet,
            reconcilingItem = control.reconciling,
            reconcilingMatchedTransaction = control.reconciling?.let { item ->
                core.scheduleStatuses[item.id]?.latestMatchedOccurrence?.matchedTransactionId?.let { id ->
                    data.transactions.find { it.id == id }
                }
            },
            showReconcileDialog = showReconcile,
            historyItem = histItem,
            showHistoryModal = showHistory,
            matchingHistory = matchingHistory,
            showAddFromTxModal = showAddFromTx,
            recentTransactions = core.recentTxns,
            candidatesByKind = core.mergedSuggestions.groupBy { it.kind },
            highConfidenceCandidateCount = core.mergedSuggestions.count { it.confidenceScore >= 75 && !it.isSingleHitDiscovery },
            showSuggestionsSheet = suggestionsUi.showSuggestionsSheet,
            isSuggestionsBannerDismissed = suggestionsUi.isSuggestionsBannerDismissed,
            snackbarEvent = suggestionsUi.snackbarEvent,
            lastAcceptedItemIds = suggestionsUi.lastAcceptedItemIds,
            itemStableKeys = suggestionsUi.itemStableKeys,
            isLoading = false
        )
    }.combine(_showFilterMenu) { state, showMenu -> state.copy(showFilterMenu = showMenu) }
        .flowOn(computeDispatcher).stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5000),
        initialValue = UpcomingUiState(isLoading = true)
    )

    fun setFilter(filter: UpcomingFilter) { _filterOption.value = filter }
    fun setShowFilterMenu(show: Boolean) { _showFilterMenu.value = show }
    fun setFilterOption(option: UpcomingFilterOption) { _filterOption.value = option }
    fun setSelectedDateFilter(date: String?) { _selectedDateFilter.value = if (_selectedDateFilter.value == date) null else date }
    fun setCashFlowPeriod(period: UpcomingCashFlowPeriod) { _cashFlowPeriod.value = period }

    fun selectUpcomingForInspect(id: Long?) {
        if (id != null && _inspectingItemId.value == id && !_showEditorSheet.value) {
            _inspectingItemId.value = null
        } else {
            _inspectingItemId.value = id; _showEditorSheet.value = false; _editingItem.value = null
        }
    }

    fun dismissInspectorPane() { _inspectingItemId.value = null; _showEditorSheet.value = false; _editingItem.value = null }

    fun openAddUpcoming(kind: UpcomingKind = UpcomingKind.BILL) {
        val isIncome = kind == UpcomingKind.INCOME
        _editingItem.value = UpcomingItem(
            id = 0L, name = "", amountCents = 0L, kind = kind,
            direction = if (isIncome) "income" else "expense",
            nextDate = LocalDateUtils.todayIsoDate(), status = UpcomingStatus.ACTIVE,
            amountStrategy = AmountStrategy.HISTORY_AVERAGE,
            amountLookbackMonths = UpcomingScheduleHelper.DEFAULT_LOOKBACK_MONTHS
        )
        _showEditorSheet.value = true
    }

    fun openEditUpcoming(item: UpcomingItem) { _inspectingItemId.value = item.id; _editingItem.value = item; _showEditorSheet.value = true }
    fun closeEditorSheet() { _showEditorSheet.value = false; _editingItem.value = null }

    fun saveUpcoming(item: UpcomingItem) {
        closeEditorSheet()
        viewModelScope.launch(computeDispatcher) {
            repository.saveUpcoming(
                item = item,
                onLocalCommitted = if (item.id == 0L) ::assignStableKey else null,
                onRemoteIdRemapped = ::recordStableIdRemap
            )
        }
    }

    fun deleteUpcoming(id: Long) {
        viewModelScope.launch(computeDispatcher) {
            repository.deleteUpcoming(id)
            if (_inspectingItemId.value == id) _inspectingItemId.value = null
            closeEditorSheet()
        }
    }

    fun openReconcileDialog(item: UpcomingItem) { _reconcilingItem.value = item; _showReconcileDialog.value = true }
    fun closeReconcileDialog() { _showReconcileDialog.value = false; _reconcilingItem.value = null }
    fun reconcileItemPaid(upcomingItemId: Long, occurrenceDate: String) = reconcileOccurrencePaid(upcomingItemId, occurrenceDate, null)

    fun reconcileOccurrencePaid(
        upcomingItemId: Long,
        occurrenceDate: String,
        matchedTxnId: Long? = null
    ) {
        viewModelScope.launch(computeDispatcher) {
            val item = repository.upcomingItems.value.find { it.id == upcomingItemId } ?: return@launch
            val nextDate = UpcomingScheduleHelper.advanceRecurrence(item, occurrenceDate)
            _suppressedAutoMatchKeys.value = _suppressedAutoMatchKeys.value - (upcomingItemId to occurrenceDate)
            val occ = uiState.value.occurrences.find { it.upcomingItemId == upcomingItemId && it.expectedDate == occurrenceDate }
            val resolvedTxnId = matchedTxnId ?: occ?.takeIf { it.status == OccurrenceStatus.MATCHED }?.matchedTransactionId

            if (resolvedTxnId == null) {
                val isExpense = !item.direction.equals("income", ignoreCase = true) && item.kind != UpcomingKind.INCOME
                val effectiveAmount = uiState.value.projectedAmounts[item.id]?.amountCents?.takeIf { it > 0L } ?: item.amountCents
                val signedAmount = if (isExpense) -abs(effectiveAmount) else abs(effectiveAmount)
                val fallbackAccountId = item.accountId
                    ?: repository.preferences.value.defaultAccountId
                    ?: repository.accounts.value.firstOrNull { !it.isArchived }?.id
                if (fallbackAccountId != null) {
                    repository.saveTransaction(
                        Transaction(
                            accountId = fallbackAccountId,
                            originalDate = occurrenceDate, originalMerchant = item.merchant ?: item.name,
                            originalAmountCents = signedAmount, originalCategoryId = item.categoryId,
                            source = "upcoming_reconcile", editSource = EditSource.SYSTEM
                        )
                    )
                }
            }
            val matchedAt = resolvedTxnId?.let { id -> repository.transactions.value.find { it.id == id }?.effectiveDate } ?: LocalDateUtils.todayIsoDate()
            repository.reconcileOccurrence(
                occurrenceId = occ?.id ?: 0L, upcomingItemId = upcomingItemId, status = OccurrenceStatus.MATCHED,
                matchedTransactionId = resolvedTxnId, advanceNextDateTo = nextDate,
                expectedDate = occurrenceDate, matchedAt = matchedAt
            )
            repository.saveUpcoming(item.copy(nextDate = nextDate))
            closeReconcileDialog()
        }
    }

    fun reconcileOccurrenceMissed(upcomingItemId: Long, occurrenceDate: String) {
        viewModelScope.launch(computeDispatcher) {
            val item = repository.upcomingItems.value.find { it.id == upcomingItemId } ?: return@launch
            val nextDate = UpcomingScheduleHelper.advanceRecurrence(item, occurrenceDate)
            _suppressedAutoMatchKeys.value = _suppressedAutoMatchKeys.value - (upcomingItemId to occurrenceDate)
            val occ = uiState.value.occurrences.find { it.upcomingItemId == upcomingItemId && it.expectedDate == occurrenceDate }
            repository.reconcileOccurrence(
                occurrenceId = occ?.id ?: 0L, upcomingItemId = upcomingItemId,
                status = OccurrenceStatus.MISSED, advanceNextDateTo = nextDate, expectedDate = occurrenceDate
            )
            repository.saveUpcoming(item.copy(nextDate = nextDate))
            closeReconcileDialog()
        }
    }

    fun reconcileOccurrenceReset(upcomingItemId: Long, occurrenceDate: String? = null) {
        viewModelScope.launch(computeDispatcher) {
            val status = uiState.value.scheduleStatuses[upcomingItemId]
            val targetDate = occurrenceDate
                ?: status?.latestMatchedOccurrence?.expectedDate
                ?: status?.latestMissedOccurrence?.expectedDate
                ?: uiState.value.occurrences.find { it.upcomingItemId == upcomingItemId }?.expectedDate
                ?: return@launch
            _suppressedAutoMatchKeys.value = _suppressedAutoMatchKeys.value + (upcomingItemId to targetDate)
            val occ = uiState.value.occurrences.find { it.upcomingItemId == upcomingItemId && it.expectedDate == targetDate }
            val item = repository.upcomingItems.value.find { it.id == upcomingItemId }
            val rollBackDate = if (item != null && item.nextDate > targetDate) targetDate else null
            repository.reconcileOccurrence(
                occurrenceId = occ?.id ?: 0L, upcomingItemId = upcomingItemId, status = OccurrenceStatus.PENDING,
                advanceNextDateTo = rollBackDate, expectedDate = targetDate, clearMatch = true
            )
            if (item != null && rollBackDate != null) repository.saveUpcoming(item.copy(nextDate = rollBackDate))
            closeReconcileDialog()
        }
    }

    fun reviewCandidate(candidate: RecurringCandidate) {
        _showSuggestionsSheet.value = false
        _editingItem.value = UpcomingScheduleHelper.toUpcomingItem(candidate)
        _showEditorSheet.value = true
    }

    fun acceptCandidate(candidate: RecurringCandidate) {
        val key = candidate.key.ifBlank { UpcomingSuggestionEngine.canonicalSuggestionKey(candidate.merchant, candidate.direction) }
        if (!claimAcceptKey(key)) return
        viewModelScope.launch(computeDispatcher) {
            try {
                repository.saveUpcoming(
                    item = UpcomingScheduleHelper.toUpcomingItem(candidate),
                    onLocalCommitted = { localId ->
                        assignStableKey(localId)
                        _lastAcceptedItemIds.value = listOf(localId)
                        emitSnackbar("Tracked ${candidate.merchant}", canUndo = true)
                    },
                    onRemoteIdRemapped = { localId, remoteId ->
                        recordStableIdRemap(localId, remoteId)
                        _lastAcceptedItemIds.update { ids -> ids.map { if (it == localId) remoteId else it } }
                    }
                )
            } finally {
                _inFlightAcceptKeys.update { it - key }
            }
        }
    }

    fun acceptHighConfidenceCandidates() {
        val allBefore = uiState.value.candidates
        val high = allBefore.filter { it.confidenceScore >= UpcomingSuggestionEngine.MIN_CONFIDENCE && !it.isSingleHitDiscovery }
        if (high.isEmpty()) return
        val claimed = high.mapNotNull { c ->
            val key = c.key.ifBlank { UpcomingSuggestionEngine.canonicalSuggestionKey(c.merchant, c.direction) }
            if (claimAcceptKey(key)) c to key else null
        }
        if (claimed.isEmpty()) return
        viewModelScope.launch(computeDispatcher) {
            try {
                val addedIds = mutableListOf<Long>()
                claimed.forEach { (c, _) ->
                    repository.saveUpcoming(
                        item = UpcomingScheduleHelper.toUpcomingItem(c),
                        onLocalCommitted = { localId -> assignStableKey(localId); addedIds.add(localId) },
                        onRemoteIdRemapped = { localId, remoteId ->
                            recordStableIdRemap(localId, remoteId)
                            val idx = addedIds.indexOf(localId)
                            if (idx >= 0) addedIds[idx] = remoteId
                            _lastAcceptedItemIds.update { ids -> ids.map { if (it == localId) remoteId else it } }
                        }
                    )
                }
                _lastAcceptedItemIds.value = addedIds.toList()
                emitSnackbar("Tracked ${claimed.size} recurring item${if (claimed.size == 1) "" else "s"}", canUndo = addedIds.isNotEmpty())
                if (allBefore.size <= claimed.size) _showSuggestionsSheet.value = false
            } finally {
                val releasedKeys = claimed.map { it.second }.toSet()
                _inFlightAcceptKeys.update { it - releasedKeys }
            }
        }
    }

    private fun assignStableKey(localId: Long) {
        _itemStableKeys.update { cur ->
            if (localId in cur) cur else cur + (localId to ((cur.values.minOrNull()?.coerceAtMost(0L) ?: 0L) - 1L))
        }
    }

    private fun recordStableIdRemap(localId: Long, remoteId: Long) {
        _itemStableKeys.update { cur ->
            val stableKey = cur[localId] ?: ((cur.values.minOrNull()?.coerceAtMost(0L) ?: 0L) - 1L)
            (cur - localId) + (remoteId to stableKey)
        }
    }

    private fun claimAcceptKey(key: String): Boolean {
        while (true) {
            val cur = _inFlightAcceptKeys.value
            if (key in cur) return false
            if (_inFlightAcceptKeys.compareAndSet(cur, cur + key)) return true
        }
    }

    private fun emitSnackbar(message: String, canUndo: Boolean = false) {
        nextSnackbarEventId += 1L
        _snackbarEvent.value = UpcomingSnackbarEvent(id = nextSnackbarEventId, message = message, canUndo = canUndo)
    }

    fun undoLastAccepted() {
        val ids = _lastAcceptedItemIds.value
        if (ids.isEmpty()) return
        _lastAcceptedItemIds.value = emptyList()
        _snackbarEvent.value = null
        viewModelScope.launch(computeDispatcher) {
            ids.forEach { repository.deleteUpcoming(it) }
        }
    }

    fun clearSnackbar(eventId: Long? = null) { if (eventId == null || _snackbarEvent.value?.id == eventId) _snackbarEvent.value = null }
    fun openSuggestionsSheet() { _showSuggestionsSheet.value = true }
    fun closeSuggestionsSheet() { _showSuggestionsSheet.value = false }
    fun dismissSuggestionsBanner() { _isSuggestionsBannerDismissed.value = true }

    fun dismissCandidate(candidate: RecurringCandidate) {
        dismissCandidate(candidate.key.ifBlank { UpcomingSuggestionEngine.canonicalSuggestionKey(candidate.merchant, candidate.direction) })
    }

    fun dismissCandidate(key: String) {
        _dismissedKeys.update { it + key.lowercase().trim() }
        viewModelScope.launch(computeDispatcher) { repository.dismissRecurringSuggestion(key) }
    }

    fun openHistoryModal(item: UpcomingItem) { _historyItem.value = item; _showHistoryModal.value = true }
    fun closeHistoryModal() { _showHistoryModal.value = false; _historyItem.value = null }
    fun openAddFromTxModal() { _showAddFromTxModal.value = true }
    fun closeAddFromTxModal() { _showAddFromTxModal.value = false }

    fun createFromTransaction(transactionId: Long) {
        val tx = repository.transactions.value.find { it.id == transactionId } ?: return
        val isIncome = tx.effectiveAmountCents > 0L
        val kind = if (isIncome) UpcomingKind.INCOME else UpcomingScheduleHelper.detectKind(tx.effectiveMerchant)
        _showAddFromTxModal.value = false
        _editingItem.value = UpcomingItem(
            id = 0L, name = tx.effectiveMerchant, merchant = tx.effectiveMerchant,
            amountCents = abs(tx.effectiveAmountCents), kind = kind,
            direction = if (isIncome) "income" else "expense",
            accountId = tx.accountId, categoryId = tx.effectiveCategoryId,
            nextDate = tx.effectiveDate, status = UpcomingStatus.ACTIVE,
            amountStrategy = AmountStrategy.HISTORY_AVERAGE,
            amountLookbackMonths = UpcomingScheduleHelper.DEFAULT_LOOKBACK_MONTHS
        )
        _showEditorSheet.value = true
    }

    fun previewRecurringEstimate(merchant: String, direction: String, amountStrategy: AmountStrategy, lookbackMonths: Int): RecurringEstimatePreview =
        UpcomingScheduleHelper.buildEstimatePreview(merchant, direction, amountStrategy, lookbackMonths, repository.transactions.value)
}

private data class UpcomingDataBundle(val items: List<UpcomingItem>, val transactions: List<Transaction>, val categories: List<Category>, val accounts: List<Account>, val persistedOccurrences: List<ProjectedOccurrence>)
private data class UpcomingComputedCore(val data: UpcomingDataBundle, val categoryMap: Map<Long, Category>, val accountMap: Map<Long, Account>, val effectiveOccurrences: List<ProjectedOccurrence>, val scheduleStatuses: Map<Long, UpcomingItemScheduleStatus>, val mergedSuggestions: List<RecurringCandidate>, val projectedAmounts: Map<Long, ProjectedAmountResult>, val cashFlow: UpcomingCashFlowSummary, val recentTxns: List<Transaction>, val cardPayments: List<CardCycleStatus>, val cardAnnualFees: List<CardCycleStatus>)
private data class UpcomingControlBundle(val filter: UpcomingFilter, val date: String?, val editing: UpcomingItem?, val showSheet: Boolean, val reconciling: UpcomingItem?)
private data class UpcomingSuggestionsUiBundle(val showSuggestionsSheet: Boolean, val isSuggestionsBannerDismissed: Boolean, val snackbarEvent: UpcomingSnackbarEvent?, val lastAcceptedItemIds: List<Long>, val itemStableKeys: Map<Long, Long>)
