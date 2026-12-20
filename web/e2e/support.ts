import { existsSync, readFileSync } from "node:fs";
import { join } from "node:path";
import AxeBuilder from "@axe-core/playwright";
import type { components } from "../src/api/schema";
import { expect, type Locator, type Page } from "@playwright/test";
import budget from "../test/fixtures/budget-2026-11.json" with { type: "json" };
import billsFixture from "../test/fixtures/bills-2026-11.json" with { type: "json" };
import billsGolden from "../test/golden/bills.json" with { type: "json" };
import categoryDays from "../test/fixtures/category-days-2026-11.json" with { type: "json" };
import spendingYears from "../test/fixtures/spending-years.json" with { type: "json" };
import budgetsGolden from "../test/golden/budgets.json" with { type: "json" };
import categories from "../test/fixtures/categories.json" with { type: "json" };
import connections from "../test/fixtures/connections.json" with { type: "json" };
import devices from "../test/fixtures/devices.json" with { type: "json" };
import goalEntries from "../test/fixtures/goal-entries.json" with { type: "json" };
import goalsFixture from "../test/fixtures/goals.json" with { type: "json" };
import labels from "../test/fixtures/labels.json" with { type: "json" };
import paychecks from "../test/fixtures/paycheck-candidates.json" with { type: "json" };
import me from "../test/fixtures/me.json" with { type: "json" };
import meMember from "../test/fixtures/me-member.json" with { type: "json" };
import familyOwner from "../test/fixtures/family.json" with { type: "json" };
import familyMember from "../test/fixtures/family-member.json" with { type: "json" };
import familySolo from "../test/fixtures/family-solo.json" with { type: "json" };
import familyInvite from "../test/fixtures/family-invite.json" with { type: "json" };
import overview from "../test/fixtures/overview-2026-11.json" with { type: "json" };
import retirement from "../test/fixtures/retirement.json" with { type: "json" };
import retirementPreviews from "../test/fixtures/retirement-previews.json" with { type: "json" };
import retirementGolden from "../test/golden/retirement.json" with { type: "json" };
import retirementLinkedGolden from "../test/golden/retirement-linked.json" with { type: "json" };
import { withLink, withoutLink } from "../src/display/retirementBalance";
import rules from "../test/fixtures/rules.json" with { type: "json" };
import page1 from "../test/fixtures/transactions.json" with { type: "json" };
import upcomingFixture from "../test/fixtures/upcoming.json" with { type: "json" };
import upcomingCharges from "../test/fixtures/upcoming-charges.json" with { type: "json" };

/**
 * Shared by the Transactions and Review specs: a tiny in-memory backend built from :shared's November 2026 fixtures,
 * the dev sign-in, and the axe / overflow checks.
 */

export const API = "http://localhost:8080";
export const CHROME_ON_MAC = "Mozilla/5.0 (Macintosh; Intel Mac OS X 10_15_7) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/140.0.0.0 Safari/537.36";
export const MODES = [
  { name: "light", colorScheme: "light" as const, fontScale: 1 },
  { name: "dark", colorScheme: "dark" as const, fontScale: 1 },
  { name: "font150", colorScheme: "light" as const, fontScale: 1.5 },
];
const CORS = {
  "access-control-allow-origin": "*",
  "access-control-allow-methods": "GET, POST, PUT, PATCH, DELETE",
  "access-control-allow-headers": "authorization, content-type, x-device-id, x-device-name, x-device-platform, x-time-zone, x-client-version, x-client-platform",
};


export type Txn = Omit<(typeof page1.items)[number], "note" | "paidFromGoal"> & { note: string | null; paidFromGoal: components["schemas"]["TransactionDto"]["paidFromGoal"] };
export type Conn = components["schemas"]["ConnectionDto"];
export type Sent = { method: string; path: string; query: URLSearchParams; body: unknown };
type Cat = components["schemas"]["CategoryDto"];
type RuleDto = components["schemas"]["RuleDto"];
type Budget = components["schemas"]["BudgetMonthDto"];
type GoalDto = components["schemas"]["SavingsGoalDto"];
type GoalEntryDto = components["schemas"]["SavingsEntryDto"];
type BillMonth = components["schemas"]["BillMonthDto"];
type UpcomingListDto = components["schemas"]["UpcomingListDto"];
type UpcomingItemDto = components["schemas"]["UpcomingItemDto"];
/** What each sample series adds to the next 30 days (shared `FakeUpcoming`: the daycare falls in it 5 times). */
const UPCOMING_WINDOW_CENTS: Record<string, number> = {
  s_sampleDaycare00: 5 * 31000,
  s_sampleNetflix00: 1549,
  s_sampleXcel00000: 8400,
  s_sampleATT000000: 9500,
  s_sampleStateFarm: 61200,
};
/** An archived category: only `?includeArchived=true` (Manage categories) sees it. */
export const ARCHIVED_CATEGORY: Cat = { id: "cat-pets", name: "Pets", position: 7, monthlyBudgetCents: null, rollover: false, archived: true };
/** A month with November's budgets and nothing spent (the golden "empty" shape). */
const emptyBudget = budgetsGolden.months.find((m) => m.name === "empty")!.budget as Budget;

/**
 * Retirement plans: Matt + Kelly (typed, nothing to link), Matt alone; and from `RetirementLinkedGolden.kt` the plans with
 * accounts to link: "accounts" (both typed, four accounts offered), "linked" (Matt synced from two, Kelly paused on
 * re-auth), "released" (Matt's bank was unlinked) and "mattAccounts" (Matt alone, accounts offered: the wizard).
 */
type RetirementBase = "full" | "matt" | LinkedBase;
type LinkedBase = "accounts" | "linked" | "released" | "mattAccounts";
type RetirementDto = components["schemas"]["RetirementDto"];
const linkedPlan = (name: string) => retirementLinkedGolden.plans.find((p) => p.name === name)!.retirement as RetirementDto;
const RETIREMENT_PLANS: Record<RetirementBase, RetirementDto> = {
  full: retirement as RetirementDto,
  matt: retirementGolden.plans.find((p) => p.name === "Matt")!.retirement as RetirementDto,
  accounts: linkedPlan("Typed with accounts"),
  linked: linkedPlan("Linked"),
  released: linkedPlan("Released unlinked"),
  mattAccounts: {
    ...linkedPlan("Typed with accounts"),
    people: [linkedPlan("Typed with accounts").people[0]!],
    projection: (retirementGolden.plans.find((p) => p.name === "Matt")!.retirement as RetirementDto).projection,
  },
};
const LINKED_BASES: readonly RetirementBase[] = ["accounts", "linked", "released", "mattAccounts"];
/** A request with its nulls (and an empty people list) dropped and keys sorted: how the previews fixture is matched. */
const canonical = (v: unknown): unknown => {
  if (Array.isArray(v)) return v.map(canonical);
  if (v && typeof v === "object") {
    const out: Record<string, unknown> = {};
    for (const k of Object.keys(v).sort()) {
      const x = (v as Record<string, unknown>)[k];
      if (x === null || x === undefined || (k === "people" && Array.isArray(x) && x.length === 0)) continue;
      out[k] = canonical(x);
    }
    return out;
  }
  return v;
};
/** `POST /v1/retirement/preview` as the server answered it in `RetirementGolden.kt` (the mock can't do the math). */
const previewFor = (base: RetirementBase, request: unknown): RetirementDto | null => {
  const key = JSON.stringify(canonical(request));
  const hit = retirementPreviews.find((p) => p.base === base && JSON.stringify(canonical(p.request)) === key);
  return hit ? (hit.response as RetirementDto) : null;
};

