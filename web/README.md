# Website

Next.js (App Router, static export) client for the same backend as the apps. Plan, routes and phases: [`PLAN.md`](PLAN.md).
P0 is in: design system + `/_catalog`, API client, app shell, dev-user sign-in. P1: Overview, Review, Transactions. P2a:
Accounts (connections with Sync now / Fix, Plaid web Link incl. the OAuth return on `/plaid/oauth/`, Manage Plaid
accounts, account settings with Free to spend; appearance, signed-in devices, sign out of this device). The other
sections show a "Not on the web yet" placeholder.

**Plaid Link** loads `https://cdn.plaid.com/link/v2/stable/link-initialize.js` only when Link opens (never bundled; the
CSP allows that exact URL). Link tokens are created with `platform: "web"`; the server adds the OAuth `redirect_uri`
from `PLAID_WEB_REDIRECT_URIS` (an OAuth bank needs it registered in the Plaid dashboard; non-OAuth Sandbox banks link
without it). The `link_token` sits in `sessionStorage` (`qs.plaid.link`) only for an OAuth bank's round trip and is
removed when Link ends and when `/plaid/oauth/` reads it. The e2e specs mock `window.Plaid` (no network to Plaid).

## Run locally

Toolchain: Node 22 and pnpm 10 (`.nvmrc`, `engines`). On Matt's Mac:
`export PATH="/opt/homebrew/opt/node@22/bin:$HOME/.local/pnpm10/bin:$PATH"`.

1. **Backend** (repo root): Postgres running (`brew services start postgresql@16`), `.env` with `APP_ENV=local` and
   `DEV_AUTH_ENABLED=true`, then `./gradlew :backend:run` (API on http://localhost:8080). Locally the API allows the web
   dev server's origin (http://localhost:3000) without any CORS setting; set `CORS_ORIGINS` to allow others.
2. **Web** (this folder): `pnpm install`, then `pnpm dev` → http://localhost:3000. The `dev` script turns on the dev
   user (`NEXT_PUBLIC_DEV_AUTH=1`); the API defaults to http://localhost:8080 (`NEXT_PUBLIC_API_BASE_URL` to change it,
   or the Server field on the sign-in screen).
3. **Sign in** with **Continue as dev user** (default user `matt`, i.e. `Authorization: Bearer dev-matt`; the same user
   as the Android debug build's dev sign-in shows the same data). Accounts › Signed-in devices lists this browser as
   "Chrome on Mac" (platform `web`).

The dev user only exists in builds with `NEXT_PUBLIC_DEV_AUTH=1` **and** a local API (`localhost`, `127.0.0.1`,
`*.localhost`); production builds don't contain it (`pnpm build` fails if they do), nor Accounts' dev tools (Remove all
transactions), which need the same flag and a local API.

**Google, Apple and email sign-in** (Firebase, PLAN §6) appear when the build has all four of
`NEXT_PUBLIC_FIREBASE_API_KEY`, `NEXT_PUBLIC_FIREBASE_AUTH_DOMAIN`, `NEXT_PUBLIC_FIREBASE_PROJECT_ID` and
`NEXT_PUBLIC_FIREBASE_APP_ID` (from the Firebase console's web app; not secrets, but set them in the shell or the host's
build settings, not in git). Without them the buttons are hidden. The web app also needs the site's domain in Firebase ›
Authentication › Authorized domains, Google and Apple enabled as providers, and Email link turned on.

## Commands

```bash
pnpm dev            # dev server on :3000
pnpm check          # API types fresh, typecheck, lint, unit + golden tests, production build (+ catalog/dev-auth/bundle checks)
pnpm perf           # production build, first-load JS per route (gzipped; Overview ≤ 250 KB), Overview LCP < 2 s
pnpm e2e            # Playwright: catalog + shell snapshots (light/dark/150% at 1280 and 390) and axe, API mocked
pnpm e2e:update     # re-record snapshots (open the PNGs in e2e/__screenshots__ and look before committing)
pnpm api:types      # regenerate src/api/schema.d.ts after ./gradlew :backend:openApi
pnpm golden         # re-export test/golden + test/fixtures from :shared (./gradlew :shared:exportWebGolden)
pnpm build:catalog && pnpm serve:catalog   # the dev export (catalog + dev user) on :3100
```

## Layout

| Path | What |
|---|---|
| `src/api/` | generated `schema.d.ts`, `client.ts` (headers, 15s timeout, 401 single-flight refresh, terminal codes, 426), `errors.ts` (AppError port) |
| `src/auth/` | `SessionProvider` (session, sign-out, upgrade flag), `devAuth.ts` (dev user, dev builds only) |
| `src/data/` | TanStack Query hooks per area (query keys mirror the shared repositories) |
| `src/display/` | TypeScript ports of `:shared` formatters, golden-tested against `test/golden/`. A new or changed `:shared` display function gets its port here and its cases in the golden export (`shared/src/jvmTest/.../web/*Golden.kt`, then `pnpm golden`); amount-bearing ones take `AmountVisibility` and export both shown and hidden output (Hide balances) |
| `src/shell/` | app frame (sidebar / rail / phone tabs), theme, version check, providers |
| `src/features/` | screens |
| `src/ui/` | design system (twins of Android's `ui/designsystem/`) |

Bills: `src/display/bills*.ts` is checked against the goldens, every change goes through `useBillsWriter()` (`src/data/bills.ts`), and `test/fakes/billsServer.ts` is the fake server for vitest and Playwright (its starts: `test/fakes/billsStarts.ts`; `mockApi`'s `bills` option).
