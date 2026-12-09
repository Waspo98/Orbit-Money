// =============================================================================
// loanProfileService.js — SQLite persistence & deterministic ledger replay
// =============================================================================

import { formatLocalDate, isValidDateOnly } from '../lib/localDate.js';
import { upsertAutoAccountBalance } from './accountBalanceRecordService.js';
import { VALID_PAYMENT_KINDS, replayLoanLedger } from './loanEngine.js';
import {
  createOrLinkLoanPayment as createOrLinkLoanPaymentImpl,
  deleteOrUnlinkLoanPaymentEntry as deleteOrUnlinkLoanPaymentEntryImpl,
  updateLoanPaymentEntry as updateLoanPaymentEntryImpl
} from './loanPaymentEntryService.js';
import {
  normalizeLoanProfileBody,
  rowToEngineEntry,
  rowToEngineProfile,
  serializeLoanPaymentEntry,
  serializeLoanProfile
} from './loanProfileSerialization.js';
import { detachManagedRuleForLoan, syncManagedRuleForLoan } from './loanRuleSync.js';
import { evalConditions, loadRules } from './ruleMatcher.js';

export { normalizeLoanProfileBody, serializeLoanPaymentEntry, serializeLoanProfile };

export function attachLoanProfiles(db, householdId, accounts) {
  if (!Array.isArray(accounts) || accounts.length === 0) return accounts;

  const profileRows = db
    .prepare('SELECT * FROM loan_profiles WHERE household_id = ?')
    .all(householdId);
  if (profileRows.length === 0) {
    return accounts.map((acct) => ({ ...acct, loan_profile: null }));
  }

  const entryRows = db
    .prepare(
      `SELECT *
         FROM loan_payment_entries
        WHERE household_id = ?
        ORDER BY payment_date ASC, id ASC`
    )
    .all(householdId);

  const entriesByLoanId = new Map();
  for (const row of entryRows) {
    const list = entriesByLoanId.get(row.loan_account_id) || [];
    list.push(row);
    entriesByLoanId.set(row.loan_account_id, list);
  }

  const profileByAccountId = new Map();
  for (const row of profileRows) {
    profileByAccountId.set(
      row.account_id,
      serializeLoanProfile(row, entriesByLoanId.get(row.account_id) || [])
    );
  }

  return accounts.map((acct) => ({
    ...acct,
    loan_profile: profileByAccountId.get(acct.id) || null
  }));
}

export function getLoanProfileDetail(db, householdId, accountId) {
  const row = db
    .prepare('SELECT * FROM loan_profiles WHERE household_id = ? AND account_id = ?')
    .get(householdId, accountId);
  if (!row) return null;
  const entries = db
    .prepare(
      `SELECT *
         FROM loan_payment_entries
        WHERE household_id = ? AND loan_account_id = ?
        ORDER BY payment_date ASC, id ASC`
    )
    .all(householdId, accountId);
  return serializeLoanProfile(row, entries);
}

/**
 * Evaluates all enabled `link_loan_payment` rules against household transactions,
 * updates rule-sourced `loan_payment_entries` (respecting user overrides,
 * user-edited entries, and sticky `unlinked` tombstones), replays every affected
 * loan ledger, and persists `accounts.current_balance` + balance checkpoints.
 */
