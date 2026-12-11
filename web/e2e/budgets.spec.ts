import { expect, test, type Page } from "@playwright/test";
import billsGolden from "../test/golden/bills.json" with { type: "json" };
import golden from "../test/golden/budgets.json" with { type: "json" };
import { CHROME_ON_MAC, expectAxeClean, expectNoHorizontalOverflow, expectPageScreenshot, mockApi, MODES, signedIn } from "./support";

/**
 * Budgets › Spending and Edit budgets (P3a): light, dark and 150% text at 1280 and 390, axe-clean, no overflow, for
 * November, a selected bar piece with its table, the category panel (desktop), loading, error, no budgets, Edit
 * budgets and its highlighted amounts. November's numbers equal the golden JSON.
 *
 * Bills (P3b): November's cards and math, a card's 12-month chart, Left below $0, loading, error and a month without
 * bills, in the same modes; November's totals equal the golden bills JSON, and a bill's label is set from its chart.
 */

test.use({ userAgent: CHROME_ON_MAC, timezoneId: "America/Chicago" });

type Override = Parameters<typeof mockApi>[1] extends infer O ? (O extends { override?: infer F } ? F : never) : never;
type Delay = Parameters<typeof mockApi>[1] extends infer O ? (O extends { delayMs?: infer F } ? F : never) : never;

const NOV = golden.months[0]!;
const BILLS_NOV = billsGolden.months[0]!;
const SHAPES = billsGolden.months.find((m) => m.name === "shapes")!;
const billCard = (id: string) => BILLS_NOV.cards.find((c) => c.typeId === id)!;
const billsReady = (p: Page) => expect(p.getByRole("region", { name: `Bills ${BILLS_NOV.billsTotalText}` })).toBeVisible();
const line = (id: string) => NOV.lines.find((l) => l.categoryId === id)!;

async function open(
  page: Page,
  path: string,
  opts: { colorScheme?: "light" | "dark"; fontScale?: number; override?: Override; delayMs?: Delay; ready?: (page: Page) => Promise<void> } = {},
) {
  const { colorScheme = "light", fontScale = 1, override, delayMs, ready } = opts;
  await page.clock.setFixedTime(new Date("2026-11-28T21:00:00Z"));
  await page.emulateMedia({ colorScheme, reducedMotion: "reduce" });
  const sent = await mockApi(page, { override, delayMs });
  await signedIn(page);
  await page.goto(path);
  await expect(page.getByRole("heading", { level: 1 })).toBeVisible();
  await (ready ? ready(page) : expect(page.getByText(NOV.summaryLine)).toBeVisible());
  if (fontScale !== 1) await page.addStyleTag({ content: `html { font-size: ${fontScale * 100}% !important; }` });
  await page.evaluate(() => document.fonts.ready);
  return sent;
}

async function check(page: Page, name: string, fullPage = true) {
  await expectPageScreenshot(page, name, { fullPage });
  await expectAxeClean(page);
  await expectNoHorizontalOverflow(page);
}

const failing = (path: string): Override => (method, p) => (method === "GET" && p === path ? { status: 500, body: { code: "internal", message: "Boom", field: null } } : undefined);
const noBudgets: Override = (method, p) =>
  method === "GET" && p === "/v1/budgets/2026-11"
    ? { status: 200, body: { ...NOV.budget, lines: [], totalBudgetCents: 0, totalSpentCents: 0, uncategorizedCents: 0, spentInBudgetedCents: 0, leftCents: 0, percent: 0 } }
    : undefined;

