import assert from 'node:assert/strict';
import test from 'node:test';
import Database from 'better-sqlite3';

import { runMigrations } from '../src/db/migrations.js';
import { validateProxyTargetUrl } from '../src/lib/logoProxy.js';
import { parseFiniteNumber } from '../src/lib/routeParams.js';
import { parseRealEstateAccountFields } from '../src/services/accountRealEstateService.js';
import { mergeAccounts } from '../src/services/accountMerge.js';
import { BENEFIT_PERIOD_KEY_REGEX, normalizeCreditCardProfileBody } from '../src/services/creditCardProfileService.js';
import { importNormalizedCsvTransactions } from '../src/services/csvNormalizedImport.js';
import { syncManagedRuleForLoan } from '../src/services/loanRuleSync.js';
import { overrideMerchantLogo } from '../src/services/merchantLogos.js';
import { buildMonthlyBudgetOverview } from '../src/services/monthlyBudgetOverview.js';
import { executeSplitTransaction, normalizeSplitEntries } from '../src/services/transactionSplit.js';
import { matchTransfers } from '../src/services/transferMatcher.js';

function makeDb() {
  const db = new Database(':memory:');
  db.pragma('foreign_keys = ON');
  runMigrations(db);
  return db;
}

test('parseFiniteNumber rejects null, booleans, arrays, objects, and blank strings', () => {
  assert.equal(parseFiniteNumber(0), 0);
  assert.equal(parseFiniteNumber(12.34), 12.34);
  assert.equal(parseFiniteNumber(' -45.6 '), -45.6);
  assert.equal(parseFiniteNumber(null), null);
  assert.equal(parseFiniteNumber(undefined), null);
  assert.equal(parseFiniteNumber(''), null);
  assert.equal(parseFiniteNumber('   '), null);
  assert.equal(parseFiniteNumber(true), null);
  assert.equal(parseFiniteNumber(false), null);
  assert.equal(parseFiniteNumber([]), null);
  assert.equal(parseFiniteNumber({}), null);
  assert.equal(parseFiniteNumber(NaN), null);
  assert.equal(parseFiniteNumber(Infinity), null);
});

test('BENEFIT_PERIOD_KEY_REGEX accepts 4Y-YYYY-MM-DD and preserves usage on profile normalize', () => {
  assert.equal(BENEFIT_PERIOD_KEY_REGEX.test('4Y-2026-05-01'), true);
  assert.equal(BENEFIT_PERIOD_KEY_REGEX.test('CM-2026-05-01'), true);
  assert.equal(BENEFIT_PERIOD_KEY_REGEX.test('BAD-2026-05-01'), false);

  const normalized = normalizeCreditCardProfileBody({
    account_name: 'Sapphire Reserve',
    card_name: 'Sapphire Reserve',
    benefits: [
      {
        id: 'global-entry',
        name: 'Global Entry',
        value: 120,
        cadence: 'every_4_years',
        anchor: 'cardmember_year',
        usage: [{ period_key: '4Y-2026-05-01', amount: 120, used_on: '2026-05-02' }]
      }
    ]
  });
  const parsed = JSON.parse(normalized.benefits_json);
  assert.equal(parsed[0].usage.length, 1);
  assert.equal(parsed[0].usage[0].period_key, '4Y-2026-05-01');
});

test('overrideMerchantLogo rejects cross-household txn: and inst:acct- keys', () => {
  const db = makeDb();
  try {
    db.prepare(`INSERT INTO households (id, name) VALUES (2, 'Other Household')`).run();
    const otherAcct = Number(
      db.prepare(`INSERT INTO accounts (household_id, name, type, is_manual) VALUES (2, 'Other', 'checking', 1)`).run().lastInsertRowid
    );
    const otherTxn = Number(
      db.prepare(`INSERT INTO transactions (household_id, account_id, date, amount, original_merchant, source) VALUES (2, ?, '2026-05-01', -1000, 'Shop', 'manual')`).run(otherAcct).lastInsertRowid
    );

    const txnRes = overrideMerchantLogo(db, {
      merchantKey: `txn:${otherTxn}`,
      logoUrl: 'https://evil.example/logo.png',
      householdId: 1
    });
    assert.equal(txnRes.updated, false);

    const instRes = overrideMerchantLogo(db, {
      merchantKey: `inst:acct-${otherAcct}`,
      logoUrl: 'https://evil.example/logo.png',
      householdId: 1
    });
    assert.equal(instRes.updated, false);
  } finally {
    db.close();
  }
});

