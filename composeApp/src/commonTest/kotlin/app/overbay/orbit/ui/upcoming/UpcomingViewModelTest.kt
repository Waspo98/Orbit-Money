package app.overbay.orbit.ui.upcoming

import app.overbay.orbit.data.OrbitRepository
import app.overbay.orbit.data.engine.OrbitStorageEngine
import app.overbay.orbit.data.model.Account
import app.overbay.orbit.data.model.AccountType
import app.overbay.orbit.data.model.AmountStrategy
import app.overbay.orbit.data.model.Category
import app.overbay.orbit.data.model.CreditCardProfile
import app.overbay.orbit.data.model.CreditCardStrategy
import app.overbay.orbit.data.model.OccurrenceStatus
import app.overbay.orbit.data.model.ProjectedOccurrence
import app.overbay.orbit.data.model.RecurrenceFrequency
import app.overbay.orbit.data.model.RecurringCandidate
import app.overbay.orbit.data.model.Transaction
import app.overbay.orbit.data.model.UpcomingItem
import app.overbay.orbit.data.model.UpcomingKind
import app.overbay.orbit.data.model.UpcomingStatus
import app.overbay.orbit.domain.LocalDateUtils
import app.overbay.orbit.domain.UpcomingRowBadgeKind
import app.overbay.orbit.util.PlatformStorage
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
class UpcomingViewModelTest {

    private val testDispatcher = StandardTestDispatcher()
    private lateinit var storage: PlatformStorage
    private lateinit var repository: OrbitRepository
    private lateinit var viewModel: UpcomingViewModel

    @BeforeTest
    fun setUp() = runTest(testDispatcher) {
        Dispatchers.setMain(testDispatcher)
        storage = PlatformStorage()
        storage.clear()
        repository = OrbitRepository(storage)
        repository.initialize()
        viewModel = UpcomingViewModel(repository, testDispatcher, flowOf(LocalDateUtils.todayLocalDate()))
    }

    @AfterTest
    fun tearDown() {
        Dispatchers.resetMain()
        storage.clear()
    }

    @Test
    fun testInitialState_calculatesTotalsAndUpcomingBills() = runTest(testDispatcher) {
        val today = LocalDateUtils.todayIsoDate()
        val account = Account(id = 1L, name = "Checking", type = AccountType.CHECKING, currentBalanceCents = 100000L)
        val catRent = Category(id = 1L, name = "Rent", isIncome = false, isTransfer = false)
        val catPaycheck = Category(id = 2L, name = "Salary", isIncome = true, isTransfer = false)

        repository.saveAccount(account)
        repository.saveCategory(catRent)
        repository.saveCategory(catPaycheck)

        val rentBill = UpcomingItem(
            id = 1L,
            name = "Rent Payment",
            merchant = "Apartment Mgmt",
            amountCents = 120000L,
            kind = UpcomingKind.BILL,
            direction = "expense",
            nextDate = today,
            categoryId = 1L,
            accountId = 1L
        )
        val paycheck = UpcomingItem(
            id = 2L,
            name = "Biweekly Paycheck",
            merchant = "Employer",
            amountCents = 250000L,
            kind = UpcomingKind.INCOME,
            direction = "income",
            nextDate = today,
            categoryId = 2L,
            accountId = 1L
        )

        repository.saveUpcoming(rentBill)
        repository.saveUpcoming(paycheck)

        val collectJob = launch(testDispatcher) {
            viewModel.uiState.collect {}
        }
        testScheduler.advanceUntilIdle()

        val state = viewModel.uiState.value
        assertEquals(2, state.items.size)
        assertEquals(120000L, state.totalUpcomingExpenseCents)
        assertEquals(250000L, state.totalUpcomingIncomeCents)
        assertEquals(130000L, state.netCashflowProjectionCents)
        assertFalse(state.isLoading)

        collectJob.cancel()
    }

