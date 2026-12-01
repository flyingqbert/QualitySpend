-- Set once the recurring detector has given a transaction the "Recurring" label, so it never adds it
-- again: removing the label by hand sticks. Carried from a pending charge to its posted version.
ALTER TABLE transactions ADD COLUMN recurring_tagged boolean NOT NULL DEFAULT false;
