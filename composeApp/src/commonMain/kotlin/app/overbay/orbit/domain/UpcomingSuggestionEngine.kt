package app.overbay.orbit.domain

import app.overbay.orbit.data.model.AmountStrategy
import app.overbay.orbit.data.model.Category
import app.overbay.orbit.data.model.RecurrenceFrequency
import app.overbay.orbit.data.model.RecurringCandidate
import app.overbay.orbit.data.model.Transaction
import app.overbay.orbit.data.model.UpcomingKind
import app.overbay.orbit.data.model.cleanMerchantNameForLogo
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

object UpcomingSuggestionEngine {

    private const val MIN_CONFIDENCE = 40
    private const val MAX_CONFIDENCE = 95
    private const val MAX_CANDIDATES = 30
    private const val SINGLE_HIT_RECENCY_DAYS = 45

    private val BANK_NOISE_REGEX = Regex(
        "\\b(ach|pos|debit|credit|recurring|autopay|auto\\s+pay|bill\\s+pay|billpay|web\\s+pmts?|online\\s+pmts?|online\\s+payment|direct\\s+dep|dir\\s+dep|ppd|ccd|des|indn|co\\s+id|checkcard|purchase|payment|pymt|pmt|withdrawal|deposit|electronic)\\b",
        RegexOption.IGNORE_CASE
    )
    private val ALPHANUM_REF_REGEX = Regex("\\b[a-z0-9]*\\d{3,}[a-z0-9]*\\b", RegexOption.IGNORE_CASE)
    private val NON_ALPHANUM_SPACE_REGEX = Regex("[^a-z0-9]+")
    private val MULTI_SPACE_REGEX = Regex("\\s+")

    private val INCOME_KEYWORDS = listOf(
        "payroll", "direct dep", "dir dep", "salary", "wages", "paycheck", "ach credit",
        "adp", "gusto", "paychex", "workday", "dfas", "ssa treas", "va benefit",
        "irs treas", "dividend", "interest paid"
    )
    private val SUBSCRIPTION_MERCHANT_HINTS = listOf(
        "netflix", "spotify", "hulu", "disney", "youtube", "apple.com/bill", "apple one",
        "icloud", "google one", "google storage", "chatgpt", "openai", "claude", "anthropic",
        "cursor", "midjourney", "perplexity", "amazon prime", "prime video", "audible",
        "kindle", "adobe", "microsoft 365", "office 365", "github", "dropbox", "1password",
        "bitwarden", "proton", "nordvpn", "expressvpn", "mullvad", "patreon", "substack",
        "nytimes", "new york times", "wsj", "washington post", "xbox", "playstation",
        "nintendo", "steam", "ea play", "paramount", "peacock", "max.com", "hbo",
        "crunchyroll", "espn+", "fubo", "sling", "siriusxm", "peloton", "planet fitness",
        "ymca", "orangetheory", "la fitness", "equinox", "costco membership", "sams club membership",
        "walmart+", "instacart+", "instacart express", "dashpass", "uber one", "ring", "nest aware",
        "simplisafe", "linkedin", "canva", "figma", "notion", "linear", "slack", "zoom",
        "squarespace", "cloudflare", "digitalocean", "vercel", "heroku", "backblaze", "ynab", "monarch"
    )
    private val BILL_MERCHANT_HINTS = listOf(
        "at&t", "att", "verizon", "t-mobile", "tmobile", "mint mobile", "visible", "cricket",
        "metro by", "comcast", "xfinity", "spectrum", "cox", "optimum", "frontier",
        "centurylink", "google fiber", "starlink", "state farm", "geico", "progressive",
        "allstate", "usaa", "liberty mutual", "lemonade", "farmers ins", "nationwide",
        "travelers", "chubb", "duke energy", "pg&e", "pge", "coned", "con edison",
        "dominion energy", "entergy", "eversource", "xcel energy", "atmos energy",
        "socalgas", "florida power", "fpl", "georgia power", "txu", "reliant",
        "republic services", "waste management", "rocket mortgage", "pennymac", "mr cooper",
        "loandepot", "freedom mortgage", "sofi", "nelnet", "mohela", "aidvantage", "navient",
        "sallie mae", "hoa", "apartment", "property mgmt", "leasing", "water dept",
        "municipal", "electric", "power", "energy", "insurance", "mortgage", "rent payment", "monthly rent"
    )
    private val SUBSCRIPTION_CAT_HINTS = listOf(
        "subscription", "subscriptions", "streaming", "software", "saas", "cloud",
        "membership", "memberships", "app", "apps", "music", "gaming", "news", "media", "hosting"
    )
    private val BILL_CAT_HINTS = listOf(
        "bill", "bills", "utility", "utilities", "electric", "electricity", "gas", "water",
        "sewer", "trash", "waste", "internet", "cable", "phone", "mobile", "wireless",
        "telecom", "insurance", "rent", "mortgage", "housing", "hoa", "loan", "auto loan",
        "student loan", "childcare", "daycare", "tuition", "property tax"
    )
    private val SUBSCRIPTION_DESC_HINTS = listOf("subscription", "membership", "monthly plan", "annual plan", "recurring")
    private val BILL_DESC_HINTS = listOf("bill pay", "billpay", "autopay", "auto pay", "utility", "insurance", "mortgage", "lease", "loan payment")

