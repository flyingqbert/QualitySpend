-- 529 projection inputs, one plan per 529 account (design/529-projection/projection.md §7.3). The math lives in the
-- shared Plan529Math; the server only stores the inputs. The draw start's range (relative to this month) is time
-- dependent, so it's checked in the service, not here. Only 529 accounts get a row (service-level too).
CREATE TABLE account_529_plans (
    account_id                 uuid PRIMARY KEY REFERENCES accounts(id) ON DELETE CASCADE,
    growth_bp                  int      NOT NULL CHECK (growth_bp BETWEEN 0 AND 1200 AND growth_bp % 50 = 0),
    monthly_contribution_cents bigint   NOT NULL CHECK (monthly_contribution_cents BETWEEN 0 AND 10000000),
    draw_start_month           char(7)  NOT NULL CHECK (draw_start_month ~ '^[0-9]{4}-(0[1-9]|1[0-2])$'),
    draw_years                 smallint NOT NULL CHECK (draw_years BETWEEN 1 AND 10),
    updated_at                 timestamptz NOT NULL DEFAULT now()
);
