package app.overbay.orbit.domain

import app.overbay.orbit.data.model.AmountStrategy
import app.overbay.orbit.data.model.OccurrenceStatus
import app.overbay.orbit.data.model.RecurrenceFrequency
import app.overbay.orbit.data.model.RecurrenceRule
import app.overbay.orbit.data.model.Transaction
import app.overbay.orbit.data.model.UpcomingItem
import app.overbay.orbit.data.model.UpcomingKind
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class UpcomingEngineTest {

    @Test
    fun testRecurrenceProjection_weeklySchedule() {
        val item = UpcomingItem(
            id = 1L,
            name = "Weekly Piano Lesson",
            amountCents = 40_00L,
            frequencyType = RecurrenceFrequency.WEEKLY,
            frequencyInterval = 1,
            nextDate = "2026-04-01"
        )

        val dates = UpcomingEngine.generateDates(item, "2026-04-01", "2026-04-28")
        assertEquals(listOf("2026-04-01", "2026-04-08", "2026-04-15", "2026-04-22"), dates)
    }

    @Test
    fun testRecurrenceProjection_biweeklySchedule() {
        val item = UpcomingItem(
            id = 2L,
            name = "Biweekly Paycheck",
            amountCents = 2500_00L,
            direction = "income",
            frequencyType = RecurrenceFrequency.BIWEEKLY,
            frequencyInterval = 1,
            nextDate = "2026-04-03"
        )

        val dates = UpcomingEngine.generateDates(item, "2026-04-01", "2026-04-30")
        assertEquals(listOf("2026-04-03", "2026-04-17"), dates)
    }

    @Test
    fun testRecurrenceProjection_monthlyScheduleClamping() {
        // Month end clamping: January 31st advances to February 28th, then March 31st
        val item = UpcomingItem(
            id = 3L,
            name = "End of Month Bill",
            amountCents = 100_00L,
            frequencyType = RecurrenceFrequency.MONTHLY,
            frequencyInterval = 1,
            nextDate = "2026-01-31"
        )

        val dates = UpcomingEngine.generateDates(item, "2026-01-01", "2026-04-01")
        assertEquals(listOf("2026-01-31", "2026-02-28", "2026-03-31"), dates)
    }

    @Test
    fun testRecurrenceProjection_customMonthDaysRule() {
        val item = UpcomingItem(
            id = 4L,
            name = "Split Mortgage",
            amountCents = 900_00L,
            nextDate = "2026-04-01",
            recurrenceRule = RecurrenceRule.MonthDays(listOf(1, 15))
        )

        val dates = UpcomingEngine.generateDates(item, "2026-04-01", "2026-04-30")
        assertEquals(listOf("2026-04-01", "2026-04-15"), dates)
    }

    @Test
    fun testUpcomingReconciliation_matchesTransactionWithinGraceAndTolerance() {
        val item = UpcomingItem(
            id = 5L,
            name = "Internet Service",
            merchant = "Comcast Xfinity",
            amountCents = 80_00L,
            nextDate = "2026-04-15"
        )

        // Posted transaction 2 days early with slight variable tax fee ($82.50 vs $80.00)
        val postedTx = Transaction(
            id = 501L,
            accountId = 1L,
            originalDate = "2026-04-13",
            originalMerchant = "COMCAST CABLE COMM",
            originalAmountCents = -82_50L
        )

        val reconciliation = UpcomingEngine.reconcileOccurrences(
            items = listOf(item),
            transactions = listOf(postedTx),
            todayDate = "2026-04-20"
        )

        val matchedOccurrence = reconciliation.occurrences.find { it.upcomingItemId == 5L }
        assertNotNull(matchedOccurrence)
        assertEquals(OccurrenceStatus.MATCHED, matchedOccurrence.status)
        assertEquals(501L, matchedOccurrence.matchedTransactionId)
    }

    @Test
    fun testUpcomingCandidateAutoDetection_detectsMonthlyRecurringBill() {
        val txns = listOf(
            Transaction(id = 601L, accountId = 1L, originalDate = "2026-01-15", originalMerchant = "Spotify USA", originalAmountCents = -12_99L),
            Transaction(id = 602L, accountId = 1L, originalDate = "2026-02-15", originalMerchant = "Spotify USA", originalAmountCents = -12_99L),
            Transaction(id = 603L, accountId = 1L, originalDate = "2026-03-15", originalMerchant = "Spotify USA", originalAmountCents = -12_99L),
            Transaction(id = 604L, accountId = 1L, originalDate = "2026-04-15", originalMerchant = "Spotify USA", originalAmountCents = -12_99L)
        )

        val candidates = UpcomingEngine.detectCandidates(txns)
        val spotify = candidates.find { it.merchant.contains("spotify", ignoreCase = true) }
        assertNotNull(spotify)
        assertEquals(RecurrenceFrequency.MONTHLY, spotify.frequency)
        assertEquals(12_99L, spotify.amountCents)
        assertTrue(spotify.confidenceScore >= 70)
    }

    @Test
    fun testSuggestionEngine_canonicalClusteringAndSubscriptionClassification() {
        val txns = listOf(
            Transaction(id = 701L, accountId = 1L, originalDate = "2026-01-15", originalMerchant = "NETFLIX.COM 800-555-0101", originalAmountCents = -15_49L),
            Transaction(id = 702L, accountId = 1L, originalDate = "2026-02-15", originalMerchant = "NETFLIX.COM 02/15", originalAmountCents = -15_49L),
            Transaction(id = 703L, accountId = 1L, originalDate = "2026-03-15", originalMerchant = "NETFLIX.COM 800-555-0101", originalAmountCents = -15_49L)
        )

        val candidates = UpcomingEngine.detectRecurringCandidates(txns, todayDate = "2026-04-01")
        val netflix = candidates.find { it.merchant.contains("netflix", ignoreCase = true) }
        assertNotNull(netflix)
        assertEquals(UpcomingKind.SUBSCRIPTION, netflix.kind)
        assertEquals("expense", netflix.direction)
        assertEquals(3, netflix.transactionCount)
        assertTrue(netflix.nextProjectedDate >= "2026-04-01")
    }

    @Test
    fun testSuggestionEngine_detectsBiweeklyPayrollIncomeInSameMonth() {
        val txns = listOf(
            Transaction(
                id = 711L,
                accountId = 1L,
                originalDate = "2026-04-01",
                originalMerchant = "ACH DIRECT DEP ACME PAYROLL 20260401",
                originalDescription = "PAYROLL DIRECT DEP",
                originalAmountCents = 2450_00L
            ),
            Transaction(
                id = 712L,
                accountId = 1L,
                originalDate = "2026-04-15",
                originalMerchant = "ACH DIRECT DEP ACME PAYROLL 20260415",
                originalDescription = "PAYROLL DIRECT DEP",
                originalAmountCents = 2450_00L
            )
        )

        val candidates = UpcomingEngine.detectRecurringCandidates(txns, todayDate = "2026-04-20")
        val payroll = candidates.find { it.merchant.contains("acme", ignoreCase = true) }
        assertNotNull(payroll)
        assertEquals(UpcomingKind.INCOME, payroll.kind)
        assertEquals("income", payroll.direction)
        assertEquals(RecurrenceFrequency.BIWEEKLY, payroll.frequency)
        assertTrue(payroll.nextProjectedDate >= "2026-04-20")
    }

    @Test
    fun testSuggestionEngine_detectsVariableUtilityBillWithHistoryAverage() {
        val txns = listOf(
            Transaction(id = 721L, accountId = 1L, originalDate = "2026-01-10", originalMerchant = "Duke Energy", originalAmountCents = -110_00L),
            Transaction(id = 722L, accountId = 1L, originalDate = "2026-02-10", originalMerchant = "Duke Energy", originalAmountCents = -140_00L),
            Transaction(id = 723L, accountId = 1L, originalDate = "2026-03-10", originalMerchant = "Duke Energy", originalAmountCents = -100_00L),
            Transaction(id = 724L, accountId = 1L, originalDate = "2026-04-10", originalMerchant = "Duke Energy", originalAmountCents = -165_00L)
        )

        val candidates = UpcomingEngine.detectRecurringCandidates(txns, todayDate = "2026-04-20")
        val electric = candidates.find { it.merchant.contains("duke", ignoreCase = true) }
        assertNotNull(electric)
        assertEquals(UpcomingKind.BILL, electric.kind)
        assertEquals(AmountStrategy.HISTORY_AVERAGE, electric.suggestedAmountStrategy)
    }

    @Test
    fun testSuggestionEngine_detectsQuarterlyBill() {
        val txns = listOf(
            Transaction(id = 731L, accountId = 1L, originalDate = "2025-10-05", originalMerchant = "Municipal Water Dept", originalAmountCents = -85_00L),
            Transaction(id = 732L, accountId = 1L, originalDate = "2026-01-03", originalMerchant = "Municipal Water Dept", originalAmountCents = -87_00L),
            Transaction(id = 733L, accountId = 1L, originalDate = "2026-04-03", originalMerchant = "Municipal Water Dept", originalAmountCents = -86_00L)
        )

        val candidates = UpcomingEngine.detectRecurringCandidates(txns, todayDate = "2026-04-15")
        val water = candidates.find { it.merchant.contains("water", ignoreCase = true) }
        assertNotNull(water)
        assertEquals(RecurrenceFrequency.QUARTERLY, water.frequency)
        assertTrue(water.confidenceScore >= 50)
    }

    @Test
    fun testSuggestionEngine_filtersBelowMinConfidence75AndDedupesPunctuation() {
        val txns = listOf(
            // Single-hit discovery (score < 75) must now be excluded under MIN_CONFIDENCE = 75
            Transaction(id = 741L, accountId = 1L, originalDate = "2026-04-10", originalMerchant = "Spotify USA", originalAmountCents = -12_99L),
            Transaction(id = 742L, accountId = 1L, originalDate = "2026-04-12", originalMerchant = "Blue Bottle Coffee", originalAmountCents = -6_50L),
            // Existing merchant with punctuation variants must be deduped
            Transaction(id = 743L, accountId = 1L, originalDate = "2026-02-05", originalMerchant = "AT&T WIRELESS #4421", originalAmountCents = -90_00L),
            Transaction(id = 744L, accountId = 1L, originalDate = "2026-03-05", originalMerchant = "AT&T WIRELESS #4421", originalAmountCents = -90_00L),
            Transaction(id = 745L, accountId = 1L, originalDate = "2026-04-05", originalMerchant = "AT&T WIRELESS #4421", originalAmountCents = -90_00L)
        )

        val candidates = UpcomingEngine.detectRecurringCandidates(
            transactions = txns,
            existingMerchants = setOf("at&t wireless"),
            todayDate = "2026-04-20"
        )
        assertNull(candidates.find { it.merchant.contains("spotify", ignoreCase = true) })
        assertNull(candidates.find { it.merchant.contains("blue bottle", ignoreCase = true) })
        assertNull(candidates.find { it.merchant.contains("at&t", ignoreCase = true) || it.merchant.contains("at and t", ignoreCase = true) })
        assertFalse(candidates.any { it.merchant.contains("coffee", ignoreCase = true) })
    }

    @Test
    fun testSuggestionEngine_returnsAllHighConfidenceCandidatesWithoutThirtyCap() {
        val txns = buildList {
            var id = 2000L
            for (i in 1..35) {
                val merchant = "Netflix Plan $i"
                add(Transaction(id = id++, accountId = 1L, originalDate = "2026-02-10", originalMerchant = merchant, originalAmountCents = -15_99L))
                add(Transaction(id = id++, accountId = 1L, originalDate = "2026-03-10", originalMerchant = merchant, originalAmountCents = -15_99L))
                add(Transaction(id = id++, accountId = 1L, originalDate = "2026-04-10", originalMerchant = merchant, originalAmountCents = -15_99L))
            }
        }
        val candidates = UpcomingEngine.detectRecurringCandidates(txns, todayDate = "2026-04-20")
        assertEquals(35, candidates.size)
        assertTrue(candidates.all { it.confidenceScore >= UpcomingSuggestionEngine.MIN_CONFIDENCE })
    }

    @Test
    fun testComputeProjectedAmount_honorsAllLookbackWindowsAndDirection() {
        val txns = listOf(
            // Income credits for Disney Bundle Credit across 18 months (within ±25% of rolling average)
            Transaction(id = 901L, accountId = 1L, originalDate = "2026-11-24", originalMerchant = "$84 Disney Bundle Credit", originalAmountCents = 7_00L),
            Transaction(id = 902L, accountId = 1L, originalDate = "2026-10-24", originalMerchant = "$84 Disney Bundle Credit", originalAmountCents = 7_00L),
            Transaction(id = 903L, accountId = 1L, originalDate = "2026-04-24", originalMerchant = "$84 Disney Bundle Credit", originalAmountCents = 10_00L),
            Transaction(id = 904L, accountId = 1L, originalDate = "2025-08-24", originalMerchant = "$84 Disney Bundle Credit", originalAmountCents = 10_00L),
            // Expense charge with overlapping name must NOT pollute income estimate
            Transaction(id = 905L, accountId = 1L, originalDate = "2026-11-20", originalMerchant = "Disney Bundle", originalAmountCents = -19_99L)
        )

        val item9M = UpcomingItem(
            id = 1L,
            name = "$84 Disney Bundle Credit",
            merchant = "$84 Disney Bundle Credit",
            amountCents = 5_00L,
            kind = UpcomingKind.INCOME,
            direction = "income",
            nextDate = "2026-12-24",
            amountStrategy = AmountStrategy.HISTORY_AVERAGE,
            amountLookbackMonths = 9
        )
        val proj9M = UpcomingScheduleHelper.computeProjectedAmount(item9M, txns, todayDate = "2026-12-13")
        assertTrue(proj9M.isProjectedAverage)
        assertEquals(3, proj9M.sampleCount) // Nov, Oct, Apr (within 9M); excludes Aug 2025 and expense
        assertEquals(8_00L, proj9M.amountCents) // (700 + 700 + 1000) / 3 = 800

        val proj18M = UpcomingScheduleHelper.computeProjectedAmount(item9M.copy(amountLookbackMonths = 18), txns, todayDate = "2026-12-13")
        assertEquals(4, proj18M.sampleCount)
        assertEquals(8_50L, proj18M.amountCents) // (700 + 700 + 1000 + 1000) / 4 = 850

        val preview = UpcomingScheduleHelper.buildEstimatePreview(
            merchant = "$84 Disney Bundle Credit",
            direction = "income",
            amountStrategy = AmountStrategy.HISTORY_AVERAGE,
            lookbackMonths = 18,
            transactions = txns,
            todayDate = "2026-12-13",
            maxRows = 2
        )
        assertEquals(4, preview.totalMatchCount)
        assertEquals(2, preview.matchingTransactions.size)
        assertEquals(901L, preview.matchingTransactions.first().id)
        assertEquals(8_50L, preview.estimatedAverageCents)
    }

    @Test
    fun testProjectionMatching_requiresNinetyPercentNameMatchAndExcludesTwentyFivePercentOutliers() {
        // Name similarity >= 90% passes; partial/prefix < 90% is rejected
        assertEquals(1.0, UpcomingScheduleHelper.merchantNameSimilarity("PepsiCo Payroll", "PepsiCo Payroll"))
        assertTrue(UpcomingScheduleHelper.merchantNameSimilarity("AT&T Wireless", "ATT Wireless") >= 0.90)
        assertTrue(UpcomingScheduleHelper.merchantNameSimilarity("PepsiCo Payroll", "PepsiCo Payrolls") >= 0.90)
        assertTrue(UpcomingScheduleHelper.merchantNameSimilarity("Amazon Prime", "Amazon") < 0.90)
        assertTrue(UpcomingScheduleHelper.merchantNameSimilarity("City Electric", "City Electric Co") < 0.90)

        val txns = listOf(
            // 3 normal paychecks ($2,000) + 1 huge bonus ($10,000) + 1 small $400 adjustment + 1 partial-name mismatch
            Transaction(id = 1201L, accountId = 1L, originalDate = "2026-12-01", originalMerchant = "PepsiCo Payroll", originalAmountCents = 2000_00L),
            Transaction(id = 1202L, accountId = 1L, originalDate = "2026-11-15", originalMerchant = "PepsiCo Payroll", originalAmountCents = 2000_00L),
            Transaction(id = 1203L, accountId = 1L, originalDate = "2026-11-01", originalMerchant = "PepsiCo Payrolls", originalAmountCents = 2000_00L),
            Transaction(id = 1204L, accountId = 1L, originalDate = "2026-10-15", originalMerchant = "PepsiCo Payroll", originalAmountCents = 10000_00L),
            Transaction(id = 1205L, accountId = 1L, originalDate = "2026-10-01", originalMerchant = "PepsiCo Payroll", originalAmountCents = 400_00L),
            Transaction(id = 1206L, accountId = 1L, originalDate = "2026-11-20", originalMerchant = "PepsiCo", originalAmountCents = 2000_00L)
        )

        val preview = UpcomingScheduleHelper.buildEstimatePreview(
            merchant = "PepsiCo Payroll",
            direction = "income",
            amountStrategy = AmountStrategy.HISTORY_AVERAGE,
            lookbackMonths = 3,
            transactions = txns,
            todayDate = "2026-12-13"
        )
        assertEquals(3, preview.totalMatchCount)
        assertEquals(2, preview.excludedOutlierCount) // $10,000 and $400 excluded; "PepsiCo" rejected by <90% name match
        assertEquals(2000_00L, preview.estimatedAverageCents)
        assertEquals(listOf(1201L, 1202L, 1203L), preview.matchingTransactions.map { it.id })

        // Boundary check: exact ±25% is included, >25% is excluded
        val boundaryTxns = listOf(
            Transaction(id = 1211L, accountId = 1L, originalDate = "2026-12-01", originalMerchant = "Duke Energy", originalAmountCents = -100_00L),
            Transaction(id = 1212L, accountId = 1L, originalDate = "2026-11-01", originalMerchant = "Duke Energy", originalAmountCents = -100_00L),
            Transaction(id = 1213L, accountId = 1L, originalDate = "2026-10-01", originalMerchant = "Duke Energy", originalAmountCents = -100_00L),
            Transaction(id = 1214L, accountId = 1L, originalDate = "2026-09-20", originalMerchant = "Duke Energy", originalAmountCents = -150_00L) // +33.3% above 112.50 -> excluded
        )
        val boundaryPreview = UpcomingScheduleHelper.buildEstimatePreview(
            merchant = "Duke Energy",
            direction = "expense",
            amountStrategy = AmountStrategy.HISTORY_AVERAGE,
            lookbackMonths = 3,
            transactions = boundaryTxns,
            todayDate = "2026-12-13"
        )
        assertEquals(3, boundaryPreview.totalMatchCount)
        assertEquals(1, boundaryPreview.excludedOutlierCount)
        assertEquals(100_00L, boundaryPreview.estimatedAverageCents)
    }

    @Test
    fun testSuggestionEngine_candidateAmountMatchesThreeMonthHistoryAverage() {
        val txns = listOf(
            // Older lower paychecks (> 3 months ago) that would drag down an all-time median
            Transaction(id = 1301L, accountId = 1L, originalDate = "2025-11-15", originalMerchant = "PepsiCo Payroll", originalAmountCents = 1800_00L),
            Transaction(id = 1302L, accountId = 1L, originalDate = "2025-12-15", originalMerchant = "PepsiCo Payroll", originalAmountCents = 1850_00L),
            Transaction(id = 1303L, accountId = 1L, originalDate = "2026-01-15", originalMerchant = "PepsiCo Payroll", originalAmountCents = 1900_00L),
            Transaction(id = 1304L, accountId = 1L, originalDate = "2026-02-15", originalMerchant = "PepsiCo Payroll", originalAmountCents = 1950_00L),
            // Recent 3M paychecks + 1 huge bonus outlier
            Transaction(id = 1305L, accountId = 1L, originalDate = "2026-10-15", originalMerchant = "PepsiCo Payroll", originalAmountCents = 2270_00L),
            Transaction(id = 1306L, accountId = 1L, originalDate = "2026-11-15", originalMerchant = "PepsiCo Payroll", originalAmountCents = 2280_00L),
            Transaction(id = 1307L, accountId = 1L, originalDate = "2026-12-01", originalMerchant = "PepsiCo Payroll", originalAmountCents = 2280_00L),
            Transaction(id = 1308L, accountId = 1L, originalDate = "2026-11-20", originalMerchant = "PepsiCo Payroll", originalAmountCents = 9000_00L)
        )
        val candidates = UpcomingEngine.detectRecurringCandidates(txns, todayDate = "2026-12-13")
        val payroll = candidates.find { it.merchant.contains("pepsico", ignoreCase = true) }
        assertNotNull(payroll)
        val preview = UpcomingScheduleHelper.buildEstimatePreview(
            merchant = payroll.merchant,
            direction = payroll.direction,
            amountStrategy = AmountStrategy.HISTORY_AVERAGE,
            lookbackMonths = 3,
            transactions = txns,
            todayDate = "2026-12-13"
        )
        assertEquals(preview.estimatedAverageCents, payroll.amountCents)
        assertEquals(2276_66L, payroll.amountCents)
    }

    @Test
    fun testTextMatchScore_rejectsGenericOnlyTokenOverlap() {
        // Distinct merchants sharing only generic descriptors must NOT match
        assertEquals(0, UpcomingEngine.textMatchScore("PepsiCo Payroll", "InterVarsity Payroll"))
        assertEquals(0, UpcomingEngine.textMatchScore("Duke Energy", "Atmos Energy"))
        assertEquals(0, UpcomingEngine.textMatchScore("State Farm Insurance", "Geico Insurance"))
        assertEquals(0, UpcomingEngine.textMatchScore("Direct Deposit PepsiCo Payroll", "Direct Deposit InterVarsity Payroll"))
        assertEquals(0, UpcomingEngine.textMatchScore("PepsiCo Payroll", "Payroll"))
        assertEquals(0, UpcomingEngine.textMatchScore("Rent", "Different Store"))
        assertEquals(0, UpcomingEngine.textMatchScore("Apple Music", "Apple iCloud"))

        // Legitimate brand/merchant variants must still match
        assertEquals(60, UpcomingEngine.textMatchScore("PepsiCo Payroll", "PepsiCo Payroll"))
        assertTrue(UpcomingEngine.textMatchScore("PepsiCo Payroll", "PepsiCo") >= UpcomingEngine.MIN_MERCHANT_SCORE)
        assertTrue(UpcomingEngine.textMatchScore("Comcast Xfinity", "COMCAST CABLE COMM") >= 40)
        assertTrue(UpcomingEngine.textMatchScore("City Electric", "City Electric Co") >= UpcomingEngine.MIN_MERCHANT_SCORE)
        assertTrue(UpcomingEngine.textMatchScore("ACH DIRECT DEP ACME PAYROLL 20260401", "Acme Payroll") >= UpcomingEngine.MIN_MERCHANT_SCORE)
        assertTrue(UpcomingEngine.textMatchScore("Rent", "Apartment Rent") >= UpcomingEngine.MIN_MERCHANT_SCORE)
    }

    @Test
    fun testEstimatePreviewHistoryAndReconciliation_excludesOtherEmployerPayrollAndWrongDirection() {
        val txns = listOf(
            Transaction(id = 1001L, accountId = 1L, originalDate = "2026-12-11", originalMerchant = "PepsiCo Payroll", originalAmountCents = 2285_28L),
            Transaction(id = 1002L, accountId = 1L, originalDate = "2026-11-30", originalMerchant = "InterVarsity Payroll", originalAmountCents = 3756_57L),
            Transaction(id = 1003L, accountId = 1L, originalDate = "2026-11-27", originalMerchant = "PepsiCo Payroll", originalAmountCents = 2285_30L),
            Transaction(id = 1004L, accountId = 1L, originalDate = "2026-11-20", originalMerchant = "PepsiCo Payroll", originalAmountCents = -50_00L)
        )

        val preview = UpcomingScheduleHelper.buildEstimatePreview(
            merchant = "PepsiCo Payroll",
            direction = "income",
            amountStrategy = AmountStrategy.FIXED,
            lookbackMonths = 6,
            transactions = txns,
            todayDate = "2026-12-13"
        )
        assertEquals(2, preview.totalMatchCount)
        assertEquals(listOf(1001L, 1003L), preview.matchingTransactions.map { it.id })

        val item = UpcomingItem(
            id = 50L,
            name = "PepsiCo Payroll",
            merchant = "PepsiCo Payroll",
            amountCents = 2285_29L,
            kind = UpcomingKind.INCOME,
            direction = "income",
            nextDate = "2026-11-28",
            accountId = 1L,
            amountStrategy = AmountStrategy.HISTORY_AVERAGE,
            amountLookbackMonths = 6
        )

        val projected = UpcomingScheduleHelper.computeProjectedAmount(item, txns, todayDate = "2026-12-13")
        assertTrue(projected.isProjectedAverage)
        assertEquals(2, projected.sampleCount)
        assertEquals(2285_29L, projected.amountCents)

        val history = UpcomingScheduleHelper.findMatchingTransactions(item, txns)
        assertEquals(listOf(1001L, 1003L), history.map { it.transaction.id })

        // Even if only InterVarsity Payroll exists within ±4 days with a similar amount, reconciliation must not match it
        val similarAmountOtherEmployer = Transaction(
            id = 1005L,
            accountId = 1L,
            originalDate = "2026-11-30",
            originalMerchant = "InterVarsity Payroll",
            originalAmountCents = 2300_00L
        )
        val wrongDirectionSameMerchant = Transaction(
            id = 1006L,
            accountId = 1L,
            originalDate = "2026-11-28",
            originalMerchant = "PepsiCo Payroll",
            originalAmountCents = -2285_29L
        )
        val recon = UpcomingEngine.reconcileOccurrences(
            items = listOf(item),
            transactions = listOf(similarAmountOtherEmployer, wrongDirectionSameMerchant),
            todayDate = "2026-12-13"
        )
        assertEquals(0, recon.matchedCount)
    }

    @Test
    fun testSuggestionEngine_neverFlipsExpensesToIncomeAndAvoidsSubstringFalsePositives() {
        // Expense matching payroll/income keywords must stay expense (never INCOME)
        val gustoExpenseKind = UpcomingSuggestionEngine.classifyKind(
            merchant = "Gusto Payroll Services",
            direction = "expense",
            description = "PAYROLL FEE"
        )
        assertEquals(UpcomingKind.BILL, gustoExpenseKind)

        // Single-hit discovery & noisy merchants must all be excluded under MIN_CONFIDENCE = 75
        val categories = mapOf(
            1L to app.overbay.orbit.data.model.Category(id = 1L, name = "Dining"),
            2L to app.overbay.orbit.data.model.Category(id = 2L, name = "Groceries"),
            3L to app.overbay.orbit.data.model.Category(id = 3L, name = "Apparel")
        )
        val txns = listOf(
            Transaction(id = 1101L, accountId = 1L, originalDate = "2026-04-10", originalMerchant = "Spring Creek BBQ", originalAmountCents = -38_00L, originalCategoryId = 1L),
            Transaction(id = 1102L, accountId = 1L, originalDate = "2026-04-11", originalMerchant = "Seattle Coffee Roasters", originalAmountCents = -7_50L, originalCategoryId = 1L),
            Transaction(id = 1103L, accountId = 1L, originalDate = "2026-04-12", originalMerchant = "Costco Wholesale #102", originalAmountCents = -285_40L, originalCategoryId = 2L),
            Transaction(id = 1104L, accountId = 1L, originalDate = "2026-04-13", originalMerchant = "Enterprise Rent-A-Car", originalAmountCents = -190_00L),
            Transaction(id = 1105L, accountId = 1L, originalDate = "2026-04-14", originalMerchant = "Whole Foods Catering", originalAmountCents = -120_00L, originalCategoryId = 2L),
            Transaction(id = 1106L, accountId = 1L, originalDate = "2026-02-15", originalMerchant = "Ring.com Protect Plan", originalAmountCents = -10_00L),
            Transaction(id = 1108L, accountId = 1L, originalDate = "2026-03-15", originalMerchant = "Ring.com Protect Plan", originalAmountCents = -10_00L),
            Transaction(id = 1109L, accountId = 1L, originalDate = "2026-04-15", originalMerchant = "Ring.com Protect Plan", originalAmountCents = -10_00L),
            Transaction(id = 1107L, accountId = 1L, originalDate = "2026-04-16", originalMerchant = "Netflix", originalAmountCents = 15_99L) // refund credit must not become expense subscription
        )
        val candidates = UpcomingEngine.detectRecurringCandidates(
            transactions = txns,
            todayDate = "2026-04-20",
            categoryMap = categories
        )
        assertNull(candidates.find { it.merchant.contains("spring", ignoreCase = true) })
        assertNull(candidates.find { it.merchant.contains("seattle", ignoreCase = true) })
        assertNull(candidates.find { it.merchant.contains("costco", ignoreCase = true) })
        assertNull(candidates.find { it.merchant.contains("enterprise", ignoreCase = true) })
        assertNull(candidates.find { it.merchant.contains("catering", ignoreCase = true) })
        assertNull(candidates.find { it.merchant.contains("netflix", ignoreCase = true) })
        val ring = candidates.find { it.merchant.contains("ring", ignoreCase = true) }
        assertNotNull(ring)
        assertEquals(UpcomingKind.SUBSCRIPTION, ring.kind)
        assertEquals("expense", ring.direction)
        assertTrue(ring.confidenceScore >= UpcomingSuggestionEngine.MIN_CONFIDENCE)
    }

    @Test
    fun testAutoReconciliation_rollsNextDateForwardAndExcludesPaidOccurrenceFromCashFlow() {
        val internet = UpcomingItem(
            id = 81L,
            name = "Internet",
            merchant = "Comcast Xfinity",
            amountCents = 80_00L,
            kind = UpcomingKind.BILL,
            direction = "expense",
            frequencyType = RecurrenceFrequency.MONTHLY,
            nextDate = "2026-12-15"
        )
        val paycheck = UpcomingItem(
            id = 82L,
            name = "Employer Payroll",
            merchant = "Acme Payroll",
            amountCents = 2500_00L,
            kind = UpcomingKind.INCOME,
            direction = "income",
            frequencyType = RecurrenceFrequency.BIWEEKLY,
            nextDate = "2026-12-14"
        )
        val missedGym = UpcomingItem(
            id = 83L,
            name = "Gym Membership",
            merchant = "Equinox",
            amountCents = 150_00L,
            kind = UpcomingKind.SUBSCRIPTION,
            direction = "expense",
            frequencyType = RecurrenceFrequency.MONTHLY,
            nextDate = "2026-12-05"
        )
        // Posted 2 days early (bill) and 1 day early (income); ignored & transfer copies should be skipped
        val txns = listOf(
            Transaction(id = 3001L, accountId = 1L, originalDate = "2026-12-13", originalMerchant = "COMCAST XFINITY", originalAmountCents = -80_00L),
            Transaction(id = 3002L, accountId = 1L, originalDate = "2026-12-13", originalMerchant = "ACME PAYROLL", originalAmountCents = 2500_00L),
            Transaction(id = 3003L, accountId = 1L, originalDate = "2026-12-05", originalMerchant = "Equinox", originalAmountCents = -150_00L, isIgnored = true),
            Transaction(id = 3004L, accountId = 1L, originalDate = "2026-12-05", originalMerchant = "Equinox", originalAmountCents = -150_00L, isTransfer = true),
            Transaction(id = 3005L, accountId = 1L, originalDate = "2026-12-05", originalMerchant = "Equinox", originalAmountCents = 150_00L) // wrong direction
        )

        val summary = UpcomingReconciliationEngine.reconcileAndResolve(
            items = listOf(internet, paycheck, missedGym),
            transactions = txns,
            todayDate = "2026-12-13"
        )

        val internetStatus = summary.scheduleStatuses[81L]
        assertNotNull(internetStatus)
        assertEquals("2027-01-15", internetStatus.effectiveNextDate)
        assertEquals(UpcomingRowBadgeKind.PAID, internetStatus.badgeKind)
        assertEquals(3001L, internetStatus.latestMatchedOccurrence?.matchedTransactionId)
        assertEquals(setOf("2026-12-15"), internetStatus.matchedDates)

        val paycheckStatus = summary.scheduleStatuses[82L]
        assertNotNull(paycheckStatus)
        assertEquals("2026-12-28", paycheckStatus.effectiveNextDate)
        assertEquals(UpcomingRowBadgeKind.PAID, paycheckStatus.badgeKind)
        assertEquals(3002L, paycheckStatus.latestMatchedOccurrence?.matchedTransactionId)
        assertEquals(setOf("2026-12-14"), paycheckStatus.matchedDates)

        val gymStatus = summary.scheduleStatuses[83L]
        assertNotNull(gymStatus)
        assertEquals("2026-12-05", gymStatus.effectiveNextDate)
        assertEquals(UpcomingRowBadgeKind.MISSED, gymStatus.badgeKind)
        assertTrue(gymStatus.matchedDates.isEmpty())

        // CashFlow must NOT re-count Dec 15 Internet or Dec 14 Paycheck; Dec 28 Paycheck IS counted
        val cashFlow = UpcomingScheduleHelper.calculateCashFlow(
            items = listOf(internet, paycheck, missedGym),
            transactions = txns,
            todayDate = "2026-12-13",
            matchedDatesByItemId = summary.scheduleStatuses.mapValues { it.value.matchedDates }
        )
        assertEquals(0L, cashFlow.restOfMonthExpenseCents)
        assertEquals(2500_00L, cashFlow.restOfMonthIncomeCents)
    }

    @Test
    fun testAutoReconciliation_multiCycleCatchupPreservesMonthEndAnchorAndRespectsSuppressedReset() {
        val monthEndBill = UpcomingItem(
            id = 84L,
            name = "Rent",
            merchant = "Oakwood Apartments",
            amountCents = 1800_00L,
            frequencyType = RecurrenceFrequency.MONTHLY,
            nextDate = "2026-01-31"
        )
        val txns = listOf(
            Transaction(id = 3101L, accountId = 1L, originalDate = "2026-01-31", originalMerchant = "Oakwood Apartments", originalAmountCents = -1800_00L),
            Transaction(id = 3102L, accountId = 1L, originalDate = "2026-02-28", originalMerchant = "Oakwood Apartments", originalAmountCents = -1800_00L)
        )

        val summary = UpcomingReconciliationEngine.reconcileAndResolve(
            items = listOf(monthEndBill),
            transactions = txns,
            todayDate = "2026-03-02"
        )
        val status = summary.scheduleStatuses[84L]
        assertNotNull(status)
        assertEquals("2026-03-31", status.effectiveNextDate)
        assertEquals(UpcomingRowBadgeKind.PAID, status.badgeKind)
        assertEquals(setOf("2026-01-31", "2026-02-28"), status.matchedDates)

        // Suppressing the Feb 28 match reverts effectiveNextDate back to 2026-02-28
        val resetSummary = UpcomingReconciliationEngine.reconcileAndResolve(
            items = listOf(monthEndBill),
            transactions = txns,
            todayDate = "2026-03-02",
            suppressedResetKeys = setOf(84L to "2026-02-28")
        )
        val resetStatus = resetSummary.scheduleStatuses[84L]
        assertNotNull(resetStatus)
        assertEquals("2026-02-28", resetStatus.effectiveNextDate)
        assertFalse("2026-02-28" in resetStatus.matchedDates)
    }

    @Test
    fun testSuggestionEngine_bankNoisyMerchantsAndCorpSuffixesMatchOwnHistoryAverage() {
        assertTrue(UpcomingScheduleHelper.merchantNameSimilarity("AT&T WIRELESS", "AT&T WIRELESS #4421") >= 0.90)
        assertTrue(UpcomingScheduleHelper.merchantNameSimilarity("AT&T WIRELESS #4421", "AT&T WIRELESS #8892") >= 0.90)
        assertTrue(UpcomingScheduleHelper.merchantNameSimilarity("City Electric", "City Electric Co") < 0.90)

        val txns = listOf(
            // Older charge outside 3M window that would pull down all-time median
            Transaction(id = 4100L, accountId = 1L, originalDate = "2025-11-05", originalMerchant = "AT&T WIRELESS #1100", originalAmountCents = -70_00L),
            Transaction(id = 4101L, accountId = 1L, originalDate = "2026-02-05", originalMerchant = "AT&T WIRELESS #4421", originalAmountCents = -90_00L),
            Transaction(id = 4102L, accountId = 1L, originalDate = "2026-03-05", originalMerchant = "AT&T WIRELESS #8892", originalAmountCents = -94_00L),
            Transaction(id = 4103L, accountId = 1L, originalDate = "2026-04-05", originalMerchant = "AT&T WIRELESS #9910", originalAmountCents = -98_00L),
            // Corporate suffix must stay intact on detected suggestion so it matches its own transactions
            Transaction(id = 4104L, accountId = 1L, originalDate = "2026-02-10", originalMerchant = "Netflix.com Inc", originalAmountCents = -15_99L),
            Transaction(id = 4105L, accountId = 1L, originalDate = "2026-03-10", originalMerchant = "Netflix.com Inc", originalAmountCents = -15_99L),
            Transaction(id = 4106L, accountId = 1L, originalDate = "2026-04-10", originalMerchant = "Netflix.com Inc", originalAmountCents = -15_99L)
        )

        val candidates = UpcomingEngine.detectRecurringCandidates(txns, todayDate = "2026-04-20")
        val att = candidates.find { it.merchant.contains("AT&T", ignoreCase = true) }
        val netflix = candidates.find { it.merchant.contains("Netflix", ignoreCase = true) }
        assertNotNull(att)
        assertNotNull(netflix)
        assertEquals(94_00L, att.amountCents)
        assertFalse(att.isVariableAmount) // ~4% deviation <= 8%
        assertFalse(netflix.isVariableAmount)

        // Tracked UpcomingItem from suggestion must match all 3 recent transactions for History Average
        val trackedAtt = UpcomingScheduleHelper.toUpcomingItem(att)
        val attProj = UpcomingScheduleHelper.computeProjectedAmount(trackedAtt, txns, todayDate = "2026-04-20")
        assertTrue(attProj.isProjectedAverage)
        assertEquals(3, attProj.sampleCount)
        assertEquals(94_00L, attProj.amountCents)

        val trackedNetflix = UpcomingScheduleHelper.toUpcomingItem(netflix)
        val netflixProj = UpcomingScheduleHelper.computeProjectedAmount(trackedNetflix, txns, todayDate = "2026-04-20")
        assertTrue(netflixProj.isProjectedAverage)
        assertEquals(3, netflixProj.sampleCount)
        assertEquals(15_99L, netflixProj.amountCents)
    }
}
