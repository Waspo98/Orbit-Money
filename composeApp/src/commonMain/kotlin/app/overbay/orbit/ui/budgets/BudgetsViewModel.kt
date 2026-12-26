package app.overbay.orbit.ui.budgets

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.overbay.orbit.data.OrbitRepository
import app.overbay.orbit.data.getActiveBudgetMonths
import app.overbay.orbit.data.model.CategoryBudgetOverviewItem
import app.overbay.orbit.data.model.CategorySortOption
import app.overbay.orbit.data.model.isUncategorized
import app.overbay.orbit.domain.BudgetEngine
import app.overbay.orbit.domain.Cents
import app.overbay.orbit.domain.LocalDateUtils
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlin.math.abs

class BudgetsViewModel(
    private val repository: OrbitRepository,
    computeDispatcher: CoroutineDispatcher = Dispatchers.Default
) : ViewModel() {

    private val currentMonth = LocalDateUtils.currentYearMonth()
    private val _selectedMonth = MutableStateFlow(currentMonth)
    private val _sortOption = MutableStateFlow(repository.preferences.value.budgetSortOption)
    private val _expandedCategoryId = MutableStateFlow<Long?>(null)
    private val _showUnbudgeted = MutableStateFlow(false)
    private val _showInactive = MutableStateFlow(false)
    private val _spendingMixMode = MutableStateFlow(SpendingMixMode.CATEGORIES)
    private val _selectedSpendingMixKey = MutableStateFlow<String?>(null)
    private val _editingItem = MutableStateFlow<CategoryBudgetOverviewItem?>(null)
    private val _showEditorSheet = MutableStateFlow(false)
    private val _showAddCategorySheet = MutableStateFlow(false)
    private val _initialAddCategoryId = MutableStateFlow<Long?>(null)
    private val _showMonthMenu = MutableStateFlow(false)
    private val _activeMonths = MutableStateFlow<List<String>>(listOf(currentMonth))

    init {
        viewModelScope.launch {
            val months = repository.getActiveBudgetMonths()
            val combined = (months + currentMonth).distinct().sortedDescending()
            _activeMonths.value = combined
        }

        viewModelScope.launch {
            repository.pendingBudgetMonth.collect { pending ->
                if (!pending.isNullOrBlank()) {
                    _selectedMonth.value = pending
                    repository.requestOpenBudgetMonth(null)
                }
            }
        }
    }

    private val dataFlow = combine(
        repository.categories,
        repository.budgets,
        repository.transactions
    ) { categories, budgets, transactions ->
        Triple(categories, budgets, transactions)
    }

    private val sheetFlow = combine(
        _editingItem,
        _showEditorSheet,
        _showAddCategorySheet,
        _initialAddCategoryId,
        _showMonthMenu
    ) { editing, showEditor, showAdd, initialCatId, showMonthMenu ->
        BudgetSheetsState(editing, showEditor, showAdd, initialCatId, showMonthMenu)
    }

    private val sectionsFlow = combine(
        _expandedCategoryId,
        _showUnbudgeted,
        _showInactive,
        _spendingMixMode,
        _selectedSpendingMixKey
    ) { expandedCatId, showUnbudgeted, showInactive, mixMode, mixKey ->
        BudgetSectionsState(expandedCatId, showUnbudgeted, showInactive, mixMode, mixKey)
    }

    private val computedBudgetFlow = combine(
        dataFlow,
        _selectedMonth,
        _sortOption,
        _activeMonths
    ) { (categories, budgets, transactions), month, sort, activeMonths ->
        val today = LocalDateUtils.todayLocalDate()
        val todayIso = LocalDateUtils.formatIsoDate(today)
        val overview = BudgetEngine.calculateMonthlyOverview(
            month = month,
            categories = categories,
            budgets = budgets,
            transactions = transactions,
            todayDate = todayIso,
            sortOption = sort
        )

        val isCurrent = month == currentMonth
        val maxFuture = LocalDateUtils.addMonthsToYearMonth(currentMonth, 24)
        val canGoNext = month < maxFuture
        val minPast = activeMonths.minOrNull() ?: LocalDateUtils.addMonthsToYearMonth(currentMonth, -36)
        val canGoPrev = month > minPast

        val (y, m) = LocalDateUtils.parseYearMonth(month) ?: Pair(today.year, today.monthNumber)
        val totalDaysInMonth = LocalDateUtils.daysInMonth(y, m)
        val dayOfMonth = if (isCurrent) today.dayOfMonth else totalDaysInMonth
        val daysRemaining = (totalDaysInMonth - dayOfMonth).coerceAtLeast(0)
        val monthProgressFraction = if (isCurrent && totalDaysInMonth > 0) {
            (dayOfMonth.toFloat() / totalDaysInMonth.toFloat()).coerceIn(0f, 1f)
        } else {
            null
        }

        val categoryById = categories.associateBy { it.id }
        val budgetedCatIds = budgets.mapTo(HashSet(budgets.size)) { it.categoryId }
        val monthTxns = transactions.filter {
            it.effectiveDate.take(7) == month && !it.effectiveIsIgnored && !it.effectiveIsTransfer
        }
        val categoryTransactions = monthTxns.groupBy {
            val rawCatId = it.effectiveCategoryId
            if (it.isUncategorized(categoryById) && (rawCatId == null || rawCatId !in budgetedCatIds)) {
                BudgetEngine.UNCATEGORIZED_CATEGORY.id
            } else {
                rawCatId!!
            }
        }

        ComputedBudgetData(
            month = month,
            sortOption = sort,
            activeMonths = activeMonths,
            isCurrentMonth = isCurrent,
            canGoNextMonth = canGoNext,
            canGoPreviousMonth = canGoPrev,
            daysRemaining = daysRemaining,
            monthProgressFraction = monthProgressFraction,
            overview = overview,
            categoryTransactions = categoryTransactions
        )
    }.flowOn(computeDispatcher)

    val uiState: StateFlow<BudgetsUiState> = combine(
        computedBudgetFlow,
        sectionsFlow,
        sheetFlow
    ) { computed, sections, sheets ->
        BudgetsUiState(
            selectedMonth = computed.month,
            monthLabel = LocalDateUtils.formatMonthLabel(computed.month),
            isCurrentMonth = computed.isCurrentMonth,
            canGoNextMonth = computed.canGoNextMonth,
            canGoPreviousMonth = computed.canGoPreviousMonth,
            daysRemaining = computed.daysRemaining,
            monthProgressFraction = computed.monthProgressFraction,
            overview = computed.overview,
            activeMonths = computed.activeMonths,
            sortOption = computed.sortOption,
            expandedCategoryId = sections.expandedCategoryId,
            showUnbudgeted = sections.showUnbudgeted,
            showInactive = sections.showInactive,
            spendingMixMode = sections.spendingMixMode,
            selectedSpendingMixKey = sections.selectedSpendingMixKey,
            categoryTransactions = computed.categoryTransactions,
            editingItem = sheets.editingItem,
            showEditorSheet = sheets.showEditorSheet,
            showAddCategorySheet = sheets.showAddCategorySheet,
            initialAddCategoryId = sheets.initialAddCategoryId,
            showMonthMenu = sheets.showMonthMenu,
            isLoading = false
        )
    }.flowOn(computeDispatcher).stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5000),
        initialValue = BudgetsUiState(isLoading = true)
    )

    fun setShowMonthMenu(show: Boolean) { _showMonthMenu.value = show }

    fun onPreviousMonth() {
        _selectedMonth.value = LocalDateUtils.addMonthsToYearMonth(_selectedMonth.value, -1)
        _selectedSpendingMixKey.value = null
    }

    fun onNextMonth() {
        val maxFuture = LocalDateUtils.addMonthsToYearMonth(currentMonth, 24)
        if (_selectedMonth.value < maxFuture) {
            _selectedMonth.value = LocalDateUtils.addMonthsToYearMonth(_selectedMonth.value, 1)
            _selectedSpendingMixKey.value = null
        }
    }

    fun jumpToMonth(month: String) {
        _selectedMonth.value = month
        _selectedSpendingMixKey.value = null
    }

    fun onResetToCurrentMonth() {
        _selectedMonth.value = currentMonth
        _selectedSpendingMixKey.value = null
    }

    fun setSortOption(option: CategorySortOption) {
        _sortOption.value = option
        viewModelScope.launch {
            repository.updatePreferences(repository.preferences.value.copy(budgetSortOption = option))
        }
    }

    fun toggleExpandCategory(categoryId: Long) {
        if (_expandedCategoryId.value == categoryId && !_showEditorSheet.value) {
            _expandedCategoryId.value = null
        } else {
            _expandedCategoryId.value = categoryId
            _showEditorSheet.value = false
            _editingItem.value = null
        }
    }

    fun toggleShowUnbudgeted() {
        _showUnbudgeted.value = !_showUnbudgeted.value
    }

    fun toggleShowInactive() {
        _showInactive.value = !_showInactive.value
    }

    fun setSpendingMixMode(mode: SpendingMixMode) {
        if (_spendingMixMode.value != mode) {
            _spendingMixMode.value = mode
            _selectedSpendingMixKey.value = null
        }
    }

    fun toggleSpendingMixKey(key: String) {
        _selectedSpendingMixKey.value = if (_selectedSpendingMixKey.value == key) null else key
    }

    fun clearSpendingMixSelection() {
        _selectedSpendingMixKey.value = null
    }

    fun inspectCategoryFromMix(categoryId: Long) {
        if (uiState.value.unbudgetedItems.any { it.category.id == categoryId }) {
            _showUnbudgeted.value = true
        }
        _expandedCategoryId.value = categoryId
        _showEditorSheet.value = false
        _editingItem.value = null
    }

    fun dismissInspectorPane() {
        _expandedCategoryId.value = null
        _showEditorSheet.value = false
        _editingItem.value = null
        _showAddCategorySheet.value = false
    }

    fun openAddBudget() {
        _initialAddCategoryId.value = null
        _showAddCategorySheet.value = true
    }

    fun openAddBudgetPicker(initialCategoryId: Long? = null) {
        _initialAddCategoryId.value = initialCategoryId
        _showAddCategorySheet.value = true
    }

    fun closeAddBudgetPicker() {
        _showAddCategorySheet.value = false
        _initialAddCategoryId.value = null
    }

    fun openBudgetEditor(item: CategoryBudgetOverviewItem) {
        if (item.category.id <= 0L) return
        _expandedCategoryId.value = item.category.id
        _editingItem.value = item
        _showEditorSheet.value = true
    }

    fun closeBudgetEditor() {
        _showEditorSheet.value = false
        _editingItem.value = null
    }

    fun saveBudget(categoryId: Long, amountCents: Cents, rollover: Boolean) {
        if (categoryId <= 0L || repository.preferences.value.isReadOnlySession) return
        viewModelScope.launch {
            repository.saveBudget(
                categoryId = categoryId,
                amountCents = amountCents,
                rollover = rollover
            )
            closeBudgetEditor()
            closeAddBudgetPicker()
        }
    }

    fun deleteBudget(id: Long) {
        if (repository.preferences.value.isReadOnlySession) return
        viewModelScope.launch {
            repository.deleteBudget(id)
            closeBudgetEditor()
        }
    }

    fun calculate3MonthAverageSpend(categoryId: Long): Cents {
        val allTxns = repository.transactions.value.filter {
            !it.effectiveIsIgnored && !it.effectiveIsTransfer && it.effectiveCategoryId == categoryId
        }
        val months = (1..3).map { LocalDateUtils.addMonthsToYearMonth(currentMonth, -it) }
        val spend = months.map { m ->
            allTxns.filter { it.effectiveDate.take(7) == m }
                .filter { it.effectiveAmountCents < 0 }
                .sumOf { abs(it.effectiveAmountCents) }
        }
        val nonZero = spend.filter { it > 0L }
        return if (nonZero.isNotEmpty()) nonZero.sum() / nonZero.size else 0L
    }

    private data class BudgetSectionsState(
        val expandedCategoryId: Long?,
        val showUnbudgeted: Boolean,
        val showInactive: Boolean,
        val spendingMixMode: SpendingMixMode,
        val selectedSpendingMixKey: String?
    )

    private data class BudgetSheetsState(
        val editingItem: CategoryBudgetOverviewItem?,
        val showEditorSheet: Boolean,
        val showAddCategorySheet: Boolean,
        val initialAddCategoryId: Long?,
        val showMonthMenu: Boolean
    )

    private data class ComputedBudgetData(
        val month: String,
        val sortOption: CategorySortOption,
        val activeMonths: List<String>,
        val isCurrentMonth: Boolean,
        val canGoNextMonth: Boolean,
        val canGoPreviousMonth: Boolean,
        val daysRemaining: Int,
        val monthProgressFraction: Float?,
        val overview: app.overbay.orbit.data.model.MonthlyBudgetOverview,
        val categoryTransactions: Map<Long, List<app.overbay.orbit.data.model.Transaction>>
    )
}
