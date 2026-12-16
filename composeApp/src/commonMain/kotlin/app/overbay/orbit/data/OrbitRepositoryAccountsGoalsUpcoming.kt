package app.overbay.orbit.data

import app.overbay.orbit.data.model.*
import app.overbay.orbit.data.network.*
import app.overbay.orbit.domain.Cents
import app.overbay.orbit.domain.CreditCardBenefitEngine
import app.overbay.orbit.domain.GoalAllocationEngine
import app.overbay.orbit.domain.LocalDateUtils
import kotlinx.coroutines.sync.withLock
import app.overbay.orbit.domain.RuleMatcherEngine
import app.overbay.orbit.domain.UpcomingEngine

// =============================================================================
// Accounts Extension Methods
// =============================================================================

suspend fun OrbitRepository.setAccountArchived(accountId: Long, archived: Boolean) {
    val current = accounts.value
    val target = current.find { it.id == accountId } ?: return
    val updated = target.copy(isArchived = archived)
    commitSnapshot(snapshot.value.copy(accounts = current.map { if (it.id == accountId) updated else it }))
    if (storageMode.value == StorageMode.SELF_HOSTED) {
        val client = createApiClient()
        if (archived) client.archiveAccount(accountId) else client.unarchiveAccount(accountId)
    }
}

suspend fun OrbitRepository.reorderAccounts(orderedIds: List<Long>) {
    val orderMap = orderedIds.mapIndexed { index, id -> id to index }.toMap()
    val updated = accounts.value.map { acct ->
        orderMap[acct.id]?.let { acct.copy(sortOrder = it) } ?: acct
    }.sortedBy { it.sortOrder }
    commitSnapshot(snapshot.value.copy(accounts = updated))
    if (storageMode.value == StorageMode.SELF_HOSTED) {
        createApiClient().reorderAccounts(orderedIds)
    }
}

suspend fun OrbitRepository.saveCreditCardProfile(
    accountId: Long,
    profile: CreditCardProfile,
    accountName: String? = null,
    accountInstitution: String? = null
): Result<CreditCardProfile> {
    val previousAccount = accounts.value.find { it.id == accountId }
    val previousProfile = snapshot.value.creditCardProfiles.find { it.accountId == accountId }
    applyLocalCardProfile(accountId, profile, accountName, accountInstitution)
    if (storageMode.value != StorageMode.SELF_HOSTED) return Result.success(profile)
    return createApiClient().saveCreditCardProfileRemote(accountId, accountName, accountInstitution, profile)
        .onSuccess { saved -> applyLocalCardProfile(accountId, saved, accountName, accountInstitution) }
        .onFailure { revertLocalCardProfile(accountId, previousAccount, previousProfile) }
}

suspend fun OrbitRepository.refreshCardCatalog() {
    if (storageMode.value != StorageMode.SELF_HOSTED) return
    createApiClient().fetchCardCatalogRemote().onSuccess { items ->
        app.overbay.orbit.domain.CreditCardTemplates.updateFromRemote(items)
    }
}

suspend fun OrbitRepository.setCardBenefitUsage(
    accountId: Long,
    benefitId: String,
    periodKey: String,
    amountCents: Cents?,
    usedOn: String? = null
): Result<CreditCardProfile> {
    val previousAccount = accounts.value.find { it.id == accountId }
    val rawPreviousProfile = snapshot.value.creditCardProfiles.find { it.accountId == accountId }
        ?: previousAccount?.creditCardProfile
        ?: return Result.failure(IllegalStateException("No credit card profile found for account $accountId"))
    val today = LocalDateUtils.todayLocalDate()
    val upgradedProfile = CreditCardBenefitEngine.upgradeProfile(rawPreviousProfile, today)
    val opened = upgradedProfile.strategy.openedDate?.let { LocalDateUtils.parseIsoDate(it) }
    val feePost = upgradedProfile.annualFeePostDate?.let { LocalDateUtils.parseIsoDate(it) }
    val updatedBenefits = upgradedProfile.benefits.map { b ->
        if (b.id == benefitId) {
            val p = CreditCardBenefitEngine.currentPeriod(b, opened, today, feePost)
            val window = if (p.key == periodKey) p.start..p.endInclusive else null
            CreditCardBenefitEngine.setUsage(b, periodKey, amountCents, usedOn, periodWindow = window)
        } else b
    }
    val localProfile = upgradedProfile.copy(benefits = updatedBenefits)
    applyLocalCardProfile(accountId, localProfile, null, null)
    if (storageMode.value != StorageMode.SELF_HOSTED) return Result.success(localProfile)
    return createApiClient().saveBenefitUsageRemote(accountId, benefitId, periodKey, amountCents, usedOn)
        .onSuccess { saved -> applyLocalCardProfile(accountId, saved, null, null) }
        .onFailure { revertLocalCardProfile(accountId, previousAccount, rawPreviousProfile) }
}

