package app.overbay.orbit.domain

import app.overbay.orbit.data.model.AmountStrategy
import app.overbay.orbit.data.model.Category
import app.overbay.orbit.data.model.RecurrenceFrequency
import app.overbay.orbit.data.model.RecurrenceRule
import app.overbay.orbit.data.model.Transaction
import app.overbay.orbit.data.model.UpcomingItem
import app.overbay.orbit.data.model.UpcomingKind
import app.overbay.orbit.data.model.UpcomingStatus
import app.overbay.orbit.data.model.stripBankMerchantNoise
import kotlinx.datetime.LocalDate
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

data class ProjectedAmountResult(
    val amountCents: Cents,
    val sampleCount: Int,
    val isProjectedAverage: Boolean
)

data class RecurringEstimatePreview(
    val matchingTransactions: List<Transaction> = emptyList(),
    val totalMatchCount: Int = 0,
    val estimatedAverageCents: Cents? = null,
    val lookbackMonths: Int? = null,
    val excludedOutlierCount: Int = 0
)

data class MatchedTransactionHistory(
    val transaction: Transaction,
    val matchScore: Int,
    val matchTier: String
)

data class UpcomingCashFlowSummary(
    val restOfMonthIncomeCents: Cents = 0L,
    val restOfMonthExpenseCents: Cents = 0L,
    val restOfMonthNetCents: Cents = 0L,
    val restOfMonthCount: Int = 0,
    val restOfMonthGivingCents: Cents = 0L,
    val restOfMonthBillsCents: Cents = 0L,
    val restOfMonthSubscriptionsCents: Cents = 0L,
    val restOfMonthAnnualFeesCents: Cents = 0L,
    val next30DaysIncomeCents: Cents = 0L,
    val next30DaysExpenseCents: Cents = 0L,
    val next30DaysNetCents: Cents = 0L,
    val next30DaysCount: Int = 0,
    val next30DaysGivingCents: Cents = 0L,
    val next30DaysBillsCents: Cents = 0L,
    val next30DaysSubscriptionsCents: Cents = 0L,
    val next30DaysAnnualFeesCents: Cents = 0L
)

object UpcomingScheduleHelper {

    const val MIN_ESTIMATE_NAME_SIMILARITY = 0.90
    const val DEFAULT_LOOKBACK_MONTHS = 3
    private val NON_ALPHANUMERIC_REGEX = Regex("[^a-z0-9]+")

    val GIVING_HINTS = setOf(
        "church", "tithe", "charity", "donation", "donations", "ministries",
        "red cross", "united way", "foundation", "nonprofit", "non profit"
    )

    val GIVING_CATEGORY_HINTS = listOf(
        "charitable", "charity", "church", "donation", "donations", "giving", "nonprofit", "non profit", "tithe"
    )
    val INCOME_CATEGORY_HINTS = listOf(
        "income", "paycheck", "payroll", "salary", "wages"
    )
    val GROCERIES_CATEGORY_HINTS = listOf("grocery", "groceries")
    val SHOPPING_CATEGORY_HINTS = listOf("shop", "shopping")
    val DINING_CATEGORY_HINTS = listOf("dining", "drink", "drinks", "restaurant", "restaurants")

    fun detectKind(
        merchant: String,
        direction: String = "expense",
        categoryName: String = "",
        description: String = ""
    ): UpcomingKind = UpcomingSuggestionEngine.classifyKind(
        merchant = merchant,
        direction = direction,
        categoryName = categoryName,
        description = description
    )

    /**
     * Returns normalized Levenshtein similarity in [0.0, 1.0] between two merchant names
     * after lowercasing and collapsing non-alphanumeric punctuation to single spaces.
     * Also checks after stripping bank processor prefixes, store numbers, and reference digits
     * (without stripping corporate words like "Co") so bank-noisy descriptors match their clean names.
     */
    fun merchantNameSimilarity(expected: String, actual: String): Double {
        val rawSim = normalizedLevenshteinSimilarity(expected, actual)
        if (rawSim >= 1.0) return 1.0
        val cleanedSim = normalizedLevenshteinSimilarity(
            stripBankMerchantNoise(expected),
            stripBankMerchantNoise(actual)
        )
        return max(rawSim, cleanedSim)
    }

