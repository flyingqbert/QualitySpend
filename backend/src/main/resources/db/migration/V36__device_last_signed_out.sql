-- A device's last sign-out (by hand or idle), kept when a later sign-in re-admits it and clears revoked_at. A session
-- copied from it before that sign-out carries an older sign-in time, so it stays refused (UserService.touchDevice;
-- design/app-lock/web.md §1.2). Null: never re-admitted. A device signed out right now has it in revoked_at.
ALTER TABLE devices ADD COLUMN last_signed_out_at timestamptz;
