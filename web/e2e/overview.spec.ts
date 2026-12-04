import { expect, test, type Page } from "@playwright/test";
import golden from "../test/golden/overview.json" with { type: "json" };
import fixture from "../test/fixtures/overview-2026-11.json" with { type: "json" };
import { CHROME_ON_MAC, expectAxeClean, expectNoHorizontalOverflow, expectPageScreenshot, mockApi, MODES, signedIn, type Txn } from "./support";

/**
 * Overview (P1 part d): light, dark and 150% text at 1280 and 390, axe-clean, no overflow, for the loaded month and
 * the loading, error and all-caught-up states; one-click Confirm with Undo, the month switcher and picker, Sync now.
 */

test.use({ userAgent: CHROME_ON_MAC, timezoneId: "America/Chicago" });

type Override = Parameters<typeof mockApi>[1] extends infer O ? (O extends { override?: infer F } ? F : never) : never;

async function open(
  page: Page,
  path: string,
  opts: { colorScheme?: "light" | "dark"; fontScale?: number; rows?: (rows: Txn[]) => Txn[]; override?: Override; ready?: (page: Page) => Promise<void> } = {},
) {
  const { colorScheme = "light", fontScale = 1, rows, override, ready } = opts;
  await page.clock.setFixedTime(new Date("2026-11-28T21:00:00Z"));
  await page.emulateMedia({ colorScheme, reducedMotion: "reduce" });
  const sent = await mockApi(page, { rows, override });
  await signedIn(page);
  await page.goto(path);
  await expect(page.getByRole("heading", { level: 1, name: "Overview" })).toBeVisible();
  await (ready ? ready(page) : expect(page.getByRole("heading", { name: "Spent in November" })).toBeVisible());
  if (fontScale !== 1) await page.addStyleTag({ content: `html { font-size: ${fontScale * 100}% !important; }` });
  await page.evaluate(() => document.fonts.ready);
  return sent;
}

const allReviewed = (rows: Txn[]) => rows.map((t) => ({ ...t, needsReview: false }));
/** Overview clear, two transactions left on accounts with Count in Overview off. */
const reviewElsewhere: Override = (method, path) =>
  method === "GET" && path === "/v1/overview"
    ? { status: 200, body: { ...fixture, needsReviewCount: 0, reviewPreview: [], needsReviewElsewhereCount: 2 } }
    : undefined;
const summary = golden.summaries[0]!;