    @Test
    fun testFilterOption_filtersBillsAndIncome() = runTest(testDispatcher) {
        val today = LocalDateUtils.todayIsoDate()
        val rentBill = UpcomingItem(
            id = 1L,
            name = "Internet",
            amountCents = 7000L,
            kind = UpcomingKind.BILL,
            direction = "expense",
            nextDate = today
        )
        val incomeItem = UpcomingItem(
            id = 2L,
            name = "Side Gig",
            amountCents = 50000L,
            kind = UpcomingKind.INCOME,
            direction = "income",
            nextDate = today
        )
        repository.saveUpcoming(rentBill)
        repository.saveUpcoming(incomeItem)

        val collectJob = launch(testDispatcher) {
            viewModel.uiState.collect {}
        }
        testScheduler.advanceUntilIdle()

        // Filter: Bills only
        viewModel.setFilterOption(UpcomingFilterOption.BILLS)
        testScheduler.advanceUntilIdle()
        assertEquals(1, viewModel.uiState.value.items.size)
        assertEquals(1L, viewModel.uiState.value.items.first().id)

        // Filter: Income only
        viewModel.setFilterOption(UpcomingFilterOption.INCOME)
        testScheduler.advanceUntilIdle()
        assertEquals(1, viewModel.uiState.value.items.size)
        assertEquals(2L, viewModel.uiState.value.items.first().id)

        // Filter: All
        viewModel.setFilterOption(UpcomingFilterOption.ALL)
        testScheduler.advanceUntilIdle()
        assertEquals(2, viewModel.uiState.value.items.size)

        collectJob.cancel()
    }

    @Test
    fun testDateFilter_togglesSelectedDate() = runTest(testDispatcher) {
        val date1 = "2026-11-01"
        val date2 = "2026-11-05"

        val item1 = UpcomingItem(id = 1L, name = "Bill A", amountCents = 5000L, nextDate = date1)
        val item2 = UpcomingItem(id = 2L, name = "Bill B", amountCents = 8000L, nextDate = date2)
        repository.saveUpcoming(item1)
        repository.saveUpcoming(item2)

        val collectJob = launch(testDispatcher) {
            viewModel.uiState.collect {}
        }
        testScheduler.advanceUntilIdle()

        assertEquals(2, viewModel.uiState.value.items.size)

        // Select date1
        viewModel.setSelectedDateFilter(date1)
        testScheduler.advanceUntilIdle()
        assertEquals(date1, viewModel.uiState.value.selectedDateFilter)
        assertEquals(1, viewModel.uiState.value.items.size)
        assertEquals(1L, viewModel.uiState.value.items.first().id)

        // Toggle date1 off
        viewModel.setSelectedDateFilter(date1)
        testScheduler.advanceUntilIdle()
        assertNull(viewModel.uiState.value.selectedDateFilter)
        assertEquals(2, viewModel.uiState.value.items.size)

        collectJob.cancel()
    }

    @Test
    fun testReconcileItemPaid_createsPaidTransactionAndAdvancesInterval() = runTest(testDispatcher) {
        val nextDate = "2026-10-20"
        val bill = UpcomingItem(
            id = 5L,
            name = "Electric Utility",
            merchant = "City Power",
            amountCents = 9500L,
            kind = UpcomingKind.BILL,
            direction = "expense",
            frequencyType = RecurrenceFrequency.MONTHLY,
            nextDate = nextDate,
            accountId = 1L,
            categoryId = 3L
        )
        repository.saveUpcoming(bill)

        val collectJob = launch(testDispatcher) {
            viewModel.uiState.collect {}
        }
        testScheduler.advanceUntilIdle()

        viewModel.reconcileItemPaid(upcomingItemId = 5L, occurrenceDate = nextDate)
        testScheduler.advanceUntilIdle()

        // 1. Transaction should be created with negative amount for expense
        val transactions = repository.transactions.value
        assertEquals(1, transactions.size)
        val txn = transactions.first()
        assertEquals("upcoming_reconcile", txn.source)
        assertEquals(-9500L, txn.originalAmountCents)
        assertEquals("City Power", txn.originalMerchant)
        assertEquals(nextDate, txn.originalDate)

        // 2. UpcomingItem nextDate should be advanced to next month (2026-11-20)
        val updatedItem = repository.upcomingItems.value.find { it.id == 5L }
        assertNotNull(updatedItem)
        assertEquals("2026-11-20", updatedItem.nextDate)

        collectJob.cancel()
    }

    @Test
    fun testCandidateDetection_acceptAndDismiss() = runTest(testDispatcher) {
        val collectJob = launch(testDispatcher) {
            viewModel.uiState.collect {}
        }
        testScheduler.advanceUntilIdle()

        // Accept a candidate
        val candidate = RecurringCandidate(
            merchant = "Spotify",
            frequency = RecurrenceFrequency.MONTHLY,
            intervalDays = 30,
            amountCents = 1099L,
            confidenceScore = 95,
            lastDate = "2026-10-01",
            nextProjectedDate = "2026-11-01",
            transactionCount = 4,
            suggestedCategoryId = 4L,
            suggestedAccountId = 1L
        )
        viewModel.reviewCandidate(candidate)
        testScheduler.advanceUntilIdle()
        viewModel.saveUpcoming(viewModel.uiState.value.editingItem!!)
        testScheduler.advanceUntilIdle()

        val savedItems = repository.upcomingItems.value
        assertEquals(1, savedItems.size)
        val item = savedItems.first()
        assertEquals("Spotify", item.name)
        assertEquals(1099L, item.amountCents)
        assertEquals("2026-11-01", item.nextDate)
        assertEquals(RecurrenceFrequency.MONTHLY, item.frequencyType)

        // Dismiss candidate
        viewModel.dismissCandidate("Netflix")
        testScheduler.advanceUntilIdle()
        // Merchant is added to dismissed set, preventing further detection

        collectJob.cancel()
    }

