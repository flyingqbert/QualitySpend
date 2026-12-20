-- Bills setup (design/bills-setup/plan.md §8): cards the person adds, renames and removes; suggestions; guides seen.

-- The one way two card names are compared (server and backend/dev/import-bills.py): runs of whitespace, non-breaking
-- and other Unicode spaces included, become one space; trimmed; lower-cased by ICU, so the database's own locale
-- doesn't matter. NEVER use it in an index: an ICU upgrade could change its results.
CREATE FUNCTION bill_name_key(name text) RETURNS text
    LANGUAGE sql IMMUTABLE STRICT PARALLEL SAFE
    AS $$
        SELECT lower(btrim(regexp_replace(
            name COLLATE "C", '[ \t\n\v\f\r\u0085\u00A0\u1680\u2000-\u200A\u2028\u2029\u202F\u205F\u3000]+', ' ', 'g'
        )) COLLATE "und-x-icu")
    $$;

ALTER TABLE bill_types
    -- On the screen every month from here on (null: only in months with an amount, or the month after one).
    ADD COLUMN start_month date CHECK (extract(day FROM start_month) = 1),
    -- The first month it's no longer on the screen (null: not removed).
    ADD COLUMN end_month   date CHECK (extract(day FROM end_month) = 1),
    -- The first month label_id counts for (null: every month). Means nothing without a label: deleting a label leaves
    -- it behind, and the next pick sets it.
    ADD COLUMN label_from  date CHECK (extract(day FROM label_from) = 1),
    -- The client's id for the request that added the card, so a retry doesn't add it twice.
    ADD COLUMN create_id   uuid,
    -- What that request did, for a retry's answer: made a new card, or brought an old import back.
    ADD COLUMN create_result text CHECK (create_result IN ('new', 'back')),
    ADD CONSTRAINT bill_types_create_result CHECK ((create_id IS NULL) = (create_result IS NULL)),
    ADD CONSTRAINT bill_types_start_before_end CHECK (start_month < end_month),
    ADD CONSTRAINT bill_types_label_before_end CHECK (label_from < end_month);

CREATE UNIQUE INDEX bill_types_create_id ON bill_types (user_id, create_id) WHERE create_id IS NOT NULL;

-- A removed card keeps its name, so only cards that aren't removed have unique ones. Names differing only by case or
-- spaces are checked by the server with bill_name_key, under its lock (old imports may already have some).
ALTER TABLE bill_types DROP CONSTRAINT bill_types_user_id_name_key;
CREATE UNIQUE INDEX bill_types_live_name ON bill_types (user_id, name) WHERE end_month IS NULL;

-- The cards on the screen this month stay for good; old, finished ones stay hidden. A card is on the screen when it has
-- an amount this month or the one before. A permanent card without an amount adds $0, so no month's totals change.
-- A test can pin the date; production never sets qualityspend.migration_today.
WITH this AS (
    SELECT date_trunc('month', coalesce(
        nullif(current_setting('qualityspend.migration_today', true), '')::date,
        (now() AT TIME ZONE 'America/Chicago')::date
    ))::date AS month
), shown_months AS (
    SELECT month AS m FROM this UNION ALL SELECT (month - interval '1 month')::date FROM this
), withholding_sets AS (
    -- Each of the two months' withholding set: the latest month, up to it, with any withholding entry.
    SELECT w.user_id, sm.m, max(e.month) AS set_month
    FROM shown_months sm
    JOIN bill_entries e ON e.month <= sm.m
    JOIN bill_types w ON w.id = e.type_id AND w.kind = 'withholding'
    GROUP BY w.user_id, sm.m
)
UPDATE bill_types bt SET start_month = this.month FROM this
WHERE (bt.kind = 'bill' AND (
        EXISTS (SELECT 1 FROM bill_entries e JOIN shown_months sm ON sm.m = e.month WHERE e.type_id = bt.id)
        OR EXISTS (
            SELECT 1 FROM transaction_labels tl
            JOIN transactions t ON t.id = tl.transaction_id
            JOIN accounts a ON a.id = t.account_id
            WHERE tl.label_id = bt.label_id AND a.shown AND NOT t.pending
              AND t.date >= (this.month - interval '1 month')::date AND t.date < (this.month + interval '1 month')::date
        )))
   OR (bt.kind = 'withholding' AND EXISTS (
        SELECT 1 FROM withholding_sets ws JOIN bill_entries e ON e.month = ws.set_month
        WHERE ws.user_id = bt.user_id AND e.type_id = bt.id));

-- Suggested bills the household has hidden (or added). The keys are the server's list (BillSuggestions).
CREATE TABLE bill_suggestion_dismissals (
    owner_id       uuid NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    suggestion_key text NOT NULL,
    created_at     timestamptz NOT NULL DEFAULT now(),
    PRIMARY KEY (owner_id, suggestion_key)
);
-- A household that already has cards gets no suggestions.
INSERT INTO bill_suggestion_dismissals (owner_id, suggestion_key)
SELECT DISTINCT bt.user_id, k.key FROM bill_types bt
CROSS JOIN unnest(ARRAY['electricity', 'water', 'gas', 'internet', 'tv', 'phone', 'trash', 'insurance']) AS k(key);

-- Walkthroughs a person has seen (theirs, not the household's: it survives joining and leaving a family).
CREATE TABLE person_guides (
    person_id uuid NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    guide     text NOT NULL,
    seen_at   timestamptz NOT NULL DEFAULT now(),
    PRIMARY KEY (person_id, guide)
);
