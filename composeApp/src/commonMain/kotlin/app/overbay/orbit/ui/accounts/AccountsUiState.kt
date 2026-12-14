package app.overbay.orbit.ui.accounts

import app.overbay.orbit.data.model.Account
import app.overbay.orbit.data.model.BalanceRecord
import app.overbay.orbit.data.model.Category
import app.overbay.orbit.data.model.CreditCardProfile
import app.overbay.orbit.data.model.DashboardWidgetConfig
import app.overbay.orbit.data.model.HouseholdMember
import app.overbay.orbit.data.model.OrbitPreferences
import app.overbay.orbit.data.model.Transaction
import app.overbay.orbit.domain.AccountClosureCandidate
import app.overbay.orbit.domain.AccountClosureResolution
import app.overbay.orbit.domain.CardCycleStatus
import app.overbay.orbit.domain.CardHistorySummary
import app.overbay.orbit.domain.Cents
import app.overbay.orbit.domain.CreditCardPortfolioSummary
import app.overbay.orbit.domain.CreditCardStrategyEngine
import app.overbay.orbit.domain.HouseholdCreditSummary
import app.overbay.orbit.domain.LocalDateUtils
import app.overbay.orbit.domain.RealEstatePropertyEngine
import app.overbay.orbit.domain.RealEstatePropertyUnit
import app.overbay.orbit.ui.accounts.cards.CardEditorDraft
import app.overbay.orbit.ui.accounts.loans.LoanDetailSnapshot
import kotlinx.datetime.LocalDate

enum class AccountTypeCategory(val displayName: String) {
    CASH_AND_CHECKING("Cash & Checking"),
    CREDIT_CARDS("Credit Cards"),
    INVESTMENTS("Investments"),
    REAL_ESTATE("Real Estate"),
    LOANS("Loans & Mortgages"),
    OTHER("Other")
}

data class AccountGroupDisplay(
    val category: AccountTypeCategory,
    val title: String,
    val accounts: List<Account>,
    val totalCents: Cents,
    val propertyUnits: List<RealEstatePropertyUnit> = emptyList()
)

enum class AccountDetailTab(val label: String) {
    TRANSACTIONS("Transactions"),
    BALANCE_HISTORY("Balance History")
}

data class PerkUsageTarget(
    val accountId: Long,
    val benefitId: String,
    val title: String = "",
    val periodLabel: String = "",
    val valueCents: Cents = 0L,
    val initialUsedCents: Cents = 0L
)