    private fun normalizedLevenshteinSimilarity(expected: String, actual: String): Double {
        val e = expected.lowercase().replace(NON_ALPHANUMERIC_REGEX, " ").trim()
        val a = actual.lowercase().replace(NON_ALPHANUMERIC_REGEX, " ").trim()
        if (e.isEmpty() || a.isEmpty()) return 0.0
        if (e == a) return 1.0
        val maxLen = max(e.length, a.length)
        val distance = levenshteinDistance(e, a)
        return (1.0 - (distance.toDouble() / maxLen.toDouble())).coerceIn(0.0, 1.0)
    }

    private fun levenshteinDistance(s: String, t: String): Int {
        if (s == t) return 0
        if (s.isEmpty()) return t.length
        if (t.isEmpty()) return s.length
        var prev = IntArray(t.length + 1) { it }
        var curr = IntArray(t.length + 1)
        for (i in s.indices) {
            curr[0] = i + 1
            val sc = s[i]
            for (j in t.indices) {
                val cost = if (sc == t[j]) 0 else 1
                curr[j + 1] = min(min(curr[j] + 1, prev[j + 1] + 1), prev[j] + cost)
            }
            val tmp = prev; prev = curr; curr = tmp
        }
        return prev[t.length]
    }

    /**
     * Iteratively removes the furthest transaction deviating >25% from the rolling average
     * until every retained transaction is within ±25% of the resulting average.
     * Exact integer-cent test: |amt - sum/n| / (sum/n) > 0.25 <=> 4 * |amt * n - sum| > sum.
     */
    private fun filterRollingAverageOutliers(sortedDesc: List<Transaction>): Pair<List<Transaction>, Int> {
        if (sortedDesc.size <= 1) return sortedDesc to 0
        val remaining = sortedDesc.toMutableList()
        var excludedCount = 0
        while (remaining.size > 1) {
            val n = remaining.size.toLong()
            val sum = remaining.sumOf { abs(it.effectiveAmountCents) }
            if (sum <= 0L) break
            var worstIndex = -1
            var worstScaledDiff = -1L
            for (i in remaining.indices) {
                val amt = abs(remaining[i].effectiveAmountCents)
                val scaledDiff = abs(amt * n - sum)
                // Tie-break toward dropping the older transaction (larger index in desc-sorted list)
                if (scaledDiff > worstScaledDiff || (scaledDiff == worstScaledDiff && i > worstIndex)) {
                    worstScaledDiff = scaledDiff
                    worstIndex = i
                }
            }
            if (worstIndex >= 0 && 4L * worstScaledDiff > sum) {
                remaining.removeAt(worstIndex)
                excludedCount++
            } else {
                break
            }
        }
        return remaining to excludedCount
    }

    private fun findEstimateSourceTransactionsWithStats(
        merchant: String,
        direction: String,
        transactions: List<Transaction>,
        lookbackMonths: Int? = null,
        todayDate: String = LocalDateUtils.todayIsoDate()
    ): Pair<List<Transaction>, Int> {
        val targetMerchant = merchant.trim()
        if (targetMerchant.isEmpty()) return emptyList<Transaction>() to 0

        val isIncome = direction.equals("income", ignoreCase = true)
        val cutoffIso = lookbackMonths?.let { months ->
            val clamped = months.coerceIn(1, 24)
            val today = LocalDateUtils.parseIsoDate(todayDate) ?: LocalDateUtils.todayLocalDate()
            LocalDateUtils.formatIsoDate(LocalDateUtils.addMonthsClamped(today, -clamped))
        }

        val nameMatched = transactions
            .filter { txn ->
                !txn.effectiveIsIgnored &&
                    !txn.effectiveIsTransfer &&
                    (if (isIncome) txn.effectiveAmountCents > 0L else txn.effectiveAmountCents < 0L) &&
                    (cutoffIso == null || txn.effectiveDate in cutoffIso..todayDate) &&
                    merchantNameSimilarity(targetMerchant, txn.effectiveMerchant) >= MIN_ESTIMATE_NAME_SIMILARITY
            }
            .sortedByDescending { it.effectiveDate }

        return filterRollingAverageOutliers(nameMatched)
    }

    fun findEstimateSourceTransactions(
        merchant: String,
        direction: String,
        transactions: List<Transaction>,
        lookbackMonths: Int? = null,
        todayDate: String = LocalDateUtils.todayIsoDate()
    ): List<Transaction> = findEstimateSourceTransactionsWithStats(
        merchant = merchant,
        direction = direction,
        transactions = transactions,
        lookbackMonths = lookbackMonths,
        todayDate = todayDate
    ).first

