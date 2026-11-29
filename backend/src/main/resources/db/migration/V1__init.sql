-- QualitySpend initial schema.
-- Everything a person sees belongs to their user account, never to a device,
-- so every phone, tablet and browser signed in to the account sees the same data.

CREATE TABLE users (
    id            uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    firebase_uid  text NOT NULL UNIQUE,
    email         text,
    display_name  text,
    created_at    timestamptz NOT NULL DEFAULT now()
);

-- One row per signed-in device, so a single device can be signed out on its own
-- (Firebase can only revoke all of a user's sessions at once).
CREATE TABLE devices (
    id                uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    user_id           uuid NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    client_device_id  text NOT NULL,
    display_name      text NOT NULL,
    platform          text NOT NULL,
    created_at        timestamptz NOT NULL DEFAULT now(),
    last_active_at    timestamptz NOT NULL DEFAULT now(),
    revoked_at        timestamptz,
    UNIQUE (user_id, client_device_id)
);

-- One row per bank login linked through Plaid (a Plaid "Item").
-- The access token is encrypted and never leaves the server.
CREATE TABLE plaid_items (
    id                uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    user_id           uuid NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    plaid_item_id     text NOT NULL UNIQUE,
    access_token_enc  bytea NOT NULL,
    institution_id    text,
    institution_name  text,
    status            text NOT NULL DEFAULT 'connected'
                      CHECK (status IN ('connected', 'login_required', 'pending_disconnect')),
    sync_cursor       text,
    history_ready     boolean NOT NULL DEFAULT false,
    last_synced_at    timestamptz,
    created_at        timestamptz NOT NULL DEFAULT now()
);
CREATE INDEX plaid_items_user ON plaid_items(user_id);

CREATE TABLE accounts (
    id                uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    user_id           uuid NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    item_id           uuid NOT NULL REFERENCES plaid_items(id) ON DELETE CASCADE,
    plaid_account_id  text NOT NULL UNIQUE,
    name              text NOT NULL,
    mask              text,
    type              text NOT NULL,
    subtype           text
);
CREATE INDEX accounts_user ON accounts(user_id);

CREATE TABLE categories (
    id                    uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    user_id               uuid NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    name                  text NOT NULL,
    position              int  NOT NULL,
    -- Default budget for every month; NULL = "No budget (track only)".
    monthly_budget_cents  bigint CHECK (monthly_budget_cents IS NULL OR monthly_budget_cents >= 0),
    rollover              boolean NOT NULL DEFAULT false,
    archived              boolean NOT NULL DEFAULT false,
    -- "Uncategorized" is not a row: it is a transaction whose category_id is NULL.
    -- Set on the starter categories so Plaid's categories can be mapped onto them.
    default_key           text,
    created_at            timestamptz NOT NULL DEFAULT now()
);
CREATE UNIQUE INDEX categories_user_name ON categories(user_id, lower(name));

-- Per-month budget overrides. A category with no row for a month uses monthly_budget_cents.
CREATE TABLE budgets (
    category_id   uuid NOT NULL REFERENCES categories(id) ON DELETE CASCADE,
    month         date NOT NULL CHECK (extract(day FROM month) = 1),
    amount_cents  bigint CHECK (amount_cents IS NULL OR amount_cents >= 0),
    PRIMARY KEY (category_id, month)
);

CREATE TABLE labels (
    id       uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    user_id  uuid NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    name     text NOT NULL
);
CREATE UNIQUE INDEX labels_user_name ON labels(user_id, lower(name));

CREATE TABLE rules (
    id           uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    user_id      uuid NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    field        text NOT NULL CHECK (field IN ('merchant', 'amount', 'account', 'plaid_category')),
    op           text NOT NULL CHECK (op IN ('contains', 'is', 'starts_with', 'gt', 'lt')),
    value        text NOT NULL,
    category_id  uuid REFERENCES categories(id) ON DELETE SET NULL,
    position     int  NOT NULL,
    enabled      boolean NOT NULL DEFAULT true,
    created_at   timestamptz NOT NULL DEFAULT now()
);
CREATE INDEX rules_user ON rules(user_id, position);

CREATE TABLE rule_labels (
    rule_id   uuid NOT NULL REFERENCES rules(id) ON DELETE CASCADE,
    label_id  uuid NOT NULL REFERENCES labels(id) ON DELETE CASCADE,
    PRIMARY KEY (rule_id, label_id)
);

CREATE TABLE transactions (
    id                       uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    user_id                  uuid NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    account_id               uuid NOT NULL REFERENCES accounts(id) ON DELETE CASCADE,
    -- Unique, so re-running a sync never creates duplicates.
    plaid_txn_id             text NOT NULL UNIQUE,
    -- When a pending charge posts, Plaid sends a new transaction pointing back at the pending one.
    pending_txn_id           text,
    date                     date NOT NULL,
    merchant                 text NOT NULL,
    amount_cents             bigint NOT NULL,
    pending                  boolean NOT NULL DEFAULT false,
    plaid_category_primary   text,
    plaid_category_detailed  text,
    category_id              uuid REFERENCES categories(id) ON DELETE SET NULL,
    category_source          text NOT NULL DEFAULT 'none'
                             CHECK (category_source IN ('plaid', 'rule', 'manual', 'none')),
    rule_id                  uuid REFERENCES rules(id) ON DELETE SET NULL,
    -- Not spending: card payments, transfers, income. Left out of budgets and review.
    excluded                 boolean NOT NULL DEFAULT false,
    needs_review             boolean NOT NULL DEFAULT true,
    reviewed_at              timestamptz,
    note                     text,
    created_at               timestamptz NOT NULL DEFAULT now(),
    updated_at               timestamptz NOT NULL DEFAULT now()
);
CREATE INDEX transactions_user_date ON transactions(user_id, date DESC, id DESC);
CREATE INDEX transactions_category ON transactions(category_id);

CREATE TABLE transaction_labels (
    transaction_id  uuid NOT NULL REFERENCES transactions(id) ON DELETE CASCADE,
    label_id        uuid NOT NULL REFERENCES labels(id) ON DELETE CASCADE,
    PRIMARY KEY (transaction_id, label_id)
);

-- A split transaction is budgeted by its split lines instead of its own category.
CREATE TABLE splits (
    id              uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    transaction_id  uuid NOT NULL REFERENCES transactions(id) ON DELETE CASCADE,
    category_id     uuid NOT NULL REFERENCES categories(id) ON DELETE CASCADE,
    amount_cents    bigint NOT NULL
);
CREATE INDEX splits_transaction ON splits(transaction_id);
