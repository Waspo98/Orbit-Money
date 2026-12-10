package app.overbay.orbit.ui.dashboard

import app.overbay.orbit.data.OrbitRepository
import app.overbay.orbit.data.model.Account
import app.overbay.orbit.data.model.AccountType
import app.overbay.orbit.data.model.BudgetPaceStatus
import app.overbay.orbit.data.model.DashboardWidgetConfig
import app.overbay.orbit.data.model.OrbitPreferences
import app.overbay.orbit.data.model.RecurrenceFrequency
import app.overbay.orbit.data.model.RuleAction
import app.overbay.orbit.data.model.RuleActionType
import app.overbay.orbit.data.model.RuleCondition
import app.overbay.orbit.data.model.RuleConditionField
import app.overbay.orbit.data.model.RuleOperator
import app.overbay.orbit.data.model.Transaction
import app.overbay.orbit.data.model.TransactionRule
import app.overbay.orbit.data.model.UpcomingDirection
import app.overbay.orbit.data.model.UpcomingItem
import app.overbay.orbit.data.model.UpcomingKind
import app.overbay.orbit.data.model.UpcomingStatus
import app.overbay.orbit.domain.DemoSeedGenerator
import app.overbay.orbit.domain.LocalDateUtils
import app.overbay.orbit.data.model.Category
import app.overbay.orbit.data.model.EditSource
import app.overbay.orbit.data.model.Goal
import app.overbay.orbit.util.PlatformStorage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
class DashboardViewModelTest {

    private val testDispatcher = StandardTestDispatcher()
    private lateinit var storage: PlatformStorage
    private lateinit var repository: OrbitRepository
    private lateinit var viewModel: DashboardViewModel

    @BeforeTest
    fun setUp() = runTest(testDispatcher) {
        Dispatchers.setMain(testDispatcher)
        storage = PlatformStorage()
        storage.clear()
        repository = OrbitRepository(storage)
        repository.initialize()
        viewModel = DashboardViewModel(repository, testDispatcher)
    }

    @AfterTest
    fun tearDown() {
        Dispatchers.resetMain()
        storage.clear()
    }

    @Test
    fun testDefaultCardConfiguration_emitsTopFiveCardsInOrderAndSingleColumnDefaults() = runTest(testDispatcher) {
        val collectJob = launch(testDispatcher) {
            viewModel.uiState.collect {}
        }
        testScheduler.advanceUntilIdle()

        val state = viewModel.uiState.value
        val expectedTopFive = listOf(
            DashboardCardType.ACCOUNTS_OVERVIEW,
            DashboardCardType.RECENT_TRANSACTIONS,
            DashboardCardType.CATEGORIZE_RECENT,
            DashboardCardType.SUBSCRIPTIONS,
            DashboardCardType.RETIREMENT_SNAPSHOT
        )
        assertEquals(expectedTopFive, state.visibleCards, "Must show the top 5 cards in exact default order")

        val configs = state.customization.cardConfigs
        assertEquals(15, configs.size)
        assertTrue(configs.all { it.wideSpan == 1 }, "All dashboard widgets must default to 1 column")
        assertEquals(expectedTopFive, configs.take(5).map { it.type })
        assertTrue(configs.take(5).all { it.isVisible })
        assertTrue(configs.drop(5).none { it.isVisible })

        val prefDefaults = OrbitPreferences.defaultDashboardWidgets()
        assertEquals(configs.map { it.type.widgetId }, prefDefaults.map { it.widgetId })
        assertEquals(configs.map { it.isVisible }, prefDefaults.map { it.isVisible })
        assertEquals(configs.map { it.wideSpan }, prefDefaults.map { it.wideSpan })
        assertEquals(
            DashboardCardType.entries.sortedBy { it.defaultSortOrder }.map { it.widgetId },
            prefDefaults.map { it.widgetId }
        )
        assertEquals(
            DashboardCardType.entries.sortedBy { it.defaultSortOrder }.map { it.defaultVisible },
            prefDefaults.map { it.isVisible }
        )
        assertTrue(DashboardCardType.entries.all { it.defaultWideSpan == 1 })

        collectJob.cancel()
    }

    @Test
    fun testEmptySnapshot_rendersGracefulZeroMetricsWithoutCrash() = runTest(testDispatcher) {
        val collectJob = launch(testDispatcher) {
            viewModel.uiState.collect {}
        }
        testScheduler.advanceUntilIdle()

        val state = viewModel.uiState.value
        assertFalse(state.isLoading)
        assertEquals(0L, state.cashflow.netCents)
        assertEquals(0.0, state.cashflow.savingsRatePercent)
        assertEquals(0L, state.budgetPulse.totalBudgetedCents)
        assertEquals(BudgetPaceStatus.NO_BUDGET, state.budgetPulse.paceStatus)
        assertTrue(state.upcoming.items.isEmpty())
        assertTrue(state.recentTransactions.transactions.isEmpty())
        assertEquals(0L, state.accounts.totalNetWorthCents)

        collectJob.cancel()
    }

    @Test
    fun testPeriodNavigation_previousAndNextMonth() = runTest(testDispatcher) {
        val collectJob = launch(testDispatcher) {
            viewModel.uiState.collect {}
        }
        testScheduler.advanceUntilIdle()

        val initialMonth = viewModel.uiState.value.selectedMonth
        assertTrue(viewModel.uiState.value.cashflow.isCurrentMonth)
        assertFalse(viewModel.uiState.value.cashflow.canGoNextMonth)

        // Navigate to previous month
        viewModel.onPreviousMonth()
        testScheduler.advanceUntilIdle()

        val prevMonth = viewModel.uiState.value.selectedMonth
        val expectedPrev = LocalDateUtils.addMonthsToYearMonth(initialMonth, -1)
        assertEquals(expectedPrev, prevMonth)
        assertFalse(viewModel.uiState.value.cashflow.isCurrentMonth)
        assertTrue(viewModel.uiState.value.cashflow.canGoNextMonth)

        // Navigate back to current month
        viewModel.onNextMonth()
        testScheduler.advanceUntilIdle()

        assertEquals(initialMonth, viewModel.uiState.value.selectedMonth)
        assertTrue(viewModel.uiState.value.cashflow.isCurrentMonth)

        // Attempting to navigate past current month is rejected
        viewModel.onNextMonth()
        testScheduler.advanceUntilIdle()
        assertEquals(initialMonth, viewModel.uiState.value.selectedMonth)

        collectJob.cancel()
    }

