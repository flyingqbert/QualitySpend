import AxeBuilder from "@axe-core/playwright";
import { expect, test, type Page } from "@playwright/test";
import budget from "../test/fixtures/budget-2026-11.json" with { type: "json" };
import categories from "../test/fixtures/categories.json" with { type: "json" };
import connections from "../test/fixtures/connections.json" with { type: "json" };
import devices from "../test/fixtures/devices.json" with { type: "json" };
import labels from "../test/fixtures/labels.json" with { type: "json" };
import me from "../test/fixtures/me.json" with { type: "json" };
import rules from "../test/fixtures/rules.json" with { type: "json" };
import page1 from "../test/fixtures/transactions.json" with { type: "json" };

/**
 * Transactions + detail (P1 part a): light, dark and 150% text at 1280 and 390, axe-clean, no overflow, against the dev
 * export with the API mocked from :shared's November 2026 fixtures; plus the URL, sort, keyboard and save behavior.
 */

const API = "http://localhost:8080";
const CHROME_ON_MAC = "Mozilla/5.0 (Macintosh; Intel Mac OS X 10_15_7) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/140.0.0.0 Safari/537.36";
const MODES = [
  { name: "light", colorScheme: "light" as const, fontScale: 1 },
  { name: "dark", colorScheme: "dark" as const, fontScale: 1 },
  { name: "font150", colorScheme: "light" as const, fontScale: 1.5 },
];
const CORS = {
  "access-control-allow-origin": "*",
  "access-control-allow-methods": "GET, POST, PUT, PATCH, DELETE",
  "access-control-allow-headers": "authorization, content-type, x-device-id, x-device-name, x-device-platform, x-time-zone, x-client-version, x-client-platform",
};

test.use({ userAgent: CHROME_ON_MAC, timezoneId: "America/Chicago" });

type Txn = Omit<(typeof page1.items)[number], "note"> & { note: string | null };
type Sent = { method: string; path: string; query: URLSearchParams; body: unknown };

/** A tiny in-memory backend: lists filter and sort like the server for the fields the fixtures use; PATCH saves. */
async function mockApi(page: Page) {
  const rows: Txn[] = structuredClone(page1.items);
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
    if (get && path === "/v1/me") return json(200, me);
    if (get && path === "/v1/devices") return json(200, devices);
    if (get && path === "/v1/categories") return json(200, categories);
    if (get && path === "/v1/labels") return json(200, labels);
    if (get && path === "/v1/connections") return json(200, connections);
    if (get && path === "/v1/rules") return json(200, rules);
    if (get && path.startsWith("/v1/budgets/")) return json(200, path.endsWith("2026-11") ? budget : { ...budget, month: path.slice(-7), lines: [] });
    if (get && path === "/v1/transactions") return json(200, { items: sorted(rows.filter((t) => matches(t, url.searchParams)), url.searchParams), nextCursor: null });
    if (get && path === "/v1/transactions/summary") {
      const m = rows.filter((t) => matches(t, url.searchParams));
      return json(200, { count: m.length, totalCents: m.filter((t) => !t.excluded).reduce((s, t) => s + t.amountCents, 0), excludedCount: m.filter((t) => t.excluded).length });
    }
    const one = /^\/v1\/transactions\/([^/]+)$/.exec(path);
    if (one && get) return json(200, rows.find((t) => t.id === one[1]));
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
    return json(404, { code: "not_found", message: "Not found", field: null });
  });
  return sent;
}

async function signedIn(page: Page) {
  await page.addInitScript(() => {
    sessionStorage.setItem("qs.devUser", "matt");
    sessionStorage.setItem("qs.devApiBase", "http://localhost:8080");
    localStorage.setItem("qs.deviceId", "3f1c2d9e-5b7a-4c1e-9d2f-0a1b2c3d4e5f");
  });
}

async function open(page: Page, path: string, colorScheme: "light" | "dark" = "light", fontScale = 1) {
  await page.clock.setFixedTime(new Date("2026-11-28T21:00:00Z"));
  await page.emulateMedia({ colorScheme, reducedMotion: "reduce" });
  const sent = await mockApi(page);
  await signedIn(page);
  await page.goto(path);
  // A phone's detail sheet is modal (the page behind is aria-hidden), so look for the h1 itself.
  await expect(page.locator("h1", { hasText: "Transactions" })).toBeVisible();
  await expect(page.getByText("12 transactions")).toBeVisible();
  if (fontScale !== 1) await page.addStyleTag({ content: `html { font-size: ${fontScale * 100}% !important; }` });
  await page.evaluate(() => document.fonts.ready);
  return sent;
}

