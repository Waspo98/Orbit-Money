package app.overbay.orbit.domain

import app.overbay.orbit.data.model.OccurrenceStatus
import app.overbay.orbit.data.model.ProjectedOccurrence
import app.overbay.orbit.data.model.Transaction
import app.overbay.orbit.data.model.UpcomingItem
import app.overbay.orbit.data.model.UpcomingKind
import app.overbay.orbit.data.model.UpcomingStatus
import kotlin.math.abs

enum class UpcomingRowBadgeKind {
    NONE,
    PAID,
    MISSED
}

data class UpcomingItemScheduleStatus(
    val itemId: Long,
    val effectiveNextDate: String,
    val currentOccurrence: ProjectedOccurrence? = null,
    val latestMatchedOccurrence: ProjectedOccurrence? = null,
    val latestMissedOccurrence: ProjectedOccurrence? = null,
    val badgeKind: UpcomingRowBadgeKind = UpcomingRowBadgeKind.NONE,
    val matchedDates: Set<String> = emptySet()
)

data class UpcomingReconciliationSummary(
    val occurrences: List<ProjectedOccurrence>,
    val matchedCount: Int,
    val scheduleStatuses: Map<Long, UpcomingItemScheduleStatus>
)

private data class OccurrenceCandidateMatch(
    val itemId: Long,
    val expectedDate: String,
    val transaction: Transaction,
    val score: Int,
    val daysDiff: Int
)

object UpcomingReconciliationEngine {

    const val LOOKBACK_DAYS = 90
    const val RECENT_STATUS_BADGE_DAYS = 14

    fun reconcileOccurrences(
        items: List<UpcomingItem>,
        transactions: List<Transaction>,
        todayDate: String,
        persistedOccurrences: List<ProjectedOccurrence> = emptyList(),
        projectedAmounts: Map<Long, ProjectedAmountResult> = emptyMap(),
        suppressedResetKeys: Set<Pair<Long, String>> = emptySet(),
        includeMultiCycle: Boolean = false
    ): UpcomingReconciliationResult {
        val summary = reconcileAndResolve(
            items = items,
            transactions = transactions,
            todayDate = todayDate,
            persistedOccurrences = persistedOccurrences,
            projectedAmounts = projectedAmounts,
            suppressedResetKeys = suppressedResetKeys,
            includeMultiCycle = includeMultiCycle
        )
        return UpcomingReconciliationResult(summary.occurrences, summary.matchedCount)
    }

