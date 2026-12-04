import { expect, test, type Locator, type Page } from "@playwright/test";
import golden from "../test/golden/goals.json" with { type: "json" };
import { CHROME_ON_MAC, expectAxeClean, expectNoHorizontalOverflow, expectPageScreenshot, mockApi, MODES, signedIn } from "./support";

/**
 * Savings goals and Pay from savings (P4b): light, dark and 150% text at 1280 and 390, axe-clean, no overflow, for
 * Budgets › Saving, Couch's and Summer trip's panels (beside the list on desktop, a sheet on a phone), New goal with
 * its errors, the paycheck picker, Add money, and Pay from savings on a purchase with Keep / Take out. Couch and Summer
 * trip's panel strings equal the golden JSON; add money, pause, complete, pay and remove run against the mock API.
 */

test.use({ userAgent: CHROME_ON_MAC, timezoneId: "America/Chicago" });

type Options = NonNullable<Parameters<typeof mockApi>[1]>;
const panel = (name: string) => golden.panels.find((p) => p.name === name)!;
const goalsList = (page: Page) => page.getByRole("list", { name: "Savings goals" });

async function open(
  page: Page,
  path: string,
  opts: { colorScheme?: "light" | "dark"; fontScale?: number; override?: Options["override"]; rows?: Options["rows"]; ready?: (page: Page) => Promise<void> } = {},
) {
  const { colorScheme = "light", fontScale = 1, override, rows, ready } = opts;
  await page.clock.setFixedTime(new Date("2026-11-28T21:00:00Z"));
  await page.emulateMedia({ colorScheme, reducedMotion: "reduce" });
  const sent = await mockApi(page, { override, rows });
  await signedIn(page);
  await page.goto(path);
  await expect(page.locator("h1").first()).toBeVisible();
  await (ready ? ready(page) : expect(goalsList(page).getByRole("listitem")).toHaveCount(2));
  if (fontScale !== 1) await page.addStyleTag({ content: `html { font-size: ${fontScale * 100}% !important; }` });
  await page.evaluate(() => document.fonts.ready);
  return sent;
}

/** Pages: full height. Dialogs and sheets: the viewport. */
async function checkPart(page: Page, part: Locator, name: string) {
  await expect(part).toHaveScreenshot(name);
  await expectAxeClean(page);
  await expectNoHorizontalOverflow(page);
}

async function check(page: Page, name: string, fullPage = true) {
  await expectPageScreenshot(page, name, { fullPage });
  await expectAxeClean(page);
  await expectNoHorizontalOverflow(page);
}

/** The goal panel: the side panel on desktop, the sheet on a phone. */
const goalPanel = (page: Page, name: string): Locator => page.getByRole("complementary", { name }).or(page.getByRole("dialog", { name }));
const couchReady = (p: Page) => expect(goalPanel(p, "Couch").getByText(panel("Couch").progressLine)).toBeVisible();
const costcoDetail = (page: Page) => page.getByRole("complementary", { name: "Transaction details" }).or(page.getByRole("dialog", { name: "Costco" }));
const openCostco = (page: Page, mode: { colorScheme?: "light" | "dark"; fontScale?: number } = {}) =>
  open(page, "/transactions/?tx=txn-costco", { ...mode, ready: (p) => expect(costcoDetail(p).getByRole("button", { name: /^Pay from savings/ })).toBeVisible() });