data class AccountsUiState(
    val accounts: List<Account> = emptyList(),
    val accountGroups: List<AccountGroupDisplay> = emptyList(),
    val totalAssetsCents: Cents = 0L,
    val totalLiabilitiesCents: Cents = 0L,
    val netWorthCents: Cents = 0L,
    val cashCents: Cents = 0L,
    val creditCardCents: Cents = 0L,
    val investmentsCents: Cents = 0L,
    val showArchived: Boolean = false,
    val isReorderMode: Boolean = false,
    val selectedAccountId: Long? = null,
    val selectedAccountTransactions: List<Transaction> = emptyList(),
    val selectedLoanDetail: LoanDetailSnapshot? = null,
    val activeDetailTab: AccountDetailTab = AccountDetailTab.TRANSACTIONS,
    val categoryMap: Map<Long, Category> = emptyMap(),
    val editingAccount: Account? = null,
    val showEditorSheet: Boolean = false,
    val cardEditorDraft: CardEditorDraft? = null,
    val householdMembers: List<HouseholdMember> = emptyList(),
    val mergingAccount: Account? = null,
    val showMergeDialog: Boolean = false,
    val historyAccount: Account? = null,
    val showHistorySheet: Boolean = false,
    val historyBalanceRecords: List<BalanceRecord> = emptyList(),
    val historyChangedBalanceRecords: List<BalanceRecord> = emptyList(),
    val showAllBalanceSnapshots: Boolean = false,
    val showAddRecordDialog: Boolean = false,
    val addRecordAccount: Account? = null,
    val isPhoneViewingDetail: Boolean = false,
    val deleteConfirmAccountId: Long? = null,
    val deleteWarning524Date: String? = null,
    val deleteBlockedAccount: Account? = null,
    val deleteBlockedTransactionCount: Int = 0,
    val isSyncing: Boolean = false,
    val syncErrorMessage: String? = null,
    val isLoading: Boolean = false,
    val mhaEnabled: Boolean = false,
    val rewardsToolsEnabled: Boolean = false,
    val cardRewardsToolsPref: Boolean? = null,
    val todayDate: LocalDate = LocalDateUtils.todayLocalDate(),
    val perkUsageTarget: PerkUsageTarget? = null,
    val selectedCardPlayer: String = CreditCardStrategyEngine.ALL_PLAYERS,
    val cardPortfolioSummary: CreditCardPortfolioSummary = CreditCardPortfolioSummary(),
    val cardHistorySummary: CardHistorySummary = CardHistorySummary(),
    val householdCredit: HouseholdCreditSummary? = null,
    val cardCycles: List<CardCycleStatus> = emptyList(),
    val feesAhead: List<AnnualFeeCardItem> = emptyList(),
    val missingBillingDatesCount: Int = 0,
    val playerScopedHub: PlayerScopedCreditHub = PlayerScopedCreditHub(),
    val showUsedPerks: Boolean = false,
    val showCardPerksCustomize: Boolean = false,
    val perkPeriodFilter: PerkPeriodFilter = PerkPeriodFilter.ALL,
    val cardHistoryFilter: CardHistoryFilter = CardHistoryFilter.ALL,
    val showClosedCardsInHistory: Boolean = false,
    val detailPerksExpandedOverrides: Map<Long, Boolean> = emptyMap(),
    val whichCardQuery: String = "",
    val chase524SelectedHolderKey: String? = null,
    val lastPerkUndoEvent: PerkToggleUndoEvent? = null,
    val logoFinderAccount: Account? = null,
    val cardPerksWidgets: List<DashboardWidgetConfig> = OrbitPreferences.defaultCardPerksWidgets(),
    val closureCandidates: List<AccountClosureCandidate> = emptyList(),
    val activeClosurePrompt: AccountClosureCandidate? = null,
    val selectedClosureResolution: AccountClosureResolution? = null,
    val closureErrorMessage: String? = null,
    val isResolvingClosure: Boolean = false
) {
    val selectedAccount: Account?
        get() = accounts.find { it.id == selectedAccountId }

    val availablePropertyAnchors: List<Account>
        get() = accounts.filter { !it.isArchived && RealEstatePropertyEngine.isPropertyAnchor(it) }

    val closureCandidateAccountIds: Set<Long>
        get() = closureCandidates.map { it.account.id }.toSet()

    val showCardProfileSheet: Boolean
        get() = cardEditorDraft != null

    val editingCardProfile: CreditCardProfile?
        get() = cardEditorDraft?.toProfile() ?: cardEditorDraft?.originalProfile

    val cardProfileAccountId: Long?
        get() = cardEditorDraft?.accountId

    val displayedBalanceRecords: List<BalanceRecord>
        get() = if (showAllBalanceSnapshots) historyBalanceRecords else historyChangedBalanceRecords

    val unchangedBalanceSnapshotCount: Int
        get() = (historyBalanceRecords.size - historyChangedBalanceRecords.size).coerceAtLeast(0)

    val isCardPlayerScoped: Boolean
        get() = selectedCardPlayer != CreditCardStrategyEngine.ALL_PLAYERS

    val usePlayerScopedHub: Boolean
        get() = isCardPlayerScoped ||
            playerScopedHub.walletAccountIds.isNotEmpty() ||
            playerScopedHub.cardCycles.isNotEmpty()

    val effectiveHouseholdCredit: HouseholdCreditSummary?
        get() = if (usePlayerScopedHub) playerScopedHub.householdCredit else householdCredit

    val effectiveCardCycles: List<CardCycleStatus>
        get() = if (usePlayerScopedHub) playerScopedHub.cardCycles else cardCycles

    val effectiveFeesAhead: List<AnnualFeeCardItem>
        get() = if (usePlayerScopedHub) playerScopedHub.feesAhead else feesAhead
}