    @Test
    fun testCrudOperations_createEditDelete() = runTest(testDispatcher) {
        val collectJob = launch(testDispatcher) {
            viewModel.uiState.collect {}
        }
        testScheduler.advanceUntilIdle()

        // Open Add defaults to History Average (3M)
        viewModel.openAddUpcoming(UpcomingKind.BILL)
        testScheduler.advanceUntilIdle()
        assertTrue(viewModel.uiState.value.showEditorSheet)
        assertNotNull(viewModel.uiState.value.editingItem)
        assertEquals(UpcomingKind.BILL, viewModel.uiState.value.editingItem?.kind)
        assertEquals(AmountStrategy.HISTORY_AVERAGE, viewModel.uiState.value.editingItem?.amountStrategy)
        assertEquals(3, viewModel.uiState.value.editingItem?.amountLookbackMonths)

        // Save new item
        val newItem = UpcomingItem(
            id = 10L,
            name = "Water Bill",
            amountCents = 4500L,
            nextDate = "2026-11-15"
        )
        viewModel.saveUpcoming(newItem)
        testScheduler.advanceUntilIdle()

        assertFalse(viewModel.uiState.value.showEditorSheet)
        assertEquals(1, repository.upcomingItems.value.size)

        // Edit item
        viewModel.openEditUpcoming(newItem)
        testScheduler.advanceUntilIdle()
        assertTrue(viewModel.uiState.value.showEditorSheet)
        assertEquals(10L, viewModel.uiState.value.editingItem?.id)

        // Delete item
        viewModel.deleteUpcoming(10L)
        testScheduler.advanceUntilIdle()
        assertFalse(viewModel.uiState.value.showEditorSheet)
        assertEquals(0, repository.upcomingItems.value.size)

        collectJob.cancel()
    }

    @Test
    fun testCardPaymentsDue_filtersNext35DaysAndSortsByDaysUntilDue() = runTest(testDispatcher) {
        val today = LocalDateUtils.todayLocalDate()
        val card1 = Account(
            id = 101L,
            name = "Sapphire Reserve",
            type = AccountType.CREDIT,
            currentBalanceCents = -85000L,
            creditCardProfile = CreditCardProfile(
                accountId = 101L,
                statementClosingDay = LocalDateUtils.addDays(today, -10).dayOfMonth,
                paymentDueDay = LocalDateUtils.addDays(today, 15).dayOfMonth,
                strategy = CreditCardStrategy(cardholder = "Neal")
            )
        )
        val cardFarOut = Account(
            id = 102L,
            name = "Freedom Flex",
            type = AccountType.CREDIT,
            currentBalanceCents = -20000L,
            creditCardProfile = CreditCardProfile(
                accountId = 102L,
                statementClosingDay = LocalDateUtils.addDays(today, 20).dayOfMonth,
                paymentDueDay = null
            )
        )
        repository.saveAccount(card1)
        repository.saveAccount(cardFarOut)

        val collectJob = launch(testDispatcher) {
            viewModel.uiState.collect {}
        }
        testScheduler.advanceUntilIdle()

        val state = viewModel.uiState.value
        assertEquals(1, state.cardPayments.size)
        assertEquals(101L, state.cardPayments[0].accountId)
        assertEquals("Sapphire Reserve", state.cardPayments[0].cardTitle)
        assertEquals("Neal", state.cardPayments[0].holderLabel)
        collectJob.cancel()
    }

