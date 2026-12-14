package app.overbay.orbit.ui.accounts.loans

import app.overbay.orbit.data.OrbitRepository
import app.overbay.orbit.data.createOrLinkLoanPayment
import app.overbay.orbit.data.deleteLoanProfile
import app.overbay.orbit.data.deleteOrUnlinkLoanPayment
import app.overbay.orbit.data.model.Account
import app.overbay.orbit.data.model.LoanAnnualResetOverride
import app.overbay.orbit.data.model.LoanAutoMatchConfig
import app.overbay.orbit.data.model.LoanPaymentEntry
import app.overbay.orbit.data.model.LoanPaymentKind
import app.overbay.orbit.data.model.LoanProfile
import app.overbay.orbit.data.model.Transaction
import app.overbay.orbit.data.model.TransactionRule
import app.overbay.orbit.data.model.UpcomingItem
import app.overbay.orbit.data.saveLoanProfile
import app.overbay.orbit.data.updateLoanPaymentEntry
import app.overbay.orbit.domain.Cents
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.datetime.LocalDate

data class LoanUiState(
    val scheduleAccountId: Long? = null,
    val whatIfExtraMonthlyCents: Cents = 0L,
    val whatIfLumpSumCents: Cents = 0L,
    val scheduleByYear: Boolean = true,
    val linkTransactionAccountId: Long? = null,
    val linkSearchQuery: String = "",
    val linkSelectedTxnId: Long? = null,
    val linkPaymentKind: LoanPaymentKind = LoanPaymentKind.REGULAR,
    val logManualPaymentAccountId: Long? = null,
    val logManualDefaultExtra: Boolean = false,
    val editingEntryAccountId: Long? = null,
    val editingEntry: LoanPaymentEntry? = null,
    val resetOverrideAccountId: Long? = null,
    val resetOverrideYear: Int? = null,
    val isSaving: Boolean = false,
    val errorMessage: String? = null
)

