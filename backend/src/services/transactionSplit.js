import { appendUserEditAssignment } from '../lib/editAssignments.js';
import { dollarsToCents } from '../lib/money.js';
import { parseFiniteNumber, parseId } from '../lib/routeParams.js';

function splitError(message, status = 400) {
  const err = new Error(message);
  err.status = status;
  return err;
}

export function normalizeSplitEntries(rawSplits) {
  if (!Array.isArray(rawSplits) || rawSplits.length < 2) {
    throw splitError('splits must contain at least 2 entries.', 400);
  }

  const normalized = [];
  for (const item of rawSplits) {
    const amtDollars = parseFiniteNumber(item?.amount);
    const amountCents = amtDollars === null ? null : dollarsToCents(amtDollars);
    if (amtDollars === null || amountCents === 0) {
      throw splitError('Each split amount must be a non-zero finite number.', 400);
    }
    const rawCat = item?.category_id;
    const categoryId = rawCat === null || rawCat === undefined ? null : parseId(rawCat);
    if (rawCat !== null && rawCat !== undefined && categoryId === null) {
      throw splitError('split category_id must be an integer or null.', 400);
    }
    normalized.push({
      amountCents,
      categoryId,
      notes: typeof item?.notes === 'string' ? item.notes : null
    });
  }

  return normalized;
}

export function executeSplitTransaction(database, { householdId, id, splits }) {
  const run = database.transaction(() => {
    const parent = database
      .prepare('SELECT * FROM transactions WHERE id = ? AND household_id = ?')
      .get(id, householdId);
    if (!parent) {
      throw splitError('Transaction not found.', 404);
    }

    for (const s of splits) {
      if (s.categoryId !== null) {
        const cat = database
          .prepare('SELECT id FROM categories WHERE id = ? AND household_id = ?')
          .get(s.categoryId, householdId);
        if (!cat) {
          throw splitError('category_id does not exist in this household.', 400);
        }
      }
    }

    const splitSum = splits.reduce((acc, s) => acc + s.amountCents, 0);
    if (splitSum !== parent.amount) {
      throw splitError('Split amounts must sum to the parent transaction amount.', 400);
    }

    const first = splits[0];
    const sets = ['amount = ?', "updated_at = datetime('now')"];
    const values = [first.amountCents];
    appendUserEditAssignment({
      sets,
      values,
      editColumn: 'edited_category_id',
      sourceColumn: 'edited_category_id_source',
      value: first.categoryId,
      originalValue: parent.category_id,
      existingSource: parent.edited_category_id_source
    });
    if (first.notes !== null) {
      sets.push('notes = ?');
      values.push(first.notes);
    }
    values.push(id, householdId);
    database.prepare(`UPDATE transactions SET ${sets.join(', ')} WHERE id = ? AND household_id = ?`).run(...values);

    const effectiveMerchant = parent.edited_merchant ?? parent.original_merchant;
    const baseExt = parent.external_id || String(parent.id);
    const insertChild = database.prepare(`
      INSERT INTO transactions (
        household_id, account_id, date, amount, original_merchant,
        original_description, category_id, notes, is_transfer, is_ignored,
        source, external_id
      ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, 'manual', ?)
    `);
    const prefix = `Split from #${parent.id}:`;
    const childIds = [];
    for (let i = 1; i < splits.length; i++) {
      const child = splits[i];
      const extId = `${baseExt}_split_${Date.now()}_${i}`;
      const childNoteText = child.notes ?? parent.notes ?? '';
      const desc = childNoteText.startsWith(prefix)
        ? childNoteText.trim()
        : `${prefix} ${childNoteText}`.trim();
      const inserted = insertChild.run(
        householdId,
        parent.account_id,
        parent.date,
        child.amountCents,
        effectiveMerchant,
        desc,
        child.categoryId,
        childNoteText,
        parent.edited_is_transfer ?? parent.is_transfer,
        parent.edited_is_ignored ?? parent.is_ignored,
        extId
      );
      childIds.push(Number(inserted.lastInsertRowid));
    }

    return childIds;
  });

  return run();
}
