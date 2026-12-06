-- Family accounts. The family's data stays owned by the owner's users.id (the "data owner"); no existing table
-- changes. A user with no family_members row owns their own data; with one, they see and edit owner_id's data.

CREATE TABLE family_members (
    member_id  uuid PRIMARY KEY REFERENCES users(id) ON DELETE CASCADE,
    owner_id   uuid NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    joined_at  timestamptz NOT NULL DEFAULT now(),
    CHECK (member_id <> owner_id)
);
CREATE INDEX family_members_owner ON family_members (owner_id);

-- An invite names the invitee's email; the code (8 chars, shown ABCD-EFGH) only works for that verified email and
-- is returned once at creation: only its SHA-256 (hex) is stored. Re-inviting an email replaces its pending invite.
CREATE TABLE family_invites (
    id          uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    owner_id    uuid NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    email       text NOT NULL CHECK (email = lower(email) AND char_length(email) BETWEEN 3 AND 320),
    code_hash   text NOT NULL UNIQUE,
    created_at  timestamptz NOT NULL DEFAULT now(),
    expires_at  timestamptz NOT NULL,
    used_at     timestamptz,
    used_by     uuid REFERENCES users(id) ON DELETE SET NULL
);
CREATE UNIQUE INDEX family_invites_pending ON family_invites (owner_id, email) WHERE used_at IS NULL;
-- Sign-up ("may this verified email create an account?") looks invites up by email.
CREATE INDEX family_invites_email ON family_invites (email) WHERE used_at IS NULL;
