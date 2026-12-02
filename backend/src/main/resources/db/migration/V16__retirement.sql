-- Manual retirement calculator: everything is typed in by hand (no Plaid). The math lives in the shared
-- RetirementMath; the server only stores answers. Rates are basis points, money is cents, months are the
-- 1st of the month.

-- Household-wide assumptions. A row appears the first time they're changed; until then the defaults apply.
CREATE TABLE retirement_settings (
    user_id       uuid PRIMARY KEY REFERENCES users(id) ON DELETE CASCADE,
    roi_before_bp int NOT NULL DEFAULT 700  CHECK (roi_before_bp BETWEEN 0 AND 1500),
    roi_after_bp  int NOT NULL DEFAULT 500  CHECK (roi_after_bp BETWEEN 0 AND 1200),
    tax_rate_bp   int NOT NULL DEFAULT 2800 CHECK (tax_rate_bp BETWEEN 0 AND 9900),
    updated_at    timestamptz NOT NULL DEFAULT now()
);

-- One or two people per user account (position 0 and 1).
CREATE TABLE retirement_people (
    id                 uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    user_id            uuid NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    position           smallint NOT NULL CHECK (position IN (0, 1)),
    name               text NOT NULL CHECK (char_length(name) BETWEEN 1 AND 40),
    birth_month        date NOT NULL CHECK (extract(day FROM birth_month) = 1 AND birth_month >= DATE '1900-01-01'),
    salary_cents       bigint NOT NULL CHECK (salary_cents BETWEEN 0 AND 100000000000),
    contribution_bp    int NOT NULL CHECK (contribution_bp BETWEEN 0 AND 10000),
    -- Employer match: this share of what the person puts in, on contributions up to match_up_to_bp of salary.
    match_bp           int NOT NULL CHECK (match_bp BETWEEN 0 AND 20000),
    match_up_to_bp     int NOT NULL CHECK (match_up_to_bp BETWEEN 0 AND 10000),
    pension_bp         int NOT NULL CHECK (pension_bp BETWEEN 0 AND 10000),
    balance_cents      bigint NOT NULL CHECK (balance_cents BETWEEN 0 AND 100000000000),
    balance_updated_at timestamptz NOT NULL DEFAULT now(),
    -- Stops working (may be in the past). Withdrawals start the month they turn withdrawal_age, never before this.
    stop_work_month    date NOT NULL CHECK (extract(day FROM stop_work_month) = 1 AND stop_work_month >= birth_month),
    withdrawal_age     smallint NOT NULL CHECK (withdrawal_age BETWEEN 1 AND 120),
    retirement_years   smallint NOT NULL CHECK (retirement_years BETWEEN 1 AND 80),
    created_at         timestamptz NOT NULL DEFAULT now(),
    updated_at         timestamptz NOT NULL DEFAULT now(),
    UNIQUE (user_id, position)
);