/**
 * One-time idempotent migration that switches any existing ANNUAL credit card perks
 * from CALENDAR to CARDMEMBER_YEAR so renewals follow the cardmember year by default.
 * Gated by [OrbitPreferences.migratedAnnualPerksToCardmemberYear] so subsequent manual
 * user edits back to Calendar Year are preserved permanently.
 */
suspend fun OrbitRepository.migrateAnnualPerksToCardmemberYearOnce(): Boolean =
    annualPerkMigrationMutex.withLock {
        val prefs = preferences.value
        if (prefs.migratedAnnualPerksToCardmemberYear) return@withLock true
        val currentAccounts = accounts.value
        val creditAccounts = currentAccounts.filter { it.type == AccountType.CREDIT }
        if (creditAccounts.isEmpty()) return@withLock false

        val updatedProfileByAccountId = mutableMapOf<Long, CreditCardProfile>()
        for (acct in creditAccounts) {
            val profile = acct.creditCardProfile ?: continue
            val hasCalendarAnnual = profile.benefits.any {
                it.cadence == BenefitCadence.ANNUAL && it.anchor == BenefitAnchor.CALENDAR
            }
            if (hasCalendarAnnual) {
                updatedProfileByAccountId[acct.id] = profile.copy(
                    benefits = profile.benefits.map { b ->
                        if (b.cadence == BenefitCadence.ANNUAL && b.anchor == BenefitAnchor.CALENDAR) {
                            b.copy(anchor = BenefitAnchor.CARDMEMBER_YEAR)
                        } else b
                    }
                )
            }
        }

        var allRemoteSaved = true
        if (updatedProfileByAccountId.isNotEmpty()) {
            val updatedAccounts = currentAccounts.map { acct ->
                updatedProfileByAccountId[acct.id]?.let { acct.copy(creditCardProfile = it) } ?: acct
            }
            val currentProfiles = snapshot.value.creditCardProfiles
            val mergedProfiles = currentProfiles.map { p ->
                updatedProfileByAccountId[p.accountId] ?: p
            } + updatedProfileByAccountId.values.filter { up ->
                currentProfiles.none { it.accountId == up.accountId }
            }
            commitSnapshot(snapshot.value.copy(accounts = updatedAccounts, creditCardProfiles = mergedProfiles))
            if (storageMode.value == StorageMode.SELF_HOSTED) {
                val client = createApiClient()
                updatedProfileByAccountId.forEach { (acctId, migratedProfile) ->
                    val acct = updatedAccounts.find { it.id == acctId }
                    val remoteResult = client.saveCreditCardProfileRemote(
                        acctId,
                        acct?.name,
                        acct?.institution,
                        migratedProfile
                    )
                    if (remoteResult.isFailure) {
                        allRemoteSaved = false
                    }
                }
            }
        }

        if (allRemoteSaved) {
            updatePreferences(preferences.value.copy(migratedAnnualPerksToCardmemberYear = true))
        }
        allRemoteSaved
    }

/**
 * Permanently dismisses the celebratory/completed SUB banner & wallet badge for [accountId]
 * without erasing its historical SUB Earned record.
 */
suspend fun OrbitRepository.dismissSubCelebration(accountId: Long): Result<CreditCardProfile> {
    val acct = accounts.value.find { it.id == accountId }
        ?: return Result.failure(IllegalStateException("Account $accountId not found"))
    val profile = acct.creditCardProfile
        ?: snapshot.value.creditCardProfiles.find { it.accountId == accountId }
        ?: return Result.failure(IllegalStateException("No credit card profile found for account $accountId"))
    val updated = profile.copy(
        strategy = profile.strategy.copy(subCelebrationDismissed = true)
    )
    return saveCreditCardProfile(accountId, updated, acct.name, acct.institution)
}