    fun canonicalMerchantKey(raw: String?): String {
        val cleaned = cleanMerchantNameForLogo(raw)
        val stripped = cleaned
            .lowercase()
            .replace("&", " and ")
            .replace(BANK_NOISE_REGEX, " ")
            .replace(ALPHANUM_REF_REGEX, " ")
            .replace(NON_ALPHANUM_SPACE_REGEX, " ")
            .replace(MULTI_SPACE_REGEX, " ")
            .trim()
        if (stripped.isNotEmpty()) return stripped
        return (raw ?: "")
            .lowercase()
            .replace(NON_ALPHANUM_SPACE_REGEX, " ")
            .replace(MULTI_SPACE_REGEX, " ")
            .trim()
    }

    fun canonicalSuggestionKey(merchant: String, direction: String = "expense"): String =
        "${canonicalMerchantKey(merchant)}|${direction.lowercase()}"

    fun matchesExistingOrDismissed(merchant: String, direction: String, blockedKeys: Set<String>): Boolean {
        if (blockedKeys.isEmpty()) return false
        val normalizedBlocked = buildSet {
            for (raw in blockedKeys) {
                val trimmed = raw.lowercase().trim()
                if (trimmed.isEmpty()) continue
                add(trimmed)
                val base = trimmed.substringBefore('|')
                val dir = trimmed.substringAfter('|', "")
                val canon = canonicalMerchantKey(base)
                if (canon.isNotEmpty()) {
                    if (dir.isNotEmpty()) add("$canon|$dir") else add(canon)
                }
            }
        }
        val canonMerchant = canonicalMerchantKey(merchant)
        val canonFull = canonicalSuggestionKey(merchant, direction)
        val rawLower = merchant.lowercase().trim()
        return normalizedBlocked.contains(canonFull) ||
            normalizedBlocked.contains(canonMerchant) ||
            normalizedBlocked.contains(rawLower) ||
            normalizedBlocked.contains("$rawLower|${direction.lowercase()}")
    }

    private fun containsHint(text: String, hint: String): Boolean {
        if (text.isEmpty() || hint.isEmpty()) return false
        val checkLeft = hint.first().isLetterOrDigit()
        val checkRight = hint.last().isLetterOrDigit()
        var idx = text.indexOf(hint)
        while (idx != -1) {
            val leftOk = !checkLeft || idx == 0 || !text[idx - 1].isLetterOrDigit()
            val end = idx + hint.length
            val rightOk = !checkRight || end == text.length || !text[end].isLetterOrDigit()
            if (leftOk && rightOk) return true
            idx = text.indexOf(hint, idx + 1)
        }
        return false
    }

    private fun matchesAnyHint(text: String, hints: Iterable<String>): Boolean =
        hints.any { containsHint(text, it) }

