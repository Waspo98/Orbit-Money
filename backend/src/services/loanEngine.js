// =============================================================================
// loanEngine.js — Pure integer-cent loan calculation & amortization engine
// =============================================================================
// Keeps exact bit-for-bit parity with composeApp/.../domain/LoanEngine.kt.
// All monetary amounts are non-negative integer cents; APR is integer basis
// points (e.g., 400 = 4.00%). BigInt is used for intermediate products so
// large balances or daily products never lose precision.
// =============================================================================

import { formatLocalDate, parseDateParts } from '../lib/localDate.js';

export const VALID_INTEREST_MODES = [
  'standard_monthly',
  'annual_reset',
  'zero_interest',
  'daily_simple',
  'fixed_manual'
];

export const VALID_PAYMENT_KINDS = ['regular', 'extra_principal'];
export const VALID_ENTRY_STATUSES = ['applied', 'unlinked'];

const MAX_PROJECTION_MONTHS = 600; // 50-year ceiling prevents infinite loops if payment <= interest

export function computeMonthlyInterestCents(balanceCents, aprBps) {
  const b = BigInt(Math.max(0, Math.round(Number(balanceCents) || 0)));
  const r = BigInt(Math.max(0, Math.round(Number(aprBps) || 0)));
  if (b === 0n || r === 0n) return 0;
  return Number((b * r + 60000n) / 120000n);
}

export function computeDailyInterestCents(balanceCents, aprBps, daysElapsed) {
  const b = BigInt(Math.max(0, Math.round(Number(balanceCents) || 0)));
  const r = BigInt(Math.max(0, Math.round(Number(aprBps) || 0)));
  const d = BigInt(Math.max(0, Math.round(Number(daysElapsed) || 0)));
  if (b === 0n || r === 0n || d === 0n) return 0;
  return Number((b * r * d + 1825000n) / 3650000n);
}

export function daysBetweenIso(startIso, endIso) {
  const a = parseDateParts(startIso);
  const b = parseDateParts(endIso);
  if (!a || !b) return 0;
  const msA = Date.UTC(a.year, a.month - 1, a.day);
  const msB = Date.UTC(b.year, b.month - 1, b.day);
  return Math.max(0, Math.round((msB - msA) / 86400000));
}

export function resetPeriodYearForDate(isoDate, resetMonth = 1) {
  const parts = parseDateParts(isoDate);
  if (!parts) return new Date().getFullYear();
  const clampedReset = Math.min(12, Math.max(1, Number(resetMonth) || 1));
  return parts.month >= clampedReset ? parts.year : parts.year - 1;
}

export function addMonthsIso(isoDate, monthsToAdd, preferredDay = null) {
  const parts = parseDateParts(isoDate);
  if (!parts) return formatLocalDate();
  const zeroBasedMonth = parts.month - 1 + monthsToAdd;
  const targetYear = parts.year + Math.floor(zeroBasedMonth / 12);
  const targetMonth = ((zeroBasedMonth % 12) + 12) % 12 + 1;
  const maxDay = new Date(Date.UTC(targetYear, targetMonth, 0)).getUTCDate();
  const desiredDay = preferredDay != null ? Math.min(31, Math.max(1, preferredDay)) : parts.day;
  const clampedDay = Math.min(desiredDay, maxDay);
  return `${String(targetYear).padStart(4, '0')}-${String(targetMonth).padStart(2, '0')}-${String(clampedDay).padStart(2, '0')}`;
}

