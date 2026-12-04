import AxeBuilder from "@axe-core/playwright";
import { expect, type Page } from "@playwright/test";
import budget from "../test/fixtures/budget-2026-11.json" with { type: "json" };
import categories from "../test/fixtures/categories.json" with { type: "json" };
import connections from "../test/fixtures/connections.json" with { type: "json" };
import devices from "../test/fixtures/devices.json" with { type: "json" };
import labels from "../test/fixtures/labels.json" with { type: "json" };
import me from "../test/fixtures/me.json" with { type: "json" };
import overview from "../test/fixtures/overview-2026-11.json" with { type: "json" };
import retirement from "../test/fixtures/retirement.json" with { type: "json" };
import rules from "../test/fixtures/rules.json" with { type: "json" };
import page1 from "../test/fixtures/transactions.json" with { type: "json" };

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


export type Txn = Omit<(typeof page1.items)[number], "note"> & { note: string | null };
export type Sent = { method: string; path: string; query: URLSearchParams; body: unknown };

/** A tiny in-memory backend: lists filter and sort like the server for the fields the fixtures use; PATCH saves. */
export async function mockApi(
  page: Page,
  options: {
    rows?: (rows: Txn[]) => Txn[];
    delayMs?: (method: string, path: string, body: unknown) => number;
    /** What the unfiltered summary (and an unfiltered bulk) says match, as if more rows existed than are loaded. */
    allCount?: number;
    /** Answers first: a status + body, "hang" (never answers: a loading state), or undefined for the default. */
    override?: (method: string, path: string, query: URLSearchParams) => { status: number; body?: unknown } | "hang" | undefined;
  } = {},
) {
  const rows: Txn[] = (options.rows ?? ((r) => r))(structuredClone(page1.items));
  const sent: Sent[] = [];
  const matches = (t: Txn, q: URLSearchParams) => {
    if (q.get("needsReview") === "true" && !t.needsReview) return false;
    if (q.get("pending") === "true" && !t.pending) return false;
    const cats = q.getAll("category");
    if (cats.length && !cats.some((c) => (c === "uncategorized" ? t.categoryId === null && !t.splits.length : t.categoryId === c || t.splits.some((s) => s.categoryId === c)))) return false;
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
    const body = req.postData() ? JSON.parse(req.postData()!) : undefined;
    sent.push({ method: req.method(), path, query: url.searchParams, body });
    const json = (status: number, b?: unknown) =>
      route.fulfill({ status, headers: { ...CORS, "content-type": "application/json" }, body: b === undefined ? "" : JSON.stringify(b) });
    const get = req.method() === "GET";
    const forced = options.override?.(req.method(), path, url.searchParams);
    if (forced === "hang") return;
    if (forced) return json(forced.status, forced.body);
    if (get && path === "/v1/me") return json(200, me);
    if (get && path === "/v1/retirement") return json(200, retirement);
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
    if (get && path === "/v1/devices") return json(200, devices);
    if (get && path === "/v1/categories") return json(200, categories);
    if (get && path === "/v1/labels") return json(200, labels);
    if (get && path === "/v1/connections") return json(200, connections);
    if (get && path === "/v1/rules") return json(200, rules);
    if (get && path.startsWith("/v1/budgets/")) return json(200, path.endsWith("2026-11") ? budget : { ...budget, month: path.slice(-7), lines: [] });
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
    if (req.method() === "POST" && path === "/v1/rules") {
      const b = body as { field: string; op: string; value: string; categoryId: string };
      return json(201, { rule: { id: "rule-new", ...b, labelIds: [], position: rules.length, enabled: true }, applied: 0 });
    }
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

