-- Savings goals, phase 4: saving on paychecks, and auto increase.

-- A goal saves on a day of the month (schedule_day) or on paychecks (every Nth posted deposit from one payer
-- into the goal's account).
ALTER TABLE savings_goals DROP CONSTRAINT savings_goals_schedule_check;
ALTER TABLE savings_goals ADD CONSTRAINT savings_goals_schedule_check CHECK (schedule IN ('day_of_month', 'paycheck'));

ALTER TABLE savings_goals
    -- The payer: RecurringDetector.merchantKey of its deposits' merchant ("acme corp payroll"); the name is how it reads.
    ADD COLUMN paycheck_payer        text CHECK (paycheck_payer IS NULL OR char_length(paycheck_payer) BETWEEN 1 AND 200),
    ADD COLUMN paycheck_payer_name   text CHECK (paycheck_payer_name IS NULL OR char_length(paycheck_payer_name) BETWEEN 1 AND 200),
    -- 1 = every paycheck, 2 = every other… The first paycheck counted saves, then every Nth after it.
    ADD COLUMN paycheck_every        int NOT NULL DEFAULT 1 CHECK (paycheck_every BETWEEN 1 AND 26),
    -- Paychecks counted since the schedule (re)started; reset when the payer or "every" changes.
    ADD COLUMN paychecks_counted     int NOT NULL DEFAULT 0 CHECK (paychecks_counted >= 0),
    -- The payer's latest posted deposit and usual gap (days), for the apps' expected next paycheck. NULL = not known.
    ADD COLUMN paycheck_last_on      date,
    ADD COLUMN paycheck_cadence_days int CHECK (paycheck_cadence_days IS NULL OR paycheck_cadence_days > 0),
    -- Auto increase: percent (value in basis points, at most 100%) or amount (value in cents, at most $10M), every N
    -- months. The job raises contribution_cents on next_increase_on and moves it to the next increase_anchor + k ×
    -- every_months (anchored, so the 31st doesn't drift to the 28th); increases that fall due while the goal isn't
    -- saving (reached, completed, paused: before schedule_start) are skipped, not caught up.
    ADD COLUMN increase_kind         text CHECK (increase_kind IN ('percent', 'amount')),
    ADD COLUMN increase_value        bigint,
    ADD COLUMN increase_every_months int,
    ADD COLUMN next_increase_on      date,
    ADD COLUMN increase_anchor       date,
    ADD CONSTRAINT savings_goals_paycheck CHECK (
        (schedule = 'paycheck') = (paycheck_payer IS NOT NULL) AND (paycheck_payer IS NULL) = (paycheck_payer_name IS NULL)
    ),
    ADD CONSTRAINT savings_goals_increase CHECK (
        (increase_kind IS NULL AND increase_value IS NULL AND increase_every_months IS NULL AND next_increase_on IS NULL
            AND increase_anchor IS NULL)
        OR (increase_kind IS NOT NULL AND increase_value > 0 AND increase_every_months >= 1 AND next_increase_on IS NOT NULL
            AND increase_anchor IS NOT NULL
            AND (increase_kind <> 'percent' OR increase_value <= 10000)
            AND (increase_kind <> 'amount' OR increase_value <= 1000000000))
    );

-- A scheduled line set aside on a paycheck (its period_key is that deposit's id) rather than a month.
ALTER TABLE savings_entries ADD COLUMN from_paycheck boolean NOT NULL DEFAULT false,
    ADD CONSTRAINT savings_entries_from_paycheck CHECK (NOT from_paycheck OR kind = 'scheduled');

-- Paychecks a goal has counted (whether or not they set money aside), so a re-run never counts one twice.
-- Only posted deposits: a pending deposit's id goes away when it posts. No foreign key: when the bank removes a counted
-- deposit, the sync removes its row here first, soft-removes its contribution and steps paychecks_counted back
-- (releasePaychecks), so a deposit the bank re-sends under a new id counts once.
CREATE TABLE savings_paychecks (
    goal_id        uuid NOT NULL REFERENCES savings_goals(id) ON DELETE CASCADE,
    transaction_id uuid NOT NULL,
    on_date        date NOT NULL,
    created_at     timestamptz NOT NULL DEFAULT now(),
    PRIMARY KEY (goal_id, transaction_id)
);

-- The paycheck job's lookup: an account's posted deposits by date.
CREATE INDEX transactions_account_deposits ON transactions(account_id, date) WHERE amount_cents < 0 AND NOT pending;
