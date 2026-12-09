package app.overbay.orbit.data

import app.overbay.orbit.data.model.LoanAutoMatchConfig
import app.overbay.orbit.data.model.LoanEntryStatus
import app.overbay.orbit.data.model.LoanPaymentEntry
import app.overbay.orbit.data.model.LoanPaymentKind
import app.overbay.orbit.data.model.LoanProfile
import app.overbay.orbit.data.model.OrbitWorkspaceSnapshot
import app.overbay.orbit.data.model.RuleAction
import app.overbay.orbit.data.model.RuleActionType
import app.overbay.orbit.data.model.RuleCondition
import app.overbay.orbit.data.model.RuleConditionField
import app.overbay.orbit.data.model.RuleOperator
import app.overbay.orbit.data.model.StorageMode
import app.overbay.orbit.data.model.TransactionRule
import app.overbay.orbit.data.network.LoanPaymentUpsertRequestDto
import app.overbay.orbit.data.network.createOrLinkLoanPaymentRemote
import app.overbay.orbit.data.network.deleteLoanProfileRemote
import app.overbay.orbit.data.network.deleteOrUnlinkLoanPaymentRemote
import app.overbay.orbit.data.network.saveLoanProfileRemote
import app.overbay.orbit.data.network.updateLoanPaymentRemote
import app.overbay.orbit.domain.Cents
import app.overbay.orbit.domain.LoanEngine
import app.overbay.orbit.domain.LocalDateUtils
import app.overbay.orbit.domain.MoneyUtils
import kotlin.math.abs

/**
 * Extracts a friendly [LoanAutoMatchConfig] draft from a loan's managed [TransactionRule]
 * (or any enabled rule linking payments to [accountId]) for display inside Loan Setup.
 */
fun extractLoanAutoMatchConfig(
    accountId: Long,
    managedRuleId: Long?,
    rules: List<TransactionRule>
): LoanAutoMatchConfig {
    val rule = managedRuleId?.let { id -> rules.firstOrNull { it.id == id } }
        ?: rules.firstOrNull { r ->
            r.actions.any { a ->
                a.type == RuleActionType.LINK_LOAN_PAYMENT &&
                    (a.targetAccountId ?: a.value.toLongOrNull()) == accountId
            }
        }
        ?: return LoanAutoMatchConfig()

    val accountCond = rule.conditions.firstOrNull {
        it.field in setOf(RuleConditionField.ACCOUNT_ID, RuleConditionField.ACCOUNT)
    }
    val merchantCond = rule.conditions.firstOrNull {
        it.field in setOf(RuleConditionField.MERCHANT, RuleConditionField.ORIGINAL_DESCRIPTION)
    }
    val amountCond = rule.conditions.firstOrNull { it.field == RuleConditionField.AMOUNT }
    val linkAction = rule.actions.firstOrNull {
        it.type == RuleActionType.LINK_LOAN_PAYMENT &&
            (it.targetAccountId ?: it.value.toLongOrNull()) == accountId
    }

    val (minCents, maxCents) = when {
        amountCond == null -> null to null
        amountCond.operator == RuleOperator.BETWEEN -> {
            val parts = amountCond.value.split(",").map { it.trim() }
            val lo = amountCond.minAmountCentsValue ?: parts.getOrNull(0)?.let { abs(MoneyUtils.dollarsToCents(it)) }
            val hi = amountCond.maxAmountCentsValue ?: parts.getOrNull(1)?.let { abs(MoneyUtils.dollarsToCents(it)) }
            lo to hi
        }
        else -> {
            val exact = amountCond.amountCentsValue ?: amountCond.value.takeIf { it.isNotBlank() }?.let { abs(MoneyUtils.dollarsToCents(it)) }
            exact to exact
        }
    }

    return LoanAutoMatchConfig(
        enabled = rule.enabled && linkAction != null,
        fundingAccountId = accountCond?.targetId ?: accountCond?.value?.toLongOrNull(),
        merchantContains = merchantCond?.value.orEmpty(),
        minAmountCents = minCents,
        maxAmountCents = maxCents,
        paymentKind = LoanPaymentKind.fromStorage(linkAction?.paymentKind)
    )
}

