-- E2 "Bank needs re-auth" (design/push-notifications/events.md §2.2): when the current re-auth episode began. Set
-- (whole seconds) only when null, cleared only on 'connected'; SyncService.markStatus is its only writer.
ALTER TABLE plaid_items ADD COLUMN reauth_since timestamptz;

UPDATE plaid_items SET reauth_since = date_trunc('second', now()) WHERE status <> 'connected';

-- Banks already broken when this ships: their owners get a settings row and a silent E2 row each, so nothing is sent
-- about them. The period is the instant as Java's Instant.toString() prints whole seconds (NotificationPeriods.reauth).
INSERT INTO notification_settings (person_id)
SELECT DISTINCT user_id FROM plaid_items WHERE reauth_since IS NOT NULL
ON CONFLICT (person_id) DO NOTHING;

INSERT INTO notification_log (person_id, event, ref_id, period, status)
SELECT user_id, 'reauth', id::text, to_char(reauth_since AT TIME ZONE 'UTC', 'YYYY-MM-DD"T"HH24:MI:SS"Z"'), 'silent'
FROM plaid_items WHERE reauth_since IS NOT NULL
ON CONFLICT (person_id, event, ref_id, period) DO NOTHING;