export function reconcileLoanPaymentsForHousehold(db, householdId, { loanAccountIds = null } = {}) {
  const allProfiles = db
    .prepare(
      `SELECT lp.*, a.is_manual AS account_is_manual, a.simplefin_account_id AS account_simplefin_id
         FROM loan_profiles lp
         JOIN accounts a ON a.id = lp.account_id AND a.household_id = lp.household_id
        WHERE lp.household_id = ?`
    )
    .all(householdId);

  if (allProfiles.length === 0) {
    return { reconciledLoans: 0 };
  }

  const targetFilter = Array.isArray(loanAccountIds) && loanAccountIds.length > 0
    ? new Set(loanAccountIds.map(Number))
    : null;
  const profiles = targetFilter
    ? allProfiles.filter((p) => targetFilter.has(p.account_id))
    : allProfiles;

  if (profiles.length === 0) {
    return { reconciledLoans: 0 };
  }

  const rules = loadRules(db, householdId);
  const loanRules = rules.filter((r) =>
    r.actions.some((a) => a && a.type === 'link_loan_payment')
  );

  // Note: SQLite transactions table only stores posted transactions (SimpleFIN skips
  // pending rows on sync); auto_apply_pending is preserved for Local/KMP snapshot parity.
  const transactions = db
    .prepare(
      `SELECT id,
              account_id,
              date,
              amount,
              original_merchant,
              original_description,
              category_id        AS original_category_id,
              is_transfer        AS original_is_transfer,
              is_ignored         AS original_is_ignored,
              edited_is_ignored
         FROM transactions
        WHERE household_id = ?
        ORDER BY date ASC, id ASC`
    )
    .all(householdId);

  const txnById = new Map(transactions.map((t) => [t.id, t]));
  const todayIso = formatLocalDate();

  const run = db.transaction(() => {
    for (const profileRow of profiles) {
      const loanAccountId = profileRow.account_id;
      const engineProfile = rowToEngineProfile(profileRow);

      const desiredByTxnId = new Map();
      const matchingRulesForLoan = loanRules.filter((r) =>
        r.actions.some((a) => a.type === 'link_loan_payment' && Number(a.value) === loanAccountId)
      );

      for (const txn of transactions) {
        if (txn.account_id === loanAccountId) continue;
        const effectiveIgnored =
          txn.edited_is_ignored !== null && txn.edited_is_ignored !== undefined
            ? Boolean(txn.edited_is_ignored)
            : Boolean(txn.original_is_ignored);
        if (effectiveIgnored) continue;
        if (txn.amount >= 0) continue; // Only outflow payments reduce the loan

        for (const rule of matchingRulesForLoan) {
          if (!evalConditions(txn, rule.conditions)) continue;
          const action = rule.actions.find(
            (a) => a.type === 'link_loan_payment' && Number(a.value) === loanAccountId
          );
          if (!action) continue;
          if (!desiredByTxnId.has(txn.id)) {
            desiredByTxnId.set(txn.id, {
              ruleId: rule.id,
              paymentKind: VALID_PAYMENT_KINDS.includes(action.payment_kind)
                ? action.payment_kind
                : 'regular',
              paymentDate: txn.date,
              totalPaidCents: Math.abs(txn.amount)
            });
          }
          break;
        }
      }

      const existingRows = db
        .prepare(
          `SELECT *
             FROM loan_payment_entries
            WHERE household_id = ? AND loan_account_id = ?
            ORDER BY payment_date ASC, id ASC`
        )
        .all(householdId, loanAccountId);

      const existingByTxnId = new Map();
      for (const row of existingRows) {
        if (row.source_transaction_id != null) {
          existingByTxnId.set(row.source_transaction_id, row);
        }
      }

      // 1. Insert or update rule-matched transactions
      for (const [txnId, match] of desiredByTxnId.entries()) {
        const existing = existingByTxnId.get(txnId);
        if (!existing) {
          db.prepare(
            `INSERT INTO loan_payment_entries (
               household_id, loan_account_id, source_transaction_id, status,
               payment_kind, match_source, payment_date, total_paid
             ) VALUES (?, ?, ?, 'applied', ?, ?, ?, ?)`
          ).run(
            householdId,
            loanAccountId,
            txnId,
            match.paymentKind,
            `rule:${match.ruleId}`,
            match.paymentDate,
            match.totalPaidCents
          );
        } else if (existing.status === 'unlinked') {
          // Sticky user unlink tombstone — never re-link
          continue;
        } else if (existing.is_user_override === 0 && existing.match_source?.startsWith('rule:')) {
          const nextSource = `rule:${match.ruleId}`;
          if (
            existing.payment_date !== match.paymentDate ||
            existing.total_paid !== match.totalPaidCents ||
            existing.payment_kind !== match.paymentKind ||
            existing.match_source !== nextSource
          ) {
            db.prepare(
              `UPDATE loan_payment_entries
                  SET payment_date = ?, total_paid = ?, payment_kind = ?,
                      match_source = ?, updated_at = datetime('now')
                WHERE id = ? AND household_id = ?`
            ).run(
              match.paymentDate,
              match.totalPaidCents,
              match.paymentKind,
              nextSource,
              existing.id,
              householdId
            );
          }
        }
      }

      // 2. Keep unedited user-linked transactions synced with source txn edits; prune stale rule-only links
      for (const row of existingRows) {
        if (row.source_transaction_id == null) continue;
        const txn = txnById.get(row.source_transaction_id);
        if (!txn) continue; // ON DELETE CASCADE handles deleted txns

        if (row.status === 'applied' && row.match_source?.startsWith('rule:') && row.is_user_override === 0) {
          if (!desiredByTxnId.has(row.source_transaction_id)) {
            db.prepare('DELETE FROM loan_payment_entries WHERE id = ? AND household_id = ?').run(
              row.id,
              householdId
            );
            continue;
          }
        }

        // Only sync date/amount when linked with default 'user' source; 'user_edited' preserves explicit dialog edits.
        if (row.status === 'applied' && row.match_source === 'user' && row.is_user_override === 0) {
          const nextPaid = Math.abs(txn.amount);
          if (row.payment_date !== txn.date || row.total_paid !== nextPaid) {
            db.prepare(
              `UPDATE loan_payment_entries
                  SET payment_date = ?, total_paid = ?, updated_at = datetime('now')
                WHERE id = ? AND household_id = ?`
            ).run(txn.date, nextPaid, row.id, householdId);
          }
        }
      }

      // 3. Reload and deterministically replay the entire ledger
      const finalRows = db
        .prepare(
          `SELECT *
             FROM loan_payment_entries
            WHERE household_id = ? AND loan_account_id = ?
            ORDER BY payment_date ASC, id ASC`
        )
        .all(householdId, loanAccountId);

      const replayed = replayLoanLedger(
        engineProfile,
        finalRows.map(rowToEngineEntry),
        todayIso
      );

      const updateEntryStmt = db.prepare(
        `UPDATE loan_payment_entries
            SET principal_cents = ?,
                interest_cents = ?,
                escrow_cents = ?,
                balance_after_cents = ?,
                updated_at = datetime('now')
          WHERE id = ? AND household_id = ?`
      );
      for (const entry of replayed.entries) {
        updateEntryStmt.run(
          entry.principalCents,
          entry.interestCents,
          entry.escrowCents,
          entry.balanceAfterCents,
          entry.id,
          householdId
        );
      }

      // 4. Update manual account balance & balance history checkpoints
      const shouldUpdateAccountBalance =
        Boolean(profileRow.account_is_manual) || !profileRow.account_simplefin_id;
      if (shouldUpdateAccountBalance) {
        const signedCurrentBalance = replayed.currentBalanceCents > 0 ? -replayed.currentBalanceCents : 0;
        db.prepare(
          `UPDATE accounts
              SET current_balance = ?, updated_at = datetime('now')
            WHERE id = ? AND household_id = ?`
        ).run(signedCurrentBalance, loanAccountId, householdId);

        if (isValidDateOnly(engineProfile.startDate)) {
          const signedOpening = engineProfile.openingBalanceCents > 0 ? -engineProfile.openingBalanceCents : 0;
          upsertAutoAccountBalance(db, {
            householdId,
            accountId: loanAccountId,
            recordDate: engineProfile.startDate,
            balanceCents: signedOpening,
            source: 'manual'
          });
        }
        const balanceByDate = new Map();
        for (const entry of replayed.entries) {
          balanceByDate.set(
            entry.paymentDate,
            entry.balanceAfterCents > 0 ? -entry.balanceAfterCents : 0
          );
        }
        for (const [date, signedBal] of balanceByDate.entries()) {
          upsertAutoAccountBalance(db, {
            householdId,
            accountId: loanAccountId,
            recordDate: date,
            balanceCents: signedBal,
            source: 'manual'
          });
        }
      }
    }

    return { reconciledLoans: profiles.length };
  });

  return run();
}

