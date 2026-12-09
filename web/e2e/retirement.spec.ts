import { expect, test, type Locator, type Page } from "@playwright/test";
import golden from "../test/golden/retirement.json" with { type: "json" };
import { CHROME_ON_MAC, expectAxeClean, expectClearOfTabBar, expectNoHorizontalOverflow, expectPageScreenshot, mockApi, MODES, signedIn } from "./support";

/**
 * Retirement and Add a person (P5a): light, dark and 150% text at 1280 and 390, axe-clean, no overflow. Matt + Kelly's
 * chart table, readout, dock and cards equal `RetirementGolden.kt`; the return slider, Kelly's years, the tax rate,
 * Delete Kelly and adding her back through the wizard run against the mock API, whose figures are the server's own
 * previews from the golden export (`test/fixtures/retirement-previews.json`).
 */

test.use({ userAgent: CHROME_ON_MAC, timezoneId: "America/Chicago" });

type Options = NonNullable<Parameters<typeof mockApi>[1]>;
const full = golden.plans.find((p) => p.name === "Matt + Kelly")!;
const mattOnly = golden.plans.find((p) => p.name === "Matt")!;
const dock = (page: Page) => page.getByRole("complementary", { name: "Monthly income in retirement" });
const chart = (page: Page) => page.getByRole("slider", { name: "Balance over time" });

async function open(page: Page, path: string, opts: { colorScheme?: "light" | "dark"; fontScale?: number; retirement?: Options["retirement"]; ready?: (page: Page) => Promise<void> } = {}) {
  const { colorScheme = "light", fontScale = 1, retirement, ready } = opts;
  await page.clock.setFixedTime(new Date("2026-11-28T21:00:00Z"));
  await page.emulateMedia({ colorScheme, reducedMotion: "reduce" });
  const sent = await mockApi(page, { retirement });
  await signedIn(page);
  await page.goto(path);
  await expect(page.locator("h1").first()).toBeVisible();
  await (ready ? ready(page) : expect(dock(page).getByText(full.income.spendDownAfterTax, { exact: true })).toBeVisible());
  if (fontScale !== 1) await page.addStyleTag({ content: `html { font-size: ${fontScale * 100}% !important; }` });
  await page.evaluate(() => document.fonts.ready);
  return sent;
}

async function check(page: Page, name: string, fullPage = true) {
  // No hover left over from the last click.
  await page.mouse.move(0, 0);
  await expectPageScreenshot(page, name, { fullPage });
  await expectAxeClean(page);
  await expectNoHorizontalOverflow(page);
}

/** A dialog or a part of the page only (captures after a scroll). */
async function checkPart(page: Page, part: Locator, name: string, options?: { maxDiffPixelRatio: number }) {
  await expect(part).toHaveScreenshot(name, options);
  await expectAxeClean(page);
  await expectNoHorizontalOverflow(page);
}

/** The page's last control: scrolled to the end, [button] is on screen and nothing (the phone's tab bar) covers it. */
async function expectReachable(button: Locator) {
  // Retried: the chart and fonts can still change the page's height for a moment.
  await expect(async () => {
    await button.page().evaluate(() => window.scrollTo(0, document.documentElement.scrollHeight));
    await expect(button).toBeInViewport({ ratio: 0.99, timeout: 500 });
    const covered = await button.evaluate((el) => {
      const r = el.getBoundingClientRect();
      const hit = document.elementFromPoint(r.left + r.width / 2, r.top + r.height / 2);
      return !(hit && el.contains(hit));
    });
    expect(covered).toBe(false);
  }).toPass();
}

const settingsOf = async (page: Page, name: string) => {
  await page.getByRole("button", { name: `${name}'s settings` }).click();
  const d = page.getByRole("dialog", { name: `${name}'s settings` });
  await expect(d.getByRole("button", { name: /^Balance today/ })).toBeVisible();
  return d;
};

const wizardReady = (p: Page) => expect(p.getByRole("heading", { level: 2, name: "Who are you adding?" })).toBeVisible();

