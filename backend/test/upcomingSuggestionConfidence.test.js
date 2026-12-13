import test from 'node:test';
import assert from 'node:assert/strict';
import {
  canonicalMerchantKey,
  classifySuggestionKind,
  frequencyConfidenceScore,
  scoreUpcomingSuggestion
} from '../src/lib/upcomingSuggestionConfidence.js';

test('scoreUpcomingSuggestion prioritizes clean utility and software patterns', () => {
  const utilityScore = scoreUpcomingSuggestion({
    categoryName: 'Bills & Utilities',
    direction: 'expense',
    averageInterval: 30,
    transactionCount: 3,
    amounts: [-9800, -10000, -10200],
    latestDate: '2026-04-20',
    today: '2026-05-01'
  });

  const softwareScore = scoreUpcomingSuggestion({
    categoryName: 'Software & Tech',
    direction: 'expense',
    averageInterval: 14,
    transactionCount: 2,
    amounts: [-1200, -1200],
    latestDate: '2026-04-25',
    today: '2026-05-01'
  });

  assert.equal(utilityScore, 95);
  assert.equal(softwareScore, 89);
});

test('scoreUpcomingSuggestion deprioritizes repeated grocery and dining noise', () => {
  const groceryScore = scoreUpcomingSuggestion({
    categoryName: 'Groceries',
    direction: 'expense',
    averageInterval: 14,
    transactionCount: 4,
    amounts: [-6305, -9145, -4770, -12633],
    latestDate: '2026-04-25',
    today: '2026-05-01'
  });

  const diningScore = scoreUpcomingSuggestion({
    categoryName: 'Dining & Drinks',
    direction: 'expense',
    averageInterval: 14,
    transactionCount: 3,
    amounts: [-2652, -1811, -3840],
    latestDate: '2026-04-25',
    today: '2026-05-01'
  });

  assert.equal(groceryScore, 32);
  assert.equal(diningScore, 24);
});

test('frequencyConfidenceScore rewards tight weekly, biweekly, monthly, and yearly cadences', () => {
  assert.equal(frequencyConfidenceScore(7), 22);
  assert.equal(frequencyConfidenceScore(14), 24);
  assert.equal(frequencyConfidenceScore(30), 25);
  assert.equal(frequencyConfidenceScore(60), 20);
  assert.equal(frequencyConfidenceScore(90), 20);
  assert.equal(frequencyConfidenceScore(365), 18);
  assert.equal(frequencyConfidenceScore(20), -25);
});

test('canonicalMerchantKey strips bank noise, reference numbers, and dates', () => {
  assert.equal(canonicalMerchantKey('ACH DIRECT DEP ACME PAYROLL 20260401'), 'acme payroll');
  assert.equal(canonicalMerchantKey('NETFLIX.COM 800-555-0101'), 'netflix com');
  assert.equal(canonicalMerchantKey('SQ *AT&T WIRELESS #4421'), 'at and t wireless');
});

test('classifySuggestionKind detects income, giving, subscription, and bill', () => {
  assert.equal(classifySuggestionKind({ merchant: 'ACME', direction: 'income' }), 'income');
  assert.equal(classifySuggestionKind({ merchant: 'Grace Community Church', direction: 'expense' }), 'giving');
  assert.equal(classifySuggestionKind({ merchant: 'Spotify USA', direction: 'expense' }), 'subscription');
  assert.equal(classifySuggestionKind({ merchant: 'Duke Energy', direction: 'expense', categoryName: 'Utilities' }), 'bill');
  // Expenses with income-like keywords must never flip to income
  assert.equal(classifySuggestionKind({ merchant: 'Gusto Payroll Fee', direction: 'expense' }), 'bill');
  assert.equal(classifySuggestionKind({ merchant: 'ADP Services', direction: 'expense', categoryName: 'Income Tax' }), 'bill');
  // Short hints must respect word boundaries (no substring false positives)
  assert.equal(classifySuggestionKind({ merchant: 'Spring Creek BBQ', direction: 'expense' }), 'bill');
  assert.equal(classifySuggestionKind({ merchant: 'Ring.com Protect', direction: 'expense' }), 'subscription');
  assert.equal(classifySuggestionKind({ merchant: 'Target', direction: 'expense', categoryName: 'Apparel' }), 'bill');
});