    @Test
    fun testCardVisibilityToggle_updatesPreferencesAndVisibleCards() = runTest(testDispatcher) {
        val collectJob = launch(testDispatcher) {
            viewModel.uiState.collect {}
        }
        testScheduler.advanceUntilIdle()

        // Show CASHFLOW_HERO (toggled off by default)
        viewModel.toggleCardVisibility(DashboardCardType.CASHFLOW_HERO, isVisible = true)
        testScheduler.advanceUntilIdle()

        val state = viewModel.uiState.value
        assertTrue(state.visibleCards.contains(DashboardCardType.CASHFLOW_HERO))
        assertEquals(6, state.visibleCards.size)

        // Hide CASHFLOW_HERO again
        viewModel.toggleCardVisibility(DashboardCardType.CASHFLOW_HERO, isVisible = false)
        testScheduler.advanceUntilIdle()

        assertFalse(viewModel.uiState.value.visibleCards.contains(DashboardCardType.CASHFLOW_HERO))
        assertEquals(5, viewModel.uiState.value.visibleCards.size)

        // Hide a default-visible card and restore it
        viewModel.toggleCardVisibility(DashboardCardType.RETIREMENT_SNAPSHOT, isVisible = false)
        testScheduler.advanceUntilIdle()
        assertFalse(viewModel.uiState.value.visibleCards.contains(DashboardCardType.RETIREMENT_SNAPSHOT))
        assertEquals(4, viewModel.uiState.value.visibleCards.size)

        viewModel.toggleCardVisibility(DashboardCardType.RETIREMENT_SNAPSHOT, isVisible = true)
        testScheduler.advanceUntilIdle()
        assertTrue(viewModel.uiState.value.visibleCards.contains(DashboardCardType.RETIREMENT_SNAPSHOT))
        assertEquals(5, viewModel.uiState.value.visibleCards.size)

        collectJob.cancel()
    }

    @Test
    fun testCardReorder_movesPosition() = runTest(testDispatcher) {
        val collectJob = launch(testDispatcher) {
            viewModel.uiState.collect {}
        }
        testScheduler.advanceUntilIdle()

        // Move item 0 (ACCOUNTS_OVERVIEW) to index 1
        viewModel.moveCard(0, 1)
        testScheduler.advanceUntilIdle()

        val updatedCards = viewModel.uiState.value.visibleCards
        assertEquals(DashboardCardType.RECENT_TRANSACTIONS, updatedCards[0])
        assertEquals(DashboardCardType.ACCOUNTS_OVERVIEW, updatedCards[1])

        // Reset to default
        viewModel.resetCardsToDefault()
        testScheduler.advanceUntilIdle()

        assertEquals(DashboardCardType.ACCOUNTS_OVERVIEW, viewModel.uiState.value.visibleCards[0])
        assertEquals(DashboardCardType.RECENT_TRANSACTIONS, viewModel.uiState.value.visibleCards[1])

        collectJob.cancel()
    }

    @Test
    fun testMarkUpcomingPaid_createsTransactionAndAdvancesDate() = runTest(testDispatcher) {
        // Seed an upcoming bill
        val upcomingItem = UpcomingItem(
            id = 42L,
            name = "Fiber Internet",
            merchant = "Fiber ISP",
            amountCents = 7500L,
            kind = UpcomingKind.BILL,
            direction = "expense",
            frequencyType = RecurrenceFrequency.MONTHLY,
            nextDate = "2026-05-01",
            status = UpcomingStatus.ACTIVE
        )
        repository.saveUpcoming(upcomingItem)
        repository.saveAccount(Account(id = 1L, name = "Primary Checking", type = AccountType.CHECKING))

        val collectJob = launch(testDispatcher) {
            viewModel.uiState.collect {}
        }
        testScheduler.advanceUntilIdle()

        // Mark bill paid for 2026-05-01
        viewModel.markUpcomingPaid(42L, "2026-05-01")
        testScheduler.advanceUntilIdle()

        // A new transaction should have been generated
        val txns = repository.transactions.value
        val paidTxn = txns.find { it.originalMerchant == "Fiber ISP" }
        assertTrue(paidTxn != null, "Reconciled transaction must be created in repository")
        assertEquals(-7500L, paidTxn.originalAmountCents)
        assertEquals("2026-05-01", paidTxn.originalDate)
        assertEquals("upcoming_reconcile", paidTxn.source)

        // The upcoming item nextDate should have been advanced by 1 month
        val updatedUpcoming = repository.upcomingItems.value.find { it.id == 42L }
        assertTrue(updatedUpcoming != null)
        assertEquals("2026-06-01", updatedUpcoming.nextDate)

        collectJob.cancel()
    }

