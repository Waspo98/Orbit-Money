package app.overbay.orbit.domain

import app.overbay.orbit.data.model.BalanceRecordSource
import app.overbay.orbit.data.model.LoanEntryStatus
import app.overbay.orbit.data.model.LoanPaymentEntry
import app.overbay.orbit.data.model.LoanPaymentKind
import app.overbay.orbit.data.model.LoanProfile
import app.overbay.orbit.data.model.OrbitWorkspaceSnapshot
import app.overbay.orbit.data.model.RuleActionType
import app.overbay.orbit.data.model.Transaction
import app.overbay.orbit.data.model.TransactionRule
import kotlin.math.abs

/**
 * Local Mode deterministic rule-to-loan reconciliation and pending match finder.
 * Keeps [LoanEngine] focused on pure amortization math under the 600-line ceiling.
 */
internal object LoanReconciliationEngine {

    fun reconcileSnapshot(
        snapshot: OrbitWorkspaceSnapshot,
        todayIso: String = LocalDateUtils.todayIsoDate()
    ): OrbitWorkspaceSnapshot {
        val profiles = snapshot.loanProfiles.ifEmpty {
            snapshot.accounts.mapNotNull { it.loanProfile }
        }
        if (profiles.isEmpty()) return snapshot

        val txnById = snapshot.transactions.associateBy { it.id }
        val enabledLoanRules = snapshot.rules
            .filter { r -> r.enabled && r.actions.any { it.type == RuleActionType.LINK_LOAN_PAYMENT } }
            .sortedWith(compareByDescending<TransactionRule> { it.priority }.thenBy { it.id })

        var nextEntryId = (snapshot.loanPaymentEntries.maxOfOrNull { it.id } ?: 0L) + 1L
        val entriesByLoan = snapshot.loanPaymentEntries.groupBy { it.loanAccountId }.toMutableMap()
        val updatedBalanceByLoanId = mutableMapOf<Long, Cents>()
        var updatedRecords = snapshot.balanceRecords
        val updatedProfiles = mutableListOf<LoanProfile>()

        for (profile in profiles) {
            val loanAccountId = profile.accountId
            val acct = snapshot.accounts.firstOrNull { it.id == loanAccountId } ?: continue

            val rulesForLoan = enabledLoanRules.filter { r ->
                r.actions.any { a ->
                    a.type == RuleActionType.LINK_LOAN_PAYMENT &&
                        (a.targetAccountId ?: a.value.toLongOrNull()) == loanAccountId
                }
            }

            val desiredByTxnId = linkedMapOf<Long, Triple<Long, LoanPaymentKind, Transaction>>()
            for (txn in snapshot.transactions) {
                if (txn.accountId == loanAccountId) continue
                if (txn.effectiveIsIgnored) continue
                if (txn.isPending && !profile.autoApplyPending) continue
                if (txn.effectiveAmountCents >= 0L) continue

                for (rule in rulesForLoan) {
                    if (!RuleMatcherEngine.matchesRule(txn, rule)) continue
                    val action = rule.actions.firstOrNull { a ->
                        a.type == RuleActionType.LINK_LOAN_PAYMENT &&
                            (a.targetAccountId ?: a.value.toLongOrNull()) == loanAccountId
                    } ?: continue
                    val kind = LoanPaymentKind.fromStorage(action.paymentKind)
                    if (!desiredByTxnId.containsKey(txn.id)) {
                        desiredByTxnId[txn.id] = Triple(rule.id, kind, txn)
                    }
                    break
                }
            }

            val existingForLoan = entriesByLoan[loanAccountId].orEmpty()
                .filter { e -> e.sourceTransactionId == null || txnById.containsKey(e.sourceTransactionId) }
            val existingByTxnId = existingForLoan.mapNotNull { e ->
                e.sourceTransactionId?.let { it to e }
            }.toMap()

            val merged = mutableListOf<LoanPaymentEntry>()
            for (entry in existingForLoan) {
                val srcTxnId = entry.sourceTransactionId
                if (srcTxnId == null) {
                    merged.add(entry)
                    continue
                }
                val txn = txnById[srcTxnId] ?: continue
                if (entry.status == LoanEntryStatus.UNLINKED) {
                    merged.add(entry)
                    continue
                }
                if (entry.isRuleMatched && !entry.isUserOverride) {
                    val match = desiredByTxnId[srcTxnId] ?: continue
                    val (ruleId, kind, matchedTxn) = match
                    merged.add(
                        entry.copy(
                            paymentKind = kind,
                            matchSource = "rule:$ruleId",
                            paymentDate = matchedTxn.effectiveDate,
                            totalPaidCents = abs(matchedTxn.effectiveAmountCents)
                        )
                    )
                } else if (entry.matchSource == "user" && !entry.isUserOverride) {
                    merged.add(
                        entry.copy(
                            paymentDate = txn.effectiveDate,
                            totalPaidCents = abs(txn.effectiveAmountCents)
                        )
                    )
                } else {
                    merged.add(entry)
                }
            }

            for ((txnId, triple) in desiredByTxnId) {
                if (existingByTxnId.containsKey(txnId)) continue
                val (ruleId, kind, txn) = triple
                merged.add(
                    LoanPaymentEntry(
                        id = nextEntryId++,
                        householdId = profile.householdId,
                        loanAccountId = loanAccountId,
                        sourceTransactionId = txnId,
                        status = LoanEntryStatus.APPLIED,
                        paymentKind = kind,
                        matchSource = "rule:$ruleId",
                        paymentDate = txn.effectiveDate,
                        totalPaidCents = abs(txn.effectiveAmountCents)
                    )
                )
            }

            val replayed = LoanEngine.replayLedger(profile, merged, todayIso)
            val unlinkedEntries = merged.filter { it.status == LoanEntryStatus.UNLINKED }
            val allEntriesForLoan = (replayed.entries + unlinkedEntries)
                .sortedWith(compareBy<LoanPaymentEntry> { it.paymentDate }.thenBy { it.id })

            entriesByLoan[loanAccountId] = allEntriesForLoan
            updatedProfiles.add(profile.copy(entries = allEntriesForLoan))

            val shouldUpdateBalance = acct.isManual || acct.simplefinAccountId.isNullOrBlank()
            if (shouldUpdateBalance) {
                val signedBalance = if (replayed.currentBalanceCents > 0L) -replayed.currentBalanceCents else 0L
                updatedBalanceByLoanId[loanAccountId] = signedBalance

                if (profile.startDate.length >= 10) {
                    val signedOpening = if (profile.openingBalanceCents > 0L) -profile.openingBalanceCents else 0L
                    updatedRecords = BalanceHistoryEngine.upsertAutoCheckpoint(
                        records = updatedRecords,
                        account = acct,
                        recordDate = profile.startDate,
                        balanceCents = signedOpening,
                        source = BalanceRecordSource.MANUAL
                    )
                }
                val balanceByDate = linkedMapOf<String, Cents>()
                for (entry in replayed.entries) {
                    balanceByDate[entry.paymentDate] =
                        if (entry.balanceAfterCents > 0L) -entry.balanceAfterCents else 0L
                }
                for ((date, bal) in balanceByDate) {
                    updatedRecords = BalanceHistoryEngine.upsertAutoCheckpoint(
                        records = updatedRecords,
                        account = acct,
                        recordDate = date,
                        balanceCents = bal,
                        source = BalanceRecordSource.MANUAL
                    )
                }
            }
        }

        val profileByAccountId = updatedProfiles.associateBy { it.accountId }
        val updatedAccounts = snapshot.accounts.map { acct ->
            val updatedProfile = profileByAccountId[acct.id]
            val newBalance = updatedBalanceByLoanId[acct.id]
            when {
                updatedProfile != null && newBalance != null ->
                    acct.copy(currentBalanceCents = newBalance, loanProfile = updatedProfile)
                updatedProfile != null -> acct.copy(loanProfile = updatedProfile)
                else -> acct
            }
        }
        val allEntries = entriesByLoan.values.flatten()
            .sortedWith(compareBy<LoanPaymentEntry> { it.loanAccountId }.thenBy { it.paymentDate }.thenBy { it.id })

        return snapshot.copy(
            accounts = updatedAccounts,
            loanProfiles = updatedProfiles,
            loanPaymentEntries = allEntries,
            balanceRecords = updatedRecords
        )
    }

    fun findPendingMatchesForLoan(
        profile: LoanProfile,
        transactions: List<Transaction>,
        rules: List<TransactionRule>
    ): List<Transaction> {
        if (profile.autoApplyPending) return emptyList()
        val loanAccountId = profile.accountId
        val loanRules = rules.filter { r ->
            r.enabled && r.actions.any { a ->
                a.type == RuleActionType.LINK_LOAN_PAYMENT &&
                    (a.targetAccountId ?: a.value.toLongOrNull()) == loanAccountId
            }
        }
        if (loanRules.isEmpty()) return emptyList()
        val handledTxnIds = profile.entries.mapNotNull { it.sourceTransactionId }.toSet()
        return transactions.filter { txn ->
            txn.isPending &&
                txn.id !in handledTxnIds &&
                !txn.effectiveIsIgnored &&
                txn.accountId != loanAccountId &&
                txn.effectiveAmountCents < 0L &&
                loanRules.any { RuleMatcherEngine.matchesRule(txn, it) }
        }
    }
}