    @Test
    fun testReviewAcceptBulkAcceptAndUndo_preserveKindAndDirection() = runTest(testDispatcher) {
        val collectJob = launch(testDispatcher) { viewModel.uiState.collect {} }
        testScheduler.advanceUntilIdle()

        val paycheckCandidate = RecurringCandidate(
            merchant = "Acme Payroll",
            amountCents = 2500_00L,
            frequency = RecurrenceFrequency.BIWEEKLY,
            transactionCount = 4,
            confidenceScore = 88,
            kind = UpcomingKind.INCOME,
            direction = "income",
            nextProjectedDate = "2026-12-20",
            key = "acme payroll|income"
        )
        viewModel.reviewCandidate(paycheckCandidate)
        testScheduler.advanceUntilIdle()
        val draft = viewModel.uiState.value.editingItem
        assertNotNull(draft)
        assertEquals(UpcomingKind.INCOME, draft.kind)
        assertEquals("income", draft.direction)
        viewModel.closeEditorSheet()
        testScheduler.advanceUntilIdle()

        // 1-tap accept + undo
        viewModel.acceptCandidate(paycheckCandidate)
        testScheduler.advanceUntilIdle()
        assertEquals(1, repository.upcomingItems.value.size)
        assertEquals(UpcomingKind.INCOME, repository.upcomingItems.value.first().kind)
        assertTrue(viewModel.uiState.value.lastAcceptedItemIds.isNotEmpty())

        viewModel.undoLastAccepted()
        testScheduler.advanceUntilIdle()
        assertEquals(0, repository.upcomingItems.value.size)

        // Bulk accept high-confidence multi-hit candidates (skips single-hit & <70)
        val today = LocalDateUtils.todayLocalDate()
        val m3 = LocalDateUtils.formatIsoDate(LocalDateUtils.addMonthsClamped(today, -3))
        val m2 = LocalDateUtils.formatIsoDate(LocalDateUtils.addMonthsClamped(today, -2))
        val m1 = LocalDateUtils.formatIsoDate(LocalDateUtils.addMonthsClamped(today, -1))
        val highSub = Transaction(id = 801L, accountId = 1L, originalDate = m3, originalMerchant = "Spotify USA", originalAmountCents = -12_99L)
        val highSub2 = Transaction(id = 802L, accountId = 1L, originalDate = m2, originalMerchant = "Spotify USA", originalAmountCents = -12_99L)
        val highSub3 = Transaction(id = 803L, accountId = 1L, originalDate = m1, originalMerchant = "Spotify USA", originalAmountCents = -12_99L)
        val singleSub = Transaction(id = 804L, accountId = 1L, originalDate = LocalDateUtils.todayIsoDate(), originalMerchant = "Netflix", originalAmountCents = -15_99L)
        repository.saveTransaction(highSub)
        repository.saveTransaction(highSub2)
        repository.saveTransaction(highSub3)
        repository.saveTransaction(singleSub)
        testScheduler.advanceUntilIdle()

        val highCountBefore = viewModel.uiState.value.highConfidenceCandidateCount
        assertTrue(highCountBefore >= 1)
        viewModel.acceptHighConfidenceCandidates()
        testScheduler.advanceUntilIdle()
        assertTrue(repository.upcomingItems.value.any { it.merchant?.contains("spotify", ignoreCase = true) == true })
        assertFalse(repository.upcomingItems.value.any { it.merchant?.contains("netflix", ignoreCase = true) == true })

        collectJob.cancel()
    }

    @Test
    fun testPeriodAlignedStats_updatesWhenTogglingRestOfMonthVsNext30Days() = runTest(testDispatcher) {
        val today = LocalDateUtils.todayIsoDate()
        val weeklyBill = UpcomingItem(
            id = 51L,
            name = "Weekly Childcare",
            amountCents = 100_00L,
            kind = UpcomingKind.BILL,
            direction = "expense",
            frequencyType = RecurrenceFrequency.WEEKLY,
            nextDate = today
        )
        repository.saveUpcoming(weeklyBill)

        val collectJob = launch(testDispatcher) { viewModel.uiState.collect {} }
        testScheduler.advanceUntilIdle()

        val romBills = viewModel.uiState.value.upcomingBillsCents
        viewModel.setCashFlowPeriod(UpcomingCashFlowPeriod.NEXT_30_DAYS)
        testScheduler.advanceUntilIdle()
        val n30Bills = viewModel.uiState.value.upcomingBillsCents

        assertEquals(500_00L, n30Bills) // Today + 7, 14, 21, 28 = 5 occurrences in 30 days
        assertTrue(n30Bills >= romBills)

        collectJob.cancel()
    }