    fun classifyKind(
        merchant: String,
        direction: String = "expense",
        categoryName: String = "",
        description: String = "",
        amountCents: Cents = 0L,
        frequency: RecurrenceFrequency = RecurrenceFrequency.MONTHLY,
        amountDeviationRatio: Double = 0.0
    ): UpcomingKind {
        if (direction.equals("income", ignoreCase = true)) {
            return UpcomingKind.INCOME
        }
        val merchantLower = merchant.lowercase()
        val descLower = description.lowercase()
        val catLower = categoryName.lowercase()
        val combined = "$merchantLower $descLower"

        if (matchesAnyHint(combined, UpcomingScheduleHelper.GIVING_HINTS) ||
            matchesAnyHint(catLower, UpcomingScheduleHelper.GIVING_CATEGORY_HINTS)
        ) {
            return UpcomingKind.GIVING
        }
        if (matchesAnyHint(catLower, SUBSCRIPTION_CAT_HINTS)) return UpcomingKind.SUBSCRIPTION
        if (matchesAnyHint(catLower, BILL_CAT_HINTS)) return UpcomingKind.BILL
        if (matchesAnyHint(combined, SUBSCRIPTION_MERCHANT_HINTS)) return UpcomingKind.SUBSCRIPTION
        if (matchesAnyHint(combined, BILL_MERCHANT_HINTS)) return UpcomingKind.BILL
        if (matchesAnyHint(descLower, SUBSCRIPTION_DESC_HINTS)) return UpcomingKind.SUBSCRIPTION
        if (matchesAnyHint(descLower, BILL_DESC_HINTS)) return UpcomingKind.BILL

        if (amountCents in 100L..35_00L &&
            amountDeviationRatio <= 0.03 &&
            (frequency == RecurrenceFrequency.MONTHLY || frequency == RecurrenceFrequency.YEARLY)
        ) {
            return UpcomingKind.SUBSCRIPTION
        }
        return UpcomingKind.BILL
    }

    fun detectRecurringCandidates(
        transactions: List<Transaction>,
        existingMerchants: Set<String> = emptySet(),
        todayDate: String = "",
        categoryMap: Map<Long, Category> = emptyMap(),
        maxCandidates: Int? = MAX_CANDIDATES
    ): List<RecurringCandidate> {
        val activeTxns = transactions.filter {
            !it.effectiveIsIgnored && !it.effectiveIsTransfer && it.effectiveAmountCents != 0L
        }
        if (activeTxns.isEmpty()) return emptyList()

        val effectiveToday = if (todayDate.isNotBlank()) {
            todayDate
        } else {
            activeTxns.maxOfOrNull { it.effectiveDate } ?: LocalDateUtils.todayIsoDate()
        }

        val grouped = activeTxns.groupBy { tx ->
            val dir = if (tx.effectiveAmountCents > 0L) "income" else "expense"
            canonicalSuggestionKey(tx.effectiveMerchant, dir)
        }

        val candidates = mutableListOf<RecurringCandidate>()
        for ((key, txns) in grouped) {
            val baseKey = key.substringBefore('|')
            if (baseKey.isBlank()) continue

            val sorted = txns.sortedBy { it.effectiveDate }
            val lastTxn = sorted.last()
            val direction = if (lastTxn.effectiveAmountCents > 0L) "income" else "expense"
            val displayMerchant = cleanDisplayName(lastTxn.effectiveMerchant)
            if (matchesExistingOrDismissed(displayMerchant, direction, existingMerchants) ||
                matchesExistingOrDismissed(lastTxn.effectiveMerchant, direction, existingMerchants)
            ) {
                continue
            }

            val candidate = if (sorted.size >= 2) {
                buildMultiHitCandidate(key, displayMerchant, direction, sorted, effectiveToday, categoryMap)
            } else {
                buildSingleHitCandidate(key, displayMerchant, direction, lastTxn, effectiveToday, categoryMap)
            }
            if (candidate != null) candidates.add(candidate)
        }

        val sortedCandidates = candidates.sortedWith(
            compareByDescending<RecurringCandidate> { it.confidenceScore }
                .thenByDescending { it.transactionCount }
                .thenBy { it.nextProjectedDate }
        )
        return if (maxCandidates != null) sortedCandidates.take(maxCandidates) else sortedCandidates
    }