private suspend fun OrbitRepository.applyLocalCardProfile(
    accountId: Long,
    profile: CreditCardProfile,
    accountName: String?,
    accountInstitution: String?
) {
    val currentAccounts = accounts.value
    val targetAccount = currentAccounts.find { it.id == accountId }
    val updatedAccount = targetAccount?.copy(
        creditCardProfile = profile,
        name = accountName ?: targetAccount.name,
        institution = accountInstitution ?: targetAccount.institution
    )
    val updatedAccounts = if (updatedAccount != null) currentAccounts.map { if (it.id == accountId) updatedAccount else it } else currentAccounts
    val currentProfiles = snapshot.value.creditCardProfiles
    val profileExists = currentProfiles.any { it.accountId == accountId || (it.id == profile.id && profile.id != 0L) }
    val updatedProfiles = if (profileExists) {
        currentProfiles.map { if (it.accountId == accountId || (it.id == profile.id && profile.id != 0L)) profile else it }
    } else currentProfiles + profile
    commitSnapshot(snapshot.value.copy(accounts = updatedAccounts, creditCardProfiles = updatedProfiles))
}

private suspend fun OrbitRepository.revertLocalCardProfile(
    accountId: Long,
    previousAccount: Account?,
    previousProfile: CreditCardProfile?
) {
    val currentAccounts = accounts.value
    val updatedAccounts = if (previousAccount != null) {
        currentAccounts.map { if (it.id == accountId) previousAccount else it }
    } else currentAccounts.map { if (it.id == accountId) it.copy(creditCardProfile = null) else it }
    val currentProfiles = snapshot.value.creditCardProfiles
    val updatedProfiles = if (previousProfile != null) {
        if (currentProfiles.any { it.accountId == accountId }) currentProfiles.map { if (it.accountId == accountId) previousProfile else it }
        else currentProfiles + previousProfile
    } else currentProfiles.filterNot { it.accountId == accountId }
    commitSnapshot(snapshot.value.copy(accounts = updatedAccounts, creditCardProfiles = updatedProfiles))
}

suspend fun OrbitRepository.addBalanceRecord(accountId: Long, date: String, balanceCents: Cents): Result<BalanceRecord> = runCatching {
    val currentAccount = accounts.value.find { it.id == accountId } ?: throw NoSuchElementException("Account $accountId not found")
    val previousBalanceCents = currentAccount.currentBalanceCents
    val existingRecords = snapshot.value.balanceRecords
    val nextId = (existingRecords.maxOfOrNull { it.id } ?: 0L) + 1L
    val newRecord = BalanceRecord(id = nextId, accountId = accountId, recordDate = date, balanceCents = balanceCents, source = BalanceRecordSource.MANUAL)
    val updatedRecords = existingRecords.filterNot { it.accountId == accountId && it.recordDate == date } + newRecord
    val latestDate = updatedRecords.filter { it.accountId == accountId }.maxOfOrNull { it.recordDate } ?: date
    val updatedAccount = if (date >= latestDate) currentAccount.copy(currentBalanceCents = balanceCents) else currentAccount
    val updatedAccounts = accounts.value.map { if (it.id == accountId) updatedAccount else it }
    commitSnapshot(snapshot.value.copy(balanceRecords = updatedRecords, accounts = updatedAccounts))
    if (storageMode.value == StorageMode.SELF_HOSTED) {
        createApiClient().addAccountBalanceRecord(accountId, date, balanceCents, previousBalanceCents).getOrThrow()
    } else newRecord
}

suspend fun OrbitRepository.unlinkSimpleFinAccount(accountId: Long) {
    val acct = accounts.value.find { it.id == accountId } ?: return
    saveAccount(acct.copy(simplefinAccountId = null, isManual = true))
}

fun OrbitRepository.accountTransactionCount(accountId: Long): Int {
    val acct = accounts.value.find { it.id == accountId }
    val serverCount = acct?.transactionCount ?: 0
    val localCount = transactions.value.count { it.accountId == accountId }
    return maxOf(serverCount, localCount)
}

// =============================================================================
// Budgets & Goals Extension Methods
// =============================================================================

