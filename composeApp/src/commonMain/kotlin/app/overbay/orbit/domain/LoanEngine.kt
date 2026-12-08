package app.overbay.orbit.domain

import app.overbay.orbit.data.model.BalanceRecordSource
import app.overbay.orbit.data.model.LoanAmortizationSchedule
import app.overbay.orbit.data.model.LoanAnnualResetOverride
import app.overbay.orbit.data.model.LoanEntryStatus
import app.overbay.orbit.data.model.LoanInterestMode
import app.overbay.orbit.data.model.LoanNextResetPreview
import app.overbay.orbit.data.model.LoanPaymentEntry
import app.overbay.orbit.data.model.LoanPaymentKind
import app.overbay.orbit.data.model.LoanProfile
import app.overbay.orbit.data.model.LoanReplayResult
import app.overbay.orbit.data.model.LoanResetLockInfo
import app.overbay.orbit.data.model.LoanScheduleMonth
import app.overbay.orbit.data.model.LoanScheduleYear
import app.overbay.orbit.data.model.LoanWhatIfResult
import app.overbay.orbit.data.model.OrbitWorkspaceSnapshot
import app.overbay.orbit.data.model.RuleActionType
import app.overbay.orbit.data.model.Transaction
import app.overbay.orbit.data.model.TransactionRule
import kotlinx.datetime.LocalDate
import kotlinx.datetime.daysUntil
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/**
 * Pure Kotlin integer-cent loan calculation, ledger replay, and amortization engine.
 * Keeps exact mathematical parity with backend/src/services/loanEngine.js.
 */
object LoanEngine {

    private const val MAX_PROJECTION_MONTHS = 600

    fun computeMonthlyInterestCents(balanceCents: Cents, aprBps: Int): Cents {
        val b = balanceCents.coerceAtLeast(0L)
        val r = aprBps.coerceAtLeast(0).toLong()
        if (b == 0L || r == 0L) return 0L
        return ((b * r) + 60_000L) / 120_000L
    }

    fun computeDailyInterestCents(balanceCents: Cents, aprBps: Int, daysElapsed: Int): Cents {
        val b = balanceCents.coerceAtLeast(0L)
        val r = aprBps.coerceAtLeast(0).toLong()
        val d = daysElapsed.coerceAtLeast(0).toLong()
        if (b == 0L || r == 0L || d == 0L) return 0L
        // Split multiplication safely to avoid Long overflow even for huge balances
        val numerator = b * r
        val high = numerator / 3_650_000L
        val rem = numerator % 3_650_000L
        return (high * d) + ((rem * d + 1_825_000L) / 3_650_000L)
    }

    fun daysBetweenIso(startIso: String, endIso: String): Int {
        val a = LocalDateUtils.parseIsoDate(startIso) ?: return 0
        val b = LocalDateUtils.parseIsoDate(endIso) ?: return 0
        return a.daysUntil(b).coerceAtLeast(0)
    }

    fun resetPeriodYearForDate(isoDate: String, resetMonth: Int = 1): Int {
        val parsed = LocalDateUtils.parseIsoDate(isoDate) ?: return LocalDateUtils.todayLocalDate().year
        val clampedReset = resetMonth.coerceIn(1, 12)
        return if (parsed.monthNumber >= clampedReset) parsed.year else parsed.year - 1
    }

    fun addMonthsIso(isoDate: String, monthsToAdd: Int, preferredDay: Int? = null): String {
        val parsed = LocalDateUtils.parseIsoDate(isoDate) ?: LocalDateUtils.todayLocalDate()
        val totalMonths = (parsed.year * 12) + (parsed.monthNumber - 1) + monthsToAdd
        val targetYear = totalMonths / 12
        val targetMonth = (totalMonths % 12) + 1
        val maxDay = LocalDateUtils.daysInMonth(targetYear, targetMonth)
        val desiredDay = (preferredDay ?: parsed.dayOfMonth).coerceIn(1, 31)
        val clampedDay = min(desiredDay, maxDay)
        return LocalDateUtils.formatIsoDate(LocalDate(targetYear, targetMonth, clampedDay))
    }

