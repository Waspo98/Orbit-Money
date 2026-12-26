import express from 'express';
import { requireAuth, requireHouseholdId } from '../auth.js';
import { db } from '../db/index.js';
import {
  ensureInstitutionLogoEntryForAccount,
  searchInstitutionLogoBrands
} from '../services/institutionLogos.js';
import {
  ensureMerchantLogoEntryForTransaction,
  overrideMerchantLogo,
  reportMerchantLogoStatus,
  searchMerchantLogoBrands
} from '../services/merchantLogos.js';
import {
  sendBadRequest,
  sendNotFound,
  sendOk,
  sendServerError
} from '../lib/http.js';
import { parseId } from '../lib/routeParams.js';
import { fetchProxiedLogoImage } from '../lib/logoProxy.js';

const router = express.Router();

router.get('/proxy', requireAuth, async (req, res) => {
  const rawUrl = String(req.query?.url || '').trim();
  if (!rawUrl) {
    return sendBadRequest(res, 'url query parameter is required.');
  }

  try {
    const result = await fetchProxiedLogoImage(rawUrl);
    if (!result.ok) {
      return res.status(result.status).json({ error: result.error });
    }
    res.setHeader('Cache-Control', 'private, max-age=86400');
    res.setHeader('X-Content-Type-Options', 'nosniff');
    res.type(result.contentType);
    return res.send(result.buffer);
  } catch (err) {
    console.error('Proxy merchant logo failed:', err);
    return sendServerError(res, err);
  }
});

function isScopedKeyOwnedByHousehold(db, merchantKey, householdId) {
  const key = String(merchantKey || '').trim();
  const txnMatch = /^txn:(\d+)$/.exec(key);
  if (txnMatch) {
    const id = Number(txnMatch[1]);
    return Boolean(
      db.prepare('SELECT 1 FROM transactions WHERE id = ? AND household_id = ?').get(id, householdId)
    );
  }
  const instMatch = /(?:^|@)inst:acct-(\d+)$/.exec(key);
  if (instMatch) {
    const accountId = Number(instMatch[1]);
    return Boolean(
      db.prepare('SELECT 1 FROM accounts WHERE id = ? AND household_id = ?').get(accountId, householdId)
    );
  }
  return true;
}

router.post('/report', requireAuth, (req, res) => {
  const householdId = requireHouseholdId(req);
  const merchantKey = String(req.body?.merchant_key || '').trim();
  const status = String(req.body?.status || '').trim();

  if (!merchantKey || !['loaded', 'failed'].includes(status)) {
    return sendBadRequest(res, 'merchant_key and valid status are required.');
  }
  if (!isScopedKeyOwnedByHousehold(db, merchantKey, householdId)) {
    return sendNotFound(res, 'Merchant logo entry not found.');
  }

  try {
    const result = reportMerchantLogoStatus(db, { merchantKey, status });
    sendOk(res, { success: true, ...result });
  } catch (err) {
    console.error('Report merchant logo status failed:', err);
    sendServerError(res, err);
  }
});

