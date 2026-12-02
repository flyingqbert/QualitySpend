-- Amounts typed in the app (a bill being paid) are "manual": a posted transaction with the card's label replaces
-- them. Imported sheet entries stay as they are (manual = false) and keep winning in their months.
ALTER TABLE bill_entries ADD COLUMN manual boolean NOT NULL DEFAULT false;