    private fun resolveAnnualResetLock(
        profile: LoanProfile,
        periodYear: Int,
        runningBalanceCents: Cents
    ): LoanResetLockInfo {
        val override: LoanAnnualResetOverride? = profile.annualResetOverrides[periodYear.toString()]
        val effectiveBalance = (override?.resetBalanceCents ?: runningBalanceCents).coerceAtLeast(0L)
        val effectiveApr = (override?.aprBps ?: profile.aprBps).coerceAtLeast(0)
        val lockedInterest = (override?.monthlyInterestCents
            ?: computeMonthlyInterestCents(effectiveBalance, effectiveApr)).coerceAtLeast(0L)
        return LoanResetLockInfo(
            periodYear = periodYear,
            resetBalanceCents = effectiveBalance,
            aprBps = effectiveApr,
            lockedMonthlyInterestCents = lockedInterest,
            isOverridden = override != null
        )
    }

    fun replayLedger(
        profile: LoanProfile,
        rawEntries: List<LoanPaymentEntry>,
        todayIso: String = LocalDateUtils.todayIsoDate(),
        pendingMatchedTransactions: List<Transaction> = emptyList()
    ): LoanReplayResult {
        val openingBalance = profile.openingBalanceCents.coerceAtLeast(0L)
        val mode = profile.interestMode
        val aprBps = profile.aprBps.coerceAtLeast(0)
        val resetMonth = profile.resetMonth.coerceIn(1, 12)
        val escrowDefault = profile.escrowPortionCents.coerceAtLeast(0L)

        val appliedEntries = rawEntries
            .filter { it.status == LoanEntryStatus.APPLIED }
            .sortedWith(compareBy<LoanPaymentEntry> { it.paymentDate }.thenBy { it.id })

        var remainingBalance = openingBalance
        var lastAccrualDate = profile.startDate.ifBlank { todayIso }
        var currentPeriodYear: Int? = null
        var currentResetLock: LoanResetLockInfo? = null
        val resetLocksByYear = mutableMapOf<Int, LoanResetLockInfo>()

        var totalPrincipalPaid = 0L
        var totalInterestPaid = 0L
        var totalEscrowPaid = 0L
        var ytdPrincipalPaid = 0L
        var ytdInterestPaid = 0L
        val currentYearPrefix = todayIso.take(4)

        val replayedEntries = appliedEntries.map { entry ->
            val totalPaid = entry.totalPaidCents.coerceAtLeast(0L)
            val paymentDate = entry.paymentDate.ifBlank { todayIso }

            if (mode == LoanInterestMode.ANNUAL_RESET) {
                val pYear = resetPeriodYearForDate(paymentDate, resetMonth)
                if (currentPeriodYear != pYear) {
                    currentPeriodYear = pYear
                    currentResetLock = resolveAnnualResetLock(profile, pYear, remainingBalance)
                    resetLocksByYear[pYear] = currentResetLock!!
                }
            }

            val escrowCents: Cents
            val interestCents: Cents
            val principalCents: Cents

            when {
                entry.isUserOverride -> {
                    escrowCents = entry.escrowCents.coerceAtLeast(0L)
                    interestCents = entry.interestCents.coerceAtLeast(0L)
                    principalCents = min(remainingBalance, entry.principalCents.coerceAtLeast(0L))
                }
                entry.paymentKind == LoanPaymentKind.EXTRA_PRINCIPAL -> {
                    escrowCents = 0L
                    interestCents = 0L
                    principalCents = min(remainingBalance, totalPaid)
                }
                remainingBalance == 0L -> {
                    escrowCents = min(totalPaid, escrowDefault)
                    interestCents = 0L
                    principalCents = 0L
                }
                else -> {
                    escrowCents = min(totalPaid, escrowDefault)
                    val availableForPi = (totalPaid - escrowCents).coerceAtLeast(0L)
                    val calculatedInterest = when (mode) {
                        LoanInterestMode.STANDARD_MONTHLY -> computeMonthlyInterestCents(remainingBalance, aprBps)
                        LoanInterestMode.ANNUAL_RESET -> currentResetLock?.lockedMonthlyInterestCents ?: 0L
                        LoanInterestMode.ZERO_INTEREST -> 0L
                        LoanInterestMode.DAILY_SIMPLE -> {
                            val days = daysBetweenIso(lastAccrualDate, paymentDate)
                            computeDailyInterestCents(remainingBalance, aprBps, days)
                        }
                        LoanInterestMode.FIXED_MANUAL -> 0L
                    }
                    interestCents = min(availableForPi, calculatedInterest)
                    principalCents = min(remainingBalance, (availableForPi - interestCents).coerceAtLeast(0L))
                }
            }

            remainingBalance = (remainingBalance - principalCents).coerceAtLeast(0L)
            if (entry.paymentKind == LoanPaymentKind.REGULAR && paymentDate >= lastAccrualDate) {
                lastAccrualDate = paymentDate
            }

            totalPrincipalPaid += principalCents
            totalInterestPaid += interestCents
            totalEscrowPaid += escrowCents
            if (paymentDate.startsWith(currentYearPrefix)) {
                ytdPrincipalPaid += principalCents
                ytdInterestPaid += interestCents
            }

            entry.copy(
                totalPaidCents = totalPaid,
                principalCents = principalCents,
                interestCents = interestCents,
                escrowCents = escrowCents,
                balanceAfterCents = remainingBalance
            )
        }

        var activeResetLock: LoanResetLockInfo? = null
        var nextResetPreview: LoanNextResetPreview? = null
        if (mode == LoanInterestMode.ANNUAL_RESET) {
            val todayPeriodYear = resetPeriodYearForDate(todayIso, resetMonth)
            activeResetLock = resetLocksByYear[todayPeriodYear]
                ?: resolveAnnualResetLock(profile, todayPeriodYear, remainingBalance)

            val shortProjection = buildAmortizationSchedule(
                profile = profile,
                currentBalanceCents = remainingBalance,
                appliedEntries = replayedEntries,
                asOfDate = todayIso,
                maxMonths = 14
            )
            val nextPeriodMonth = shortProjection.months.firstOrNull { it.resetPeriodYear == todayPeriodYear + 1 }
            if (nextPeriodMonth != null) {
                val nextLock = resolveAnnualResetLock(
                    profile = profile,
                    periodYear = todayPeriodYear + 1,
                    runningBalanceCents = nextPeriodMonth.startingBalanceCents
                )
                val scheduledPi = (profile.scheduledPaymentCents - escrowDefault).coerceAtLeast(0L)
                nextResetPreview = LoanNextResetPreview(
                    periodYear = todayPeriodYear + 1,
                    resetMonth = resetMonth,
                    projectedResetBalanceCents = nextLock.resetBalanceCents,
                    projectedMonthlyInterestCents = nextLock.lockedMonthlyInterestCents,
                    projectedMonthlyPrincipalCents = (scheduledPi - nextLock.lockedMonthlyInterestCents).coerceAtLeast(0L)
                )
            }
        }

        return LoanReplayResult(
            entries = replayedEntries,
            currentBalanceCents = remainingBalance,
            totalPrincipalPaidCents = totalPrincipalPaid,
            totalInterestPaidCents = totalInterestPaid,
            totalEscrowPaidCents = totalEscrowPaid,
            ytdPrincipalPaidCents = ytdPrincipalPaid,
            ytdInterestPaidCents = ytdInterestPaid,
            activeResetLock = activeResetLock,
            nextResetPreview = nextResetPreview,
            lastPaymentDate = replayedEntries.lastOrNull()?.paymentDate,
            pendingMatchedTransactions = pendingMatchedTransactions
        )
    }

