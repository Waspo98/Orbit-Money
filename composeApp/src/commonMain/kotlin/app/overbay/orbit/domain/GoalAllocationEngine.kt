package app.overbay.orbit.domain

import app.overbay.orbit.data.model.Account
import app.overbay.orbit.data.model.AccountAllocationSummary
import app.overbay.orbit.data.model.AccountType
import app.overbay.orbit.data.model.BalanceRecord
import app.overbay.orbit.data.model.Goal
import app.overbay.orbit.data.model.GoalAllocation
import app.overbay.orbit.data.model.GoalAllocationType
import app.overbay.orbit.data.model.GoalEtaInfo
import app.overbay.orbit.data.model.GoalMonthlyPoint
import app.overbay.orbit.data.model.Transaction
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.min

/**
 * Pure Kotlin domain calculation engine for savings goal allocations,
 * multi-account asset attribution, 6-24 month historical reconstructions,
 * over-allocation conflict detection, and trailing pace & ETA projections.
 * Pure Kotlin engine with zero java.* dependencies.
 */
object GoalAllocationEngine {

    /**
     * Eligible accounts are unarchived asset accounts (checking, savings, investment, cash, other).
     */
    fun isAccountEligible(account: Account): Boolean {
        return !account.isArchived && account.type.isAsset
    }

    data class AccountWaterfallPool(
        val balanceCents: Cents,
        val reserveCents: Cents,
        val allocatableCents: Cents,
        val totalFixedCents: Cents,
        val percentPoolCents: Cents
    )

    /**
     * Computes Waterfall allocation pools for a single account:
     * 1. Leave Unallocated (reserve) is protected first: allocatable = max(0, balance - reserve)
     * 2. Fixed-dollar goals claim their amounts next.
     * 3. Percent goals draw from the remaining open balance: percentPool = max(0, allocatable - totalFixed)
     */
    fun computeAccountPool(
        accountBalanceCents: Cents,
        accountAllocations: List<GoalAllocation>
    ): AccountWaterfallPool {
        val balance = max(0L, accountBalanceCents)
        val maxReserve = accountAllocations.maxOfOrNull { it.reserveAmountCents.coerceAtLeast(0L) } ?: 0L
        val allocatable = max(0L, balance - maxReserve)
        val totalFixed = accountAllocations
            .filter { it.allocationType == GoalAllocationType.FIXED }
            .sumOf { it.allocationAmountCents.coerceAtLeast(0L) }
        val percentPool = max(0L, allocatable - totalFixed)
        return AccountWaterfallPool(
            balanceCents = balance,
            reserveCents = maxReserve,
            allocatableCents = allocatable,
            totalFixedCents = totalFixed,
            percentPoolCents = percentPool
        )
    }

    /**
     * Resolves the funded dollar amount (in cents) for [allocation] given its account's Waterfall [pool].
     * When [capFixedToAllocatable] is true, fixed amounts are capped to available allocatable balance
     * (used for live/historical goal balances). Set false when summing requested totals for conflict detection.
     */
    fun resolveAllocationAmountCents(
        allocation: GoalAllocation,
        pool: AccountWaterfallPool,
        capFixedToAllocatable: Boolean = true
    ): Cents = if (allocation.allocationType == GoalAllocationType.PERCENT) {
        MoneyUtils.multiplyPercent(pool.percentPoolCents, allocation.allocationPercent)
    } else {
        val fixed = allocation.allocationAmountCents.coerceAtLeast(0L)
        if (capFixedToAllocatable) min(pool.allocatableCents, fixed) else fixed
    }