/** A tiny in-memory backend: lists filter and sort like the server for the fields the fixtures use; PATCH saves. */
export async function mockApi(
  page: Page,
  options: {
    rows?: (rows: Txn[]) => Txn[];
    delayMs?: (method: string, path: string, body: unknown) => number;
    /** What the unfiltered summary (and an unfiltered bulk) says match, as if more rows existed than are loaded. */
    allCount?: number;
    /** The savings goals `GET /v1/goals` starts with (default: Couch and Summer trip). */
    goals?: (list: GoalDto[]) => GoalDto[];
    /** The linked banks `GET /v1/connections` starts with (default: the fixture). */
    connections?: (list: Conn[]) => Conn[];
    /** The retirement plan `GET /v1/retirement` starts with: Matt + Kelly (default), Matt alone, or nobody yet. */
    retirement?: RetirementBase | "empty";
    /** Who's signed in: Matt, the owner (default), or Kelly, a member of Matt's family. */
    me?: "owner" | "member";
    /** `GET /v1/family` to start with: Matt's (Kelly joined, Sam invited; the default), Kelly's member view, or Matt alone. */
    family?: "owner" | "member" | "solo";
    /**
     * `GET /v1/upcoming` to start with: the sample (Sat, Nov 28: Spotify late, Daycare tomorrow, …; Venmo and YMCA
     * hidden) or nothing recurring (the default: Overview shows no Upcoming card). Not recurring and Bring back work.
     */
    upcoming?: "sample" | "empty";
    /** Answers first: a status + body, "hang" (never answers: a loading state), or undefined for the default. */
    override?: (method: string, path: string, query: URLSearchParams) => { status: number; body?: unknown } | "hang" | undefined;
  } = {},
) {
  const rows: Txn[] = (options.rows ?? ((r) => r))(structuredClone(page1.items));
  const conns: Conn[] = (options.connections ?? ((c) => c))(structuredClone(connections) as Conn[]);
  const sent: Sent[] = [];
  /**
   * Retirement: the starting plan ([base]) and the edits saved since, as one preview request against it; the plan the
   * server would return is the fixture's preview of that request (or the base with the answers, figures unchanged).
   */
  let retirementBase: RetirementBase | null = options.retirement === "empty" ? null : (options.retirement ?? "full");
  const retirementEdits: { settings: Record<string, unknown>; people: Record<string, Record<string, unknown>> } = { settings: {}, people: {} };
  /**
   * The plans with accounts: links change them as the server would (the shared rule, ported and golden-tested), a typed
   * balance is a transition (dated now, the release note cleared); the figures stay the fixture's.
   */
  let live: RetirementDto | null = retirementBase && LINKED_BASES.includes(retirementBase) ? structuredClone(RETIREMENT_PLANS[retirementBase]) : null;
  const retirementPlan = (): RetirementDto => {
    if (live) return live;
    if (!retirementBase) return { settings: RETIREMENT_PLANS.full.settings, people: [], projection: null, eligibleAccounts: [] };
    const base = RETIREMENT_PLANS[retirementBase];
    // Only what differs from the base, like the web's own preview requests.
    const differs = (from: Record<string, unknown>, c: Record<string, unknown>) => Object.fromEntries(Object.entries(c).filter(([k, v]) => from[k] !== v));
    const request = {
      settings: differs(base.settings, retirementEdits.settings),
      people: base.people.map((p) => ({ id: p.id, ...differs(p, retirementEdits.people[p.id] ?? {}) })).filter((p) => Object.keys(p).length > 1),
    };
    if (Object.keys(request.settings).length === 0 && request.people.length === 0) return base;
    const hit = previewFor(retirementBase, request);
    if (hit) return hit;
    return {
      ...base,
      settings: { ...base.settings, ...retirementEdits.settings },
      people: base.people.map((p) => ({ ...p, ...retirementEdits.people[p.id] })),
    };
  };
  /**
   * Upcoming, as the server would plan it for the fixture's day: hiding a series drops it (and its share of the total)
   * and moves it to the hidden list; the card rows are picked again (at most 1 late, then Next 30 days, 4 in all).
   */
  const upcomingAll = structuredClone(upcomingFixture) as UpcomingListDto;
  const upcomingHidden = new Set<string>();
  let upcomingDismissed = options.upcoming === "sample" ? structuredClone(upcomingAll.dismissed) : [];
  const upcomingList = (): UpcomingListDto => {
    if (options.upcoming !== "sample") return { ...upcomingAll, items: [], totalCents: 0, totalApprox: false, dismissed: [] };
    const shown = upcomingAll.items.filter((i) => !upcomingHidden.has(i.id));
    const card = new Set([...shown.filter((i) => i.section === "late").slice(0, 1), ...shown.filter((i) => i.section === "next30")].slice(0, 4).map((i) => i.id));
    return {
      ...upcomingAll,
      items: shown.map((i): UpcomingItemDto => ({ ...i, onCard: card.has(i.id) })),
      totalCents: shown.reduce((t, i) => t + (UPCOMING_WINDOW_CENTS[i.id] ?? 0), 0),
      dismissed: [...upcomingDismissed].sort((a, b) => a.merchant.toLowerCase().localeCompare(b.merchant.toLowerCase())),
    };
  };
  let deviceList = structuredClone(devices);
  type FamilyDto = components["schemas"]["FamilyDto"];
  const FAMILIES: Record<"owner" | "member" | "solo", FamilyDto> = { owner: familyOwner as FamilyDto, member: familyMember as FamilyDto, solo: familySolo as FamilyDto };
  let meNow: components["schemas"]["MeResponse"] = structuredClone(options.me === "member" ? meMember : me);
  let family: FamilyDto = structuredClone(FAMILIES[options.family ?? (options.me === "member" ? "member" : "owner")]);
  const cats: Cat[] = [...structuredClone(categories), structuredClone(ARCHIVED_CATEGORY)];
  const ruleList: RuleDto[] = structuredClone(rules) as RuleDto[];
  const goalList: GoalDto[] = (options.goals ?? ((g) => g))(structuredClone(goalsFixture) as GoalDto[]);
  const ledgers = new Map<string, GoalEntryDto[]>(Object.entries(structuredClone(goalEntries) as Record<string, { items: GoalEntryDto[] }>).map(([k, v]) => [k, v.items]));
  const removedEntries = new Map<string, GoalEntryDto>();
  /** A goal after its saved amount changed: reached at its target, and closed (paid) when emptied by a purchase. */
  const resave = (g: GoalDto, savedCents: number, emptiedBy: "purchase" | null = null): GoalDto => {
    const status = g.status === "completed" || g.status === "paid" ? g.status : savedCents <= 0 && emptiedBy ? "paid" : savedCents >= g.goalCents ? "reached" : "active";
    const percent = Math.min(100, Math.floor((savedCents * 100) / g.goalCents));
    const holds = status === "active" || status === "reached";
    return { ...g, savedCents, status, derived: g.derived ? { ...g.derived, percent, leftCents: Math.max(0, g.goalCents - savedCents), canWithdraw: savedCents > 0, canPayFrom: holds && savedCents > 0 } : g.derived };
  };
  /** Like the server's matcher for the fields the fixtures use (merchant, amount, account, bank category). */
  const ruleMatches = (r: RuleDto, t: Txn) => {
    const v = r.value.toLowerCase();
    const text = (r.field === "merchant" ? t.merchant : r.field === "plaid_category" ? (t.plaidCategory ?? "") : "").toLowerCase();
    if (r.field === "amount") {
      const cents = Math.round(Number(r.value) * 100);
      return r.op === "gt" ? t.amountCents > cents : r.op === "lt" ? t.amountCents < cents : t.amountCents === cents;
    }
    if (r.field === "account") return t.accountId === r.value;
    return r.op === "is" ? text === v : r.op === "starts_with" ? text.startsWith(v) : text.includes(v);
  };
  /** Applies [list] (enabled, in order, first match wins) to every row not categorized by hand: rule-filed rows skip review. */
  const applyRules = (list: RuleDto[]) => {
    let matched = 0;
    let updated = 0;
    for (const [i, t] of rows.entries()) {
      if (t.categorySource === "manual" || t.splits.length) continue;
      const r = list.filter((x) => x.enabled).sort((a, b) => a.position - b.position).find((x) => ruleMatches(x, t));
      if (!r) continue;
      matched++;
      const n = { ...t, categoryId: r.categoryId ?? t.categoryId, categorySource: "rule", ruleId: r.id, needsReview: false, labelIds: [...new Set([...t.labelIds, ...r.labelIds])] };
      if (JSON.stringify(n) !== JSON.stringify(t)) {
        rows[i] = n;
        updated++;
      }
    }
    return { matched, updated };
  };
  const sameCondition = (b: { field: string; op: string; value: string }, except?: string) =>
    ruleList.some((r) => r.id !== except && r.field === b.field && r.op === b.op && r.value.trim().toLowerCase() === b.value.trim().toLowerCase());
  const bills: BillMonth = structuredClone(billsFixture) as BillMonth;
  const billMonth = (month: string): BillMonth =>
    month === "2026-11"
      ? bills
      : {
          month, cards: [], balanceBeforeCents: null, billsTotalCents: 0, withholdingTotalCents: 0, leftCents: null,
          suggestions: [], canRestoreSuggestions: false, labelUse: [],
        };
  const clash = (name: string, except?: string) => cats.find((c) => c.id !== except && c.name.trim().toLowerCase() === name.trim().toLowerCase());
  const duplicate = (name: string) => ({ code: "duplicate_name", message: `You already have a category called ${clash(name)!.name}.`, field: "name" });
  /** One-month budgets (PUT /v1/budgets/{month}/{categoryId}); null = No budget that month. */
  const overrides = new Map<string, number | null>();
  /**
   * `GET /v1/budgets/{month}`: November is the fixture (with any override applied, its line's status, percent and
   * left worked out like the server); other months have the same budgets and nothing spent.
   */
  const budgetMonth = (month: string): Budget => {
    const base: Budget = month === "2026-11" ? structuredClone(budget) : { ...structuredClone(emptyBudget), month, daysLeft: null };
    const lines = base.lines.map((l) => {
      const key = `${month}:${l.categoryId}`;
      if (!overrides.has(key)) return l;
      const b = overrides.get(key)!;
      if (b === null) return { ...l, budgetCents: null, remainingCents: null, status: "no_budget", percent: null };
      const left = b + l.carryInCents - l.spentCents;
      return { ...l, budgetCents: b, remainingCents: left, status: left < 0 ? "over" : "under", percent: b + l.carryInCents > 0 ? Math.round((l.spentCents * 100) / (b + l.carryInCents)) : 0 };
    });
    const totalBudgetCents = lines.reduce((s, l) => s + (l.budgetCents ?? 0), 0);
    const spentInBudgetedCents = lines.filter((l) => l.budgetCents !== null).reduce((s, l) => s + l.spentCents, 0);
    return {
      ...base,
      lines,
      totalBudgetCents,
      spentInBudgetedCents,
      leftCents: totalBudgetCents - spentInBudgetedCents,
      percent: totalBudgetCents > 0 ? Math.round((spentInBudgetedCents * 100) / totalBudgetCents) : 0,
    };
  };
  const matches = (t: Txn, q: URLSearchParams) => {
    if (q.get("needsReview") === "true" && !t.needsReview) return false;
    if (q.get("pending") === "true" && !t.pending) return false;
    const cats = q.getAll("category");
    if (cats.length && !cats.some((c) => (c === "uncategorized" ? t.categoryId === null && !t.splits.length : t.categoryId === c || t.splits.some((s) => s.categoryId === c)))) return false;
    if (q.get("spending") === "true") {
      // What budgets count, in the month asked for; a split by its lines only.
      if (t.excluded || t.paidFromGoal || !t.date.startsWith(q.get("month") ?? "")) return false;
      if (t.splits.length && !t.splits.some((s) => cats.includes(s.categoryId))) return false;
    }
    const s = q.get("search")?.toLowerCase();
    if (s && !t.merchant.toLowerCase().includes(s)) return false;
    return true;
  };
  const sorted = (list: Txn[], q: URLSearchParams) => {
    const sort = q.get("sort") ?? "date";
    const order = q.get("order") ?? (sort === "merchant" ? "asc" : "desc");
    const key = (t: Txn) => (sort === "amount" ? t.amountCents : sort === "merchant" ? t.merchant.toLowerCase() : t.date);
    // Stable, like the server's tie-break: equal keys keep the fixture's (newest-first) order.
    const dir = order === "desc" ? -1 : 1;
    return [...list].sort((a, b) => (key(a) < key(b) ? -dir : key(a) > key(b) ? dir : 0));
  };
  await page.route(`${API}/**`, async (route) => {
    const req = route.request();
    if (req.method() === "OPTIONS") return route.fulfill({ status: 204, headers: CORS });
    const url = new URL(req.url());
    const path = url.pathname;
    // Bank logos: the public, unauthenticated PNG endpoint (placeholder monograms, never a real bank's mark). Kept out
    // of `sent`, like the browser's other image loads; an override can still fail or hang one.
    const logo = /^\/v1\/institutions\/(ins_[0-9]{1,12})\/logo$/.exec(path);
    if (logo && req.method() === "GET") {
      const forcedLogo = options.override?.("GET", path, url.searchParams);
      if (forcedLogo === "hang") return;
      if (forcedLogo) return route.fulfill({ status: forcedLogo.status, headers: CORS, body: "" });
      const file = join(__dirname, "..", "test", "fixtures", "logos", `${logo[1]}.png`);
      return existsSync(file)
        ? route.fulfill({ status: 200, headers: { ...CORS, "content-type": "image/png", "cache-control": "public, max-age=31536000, immutable" }, body: readFileSync(file) })
        : route.fulfill({ status: 404, headers: { ...CORS, "cache-control": "public, max-age=300" }, body: "" });
    }
    const body = req.postData() ? JSON.parse(req.postData()!) : undefined;
    sent.push({ method: req.method(), path, query: url.searchParams, body });
    const json = (status: number, b?: unknown) =>
      route.fulfill({ status, headers: { ...CORS, "content-type": "application/json" }, body: b === undefined ? "" : JSON.stringify(b) });
    const get = req.method() === "GET";
    const forced = options.override?.(req.method(), path, url.searchParams);
    if (forced === "hang") return;
    if (forced) return json(forced.status, forced.body);
    if (get && path === "/v1/me") return json(200, meNow);
    if (get && path === "/v1/family") return json(200, family);
    if (req.method() === "POST" && path === "/v1/family/invites") {
      const email = String((body as { email: string }).email).trim().toLowerCase();
      const created = { ...familyInvite, id: `invite-${email}`, email };
      family = { ...family, invites: [...family.invites.filter((i) => i.email !== email), { id: created.id, email, expiresAt: created.expiresAt }] };
      return json(201, created);
    }
    if (req.method() === "DELETE" && path.startsWith("/v1/family/invites/")) {
      family = { ...family, invites: family.invites.filter((i) => i.id !== path.slice("/v1/family/invites/".length)) };
      return json(204);
    }
    if (req.method() === "DELETE" && path.startsWith("/v1/family/members/")) {
      family = { ...family, members: family.members.filter((m) => m.id !== path.slice("/v1/family/members/".length)) };
      return json(204);
    }
    if (req.method() === "POST" && path === "/v1/family/join") {
      meNow = structuredClone(meMember);
      family = structuredClone(FAMILIES.member);
      return json(200, family);
    }
    if (req.method() === "POST" && path === "/v1/family/leave") {
      meNow = { ...structuredClone(meMember), role: "owner", familyOwnerName: null };
      family = { role: "owner", owner: { id: meNow.userId, name: meNow.displayName, email: meNow.email, isYou: true }, members: [], invites: [] };
      return json(204);
    }
    if (get && path === "/v1/upcoming") return json(200, upcomingList());
    const upcomingPath = /^\/v1\/upcoming\/([^/]+)\/(charges|dismiss|restore)$/.exec(path);
    if (upcomingPath) {
      const [, id, what] = upcomingPath as unknown as [string, string, string];
      const known = upcomingAll.items.some((i) => i.id === id) || upcomingDismissed.some((d) => d.id === id);
      if (!known || options.upcoming !== "sample") return json(404, { code: "not_found", message: "Not found", field: null });
      if (get && what === "charges") return json(200, (upcomingCharges as Record<string, unknown[]>)[id] ?? []);
      if (req.method() === "POST" && what === "dismiss") {
        const item = upcomingAll.items.find((i) => i.id === id);
        if (item && !upcomingHidden.has(id)) {
          upcomingHidden.add(id);
          upcomingDismissed = [...upcomingDismissed.filter((d) => d.id !== id), { id, merchant: item.merchant }];
        }
        return json(200, { id, dismissed: true });
      }
      if (req.method() === "POST" && what === "restore") {
        upcomingHidden.delete(id);
        upcomingDismissed = upcomingDismissed.filter((d) => d.id !== id);
        return json(200, { id, dismissed: false });
      }
    }
    if (get && path === "/v1/retirement") return json(200, retirementPlan());
    if (req.method() === "POST" && path === "/v1/retirement/preview") {
      if (!retirementBase) return json(200, retirementPlan());
      // Matt alone with accounts, someone being added: Matt + Kelly's figures stand in (the mock can't do the math).
      const adding = ((body as { people?: { id?: string | null }[] }).people ?? []).some((p) => !p.id);
      if (live && retirementBase === "mattAccounts" && adding) return json(200, RETIREMENT_PLANS.accounts);
      return json(200, previewFor(retirementBase, body) ?? retirementPlan());
    }
    if (req.method() === "PATCH" && path === "/v1/retirement/settings") {
      Object.assign(retirementEdits.settings, body);
      return json(200, retirementPlan().settings);
    }
    const retirementLink = /^\/v1\/retirement\/people\/([^/]+)\/accounts\/([^/]+)$/.exec(path);
    if (retirementLink && live && (req.method() === "PUT" || req.method() === "DELETE")) {
      const [, personId, accountId] = retirementLink as unknown as [string, string, string];
      const r = req.method() === "PUT" ? withLink(live, personId, accountId, new Date().toISOString()) : withoutLink(live, personId, accountId);
      if (r) live = r.plan;
      return json(200, { ...live, change: r?.change ?? { movedFrom: null, releasedPersonId: null } });
    }
    const retirementPerson = /^\/v1\/retirement\/people\/([^/]+)$/.exec(path);
    if (retirementPerson && live && req.method() === "PATCH") {
      const id = retirementPerson[1]!;
      const change = body as Record<string, unknown>;
      live = {
        ...live,
        people: live.people.map((p) =>
          p.id !== id ? p : { ...p, ...change, ...("balanceCents" in change ? { balanceUpdatedAt: new Date().toISOString(), released: null, growsFrom: null } : {}) },
        ),
      };
      return json(200, live.people.find((p) => p.id === id));
    }
    if (retirementPerson && req.method() === "PATCH") {
      const id = retirementPerson[1]!;
      retirementEdits.people[id] = { ...retirementEdits.people[id], ...(body as object) };
      return json(200, retirementPlan().people.find((p) => p.id === id));
    }
    if (retirementPerson && req.method() === "DELETE") {
      // Kelly leaves Matt + Kelly: Matt's own plan. (No other delete has a fixture.)
      if (retirementBase === "full" && retirementPerson[1] === "person-kelly") retirementBase = "matt";
      else retirementBase = null;
      retirementEdits.settings = {};
      retirementEdits.people = {};
      return json(204);
    }
    if (req.method() === "POST" && path === "/v1/retirement/people" && live && retirementBase === "mattAccounts") {
      // Matt alone with accounts: whoever is added is "person-kelly", typed at what was sent; the figures are Matt + Kelly's.
      const added = {
        ...RETIREMENT_PLANS.accounts.people[1]!,
        ...(body as object),
        balanceUpdatedAt: new Date().toISOString(),
      } as RetirementDto["people"][number];
      live = { ...live, people: [...live.people, added], projection: RETIREMENT_PLANS.accounts.projection };
      return json(201, added);
    }
    if (req.method() === "POST" && path === "/v1/retirement/people") {
      // Kelly as the fixture has her joins Matt: Matt + Kelly. (Other additions have no fixture.)
      const kelly = RETIREMENT_PLANS.full.people[1]!;
      const b = body as Record<string, unknown>;
      const same = Object.entries(b).every(([k, v]) => (kelly as Record<string, unknown>)[k] === v);
      if (retirementBase !== "matt" || !same) return json(400, { code: "validation", message: "No fixture for this person.", field: null });
      retirementBase = "full";
      return json(201, kelly);
    }
    if (get && path === "/v1/overview") {
      // November is the fixture (its review rows from the live rows, so a confirmed one leaves); other months are empty.
      const month = url.searchParams.get("month") ?? "2026-11";
      const review = rows.filter((t) => t.needsReview && t.date.startsWith(month));
      if (month !== "2026-11") {
        return json(200, {
          ...overview,
          month,
          budget: { ...overview.budget, month, lines: [], totalSpentCents: 0, uncategorizedCents: 0, spentInBudgetedCents: 0, leftCents: overview.budget.totalBudgetCents, percent: 0, daysLeft: null },
          needsReviewCount: 0,
          uncategorizedCount: 0,
          reviewPreview: [],
        });
      }
      return json(200, { ...overview, needsReviewCount: review.length, reviewPreview: review.slice(0, 5) });
    }
    if (req.method() === "POST" && /^\/v1\/connections\/[^/]+\/sync$/.test(path)) return json(200, { added: 2, modified: 0, removed: 0 });
    if (get && path === "/v1/devices") return json(200, deviceList);
    if (get && path === "/v1/categories") {
      const all = url.searchParams.get("includeArchived") === "true";
      return json(200, [...cats].filter((c) => all || !c.archived).sort((a, b) => a.position - b.position));
    }
    if (req.method() === "POST" && path === "/v1/categories") {
      const delay = options.delayMs?.(req.method(), path, body) ?? 0;
      if (delay > 0) await new Promise((r) => setTimeout(r, delay));
      const b = body as { name: string; monthlyBudgetCents: number | null; rollover: boolean };
      if (clash(b.name)) return json(409, duplicate(b.name));
      const c: Cat = { id: `cat-new-${cats.length}`, name: b.name.trim(), position: Math.max(...cats.map((x) => x.position)) + 1, monthlyBudgetCents: b.monthlyBudgetCents, rollover: b.rollover, archived: false };
      cats.push(c);
      return json(201, c);
    }
    if (req.method() === "POST" && path === "/v1/categories/reorder") {
      const ids = (body as { ids: string[] }).ids;
      if (ids.length !== cats.length || cats.some((c) => !ids.includes(c.id))) return json(400, { code: "bad_request", message: "ids must list every category", field: "ids" });
      for (const c of cats) c.position = ids.indexOf(c.id);
      return json(204);
    }
    const billsPath = /^\/v1\/bills\/(\d{4}-\d{2})$/.exec(path);
    if (billsPath && get) return json(200, billMonth(billsPath[1]!));
    const billChart = /^\/v1\/bill-types\/([^/]+)\/chart$/.exec(path);
    if (billChart && get) {
      const c = billsGolden.charts.find((x) => x.typeId === billChart[1]);
      return c ? json(200, c.chart) : json(404, { code: "not_found", message: "Not found", field: null });
    }
    const billType = /^\/v1\/bill-types\/([^/]+)$/.exec(path);
    if (billType && req.method() === "PATCH") {
      const delay = options.delayMs?.(req.method(), path, body) ?? 0;
      if (delay > 0) await new Promise((r) => setTimeout(r, delay));
      const card = bills.cards.find((c) => c.typeId === billType[1])!;
      const u = body as { labelId?: string; clearLabel?: boolean };
      if (u.labelId) Object.assign(card, { labelId: u.labelId, labelName: labels.find((l) => l.id === u.labelId)?.name ?? card.labelName });
      if (u.clearLabel) Object.assign(card, { labelId: null, labelName: null });
      return json(200, card);
    }
    if (path === "/v1/bills/2026-11/balance" && req.method() === "PUT") {
      const cents = (body as { balanceBeforeCents: number | null }).balanceBeforeCents;
      bills.balanceBeforeCents = cents;
      bills.leftCents = cents === null ? null : cents - (bills.billsTotalCents ?? 0) - (bills.withholdingTotalCents ?? 0);
      return json(200, bills);
    }
    const billAmount = /^\/v1\/bills\/2026-11\/types\/([^/]+)$/.exec(path);
    if (billAmount && (req.method() === "PUT" || req.method() === "DELETE")) {
      const delay = options.delayMs?.(req.method(), path, body) ?? 0;
      if (delay > 0) await new Promise((r) => setTimeout(r, delay));
      const card = bills.cards.find((c) => c.typeId === billAmount[1])!;
      const cents = req.method() === "PUT" ? (body as { amountCents: number }).amountCents : null;
      const diff = (cents ?? 0) - (card.amountCents ?? 0);
      const bill = card.kind === "bill";
      Object.assign(card, { amountCents: cents, source: cents === null ? null : bill ? "manual" : "entry", paid: false });
      if (bill) bills.billsTotalCents = (bills.billsTotalCents ?? 0) + diff;
      else bills.withholdingTotalCents = (bills.withholdingTotalCents ?? 0) + diff;
      if (bills.leftCents !== null) bills.leftCents -= diff;
      return json(200, bills);
    }
    if (get && path === "/v1/labels") return json(200, labels);
    if (get && path === "/v1/connections") return json(200, conns);
    if (req.method() === "POST" && path === "/v1/plaid/link-token") {
      const b = body as { itemId?: string | null };
      return json(200, { linkToken: `link-sandbox-${b.itemId ?? "new"}`, expiration: "2026-11-28T21:30:00Z" });
    }
    if (req.method() === "POST" && path === "/v1/plaid/exchange") return json(200, conns[0]);
    const reauth = /^\/v1\/connections\/([^/]+)\/reauth-complete$/.exec(path);
    if (reauth && req.method() === "POST") {
      const c = conns.find((x) => x.id === reauth[1])!;
      c.status = "connected";
      return json(200, c);
    }
    const account = /^\/v1\/accounts\/([^/]+)$/.exec(path);
    if (account && req.method() === "PATCH") {
      const delay = options.delayMs?.(req.method(), path, body) ?? 0;
      if (delay > 0) await new Promise((r) => setTimeout(r, delay));
      const a = conns.flatMap((c) => c.accounts).find((x) => x.id === account[1])!;
      const u = body as { shown?: boolean; inOverview?: boolean; pendingReversed?: boolean; creditLimitCents?: number; clearCreditLimit?: boolean; plan529?: Conn["accounts"][number]["plan529"]; clearPlan529?: boolean };
      if (typeof u.shown === "boolean") a.shown = u.shown;
      if (typeof u.inOverview === "boolean") a.inOverview = u.inOverview;
      if (typeof u.pendingReversed === "boolean") a.pendingReversed = u.pendingReversed;
      if (typeof u.creditLimitCents === "number") a.manualCreditLimitCents = u.creditLimitCents;
      if (u.clearCreditLimit) a.manualCreditLimitCents = null;
      if (u.plan529) a.plan529 = u.plan529;
      if (u.clearPlan529) a.plan529 = null;
      return json(200, a);
    }
    if (get && path === "/v1/rules") return json(200, [...ruleList].sort((a, b) => a.position - b.position));
    const rulePath = /^\/v1\/rules(?:\/([^/]+))?(\/apply)?$/.exec(path);
    if (rulePath && !get) {
      const delay = options.delayMs?.(req.method(), path, body) ?? 0;
      if (delay > 0) await new Promise((r) => setTimeout(r, delay));
      const [, id, apply] = rulePath;
      type RuleBody = { field: RuleDto["field"]; op: RuleDto["op"]; value: string; categoryId?: string | null; labelIds?: string[]; enabled?: boolean; applyToPast?: boolean };
      if (req.method() === "POST" && id === "apply" && !apply) return json(200, applyRules(ruleList));
      if (req.method() === "POST" && id === "reorder") {
        const ids = (body as { ids: string[] }).ids;
        for (const r of ruleList) r.position = ids.indexOf(r.id);
        return json(204);
      }
      if (req.method() === "POST" && id && apply) {
        const r = ruleList.find((x) => x.id === id);
        return r ? json(200, applyRules([r])) : json(404, { code: "not_found", message: "Not found", field: null });
      }
      if (req.method() === "POST" && !id) {
        const b = body as RuleBody;
        if (sameCondition(b)) return json(409, { code: "duplicate_rule", message: "You already have a rule for that. Edit it instead.", field: null });
        const r: RuleDto = { id: `rule-new-${ruleList.length}`, field: b.field, op: b.op, value: b.value, categoryId: b.categoryId ?? null, labelIds: b.labelIds ?? [], position: Math.max(-1, ...ruleList.map((x) => x.position)) + 1, enabled: b.enabled ?? true };
        ruleList.push(r);
        return json(201, { rule: r, applied: b.applyToPast ? applyRules([r]) : null });
      }
      const i = ruleList.findIndex((x) => x.id === id);
      if (i < 0) return json(404, { code: "not_found", message: "Not found", field: null });
      if (req.method() === "DELETE") {
        ruleList.splice(i, 1);
        return json(204);
      }
      if (req.method() === "PUT") {
        const b = body as RuleBody;
        if (sameCondition(b, id)) return json(409, { code: "duplicate_rule", message: "You already have a rule for that. Edit it instead.", field: null });
        const r: RuleDto = { ...ruleList[i]!, field: b.field, op: b.op, value: b.value, categoryId: b.categoryId ?? null, labelIds: b.labelIds ?? [], enabled: b.enabled ?? true };
        ruleList[i] = r;
        return json(200, { rule: r, applied: b.applyToPast ? applyRules([r]) : null });
      }
    }
    const budgetPath = /^\/v1\/budgets\/(\d{4}-\d{2})(?:\/([^/]+))?$/.exec(path);
    if (budgetPath && get) return json(200, budgetMonth(budgetPath[1]!));
    const daysPath = /^\/v1\/budgets\/(\d{4}-\d{2})\/([^/]+)\/days$/.exec(path);
    if (daysPath && get) {
      const days = (categoryDays as Record<string, components["schemas"]["SpendingDaysDto"]>)[daysPath[2]!];
      if (!days && !cats.some((c) => c.id === daysPath[2])) return json(404, { code: "not_found", message: "Not found", field: null });
      return json(200, daysPath[1] === "2026-11" && days ? days : { totalsCents: [], previousTotalsCents: [] });
    }
    const yearPath = /^\/v1\/spending\/years\/(\d{4})$/.exec(path);
    if (yearPath && get) {
      const year = Number(yearPath[1]);
      const months = Array.from({ length: 12 }, (_, i) => ({ month: `${year}-${String(i + 1).padStart(2, "0")}`, totalSpentCents: 0 }));
      return json(200, spendingYears.find((y) => y.year === year) ?? { year, months, totalSpentCents: 0, firstYear: spendingYears[0]!.firstYear });
    }
    if (budgetPath && budgetPath[2] && (req.method() === "PUT" || req.method() === "DELETE")) {
      const delay = options.delayMs?.(req.method(), path, body) ?? 0;
      if (delay > 0) await new Promise((r) => setTimeout(r, delay));
      const [, month, categoryId] = budgetPath;
      if (req.method() === "PUT") overrides.set(`${month}:${categoryId}`, (body as { amountCents: number | null }).amountCents);
      else overrides.delete(`${month}:${categoryId}`);
      return json(200, budgetMonth(month!));
    }
    const category = /^\/v1\/categories\/([^/]+)$/.exec(path);
    if (category && req.method() === "PATCH") {
      const delay = options.delayMs?.(req.method(), path, body) ?? 0;
      if (delay > 0) await new Promise((r) => setTimeout(r, delay));
      const c = cats.find((x) => x.id === category[1])!;
      const u = body as { name?: string; monthlyBudgetCents?: number; clearBudget?: boolean; rollover?: boolean; archived?: boolean };
      if (typeof u.name === "string" && clash(u.name, c.id)) return json(409, duplicate(u.name));
      if (typeof u.name === "string") c.name = u.name.trim();
      if (typeof u.archived === "boolean") c.archived = u.archived;
      if (typeof u.monthlyBudgetCents === "number") c.monthlyBudgetCents = u.monthlyBudgetCents;
      if (u.clearBudget) c.monthlyBudgetCents = null;
      if (typeof u.rollover === "boolean") c.rollover = u.rollover;
      return json(200, c);
    }
    if (get && path === "/v1/transactions") return json(200, { items: sorted(rows.filter((t) => matches(t, url.searchParams)), url.searchParams), nextCursor: null });
    if (get && path === "/v1/transactions/summary") {
      const m = rows.filter((t) => matches(t, url.searchParams));
      const count = options.allCount !== undefined && url.searchParams.size === 0 ? options.allCount : m.length;
      return json(200, { count, totalCents: m.filter((t) => !t.excluded).reduce((s, t) => s + t.amountCents, 0), excludedCount: m.filter((t) => t.excluded).length });
    }
    const one = /^\/v1\/transactions\/([^/]+)$/.exec(path);
    if (one && get) return json(200, rows.find((t) => t.id === one[1]));
    const delay = options.delayMs?.(req.method(), path, body) ?? 0;
    if (delay > 0) await new Promise((r) => setTimeout(r, delay));
    if (one && req.method() === "PATCH") {
      const i = rows.findIndex((t) => t.id === one[1]);
      const u = body as Record<string, unknown>;
      const t = { ...rows[i]! };
      if ("categoryId" in u) Object.assign(t, { categoryId: u.categoryId, categorySource: "manual", splits: [] });
      if (u.clearCategory) Object.assign(t, { categoryId: null, categorySource: "manual", splits: [] });
      if (typeof u.reviewed === "boolean") t.needsReview = !u.reviewed;
      if (Array.isArray(u.labelIds)) t.labelIds = u.labelIds as string[];
      if (typeof u.excluded === "boolean") t.excluded = u.excluded;
      if (typeof u.note === "string") t.note = (u.note as string).trim() || null;
      rows[i] = t;
      return json(200, t);
    }
    const splitsPath = /^\/v1\/transactions\/([^/]+)\/splits$/.exec(path);
    if (splitsPath && req.method() === "PUT") {
      const i = rows.findIndex((t) => t.id === splitsPath[1]);
      const splits = (body as { splits: { categoryId: string; amountCents: number }[] }).splits;
      const sum = splits.reduce((s, l) => s + l.amountCents, 0);
      if (splits.length && sum !== rows[i]!.amountCents) {
        const money = (c: number) => `$${(c / 100).toFixed(2)}`;
        return json(400, { code: "split_mismatch", message: `Split lines add up to ${money(sum)} but the transaction is ${money(rows[i]!.amountCents)}`, field: null });
      }
      rows[i] = { ...rows[i]!, splits, categorySource: "manual" };
      return json(200, rows[i]);
    }
    if (req.method() === "POST" && path === "/v1/transactions/restore") {
      const items = (body as { items: (Partial<Txn> & { id: string })[] }).items.map((snap) => {
        const i = rows.findIndex((t) => t.id === snap.id);
        rows[i] = { ...rows[i]!, ...snap };
        return rows[i];
      });
      return json(200, { restored: items.length, skipped: 0, items });
    }
    if (req.method() === "POST" && path === "/v1/transactions/bulk") {
      const b = body as {
        ids?: string[];
        filter?: { search?: string | null; needsReview?: boolean | null; pending?: boolean | null; category?: string[] } | null;
        expectedCount?: number | null;
        categoryId?: string | null;
        addLabelIds?: string[];
        removeLabelIds?: string[];
        reviewed?: boolean | null;
        excluded?: boolean | null;
      };
      let targets: Txn[];
      if (b.filter) {
        const q = new URLSearchParams();
        if (b.filter.search) q.set("search", b.filter.search);
        if (b.filter.needsReview) q.set("needsReview", "true");
        if (b.filter.pending) q.set("pending", "true");
        for (const c of b.filter.category ?? []) q.append("category", c);
        targets = rows.filter((t) => matches(t, q));
        const count = options.allCount !== undefined && q.size === 0 ? options.allCount : targets.length;
        if (b.expectedCount != null && b.expectedCount !== count) {
          return json(409, { code: "count_changed", message: `The list changed: ${count} transactions match now, not ${b.expectedCount}. Check it and try again.`, field: null });
        }
      } else targets = rows.filter((t) => b.ids?.includes(t.id));
      const previous = targets.map((t) => ({ id: t.id, categoryId: t.categoryId, categorySource: t.categorySource, ruleId: t.ruleId, excluded: t.excluded, needsReview: t.needsReview, labelIds: t.labelIds }));
      for (const t of targets) {
        const i = rows.indexOf(t);
        const n = { ...t };
        if (b.categoryId) Object.assign(n, { categoryId: b.categoryId, categorySource: "manual", ruleId: null });
        if (b.addLabelIds?.length) n.labelIds = [...new Set([...n.labelIds, ...b.addLabelIds])];
        if (b.removeLabelIds?.length) n.labelIds = n.labelIds.filter((l) => !b.removeLabelIds!.includes(l));
        if (typeof b.reviewed === "boolean") n.needsReview = !b.reviewed;
        if (typeof b.excluded === "boolean") n.excluded = b.excluded;
        rows[i] = n;
      }
      return json(200, { updated: targets.length, previous });
    }
    // ---- Savings goals ----
    if (get && path === "/v1/goals") return json(200, [...goalList].sort((a, b) => a.position - b.position));
    if (get && path === "/v1/goals/paycheck-candidates") return json(200, paychecks);
    if (req.method() === "POST" && path === "/v1/goals/preview") return json(200, { derived: goalList[0]?.derived ?? (goalsFixture[0]!.derived as GoalDto["derived"]) });
    if (req.method() === "POST" && path === "/v1/goals") {
      const b = body as Partial<GoalDto>;
      const g: GoalDto = { ...(structuredClone(goalsFixture[0]) as GoalDto), ...b, id: `goal-new-${goalList.length}`, position: goalList.length, savedCents: 0, status: "active", paused: false, kept: false } as GoalDto;
      goalList.push(resave(g, 0));
      ledgers.set(g.id, []);
      return json(201, goalList.at(-1));
    }
    const goalPath = /^\/v1\/goals\/(goal-[^/]+)(?:\/entries(?:\/([^/]+)(\/restore)?)?)?$/.exec(path);
    if (goalPath) {
      const [, gid, entryId, restore] = goalPath;
      const gi = goalList.findIndex((g) => g.id === gid);
      if (gi < 0) return json(404, { code: "not_found", message: "Not found", field: null });
      const g = goalList[gi]!;
      const ledger = ledgers.get(gid!) ?? [];
      const isEntries = path.includes("/entries");
      if (!isEntries && req.method() === "PATCH") {
        const u = body as Partial<GoalDto>;
        let n = { ...g, ...u } as GoalDto;
        if (n.derived && typeof u.paused === "boolean") n = { ...n, derived: { ...n.derived, statusText: u.paused ? "Saving paused" : g.derived!.statusText } };
        goalList[gi] = n;
        return json(200, n);
      }
      if (!isEntries && req.method() === "DELETE") {
        goalList.splice(gi, 1);
        for (const [i, t] of rows.entries()) if (t.paidFromGoal?.goalId === gid) rows[i] = { ...t, paidFromGoal: null, excluded: false };
        return json(204);
      }
      if (isEntries && !entryId && get) return json(200, { items: ledger, nextCursor: null });
      if (isEntries && !entryId && req.method() === "POST") {
        const b = body as { kind: "one_time" | "withdrawal"; amountCents: number; note: string | null };
        const signed = b.kind === "withdrawal" ? -b.amountCents : b.amountCents;
        const entry: GoalEntryDto = { id: `entry-${ledger.length + 100}`, goalId: gid!, kind: b.kind, amountCents: signed, onDate: "2026-11-28", transactionId: null, note: b.note, createdAt: new Date().toISOString(), fromPaycheck: false };
        ledgers.set(gid!, [entry, ...ledger]);
        goalList[gi] = resave(g, g.savedCents + signed);
        return json(201, { entry, goal: goalList[gi] });
      }
      const e = entryId ? (ledger.find((x) => x.id === entryId) ?? removedEntries.get(entryId)) : undefined;
      if (e && req.method() === "DELETE") {
        ledgers.set(gid!, ledger.filter((x) => x.id !== entryId));
        removedEntries.set(e.id, e);
        goalList[gi] = resave(g, g.savedCents - e.amountCents);
        return json(200, goalList[gi]);
      }
      if (e && restore && req.method() === "POST") {
        ledgers.set(gid!, [e, ...ledger].sort((a, b) => (a.onDate < b.onDate ? 1 : a.onDate > b.onDate ? -1 : 0)));
        goalList[gi] = resave(g, g.savedCents + e.amountCents);
        return json(200, { entry: e, goal: goalList[gi] });
      }
    }
    const paidPath = /^\/v1\/transactions\/([^/]+)\/paid-from-goal$/.exec(path);
    if (paidPath) {
      const ti = rows.findIndex((t) => t.id === paidPath[1]);
      const t = rows[ti]!;
      if (req.method() === "POST") {
        const gi = goalList.findIndex((g) => g.id === (body as { goalId: string }).goalId);
        const g = goalList[gi]!;
        const amountCents = Math.min(t.amountCents, g.savedCents);
        const entry: GoalEntryDto = { id: `entry-paid-${t.id}`, goalId: g.id, kind: "paid", amountCents: -amountCents, onDate: t.date, transactionId: t.id, note: t.merchant, createdAt: new Date().toISOString(), fromPaycheck: false };
        ledgers.set(g.id, [entry, ...(ledgers.get(g.id) ?? [])]);
        goalList[gi] = resave(g, g.savedCents - amountCents, "purchase");
        rows[ti] = { ...t, excluded: true, paidFromGoal: { goalId: g.id, goalName: g.name, entryId: entry.id, amountCents } };
        return json(200, { transaction: rows[ti], goal: goalList[gi] });
      }
      if (req.method() === "DELETE" && t.paidFromGoal) {
        const p = t.paidFromGoal;
        const gi = goalList.findIndex((g) => g.id === p.goalId);
        ledgers.set(p.goalId, (ledgers.get(p.goalId) ?? []).filter((x) => x.id !== p.entryId));
        goalList[gi] = resave({ ...goalList[gi]!, status: goalList[gi]!.status === "paid" ? "active" : goalList[gi]!.status }, goalList[gi]!.savedCents + p.amountCents);
        rows[ti] = { ...t, excluded: false, paidFromGoal: null };
        return json(200, { transaction: rows[ti], goal: goalList[gi] });
      }
    }
    if (req.method() === "DELETE" && path === "/v1/me") return json(204);
    if (req.method() === "DELETE" && path.startsWith("/v1/devices/")) {
      deviceList = deviceList.filter((d) => d.id !== path.slice("/v1/devices/".length));
      return json(204);
    }
    if (req.method() === "POST" && path === "/v1/dev/reset") return json(200, { removed: 12, added: 12, failedConnections: 0 });
    return json(404, { code: "not_found", message: "Not found", field: null });
  });
  return sent;
}