    fun reconcileAndResolve(
        items: List<UpcomingItem>,
        transactions: List<Transaction>,
        todayDate: String,
        persistedOccurrences: List<ProjectedOccurrence> = emptyList(),
        projectedAmounts: Map<Long, ProjectedAmountResult> = emptyMap(),
        suppressedResetKeys: Set<Pair<Long, String>> = emptySet(),
        includeMultiCycle: Boolean = true
    ): UpcomingReconciliationSummary {
        val activeItems = items.filter { it.status == UpcomingStatus.ACTIVE }
        if (activeItems.isEmpty()) {
            return UpcomingReconciliationSummary(emptyList(), 0, emptyMap())
        }

        val persistedByKey = persistedOccurrences
            .filter { it.upcomingItemId > 0L && it.expectedDate.isNotBlank() }
            .associateBy { it.upcomingItemId to it.expectedDate }

        // Reserve transactions already matched by non-suppressed persisted occurrences
        val consumedTxnIds = mutableSetOf<Long>()
        val lockedMatchedByKey = mutableMapOf<Pair<Long, String>, ProjectedOccurrence>()
        for ((key, occ) in persistedByKey) {
            if (key in suppressedResetKeys) continue
            if (occ.status == OccurrenceStatus.MATCHED) {
                lockedMatchedByKey[key] = occ
                occ.matchedTransactionId?.let { consumedTxnIds.add(it) }
            }
        }

        val expectedDatesByItem = mutableMapOf<Long, List<String>>()
        val candidateMatches = mutableListOf<OccurrenceCandidateMatch>()

        val eligibleTransactions = transactions.filter { !it.effectiveIsIgnored && !it.effectiveIsTransfer }

        for (item in activeItems) {
            val expectedDates = buildReconciliationDates(item, todayDate, persistedByKey, includeMultiCycle)
            expectedDatesByItem[item.id] = expectedDates

            val isIncome = item.direction.equals("income", ignoreCase = true) || item.kind == UpcomingKind.INCOME
            val expectedAmountCents = projectedAmounts[item.id]?.amountCents?.takeIf { it > 0L } ?: item.amountCents
            val merchantLabels = listOfNotNull(
                item.merchant?.takeIf { it.isNotBlank() },
                item.name.takeIf { it.isNotBlank() }
            ).distinct()

            for (expectedDate in expectedDates) {
                val key = item.id to expectedDate
                if (key in lockedMatchedByKey || key in suppressedResetKeys) continue

                for (txn in eligibleTransactions) {
                    if (txn.id in consumedTxnIds) continue
                    if (if (isIncome) txn.effectiveAmountCents <= 0L else txn.effectiveAmountCents >= 0L) continue

                    val daysDiff = daysDiffAbs(expectedDate, txn.effectiveDate)
                    if (daysDiff > UpcomingEngine.GRACE_DAYS) continue

                    val score = merchantLabels.maxOfOrNull { label ->
                        UpcomingEngine.scoreMatch(
                            expectedMerchant = label,
                            expectedDate = expectedDate,
                            expectedAmountCents = expectedAmountCents,
                            expectedCategoryId = item.categoryId,
                            expectedAccountId = item.accountId,
                            txn = txn
                        )
                    } ?: 0

                    if (score >= UpcomingEngine.MIN_MATCH_SCORE) {
                        candidateMatches.add(
                            OccurrenceCandidateMatch(
                                itemId = item.id,
                                expectedDate = expectedDate,
                                transaction = txn,
                                score = score,
                                daysDiff = daysDiff
                            )
                        )
                    }
                }
            }
        }

        // Greedy best-match assignment: highest score, then closest date, then earliest cycle
        val autoMatchedByKey = mutableMapOf<Pair<Long, String>, Transaction>()
        val sortedCandidates = candidateMatches.sortedWith(
            compareByDescending<OccurrenceCandidateMatch> { it.score }
                .thenBy { it.daysDiff }
                .thenBy { it.expectedDate }
                .thenBy { it.itemId }
        )
        for (cand in sortedCandidates) {
            val key = cand.itemId to cand.expectedDate
            if (key in autoMatchedByKey || cand.transaction.id in consumedTxnIds) continue
            autoMatchedByKey[key] = cand.transaction
            consumedTxnIds.add(cand.transaction.id)
        }

        val allOccurrences = mutableListOf<ProjectedOccurrence>()
        val occurrencesByItem = mutableMapOf<Long, MutableList<ProjectedOccurrence>>()
        var nextSyntheticId = (persistedOccurrences.maxOfOrNull { it.id } ?: 0L) + 1L

        for (item in activeItems) {
            val itemOccs = mutableListOf<ProjectedOccurrence>()
            val dates = expectedDatesByItem[item.id].orEmpty()
            for (expectedDate in dates) {
                val key = item.id to expectedDate
                val persisted = persistedByKey[key]
                val graceUntil = addDaysIso(expectedDate, UpcomingEngine.GRACE_DAYS)
                val occId = persisted?.id?.takeIf { it > 0L } ?: nextSyntheticId++

                val resolved = when {
                    key in suppressedResetKeys -> ProjectedOccurrence(
                        id = occId,
                        householdId = item.householdId,
                        upcomingItemId = item.id,
                        expectedDate = expectedDate,
                        graceUntil = graceUntil,
                        status = OccurrenceStatus.PENDING
                    )
                    key in lockedMatchedByKey -> lockedMatchedByKey.getValue(key)
                    key in autoMatchedByKey -> {
                        val txn = autoMatchedByKey.getValue(key)
                        ProjectedOccurrence(
                            id = occId,
                            householdId = item.householdId,
                            upcomingItemId = item.id,
                            expectedDate = expectedDate,
                            graceUntil = graceUntil,
                            status = OccurrenceStatus.MATCHED,
                            matchedTransactionId = txn.id,
                            matchedAt = txn.effectiveDate
                        )
                    }
                    persisted?.status == OccurrenceStatus.MISSED -> persisted
                    else -> {
                        val isMissed = todayDate.isNotBlank() && todayDate > graceUntil
                        ProjectedOccurrence(
                            id = occId,
                            householdId = item.householdId,
                            upcomingItemId = item.id,
                            expectedDate = expectedDate,
                            graceUntil = graceUntil,
                            status = if (isMissed) OccurrenceStatus.MISSED else OccurrenceStatus.PENDING,
                            missedAt = if (isMissed) graceUntil else null
                        )
                    }
                }
                itemOccs.add(resolved)
                allOccurrences.add(resolved)
            }
            occurrencesByItem[item.id] = itemOccs
        }

        val statuses = activeItems.associate { item ->
            item.id to resolveItemStatus(item, occurrencesByItem[item.id].orEmpty(), todayDate)
        }
        val matchedCount = allOccurrences.count { it.status == OccurrenceStatus.MATCHED }
        return UpcomingReconciliationSummary(
            occurrences = allOccurrences,
            matchedCount = matchedCount,
            scheduleStatuses = statuses
        )
    }