test('transferMatcher respects explicit user transfer opt-out edits', () => {
  const db = makeDb();
  try {
    const a1 = Number(db.prepare(`INSERT INTO accounts (household_id, name, type, is_manual) VALUES (1, 'Checking', 'checking', 1)`).run().lastInsertRowid);
    const a2 = Number(db.prepare(`INSERT INTO accounts (household_id, name, type, is_manual) VALUES (1, 'Savings', 'savings', 1)`).run().lastInsertRowid);
    const transferCat = db.prepare(`SELECT id FROM categories WHERE household_id = 1 AND is_transfer = 1 LIMIT 1`).get();
    assert.ok(transferCat);

    const t1 = Number(
      db.prepare(
        `INSERT INTO transactions (
           household_id, account_id, date, amount, original_merchant, category_id,
           is_transfer, edited_is_transfer, edited_is_transfer_source, source
         ) VALUES (1, ?, '2026-05-10', -50000, 'Xfer', ?, 0, 0, 'user', 'manual')`
      ).run(a1, transferCat.id).lastInsertRowid
    );
    const t2 = Number(
      db.prepare(
        `INSERT INTO transactions (
           household_id, account_id, date, amount, original_merchant, category_id,
           is_transfer, source
         ) VALUES (1, ?, '2026-05-10', 50000, 'Xfer', ?, 0, 'manual')`
      ).run(a2, transferCat.id).lastInsertRowid
    );

    const pairs = matchTransfers(db, 1);
    assert.equal(pairs, 0);
    const row1 = db.prepare(`SELECT edited_is_transfer, edited_is_transfer_source, transfer_pair_id FROM transactions WHERE id = ?`).get(t1);
    const row2 = db.prepare(`SELECT transfer_pair_id FROM transactions WHERE id = ?`).get(t2);
    assert.equal(row1.edited_is_transfer, 0);
    assert.equal(row1.edited_is_transfer_source, 'user');
    assert.equal(row1.transfer_pair_id, null);
    assert.equal(row2.transfer_pair_id, null);
  } finally {
    db.close();
  }
});

test('loanRuleSync keeps max_amount filter when min_amount is 0 or omitted', () => {
  const db = makeDb();
  try {
    const loanId = Number(db.prepare(`INSERT INTO accounts (household_id, name, type, is_manual) VALUES (1, 'Auto Loan', 'loan', 1)`).run().lastInsertRowid);
    const ruleId = syncManagedRuleForLoan(db, {
      householdId: 1,
      account: { id: loanId, name: 'Auto Loan' },
      existingManagedRuleId: null,
      autoMatch: { enabled: true, min_amount_cents: 0, max_amount_cents: 250000 }
    });
    assert.ok(ruleId);
    const rule = db.prepare(`SELECT conditions FROM rules WHERE id = ?`).get(ruleId);
    const conditions = JSON.parse(rule.conditions);
    assert.equal(conditions.length, 1);
    assert.equal(conditions[0].field, 'amount');
    assert.equal(conditions[0].operator, 'between');
    assert.deepEqual(conditions[0].value, [0, 2500]);

    const ruleId2 = syncManagedRuleForLoan(db, {
      householdId: 1,
      account: { id: loanId, name: 'Auto Loan' },
      existingManagedRuleId: ruleId,
      autoMatch: { enabled: true, min_amount_cents: null, max_amount_cents: 120000 }
    });
    const rule2 = db.prepare(`SELECT conditions FROM rules WHERE id = ?`).get(ruleId2);
    assert.deepEqual(JSON.parse(rule2.conditions)[0].value, [0, 1200]);
  } finally {
    db.close();
  }
});

