-- Match the bank's list: `date` becomes the day of the purchase (Plaid's authorized_date) when the bank reports one,
-- with the day it posted kept in posted_date; bank_order keeps Plaid's order (oldest first per account) so within a day the newest is on top.
-- Existing rows get both on each item's next sync, which re-reads the history once (dates_backfilled).
ALTER TABLE transactions ADD COLUMN posted_date date;
ALTER TABLE transactions ADD COLUMN bank_order bigint NOT NULL DEFAULT 0;
CREATE SEQUENCE transactions_bank_order;
ALTER TABLE plaid_items ADD COLUMN dates_backfilled boolean NOT NULL DEFAULT false;
-- Linked from now on: nothing to backfill.
ALTER TABLE plaid_items ALTER COLUMN dates_backfilled SET DEFAULT true;

DROP INDEX transactions_user_date;
CREATE INDEX transactions_user_date ON transactions(user_id, date DESC, bank_order DESC, id DESC);
