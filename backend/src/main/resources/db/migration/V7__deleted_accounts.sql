-- "Delete account": remembers a deleted sign-in identity for a while, so other devices still holding
-- an older token are signed out instead of silently creating a new, empty account. Signing in again
-- (a newer auth_time) starts a fresh account. Rows older than 30 days are purged on each delete.
CREATE TABLE deleted_accounts (
    firebase_uid  text PRIMARY KEY,
    deleted_at    timestamptz NOT NULL DEFAULT now()
);
