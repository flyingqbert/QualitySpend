# QualitySpend deploy plan (Google Cloud)

Status: D0–D6 done 2026-12-05: live at https://qualityspend.web.app with the real data; Android `cloud` build type;
email alerts and the runbook (`deploy/README.md`). Left: the D6 smoke check on the phone (Matt) and CI (later).

## Shape

```
 phone / browser
      │  https://<domain>          (one origin: no CORS, CSP connect-src 'self')
      ▼
 Firebase Hosting ── static web export (CDN, CSP + security headers in firebase.json)
      │  rewrite /v1/** and /webhooks/**
      ▼
 Cloud Run "qualityspend-api" (Ktor, JVM 21, us-central1, scale 0..3)
      │ Cloud SQL socket            │ Cloud Tasks (syncs)     ◄── Cloud Scheduler (hourly savings run)
      ▼                             ▼
 Cloud SQL Postgres 16          POST /internal/sync/{item}, /internal/savings/run (OIDC, service account only)
 (db-f1-micro, daily backups)
 Secret Manager: PLAID_SECRET, DATABASE_PASSWORD, TOKEN_ENCRYPTION_KEY
```

- **Region** `us-central1` (Iowa): closest to Minnesota, cheapest tier, every service is there.
- **One environment** (production) plus local. Local goes back to Plaid Sandbox and the `qualityspend` database.
- **Firebase Hosting domains** (`qualityspend.web.app`, `qualityspend.firebaseapp.com`) are already authorized for
  Firebase Auth; a custom domain is added to both Hosting and Auth's authorized domains.

## Why the backend needs code changes

Cloud Run throttles CPU between requests and stops idle instances, so the two in-process background loops would stall:

| Today (local) | In Cloud Run |
|---|---|
| `InProcessSyncScheduler` launches a coroutine per sync | `CloudTasksSyncScheduler` enqueues `POST /internal/sync/{itemId}`; Tasks retries with backoff |
| `SavingsTicker` loops hourly in-process | Cloud Scheduler calls `POST /internal/savings/run` hourly |

