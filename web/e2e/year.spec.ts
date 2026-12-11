import { expect, test, type Page } from "@playwright/test";
import golden from "../test/golden/year-review.json" with { type: "json" };
import { CHROME_ON_MAC, expectAxeClean, expectNoHorizontalOverflow, expectPageScreenshot, mockApi, MODES, signedIn } from "./support";

/**
 * Year in review (`/year/`): light, dark and 150% text at 1280 and 390, axe-clean, no overflow, for this year, the first
 * one, a year without spending, long amounts, loading, error and a stale error; then Overview → a year → an older month.
 */

test.use({ userAgent: CHROME_ON_MAC, timezoneId: "America/Chicago" });

type Override = Parameters<typeof mockApi>[1] extends infer O ? (O extends { override?: infer F } ? F : never) : never;

const THIS_YEAR = golden.years.find((y) => y.case === "this year")!;
const PAST = golden.years.find((y) => y.case === "a past year")!;

async function open(page: Page, path: string, opts: { colorScheme?: "light" | "dark"; fontScale?: number; override?: Override; ready?: (page: Page) => Promise<void> } = {}) {
  const { colorScheme = "light", fontScale = 1, override, ready } = opts;
  await page.clock.setFixedTime(new Date("2026-11-28T21:00:00Z"));
  await page.emulateMedia({ colorScheme, reducedMotion: "reduce" });
  const sent = await mockApi(page, { override });
  await signedIn(page);
  await page.goto(path);
  await (ready ? ready(page) : expect(page.getByRole("region", { name: /^Spent in / })).toBeVisible());
  if (fontScale !== 1) await page.addStyleTag({ content: `html { font-size: ${fontScale * 100}% !important; }` });
  await page.evaluate(() => document.fonts.ready);
  return sent;
}

async function check(page: Page, name: string) {
  await expectPageScreenshot(page, name);
  await expectAxeClean(page);
  await expectNoHorizontalOverflow(page);
}

const year = (status: number, body: unknown): Override => (method, p) => (method === "GET" && p === "/v1/spending/years/2026" ? { status, body } : undefined);
const boom = { code: "internal", message: "Boom", field: null };

for (const mode of MODES) {
  test.describe(`year in review ${mode.name}`, () => {
    test("this year", async ({ page }, info) => {
      await open(page, "/year/?year=2026", mode);
      await expect(page.getByText(THIS_YEAR.total)).toBeVisible();
      await check(page, `year-${info.project.name}-${mode.name}.png`);
    });

    test("the first year with spending", async ({ page }, info) => {
      await open(page, "/year/?year=2025", mode);
      await expect(page.getByText(PAST.total)).toBeVisible();
      await expect(page.getByRole("button", { name: "Previous year" })).toBeDisabled();
      await check(page, `year-first-${info.project.name}-${mode.name}.png`);
    });

    test("no spending", async ({ page }, info) => {
      await open(page, "/year/?year=2024", mode);
      await expect(page.getByText("No spending in 2024.")).toBeVisible();
      await check(page, `year-empty-${info.project.name}-${mode.name}.png`);
    });

    test("long amounts", async ({ page }, info) => {
      const months = THIS_YEAR.year.months.map((m) => ({ ...m, totalSpentCents: m.month > "2026-11" ? 0 : 123_456_789 }));
      await open(page, "/year/?year=2026", { ...mode, override: year(200, { ...THIS_YEAR.year, months, totalSpentCents: 1_358_024_679 }) });
      await check(page, `year-long-${info.project.name}-${mode.name}.png`);
    });

    test("loading", async ({ page }, info) => {
      await open(page, "/year/?year=2026", {
        ...mode,
        override: (method, p) => (method === "GET" && p.startsWith("/v1/spending/") ? "hang" : undefined),
        ready: (p) => expect(p.getByRole("status", { name: golden.loadingLabel })).toBeVisible(),
      });
      await check(page, `year-loading-${info.project.name}-${mode.name}.png`);
    });

    test("an error", async ({ page }, info) => {
      await open(page, "/year/?year=2026", { ...mode, override: year(500, boom), ready: (p) => expect(p.getByRole("button", { name: "Try again" })).toBeVisible() });
      await check(page, `year-error-${info.project.name}-${mode.name}.png`);
    });
  });
}

test.describe("year in review", () => {
  test("a reload that failed keeps the year under a banner", async ({ page }, info) => {
    let fail = false;
    await open(page, "/year/?year=2026", { override: (method, p) => (fail && method === "GET" && p.startsWith("/v1/spending/") ? { status: 500, body: boom } : undefined) });
    await expect(page.getByText(THIS_YEAR.total)).toBeVisible();
    fail = true;
    await page.clock.setFixedTime(new Date("2026-11-28T21:05:00Z"));
    await page.evaluate(() => window.dispatchEvent(new Event("visibilitychange")));
    await expect(page.getByText("Couldn't load. Try again.")).toBeVisible();
    await expect(page.getByText(THIS_YEAR.total)).toBeVisible();
    await check(page, `year-stale-${info.project.name}-light.png`);
  });

  test("Overview's calendar button, last year, a month older than the picker, and back to the year", async ({ page }) => {
    const sent = await open(page, "/", { ready: (p) => expect(p.getByRole("heading", { name: "Spent in November" })).toBeVisible() });
    await page.getByRole("link", { name: golden.title }).click();
    await expect(page).toHaveURL(/\/year\/\?year=2026$/);
    await page.getByRole("button", { name: "Previous year, 2025" }).click();
    await expect(page).toHaveURL(/\/year\/\?year=2025$/);
    const march = PAST.months[2]!;
    await page.getByRole("link", { name: march.accessibilityText }).click();
    await expect(page).toHaveURL(/\/\?month=2025-03$/);
    await expect(page.getByRole("heading", { name: "Spent in March" })).toBeVisible();
    expect(sent.some((s) => s.path === "/v1/overview" && s.query.get("month") === "2025-03")).toBe(true);
    await expect(page.getByRole("button", { name: "Previous month, February 2025" })).toBeEnabled();
    await expect(page.getByRole("link", { name: "See all budgets" })).toHaveAttribute("href", "/budgets/?month=2025-03");
    await page.getByRole("link", { name: golden.title }).click();
    await page.getByRole("link", { name: golden.backLabel }).click();
    await expect(page).toHaveURL(/\/\?month=2025-03$/);
  });

  test("on a tablet", async ({ page }, info) => {
    test.skip(info.project.name !== "desktop", "One size, once.");
    await page.setViewportSize({ width: 820, height: 1180 });
    await open(page, "/year/?year=2026");
    await check(page, "year-tablet-light.png");
  });
});
