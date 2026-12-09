import assert from 'node:assert/strict';
import test from 'node:test';
import Database from 'better-sqlite3';

import { runMigrations } from '../src/db/migrations.js';
import {
  attachLoanProfiles,
  createOrLinkLoanPayment,
  deleteLoanProfile,
  deleteOrUnlinkLoanPaymentEntry,
  reconcileLoanPaymentsForHousehold,
  updateLoanPaymentEntry,
  upsertLoanProfile
} from '../src/services/loanProfileService.js';
import { mergeAccounts } from '../src/services/accountMerge.js';
import { restoreOrbitBackup } from '../src/services/orbitBackupRestore.js';
import { convertWorkspaceSnapshotToOrbitBackup } from '../src/services/orbitBackupSnapshotBridge.js';

function makeDb() {
  const db = new Database(':memory:');
  db.pragma('foreign_keys = ON');
  runMigrations(db);
  return db;
}

function insertAccount(db, { name, type, balance = 0, isManual = 1 }) {
  const res = db
    .prepare(
      `INSERT INTO accounts (household_id, name, type, current_balance, is_manual, sort_order)
       VALUES (1, ?, ?, ?, ?, 0)`
    )
    .run(name, type, balance, isManual);
  return Number(res.lastInsertRowid);
}

function insertTxn(db, { accountId, date, merchant, amount, isIgnored = 0 }) {
  const res = db
    .prepare(
      `INSERT INTO transactions (
         household_id, account_id, date, original_merchant, amount, is_ignored, source
       ) VALUES (1, ?, ?, ?, ?, ?, 'manual')`
    )
    .run(accountId, date, merchant, amount, isIgnored);
  return Number(res.lastInsertRowid);
}

test('upsertLoanProfile creates managed auto-match rule, links checking payments, updates balance & history, and honors sticky unlink', () => {
  const db = makeDb();
  const checkingId = insertAccount(db, { name: 'Main Checking', type: 'checking', balance: 1_000_000 });
  const mortgageId = insertAccount(db, { name: 'Parents Mortgage', type: 'mortgage', balance: -25_500_000 });

  const t1 = insertTxn(db, {
    accountId: checkingId,
    date: '2027-01-05',
    merchant: 'Zelle Mom & Dad',
    amount: -140_000
  });
  const t2 = insertTxn(db, {
    accountId: checkingId,
    date: '2027-02-05',
    merchant: 'Zelle Mom & Dad',
    amount: -140_000
  });
  // Ignored transaction should be skipped
  insertTxn(db, {
    accountId: checkingId,
    date: '2027-03-05',
    merchant: 'Zelle Mom & Dad',
    amount: -140_000,
    isIgnored: 1
  });

  const saved = upsertLoanProfile(db, {
    householdId: 1,
    accountId: mortgageId,
    body: {
      interest_mode: 'annual_reset',
      opening_balance_cents: 25_500_000,
      start_date: '2027-01-01',
      apr_bps: 400,
      reset_month: 1,
      scheduled_payment_cents: 140_000,
      auto_apply_pending: false,
      auto_match: {
        enabled: true,
        funding_account_id: checkingId,
        merchant_contains: 'Mom & Dad',
        min_amount_cents: 135_000,
        max_amount_cents: 145_000
      }
    }
  });

  assert.ok(saved.managed_rule_id > 0);
  assert.equal(saved.entries.length, 2);
  assert.equal(saved.entries[0].source_transaction_id, t1);
  assert.equal(saved.entries[0].interest_cents, 85_000);
  assert.equal(saved.entries[0].principal_cents, 55_000);
  assert.equal(saved.entries[1].balance_after_cents, 25_390_000);

  // Account current_balance and balance history checkpoints updated
  const acct = db.prepare('SELECT current_balance FROM accounts WHERE id = ?').get(mortgageId);
  assert.equal(acct.current_balance, -25_390_000);
  const records = db
    .prepare('SELECT record_date, balance FROM account_balance_records WHERE account_id = ? ORDER BY record_date ASC')
    .all(mortgageId);
  assert.equal(records.length, 3); // start_date + 2 payment dates
  assert.equal(records[2].balance, -25_390_000);

  // Unlink t2 -> sticky tombstone prevents rule re-run from re-linking it!
  const afterUnlink = deleteOrUnlinkLoanPaymentEntry(db, {
    householdId: 1,
    loanAccountId: mortgageId,
    entryId: saved.entries[1].id
  });
  const appliedAfterUnlink = afterUnlink.entries.filter((e) => e.status === 'applied');
  assert.equal(appliedAfterUnlink.length, 1);
  assert.equal(
    db.prepare('SELECT current_balance FROM accounts WHERE id = ?').get(mortgageId).current_balance,
    -25_445_000
  );

  // Re-run reconciliation: t2 must stay unlinked
  reconcileLoanPaymentsForHousehold(db, 1);
  const afterReconcile = attachLoanProfiles(db, 1, [{ id: mortgageId }])[0].loan_profile;
  assert.equal(afterReconcile.entries.filter((e) => e.status === 'applied').length, 1);
  assert.equal(afterReconcile.entries.find((e) => e.source_transaction_id === t2).status, 'unlinked');

  // Manual extra principal payment
  const extra = createOrLinkLoanPayment(db, {
    householdId: 1,
    loanAccountId: mortgageId,
    body: {
      payment_kind: 'extra_principal',
      payment_date: '2027-02-20',
      total_paid_cents: 500_000,
      notes: 'Bonus extra payment'
    }
  });
  assert.equal(extra.entry.principal_cents, 500_000);
  assert.equal(extra.entry.interest_cents, 0);
  assert.equal(
    db.prepare('SELECT current_balance FROM accounts WHERE id = ?').get(mortgageId).current_balance,
    -24_945_000
  );
});