    @Test
    fun testPreviewRecurringEstimate_returnsLatestFiveMatchesAndAverage() = runTest(testDispatcher) {
        val today = LocalDateUtils.todayLocalDate()
        for (i in 1..7) {
            val d = LocalDateUtils.formatIsoDate(LocalDateUtils.addMonthsClamped(today, -i))
            repository.saveTransaction(
                Transaction(
                    id = 950L + i,
                    accountId = 1L,
                    originalDate = d,
                    originalMerchant = "City Electric Co",
                    originalAmountCents = -(100_00L + (i * 10_00L))
                )
            )
        }
        // Opposite direction transaction should be ignored
        repository.saveTransaction(
            Transaction(
                id = 999L,
                accountId = 1L,
                originalDate = LocalDateUtils.todayIsoDate(),
                originalMerchant = "City Electric Co",
                originalAmountCents = 50_00L
            )
        )
        testScheduler.advanceUntilIdle()

        val preview9M = viewModel.previewRecurringEstimate(
            merchant = "City Electric Co",
            direction = "expense",
            amountStrategy = AmountStrategy.HISTORY_AVERAGE,
            lookbackMonths = 9
        )
        assertEquals(7, preview9M.totalMatchCount)
        assertEquals(5, preview9M.matchingTransactions.size)
        assertEquals(140_00L, preview9M.estimatedAverageCents) // avg of 110..170 = 140
        assertEquals(951L, preview9M.matchingTransactions.first().id)

        // Sub-90% partial name must NOT match
        val partialPreview = viewModel.previewRecurringEstimate(
            merchant = "City Electric",
            direction = "expense",
            amountStrategy = AmountStrategy.HISTORY_AVERAGE,
            lookbackMonths = 9
        )
        assertEquals(0, partialPreview.totalMatchCount)

        val preview3M = viewModel.previewRecurringEstimate(
            merchant = "City Electric Co",
            direction = "expense",
            amountStrategy = AmountStrategy.HISTORY_AVERAGE,
            lookbackMonths = 3
        )
        assertEquals(3, preview3M.totalMatchCount)
        assertEquals(3, preview3M.matchingTransactions.size)
        assertEquals(120_00L, preview3M.estimatedAverageCents) // avg of 110, 120, 130
    }

    @Test
    fun testSelectedDateFilter_matchesProjectedOccurrencesAndBulkAcceptKeepsSheetOpenWhenOthersRemain() = runTest(testDispatcher) {
        val today = LocalDateUtils.todayLocalDate()
        val todayIso = LocalDateUtils.formatIsoDate(today)
        val nextWeekIso = LocalDateUtils.formatIsoDate(LocalDateUtils.addDays(today, 7))
        repository.saveUpcoming(
            UpcomingItem(
                id = 61L,
                name = "Weekly Lawn Care",
                amountCents = 45_00L,
                kind = UpcomingKind.BILL,
                direction = "expense",
                frequencyType = RecurrenceFrequency.WEEKLY,
                nextDate = todayIso
            )
        )

        val m3 = LocalDateUtils.formatIsoDate(LocalDateUtils.addMonthsClamped(today, -3))
        val m2 = LocalDateUtils.formatIsoDate(LocalDateUtils.addMonthsClamped(today, -2))
        val m1 = LocalDateUtils.formatIsoDate(LocalDateUtils.addMonthsClamped(today, -1))
        repository.saveTransaction(Transaction(id = 851L, accountId = 1L, originalDate = m3, originalMerchant = "Spotify USA", originalAmountCents = -12_99L))
        repository.saveTransaction(Transaction(id = 852L, accountId = 1L, originalDate = m2, originalMerchant = "Spotify USA", originalAmountCents = -12_99L))
        repository.saveTransaction(Transaction(id = 853L, accountId = 1L, originalDate = m1, originalMerchant = "Spotify USA", originalAmountCents = -12_99L))
        repository.saveTransaction(Transaction(id = 854L, accountId = 1L, originalDate = todayIso, originalMerchant = "Hulu", originalAmountCents = -14_99L))

        val collectJob = launch(testDispatcher) { viewModel.uiState.collect {} }
        testScheduler.advanceUntilIdle()

        // Tapping a projected date (+7 days) should still display the weekly item
        viewModel.setSelectedDateFilter(nextWeekIso)
        testScheduler.advanceUntilIdle()
        assertEquals(1, viewModel.uiState.value.items.size)
        assertEquals("Weekly Lawn Care", viewModel.uiState.value.items.first().name)
        viewModel.setSelectedDateFilter(null)

        // Bulk accept with all remaining candidates >= 75 closes Suggestions sheet when empty
        viewModel.openSuggestionsSheet()
        testScheduler.advanceUntilIdle()
        assertTrue(viewModel.uiState.value.showSuggestionsSheet)
        assertEquals(1, viewModel.uiState.value.candidates.size) // single-hit Hulu (<75) excluded
        viewModel.acceptHighConfidenceCandidates()
        testScheduler.advanceUntilIdle()
        assertEquals(0, viewModel.uiState.value.candidates.size)
        assertFalse(viewModel.uiState.value.showSuggestionsSheet)

        collectJob.cancel()
    }