for (const mode of MODES) {
  test.describe(`goals ${mode.name}`, () => {
    test("Budgets › Saving matches the snapshot, is axe-clean, doesn't overflow", async ({ page }, info) => {
      await open(page, "/budgets/?view=saving", mode);
      await expect(page.getByText("$4,700 saved of $8,000")).toBeVisible();
      await check(page, `goals-${info.project.name}-${mode.name}.png`);
    });

    for (const name of ["Couch", "Summer trip"]) {
      test(`${name}'s panel`, async ({ page }, info) => {
        const p = panel(name);
        await open(page, `/budgets/?view=saving&goal=${p.goal.id}`, { ...mode, ready: (pg) => expect(goalPanel(pg, p.title).getByText(p.progressLine)).toBeVisible() });
        const box = goalPanel(page, p.title);
        await expect(box.getByRole("list", { name: "History" }).getByRole("listitem")).toHaveCount(5);
        const slug = name === "Couch" ? "couch" : "trip";
        await check(page, `goals-${slug}-${info.project.name}-${mode.name}.png`, info.project.name === "desktop");
      });
    }

    test("New goal with Save's errors", async ({ page }, info) => {
      await open(page, "/budgets/?view=saving", mode);
      await page.getByRole("button", { name: "New goal" }).first().click();
      const dialog = page.getByRole("dialog", { name: "New goal" });
      await dialog.getByRole("button", { name: "Create goal" }).click();
      await expect(dialog.getByText("Give the goal a name.")).toBeVisible();
      await check(page, `goals-new-${info.project.name}-${mode.name}.png`, false);
    });

    test("the paycheck picker", async ({ page }, info) => {
      await open(page, "/budgets/?view=saving", mode);
      await page.getByRole("button", { name: "New goal" }).first().click();
      const dialog = page.getByRole("dialog", { name: "New goal" });
      // Paycheck with none picked goes straight to the list.
      await dialog.getByRole("button", { name: "Paycheck" }).click();
      const picker = page.getByRole("dialog", { name: "Pick a paycheck" });
      await expect(picker.getByRole("radio").first()).toBeVisible();
      await check(page, `goals-paycheck-${info.project.name}-${mode.name}.png`, false);
    });

    test("Add money", async ({ page }, info) => {
      await open(page, "/budgets/?view=saving&goal=goal-couch", { ...mode, ready: couchReady });
      await goalPanel(page, "Couch").getByRole("button", { name: "Add money" }).first().click();
      const dialog = page.getByRole("dialog", { name: "Add money to Couch" });
      await dialog.getByRole("textbox", { name: "Amount" }).fill("50");
      await expect(dialog.getByRole("button", { name: "Add $50" })).toBeVisible();
      await check(page, `goals-add-${info.project.name}-${mode.name}.png`, false);
    });

    test("Pay from savings: the goal picker, then Keep / Take out", async ({ page }, info) => {
      await openCostco(page, mode);
      await costcoDetail(page).getByRole("button", { name: /^Pay from savings/ }).click();
      const picker = page.getByRole("dialog", { name: "Pay from savings" });
      await expect(picker.getByText("$3,000 saved")).toBeVisible();
      // The list and detail behind the dialog settle at slightly different scroll positions run to run,
      // so captures that follow a scroll frame the part under test only.
      await checkPart(page, picker, `goals-pay-picker-${info.project.name}-${mode.name}.png`);
      await picker.getByRole("radio", { name: /Summer trip/ }).click();
      const left = page.getByRole("dialog", { name: "$2,787.37 left in Summer trip" });
      await expect(left.getByRole("button", { name: "Keep $2,787.37 in Summer trip" })).toBeVisible();
      await checkPart(page, left, `goals-money-left-${info.project.name}-${mode.name}.png`);
    });

    test("a purchase paid from Couch", async ({ page }, info) => {
      const paid = "Paid from Couch, $212.63 from savings, left out of budgets";
      await open(page, "/transactions/?tx=txn-costco", {
        ...mode,
        rows: (rows) => rows.map((t) => (t.id === "txn-costco" ? { ...t, excluded: true, paidFromGoal: { goalId: "goal-couch", goalName: "Couch", entryId: "entry-paid", amountCents: 21263 } } : t)),
        ready: (p) => expect(costcoDetail(p).getByRole("group", { name: paid })).toBeVisible(),
      });
      const row = costcoDetail(page).getByRole("group", { name: paid });
      // Retried: at 150% the pane's height settles a frame after the text grows, which can undo an early scroll.
      await expect(async () => {
        await row.scrollIntoViewIfNeeded();
        await expect(costcoDetail(page).getByRole("button", { name: "Remove payment from Couch" })).toBeInViewport({ timeout: 500 });
      }).toPass();
      await checkPart(page, row, `goals-paid-row-${info.project.name}-${mode.name}.png`);
    });
  });
}