export async function signedIn(page: Page) {
  await page.addInitScript(() => {
    sessionStorage.setItem("qs.devUser", "matt");
    sessionStorage.setItem("qs.devApiBase", "http://localhost:8080");
    localStorage.setItem("qs.deviceId", "3f1c2d9e-5b7a-4c1e-9d2f-0a1b2c3d4e5f");
  });
}

export async function expectAxeClean(page: Page) {
  const results = await new AxeBuilder({ page }).analyze();
  const blocking = results.violations.filter((v) => v.impact === "serious" || v.impact === "critical");
  expect(blocking.map((v) => `${v.id}: ${v.help} (${v.nodes.map((n) => n.target.join(" ")).join(", ")})`)).toEqual([]);
}

export async function expectNoHorizontalOverflow(page: Page) {
  const overflow = await page.evaluate(() => document.documentElement.scrollWidth - document.documentElement.clientWidth);
  expect(overflow).toBeLessThanOrEqual(0);
}


/**
 * How the mocked Plaid Link ends: success, closed, failed with Plaid's message, an OAuth bank's round trip, never
 * (`hang`: Link stays loading), `create` throwing on the first session only, or the script failing to load.
 */
export type PlaidMode = "success" | "exit" | "exit-error" | "oauth" | "hang" | "throw-once" | "script-error";
export const PLAID_SCRIPT = "https://cdn.plaid.com/link/v2/stable/link-initialize.js";
export const PLAID_ERROR = "The institution is down for maintenance. Try again later.";