    private fun buildReconciliationDates(
        item: UpcomingItem,
        todayDate: String,
        persistedByKey: Map<Pair<Long, String>, ProjectedOccurrence>,
        includeMultiCycle: Boolean
    ): List<String> {
        val dates = linkedSetOf<String>()
        val anchor = item.nextDate.ifBlank { todayDate }

        if (!includeMultiCycle) {
            if (anchor.isNotBlank()) dates.add(anchor)
        } else if (todayDate.isNotBlank()) {
            val windowEnd = addDaysIso(todayDate, UpcomingEngine.GRACE_DAYS)
            val lookbackStart = addDaysIso(todayDate, -LOOKBACK_DAYS)
            if (anchor.isNotBlank() && anchor > windowEnd) {
                dates.add(anchor)
            } else {
                val effectiveStart = if (anchor.isNotBlank() && anchor > lookbackStart) anchor else lookbackStart
                val generated = UpcomingEngine.generateDates(item, effectiveStart, windowEnd)
                if (generated.isNotEmpty()) {
                    dates.addAll(generated)
                } else if (anchor.isNotBlank()) {
                    dates.add(anchor)
                }
            }
        } else if (anchor.isNotBlank()) {
            dates.add(anchor)
        }

        // Preserve any persisted matched/missed occurrences so recent Paid/Missed badges survive nextDate advances
        for ((key, occ) in persistedByKey) {
            if (key.first == item.id && occ.status != OccurrenceStatus.PENDING) {
                dates.add(occ.expectedDate)
            }
        }

        return dates.sorted()
    }

    private fun resolveItemStatus(
        item: UpcomingItem,
        itemOccurrences: List<ProjectedOccurrence>,
        todayDate: String
    ): UpcomingItemScheduleStatus {
        val sorted = itemOccurrences.sortedBy { it.expectedDate }
        val matched = sorted.filter { it.status == OccurrenceStatus.MATCHED }
        val matchedDates = matched.map { it.expectedDate }.toSet()
        val latestMatched = matched.maxByOrNull { it.expectedDate }

        val afterLatestMatch = if (latestMatched != null) {
            sorted.filter { it.expectedDate > latestMatched.expectedDate }
        } else {
            sorted
        }

        val nextPending = afterLatestMatch.firstOrNull { it.status == OccurrenceStatus.PENDING }
        val latestMissedAfterMatch = afterLatestMatch.lastOrNull { it.status == OccurrenceStatus.MISSED }

        val effectiveNextDate: String
        val currentOccurrence: ProjectedOccurrence?

        when {
            nextPending != null -> {
                effectiveNextDate = nextPending.expectedDate
                currentOccurrence = nextPending
            }
            latestMissedAfterMatch != null -> {
                effectiveNextDate = latestMissedAfterMatch.expectedDate
                currentOccurrence = latestMissedAfterMatch
            }
            latestMatched != null -> {
                effectiveNextDate = advancePastMatched(item, latestMatched.expectedDate, matchedDates)
                currentOccurrence = null
            }
            else -> {
                effectiveNextDate = item.nextDate
                currentOccurrence = sorted.lastOrNull()
            }
        }

        val isRecentlyMatched = latestMatched != null &&
            latestMissedAfterMatch == null &&
            isWithinRecentBadgeWindow(latestMatched.matchedAt ?: latestMatched.expectedDate, latestMatched.expectedDate, todayDate)

        val isMissedActive = currentOccurrence?.status == OccurrenceStatus.MISSED ||
            (latestMissedAfterMatch != null && isWithinRecentBadgeWindow(latestMissedAfterMatch.expectedDate, latestMissedAfterMatch.expectedDate, todayDate))

        val badgeKind = when {
            isMissedActive -> UpcomingRowBadgeKind.MISSED
            isRecentlyMatched -> UpcomingRowBadgeKind.PAID
            else -> UpcomingRowBadgeKind.NONE
        }

        return UpcomingItemScheduleStatus(
            itemId = item.id,
            effectiveNextDate = effectiveNextDate,
            currentOccurrence = currentOccurrence,
            latestMatchedOccurrence = latestMatched,
            latestMissedOccurrence = latestMissedAfterMatch,
            badgeKind = badgeKind,
            matchedDates = matchedDates
        )
    }

    private fun advancePastMatched(
        item: UpcomingItem,
        fromDate: String,
        matchedDates: Set<String>
    ): String {
        var cursor = UpcomingScheduleHelper.advanceRecurrence(item, fromDate)
        var guard = 0
        while (cursor in matchedDates && guard < 24) {
            val next = UpcomingScheduleHelper.advanceRecurrence(item, cursor)
            if (next == cursor) break
            cursor = next
            guard++
        }
        return cursor
    }

    private fun isWithinRecentBadgeWindow(primaryIso: String, fallbackIso: String, todayDate: String): Boolean {
        if (todayDate.isBlank()) return true
        val ref = primaryIso.take(10).ifBlank { fallbackIso.take(10) }
        val diff = LocalDateUtils.daysBetween(ref, todayDate) ?: return false
        return diff in -UpcomingEngine.GRACE_DAYS..RECENT_STATUS_BADGE_DAYS
    }

    private fun daysDiffAbs(date1: String, date2: String): Int {
        val d1 = LocalDateUtils.parseIsoDate(date1) ?: return 999
        val d2 = LocalDateUtils.parseIsoDate(date2) ?: return 999
        return abs(LocalDateUtils.daysBetween(d1, d2))
    }

    private fun addDaysIso(date: String, days: Int): String =
        LocalDateUtils.parseIsoDate(date)?.let { LocalDateUtils.formatIsoDate(LocalDateUtils.addDays(it, days)) } ?: date
}