    private fun buildMultiHitCandidate(
        key: String,
        displayMerchant: String,
        direction: String,
        sorted: List<Transaction>,
        effectiveToday: String,
        categoryMap: Map<Long, Category>
    ): RecurringCandidate? {
        val intervals = mutableListOf<Int>()
        for (i in 0 until sorted.lastIndex) {
            val diff = daysBetweenAbs(sorted[i].effectiveDate, sorted[i + 1].effectiveDate)
            if (diff > 0) intervals.add(diff)
        }
        if (intervals.isEmpty()) return null

        val medianInterval = medianDouble(intervals)
        if (medianInterval < 5.0 || medianInterval > 400.0) return null

        val months = sorted.mapNotNull { LocalDateUtils.parseYearMonth(it.effectiveDate) }.toSet()
        val dayOfMonths = sorted.mapNotNull { LocalDateUtils.parseIsoDate(it.effectiveDate)?.dayOfMonth }
        val isConsistentMonthDay = months.size >= 2 && dayOfMonths.isNotEmpty() &&
            (dayOfMonths.max() - dayOfMonths.min() <= 6 || isEndOfMonthCluster(dayOfMonths))
        val isSemiMonthlyCluster = months.size >= 2 && isSemiMonthlyPattern(dayOfMonths)

        val frequency = when {
            medianInterval in 5.5..8.5 -> RecurrenceFrequency.WEEKLY
            medianInterval in 12.5..16.5 && isSemiMonthlyCluster -> RecurrenceFrequency.SEMIMONTHLY
            medianInterval in 12.5..16.5 -> RecurrenceFrequency.BIWEEKLY
            medianInterval in 25.0..35.0 && months.size >= 2 -> RecurrenceFrequency.MONTHLY
            medianInterval in 54.0..68.0 && months.size >= 2 -> RecurrenceFrequency.BIMONTHLY
            medianInterval in 82.0..99.0 && months.size >= 2 -> RecurrenceFrequency.QUARTERLY
            medianInterval in 345.0..385.0 && months.size >= 2 -> RecurrenceFrequency.YEARLY
            isConsistentMonthDay -> RecurrenceFrequency.MONTHLY
            months.size >= 2 -> RecurrenceFrequency.CUSTOM
            else -> return null
        }

        val spanDays = daysBetweenAbs(sorted.first().effectiveDate, sorted.last().effectiveDate)
        if ((frequency == RecurrenceFrequency.WEEKLY || frequency == RecurrenceFrequency.BIWEEKLY) && spanDays < 6) {
            return null
        }

        val lastTxn = sorted.last()
        val amounts = sorted.map { abs(it.effectiveAmountCents) }
        val medianAmount = medianCents(amounts)
        if (medianAmount <= 0L) return null
        val typicalDev = medianDoubleValues(amounts.map { abs(it - medianAmount).toDouble() / medianAmount.toDouble() })

        val category = lastTxn.effectiveCategoryId?.let { categoryMap[it] }
        val categoryName = category?.name ?: lastTxn.categoryName.orEmpty()
        val description = lastTxn.originalDescription.orEmpty()
        val kind = classifyKind(displayMerchant, direction, categoryName, description, medianAmount, frequency, typicalDev)
        val suggestedStrategy = AmountStrategy.HISTORY_AVERAGE

        val confidence = scoreCandidate(
            kind = kind,
            merchant = displayMerchant,
            categoryName = categoryName,
            description = description,
            frequency = frequency,
            medianInterval = medianInterval,
            transactionCount = sorted.size,
            typicalDeviation = typicalDev,
            latestDate = lastTxn.effectiveDate,
            today = effectiveToday
        )
        if (confidence < MIN_CONFIDENCE) return null

        val (freqInterval, freqUnit) = frequencyUnitPair(frequency, medianInterval)
        val nextDate = projectNextFutureDate(
            latestDate = lastTxn.effectiveDate,
            today = effectiveToday,
            frequency = frequency,
            interval = freqInterval,
            unit = freqUnit
        )
        val tier = confidenceTier(confidence)
        val reason = buildReason(frequency, lastTxn.effectiveDate, sorted.size, typicalDev, kind, suggestedStrategy, description)
        val projectedAmountCents = UpcomingScheduleHelper.buildEstimatePreview(
            merchant = displayMerchant,
            direction = direction,
            amountStrategy = AmountStrategy.HISTORY_AVERAGE,
            lookbackMonths = UpcomingScheduleHelper.DEFAULT_LOOKBACK_MONTHS,
            transactions = sorted,
            todayDate = effectiveToday
        ).estimatedAverageCents ?: medianAmount

        return RecurringCandidate(
            merchant = displayMerchant,
            amountCents = projectedAmountCents,
            frequency = frequency,
            transactionCount = sorted.size,
            confidenceScore = confidence,
            confidenceTier = tier,
            suggestedCategoryId = lastTxn.effectiveCategoryId,
            suggestedAccountId = lastTxn.accountId,
            lastDate = lastTxn.effectiveDate,
            nextProjectedDate = nextDate,
            categoryName = category?.name ?: lastTxn.categoryName,
            intervalDays = medianInterval.roundToInt(),
            key = key,
            name = displayMerchant,
            kind = kind,
            direction = direction,
            sourceTransactionId = lastTxn.id,
            frequencyInterval = freqInterval,
            frequencyUnit = freqUnit,
            reason = reason,
            suggestedAmountStrategy = suggestedStrategy,
            isSingleHitDiscovery = false
        )
    }