private fun syncManagedLoanRuleLocally(
    snapshot: OrbitWorkspaceSnapshot,
    accountId: Long,
    accountName: String,
    existingManagedRuleId: Long?,
    autoMatch: LoanAutoMatchConfig?
): Pair<List<TransactionRule>, Long?> {
    if (autoMatch == null) return snapshot.rules to existingManagedRuleId

    val existingRule = existingManagedRuleId?.let { id -> snapshot.rules.firstOrNull { it.id == id } }
    if (!autoMatch.enabled) {
        if (existingRule == null) return snapshot.rules to null
        val otherActions = existingRule.actions.filterNot {
            it.type == RuleActionType.LINK_LOAN_PAYMENT &&
                (it.targetAccountId ?: it.value.toLongOrNull()) == accountId
        }
        val updatedRule = if (otherActions.isEmpty()) {
            existingRule.copy(enabled = false)
        } else {
            existingRule.copy(actions = otherActions)
        }
        return snapshot.rules.map { if (it.id == existingRule.id) updatedRule else it } to existingRule.id
    }

    val conditions = mutableListOf<RuleCondition>()
    val fundingId = autoMatch.fundingAccountId
    if (fundingId != null && fundingId > 0L && fundingId != accountId) {
        conditions.add(
            RuleCondition(
                field = RuleConditionField.ACCOUNT_ID,
                operator = RuleOperator.IS,
                value = fundingId.toString(),
                targetId = fundingId
            )
        )
    }
    val merchant = autoMatch.merchantContains.trim()
    if (merchant.isNotEmpty()) {
        conditions.add(
            RuleCondition(
                field = RuleConditionField.MERCHANT,
                operator = RuleOperator.CONTAINS,
                value = merchant
            )
        )
    }
    val minCents = autoMatch.minAmountCents?.takeIf { it > 0L }
    val maxCents = autoMatch.maxAmountCents?.takeIf { it > 0L }
    if (minCents != null && maxCents != null && maxCents > minCents) {
        conditions.add(
            RuleCondition(
                field = RuleConditionField.AMOUNT,
                operator = RuleOperator.BETWEEN,
                value = "${MoneyUtils.centsToDollarString(minCents)},${MoneyUtils.centsToDollarString(maxCents)}",
                minAmountCentsValue = minCents,
                maxAmountCentsValue = maxCents
            )
        )
    } else if (minCents != null) {
        conditions.add(
            RuleCondition(
                field = RuleConditionField.AMOUNT,
                operator = RuleOperator.EQUALS,
                value = MoneyUtils.centsToDollarString(minCents),
                amountCentsValue = minCents
            )
        )
    }
    if (conditions.isEmpty()) return snapshot.rules to existingManagedRuleId

    val linkAction = RuleAction(
        type = RuleActionType.LINK_LOAN_PAYMENT,
        value = accountId.toString(),
        targetAccountId = accountId,
        paymentKind = autoMatch.paymentKind.storageKey
    )

    if (existingRule != null) {
        val otherActions = existingRule.actions.filterNot {
            it.type == RuleActionType.LINK_LOAN_PAYMENT &&
                (it.targetAccountId ?: it.value.toLongOrNull()) == accountId
        }
        val updatedRule = existingRule.copy(
            conditions = conditions,
            actions = otherActions + linkAction,
            enabled = true
        )
        return snapshot.rules.map { if (it.id == existingRule.id) updatedRule else it } to existingRule.id
    }

    val newRuleId = (snapshot.rules.maxOfOrNull { it.id } ?: 0L) + 1L
    val createdRule = TransactionRule(
        id = newRuleId,
        householdId = snapshot.household.id,
        name = "Loan Payment: $accountName",
        conditions = conditions,
        actions = listOf(linkAction),
        priority = 10,
        enabled = true
    )
    return (snapshot.rules + createdRule) to newRuleId
}

