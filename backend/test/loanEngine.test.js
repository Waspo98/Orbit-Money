import assert from 'node:assert/strict';
import test from 'node:test';

import {
  buildAmortizationSchedule,
  computeDailyInterestCents,
  computeMonthlyInterestCents,
  computeWhatIfComparison,
  replayLoanLedger
} from '../src/services/loanEngine.js';

test('annual_reset matches exact $255,000 @ 4% / $1,400/mo January reset math across Year 1 -> Year 2', () => {
  const profile = {
    interestMode: 'annual_reset',
    openingBalanceCents: 25_500_000, // $255,000.00
    startDate: '2027-01-01',
    aprBps: 400, // 4.00%
    resetMonth: 1,
    scheduledPaymentCents: 140_000, // $1,400.00
    escrowPortionCents: 0
  };

  // 12 payments in 2027 + 1st payment in Jan 2028
  const entries = [];
  for (let m = 1; m <= 12; m += 1) {
    entries.push({
      id: m,
      status: 'applied',
      paymentKind: 'regular',
      paymentDate: `2027-${String(m).padStart(2, '0')}-01`,
      totalPaidCents: 140_000
    });
  }
  entries.push({
    id: 13,
    status: 'applied',
    paymentKind: 'regular',
    paymentDate: '2028-01-01',
    totalPaidCents: 140_000
  });

  const replayed = replayLoanLedger(profile, entries, '2028-01-15');

  // Year 1: $255,000 * 4% / 12 = $850.00 interest, $550.00 principal every month
  for (let i = 0; i < 12; i += 1) {
    assert.equal(replayed.entries[i].interestCents, 85_000);
    assert.equal(replayed.entries[i].principalCents, 55_000);
  }
  // Balance after 12 months: $255,000 - ($550 * 12 = $6,600) = $248,400
  assert.equal(replayed.entries[11].balanceAfterCents, 24_840_000);

  // Year 2 (Jan 2028): $248,400 * 4% / 12 = $828.00 interest, $572.00 principal
  assert.equal(replayed.entries[12].interestCents, 82_800);
  assert.equal(replayed.entries[12].principalCents, 57_200);
  assert.equal(replayed.entries[12].balanceAfterCents, 24_782_800);
  assert.equal(replayed.currentBalanceCents, 24_782_800);
  assert.equal(replayed.activeResetLock.periodYear, 2028);
  assert.equal(replayed.activeResetLock.lockedMonthlyInterestCents, 82_800);
});

test('annual_reset extra principal payment reduces balance immediately and lowers next January reset', () => {
  const profile = {
    interestMode: 'annual_reset',
    openingBalanceCents: 25_500_000,
    startDate: '2027-01-01',
    aprBps: 400,
    resetMonth: 1,
    scheduledPaymentCents: 140_000,
    escrowPortionCents: 0
  };

  const entries = [
    { id: 1, status: 'applied', paymentKind: 'regular', paymentDate: '2027-01-01', totalPaidCents: 140_000 },
    // Extra $10,000 principal lump sum in June 2027
    { id: 2, status: 'applied', paymentKind: 'extra_principal', paymentDate: '2027-06-15', totalPaidCents: 1_000_000 },
    // Regular Dec 2027 still uses 2027's locked $850 interest
    { id: 3, status: 'applied', paymentKind: 'regular', paymentDate: '2027-12-01', totalPaidCents: 140_000 },
    // Jan 2028 resets using the new lower balance ($255,000 - $550 - $10,000 - $550 = $243,900)
    { id: 4, status: 'applied', paymentKind: 'regular', paymentDate: '2028-01-01', totalPaidCents: 140_000 }
  ];

  const replayed = replayLoanLedger(profile, entries, '2028-01-02');
  assert.equal(replayed.entries[1].interestCents, 0);
  assert.equal(replayed.entries[1].principalCents, 1_000_000);
  assert.equal(replayed.entries[2].interestCents, 85_000);
  assert.equal(replayed.entries[2].balanceAfterCents, 24_390_000);

  // $243,900 * 4% / 12 = $813.00
  assert.equal(replayed.entries[3].interestCents, 81_300);
  assert.equal(replayed.entries[3].principalCents, 58_700);
});

