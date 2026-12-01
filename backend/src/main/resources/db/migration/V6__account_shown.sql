-- "Show in QualitySpend" as a positive flag, named like the switch and like in_overview.
ALTER TABLE accounts ADD COLUMN shown boolean NOT NULL DEFAULT true;
UPDATE accounts SET shown = NOT hidden;
ALTER TABLE accounts DROP COLUMN hidden;
