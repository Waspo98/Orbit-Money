import assert from 'node:assert/strict';
import test from 'node:test';
import Database from 'better-sqlite3';

import { runMigrations } from '../src/db/migrations.js';
import { buildGoalsPayload, saveGoal } from '../src/routes/goals.js';

function makeDb() {
  const db = new Database(':memory:');
  db.pragma('foreign_keys = ON');
  runMigrations(db);
  return db;
}

function insertSavingsAccount(db, name, balanceCents) {
  return db
    .prepare(
      `INSERT INTO accounts (household_id, name, type, current_balance, is_manual, sort_order)
       VALUES (1, ?, 'savings', ?, 1, 0)`
    )
    .run(name, balanceCents).lastInsertRowid;
}

test('waterfall Leave Unallocated + fixed + 100% remaining calculates and rebalances accurately', () => {
  const db = makeDb();
  try {
    const accountId = insertSavingsAccount(db, 'Betterment HYSA', 5054652);

    const emergencyId = saveGoal(1, null, {
      name: 'Emergency Fund',
      target_amount: 15000,
      allocations: [
        { account_id: accountId, allocation_type: 'fixed', allocation_value: 15000, reserve_amount: 0 }
      ]
    }, db);

    const houseId = saveGoal(1, null, {
      name: 'House Fund',
      target_amount: 50000,
      allocations: [
        { account_id: accountId, allocation_type: 'percent', allocation_value: 100, reserve_amount: 20000 }
      ]
    }, db);

    let payload = buildGoalsPayload(1, 6, db);
    const emergency = payload.goals.find((g) => g.id === emergencyId);
    const house = payload.goals.find((g) => g.id === houseId);
    const acct = payload.accounts.find((a) => a.id === accountId);

    assert.equal(emergency.current_amount, 15000);
    assert.equal(house.current_amount, 15546.52);
    assert.equal(acct.reserve_amount, 20000);
    assert.equal(acct.allocatable_amount, 30546.52);
    assert.equal(acct.allocated_amount, 30546.52);
    assert.equal(acct.remaining_amount, 0);

    // Adding 60% without stealFromOthers fails
    assert.throws(() => {
      saveGoal(1, null, {
        name: 'New Car',
        target_amount: 20000,
        allocations: [
          { account_id: accountId, allocation_type: 'percent', allocation_value: 60, reserve_amount: 20000 }
        ]
      }, db);
    }, /exceed 100%/i);

    // Adding 60% with stealFromOthers trims House Fund to 40% while keeping Emergency Fund untouched
    const carId = saveGoal(1, null, {
      name: 'New Car',
      target_amount: 20000,
      stealFromOthers: true,
      allocations: [
        { account_id: accountId, allocation_type: 'percent', allocation_value: 60, reserve_amount: 20000 }
      ]
    }, db);

    payload = buildGoalsPayload(1, 6, db);
    const houseAfter = payload.goals.find((g) => g.id === houseId);
    const carAfter = payload.goals.find((g) => g.id === carId);
    const emergencyAfter = payload.goals.find((g) => g.id === emergencyId);

    assert.equal(emergencyAfter.current_amount, 15000);
    assert.equal(houseAfter.allocations[0].allocation_value, 40);
    assert.equal(carAfter.allocations[0].allocation_value, 60);
  } finally {
    db.close();
  }
});

test('odd-cent 50%/50% split clamps rounding drift in account summary without error', () => {
  const db = makeDb();
  try {
    const accountId = insertSavingsAccount(db, 'Odd Cent Vault', 10001);

    saveGoal(1, null, {
      name: 'Half A',
      target_amount: 100,
      allocations: [{ account_id: accountId, allocation_type: 'percent', allocation_value: 50, reserve_amount: 0 }]
    }, db);
    saveGoal(1, null, {
      name: 'Half B',
      target_amount: 100,
      allocations: [{ account_id: accountId, allocation_type: 'percent', allocation_value: 50, reserve_amount: 0 }]
    }, db);

    const payload = buildGoalsPayload(1, 6, db);
    const acct = payload.accounts.find((a) => a.id === accountId);
    assert.equal(acct.allocatable_amount, 100.01);
    assert.equal(acct.allocated_amount, 100.01);
    assert.equal(acct.remaining_amount, 0);
  } finally {
    db.close();
  }
});

test('fixed steal releases removed goal reserve and rolls back when still over balance', () => {
  const db = makeDb();
  try {
    const accountId = insertSavingsAccount(db, 'Reserve Savings', 5000000);

    const firstId = saveGoal(1, null, {
      name: 'Reserved Fixed',
      target_amount: 30000,
      allocations: [
        { account_id: accountId, allocation_type: 'fixed', allocation_value: 30000, reserve_amount: 20000 }
      ]
    }, db);

    // Takeover $35,000 removes Reserved Fixed (and its $20,000 reserve), fitting within the $50,000 balance
    const secondId = saveGoal(1, null, {
      name: 'Bigger Fixed',
      target_amount: 35000,
      stealFromOthers: true,
      allocations: [
        { account_id: accountId, allocation_type: 'fixed', allocation_value: 35000, reserve_amount: 0 }
      ]
    }, db);

    const payload = buildGoalsPayload(1, 6, db);
    const first = payload.goals.find((g) => g.id === firstId);
    const second = payload.goals.find((g) => g.id === secondId);
    assert.equal(first.allocations.length, 0);
    assert.equal(first.current_amount, 0);
    assert.equal(second.current_amount, 35000);

    // Attempting $60,000 (> $50,000 balance) still rejects and rolls back cleanly
    assert.throws(() => {
      saveGoal(1, null, {
        name: 'Too Large',
        target_amount: 60000,
        stealFromOthers: true,
        allocations: [
          { account_id: accountId, allocation_type: 'fixed', allocation_value: 60000, reserve_amount: 0 }
        ]
      }, db);
    }, /above the account balance/i);

    const afterRollback = buildGoalsPayload(1, 6, db);
    assert.equal(afterRollback.goals.length, 2);
    assert.equal(afterRollback.goals.find((g) => g.id === secondId).current_amount, 35000);
  } finally {
    db.close();
  }
});