suspend fun OrbitRepository.getActiveBudgetMonths(): List<String> {
    val localMonths = transactions.value.map { it.effectiveDate.take(7) }.filter { it.length == 7 }.toSet()
    val remoteMonths = if (storageMode.value == StorageMode.SELF_HOSTED) {
        createApiClient().getActiveBudgetMonths().getOrNull()?.toSet() ?: emptySet()
    } else emptySet()
    return (localMonths + remoteMonths).sortedDescending()
}

suspend fun OrbitRepository.saveGoalWithAllocations(
    goal: Goal,
    stealFromOthers: Boolean = false
): Result<Goal> = runCatching {
    val currentGoals = goals.value
    val accountsList = accounts.value
    val accountsMap = accountsList.associateBy { it.id }

    val exists = currentGoals.any { it.id == goal.id && goal.id != 0L }
    val assignedId = if (exists) goal.id else if (goal.id == 0L) (currentGoals.maxOfOrNull { it.id } ?: 0L) + 1L else goal.id
    val normalizedAllocs = goal.allocations.map { it.copy(goalId = assignedId) }
    val draftSavedGoal = goal.copy(id = assignedId, allocations = normalizedAllocs)
    val baseList = if (exists) currentGoals.map { if (it.id == goal.id) draftSavedGoal else it } else currentGoals + draftSavedGoal

    var workingGoals = baseList

    if (stealFromOthers && draftSavedGoal.allocations.isNotEmpty()) {
        for (newAlloc in draftSavedGoal.allocations) {
            val acctId = newAlloc.accountId
            val acctBalance = (accountsMap[acctId]?.currentBalanceCents ?: 0L).coerceAtLeast(0L)
            val allAcctAllocs = workingGoals.flatMap { g -> g.allocations.filter { it.accountId == acctId } }
            val pool = GoalAllocationEngine.computeAccountPool(acctBalance, allAcctAllocs)

            // 1. Reduce other FIXED allocations if total fixed exceeds allocatable balance (after reserve)
            val fixedOverflow = pool.totalFixedCents - pool.allocatableCents
            if (fixedOverflow > 0L) {
                val otherFixed = workingGoals.filter { it.id != draftSavedGoal.id }.mapNotNull { g ->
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
                val otherPct = workingGoals.filter { it.id != draftSavedGoal.id }.mapNotNull { g ->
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
                        g.copy(allocations = nextAllocs)
                    }
                }
            }
        }
    }

    // Recompute live Waterfall currentAmountCents across all allocated goals
    val updatedGoalsList = workingGoals.map { g ->
        if (g.allocations.isNotEmpty()) {
            g.copy(currentAmountCents = GoalAllocationEngine.resolveGoalAmountCents(g, workingGoals, accountsList))
        } else g
    }
    val updatedGoal = updatedGoalsList.find { it.id == assignedId } ?: draftSavedGoal

    commitSnapshot(snapshot.value.copy(goals = updatedGoalsList))
    if (storageMode.value == StorageMode.SELF_HOSTED) {
        createApiClient().saveGoalWithAllocations(updatedGoal, stealFromOthers).getOrElse { updatedGoal }
    } else {
        updatedGoal
    }
}

suspend fun OrbitRepository.reorderGoals(orderedIds: List<Long>) {
    val orderMap = orderedIds.mapIndexed { index, id -> id to index }.toMap()
    val updated = goals.value.map { g ->
        orderMap[g.id]?.let { g.copy(sortOrder = it) } ?: g
    }.sortedBy { it.sortOrder }
    commitSnapshot(snapshot.value.copy(goals = updated))
    if (storageMode.value == StorageMode.SELF_HOSTED) {
        createApiClient().reorderGoals(orderedIds)
    }
}

// =============================================================================
// Upcoming Extension Methods
// =============================================================================

