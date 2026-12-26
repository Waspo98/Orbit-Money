package app.overbay.orbit.data

import app.overbay.orbit.data.model.EditSource
import app.overbay.orbit.data.model.Goal
import app.overbay.orbit.data.model.LoanProfile
import app.overbay.orbit.data.model.RuleActionType
import app.overbay.orbit.data.model.RuleConditionField
import app.overbay.orbit.data.model.StorageMode
import app.overbay.orbit.data.model.Transaction
import app.overbay.orbit.data.network.SplitTransactionItemDto
import app.overbay.orbit.domain.BalanceHistoryEngine
import app.overbay.orbit.domain.Cents
import app.overbay.orbit.domain.LocalDateUtils
import app.overbay.orbit.domain.MoneyUtils
import app.overbay.orbit.domain.RuleMatcherEngine

internal suspend fun OrbitRepository.splitTransactionImpl(
    parentTransactionId: Long,
    splits: List<Pair<Cents, Long?>>
) {
    val current = _transactions.value
    val parent = current.find { it.id == parentTransactionId } ?: return
    if (splits.isEmpty()) return

    if (_storageMode.value == StorageMode.SELF_HOSTED) {
        val wireSplits = splits.mapIndexed { idx, (amount, categoryId) ->
            SplitTransactionItemDto(
                amount = MoneyUtils.centsToDollars(amount),
                categoryId = categoryId,
                notes = if (idx == 0) parent.notes else "Split from #${parent.id}: ${parent.notes ?: ""}".trim()
            )
        }
        val response = createApiClient().splitTransaction(parentTransactionId, wireSplits).getOrNull() ?: return
        val serverParent = response.parent?.toDomain() ?: return
        val serverChildren = response.children.map { it.toDomain() }
        val updatedList = current.map { if (it.id == parentTransactionId) serverParent else it } + serverChildren
        val (updatedSnapshot, modifiedManualAccounts) = BalanceHistoryEngine.applyTransactionBalanceDeltas(
            _snapshot.value, current, updatedList, LocalDateUtils.todayIsoDate()
        )
        commitSnapshot(reconcileLocalLoansIfNeeded(updatedSnapshot))
        modifiedManualAccounts.forEach { activeEngine.pushAccount(it) }
        refreshLoansFromServerIfNeeded()
        return
    }

    var nextId = (current.maxOfOrNull { it.id } ?: 0L) + 1L
    val newTransactions = splits.mapIndexed { index, (amount, categoryId) ->
        if (index == 0) {
            parent.copy(
                editedAmountCents = amount,
                editedCategoryId = categoryId,
                editedCategoryIdSource = "user",
                editSource = EditSource.USER
            )
        } else {
            resolveLocalTransactionLogoIfNeeded(
                Transaction(
                    id = nextId++,
                    householdId = parent.householdId,
                    accountId = parent.accountId,
                    accountName = parent.accountName,
                    originalDate = parent.effectiveDate,
                    originalMerchant = parent.effectiveMerchant,
                    originalAmountCents = amount,
                    originalCategoryId = categoryId,
                    originalDescription = "Split from #${parent.id}: ${parent.notes ?: ""}".trim(),
                    externalId = "${parent.externalId ?: parent.id}_split_$index",
                    editSource = EditSource.USER,
                    source = "split"
                ),
                current
            )
        }
    }
    val updatedList = current.map { if (it.id == parentTransactionId) newTransactions[0] else it } + newTransactions.drop(1)
    val (updatedSnapshot, modifiedManualAccounts) = BalanceHistoryEngine.applyTransactionBalanceDeltas(
        _snapshot.value, current, updatedList, LocalDateUtils.todayIsoDate()
    )
    commitSnapshot(reconcileLocalLoansIfNeeded(updatedSnapshot))
    modifiedManualAccounts.forEach { activeEngine.pushAccount(it) }
}

