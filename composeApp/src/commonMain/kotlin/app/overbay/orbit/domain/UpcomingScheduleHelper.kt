package app.overbay.orbit.domain

import app.overbay.orbit.data.model.AmountStrategy
import app.overbay.orbit.data.model.Category
import app.overbay.orbit.data.model.RecurrenceFrequency
import app.overbay.orbit.data.model.RecurrenceRule
import app.overbay.orbit.data.model.Transaction
import app.overbay.orbit.data.model.UpcomingItem
import app.overbay.orbit.data.model.UpcomingKind
import app.overbay.orbit.data.model.UpcomingStatus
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
    val lookbackMonths: Int? = null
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
    val next30DaysIncomeCents: Cents = 0L,
    val next30DaysExpenseCents: Cents = 0L,
    val next30DaysNetCents: Cents = 0L,
    val next30DaysCount: Int = 0,
    val next30DaysGivingCents: Cents = 0L,
    val next30DaysBillsCents: Cents = 0L,
    val next30DaysSubscriptionsCents: Cents = 0L
)

object UpcomingScheduleHelper {

    val GIVING_HINTS = setOf(
        "church", "tithe", "charity", "donation", "donations", "ministries",
        "red cross", "united way", "foundation", "nonprofit", "non profit"
    )

    val SUBSCRIPTION_HINTS = setOf(
        "netflix", "spotify", "hulu", "disney", "youtube", "apple.com/bill",
        "icloud", "chatgpt", "openai", "prime", "adobe", "github", "patreon",
        "audible", "xbox", "playstation", "paramount", "peacock", "max.com", "dropbox"
    )

    val GIVING_CATEGORY_HINTS = listOf(
        "charitable", "charity", "church", "donation", "donations", "giving", "nonprofit", "non profit", "tithe"
    )
    val BILL_CATEGORY_HINTS = listOf(
        "bill", "bills", "electric", "gas", "insurance", "internet", "loan", "mortgage", "rent", "utility", "utilities", "water"
    )
    val SOFTWARE_CATEGORY_HINTS = listOf(
        "app", "apps", "cloud", "hosting", "saas", "software", "subscription software", "tech", "technology"
    )
    val INCOME_CATEGORY_HINTS = listOf(
        "income", "paycheck", "payroll", "salary", "wages"
    )
    val GROCERIES_CATEGORY_HINTS = listOf("grocery", "groceries")
    val SHOPPING_CATEGORY_HINTS = listOf("shop", "shopping")
    val DINING_CATEGORY_HINTS = listOf("dining", "drink", "drinks", "restaurant", "restaurants")

    fun categoryConfidenceScore(categoryName: String, direction: String = "expense"): Int {
        val text = categoryName.lowercase().replace(Regex("[^a-z0-9]+"), " ").trim()
        if (direction.equals("income", ignoreCase = true) || INCOME_CATEGORY_HINTS.any { text.contains(it) }) return 25
        if (GIVING_CATEGORY_HINTS.any { text.contains(it) }) return 24
        if (BILL_CATEGORY_HINTS.any { text.contains(it) }) return 22
        if (SOFTWARE_CATEGORY_HINTS.any { text.contains(it) }) return 18
        if (DINING_CATEGORY_HINTS.any { text.contains(it) }) return -28
        if (GROCERIES_CATEGORY_HINTS.any { text.contains(it) }) return -25
        if (SHOPPING_CATEGORY_HINTS.any { text.contains(it) }) return -22
        return 0
    }

    fun frequencyConfidenceScore(averageInterval: Double): Int {
        if (!averageInterval.isFinite() || averageInterval <= 0.0) return -25
        if (averageInterval in 6.0..8.0) return 22
        if (averageInterval in 13.0..15.0) return 24
        if (averageInterval in 27.0..34.0) return 25
        if (averageInterval in 358.0..372.0) return 18

        if (
            (averageInterval in 5.0..9.0) ||
            (averageInterval in 12.0..18.0) ||
            (averageInterval in 24.0..38.0) ||
            (averageInterval in 330.0..400.0)
        ) {
            return 8
        }
        return -25
    }

    fun repeatConfidenceScore(transactionCount: Int): Int {
        return when {
            transactionCount >= 5 -> 20
            transactionCount >= 4 -> 15
            transactionCount >= 3 -> 10
            transactionCount >= 2 -> 4
            else -> 0
        }
    }

    fun amountConsistencyScore(amounts: List<Long>): Int {
        val positive = amounts.filter { it > 0L }
        if (positive.size < 2) return 0
        val avg = positive.average()
        if (avg <= 0.0) return 0
        val maxDev = positive.maxOf { abs(it.toDouble() - avg) / avg }
        return when {
            maxDev <= 0.10 -> 15
            maxDev <= 0.25 -> 8
            else -> -10
        }
    }

