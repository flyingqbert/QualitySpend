-- "Pause saving": the job sets nothing aside (no scheduled or paycheck contributions, no increases) until the person
-- resumes, which restarts the schedule from that day (no catch-up). Only goals with Auto save on can be paused.
ALTER TABLE savings_goals ADD COLUMN paused boolean NOT NULL DEFAULT false;
ALTER TABLE savings_goals ADD CONSTRAINT savings_goals_paused CHECK (NOT paused OR auto_save);