suspend fun OrbitRepository.createUpcomingFromTransaction(transactionId: Long): Result<UpcomingItem> = runCatching {
    if (storageMode.value == StorageMode.SELF_HOSTED) {
        val created = createApiClient().createUpcomingFromTransaction(transactionId).getOrThrow()
        saveUpcoming(created)
        created
    } else {
        val tx = transactions.value.find { it.id == transactionId }
            ?: throw NoSuchElementException("Transaction $transactionId not found")
        val item = UpcomingItem(
            name = tx.effectiveMerchant.ifBlank { "Upcoming Item" },
            merchant = tx.effectiveMerchant,
            amountCents = tx.absoluteAmountCents,
            direction = if (tx.isIncome) UpcomingDirection.INCOME else UpcomingDirection.EXPENSE,
            frequency = RecurrenceFrequency.MONTHLY,
            nextDate = tx.effectiveDate,
            categoryId = tx.effectiveCategoryId,
            accountId = tx.accountId
        ).copy(
            source = UpcomingSource.TRANSACTION,
            sourceTransactionId = transactionId
        )
        saveUpcoming(item)
        item
    }
}

suspend fun OrbitRepository.dismissRecurringSuggestion(key: String) {
    val updatedDismissed = preferences.value.dismissedRecurringKeys + key
    val remaining = snapshot.value.upcomingSuggestions.filterNot {
        it.key == key ||
            it.merchant == key ||
            app.overbay.orbit.domain.UpcomingSuggestionEngine.canonicalSuggestionKey(it.merchant, it.direction) == key
    }
    commitSnapshot(snapshot.value.copy(
        upcomingSuggestions = remaining,
        preferences = preferences.value.copy(dismissedRecurringKeys = updatedDismissed)
    ))
    if (storageMode.value == StorageMode.SELF_HOSTED) {
        createApiClient().dismissUpcomingSuggestion(key)
    }
}

suspend fun OrbitRepository.reconcileOccurrence(
    occurrenceId: Long, upcomingItemId: Long, status: OccurrenceStatus,
    matchedTransactionId: Long? = null, advanceNextDateTo: String? = null,
    expectedDate: String? = null, matchedAt: String? = null, clearMatch: Boolean = false
) {
    val cur = snapshot.value.upcomingOccurrences
    val idx = cur.indexOfFirst { (occurrenceId > 0L && it.id == occurrenceId) || (expectedDate != null && it.upcomingItemId == upcomingItemId && it.expectedDate == expectedDate) }
    val updatedOccurrences = when {
        idx >= 0 -> cur.mapIndexed { i, occ ->
            if (i != idx) occ else occ.copy(
                status = status,
                matchedTransactionId = if (clearMatch) null else (matchedTransactionId ?: occ.matchedTransactionId),
                matchedAt = if (clearMatch) null else (matchedAt ?: occ.matchedAt),
                missedAt = if (clearMatch || status == OccurrenceStatus.MATCHED) null else occ.missedAt
            )
        }
        !expectedDate.isNullOrBlank() -> cur + ProjectedOccurrence(
            id = if (occurrenceId > 0L) occurrenceId else ((cur.maxOfOrNull { it.id } ?: 0L) + 1L),
            upcomingItemId = upcomingItemId, expectedDate = expectedDate,
            graceUntil = LocalDateUtils.addDaysIso(expectedDate, UpcomingEngine.GRACE_DAYS) ?: expectedDate, status = status,
            matchedTransactionId = if (clearMatch) null else matchedTransactionId,
            matchedAt = if (clearMatch) null else matchedAt, missedAt = if (status == OccurrenceStatus.MISSED) expectedDate else null
        )
        else -> cur
    }
    val updatedUpcoming = advanceNextDateTo?.let { next -> upcomingItems.value.map { if (it.id == upcomingItemId) it.copy(nextDate = next) else it } } ?: upcomingItems.value
    commitSnapshot(snapshot.value.copy(upcomingOccurrences = updatedOccurrences, upcomingItems = updatedUpcoming))
}

// =============================================================================
// Transactions & Rules Extensions
// =============================================================================