suspend fun OrbitRepository.saveLoanProfile(
    accountId: Long,
    profile: LoanProfile,
    autoMatch: LoanAutoMatchConfig? = null
): Result<LoanProfile> {
    val currentSnap = snapshot.value
    val account = currentSnap.accounts.firstOrNull { it.id == accountId }
        ?: return Result.failure(IllegalArgumentException("Account not found"))

    if (storageMode.value == StorageMode.SELF_HOSTED) {
        return createApiClient().saveLoanProfileRemote(accountId, profile, autoMatch)
            .onSuccess { (saved, updatedBalance) ->
                applyRemoteLoanProfileUpdate(accountId, saved, updatedBalance)
                if (autoMatch != null) {
                    // Refresh rules & balance records so managed rule and checkpoints reflect server truth
                    sync(force = true)
                }
            }
            .map { it.first }
    }

    val (updatedRules, managedRuleId) = syncManagedLoanRuleLocally(
        snapshot = currentSnap,
        accountId = accountId,
        accountName = account.name,
        existingManagedRuleId = profile.managedRuleId,
        autoMatch = autoMatch
    )
    val resolvedProfile = profile.copy(
        id = if (profile.id > 0L) profile.id else (currentSnap.loanProfiles.maxOfOrNull { it.id } ?: 0L) + 1L,
        accountId = accountId,
        managedRuleId = managedRuleId
    )
    val updatedProfiles = currentSnap.loanProfiles.filterNot { it.accountId == accountId } + resolvedProfile
    val updatedAccounts = currentSnap.accounts.map { if (it.id == accountId) it.copy(loanProfile = resolvedProfile) else it }
    val reconciled = LoanEngine.reconcileSnapshot(
        currentSnap.copy(accounts = updatedAccounts, loanProfiles = updatedProfiles, rules = updatedRules),
        LocalDateUtils.todayIsoDate()
    )
    commitSnapshot(reconciled)
    return Result.success(reconciled.loanProfiles.firstOrNull { it.accountId == accountId } ?: resolvedProfile)
}

suspend fun OrbitRepository.deleteLoanProfile(accountId: Long): Result<Boolean> {
    if (storageMode.value == StorageMode.SELF_HOSTED) {
        return createApiClient().deleteLoanProfileRemote(accountId).onSuccess {
            val snap = snapshot.value
            commitSnapshot(
                snap.copy(
                    accounts = snap.accounts.map { if (it.id == accountId) it.copy(loanProfile = null) else it },
                    loanProfiles = snap.loanProfiles.filterNot { it.accountId == accountId },
                    loanPaymentEntries = snap.loanPaymentEntries.filterNot { it.loanAccountId == accountId }
                )
            )
        }
    }
    val snap = snapshot.value
    val removedProfile = snap.loanProfiles.firstOrNull { it.accountId == accountId }
        ?: snap.accounts.firstOrNull { it.id == accountId }?.loanProfile
    val managedRuleId = removedProfile?.managedRuleId
    val nextRules = if (managedRuleId != null) {
        snap.rules.map { rule ->
            if (rule.id != managedRuleId) rule
            else {
                val otherActions = rule.actions.filterNot {
                    it.type == RuleActionType.LINK_LOAN_PAYMENT &&
                        (it.targetAccountId ?: it.value.toLongOrNull()) == accountId
                }
                if (otherActions.isEmpty()) rule.copy(enabled = false) else rule.copy(actions = otherActions)
            }
        }
    } else snap.rules
    commitSnapshot(
        snap.copy(
            accounts = snap.accounts.map { if (it.id == accountId) it.copy(loanProfile = null) else it },
            loanProfiles = snap.loanProfiles.filterNot { it.accountId == accountId },
            loanPaymentEntries = snap.loanPaymentEntries.filterNot { it.loanAccountId == accountId },
            rules = nextRules
        )
    )
    return Result.success(true)
}