/**
 * Stands in for Plaid's CDN script (no network to Plaid): `window.Plaid.create` records each session (token, the
 * OAuth return URL, and what sessionStorage held at that moment) in localStorage, then ends as [mode] says. Returns a
 * reader for what the page loaded from cdn.plaid.com.
 */
export async function mockPlaid(page: Page, mode: PlaidMode) {
  const scripts: string[] = [];
  await page.route("https://cdn.plaid.com/**", (route) => {
    scripts.push(route.request().url());
    if (route.request().url() !== PLAID_SCRIPT || mode === "script-error") return route.abort();
    return route.fulfill({ status: 200, contentType: "text/javascript", body: plaidScript(mode) });
  });
  return { scripts };
}

function plaidScript(mode: PlaidMode) {
  return `
window.Plaid = {
  create: function (config) {
    var log = JSON.parse(localStorage.getItem("qs.e2e.plaid") || "[]");
    log.push({ token: config.token, receivedRedirectUri: config.receivedRedirectUri || null, stored: sessionStorage.getItem("qs.plaid.link") });
    localStorage.setItem("qs.e2e.plaid", JSON.stringify(log));
    var mode = ${JSON.stringify(mode)};
    if (mode === "throw-once" && log.length === 1) throw new Error("Plaid broke");
    return {
      open: function () {
        setTimeout(function () {
          if (mode === "hang") return;
          if (config.onLoad) config.onLoad();
          if (mode === "oauth" && !config.receivedRedirectUri) {
            location.assign("/plaid/oauth/?oauth_state_id=e2e-state");
            return;
          }
          if (mode === "exit") return config.onExit(null, {});
          if (mode === "exit-error") return config.onExit({ error_type: "INSTITUTION_ERROR", error_code: "INSTITUTION_DOWN", error_message: "institution down", display_message: ${JSON.stringify(PLAID_ERROR)} }, {});
          config.onSuccess("public-sandbox-e2e", {
            institution: { name: "Baxter Credit Union", institution_id: "ins_e2e" },
            accounts: [{ id: "a1", name: "BCU Visa Signature", mask: "4417", type: "credit", subtype: "credit card" }],
          });
        }, 50);
      },
      exit: function () {},
      destroy: function () {},
    };
  },
};`;
}