test('backup and restore round-trips loan_profiles, loan_payment_entries, and link_loan_payment rules with ID remapping', () => {
  const db = makeDb();
  const checkingId = insertAccount(db, { name: 'Checking', type: 'checking', balance: 500_000 });
  const loanId = insertAccount(db, { name: 'Parents Loan', type: 'mortgage', balance: -25_500_000 });
  insertTxn(db, { accountId: checkingId, date: '2027-01-05', merchant: 'Parents', amount: -140_000 });

  upsertLoanProfile(db, {
    householdId: 1,
    accountId: loanId,
    body: {
      interest_mode: 'annual_reset',
      opening_balance_cents: 25_500_000,
      start_date: '2027-01-01',
      apr_bps: 400,
      scheduled_payment_cents: 140_000,
      auto_match: { enabled: true, funding_account_id: checkingId, merchant_contains: 'Parents' }
    }
  });

  const backup = {
    type: 'orbit_money_backup',
    version: 1,
    tables: {
      accounts: db.prepare('SELECT * FROM accounts WHERE household_id = 1').all(),
      categories: db.prepare('SELECT * FROM categories WHERE household_id = 1').all(),
      credit_card_profiles: [],
      rules: db.prepare('SELECT * FROM rules WHERE household_id = 1').all(),
      transactions: db.prepare('SELECT * FROM transactions WHERE household_id = 1').all(),
      loan_profiles: db.prepare('SELECT * FROM loan_profiles WHERE household_id = 1').all(),
      loan_payment_entries: db.prepare('SELECT * FROM loan_payment_entries WHERE household_id = 1').all(),
      account_balance_records: db.prepare('SELECT * FROM account_balance_records WHERE household_id = 1').all()
    }
  };

  // Restore into a fresh DB
  const freshDb = makeDb();
  const ownerId = Number(
    freshDb
      .prepare(`INSERT INTO users (email, username, display_name) VALUES ('owner@test.local', 'owner', 'Owner')`)
      .run().lastInsertRowid
  );
  restoreOrbitBackup(freshDb, backup, 1, ownerId);

  const restoredProfiles = freshDb.prepare('SELECT * FROM loan_profiles WHERE household_id = 1').all();
  const restoredEntries = freshDb.prepare('SELECT * FROM loan_payment_entries WHERE household_id = 1').all();
  assert.equal(restoredProfiles.length, 1);
  assert.equal(restoredEntries.length, 1);
  assert.equal(restoredProfiles[0].interest_mode, 'annual_reset');
  assert.equal(restoredEntries[0].interest_cents, 85_000);
  assert.equal(restoredEntries[0].principal_cents, 55_000);
});