suspend fun OrbitRepository.createOrLinkLoanPayment(
    loanAccountId: Long,
    sourceTransactionId: Long? = null,
    paymentKind: LoanPaymentKind = LoanPaymentKind.REGULAR,
    paymentDate: String,
    totalPaidCents: Cents,
    principalCents: Cents = 0L,
    interestCents: Cents = 0L,
    escrowCents: Cents = 0L,
    isUserOverride: Boolean = false,
    notes: String? = null
): Result<LoanProfile> {
    if (storageMode.value == StorageMode.SELF_HOSTED) {
        val req = LoanPaymentUpsertRequestDto(
            sourceTransactionId = sourceTransactionId,
            paymentKind = paymentKind.storageKey,
            paymentDate = paymentDate,
            totalPaidCents = totalPaidCents,
            principalCents = principalCents,
            interestCents = interestCents,
            escrowCents = escrowCents,
            isUserOverride = isUserOverride,
            notes = notes
        )
        return createApiClient().createOrLinkLoanPaymentRemote(loanAccountId, req)
            .onSuccess { (saved, updatedBalance) -> applyRemoteLoanProfileUpdate(loanAccountId, saved, updatedBalance) }
            .map { it.first }
    }

    val snap = snapshot.value
    val existing = if (sourceTransactionId != null) {
        snap.loanPaymentEntries.firstOrNull {
            it.loanAccountId == loanAccountId && it.sourceTransactionId == sourceTransactionId
        }
    } else null
    val entryId = existing?.id ?: ((snap.loanPaymentEntries.maxOfOrNull { it.id } ?: 0L) + 1L)
    val entry = LoanPaymentEntry(
        id = entryId,
        householdId = snap.household.id,
        loanAccountId = loanAccountId,
        sourceTransactionId = sourceTransactionId,
        status = LoanEntryStatus.APPLIED,
        paymentKind = paymentKind,
        matchSource = "user",
        paymentDate = paymentDate,
        totalPaidCents = totalPaidCents,
        principalCents = principalCents,
        interestCents = interestCents,
        escrowCents = escrowCents,
        isUserOverride = isUserOverride,
        notes = notes
    )
    val nextEntries = snap.loanPaymentEntries.filterNot { it.id == entryId } + entry
    val reconciled = LoanEngine.reconcileSnapshot(snap.copy(loanPaymentEntries = nextEntries), LocalDateUtils.todayIsoDate())
    commitSnapshot(reconciled)
    return reconciled.loanProfiles.firstOrNull { it.accountId == loanAccountId }
        ?.let { Result.success(it) }
        ?: Result.failure(IllegalStateException("Loan profile not found"))
}

suspend fun OrbitRepository.updateLoanPaymentEntry(
    loanAccountId: Long,
    entryId: Long,
    paymentKind: LoanPaymentKind,
    paymentDate: String,
    totalPaidCents: Cents,
    principalCents: Cents,
    interestCents: Cents,
    escrowCents: Cents,
    isUserOverride: Boolean,
    notes: String?
): Result<LoanProfile> {
    if (storageMode.value == StorageMode.SELF_HOSTED) {
        val req = LoanPaymentUpsertRequestDto(
            paymentKind = paymentKind.storageKey,
            paymentDate = paymentDate,
            totalPaidCents = totalPaidCents,
            principalCents = principalCents,
            interestCents = interestCents,
            escrowCents = escrowCents,
            isUserOverride = isUserOverride,
            notes = notes
        )
        return createApiClient().updateLoanPaymentRemote(loanAccountId, entryId, req)
            .onSuccess { (saved, updatedBalance) -> applyRemoteLoanProfileUpdate(loanAccountId, saved, updatedBalance) }
            .map { it.first }
    }

    val snap = snapshot.value
    val nextEntries = snap.loanPaymentEntries.map { e ->
        if (e.id == entryId && e.loanAccountId == loanAccountId) {
            e.copy(
                status = LoanEntryStatus.APPLIED,
                paymentKind = paymentKind,
                matchSource = if (e.sourceTransactionId != null) "user_edited" else "user",
                paymentDate = paymentDate,
                totalPaidCents = totalPaidCents,
                principalCents = principalCents,
                interestCents = interestCents,
                escrowCents = escrowCents,
                isUserOverride = isUserOverride,
                notes = notes
            )
        } else e
    }
    val reconciled = LoanEngine.reconcileSnapshot(snap.copy(loanPaymentEntries = nextEntries), LocalDateUtils.todayIsoDate())
    commitSnapshot(reconciled)
    return reconciled.loanProfiles.firstOrNull { it.accountId == loanAccountId }
        ?.let { Result.success(it) }
        ?: Result.failure(IllegalStateException("Loan profile not found"))
}

