import { expect, test, type Page } from "@playwright/test";
import golden from "../test/golden/category-month.json" with { type: "json" };
import { CHROME_ON_MAC, expectAxeClean, expectElementScreenshot, expectNoHorizontalOverflow, expectPageScreenshot, mockApi, MODES, signedIn, type Txn } from "./support";

/**
 * One category's month (`/budgets/category/`): light, dark and 150% text at 1280 and 390, axe-clean, no overflow, for
 * over budget, a split's part, no budget, a month to come, loading, error and a stale error; then the way in from
 * Budgets, a purchase opened and closed here, and the graph shared with Overview.
 */

test.use({ userAgent: CHROME_ON_MAC, timezoneId: "America/Chicago" });

type Override = Parameters<typeof mockApi>[1] extends infer O ? (O extends { override?: infer F } ? F : never) : never;

const DINING = "/budgets/category/?month=2026-11&category=cat-dining";
const HOUSEHOLD = "/budgets/category/?month=2026-11&category=cat-household";
const dining = golden.summaries.find((s) => s.case === "Dining out")!;

async function open(
  page: Page,
  path: string,
  opts: { colorScheme?: "light" | "dark"; fontScale?: number; override?: Override; rows?: (rows: Txn[]) => Txn[]; graph?: string; ready?: (page: Page) => Promise<void> } = {},
) {
  const { colorScheme = "light", fontScale = 1, override, rows, graph, ready } = opts;
  await page.clock.setFixedTime(new Date("2026-11-28T21:00:00Z"));
  await page.emulateMedia({ colorScheme, reducedMotion: "reduce" });
  const sent = await mockApi(page, { override, rows });
  await signedIn(page);
  if (graph) await page.addInitScript((g) => localStorage.setItem("spending_graph", JSON.stringify([g])), graph);
  await page.goto(path);
  // Not by role: a phone's open sheet hides the page behind it from screen readers.
  await expect(page.locator("h1")).toBeVisible();
  await (ready ? ready(page) : expect(page.getByRole("region", { name: /^Spent in / })).toBeVisible());
  if (fontScale !== 1) await page.addStyleTag({ content: `html { font-size: ${fontScale * 100}% !important; }` });
  await page.evaluate(() => document.fonts.ready);
  return sent;
}

async function check(page: Page, name: string, fullPage = true) {
  await expectPageScreenshot(page, name, { fullPage });
  await expectAxeClean(page);
  await expectNoHorizontalOverflow(page);
}

const answer = (path: string, body: unknown, status = 200): Override => (method, p) => (method === "GET" && p === path ? { status, body } : undefined);
const failing = (path: string): Override => answer(path, { code: "internal", message: "Boom", field: null }, 500);
/** November with Dining out's line from the golden's "Pets" shapes. */
const withLine = (name: string): Override => {
  const c = golden.summaries.find((s) => s.case === name)!;
  const budget = { ...c.budget, lines: c.budget.lines.map((l) => ({ ...l, categoryId: "cat-dining", categoryName: "Dining out" })) };
  return answer("/v1/budgets/2026-11", budget);
};