for (const mode of MODES) {
  test.describe(`overview ${mode.name}`, () => {
    test("November matches the snapshot, is axe-clean, doesn't overflow", async ({ page }, info) => {
      await open(page, "/", mode);
      await expect(page.getByText(summary.totalSpentText)).toBeVisible();
      await expect(page.getByText(summary.leftText)).toBeVisible();
      await expect(page.getByRole("heading", { name: "6 transactions need review" })).toBeVisible();
      await expect(page.getByRole("link", { name: golden.retirement[0]!.overview!.description })).toBeVisible();
      await expect(page.getByRole("heading", { name: "Checking ••0000 needs re-auth" })).toBeVisible();
      await expectPageScreenshot(page, `overview-${info.project.name}-${mode.name}.png`);
      await expectAxeClean(page);
      await expectNoHorizontalOverflow(page);
    });

    test("loading matches the snapshot and is axe-clean", async ({ page }, info) => {
      await open(page, "/", {
        ...mode,
        override: (method, path) => (method === "GET" && path === "/v1/overview" ? "hang" : undefined),
        ready: (p) => expect(p.getByRole("status", { name: "Loading overview" })).toBeVisible(),
      });
      await expectPageScreenshot(page, `overview-loading-${info.project.name}-${mode.name}.png`);
      await expectAxeClean(page);
      await expectNoHorizontalOverflow(page);
    });

    test("an error matches the snapshot and is axe-clean", async ({ page }, info) => {
      await open(page, "/", {
        ...mode,
        override: (method, path) => (method === "GET" && path === "/v1/overview" ? { status: 500, body: { code: "internal", message: "Boom", field: null } } : undefined),
        ready: (p) => expect(p.getByRole("button", { name: "Try again" })).toBeVisible(),
      });
      await expect(page.getByText("Something went wrong on our end.")).toBeVisible();
      await expectPageScreenshot(page, `overview-error-${info.project.name}-${mode.name}.png`);
      await expectAxeClean(page);
      await expectNoHorizontalOverflow(page);
    });

    test("all caught up matches the snapshot and is axe-clean", async ({ page }, info) => {
      await open(page, "/", { ...mode, rows: allReviewed });
      await expect(page.getByText("All caught up. Nothing needs review.")).toBeVisible();
      await expectPageScreenshot(page, `overview-caught-up-${info.project.name}-${mode.name}.png`);
      await expectAxeClean(page);
      await expectNoHorizontalOverflow(page);
    });

    test("caught up here, with some left in accounts not counted here", async ({ page }, info) => {
      await open(page, "/", { ...mode, override: reviewElsewhere });
      const card = page.getByRole("status").filter({ hasText: "2 to review in accounts not counted here." });
      await expect(card.getByText("All caught up", { exact: true })).toBeVisible();
      await expect(card.getByRole("link", { name: "Review them" })).toBeVisible();
      await expect(card.locator("..")).toHaveScreenshot(`overview-caught-up-elsewhere-${info.project.name}-${mode.name}.png`);
      await expectAxeClean(page);
      await expectNoHorizontalOverflow(page);
    });
  });
}