    fun buildAmortizationSchedule(
        profile: LoanProfile,
        currentBalanceCents: Cents,
        appliedEntries: List<LoanPaymentEntry> = emptyList(),
        asOfDate: String = LocalDateUtils.todayIsoDate(),
        extraMonthlyCents: Cents = 0L,
        oneTimeLumpSumCents: Cents = 0L,
        maxMonths: Int = MAX_PROJECTION_MONTHS
    ): LoanAmortizationSchedule {
        val mode = profile.interestMode
        val aprBps = profile.aprBps.coerceAtLeast(0)
        val resetMonth = profile.resetMonth.coerceIn(1, 12)
        val escrowPortion = profile.escrowPortionCents.coerceAtLeast(0L)
        val scheduledPayment = profile.scheduledPaymentCents.coerceAtLeast(0L)
        val extraMonthly = extraMonthlyCents.coerceAtLeast(0L)
        val lumpSum = oneTimeLumpSumCents.coerceAtLeast(0L)

        var remainingBalance = (currentBalanceCents.coerceAtLeast(0L) - lumpSum).coerceAtLeast(0L)
        if (remainingBalance == 0L || (scheduledPayment <= escrowPortion && extraMonthly == 0L)) {
            return LoanAmortizationSchedule(
                months = emptyList(),
                years = emptyList(),
                payoffDate = if (remainingBalance == 0L) asOfDate else null,
                totalRemainingInterestCents = 0L,
                totalRemainingPaymentsCents = lumpSum,
                monthsRemaining = 0,
                negativeAmortization = remainingBalance > 0L
            )
        }

        val currentYear = resetPeriodYearForDate(asOfDate, resetMonth)
        var activePeriodYear: Int? = null
        var activeLock: LoanResetLockInfo? = null
        if (mode == LoanInterestMode.ANNUAL_RESET) {
            val existingInPeriod = appliedEntries.firstOrNull {
                it.status == LoanEntryStatus.APPLIED && resetPeriodYearForDate(it.paymentDate, resetMonth) == currentYear
            }
            activePeriodYear = currentYear
            activeLock = if (existingInPeriod != null) {
                val inferredResetBalance = existingInPeriod.balanceAfterCents + existingInPeriod.principalCents
                resolveAnnualResetLock(profile, currentYear, inferredResetBalance)
            } else {
                resolveAnnualResetLock(profile, currentYear, remainingBalance)
            }
        }

        val asOfParsed = LocalDateUtils.parseIsoDate(asOfDate) ?: LocalDateUtils.todayLocalDate()
        val preferredDay = profile.paymentDayOfMonth
            ?: LocalDateUtils.parseIsoDate(profile.startDate)?.dayOfMonth
            ?: asOfParsed.dayOfMonth

        val lastPaymentDate = appliedEntries.lastOrNull { it.status == LoanEntryStatus.APPLIED }?.paymentDate
        var prevDate = lastPaymentDate ?: profile.startDate.ifBlank { asOfDate }
        val paidThisMonth = lastPaymentDate != null && lastPaymentDate.take(7) == asOfDate.take(7)
        val monthOffset = if (!paidThisMonth && preferredDay >= asOfParsed.dayOfMonth) 0 else 1

        val months = mutableListOf<LoanScheduleMonth>()
        var totalRemainingInterest = 0L
        var totalRemainingPayments = lumpSum
        var negativeAmortization = false
        val limit = maxMonths.coerceIn(1, MAX_PROJECTION_MONTHS)

        for (i in 0 until limit) {
            if (remainingBalance <= 0L) break
            val paymentDate = addMonthsIso(asOfDate, monthOffset + i, preferredDay)
            val pYear = resetPeriodYearForDate(paymentDate, resetMonth)
            if (mode == LoanInterestMode.ANNUAL_RESET && pYear != activePeriodYear) {
                activePeriodYear = pYear
                activeLock = resolveAnnualResetLock(profile, pYear, remainingBalance)
            }

            val startingBalance = remainingBalance
            val interestCents = when (mode) {
                LoanInterestMode.STANDARD_MONTHLY -> computeMonthlyInterestCents(remainingBalance, aprBps)
                LoanInterestMode.ANNUAL_RESET -> activeLock?.lockedMonthlyInterestCents ?: 0L
                LoanInterestMode.ZERO_INTEREST, LoanInterestMode.FIXED_MANUAL -> 0L
                LoanInterestMode.DAILY_SIMPLE -> {
                    val days = max(1, daysBetweenIso(prevDate, paymentDate))
                    computeDailyInterestCents(remainingBalance, aprBps, days)
                }
            }

            val piBudget = (scheduledPayment - escrowPortion).coerceAtLeast(0L) + extraMonthly
            if (piBudget <= interestCents && remainingBalance > 0L) {
                negativeAmortization = true
                break
            }

            val principalCents = min(remainingBalance, piBudget - interestCents)
            val actualPayment = principalCents + interestCents + escrowPortion

            remainingBalance = (remainingBalance - principalCents).coerceAtLeast(0L)
            totalRemainingInterest += interestCents
            totalRemainingPayments += actualPayment
            prevDate = paymentDate

            months.add(
                LoanScheduleMonth(
                    monthIndex = i + 1,
                    paymentDate = paymentDate,
                    resetPeriodYear = pYear,
                    startingBalanceCents = startingBalance,
                    paymentCents = actualPayment,
                    principalCents = principalCents,
                    interestCents = interestCents,
                    escrowCents = escrowPortion,
                    endingBalanceCents = remainingBalance,
                    lockedMonthlyInterestCents = if (mode == LoanInterestMode.ANNUAL_RESET) activeLock?.lockedMonthlyInterestCents else null
                )
            )
        }

        val years = linkedMapOf<Int, LoanScheduleYear>()
        for (m in months) {
            val yearKey = m.paymentDate.take(4).toIntOrNull() ?: continue
            val existing = years[yearKey]
            years[yearKey] = if (existing == null) {
                LoanScheduleYear(
                    year = yearKey,
                    startingBalanceCents = m.startingBalanceCents,
                    endingBalanceCents = m.endingBalanceCents,
                    totalPaidCents = m.paymentCents,
                    principalCents = m.principalCents,
                    interestCents = m.interestCents,
                    escrowCents = m.escrowCents,
                    lockedMonthlyInterestCents = m.lockedMonthlyInterestCents,
                    paymentCount = 1
                )
            } else {
                existing.copy(
                    endingBalanceCents = m.endingBalanceCents,
                    totalPaidCents = existing.totalPaidCents + m.paymentCents,
                    principalCents = existing.principalCents + m.principalCents,
                    interestCents = existing.interestCents + m.interestCents,
                    escrowCents = existing.escrowCents + m.escrowCents,
                    paymentCount = existing.paymentCount + 1
                )
            }
        }

        return LoanAmortizationSchedule(
            months = months,
            years = years.values.toList(),
            payoffDate = if (remainingBalance == 0L && months.isNotEmpty()) months.last().paymentDate else null,
            totalRemainingInterestCents = totalRemainingInterest,
            totalRemainingPaymentsCents = totalRemainingPayments,
            monthsRemaining = months.size,
            negativeAmortization = negativeAmortization
        )
    }