    private fun buildSingleHitCandidate(
        key: String,
        displayMerchant: String,
        direction: String,
        tx: Transaction,
        effectiveToday: String,
        categoryMap: Map<Long, Category>
    ): RecurringCandidate? {
        val ageDays = daysBetweenAbs(tx.effectiveDate, effectiveToday)
        if (ageDays > SINGLE_HIT_RECENCY_DAYS) return null

        val amountCents = abs(tx.effectiveAmountCents)
        if (amountCents <= 0L) return null

        val category = tx.effectiveCategoryId?.let { categoryMap[it] }
        val categoryName = category?.name ?: tx.categoryName.orEmpty()
        val catLower = categoryName.lowercase()
        val combined = "${displayMerchant.lowercase()} ${tx.originalMerchant.lowercase()} ${tx.originalDescription.orEmpty().lowercase()}"
        val isNoisyCategory = matchesAnyHint(catLower, UpcomingScheduleHelper.GROCERIES_CATEGORY_HINTS) ||
            matchesAnyHint(catLower, UpcomingScheduleHelper.DINING_CATEGORY_HINTS) ||
            matchesAnyHint(catLower, UpcomingScheduleHelper.SHOPPING_CATEGORY_HINTS)

        val knownSub = matchesAnyHint(combined, SUBSCRIPTION_MERCHANT_HINTS)
        val knownBill = matchesAnyHint(combined, BILL_MERCHANT_HINTS)
        val isPayroll = matchesAnyHint(combined, INCOME_KEYWORDS)
        val isIncomeCat = matchesAnyHint(catLower, UpcomingScheduleHelper.INCOME_CATEGORY_HINTS)
        val isBillCat = matchesAnyHint(catLower, BILL_CAT_HINTS)
        val isGivingSignal = matchesAnyHint(combined, UpcomingScheduleHelper.GIVING_HINTS) ||
            matchesAnyHint(catLower, UpcomingScheduleHelper.GIVING_CATEGORY_HINTS)
        val hasBillDesc = matchesAnyHint(combined, BILL_DESC_HINTS)
        val isIncomeDir = direction.equals("income", ignoreCase = true)

        if (isNoisyCategory && !knownSub) return null

        val matched: Triple<UpcomingKind, RecurrenceFrequency, Pair<Int, String>> = when {
            !isIncomeDir && knownSub -> Triple(UpcomingKind.SUBSCRIPTION, RecurrenceFrequency.MONTHLY, 58 to "Known subscription · 1 recent charge")
            isIncomeDir && (isPayroll || isIncomeCat) && amountCents >= 100_00L -> {
                val freq = if (isPayroll) RecurrenceFrequency.BIWEEKLY else RecurrenceFrequency.MONTHLY
                Triple(UpcomingKind.INCOME, freq, 56 to "Income deposit detected · 1 recent hit")
            }
            !isIncomeDir && (knownBill || (isBillCat && hasBillDesc)) -> Triple(UpcomingKind.BILL, RecurrenceFrequency.MONTHLY, 54 to "Recurring bill detected · 1 recent charge")
            !isIncomeDir && isGivingSignal -> Triple(UpcomingKind.GIVING, RecurrenceFrequency.MONTHLY, 52 to "Giving detected · 1 recent gift")
            else -> return null
        }

        val kind = matched.first
        val frequency = matched.second
        val (confidence, reason) = matched.third
        val (freqInterval, freqUnit) = frequencyUnitPair(frequency, 30.0)
        val nextDate = projectNextFutureDate(tx.effectiveDate, effectiveToday, frequency, freqInterval, freqUnit)

        return RecurringCandidate(
            merchant = displayMerchant,
            amountCents = amountCents,
            frequency = frequency,
            transactionCount = 1,
            confidenceScore = confidence,
            confidenceTier = confidenceTier(confidence),
            suggestedCategoryId = tx.effectiveCategoryId,
            suggestedAccountId = tx.accountId,
            lastDate = tx.effectiveDate,
            nextProjectedDate = nextDate,
            categoryName = category?.name ?: tx.categoryName,
            intervalDays = if (frequency == RecurrenceFrequency.BIWEEKLY) 14 else 30,
            key = key,
            name = displayMerchant,
            kind = kind,
            direction = direction,
            sourceTransactionId = tx.id,
            frequencyInterval = freqInterval,
            frequencyUnit = freqUnit,
            reason = reason,
            suggestedAmountStrategy = AmountStrategy.HISTORY_AVERAGE,
            isSingleHitDiscovery = true
        )
    }