/** Every Plaid Link session the page created (see [mockPlaid]). */
export async function plaidSessions(page: Page): Promise<{ token: string; receivedRedirectUri: string | null; stored: string | null }[]> {
  return page.evaluate(() => JSON.parse(localStorage.getItem("qs.e2e.plaid") || "[]"));
}

/** Any sessionStorage value holding a Plaid link token (there should be none once Link has ended). */
export async function storedLinkTokens(page: Page): Promise<string[]> {
  return page.evaluate(() => Object.keys(sessionStorage).filter((k) => (sessionStorage.getItem(k) ?? "").includes("link-sandbox")));
}

/**
 * How the stand-in identity provider answers: `ok` signs in at once, `fail` rejects with a Firebase-style error code,
 * `hang` never finishes (a popup left open).
 */
export type IdentityMode = "ok" | "fail" | "hang";

/**
 * Stands in for Firebase (the web app isn't registered yet): dev builds take `window.__qsTestIdentity`. The user is
 * kept in localStorage like Firebase's local persistence, so it survives a reload; every call is logged for
 * [identityLog]. [user] starts signed in.
 */
export async function mockIdentity(page: Page, mode: IdentityMode = "ok", opts: { user?: boolean } = {}) {
  await page.addInitScript(
    ({ mode, signedIn }) => {
      const KEY = "qs.e2e.identityUser";
      const LOG = "qs.e2e.identityLog";
      const matt = { uid: "firebase-matt", email: "matt@example.com", displayName: "Matt" };
      // Signed in on the first load of the test only (window.name outlives sign-out clearing sessionStorage).
      if (signedIn && window.name !== "qs-e2e-identity") {
        window.name = "qs-e2e-identity";
        localStorage.setItem(KEY, JSON.stringify(matt));
      }
      const listeners = new Set<(u: unknown) => void>();
      const log = (e: string) => localStorage.setItem(LOG, JSON.stringify([...JSON.parse(localStorage.getItem(LOG) ?? "[]"), e]));
      const user = () => JSON.parse(localStorage.getItem(KEY) ?? "null");
      const set = (u: unknown) => {
        if (u) localStorage.setItem(KEY, JSON.stringify(u));
        else localStorage.removeItem(KEY);
        for (const l of listeners) l(u);
      };
      const failure = (code: string) => Object.assign(new Error(code), { code });
      const step = async (name: string, code: string) => {
        log(name);
        if (mode === "fail") throw failure(code);
        if (mode === "hang") await new Promise(() => undefined);
      };
      (window as unknown as { __qsTestIdentity: unknown }).__qsTestIdentity = {
        onUserChanged(cb: (u: unknown) => void) {
          listeners.add(cb);
          setTimeout(() => cb(user()), 0);
          return () => listeners.delete(cb);
        },
        getIdToken: async () => (user() ? "firebase-id-token" : null),
        async signInWithProvider(p: string) {
          await step(`signIn:${p}`, "auth/internal-error");
          set(matt);
        },
        completeRedirect: async () => undefined,
        async sendEmailLink(email: string, url: string) {
          await step(`sendEmailLink:${email} ${url}`, "auth/internal-error");
        },
        isEmailLink: async (url: string) => url.includes("oobCode="),
        async completeEmailLink(email: string) {
          await step(`completeEmailLink:${email}`, "auth/expired-action-code");
          set(matt);
        },
        async signOut() {
          log("signOut");
          set(null);
        },
        deleteUser: async () => log("deleteUser"),
      };
    },
    { mode, signedIn: !!opts.user },
  );
}

