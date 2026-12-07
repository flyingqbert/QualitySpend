# Bank logos: design plan (rev 2)

Status: plan, not built. Backend + shared + Android + web; iOS later from `shared`. Mockup: `design/bank-logos/options.html`,
column **B**. Matt's fixed decisions (not reopened here):

- **Where:** Overview's banks card (single-bank row; collapsed pinned re-auth rows; expanded indented rows) and Accounts'
  bank cards (`ConnectionCardContent` bodies and pinned rows). **Not** Manage Plaid accounts, **not** account rows,
  not the summary headers ("3 banks connected" keeps today's generic icon: it stands for every bank).
- **Style B:** Plaid's logo in full color on a soft tile tinted from Plaid's `primary_color` (~12%). No logo: today's
  generic icon/tile, unchanged.
- **Source:** Plaid `/institutions/get_by_id` with `options.include_optional_metadata: true`, fetched once per
  institution, cached in Postgres, served by our API (web CSP unchanged), with a backfill for already-linked items.

Rev 2 answers round 1 must-fixes (marked **[R1-n]**): logos served publicly by institution (§6.4), additive DTO
(§6.3), backfill by sync only (§6.2), inline `ensure` after commit (§6.2), upsert instead of a mutex (§6.2), the
list join (§6.3), client cache/race tests (§11), deliverables (§12).

## 1. Goal and flows

Recognize a bank at a glance instead of reading "BCU Visa Signature ••4417". Purely visual: **no flow gains or loses a
tap.** Every existing flow (Fix 1 tap, expand 1 tap, Sync now 1 tap, Manage banks 1 tap) is unchanged. The logo is
never a tap target of its own; the row/card around it keeps its current action.

## 2. Screens

### 2.1 Low-fi layouts (phone width)

```
OVERVIEW, 1 bank                         OVERVIEW, 3 banks, collapsed, 1 needs re-auth (owner)
┌──────────────────────────────────┐     ┌──────────────────────────────────┐
│ [LG] BCU Visa Signature ••4417 > │     │ (bank) 3 banks connected       ⌄ │  ← generic icon, unchanged
│      ✓ Connected · synced 2m ago │     │        ⚠ 1 of 3 needs attention  │
└──────────────────────────────────┘     ├──────────────────────────────────┤
                                         │ [LG] Sample bank        [ Fix ]  │  ← logo; state is the ⚠ text
OVERVIEW, expanded                       │      ⚠ Needs re-auth             │
┌──────────────────────────────────┐     ├──────────────────────────────────┤
│ (bank) 3 banks connected       ⌃ │     │ Manage banks                   > │
├──────────────────────────────────┤     └──────────────────────────────────┘
│    [LG] BCU Visa ••4417      (>) │
│    [LG] Sample bank   [ Fix ]    │     [LG] = 28dp brand tile, 20dp logo inside
│    (bank) Credit union ••9921 (>)│  ← no logo: today's 22dp icon, centered in the same 28dp slot
├──────────────────────────────────┤
│ Manage banks                   > │
└──────────────────────────────────┘

ACCOUNTS, bank card bodies (expanded or single)
┌──────────────────────────────────┐
│ [ LG ] BCU Visa Signature ••4417 │  [ LG ] = 40dp brand tile (IconTile size), 28dp logo
│        Plaid · 1 account         │
│        ✓ Connected · synced 2m   │
│ [        ⟳ Sync now            ] │
├──────────────────────────────────┤
│ [ ⚠ ] Sample bank                │  re-auth body: today's warning tile, NOT the logo (§3.2)
│        Plaid · 2 accounts        │
│        ⚠ Needs re-auth           │
│ [       Fix connection         ] │
└──────────────────────────────────┘
```

### 2.2 The brand tile (Android `BankLogoTile`, web `BankLogoTile.tsx`)

New design-system component, `ui/designsystem/components/BankLogoTile.kt`. Why new: `IconTile` takes a fixed
`content` and has no notion of an image that loads later and may fail; hand-rolling that inside two screens would
duplicate the load/fallback logic. It **wraps** `IconTile` (same shape, sizes, no border) so it isn't a look-alike:

```kotlin
@Composable fun BankLogoTile(logo: BankLogoModel?, size: BankTileSize /* Row = 28dp, Card = 40dp */, fallback: @Composable () -> Unit)
```

- `logo == null`, still loading, or failed to load/decode → `fallback()` (exactly today's icon/tile). Same footprint,
  so no layout shift when the logo arrives; no shimmer, no placeholder of its own.
- Loaded → `IconTile(size, shape = control (8dp radius; 6dp at 28dp to match the mockup), background = tile color,
  border = hairline only when there's no brand color)` with the logo `Image` inside at 20dp / 28dp,
  `ContentScale.Fit`, `contentDescription = null`.
- **Tile color** comes from shared (§4.2): Plaid's `primary_color` at 12% composited over `#FFFFFF` into an
  **opaque** color, the **same in light and dark** (see §5). No brand color → `#FFFFFF` + 1px hairline (column A's tile).

### 2.3 Per surface

| Surface | Component today | Leading slot after |
|---|---|---|
| Overview single-bank row, expanded indented rows (`SyncRow`) | 22dp muted `QsIcons.Accounts` | 28dp slot: `BankLogoTile(Row)`, fallback = today's 22dp icon centered in the slot. Gap to text stays 12dp. The indented rows keep their indent; text start moves 6dp right for all rows in the card alike (with or without logo) so titles stay aligned |
| Overview / Accounts pinned re-auth rows (`SyncRow(pinned = true)`) | same 22dp icon | same as above, **logo shown** (today these rows use the neutral icon too; the ⚠ "Needs re-auth" text carries the state) |
| Accounts `ConnectionCardContent`, Connected | `IconTile { Accounts icon }` 40dp | `BankLogoTile(Card)`, fallback = today's `IconTile` |
| Accounts `ConnectionCardContent`, Needs re-auth | warning `IconTile` | **unchanged warning tile** (§3.2) |
| Summary headers, `ReauthCard`, Manage Plaid accounts, account rows | — | unchanged |

`SyncRow` and `ConnectionCardContent` gain a `logo: BankLogoModel?` parameter (default null, so other callers and
existing snapshots don't move until wired).

## 3. States

### 3.1 Load states
- **Logo not cached server-side yet** (just linked and Plaid was slow, or not synced since deploy): DTO has
  `logoUrl = null` → generic icon. The next `/connections` or Overview load picks it up; no client polling.
- **Image loading** on device: generic icon until the image decodes (memory-cache hits are synchronous, so normal
  screens never flash).
- **Image fetch fails / offline / 404 / bad PNG**: generic icon, **silently**: no `AppError` message, no retry UI.
  A logo is decoration; it never produces an error string. Failures aren't cached; the next screen load retries.
- **Stale version** (logo changed at Plaid while a client holds an old `logoUrl`): the old URL still answers with the
  current bytes (§6.4), so the client shows the new logo under the old cache key until its next connections load
  brings the new URL; it never shows an error or a blank tile. **[R1-7]**
- **Empty / loading / error of the screens themselves**: unchanged.
- No saves involved, so no optimistic rollback.

### 3.2 Re-auth (never color alone)
- Overview rows and pinned rows: logo tile stays; the state is said by `ConnectionStatusText` (⚠ icon + "Needs
  re-auth", warning color) as today. The logo's colors never signal state.
- Accounts re-auth card body: keeps today's **warning tile** (warning-soft + ⚠ icon) instead of the logo. That tile
  is the approved re-auth signal on that card and the warning color is reserved for exactly this; the bank is still
  named in the title. When the bank is fixed the card's tile switches to the logo.

### 3.3 Roles
Owner and members see the same logos (members already see the owner's banks). The logo endpoint needs no
sign-in at all (§6.4); which banks a family has is only ever revealed by the authed connections DTO.

### 3.4 150% font
Tile sizes are fixed dp (they don't grow with text). Where rows top-align at 1.5× (indented rows, pinned rows that
stack Fix under the text), the slot is top-aligned to the title's first line using the existing `iconTop` math with
the slot size (28dp) instead of 22dp, clamped at 0. The pinned row's stacked Fix indent becomes 28 + 12 = **40dp**
(was 34dp: "the icon's 22dp plus the 12dp gap"). Accounts bodies already top-align the 40dp tile; no change.

## 4. Copy

No new strings. Logos are decorative (`contentDescription = null`, web `alt=""`); the rows' merged semantics already
read the bank name and status. No error copy (§3.1).

## 5. Color and accessibility

- **Design-rule exception** (add to CLAUDE.md › Design rules, after the chart-colors sentence):
  > Bank logos: Plaid's institution logo in full color, on a tile of Plaid's `primary_color` at 12% over white
  > (opaque, the same in light and dark), **only** in the leading tile of bank rows on Overview's banks card and
  > Accounts' bank cards. Never for state (re-auth keeps its warning text, and the warning tile on Accounts'
  > card), never in text, chips, charts or account rows.
- **Why one tile color for both themes:** Plaid's logos are drawn for light backgrounds; many are dark ink on
  transparent. A 12% tint over the dark surface would make those vanish. An opaque light plate keeps every logo
  legible in dark mode and reads like an app icon. In dark mode it's a light square on a dark row; it's small (28/40dp)
  and the rest of the row is unchanged. In light theme a very pale brand color gives a near-white plate on the white
  surface; that's fine (the logo carries it). No-brand-color and near-white plates (every channel ≥ `0xF8`) get the hairline border so the tile edge shows.
- **Contrast:** the tile and logo are decorative, non-text, non-state (WCAG 1.4.11 doesn't apply); all text keeps
  today's colors and ≥ 4.5:1. No text is ever drawn on the tile.
- **Server sanitizes `primary_color`:** must match `^#[0-9A-Fa-f]{6}$`, else stored as null.
- **Targets:** no new targets. Row/card targets stay ≥ 48dp (28dp tile in a ≥ 48dp row).
- **TalkBack:** nothing new announced; the tile is outside the row's merged text node and has no semantics.

## 6. Backend

### 6.1 Migration `V19__institutions.sql`
```sql
CREATE TABLE institutions (
  institution_id   TEXT PRIMARY KEY,            -- Plaid's ins_… (plaid_items.institution_id)
  logo_png         BYTEA,                       -- null = Plaid has no logo (or it failed validation)
  logo_version     TEXT,                        -- first 16 hex of sha256(logo_png); null iff logo_png null
  primary_color    TEXT,                        -- '#RRGGBB' or null
  fetch_status     TEXT NOT NULL,               -- 'ok' | 'none' | 'failed'
  fetched_at       TIMESTAMPTZ NOT NULL,
  attempts         INT NOT NULL DEFAULT 0,      -- consecutive failures
  next_fetch_at    TIMESTAMPTZ NOT NULL
);
```
Not user-owned: it's Plaid's public institution metadata, shared across users, with no link to who banks there. Not
deleted with a connection or on Delete account (holds no personal data). No FK from `plaid_items` (items can exist
before their institution row; `institution_id` can be null).

### 6.2 Fetching (`InstitutionService.ensure(institutionId)`)
`PlaidApi.institution(id)`: `POST /institutions/get_by_id` `{institution_id, country_codes: ["US"], options:
{include_optional_metadata: true}}`. Uses client id/secret only (no access token).

**Due check:** `ensure` returns at once (one PK read) unless the row is missing or `next_fetch_at <= now`.

**Concurrency [R1-5]:** no in-process mutex (Cloud Run can run several instances). Two callers may both call Plaid
for the same institution in the rare overlap; the write is one idempotent statement:
`INSERT INTO institutions (...) VALUES (...) ON CONFLICT (institution_id) DO UPDATE SET ...`, and on a failed fetch
`DO UPDATE` only touches `fetch_status/attempts/next_fetch_at`, **never** `logo_png/logo_version/primary_color`
(so a failure can't wipe an `ok` logo, whichever writer lands last). `logo_version` is a pure function of the bytes
(first 16 hex of SHA-256), so concurrent writers of the same logo produce the same version.

**Where it runs [R1-4]:** inline, awaited, with a **3s timeout** (`withTimeoutOrNull`), never detached (Cloud Run
throttles CPU after the response). In both places it runs **after** the main transaction commits and **outside**
the item's sync mutex and the cursor update, in its own short transaction; its exception/timeout is caught and
logged and can't change the link answer, the sync result or the cursor.

| When | How |
|---|---|
| **Link** (`exchange`) | after the item row commits, before building the 201 answer, so the answer usually already has the logo |
| **Every item sync** (`SyncService.sync`, after `syncOnce` returns and the lock is released) | covers webhooks, Sync now, pull to refresh, the internal sync task |

**Backfill [R1-3]: no endpoint.** Sync-time `ensure` is the backfill: an item syncs whenever Plaid sends
`SYNC_UPDATES_AVAILABLE` (several times a day for an active card) and on any Sync now / pull to refresh. So every
already-linked bank has its logo **within about a day of the deploy** with no action, or **right away** after one
pull to refresh. Nothing to wire into `deploy/setup.sh`.

Results:
- 200 with valid logo → `ok`; `next_fetch_at = now + 30 days` (logos rarely change; new bytes → new version → new URL).
- 200, no logo → `none` (keeps `primary_color`; unused without a logo); recheck in 30 days.
- Logo fails validation (no PNG magic bytes, > 64 KB, unreadable IHDR, > 512 px a side) → treated as `none`, logged.
- `INSTITUTION_NOT_FOUND` / `INVALID_INSTITUTION` → `none`, recheck in 30 days.
- Rate limit, 5xx, timeout → `failed`, `attempts += 1`, backoff 1h, 6h, 24h, then daily; an existing logo is kept.
- `primary_color` must match `^#[0-9A-Fa-f]{6}$`, else stored as null.
- Logged at warn with institution id and Plaid error code only.

### 6.3 Connection DTO [R1-2] [R1-6]
`ConnectionDto` gains two nullable fields, **additive**: old apps ignore them (`ignoreUnknownKeys`), and shared's
`Connection` defaults both to null so older fixtures/fakes still parse.

```json
{ "id": "…", "institutionName": "BCU", …,
  "logoUrl": "/v1/institutions/ins_123456/logo?v=9f2c41aa07b3e8d1", "brandColor": "#0B5FA5" }
```
- `logoUrl`: relative to the API base, includes `?v=`; null = no logo (generic icon).
- `brandColor`: Plaid's raw `primary_color`, only sent with a non-null `logoUrl`. **The server sends the color only;
  the 12% tint is computed in one place, shared** (§7).
- `ConnectionService.list`: `LEFT JOIN institutions ins ON ins.institution_id = i.institution_id` selecting **only**
  `ins.logo_version, ins.primary_color` (never `logo_png`). Items with null `institution_id`, with no row yet, or with
  `logo_version` null → both fields null. Overview, `GET /connections`, exchange and reauth-complete answers all go
  through it.

### 6.4 Endpoint `GET /v1/institutions/{institutionId}/logo?v={version}` [R1-1]
- **Public**: registered under `/v1` but **outside** the `authenticate` block. Logos are Plaid's public brand
  assets for an institution, not user data.
- `institutionId` must match `^ins_[0-9]{1,12}$`, else 404 with no DB hit. Row missing or no logo → **404**
  (`Cache-Control: public, max-age=300` so repeated misses are absorbed by the CDN).
- 200: `image/png` bytes (one PK read of `logo_png`); `Cache-Control: public, max-age=31536000, immutable`;
  `ETag: "<version>"`; `X-Content-Type-Options: nosniff`; `Content-Security-Policy: default-src 'none'`. No `Vary`
  on auth or cookies. `If-None-Match` → 304. `v` is only a cache key: a stale `v` still gets the current bytes, so a
  client never breaks while its connections list is older than the logo (§3.1). Firebase Hosting's CDN caches it
  (public), so most hits never reach Cloud Run.
- **Why nothing sensitive leaks:** the response has no user, account, item, count or date. The only inference is
  "this server once cached institution X", i.e. someone using this deployment linked X at some point (rows survive
  unlinking and Delete account, so it doesn't even mean *now*). An attacker must also guess Plaid ids. No Plaid
  call is ever made from this endpoint (only `ensure` at link/sync calls Plaid), so it can't be used to spend Plaid
  quota or probe Plaid. Accepted for a family app.
- **Rate limits:** the per-user `RateLimiter` doesn't apply (no user). Load is bounded by: CDN caching for 200s and
  404s, a PK read of a tiny table, ≤ 64 KB bodies, and Cloud Run's existing max-instances/concurrency. No new limiter.
- The old per-connection authed endpoint from rev 1 is dropped.

## 7. Shared (`shared/`)

- `Connection` gains `logoUrl: String? = null`, `brandColor: String? = null` [R1-2].
- **The one tint formula:** `AccountsDisplay.bankLogo(c: Connection): BankLogoModel?` → null when `logoUrl` null,
  else `BankLogoModel(url, tileArgb: Long, hairline: Boolean)`; `tileArgb` = 12% `brandColor` over `#FFFFFF`, each
  channel `round(255 + 0.12 × (c − 255))`; `hairline` = `brandColor` null. `SyncRowModel`, `PinnedBank` and the
  Accounts card model carry it. Exported to `web/test/golden/accounts.json` and `overview.json` (`bankLogo` with
  `url`, `tile` as `#RRGGBB`, `hairline`) for edge colors (null, `#000000`, `#FFFFFF`, odd rounding); web's TS port
  must match the golden and derives nothing else.
- Fake data: two fake connections get `logoUrl`s for made-up placeholder logos (monogram PNGs in test resources, like
  the mockup; never real bank marks) with brand colors; one stays logo-less.
- No `BankLogoStore` in shared any more: loading is an HTTP GET each platform's image stack already handles.

## 8. Android

- **No new dependency.** `BankLogoLoader` (app-scoped): a dedicated `OkHttpClient` (OkHttp is already a pinned
  dependency, 5.4.0) **without** the auth interceptor (never send our JWT to a public URL), with
  `Cache(cacheDir/bank-logos, 2 MB)`, so the `immutable` headers do the disk caching. Absolute URL =
  `BuildConfig.API_BASE_URL + logoUrl`. In front of it, `LruCache<String /* url */, ImageBitmap>` (memory). Bytes →
  `BitmapFactory.decodeByteArray` (`inSampleSize` toward the tile's px) → `asImageBitmap()`, off the main thread.
  Concurrent requests for one URL share one in-flight `Deferred`. Failures aren't cached.
- Provided through `LocalBankLogos`; `BankLogoTile` reads the memory cache synchronously, else `produceState` loads.
  Paparazzi provides a fake loader with preloaded bitmaps.
- Image `contentDescription = null`; row semantics untouched.

## 9. Web

- `BankLogoTile.tsx`: a plain `<img src={apiBase + logoUrl} alt="" width height loading="lazy" decoding="async">` in
  the tile; `onError` → fallback icon. No fetch code, no `data:` URLs, no `localStorage`: the browser's HTTP cache
  keys by URL (version inside it) [R1-1].
- **CSP verified unchanged:** production builds with `NEXT_PUBLIC_API_BASE_URL="$SITE"` (`deploy/deploy-web.sh`),
  i.e. `https://qualityspend.web.app`, and `web/firebase.json` rewrites `/v1/**` to Cloud Run on that origin, so the
  image is same-origin and `img-src 'self' data:` covers it. Local dev (`localhost:8080`) has no Hosting CSP.
- Tile color from the TS port of `bankLogo` (golden-tested). Desktop and phone web identical; tiles 28/40px.

## 10. iOS (later)
`bankLogo` from shared; `AsyncImage`/`URLSession` with the default `URLCache` honors the same headers; same sizes,
same re-auth rule.

## 11. Tests and snapshots

- **Backend:** migration applies; `ensure` with a fake `PlaidApi`: ok / no logo / bad color / non-PNG / oversize /
  not-found / 5xx backoff / **failure after ok keeps logo_png, logo_version, primary_color** / two concurrent
  `ensure`s for one id end with one row and the same version (upsert) [R1-5]; Plaid timeout in `exchange` still
  returns 201 and in sync leaves the cursor and result untouched [R1-4]; `list` with null `institution_id`, with no
  institutions row, and with a `none` row → both fields null; the list query never reads `logo_png` (assert on the
  SQL / column list) [R1-6]; endpoint: 200 + headers **without any Authorization header**, 304 on ETag, 404 for
  unknown/malformed id or no logo (with its short cache header), stale `v` → 200 current bytes and current ETag [R1-7].
- **Shared:** `bankLogo` tint math and golden export; `Connection` parses JSON without the new fields (defaults).
- **Android:** `BankLogoLoader` unit tests with MockWebServer: second load of a URL served from cache (no second
  request), concurrent loads → one request, failure not cached (next load requests again), no `Authorization` header
  sent, new version URL → new request [R1-7]. Paparazzi (light, dark, 150% each), fake loader preloaded: Overview
  single bank with logo; Overview expanded with logo + brand color, logo without color, no logo; collapsed with a
  pinned re-auth row with logo (owner, and member note); Accounts expanded with connected-with-logo, re-auth (warning
  tile) and no-logo bodies. Existing logo-less snapshots change only by the 6dp text shift in Overview rows.
- **Web:** golden parity; `AccountCard.test.tsx` / Banks tests: `<img alt="">` with the version URL, fallback icon
  when `logoUrl` null and after `onError`, warning tile on the re-auth card.

## 12. Deliverables beyond code [R1-8]

- `api/openapi.yaml`: `ConnectionDto.logoUrl`, `brandColor`; the public `GET /v1/institutions/{institutionId}/logo`
  (no security requirement, 200 `image/png`, 304, 404, cache headers).
- Root `README.md` API table: the logo row, marked "no auth".
- `shared/CONTRACT.md`: `Connection.logoUrl/brandColor`, `AccountsDisplay.bankLogo` and its golden fields.
- `CLAUDE.md` › Design rules: the exception wording in §5.
- `android/ARCHITECTURE.md`: `BankLogoLoader` / `LocalBankLogos`, and that it uses a no-auth OkHttp client.

## 13. Open questions for Matt

1. **Dark-mode tile:** opaque light plate (brand 12% over white) in both themes, as specified, vs. a 12% tint over the
   dark surface (dark logos can disappear). **Recommend the light plate.**
2. **Accounts re-auth card:** keep the warning tile (as specified) vs. show the logo with a small ⚠ badge. **Recommend
   the warning tile**: no new badge component, and the warning stays the card's loudest element.
3. **Overview's 6dp text shift:** the 28dp slot moves every Overview bank row's text 6dp right (also rows without a
   logo, so titles align). Alternative: 22dp logo tiles with an 16dp logo (no shift, but logos get small).
   **Recommend 28dp** as in the mockup.

Decisions (Matt, 2026-12-07): accepted all three recommendations.
