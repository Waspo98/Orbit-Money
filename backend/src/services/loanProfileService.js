// =============================================================================
// loanProfileService.js — SQLite persistence, managed-rule sync & ledger replay
// =============================================================================

import { formatLocalDate, isValidDateOnly } from '../lib/localDate.js';
import { centsToDollars, dollarsToCents } from '../lib/money.js';
import { upsertAutoAccountBalance } from './accountBalanceRecordService.js';
import {
  VALID_INTEREST_MODES,
  VALID_PAYMENT_KINDS,
  replayLoanLedger
} from './loanEngine.js';
import { evalConditions, loadRules } from './ruleMatcher.js';

function safeJsonParse(raw, fallback) {
  if (!raw || typeof raw !== 'string') return fallback;
  try {
    return JSON.parse(raw);
  } catch {
    return fallback;
  }
}

function parseNonNegativeCents(centsVal, dollarsVal, fallback = 0) {
  if (centsVal !== undefined && centsVal !== null && centsVal !== '') {
    const n = Number(centsVal);
    if (!Number.isFinite(n) || n < 0) return null;
    return Math.round(n);
  }
  if (dollarsVal !== undefined && dollarsVal !== null && dollarsVal !== '') {
    const n = Number(dollarsVal);
    if (!Number.isFinite(n) || n < 0) return null;
    return Math.abs(dollarsToCents(n));
  }
  return fallback;
}

function normalizeAnnualResetOverrides(raw) {
  if (!raw || typeof raw !== 'object' || Array.isArray(raw)) return {};
  const cleaned = {};
  for (const [yearKey, value] of Object.entries(raw)) {
    const yearNum = Number(yearKey);
    if (!Number.isInteger(yearNum) || yearNum < 1900 || yearNum > 2200) continue;
    if (!value || typeof value !== 'object') continue;
    const entry = {};
    if (value.resetBalanceCents !== undefined || value.reset_balance_cents !== undefined) {
      const bal = Number(value.resetBalanceCents ?? value.reset_balance_cents);
      if (Number.isFinite(bal) && bal >= 0) entry.resetBalanceCents = Math.round(bal);
    }
    if (value.aprBps !== undefined || value.apr_bps !== undefined) {
      const apr = Number(value.aprBps ?? value.apr_bps);
      if (Number.isFinite(apr) && apr >= 0 && apr <= 100000) entry.aprBps = Math.round(apr);
    }
    if (value.monthlyInterestCents !== undefined || value.monthly_interest_cents !== undefined) {
      const mi = Number(value.monthlyInterestCents ?? value.monthly_interest_cents);
      if (Number.isFinite(mi) && mi >= 0) entry.monthlyInterestCents = Math.round(mi);
    }
    if (typeof value.notes === 'string' && value.notes.trim()) {
      entry.notes = value.notes.trim();
    }
    if (Object.keys(entry).length > 0) {
      cleaned[String(yearNum)] = entry;
    }
  }
  return cleaned;
}

function normalizeUpcomingIds(raw) {
  if (!Array.isArray(raw)) return [];
  return Array.from(
    new Set(
      raw
        .map((id) => Number(id))
        .filter((id) => Number.isInteger(id) && id > 0)
    )
  );
}