test('editing a rule-matched entry preserves payment_kind without custom split and unlinking a manually-linked rule match stays tombstoned', () => {
  const db = makeDb();
  const checkingId = insertAccount(db, { name: 'Checking', type: 'checking', balance: 1_000_000 });
  const loanId = insertAccount(db, { name: 'Auto Loan', type: 'loan', balance: -1_000_000 });
  const t1 = insertTxn(db, { accountId: checkingId, date: '2027-01-10', merchant: 'Auto Lender', amount: -50_000 });
  const t2 = insertTxn(db, { accountId: checkingId, date: '2027-02-10', merchant: 'Auto Lender', amount: -50_000 });

  const saved = upsertLoanProfile(db, {
    householdId: 1,
    accountId: loanId,
    body: {
      interest_mode: 'standard_monthly',
      opening_balance_cents: 1_000_000,
      start_date: '2027-01-01',
      apr_bps: 600,
      scheduled_payment_cents: 50_000,
      auto_match: { enabled: true, funding_account_id: checkingId, merchant_contains: 'Auto Lender' }
    }
  });
  const entry1 = saved.entries.find((e) => e.source_transaction_id === t1);
  assert.equal(entry1.payment_kind, 'regular');

  // Edit entry1 to extra_principal WITHOUT is_user_override: must persist across reconciliation!
  const updated = updateLoanPaymentEntry(db, {
    householdId: 1,
    loanAccountId: loanId,
    entryId: entry1.id,
    body: { payment_kind: 'extra_principal', is_user_override: false }
  });
  assert.equal(updated.entry.payment_kind, 'extra_principal');
  assert.equal(updated.entry.match_source, 'user_edited');
  assert.equal(updated.entry.interest_cents, 0);
  assert.equal(updated.entry.principal_cents, 50_000);

  // Re-linking t2 manually (match_source = 'user') then unlinking it must still tombstone so the rule never re-links it
  const relinked = createOrLinkLoanPayment(db, {
    householdId: 1,
    loanAccountId: loanId,
    body: { source_transaction_id: t2, payment_kind: 'regular' }
  });
  assert.equal(relinked.entry.match_source, 'user');
  const afterUnlink = deleteOrUnlinkLoanPaymentEntry(db, {
    householdId: 1,
    loanAccountId: loanId,
    entryId: relinked.entry.id
  });
  assert.equal(afterUnlink.entries.find((e) => e.source_transaction_id === t2).status, 'unlinked');
});