export function upsertLoanProfile(db, { householdId, accountId, body }) {
  const account = db
    .prepare('SELECT * FROM accounts WHERE id = ? AND household_id = ?')
    .get(accountId, householdId);
  if (!account) {
    throw Object.assign(new Error('Account not found.'), { status: 404 });
  }
  if (!['loan', 'mortgage'].includes(account.type) || account.is_property) {
    throw Object.assign(new Error('Loan profiles are only supported for loan and mortgage accounts.'), {
      status: 400
    });
  }

  const normalized = normalizeLoanProfileBody(body, account);
  const existing = db
    .prepare('SELECT id, managed_rule_id FROM loan_profiles WHERE household_id = ? AND account_id = ?')
    .get(householdId, accountId);

  const run = db.transaction(() => {
    const managedRuleId = syncManagedRuleForLoan(db, {
      householdId,
      account,
      existingManagedRuleId: existing?.managed_rule_id ?? body.managed_rule_id ?? body.managedRuleId ?? null,
      autoMatch: body.auto_match ?? body.autoMatch ?? null
    });

    db.prepare(
      `INSERT INTO loan_profiles (
         household_id, account_id, interest_mode, opening_balance, start_date,
         apr_bps, reset_month, scheduled_payment, payment_day_of_month,
         escrow_portion, lender_name, term_months, auto_apply_pending,
         managed_rule_id, annual_reset_overrides_json,
         linked_housing_upcoming_ids_json, notes
       ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
       ON CONFLICT(household_id, account_id) DO UPDATE SET
         interest_mode = excluded.interest_mode,
         opening_balance = excluded.opening_balance,
         start_date = excluded.start_date,
         apr_bps = excluded.apr_bps,
         reset_month = excluded.reset_month,
         scheduled_payment = excluded.scheduled_payment,
         payment_day_of_month = excluded.payment_day_of_month,
         escrow_portion = excluded.escrow_portion,
         lender_name = excluded.lender_name,
         term_months = excluded.term_months,
         auto_apply_pending = excluded.auto_apply_pending,
         managed_rule_id = excluded.managed_rule_id,
         annual_reset_overrides_json = excluded.annual_reset_overrides_json,
         linked_housing_upcoming_ids_json = excluded.linked_housing_upcoming_ids_json,
         notes = excluded.notes,
         updated_at = datetime('now')`
    ).run(
      householdId,
      accountId,
      normalized.interestMode,
      normalized.openingBalanceCents,
      normalized.startDate,
      normalized.aprBps,
      normalized.resetMonth,
      normalized.scheduledPaymentCents,
      normalized.paymentDayOfMonth,
      normalized.escrowPortionCents,
      normalized.lenderName,
      normalized.termMonths,
      normalized.autoApplyPending ? 1 : 0,
      managedRuleId,
      JSON.stringify(normalized.annualResetOverrides),
      JSON.stringify(normalized.linkedHousingUpcomingIds),
      normalized.notes
    );
  });

  run();
  reconcileLoanPaymentsForHousehold(db, householdId, { loanAccountIds: [accountId] });
  return getLoanProfileDetail(db, householdId, accountId);
}