function rowToEngineProfile(row) {
  return {
    id: row.id,
    householdId: row.household_id,
    accountId: row.account_id,
    interestMode: row.interest_mode || 'standard_monthly',
    openingBalanceCents: Math.max(0, Number(row.opening_balance) || 0),
    startDate: row.start_date,
    aprBps: Math.max(0, Number(row.apr_bps) || 0),
    resetMonth: Math.min(12, Math.max(1, Number(row.reset_month) || 1)),
    scheduledPaymentCents: Math.max(0, Number(row.scheduled_payment) || 0),
    paymentDayOfMonth: row.payment_day_of_month ?? null,
    escrowPortionCents: Math.max(0, Number(row.escrow_portion) || 0),
    lenderName: row.lender_name || null,
    termMonths: row.term_months ?? null,
    autoApplyPending: Boolean(row.auto_apply_pending),
    managedRuleId: row.managed_rule_id ?? null,
    annualResetOverrides: normalizeAnnualResetOverrides(
      safeJsonParse(row.annual_reset_overrides_json, {})
    ),
    linkedHousingUpcomingIds: normalizeUpcomingIds(
      safeJsonParse(row.linked_housing_upcoming_ids_json, [])
    ),
    notes: row.notes || null,
    createdAt: row.created_at || '',
    updatedAt: row.updated_at || ''
  };
}

function rowToEngineEntry(row) {
  return {
    id: row.id,
    householdId: row.household_id,
    loanAccountId: row.loan_account_id,
    sourceTransactionId: row.source_transaction_id ?? null,
    status: row.status || 'applied',
    paymentKind: row.payment_kind || 'regular',
    matchSource: row.match_source || 'user',
    paymentDate: row.payment_date,
    totalPaidCents: Math.max(0, Number(row.total_paid) || 0),
    principalCents: Math.max(0, Number(row.principal_cents) || 0),
    interestCents: Math.max(0, Number(row.interest_cents) || 0),
    escrowCents: Math.max(0, Number(row.escrow_cents) || 0),
    balanceAfterCents: Math.max(0, Number(row.balance_after_cents) || 0),
    isUserOverride: Boolean(row.is_user_override),
    notes: row.notes || null,
    createdAt: row.created_at || '',
    updatedAt: row.updated_at || ''
  };
}

export function serializeLoanPaymentEntry(entry) {
  return {
    id: entry.id,
    loan_account_id: entry.loanAccountId,
    source_transaction_id: entry.sourceTransactionId,
    status: entry.status,
    payment_kind: entry.paymentKind,
    match_source: entry.matchSource,
    payment_date: entry.paymentDate,
    total_paid_cents: entry.totalPaidCents,
    principal_cents: entry.principalCents,
    interest_cents: entry.interestCents,
    escrow_cents: entry.escrowCents,
    balance_after_cents: entry.balanceAfterCents,
    is_user_override: Boolean(entry.isUserOverride),
    notes: entry.notes || null,
    created_at: entry.createdAt || '',
    updated_at: entry.updatedAt || ''
  };
}

export function serializeLoanProfile(row, entries = []) {
  const engineProfile = rowToEngineProfile(row);
  const engineEntries = entries.map((e) => (e.paymentDate ? e : rowToEngineEntry(e)));
  return {
    id: engineProfile.id,
    account_id: engineProfile.accountId,
    interest_mode: engineProfile.interestMode,
    opening_balance_cents: engineProfile.openingBalanceCents,
    start_date: engineProfile.startDate,
    apr_bps: engineProfile.aprBps,
    reset_month: engineProfile.resetMonth,
    scheduled_payment_cents: engineProfile.scheduledPaymentCents,
    payment_day_of_month: engineProfile.paymentDayOfMonth,
    escrow_portion_cents: engineProfile.escrowPortionCents,
    lender_name: engineProfile.lenderName,
    term_months: engineProfile.termMonths,
    auto_apply_pending: engineProfile.autoApplyPending,
    managed_rule_id: engineProfile.managedRuleId,
    annual_reset_overrides: engineProfile.annualResetOverrides,
    linked_housing_upcoming_ids: engineProfile.linkedHousingUpcomingIds,
    notes: engineProfile.notes,
    entries: engineEntries.map(serializeLoanPaymentEntry),
    created_at: engineProfile.createdAt,
    updated_at: engineProfile.updatedAt
  };
}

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