    /**
     * Resolves the live current funded total (in cents) for [goal] across all of its allocations
     * using Waterfall rules against [allGoals] and [accounts].
     */
    fun resolveGoalAmountCents(
        goal: Goal,
        allGoals: List<Goal>,
        accounts: List<Account>
    ): Cents {
        if (goal.allocations.isEmpty()) return goal.currentAmountCents
        val accountMap = accounts.associateBy { it.id }
        val otherGoals = allGoals.filter { it.id != goal.id }
        val allocationsByAccount = (otherGoals + goal)
            .flatMap { it.allocations }
            .groupBy { it.accountId }
        val remainingByAccount = mutableMapOf<Long, Cents>()
        return goal.allocations.sumOf { alloc ->
            val acct = accountMap[alloc.accountId] ?: return@sumOf 0L
            val acctAllocs = allocationsByAccount[alloc.accountId] ?: listOf(alloc)
            val pool = computeAccountPool(acct.currentBalanceCents, acctAllocs)
            val remaining = remainingByAccount.getOrPut(alloc.accountId) { pool.allocatableCents }
            val raw = resolveAllocationAmountCents(alloc, pool, capFixedToAllocatable = true)
            val capped = raw.coerceIn(0L, remaining.coerceAtLeast(0L))
            remainingByAccount[alloc.accountId] = (remaining - capped).coerceAtLeast(0L)
            capped
        }
    }

    /**
     * Computes per-account allocation summaries across all active goals using the Waterfall model.
     */
    fun computeAccountSummaries(
        accounts: List<Account>,
        goals: List<Goal>
    ): List<AccountAllocationSummary> {
        val eligible = accounts.filter { isAccountEligible(it) }
        val allAllocations = goals.flatMap { it.allocations }
        val allocationsByAccount = allAllocations.groupBy { it.accountId }

        return eligible.map { acct ->
            val allocs = allocationsByAccount[acct.id] ?: emptyList()
            val pool = computeAccountPool(acct.currentBalanceCents, allocs)

            var totalPercent = 0.0
            var totalAllocated = 0L
            for (alloc in allocs) {
                if (alloc.allocationType == GoalAllocationType.PERCENT) {
                    totalPercent += alloc.allocationPercent
                }
                totalAllocated += resolveAllocationAmountCents(alloc, pool, capFixedToAllocatable = false)
            }

            // Clamp half-up cent rounding drift (e.g. 50% + 50% of $100.01) when allocations are within bounds.
            val effectiveAllocated = if (totalPercent <= 100.001 && pool.totalFixedCents <= pool.allocatableCents) {
                min(totalAllocated, pool.allocatableCents)
            } else {
                totalAllocated
            }
            val remaining = max(0L, pool.allocatableCents - effectiveAllocated)
            val allocatedPct = if (pool.allocatableCents > 0L) {
                ((effectiveAllocated.toDouble() / pool.allocatableCents.toDouble()) * 100.0).coerceIn(0.0, 100.0)
            } else {
                0.0
            }

            AccountAllocationSummary(
                accountId = acct.id,
                accountName = acct.name,
                accountType = acct.type,
                currentBalanceCents = acct.currentBalanceCents,
                reserveAmountCents = pool.reserveCents,
                allocatableAmountCents = pool.allocatableCents,
                allocatedAmountCents = effectiveAllocated,
                remainingAmountCents = remaining,
                allocatedPercent = allocatedPct
            )
        }
    }

    data class AllocationConflict(
        val accountId: Long,
        val accountName: String,
        val totalPercent: Double,
        val totalAllocatedCents: Cents,
        val allocatableCents: Cents,
        val conflictingGoals: List<Goal>
    )

    /**
     * Detects if saving [draftGoal] would cause any account to exceed 100% or exceed allocatable funds.
     */
    fun detectConflicts(
        draftGoal: Goal,
        existingGoals: List<Goal>,
        accounts: List<Account>
    ): List<AllocationConflict> {
        if (draftGoal.allocations.isEmpty()) return emptyList()

        val accountMap = accounts.associateBy { it.id }
        val otherGoals = existingGoals.filter { it.id != draftGoal.id && it.id != 0L }
        val combinedGoals = otherGoals + draftGoal

        val draftAccountIds = draftGoal.allocations.map { it.accountId }.toSet()
        val conflicts = mutableListOf<AllocationConflict>()

        for (acctId in draftAccountIds) {
            val acct = accountMap[acctId] ?: continue
            val relevantGoals = combinedGoals.filter { g -> g.allocations.any { it.accountId == acctId } }
            val allocs = relevantGoals.flatMap { it.allocations.filter { a -> a.accountId == acctId } }

            val pool = computeAccountPool(acct.currentBalanceCents, allocs)

            var totalPercent = 0.0
            var totalAllocated = 0L

            for (alloc in allocs) {
                if (alloc.allocationType == GoalAllocationType.PERCENT) {
                    totalPercent += alloc.allocationPercent
                }
                totalAllocated += resolveAllocationAmountCents(alloc, pool, capFixedToAllocatable = false)
            }

            val hasPercentOver = totalPercent > 100.001
            val hasFixedOver = pool.totalFixedCents > pool.allocatableCents

            if (hasPercentOver || hasFixedOver) {
                val conflictingOthers = relevantGoals.filter { it.id != draftGoal.id }
                conflicts.add(
                    AllocationConflict(
                        accountId = acctId,
                        accountName = acct.name,
                        totalPercent = totalPercent,
                        totalAllocatedCents = totalAllocated,
                        allocatableCents = pool.allocatableCents,
                        conflictingGoals = conflictingOthers
                    )
                )
            }
        }

        return conflicts
    }

