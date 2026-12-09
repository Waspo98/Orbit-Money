// =============================================================================
// loanPaymentEntryService.js — CRUD for loan_payment_entries
// =============================================================================

import { formatLocalDate, isValidDateOnly } from '../lib/localDate.js';
import { VALID_PAYMENT_KINDS } from './loanEngine.js';
import { parseNonNegativeCents } from './loanProfileSerialization.js';

export function createOrLinkLoanPayment(
  db,
  { householdId, loanAccountId, body = {} },
  { reconcileLoanPaymentsForHousehold, getLoanProfileDetail }
) {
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

export function updateLoanPaymentEntry(
  db,
  { householdId, loanAccountId, entryId, body = {} },
  { reconcileLoanPaymentsForHousehold, getLoanProfileDetail }
) {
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

  // Promote transaction-backed entries to 'user_edited' so reconciliation preserves
  // explicit payment_kind/date/amount edits without requiring a custom P&I split override.
  const nextMatchSource = existing.source_transaction_id != null ? 'user_edited' : 'user';

  db.prepare(
    `UPDATE loan_payment_entries
        SET status = 'applied',
            payment_kind = ?,
            match_source = ?,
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
    nextMatchSource,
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

export function deleteOrUnlinkLoanPaymentEntry(
  db,
  { householdId, loanAccountId, entryId },
  { reconcileLoanPaymentsForHousehold, getLoanProfileDetail }
) {
  const existing = db
    .prepare(
      `SELECT * FROM loan_payment_entries
        WHERE id = ? AND household_id = ? AND loan_account_id = ?`
    )
    .get(entryId, householdId, loanAccountId);
  if (!existing) {
    throw Object.assign(new Error('Loan payment entry not found.'), { status: 404 });
  }

  // Always convert transaction-backed entries to a sticky 'unlinked' tombstone so active
  // loan rules never immediately re-link a transaction the user explicitly unlinked.
  if (existing.source_transaction_id != null) {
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

  reconcileLoanPaymentsForHousehold(db, householdId, { loanAccountIds: [loanAccountId] });
  return getLoanProfileDetail(db, householdId, loanAccountId);
}