for (const mode of MODES) {
  test.describe(`budgets ${mode.name}`, () => {
    test("November matches the snapshot, is axe-clean, doesn't overflow", async ({ page }, info) => {
      await open(page, "/budgets/", mode);
      await expect(page.getByRole("group", { name: "Spending by category" }).getByRole("button")).toHaveCount(NOV.segments.length);
      await check(page, `budgets-${info.project.name}-${mode.name}.png`);
    });

    test("a selected bar piece with the table alternative", async ({ page }, info) => {
      await open(page, "/budgets/", mode);
      await page.getByRole("button", { name: `${NOV.segments[1]!.text}. Find in list` }).click();
      await page.getByRole("button", { name: "Show as table" }).click();
      await expect(page.getByRole("table", { name: "Spending by category, November 2026" })).toBeVisible();
      await page.evaluate(() => window.scrollTo(0, 0));
      await check(page, `budgets-selected-${info.project.name}-${mode.name}.png`);
    });

    test("touch: the bar's 48px steppers pick a piece (phone)", async ({ page }, info) => {
      test.skip(info.project.name !== "phone", "Steppers are for coarse pointers only.");
      await open(page, "/budgets/", mode);
      const card = page.getByRole("region", { name: "Spending by category" });
      const next = card.getByRole("button", { name: "Next category" });
      await expect(card.getByRole("button", { name: "Previous category" })).toBeDisabled();
      await next.click();
      await next.click();
      await expect(card.getByRole("button", { name: `${NOV.segments[1]!.text}. Find in list` })).toHaveAttribute("aria-pressed", "true");
      await expect(card.getByRole("status")).toHaveText(NOV.segments[1]!.text);
      const box = await next.boundingBox();
      expect(Math.min(box!.width, box!.height)).toBeGreaterThanOrEqual(48);
      // A viewport capture: full-page captures drop the touch emulation, so coarse-pointer styles only show here.
      await page.evaluate(() => window.scrollTo(0, 0));
      await page.mouse.move(0, 0);
      await expect(card).toHaveScreenshot(`budgets-bar-stepper-${info.project.name}-${mode.name}.png`);
      await expectAxeClean(page);
    });

    test("the category panel with the month override (desktop)", async ({ page }, info) => {
      test.skip(info.project.name === "phone", "Below 1024px a row opens the category's month, as on Android (no panel).");
      await open(page, "/budgets/?category=cat-dining", mode);
      const panel = page.getByRole("complementary", { name: "Dining out budget" });
      await expect(panel.getByRole("textbox", { name: "November budget" })).toHaveValue("350.00");
      await expect(panel.getByText("Chipotle")).toBeVisible();
      await check(page, `budgets-panel-${info.project.name}-${mode.name}.png`);
    });

    test("the category panel with a November-only budget (desktop)", async ({ page }, info) => {
      test.skip(info.project.name === "phone", "Below 1024px a row opens the category's month, as on Android (no panel).");
      await open(page, "/budgets/?category=cat-dining", mode);
      const panel = page.getByRole("complementary", { name: "Dining out budget" });
      const field = panel.getByRole("textbox", { name: "November budget" });
      await field.fill("400");
      await field.press("Enter");
      await expect(panel.getByRole("button", { name: "Restore $350" })).toBeVisible();
      await expect(panel.getByText("Changes November only")).toBeVisible();
      await expect(panel.getByText("$10.60 left · 97% of budget")).toBeVisible();
      await field.blur();
      await page.evaluate(() => window.scrollTo(0, 0));
      await check(page, `budgets-panel-override-${info.project.name}-${mode.name}.png`);
    });

    test("loading", async ({ page }, info) => {
      await open(page, "/budgets/", {
        ...mode,
        override: (method, p) => (method === "GET" && p === "/v1/budgets/2026-11" ? "hang" : undefined),
        ready: (p) => expect(p.getByRole("status", { name: "Loading budgets" })).toBeVisible(),
      });
      await check(page, `budgets-loading-${info.project.name}-${mode.name}.png`);
    });

    test("an error", async ({ page }, info) => {
      await open(page, "/budgets/", { ...mode, override: failing("/v1/budgets/2026-11"), ready: (p) => expect(p.getByRole("button", { name: "Try again" })).toBeVisible() });
      await expect(page.getByText("Couldn't load. Try again.")).toBeVisible();
      await check(page, `budgets-error-${info.project.name}-${mode.name}.png`);
    });

    test("no budgets yet", async ({ page }, info) => {
      await open(page, "/budgets/", { ...mode, override: noBudgets, ready: (p) => expect(p.getByRole("heading", { name: "No budgets yet" })).toBeVisible() });
      await check(page, `budgets-empty-${info.project.name}-${mode.name}.png`);
    });

    test("Bills, November", async ({ page }, info) => {
      await open(page, "/budgets/?view=bills", { ...mode, ready: billsReady });
      await expect(page.getByRole("region", { name: "This month's math" })).toContainText(BILLS_NOV.leftText!);
      await expect(page.getByRole("textbox", { name: "Balance before" })).toHaveValue("4600");
      await check(page, `bills-${info.project.name}-${mode.name}.png`);
    });

    test("Bills: a card's 12-month chart", async ({ page }, info) => {
      await open(page, "/budgets/?view=bills", { ...mode, ready: billsReady });
      await page.getByRole("button", { name: billCard("bill-phone").accessibilityText }).click();
      const dialog = page.getByRole("dialog", { name: "Phone" });
      await expect(dialog.getByRole("group", { name: "Phone, last 12 months" }).getByRole("button")).toHaveCount(12);
      await check(page, `bills-chart-${info.project.name}-${mode.name}.png`, false);
      if (info.project.name !== "phone") {
        // A mouse points at a bar: no steppers.
        await expect(dialog.getByRole("button", { name: "Previous month" })).toBeHidden();
        return;
      }
      // Touch: a 48px stepper picks the month (each bar is ~27px wide on a phone).
      const previous = dialog.getByRole("button", { name: "Previous month" });
      const box = await previous.boundingBox();
      expect(Math.min(box!.width, box!.height)).toBeGreaterThanOrEqual(48);
      await expect(dialog.getByRole("button", { name: "Next month" })).toBeDisabled();
      await previous.click();
      const bars = dialog.getByRole("group", { name: "Phone, last 12 months" }).getByRole("button");
      await expect(bars.nth(10)).toHaveAttribute("aria-pressed", "true");
      await expect(dialog.getByRole("button", { name: "Next month" })).toBeEnabled();
    });

    test("Bills: a bill's amount before it posts", async ({ page }, info) => {
      await open(page, "/budgets/?view=bills", { ...mode, ready: billsReady });
      await page.getByRole("button", { name: billCard("bill-gas").accessibilityText }).click();
      const dialog = page.getByRole("dialog", { name: "Gas" });
      await expect(dialog.getByRole("textbox", { name: "Amount for November 2026" })).toHaveValue("38.50");
      await expect(dialog.getByRole("group", { name: "Gas, last 12 months" }).getByRole("button")).toHaveCount(12);
      await check(page, `bills-amount-${info.project.name}-${mode.name}.png`, false);
    });

    test("Bills: Left below $0, a card with no amount", async ({ page }, info) => {
      await open(page, "/budgets/?view=bills", {
        ...mode,
        override: (method, p) => (method === "GET" && p === "/v1/bills/2026-11" ? { status: 200, body: SHAPES.bills } : undefined),
        ready: (p) => expect(p.getByRole("region", { name: "This month's math" })).toContainText(SHAPES.leftText!),
      });
      await check(page, `bills-negative-${info.project.name}-${mode.name}.png`);
    });

    test("Bills: loading", async ({ page }, info) => {
      await open(page, "/budgets/?view=bills", {
        ...mode,
        override: (method, p) => (method === "GET" && p === "/v1/bills/2026-11" ? "hang" : undefined),
        ready: (p) => expect(p.getByRole("status", { name: "Loading bills" })).toBeVisible(),
      });
      await check(page, `bills-loading-${info.project.name}-${mode.name}.png`);
    });

    test("Bills: an error", async ({ page }, info) => {
      await open(page, "/budgets/?view=bills", { ...mode, override: failing("/v1/bills/2026-11"), ready: (p) => expect(p.getByRole("button", { name: "Try again" })).toBeVisible() });
      await check(page, `bills-error-${info.project.name}-${mode.name}.png`);
    });

    test("Bills: a month without bills", async ({ page }, info) => {
      await open(page, "/budgets/?view=bills&month=2026-12", { ...mode, ready: (p) => expect(p.getByRole("heading", { name: "No bills this month" })).toBeVisible() });
      await check(page, `bills-empty-${info.project.name}-${mode.name}.png`);
    });

    test("Edit budgets", async ({ page }, info) => {
      await open(page, "/budgets/edit/?month=2026-11", { ...mode, ready: (p) => expect(p.getByRole("textbox", { name: "Monthly budget for Groceries" })).toBeFocused() });
      await expect(page.getByText(golden.typedTotals[0]!.totalText)).toBeVisible();
      // The snapshot without the focus ring's caret position mattering.
      await page.getByRole("textbox", { name: "Monthly budget for Groceries" }).blur();
      await check(page, `budget-edit-${info.project.name}-${mode.name}.png`);
    });

    test("Edit budgets with a highlighted amount", async ({ page }, info) => {
      await open(page, "/budgets/edit/?month=2026-11", { ...mode, ready: (p) => expect(p.getByRole("textbox", { name: "Monthly budget for Groceries" })).toBeVisible() });
      await page.getByRole("textbox", { name: "Monthly budget for Dining out" }).fill("abc");
      await page.getByRole("button", { name: "Save budgets" }).click();
      await expect(page.getByRole("status").filter({ hasText: "Fix the highlighted amounts." })).toBeVisible();
      await page.getByRole("textbox", { name: "Monthly budget for Dining out" }).blur();
      await page.evaluate(() => window.scrollTo(0, 0));
      await check(page, `budget-edit-invalid-${info.project.name}-${mode.name}.png`);
    });
  });
}