    fun buildEstimatePreview(
        merchant: String,
        direction: String,
        amountStrategy: AmountStrategy,
        lookbackMonths: Int,
        transactions: List<Transaction>,
        todayDate: String = LocalDateUtils.todayIsoDate(),
        maxRows: Int = 5
    ): RecurringEstimatePreview {
        val effectiveLookback = if (amountStrategy == AmountStrategy.HISTORY_AVERAGE) {
            (if (lookbackMonths <= 0) DEFAULT_LOOKBACK_MONTHS else lookbackMonths).coerceIn(1, 24)
        } else {
            null
        }
        val (allMatches, excludedOutliers) = findEstimateSourceTransactionsWithStats(
            merchant = merchant,
            direction = direction,
            transactions = transactions,
            lookbackMonths = effectiveLookback,
            todayDate = todayDate
        )
        val avgCents = if (allMatches.isNotEmpty()) {
            allMatches.sumOf { abs(it.effectiveAmountCents) } / allMatches.size
        } else {
            null
        }
        return RecurringEstimatePreview(
            matchingTransactions = allMatches.take(maxRows),
            totalMatchCount = allMatches.size,
            estimatedAverageCents = avgCents,
            lookbackMonths = effectiveLookback,
            excludedOutlierCount = excludedOutliers
        )
    }

    fun computeProjectedAmount(
        item: UpcomingItem,
        transactions: List<Transaction>,
        todayDate: String = LocalDateUtils.todayIsoDate()
    ): ProjectedAmountResult {
        if (item.amountStrategy == AmountStrategy.FIXED) {
            return ProjectedAmountResult(
                amountCents = item.amountCents,
                sampleCount = 0,
                isProjectedAverage = false
            )
        }

        val lookbackMonths = (if (item.amountLookbackMonths <= 0) DEFAULT_LOOKBACK_MONTHS else item.amountLookbackMonths).coerceIn(1, 24)
        val targetMerchant = item.merchant ?: item.name
        val resolvedDirection = if (item.direction.equals("income", ignoreCase = true) || item.kind == UpcomingKind.INCOME) {
            "income"
        } else {
            "expense"
        }
        val matching = findEstimateSourceTransactions(
            merchant = targetMerchant,
            direction = resolvedDirection,
            transactions = transactions,
            lookbackMonths = lookbackMonths,
            todayDate = todayDate
        )

        if (matching.isEmpty()) {
            return ProjectedAmountResult(
                amountCents = item.amountCents,
                sampleCount = 0,
                isProjectedAverage = false
            )
        }

        val sum = matching.sumOf { abs(it.effectiveAmountCents) }
        val avg = sum / matching.size
        return ProjectedAmountResult(
            amountCents = avg,
            sampleCount = matching.size,
            isProjectedAverage = true
        )
    }

    fun advanceRecurrence(item: UpcomingItem, fromDate: String = item.nextDate): String {
        val rule = item.recurrenceRule
        if (rule != null) {
            val fromParsed = LocalDateUtils.parseIsoDate(fromDate) ?: return fromDate
            val horizon = LocalDateUtils.formatIsoDate(LocalDateUtils.addDays(fromParsed, 400))
            val futureDates = UpcomingEngine.generateDates(item, fromDate, horizon)
            val next = futureDates.firstOrNull { it > fromDate }
            if (next != null) return next
        }

        if (item.frequencyType == RecurrenceFrequency.SEMIMONTHLY) {
            val fromParsed = LocalDateUtils.parseIsoDate(fromDate) ?: return fromDate
            val horizon = LocalDateUtils.formatIsoDate(LocalDateUtils.addDays(fromParsed, 45))
            val futureDates = UpcomingEngine.generateDates(item, fromDate, horizon)
            val next = futureDates.firstOrNull { it > fromDate }
            if (next != null) return next
        }

        if (item.frequencyType == RecurrenceFrequency.CUSTOM) {
            val d = LocalDateUtils.parseIsoDate(fromDate)
            val interval = max(1, item.frequencyInterval)
            if (d != null) {
                if (item.frequencyUnit.equals("days", ignoreCase = true)) {
                    return LocalDateUtils.formatIsoDate(LocalDateUtils.addDays(d, interval))
                }
                if (item.frequencyUnit.equals("weeks", ignoreCase = true)) {
                    return LocalDateUtils.formatIsoDate(LocalDateUtils.addDays(d, 7 * interval))
                }
            }
        }

        val anchorDay = when (val r = item.recurrenceRule) {
            is RecurrenceRule.MonthDays -> r.days.firstOrNull() ?: 0
            else -> LocalDateUtils.parseIsoDate(item.nextDate)?.dayOfMonth ?: 0
        }
        return UpcomingEngine.advanceInterval(
            date = fromDate,
            frequency = item.frequencyType,
            interval = item.frequencyInterval,
            anchorDay = anchorDay
        )
    }