test('mergeAccounts rejects self-merge and rewrites managed loan rule target', () => {
  const db = makeDb();
  try {
    const sourceId = Number(db.prepare(`INSERT INTO accounts (household_id, name, type, current_balance, is_manual) VALUES (1, 'Loan Old', 'loan', -1000000, 1)`).run().lastInsertRowid);
    const targetId = Number(db.prepare(`INSERT INTO accounts (household_id, name, type, current_balance, is_manual) VALUES (1, 'Loan New', 'loan', -1000000, 1)`).run().lastInsertRowid);

    assert.throws(() => mergeAccounts(db, { householdId: 1, sourceId: targetId, targetId }), /itself/i);

    const ruleId = syncManagedRuleForLoan(db, {
      householdId: 1,
      account: { id: sourceId, name: 'Loan Old' },
      existingManagedRuleId: null,
      autoMatch: { enabled: true, merchant_contains: 'AUTO PAY' }
    });
    db.prepare(
      `INSERT INTO loan_profiles (household_id, account_id, apr_bps, opening_balance, start_date, managed_rule_id)
       VALUES (1, ?, 500, 1000000, '2025-01-01', ?)`
    ).run(sourceId, ruleId);

    mergeAccounts(db, { householdId: 1, sourceId, targetId });
    const rule = db.prepare(`SELECT actions FROM rules WHERE id = ?`).get(ruleId);
    const actions = JSON.parse(rule.actions);
    assert.equal(actions[0].type, 'link_loan_payment');
    assert.equal(actions[0].value, targetId);
  } finally {
    db.close();
  }
});

test('parseRealEstateAccountFields rejects multi-level linked_property_account_id chains', () => {
  const db = makeDb();
  try {
    const propId = Number(db.prepare(`INSERT INTO accounts (household_id, name, type, is_property, is_manual) VALUES (1, 'Home', 'other', 1, 1)`).run().lastInsertRowid);
    const mortgageId = Number(db.prepare(`INSERT INTO accounts (household_id, name, type, is_manual) VALUES (1, 'Mortgage', 'mortgage', 1)`).run().lastInsertRowid);
    db.prepare(`INSERT INTO accounts (household_id, name, type, linked_property_account_id, is_manual) VALUES (1, 'HELOC', 'loan', ?, 1)`).run(mortgageId);

    assert.throws(
      () =>
        parseRealEstateAccountFields(db, {
          householdId: 1,
          accountId: mortgageId,
          effectiveType: 'mortgage',
          body: { linked_property_account_id: propId }
        }),
      /already has linked loans/i
    );
  } finally {
    db.close();
  }
});

test('csvNormalizedImport matches existing account by (institution, last4) with different display name', () => {
  const db = makeDb();
  try {
    const existingId = Number(
      db.prepare(
        `INSERT INTO accounts (household_id, name, type, institution, account_number_last4, is_manual)
         VALUES (1, 'Chase Sapphire', 'credit', 'Chase', '1234', 1)`
      ).run().lastInsertRowid
    );

    const res = importNormalizedCsvTransactions(db, 1, {
      source: 'csv',
      fileName: 'test.csv',
      accounts: [{ key: 'k1', name: 'Chase Card', institution: 'Chase', last4: '1234', type: 'credit' }],
      transactions: [{ accountKey: 'k1', date: '2026-05-01', amount: -25.5, merchant: 'Cafe', category: 'Dining' }]
    });
    assert.equal(res.accountsCreated, 0);
    assert.equal(res.inserted, 1);
    const txn = db.prepare(`SELECT account_id FROM transactions LIMIT 1`).get();
    assert.equal(txn.account_id, existingId);
  } finally {
    db.close();
  }
});

test('buildMonthlyBudgetOverview sorts zero-budgeted categories deterministically by spend desc', () => {
  const db = makeDb();
  try {
    const acctId = Number(db.prepare(`INSERT INTO accounts (household_id, name, type, is_manual) VALUES (1, 'Checking', 'checking', 1)`).run().lastInsertRowid);
    const c1 = Number(db.prepare(`INSERT INTO categories (household_id, name, is_income, is_transfer) VALUES (1, 'ZeroLow', 0, 0)`).run().lastInsertRowid);
    const c2 = Number(db.prepare(`INSERT INTO categories (household_id, name, is_income, is_transfer) VALUES (1, 'ZeroHigh', 0, 0)`).run().lastInsertRowid);
    db.prepare(`INSERT INTO budgets (household_id, category_id, amount) VALUES (1, ?, 0)`).run(c1);
    db.prepare(`INSERT INTO budgets (household_id, category_id, amount) VALUES (1, ?, 0)`).run(c2);
    db.prepare(`INSERT INTO transactions (household_id, account_id, date, amount, original_merchant, category_id, source) VALUES (1, ?, '2026-05-01', -1000, 'A', ?, 'manual')`).run(acctId, c1);
    db.prepare(`INSERT INTO transactions (household_id, account_id, date, amount, original_merchant, category_id, source) VALUES (1, ?, '2026-05-01', -5000, 'B', ?, 'manual')`).run(acctId, c2);

    const overview = buildMonthlyBudgetOverview(db, { householdId: 1, month: '2026-05' });
    assert.equal(overview.budgeted[0].category.name, 'ZeroHigh');
    assert.equal(overview.budgeted[1].category.name, 'ZeroLow');
  } finally {
    db.close();
  }
});

