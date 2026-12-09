-- Retirement "Puts in" can be a fixed amount each month instead of a percent of salary. Monthly, not per paycheck:
-- the calculator only stores a yearly salary (no pay schedule), and months convert exactly (x 12). Both values are
-- kept, so switching back restores the other one. Existing people stay on percent.
ALTER TABLE retirement_people
    ADD COLUMN contribution_kind          text   NOT NULL DEFAULT 'percent' CHECK (contribution_kind IN ('percent', 'amount')),
    ADD COLUMN contribution_monthly_cents bigint NOT NULL DEFAULT 0 CHECK (contribution_monthly_cents BETWEEN 0 AND 1000000000);