    fun findMatchingTransactions(
        item: UpcomingItem,
        transactions: List<Transaction>
    ): List<MatchedTransactionHistory> {
        val targetMerchant = item.merchant ?: item.name
        val isIncome = item.direction.equals("income", ignoreCase = true) || item.kind == UpcomingKind.INCOME
        val matches = mutableListOf<MatchedTransactionHistory>()

        for (txn in transactions) {
            if (txn.effectiveIsIgnored || txn.effectiveIsTransfer) continue
            if (if (isIncome) txn.effectiveAmountCents <= 0L else txn.effectiveAmountCents >= 0L) continue
            val score = UpcomingEngine.scoreMatch(
                expectedMerchant = targetMerchant,
                expectedDate = txn.effectiveDate,
                expectedAmountCents = item.amountCents,
                expectedCategoryId = item.categoryId,
                expectedAccountId = item.accountId,
                txn = txn
            )
            if (score >= UpcomingEngine.MIN_MERCHANT_SCORE) {
                val tier = when {
                    score >= 70 -> "HIGH"
                    score >= 50 -> "MEDIUM"
                    else -> "LOW"
                }
                matches.add(MatchedTransactionHistory(txn, score, tier))
            }
        }

        return matches.sortedByDescending { it.transaction.effectiveDate }
    }

    fun calculateCashFlow(
        items: List<UpcomingItem>,
        transactions: List<Transaction>,
        todayDate: String = LocalDateUtils.todayIsoDate(),
        categoryMap: Map<Long, Category> = emptyMap(),
        precomputedAmounts: Map<Long, ProjectedAmountResult>? = null,
        cardAnnualFees: List<CardCycleStatus> = emptyList(),
        matchedDatesByItemId: Map<Long, Set<String>> = emptyMap()
    ): UpcomingCashFlowSummary {
        val today = LocalDateUtils.parseIsoDate(todayDate) ?: return UpcomingCashFlowSummary()
        val daysInCurMonth = LocalDateUtils.daysInMonth(today.year, today.monthNumber)
        val endOfMonthIso = LocalDateUtils.formatIsoDate(LocalDate(today.year, today.monthNumber, daysInCurMonth))
        val next30DaysIso = LocalDateUtils.formatIsoDate(LocalDateUtils.addDays(today, 30))

        var romIncome = 0L
        var romExpense = 0L
        var romCount = 0
        var romGiving = 0L
        var romBills = 0L
        var romSubs = 0L
        var romAnnualFees = 0L

        var n30Income = 0L
        var n30Expense = 0L
        var n30Count = 0
        var n30Giving = 0L
        var n30Bills = 0L
        var n30Subs = 0L
        var n30AnnualFees = 0L

        val active = items.filter { it.status == UpcomingStatus.ACTIVE }

        for (item in active) {
            val amount = abs((precomputedAmounts?.get(item.id) ?: computeProjectedAmount(item, transactions, todayDate)).amountCents)
            val isIncome = item.direction.equals("income", ignoreCase = true) || item.kind == UpcomingKind.INCOME
            val catName = item.categoryId?.let { categoryMap[it]?.name }.orEmpty()
            val text = "${item.name} ${item.merchant ?: ""} ${item.notes ?: ""} $catName".lowercase()
            val isGiving = !isIncome && (item.kind == UpcomingKind.GIVING || GIVING_HINTS.any { text.contains(it) })
            val isSub = !isIncome && !isGiving && item.kind == UpcomingKind.SUBSCRIPTION
            val matchedDates = matchedDatesByItemId[item.id].orEmpty()

            val monthDates = UpcomingEngine.generateDates(item, todayDate, endOfMonthIso)
            for (date in monthDates) {
                if (date in matchedDates) continue
                if (date >= todayDate && date <= endOfMonthIso) {
                    if (isIncome) {
                        romIncome += amount
                    } else {
                        romExpense += amount
                        when {
                            isGiving -> romGiving += amount
                            isSub -> romSubs += amount
                            else -> romBills += amount
                        }
                    }
                    romCount++
                }
            }

            val horizonDates = UpcomingEngine.generateDates(item, todayDate, next30DaysIso)
            for (date in horizonDates) {
                if (date in matchedDates) continue
                if (date >= todayDate && date <= next30DaysIso) {
                    if (isIncome) {
                        n30Income += amount
                    } else {
                        n30Expense += amount
                        when {
                            isGiving -> n30Giving += amount
                            isSub -> n30Subs += amount
                            else -> n30Bills += amount
                        }
                    }
                    n30Count++
                }
            }
        }

        for (card in cardAnnualFees) {
            val feeCents = abs(card.annualFeeCents)
            val feeDateIso = card.nextAnnualFeeDate?.let { LocalDateUtils.formatIsoDate(it) } ?: continue
            if (feeCents <= 0L) continue
            if (feeDateIso in todayDate..endOfMonthIso) {
                romExpense += feeCents
                romAnnualFees += feeCents
                romCount++
            }
            if (feeDateIso in todayDate..next30DaysIso) {
                n30Expense += feeCents
                n30AnnualFees += feeCents
                n30Count++
            }
        }

        return UpcomingCashFlowSummary(
            restOfMonthIncomeCents = romIncome,
            restOfMonthExpenseCents = romExpense,
            restOfMonthNetCents = romIncome - romExpense,
            restOfMonthCount = romCount,
            restOfMonthGivingCents = romGiving,
            restOfMonthBillsCents = romBills,
            restOfMonthSubscriptionsCents = romSubs,
            restOfMonthAnnualFeesCents = romAnnualFees,
            next30DaysIncomeCents = n30Income,
            next30DaysExpenseCents = n30Expense,
            next30DaysNetCents = n30Income - n30Expense,
            next30DaysCount = n30Count,
            next30DaysGivingCents = n30Giving,
            next30DaysBillsCents = n30Bills,
            next30DaysSubscriptionsCents = n30Subs,
            next30DaysAnnualFeesCents = n30AnnualFees
        )
    }

