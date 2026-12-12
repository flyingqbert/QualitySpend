-- Upcoming › "Not recurring": merchants the family hid from Upcoming. A hide flag only: labels are untouched, and the
-- Recurring tagger skips these merchants for new charges until they're brought back (or a charge is labeled
-- Recurring by hand). Keyed by RecurringDetector.merchantKey; key_version re-keys rows when that normalization
-- changes (RecurringDismissals.rekey at startup).
CREATE TABLE recurring_dismissals (
  owner_id     uuid NOT NULL REFERENCES users(id) ON DELETE CASCADE,   -- the family's data owner, never the acting member
  merchant_key text NOT NULL,                                          -- RecurringDetector.merchantKey
  merchant     text NOT NULL,                                          -- display name (newest spelling when hidden)
  key_version  int  NOT NULL DEFAULT 1,
  dismissed_by uuid REFERENCES users(id) ON DELETE SET NULL,          -- who tapped it (audit only)
  created_at   timestamptz NOT NULL DEFAULT now(),
  PRIMARY KEY (owner_id, merchant_key)
);