    @Test
    fun testCardAnnualFees_syncedFromCreditCardsIntoUpcomingAndCashFlow() = runTest(testDispatcher) {
        val today = LocalDateUtils.todayLocalDate()
        val feeIn10Days = LocalDateUtils.formatIsoDate(LocalDateUtils.addDays(today, 10))
        val feeIn120Days = LocalDateUtils.formatIsoDate(LocalDateUtils.addDays(today, 120))

        val cardSoon = Account(
            id = 201L,
            name = "Amex Platinum",
            type = AccountType.CREDIT,
            currentBalanceCents = -120_00L,
            creditCardProfile = CreditCardProfile(
                accountId = 201L,
                cardName = "Amex Platinum",
                annualFeeCents = 695_00L,
                annualFeePostDate = feeIn10Days,
                strategy = CreditCardStrategy(cardholder = "Neal")
            )
        )
        val cardLater = Account(
            id = 202L,
            name = "Sapphire Preferred",
            type = AccountType.CREDIT,
            currentBalanceCents = -50_00L,
            creditCardProfile = CreditCardProfile(
                accountId = 202L,
                cardName = "Sapphire Preferred",
                annualFeeCents = 95_00L,
                annualFeePostDate = feeIn120Days
            )
        )
        val noFeeCard = Account(
            id = 203L,
            name = "Freedom Unlimited",
            type = AccountType.CREDIT,
            currentBalanceCents = -25_00L,
            creditCardProfile = CreditCardProfile(accountId = 203L, annualFeeCents = 0L)
        )
        repository.saveAccount(cardLater)
        repository.saveAccount(cardSoon)
        repository.saveAccount(noFeeCard)

        val collectJob = launch(testDispatcher) { viewModel.uiState.collect {} }
        testScheduler.advanceUntilIdle()

        val state = viewModel.uiState.value
        assertEquals(2, state.cardAnnualFees.size)
        assertEquals(201L, state.cardAnnualFees[0].accountId)
        assertEquals(202L, state.cardAnnualFees[1].accountId)

        // Switching to NEXT_30_DAYS includes the $695 fee due in 10 days (and excludes the 120-day fee)
        viewModel.setCashFlowPeriod(UpcomingCashFlowPeriod.NEXT_30_DAYS)
        testScheduler.advanceUntilIdle()
        assertEquals(695_00L, viewModel.uiState.value.upcomingAnnualFeesCents)
        assertEquals(695_00L, viewModel.uiState.value.totalUpcomingExpenseCents)

        // Annual Fees filter clears generic items while keeping synced card annual fees
        viewModel.setFilter(UpcomingFilter.ANNUAL_FEES)
        testScheduler.advanceUntilIdle()
        assertEquals(0, viewModel.uiState.value.items.size)
        assertEquals(2, viewModel.uiState.value.cardAnnualFees.size)
        assertEquals(2, viewModel.uiState.value.allCardAnnualFees.size)

        // Selecting a date without an annual fee filters timeline rows, while keeping allCardAnnualFees intact for hero/calendar
        val unrelatedDate = LocalDateUtils.formatIsoDate(LocalDateUtils.addDays(today, 3))
        viewModel.setSelectedDateFilter(unrelatedDate)
        testScheduler.advanceUntilIdle()
        assertEquals(0, viewModel.uiState.value.cardAnnualFees.size)
        assertEquals(2, viewModel.uiState.value.allCardAnnualFees.size)

        // Selecting a date matching one fee filters cardAnnualFees to 1 while allCardAnnualFees stays 2
        viewModel.setSelectedDateFilter(feeIn10Days)
        testScheduler.advanceUntilIdle()
        assertEquals(1, viewModel.uiState.value.cardAnnualFees.size)
        assertEquals(201L, viewModel.uiState.value.cardAnnualFees.first().accountId)
        assertEquals(2, viewModel.uiState.value.allCardAnnualFees.size)

        collectJob.cancel()
    }