    fun formatRecurrenceSchedule(item: UpcomingItem): String {
        val rule = item.recurrenceRule
        if (rule is RecurrenceRule.MonthDays) {
            val dayLabels = rule.days.map { if (it == -1) "Last Day" else it.toString() }
            return "Monthly on ${dayLabels.joinToString(", ")}"
        }
        if (rule is RecurrenceRule.MonthWeekdays) {
            val weekdayNames = listOf("Sun", "Mon", "Tue", "Wed", "Thu", "Fri", "Sat")
            val ordinalNames = mapOf(1 to "1st", 2 to "2nd", 3 to "3rd", 4 to "4th", -1 to "Last")
            val ordStr = rule.ordinals.mapNotNull { ordinalNames[it] }.joinToString("/")
            val wkStr = rule.weekdays.mapNotNull { weekdayNames.getOrNull(it) }.joinToString("/")
            return "Monthly on $ordStr $wkStr"
        }
        if (item.frequencyType == RecurrenceFrequency.CUSTOM) {
            val unit = item.frequencyUnit.ifBlank { "days" }
            return "Every ${item.frequencyInterval} $unit"
        }
        return item.frequencyType.name.lowercase().replaceFirstChar { it.uppercase() }
    }

    fun toUpcomingItem(candidate: app.overbay.orbit.data.model.RecurringCandidate): UpcomingItem {
        val nextDate = candidate.nextProjectedDate.ifBlank { LocalDateUtils.todayIsoDate() }
        val isIncome = candidate.direction.equals("income", ignoreCase = true) || candidate.kind == UpcomingKind.INCOME
        val resolvedKind = if (isIncome) UpcomingKind.INCOME else candidate.kind
        return UpcomingItem(
            id = 0L,
            name = candidate.name.ifBlank { candidate.merchant },
            kind = resolvedKind,
            source = app.overbay.orbit.data.model.UpcomingSource.SUGGESTION,
            merchant = candidate.merchant,
            amountCents = abs(candidate.amountCents),
            direction = if (isIncome) "income" else "expense",
            frequencyType = candidate.frequency,
            frequencyInterval = candidate.frequencyInterval,
            frequencyUnit = candidate.frequencyUnit,
            nextDate = nextDate,
            categoryId = candidate.suggestedCategoryId,
            accountId = candidate.suggestedAccountId,
            sourceTransactionId = candidate.sourceTransactionId,
            status = UpcomingStatus.ACTIVE,
            amountStrategy = candidate.suggestedAmountStrategy,
            amountLookbackMonths = DEFAULT_LOOKBACK_MONTHS
        )
    }
}
