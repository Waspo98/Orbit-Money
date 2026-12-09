package app.overbay.orbit.domain

import app.overbay.orbit.data.model.Account
import app.overbay.orbit.data.model.AccountType
import app.overbay.orbit.data.model.LoanEntryStatus
import app.overbay.orbit.data.model.LoanInterestMode
import app.overbay.orbit.data.model.LoanPaymentEntry
import app.overbay.orbit.data.model.LoanPaymentKind
import app.overbay.orbit.data.model.LoanProfile
import app.overbay.orbit.data.model.OrbitWorkspaceSnapshot
import app.overbay.orbit.data.model.RuleAction
import app.overbay.orbit.data.model.RuleActionType
import app.overbay.orbit.data.model.RuleCondition
import app.overbay.orbit.data.model.RuleConditionField
import app.overbay.orbit.data.model.RuleOperator
import app.overbay.orbit.data.model.Transaction
import app.overbay.orbit.data.model.TransactionRule
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class LoanEngineTest {

    @Test
    fun annualResetMatchesExact255kFourPercentMathAcrossYears() {
        val profile = LoanProfile(
            accountId = 2L,
            interestMode = LoanInterestMode.ANNUAL_RESET,
            openingBalanceCents = 25_500_000L, // $255,000.00
            startDate = "2027-01-01",
            aprBps = 400, // 4.00%
            resetMonth = 1,
            scheduledPaymentCents = 140_000L // $1,400.00
        )

        val entries = (1..12).map { m ->
            LoanPaymentEntry(
                id = m.toLong(),
                loanAccountId = 2L,
                paymentDate = "2027-${m.toString().padStart(2, '0')}-01",
                totalPaidCents = 140_000L
            )
        } + LoanPaymentEntry(
            id = 13L,
            loanAccountId = 2L,
            paymentDate = "2028-01-01",
            totalPaidCents = 140_000L
        )

        val replay = LoanEngine.replayLedger(profile, entries, todayIso = "2028-01-15")

        // Year 1: $850 interest / $550 principal per month -> $248,400 after 12 months
        for (i in 0 until 12) {
            assertEquals(85_000L, replay.entries[i].interestCents)
            assertEquals(55_000L, replay.entries[i].principalCents)
        }
        assertEquals(24_840_000L, replay.entries[11].balanceAfterCents)

        // Year 2 (Jan 2028): $248,400 * 4% / 12 = $828 interest / $572 principal -> $247,828
        assertEquals(82_800L, replay.entries[12].interestCents)
        assertEquals(57_200L, replay.entries[12].principalCents)
        assertEquals(24_782_800L, replay.entries[12].balanceAfterCents)
        assertEquals(24_782_800L, replay.currentBalanceCents)
        assertEquals(2028, replay.activeResetLock?.periodYear)
        assertEquals(82_800L, replay.activeResetLock?.lockedMonthlyInterestCents)
    }

    @Test
    fun extraPrincipalLowersBalanceImmediatelyAndLowersNextReset() {
        val profile = LoanProfile(
            accountId = 2L,
            interestMode = LoanInterestMode.ANNUAL_RESET,
            openingBalanceCents = 25_500_000L,
            startDate = "2027-01-01",
            aprBps = 400,
            resetMonth = 1,
            scheduledPaymentCents = 140_000L
        )
        val entries = listOf(
            LoanPaymentEntry(id = 1L, loanAccountId = 2L, paymentDate = "2027-01-01", totalPaidCents = 140_000L),
            LoanPaymentEntry(
                id = 2L,
                loanAccountId = 2L,
                paymentKind = LoanPaymentKind.EXTRA_PRINCIPAL,
                paymentDate = "2027-06-15",
                totalPaidCents = 1_000_000L
            ),
            LoanPaymentEntry(id = 3L, loanAccountId = 2L, paymentDate = "2027-12-01", totalPaidCents = 140_000L),
            LoanPaymentEntry(id = 4L, loanAccountId = 2L, paymentDate = "2028-01-01", totalPaidCents = 140_000L)
        )

        val replay = LoanEngine.replayLedger(profile, entries, todayIso = "2028-01-02")
        assertEquals(0L, replay.entries[1].interestCents)
        assertEquals(1_000_000L, replay.entries[1].principalCents)
        assertEquals(85_000L, replay.entries[2].interestCents)
        assertEquals(24_390_000L, replay.entries[2].balanceAfterCents)
        assertEquals(81_300L, replay.entries[3].interestCents)
        assertEquals(58_700L, replay.entries[3].principalCents)
    }

    @Test
    fun whatIfAccelerationAndStandardDailyZeroModesWork() {
        assertEquals(50_000L, LoanEngine.computeMonthlyInterestCents(10_000_000L, 600))
        assertEquals(30_000L, LoanEngine.computeDailyInterestCents(10_000_000L, 365, 30))

        val profile = LoanProfile(
            accountId = 2L,
            interestMode = LoanInterestMode.ANNUAL_RESET,
            openingBalanceCents = 25_500_000L,
            startDate = "2027-01-01",
            aprBps = 400,
            resetMonth = 1,
            scheduledPaymentCents = 140_000L,
            paymentDayOfMonth = 1
        )
        val whatIf = LoanEngine.computeWhatIf(
            profile = profile,
            currentBalanceCents = 25_500_000L,
            asOfDate = "2027-01-01",
            extraMonthlyCents = 30_000L
        )
        assertFalse(whatIf.schedule.negativeAmortization)
        assertTrue(whatIf.monthsSaved > 50)
        assertTrue(whatIf.interestSavedCents > 2_000_000L)
    }

    @Test
    fun reconcileSnapshotAutoLinksRuleMatchesRespectsPendingAndStickyUnlink() {
        val checking = Account(id = 1L, name = "Checking", type = AccountType.CHECKING, currentBalanceCents = 500_000L)
        val profile = LoanProfile(
            id = 1L,
            accountId = 2L,
            interestMode = LoanInterestMode.ANNUAL_RESET,
            openingBalanceCents = 25_500_000L,
            startDate = "2027-01-01",
            aprBps = 400,
            resetMonth = 1,
            scheduledPaymentCents = 140_000L,
            autoApplyPending = false
        )
        val mortgage = Account(
            id = 2L,
            name = "Parents Mortgage",
            type = AccountType.MORTGAGE,
            currentBalanceCents = -25_500_000L,
            isManual = true,
            loanProfile = profile
        )
        val rule = TransactionRule(
            id = 10L,
            name = "Parents Mortgage Auto-Link",
            conditions = listOf(
                RuleCondition(field = RuleConditionField.ACCOUNT_ID, operator = RuleOperator.IS, value = "1", targetId = 1L),
                RuleCondition(field = RuleConditionField.MERCHANT, operator = RuleOperator.CONTAINS, value = "Mom & Dad")
            ),
            actions = listOf(
                RuleAction(type = RuleActionType.LINK_LOAN_PAYMENT, value = "2", targetAccountId = 2L, paymentKind = "regular")
            ),
            enabled = true
        )
        val posted1 = Transaction(
            id = 100L, accountId = 1L, originalDate = "2027-01-05",
            originalMerchant = "Zelle Mom & Dad", originalAmountCents = -140_000L, isPending = false
        )
        val posted2 = Transaction(
            id = 101L, accountId = 1L, originalDate = "2027-02-05",
            originalMerchant = "Zelle Mom & Dad", originalAmountCents = -140_000L, isPending = false
        )
        val pending3 = Transaction(
            id = 102L, accountId = 1L, originalDate = "2027-03-05",
            originalMerchant = "Zelle Mom & Dad", originalAmountCents = -140_000L, isPending = true
        )

        val snap = OrbitWorkspaceSnapshot(
            accounts = listOf(checking, mortgage),
            loanProfiles = listOf(profile),
            transactions = listOf(posted1, posted2, pending3),
            rules = listOf(rule)
        )

        val reconciled = LoanEngine.reconcileSnapshot(snap, todayIso = "2027-03-06")
        val updatedMortgage = reconciled.accounts.first { it.id == 2L }
        assertEquals(-25_390_000L, updatedMortgage.currentBalanceCents)
        assertEquals(2, reconciled.loanPaymentEntries.count { it.isApplied })

        val pendingMatches = LoanEngine.findPendingMatchesForLoan(profile, reconciled.transactions, reconciled.rules)
        assertEquals(1, pendingMatches.size)
        assertEquals(102L, pendingMatches.first().id)

        // Sticky unlink tombstone on posted2 prevents re-linking
        val withUnlink = reconciled.copy(
            loanPaymentEntries = reconciled.loanPaymentEntries.map { e ->
                if (e.sourceTransactionId == 101L) e.copy(status = LoanEntryStatus.UNLINKED, matchSource = "user") else e
            }
        )
        val afterSecondReconcile = LoanEngine.reconcileSnapshot(withUnlink, todayIso = "2027-03-06")
        assertEquals(-25_445_000L, afterSecondReconcile.accounts.first { it.id == 2L }.currentBalanceCents)
        assertEquals(1, afterSecondReconcile.loanPaymentEntries.count { it.isApplied })

        // Explicit user_edited entry keeps paymentKind without requiring isUserOverride = true
        val editedSnap = afterSecondReconcile.copy(
            loanPaymentEntries = afterSecondReconcile.loanPaymentEntries.map { e ->
                if (e.sourceTransactionId == 100L) {
                    e.copy(matchSource = "user_edited", paymentKind = LoanPaymentKind.EXTRA_PRINCIPAL, isUserOverride = false)
                } else e
            }
        )
        val afterEditReconcile = LoanEngine.reconcileSnapshot(editedSnap, todayIso = "2027-03-06")
        val editedEntry = afterEditReconcile.loanPaymentEntries.first { it.sourceTransactionId == 100L }
        assertEquals(LoanPaymentKind.EXTRA_PRINCIPAL, editedEntry.paymentKind)
        assertEquals(0L, editedEntry.interestCents)
        assertEquals(140_000L, editedEntry.principalCents)

        // findPendingMatchesForLoan excludes already-linked pending transactions
        val profileWithPendingLinked = profile.copy(
            entries = listOf(LoanPaymentEntry(id = 99L, loanAccountId = 2L, sourceTransactionId = 102L, paymentDate = "2027-03-05", totalPaidCents = 140_000L))
        )
        assertTrue(LoanEngine.findPendingMatchesForLoan(profileWithPendingLinked, reconciled.transactions, reconciled.rules).isEmpty())
    }
}