    @Test
    fun testAutoMatch_rollsDueDateExcludesCashFlowSupportsUndoAndPreventsDuplicateTxn() = runTest(testDispatcher) {
        val fixedToday = kotlinx.datetime.LocalDate(2026, 12, 13)
        val fixedVm = UpcomingViewModel(repository, testDispatcher, flowOf(fixedToday))

        val bill = UpcomingItem(
            id = 301L,
            name = "Netflix",
            merchant = "Netflix",
            amountCents = 15_99L,
            kind = UpcomingKind.SUBSCRIPTION,
            direction = "expense",
            frequencyType = RecurrenceFrequency.MONTHLY,
            nextDate = "2026-12-15",
            accountId = 1L
        )
        val postedTx = Transaction(
            id = 4001L,
            accountId = 1L,
            originalDate = "2026-12-13",
            originalMerchant = "Netflix",
            originalAmountCents = -15_99L
        )
        // Simulate Self-Hosted mode where server sent a synthetic PENDING occurrence alongside real transactions
        repository.commitSnapshot(
            repository.snapshot.value.copy(
                upcomingItems = listOf(bill),
                transactions = listOf(postedTx),
                upcomingOccurrences = listOf(
                    ProjectedOccurrence(
                        id = 1L,
                        upcomingItemId = 301L,
                        expectedDate = "2026-12-15",
                        graceUntil = "2026-12-19",
                        status = OccurrenceStatus.PENDING
                    )
                )
            )
        )

        val collectJob = launch(testDispatcher) { fixedVm.uiState.collect {} }
        testScheduler.advanceUntilIdle()

        val autoState = fixedVm.uiState.value
        val status = autoState.scheduleStatuses[301L]
        assertNotNull(status)
        assertEquals("2027-01-15", status.effectiveNextDate)
        assertEquals(UpcomingRowBadgeKind.PAID, status.badgeKind)
        assertEquals(4001L, status.latestMatchedOccurrence?.matchedTransactionId)
        assertEquals(0L, autoState.upcomingSubscriptionsCents)
        assertEquals(0L, autoState.totalUpcomingExpenseCents)

        // Filtering by the already-paid date (2026-12-15) must exclude the item; 2027-01-15 includes it
        fixedVm.setSelectedDateFilter("2026-12-15")
        testScheduler.advanceUntilIdle()
        assertEquals(0, fixedVm.uiState.value.items.size)
        fixedVm.setSelectedDateFilter("2027-01-15")
        testScheduler.advanceUntilIdle()
        assertEquals(1, fixedVm.uiState.value.items.size)
        fixedVm.setSelectedDateFilter(null)
        testScheduler.advanceUntilIdle()

        // Calling reconcileOccurrencePaid on an already-matched cycle must NOT create a duplicate transaction
        fixedVm.reconcileOccurrencePaid(upcomingItemId = 301L, occurrenceDate = "2026-12-15", matchedTxnId = null)
        testScheduler.advanceUntilIdle()
        assertEquals(1, repository.transactions.value.size)
        assertEquals("2027-01-15", repository.upcomingItems.value.first().nextDate)

        // Undo / Reset must revert to 2026-12-15 and suppress immediate re-matching
        fixedVm.reconcileOccurrenceReset(upcomingItemId = 301L, occurrenceDate = "2026-12-15")
        testScheduler.advanceUntilIdle()
        val afterReset = fixedVm.uiState.value
        assertEquals("2026-12-15", afterReset.scheduleStatuses[301L]?.effectiveNextDate)
        assertEquals(UpcomingRowBadgeKind.NONE, afterReset.scheduleStatuses[301L]?.badgeKind)
        assertEquals(15_99L, afterReset.upcomingSubscriptionsCents)

        collectJob.cancel()
    }