function resolveAnnualResetLock(profile, periodYear, runningBalanceCents) {
  const overrides = profile.annualResetOverrides || {};
  const override = overrides[String(periodYear)] || overrides[periodYear] || null;
  const effectiveBalance =
    override && Number.isFinite(Number(override.resetBalanceCents))
      ? Math.max(0, Math.round(Number(override.resetBalanceCents)))
      : Math.max(0, Math.round(runningBalanceCents));
  const effectiveAprBps =
    override && Number.isFinite(Number(override.aprBps))
      ? Math.max(0, Math.round(Number(override.aprBps)))
      : Math.max(0, Math.round(Number(profile.aprBps) || 0));
  const lockedMonthlyInterestCents =
    override && Number.isFinite(Number(override.monthlyInterestCents))
      ? Math.max(0, Math.round(Number(override.monthlyInterestCents)))
      : computeMonthlyInterestCents(effectiveBalance, effectiveAprBps);

  return {
    periodYear,
    resetBalanceCents: effectiveBalance,
    aprBps: effectiveAprBps,
    lockedMonthlyInterestCents,
    isOverridden: Boolean(override)
  };
}

/**
 * Replays a loan's chronological payment ledger deterministically from
 * profile.openingBalanceCents. Returns updated entry splits, current remaining
 * balance, YTD/lifetime totals, and active annual-reset lock info.
 */