test.describe("overview", () => {
  test("Review them opens Review", async ({ page }) => {
    await open(page, "/", { override: reviewElsewhere });
    await page.getByRole("link", { name: "Review them" }).click();
    await expect(page).toHaveURL(/\/review\/$/);
  });

  test("cards follow Android's order; Retirement sits directly above the account card", async ({ page }, info) => {
    await open(page, "/");
    const order = await page.locator("main section, main a[aria-label^='Retirement'], main ul[aria-label='Bank sync status']").evaluateAll((els) =>
      els.map((e) => e.getAttribute("aria-label") ?? e.querySelector("h2")?.textContent ?? ""),
    );
    const names = order.map((n) => (n.startsWith("Retirement") ? "Retirement" : n));
    const expected =
      info.project.name === "desktop"
        ? ["Checking ••0000 needs re-auth", "Spent in November", "Top categories", "Retirement", "Bank sync status", "6 transactions need review", "Saving"]
        : ["Checking ••0000 needs re-auth", "Spent in November", "Top categories", "Saving", "6 transactions need review", "Retirement", "Bank sync status"];
    expect(names).toEqual(expected);
  });

  test("Confirm files the suggestion in one click; Undo puts it back", async ({ page }) => {
    const sent = await open(page, "/");
    const card = page.locator("section").filter({ has: page.getByRole("heading", { name: /need review/ }) });
    await card.getByRole("button", { name: "Confirm Chipotle as Dining out" }).click();
    await expect(page.getByRole("status").filter({ hasText: "Chipotle confirmed as Dining out." })).toBeVisible();
    await expect(card.getByRole("heading", { name: "5 transactions need review" })).toBeVisible();
    await expect(card.getByText("Chipotle")).toHaveCount(0);
    const patch = sent.find((s) => s.method === "PATCH" && s.path === "/v1/transactions/txn-chipotle");
    expect(patch?.body).toEqual({ reviewed: true });

    await page.getByRole("button", { name: "Undo" }).click();
    await expect(card.getByRole("heading", { name: "6 transactions need review" })).toBeVisible();
    await expect(card.getByRole("button", { name: "Confirm Chipotle as Dining out" })).toBeVisible();
    expect(sent.some((s) => s.method === "POST" && s.path === "/v1/transactions/restore")).toBe(true);
  });

  test("a failed Confirm brings the row back and says why", async ({ page }) => {
    await open(page, "/", {
      override: (method, path) => (method === "PATCH" && path.startsWith("/v1/transactions/") ? { status: 500, body: { code: "internal", message: "Boom", field: null } } : undefined),
    });
    await page.getByRole("button", { name: "Confirm Chipotle as Dining out" }).click();
    await expect(page.getByRole("status").filter({ hasText: "Something went wrong. Try again." })).toBeVisible();
    await expect(page.getByRole("button", { name: "Confirm Chipotle as Dining out" })).toBeVisible();
    await expect(page.getByRole("heading", { name: "6 transactions need review" })).toBeVisible();
  });

  test("?month= that isn't a month the picker offers falls back to this month", async ({ page }) => {
    for (const bad of ["2026-13", "2026-00", "2026-1", "2024-11", "2027-01"]) {
      const sent = await open(page, `/?month=${bad}`);
      await expect(page.getByRole("button", { name: "Next month" })).toBeDisabled();
      expect(sent.some((s) => s.path === "/v1/overview" && s.query.get("month") !== "2026-11")).toBe(false);
    }
  });

  test("month switcher: previous month and the grid picker write ?month=", async ({ page }) => {
    const sent = await open(page, "/");
    await expect(page.getByRole("button", { name: "Next month" })).toBeDisabled();
    await page.getByRole("button", { name: "Previous month, October 2026" }).click();
    await expect(page).toHaveURL(/\?month=2026-10$/);
    await expect(page.getByRole("heading", { name: "Spent in October" })).toBeVisible();
    // Goals and "Recent transactions" are about now: not on another month.
    await expect(page.getByRole("heading", { name: "Saving" })).toHaveCount(0);
    await expect(page.getByRole("link", { name: "Recent transactions" })).toHaveCount(0);
    expect(sent.some((s) => s.path === "/v1/overview" && s.query.get("month") === "2026-10")).toBe(true);

    await page.getByRole("button", { name: "Month: October 2026. Change month" }).click();
    const dialog = page.getByRole("dialog", { name: "Show month" });
    await expect(dialog.getByRole("button", { name: "October 2026" })).toHaveAttribute("aria-pressed", "true");
    await expect(dialog.getByRole("button", { name: "December 2026" })).toBeDisabled();
    await expectAxeClean(page);
    await dialog.getByRole("button", { name: "November 2026" }).click();
    await expect(dialog).toHaveCount(0);
    await expect(page).toHaveURL(/\/$/);
    await expect(page.getByRole("heading", { name: "Spent in November" })).toBeVisible();
  });

  test("Sync now syncs each connected bank and says what came in", async ({ page }) => {
    const sent = await open(page, "/");
    await page.getByRole("button", { name: "Sync now" }).click();
    await expect(page.getByRole("status").filter({ hasText: "2 new transactions." })).toBeVisible();
    const syncs = sent.filter((s) => s.method === "POST" && s.path.endsWith("/sync")).map((s) => s.path);
    // The bank that needs re-auth is skipped (it shows on its row).
    expect(syncs).toEqual(["/v1/connections/item-bcu/sync"]);
  });

  test("cards link to their screens", async ({ page }) => {
    await open(page, "/");
    await expect(page.getByRole("link", { name: "Review all, 6 to review" })).toHaveAttribute("href", "/review/");
    await expect(page.getByRole("link", { name: /^Dining out, \$389\.40 of \$350, over by \$39\.40/ })).toHaveAttribute(
      "href",
      "/transactions/?month=2026-11&category=cat-dining",
    );
    await expect(page.getByRole("link", { name: "Choose a category for Amazon" })).toHaveAttribute("href", "/review/?id=txn-amazon");
    await expect(page.getByRole("link", { name: /^Couch, / })).toHaveAttribute("href", "/budgets/?view=saving&goal=goal-couch");
    await page.getByRole("link", { name: "Review all, 6 to review" }).click();
    await expect(page).toHaveURL(/\/review\/$/);
  });
});