    @Test
    fun testConfigurationChange_stateSurvivesRotationWithinTimeout() = runTest(testDispatcher) {
        val firstCollectJob = launch(testDispatcher) {
            viewModel.uiState.collect {}
        }
        testScheduler.advanceUntilIdle()

        assertFalse(viewModel.uiState.value.isLoading)
        val capturedState = viewModel.uiState.value

        // Cancel collector simulating rotation onDestroy
        firstCollectJob.cancel()
        testScheduler.advanceTimeBy(2000)

        // State remains available synchronously
        assertEquals(capturedState, viewModel.uiState.value)

        // New collector attaches simulating onCreate
        val secondCollectJob = launch(testDispatcher) {
            viewModel.uiState.collect {}
        }
        testScheduler.advanceUntilIdle()

        assertFalse(viewModel.uiState.value.isLoading)
        assertEquals(capturedState, viewModel.uiState.value)

        secondCollectJob.cancel()
    }

    @Test
    fun testCardCustomization_atomicMutationsAndBoundaryHandling() = runTest(testDispatcher) {
        val collectJob = launch(testDispatcher) {
            viewModel.uiState.collect {}
        }
        testScheduler.advanceUntilIdle()

        // Boundary: moving out-of-bounds is a no-op
        val firstCard = viewModel.uiState.value.visibleCards.first()
        viewModel.moveCard(0, -1)
        testScheduler.advanceUntilIdle()
        assertEquals(firstCard, viewModel.uiState.value.visibleCards.first())

        val lastIndex = viewModel.uiState.value.customization.cardConfigs.lastIndex
        val lastCard = viewModel.uiState.value.visibleCards.last()
        viewModel.moveCard(lastIndex, lastIndex + 1)
        testScheduler.advanceUntilIdle()
        assertEquals(lastCard, viewModel.uiState.value.visibleCards.last())

        // Drag first card to index 1: swaps positions with second card
        viewModel.moveCard(0, 1)
        testScheduler.advanceUntilIdle()
        assertEquals(firstCard, viewModel.uiState.value.visibleCards[1])

        val prefs = repository.preferences.value.dashboardWidgets.sortedBy { it.sortOrder }
        assertEquals(firstCard.widgetId, prefs[1].widgetId)

        // Hide two default-visible cards and show one hidden card
        viewModel.toggleCardVisibility(DashboardCardType.RECENT_TRANSACTIONS, isVisible = false)
        viewModel.toggleCardVisibility(DashboardCardType.RETIREMENT_SNAPSHOT, isVisible = false)
        viewModel.toggleCardVisibility(DashboardCardType.BUDGET_PULSE, isVisible = true)
        testScheduler.advanceUntilIdle()

        val visible = viewModel.uiState.value.visibleCards
        assertEquals(4, visible.size)
        assertFalse(visible.contains(DashboardCardType.RECENT_TRANSACTIONS))
        assertFalse(visible.contains(DashboardCardType.RETIREMENT_SNAPSHOT))
        assertTrue(visible.contains(DashboardCardType.BUDGET_PULSE))

        // Card configs in customization state still contain all 15 items
        val configs = viewModel.uiState.value.customization.cardConfigs
        assertEquals(15, configs.size)
        assertFalse(configs.first { it.type == DashboardCardType.RECENT_TRANSACTIONS }.isVisible)
        assertFalse(configs.first { it.type == DashboardCardType.RETIREMENT_SNAPSHOT }.isVisible)
        assertTrue(configs.first { it.type == DashboardCardType.BUDGET_PULSE }.isVisible)

        // Reset to default
        viewModel.resetCardsToDefault()
        testScheduler.advanceUntilIdle()
        assertEquals(5, viewModel.uiState.value.visibleCards.size)
        assertTrue(viewModel.uiState.value.visibleCards.contains(DashboardCardType.RECENT_TRANSACTIONS))
        assertTrue(viewModel.uiState.value.visibleCards.contains(DashboardCardType.RETIREMENT_SNAPSHOT))
        assertFalse(viewModel.uiState.value.visibleCards.contains(DashboardCardType.BUDGET_PULSE))

        collectJob.cancel()
    }

