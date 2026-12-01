-- credit_limit_manual: a credit limit the person typed in, for banks that don't report one to Plaid
-- (cents; syncs never touch it). in_overview: off = the account's transactions stay in Transactions
-- (search, filters, review) but are left out of Overview and budget totals.
ALTER TABLE accounts
    ADD COLUMN credit_limit_manual bigint CHECK (credit_limit_manual > 0),
    ADD COLUMN in_overview         boolean NOT NULL DEFAULT true;