for (const mode of MODES) {
  test.describe(`retirement ${mode.name}`, () => {
    test("Matt + Kelly matches the snapshot, is axe-clean, doesn't overflow", async ({ page }, info) => {
      await open(page, "/retirement/", mode);
      await expect(page.getByRole("heading", { level: 2, name: /Together/ })).toBeVisible();
      await check(page, `retirement-${info.project.name}-${mode.name}.png`);
      // Phone: right after the person cards now, above the together card and the footnote.
      await expectClearOfTabBar(page, page.getByRole("button", { name: "Add a person" }));
    });

    test("Hide balances: everything masked, the dock peeked, matches the snapshot", async ({ page }, info) => {
      await page.addInitScript(() => localStorage.setItem("hide_balances", "true"));
      await open(page, "/retirement/", { ...mode, ready: (p) => expect(dock(p).getByRole("button", { name: "Show amounts" })).toBeVisible() });
      await expect(chart(page)).toHaveAttribute("aria-valuetext", full.hidden.chart.readoutSpoken);
      await dock(page).getByRole("button", { name: "Show amounts" }).click();
      await expect(dock(page).getByText(full.income.spendDownAfterTax, { exact: true })).toBeVisible();
      await page.getByRole("button", { name: "Show as table" }).click();
      await check(page, `retirement-hidden-${info.project.name}-${mode.name}.png`);
    });

    test("the chart's table", async ({ page }, info) => {
      await open(page, "/retirement/", mode);
      await page.getByRole("button", { name: "Show as table" }).click();
      const table = page.getByRole("table", { name: "Balance by year" });
      await expect(table.getByRole("row")).toHaveCount(full.chart.table.rows.length + 1);
      await table.scrollIntoViewIfNeeded();
      await checkPart(page, table, `retirement-table-${info.project.name}-${mode.name}.png`);
    });

    test("Kelly's settings", async ({ page }, info) => {
      await open(page, "/retirement/", mode);
      const d = await settingsOf(page, "Kelly");
      await checkPart(page, d, `retirement-settings-${info.project.name}-${mode.name}.png`);
    });

    test("Kelly's years: a chip saves and the figures follow", async ({ page }, info) => {
      const sent = await open(page, "/retirement/", mode);
      const d = await settingsOf(page, "Kelly");
      await d.getByRole("button", { name: /^Money needs to last/ }).click();
      const years = page.getByRole("dialog", { name: "Money needs to last" });
      await years.getByRole("button", { name: "35 yrs" }).click();
      await expect(years.getByRole("button", { name: "35 yrs" })).toHaveAttribute("aria-pressed", "true");
      await expect.poll(() => sent.filter((s) => s.method === "PATCH" && s.path === "/v1/retirement/people/person-kelly").map((s) => s.body)).toEqual([{ retirementYears: 35 }]);
      await expect(years.getByText(/^until /)).toBeVisible();
      await checkPart(page, years, `retirement-years-${info.project.name}-${mode.name}.png`);
    });

    test("Matt's pay", async ({ page }, info) => {
      await open(page, "/retirement/", mode);
      const d = await settingsOf(page, "Matt");
      await d.getByRole("button", { name: /^Pay and contributions/ }).click();
      const pay = page.getByRole("dialog", { name: "Pay and contributions" });
      await expect(pay.getByRole("textbox", { name: "Salary, per year" })).toBeVisible();
      await checkPart(page, pay, `retirement-pay-${info.project.name}-${mode.name}.png`);
    });

    test("Matt's pay at 0% Puts in: the match is off and says why", async ({ page }) => {
      // Matt's fixture already puts in 0%, so "Matt's pay" above is this state's snapshot; typing 4 turns the match on.
      await open(page, "/retirement/", mode);
      const d = await settingsOf(page, "Matt");
      await d.getByRole("button", { name: /^Pay and contributions/ }).click();
      const pay = page.getByRole("dialog", { name: "Pay and contributions" });
      await pay.getByRole("textbox", { name: /^Puts in/ }).fill("0");
      await expect(pay.getByRole("textbox", { name: /^Employer adds/ })).toBeDisabled();
      await expect(pay.getByRole("textbox", { name: /^Match stops at/ })).toBeDisabled();
      await expect(pay.getByText("Match applies once you put something in", { exact: true }).first()).toBeVisible();
      await pay.getByRole("textbox", { name: /^Puts in/ }).fill("4");
      await expect(pay.getByRole("textbox", { name: /^Employer adds/ })).toBeEnabled();
      await expect(pay.getByText("Match applies once you put something in", { exact: true })).toHaveCount(0);
    });

    test("Kelly's pay as $ a month: the chip switches the field, Save sends the kind and amount", async ({ page }, info) => {
      const sent = await open(page, "/retirement/", mode);
      const d = await settingsOf(page, "Kelly");
      await d.getByRole("button", { name: /^Pay and contributions/ }).click();
      const pay = page.getByRole("dialog", { name: "Pay and contributions" });
      const putsIn = pay.getByRole("group", { name: "Puts in as" });
      await putsIn.getByRole("button", { name: "$ a month" }).click();
      await expect(putsIn.getByRole("button", { name: "$ a month" })).toHaveAttribute("aria-pressed", "true");
      await pay.getByRole("textbox", { name: "Puts in, dollars a month" }).fill("500");
      await expect(pay.getByText("$9,088 a year goes in: $6,000 contribution + $3,088 match.")).toBeVisible();
      await checkPart(page, pay, `retirement-pay-amount-${info.project.name}-${mode.name}.png`);
      await pay.getByRole("button", { name: "Save" }).click();
      await expect
        .poll(() => sent.filter((s) => s.method === "PATCH" && s.path === "/v1/retirement/people/person-kelly").map((s) => s.body))
        .toEqual([{ contributionKind: "amount", contributionMonthlyCents: 50_000 }]);
    });

    test("Kelly's employer adds $ a month: Match stops at goes away, Save sends the kind and amount", async ({ page }, info) => {
      const sent = await open(page, "/retirement/", mode);
      const d = await settingsOf(page, "Kelly");
      await d.getByRole("button", { name: /^Pay and contributions/ }).click();
      const pay = page.getByRole("dialog", { name: "Pay and contributions" });
      await pay.getByRole("group", { name: "Employer adds as" }).getByRole("button", { name: "$ a month" }).click();
      await expect(pay.getByRole("textbox", { name: /^Match stops at/ })).toHaveCount(0);
      await pay.getByRole("textbox", { name: "Employer adds, dollars a month" }).fill("200");
      await expect(pay.getByText("$6,518 a year goes in: $4,118 contribution + $2,400 match.")).toBeVisible();
      // On the phone the bottom sheet can land the Pension row on a half pixel: its text antialiases either way.
      await checkPart(page, pay, `retirement-pay-match-amount-${info.project.name}-${mode.name}.png`, { maxDiffPixelRatio: 0.015 });
      await pay.getByRole("button", { name: "Save" }).click();
      await expect
        .poll(() => sent.filter((s) => s.method === "PATCH" && s.path === "/v1/retirement/people/person-kelly").map((s) => s.body))
        .toEqual([{ matchKind: "amount", matchMonthlyCents: 20_000 }]);
    });

    test("the tax rate", async ({ page }, info) => {
      const sent = await open(page, "/retirement/", mode);
      await dock(page).getByRole("button", { name: full.income.taxLinkDescription }).click();
      const tax = page.getByRole("dialog", { name: "Tax in retirement" });
      await expect(tax.getByRole("button", { name: "28%" })).toHaveAttribute("aria-pressed", "true");
      await checkPart(page, tax, `retirement-tax-${info.project.name}-${mode.name}.png`);
      await tax.getByRole("button", { name: "25%" }).click();
      await expect(tax).toHaveCount(0);
      await expect(dock(page).getByRole("button", { name: /^25% tax/ })).toBeVisible();
      await expect.poll(() => sent.filter((s) => s.path === "/v1/retirement/settings").map((s) => s.body)).toEqual([{ taxRateBp: 2500 }]);
    });

    test("Delete Kelly", async ({ page }, info) => {
      await open(page, "/retirement/", mode);
      const d = await settingsOf(page, "Kelly");
      await d.getByRole("button", { name: "Delete person" }).click();
      const confirm = page.getByRole("alertdialog", { name: "Delete Kelly?" });
      const kelly = full.editors.find((e) => e.id === "person-kelly")!;
      await expect(confirm.getByText(`Household income drops to ${kelly.deleteMonthly} a month`)).toBeVisible();
      await checkPart(page, confirm, `retirement-delete-${info.project.name}-${mode.name}.png`);
      await confirm.getByRole("button", { name: "Delete" }).click();
      await expect(page.getByRole("dialog")).toHaveCount(0);
      await expect(dock(page).getByText(mattOnly.income.spendDownAfterTax, { exact: true })).toBeVisible();
      await expect(page.getByRole("button", { name: "Kelly's settings" })).toHaveCount(0);
    });

    test("nobody added yet", async ({ page }, info) => {
      await open(page, "/retirement/", { ...mode, retirement: "empty", ready: (p) => expect(p.getByRole("heading", { name: "See what your savings pay each month" })).toBeVisible() });
      await check(page, `retirement-empty-${info.project.name}-${mode.name}.png`);
      await expectReachable(page.getByRole("button", { name: "Add a person" }));
    });

    test("Add a person: who, dates and the review, then Save", async ({ page }, info) => {
      const sent = await open(page, "/retirement/add/", { ...mode, retirement: "matt", ready: wizardReady });
      await page.getByRole("textbox", { name: "Name" }).fill("Kelly");
      // The grid opens some years back; walk to 1981.
      const year = page.getByRole("group", { name: "Birth month and year" });
      while (Number(await year.locator("[aria-live]").first().textContent()) > 1981) await year.getByRole("button", { name: "Previous year" }).click();
      while (Number(await year.locator("[aria-live]").first().textContent()) < 1981) await year.getByRole("button", { name: "Next year" }).click();
      await year.getByRole("button", { name: /^Jul/ }).click();
      await expect(page.getByText("45 today. The day isn't needed.")).toBeVisible();
      await check(page, `retirement-add-who-${info.project.name}-${mode.name}.png`);
      await page.getByRole("button", { name: "Next", exact: true }).click();

      await page.getByRole("textbox", { name: "Salary, per year" }).fill("102,948");
      await page.getByRole("textbox", { name: /^Puts in/ }).fill("4");
      await page.getByRole("textbox", { name: /^Employer adds/ }).fill("75");
      await page.getByRole("textbox", { name: /^Match stops at/ }).fill("4");
      await page.getByRole("button", { name: "Next", exact: true }).click();

      await page.getByRole("textbox", { name: "Balance in dollars" }).fill("416,672.81");
      await page.getByRole("button", { name: "Next", exact: true }).click();

      await expect(page.getByRole("heading", { level: 2, name: "When does Kelly stop working?" })).toBeVisible();
      await expect(page.getByText("Jul 2041, at 60")).toBeVisible();
      await page.getByRole("button", { name: "Previous year" }).click();
      for (let y = 2040; y > 2037; y--) await page.getByRole("button", { name: "Previous year" }).click();
      await page.getByRole("button", { name: /^Jul/ }).click();
      await expect(page.getByText(/^Stops at 56 in Jul 2037/)).toBeVisible();
      await check(page, `retirement-add-dates-${info.project.name}-${mode.name}.png`);
      await expectReachable(page.getByRole("button", { name: "Next", exact: true }));
      await expectClearOfTabBar(page, page.getByRole("button", { name: "Next", exact: true }));
      await page.getByRole("button", { name: "Next", exact: true }).click();
      await expect(page.getByRole("heading", { level: 2, name: "How long should the money last?" })).toBeVisible();
      await page.getByRole("button", { name: "40 yrs" }).click();
      await expect(page.getByText("until Jul 2081, at 100")).toBeVisible();
      await page.getByRole("button", { name: "Next", exact: true }).click();

      await expect(page.getByRole("heading", { level: 2, name: "Check the answers" })).toBeVisible();
      await expect(page.getByText(/^At 7% \/ 5%: /)).toBeVisible();
      await check(page, `retirement-add-review-${info.project.name}-${mode.name}.png`);
      await expectReachable(page.getByRole("button", { name: "Save" }));
      await expectClearOfTabBar(page, page.getByRole("button", { name: "Save" }));
      await page.getByRole("button", { name: "Save" }).click();
      await expect(page).toHaveURL(/\/retirement\/$/);
      await expect(dock(page).getByText(full.income.spendDownAfterTax, { exact: true })).toBeVisible();
      expect(sent.filter((s) => s.method === "POST" && s.path === "/v1/retirement/people")).toHaveLength(1);
    });
  });
}