    @Test
    fun testFinancialCalculations_cashflowAndBudgetAndAccountsAndGoals() = runTest(testDispatcher) {
        val currentMonth = LocalDateUtils.currentYearMonth()
        val priorMonth = LocalDateUtils.addMonthsToYearMonth(currentMonth, -1)

        repository.saveAccount(Account(id = 1L, name = "Checking", type = AccountType.CHECKING, currentBalanceCents = 5000_00L))
        repository.saveAccount(Account(id = 2L, name = "Credit Card", type = AccountType.CREDIT, currentBalanceCents = -1500_00L))
        repository.saveAccount(Account(id = 3L, name = "Brokerage", type = AccountType.INVESTMENT, currentBalanceCents = 20000_00L))
        repository.saveAccount(Account(id = 4L, name = "Archived Old", type = AccountType.CHECKING, currentBalanceCents = 100_00L, isArchived = true))

        repository.saveCategory(Category(id = 10L, name = "Income Cat", isIncome = true, isTransfer = false))
        repository.saveCategory(Category(id = 20L, name = "Groceries", isIncome = false, isTransfer = false))
        repository.saveCategory(Category(id = 30L, name = "Transfer Cat", isIncome = false, isTransfer = true))
        repository.saveBudget(categoryId = 20L, amountCents = 800_00L)

        // Current month transactions
        repository.saveTransaction(Transaction(id = 1L, accountId = 1L, originalDate = "$currentMonth-05", originalMerchant = "Employer", originalAmountCents = 4000_00L, originalCategoryId = 10L))
        repository.saveTransaction(Transaction(id = 2L, accountId = 1L, originalDate = "$currentMonth-10", originalMerchant = "Supermarket", originalAmountCents = -720_00L, originalCategoryId = 20L))
        repository.saveTransaction(Transaction(id = 3L, accountId = 1L, originalDate = "$currentMonth-12", originalMerchant = "Transfer", originalAmountCents = 1000_00L, originalCategoryId = 30L, editedIsTransfer = true))
        repository.saveTransaction(Transaction(id = 4L, accountId = 1L, originalDate = "$currentMonth-15", originalMerchant = "Reimbursed", originalAmountCents = -200_00L, originalCategoryId = 20L, editedIsIgnored = true))

        // Prior month transactions
        repository.saveTransaction(Transaction(id = 5L, accountId = 1L, originalDate = "$priorMonth-05", originalMerchant = "Employer", originalAmountCents = 4000_00L, originalCategoryId = 10L))
        repository.saveTransaction(Transaction(id = 6L, accountId = 1L, originalDate = "$priorMonth-10", originalMerchant = "Rent", originalAmountCents = -1000_00L, originalCategoryId = 20L))

        repository.saveGoal(Goal(id = 1L, name = "Emergency Fund", targetAmountCents = 10000_00L, currentAmountCents = 5000_00L))
        repository.saveGoal(Goal(id = 2L, name = "Vacation", targetAmountCents = 2000_00L, currentAmountCents = 2000_00L))

        val collectJob = launch(testDispatcher) {
            viewModel.uiState.collect {}
        }
        testScheduler.advanceUntilIdle()

        val state = viewModel.uiState.value

        // Cashflow assertions
        assertEquals(4000_00L, state.cashflow.incomeCents)
        assertEquals(720_00L, state.cashflow.expenseCents)
        assertEquals(3280_00L, state.cashflow.netCents)
        assertEquals(82.0, state.cashflow.savingsRatePercent)
        assertEquals(3000_00L, state.cashflow.priorMonthNetCents)
        val delta = state.cashflow.netDeltaPercent
        assertTrue(delta != null && delta > 9.3 && delta < 9.4)

        // Budget Pulse assertions
        assertEquals(800_00L, state.budgetPulse.totalBudgetedCents)
        assertEquals(720_00L, state.budgetPulse.totalSpentCents)
        assertEquals(80_00L, state.budgetPulse.remainingCents)
        assertEquals(0.90, state.budgetPulse.utilizationRatio)
        assertEquals(BudgetPaceStatus.WATCH, state.budgetPulse.paceStatus)

        // Accounts Overview assertions
        assertEquals(3, state.accounts.accountCount)
        assertEquals(23500_00L, state.accounts.totalNetWorthCents, "Archived accounts must be excluded from net worth")
        assertEquals(1500_00L, state.accounts.totalLiabilitiesCents)
        assertEquals(20000_00L, state.accounts.investmentsCents)

        // Goals Progress assertions
        assertEquals(1, state.goals.activeGoalsCount)
        assertEquals(1, state.goals.completedGoalsCount)
        assertEquals(7000_00L, state.goals.totalSavedCents)
        assertEquals(12000_00L, state.goals.totalTargetCents)

        collectJob.cancel()
    }

    @Test
    fun testUpcomingBills_14DayLookaheadFilteringAndStatus() = runTest(testDispatcher) {
        val todayIso = LocalDateUtils.todayIsoDate()
        val in3Days = LocalDateUtils.formatIsoDate(LocalDateUtils.addDays(LocalDateUtils.parseIsoDate(todayIso)!!, 3))
        val in10Days = LocalDateUtils.formatIsoDate(LocalDateUtils.addDays(LocalDateUtils.parseIsoDate(todayIso)!!, 10))
        val in20Days = LocalDateUtils.formatIsoDate(LocalDateUtils.addDays(LocalDateUtils.parseIsoDate(todayIso)!!, 20))

        repository.saveUpcoming(UpcomingItem(id = 1L, name = "Water Bill", amountCents = 4500L, kind = UpcomingKind.BILL, direction = "expense", frequencyType = RecurrenceFrequency.MONTHLY, nextDate = in3Days, status = UpcomingStatus.ACTIVE))
        repository.saveUpcoming(UpcomingItem(id = 2L, name = "Freelance Client", amountCents = 150000L, kind = UpcomingKind.INCOME, direction = "income", frequencyType = RecurrenceFrequency.MONTHLY, nextDate = in10Days, status = UpcomingStatus.ACTIVE))
        repository.saveUpcoming(UpcomingItem(id = 3L, name = "Insurance", amountCents = 12000L, kind = UpcomingKind.BILL, direction = "expense", frequencyType = RecurrenceFrequency.MONTHLY, nextDate = in20Days, status = UpcomingStatus.ACTIVE))
        repository.saveUpcoming(UpcomingItem(id = 4L, name = "Gym Membership", amountCents = 3000L, kind = UpcomingKind.BILL, direction = "expense", frequencyType = RecurrenceFrequency.MONTHLY, nextDate = in3Days, status = UpcomingStatus.PAUSED))

        val collectJob = launch(testDispatcher) {
            viewModel.uiState.collect {}
        }
        testScheduler.advanceUntilIdle()

        val upcoming = viewModel.uiState.value.upcoming
        assertEquals(2, upcoming.items.size)
        assertEquals("Water Bill", upcoming.items[0].name)
        assertTrue(upcoming.items[0].isDueSoon)
        assertEquals(4500L, upcoming.totalUpcomingOutflowCents)
        assertEquals(150000L, upcoming.totalUpcomingInflowCents)

        collectJob.cancel()
    }

