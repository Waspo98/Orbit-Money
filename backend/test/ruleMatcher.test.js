import assert from 'node:assert/strict';
import test from 'node:test';

import { evalConditions } from '../src/services/ruleMatcher.js';

function transaction(overrides = {}) {
  return {
    account_id: 1,
    amount: -6999,
    original_merchant: 'Broadband',
    original_description: 'I3 Broadband monthly payment',
    original_category_id: null,
    ...overrides
  };
}

test('merchant contains rules also scan original descriptions', () => {
  assert.equal(
    evalConditions(transaction(), [
      { field: 'merchant', operator: 'contains', value: 'I3 Broadband' }
    ]),
    true
  );
});

test('merchant text rules still match direct merchant names', () => {
  assert.equal(
    evalConditions(transaction(), [
      { field: 'merchant', operator: 'equals', value: 'Broadband' }
    ]),
    true
  );
});

test('transaction_type is income matches positive amounts only', () => {
  const cond = [{ field: 'transaction_type', operator: 'is', value: 'income' }];
  assert.equal(evalConditions(transaction({ amount: 300 }), cond), true);
  assert.equal(evalConditions(transaction({ amount: -300 }), cond), false);
  assert.equal(evalConditions(transaction({ amount: 0 }), cond), false);
});

test('transaction_type is expense matches negative amounts only', () => {
  const cond = [{ field: 'transaction_type', operator: 'is', value: 'expense' }];
  assert.equal(evalConditions(transaction({ amount: -300 }), cond), true);
  assert.equal(evalConditions(transaction({ amount: 300 }), cond), false);
  assert.equal(evalConditions(transaction({ amount: 0 }), cond), false);
});

test('transaction_type is_not and case-insensitive values behave consistently', () => {
  const notIncome = [{ field: 'transaction_type', operator: 'is_not', value: 'Income' }];
  assert.equal(evalConditions(transaction({ amount: 300 }), notIncome), false);
  assert.equal(evalConditions(transaction({ amount: -300 }), notIncome), true);
  assert.equal(evalConditions(transaction({ amount: 0 }), notIncome), true);

  assert.equal(
    evalConditions(transaction({ amount: 300 }), [
      { field: 'transaction_type', operator: 'is', value: 'invalid' }
    ]),
    false
  );
});

test('transaction_type combines with amount conditions to isolate small income', () => {
  const conds = [
    { field: 'transaction_type', operator: 'is', value: 'income' },
    { field: 'amount', operator: 'less_than', value: 5 }
  ];
  assert.equal(evalConditions(transaction({ amount: 300 }), conds), true);
  assert.equal(evalConditions(transaction({ amount: -300 }), conds), false);
  assert.equal(evalConditions(transaction({ amount: 1200 }), conds), false);
});
