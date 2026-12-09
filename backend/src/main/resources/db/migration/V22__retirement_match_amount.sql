-- Retirement "Employer adds" can be a fixed amount each month instead of a percent of the contribution. With an
-- amount the cap ("Match stops at", match_up_to_bp) doesn't apply: it's kept, with match_bp, for switching back.
-- The amount counts whatever the person puts in. Existing people stay on percent.
ALTER TABLE retirement_people
    ADD COLUMN match_kind          text   NOT NULL DEFAULT 'percent' CHECK (match_kind IN ('percent', 'amount')),
    ADD COLUMN match_monthly_cents bigint NOT NULL DEFAULT 0 CHECK (match_monthly_cents BETWEEN 0 AND 1000000000);
