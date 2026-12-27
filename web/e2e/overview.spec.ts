import { expect, test, type Page } from "@playwright/test";
import golden from "../test/golden/overview.json" with { type: "json" };
import fixture from "../test/fixtures/overview-2026-11.json" with { type: "json" };
import accounts from "../test/golden/accounts.json" with { type: "json" };
import budgets from "../test/golden/budgets.json" with { type: "json" };
import { CHROME_ON_MAC, expectAxeClean, expectElementScreenshot, expectNoHorizontalOverflow, expectPageScreenshot, logoBanks, mockApi, MODES, signedIn, type Txn } from "./support";

/**
 * Overview (P1 part d): light, dark and 150% text at 1280 and 390, axe-clean, no overflow, for the loaded month and
 * the loading, error and nothing-to-review states; the Spent card's link (Needs review or Recent transactions), the month
 * switcher and picker, Sync now.
 */

test.use({ userAgent: CHROME_ON_MAC, timezoneId: "America/Chicago" });

type Override = Parameters<typeof mockApi>[1] extends infer O ? (O extends { override?: infer F } ? F : never) : never;

async function open(
  page: Page,
  path: string,
  opts: {
    colorScheme?: "light" | "dark";
    fontScale?: number;
    rows?: (rows: Txn[]) => Txn[];
    override?: Override;
    ready?: (page: Page) => Promise<void>;
    me?: "owner" | "member";
    /** 2+ banks: the summary opened on this browser before (BanksExpandedStore). */
    banksExpanded?: boolean;
  } = {},
) {
  const { colorScheme = "light", fontScale = 1, rows, override, ready, me, banksExpanded = false } = opts;
  await page.clock.setFixedTime(new Date("2026-11-28T21:00:00Z"));
  await page.emulateMedia({ colorScheme, reducedMotion: "reduce" });
  const sent = await mockApi(page, { rows, override, me });
  await signedIn(page);
  if (banksExpanded) await page.addInitScript(() => localStorage.setItem("banks_expanded", JSON.stringify(["overview"])));
  await page.goto(path);
  await expect(page.getByRole("heading", { level: 1, name: "Overview" })).toBeVisible();
  await (ready ? ready(page) : expect(page.getByRole("heading", { name: "Spent in November" })).toBeVisible());
  if (fontScale !== 1) await page.addStyleTag({ content: `html { font-size: ${fontScale * 100}% !important; }` });
  await page.evaluate(() => document.fonts.ready);
  return sent;
}

const allReviewed = (rows: Txn[]) => rows.map((t) => ({ ...t, needsReview: false }));
const summary = golden.summaries[0]!;

