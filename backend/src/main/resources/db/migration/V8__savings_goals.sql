-- Savings goals: money set aside ON PAPER inside a checking/savings account. Nothing moves at the bank.
-- A goal is its own thing, never a category: it isn't in pickers, rules, spending totals or review.

-- The person's time zone (from X-Time-Zone, kept up to date by every request that sends it; the last
-- device to send one wins). Read by the savings job to decide when "the 1st" is, and used for requests
-- that don't send the header. NULL until a client has sent one (UTC then).
ALTER TABLE users ADD COLUMN time_zone text;

CREATE TABLE savings_goals (
    id                  uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    user_id             uuid NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    name                text NOT NULL CHECK (char_length(name) BETWEEN 1 AND 40),
    position            int  NOT NULL,
    goal_cents          bigint NOT NULL CHECK (goal_cents > 0),
    -- The account the money sits in. Removing a bank keeps the goal (and its history); saving pauses
    -- until the person picks another account. Saving also pauses while the account isn't shown.
    account_id          uuid REFERENCES accounts(id) ON DELETE SET NULL,
    contribution_cents  bigint NOT NULL CHECK (contribution_cents > 0),
    -- Paychecks arrive in phase 4 (with their own columns, in their own migration).
    schedule            text NOT NULL DEFAULT 'day_of_month' CHECK (schedule IN ('day_of_month')),
    -- Day of the month 1–28, or 31 = "last day of the month" (clamped to the month's length).
    schedule_day        int  NOT NULL DEFAULT 1 CHECK (schedule_day BETWEEN 1 AND 28 OR schedule_day = 31),
    -- active and reached hold money; paid (phase 3) and completed release it.
    status              text NOT NULL DEFAULT 'active' CHECK (status IN ('active', 'reached', 'paid', 'completed')),
    -- The next scheduled contribution is the first scheduled date on or after schedule_start in a month
    -- after scheduled_through's (the last period the job handled). A goal that goes back to saving gets
    -- schedule_start = today, so missed months aren't caught up.
    schedule_start      date NOT NULL,
    scheduled_through   date,
    created_at          timestamptz NOT NULL DEFAULT now(),
    updated_at          timestamptz NOT NULL DEFAULT now()
);
CREATE INDEX savings_goals_user ON savings_goals(user_id, position);
CREATE INDEX savings_goals_account ON savings_goals(account_id);
CREATE UNIQUE INDEX savings_goals_user_name ON savings_goals(user_id, lower(name));

-- The ledger: a goal's saved amount is the sum of its entries that aren't removed (+ adds, − takes).
CREATE TABLE savings_entries (
    id              uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    goal_id         uuid NOT NULL REFERENCES savings_goals(id) ON DELETE CASCADE,
    kind            text NOT NULL CHECK (kind IN ('scheduled', 'one_time', 'withdrawal', 'paid')),
    amount_cents    bigint NOT NULL,
    on_date         date NOT NULL,
    -- For "paid" (phase 3): the purchase paid from this goal. A purchase is paid from one goal at most
    -- (removed entries don't count, so a purchase can be paid again after its entry is removed).
    transaction_id  uuid REFERENCES transactions(id) ON DELETE SET NULL,
    note            text CHECK (note IS NULL OR char_length(note) <= 200),
    -- For "scheduled": the period it covers, so a re-run of the job never counts a period twice.
    -- Day of the month: the month ("2026-12"). Paychecks (phase 4) must key on something that never
    -- changes: a posted transaction's id, never a pending one's (pending ids disappear when it posts).
    period_key      text,
    -- "Remove this entry" (undoable): the row stays, so a removed scheduled month is never set aside
    -- again (its period_key is still taken) and the removal can be undone.
    removed_at      timestamptz,
    created_at      timestamptz NOT NULL DEFAULT now(),
    UNIQUE (goal_id, period_key),
    CHECK ((kind IN ('scheduled', 'one_time') AND amount_cents > 0) OR (kind IN ('withdrawal', 'paid') AND amount_cents < 0)),
    CHECK ((kind = 'scheduled') = (period_key IS NOT NULL)),
    CHECK (transaction_id IS NULL OR kind = 'paid')
);
CREATE INDEX savings_entries_goal ON savings_entries(goal_id, on_date DESC, created_at DESC);
CREATE UNIQUE INDEX savings_entries_transaction ON savings_entries(transaction_id) WHERE transaction_id IS NOT NULL AND removed_at IS NULL;