/** Every call the stand-in identity provider got ([mockIdentity]). */
export async function identityLog(page: Page): Promise<string[]> {
  return page.evaluate(() => JSON.parse(localStorage.getItem("qs.e2e.identityLog") ?? "[]"));
}

/**
 * Every full-page capture goes through here: the phone's fixed tab bar is drawn once, at the end of the page (in the
 * main area's bottom padding), instead of baked over whatever happens to be under the viewport's bottom edge; it goes
 * back to fixed right after, so later steps see the real layout. Viewport captures (`fullPage: false`) show it where it
 * really is.
 */
export async function expectPageScreenshot(page: Page, name: string, opts: { fullPage?: boolean } = {}) {
  await bankLogosSettled(page);
  const fullPage = opts.fullPage ?? true;
  if (fullPage) await pinTabBarToPageEnd(page);
  try {
    await expect(page).toHaveScreenshot(name, { fullPage });
  } finally {
    if (fullPage) await unpinTabBar(page);
  }
}

/** An element's screenshot without the phone's fixed tab bar drawn over a tall element's end. */
export async function expectElementScreenshot(page: Page, element: Locator, name: string) {
  await bankLogosSettled(page);
  const style = await page.addStyleTag({ content: "nav[data-tab-bar] { display: none !important; }" });
  try {
    await expect(element).toHaveScreenshot(name);
  } finally {
    await style.evaluate((el) => (el as Element).remove());
  }
}