async function expectAxeClean(page: Page) {
  const results = await new AxeBuilder({ page }).analyze();
  const blocking = results.violations.filter((v) => v.impact === "serious" || v.impact === "critical");
  expect(blocking.map((v) => `${v.id}: ${v.help} (${v.nodes.map((n) => n.target.join(" ")).join(", ")})`)).toEqual([]);
}

async function expectNoHorizontalOverflow(page: Page) {
  const overflow = await page.evaluate(() => document.documentElement.scrollWidth - document.documentElement.clientWidth);
  expect(overflow).toBeLessThanOrEqual(0);
}

for (const mode of MODES) {
  test.describe(`transactions ${mode.name}`, () => {
    test("list (table on desktop) matches the snapshot, is axe-clean and doesn't overflow", async ({ page }, info) => {
      await open(page, "/transactions/", mode.colorScheme, mode.fontScale);
      await expect(page.getByText("Today · Sat, Nov 28").first()).toBeVisible();
      await expect(page).toHaveScreenshot(`transactions-${info.project.name}-${mode.name}.png`, { fullPage: true });
      await expectAxeClean(page);
      await expectNoHorizontalOverflow(page);
    });

    test("detail (split pane on desktop, sheet on phone) matches the snapshot, is axe-clean and doesn't overflow", async ({ page }, info) => {
      await open(page, "/transactions/?tx=txn-chipotle", mode.colorScheme, mode.fontScale);
      await expect(page.getByRole("checkbox", { name: "Always categorize Chipotle as Dining out" })).toBeVisible();
      await expect(page.getByText("Dining out is over by $39.40 this month")).toBeVisible();
      // Mark reviewed is pinned to the bottom of the pane / sheet: reachable without scrolling.
      const details = page.getByRole("complementary", { name: "Transaction details" }).or(page.getByRole("dialog", { name: "Chipotle" }));
      await expect(details.getByRole("button", { name: "Mark reviewed" })).toBeInViewport({ ratio: 1 });
      await expect(page).toHaveScreenshot(`transaction-detail-${info.project.name}-${mode.name}.png`);
      await expectAxeClean(page);
      await expectNoHorizontalOverflow(page);
    });

    test("detail after filing, scrolled to the end: Undo toast, labels, Always, note, exclude and Mark reviewed", async ({ page }, info) => {
      await open(page, "/transactions/?tx=txn-chipotle", mode.colorScheme, mode.fontScale);
      const details = page.getByRole("complementary", { name: "Transaction details" }).or(page.getByRole("dialog", { name: "Chipotle" }));
      await details.getByRole("radio", { name: "Groceries" }).click();
      await expect(page.getByRole("status").getByText("Chipotle filed under Groceries.")).toBeVisible();
      await expect(details.getByRole("checkbox", { name: "Always categorize Chipotle as Groceries" })).toBeVisible();
      // Scroll whatever scrolls the detail (the sticky pane, or the sheet body) to its end.
      await details.getByRole("switch", { name: "Leave out of budgets" }).evaluate((el) => {
        for (let n: Element | null = el; n; n = n.parentElement) if (n.scrollHeight > n.clientHeight + 1 && getComputedStyle(n).overflowY === "auto") n.scrollTop = n.scrollHeight;
      });
      await expect(details.getByRole("button", { name: "Mark reviewed" })).toBeInViewport({ ratio: 1 });
      await expect(page.getByRole("button", { name: "Undo" })).toBeInViewport({ ratio: 1 });
      // The toast sits above the pinned footer, never over Mark reviewed.
      await expect(async () => {
        const toast = await page.getByRole("status").boundingBox();
        const action = await details.getByRole("button", { name: "Mark reviewed" }).boundingBox();
        expect(toast!.y + toast!.height).toBeLessThanOrEqual(action!.y);
      }).toPass();
      await expect(page).toHaveScreenshot(`transaction-detail-end-${info.project.name}-${mode.name}.png`);
      await expectAxeClean(page);
      await expectNoHorizontalOverflow(page);
    });
  });
}