export function replayLoanLedger(profile, rawEntries = [], todayIso = formatLocalDate()) {
  const openingBalanceCents = Math.max(0, Math.round(Number(profile.openingBalanceCents) || 0));
  const mode = VALID_INTEREST_MODES.includes(profile.interestMode)
    ? profile.interestMode
    : 'standard_monthly';
  const aprBps = Math.max(0, Math.round(Number(profile.aprBps) || 0));
  const resetMonth = Math.min(12, Math.max(1, Math.round(Number(profile.resetMonth) || 1)));
  const escrowDefault = Math.max(0, Math.round(Number(profile.escrowPortionCents) || 0));

  const appliedEntries = rawEntries
    .filter((entry) => (entry.status || 'applied') === 'applied')
    .slice()
    .sort((a, b) => {
      if (a.paymentDate !== b.paymentDate) {
        return a.paymentDate < b.paymentDate ? -1 : 1;
      }
      return (a.id || 0) - (b.id || 0);
    });

  let remainingBalance = openingBalanceCents;
  let lastAccrualDate = profile.startDate || todayIso;
  let currentPeriodYear = null;
  let currentResetLock = null;
  const resetLocksByYear = {};

  let totalPrincipalPaidCents = 0;
  let totalInterestPaidCents = 0;
  let totalEscrowPaidCents = 0;
  let ytdPrincipalPaidCents = 0;
  let ytdInterestPaidCents = 0;
  const currentYearPrefix = String(todayIso || formatLocalDate()).slice(0, 4);

  const replayedEntries = appliedEntries.map((entry) => {
    const totalPaid = Math.max(0, Math.round(Number(entry.totalPaidCents) || 0));
    const kind = entry.paymentKind === 'extra_principal' ? 'extra_principal' : 'regular';
    const paymentDate = entry.paymentDate || todayIso;

    if (mode === 'annual_reset') {
      const pYear = resetPeriodYearForDate(paymentDate, resetMonth);
      if (currentPeriodYear !== pYear) {
        currentPeriodYear = pYear;
        currentResetLock = resolveAnnualResetLock(profile, pYear, remainingBalance);
        resetLocksByYear[pYear] = currentResetLock;
      }
    }

    let escrowCents = 0;
    let interestCents = 0;
    let principalCents = 0;

    if (entry.isUserOverride) {
      escrowCents = Math.max(0, Math.round(Number(entry.escrowCents) || 0));
      interestCents = Math.max(0, Math.round(Number(entry.interestCents) || 0));
      principalCents = Math.min(remainingBalance, Math.max(0, Math.round(Number(entry.principalCents) || 0)));
    } else if (kind === 'extra_principal') {
      escrowCents = 0;
      interestCents = 0;
      principalCents = Math.min(remainingBalance, totalPaid);
    } else if (remainingBalance === 0) {
      escrowCents = Math.min(totalPaid, escrowDefault);
      interestCents = 0;
      principalCents = 0;
    } else {
      escrowCents = Math.min(totalPaid, escrowDefault);
      const availableForPi = Math.max(0, totalPaid - escrowCents);

      let calculatedInterest = 0;
      if (mode === 'standard_monthly') {
        calculatedInterest = computeMonthlyInterestCents(remainingBalance, aprBps);
      } else if (mode === 'annual_reset') {
        calculatedInterest = currentResetLock ? currentResetLock.lockedMonthlyInterestCents : 0;
      } else if (mode === 'zero_interest') {
        calculatedInterest = 0;
      } else if (mode === 'daily_simple') {
        const days = daysBetweenIso(lastAccrualDate, paymentDate);
        calculatedInterest = computeDailyInterestCents(remainingBalance, aprBps, days);
      } else if (mode === 'fixed_manual') {
        calculatedInterest = 0;
      }

      interestCents = Math.min(availableForPi, calculatedInterest);
      principalCents = Math.min(remainingBalance, Math.max(0, availableForPi - interestCents));
    }

    remainingBalance = Math.max(0, remainingBalance - principalCents);
    if (kind === 'regular' && paymentDate >= lastAccrualDate) {
      lastAccrualDate = paymentDate;
    }

    totalPrincipalPaidCents += principalCents;
    totalInterestPaidCents += interestCents;
    totalEscrowPaidCents += escrowCents;
    if (paymentDate.startsWith(currentYearPrefix)) {
      ytdPrincipalPaidCents += principalCents;
      ytdInterestPaidCents += interestCents;
    }

    return {
      ...entry,
      totalPaidCents: totalPaid,
      principalCents,
      interestCents,
      escrowCents,
      balanceAfterCents: remainingBalance
    };
  });

  // Determine the active period lock for "today" (even if no payment posted in this period yet)
  let activeResetLock = null;
  let nextResetPreview = null;
  if (mode === 'annual_reset') {
    const todayPeriodYear = resetPeriodYearForDate(todayIso, resetMonth);
    activeResetLock =
      resetLocksByYear[todayPeriodYear] ||
      resolveAnnualResetLock(profile, todayPeriodYear, remainingBalance);

    // Project remaining months in the current reset year to preview next reset
    const projection = buildAmortizationSchedule(profile, remainingBalance, replayedEntries, {
      asOfDate: todayIso,
      maxMonths: 14
    });
    const nextPeriodMonth = projection.months.find((m) => m.resetPeriodYear === todayPeriodYear + 1);
    if (nextPeriodMonth) {
      const nextResetBalance = nextPeriodMonth.startingBalanceCents;
      const nextLock = resolveAnnualResetLock(profile, todayPeriodYear + 1, nextResetBalance);
      const scheduledPi = Math.max(0, (profile.scheduledPaymentCents || 0) - escrowDefault);
      nextResetPreview = {
        periodYear: todayPeriodYear + 1,
        resetMonth,
        projectedResetBalanceCents: nextLock.resetBalanceCents,
        projectedMonthlyInterestCents: nextLock.lockedMonthlyInterestCents,
        projectedMonthlyPrincipalCents: Math.max(0, scheduledPi - nextLock.lockedMonthlyInterestCents)
      };
    }
  }

  return {
    entries: replayedEntries,
    currentBalanceCents: remainingBalance,
    totalPrincipalPaidCents,
    totalInterestPaidCents,
    totalEscrowPaidCents,
    ytdPrincipalPaidCents,
    ytdInterestPaidCents,
    activeResetLock,
    nextResetPreview,
    lastPaymentDate: replayedEntries.length ? replayedEntries[replayedEntries.length - 1].paymentDate : null
  };
}

/**
 * Projects future monthly payments and yearly rollups from currentBalanceCents
 * under the loan's exact interest mode, optionally adding extra monthly
 * principal and/or a one-time lump sum today.
 */
