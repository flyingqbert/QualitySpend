-- A retirement person's synced accounts (design/retirement-balances/plan.md §2). One person per account.
-- The linked total is computed when read (RetirementService.load); the person's balance is written only at transitions.
CREATE TABLE retirement_person_accounts (
    person_id  uuid NOT NULL REFERENCES retirement_people(id) ON DELETE CASCADE,
    account_id uuid NOT NULL UNIQUE REFERENCES accounts(id) ON DELETE CASCADE,
    created_at timestamptz NOT NULL DEFAULT now(),
    PRIMARY KEY (person_id, account_id)
);
ALTER TABLE retirement_people
    ADD COLUMN links_released_at timestamptz,
    ADD COLUMN released_kind     text CHECK (released_kind IN ('unlinked', 'moved')),
    ADD COLUMN released_name     text CHECK (char_length(released_name) <= 80),
    -- The stored balance is the last synced total (written at a release or by unticking the last account), so the
    -- projection keeps growing it from balance_updated_at; a typed save turns it off (typed counts as entered today).
    ADD COLUMN balance_synced    boolean NOT NULL DEFAULT false;
-- Plaid's own as-of time for the balance, when the institution sends one; and accounts Plaid stopped listing.
ALTER TABLE accounts
    ADD COLUMN balance_as_of timestamptz,
    ADD COLUMN missing_since timestamptz;