test('upsertLoanProfile ignores invalid managed_rule_id, deleteLoanProfile disables managed rule, and backup remaps linked upcoming IDs', () => {
  const db = makeDb();
  const checkingId = insertAccount(db, { name: 'Checking', type: 'checking', balance: 500_000 });
  const loanId = insertAccount(db, { name: 'Home Loan', type: 'mortgage', balance: -20_000_000 });

  // Insert an upcoming item (Property Tax) with a non-1 ID by inserting a dummy row first
  db.prepare(
    `INSERT INTO upcoming_items (household_id, name, kind, amount, direction, frequency_type, next_date)
     VALUES (1, 'Dummy', 'bill', 1000, 'expense', 'monthly', '2027-01-01')`
  ).run();
  const taxUpcomingId = Number(
    db.prepare(
      `INSERT INTO upcoming_items (household_id, name, kind, amount, direction, frequency_type, next_date)
       VALUES (1, 'Property Tax', 'bill', 480000, 'expense', 'yearly', '2027-11-01')`
    ).run().lastInsertRowid
  );
  db.prepare('DELETE FROM upcoming_items WHERE name = ?').run('Dummy');

  const saved = upsertLoanProfile(db, {
    householdId: 1,
    accountId: loanId,
    body: {
      interest_mode: 'standard_monthly',
      opening_balance_cents: 20_000_000,
      start_date: '2027-01-01',
      apr_bps: 500,
      scheduled_payment_cents: 120_000,
      managed_rule_id: 999999, // bogus rule ID must not trigger FK 500
      linked_housing_upcoming_ids: [taxUpcomingId],
      auto_match: { enabled: true, funding_account_id: checkingId, merchant_contains: 'Home Loan' }
    }
  });
  assert.ok(saved.managed_rule_id > 0);
  assert.deepEqual(saved.linked_housing_upcoming_ids, [taxUpcomingId]);

  // Backup and restore into a fresh DB where upcoming_items ID shifts from taxUpcomingId -> 1
  const backup = {
    type: 'orbit_money_backup',
    version: 1,
    tables: {
      accounts: db.prepare('SELECT * FROM accounts WHERE household_id = 1').all(),
      categories: db.prepare('SELECT * FROM categories WHERE household_id = 1').all(),
      credit_card_profiles: [],
      rules: db.prepare('SELECT * FROM rules WHERE household_id = 1').all(),
      transactions: [],
      upcoming_items: db.prepare('SELECT * FROM upcoming_items WHERE household_id = 1').all(),
      loan_profiles: db.prepare('SELECT * FROM loan_profiles WHERE household_id = 1').all(),
      loan_payment_entries: []
    }
  };
  const freshDb = makeDb();
  const ownerId = Number(
    freshDb.prepare(`INSERT INTO users (email, username, display_name) VALUES ('a@b.c', 'u', 'U')`).run().lastInsertRowid
  );
  restoreOrbitBackup(freshDb, backup, 1, ownerId);
  const restoredUpcoming = freshDb.prepare('SELECT id FROM upcoming_items WHERE household_id = 1').get();
  const restoredProfile = freshDb.prepare('SELECT linked_housing_upcoming_ids_json FROM loan_profiles WHERE household_id = 1').get();
  assert.deepEqual(JSON.parse(restoredProfile.linked_housing_upcoming_ids_json), [restoredUpcoming.id]);

  // deleteLoanProfile disables the managed rule cleanly
  deleteLoanProfile(db, { householdId: 1, accountId: loanId });
  const ruleAfterDelete = db.prepare('SELECT enabled FROM rules WHERE id = ?').get(saved.managed_rule_id);
  assert.equal(ruleAfterDelete.enabled, 0);

  // Snapshot bridge normalizes uppercase paymentKind
  const bridged = convertWorkspaceSnapshotToOrbitBackup({
    accounts: [],
    rules: [{ id: 1, name: 'R', conditions: [], actions: [{ type: 'LINK_LOAN_PAYMENT', targetAccountId: 2, paymentKind: 'EXTRA_PRINCIPAL' }] }],
    loanProfiles: [],
    loanPaymentEntries: []
  });
  assert.equal(JSON.parse(bridged.tables.rules[0].actions)[0].payment_kind, 'extra_principal');
});

test('mergeAccounts migrates loan_profiles and loan_payment_entries to target loan account', () => {
  const db = makeDb();
  const checkingId = insertAccount(db, { name: 'Checking', type: 'checking', balance: 500_000 });
  const srcLoanId = insertAccount(db, { name: 'Old Mortgage', type: 'mortgage', balance: -10_000_000 });
  const dstLoanId = insertAccount(db, { name: 'Merged Mortgage', type: 'mortgage', balance: -10_000_000 });
  const txnId = insertTxn(db, { accountId: checkingId, date: '2027-01-15', merchant: 'Mortgage Co', amount: -100_000 });

  upsertLoanProfile(db, {
    householdId: 1,
    accountId: srcLoanId,
    body: {
      interest_mode: 'zero_interest',
      opening_balance_cents: 10_000_000,
      start_date: '2027-01-01',
      apr_bps: 0,
      scheduled_payment_cents: 100_000
    }
  });
  createOrLinkLoanPayment(db, {
    householdId: 1,
    loanAccountId: srcLoanId,
    body: { source_transaction_id: txnId, payment_kind: 'regular' }
  });

  const summary = mergeAccounts(db, { householdId: 1, sourceId: srcLoanId, targetId: dstLoanId });
  assert.equal(summary.loanProfileMoved, 1);
  assert.equal(summary.loanEntriesMoved, 1);
  const dstProfile = attachLoanProfiles(db, 1, [{ id: dstLoanId }])[0].loan_profile;
  assert.ok(dstProfile);
  assert.equal(dstProfile.entries.length, 1);
  assert.equal(dstProfile.entries[0].source_transaction_id, txnId);
});