test.describe("retirement behavior", () => {
  test("the chart table, readout, dock and cards are the golden's", async ({ page }) => {
    await open(page, "/retirement/");
    await expect(chart(page)).toHaveAttribute("aria-valuetext", full.chart.readout);
    await page.getByRole("button", { name: "Show as table" }).click();
    const rows = page.getByRole("table", { name: "Balance by year" }).getByRole("row");
    await expect(rows).toHaveCount(full.chart.table.rows.length + 1);
    const cells = await rows.evaluateAll((trs) => trs.map((tr) => [...tr.querySelectorAll("th, td")].map((c) => c.textContent?.trim() ?? "")));
    expect(cells).toEqual([full.chart.table.header, ...full.chart.table.rows]);
    for (const t of [full.income.spendDownAfterTax, full.income.spendDownBeforeTax, full.income.keepPrincipalAfterTax, full.income.keepPrincipalBeforeTax]) await expect(dock(page).getByText(t, { exact: true })).toBeVisible();
    for (const c of full.cards) {
      await expect(page.getByRole("button", { name: c.balanceDescription })).toBeVisible();
      await expect(page.getByText(c.phaseCaption)).toBeVisible();
      await expect(page.getByText(c.atWithdrawal, { exact: true })).toBeVisible();
    }
    await expect(page.getByText(full.together!.sumAtStarts, { exact: true })).toBeVisible();
  });

  test("a return slider: the preview while it moves, saved when let go", async ({ page }) => {
    const sent = await open(page, "/retirement/");
    const slider = dock(page).getByRole("slider", { name: "Before retirement" });
    await slider.focus();
    await page.keyboard.press("ArrowRight");
    await expect(slider).toHaveAttribute("aria-valuetext", "7.5% a year");
    await expect.poll(() => sent.filter((s) => s.path === "/v1/retirement/settings").map((s) => s.body)).toEqual([{ roiBeforeBp: 750 }]);
    expect(sent.filter((s) => s.path === "/v1/retirement/preview").map((s) => s.body)).toContainEqual({ settings: { roiBeforeBp: 750 }, people: [] });
    await expect(dock(page).getByText(full.income.spendDownAfterTax, { exact: true })).toHaveCount(0);
    await expect(page.getByRole("button", { name: "Reset returns to 7% / 5%" })).toBeVisible();
  });

  test("a failed save goes back, with the save's error", async ({ page }) => {
    await page.clock.setFixedTime(new Date("2026-11-28T21:00:00Z"));
    await mockApi(page, { override: (m, path) => (m === "PATCH" && path === "/v1/retirement/settings" ? { status: 500, body: { code: "internal", message: "Boom", field: null } } : undefined) });
    await signedIn(page);
    await page.goto("/retirement/");
    const slider = dock(page).getByRole("slider", { name: "Before retirement" });
    await slider.focus();
    await page.keyboard.press("ArrowRight");
    await expect(page.getByRole("status").getByText("Something went wrong. Try again.")).toBeVisible();
    await expect(slider).toHaveAttribute("aria-valuetext", "7% a year");
  });

  test("at 2 people the wizard says so", async ({ page }) => {
    await open(page, "/retirement/add/", { ready: (p) => expect(p.getByText("Retirement already covers 2 people. Delete one to add someone else.")).toBeVisible() });
    await expect(page.getByRole("button", { name: "Back to Retirement" })).toBeVisible();
  });

  test("Add a person is disabled with its reason at 2 people", async ({ page }) => {
    await open(page, "/retirement/");
    const add = page.getByRole("button", { name: "Add a person" });
    await expect(add).toHaveAttribute("aria-disabled", "true");
    await expect(add).toHaveAccessibleDescription("A plan covers up to 2 people");
  });
});