    /**
     * Applies optional Waterfall stealing for [savedGoal] against [baseGoals], then recomputes live
     * [Goal.currentAmountCents] across all allocated goals (zeroing any goal whose last allocation was stolen).
     */
    fun rebalanceAndResolveGoals(
        baseGoals: List<Goal>,
        savedGoal: Goal,
        accounts: List<Account>,
        stealFromOthers: Boolean
    ): List<Goal> {
        val accountsMap = accounts.associateBy { it.id }
        var workingGoals = baseGoals
        val emptiedGoalIds = mutableSetOf<Long>()

        if (stealFromOthers && savedGoal.allocations.isNotEmpty()) {
            for (acctId in savedGoal.allocations.map { it.accountId }.distinct()) {
                val acctBalance = (accountsMap[acctId]?.currentBalanceCents ?: 0L).coerceAtLeast(0L)
                val allAcctAllocs = workingGoals.flatMap { g -> g.allocations.filter { it.accountId == acctId } }
                val pool = computeAccountPool(acctBalance, allAcctAllocs)

                // 1. Reduce other FIXED allocations if total fixed exceeds allocatable balance (after reserve)
                val fixedOverflow = pool.totalFixedCents - pool.allocatableCents
                if (fixedOverflow > 0L) {
                    val otherFixed = workingGoals.filter { it.id != savedGoal.id }.mapNotNull { g ->
                        val a = g.allocations.find { it.accountId == acctId && it.allocationType == GoalAllocationType.FIXED }
                            ?: return@mapNotNull null
                        g.id to a.allocationAmountCents.coerceAtLeast(0L)
                    }.filter { it.second > 0L }
                    val reducibleFixed = otherFixed.sumOf { it.second }
                    if (reducibleFixed > 0L) {
                        var remaining = fixedOverflow
                        val cuts = mutableMapOf<Long, Long>()
                        otherFixed.forEachIndexed { idx, (gId, amt) ->
                            val cut = if (idx == otherFixed.lastIndex) remaining.coerceAtMost(amt)
                            else ((fixedOverflow * amt) / reducibleFixed).coerceAtMost(amt)
                            cuts[gId] = cut
                            remaining = (remaining - cut).coerceAtLeast(0L)
                        }
                        workingGoals = workingGoals.map { g ->
                            val cut = cuts[g.id] ?: return@map g
                            val nextAllocs = g.allocations.mapNotNull { a ->
                                if (a.accountId != acctId || a.allocationType != GoalAllocationType.FIXED) a
                                else {
                                    val nextAmt = (a.allocationAmountCents - cut).coerceAtLeast(0L)
                                    if (nextAmt <= 0L) null else a.copy(allocationAmountCents = nextAmt)
                                }
                            }
                            if (nextAllocs.isEmpty()) emptiedGoalIds.add(g.id)
                            g.copy(allocations = nextAllocs)
                        }
                    }
                }

                // 2. Reduce other PERCENT allocations if combined percent exceeds 100%
                val refreshedAcctAllocs = workingGoals.flatMap { g -> g.allocations.filter { it.accountId == acctId } }
                val totalPercent = refreshedAcctAllocs
                    .filter { it.allocationType == GoalAllocationType.PERCENT }
                    .sumOf { it.allocationPercent }
                val percentOverflow = totalPercent - 100.0
                if (percentOverflow > 0.001) {
                    val otherPct = workingGoals.filter { it.id != savedGoal.id }.mapNotNull { g ->
                        val a = g.allocations.find { it.accountId == acctId && it.allocationType == GoalAllocationType.PERCENT }
                            ?: return@mapNotNull null
                        g.id to a.allocationPercent.coerceAtLeast(0.0)
                    }.filter { it.second > 0.0 }
                    val reduciblePct = otherPct.sumOf { it.second }
                    if (reduciblePct > 0.0) {
                        var remainingPct = percentOverflow
                        val pctCuts = mutableMapOf<Long, Double>()
                        otherPct.forEachIndexed { idx, (gId, pct) ->
                            val cut = if (idx == otherPct.lastIndex) remainingPct.coerceAtMost(pct)
                            else (percentOverflow * (pct / reduciblePct)).coerceAtMost(pct)
                            pctCuts[gId] = cut
                            remainingPct = (remainingPct - cut).coerceAtLeast(0.0)
                        }
                        workingGoals = workingGoals.map { g ->
                            val cut = pctCuts[g.id] ?: return@map g
                            val nextAllocs = g.allocations.mapNotNull { a ->
                                if (a.accountId != acctId || a.allocationType != GoalAllocationType.PERCENT) a
                                else {
                                    val nextPct = (a.allocationPercent - cut).coerceAtLeast(0.0)
                                    if (nextPct < 0.01) null else a.copy(allocationPercent = nextPct)
                                }
                            }
                            if (nextAllocs.isEmpty()) emptiedGoalIds.add(g.id)
                            g.copy(allocations = nextAllocs)
                        }
                    }
                }
            }
        }

        return workingGoals.map { g ->
            when {
                g.allocations.isNotEmpty() ->
                    g.copy(currentAmountCents = resolveGoalAmountCents(g, workingGoals, accounts))
                g.id in emptiedGoalIds ->
                    g.copy(currentAmountCents = 0L)
                else -> g
            }
        }
    }