class LoanController(
    private val repository: OrbitRepository,
    private val scope: CoroutineScope
) {
    private val _state = MutableStateFlow(LoanUiState())
    val state: StateFlow<LoanUiState> = _state.asStateFlow()

    val accounts: StateFlow<List<Account>> get() = repository.accounts
    val transactions: StateFlow<List<Transaction>> get() = repository.transactions
    val rules: StateFlow<List<TransactionRule>> get() = repository.rules
    val upcomingItems: StateFlow<List<UpcomingItem>> get() = repository.upcomingItems

    fun observeLoanDetail(
        selectedLoanProfileFlow: Flow<LoanProfile?>,
        todayFlow: Flow<LocalDate>,
        computeDispatcher: CoroutineDispatcher = Dispatchers.Default
    ): Flow<LoanDetailSnapshot?> = combine(
        selectedLoanProfileFlow.distinctUntilChanged(),
        repository.transactions,
        repository.rules,
        repository.upcomingItems,
        todayFlow
    ) { profile, txns, rules, upcoming, today ->
        profile?.let {
            LoanDetailCalculator.compute(
                profile = it,
                transactions = txns,
                rules = rules,
                upcomingItems = upcoming,
                todayIso = today.toString()
            )
        }
    }.distinctUntilChanged().flowOn(computeDispatcher)

    fun openSchedule(accountId: Long) {
        _state.update {
            it.copy(
                scheduleAccountId = accountId,
                whatIfExtraMonthlyCents = 0L,
                whatIfLumpSumCents = 0L,
                scheduleByYear = true,
                errorMessage = null
            )
        }
    }

    fun closeSchedule() = _state.update { it.copy(scheduleAccountId = null) }

    fun setWhatIfExtraMonthly(cents: Cents) =
        _state.update { it.copy(whatIfExtraMonthlyCents = cents.coerceAtLeast(0L)) }

    fun setWhatIfLumpSum(cents: Cents) =
        _state.update { it.copy(whatIfLumpSumCents = cents.coerceAtLeast(0L)) }

    fun setScheduleByYear(byYear: Boolean) =
        _state.update { it.copy(scheduleByYear = byYear) }

    fun openLinkTransaction(accountId: Long) = _state.update {
        it.copy(
            linkTransactionAccountId = accountId,
            linkSearchQuery = "",
            linkSelectedTxnId = null,
            linkPaymentKind = LoanPaymentKind.REGULAR,
            errorMessage = null
        )
    }

    fun closeLinkTransaction() = _state.update { it.copy(linkTransactionAccountId = null) }

    fun setLinkSearchQuery(query: String) = _state.update { it.copy(linkSearchQuery = query) }
    fun setLinkSelectedTxnId(txnId: Long?) = _state.update { it.copy(linkSelectedTxnId = txnId) }
    fun setLinkPaymentKind(kind: LoanPaymentKind) = _state.update { it.copy(linkPaymentKind = kind) }

    fun openLogManualPayment(accountId: Long, defaultExtraPrincipal: Boolean = false) =
        _state.update {
            it.copy(
                logManualPaymentAccountId = accountId,
                logManualDefaultExtra = defaultExtraPrincipal,
                errorMessage = null
            )
        }

    fun closeLogManualPayment() = _state.update { it.copy(logManualPaymentAccountId = null) }

    fun openEditEntry(accountId: Long, entry: LoanPaymentEntry) =
        _state.update { it.copy(editingEntryAccountId = accountId, editingEntry = entry, errorMessage = null) }

    fun closeEditEntry() = _state.update { it.copy(editingEntryAccountId = null, editingEntry = null) }

    fun openAnnualResetOverride(accountId: Long, year: Int) =
        _state.update { it.copy(resetOverrideAccountId = accountId, resetOverrideYear = year, errorMessage = null) }

    fun closeAnnualResetOverride() =
        _state.update { it.copy(resetOverrideAccountId = null, resetOverrideYear = null) }

    fun saveLoanProfile(
        accountId: Long,
        profile: LoanProfile,
        autoMatch: LoanAutoMatchConfig? = null,
        onDone: (() -> Unit)? = null
    ) {
        scope.launch {
            _state.update { it.copy(isSaving = true, errorMessage = null) }
            repository.saveLoanProfile(accountId, profile, autoMatch)
                .onSuccess {
                    _state.update { it.copy(isSaving = false) }
                    onDone?.invoke()
                }
                .onFailure { err ->
                    _state.update { it.copy(isSaving = false, errorMessage = err.message ?: "Failed to save loan profile") }
                }
        }
    }

    fun linkTransaction(
        loanAccountId: Long,
        transaction: Transaction,
        paymentKind: LoanPaymentKind
    ) {
        scope.launch {
            _state.update { it.copy(isSaving = true, errorMessage = null) }
            repository.createOrLinkLoanPayment(
                loanAccountId = loanAccountId,
                sourceTransactionId = transaction.id,
                paymentKind = paymentKind,
                paymentDate = transaction.effectiveDate,
                totalPaidCents = kotlin.math.abs(transaction.effectiveAmountCents)
            ).onSuccess {
                _state.update { it.copy(isSaving = false, linkTransactionAccountId = null) }
            }.onFailure { err ->
                _state.update { it.copy(isSaving = false, errorMessage = err.message ?: "Failed to link transaction") }
            }
        }
    }

    fun logManualPayment(
        loanAccountId: Long,
        paymentDate: String,
        totalPaidCents: Cents,
        paymentKind: LoanPaymentKind,
        isUserOverride: Boolean,
        principalCents: Cents,
        interestCents: Cents,
        escrowCents: Cents,
        notes: String?
    ) {
        scope.launch {
            _state.update { it.copy(isSaving = true, errorMessage = null) }
            repository.createOrLinkLoanPayment(
                loanAccountId = loanAccountId,
                sourceTransactionId = null,
                paymentKind = paymentKind,
                paymentDate = paymentDate,
                totalPaidCents = totalPaidCents,
                principalCents = principalCents,
                interestCents = interestCents,
                escrowCents = escrowCents,
                isUserOverride = isUserOverride,
                notes = notes
            ).onSuccess {
                _state.update { it.copy(isSaving = false, logManualPaymentAccountId = null) }
            }.onFailure { err ->
                _state.update { it.copy(isSaving = false, errorMessage = err.message ?: "Failed to log payment") }
            }
        }
    }

    fun updatePaymentEntry(
        loanAccountId: Long,
        entryId: Long,
        paymentKind: LoanPaymentKind,
        paymentDate: String,
        totalPaidCents: Cents,
        principalCents: Cents,
        interestCents: Cents,
        escrowCents: Cents,
        isUserOverride: Boolean,
        notes: String?
    ) {
        scope.launch {
            _state.update { it.copy(isSaving = true, errorMessage = null) }
            repository.updateLoanPaymentEntry(
                loanAccountId = loanAccountId,
                entryId = entryId,
                paymentKind = paymentKind,
                paymentDate = paymentDate,
                totalPaidCents = totalPaidCents,
                principalCents = principalCents,
                interestCents = interestCents,
                escrowCents = escrowCents,
                isUserOverride = isUserOverride,
                notes = notes
            ).onSuccess {
                _state.update { it.copy(isSaving = false, editingEntryAccountId = null, editingEntry = null) }
            }.onFailure { err ->
                _state.update { it.copy(isSaving = false, errorMessage = err.message ?: "Failed to update payment") }
            }
        }
    }

    fun unlinkOrDeleteEntry(loanAccountId: Long, entryId: Long) {
        scope.launch {
            _state.update { it.copy(isSaving = true, errorMessage = null) }
            repository.deleteOrUnlinkLoanPayment(loanAccountId, entryId)
                .onSuccess {
                    _state.update { it.copy(isSaving = false, editingEntryAccountId = null, editingEntry = null) }
                }
                .onFailure { err ->
                    _state.update { it.copy(isSaving = false, errorMessage = err.message ?: "Failed to remove payment") }
                }
        }
    }

    fun saveAnnualResetOverride(
        accountId: Long,
        year: Int,
        override: LoanAnnualResetOverride?
    ) {
        val currentProfile = repository.accounts.value.firstOrNull { it.id == accountId }?.loanProfile ?: return
        val nextOverrides = currentProfile.annualResetOverrides.toMutableMap()
        if (override == null) {
            nextOverrides.remove(year.toString())
        } else {
            nextOverrides[year.toString()] = override
        }
        saveLoanProfile(
            accountId = accountId,
            profile = currentProfile.copy(annualResetOverrides = nextOverrides),
            autoMatch = null,
            onDone = { closeAnnualResetOverride() }
        )
    }

    suspend fun syncSavedAccountLoan(
        savedAccountId: Long,
        accountType: app.overbay.orbit.data.model.AccountType,
        isProperty: Boolean,
        loanProfile: LoanProfile?,
        loanAutoMatch: LoanAutoMatchConfig?,
        removeLoanProfile: Boolean
    ) {
        if (savedAccountId == 0L) return
        val isEligibleLoan = !isProperty && accountType in setOf(
            app.overbay.orbit.data.model.AccountType.LOAN,
            app.overbay.orbit.data.model.AccountType.MORTGAGE
        )
        if (removeLoanProfile || !isEligibleLoan) {
            val hasExisting = repository.accounts.value.firstOrNull { it.id == savedAccountId }?.loanProfile != null
            if (removeLoanProfile || hasExisting) {
                repository.deleteLoanProfile(savedAccountId)
            }
            return
        }
        if (loanProfile != null) {
            repository.saveLoanProfile(savedAccountId, loanProfile.copy(accountId = savedAccountId), loanAutoMatch)
        }
    }
}