export function normalizeLoanProfileBody(body = {}, existingAccount = null) {
  const interestMode = String(body.interest_mode ?? body.interestMode ?? 'standard_monthly').trim();
  if (!VALID_INTEREST_MODES.includes(interestMode)) {
    throw Object.assign(
      new Error(`interest_mode must be one of: ${VALID_INTEREST_MODES.join(', ')}`),
      { status: 400 }
    );
  }

  const fallbackOpening = existingAccount ? Math.abs(Number(existingAccount.current_balance) || 0) : 0;
  const openingBalanceCents = parseNonNegativeCents(
    body.opening_balance_cents ?? body.openingBalanceCents,
    body.opening_balance ?? body.openingBalance,
    fallbackOpening
  );
  if (openingBalanceCents === null) {
    throw Object.assign(new Error('opening_balance_cents must be a non-negative integer.'), { status: 400 });
  }

  const startDate = String(body.start_date ?? body.startDate ?? formatLocalDate()).trim();
  if (!isValidDateOnly(startDate)) {
    throw Object.assign(new Error('start_date must be a valid YYYY-MM-DD date.'), { status: 400 });
  }

  const aprBpsRaw = body.apr_bps ?? body.aprBps ?? 0;
  const aprBps = Number(aprBpsRaw);
  if (!Number.isFinite(aprBps) || aprBps < 0 || aprBps > 100000) {
    throw Object.assign(new Error('apr_bps must be between 0 and 100000.'), { status: 400 });
  }

  const resetMonthRaw = body.reset_month ?? body.resetMonth ?? 1;
  const resetMonth = Number(resetMonthRaw);
  if (!Number.isInteger(resetMonth) || resetMonth < 1 || resetMonth > 12) {
    throw Object.assign(new Error('reset_month must be an integer between 1 and 12.'), { status: 400 });
  }

  const scheduledPaymentCents = parseNonNegativeCents(
    body.scheduled_payment_cents ?? body.scheduledPaymentCents,
    body.scheduled_payment ?? body.scheduledPayment,
    0
  );
  if (scheduledPaymentCents === null) {
    throw Object.assign(new Error('scheduled_payment_cents must be a non-negative integer.'), { status: 400 });
  }

  const escrowPortionCents = parseNonNegativeCents(
    body.escrow_portion_cents ?? body.escrowPortionCents,
    body.escrow_portion ?? body.escrowPortion,
    0
  );
  if (escrowPortionCents === null) {
    throw Object.assign(new Error('escrow_portion_cents must be a non-negative integer.'), { status: 400 });
  }

  const rawPaymentDay = body.payment_day_of_month ?? body.paymentDayOfMonth;
  let paymentDayOfMonth = null;
  if (rawPaymentDay !== undefined && rawPaymentDay !== null && rawPaymentDay !== '') {
    const parsedDay = Number(rawPaymentDay);
    if (!Number.isInteger(parsedDay) || parsedDay < 1 || parsedDay > 31) {
      throw Object.assign(new Error('payment_day_of_month must be between 1 and 31.'), { status: 400 });
    }
    paymentDayOfMonth = parsedDay;
  }

  const rawTerm = body.term_months ?? body.termMonths;
  let termMonths = null;
  if (rawTerm !== undefined && rawTerm !== null && rawTerm !== '') {
    const parsedTerm = Number(rawTerm);
    if (!Number.isInteger(parsedTerm) || parsedTerm <= 0 || parsedTerm > 1200) {
      throw Object.assign(new Error('term_months must be a positive integer.'), { status: 400 });
    }
    termMonths = parsedTerm;
  }

  const lenderName = typeof (body.lender_name ?? body.lenderName) === 'string'
    ? (body.lender_name ?? body.lenderName).trim() || null
    : null;
  const notes = typeof body.notes === 'string' ? body.notes.trim() || null : null;
  const autoApplyPending = Boolean(body.auto_apply_pending ?? body.autoApplyPending);
  const annualResetOverrides = normalizeAnnualResetOverrides(
    body.annual_reset_overrides ?? body.annualResetOverrides ?? {}
  );
  const linkedHousingUpcomingIds = normalizeUpcomingIds(
    body.linked_housing_upcoming_ids ?? body.linkedHousingUpcomingIds ?? []
  );

  return {
    interestMode,
    openingBalanceCents,
    startDate,
    aprBps: Math.round(aprBps),
    resetMonth,
    scheduledPaymentCents,
    paymentDayOfMonth,
    escrowPortionCents,
    lenderName,
    termMonths,
    autoApplyPending,
    annualResetOverrides,
    linkedHousingUpcomingIds,
    notes
  };
}