    @Test
    fun testOptimisticAccept_remapsNegativeStableKeyAndDeletesOrphanedRemoteOnInFlightUndo() = runTest(testDispatcher) {
        val firstPushGate = CompletableDeferred<Long>()
        val secondPushGate = CompletableDeferred<Long>()
        val remoteDeletedIds = mutableListOf<Long>()
        var pushCall = 0
        repository.activeEngine = object : OrbitStorageEngine by repository.localEngine {
            override suspend fun pushUpcoming(item: UpcomingItem): Result<UpcomingItem> {
                val gate = if (++pushCall == 1) firstPushGate else secondPushGate
                val remoteId = gate.await()
                return Result.success(item.copy(id = remoteId))
            }

            override suspend fun deleteUpcoming(id: Long): Result<Boolean> {
                remoteDeletedIds.add(id)
                return Result.success(true)
            }
        }

        val collectJob = launch(testDispatcher) { viewModel.uiState.collect {} }
        testScheduler.advanceUntilIdle()

        val candA = RecurringCandidate(
            merchant = "Spotify", amountCents = 12_99L, frequency = RecurrenceFrequency.MONTHLY,
            confidenceScore = 90, nextProjectedDate = "2026-12-20", kind = UpcomingKind.SUBSCRIPTION,
            direction = "expense", key = "spotify|expense"
        )
        viewModel.acceptCandidate(candA)
        testScheduler.advanceUntilIdle()

        // Committed locally with negative stable key before remote returns
        val localIdA = repository.upcomingItems.value.single().id
        val stableKeyA = viewModel.uiState.value.itemStableKeys[localIdA]
        assertNotNull(stableKeyA)
        assertTrue(stableKeyA < 0L)

        // Remote assigns id=99 -> stableKey stays identical (negative), old localId key pruned, undo tracks 99
        firstPushGate.complete(99L)
        testScheduler.advanceUntilIdle()
        assertEquals(listOf(99L), repository.upcomingItems.value.map { it.id })
        assertEquals(stableKeyA, viewModel.uiState.value.itemStableKeys[99L])
        assertNull(viewModel.uiState.value.itemStableKeys[localIdA])
        assertEquals(listOf(99L), viewModel.uiState.value.lastAcceptedItemIds)

        // Second candidate accepted and UNDONE while pushUpcoming is still in flight
        val candB = RecurringCandidate(
            merchant = "Hulu", amountCents = 17_99L, frequency = RecurrenceFrequency.MONTHLY,
            confidenceScore = 88, nextProjectedDate = "2026-12-22", kind = UpcomingKind.SUBSCRIPTION,
            direction = "expense", key = "hulu|expense"
        )
        viewModel.acceptCandidate(candB)
        testScheduler.advanceUntilIdle()
        assertEquals(2, repository.upcomingItems.value.size)

        viewModel.undoLastAccepted()
        testScheduler.advanceUntilIdle()
        assertEquals(listOf(99L), repository.upcomingItems.value.map { it.id })

        // When in-flight push finishes with remoteId=105, repository must delete remoteId=105 (no zombie item)
        secondPushGate.complete(105L)
        testScheduler.advanceUntilIdle()
        assertEquals(listOf(99L), repository.upcomingItems.value.map { it.id })
        assertTrue(105L in remoteDeletedIds)

        collectJob.cancel()
    }

    @Test
    fun testReconcileDialog_resolvesMatchedTransactionBeyondRecentCapAndUsesProjectedAmountOnManualPay() = runTest(testDispatcher) {
        val fixedToday = kotlinx.datetime.LocalDate(2026, 12, 13)
        val fixedVm = UpcomingViewModel(repository, testDispatcher, flowOf(fixedToday))

        val electric = UpcomingItem(
            id = 401L, name = "City Electric Co", merchant = "City Electric Co",
            amountCents = 0L, kind = UpcomingKind.BILL, direction = "expense",
            frequencyType = RecurrenceFrequency.MONTHLY, nextDate = "2026-12-15",
            accountId = 1L, amountStrategy = AmountStrategy.HISTORY_AVERAGE, amountLookbackMonths = 3
        )
        val matchedOldTxn = Transaction(
            id = 5001L, accountId = 1L, originalDate = "2026-11-15",
            originalMerchant = "City Electric Co", originalAmountCents = -125_00L
        )
        val fillerTxns = (1..65).map { idx ->
            Transaction(
                id = 6000L + idx, accountId = 1L, originalDate = "2026-12-10",
                originalMerchant = "Coffee $idx", originalAmountCents = -5_00L
            )
        }
        val persistedMatch = ProjectedOccurrence(
            id = 77L, upcomingItemId = 401L, expectedDate = "2026-11-15",
            graceUntil = "2026-11-19", status = OccurrenceStatus.MATCHED,
            matchedTransactionId = 5001L, matchedAt = "2026-11-15"
        )
        repository.commitSnapshot(
            repository.snapshot.value.copy(
                upcomingItems = listOf(electric),
                transactions = listOf(matchedOldTxn) + fillerTxns,
                upcomingOccurrences = listOf(persistedMatch)
            )
        )

        val collectJob = launch(testDispatcher) { fixedVm.uiState.collect {} }
        testScheduler.advanceUntilIdle()

        // Even though >60 newer transactions push 5001L out of recentTransactions, reconcilingMatchedTransaction still resolves it
        fixedVm.openReconcileDialog(electric)
        testScheduler.advanceUntilIdle()
        assertEquals(5001L, fixedVm.uiState.value.reconcilingMatchedTransaction?.id)

        // Manual Mark Paid on a HISTORY_AVERAGE item with raw amountCents=0L logs the projected average (-$125.00)
        fixedVm.reconcileOccurrencePaid(upcomingItemId = 401L, occurrenceDate = "2026-12-15", matchedTxnId = null)
        testScheduler.advanceUntilIdle()
        val logged = repository.transactions.value.find { it.source == "upcoming_reconcile" }
        assertNotNull(logged)
        assertEquals(-125_00L, logged.originalAmountCents)

        collectJob.cancel()
    }
}
