-- Within a day the bank lists charges in the order Plaid sends them (checked against the real card, 2026-12-12):
-- lowest bank_order on top. The index follows the list's order (date newest first, then bank_order ascending).
DROP INDEX transactions_user_date;
CREATE INDEX transactions_user_date ON transactions(user_id, date DESC, bank_order ASC, id DESC);
