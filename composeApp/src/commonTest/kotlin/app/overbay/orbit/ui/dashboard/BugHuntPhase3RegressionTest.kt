package app.overbay.orbit.ui.dashboard

import app.overbay.orbit.data.OrbitRepository
import app.overbay.orbit.data.model.Account
import app.overbay.orbit.data.model.AccountType
import app.overbay.orbit.data.model.OrbitWorkspaceSnapshot
import app.overbay.orbit.data.model.RecurrenceFrequency
import app.overbay.orbit.data.model.UpcomingItem
import app.overbay.orbit.data.model.UpcomingStatus
import app.overbay.orbit.domain.LocalDateUtils
import app.overbay.orbit.util.PlatformStorage
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class BugHuntPhase3RegressionTest {

    @Test
    fun dashboardTransform_nonMortgageLoanDoesNotFabricateMortgage() {
        val snap = OrbitWorkspaceSnapshot.empty().copy(
            accounts = listOf(
                Account(id = 1L, name = "Auto Loan", type = AccountType.LOAN, currentBalanceCents = -25000_00L)
            )
        )
        val month = LocalDateUtils.todayIsoDate().take(7)
        val ui = DashboardDataTransform.buildDashboardUiState(
            snapshot = snap,
            selectedMonth = month,
            currentMonth = month,
            isRefreshing = false,
            isCustomizing = false,
            syncError = null,
            hiddenBiggestIds = emptySet(),
            focusedGoalId = null,
            retirementAge = 65,
            retirementPreset = "moderate"
        )
        assertFalse(ui.mortgage.hasMortgage)
        assertEquals(0L, ui.mortgage.mortgageBalanceCents)
    }

    @Test
    fun dashboardTransform_upcomingOutflowSumsAll14DayBillsNotJustTop3() {
        val today = LocalDateUtils.todayIsoDate()
        val month = today.take(7)
        val bills = (1..4).map { idx ->
            UpcomingItem(
                id = idx.toLong(),
                name = "Bill $idx",
                amountCents = 100_00L,
                direction = "expense",
                frequencyType = RecurrenceFrequency.MONTHLY,
                nextDate = LocalDateUtils.formatIsoDate(LocalDateUtils.addDays(LocalDateUtils.todayLocalDate(), idx)),
                status = UpcomingStatus.ACTIVE
            )
        }
        val snap = OrbitWorkspaceSnapshot.empty().copy(upcomingItems = bills)
        val ui = DashboardDataTransform.buildDashboardUiState(
            snapshot = snap,
            selectedMonth = month,
            currentMonth = month,
            isRefreshing = false,
            isCustomizing = false,
            syncError = null,
            hiddenBiggestIds = emptySet(),
            focusedGoalId = null,
            retirementAge = 65,
            retirementPreset = "moderate"
        )
        assertEquals(4, ui.upcoming.upcomingCount)
        assertEquals(3, ui.upcoming.items.size)
        assertEquals(400_00L, ui.upcoming.totalUpcomingOutflowCents)
    }

    @Test
    fun markSignedOutImmediately_clearsAuthSynchronously() = runBlocking {
        val storage = PlatformStorage()
        storage.clear()
        val repo = OrbitRepository(storage)
        assertTrue(repo.isAuthenticated.value)
        repo.markSignedOutImmediately()
        assertFalse(repo.isAuthenticated.value)
    }
}