    /**
     * Reconstructs 6-24 month historical monthly balances for a goal from account balance records
     * and monthly net transaction deltas.
     */
    fun reconstructGoalHistory(
        goal: Goal,
        accounts: List<Account>,
        balanceRecords: List<BalanceRecord>,
        transactions: List<Transaction>,
        monthsCount: Int = 12,
        allGoals: List<Goal> = listOf(goal)
    ): List<GoalMonthlyPoint> {
        val currentYm = LocalDateUtils.currentYearMonth()
        val (currentYear, currentMonthNum) = LocalDateUtils.parseYearMonth(currentYm) ?: Pair(2026, 1)

        val months = (monthsCount - 1 downTo 0).map { offset ->
            LocalDateUtils.addMonthsToYearMonth(currentYm, -offset)
        }

        val accountMap = accounts.associateBy { it.id }
        val allocationsByAccount = (allGoals.filter { it.id != goal.id } + goal)
            .flatMap { it.allocations }
            .groupBy { it.accountId }
        val points = mutableListOf<GoalMonthlyPoint>()

        for (m in months) {
            val (y, mNum) = LocalDateUtils.parseYearMonth(m) ?: Pair(currentYear, currentMonthNum)
            val daysInM = LocalDateUtils.daysInMonth(y, mNum)
            val monthEnd = "$m-${daysInM.toString().padStart(2, '0')}"

            val monthBalance = if (goal.allocations.isNotEmpty()) {
                goal.allocations.sumOf { alloc ->
                    val acct = accountMap[alloc.accountId]
                    if (acct != null) {
                        val histAcctBal = reconstructAccountBalanceAtMonth(
                            account = acct,
                            yearMonth = m,
                            monthEnd = monthEnd,
                            balanceRecords = balanceRecords,
                            transactions = transactions
                        )
                        val acctAllocs = allocationsByAccount[alloc.accountId] ?: listOf(alloc)
                        val pool = computeAccountPool(histAcctBal, acctAllocs)
                        resolveAllocationAmountCents(alloc, pool, capFixedToAllocatable = true)
                    } else 0L
                }
            } else if (goal.linkedAccountId != null) {
                val acct = accountMap[goal.linkedAccountId]
                if (acct != null) {
                    val histAcctBal = reconstructAccountBalanceAtMonth(
                        account = acct,
                        yearMonth = m,
                        monthEnd = monthEnd,
                        balanceRecords = balanceRecords,
                        transactions = transactions
                    )
                    min(histAcctBal, goal.targetAmountCents)
                } else {
                    goal.currentAmountCents
                }
            } else {
                goal.currentAmountCents
            }

            val finalCents = if (m == currentYm && goal.currentAmountCents > 0L) {
                goal.currentAmountCents
            } else {
                monthBalance
            }

            points.add(GoalMonthlyPoint(month = m, amountCents = max(0L, finalCents)))
        }

        return points
    }