/**
 * Banks for the logo screenshots (design/bank-logos/plan.md §11): the "1 of 3 re-auth" case (Checking needs re-auth:
 * its Accounts card keeps the warning tile; BCU: logo on its blue plate; the 529 plan: no logo) plus Sample bank's
 * logo, connected, as a second bank with [extraColor] (a pale `#FBFAF9`, or null: a white plate with a hairline).
 */
export function logoBanks(cases: readonly { name: string; connections: unknown[] }[], extraColor: string | null): Conn[] {
  const base = structuredClone(cases.find((c) => c.name === "1 of 3 re-auth, owner")!.connections) as Conn[];
  const sample = base.find((c) => c.id === "item-sample")!;
  const extra: Conn = {
    ...structuredClone(sample),
    id: "item-savings",
    status: "connected",
    institutionName: "Sample savings bank",
    brandColor: extraColor,
    accounts: sample.accounts.map((a) => ({ ...a, id: "acc-savings-2231", name: "Savings", mask: "2231", subtype: "savings" })),
  };
  return [base[0]!, base[1]!, extra, base[2]!];
}

/** Every bank logo tile has loaded or fallen back (BankLogoTile's `data-bank-logo`), so captures never catch one mid-load. */
export async function bankLogosSettled(page: Page) {
  await page.waitForFunction(() => document.querySelectorAll('[data-bank-logo="loading"]').length === 0);
}