    @Test
    fun testProvenancePreservation_markUpcomingPaid_expenseAndIncome() = runTest(testDispatcher) {
        repository.saveAccount(Account(id = 1L, name = "Primary Checking", type = AccountType.CHECKING))

        val billItem = UpcomingItem(
            id = 50L,
            name = "Power Co",
            merchant = "City Electric",
            amountCents = 8550L,
            kind = UpcomingKind.BILL,
            direction = "expense",
            frequencyType = RecurrenceFrequency.MONTHLY,
            nextDate = "2026-05-10",
            categoryId = 7L,
            status = UpcomingStatus.ACTIVE
        )
        val paycheckItem = UpcomingItem(
            id = 51L,
            name = "Company Payroll",
            merchant = "Acme Corp",
            amountCents = 250000L,
            kind = UpcomingKind.INCOME,
            direction = "income",
            frequencyType = RecurrenceFrequency.BIWEEKLY,
            nextDate = "2026-05-15",
            categoryId = 1L,
            status = UpcomingStatus.ACTIVE
        )
        repository.saveUpcoming(billItem)
        repository.saveUpcoming(paycheckItem)

        val collectJob = launch(testDispatcher) {
            viewModel.uiState.collect {}
        }
        testScheduler.advanceUntilIdle()

        // 1. Reconcile expense
        viewModel.markUpcomingPaid(50L, "2026-05-10")
        testScheduler.advanceUntilIdle()

        val billTxn = repository.transactions.value.find { it.originalMerchant == "City Electric" }
        assertTrue(billTxn != null)
        assertEquals(-8550L, billTxn.originalAmountCents)
        assertEquals("2026-05-10", billTxn.originalDate)
        assertEquals(7L, billTxn.originalCategoryId)
        assertEquals("upcoming_reconcile", billTxn.source)
        assertEquals(EditSource.SYSTEM, billTxn.editSource)
        assertEquals(null, billTxn.editedAmountCents)
        assertEquals(null, billTxn.editedMerchant)
        assertEquals(null, billTxn.editedDate)
        assertEquals(null, billTxn.editedCategoryId)

        val updatedBill = repository.upcomingItems.value.find { it.id == 50L }!!
        assertEquals("2026-06-10", updatedBill.nextDate)

        // 2. Reconcile income
        viewModel.markUpcomingPaid(51L, "2026-05-15")
        testScheduler.advanceUntilIdle()

        val incomeTxn = repository.transactions.value.find { it.originalMerchant == "Acme Corp" }
        assertTrue(incomeTxn != null)
        assertEquals(250000L, incomeTxn.originalAmountCents)
        assertEquals(EditSource.SYSTEM, incomeTxn.editSource)
        assertEquals(null, incomeTxn.editedAmountCents)

        val updatedPaycheck = repository.upcomingItems.value.find { it.id == 51L }!!
        assertEquals("2026-05-29", updatedPaycheck.nextDate)

        collectJob.cancel()
    }

    @Test
    fun testPeriodNavigation_pastMonthMarksMonthCompleteAndZeroDaysRemaining() = runTest(testDispatcher) {
        val currentMonth = LocalDateUtils.currentYearMonth()
        val pastMonth = LocalDateUtils.addMonthsToYearMonth(currentMonth, -2)

        repository.saveCategory(Category(id = 1L, name = "Groceries", isIncome = false, isTransfer = false))
        repository.saveBudget(categoryId = 1L, amountCents = 50000L)
        repository.saveTransaction(Transaction(id = 1L, accountId = 1L, originalDate = "$pastMonth-10", originalMerchant = "Market", originalAmountCents = -30000L, originalCategoryId = 1L))

        val collectJob = launch(testDispatcher) {
            viewModel.uiState.collect {}
        }
        testScheduler.advanceUntilIdle()

        viewModel.onPreviousMonth()
        viewModel.onPreviousMonth()
        testScheduler.advanceUntilIdle()

        val state = viewModel.uiState.value
        assertEquals(pastMonth, state.selectedMonth)
        assertFalse(state.cashflow.isCurrentMonth)
        assertTrue(state.cashflow.canGoNextMonth)

        assertEquals("Month complete", state.budgetPulse.dailySafeSpendDetail)
        assertEquals(0L, state.budgetPulse.dailySafeSpendCents)

        viewModel.onResetToCurrentMonth()
        testScheduler.advanceUntilIdle()

        assertEquals(currentMonth, viewModel.uiState.value.selectedMonth)
        assertTrue(viewModel.uiState.value.cashflow.isCurrentMonth)
        assertFalse(viewModel.uiState.value.cashflow.canGoNextMonth)

        collectJob.cancel()
    }

    @Test
    fun testRecentTransactions_sortingAndExclusions() = runTest(testDispatcher) {
        repository.saveAccount(Account(id = 1L, name = "Checking", type = AccountType.CHECKING))

        for (i in 1..12) {
            repository.saveTransaction(
                Transaction(
                    id = i.toLong(),
                    accountId = 1L,
                    originalDate = "2026-04-${i.toString().padStart(2, '0')}",
                    originalMerchant = "Store $i",
                    originalAmountCents = -(i * 1000L)
                )
            )
        }
        repository.saveTransaction(
            Transaction(
                id = 13L,
                accountId = 1L,
                originalDate = "2026-04-20",
                originalMerchant = "Store Ignored",
                originalAmountCents = -9000L,
                editedIsIgnored = true
            )
        )

        val collectJob = launch(testDispatcher) {
            viewModel.uiState.collect {}
        }
        testScheduler.advanceUntilIdle()

        val recents = viewModel.uiState.value.recentTransactions.transactions
        assertEquals(10, recents.size)
        assertFalse(recents.any { it.id == 13L })
        assertEquals("Store 12", recents[0].merchant)
        assertEquals("Store 3", recents[9].merchant)

        collectJob.cancel()
    }