    private fun scoreCandidate(
        kind: UpcomingKind,
        merchant: String,
        categoryName: String,
        description: String,
        frequency: RecurrenceFrequency,
        medianInterval: Double,
        transactionCount: Int,
        typicalDeviation: Double,
        latestDate: String,
        today: String
    ): Int {
        val catLower = categoryName.lowercase()
        val combined = "${merchant.lowercase()} ${description.lowercase()}"
        val knownSub = matchesAnyHint(combined, SUBSCRIPTION_MERCHANT_HINTS)

        val signalScore = when {
            kind == UpcomingKind.INCOME -> 25
            kind == UpcomingKind.GIVING -> 24
            matchesAnyHint(catLower, UpcomingScheduleHelper.DINING_CATEGORY_HINTS) && !knownSub -> -28
            matchesAnyHint(catLower, UpcomingScheduleHelper.GROCERIES_CATEGORY_HINTS) && !knownSub -> -25
            matchesAnyHint(catLower, UpcomingScheduleHelper.SHOPPING_CATEGORY_HINTS) && !knownSub -> -22
            kind == UpcomingKind.BILL && (matchesAnyHint(catLower, BILL_CAT_HINTS) || matchesAnyHint(combined, BILL_MERCHANT_HINTS)) -> 22
            kind == UpcomingKind.SUBSCRIPTION && (matchesAnyHint(catLower, SUBSCRIPTION_CAT_HINTS) || knownSub) -> 20
            else -> 4
        }

        val freqScore = when (frequency) {
            RecurrenceFrequency.MONTHLY -> if (medianInterval in 27.0..34.0) 25 else 16
            RecurrenceFrequency.BIWEEKLY, RecurrenceFrequency.SEMIMONTHLY -> 24
            RecurrenceFrequency.WEEKLY -> 22
            RecurrenceFrequency.BIMONTHLY, RecurrenceFrequency.QUARTERLY -> 20
            RecurrenceFrequency.YEARLY -> 18
            RecurrenceFrequency.CUSTOM -> if (medianInterval in 24.0..38.0) 8 else -12
        }

        val repeatScore = when {
            transactionCount >= 5 -> 20
            transactionCount == 4 -> 15
            transactionCount == 3 -> 10
            else -> 6
        }

        val amountScore = when {
            typicalDeviation <= 0.05 -> 16
            typicalDeviation <= 0.15 -> 10
            typicalDeviation <= 0.30 -> 4
            kind == UpcomingKind.BILL -> 0
            else -> -10
        }

        val ageDays = daysBetweenAbs(latestDate, today)
        val recencyScore = when {
            ageDays <= 45 -> 8
            ageDays <= 95 -> 4
            (frequency == RecurrenceFrequency.QUARTERLY || frequency == RecurrenceFrequency.BIMONTHLY) && ageDays <= 180 -> 0
            frequency == RecurrenceFrequency.YEARLY && ageDays <= 400 -> 2
            else -> -8
        }

        return max(0, min(MAX_CONFIDENCE, 20 + signalScore + freqScore + repeatScore + amountScore + recencyScore))
    }

    private fun buildReason(
        frequency: RecurrenceFrequency,
        latestDate: String,
        count: Int,
        typicalDev: Double,
        kind: UpcomingKind,
        strategy: AmountStrategy,
        description: String
    ): String {
        val freqLabel = when (frequency) {
            RecurrenceFrequency.WEEKLY -> "Weekly"
            RecurrenceFrequency.BIWEEKLY -> "Biweekly"
            RecurrenceFrequency.SEMIMONTHLY -> "Semi-monthly"
            RecurrenceFrequency.MONTHLY -> {
                val dom = LocalDateUtils.parseIsoDate(latestDate)?.dayOfMonth
                if (dom != null) "Monthly ~${ordinalDay(dom)}" else "Monthly"
            }
            RecurrenceFrequency.BIMONTHLY -> "Every 2 months"
            RecurrenceFrequency.QUARTERLY -> "Quarterly"
            RecurrenceFrequency.YEARLY -> "Yearly"
            RecurrenceFrequency.CUSTOM -> "Recurring"
        }
        val qualifier = when {
            kind == UpcomingKind.INCOME && INCOME_KEYWORDS.any { description.lowercase().contains(it) } -> "Payroll detected"
            typicalDev <= 0.02 -> "Exact amount"
            typicalDev > 0.08 && kind == UpcomingKind.BILL -> "Variable avg"
            else -> "Consistent"
        }
        return "$freqLabel · $count hits · $qualifier"
    }