    /**
     * Computes monthly pace matching goals.js lines 80-87:
     * Takes up to 7 historical monthly points (6 monthly intervals).
     */
    fun calculateMonthlyPace(history: List<GoalMonthlyPoint>): Cents {
        if (history.size < 2) return 0L
        val recent = history.takeLast(7)
        val first = recent.first()
        val last = recent.last()
        val months = (recent.size - 1).coerceAtLeast(1)
        return (last.amountCents - first.amountCents) / months
    }

    /**
     * Computes trailing 7-month average monthly net pace and projected ETA.
     */
    fun computeMonthlyPaceAndEta(
        goal: Goal,
        history: List<GoalMonthlyPoint>
    ): Pair<Cents, GoalEtaInfo> {
        if (goal.targetAmountCents > 0L && goal.currentAmountCents >= goal.targetAmountCents) {
            return Pair(0L, GoalEtaInfo(date = null, months = 0, status = "complete"))
        }

        val paceCents = calculateMonthlyPace(history)

        if (paceCents <= 0L) {
            return Pair(paceCents, GoalEtaInfo(date = null, months = null, status = "stalled"))
        }

        val remaining = goal.remainingAmountCents
        val monthsNeeded = ceil(remaining.toDouble() / paceCents.toDouble()).toInt()
        val currentYm = LocalDateUtils.currentYearMonth()
        val projectedYm = LocalDateUtils.addMonthsToYearMonth(currentYm, monthsNeeded)
        val formattedDate = LocalDateUtils.formatMonthShortLabel(projectedYm)

        val eta = GoalEtaInfo(
            date = formattedDate,
            months = monthsNeeded,
            status = "projected"
        )

        return Pair(paceCents, eta)
    }

    /**
     * What-If Monthly Contribution Simulator: calculates projected completion date and months saved
     * given an additional monthly boost.
     */
    fun simulateWhatIf(
        currentAmountCents: Cents,
        targetAmountCents: Cents,
        baselinePaceCents: Cents,
        additionalMonthlyCents: Cents
    ): GoalEtaInfo {
        if (targetAmountCents <= 0L || currentAmountCents >= targetAmountCents) {
            return GoalEtaInfo(date = null, months = 0, status = "complete")
        }

        val effectivePace = max(0L, baselinePaceCents) + additionalMonthlyCents
        if (effectivePace <= 0L) {
            return GoalEtaInfo(date = null, months = null, status = "stalled")
        }

        val remaining = max(0L, targetAmountCents - currentAmountCents)
        val months = ceil(remaining.toDouble() / effectivePace.toDouble()).toInt()
        val currentYm = LocalDateUtils.currentYearMonth()
        val projectedYm = LocalDateUtils.addMonthsToYearMonth(currentYm, months)
        val formattedDate = LocalDateUtils.formatMonthShortLabel(projectedYm)

        return GoalEtaInfo(date = formattedDate, months = months, status = "projected")
    }

    fun reconstructAccountBalanceAtMonth(
        account: Account,
        yearMonth: String,
        monthEnd: String,
        balanceRecords: List<BalanceRecord>,
        transactions: List<Transaction>
    ): Cents {
        val monthRecords = balanceRecords
            .filter { it.accountId == account.id && it.recordDate.startsWith(yearMonth) && it.recordDate <= monthEnd }
            .sortedByDescending { it.recordDate }

        if (monthRecords.isNotEmpty()) {
            return monthRecords.first().balanceCents
        }

        val netSinceMonthEnd = transactions
            .filter { it.accountId == account.id && it.effectiveDate > monthEnd && !it.effectiveIsIgnored }
            .sumOf { it.effectiveAmountCents }

        return (account.currentBalanceCents - netSinceMonthEnd).coerceAtLeast(0L)
    }
}
