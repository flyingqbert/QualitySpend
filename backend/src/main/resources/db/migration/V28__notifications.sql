-- Push notifications (design/push-notifications/events.md §3.1, §5; delivery.md §3.2). Everything is per person
-- (person_id = the signed-in users.id, never the family's data owner), and cascades with them.

-- One row per person, created with these defaults on first read. API fields are camelCase twins of these columns.
CREATE TABLE notification_settings (
    person_id               uuid PRIMARY KEY REFERENCES users(id) ON DELETE CASCADE,
    over_budget_enabled     boolean NOT NULL DEFAULT true,
    warn_percent            int CHECK (warn_percent BETWEEN 50 AND 95 AND warn_percent % 5 = 0), -- null: warning off
    reauth_enabled          boolean NOT NULL DEFAULT true,     -- owners only; the API shows a member null
    upcoming_enabled        boolean NOT NULL DEFAULT true,
    upcoming_days_before    int NOT NULL DEFAULT 2 CHECK (upcoming_days_before BETWEEN 0 AND 7),
    upcoming_min_cents      bigint NOT NULL DEFAULT 2500 CHECK (upcoming_min_cents IN (0, 1000, 2500, 5000, 10000, 25000)),
    upcoming_include_weekly boolean NOT NULL DEFAULT false,
    upcoming_time           time NOT NULL DEFAULT '09:00' CHECK (extract(minute FROM upcoming_time) IN (0, 30) AND extract(second FROM upcoming_time) = 0),
    review_digest_enabled   boolean NOT NULL DEFAULT false,
    review_digest_time      time NOT NULL DEFAULT '19:00' CHECK (extract(minute FROM review_digest_time) IN (0, 30) AND extract(second FROM review_digest_time) = 0),
    quiet_hours_enabled     boolean NOT NULL DEFAULT true,
    quiet_start             time NOT NULL DEFAULT '22:00' CHECK (extract(minute FROM quiet_start) IN (0, 30) AND extract(second FROM quiet_start) = 0),
    quiet_end               time NOT NULL DEFAULT '07:00' CHECK (extract(minute FROM quiet_end) IN (0, 30) AND extract(second FROM quiet_end) = 0),
    -- Server only, never in the API (delivery.md §3.2): the per-day claims for E3 / E4 and the digest's "new since".
    upcoming_ran_on         date,
    digest_ran_on           date,
    last_digest_at          timestamptz,
    updated_at              timestamptz NOT NULL DEFAULT now(),
    CHECK (quiet_start <> quiet_end)
);

-- "Never alert" categories. Deleting (or merging away) a category cascades; archiving keeps the row.
CREATE TABLE notification_off_categories (
    person_id   uuid NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    category_id uuid NOT NULL REFERENCES categories(id) ON DELETE CASCADE,
    created_at  timestamptz NOT NULL DEFAULT now(),
    PRIMARY KEY (person_id, category_id)
);
CREATE INDEX notification_off_categories_category ON notification_off_categories (category_id);

-- "Mute for this month": [month] is the first day of the person's month. A past month's row is inert.
CREATE TABLE notification_mutes (
    person_id   uuid NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    category_id uuid NOT NULL REFERENCES categories(id) ON DELETE CASCADE,
    month       date NOT NULL CHECK (extract(day FROM month) = 1),
    created_at  timestamptz NOT NULL DEFAULT now(),
    PRIMARY KEY (person_id, category_id, month)
);
CREATE INDEX notification_mutes_category ON notification_mutes (category_id);

-- Upcoming series whose reminders the person muted, by RecurringDetector.merchantKey (the API speaks series ids,
-- mapped at the edge); key_version re-keys rows at startup like recurring_dismissals, so a key change never un-mutes.
CREATE TABLE notification_muted_series (
    person_id    uuid NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    owner_id     uuid NOT NULL REFERENCES users(id) ON DELETE CASCADE,  -- the family's data owner the series belongs to
    merchant_key text NOT NULL,
    merchant     text NOT NULL,                                         -- display name
    key_version  int  NOT NULL DEFAULT 1,
    created_at   timestamptz NOT NULL DEFAULT now(),
    PRIMARY KEY (person_id, owner_id, merchant_key)
);
CREATE INDEX notification_muted_series_owner ON notification_muted_series (owner_id);

-- One row per decision (events.md §3.1): the key is the dedupe, the status the claim.
CREATE TABLE notification_log (
    person_id    uuid NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    event        text NOT NULL CHECK (event IN ('over_budget', 'budget_warn', 'reauth', 'upcoming', 'review_digest')),
    ref_id       text NOT NULL,  -- category id, plaid item id or merchant key; '' for the digest
    period       text NOT NULL,  -- YYYY-MM (E1), the reauth_since instant (E2), lastChargedOn (E3), local date (E4)
    status       text NOT NULL CHECK (status IN ('pending', 'deferred', 'sent', 'silent', 'dropped', 'failed')),
    send_after   timestamptz,
    claimed_at   timestamptz,
    attempts     int NOT NULL DEFAULT 0,
    sent_at      timestamptz,
    created_at   timestamptz NOT NULL DEFAULT now(),
    batch_id     uuid,       -- the notification the row was sent in (its id is the notification id)
    claim_token  uuid,       -- the claim fence; null when unclaimed
    delivered_to smallint,   -- how many devices FCM accepted
    last_error   text,       -- the last FCM error code; never a token
    PRIMARY KEY (person_id, event, ref_id, period)
);
CREATE INDEX notification_log_due ON notification_log (status, send_after);
CREATE INDEX notification_log_batch ON notification_log (batch_id);
CREATE INDEX notification_log_created ON notification_log (created_at);