`/internal/*` accepts only a Google-signed OIDC token whose email is the tasks service account and whose audience is
the service URL (verified like Firebase tokens: Google's JWKS + issuer/audience checks; no new auth library). The
local in-process versions stay for `APP_ENV=local`.

## Phases

### D0. Matt: accounts and tools (about 20 minutes)
1. Install the CLIs: `brew install --cask google-cloud-sdk` and `npm i -g firebase-tools`; then `gcloud auth login`,
   `gcloud auth application-default login`, `firebase login`. (Claude never enters these credentials.)
2. Enable billing on the `qualityspend` Google Cloud project (Firebase "Blaze" plan) and set a **budget alert**
   ($30/month, email at 50/90/100%).
3. Decide the open questions below.

### D1. Backend: cloud-ready (Claude; review council)
- `backend/Dockerfile` (multi-stage: Gradle `installDist`, then `eclipse-temurin:21-jre`), built by **Cloud Build**,
  so no local Docker and no new Gradle plugin.
- Cloud SQL connection: `com.google.cloud.sql:postgres-socket-factory` (the one new dependency; needs Matt's OK per
  CLAUDE.md › Versions). Hikari pool 5 per instance, max 3 instances (micro tier allows 25 connections).
- `CloudTasksSyncScheduler` + `/internal/sync/{itemId}`; `/internal/savings/run`; OIDC check; tests for both,
  including "a Firebase token is refused on /internal".
- Sign-up gate: `ALLOWED_EMAILS` (comma list). Anyone else who signs in gets `403 not_invited` with a clear screen on
  web and Android. Keeps strangers off the Plaid Trial's item limit. (Skip if Matt wants open sign-up.)
- JSON logs for Cloud Logging (severity, request id; never tokens or amounts with merchant names). On Cloud Run
  (K_SERVICE set) logs are JSON; set `GOOGLE_CLOUD_PROJECT` so lines carry the request's trace.
- Config: `APP_ENV=production` (dev sign-in off, webhook verification on), `PLAID_WEBHOOK_URL`,
  `PLAID_WEB_REDIRECT_URIS`, `MIN_CLIENT_VERSION_*`.

### D2. Infrastructure (Claude writes `deploy/setup.sh`; Matt runs it or approves each step)
Idempotent `gcloud` script: enable APIs (Run, SQL Admin, Cloud Build, Artifact Registry, Secret Manager, Tasks,
Scheduler); Artifact Registry repo; Cloud SQL instance (Postgres 16, db-f1-micro, 10 GB SSD, daily backups kept 7
days, deletion protection on) with database `qualityspend` and user; secrets; three service accounts with least
privilege (`api` runs Cloud Run: SQL client, secret accessor, tasks enqueuer; `tasks` invokes `/internal`;
`deployer` for CI later); Tasks queue `plaid-sync` (max 2 concurrent, 5 retries); Scheduler job (hourly).

### D3. Web on Firebase Hosting (Claude)
- `firebase.json`: public `web/out`, `cleanUrls`/`trailingSlash` matching the export, rewrites `/v1/**` and
  `/webhooks/**` to the Cloud Run service, `Cache-Control: no-store` on API paths, long-lived caching on
  `/_next/static/**`.
- **CSP header with per-file script hashes**: a build step (`web/scripts/csp-headers.mjs`) hashes Next's inline
  bootstrap scripts in `out/` and writes the CSP into `firebase.json` (PLAN §6 list: Plaid script by full path,
  Firebase auth frames, `connect-src 'self' *.googleapis.com`, `frame-ancestors 'none'`, …). Playwright runs one
  "no CSP violation" check against the production build with the generated header.
- Production build: `NEXT_PUBLIC_API_BASE_URL` = the site's own origin, Firebase config from `web/.env.production`
  (git-ignored), dev sign-in absent (already asserted by `pnpm build`).
- `deploy/deploy-web.sh`: `pnpm check`, build, generate CSP, `firebase deploy --only hosting`.
- Preview channels (`firebase hosting:channel:deploy pr-123`) for trying a change before it goes live.

### D4. Move the real data (Claude, with Matt watching)
Production data moves to Cloud SQL **with the same `TOKEN_ENCRYPTION_KEY`**, so the encrypted Plaid access token
still decrypts and Target Credit Union does not need relinking (the Trial plan limits items).
1. Back up `qualityspend_prod` locally (as on 2026-12-04).
2. Stop the local backend; `pg_dump` → Cloud SQL via the Cloud SQL Auth Proxy; row counts compared table by table.
3. Put the key in Secret Manager; deploy; Sync now from the web; check new transactions arrive.
4. Plaid dashboard (Matt): webhook URL → `https://<domain>/webhooks/plaid`, add the web redirect URI
   `https://<domain>/plaid/oauth/`. Then a webhook-triggered sync is checked in the logs.
5. Local `.env` back to `PLAID_ENV=sandbox` and the `qualityspend` database, so local work can never touch real data.

### D5. Android pointed at the cloud
- `API_BASE_URL` per build type: debug keeps `http://10.0.2.2:8080`; a `cloud` debug variant (or a Gradle property)
  points at `https://<domain>`, so Matt can use the real app on his phone today.
- Release signing key + its SHA-1 in Firebase comes with the Play Store work (not in this plan).

### D6. Checks and running it
- Smoke test against the cloud: every screen, Sync now, a rule toggle, review, sign-out/in, account delete on a test
  account. Uptime check on `/health` with email alert; error-rate alert from logs.
- `deploy/README.md`: deploy, roll back (`gcloud run services update-traffic … --to-revisions=PREV=100`,
  `firebase hosting:rollback`), restore a backup, rotate the Plaid secret.
- CI later: GitHub Actions on push to `main` with Workload Identity Federation (no JSON keys), after `verify…` passes.

## Cost (family scale, us-central1)

| Item | Monthly |
|---|---|
| Cloud SQL db-f1-micro + 10 GB SSD + backups | about $11–13 |
| Cloud Run, scale to zero | about $0–2 |
| Cloud Run, 1 warm instance (optional, no cold starts) | +$8–12 |
| Cloud Tasks, Scheduler (3 free jobs), Secret Manager, Artifact Registry, Hosting | about $0–1 |
| **Total** | **about $12–15** (or $20–27 warm) |

Custom domain, if bought: about $12/year.

## Decisions (Matt, 2026-12-04)

1. **Domain**: `qualityspend.web.app` for now; a custom domain later.
2. **Sign-up**: invite-only via `ALLOWED_EMAILS` until a store release.
3. **Cold starts**: scale to zero; add a warm instance only if the wait bothers him.
4. **Real data**: `qualityspend_prod` moves to Cloud SQL; local goes back to Sandbox and `qualityspend`.
5. **Deploys**: scripts Matt runs; GitHub Actions later.
6. **Encryption key**: Secret Manager (no KMS change).
7. **New dependency**: `postgres-socket-factory` approved.
8. **Terms/Privacy**: after hosting, before any store release or open sign-up. Until real URLs exist, both apps hide
   the "By continuing you agree to the Terms and Privacy Policy" line (D3; one setting turns it back on).

## Not in this plan
Push notifications, Play Store / App Store release, iOS, Apple sign-in setup, Terms/Privacy pages.
