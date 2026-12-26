package app.overbay.orbit.domain

import app.overbay.orbit.data.model.Account
import app.overbay.orbit.data.model.AccountType
import app.overbay.orbit.data.model.EditSource
import app.overbay.orbit.data.model.Goal
import app.overbay.orbit.data.model.GoalAllocation
import app.overbay.orbit.data.model.GoalAllocationType
import app.overbay.orbit.data.model.RecurrenceRule
import app.overbay.orbit.data.model.RuleAction
import app.overbay.orbit.data.model.RuleActionType
import app.overbay.orbit.data.model.RuleCondition
import app.overbay.orbit.data.model.RuleConditionField
import app.overbay.orbit.data.model.RuleOperator
import app.overbay.orbit.data.model.Transaction
import app.overbay.orbit.data.model.TransactionRule
import app.overbay.orbit.data.model.UpcomingItem
import app.overbay.orbit.data.OrbitRepository
import app.overbay.orbit.data.exportBackupJsonImpl
import app.overbay.orbit.data.setTransactionIgnored
import app.overbay.orbit.util.PlatformStorage
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class BugHuntPhase2RegressionTest {

    @Test
    fun netWorthEngine_treatsPositiveCreditAndLoanBalancesAsLiabilities() {
        val credit = Account(id = 1L, name = "Visa", type = AccountType.CREDIT, currentBalanceCents = 25000L)
        val loan = Account(id = 2L, name = "Auto Loan", type = AccountType.LOAN, currentBalanceCents = 1500000L)
        assertEquals(-25000L, NetWorthEngine.accountContributionCents(credit, credit.currentBalanceCents))
        assertEquals(-1500000L, NetWorthEngine.accountContributionCents(loan, loan.currentBalanceCents))
        val snap = NetWorthEngine.computeCurrentSnapshot(listOf(credit, loan))
        assertEquals(0L, snap.totalAssetsCents)
        assertEquals(1525000L, snap.totalLiabilitiesCents)
        assertEquals(-1525000L, snap.netWorthCents)
    }

    @Test
    fun housingCalculator_handlesExtremeRatesAndTermsWithoutNaN() {
        val hugeTerm = HousingCalculatorEngine.calculateMonthlyMortgagePayment(
            principalCents = 400000_00L,
            annualRatePercent = 6.5,
            loanTermYears = 10_000
        )
        assertTrue(hugeTerm > 0L)

        val hugeRate = HousingCalculatorEngine.calculateMonthlyMortgagePayment(
            principalCents = 400000_00L,
            annualRatePercent = 99_999.0,
            loanTermYears = 30
        )
        assertTrue(hugeRate > 0L)
    }

    @Test
    fun resetTransaction_reappliesRulesAndSetIgnoredSyncsManualBalance() = runBlocking {
        val storage = PlatformStorage()
        storage.clear()
        val repo = OrbitRepository(storage)
        repo.saveAccount(Account(id = 1L, name = "Checking", type = AccountType.CHECKING, isManual = true, currentBalanceCents = 1000_00L))
        repo.saveRule(
            TransactionRule(
                id = 10L,
                name = "Rename Coffee",
                conditions = listOf(RuleCondition(RuleConditionField.MERCHANT, RuleOperator.CONTAINS, "coffee")),
                actions = listOf(RuleAction(RuleActionType.RENAME_MERCHANT, "Local Cafe")),
                enabled = true
            )
        )
        repo.saveTransaction(
            Transaction(
                id = 1L,
                accountId = 1L,
                originalDate = "2026-05-01",
                originalMerchant = "Corner Coffee",
                originalAmountCents = -100_00L,
                editedMerchant = "Custom",
                editedMerchantSource = "user",
                editSource = EditSource.USER
            )
        )
        repo.resetTransaction(1L)
        val afterReset = repo.transactions.value.single { it.id == 1L }
        assertEquals("Local Cafe", afterReset.effectiveMerchant)
        assertEquals("rule:10", afterReset.editedMerchantSource)

        val balBefore = repo.accounts.value.single { it.id == 1L }.currentBalanceCents
        repo.setTransactionIgnored(1L, true)
        val balAfter = repo.accounts.value.single { it.id == 1L }.currentBalanceCents
        assertEquals(balBefore + 100_00L, balAfter)
    }

    @Test
    fun upcomingEngine_clampsRuleDatesToNextDateAndAdvancesSparseFifthWeekday() {
        val rule = RecurrenceRule.MonthWeekdays(ordinals = listOf(5), weekdays = listOf(1)) // 5th Monday
        val item = UpcomingItem(
            id = 1L,
            name = "Sparse Bill",
            amountCents = 5000L,
            nextDate = "2026-05-15",
            recurrenceRule = rule
        )
        val dates = UpcomingEngine.generateDates(item, "2026-01-01", "2026-05-14")
        assertTrue(dates.isEmpty())

        val advanced = UpcomingScheduleHelper.advanceRecurrence(
            item.copy(nextDate = "2026-03-30"),
            fromDate = "2026-03-30"
        )
        assertEquals("2026-06-29", advanced)
    }

    @Test
    fun goalAllocationEngine_detectsSingleGoalDuplicateAccountOverAllocation() {
        val acct = Account(id = 1L, name = "Checking", type = AccountType.CHECKING, currentBalanceCents = 1000_00L)
        val goal = Goal(
            id = 1L,
            name = "Emergency",
            targetAmountCents = 2000_00L,
            allocations = listOf(
                GoalAllocation(id = 1L, goalId = 1L, accountId = 1L, allocationType = GoalAllocationType.PERCENT, allocationPercent = 60.0),
                GoalAllocation(id = 2L, goalId = 1L, accountId = 1L, allocationType = GoalAllocationType.PERCENT, allocationPercent = 60.0)
            )
        )
        val conflicts = GoalAllocationEngine.detectConflicts(goal, emptyList(), listOf(acct))
        assertEquals(1, conflicts.size)
        val resolved = GoalAllocationEngine.resolveGoalAmountCents(goal, listOf(goal), listOf(acct))
        assertEquals(1000_00L, resolved)
    }

    @Test
    fun exportBackupJson_redactsSimpleFinToken() = runBlocking {
        val storage = PlatformStorage()
        storage.clear()
        val repo = OrbitRepository(storage)
        repo.updatePreferences(repo.preferences.value.copy(simpleFinToken = "https://user:secret@bridge.simplefin.org/api"))
        val exported = repo.exportBackupJsonImpl()
        assertFalse(exported.contains("secret"))
        assertFalse(exported.contains("bridge.simplefin.org"))
    }
}
