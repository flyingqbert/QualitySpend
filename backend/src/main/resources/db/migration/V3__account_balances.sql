-- Balances from Plaid's /accounts/get (cached by Plaid, refreshed on every sync), in integer cents.
-- Credit: balance_current = amount owed, balance_available = credit left, credit_limit = the limit.
-- Any of them can be null when the institution doesn't report it.
ALTER TABLE accounts
    ADD COLUMN balance_current    bigint,
    ADD COLUMN balance_available  bigint,
    ADD COLUMN credit_limit       bigint,
    ADD COLUMN balance_updated_at timestamptz;