    @Test
    fun testRecentTransactions_expandCategoryAndConfirmGuards() = runTest(testDispatcher) {
        repository.saveAccount(Account(id = 1L, name = "Chase Freedom (4083)", type = AccountType.CREDIT))
        repository.saveCategory(Category(id = 1L, name = "Dining", isIncome = false, isTransfer = false))
        repository.saveCategory(Category(id = 2L, name = "Groceries", isIncome = false, isTransfer = false))
        repository.saveTransaction(
            Transaction(
                id = 101L,
                accountId = 1L,
                originalDate = "2026-11-18",
                originalMerchant = "Domino's",
                originalAmountCents = -3805L,
                originalCategoryId = 1L
            )
        )

        val collectJob = launch(testDispatcher) {
            viewModel.uiState.collect {}
        }
        testScheduler.advanceUntilIdle()

        // Toggle expand open and closed
        viewModel.onAction(DashboardAction.ToggleExpandRecentTransaction(101L))
        testScheduler.advanceUntilIdle()
        assertEquals(101L, viewModel.uiState.value.recentTransactions.expandedTransactionId)

        viewModel.onAction(DashboardAction.ToggleExpandRecentTransaction(101L))
        testScheduler.advanceUntilIdle()
        assertNull(viewModel.uiState.value.recentTransactions.expandedTransactionId)

        viewModel.onAction(DashboardAction.ToggleExpandRecentTransaction(101L))
        viewModel.onAction(DashboardAction.OpenRecentCategoryPicker(101L))
        testScheduler.advanceUntilIdle()
        assertEquals(101L, viewModel.uiState.value.recentTransactions.categoryPickerTransaction?.id)

        // Assigning category preserves originalCategoryId
        viewModel.onAction(DashboardAction.SetRecentTransactionCategory(101L, 2L))
        testScheduler.advanceUntilIdle()
        assertNull(viewModel.uiState.value.recentTransactions.categoryPickerTransaction)
        val afterCatEdit = viewModel.uiState.value.recentTransactions.transactions.single()
        assertEquals(2L, afterCatEdit.categoryId)
        assertTrue(afterCatEdit.hasEdits)
        assertEquals(1L, afterCatEdit.transaction.originalCategoryId)

        // Clearing to Uncategorized (null) writes editedCategoryId = null without losing originalCategoryId
        viewModel.onAction(DashboardAction.SetRecentTransactionCategory(101L, null))
        testScheduler.advanceUntilIdle()
        val afterClear = viewModel.uiState.value.recentTransactions.transactions.single()
        assertNull(afterClear.categoryId)
        assertEquals(1L, afterClear.transaction.originalCategoryId)

        // Reset edits requires confirmation; dismiss makes no changes, confirm restores original category
        viewModel.onAction(
            DashboardAction.RequestRecentTransactionConfirm(
                101L,
                "Domino's",
                RecentTransactionConfirmKind.RESET_EDITS
            )
        )
        testScheduler.advanceUntilIdle()
        assertEquals(RecentTransactionConfirmKind.RESET_EDITS, viewModel.uiState.value.recentTransactions.pendingConfirm?.kind)

        viewModel.onAction(DashboardAction.DismissRecentTransactionConfirm)
        testScheduler.advanceUntilIdle()
        assertNull(viewModel.uiState.value.recentTransactions.pendingConfirm)
        assertNull(viewModel.uiState.value.recentTransactions.transactions.single().categoryId)

        viewModel.onAction(
            DashboardAction.RequestRecentTransactionConfirm(
                101L,
                "Domino's",
                RecentTransactionConfirmKind.RESET_EDITS
            )
        )
        viewModel.onAction(DashboardAction.ConfirmRecentTransactionAction)
        testScheduler.advanceUntilIdle()
        assertEquals(1L, viewModel.uiState.value.recentTransactions.transactions.single().categoryId)

        // Delete requires confirmation; dismiss keeps transaction, confirm deletes & collapses
        viewModel.onAction(
            DashboardAction.RequestRecentTransactionConfirm(
                101L,
                "Domino's",
                RecentTransactionConfirmKind.DELETE
            )
        )
        viewModel.onAction(DashboardAction.DismissRecentTransactionConfirm)
        testScheduler.advanceUntilIdle()
        assertEquals(1, viewModel.uiState.value.recentTransactions.transactions.size)

        viewModel.onAction(
            DashboardAction.RequestRecentTransactionConfirm(
                101L,
                "Domino's",
                RecentTransactionConfirmKind.DELETE
            )
        )
        viewModel.onAction(DashboardAction.ConfirmRecentTransactionAction)
        testScheduler.advanceUntilIdle()
        assertTrue(viewModel.uiState.value.recentTransactions.transactions.isEmpty())
        assertNull(viewModel.uiState.value.recentTransactions.expandedTransactionId)

        collectJob.cancel()
    }

    @Test
    fun testRecentTransactions_markRecurringCreatesUpcomingAndSurfacesErrors() = runTest(testDispatcher) {
        repository.saveAccount(Account(id = 1L, name = "Checking", type = AccountType.CHECKING))
        repository.saveCategory(Category(id = 1L, name = "Subscriptions", isIncome = false, isTransfer = false))
        repository.saveTransaction(
            Transaction(
                id = 201L,
                accountId = 1L,
                originalDate = "2026-11-18",
                originalMerchant = "Spotify",
                originalAmountCents = -1199L,
                originalCategoryId = 1L
            )
        )

        val collectJob = launch(testDispatcher) {
            viewModel.uiState.collect {}
        }
        testScheduler.advanceUntilIdle()

        viewModel.onAction(
            DashboardAction.RequestRecentTransactionConfirm(
                201L,
                "Spotify",
                RecentTransactionConfirmKind.MARK_RECURRING
            )
        )
        viewModel.onAction(DashboardAction.ConfirmRecentTransactionAction)
        testScheduler.advanceUntilIdle()

        assertNull(viewModel.uiState.value.recentTransactions.actionErrorMessage)
        assertEquals(1, repository.upcomingItems.value.size)
        assertEquals("Spotify", repository.upcomingItems.value.single().merchant)

        // Confirming MARK_RECURRING for a missing transaction surfaces actionErrorMessage and dismiss clears it
        viewModel.onAction(
            DashboardAction.RequestRecentTransactionConfirm(
                999L,
                "Ghost",
                RecentTransactionConfirmKind.MARK_RECURRING
            )
        )
        viewModel.onAction(DashboardAction.ConfirmRecentTransactionAction)
        testScheduler.advanceUntilIdle()

        assertTrue(!viewModel.uiState.value.recentTransactions.actionErrorMessage.isNullOrBlank())

        viewModel.onAction(DashboardAction.DismissRecentTransactionError)
        testScheduler.advanceUntilIdle()
        assertNull(viewModel.uiState.value.recentTransactions.actionErrorMessage)

        collectJob.cancel()
    }

