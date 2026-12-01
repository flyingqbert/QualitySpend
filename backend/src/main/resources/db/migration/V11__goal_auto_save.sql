-- "Auto save" off: the goal only grows by what's added by hand (a bonus, a gift). The job sets nothing aside, so it has
-- no amount, paycheck schedule or auto increase; contribution_cents keeps the last amount for turning it back on (0 if never set).
ALTER TABLE savings_goals ADD COLUMN auto_save boolean NOT NULL DEFAULT true;
ALTER TABLE savings_goals DROP CONSTRAINT savings_goals_contribution_cents_check;
ALTER TABLE savings_goals ADD CONSTRAINT savings_goals_contribution_cents_check CHECK (contribution_cents >= 0 AND (NOT auto_save OR contribution_cents > 0));
ALTER TABLE savings_goals ADD CONSTRAINT savings_goals_auto_save CHECK (auto_save OR (schedule = 'day_of_month' AND increase_kind IS NULL));