suspend fun OrbitRepository.deleteOrUnlinkLoanPayment(
    loanAccountId: Long,
    entryId: Long
): Result<LoanProfile> {
    if (storageMode.value == StorageMode.SELF_HOSTED) {
        return createApiClient().deleteOrUnlinkLoanPaymentRemote(loanAccountId, entryId)
            .onSuccess { (saved, updatedBalance) -> applyRemoteLoanProfileUpdate(loanAccountId, saved, updatedBalance) }
            .map { it.first }
    }

    val snap = snapshot.value
    val target = snap.loanPaymentEntries.firstOrNull { it.id == entryId && it.loanAccountId == loanAccountId }
        ?: return Result.failure(IllegalArgumentException("Loan payment entry not found"))

    // Always tombstone transaction-backed entries so active loan rules never re-link them
    val nextEntries = if (target.sourceTransactionId != null) {
        snap.loanPaymentEntries.map { e ->
            if (e.id == entryId) {
                e.copy(
                    status = LoanEntryStatus.UNLINKED,
                    matchSource = "user",
                    principalCents = 0L,
                    interestCents = 0L,
                    escrowCents = 0L,
                    isUserOverride = false
                )
            } else e
        }
    } else {
        snap.loanPaymentEntries.filterNot { it.id == entryId }
    }
    val reconciled = LoanEngine.reconcileSnapshot(snap.copy(loanPaymentEntries = nextEntries), LocalDateUtils.todayIsoDate())
    commitSnapshot(reconciled)
    return reconciled.loanProfiles.firstOrNull { it.accountId == loanAccountId }
        ?.let { Result.success(it) }
        ?: Result.failure(IllegalStateException("Loan profile not found"))
}

internal fun OrbitRepository.reconcileLocalLoansIfNeeded(
    candidate: OrbitWorkspaceSnapshot
): OrbitWorkspaceSnapshot {
    if (storageMode.value != StorageMode.LOCAL) return candidate
    if (candidate.loanProfiles.isEmpty() && candidate.accounts.none { it.loanProfile != null }) {
        return candidate
    }
    return LoanEngine.reconcileSnapshot(candidate, LocalDateUtils.todayIsoDate())
}

internal suspend fun OrbitRepository.refreshLoansFromServerIfNeeded(
    ruleActions: List<RuleAction>? = null
) {
    if (storageMode.value != StorageMode.SELF_HOSTED) return
    val hasLoans = snapshot.value.loanProfiles.isNotEmpty() || accounts.value.any { it.loanProfile != null }
    if (!hasLoans) return
    if (ruleActions != null && ruleActions.none { it.type == RuleActionType.LINK_LOAN_PAYMENT }) return
    runCatching { sync(force = true) }
}

internal suspend fun OrbitRepository.applyRemoteLoanProfileUpdate(
    accountId: Long,
    savedProfile: LoanProfile,
    updatedBalanceCents: Cents?
) {
    val snap = snapshot.value
    val nextAccounts = snap.accounts.map { acct ->
        if (acct.id == accountId) {
            acct.copy(
                loanProfile = savedProfile,
                currentBalanceCents = updatedBalanceCents ?: acct.currentBalanceCents
            )
        } else acct
    }
    val nextProfiles = snap.loanProfiles.filterNot { it.accountId == accountId } + savedProfile
    val nextEntries = snap.loanPaymentEntries.filterNot { it.loanAccountId == accountId } + savedProfile.entries
    commitSnapshot(
        snap.copy(
            accounts = nextAccounts,
            loanProfiles = nextProfiles,
            loanPaymentEntries = nextEntries
        )
    )
}
