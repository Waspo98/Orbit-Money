package app.overbay.orbit.ui.accounts.loans

import app.overbay.orbit.data.model.LoanAmortizationSchedule
import app.overbay.orbit.data.model.LoanProfile
import app.overbay.orbit.data.model.LoanReplayResult
import app.overbay.orbit.data.model.RecurrenceFrequency
import app.overbay.orbit.data.model.Transaction
import app.overbay.orbit.data.model.TransactionRule
import app.overbay.orbit.data.model.UpcomingItem
import app.overbay.orbit.domain.Cents
import app.overbay.orbit.domain.LoanEngine
import kotlin.math.abs

data class LoanDetailSnapshot(
    val accountId: Long,
    val replay: LoanReplayResult,
    val schedule: LoanAmortizationSchedule,
    val relatedHousingMonthlyCents: Cents,
    val transactionsById: Map<Long, Transaction>
)

object LoanDetailCalculator {
    fun compute(
        profile: LoanProfile,
        transactions: List<Transaction>,
        rules: List<TransactionRule>,
        upcomingItems: List<UpcomingItem>,
        todayIso: String
    ): LoanDetailSnapshot {
        val pendingMatches = LoanEngine.findPendingMatchesForLoan(profile, transactions, rules)
        val replay = LoanEngine.replayLedger(profile, profile.entries, todayIso, pendingMatches)
        val schedule = LoanEngine.buildAmortizationSchedule(
            profile = profile,
            currentBalanceCents = replay.currentBalanceCents,
            appliedEntries = replay.entries,
            asOfDate = todayIso
        )
        val relatedHousingMonthlyCents = if (profile.linkedHousingUpcomingIds.isEmpty()) {
            0L
        } else {
            upcomingItems
                .asSequence()
                .filter { it.id in profile.linkedHousingUpcomingIds }
                .sumOf(::upcomingMonthlyEquivalentCents)
        }
        val referencedTxnIds = replay.entries.mapNotNull { it.sourceTransactionId }.toHashSet()
        val transactionsById = if (referencedTxnIds.isEmpty()) {
            emptyMap()
        } else {
            transactions.asSequence()
                .filter { it.id in referencedTxnIds }
                .associateBy { it.id }
        }
        return LoanDetailSnapshot(
            accountId = profile.accountId,
            replay = replay,
            schedule = schedule,
            relatedHousingMonthlyCents = relatedHousingMonthlyCents,
            transactionsById = transactionsById
        )
    }

    private fun upcomingMonthlyEquivalentCents(item: UpcomingItem): Long {
        val amt = abs(item.amountCents)
        val interval = item.frequencyInterval.coerceAtLeast(1)
        return when (item.frequencyType) {
            RecurrenceFrequency.WEEKLY -> (amt * 52L + 6L * interval) / (12L * interval)
            RecurrenceFrequency.BIWEEKLY -> (amt * 26L + 6L * interval) / (12L * interval)
            RecurrenceFrequency.SEMIMONTHLY -> amt * 2L
            RecurrenceFrequency.MONTHLY -> (amt + interval / 2) / interval
            RecurrenceFrequency.BIMONTHLY -> (amt + 1L) / 2L
            RecurrenceFrequency.QUARTERLY -> (amt + 1L) / 3L
            RecurrenceFrequency.YEARLY -> (amt + 6L) / 12L
            RecurrenceFrequency.CUSTOM -> when (item.frequencyUnit.lowercase()) {
                "days" -> (amt * 365L + (12L * interval) / 2L) / (12L * interval)
                "weeks" -> (amt * 52L + (12L * interval) / 2L) / (12L * interval)
                else -> (amt + interval / 2) / interval
            }
        }
    }
}