for (const mode of MODES) {
  test.describe(`overview ${mode.name}`, () => {
    test("November matches the snapshot, is axe-clean, doesn't overflow", async ({ page }, info) => {
      await open(page, "/", mode);
      await expect(page.getByText(summary.totalSpentText)).toBeVisible();
      // The total budget moved to Budgets › Spending: no bar or "of / left" on the Spent card.
      const spent = page.getByRole("region", { name: "Spent in November" });
      await expect(spent).toBeVisible();
      await expect(spent.getByRole("meter")).toHaveCount(0);
      await expect(spent.getByText(budgets.months[0]!.totalBudget!.leftText)).toHaveCount(0);
      await expect(page.getByRole("link", { name: "6 transactions need review. Show them in Transactions" })).toBeVisible();
      await expect(page.getByRole("link", { name: golden.retirement[0]!.overview!.description })).toBeVisible();
      await expect(page.getByRole("heading", { name: "Checking ••0000 needs re-auth" })).toBeVisible();
      // 2 banks: the collapsed summary, the re-auth bank pinned with its Fix, Manage banks.
      const card = page.getByRole("group", { name: "Bank sync status" });
      await expect(card.getByRole("button", { name: "2 banks connected. 1 of 2 needs attention, synced 2 min ago" })).toHaveAttribute("aria-expanded", "false");
      await expect(card.getByRole("button", { name: "Fix connection for Checking ••0000" })).toBeVisible();
      await expect(card.getByRole("link", { name: "Manage banks in Accounts" })).toBeVisible();
      await expectPageScreenshot(page, `overview-${info.project.name}-${mode.name}.png`);
      await expectAxeClean(page);
      await expectNoHorizontalOverflow(page);
    });

    test("banks summary expanded: every bank as a plain status row, Manage banks last; matches the snapshot, axe-clean", async ({ page }, info) => {
      await open(page, "/", { ...mode, banksExpanded: true });
      const card = page.getByRole("group", { name: "Bank sync status" });
      await expect(card.getByRole("button", { name: /^2 banks connected\./ })).toHaveAttribute("aria-expanded", "true");
      const list = page.locator("#banks-list-overview");
      await expect(list.getByRole("listitem")).toHaveCount(2);
      await expect(list.getByRole("link")).toHaveCount(0);
      await expect(list.getByRole("button")).toHaveCount(0);
      await expect(card.getByRole("link", { name: "Manage banks in Accounts" })).toBeVisible();
      await expectElementScreenshot(page, card, `overview-banks-expanded-${info.project.name}-${mode.name}.png`);
      await expectAxeClean(page);
      await expectNoHorizontalOverflow(page);
    });

    test("banks summary, member with 2 of 3 to fix: no Fix, the plural note; matches the snapshot", async ({ page }, info) => {
      const c = accounts.banksSummary.cases.find((x) => x.name === "2 of 3 re-auth, member")!;
      await open(page, "/", {
        ...mode,
        me: "member",
        override: (method, path) => (method === "GET" && path === "/v1/overview" ? { status: 200, body: { ...fixture, connections: c.connections } } : undefined),
      });
      const card = page.getByRole("group", { name: "Bank sync status" });
      await expect(card.getByRole("button", { name: c.summary!.accessibilityLabel })).toHaveAttribute("aria-expanded", "false");
      await expect(card.getByText("Matt can reconnect them in Accounts.")).toBeVisible();
      await expect(card.getByRole("button", { name: /^Fix/ })).toHaveCount(0);
      await expectElementScreenshot(page, card, `overview-banks-member-${info.project.name}-${mode.name}.png`);
      await expectAxeClean(page);
      await expectNoHorizontalOverflow(page);
    });

    test("bank logos, expanded: a brand plate, a re-auth row's logo, a white plate with a hairline, no logo (the icon in the same slot)", async ({ page }, info) => {
      const conns = logoBanks(accounts.banksSummary.cases, null);
      await open(page, "/", {
        ...mode,
        banksExpanded: true,
        override: (method, path) => (method === "GET" && path === "/v1/overview" ? { status: 200, body: { ...fixture, connections: conns } } : undefined),
      });
      const list = page.locator("#banks-list-overview");
      await expect(list.locator('[data-bank-logo="loaded"]')).toHaveCount(3);
      await expect(list.locator('[data-bank-logo="none"]')).toHaveCount(1);
      await expect(list.locator("img")).toHaveCount(3);
      for (const img of await list.locator("img").all()) await expect(img).toHaveAttribute("alt", "");
      await expectElementScreenshot(page, page.getByRole("group", { name: "Bank sync status" }), `overview-banks-logos-${info.project.name}-${mode.name}.png`);
      await expectAxeClean(page);
      await expectNoHorizontalOverflow(page);
    });

    test("bank logo, one bank on a pale brand plate: matches the snapshot", async ({ page }, info) => {
      const one = { ...accounts.banksSummary.cases.find((c) => c.name === "one bank")!.connections[0]!, brandColor: "#FBFAF9" };
      await open(page, "/", {
        ...mode,
        override: (method, path) => (method === "GET" && path === "/v1/overview" ? { status: 200, body: { ...fixture, connections: [one] } } : undefined),
      });
      const card = page.getByRole("list", { name: "Bank sync status" });
      await expect(card.locator('[data-bank-logo="loaded"]')).toHaveCount(1);
      await expectElementScreenshot(page, card, `overview-bank-logo-pale-${info.project.name}-${mode.name}.png`);
      await expectAxeClean(page);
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

    test("the Spent card's daily graph and the graph sheet match the snapshots and are axe-clean", async ({ page }, info) => {
      await open(page, "/", mode);
      await page.getByRole("button", { name: golden.spendingChart.settingsA11y }).click();
      await expect(page.getByRole("radio", { name: /^Daily/ })).toBeVisible();
      await expectPageScreenshot(page, `overview-graph-sheet-${info.project.name}-${mode.name}.png`, { fullPage: false });
      await expectAxeClean(page);
      await page.getByRole("radio", { name: /^Daily/ }).click();
      await expect(page.getByRole("dialog")).toHaveCount(0);
      await expectElementScreenshot(page, page.getByRole("region", { name: "Spent in November" }), `overview-spent-daily-${info.project.name}-${mode.name}.png`);
      await expectAxeClean(page);
    });

    test("nothing to review: the Spent card's link is Recent transactions", async ({ page }, info) => {
      await open(page, "/", { ...mode, rows: allReviewed });
      await expect(page.getByRole("link", { name: "Recent transactions" })).toBeVisible();
      await expect(page.getByRole("link", { name: /need review/ })).toHaveCount(0);
      await expectPageScreenshot(page, `overview-nothing-to-review-${info.project.name}-${mode.name}.png`);
      await expectAxeClean(page);
      await expectNoHorizontalOverflow(page);
    });
  });
}

test.describe("overview", () => {
  test("the gear switches the Spent card's graph, keeps the pick across a reload, and No graph can be undone", async ({ page }) => {
    await open(page, "/");
    const chart = page.getByRole("slider");
    const gear = page.getByRole("button", { name: golden.spendingChart.settingsA11y });
    const sample = golden.spendingChart.cases[0]!.chart!;
    await expect(chart).toHaveAccessibleName(sample.totalDescription);
    await expect(page.getByText(sample.totalHeadline!)).toBeVisible();
    // Keyboard scrub: the headline reads the day; Escape puts it back.
    await chart.focus();
    await page.keyboard.press("End");
    await expect(page.getByText(sample.totalAt.at(-1)!)).toBeVisible();
    await page.keyboard.press("Escape");
    await expect(page.getByText(sample.totalHeadline!)).toBeVisible();

    await gear.click();
    await page.getByRole("radio", { name: /^Daily/ }).click();
    await expect(page.getByRole("dialog")).toHaveCount(0);
    await expect(chart).toHaveAccessibleName(sample.dailyDescription);
    await page.reload();
    await expect(chart).toHaveAccessibleName(sample.dailyDescription);

    await gear.click();
    await page.getByRole("radio", { name: /^No graph/ }).click();
    await expect(chart).toHaveCount(0);
    await gear.click();
    await page.getByRole("radio", { name: /^Running total/ }).click();
    await expect(chart).toHaveAccessibleName(sample.totalDescription);
  });

  test("N transactions need review opens Transactions › Needs review for the month", async ({ page }) => {
    await open(page, "/");
    const link = page.getByRole("link", { name: "6 transactions need review. Show them in Transactions" });
    await expect(link).toHaveText("6 transactions need review");
    await link.click();
    await expect(page).toHaveURL(/\/transactions\/\?month=2026-11&review=1$/);
  });

  test("1 transaction needs review (singular)", async ({ page }) => {
    await open(page, "/", {
      override: (method, path) => (method === "GET" && path === "/v1/overview" ? { status: 200, body: { ...fixture, needsReviewCount: 1 } } : undefined),
    });
    await expect(page.getByRole("link", { name: "1 transaction needs review. Show it in Transactions" })).toHaveText("1 transaction needs review");
  });

  test("Recent transactions opens Transactions", async ({ page }) => {
    await open(page, "/", { rows: allReviewed });
    await page.getByRole("link", { name: "Recent transactions" }).click();
    await expect(page).toHaveURL(/\/transactions\/$/);
  });

  test("a logo that fails to load falls back to the bank icon silently: no error, no retry, the row unchanged", async ({ page }) => {
    await open(page, "/", {
      banksExpanded: true,
      override: (method, path) => (path.endsWith("/logo") ? { status: 404 } : undefined),
    });
    const list = page.locator("#banks-list-overview");
    await expect(list.locator('[data-bank-logo="failed"]')).toHaveCount(2);
    await expect(list.locator("img")).toHaveCount(0);
    await expect(list.locator('[data-bank-logo="failed"] svg')).toHaveCount(2);
    await expect(page.getByRole("region", { name: "Notifications" })).toHaveText("");
    await expect(page.getByText("Something went wrong")).toHaveCount(0);
  });

  test("Manage banks opens Accounts with its Banks summary expanded", async ({ page }) => {
    await open(page, "/");
    await page.getByRole("link", { name: "Manage banks in Accounts" }).click();
    await expect(page).toHaveURL(/\/accounts\/$/);
    await expect(page.getByRole("button", { name: /^2 banks connected\./ })).toHaveAttribute("aria-expanded", "true");
  });

  test("cards follow Android's order; Retirement sits directly above the account card", async ({ page }) => {
    await open(page, "/");
    const order = await page.locator("main section, main a[aria-label^='Retirement'], main [aria-label='Bank sync status']").evaluateAll((els) =>
      els.map((e) => e.getAttribute("aria-label") ?? e.querySelector("h2")?.textContent ?? ""),
    );
    const names = order.map((n) => (n.startsWith("Retirement") ? "Retirement" : n));
    // From 1024px, Saving, Retirement and the account card make the right column: the same reading order.
    expect(names).toEqual(["Checking ••0000 needs re-auth", "Spent in November", "Top categories", "Saving", "Retirement", "Bank sync status"]);
  });

  test("?month= that isn't a month that has started falls back to this month", async ({ page }) => {
    for (const bad of ["2026-13", "2026-00", "2026-1", "0001-01", "2027-01"]) {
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
    await expect(page.getByRole("link", { name: /^6 transactions need review/ })).toHaveAttribute("href", "/transactions/?month=2026-11&review=1");
    await expect(page.getByRole("link", { name: /^Dining out, \$389\.40 of \$350, over by \$39\.40/ })).toHaveAttribute(
      "href",
      "/budgets/category/?month=2026-11&category=cat-dining&from=overview",
    );
    await expect(page.getByRole("link", { name: /^Couch, / })).toHaveAttribute("href", "/budgets/?view=saving&goal=goal-couch");
  });
});
