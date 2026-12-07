-- Bank logos (design/bank-logos/plan.md §6.1): Plaid's public institution metadata, cached once per institution.
-- Not user-owned: shared across users, no link to who banks there, so never deleted with a connection or an account.
-- No FK from plaid_items: an item can exist before its institution row, and its institution_id can be null.
CREATE TABLE institutions (
    institution_id TEXT PRIMARY KEY,            -- Plaid's ins_… (plaid_items.institution_id)
    logo_png       BYTEA,                       -- null = Plaid has no logo (or it failed validation)
    logo_version   TEXT,                        -- first 16 hex of sha256(logo_png); null iff logo_png null
    primary_color  TEXT,                        -- '#RRGGBB' or null
    fetch_status   TEXT NOT NULL CHECK (fetch_status IN ('ok', 'none', 'failed')),
    fetched_at     TIMESTAMPTZ NOT NULL,
    attempts       INT NOT NULL DEFAULT 0,      -- consecutive failures
    next_fetch_at  TIMESTAMPTZ NOT NULL,
    CHECK ((logo_png IS NULL) = (logo_version IS NULL))
);
