import express from 'express';
import Papa from 'papaparse';
import { requireAuth, requireHouseholdId, requireHouseholdWrite } from '../auth.js';
import { db } from '../db/index.js';
import { centsToDollars } from '../lib/money.js';
import { sendBadRequest, sendOk, sendRouteError } from '../lib/http.js';
import { effectiveCategoryIdSql } from '../lib/effectiveSql.js';
import { createMemoryUpload } from '../lib/uploads.js';
import { restoreOrbitBackup } from '../services/orbitBackupRestore.js';
import {
  convertWorkspaceSnapshotToOrbitBackup,
  isOrbitWorkspaceSnapshot
} from '../services/orbitBackupSnapshotBridge.js';

const router = express.Router();
const EFFECTIVE_TRANSACTION_CATEGORY_ID_SQL = effectiveCategoryIdSql('t');

const upload = createMemoryUpload({ fileSizeMb: 50 });

const BACKUP_TABLES = [
  'accounts',
  'categories',
  'credit_card_profiles',
  'transactions',
  'rules',
  'loan_profiles',
  'loan_payment_entries',
  'budgets',
  'goals',
  'goal_account_allocations',
  'account_balance_records',
  'household_members',
  'household_income_records',
  'household_retirement_accounts',
  'app_settings',
  'user_preferences',
  'upcoming_items',
  'upcoming_dismissed_suggestions',
  'upcoming_occurrences',
  'import_batches',
  'import_batch_items'
];

function timestamp() {
  return new Date().toISOString().replace(/[:.]/g, '-');
}

function sendDownload(res, filename, contentType, body) {
  res.setHeader('Content-Type', contentType);
  res.setHeader('Content-Disposition', `attachment; filename="${filename}"`);
  res.send(body);
}

function tableColumns(table) {
  return db.pragma(`table_info(${table})`).map((column) => column.name);
}

function rowsForTable(table, householdId) {
  return db.prepare(`SELECT * FROM ${table} WHERE household_id = ?`).all(householdId);
}

function withDollars(row, fields) {
  const copy = { ...row };
  for (const field of fields) {
    if (copy[field] !== null && copy[field] !== undefined) {
      copy[field] = centsToDollars(copy[field]);
    }
  }
  return copy;
}

function buildFinancialExport(householdId) {
  return {
    type: 'orbit_money_financial_export',
    version: 1,
    exportedAt: new Date().toISOString(),
    accounts: rowsForTable('accounts', householdId).map((row) =>
      withDollars(row, ['current_balance', 'estimated_value'])
    ),
    creditCardProfiles: rowsForTable('credit_card_profiles', householdId).map((row) =>
      withDollars(row, ['annual_fee', 'credit_limit'])
    ),
    loanProfiles: rowsForTable('loan_profiles', householdId).map((row) =>
      withDollars(row, ['opening_balance', 'scheduled_payment', 'escrow_portion'])
    ),
    loanPaymentEntries: rowsForTable('loan_payment_entries', householdId).map((row) => {
      const {
        principal_cents,
        interest_cents,
        escrow_cents,
        balance_after_cents,
        ...rest
      } = row;
      return {
        ...withDollars(rest, ['total_paid']),
        principal: centsToDollars(principal_cents ?? 0),
        interest: centsToDollars(interest_cents ?? 0),
        escrow: centsToDollars(escrow_cents ?? 0),
        balance_after: centsToDollars(balance_after_cents ?? 0)
      };
    }),
    categories: rowsForTable('categories', householdId),
    transactions: rowsForTable('transactions', householdId).map((row) =>
      withDollars(row, ['amount'])
    ),
    budgets: rowsForTable('budgets', householdId).map((row) => withDollars(row, ['amount'])),
    goals: rowsForTable('goals', householdId).map((row) =>
      withDollars(row, ['target_amount', 'current_amount'])
    ),
    goalAccountAllocations: rowsForTable('goal_account_allocations', householdId).map((row) =>
      withDollars(row, ['allocation_amount', 'reserve_amount'])
    ),
    accountBalanceRecords: rowsForTable('account_balance_records', householdId).map((row) =>
      withDollars(row, ['balance'])
    ),
    upcomingItems: rowsForTable('upcoming_items', householdId).map((row) =>
      withDollars(row, ['amount'])
    )
  };
}

function buildOrbitBackup(householdId) {
  const household = db
    .prepare('SELECT id, name, default_currency, created_at, updated_at FROM households WHERE id = ?')
    .get(householdId);
  const memberships = db
    .prepare(
      `SELECT hm.user_id, hm.role, hm.access_level, hm.created_at, hm.updated_at,
              u.email, u.username, u.display_name
         FROM household_memberships hm
         JOIN users u ON u.id = hm.user_id
        WHERE hm.household_id = ?`
    )
    .all(householdId);

  const tables = {};
  for (const table of BACKUP_TABLES) {
    tables[table] = rowsForTable(table, householdId);
  }

  return {
    type: 'orbit_money_backup',
    version: 1,
    exportedAt: new Date().toISOString(),
    notice: 'SimpleFIN connection information is not included. Generate a new SimpleFIN API key and reconnect SimpleFIN after restore.',
    household,
    memberships,
    tables
  };
}

