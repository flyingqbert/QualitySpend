-- "Show in QualitySpend": a hidden account keeps syncing, but its transactions are left out of
-- the transaction list, review queue, Overview, budgets and rule "apply to past".
ALTER TABLE accounts ADD COLUMN hidden boolean NOT NULL DEFAULT false;
