-- =============================================================================
-- 039_loan_profiles.sql
-- =============================================================================
-- Adds generalized custom loan profiles (standard monthly, annual balance
-- reset, 0% interest, daily simple, fixed/manual) and a deterministic payment
-- ledger linking external funding-account transactions or manual/extra payments
-- to loan/mortgage accounts.
-- =============================================================================

CREATE TABLE loan_profiles (
  id                               INTEGER PRIMARY KEY AUTOINCREMENT,
  household_id                     INTEGER NOT NULL,
  account_id                       INTEGER NOT NULL,
  interest_mode                    TEXT NOT NULL DEFAULT 'standard_monthly'
    CHECK (interest_mode IN ('standard_monthly', 'annual_reset', 'zero_interest', 'daily_simple', 'fixed_manual')),
  opening_balance                  INTEGER NOT NULL DEFAULT 0 CHECK (opening_balance >= 0),
  start_date                       TEXT NOT NULL
    CHECK (start_date GLOB '[0-9][0-9][0-9][0-9]-[0-9][0-9]-[0-9][0-9]'),
  apr_bps                          INTEGER NOT NULL DEFAULT 0 CHECK (apr_bps >= 0 AND apr_bps <= 100000),
  reset_month                      INTEGER NOT NULL DEFAULT 1 CHECK (reset_month >= 1 AND reset_month <= 12),
  scheduled_payment                INTEGER NOT NULL DEFAULT 0 CHECK (scheduled_payment >= 0),
  payment_day_of_month             INTEGER CHECK (payment_day_of_month IS NULL OR (payment_day_of_month >= 1 AND payment_day_of_month <= 31)),
  escrow_portion                   INTEGER NOT NULL DEFAULT 0 CHECK (escrow_portion >= 0),
  lender_name                      TEXT,
  term_months                      INTEGER CHECK (term_months IS NULL OR term_months > 0),
  auto_apply_pending               INTEGER NOT NULL DEFAULT 0 CHECK (auto_apply_pending IN (0, 1)),
  managed_rule_id                  INTEGER REFERENCES rules(id) ON DELETE SET NULL,
  annual_reset_overrides_json      TEXT NOT NULL DEFAULT '{}',
  linked_housing_upcoming_ids_json TEXT NOT NULL DEFAULT '[]',
  notes                            TEXT,
  created_at                       TEXT NOT NULL DEFAULT (datetime('now')),
  updated_at                       TEXT NOT NULL DEFAULT (datetime('now')),
  UNIQUE(household_id, account_id),
  FOREIGN KEY (household_id) REFERENCES households(id) ON DELETE CASCADE,
  FOREIGN KEY (account_id) REFERENCES accounts(id) ON DELETE CASCADE
);

CREATE INDEX idx_loan_profiles_household_account
  ON loan_profiles(household_id, account_id);

CREATE TABLE loan_payment_entries (
  id                    INTEGER PRIMARY KEY AUTOINCREMENT,
  household_id          INTEGER NOT NULL,
  loan_account_id       INTEGER NOT NULL,
  source_transaction_id INTEGER REFERENCES transactions(id) ON DELETE CASCADE,
  status                TEXT NOT NULL DEFAULT 'applied'
    CHECK (status IN ('applied', 'unlinked')),
  payment_kind          TEXT NOT NULL DEFAULT 'regular'
    CHECK (payment_kind IN ('regular', 'extra_principal')),
  match_source          TEXT NOT NULL DEFAULT 'user',
  payment_date          TEXT NOT NULL
    CHECK (payment_date GLOB '[0-9][0-9][0-9][0-9]-[0-9][0-9]-[0-9][0-9]'),
  total_paid            INTEGER NOT NULL DEFAULT 0 CHECK (total_paid >= 0),
  principal_cents       INTEGER NOT NULL DEFAULT 0 CHECK (principal_cents >= 0),
  interest_cents        INTEGER NOT NULL DEFAULT 0 CHECK (interest_cents >= 0),
  escrow_cents          INTEGER NOT NULL DEFAULT 0 CHECK (escrow_cents >= 0),
  balance_after_cents   INTEGER NOT NULL DEFAULT 0 CHECK (balance_after_cents >= 0),
  is_user_override      INTEGER NOT NULL DEFAULT 0 CHECK (is_user_override IN (0, 1)),
  notes                 TEXT,
  created_at            TEXT NOT NULL DEFAULT (datetime('now')),
  updated_at            TEXT NOT NULL DEFAULT (datetime('now')),
  FOREIGN KEY (household_id) REFERENCES households(id) ON DELETE CASCADE,
  FOREIGN KEY (loan_account_id) REFERENCES accounts(id) ON DELETE CASCADE
);

CREATE INDEX idx_loan_payment_entries_loan
  ON loan_payment_entries(household_id, loan_account_id, payment_date, id);

CREATE INDEX idx_loan_payment_entries_source_txn
  ON loan_payment_entries(household_id, source_transaction_id)
  WHERE source_transaction_id IS NOT NULL;

CREATE UNIQUE INDEX idx_loan_payment_entries_unique_txn
  ON loan_payment_entries(household_id, loan_account_id, source_transaction_id)
  WHERE source_transaction_id IS NOT NULL;