function parseBackupInput(req) {
  let parsed = null;
  if (req.file) {
    try {
      parsed = JSON.parse(req.file.buffer.toString('utf-8'));
    } catch {
      throw new Error('Backup file must be valid JSON.');
    }
  } else if (req.body && typeof req.body === 'object' && Object.keys(req.body).length > 0) {
    if (typeof req.body.backupJson === 'string') {
      try {
        parsed = JSON.parse(req.body.backupJson);
      } catch {
        throw new Error('Backup file must be valid JSON.');
      }
    } else {
      parsed = req.body.backup && typeof req.body.backup === 'object' ? req.body.backup : req.body;
    }
  } else {
    throw new Error('No backup file uploaded.');
  }

  if (parsed?.type === 'orbit_money_backup' && parsed?.version === 1 && parsed.tables) {
    return parsed;
  }
  if (isOrbitWorkspaceSnapshot(parsed)) {
    return convertWorkspaceSnapshotToOrbitBackup(parsed);
  }
  throw new Error('This is not a supported Orbit Money backup file.');
}

function backupSummary(backup) {
  const tables = backup.tables || {};
  return {
    householdName: backup.household?.name || 'Orbit Household',
    exportedAt: backup.exportedAt || null,
    accounts: tables.accounts?.length || 0,
    creditCardProfiles: tables.credit_card_profiles?.length || 0,
    transactions: tables.transactions?.length || 0,
    categories: tables.categories?.length || 0,
    rules: tables.rules?.length || 0,
    budgets: tables.budgets?.length || 0,
    goals: tables.goals?.length || 0,
    upcomingItems: tables.upcoming_items?.length || 0,
    simplefinExcluded: true
  };
}

function requireSessionHouseholdOwner(req, res, next) {
  const userId = Number(req.user?.id);
  if (!Number.isInteger(userId) || userId <= 0) {
    return res.status(403).json({
      error: 'Backup restore requires a signed-in household owner.'
    });
  }
  if (req.household?.role === 'owner') return next();
  return res.status(403).json({ error: 'Only household owners can restore backups.' });
}

router.get('/budgeting-export', requireAuth, requireHouseholdWrite, (req, res) => {
  const householdId = requireHouseholdId(req);
  const format = String(req.query.format || 'json').toLowerCase();

  try {
    if (format === 'csv') {
      const rows = db
        .prepare(
          `SELECT t.date,
                  t.amount,
                  COALESCE(t.edited_merchant, t.original_merchant) AS merchant,
                  t.original_merchant,
                  t.original_description,
                  t.notes,
                  COALESCE(t.edited_is_transfer, t.is_transfer) AS is_transfer,
                  COALESCE(t.edited_is_ignored, t.is_ignored) AS is_ignored,
                  a.name AS account,
                  a.type AS account_type,
                  c.name AS category
             FROM transactions t
             LEFT JOIN accounts a ON a.id = t.account_id AND a.household_id = t.household_id
              LEFT JOIN categories c ON c.id = ${EFFECTIVE_TRANSACTION_CATEGORY_ID_SQL}
            WHERE t.household_id = ?
            ORDER BY t.date DESC, t.id DESC`
        )
        .all(householdId)
        .map((row) => ({ ...row, amount: centsToDollars(row.amount) }));
      return sendDownload(
        res,
        `orbit-money-transactions-${timestamp()}.csv`,
        'text/csv; charset=utf-8',
        Papa.unparse(rows)
      );
    }

    return sendDownload(
      res,
      `orbit-money-financial-export-${timestamp()}.json`,
      'application/json; charset=utf-8',
      JSON.stringify(buildFinancialExport(householdId), null, 2)
    );
  } catch (err) {
    sendRouteError(res, err);
  }
});

router.get('/orbit-backup', requireAuth, requireHouseholdWrite, (req, res) => {
  const householdId = requireHouseholdId(req);
  try {
    sendDownload(
      res,
      `orbit-money-backup-${timestamp()}.json`,
      'application/json; charset=utf-8',
      JSON.stringify(buildOrbitBackup(householdId), null, 2)
    );
  } catch (err) {
    sendRouteError(res, err);
  }
});

function maybeUploadBackup(req, res, next) {
  const ct = String(req.headers['content-type'] || '').toLowerCase();
  if (ct.includes('multipart/form-data')) {
    return upload.single('file')(req, res, next);
  }
  return next();
}

router.post('/orbit-restore/preview', requireAuth, requireSessionHouseholdOwner, maybeUploadBackup, (req, res) => {
  try {
    const backup = parseBackupInput(req);
    sendOk(res, { success: true, ...backupSummary(backup) });
  } catch (err) {
    sendBadRequest(res, err.message || 'Restore preview failed.');
  }
});

router.post('/orbit-restore', requireAuth, requireSessionHouseholdOwner, maybeUploadBackup, (req, res) => {
  const householdId = requireHouseholdId(req);
  try {
    const backup = parseBackupInput(req);
    const result = restoreOrbitBackup(db, backup, householdId, req.user?.id || null);
    sendOk(res, {
      success: true,
      ...backupSummary(backup),
      ...result,
      simplefinReconnectRequired: true
    });
  } catch (err) {
    sendBadRequest(res, err.message || 'Restore failed.');
  }
});

export default router;