    @Test
    fun testLocalDateUtils_formatRecentCompactDate() {
        val today = LocalDateUtils.parseIsoDate("2026-11-21")!!
        val yesterday = LocalDateUtils.parseIsoDate("2026-11-20")!!
        val sameYear = LocalDateUtils.parseIsoDate("2026-11-18")!!
        val priorYear = LocalDateUtils.parseIsoDate("2025-12-31")!!

        assertEquals("Today", LocalDateUtils.formatRecentCompactDate(today, today))
        assertEquals("Yesterday", LocalDateUtils.formatRecentCompactDate(yesterday, today))
        assertEquals("Nov 18", LocalDateUtils.formatRecentCompactDate(sameYear, today))
        assertEquals("Dec 31, 2025", LocalDateUtils.formatRecentCompactDate(priorYear, today))
    }

    @Test
    fun testSubscriptionsAndGoalPace_filteringSortingAndMonthlyEstimates() = runTest(testDispatcher) {
        val today = LocalDateUtils.todayLocalDate()
        val futureGoalDate = LocalDateUtils.formatIsoDate(LocalDateUtils.addDays(today, 180))

        // Active monthly subscription ($15/mo), active yearly bill ($120/yr = $10/mo), and active income (excluded)
        repository.saveUpcoming(
            UpcomingItem(
                id = 1L,
                name = "Streaming",
                amountCents = 1500L,
                kind = UpcomingKind.SUBSCRIPTION,
                direction = "expense",
                frequencyType = RecurrenceFrequency.MONTHLY,
                nextDate = "2026-12-10",
                status = UpcomingStatus.ACTIVE
            )
        )
        repository.saveUpcoming(
            UpcomingItem(
                id = 2L,
                name = "Domain Renewal",
                amountCents = 12000L,
                kind = UpcomingKind.BILL,
                direction = "expense",
                frequencyType = RecurrenceFrequency.YEARLY,
                nextDate = "2026-12-01",
                status = UpcomingStatus.ACTIVE
            )
        )
        repository.saveUpcoming(
            UpcomingItem(
                id = 3L,
                name = "Paycheck",
                amountCents = 300000L,
                kind = UpcomingKind.INCOME,
                direction = "income",
                frequencyType = RecurrenceFrequency.BIWEEKLY,
                nextDate = "2026-11-20",
                status = UpcomingStatus.ACTIVE
            )
        )
        repository.saveGoal(
            Goal(
                id = 10L,
                name = "House Downpayment",
                targetAmountCents = 12000_00L,
                currentAmountCents = 6000_00L,
                targetDate = futureGoalDate
            )
        )

        val collectJob = launch(testDispatcher) {
            viewModel.uiState.collect {}
        }
        testScheduler.advanceUntilIdle()

        val subs = viewModel.uiState.value.subscriptions
        assertEquals(2, subs.totalActiveCount)
        assertEquals(2500L, subs.estimatedMonthlyTotalCents)
        assertEquals(listOf("Domain Renewal", "Streaming"), subs.items.map { it.name })
        assertEquals("Dec 1", subs.items[0].nextDateDisplay)

        val focusedGoal = viewModel.uiState.value.goalFocus.focusedGoal
        assertTrue(focusedGoal != null)
        assertTrue(focusedGoal.monthlyPaceCents != null && focusedGoal.monthlyPaceCents!! > 0L)
        assertTrue(focusedGoal.targetDateDisplay != null)

        collectJob.cancel()
    }

    @Test
    fun testMoveCard_whenMhaDisabled_movesExactVisibleCardWithoutOffByOneCorruption() = runTest(testDispatcher) {
        val collectJob = launch(testDispatcher) {
            viewModel.uiState.collect {}
        }
        testScheduler.advanceUntilIdle()

        // Default has mhaEnabled = false, so customizable visible list omits MHA_SUMMARY (14 cards).
        val visibleBefore = viewModel.uiState.value.customization.cardConfigs
            .filter { it.type != DashboardCardType.MHA_SUMMARY }
            .map { it.type }
        assertEquals(14, visibleBefore.size)
        val lastVisible = visibleBefore.last() // MORTGAGE_SNAPSHOT at visible index 13 (full index 14)
        val previousSecondToLast = visibleBefore[12] // UPCOMING_BILLS at visible index 12 (full index 13)

        // Move the last visible card (index 13) up one slot to visible index 12
        viewModel.onAction(DashboardAction.MoveCard(fromIndex = 13, toIndex = 12))
        testScheduler.advanceUntilIdle()

        val visibleAfter = viewModel.uiState.value.customization.cardConfigs
            .filter { it.type != DashboardCardType.MHA_SUMMARY }
            .map { it.type }
        assertEquals(lastVisible, visibleAfter[12], "MORTGAGE_SNAPSHOT should move to visible index 12")
        assertEquals(
            previousSecondToLast,
            visibleAfter[13],
            "UPCOMING_BILLS should shift to visible index 13"
        )
        assertTrue(
            viewModel.uiState.value.customization.cardConfigs.any { it.type == DashboardCardType.MHA_SUMMARY },
            "Hidden MHA_SUMMARY config must be preserved"
        )

        collectJob.cancel()
    }