test.describe("budgets", () => {
  test("November's numbers are the golden ones, as the server sent them", async ({ page }, info) => {
    await open(page, "/budgets/");
    await expect(page.getByText(NOV.summaryLine)).toBeVisible();
    await expect(page.getByText(NOV.spentText, { exact: true })).toBeVisible();
    const pieces = page.getByRole("group", { name: "Spending by category" }).getByRole("button");
    await expect(pieces).toHaveCount(NOV.segments.length);
    for (const [i, s] of NOV.segments.entries()) await expect(pieces.nth(i)).toHaveAttribute("aria-label", `${s.text}. Find in list`);
    if (info.project.name === "desktop") {
      const table = page.getByRole("table", { name: "Category budgets, November 2026" });
      const names = await table.getByRole("rowheader").evaluateAll((hs) => hs.map((h) => h.querySelector("button")!.textContent));
      expect(names).toEqual(NOV.linesBySpent.map((id) => line(id).name));
      await expect(table.getByRole("meter", { name: "Dining out budget" })).toHaveAttribute("aria-valuetext", `${line("cat-dining").statusText} · ${line("cat-dining").percent}% of budget`);
    } else {
      const links = page.getByRole("list", { name: "Category budgets" }).getByRole("link");
      expect(await links.evaluateAll((as) => as.map((a) => a.getAttribute("aria-label")))).toEqual(NOV.linesBySpent.map((id) => line(id).accessibilityText));
    }
    await expect(page.getByRole("link", { name: "Review $34.99 uncategorized" })).toHaveAttribute("href", "/review/");
    await expect(page.getByText(golden.uncategorizedCaptions[1]!.text)).toBeVisible();
  });

  test("month switcher goes back freely and one month ahead; tabs write ?view=", async ({ page }) => {
    const sent = await open(page, "/budgets/");
    await page.getByRole("button", { name: "Next month, December 2026" }).click();
    await expect(page).toHaveURL(/\?month=2026-12$/);
    await expect(page.getByText("$0.00 of $2,800 · 0%")).toBeVisible();
    await expect(page.getByRole("button", { name: "Next month" })).toBeDisabled();
    expect(sent.some((s) => s.path === "/v1/budgets/2026-12")).toBe(true);
    await page.getByRole("button", { name: "Previous month, November 2026" }).click();
    await expect(page).toHaveURL(/\/budgets\/$/);
    await page.getByRole("button", { name: "Month: November 2026. Change month" }).click();
    const dialog = page.getByRole("dialog", { name: "Show month" });
    await dialog.getByRole("button", { name: "Previous year" }).click();
    await dialog.getByRole("button", { name: "March 2025" }).click();
    await expect(page).toHaveURL(/\?month=2025-03$/);

    await page.getByRole("tab", { name: "Bills" }).click();
    await expect(page).toHaveURL(/view=bills/);
    await expect(page.getByRole("heading", { name: "No bills this month" })).toBeVisible();
    expect(sent.some((s) => s.path === "/v1/bills/2025-03")).toBe(true);
    await expect(page.getByRole("link", { name: "Edit budgets" })).toHaveCount(0);
    await page.getByRole("tab", { name: "Saving" }).click();
    await expect(page.getByRole("list", { name: "Savings goals" })).toBeVisible();
    await expect(page.getByRole("button", { name: "New goal" }).first()).toBeVisible();
    await page.getByRole("tab", { name: "Spending" }).click();
    await expect(page.getByRole("link", { name: "Edit budgets" })).toHaveAttribute("href", "/budgets/edit/?month=2025-03");
  });

  test("Bills: November's cards and totals are the golden ones, as the server sent them", async ({ page }) => {
    await open(page, "/budgets/?view=bills", { ready: billsReady });
    const bills = page.getByRole("region", { name: `Bills ${BILLS_NOV.billsTotalText}` });
    expect(await bills.getByRole("button").evaluateAll((bs) => bs.map((b) => b.getAttribute("aria-label")))).toEqual(BILLS_NOV.billIds.map((id) => billCard(id).accessibilityText));
    const withholding = page.getByRole("region", { name: `Withholding ${BILLS_NOV.withholdingTotalText}` });
    expect(await withholding.getByRole("button").evaluateAll((bs) => bs.map((b) => b.getAttribute("aria-label")))).toEqual(BILLS_NOV.withholdingIds.map((id) => billCard(id).accessibilityText));
    const math = page.getByRole("region", { name: "This month's math" }).getByRole("definition");
    await expect(math).toHaveText([BILLS_NOV.balanceBeforeText!, BILLS_NOV.billsTotalText!, BILLS_NOV.withholdingTotalText!, BILLS_NOV.leftText!]);
    expect([BILLS_NOV.billsTotalText, BILLS_NOV.withholdingTotalText, BILLS_NOV.balanceBeforeText, BILLS_NOV.leftText]).toEqual(["$2,615.60", "$1,500.00", "$4,600.00", "$484.40"]);
  });

  test("Bills: the chart's average / high / low and month captions; arrow keys between months", async ({ page }) => {
    await open(page, "/budgets/?view=bills", { ready: billsReady });
    const chart = billsGolden.charts.find((c) => c.typeId === "bill-electric")!;
    await page.getByRole("button", { name: billCard("bill-electric").accessibilityText }).click();
    const dialog = page.getByRole("dialog", { name: "Electric" });
    const bars = dialog.getByRole("group", { name: "Electric, last 12 months" }).getByRole("button");
    await expect(bars).toHaveCount(12);
    expect(await bars.evaluateAll((bs) => bs.map((b) => b.getAttribute("aria-label")))).toEqual(chart.captions);
    await expect(dialog.getByRole("definition")).toHaveText([chart.average, chart.high, chart.low]);
    await bars.nth(11).focus();
    await page.keyboard.press("ArrowLeft");
    await expect(bars.nth(10)).toBeFocused();
    await expect(bars.nth(10)).toHaveAttribute("aria-pressed", "true");
    await expect(dialog.getByText(chart.captions[10]!, { exact: true })).toBeVisible();
    await expectAxeClean(page);
  });

  test("Bills: a bill's label is set from its chart; withholding has none", async ({ page }) => {
    const sent = await open(page, "/budgets/?view=bills", { ready: billsReady });
    await page.getByRole("button", { name: billCard("bill-gas").accessibilityText }).click();
    const dialog = page.getByRole("dialog", { name: "Gas" });
    await dialog.getByRole("button", { name: "Label Bill: Gas" }).click();
    await page.getByRole("dialog", { name: "Label for Gas" }).getByRole("radio", { name: "Kids" }).click();
    await expect(dialog.getByRole("button", { name: "Label Kids" })).toBeVisible();
    expect(sent.find((s) => s.method === "PATCH")).toMatchObject({ path: "/v1/bill-types/bill-gas", body: { labelId: "label-kids" } });
    await page.keyboard.press("Escape");
    await page.getByRole("button", { name: billCard("bill-min").accessibilityText }).click();
    await expect(page.getByRole("dialog", { name: "Account Min Balance" }).getByRole("button", { name: /^Label/ })).toHaveCount(0);
  });

  test("Bills: a bill's amount is saved from its sheet at once, and goes back if the server says no", async ({ page }) => {
    let fail = true;
    const sent = await open(page, "/budgets/?view=bills", {
      ready: billsReady,
      override: (method) => (method === "PUT" && fail ? { status: 500, body: { code: "internal", message: "Boom", field: null } } : undefined),
    });
    const gas = billCard("bill-gas");
    await page.getByRole("button", { name: gas.accessibilityText }).click();
    const dialog = page.getByRole("dialog", { name: "Gas" });
    const field = dialog.getByRole("textbox", { name: "Amount for November 2026" });
    await field.fill("abc");
    await field.press("Enter");
    await expect(dialog.getByText("Enter an amount, like 835.19")).toBeVisible();
    await field.fill("41.20");
    await field.press("Enter");
    await expect(page.getByText("Something went wrong. Try again.")).toBeVisible();
    await expect(dialog).toBeVisible();
    await page.keyboard.press("Escape");
    await expect(page.getByRole("button", { name: gas.accessibilityText })).toBeVisible();
    fail = false;
    await page.getByRole("button", { name: gas.accessibilityText }).click();
    await field.fill("41.20");
    await dialog.getByRole("button", { name: "Save" }).click();
    await expect(dialog).toHaveCount(0);
    await expect(page.getByRole("button", { name: "Gas, Not posted yet, $41.20" })).toBeVisible();
    await expect(page.getByRole("region", { name: "Bills $2,618.30" })).toBeVisible();
    expect(sent.filter((s) => s.method === "PUT").at(-1)).toMatchObject({ path: "/v1/bills/2026-11/types/bill-gas", body: { amountCents: 4120 } });
    // Typed this month: it can be removed.
    await page.getByRole("button", { name: "Gas, Not posted yet, $41.20" }).click();
    await dialog.getByRole("button", { name: "Remove amount" }).click();
    await expect(dialog).toHaveCount(0);
    await expect(page.getByRole("button", { name: /^Gas, .*no amount this month$/ })).toBeVisible();
    // A posted bill has no field.
    await page.getByRole("button", { name: billCard("bill-electric").accessibilityText }).click();
    await expect(page.getByRole("dialog", { name: "Electric" }).getByRole("textbox")).toHaveCount(0);
  });

  test("Bills: Balance before saves on Enter, and the math follows; blank clears it", async ({ page }) => {
    const sent = await open(page, "/budgets/?view=bills", { ready: billsReady });
    const field = page.getByRole("textbox", { name: "Balance before" });
    const math = page.getByRole("region", { name: "This month's math" });
    await field.fill("5005.75");
    await field.press("Enter");
    await expect(math.getByRole("definition")).toHaveText(["$5,005.75", BILLS_NOV.billsTotalText!, BILLS_NOV.withholdingTotalText!, "$890.15"]);
    expect(sent.find((s) => s.path === "/v1/bills/2026-11/balance")).toMatchObject({ method: "PUT", body: { balanceBeforeCents: 500575 } });
    await field.fill("");
    await field.blur();
    await expect(math).toHaveCount(0);
    expect(sent.filter((s) => s.path === "/v1/bills/2026-11/balance").at(-1)!.body).toEqual({ balanceBeforeCents: null });
  });

  test("About the colors opens and closes", async ({ page }) => {
    await open(page, "/budgets/");
    await page.getByRole("button", { name: "About the colors" }).click();
    const dialog = page.getByRole("dialog", { name: "About the colors" });
    await expect(dialog).toContainText("6 biggest categories");
    await expectAxeClean(page);
    await page.keyboard.press("Escape");
    await expect(dialog).toHaveCount(0);
    await expect(page.getByRole("button", { name: "About the colors" })).toBeFocused();
  });

  test("phone: a row opens that category's month, as on Android", async ({ page }, info) => {
    test.skip(info.project.name !== "phone", "Desktop rows open the panel.");
    await open(page, "/budgets/");
    await page.getByRole("link", { name: line("cat-dining").accessibilityText }).click();
    await expect(page).toHaveURL(/\/budgets\/category\/\?month=2026-11&category=cat-dining$/);
  });

  test("month override: Enter saves November only; Restore puts $350 back", async ({ page }, info) => {
    test.skip(info.project.name === "phone", "The panel is desktop only.");
    const sent = await open(page, "/budgets/");
    await page.getByRole("button", { name: "Dining out: budget and transactions" }).click();
    await expect(page).toHaveURL(/\?category=cat-dining$/);
    const panel = page.getByRole("complementary", { name: "Dining out budget" });
    await expect(panel.getByRole("heading", { name: "Dining out" })).toBeFocused();
    const field = panel.getByRole("textbox", { name: "November budget" });
    await field.fill("400");
    await field.press("Enter");
    await expect(panel.getByText("$10.60 left · 97% of budget")).toBeVisible();
    expect(sent.find((s) => s.method === "PUT")).toMatchObject({ path: "/v1/budgets/2026-11/cat-dining", body: { amountCents: 40000 } });
    await expect(panel.getByText("Changes November only")).toBeVisible();
    await panel.getByRole("button", { name: "Restore $350" }).click();
    await expect(field).toHaveValue("350.00");
    await expect(panel.getByText(`${line("cat-dining").statusText} · ${line("cat-dining").percent}% of budget`)).toBeVisible();
    expect(sent.some((s) => s.method === "DELETE" && s.path === "/v1/budgets/2026-11/cat-dining")).toBe(true);
    await panel.getByRole("button", { name: "Close" }).click();
    await expect(page).toHaveURL(/\/budgets\/$/);
  });

  test("a failed override puts the amount back and says why", async ({ page }, info) => {
    test.skip(info.project.name === "phone", "The panel is desktop only.");
    await open(page, "/budgets/?category=cat-dining", {
      override: (method) => (method === "PUT" ? { status: 500, body: { code: "internal", message: "Boom", field: null } } : undefined),
    });
    const field = page.getByRole("textbox", { name: "November budget" });
    await field.fill("400");
    await field.press("Enter");
    await expect(page.getByRole("status").filter({ hasText: "Something went wrong. Try again." })).toBeVisible();
    await expect(field).toHaveValue("350.00");
  });

  test("Edit budgets: the total follows typing; Save sends what changed and goes back", async ({ page }) => {
    const sent = await open(page, "/budgets/");
    await page.getByRole("link", { name: "Edit budgets" }).click();
    const groceries = page.getByRole("textbox", { name: "Monthly budget for Groceries" });
    await expect(groceries).toBeFocused();
    await page.keyboard.type("950");
    await expect(page.getByText("$2,850.00")).toBeVisible();
    await page.getByRole("switch", { name: "Rollover for Dining out" }).click();
    await page.getByRole("button", { name: "Save budgets" }).click();
    await expect(page.getByRole("status").filter({ hasText: "Budgets saved." })).toBeVisible();
    await expect(page).toHaveURL(/\/budgets\/$/);
    expect(sent.filter((s) => s.method === "PATCH").map((s) => [s.path, s.body])).toEqual([
      ["/v1/categories/cat-groceries", { monthlyBudgetCents: 95000 }],
      ["/v1/categories/cat-dining", { rollover: true }],
    ]);
  });

  test("Edit budgets: Cancel goes back without saving", async ({ page }) => {
    const sent = await open(page, "/budgets/edit/?month=2026-10", { ready: (p) => expect(p.getByRole("textbox", { name: "Monthly budget for Groceries" })).toBeVisible() });
    await expect(page.getByText("Monthly amounts for October 2026 onward.", { exact: false })).toBeVisible();
    await page.getByRole("textbox", { name: "Monthly budget for Groceries" }).fill("1");
    await page.getByRole("link", { name: "Cancel" }).click();
    await expect(page).toHaveURL(/\/budgets\/\?month=2026-10$/);
    expect(sent.some((s) => s.method === "PATCH")).toBe(false);
  });
});