function syncManagedRuleForLoan(db, { householdId, account, existingManagedRuleId, autoMatch }) {
  if (!autoMatch || typeof autoMatch !== 'object') {
    return existingManagedRuleId ?? null;
  }

  const enabled = Boolean(autoMatch.enabled);
  const fundingAccountId = Number(autoMatch.funding_account_id ?? autoMatch.fundingAccountId);
  const merchantContains = String(autoMatch.merchant_contains ?? autoMatch.merchantContains ?? '').trim();
  const minCents = parseNonNegativeCents(
    autoMatch.min_amount_cents ?? autoMatch.minAmountCents,
    autoMatch.min_amount,
    null
  );
  const maxCents = parseNonNegativeCents(
    autoMatch.max_amount_cents ?? autoMatch.maxAmountCents,
    autoMatch.max_amount,
    null
  );
  const paymentKind = VALID_PAYMENT_KINDS.includes(autoMatch.payment_kind ?? autoMatch.paymentKind)
    ? (autoMatch.payment_kind ?? autoMatch.paymentKind)
    : 'regular';

  const existingRule = existingManagedRuleId
    ? db
        .prepare('SELECT id, name, conditions, actions, priority, enabled FROM rules WHERE id = ? AND household_id = ?')
        .get(existingManagedRuleId, householdId)
    : null;

  if (!enabled) {
    if (existingRule) {
      const existingActions = safeJsonParse(existingRule.actions, []);
      const otherActions = existingActions.filter(
        (a) => !(a && a.type === 'link_loan_payment' && Number(a.value) === account.id)
      );
      if (otherActions.length === 0) {
        db.prepare(`UPDATE rules SET enabled = 0, updated_at = datetime('now') WHERE id = ? AND household_id = ?`).run(
          existingRule.id,
          householdId
        );
      } else {
        db.prepare(
          `UPDATE rules SET actions = ?, updated_at = datetime('now') WHERE id = ? AND household_id = ?`
        ).run(JSON.stringify(otherActions), existingRule.id, householdId);
      }
    }
    return existingRule ? existingRule.id : null;
  }

  const conditions = [];
  if (Number.isInteger(fundingAccountId) && fundingAccountId > 0 && fundingAccountId !== account.id) {
    conditions.push({ field: 'account_id', operator: 'is', value: fundingAccountId });
  }
  if (merchantContains) {
    conditions.push({ field: 'merchant', operator: 'contains', value: merchantContains });
  }
  if (minCents !== null && maxCents !== null && minCents > 0 && maxCents >= minCents) {
    conditions.push({
      field: 'amount',
      operator: 'between',
      value: [centsToDollars(minCents), centsToDollars(maxCents)]
    });
  } else if (minCents !== null && minCents > 0) {
    conditions.push({ field: 'amount', operator: 'equals', value: centsToDollars(minCents) });
  }

  if (conditions.length === 0) {
    return existingRule ? existingRule.id : null;
  }

  const linkAction = {
    type: 'link_loan_payment',
    value: account.id,
    payment_kind: paymentKind
  };

  if (existingRule) {
    const existingActions = safeJsonParse(existingRule.actions, []);
    const otherActions = existingActions.filter(
      (a) => !(a && a.type === 'link_loan_payment' && Number(a.value) === account.id)
    );
    const mergedActions = [...otherActions, linkAction];
    db.prepare(
      `UPDATE rules
          SET conditions = ?, actions = ?, enabled = 1, updated_at = datetime('now')
        WHERE id = ? AND household_id = ?`
    ).run(JSON.stringify(conditions), JSON.stringify(mergedActions), existingRule.id, householdId);
    return existingRule.id;
  }

  const ruleName = `Loan Payment: ${account.name}`;
  const inserted = db
    .prepare(
      `INSERT INTO rules (household_id, name, conditions, actions, priority, enabled)
       VALUES (?, ?, ?, ?, 10, 1)`
    )
    .run(householdId, ruleName, JSON.stringify(conditions), JSON.stringify([linkAction]));
  return Number(inserted.lastInsertRowid);
}