    fun recencyConfidenceScore(latestDate: String, today: String = LocalDateUtils.todayIsoDate()): Int {
        val d1 = LocalDateUtils.parseIsoDate(latestDate) ?: return 0
        val d2 = LocalDateUtils.parseIsoDate(today) ?: return 0
        val ageDays = abs(LocalDateUtils.daysBetween(d1, d2))
        return when {
            ageDays <= 45 -> 8
            ageDays <= 90 -> 4
            else -> -8
        }
    }

    fun scoreUpcomingSuggestion(
        categoryName: String,
        merchantName: String,
        direction: String,
        averageInterval: Double,
        transactionCount: Int,
        amounts: List<Long>,
        latestDate: String,
        today: String = LocalDateUtils.todayIsoDate()
    ): Int {
        var catScore = categoryConfidenceScore(categoryName, direction)
        if (catScore == 0) {
            catScore = categoryConfidenceScore(merchantName, direction)
        }
        val raw = 20 +
            catScore +
            frequencyConfidenceScore(averageInterval) +
            repeatConfidenceScore(transactionCount) +
            amountConsistencyScore(amounts) +
            recencyConfidenceScore(latestDate, today)
        return max(0, min(95, raw))
    }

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

    fun findEstimateSourceTransactions(
        merchant: String,
        direction: String,
        transactions: List<Transaction>,
        lookbackMonths: Int? = null,
        todayDate: String = LocalDateUtils.todayIsoDate()
    ): List<Transaction> {
        val targetMerchant = merchant.trim()
        if (targetMerchant.isEmpty()) return emptyList()

        val isIncome = direction.equals("income", ignoreCase = true)
        val cutoffIso = lookbackMonths?.let { months ->
            val clamped = months.coerceIn(1, 24)
            val today = LocalDateUtils.parseIsoDate(todayDate) ?: LocalDateUtils.todayLocalDate()
            LocalDateUtils.formatIsoDate(LocalDateUtils.addMonthsClamped(today, -clamped))
        }

        return transactions
            .filter { txn ->
                !txn.effectiveIsIgnored &&
                    !txn.effectiveIsTransfer &&
                    (if (isIncome) txn.effectiveAmountCents > 0L else txn.effectiveAmountCents < 0L) &&
                    (cutoffIso == null || txn.effectiveDate in cutoffIso..todayDate) &&
                    UpcomingEngine.textMatchScore(targetMerchant, txn.effectiveMerchant) >= UpcomingEngine.MIN_MERCHANT_SCORE
            }
            .sortedByDescending { it.effectiveDate }
    }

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
            (if (lookbackMonths <= 0) 6 else lookbackMonths).coerceIn(1, 24)
        } else {
            null
        }
        val allMatches = findEstimateSourceTransactions(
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
            lookbackMonths = effectiveLookback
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

        val lookbackMonths = (if (item.amountLookbackMonths <= 0) 6 else item.amountLookbackMonths).coerceIn(1, 24)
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
            val horizon = LocalDateUtils.formatIsoDate(LocalDateUtils.addDays(fromParsed, 75))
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
        categoryMap: Map<Long, Category> = emptyMap()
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

        var n30Income = 0L
        var n30Expense = 0L
        var n30Count = 0
        var n30Giving = 0L
        var n30Bills = 0L
        var n30Subs = 0L

        val active = items.filter { it.status == UpcomingStatus.ACTIVE }

        for (item in active) {
            val amount = abs(computeProjectedAmount(item, transactions, todayDate).amountCents)
            val isIncome = item.direction.equals("income", ignoreCase = true) || item.kind == UpcomingKind.INCOME
            val catName = item.categoryId?.let { categoryMap[it]?.name }.orEmpty()
            val text = "${item.name} ${item.merchant ?: ""} ${item.notes ?: ""} $catName".lowercase()
            val isGiving = !isIncome && (item.kind == UpcomingKind.GIVING || GIVING_HINTS.any { text.contains(it) })
            val isSub = !isIncome && !isGiving && item.kind == UpcomingKind.SUBSCRIPTION

            val monthDates = UpcomingEngine.generateDates(item, todayDate, endOfMonthIso)
            for (date in monthDates) {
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

        return UpcomingCashFlowSummary(
            restOfMonthIncomeCents = romIncome,
            restOfMonthExpenseCents = romExpense,
            restOfMonthNetCents = romIncome - romExpense,
            restOfMonthCount = romCount,
            restOfMonthGivingCents = romGiving,
            restOfMonthBillsCents = romBills,
            restOfMonthSubscriptionsCents = romSubs,
            next30DaysIncomeCents = n30Income,
            next30DaysExpenseCents = n30Expense,
            next30DaysNetCents = n30Income - n30Expense,
            next30DaysCount = n30Count,
            next30DaysGivingCents = n30Giving,
            next30DaysBillsCents = n30Bills,
            next30DaysSubscriptionsCents = n30Subs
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
            amountStrategy = candidate.suggestedAmountStrategy
        )
    }
}
