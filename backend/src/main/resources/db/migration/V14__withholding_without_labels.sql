-- Withholding (money held back for later in the month) is set by the person and carries to the next month; it's
-- never filled in from labeled transactions, so withholding cards have no label.
UPDATE bill_types SET label_id = NULL WHERE kind = 'withholding';
ALTER TABLE bill_types ADD CONSTRAINT bill_types_label_bill_only CHECK (kind = 'bill' OR label_id IS NULL);