/**
 * Evaluates all enabled `link_loan_payment` rules against household transactions,
 * updates rule-sourced `loan_payment_entries` (respecting user overrides and
 * sticky `unlinked` tombstones), replays every affected loan ledger, and
 * persists updated `accounts.current_balance` + `account_balance_records`.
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

      // Find transactions matched by enabled link_loan_payment rules targeting this loan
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
        if (txn.is_pending && !engineProfile.autoApplyPending) continue;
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

      // 2. Keep user-linked transactions synced with date/amount edits; prune stale rule-only links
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

        // Ensure opening baseline checkpoint exists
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
        // Upsert checkpoint for each applied payment date (last balance on each date wins)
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
  if (!['loan', 'mortgage'].includes(account.type)) {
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

export function createOrLinkLoanPayment(db, { householdId, loanAccountId, body = {} }) {
  const profile = db
    .prepare('SELECT id FROM loan_profiles WHERE household_id = ? AND account_id = ?')
    .get(householdId, loanAccountId);
  if (!profile) {
    throw Object.assign(new Error('Loan profile not found for this account.'), { status: 404 });
  }

  const rawTxnId = body.source_transaction_id ?? body.sourceTransactionId ?? null;
  let sourceTransactionId = null;
  let linkedTxn = null;
  if (rawTxnId !== null && rawTxnId !== undefined && rawTxnId !== '') {
    const parsedId = Number(rawTxnId);
    if (!Number.isInteger(parsedId) || parsedId <= 0) {
      throw Object.assign(new Error('Invalid source_transaction_id.'), { status: 400 });
    }
    linkedTxn = db
      .prepare('SELECT id, account_id, date, amount FROM transactions WHERE id = ? AND household_id = ?')
      .get(parsedId, householdId);
    if (!linkedTxn) {
      throw Object.assign(new Error('Source transaction not found.'), { status: 404 });
    }
    if (linkedTxn.account_id === loanAccountId) {
      throw Object.assign(new Error('Cannot link a transaction from the loan account itself.'), { status: 400 });
    }
    sourceTransactionId = linkedTxn.id;
  }

  const paymentKind = String(body.payment_kind ?? body.paymentKind ?? 'regular').trim();
  if (!VALID_PAYMENT_KINDS.includes(paymentKind)) {
    throw Object.assign(new Error('payment_kind must be regular or extra_principal.'), { status: 400 });
  }

  const paymentDate = String(
    body.payment_date ?? body.paymentDate ?? linkedTxn?.date ?? formatLocalDate()
  ).trim();
  if (!isValidDateOnly(paymentDate)) {
    throw Object.assign(new Error('payment_date must be a valid YYYY-MM-DD date.'), { status: 400 });
  }

  const totalPaidCents = parseNonNegativeCents(
    body.total_paid_cents ?? body.totalPaidCents,
    body.total_paid ?? body.amount,
    linkedTxn ? Math.abs(linkedTxn.amount) : null
  );
  if (totalPaidCents === null || totalPaidCents <= 0) {
    throw Object.assign(new Error('total_paid_cents must be greater than zero.'), { status: 400 });
  }

  const isUserOverride = Boolean(body.is_user_override ?? body.isUserOverride);
  const principalCents = isUserOverride
    ? parseNonNegativeCents(body.principal_cents ?? body.principalCents, null, 0)
    : 0;
  const interestCents = isUserOverride
    ? parseNonNegativeCents(body.interest_cents ?? body.interestCents, null, 0)
    : 0;
  const escrowCents = isUserOverride
    ? parseNonNegativeCents(body.escrow_cents ?? body.escrowCents, null, 0)
    : 0;
  if (principalCents === null || interestCents === null || escrowCents === null) {
    throw Object.assign(new Error('Split amounts must be non-negative integers.'), { status: 400 });
  }

  const notes = typeof body.notes === 'string' ? body.notes.trim() || null : null;

  let entryId;
  const run = db.transaction(() => {
    if (sourceTransactionId !== null) {
      const existing = db
        .prepare(
          `SELECT id FROM loan_payment_entries
            WHERE household_id = ? AND loan_account_id = ? AND source_transaction_id = ?`
        )
        .get(householdId, loanAccountId, sourceTransactionId);
      if (existing) {
        db.prepare(
          `UPDATE loan_payment_entries
              SET status = 'applied',
                  payment_kind = ?,
                  match_source = 'user',
                  payment_date = ?,
                  total_paid = ?,
                  principal_cents = ?,
                  interest_cents = ?,
                  escrow_cents = ?,
                  is_user_override = ?,
                  notes = ?,
                  updated_at = datetime('now')
            WHERE id = ? AND household_id = ?`
        ).run(
          paymentKind,
          paymentDate,
          totalPaidCents,
          principalCents,
          interestCents,
          escrowCents,
          isUserOverride ? 1 : 0,
          notes,
          existing.id,
          householdId
        );
        entryId = existing.id;
        return;
      }
    }

    const res = db
      .prepare(
        `INSERT INTO loan_payment_entries (
           household_id, loan_account_id, source_transaction_id, status,
           payment_kind, match_source, payment_date, total_paid,
           principal_cents, interest_cents, escrow_cents, is_user_override, notes
         ) VALUES (?, ?, ?, 'applied', ?, 'user', ?, ?, ?, ?, ?, ?, ?)`
      )
      .run(
        householdId,
        loanAccountId,
        sourceTransactionId,
        paymentKind,
        paymentDate,
        totalPaidCents,
        principalCents,
        interestCents,
        escrowCents,
        isUserOverride ? 1 : 0,
        notes
      );
    entryId = Number(res.lastInsertRowid);
  });

  run();
  reconcileLoanPaymentsForHousehold(db, householdId, { loanAccountIds: [loanAccountId] });
  const detail = getLoanProfileDetail(db, householdId, loanAccountId);
  return {
    profile: detail,
    entry: detail?.entries?.find((e) => e.id === entryId) || null
  };
}

export function updateLoanPaymentEntry(db, { householdId, loanAccountId, entryId, body = {} }) {
  const existing = db
    .prepare(
      `SELECT * FROM loan_payment_entries
        WHERE id = ? AND household_id = ? AND loan_account_id = ?`
    )
    .get(entryId, householdId, loanAccountId);
  if (!existing) {
    throw Object.assign(new Error('Loan payment entry not found.'), { status: 404 });
  }

  const paymentKind = String(body.payment_kind ?? body.paymentKind ?? existing.payment_kind).trim();
  if (!VALID_PAYMENT_KINDS.includes(paymentKind)) {
    throw Object.assign(new Error('payment_kind must be regular or extra_principal.'), { status: 400 });
  }

  const paymentDate = String(body.payment_date ?? body.paymentDate ?? existing.payment_date).trim();
  if (!isValidDateOnly(paymentDate)) {
    throw Object.assign(new Error('payment_date must be a valid YYYY-MM-DD date.'), { status: 400 });
  }

  const totalPaidCents = parseNonNegativeCents(
    body.total_paid_cents ?? body.totalPaidCents,
    body.total_paid,
    existing.total_paid
  );
  if (totalPaidCents === null || totalPaidCents <= 0) {
    throw Object.assign(new Error('total_paid_cents must be greater than zero.'), { status: 400 });
  }

  const isUserOverride =
    body.is_user_override !== undefined || body.isUserOverride !== undefined
      ? Boolean(body.is_user_override ?? body.isUserOverride)
      : Boolean(existing.is_user_override);

  const principalCents = parseNonNegativeCents(
    body.principal_cents ?? body.principalCents,
    null,
    existing.principal_cents
  );
  const interestCents = parseNonNegativeCents(
    body.interest_cents ?? body.interestCents,
    null,
    existing.interest_cents
  );
  const escrowCents = parseNonNegativeCents(
    body.escrow_cents ?? body.escrowCents,
    null,
    existing.escrow_cents
  );
  if (principalCents === null || interestCents === null || escrowCents === null) {
    throw Object.assign(new Error('Split amounts must be non-negative integers.'), { status: 400 });
  }

  const notes = body.notes !== undefined
    ? (typeof body.notes === 'string' ? body.notes.trim() || null : null)
    : existing.notes;

  db.prepare(
    `UPDATE loan_payment_entries
        SET status = 'applied',
            payment_kind = ?,
            payment_date = ?,
            total_paid = ?,
            principal_cents = ?,
            interest_cents = ?,
            escrow_cents = ?,
            is_user_override = ?,
            notes = ?,
            updated_at = datetime('now')
      WHERE id = ? AND household_id = ?`
  ).run(
    paymentKind,
    paymentDate,
    totalPaidCents,
    principalCents,
    interestCents,
    escrowCents,
    isUserOverride ? 1 : 0,
    notes,
    entryId,
    householdId
  );

  reconcileLoanPaymentsForHousehold(db, householdId, { loanAccountIds: [loanAccountId] });
  const detail = getLoanProfileDetail(db, householdId, loanAccountId);
  return {
    profile: detail,
    entry: detail?.entries?.find((e) => e.id === entryId) || null
  };
}

export function deleteOrUnlinkLoanPaymentEntry(db, { householdId, loanAccountId, entryId }) {
  const existing = db
    .prepare(
      `SELECT * FROM loan_payment_entries
        WHERE id = ? AND household_id = ? AND loan_account_id = ?`
    )
    .get(entryId, householdId, loanAccountId);
  if (!existing) {
    throw Object.assign(new Error('Loan payment entry not found.'), { status: 404 });
  }

  // If backed by a transaction, convert to a sticky 'unlinked' tombstone when matched by a rule
  // so rule re-runs never re-link a transaction the user explicitly unlinked.
  if (existing.source_transaction_id != null) {
    const isRuleMatched = String(existing.match_source || '').startsWith('rule:');
    if (isRuleMatched) {
      db.prepare(
        `UPDATE loan_payment_entries
            SET status = 'unlinked',
                match_source = 'user',
                principal_cents = 0,
                interest_cents = 0,
                escrow_cents = 0,
                is_user_override = 0,
                updated_at = datetime('now')
          WHERE id = ? AND household_id = ?`
      ).run(entryId, householdId);
    } else {
      db.prepare('DELETE FROM loan_payment_entries WHERE id = ? AND household_id = ?').run(
        entryId,
        householdId
      );
    }
  } else {
    db.prepare('DELETE FROM loan_payment_entries WHERE id = ? AND household_id = ?').run(
      entryId,
      householdId
    );
  }

  reconcileLoanPaymentsForHousehold(db, householdId, { loanAccountIds: [loanAccountId] });
  return getLoanProfileDetail(db, householdId, loanAccountId);
}