    fun computeWhatIf(
        profile: LoanProfile,
        currentBalanceCents: Cents,
        appliedEntries: List<LoanPaymentEntry> = emptyList(),
        asOfDate: String = LocalDateUtils.todayIsoDate(),
        extraMonthlyCents: Cents = 0L,
        oneTimeLumpSumCents: Cents = 0L
    ): LoanWhatIfResult {
        val baseline = buildAmortizationSchedule(
            profile = profile,
            currentBalanceCents = currentBalanceCents,
            appliedEntries = appliedEntries,
            asOfDate = asOfDate
        )
        val accelerated = buildAmortizationSchedule(
            profile = profile,
            currentBalanceCents = currentBalanceCents,
            appliedEntries = appliedEntries,
            asOfDate = asOfDate,
            extraMonthlyCents = extraMonthlyCents,
            oneTimeLumpSumCents = oneTimeLumpSumCents
        )
        return LoanWhatIfResult(
            baselinePayoffDate = baseline.payoffDate,
            acceleratedPayoffDate = accelerated.payoffDate,
            baselineMonthsRemaining = baseline.monthsRemaining,
            acceleratedMonthsRemaining = accelerated.monthsRemaining,
            monthsSaved = (baseline.monthsRemaining - accelerated.monthsRemaining).coerceAtLeast(0),
            baselineInterestCents = baseline.totalRemainingInterestCents,
            acceleratedInterestCents = accelerated.totalRemainingInterestCents,
            interestSavedCents = (baseline.totalRemainingInterestCents - accelerated.totalRemainingInterestCents).coerceAtLeast(0L),
            schedule = accelerated
        )
    }

    fun reconcileSnapshot(
        snapshot: OrbitWorkspaceSnapshot,
        todayIso: String = LocalDateUtils.todayIsoDate()
    ): OrbitWorkspaceSnapshot = LoanReconciliationEngine.reconcileSnapshot(snapshot, todayIso)

    fun findPendingMatchesForLoan(
        profile: LoanProfile,
        transactions: List<Transaction>,
        rules: List<TransactionRule>
    ): List<Transaction> = LoanReconciliationEngine.findPendingMatchesForLoan(profile, transactions, rules)
}