test('normalizeSplitEntries rejects sub-cent amounts and fewer than 2 splits', () => {
  assert.throws(
    () => normalizeSplitEntries([{ amount: -10, category_id: null }]),
    (err) => err.status === 400 && /at least 2/i.test(err.message)
  );
  assert.throws(
    () =>
      normalizeSplitEntries([
        { amount: -0.001, category_id: null },
        { amount: -10, category_id: null }
      ]),
    (err) => err.status === 400 && /non-zero/i.test(err.message)
  );
  const valid = normalizeSplitEntries([
    { amount: -40, category_id: null, notes: 'Dinner' },
    { amount: -60, category_id: null }
  ]);
  assert.equal(valid.length, 2);
  assert.equal(valid[0].amountCents, -4000);
  assert.equal(valid[1].amountCents, -6000);
});

test('executeSplitTransaction checks sum, updates atomically, and avoids double-prefixing description', () => {
  const db = makeDb();
  try {
    const acctId = Number(
      db.prepare(`INSERT INTO accounts (household_id, name, type, is_manual) VALUES (1, 'Checking', 'checking', 1)`).run().lastInsertRowid
    );
    const c1 = Number(
      db.prepare(`INSERT INTO categories (household_id, name, is_income, is_transfer) VALUES (1, 'SplitTestA', 0, 0)`).run().lastInsertRowid
    );
    const c2 = Number(
      db.prepare(`INSERT INTO categories (household_id, name, is_income, is_transfer) VALUES (1, 'SplitTestB', 0, 0)`).run().lastInsertRowid
    );
    const parentId = Number(
      db.prepare(
        `INSERT INTO transactions (household_id, account_id, date, amount, original_merchant, notes, source)
         VALUES (1, ?, '2026-05-12', -10000, 'Target', 'Household run', 'manual')`
      ).run(acctId).lastInsertRowid
    );

    assert.throws(
      () =>
        executeSplitTransaction(db, {
          householdId: 1,
          id: parentId,
          splits: [
            { amountCents: -4000, categoryId: c1, notes: null },
            { amountCents: -5000, categoryId: c2, notes: null }
          ]
        }),
      (err) => err.status === 400 && /sum/i.test(err.message)
    );

    const childIds = executeSplitTransaction(db, {
      householdId: 1,
      id: parentId,
      splits: [
        { amountCents: -4000, categoryId: c1, notes: 'Household run' },
        { amountCents: -3000, categoryId: c2, notes: 'Plain note' },
        { amountCents: -3000, categoryId: c2, notes: `Split from #${parentId}: Already prefixed` }
      ]
    });
    assert.equal(childIds.length, 2);

    const updatedParent = db.prepare(`SELECT amount, edited_category_id FROM transactions WHERE id = ?`).get(parentId);
    assert.equal(updatedParent.amount, -4000);
    assert.equal(updatedParent.edited_category_id, c1);

    const child1 = db.prepare(`SELECT amount, category_id, original_description, notes FROM transactions WHERE id = ?`).get(childIds[0]);
    assert.equal(child1.amount, -3000);
    assert.equal(child1.category_id, c2);
    assert.equal(child1.original_description, `Split from #${parentId}: Plain note`);
    assert.equal(child1.notes, 'Plain note');

    const child2 = db.prepare(`SELECT original_description, notes FROM transactions WHERE id = ?`).get(childIds[1]);
    assert.equal(child2.original_description, `Split from #${parentId}: Already prefixed`);
    assert.equal(child2.notes, `Split from #${parentId}: Already prefixed`);
  } finally {
    db.close();
  }
});

test('validateProxyTargetUrl blocks loopback/private targets and allows public HTTPS endpoints', async () => {
  const loopback = await validateProxyTargetUrl('https://127.0.0.1/push');
  assert.equal(loopback.valid, false);
  const privateDns = await validateProxyTargetUrl('https://internal.example/setup', async () => [
    { address: '10.0.0.42', family: 4 }
  ]);
  assert.equal(privateDns.valid, false);
  const allowed = await validateProxyTargetUrl('https://fcm.googleapis.com/fcm/send/abc', async () => [
    { address: '142.250.190.10', family: 4 }
  ]);
  assert.equal(allowed.valid, true);
});
