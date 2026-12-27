# Running QualitySpend on Google Cloud

How it's built and why: `deploy/PLAN.md`. This file is the runbook. Run everything from the repo root.

| Piece | Where | Notes |
|---|---|---|
| Website | Firebase Hosting, https://qualityspend.web.app | sends `/v1/**` and `/webhooks/**` to Cloud Run |
| API | Cloud Run `qualityspend-api` (us-central1) | scales to zero; the first request after a quiet spell takes ~10 s |
| Database | Cloud SQL `qualityspend-db` (Postgres 16) | daily backups at 08:00 UTC, 7 kept; deletion protection on |
| Background work | Cloud Tasks `plaid-sync`; Scheduler `savings-run` (hourly), `plaid-webhooks` (monthly), `retirement-refresh` (daily, 06:00 Central) | both call `/internal/` with qs-tasks' OIDC token |
| Secrets | Secret Manager `plaid-secret`, `token-encryption-key`, `database-password` | read by Cloud Run only |
| Android | `./gradlew :android:app:installCloud` | debug-signed build on the production API |

## Deploy

```bash
./deploy/deploy-backend.sh     # builds with Cloud Build, rolls out a new revision; Flyway migrations run on start
./deploy/deploy-web.sh         # checks, builds, CSP checks, publishes; CHANNEL=name for a 7-day preview instead
```
Settings (env vars, secrets, sizes, IAM, Scheduler jobs) live in `./deploy/setup.sh`; rerun it after changing them.
Alerts live in `./deploy/alerts.sh`.

**Push notifications:** the API ran with push `off` until the dark launch (design/push-notifications N2). Before
setting `PUSH_SENDER` to anything else, the `notifications-tick` Cloud Scheduler job (every 5 minutes →
`/internal/notifications/tick`) must exist. `setup.sh` creates it and sets `NOTIFICATIONS_TICK_SCHEDULED=true` together
with it. Without that flag the API refuses to start with push on, because nothing else releases or retries notifications.

**Dark launch (N2):** `setup.sh` sets `PUSH_SENDER=log` and `PUSH_DARK_LAUNCH=true`: every notification is decided,
logged (type and ids only, never titles or amounts) and marked sent, but nothing goes to a phone. Order: deploy an API with N1
(`./deploy/deploy-backend.sh`) first, then `./deploy/setup.sh` (an older image has no tick route, so the job would log a
Scheduler ERROR every 5 minutes), then `./deploy/alerts.sh` for the tick alert. Install the `cloud` build; its first token
registration writes the baselines. Watch a week of it:
`gcloud logging read 'jsonPayload.message:"Notification"' --freshness=1d --limit 100`.

**Real sends (N3):** `FcmPushSender` calls FCM HTTP v1 (`fcm.googleapis.com`, enabled by `setup.sh`) as `qs-api`, which
`setup.sh` gives a custom role `qsFcmSend` with only `cloudmessaging.messages.create` (no key file, no secret). To switch:
deploy an API with N3 first, then in `setup.sh` set `PUSH_SENDER: "fcm"`, delete `PUSH_DARK_LAUNCH`, and rerun it. In
production the API only starts with `fcm`, or `log` with `PUSH_DARK_LAUNCH=true`, so a forgotten setting fails the deploy
instead of silently sending nothing; an explicit `off` also starts. Two ways back: `log` + `PUSH_DARK_LAUNCH: "true"`
keeps deciding and logging every notification (nothing sent); `PUSH_SENDER: "off"` is the kill switch and stops
everything (nothing evaluated, logged or sent; then pause the `notifications-tick` job, or the tick alert fires). Watch sends: `gcloud logging read 'jsonPayload.message:"FCM" OR
jsonPayload.message:"Notification batch"' --freshness=1d --limit 100` (dead tokens are cleared and logged as INFO; a
refused credential, a missing APNs key or a rejected payload is an ERROR, which the email policy picks up).

