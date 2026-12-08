import express from 'express';
import { requireAuth, requireHouseholdId } from '../auth.js';
import { db } from '../db/index.js';
import { sendBadRequest, sendNotFound, sendOk, sendServerError } from '../lib/http.js';
import { readIdParam } from '../lib/routeParams.js';
import {
  createOrLinkLoanPayment,
  deleteLoanProfile,
  deleteOrUnlinkLoanPaymentEntry,
  getLoanProfileDetail,
  reconcileLoanPaymentsForHousehold,
  updateLoanPaymentEntry,
  upsertLoanProfile
} from '../services/loanProfileService.js';

const router = express.Router();

function handleLoanError(res, label, err) {
  if (err?.status === 404) return sendNotFound(res, err.message);
  if (err?.status === 400) return sendBadRequest(res, err.message);
  console.error(`${label} failed:`, err);
  return sendServerError(res, err);
}

router.get('/:id/loan-profile', requireAuth, (req, res) => {
  const householdId = requireHouseholdId(req);
  const id = readIdParam(req, res, 'id', 'account');
  if (id === null) return;
  try {
    const profile = getLoanProfileDetail(db, householdId, id);
    sendOk(res, { profile });
  } catch (err) {
    handleLoanError(res, 'Get loan profile', err);
  }
});

router.put('/:id/loan-profile', requireAuth, (req, res) => {
  const householdId = requireHouseholdId(req);
  const id = readIdParam(req, res, 'id', 'account');
  if (id === null) return;
  try {
    const profile = upsertLoanProfile(db, {
      householdId,
      accountId: id,
      body: req.body || {}
    });
    const account = db
      .prepare('SELECT id, current_balance FROM accounts WHERE id = ? AND household_id = ?')
      .get(id, householdId);
    sendOk(res, {
      success: true,
      profile,
      current_balance_cents: account ? account.current_balance : 0
    });
  } catch (err) {
    handleLoanError(res, 'Save loan profile', err);
  }
});

router.delete('/:id/loan-profile', requireAuth, (req, res) => {
  const householdId = requireHouseholdId(req);
  const id = readIdParam(req, res, 'id', 'account');
  if (id === null) return;
  try {
    deleteLoanProfile(db, { householdId, accountId: id });
    sendOk(res, { success: true });
  } catch (err) {
    handleLoanError(res, 'Delete loan profile', err);
  }
});

router.post('/:id/loan-profile/reconcile', requireAuth, (req, res) => {
  const householdId = requireHouseholdId(req);
  const id = readIdParam(req, res, 'id', 'account');
  if (id === null) return;
  try {
    const result = reconcileLoanPaymentsForHousehold(db, householdId, { loanAccountIds: [id] });
    const profile = getLoanProfileDetail(db, householdId, id);
    sendOk(res, { success: true, ...result, profile });
  } catch (err) {
    handleLoanError(res, 'Reconcile loan profile', err);
  }
});

router.post('/:id/loan-payments', requireAuth, (req, res) => {
  const householdId = requireHouseholdId(req);
  const id = readIdParam(req, res, 'id', 'account');
  if (id === null) return;
  try {
    const { profile, entry } = createOrLinkLoanPayment(db, {
      householdId,
      loanAccountId: id,
      body: req.body || {}
    });
    const account = db
      .prepare('SELECT id, current_balance FROM accounts WHERE id = ? AND household_id = ?')
      .get(id, householdId);
    sendOk(res, {
      success: true,
      profile,
      entry,
      current_balance_cents: account ? account.current_balance : 0
    });
  } catch (err) {
    handleLoanError(res, 'Create loan payment', err);
  }
});

router.put('/:id/loan-payments/:entryId', requireAuth, (req, res) => {
  const householdId = requireHouseholdId(req);
  const id = readIdParam(req, res, 'id', 'account');
  if (id === null) return;
  const entryId = readIdParam(req, res, 'entryId', 'loan payment entry');
  if (entryId === null) return;
  try {
    const { profile, entry } = updateLoanPaymentEntry(db, {
      householdId,
      loanAccountId: id,
      entryId,
      body: req.body || {}
    });
    const account = db
      .prepare('SELECT id, current_balance FROM accounts WHERE id = ? AND household_id = ?')
      .get(id, householdId);
    sendOk(res, {
      success: true,
      profile,
      entry,
      current_balance_cents: account ? account.current_balance : 0
    });
  } catch (err) {
    handleLoanError(res, 'Update loan payment', err);
  }
});

router.delete('/:id/loan-payments/:entryId', requireAuth, (req, res) => {
  const householdId = requireHouseholdId(req);
  const id = readIdParam(req, res, 'id', 'account');
  if (id === null) return;
  const entryId = readIdParam(req, res, 'entryId', 'loan payment entry');
  if (entryId === null) return;
  try {
    const profile = deleteOrUnlinkLoanPaymentEntry(db, {
      householdId,
      loanAccountId: id,
      entryId
    });
    const account = db
      .prepare('SELECT id, current_balance FROM accounts WHERE id = ? AND household_id = ?')
      .get(id, householdId);
    sendOk(res, {
      success: true,
      profile,
      current_balance_cents: account ? account.current_balance : 0
    });
  } catch (err) {
    handleLoanError(res, 'Delete loan payment', err);
  }
});

export default router;