async function pinTabBarToPageEnd(page: Page) {
  await page.evaluate(() => {
    document.body.style.position = "relative";
    document.body.style.minHeight = "100vh";
    for (const nav of document.querySelectorAll<HTMLElement>("nav[data-tab-bar]")) nav.style.position = "absolute";
  });
}

async function unpinTabBar(page: Page) {
  await page.evaluate(() => {
    document.body.style.position = "";
    document.body.style.minHeight = "";
    for (const nav of document.querySelectorAll<HTMLElement>("nav[data-tab-bar]")) nav.style.position = "";
  });
}

/**
 * The phone's tab bar never covers [control] (a long page's last control) once it's scrolled into view: from the top,
 * focus scrolls it in (honoring the page's scroll-padding), and its bottom edge ends above the bar's top edge.
 */
export async function expectClearOfTabBar(page: Page, control: Locator) {
  await page.evaluate(() => window.scrollTo(0, 0));
  await control.focus();
  await expect(control).toBeInViewport({ ratio: 1 });
  // Desktop: no tab bar (display: none), so on screen and uncovered is the whole check.
  const bar = await page.locator("nav[data-tab-bar]").boundingBox();
  const box = await control.boundingBox();
  if (bar) expect(box!.y + box!.height).toBeLessThanOrEqual(bar.y);
  const hit = await control.evaluate((el) => {
    const r = el.getBoundingClientRect();
    const at = document.elementFromPoint(r.left + r.width / 2, r.bottom - 2);
    return !!at && el.contains(at);
  });
  expect(hit, "nothing is drawn over its bottom edge").toBe(true);
}