router.post('/override', requireAuth, (req, res) => {
  const householdId = requireHouseholdId(req);
  const accountId = parseId(req.body?.account_id);
  const transactionId = parseId(req.body?.transaction_id);
  const rawScope = typeof req.body?.scope === 'string' ? req.body.scope.trim().toLowerCase() : '';
  const scope = rawScope || null;
  let merchantKey = String(req.body?.merchant_key || '').trim();
  const merchantName = typeof req.body?.merchant_name === 'string' ? req.body.merchant_name.trim() : '';
  const useCategoryIcon = req.body?.use_category_icon === true;
  const rawLogoUrl = String(req.body?.logo_url || '').trim();

  if (scope && !['global', 'institution', 'transaction'].includes(scope)) {
    return sendBadRequest(res, 'scope must be global, institution, or transaction.');
  }

  if (accountId !== null && accountId > 0) {
    const ensured = ensureInstitutionLogoEntryForAccount(db, accountId, householdId);
    if (!ensured.found || !ensured.merchant_logo?.merchant_key) {
      return sendNotFound(res, 'Account not found.');
    }
    merchantKey = ensured.merchant_logo.merchant_key;
  } else if (
    merchantKey &&
    (transactionId === null || transactionId <= 0) &&
    (merchantKey.startsWith('txn:') ||
      merchantKey.startsWith('inst:acct-') ||
      merchantKey.includes('@inst:acct-'))
  ) {
    return sendBadRequest(res, 'transaction_id or account_id is required for scoped logo overrides.');
  }

  if (!merchantKey && (transactionId === null || transactionId <= 0)) {
    return sendBadRequest(res, 'merchant_key or transaction_id is required.');
  }
  if (!useCategoryIcon && !rawLogoUrl) {
    return sendBadRequest(res, 'logo_url is required unless using the category icon.');
  }

  let logoUrl = null;
  if (rawLogoUrl) {
    try {
      const parsed = new URL(rawLogoUrl);
      if (!['http:', 'https:'].includes(parsed.protocol)) {
        throw new Error('Logo URL must start with http:// or https://.');
      }
      logoUrl = parsed.toString();
    } catch (err) {
      return sendBadRequest(res, err.message || 'Logo URL is invalid.');
    }
  }

  try {
    const result = overrideMerchantLogo(db, {
      merchantKey: merchantKey || null,
      transactionId: transactionId !== null && transactionId > 0 ? transactionId : null,
      scope,
      merchantName: merchantName || null,
      logoUrl,
      hide: useCategoryIcon,
      householdId
    });
    if (!result.updated) {
      return sendNotFound(res, 'Merchant logo entry not found.');
    }
    sendOk(res, { success: true, ...result });
  } catch (err) {
    console.error('Override merchant logo failed:', err);
    sendServerError(res, err);
  }
});

router.post('/ensure', requireAuth, (req, res) => {
  const householdId = requireHouseholdId(req);
  const accountId = parseId(req.body?.account_id);
  const transactionId = parseId(req.body?.transaction_id);

  if ((accountId === null || accountId <= 0) && (transactionId === null || transactionId <= 0)) {
    return sendBadRequest(res, 'transaction_id or account_id is required.');
  }

  try {
    if (accountId !== null && accountId > 0) {
      const result = ensureInstitutionLogoEntryForAccount(db, accountId, householdId);
      if (!result.found) return sendNotFound(res, 'Account not found.');
      return sendOk(res, { success: true, merchant_logo: result.merchant_logo });
    }

    const result = ensureMerchantLogoEntryForTransaction(db, transactionId, householdId);
    if (!result.found) {
      return sendNotFound(res, 'Transaction not found.');
    }
    if (!result.merchant_logo) {
      return sendBadRequest(res, 'This transaction does not have a merchant name to override.');
    }
    sendOk(res, { success: true, merchant_logo: result.merchant_logo });
  } catch (err) {
    console.error('Ensure merchant logo failed:', err);
    sendServerError(res, err);
  }
});

router.post('/search', requireAuth, async (req, res) => {
  const householdId = requireHouseholdId(req);
  const accountId = parseId(req.body?.account_id);
  const transactionId = parseId(req.body?.transaction_id);
  const query = String(req.body?.query || '').trim();
  if ((accountId === null || accountId <= 0) && (transactionId === null || transactionId <= 0)) {
    return sendBadRequest(res, 'transaction_id or account_id is required.');
  }
  if (!query) {
    return sendBadRequest(res, 'query is required.');
  }

  try {
    const result = accountId !== null && accountId > 0
      ? await searchInstitutionLogoBrands(db, { accountId, query, householdId })
      : await searchMerchantLogoBrands(db, { transactionId, query, householdId });
    if (!result.found) {
      return sendNotFound(res, accountId ? 'Account not found.' : 'Transaction not found.');
    }
    sendOk(res, {
      success: true,
      configured: result.configured,
      merchant_logo: result.merchant_logo,
      candidates: result.candidates
    });
  } catch (err) {
    console.error('Search merchant logos failed:', err);
    sendServerError(res, err);
  }
});

export default router;
