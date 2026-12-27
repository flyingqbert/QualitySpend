-- Balance alerts (design/balance-alerts/plan.md §8): E5 Near credit limit and E6 Low balance.

-- Levels are per account and belong to the household (set by the owner). The allowed values are shared
-- BalanceAlertLevels' (a backend test checks these CHECKs against it). Null = Off.
ALTER TABLE accounts
    ADD COLUMN credit_alert_percent smallint
        CHECK (credit_alert_percent BETWEEN 50 AND 95 AND credit_alert_percent % 5 = 0),
    ADD COLUMN low_balance_cents bigint
        CHECK (low_balance_cents BETWEEN 1 AND 100000000),
    -- When the current episode began (whole seconds), like plaid_items.reauth_since. Written only by
    -- BalanceAlertEpisodes.recompute, under the item's sync lock.
    ADD COLUMN credit_alert_since timestamptz,
    ADD COLUMN low_balance_since timestamptz,
    -- Null = this account hasn't been looked at yet: its first sync-mode look is a silent baseline (no default on
    -- purpose, so shipping V34, a first link and a relinked bank's new account ids all start silent).
    ADD COLUMN alerts_checked_at timestamptz,
    -- Plaid's balances.iso_currency_code, written by upsertAccounts. Null counts as USD (Plaid omits it for some
    -- institutions); any other value is never evaluated for alerts.
    ADD COLUMN iso_currency_code text;

-- A plain level default, no balance math (and no episode backfill: each account's first look is its baseline).
UPDATE accounts SET credit_alert_percent = 90 WHERE type = 'credit';

ALTER TABLE notification_log DROP CONSTRAINT notification_log_event_check;
ALTER TABLE notification_log ADD CONSTRAINT notification_log_event_check
    CHECK (event IN ('over_budget', 'budget_warn', 'reauth', 'upcoming', 'review_digest', 'credit_limit', 'low_balance'));

ALTER TABLE notification_settings
    ADD COLUMN credit_limit_enabled boolean NOT NULL DEFAULT true,
    ADD COLUMN low_balance_enabled  boolean NOT NULL DEFAULT true;