    @Test
    fun testPartialSavedWidgets_preservesUserChoicesAndFillsMissingWithDefaults() {
        val partial = listOf(
            DashboardWidgetConfig("budget_pulse", "Budget Pulse", isVisible = true, sortOrder = 0, wideSpan = 2),
            DashboardWidgetConfig("accounts", "Accounts", isVisible = false, sortOrder = 1, wideSpan = 1)
        )
        val normalized = normalizeDashboardWidgets(partial)
        assertEquals(15, normalized.size)
        val budget = normalized.first { it.widgetId == "budget_pulse" }
        assertTrue(budget.isVisible)
        assertEquals(2, budget.wideSpan)
        val accounts = normalized.first { it.widgetId == "accounts" }
        assertFalse(accounts.isVisible)
        // Missing default-visible widget fills as visible & 1-col
        assertTrue(normalized.first { it.widgetId == "recent_transactions" }.isVisible)
        assertEquals(1, normalized.first { it.widgetId == "recent_transactions" }.wideSpan)
        // Missing default-hidden widget fills as hidden & 1-col
        assertFalse(normalized.first { it.widgetId == "top_spending" }.isVisible)
        assertEquals(1, normalized.first { it.widgetId == "top_spending" }.wideSpan)
    }

    @Test
    fun testReorderCards_whenMhaDisabled_commitsFullOrderAtomicallyAndPreservesHiddenMhaSlot() = runTest(testDispatcher) {
        val collectJob = launch(testDispatcher) {
            viewModel.uiState.collect {}
        }
        testScheduler.advanceUntilIdle()

        val initialFull = viewModel.uiState.value.customization.cardConfigs
        val initialMhaSlot = initialFull.indexOfFirst { it.type == DashboardCardType.MHA_SUMMARY }
        assertTrue(initialMhaSlot >= 0)

        val visibleBefore = initialFull.filter { it.type != DashboardCardType.MHA_SUMMARY }.map { it.type }
        val targetOrder = listOf(visibleBefore.last()) + visibleBefore.dropLast(1)

        viewModel.onAction(DashboardAction.ReorderCards(targetOrder))
        testScheduler.advanceUntilIdle()

        val afterFull = viewModel.uiState.value.customization.cardConfigs
        val visibleAfter = afterFull.filter { it.type != DashboardCardType.MHA_SUMMARY }.map { it.type }
        assertEquals(targetOrder, visibleAfter)
        assertEquals(
            initialMhaSlot,
            afterFull.indexOfFirst { it.type == DashboardCardType.MHA_SUMMARY },
            "Hidden MHA_SUMMARY slot should remain intact"
        )

        collectJob.cancel()
    }

    @Test
    fun testDismissEmptyWorkspaceCard_hidesCardAndPersistsPreference() = runTest(testDispatcher) {
        val collectJob = launch(testDispatcher) {
            viewModel.uiState.collect {}
        }
        testScheduler.advanceUntilIdle()

        assertTrue(viewModel.uiState.value.isEmptyWorkspace)
        assertFalse(repository.preferences.value.dismissedEmptyWorkspaceCard)

        viewModel.onAction(DashboardAction.DismissEmptyWorkspaceCard)
        testScheduler.advanceUntilIdle()

        assertFalse(viewModel.uiState.value.isEmptyWorkspace)
        assertTrue(repository.preferences.value.dismissedEmptyWorkspaceCard)

        collectJob.cancel()
    }

    @Test
    fun testRecentTransactions_createRuleOpensDraftClosesAndSavesRule() = runTest(testDispatcher) {
        repository.saveAccount(Account(id = 1L, name = "Capital One Venture", type = AccountType.CREDIT))
        repository.saveCategory(Category(id = 5L, name = "Software & Tech", isIncome = false, isTransfer = false))
        repository.saveRule(
            TransactionRule(
                id = 1L,
                name = "Existing Rule",
                priority = 20,
                conditions = listOf(RuleCondition(RuleConditionField.MERCHANT, RuleOperator.CONTAINS, "Acme")),
                actions = listOf(RuleAction(RuleActionType.CATEGORIZE, "5", targetCategoryId = 5L))
            )
        )
        repository.saveTransaction(
            Transaction(
                id = 301L,
                accountId = 1L,
                originalDate = "2026-12-09",
                originalMerchant = "GOOGLE *FI",
                editedMerchant = "Google Fi",
                originalAmountCents = -4500L,
                originalCategoryId = 5L
            )
        )

        val collectJob = launch(testDispatcher) {
            viewModel.uiState.collect {}
        }
        testScheduler.advanceUntilIdle()

        viewModel.onAction(DashboardAction.OpenRecentRuleCreator(301L))
        testScheduler.advanceUntilIdle()

        val openState = viewModel.uiState.value.recentTransactions
        assertEquals(301L, openState.ruleDraftTransaction?.id)
        assertEquals(30, openState.nextRulePriority)
        assertEquals(1, openState.ruleAccounts.size)
        assertEquals(1, openState.ruleTransactions.size)

        viewModel.onAction(DashboardAction.CloseRecentRuleCreator)
        testScheduler.advanceUntilIdle()
        assertNull(viewModel.uiState.value.recentTransactions.ruleDraftTransaction)

        viewModel.onAction(DashboardAction.OpenRecentRuleCreator(301L))
        testScheduler.advanceUntilIdle()
        val newRule = TransactionRule(
            id = 0L,
            name = "Google Fi",
            priority = 30,
            conditions = listOf(RuleCondition(RuleConditionField.MERCHANT, RuleOperator.CONTAINS, "GOOGLE *FI")),
            actions = listOf(RuleAction(RuleActionType.CATEGORIZE, "5", targetCategoryId = 5L))
        )
        viewModel.onAction(DashboardAction.SaveRecentRule(newRule))
        testScheduler.advanceUntilIdle()

        assertNull(viewModel.uiState.value.recentTransactions.ruleDraftTransaction)
        assertTrue(repository.rules.value.any { it.name == "Google Fi" })

        collectJob.cancel()
    }
}