test.describe("transactions behavior", () => {
  test("filters and sort live in the URL and in the request", async ({ page }, info) => {
    const sent = await open(page, "/transactions/");
    await page.getByRole("button", { name: "Needs review (6)" }).click();
    await expect(page).toHaveURL(/\/transactions\/\?review=1$/);
    await expect(page.getByText("6 transactions")).toBeVisible();
    expect(sent.some((r) => r.path === "/v1/transactions" && r.query.get("needsReview") === "true")).toBe(true);

    await page.getByRole("button", { name: "Category", exact: true }).click();
    const dialog = page.getByRole("dialog", { name: "Filter by category" });
    // A tap applies (the URL updates, then the box): click, then wait for it.
    await dialog.getByRole("checkbox", { name: "Dining out" }).click();
    await expect(dialog.getByRole("checkbox", { name: "Dining out" })).toBeChecked();
    await dialog.getByRole("checkbox", { name: "Uncategorized" }).click();
    await expect(dialog.getByRole("checkbox", { name: "Uncategorized" })).toBeChecked();
    await dialog.getByRole("button", { name: "Close" }).click();
    await expect(page).toHaveURL(/category=cat-dining&category=uncategorized&review=1$/);
    await expect(page.getByText("3 transactions")).toBeVisible();

    await page.getByRole("button", { name: "Clear filters" }).click();
    await expect(page).toHaveURL(/\?review=1$/);

    if (info.project.name === "desktop") {
      await page.getByRole("button", { name: "All", exact: true }).click();
      const amount = page.getByRole("columnheader", { name: "Amount" });
      await amount.getByRole("button").click();
      await expect(page).toHaveURL(/\?sort=amount$/);
      await expect(amount).toHaveAttribute("aria-sort", "descending");
      await expect(page.locator("[data-row]").first()).toHaveAttribute("data-id", "txn-costco");
      await amount.getByRole("button").click();
      await expect(page).toHaveURL(/\?sort=amount&order=asc$/);
      await expect(amount).toHaveAttribute("aria-sort", "ascending");
      expect(sent.some((r) => r.path === "/v1/transactions" && r.query.get("sort") === "amount" && r.query.get("order") === "asc")).toBe(true);
    }

    await page.reload();
    await expect(page.getByRole("heading", { level: 1, name: "Transactions" })).toBeVisible();
  });

  test("search: / focuses it and the query reaches the URL", async ({ page }) => {
    await open(page, "/transactions/");
    await page.locator("body").press("/");
    const search = page.getByRole("searchbox", { name: "Search transactions" });
    await expect(search).toBeFocused();
    await search.fill("cost");
    await expect(page).toHaveURL(/\?q=cost$/);
    await expect(page.getByText("1 transaction", { exact: true })).toBeVisible();
  });

  test("keyboard: arrows move, Enter opens, Esc closes and returns focus to the row", async ({ page }, info) => {
    test.skip(info.project.name !== "desktop", "split pane is a desktop layout");
    await open(page, "/transactions/");
    await page.locator("[data-row]").first().focus();
    await page.keyboard.press("ArrowDown");
    await page.keyboard.press("j");
    await expect(page.locator('[data-id="txn-chipotle"]')).toBeFocused();
    await page.keyboard.press("Enter");
    await expect(page).toHaveURL(/\?tx=txn-chipotle$/);
    const pane = page.getByRole("complementary", { name: "Transaction details" });
    await expect(pane.getByRole("heading", { level: 2, name: "Chipotle" })).toBeFocused();
    await expect(page.locator('[data-id="txn-chipotle"]')).toHaveAttribute("aria-current", "true");
    await page.keyboard.press("Escape");
    await expect(page).toHaveURL(/\/transactions\/$/);
    await expect(page.locator('[data-id="txn-chipotle"]')).toBeFocused();
  });

  test("categorize from the detail: one click saves (manual), the toast offers Undo", async ({ page }) => {
    const sent = await open(page, "/transactions/?tx=txn-amazon");
    const details = page.getByRole("complementary", { name: "Transaction details" }).or(page.getByRole("dialog", { name: "Amazon" }));
    await details.getByRole("radio", { name: "Household" }).click();
    await expect(page.getByRole("status").filter({ hasText: "Amazon filed under Household." })).toBeVisible();
    await expect(details.getByRole("radio", { name: "Household" })).toHaveAttribute("aria-checked", "true");
    expect(sent.find((r) => r.method === "PATCH")?.body).toEqual({ categoryId: "cat-household" });
    await details.getByRole("button", { name: "Mark reviewed" }).click();
    await expect(page.getByRole("status").filter({ hasText: "Amazon marked reviewed." })).toBeVisible();
    await expect(details.getByRole("button", { name: "Mark reviewed" })).toHaveCount(0);
  });
});