    private fun ordinalDay(day: Int): String = when {
        day in 11..13 -> "${day}th"
        day % 10 == 1 -> "${day}st"
        day % 10 == 2 -> "${day}nd"
        day % 10 == 3 -> "${day}rd"
        else -> "${day}th"
    }

    private fun projectNextFutureDate(
        latestDate: String,
        today: String,
        frequency: RecurrenceFrequency,
        interval: Int,
        unit: String
    ): String {
        var next = advanceOnce(latestDate, frequency, interval, unit)
        var guard = 0
        while (next < today && guard < 240) {
            val advanced = advanceOnce(next, frequency, interval, unit)
            if (advanced == next) break
            next = advanced
            guard++
        }
        return next
    }

    private fun advanceOnce(date: String, frequency: RecurrenceFrequency, interval: Int, unit: String): String {
        if (frequency == RecurrenceFrequency.CUSTOM) {
            val parsed = LocalDateUtils.parseIsoDate(date) ?: return date
            return when (unit.lowercase()) {
                "days" -> LocalDateUtils.formatIsoDate(LocalDateUtils.addDays(parsed, max(1, interval)))
                "weeks" -> LocalDateUtils.formatIsoDate(LocalDateUtils.addDays(parsed, 7 * max(1, interval)))
                else -> UpcomingEngine.advanceInterval(date, RecurrenceFrequency.MONTHLY, max(1, interval))
            }
        }
        return UpcomingEngine.advanceInterval(date, frequency)
    }

    private fun frequencyUnitPair(frequency: RecurrenceFrequency, medianInterval: Double): Pair<Int, String> = when (frequency) {
        RecurrenceFrequency.WEEKLY -> 1 to "weeks"
        RecurrenceFrequency.BIWEEKLY -> 2 to "weeks"
        RecurrenceFrequency.BIMONTHLY -> 2 to "months"
        RecurrenceFrequency.QUARTERLY -> 3 to "months"
        RecurrenceFrequency.YEARLY -> 12 to "months"
        RecurrenceFrequency.CUSTOM -> max(1, medianInterval.roundToInt()) to "days"
        else -> 1 to "months"
    }

    private fun isEndOfMonthCluster(days: List<Int>): Boolean = days.all { it >= 27 || it <= 2 }

    private fun isSemiMonthlyPattern(days: List<Int>): Boolean {
        if (days.size < 3) return false
        val lowHalf = days.count { it <= 12 }
        val midOrHigh = days.count { it in 13..31 }
        return lowHalf >= 1 && midOrHigh >= 1 && (days.max() - days.min() >= 10)
    }

    private fun cleanDisplayName(raw: String): String = cleanMerchantNameForLogo(raw).ifBlank { raw.trim() }

    private fun confidenceTier(score: Int): String = when { score >= 70 -> "HIGH"; score >= 50 -> "MEDIUM"; else -> "LOW" }

    private fun medianDouble(values: List<Int>): Double {
        val s = values.sorted(); val m = s.size / 2
        return if (s.size % 2 == 1) s[m].toDouble() else (s[m - 1] + s[m]) / 2.0
    }

    private fun medianDoubleValues(values: List<Double>): Double {
        if (values.isEmpty()) return 0.0
        val s = values.sorted(); val m = s.size / 2
        return if (s.size % 2 == 1) s[m] else (s[m - 1] + s[m]) / 2.0
    }

    private fun medianCents(values: List<Long>): Long {
        val s = values.sorted(); val m = s.size / 2
        return if (s.size % 2 == 1) s[m] else (s[m - 1] + s[m]) / 2L
    }

    private fun daysBetweenAbs(date1: String, date2: String): Int {
        val d1 = LocalDateUtils.parseIsoDate(date1) ?: return 999
        val d2 = LocalDateUtils.parseIsoDate(date2) ?: return 999
        return abs(LocalDateUtils.daysBetween(d1, d2))
    }
}