internal suspend fun OrbitRepository.mergeAccountsImpl(
    sourceAccountId: Long,
    targetAccountId: Long,
    combineBalances: Boolean = false
) {
    if (sourceAccountId == targetAccountId) return
    val currentAccounts = _accounts.value
    val source = currentAccounts.find { it.id == sourceAccountId } ?: return
    val target = currentAccounts.find { it.id == targetAccountId } ?: return

    if (_storageMode.value == StorageMode.SELF_HOSTED) {
        val mergedOk = activeEngine.mergeAccounts(sourceAccountId, targetAccountId).getOrDefault(false)
        if (!mergedOk) return
        if (combineBalances) {
            val freshAccounts = createApiClient().getAccounts(includeArchived = true).getOrNull()
            val serverTarget = freshAccounts?.find { it.id == targetAccountId }?.toDomain()
            if (serverTarget != null) {
                activeEngine.pushAccount(serverTarget.copy(currentBalanceCents = target.currentBalanceCents + source.currentBalanceCents))
            }
        }
        sync(force = true)
        return
    }

    val updatedTxns = _transactions.value.map { txn ->
        if (txn.accountId == sourceAccountId) txn.copy(accountId = targetAccountId, accountName = target.name) else txn
    }
    val mergedCardProfile = target.creditCardProfile ?: source.creditCardProfile?.copy(accountId = targetAccountId)
    val updatedTarget = target.copy(
        currentBalanceCents = if (combineBalances) target.currentBalanceCents + source.currentBalanceCents else target.currentBalanceCents,
        creditCardProfile = mergedCardProfile,
        simplefinAccountId = target.simplefinAccountId ?: source.simplefinAccountId
    )
    val remainingAccounts = currentAccounts
        .filterNot { it.id == sourceAccountId }
        .map { if (it.id == targetAccountId) updatedTarget else it }
    val cleanedProfiles = _snapshot.value.creditCardProfiles
        .filterNot { it.accountId == sourceAccountId || it.accountId == targetAccountId } +
        listOfNotNull(mergedCardProfile)
    val mergedRecords = BalanceHistoryEngine.mergeAccountRecords(
        _snapshot.value.balanceRecords,
        updatedTarget,
        sourceAccountId,
        LocalDateUtils.todayIsoDate()
    )
    val updatedGoals: List<Goal> = _goals.value.map { goal ->
        val nextLinked = if (goal.linkedAccountId == sourceAccountId) targetAccountId else goal.linkedAccountId
        val nextAllocs = goal.allocations.map { alloc ->
            if (alloc.accountId == sourceAccountId) alloc.copy(accountId = targetAccountId, accountName = target.name) else alloc
        }
        if (nextLinked == goal.linkedAccountId && nextAllocs == goal.allocations) goal
        else goal.copy(linkedAccountId = nextLinked, allocations = nextAllocs)
    }
    val updatedUpcoming = _upcomingItems.value.map { item ->
        if (item.accountId == sourceAccountId) item.copy(accountId = targetAccountId) else item
    }
    val targetHasLoanProfile = _snapshot.value.loanProfiles.any { it.accountId == targetAccountId }
    val updatedLoanProfiles: List<LoanProfile> = _snapshot.value.loanProfiles.mapNotNull { profile ->
        when {
            profile.accountId == sourceAccountId && targetHasLoanProfile -> null
            profile.accountId == sourceAccountId -> profile.copy(accountId = targetAccountId)
            else -> profile
        }
    }
    val updatedLoanEntries = _snapshot.value.loanPaymentEntries.map { entry ->
        if (entry.loanAccountId == sourceAccountId) entry.copy(loanAccountId = targetAccountId) else entry
    }
    val updatedRetirementLinks = _snapshot.value.retirementAccountLinks.map { link ->
        if (link.accountId == sourceAccountId) link.copy(accountId = targetAccountId) else link
    }
    val updatedRules = _rules.value.map { rule ->
        val nextConds = rule.conditions.map { cond ->
            if (cond.field == RuleConditionField.ACCOUNT_ID && cond.value == sourceAccountId.toString()) {
                cond.copy(value = targetAccountId.toString())
            } else cond
        }
        val nextActions = rule.actions.map { act ->
            if (act.type == RuleActionType.LINK_LOAN_PAYMENT && act.value == sourceAccountId.toString()) {
                act.copy(value = targetAccountId.toString())
            } else act
        }
        if (nextConds == rule.conditions && nextActions == rule.actions) rule
        else rule.copy(conditions = nextConds, actions = nextActions)
    }
    val mergedSnap = _snapshot.value.copy(
        accounts = remainingAccounts,
        transactions = updatedTxns,
        creditCardProfiles = cleanedProfiles,
        balanceRecords = mergedRecords,
        goals = updatedGoals,
        upcomingItems = updatedUpcoming,
        loanProfiles = updatedLoanProfiles,
        loanPaymentEntries = updatedLoanEntries,
        retirementAccountLinks = updatedRetirementLinks,
        rules = updatedRules
    )
    commitSnapshot(reconcileLocalLoansIfNeeded(mergedSnap))
}

