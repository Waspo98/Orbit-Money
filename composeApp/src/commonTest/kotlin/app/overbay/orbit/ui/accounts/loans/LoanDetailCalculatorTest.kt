package app.overbay.orbit.ui.accounts.loans

import app.overbay.orbit.data.model.LoanInterestMode
import app.overbay.orbit.data.model.LoanPaymentEntry
import app.overbay.orbit.data.model.LoanProfile
import app.overbay.orbit.data.model.RecurrenceFrequency
import app.overbay.orbit.data.model.Transaction
import app.overbay.orbit.data.model.UpcomingItem
import app.overbay.orbit.data.model.UpcomingKind
import app.overbay.orbit.domain.LoanEngine
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class LoanDetailCalculatorTest {

    @Test
    fun computeMatchesLoanEngineAndScopesTransactionsById() {
        val linkedEntry = LoanPaymentEntry(
            id = 1L,
            loanAccountId = 20L,
            paymentDate = "2026-10-01",
            totalPaidCents = 150_000L,
            sourceTransactionId = 101L
        )
        val profile = LoanProfile(
            accountId = 20L,
            interestMode = LoanInterestMode.ANNUAL_RESET,
            openingBalanceCents = 20_000_000L,
            startDate = "2026-09-01",
            aprBps = 500,
            scheduledPaymentCents = 150_000L,
            entries = listOf(linkedEntry),
            linkedHousingUpcomingIds = listOf(501L)
        )
        val linkedTxn = Transaction(
            id = 101L,
            accountId = 1L,
            originalDate = "2026-10-01",
            originalMerchant = "Mortgage Servicer",
            originalAmountCents = -150_000L
        )
        val unrelatedTxn = Transaction(
            id = 202L,
            accountId = 1L,
            originalDate = "2026-10-05",
            originalMerchant = "Coffee Shop",
            originalAmountCents = -650L
        )
        val housingUpcoming = UpcomingItem(
            id = 501L,
            name = "HOA",
            kind = UpcomingKind.BILL,
            amountCents = -24_000L,
            nextDate = "2026-11-01",
            frequencyType = RecurrenceFrequency.QUARTERLY
        )

        val todayIso = "2026-10-15"
        val snapshot = LoanDetailCalculator.compute(
            profile = profile,
            transactions = listOf(linkedTxn, unrelatedTxn),
            rules = emptyList(),
            upcomingItems = listOf(housingUpcoming),
            todayIso = todayIso
        )

        val expectedReplay = LoanEngine.replayLedger(profile, profile.entries, todayIso, emptyList())
        val expectedSchedule = LoanEngine.buildAmortizationSchedule(
            profile = profile,
            currentBalanceCents = expectedReplay.currentBalanceCents,
            appliedEntries = expectedReplay.entries,
            asOfDate = todayIso
        )

        assertEquals(20L, snapshot.accountId)
        assertEquals(expectedReplay, snapshot.replay)
        assertEquals(expectedSchedule, snapshot.schedule)
        assertEquals(8_000L, snapshot.relatedHousingMonthlyCents)
        assertTrue(snapshot.transactionsById.containsKey(101L))
        assertFalse(snapshot.transactionsById.containsKey(202L))
    }
}