export function buildAmortizationSchedule(
  profile,
  currentBalanceCents,
  appliedEntries = [],
  {
    asOfDate = formatLocalDate(),
    extraMonthlyCents = 0,
    oneTimeLumpSumCents = 0,
    maxMonths = MAX_PROJECTION_MONTHS
  } = {}
) {
  const mode = VALID_INTEREST_MODES.includes(profile.interestMode)
    ? profile.interestMode
    : 'standard_monthly';
  const aprBps = Math.max(0, Math.round(Number(profile.aprBps) || 0));
  const resetMonth = Math.min(12, Math.max(1, Math.round(Number(profile.resetMonth) || 1)));
  const escrowPortion = Math.max(0, Math.round(Number(profile.escrowPortionCents) || 0));
  const scheduledPayment = Math.max(0, Math.round(Number(profile.scheduledPaymentCents) || 0));
  const extraMonthly = Math.max(0, Math.round(Number(extraMonthlyCents) || 0));
  const lumpSum = Math.max(0, Math.round(Number(oneTimeLumpSumCents) || 0));

  let remainingBalance = Math.max(0, Math.round(Number(currentBalanceCents) || 0) - lumpSum);
  if (remainingBalance === 0 || (scheduledPayment <= escrowPortion && extraMonthly === 0)) {
    return {
      months: [],
      years: [],
      payoffDate: remainingBalance === 0 ? asOfDate : null,
      totalRemainingInterestCents: 0,
      totalRemainingPaymentsCents: lumpSum,
      monthsRemaining: 0,
      negativeAmortization: remainingBalance > 0
    };
  }

  // Establish initial period lock for annual_reset using existing current-year lock if payments already happened
  const currentYear = resetPeriodYearForDate(asOfDate, resetMonth);
  let activePeriodYear = null;
  let activeLock = null;
  if (mode === 'annual_reset') {
    const existingInCurrentPeriod = appliedEntries.find(
      (e) => (e.status || 'applied') === 'applied' && resetPeriodYearForDate(e.paymentDate, resetMonth) === currentYear
    );
    if (existingInCurrentPeriod) {
      // Infer lock from the first payment's starting balance in this reset year
      const inferredResetBalance =
        (existingInCurrentPeriod.balanceAfterCents || 0) + (existingInCurrentPeriod.principalCents || 0);
      activePeriodYear = currentYear;
      activeLock = resolveAnnualResetLock(profile, currentYear, inferredResetBalance);
    } else {
      activePeriodYear = currentYear;
      activeLock = resolveAnnualResetLock(profile, currentYear, remainingBalance);
    }
  }

  const preferredDay =
    profile.paymentDayOfMonth ||
    (parseDateParts(profile.startDate)?.day ?? parseDateParts(asOfDate)?.day ?? 1);

  const lastPaymentDate =
    appliedEntries.length > 0 ? appliedEntries[appliedEntries.length - 1].paymentDate : null;
  let prevDate = lastPaymentDate || profile.startDate || asOfDate;

  // Determine first future payment date: next month after asOfDate (or this month if preferredDay > today's day and no payment this month)
  const asOfParts = parseDateParts(asOfDate) || { year: new Date().getFullYear(), month: new Date().getMonth() + 1, day: 1 };
  const paidThisMonth = Boolean(lastPaymentDate && lastPaymentDate.slice(0, 7) === asOfDate.slice(0, 7));
  let monthOffset = !paidThisMonth && preferredDay >= asOfParts.day ? 0 : 1;

  const months = [];
  let totalRemainingInterestCents = 0;
  let totalRemainingPaymentsCents = lumpSum;
  let negativeAmortization = false;
  const limit = Math.min(MAX_PROJECTION_MONTHS, Math.max(1, maxMonths));

  for (let i = 0; i < limit && remainingBalance > 0; i += 1) {
    const paymentDate = addMonthsIso(asOfDate, monthOffset + i, preferredDay);
    const pYear = resetPeriodYearForDate(paymentDate, resetMonth);
    if (mode === 'annual_reset' && pYear !== activePeriodYear) {
      activePeriodYear = pYear;
      activeLock = resolveAnnualResetLock(profile, pYear, remainingBalance);
    }

    const startingBalanceCents = remainingBalance;
    let interestCents = 0;
    if (mode === 'standard_monthly') {
      interestCents = computeMonthlyInterestCents(remainingBalance, aprBps);
    } else if (mode === 'annual_reset') {
      interestCents = activeLock ? activeLock.lockedMonthlyInterestCents : 0;
    } else if (mode === 'zero_interest' || mode === 'fixed_manual') {
      interestCents = 0;
    } else if (mode === 'daily_simple') {
      const days = Math.max(1, daysBetweenIso(prevDate, paymentDate));
      interestCents = computeDailyInterestCents(remainingBalance, aprBps, days);
    }

    const piBudget = Math.max(0, scheduledPayment - escrowPortion) + extraMonthly;
    if (piBudget <= interestCents && remainingBalance > 0) {
      negativeAmortization = true;
      break;
    }

    const principalNeeded = remainingBalance;
    const rawPrincipal = piBudget - interestCents;
    const principalCents = Math.min(principalNeeded, rawPrincipal);
    const actualPaymentCents = principalCents + interestCents + escrowPortion;

    remainingBalance = Math.max(0, remainingBalance - principalCents);
    totalRemainingInterestCents += interestCents;
    totalRemainingPaymentsCents += actualPaymentCents;
    prevDate = paymentDate;

    months.push({
      monthIndex: i + 1,
      paymentDate,
      resetPeriodYear: pYear,
      startingBalanceCents,
      paymentCents: actualPaymentCents,
      principalCents,
      interestCents,
      escrowCents: escrowPortion,
      endingBalanceCents: remainingBalance,
      lockedMonthlyInterestCents: mode === 'annual_reset' && activeLock ? activeLock.lockedMonthlyInterestCents : null
    });
  }

  const yearsMap = new Map();
  for (const m of months) {
    const yearKey = Number(m.paymentDate.slice(0, 4));
    let bucket = yearsMap.get(yearKey);
    if (!bucket) {
      bucket = {
        year: yearKey,
        startingBalanceCents: m.startingBalanceCents,
        endingBalanceCents: m.endingBalanceCents,
        totalPaidCents: 0,
        principalCents: 0,
        interestCents: 0,
        escrowCents: 0,
        lockedMonthlyInterestCents: m.lockedMonthlyInterestCents,
        paymentCount: 0
      };
      yearsMap.set(yearKey, bucket);
    }
    bucket.totalPaidCents += m.paymentCents;
    bucket.principalCents += m.principalCents;
    bucket.interestCents += m.interestCents;
    bucket.escrowCents += m.escrowCents;
    bucket.endingBalanceCents = m.endingBalanceCents;
    bucket.paymentCount += 1;
  }

  return {
    months,
    years: Array.from(yearsMap.values()),
    payoffDate: remainingBalance === 0 && months.length > 0 ? months[months.length - 1].paymentDate : null,
    totalRemainingInterestCents,
    totalRemainingPaymentsCents,
    monthsRemaining: months.length,
    negativeAmortization
  };
}

export function computeWhatIfComparison(
  profile,
  currentBalanceCents,
  appliedEntries = [],
  { asOfDate = formatLocalDate(), extraMonthlyCents = 0, oneTimeLumpSumCents = 0 } = {}
) {
  const baseline = buildAmortizationSchedule(profile, currentBalanceCents, appliedEntries, { asOfDate });
  const accelerated = buildAmortizationSchedule(profile, currentBalanceCents, appliedEntries, {
    asOfDate,
    extraMonthlyCents,
    oneTimeLumpSumCents
  });
  return {
    baselinePayoffDate: baseline.payoffDate,
    acceleratedPayoffDate: accelerated.payoffDate,
    baselineMonthsRemaining: baseline.monthsRemaining,
    acceleratedMonthsRemaining: accelerated.monthsRemaining,
    monthsSaved: Math.max(0, baseline.monthsRemaining - accelerated.monthsRemaining),
    baselineInterestCents: baseline.totalRemainingInterestCents,
    acceleratedInterestCents: accelerated.totalRemainingInterestCents,
    interestSavedCents: Math.max(0, baseline.totalRemainingInterestCents - accelerated.totalRemainingInterestCents),
    schedule: accelerated
  };
}
