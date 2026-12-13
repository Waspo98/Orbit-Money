import express from 'express';
import { requireAuth, requireHouseholdId } from '../auth.js';
import { db } from '../db/index.js';
import { encrypt } from '../crypto.js';
import {
  sendBadRequest,
  sendOk,
  sendServerError
} from '../lib/http.js';
import { parseBoundedInteger } from '../lib/routeParams.js';
import { claimAccessUrl } from '../services/simplefinClient.js';
import { runSync } from '../services/simplefinSync.js';

const router = express.Router();

/**
 * GET /api/simplefin/status
 * High-level connection + last-sync status for the Settings page + banner.
 */
router.get('/status', requireAuth, (req, res) => {
  const householdId = requireHouseholdId(req);
  try {
    const cfg = db.prepare('SELECT * FROM simplefin_config WHERE household_id = ?').get(householdId);
    const connected = !!(cfg && cfg.access_url_encrypted);

    const lastSync = db
      .prepare(
        `SELECT id, started_at, finished_at, status, error_message,
                transactions_inserted, accounts_unmatched
          FROM sync_log
         WHERE household_id = ?
         ORDER BY started_at DESC
         LIMIT 1`
      )
      .get(householdId) || null;

    sendOk(res, {
      connected,
      syncEnabled: connected ? !!cfg.sync_enabled : false,
      cutoverDate: cfg?.cutover_date || null,
      lastSyncAt: cfg?.last_sync_at || null,
      lastSync
    });
  } catch (err) {
    console.error('SimpleFIN status failed:', err);
    sendServerError(res, err);
  }
});

/**
 * POST /api/simplefin/setup
 * Body: { setupToken, cutoverDate }  (cutoverDate: 'YYYY-MM-DD')
 *
 * Exchanges the setup token for an access URL, encrypts it, stores it, and
 * records the cutover date. Does NOT run a sync — the user clicks "Sync Now" or
 * waits for the 6 AM scheduler.
 */
router.post('/setup', requireAuth, async (req, res) => {
  const householdId = requireHouseholdId(req);
  const { setupToken, cutoverDate } = req.body || {};
  if (!setupToken || !cutoverDate) {
    return sendBadRequest(res, 'setupToken and cutoverDate are required.');
  }
  if (!/^\d{4}-\d{2}-\d{2}$/.test(cutoverDate)) {
    return sendBadRequest(res, 'cutoverDate must be in YYYY-MM-DD format.');
  }

  try {
    const accessUrl = await claimAccessUrl(setupToken);
    const encrypted = encrypt(accessUrl);

    db.prepare(
      `
      INSERT INTO simplefin_config (household_id, access_url_encrypted, cutover_date, sync_enabled, updated_at)
      VALUES (?, ?, ?, 1, datetime('now'))
      ON CONFLICT(household_id) DO UPDATE SET
        access_url_encrypted = excluded.access_url_encrypted,
        cutover_date = excluded.cutover_date,
        sync_enabled = 1,
        updated_at = datetime('now')
    `
    ).run(householdId, encrypted, cutoverDate);

    sendOk(res, { success: true });
  } catch (err) {
    console.error('SimpleFIN setup failed:', err);
    sendBadRequest(res, err.message || 'Setup failed');
  }
});

/**
 * POST /api/simplefin/sync
 * Kicks off a manual sync. Returns immediately, running the sync in the background.
 */
router.post('/sync', requireAuth, async (req, res) => {
  const householdId = requireHouseholdId(req);
  try {
    // Check if a sync is already running and is not stale (less than 15 minutes old)
    const active = db
      .prepare(
        `SELECT id, started_at FROM sync_log
          WHERE household_id = ? AND status = 'running'
         ORDER BY started_at DESC
         LIMIT 1`
      )
      .get(householdId);

    if (active) {
      const ageMs = Date.now() - new Date(active.started_at + 'Z').getTime();
      if (ageMs < 15 * 60 * 1000) {
        return sendBadRequest(res, 'Another sync is already running. Please wait for it to finish.');
      }
    }

    const waitForCompletion = req.query.wait === '1' || req.query.wait === 'true';
    if (waitForCompletion) {
      const result = await runSync({ trigger: 'manual', householdId });
      return sendOk(res, {
        success: true,
        status: result.status,
        transactions_inserted: result.inserted ?? 0,
        accounts_created: result.accountsCreated ?? 0,
        accounts_unmatched: result.accountsUnmatched ?? 0,
        accounts_flagged_missing: result.accountsFlaggedMissing ?? 0
      });
    }

    // Run sync in the background, catching errors so they don't cause unhandled promise rejections
    runSync({ trigger: 'manual', householdId }).catch((err) => {
      console.error('[simplefin] Background manual sync failed:', err.message || err);
    });

    sendOk(res, { success: true, status: 'running' });
  } catch (err) {
    console.error('Manual sync initiation failed:', err);
    sendServerError(res, new Error(err.message || 'Sync failed to start'));
  }
});

/**
 * GET /api/simplefin/sync-log?limit=20
 * Returns recent sync log rows for display in Settings.
 */
router.get('/sync-log', requireAuth, (req, res) => {
  const householdId = requireHouseholdId(req);
  const limit = parseBoundedInteger(req.query.limit, { fallback: 20, min: 1, max: 100 });
  try {
    const items = db
      .prepare(
        `SELECT id, started_at, finished_at, status, trigger,
                transactions_inserted, transactions_skipped,
                rm_rows_deleted, accounts_created, accounts_unmatched,
                transfers_matched, error_message
           FROM sync_log
          WHERE household_id = ?
          ORDER BY started_at DESC
          LIMIT ?`
      )
      .all(householdId, limit);
    sendOk(res, { items });
  } catch (err) {
    console.error('Sync log fetch failed:', err);
    sendServerError(res, err);
  }
});

/**
 * POST /api/simplefin/disconnect
 * Clears the encrypted access URL and disables sync. Does NOT delete any
 * transactions or accounts — those stay for history.
 */
router.post('/disconnect', requireAuth, (req, res) => {
  const householdId = requireHouseholdId(req);
  try {
    db.prepare(
      `UPDATE simplefin_config
          SET access_url_encrypted = NULL,
              sync_enabled = 0,
              updated_at = datetime('now')
        WHERE household_id = ?`
    ).run(householdId);
    sendOk(res, { success: true });
  } catch (err) {
    console.error('Disconnect failed:', err);
    sendServerError(res, err);
  }
});

export default router;