After a deploy that touches the API, do the smoke check below. Migrations must stay compatible with the previous
revision (add columns, don't rename or drop in the same release), or a rollback breaks.

## Roll back

**API** (seconds; the image and its settings are kept per revision):
```bash
gcloud run revisions list --service qualityspend-api --region us-central1 --limit 5
gcloud run services update-traffic qualityspend-api --region us-central1 --to-revisions REVISION_NAME=100
```
While traffic is pinned to a revision, new deploys get none. Undo the pin once a fix ships:
```bash
gcloud run services update-traffic qualityspend-api --region us-central1 --to-latest
```

**Website**: Firebase console → Hosting → Release history → ⋮ → Roll back. Or from the CLI, with the version id
from the release history:
```bash
cd web && pnpm exec firebase hosting:clone qualityspend@VERSION_ID qualityspend:live
```

## Back up and restore the database

Take a backup on demand before anything risky (a big migration, a data fix):
```bash
gcloud sql backups create --instance qualityspend-db --description "before <what>"
gcloud sql backups list --instance qualityspend-db --limit 10
```
Restore **overwrites everything** in the instance and takes it offline for a few minutes:
```bash
gcloud sql backups restore BACKUP_ID --restore-instance qualityspend-db
```
A copy on your Mac (through the Auth Proxy; the password stays out of your shell history and the screen):
```bash
cloud-sql-proxy qualityspend:us-central1:qualityspend-db --port 6543 --address 127.0.0.1 &
PGPASSWORD="$(gcloud secrets versions access latest --secret database-password)" \
  pg_dump -Fc --no-owner --no-acl -h 127.0.0.1 -p 6543 -U qualityspend qualityspend \
  > ~/QualitySpend-backups/qualityspend-$(date +%F).dump
kill %1
```
Keep `~/QualitySpend-backups` private (`chmod 700`): the dump holds encrypted Plaid tokens and all transactions.

## Rotate a secret

**Plaid secret** (Plaid dashboard → Developers → Keys → rotate the production secret):
```bash
gcloud secrets versions add plaid-secret --data-file=-     # paste the new secret, then Ctrl-D (stays out of history)
gcloud run services update qualityspend-api --region us-central1 --update-labels secret-rotated=$(date +%Y%m%d)
gcloud secrets versions list plaid-secret                    # then disable the old one:
gcloud secrets versions disable OLD_VERSION --secret plaid-secret
```
The `update` makes a new revision, which reads `latest`. Check Sync now works, then delete the old secret in Plaid.

**Database password**: add a version the same way, then `gcloud sql users set-password qualityspend
--instance qualityspend-db --prompt-for-password` with the same value, then the `services update` above.

**Token encryption key**: don't. Every Plaid access token is encrypted with it; a new key needs a re-encrypt step
that doesn't exist yet.

## Alerts

`./deploy/alerts.sh` (rerun any time; `--test` sends a test email) emails `ALERT_EMAIL` (default: your gcloud account):
- **QualitySpend API down**: `/health` on Cloud Run failed from 2+ regions for 5 minutes. Check
  `gcloud run services logs read qualityspend-api --region us-central1 --limit 50`; roll back if a deploy caused it.
- **QualitySpend API errors**: any ERROR log from the API (unhandled exceptions, 5xx, failed sync tasks) or from a
  Scheduler job; at most one email an hour. See them:
  `gcloud logging read 'severity>=ERROR' --freshness=1h --limit 20`.
  An occasional "aborted after waiting too long for an available instance" during a deploy is harmless.
- **QualitySpend notification tick stopped**: the API hasn't logged `Notification tick: released …` for 20 minutes
  (log-based metric `notifications_tick_runs`, summed across revisions). The `notifications-tick` job was paused or
  deleted, or push is `off` (then pause the job and ignore). Check
  `gcloud scheduler jobs describe notifications-tick --location us-central1`; rerun `./deploy/setup.sh` to bring it back.
  A failing tick (500) shows up under API errors instead.

Spending: the billing budget set up in D0 emails you as it fills.

## Smoke check (after an API deploy, on the phone or the website)

1. Overview loads; Transactions, Budgets, Accounts open.
2. Accounts → Sync now finishes and the "last synced" time updates.
3. Open a Needs review purchase, tap a category, Mark reviewed: it advances to the next one.
4. Rules: toggle a rule off and on.
5. Sign out and back in.
6. Bank logos stay CDN-cacheable: copy a `logoUrl` from a `/v1/connections` response (browser devtools, Network tab,
   on Accounts; banks get one after their next sync), then, without signing in:
   ```bash
   curl -sI "https://qualityspend.web.app/v1/institutions/<ins_id>/logo?v=<version>"
   ```
   Expect `200`, `content-type: image/png` and `cache-control: public, max-age=31536000, immutable` (not `no-cache` /
   `no-store`: no rule in `web/hosting/firebase.base.json` may set Cache-Control on that path). `curl -sI
   .../v1/institutions/ins_0/logo` gives `404` with `cache-control: public, max-age=300`.
7. Once in a while, account deletion on a throwaway account: add its email to `ALLOWED_EMAILS`
   (`ALLOWED_EMAILS="you@…,test@…" ./deploy/setup.sh`), sign up with it, Accounts → Delete account, confirm it can't
   sign back in to its old data. Don't link a real bank to it.

## Uploads hang (deploy or Play upload stalls)

Symptoms: `deploy-backend.sh` sits silent past ~5 minutes (gcloud logs in `~/.config/gcloud/logs/` show
`Read timed out` / `Retrying request to url https://storage.googleapis.com/...`), or `android/dev/upload-play.sh`
keeps retrying chunks. A working deploy takes 2–4 minutes; a Play upload, about a minute.

Run this **while it's hanging** (a pass on a healthy network proves nothing):

```bash
./deploy/diagnose-network.sh            # 5 checks, read-only; --quick skips the gcloud and Play ones
```

| Step | Checks | A failure means |
|---|---|---|
| 1 | 1500- and 1492-byte pings to 8.8.8.8 | Packet size: try `sudo networksetup -setMTU en0 1400` (set back to 1500 after); fix with router WAN MTU 1492 / MSS clamping |
| 2 | Cloud Storage over HTTP/1.1 (IPv4, IPv6) and HTTP/2 | Only IPv6: turn IPv6 off on the router. Both: step 3's advice |
| 3 | 5 MB POST of random bytes to Cloud Storage | Uploads to Google hang here. Hotspot works → home connection (restart modem, router security features off, call the ISP with the output while it's happening). Hotspot hangs too → Google's side: status.cloud.google.com |
| 4 | `gcloud storage ls gs://qualityspend_cloudbuild/` | curl fine but gcloud hangs: its Python or a proxy (`gcloud info --run-diagnostics`) |
| 5 | `upload-play.sh --check` (opens a Play edit, discards it) | Read its message: credentials or Play access, not the network |

While it's broken, deploy from a phone hotspot: the same commands work there. History: Dec 23–27, 2026 on the home
Quantum Fiber Wi-Fi, HTTP/1.1 to `storage.googleapis.com` hung (HTTP/2 and other Google hosts fine), then cleared by
itself; MTU was ruled out.

## Later

CI: GitHub Actions on push to `main` with Workload Identity Federation (no JSON keys), after `verifyPaparazziDebug`.
