// =============================================================================
// loanRuleSync.js — Managed rule creation, validation, and detachment for loans
// =============================================================================

import { centsToDollars } from '../lib/money.js';
import { VALID_PAYMENT_KINDS } from './loanEngine.js';
import { parseNonNegativeCents, safeJsonParse } from './loanProfileSerialization.js';

export function resolveHouseholdManagedRule(db, householdId, candidateRuleId) {
  if (candidateRuleId === undefined || candidateRuleId === null || candidateRuleId === '') {
    return null;
  }
  const parsedId = Number(candidateRuleId);
  if (!Number.isInteger(parsedId) || parsedId <= 0) return null;
  return (
    db
      .prepare('SELECT id, name, conditions, actions, priority, enabled FROM rules WHERE id = ? AND household_id = ?')
      .get(parsedId, householdId) || null
  );
}

export function detachManagedRuleForLoan(db, { householdId, accountId, managedRuleId }) {
  const existingRule = resolveHouseholdManagedRule(db, householdId, managedRuleId);
  if (!existingRule) return null;

  const existingActions = safeJsonParse(existingRule.actions, []);
  const otherActions = existingActions.filter(
    (a) => !(a && a.type === 'link_loan_payment' && Number(a.value) === accountId)
  );
  if (otherActions.length === 0) {
    db.prepare(`UPDATE rules SET enabled = 0, updated_at = datetime('now') WHERE id = ? AND household_id = ?`).run(
      existingRule.id,
      householdId
    );
  } else {
    db.prepare(`UPDATE rules SET actions = ?, updated_at = datetime('now') WHERE id = ? AND household_id = ?`).run(
      JSON.stringify(otherActions),
      existingRule.id,
      householdId
    );
  }
  return existingRule.id;
}

export function syncManagedRuleForLoan(db, { householdId, account, existingManagedRuleId, autoMatch }) {
  const existingRule = resolveHouseholdManagedRule(db, householdId, existingManagedRuleId);
  if (!autoMatch || typeof autoMatch !== 'object') {
    return existingRule ? existingRule.id : null;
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

  if (!enabled) {
    return existingRule
      ? detachManagedRuleForLoan(db, { householdId, accountId: account.id, managedRuleId: existingRule.id })
      : null;
  }

  const conditions = [];
  if (Number.isInteger(fundingAccountId) && fundingAccountId > 0 && fundingAccountId !== account.id) {
    conditions.push({ field: 'account_id', operator: 'is', value: fundingAccountId });
  }
  if (merchantContains) {
    conditions.push({ field: 'merchant', operator: 'contains', value: merchantContains });
  }
  if (minCents !== null && maxCents !== null && minCents >= 0 && maxCents > minCents) {
    conditions.push({
      field: 'amount',
      operator: 'between',
      value: [centsToDollars(minCents), centsToDollars(maxCents)]
    });
  } else if (minCents !== null && minCents > 0) {
    conditions.push({ field: 'amount', operator: 'equals', value: centsToDollars(minCents) });
  } else if (maxCents !== null && maxCents > 0) {
    conditions.push({
      field: 'amount',
      operator: 'between',
      value: [0, centsToDollars(maxCents)]
    });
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
 * Migrates a source account's loan_profile and loan_payment_entries onto targetId
 * during an account merge, avoiding duplicate source_transaction_id collisions and
 * self-linked entries.
 */
export function mergeLoanProfilesForAccountMerge(db, { householdId, sourceId, targetId, targetAccount }) {
  const sourceProfile = db
    .prepare('SELECT id, managed_rule_id FROM loan_profiles WHERE household_id = ? AND account_id = ?')
    .get(householdId, sourceId);
  const targetProfile = db
    .prepare('SELECT id, managed_rule_id FROM loan_profiles WHERE household_id = ? AND account_id = ?')
    .get(householdId, targetId);

  const targetEligible =
    targetAccount && ['loan', 'mortgage'].includes(targetAccount.type) && !targetAccount.is_property;

  let loanProfileMoved = 0;
  let loanEntriesMoved = 0;

  if (targetEligible && sourceProfile && !targetProfile) {
    db.prepare(
      `UPDATE loan_profiles
          SET account_id = ?, updated_at = datetime('now')
        WHERE id = ? AND household_id = ?`
    ).run(targetId, sourceProfile.id, householdId);
    if (sourceProfile.managed_rule_id) {
      const rule = resolveHouseholdManagedRule(db, householdId, sourceProfile.managed_rule_id);
      if (rule) {
        const actions = safeJsonParse(rule.actions, []);
        let changed = false;
        const rewritten = actions.map((action) => {
          if (action && action.type === 'link_loan_payment' && Number(action.value) === sourceId) {
            changed = true;
            return { ...action, value: targetId };
          }
          return action;
        });
        if (changed) {
          db.prepare(
            `UPDATE rules SET actions = ?, updated_at = datetime('now') WHERE id = ? AND household_id = ?`
          ).run(JSON.stringify(rewritten), rule.id, householdId);
        }
      }
    }
    loanProfileMoved = 1;
  } else if (sourceProfile?.managed_rule_id) {
    detachManagedRuleForLoan(db, {
      householdId,
      accountId: sourceId,
      managedRuleId: sourceProfile.managed_rule_id
    });
  }

  if (targetEligible && (sourceProfile || targetProfile)) {
    const sourceEntries = db
      .prepare('SELECT * FROM loan_payment_entries WHERE household_id = ? AND loan_account_id = ?')
      .all(householdId, sourceId);
    for (const entry of sourceEntries) {
      if (entry.source_transaction_id != null) {
        const txn = db
          .prepare('SELECT account_id FROM transactions WHERE id = ? AND household_id = ?')
          .get(entry.source_transaction_id, householdId);
        if (!txn || txn.account_id === targetId) continue;
        const dup = db
          .prepare(
            `SELECT id FROM loan_payment_entries
              WHERE household_id = ? AND loan_account_id = ? AND source_transaction_id = ?`
          )
          .get(householdId, targetId, entry.source_transaction_id);
        if (dup) continue;
      }
      db.prepare(
        `UPDATE loan_payment_entries
            SET loan_account_id = ?, updated_at = datetime('now')
          WHERE id = ? AND household_id = ?`
      ).run(targetId, entry.id, householdId);
      loanEntriesMoved += 1;
    }
  }

  return { loanProfileMoved, loanEntriesMoved };
}

