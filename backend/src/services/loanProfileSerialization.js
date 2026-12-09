// =============================================================================
// loanProfileSerialization.js — Normalization & wire serialization for loans
// =============================================================================

import { formatLocalDate, isValidDateOnly } from '../lib/localDate.js';
import { dollarsToCents } from '../lib/money.js';
import { VALID_INTEREST_MODES } from './loanEngine.js';

export function safeJsonParse(raw, fallback) {
  if (!raw || typeof raw !== 'string') return fallback;
  try {
    return JSON.parse(raw);
  } catch {
    return fallback;
  }
}

export function parseNonNegativeCents(centsVal, dollarsVal, fallback = 0) {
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

export function normalizeAnnualResetOverrides(raw) {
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

export function normalizeUpcomingIds(raw) {
  if (!Array.isArray(raw)) return [];
  return Array.from(
    new Set(
      raw
        .map((id) => Number(id))
        .filter((id) => Number.isInteger(id) && id > 0)
    )
  );
}

export function rowToEngineProfile(row) {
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

export function rowToEngineEntry(row) {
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