for (const mode of MODES) {
  test.describe(`category month ${mode.name}`, () => {
    test("over budget, the running total", async ({ page }, info) => {
      await open(page, DINING, mode);
      const card = page.getByRole("region", { name: dining.summary.heading });
      for (const text of [dining.summary.spent, dining.summary.caption, dining.summary.status]) await expect(card.getByText(text, { exact: true })).toBeVisible();
      await check(page, `category-over-${info.project.name}-${mode.name}.png`);
    });

    test("a split's part, the daily graph", async ({ page }, info) => {
      await open(page, HOUSEHOLD, { ...mode, graph: "daily" });
      const target = page.getByRole("listitem", { name: /^Target, Part of \$64\.19 · rest in Kids & school, .*\$38\.20$/ });
      await expect(target).toBeVisible();
      await check(page, `category-split-${info.project.name}-${mode.name}.png`);
    });

    test("a purchase open: beside the list, or in a sheet on a phone", async ({ page }, info) => {
      const detail = info.project.name === "phone" ? page.getByRole("dialog", { name: "Chipotle" }) : page.getByRole("complementary", { name: "Transaction details" });
      await open(page, `${DINING}&tx=txn-chipotle`, { ...mode, ready: () => expect(detail.getByRole("button", { name: "Mark reviewed" })).toBeVisible() });
      await check(page, `category-detail-${info.project.name}-${mode.name}.png`, false);
    });

    test("no budget, no graph", async ({ page }, info) => {
      await open(page, DINING, { ...mode, graph: "none", override: withLine("track only") });
      await expect(page.getByText(golden.trackOnly)).toBeVisible();
      await expect(page.getByRole("meter")).toHaveCount(0);
      await expectElementScreenshot(page, page.getByRole("region", { name: dining.summary.heading }), `category-track-only-${info.project.name}-${mode.name}.png`);
      await expectAxeClean(page);
      await expectNoHorizontalOverflow(page);
    });

    test("carried over", async ({ page }, info) => {
      await open(page, DINING, { ...mode, graph: "none", override: withLine("carried overspend") });
      await expect(page.getByText(golden.summaries.find((s) => s.case === "carried overspend")!.summary.carryIn!)).toBeVisible();
      await expectElementScreenshot(page, page.getByRole("region", { name: dining.summary.heading }), `category-carried-${info.project.name}-${mode.name}.png`);
      await expectAxeClean(page);
    });

    test("a month to come", async ({ page }, info) => {
      await open(page, "/budgets/category/?month=2026-12&category=cat-dining", { ...mode, ready: (p) => expect(p.getByRole("heading", { name: "No purchases yet" })).toBeVisible() });
      await expect(page.getByRole("slider")).toHaveCount(0);
      await check(page, `category-future-${info.project.name}-${mode.name}.png`);
    });

    test("loading", async ({ page }, info) => {
      await open(page, DINING, {
        ...mode,
        override: (method, p) => (method === "GET" && p === "/v1/transactions" ? "hang" : undefined),
        ready: async (p) => {
          await expect(p.getByRole("status", { name: "Loading purchases" })).toBeVisible();
          await expect(p.getByRole("heading", { level: 1, name: "Dining out" })).toBeVisible();
        },
      });
      await check(page, `category-loading-${info.project.name}-${mode.name}.png`);
    });

    test("an error", async ({ page }, info) => {
      await open(page, DINING, {
        ...mode,
        override: failing("/v1/transactions"),
        ready: async (p) => {
          await expect(p.getByRole("button", { name: "Try again" })).toBeVisible();
          await expect(p.getByRole("heading", { level: 1, name: "Dining out" })).toBeVisible();
        },
      });
      await check(page, `category-error-${info.project.name}-${mode.name}.png`);
    });

    test("the graph couldn't load: a banner over the rest", async ({ page }, info) => {
      await open(page, DINING, { ...mode, override: failing("/v1/budgets/2026-11/cat-dining/days") });
      await expect(page.getByText("Couldn't load. Try again.")).toBeVisible();
      await check(page, `category-stale-${info.project.name}-${mode.name}.png`);
    });
  });
}

test.describe("category month", () => {
  test("from Budgets and back, on the same month", async ({ page }, info) => {
    const sent = await open(page, "/budgets/?month=2026-10", { ready: (p) => expect(p.getByRole("button", { name: "Next month, November 2026" })).toBeVisible() });
    if (info.project.name === "phone") {
      await page.getByRole("link", { name: /^Dining out, / }).click();
    } else {
      // Desktop keeps its panel; the whole month is one link away.
      await page.getByRole("button", { name: "Dining out: budget and transactions" }).click();
      await page.getByRole("complementary", { name: "Dining out budget" }).getByRole("link", { name: "All purchases" }).click();
    }
    await expect(page).toHaveURL(/\/budgets\/category\/\?month=2026-10&category=cat-dining$/);
    await expect(page.getByText("Nothing in Dining out for October 2026.")).toBeVisible();
    const asked = sent.filter((s) => s.path === "/v1/transactions");
    expect(asked.length).toBeGreaterThan(0);
    expect(asked.every((s) => s.query.get("spending") === "true")).toBe(true);
    await page.getByRole("link", { name: "Back to budgets" }).click();
    await expect(page).toHaveURL(/\/budgets\/\?month=2026-10$/);
  });

  test("filing a purchase elsewhere takes it off this list; closing it comes back here", async ({ page }, info) => {
    await open(page, DINING);
    const row = page.getByRole("listitem", { name: /^Chipotle, / });
    await row.click();
    const detail = info.project.name === "phone" ? page.getByRole("dialog", { name: "Chipotle" }) : page.getByRole("complementary", { name: "Transaction details" });
    await detail.getByRole("radio", { name: /^Groceries/ }).click();
    await expect(page.getByText("Chipotle filed under Groceries.")).toBeVisible();
    await detail.getByRole("button", { name: /^Close/ }).click();
    await expect(detail).toHaveCount(0);
    await expect(page).toHaveURL(/\/budgets\/category\/\?month=2026-11&category=cat-dining$/);
    await expect(row).toHaveCount(0);
    await expect(page.getByRole("listitem", { name: /^Caribou/ })).toBeVisible();
  });

  test("the graph picked here is Overview's too", async ({ page }) => {
    await open(page, DINING);
    await page.getByRole("button", { name: "Choose the spending graph" }).click();
    await page.getByRole("radio", { name: /^Daily/ }).click();
    await expect(page.getByRole("slider")).toHaveAccessibleName(/^Spending per day in November/);
    await page.goto("/");
    await expect(page.getByRole("slider")).toHaveAccessibleName(/^Spending per day in November/);
  });

  test("on a tablet", async ({ page }, info) => {
    test.skip(info.project.name !== "desktop", "One size, once.");
    await page.setViewportSize({ width: 820, height: 1180 });
    await open(page, HOUSEHOLD);
    await check(page, "category-split-tablet-light.png");
  });
});
