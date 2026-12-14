package app.overbay.orbit.ui.mha

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.overbay.orbit.data.*
import app.overbay.orbit.data.model.Account
import app.overbay.orbit.data.model.Category
import app.overbay.orbit.data.model.MhaTaxProfile
import app.overbay.orbit.data.model.MhaYearTaxRecord
import app.overbay.orbit.data.model.TaxTrackingMode
import app.overbay.orbit.data.model.Transaction
import app.overbay.orbit.domain.Cents
import app.overbay.orbit.domain.LocalDateUtils
import app.overbay.orbit.domain.MhaTaxEngine
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlin.math.abs

class MhaTrackerViewModel(
    private val repository: OrbitRepository,
    computeDispatcher: CoroutineDispatcher = Dispatchers.Default
) : ViewModel() {

    private val _selectedYear = MutableStateFlow(LocalDateUtils.todayLocalDate().year)
    private val _activeScreenTab = MutableStateFlow(MhaScreenTab.TRACKER)
    private val _searchQuery = MutableStateFlow("")
    var searchQueryInput by mutableStateOf("")
        private set
    private val _showConfigSheet = MutableStateFlow(false)
    private val _errorMessage = MutableStateFlow<String?>(null)
    private val _selectedCategoryId = MutableStateFlow<Long?>(null)
    private val _showExcludedInList = MutableStateFlow(false)
    private val _inspectingTransactionId = MutableStateFlow<Long?>(null)
    private val _showYearMenu = MutableStateFlow(false)
    private val _defaultsUi = MutableStateFlow(MhaDefaultsSectionUiState())
    private var lastAutoRecordedFingerprint: String? = null

    private val snapshotSliceFlow = repository.snapshot.map { snap ->
        MhaSnapshotSlice(
            mhaTaxProfile = snap.mhaTaxProfile,
            members = snap.members,
            mhaTrackerEnabled = snap.preferences.mhaTrackerEnabled,
            isReadOnlySession = snap.preferences.isReadOnlySession
        )
    }.distinctUntilChanged()

    private val yearAnalysisFlow = combine(
        snapshotSliceFlow,
        repository.transactions,
        repository.accounts,
        repository.categories,
        _selectedYear
    ) { snapSlice, txns, accounts, cats, year ->
        buildYearAnalysis(snapSlice, txns, accounts, cats, year)
    }.flowOn(computeDispatcher)

    val uiState: StateFlow<MhaTrackerUiState> = combine(
        yearAnalysisFlow,
        combine(
            _activeScreenTab,
            _searchQuery,
            _showConfigSheet,
            _errorMessage
        ) { screenTab, search, showConfig, err ->
            ViewFilterData(screenTab, search, showConfig, err)
        },
        combine(
            _selectedCategoryId,
            _showExcludedInList,
            _inspectingTransactionId,
            _showYearMenu,
            _defaultsUi
        ) { categoryId, showExcluded, inspectingId, showYearMenu, defaultsUi ->
            ListFilterData(categoryId, showExcluded, inspectingId, showYearMenu, defaultsUi)
        }
    ) { analysis, filterData, listFilter ->
        buildUiState(analysis, filterData, listFilter)
    }.flowOn(computeDispatcher).stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000),
        initialValue = MhaTrackerUiState(isLoading = true)
    )

    private fun buildYearAnalysis(
        snapSlice: MhaSnapshotSlice,
        transactions: List<Transaction>,
        accounts: List<Account>,
        categories: List<Category>,
        year: Int
    ): YearAnalysisData {
        val profile = snapSlice.mhaTaxProfile
        val classified = MhaTrackerTransform.classifyYearTransactions(
            year = year,
            transactions = transactions,
            accounts = accounts,
            categories = categories,
            trackingMode = profile.trackingMode
        )
        val sortedAll = classified.allOutflows
        val sortedEligible = classified.eligible
        val actualSpentCents = classified.actualSpentCents

        val today = LocalDateUtils.todayLocalDate()
        val currentYear = today.year
        val yearRecord = profile.yearlyRecords[year.toString()]
        val designatedCap = if (yearRecord?.capsConfigured == true) yearRecord.designatedCapCents else profile.designatedCapCents
        val fmrv = if (yearRecord?.capsConfigured == true) yearRecord.fairMarketRentalValueCents else profile.fairMarketRentalValueCents

        val isGeneralMode = profile.trackingMode == TaxTrackingMode.GENERAL
        val effectiveCap = if (isGeneralMode) null else designatedCap
        val effectiveFmrv = if (isGeneralMode) null else fmrv
        val excludableCap = MhaTaxEngine.calculateParsonageCap(
            actualExpensesCents = actualSpentCents,
            designatedCapCents = effectiveCap,
            fairMarketRentalValueCents = effectiveFmrv
        )
        val bindingLimit = MhaTrackerTransform.resolveLimitingFactor(actualSpentCents, effectiveCap, effectiveFmrv)
        val taxCalc = MhaTaxEngine.calculateMhaSavingsForYear(
            year = year,
            currentYear = currentYear,
            actualEligibleCents = actualSpentCents,
            profile = profile,
            householdMembers = snapSlice.members,
            designatedCapCents = designatedCap,
            fairMarketRentalValueCents = fmrv
        )

        val projectedSavings = if (year == currentYear) {
            val dayOfYear = today.dayOfYear.toDouble()
            val daysInYear = if (LocalDateUtils.isLeapYear(today.year)) 366.0 else 365.0
            if (dayOfYear > 0.0) ((taxCalc.totalSavingsCents.toDouble() / dayOfYear) * daysInYear).toLong()
            else taxCalc.totalSavingsCents
        } else {
            taxCalc.totalSavingsCents
        }

        val isStoredRateActive = yearRecord != null && !yearRecord.useLiveProfile && (year < currentYear || yearRecord.isLocked)
        val isHistoricalUnset = year < currentYear && (yearRecord == null || yearRecord.useLiveProfile)
        val taxRateSourceLabel = when {
            isStoredRateActive -> "Saved $year Rate"
            isHistoricalUnset -> "Estimated"
            profile.mode.equals("simple", ignoreCase = true) -> "Live · Simple"
            else -> "Live · Household"
        }

        val categoryBreakdown = MhaTrackerTransform.buildCategoryBreakdown(sortedEligible)
        val availableYears = (transactions.mapNotNull {
            it.effectiveDate.take(4).toIntOrNull()
        } + currentYear + year).distinct().sortedDescending()

        return YearAnalysisData(
            year = year,
            currentYear = currentYear,
            availableYears = availableYears,
            actualSpentCents = actualSpentCents,
            designatedCapCents = designatedCap,
            fairMarketRentalValueCents = fmrv,
            excludableAllowanceCents = excludableCap,
            limitingFactor = bindingLimit,
            taxCalc = taxCalc,
            projectedSavingsCents = projectedSavings,
            profile = profile,
            yearRecord = yearRecord,
            isStoredRateActive = isStoredRateActive,
            isHistoricalUnset = isHistoricalUnset,
            taxRateSourceLabel = taxRateSourceLabel,
            sortedEligible = sortedEligible,
            sortedAll = sortedAll,
            categoryBreakdown = categoryBreakdown,
            accounts = accounts,
            categories = categories,
            mhaEnabled = snapSlice.mhaTrackerEnabled,
            isReadOnlySession = snapSlice.isReadOnlySession
        )
    }

    private fun buildUiState(
        analysis: YearAnalysisData,
        filterData: ViewFilterData,
        listFilter: ListFilterData
    ): MhaTrackerUiState {
        val validCatFilter = listFilter.selectedCategoryId?.takeIf { catId ->
            analysis.categoryBreakdown.any { it.categoryId == catId } || listFilter.showExcludedInList
        }
        val visibleItems = MhaTrackerTransform.filterVisibleTransactions(
            source = if (listFilter.showExcludedInList) analysis.sortedAll else analysis.sortedEligible,
            categoryId = validCatFilter,
            searchQuery = filterData.searchQuery
        )
        val groupedMonths = MhaTrackerTransform.groupTransactionsByMonth(visibleItems)
        val visibleTotalCents = visibleItems.filter { it.isEligible }.sumOf { abs(it.amountCents) }

        return MhaTrackerUiState(
            selectedYear = analysis.year,
            currentYear = analysis.currentYear,
            availableYears = analysis.availableYears,
            actualEligibleHousingSpentCents = analysis.actualSpentCents,
            designatedCapCents = analysis.designatedCapCents,
            fairMarketRentalValueCents = analysis.fairMarketRentalValueCents,
            excludableAllowanceCents = analysis.excludableAllowanceCents,
            limitingFactor = analysis.limitingFactor,
            taxCalculationResult = analysis.taxCalc,
            projectedAnnualSavingsCents = analysis.projectedSavingsCents,
            taxProfile = analysis.profile,
            activeYearTaxRecord = analysis.yearRecord,
            isUsingStoredYearRate = analysis.isStoredRateActive,
            isHistoricalYearWithoutSavedRate = analysis.isHistoricalUnset,
            taxRateSourceLabel = analysis.taxRateSourceLabel,
            eligibleTransactions = analysis.sortedEligible,
            allYearOutflows = analysis.sortedAll,
            visibleTransactions = visibleItems,
            groupedVisibleMonths = groupedMonths,
            visibleTotalCents = visibleTotalCents,
            categoryBreakdown = analysis.categoryBreakdown,
            selectedCategoryId = validCatFilter,
            showExcludedInList = listFilter.showExcludedInList,
            inspectingTransaction = listFilter.inspectingTransactionId?.let { id -> analysis.sortedAll.find { it.id == id } },
            accounts = analysis.accounts,
            categories = analysis.categories,
            searchQuery = filterData.searchQuery,
            showConfigSheet = filterData.showConfig,
            isLoading = false,
            errorMessage = filterData.error,
            mhaEnabled = analysis.mhaEnabled,
            isReadOnlySession = analysis.isReadOnlySession,
            activeScreenTab = filterData.screenTab,
            showYearMenu = listFilter.showYearMenu,
            defaultsUi = listFilter.defaultsUi
        )
    }

    fun setShowYearMenu(show: Boolean) { _showYearMenu.value = show }
    fun setAccountsDefaultsExpanded(expanded: Boolean) { _defaultsUi.value = _defaultsUi.value.copy(accountsExpanded = expanded) }
    fun setAccountsDefaultsSelectedOnly(selectedOnly: Boolean) { _defaultsUi.value = _defaultsUi.value.copy(accountsSelectedOnly = selectedOnly) }
    fun setIncludeCatsDefaultsExpanded(expanded: Boolean) { _defaultsUi.value = _defaultsUi.value.copy(includeCatsExpanded = expanded) }
    fun setIncludeCatsDefaultsSelectedOnly(selectedOnly: Boolean) { _defaultsUi.value = _defaultsUi.value.copy(includeCatsSelectedOnly = selectedOnly) }
    fun setIgnoreCatsDefaultsExpanded(expanded: Boolean) { _defaultsUi.value = _defaultsUi.value.copy(ignoreCatsExpanded = expanded) }
    fun setIgnoreCatsDefaultsSelectedOnly(selectedOnly: Boolean) { _defaultsUi.value = _defaultsUi.value.copy(ignoreCatsSelectedOnly = selectedOnly) }

    fun setYear(year: Int) {
        _selectedYear.value = year
        _selectedCategoryId.value = null
        _inspectingTransactionId.value = null
    }

    fun setSelectedCategory(categoryId: Long?) {
        _selectedCategoryId.value = categoryId
    }

    fun setShowExcludedInList(show: Boolean) {
        if (show && uiState.value.selectedCategoryId == null) {
            _selectedCategoryId.value = null
        }
        _showExcludedInList.value = show
    }

    fun openTransactionActionSheet(item: MhaTransactionItem?) {
        _inspectingTransactionId.value = item?.id
    }

    fun setActiveScreenTab(tab: MhaScreenTab) {
        _activeScreenTab.value = tab
    }

    fun setSearchQuery(query: String) {
        searchQueryInput = query
        _searchQuery.value = query
    }

    fun openConfigSheet() {
        _showConfigSheet.value = true
    }

    fun closeConfigSheet() {
        _showConfigSheet.value = false
    }

    fun dismissConfigSheet() = closeConfigSheet()

    fun setMhaEnabled(enabled: Boolean) {
        viewModelScope.launch {
            repository.setMhaEnabled(enabled)
        }
    }

    fun setMhaAccountDefault(accountId: Long, eligible: Boolean) {
        viewModelScope.launch {
            repository.setMhaAccountDefault(accountId, eligible)
        }
    }

    fun setMhaCategoryDefault(categoryId: Long, eligible: Boolean) {
        viewModelScope.launch {
            repository.setMhaCategoryDefault(categoryId, eligible)
        }
    }

    fun setMhaCategoryIgnoreDefault(categoryId: Long, ignored: Boolean) {
        viewModelScope.launch {
            repository.setMhaCategoryIgnoreDefault(categoryId, ignored)
        }
    }

    fun toggleTransactionEligibility(transactionId: Long, currentEligible: Boolean? = null) {
        viewModelScope.launch {
            val target = uiState.value.allYearOutflows.find { it.id == transactionId }
            val newEligible = if (currentEligible != null) !currentEligible else !(target?.isEligible ?: false)
            repository.batchSetMhaEligible(setOf(transactionId), newEligible)
        }
    }

    fun resetTransactionEligibility(transactionId: Long) {
        viewModelScope.launch {
            repository.resetTransaction(transactionId)
        }
    }

    fun resetTransactionMhaOverride(transactionId: Long) {
        viewModelScope.launch {
            repository.resetTransactionFields(transactionId, listOf("mha_eligible"))
        }
    }

    fun setTransactionIgnored(transactionId: Long, ignored: Boolean) {
        viewModelScope.launch {
            repository.setTransactionIgnored(transactionId, ignored)
        }
    }

    fun batchSetMhaEligible(ids: Set<Long>, eligible: Boolean) {
        viewModelScope.launch {
            repository.batchSetMhaEligible(ids, eligible)
        }
    }

    fun recordCurrentYearRateIfChanged() {
        val state = uiState.value
        if (state.isLoading || state.isReadOnlySession) return
        if (state.selectedYear != state.currentYear) return
        if (state.actualEligibleHousingSpentCents <= 0L) return
        val existing = state.activeYearTaxRecord
        if (existing?.isLocked == true) return
        val calc = state.taxCalculationResult ?: return

        val resolvedCapsConfigured = existing?.capsConfigured
            ?: (state.designatedCapCents != null || state.fairMarketRentalValueCents != null)
        val computedRecord = MhaTaxEngine.toYearRecord(
            year = state.currentYear,
            result = calc,
            profile = state.taxProfile,
            designatedCapCents = state.designatedCapCents,
            fairMarketRentalValueCents = state.fairMarketRentalValueCents,
            capsConfigured = resolvedCapsConfigured,
            isLocked = false,
            useLiveProfile = false,
            updatedAt = LocalDateUtils.todayIsoDate()
        )
        val unchanged = existing != null &&
            !existing.useLiveProfile &&
            existing.capsConfigured == computedRecord.capsConfigured &&
            abs(existing.effectiveRatePercent - computedRecord.effectiveRatePercent) < 0.01 &&
            existing.federalRatePercent == computedRecord.federalRatePercent &&
            existing.stateRatePercent == computedRecord.stateRatePercent &&
            existing.designatedCapCents == computedRecord.designatedCapCents &&
            existing.fairMarketRentalValueCents == computedRecord.fairMarketRentalValueCents &&
            existing.mode == computedRecord.mode
        if (unchanged) return

        val fingerprint = "${computedRecord.year}:${computedRecord.effectiveRatePercent}:${computedRecord.federalRatePercent}:${computedRecord.stateRatePercent}:${computedRecord.designatedCapCents}:${computedRecord.fairMarketRentalValueCents}:${computedRecord.capsConfigured}:${computedRecord.mode}"
        if (lastAutoRecordedFingerprint == fingerprint) return
        lastAutoRecordedFingerprint = fingerprint

        val updatedProfile = state.taxProfile.copy(
            yearlyRecords = state.taxProfile.yearlyRecords + (state.currentYear.toString() to computedRecord)
        )
        viewModelScope.launch {
            repository.updateMhaTaxProfile(updatedProfile)
        }
    }

    fun updateMhaConfig(
        designationCapCents: Cents? = null,
        fairMarketRentalValueCents: Cents? = null,
        profile: MhaTaxProfile = repository.snapshot.value.mhaTaxProfile
    ) {
        saveYearConfig(
            year = _selectedYear.value,
            updatedProfile = profile,
            designationCapCents = designationCapCents,
            fairMarketRentalValueCents = fairMarketRentalValueCents,
            customEffectiveRatePercent = null,
            lockYearRate = false
        )
    }

    fun saveYearConfig(
        year: Int,
        updatedProfile: MhaTaxProfile,
        designationCapCents: Cents?,
        fairMarketRentalValueCents: Cents?,
        customEffectiveRatePercent: Double?,
        lockYearRate: Boolean
    ) {
        val currentYear = LocalDateUtils.todayLocalDate().year
        val snap = repository.snapshot.value
        val yearKey = year.toString()
        val isCurrentYear = year == currentYear
        val baseProfile = if (isCurrentYear) {
            updatedProfile.copy(
                designatedCapCents = designationCapCents,
                fairMarketRentalValueCents = fairMarketRentalValueCents
            )
        } else {
            updatedProfile
        }

        val updatedRecords = baseProfile.yearlyRecords.toMutableMap()
        val yearSpent = MhaTrackerTransform.classifyYearTransactions(
            year = year,
            transactions = repository.transactions.value,
            accounts = repository.accounts.value,
            categories = repository.categories.value
        ).actualSpentCents

        if (lockYearRate && customEffectiveRatePercent != null) {
            val clamped = MhaTaxEngine.roundPercentTwoDecimals(customEffectiveRatePercent.coerceIn(0.0, 100.0))
            val existing = updatedRecords[yearKey]
            val matchesExistingRates = existing != null &&
                abs(existing.effectiveRatePercent - clamped) < 0.01
            updatedRecords[yearKey] = MhaYearTaxRecord(
                year = year,
                effectiveRatePercent = clamped,
                federalRatePercent = if (matchesExistingRates) existing?.federalRatePercent else null,
                stateRatePercent = if (matchesExistingRates) existing?.stateRatePercent else null,
                mode = if (matchesExistingRates) (existing?.mode ?: "manual_effective") else "manual_effective",
                designatedCapCents = designationCapCents,
                fairMarketRentalValueCents = fairMarketRentalValueCents,
                capsConfigured = true,
                isLocked = true,
                useLiveProfile = false,
                updatedAt = LocalDateUtils.todayIsoDate()
            )
        } else if (isCurrentYear) {
            val liveCalc = MhaTaxEngine.calculateMhaSavings(
                actualEligibleCents = yearSpent,
                profile = baseProfile,
                householdMembers = snap.members,
                designatedCapCents = designationCapCents,
                fairMarketRentalValueCents = fairMarketRentalValueCents
            )
            updatedRecords[yearKey] = MhaTaxEngine.toYearRecord(
                year = year,
                result = liveCalc,
                profile = baseProfile,
                designatedCapCents = designationCapCents,
                fairMarketRentalValueCents = fairMarketRentalValueCents,
                capsConfigured = true,
                isLocked = false,
                useLiveProfile = false,
                updatedAt = LocalDateUtils.todayIsoDate()
            )
        } else {
            // Historical year using live profile calculation; keep record only if caps exist or override global caps
            val hasYearCaps = designationCapCents != null || fairMarketRentalValueCents != null
            val overridesGlobalCaps = baseProfile.designatedCapCents != null || baseProfile.fairMarketRentalValueCents != null
            if (hasYearCaps || overridesGlobalCaps) {
                val liveCalc = MhaTaxEngine.calculateMhaSavings(
                    actualEligibleCents = yearSpent,
                    profile = baseProfile,
                    householdMembers = snap.members,
                    designatedCapCents = designationCapCents,
                    fairMarketRentalValueCents = fairMarketRentalValueCents
                )
                updatedRecords[yearKey] = MhaTaxEngine.toYearRecord(
                    year = year,
                    result = liveCalc,
                    profile = baseProfile,
                    designatedCapCents = designationCapCents,
                    fairMarketRentalValueCents = fairMarketRentalValueCents,
                    capsConfigured = true,
                    isLocked = false,
                    useLiveProfile = true,
                    updatedAt = LocalDateUtils.todayIsoDate()
                )
            } else {
                updatedRecords.remove(yearKey)
            }
        }

        val finalProfile = baseProfile.copy(yearlyRecords = updatedRecords)
        _showConfigSheet.value = false
        viewModelScope.launch {
            repository.updateMhaTaxProfile(finalProfile)
        }
    }

    fun clearError() {
        _errorMessage.value = null
    }

    private data class MhaSnapshotSlice(
        val mhaTaxProfile: MhaTaxProfile,
        val members: List<app.overbay.orbit.data.model.HouseholdMember>,
        val mhaTrackerEnabled: Boolean,
        val isReadOnlySession: Boolean
    )

    private data class YearAnalysisData(
        val year: Int,
        val currentYear: Int,
        val availableYears: List<Int>,
        val actualSpentCents: Cents,
        val designatedCapCents: Cents?,
        val fairMarketRentalValueCents: Cents?,
        val excludableAllowanceCents: Cents,
        val limitingFactor: MhaLimitingFactor,
        val taxCalc: app.overbay.orbit.domain.MhaTaxCalculationResult,
        val projectedSavingsCents: Cents,
        val profile: MhaTaxProfile,
        val yearRecord: MhaYearTaxRecord?,
        val isStoredRateActive: Boolean,
        val isHistoricalUnset: Boolean,
        val taxRateSourceLabel: String,
        val sortedEligible: List<MhaTransactionItem>,
        val sortedAll: List<MhaTransactionItem>,
        val categoryBreakdown: List<MhaCategoryTotal>,
        val accounts: List<Account>,
        val categories: List<Category>,
        val mhaEnabled: Boolean,
        val isReadOnlySession: Boolean
    )

    private data class ViewFilterData(
        val screenTab: MhaScreenTab,
        val searchQuery: String,
        val showConfig: Boolean,
        val error: String?
    )

    private data class ListFilterData(
        val selectedCategoryId: Long?,
        val showExcludedInList: Boolean,
        val inspectingTransactionId: Long?,
        val showYearMenu: Boolean,
        val defaultsUi: MhaDefaultsSectionUiState
    )
}