internal suspend fun OrbitRepository.deleteCategoryImpl(id: Long) {
    if (_storageMode.value == StorageMode.SELF_HOSTED) {
        val deleted = activeEngine.deleteCategory(id).getOrDefault(false)
        if (!deleted) return
    }
    val updatedCategories = _categories.value.filterNot { it.id == id }
    val updatedTransactions = _transactions.value.map { tx ->
        if (tx.originalCategoryId == id || tx.editedCategoryId == id) {
            tx.copy(
                originalCategoryId = tx.originalCategoryId.takeUnless { it == id },
                editedCategoryId = tx.editedCategoryId.takeUnless { it == id },
                editedCategoryIdSource = if (tx.editedCategoryId == id) null else tx.editedCategoryIdSource
            )
        } else tx
    }
    val updatedUpcoming = _upcomingItems.value.map { item ->
        if (item.categoryId == id) item.copy(categoryId = null) else item
    }
    val updatedRules = _rules.value.map { rule ->
        val filteredActions = rule.actions.filterNot {
            (it.type == RuleActionType.SET_CATEGORY || it.type == RuleActionType.CATEGORIZE) &&
                it.value == id.toString()
        }
        val filteredConditions = rule.conditions.filterNot {
            it.field == RuleConditionField.CATEGORY_ID && it.value == id.toString()
        }
        if (filteredActions == rule.actions && filteredConditions == rule.conditions) rule
        else rule.copy(conditions = filteredConditions, actions = filteredActions)
    }
    commitSnapshot(
        _snapshot.value.copy(
            categories = updatedCategories,
            transactions = updatedTransactions,
            budgets = _budgets.value.filterNot { it.categoryId == id },
            upcomingItems = updatedUpcoming,
            rules = updatedRules
        )
    )
}

internal suspend fun OrbitRepository.resetTransactionImpl(id: Long) {
    val current = _transactions.value
    val target = current.find { it.id == id } ?: return
    val cleared = resolveLocalTransactionLogoIfNeeded(
        target.copy(
            editedMerchant = null, editedMerchantSource = null, editedAmountCents = null, editedDate = null,
            editedCategoryId = null, editedCategoryIdSource = null, editedIsTransfer = null, editedIsTransferSource = null,
            editedIsIgnored = null, editedIsIgnoredSource = null, editedMhaEligible = null, editedMhaEligibleSource = null,
            editSource = EditSource.NONE
        ),
        current
    )
    if (_storageMode.value == StorageMode.SELF_HOSTED) {
        val pushed = activeEngine.resetTransaction(id).getOrNull()
        val finalTx = pushed ?: cleared
        val (updatedSnapshot, modifiedManualAccounts) = BalanceHistoryEngine.applyTransactionBalanceDeltas(
            _snapshot.value, current, current.map { if (it.id == id) finalTx else it }, LocalDateUtils.todayIsoDate()
        )
        commitSnapshot(updatedSnapshot)
        modifiedManualAccounts.forEach { activeEngine.pushAccount(it) }
        refreshLoansFromServerIfNeeded()
    } else {
        val reevaluated = RuleMatcherEngine.applyRules(listOf(cleared), _rules.value).firstOrNull() ?: cleared
        val finalTx = resolveLocalTransactionLogoIfNeeded(reevaluated, current)
        val (updatedSnapshot, modifiedManualAccounts) = BalanceHistoryEngine.applyTransactionBalanceDeltas(
            _snapshot.value, current, current.map { if (it.id == id) finalTx else it }, LocalDateUtils.todayIsoDate()
        )
        commitSnapshot(reconcileLocalLoansIfNeeded(updatedSnapshot))
        modifiedManualAccounts.forEach { activeEngine.pushAccount(it) }
    }
}