suspend fun OrbitRepository.resetTransactionFields(id: Long, fields: List<String>) {
    val current = transactions.value
    val target = current.find { it.id == id } ?: return
    var cleared = target
    for (f in fields) {
        cleared = when (f.lowercase()) {
            "merchant" -> cleared.copy(editedMerchant = null, editedMerchantSource = null)
            "category_id", "category" -> cleared.copy(editedCategoryId = null, editedCategoryIdSource = null)
            "is_transfer", "transfer" -> cleared.copy(editedIsTransfer = null, editedIsTransferSource = null)
            "is_ignored", "ignored" -> cleared.copy(editedIsIgnored = null, editedIsIgnoredSource = null)
            "mha_eligible", "mha" -> cleared.copy(editedMhaEligible = null, editedMhaEligibleSource = null)
            "amount" -> cleared.copy(editedAmountCents = null)
            "date" -> cleared.copy(editedDate = null)
            else -> cleared
        }
    }
    val sources = listOfNotNull(
        cleared.editedMerchantSource, cleared.editedCategoryIdSource,
        cleared.editedIsTransferSource, cleared.editedIsIgnoredSource, cleared.editedMhaEligibleSource
    )
    val hasRemainingUserLock = sources.any { it == "user" } ||
        (target.editSource == EditSource.USER && (cleared.editedAmountCents != null || cleared.editedDate != null))

    // Temporarily pass EditSource.NONE so RuleMatcherEngine re-evaluates unlocked fields while respecting per-field "user" source locks
    val unlockedForRuleEval = cleared.copy(editSource = EditSource.NONE)
    val evaluated = RuleMatcherEngine.applyRules(listOf(unlockedForRuleEval), rules.value).firstOrNull() ?: unlockedForRuleEval
    val ruleEvaluated = resolveLocalTransactionLogoIfNeeded(
        if (hasRemainingUserLock) evaluated.copy(editSource = EditSource.USER) else evaluated,
        current
    )
    commitSnapshot(snapshot.value.copy(transactions = current.map { if (it.id == id) ruleEvaluated else it }))
    val serverFields = fields.mapNotNull { f ->
        when (f.lowercase()) {
            "merchant" -> "merchant"
            "category", "category_id" -> "category_id"
            "transfer", "is_transfer" -> "is_transfer"
            "ignored", "is_ignored" -> "is_ignored"
            "mha", "mha_eligible" -> "mha_eligible"
            else -> null
        }
    }.distinct()
    if (serverFields.isNotEmpty()) {
        activeEngine.resetTransaction(id, serverFields)
    }
}

suspend fun OrbitRepository.setTransactionIgnored(id: Long, ignored: Boolean) {
    val current = transactions.value
    val target = current.find { it.id == id } ?: return
    val updated = target.copy(
        editedIsIgnored = ignored,
        editedIsIgnoredSource = "user",
        editSource = EditSource.USER
    )
    commitSnapshot(snapshot.value.copy(transactions = current.map { if (it.id == id) updated else it }))
    activeEngine.pushTransaction(updated)
}

suspend fun OrbitRepository.setRuleEnabled(id: Long, enabled: Boolean) {
    val currentRules = rules.value
    val updatedRules = currentRules.map { if (it.id == id) it.copy(enabled = enabled) else it }
    val updatedTxns = reconcileLocalTransactionsIfNeeded(RuleMatcherEngine.applyRules(transactions.value, updatedRules))
    commitSnapshot(snapshot.value.copy(rules = updatedRules, transactions = updatedTxns))
    if (storageMode.value == StorageMode.SELF_HOSTED) {
        createApiClient().setRuleEnabled(id, enabled)
    }
}

suspend fun OrbitRepository.wipeAllRules(): Result<Int> = runCatching {
    val count = rules.value.size
    val clearedTxns = reconcileLocalTransactionsIfNeeded(RuleMatcherEngine.applyRules(transactions.value, emptyList()))
    commitSnapshot(snapshot.value.copy(rules = emptyList(), transactions = clearedTxns))
    if (storageMode.value == StorageMode.SELF_HOSTED) {
        createApiClient().deleteAllRules().getOrThrow()
    } else {
        count
    }
}

suspend fun OrbitRepository.previewRule(rule: TransactionRule): RulePreviewResult {
    if (storageMode.value == StorageMode.SELF_HOSTED) {
        val remote = createApiClient().previewRuleRemote(rule).getOrNull()
        if (remote != null) return remote
    }
    return previewRuleLocal(rule)
}

