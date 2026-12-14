package app.overbay.orbit.ui.accounts

import app.overbay.orbit.data.model.Account
import app.overbay.orbit.data.model.BalanceRecord
import app.overbay.orbit.data.model.Category
import app.overbay.orbit.data.model.DashboardWidgetConfig
import app.overbay.orbit.data.model.HouseholdMember
import app.overbay.orbit.data.model.OrbitPreferences
import app.overbay.orbit.data.model.Transaction
import app.overbay.orbit.domain.AccountClosureCandidate
import app.overbay.orbit.domain.NetWorthSnapshot
import app.overbay.orbit.ui.accounts.cards.CardEditorDraft

internal data class AccountsDataBundle(
    val accounts: List<Account>,
    val transactions: List<Transaction>,
    val balanceRecords: List<BalanceRecord>,
    val categories: List<Category>,
    val householdMembers: List<HouseholdMember>,
    val preferences: OrbitPreferences
)

internal data class AccountsBaseComputedBundle(
    val accounts: List<Account>,
    val accountGroups: List<AccountGroupDisplay>,
    val snapshot: NetWorthSnapshot,
    val transactions: List<Transaction>,
    val balanceRecords: List<BalanceRecord>,
    val categoryMap: Map<Long, Category>,
    val householdMembers: List<HouseholdMember>,
    val showArchived: Boolean,
    val mhaEnabled: Boolean,
    val rewardsToolsEnabled: Boolean,
    val cardRewardsToolsPref: Boolean?,
    val cardPerksWidgets: List<DashboardWidgetConfig>,
    val closureCandidates: List<AccountClosureCandidate>
)

internal data class AccountsSheetBundle(
    val editingAccount: Account?,
    val showEditorSheet: Boolean,
    val cardEditorDraft: CardEditorDraft?
)

internal data class AccountsActionBundle(
    val selectedAccountId: Long?,
    val mergingAccount: Account?,
    val showMergeDialog: Boolean,
    val historyAccount: Account?,
    val showHistorySheet: Boolean
)

internal data class AddRecordBundle(
    val showAddRecordDialog: Boolean,
    val addRecordAccount: Account?,
    val activeDetailTab: AccountDetailTab = AccountDetailTab.TRANSACTIONS
)

internal data class SyncReorderBundle(
    val syncing: Boolean,
    val err: String?,
    val isReorderMode: Boolean
)
