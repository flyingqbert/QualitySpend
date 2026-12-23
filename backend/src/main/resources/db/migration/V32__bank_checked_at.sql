-- When Plaid last pulled this item's transactions from the bank (/item/get status.transactions.last_successful_update),
-- read on every sync. Apps show it instead of our own last_synced_at, which only says when we last asked Plaid.
ALTER TABLE plaid_items ADD COLUMN bank_checked_at TIMESTAMPTZ;