test('standard_monthly, zero_interest, daily_simple, and user override behave accurately', () => {
  assert.equal(computeMonthlyInterestCents(10_000_000, 600), 50_000); // $100k @ 6% = $500/mo
  assert.equal(computeDailyInterestCents(10_000_000, 365, 30), 30_000); // $100k @ 3.65% for 30d = $300

  const zeroLoan = replayLoanLedger(
    {
      interestMode: 'zero_interest',
      openingBalanceCents: 500_000,
      startDate: '2027-01-01',
      aprBps: 0,
      scheduledPaymentCents: 100_000
    },
    [
      { id: 1, status: 'applied', paymentKind: 'regular', paymentDate: '2027-02-01', totalPaidCents: 100_000 },
      { id: 2, status: 'applied', paymentKind: 'regular', paymentDate: '2027-03-01', totalPaidCents: 600_000 }
    ],
    '2027-03-02'
  );
  // Clamps to $0 balance on payoff overpayment
  assert.equal(zeroLoan.entries[1].principalCents, 400_000);
  assert.equal(zeroLoan.currentBalanceCents, 0);

  const overrideLoan = replayLoanLedger(
    {
      interestMode: 'annual_reset',
      openingBalanceCents: 1_000_000,
      startDate: '2027-01-01',
      aprBps: 400,
      scheduledPaymentCents: 100_000
    },
    [
      {
        id: 1,
        status: 'applied',
        paymentKind: 'regular',
        paymentDate: '2027-02-01',
        totalPaidCents: 100_000,
        principalCents: 70_000,
        interestCents: 30_000,
        escrowCents: 0,
        isUserOverride: true
      }
    ],
    '2027-02-02'
  );
  assert.equal(overrideLoan.entries[0].principalCents, 70_000);
  assert.equal(overrideLoan.entries[0].interestCents, 30_000);
  assert.equal(overrideLoan.currentBalanceCents, 930_000);
});

test('buildAmortizationSchedule and computeWhatIfComparison calculate payoff acceleration for annual_reset', () => {
  const profile = {
    interestMode: 'annual_reset',
    openingBalanceCents: 25_500_000,
    startDate: '2027-01-01',
    aprBps: 400,
    resetMonth: 1,
    scheduledPaymentCents: 140_000,
    paymentDayOfMonth: 1,
    escrowPortionCents: 0
  };

  const baseline = buildAmortizationSchedule(profile, 25_500_000, [], { asOfDate: '2027-01-01' });
  assert.equal(baseline.negativeAmortization, false);
  assert.ok(baseline.monthsRemaining > 280 && baseline.monthsRemaining < 330);
  assert.equal(baseline.months[baseline.months.length - 1].endingBalanceCents, 0);

  const whatIf = computeWhatIfComparison(profile, 25_500_000, [], {
    asOfDate: '2027-01-01',
    extraMonthlyCents: 30_000 // +$300/mo extra
  });
  assert.ok(whatIf.monthsSaved > 50, `Expected >50 months saved, got ${whatIf.monthsSaved}`);
  assert.ok(whatIf.interestSavedCents > 2_000_000, 'Expected >$20,000 interest saved');
});

test('buildAmortizationSchedule ignores unlinked tombstones when determining paidThisMonth', () => {
  const profile = {
    interestMode: 'standard_monthly',
    openingBalanceCents: 1_000_000,
    startDate: '2027-01-01',
    aprBps: 600,
    scheduledPaymentCents: 100_000,
    paymentDayOfMonth: 15,
    escrowPortionCents: 0
  };
  const entriesWithTrailingUnlinked = [
    { id: 1, status: 'applied', paymentKind: 'regular', paymentDate: '2027-01-15', totalPaidCents: 100_000, principalCents: 95_000, interestCents: 5_000, balanceAfterCents: 905_000 },
    { id: 2, status: 'unlinked', paymentKind: 'regular', paymentDate: '2027-02-05', totalPaidCents: 100_000 }
  ];
  const schedule = buildAmortizationSchedule(profile, 905_000, entriesWithTrailingUnlinked, {
    asOfDate: '2027-02-10',
    maxMonths: 2
  });
  // Because the Feb 5 entry is unlinked and preferredDay (15) >= asOfDay (10), first projected payment is Feb 15
  assert.equal(schedule.months[0].paymentDate, '2027-02-15');
});