test.describe("goals", () => {
  test("Couch and Summer trip's rows and panels say what the golden JSON says", async ({ page }, info) => {
    await open(page, "/budgets/?view=saving");
    const labels = await goalsList(page).getByRole("button").evaluateAll((bs) => bs.map((b) => b.getAttribute("aria-label")));
    expect(labels).toEqual([panel("Couch").accessibilityText, panel("Summer trip").accessibilityText]);
    for (const name of ["Couch", "Summer trip"]) {
      const p = panel(name);
      await goalsList(page).getByRole("button", { name: p.accessibilityText }).click();
      await expect(page).toHaveURL(new RegExp(`goal=${p.goal.id}`));
      const box = goalPanel(page, p.title);
      // The side panel moves focus to its name; a phone's sheet focuses its first control (Radix), as other sheets.
      if (info.project.name === "desktop") await expect(box.getByRole("heading", { name: p.title })).toBeFocused();
      await expect(box.getByText(`In ${p.accountText}`)).toBeVisible();
      await expect(box.getByRole("group", { name: p.accessibilityText })).toBeVisible();
      await expect(box.getByText(p.progressLine)).toBeVisible();
      await expect(box.getByRole("meter", { name: p.barLabel })).toHaveAttribute("aria-valuetext", p.barState);
      const first = golden.entries.find((e) => e.entry.goalId === p.goal.id)!;
      await expect(box.getByRole("list", { name: "History" }).getByRole("button").first()).toHaveAttribute("aria-label", first.accessibilityText);
      await box.getByRole("button", { name: "Close" }).first().click();
      await expect(page).not.toHaveURL(/goal=/);
    }
  });

  test("Add money, Undo, Pause and Mark complete (desktop)", async ({ page }, info) => {
    test.skip(info.project.name === "phone", "The same flows; the panel is a sheet there.");
    const sent = await open(page, "/budgets/?view=saving&goal=goal-couch", { ready: couchReady });
    const box = goalPanel(page, "Couch");
    await box.getByRole("button", { name: "Add money" }).first().click();
    const dialog = page.getByRole("dialog", { name: "Add money to Couch" });
    await dialog.getByRole("textbox", { name: "Amount" }).fill("50");
    await dialog.getByRole("textbox", { name: "Amount" }).press("Enter");
    await expect(page.getByRole("status").getByText("Added $50 to Couch.")).toBeVisible();
    await expect(box.getByText("$1,750", { exact: true })).toBeVisible();
    await expect(box.getByRole("list", { name: "History" }).getByRole("button").first()).toHaveAttribute("aria-label", "Added, +$50.00, Nov 28");
    await page.getByRole("status").getByRole("button", { name: "Undo" }).click();
    await expect(box.getByText("$1,700", { exact: true })).toBeVisible();

    await box.getByRole("button", { name: "Pause saving" }).click();
    await expect(box.getByRole("button", { name: "Resume saving" })).toBeVisible();
    expect(sent.some((s) => s.method === "PATCH" && s.path === "/v1/goals/goal-couch" && (s.body as { paused?: boolean }).paused === true)).toBe(true);
    await box.getByRole("button", { name: "Resume saving" }).click();

    await box.getByRole("button", { name: /^Mark complete/ }).click();
    await expect(page.getByRole("status").getByText("Couch marked complete.")).toBeVisible();
    await expect(goalsList(page).getByRole("listitem")).toHaveCount(1);
    await page.getByRole("button", { name: /^Completed goals/ }).click();
    await page.getByRole("dialog", { name: "Completed goals" }).getByRole("button", { name: /^Couch/ }).click();
    await goalPanel(page, "Couch").getByRole("button", { name: "Reopen" }).click();
    await expect(goalsList(page).getByRole("listitem")).toHaveCount(2);
  });

  test("Pay from savings from a goal still saving keeps what's left; Remove puts it back with Undo", async ({ page }) => {
    const sent = await openCostco(page);
    const detail = costcoDetail(page);
    await detail.getByRole("button", { name: /^Pay from savings/ }).click();
    await page.getByRole("dialog", { name: "Pay from savings" }).getByRole("radio", { name: /Couch/ }).click();
    await expect(page.getByRole("status").getByText("Paid from Couch. $1,487.37 still in Couch.")).toBeVisible();
    await expect(detail.getByRole("group", { name: "Paid from Couch, $212.63 from savings, left out of budgets" })).toBeVisible();
    await expect(detail.getByRole("switch", { name: "Leave out of budgets" })).toBeDisabled();
    expect(sent.some((s) => s.method === "POST" && s.path === "/v1/transactions/txn-costco/paid-from-goal")).toBe(true);

    await detail.getByRole("button", { name: "Remove payment from Couch" }).click();
    await expect(page.getByRole("status").getByText("Back in your budget.")).toBeVisible();
    await expect(detail.getByRole("button", { name: /^Pay from savings/ })).toBeVisible();
    // Undo pays from Couch again, without asking; a phone's detail sheet stays open (the toast isn't "outside" it).
    await page.getByRole("status").getByRole("button", { name: "Undo" }).click();
    await expect(page.getByRole("status").getByText("Paid from Couch. $1,487.37 still in Couch.")).toBeVisible();
    await expect(detail.getByRole("group", { name: "Paid from Couch, $212.63 from savings, left out of budgets" })).toBeVisible();
    expect(sent.filter((s) => s.method === "POST" && s.path === "/v1/transactions/txn-costco/paid-from-goal")).toHaveLength(2);
  });

  test("Take out after paying from a reached goal marks it paid", async ({ page }) => {
    const sent = await openCostco(page);
    await costcoDetail(page).getByRole("button", { name: /^Pay from savings/ }).click();
    await page.getByRole("dialog", { name: "Pay from savings" }).getByRole("radio", { name: /Summer trip/ }).click();
    await page.getByRole("dialog", { name: "$2,787.37 left in Summer trip" }).getByRole("button", { name: "Take $2,787.37 out" }).click();
    await expect(page.getByRole("status").getByText("Paid from Summer trip. Left out of budgets.")).toBeVisible();
    await expect.poll(() => sent.some((s) => s.method === "PATCH" && s.path === "/v1/goals/goal-trip" && (s.body as { status?: string }).status === "paid")).toBe(true);
  });
});