fun OrbitRepository.previewRuleLocal(rule: TransactionRule): RulePreviewResult {
    val txns = transactions.value
    val existingRules = rules.value.filter { it.enabled && it.id != rule.id }
    val diffs = mutableListOf<RuleMutationDiff>()
    val conflicts = mutableListOf<RuleConflictEntry>()
    var matchedCount = 0

    for (tx in txns) {
        val wouldMatch = RuleMatcherEngine.matchesRule(tx, rule)
        if (wouldMatch) {
            matchedCount++
            val fieldDiffs = mutableListOf<RuleFieldDiff>()
            for (action in rule.actions) {
                when (action.type) {
                    RuleActionType.SET_CATEGORY, RuleActionType.CATEGORIZE -> {
                        val before = tx.effectiveCategoryId?.toString() ?: ""
                        val after = (action.targetCategoryId ?: action.value.toLongOrNull())?.toString() ?: ""
                        if (before != after) fieldDiffs.add(RuleFieldDiff("category_id", before, after))
                    }
                    RuleActionType.RENAME_MERCHANT, RuleActionType.RENAME -> {
                        val before = tx.effectiveMerchant
                        val after = action.textValue ?: action.value
                        if (before != after) fieldDiffs.add(RuleFieldDiff("merchant", before, after))
                    }
                    RuleActionType.MARK_TRANSFER -> {
                        val before = tx.effectiveIsTransfer.toString()
                        val after = (action.booleanValue ?: (action.value == "true")).toString()
                        if (before != after) fieldDiffs.add(RuleFieldDiff("is_transfer", before, after))
                    }
                    RuleActionType.MARK_IGNORED -> {
                        val before = tx.effectiveIsIgnored.toString()
                        val after = (action.booleanValue ?: (action.value == "true")).toString()
                        if (before != after) fieldDiffs.add(RuleFieldDiff("is_ignored", before, after))
                    }
                    RuleActionType.SET_MHA_ELIGIBLE -> {
                        val before = tx.effectiveMhaEligible?.toString() ?: "false"
                        val after = (action.booleanValue ?: (action.value == "true")).toString()
                        if (before != after) fieldDiffs.add(RuleFieldDiff("mha_eligible", before, after))
                    }
                    RuleActionType.LINK_LOAN_PAYMENT -> {
                        val targetLoan = (action.targetAccountId ?: action.value.toLongOrNull())?.toString() ?: ""
                        if (targetLoan.isNotEmpty()) fieldDiffs.add(RuleFieldDiff("loan_payment", "", targetLoan))
                    }
                }
            }
            if (fieldDiffs.isNotEmpty()) {
                diffs.add(RuleMutationDiff(tx.id, tx.effectiveDate, tx.effectiveMerchant, tx.effectiveAmountCents, fieldDiffs))
            }
            val ruleTargetFields = rule.actions.map { act ->
                when (act.type) {
                    RuleActionType.RENAME_MERCHANT, RuleActionType.RENAME -> "merchant"
                    RuleActionType.SET_CATEGORY, RuleActionType.CATEGORIZE -> "category_id"
                    RuleActionType.MARK_TRANSFER -> "is_transfer"
                    RuleActionType.MARK_IGNORED -> "is_ignored"
                    RuleActionType.SET_MHA_ELIGIBLE -> "mha_eligible"
                    RuleActionType.LINK_LOAN_PAYMENT -> "loan_payment"
                }
            }.toSet()
            for (existing in existingRules) {
                if (existing.priority >= rule.priority && RuleMatcherEngine.matchesRule(tx, existing)) {
                    val existingFields = existing.actions.map { act ->
                        when (act.type) {
                            RuleActionType.RENAME_MERCHANT, RuleActionType.RENAME -> "merchant"
                            RuleActionType.SET_CATEGORY, RuleActionType.CATEGORIZE -> "category_id"
                            RuleActionType.MARK_TRANSFER -> "is_transfer"
                            RuleActionType.MARK_IGNORED -> "is_ignored"
                            RuleActionType.SET_MHA_ELIGIBLE -> "mha_eligible"
                            RuleActionType.LINK_LOAN_PAYMENT -> "loan_payment"
                        }
                    }.toSet()
                    val overlapping = ruleTargetFields.intersect(existingFields)
                    for (field in overlapping) {
                        conflicts.add(
                            RuleConflictEntry(
                                transactionId = tx.id,
                                merchant = tx.effectiveMerchant,
                                field = field,
                                conflictingRuleId = existing.id,
                                conflictingRuleName = existing.name
                            )
                        )
                    }
                }
            }
        }
    }
    return RulePreviewResult(
        matchedCount = matchedCount,
        willChangeCount = diffs.size,
        conflictCount = conflicts.size,
        conflicts = conflicts,
        diffs = diffs
    )
}
