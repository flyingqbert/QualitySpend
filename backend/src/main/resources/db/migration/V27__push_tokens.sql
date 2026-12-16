-- Push notifications (design/push-notifications/delivery.md §4): a device's FCM registration token lives on its
-- devices row. Every sign-out path clears it in the same statement; the partial unique index means a token belongs
-- to at most one device row at a time (registering it on another row moves it there).
ALTER TABLE devices
    ADD COLUMN push_token text,
    ADD COLUMN push_token_updated_at timestamptz;
CREATE UNIQUE INDEX devices_push_token ON devices (push_token) WHERE push_token IS NOT NULL;