export function deleteLoanProfile(db, { householdId, accountId }) {
  const run = db.transaction(() => {
    const existing = db
      .prepare('SELECT managed_rule_id FROM loan_profiles WHERE household_id = ? AND account_id = ?')
      .get(householdId, accountId);
    if (existing?.managed_rule_id) {
      detachManagedRuleForLoan(db, {
        householdId,
        accountId,
        managedRuleId: existing.managed_rule_id
      });
    }
    db.prepare('DELETE FROM loan_payment_entries WHERE household_id = ? AND loan_account_id = ?').run(
      householdId,
      accountId
    );
    const res = db
      .prepare('DELETE FROM loan_profiles WHERE household_id = ? AND account_id = ?')
      .run(householdId, accountId);
    return res.changes > 0;
  });
  return run();
}

export function createOrLinkLoanPayment(db, params) {
  return createOrLinkLoanPaymentImpl(db, params, {
    reconcileLoanPaymentsForHousehold,
    getLoanProfileDetail
  });
}

export function updateLoanPaymentEntry(db, params) {
  return updateLoanPaymentEntryImpl(db, params, {
    reconcileLoanPaymentsForHousehold,
    getLoanProfileDetail
  });
}

export function deleteOrUnlinkLoanPaymentEntry(db, params) {
  return deleteOrUnlinkLoanPaymentEntryImpl(db, params, {
    reconcileLoanPaymentsForHousehold,
    getLoanProfileDetail
  });
}
