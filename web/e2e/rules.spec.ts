import { expect, test, type Page } from "@playwright/test";
import { CHROME_ON_MAC, expectAxeClean, expectClearOfTabBar, expectNoHorizontalOverflow, expectPageScreenshot, mockApi, MODES, signedIn } from "./support";

/**
 * Rules (P4a): light, dark and 150% text at 1280 and 390, axe-clean, no overflow, for the list, Reorder, New rule with
 * Save's errors, Edit rule, loading, error and no rules. Reorder by keyboard (focus follows the row) and by dragging;
 * the switch; delete; duplicate_rule; and the P4 done criterion: a row filed by Run all rules leaves Review.
 */

test.use({ userAgent: CHROME_ON_MAC, timezoneId: "America/Chicago" });

type Options = NonNullable<Parameters<typeof mockApi>[1]>;

async function open(
  page: Page,
  opts: { colorScheme?: "light" | "dark"; fontScale?: number; override?: Options["override"]; delayMs?: Options["delayMs"]; ready?: (page: Page) => Promise<void> } = {},
) {
  const { colorScheme = "light", fontScale = 1, override, delayMs, ready } = opts;
  await page.clock.setFixedTime(new Date("2026-11-28T21:00:00Z"));
  await page.emulateMedia({ colorScheme, reducedMotion: "reduce" });
  const sent = await mockApi(page, { override, delayMs });
  await signedIn(page);
  await page.goto("/rules/");
  await expect(page.getByRole("heading", { level: 1, name: "Rules" })).toBeVisible();
  await (ready ? ready(page) : expect(list(page).getByRole("listitem")).toHaveCount(3));
  if (fontScale !== 1) await page.addStyleTag({ content: `html { font-size: ${fontScale * 100}% !important; }` });
  await page.evaluate(() => document.fonts.ready);
  return sent;
}

/** Pages: full height (the tab bar is kept off content by the main area's padding). Dialogs: the viewport. */
async function check(page: Page, name: string, fullPage = true) {
  await expectPageScreenshot(page, name, { fullPage });
  await expectAxeClean(page);
  await expectNoHorizontalOverflow(page);
}

const list = (page: Page) => page.getByRole("list", { name: "Rules, in the order they run" });
/** The order, read off the Move up buttons (Reorder on). */
const order = (page: Page) =>
  list(page)
    .getByRole("button", { name: /^Move .* up$/ })
    .evaluateAll((bs) => bs.map((b) => b.getAttribute("aria-label")!.replace(/^Move (.*) up$/, "$1")));
const HOLIDAY = "Merchant contains “Holiday”";
const SCHOOLS = "Merchant is “Wayzata Public Schools”";
const COSTCO = "Merchant contains “Costco”";

for (const mode of MODES) {
  test.describe(`rules ${mode.name}`, () => {
    test("the list matches the snapshot, is axe-clean, doesn't overflow", async ({ page }, info) => {
      await open(page, mode);
      await check(page, `rules-${info.project.name}-${mode.name}.png`);
      // A long page on a phone (at 150%): its last control, focused, ends above the tab bar.
      await expectClearOfTabBar(page, page.getByRole("button", { name: "Edit rule 3" }));
    });

    test("Reorder", async ({ page }, info) => {
      await open(page, mode);
      await page.getByRole("button", { name: "Reorder" }).click();
      await expect(page.getByRole("button", { name: `Move ${HOLIDAY} up` })).toBeDisabled();
      await check(page, `rules-reorder-${info.project.name}-${mode.name}.png`);
    });

    test("New rule: Save says what's missing", async ({ page }, info) => {
      await open(page, mode);
      await page.getByRole("button", { name: "Add rule" }).click();
      const dialog = page.getByRole("dialog", { name: "New rule" });
      await dialog.getByRole("button", { name: "Amount" }).click();
      await dialog.getByRole("textbox", { name: "Value" }).fill("abc");
      await dialog.getByRole("button", { name: "Save rule" }).click();
      await expect(dialog.getByText("Enter an amount like 50 or 49.99.")).toBeVisible();
      await expect(dialog.getByText("Choose a category or at least one label.")).toBeVisible();
      await dialog.getByRole("textbox", { name: "Value" }).blur();
      await check(page, `rules-new-${info.project.name}-${mode.name}.png`, false);
    });

    test("Edit rule", async ({ page }, info) => {
      await open(page, mode);
      await page.getByRole("button", { name: "Edit rule 2" }).click();
      const dialog = page.getByRole("dialog", { name: "Edit rule" });
      await expect(dialog.getByRole("textbox", { name: "Value" })).toHaveValue("Wayzata Public Schools");
      await dialog.getByRole("textbox", { name: "Value" }).blur();
      await check(page, `rules-edit-${info.project.name}-${mode.name}.png`, false);
      // A field focused where the body's bottom fade is scrolls clear of it (and of the footer).
      const value = dialog.getByRole("textbox", { name: "Value" });
      await value.focus();
      await expect(async () => {
        const field = (await value.boundingBox())!;
        const footer = (await dialog.getByRole("button", { name: "Save rule" }).boundingBox())!;
        const fade = await page.evaluate(() => parseFloat(getComputedStyle(document.documentElement).fontSize));
        expect(field.y + field.height).toBeLessThanOrEqual(footer.y - fade);
      }).toPass();
    });

    test("loading", async ({ page }, info) => {
      await open(page, {
        ...mode,
        override: (method, p) => (method === "GET" && p === "/v1/rules" ? "hang" : undefined),
        ready: (p) => expect(p.getByRole("status", { name: "Loading rules" })).toBeVisible(),
      });
      await check(page, `rules-loading-${info.project.name}-${mode.name}.png`);
    });

    test("an error", async ({ page }, info) => {
      await open(page, {
        ...mode,
        override: (method, p) => (method === "GET" && p === "/v1/rules" ? { status: 500, body: { code: "internal", message: "Boom", field: null } } : undefined),
        ready: (p) => expect(p.getByRole("button", { name: "Try again" })).toBeVisible(),
      });
      await check(page, `rules-error-${info.project.name}-${mode.name}.png`);
    });

    test("no rules yet", async ({ page }, info) => {
      await open(page, {
        ...mode,
        override: (method, p) => (method === "GET" && p === "/v1/rules" ? { status: 200, body: [] } : undefined),
        ready: (p) => expect(p.getByRole("heading", { name: "No rules yet" })).toBeVisible(),
      });
      await check(page, `rules-empty-${info.project.name}-${mode.name}.png`);
    });
  });
}

test.describe("rules", () => {
  test("keyboard reorder: Move down twice, focus follows the row, the order sticks", async ({ page }) => {
    const sent = await open(page);
    await page.getByRole("button", { name: "Reorder" }).click();
    await page.getByRole("button", { name: `Move ${HOLIDAY} down` }).focus();
    await page.keyboard.press("Enter");
    await expect(page.getByRole("button", { name: `Move ${HOLIDAY} down` })).toBeFocused();
    await expect(page.getByRole("status").filter({ hasText: "Rule moved to position 2 of 3." })).toHaveCount(1);
    await page.keyboard.press("Enter");
    // At the end, focus moves to the other arrow.
    await expect(page.getByRole("button", { name: `Move ${HOLIDAY} up` })).toBeFocused();
    await expect.poll(() => order(page)).toEqual([SCHOOLS, COSTCO, HOLIDAY]);
    await expect.poll(() => sent.filter((s) => s.path === "/v1/rules/reorder").at(-1)?.body).toEqual({ ids: ["rule-schools", "rule-costco", "rule-holiday"] });
    await page.getByRole("button", { name: "Done" }).click();
    await page.reload();
    await expect(list(page).getByRole("listitem").first()).toContainText(SCHOOLS);
  });

  test("drag reorder: Costco dragged to the top", async ({ page }) => {
    const sent = await open(page);
    await page.getByRole("button", { name: "Reorder" }).click();
    const from = await list(page).getByText(COSTCO, { exact: true }).boundingBox();
    const to = await list(page).getByText(HOLIDAY, { exact: true }).boundingBox();
    await page.mouse.move(from!.x + 10, from!.y + from!.height / 2);
    await page.mouse.down();
    await page.mouse.move(to!.x + 10, to!.y - 4, { steps: 8 });
    await page.mouse.up();
    await expect.poll(() => order(page)).toEqual([COSTCO, HOLIDAY, SCHOOLS]);
    await expect.poll(() => sent.find((s) => s.path === "/v1/rules/reorder")?.body).toEqual({ ids: ["rule-costco", "rule-holiday", "rule-schools"] });
  });

  test("the switch turns a rule off at once; a failed save turns it back on and says why", async ({ page }) => {
    let fail = false;
    const sent = await open(page, {
      override: (method, p) => (fail && method === "PUT" && p.startsWith("/v1/rules/") ? { status: 500, body: { code: "internal", message: "Boom", field: null } } : undefined),
      delayMs: (method) => (method === "PUT" ? 300 : 0),
    });
    const sw = page.getByRole("switch", { name: `Rule 3: ${COSTCO} to Groceries` });
    await sw.click();
    await expect(sw).not.toBeChecked();
    await expect(page.getByRole("status").filter({ hasText: "Rule turned off." })).toBeVisible();
    expect(sent.find((s) => s.method === "PUT")!.body).toMatchObject({ enabled: false, applyToPast: false });
    fail = true;
    await sw.click();
    await expect(page.getByRole("status").filter({ hasText: "Something went wrong. Try again." })).toBeVisible();
    await expect(sw).not.toBeChecked();
  });

  test("a rule with the same condition is refused under the value", async ({ page }) => {
    await open(page);
    await page.getByRole("button", { name: "Add rule" }).click();
    const dialog = page.getByRole("dialog", { name: "New rule" });
    await dialog.getByRole("textbox", { name: "Value" }).fill("costco");
    await dialog.getByRole("button", { name: "Reimbursable" }).click();
    await dialog.getByRole("textbox", { name: "Value" }).press("Enter");
    await expect(dialog.getByText("You already have a rule for this. Edit that one instead.")).toBeVisible();
    await expectAxeClean(page);
  });

  test("Delete asks first; the rule goes", async ({ page }) => {
    await open(page);
    await page.getByRole("button", { name: "Edit rule 1" }).click();
    await page.getByRole("dialog", { name: "Edit rule" }).getByRole("button", { name: "Delete rule" }).click();
    const confirm = page.getByRole("alertdialog", { name: "Delete this rule?" });
    await expect(confirm).toContainText("Holiday will stop being filed automatically.");
    await confirm.getByRole("button", { name: "Delete rule" }).click();
    await expect(page.getByRole("status").filter({ hasText: "Rule deleted." })).toBeVisible();
    await expect(list(page).getByRole("listitem")).toHaveCount(2);
  });

  test("a row filed by Run all rules leaves Review", async ({ page }, info) => {
    test.skip(info.project.name !== "desktop", "Review is in the side nav at desktop width");
    await open(page);
    // A new rule for Amazon (in Review, uncategorized), not applied to the past yet.
    await page.getByRole("button", { name: "Add rule" }).click();
    const dialog = page.getByRole("dialog", { name: "New rule" });
    await dialog.getByRole("textbox", { name: "Value" }).fill("Amazon");
    await dialog.getByRole("button", { name: /^Categorize as/ }).click();
    await page.getByRole("radio", { name: "Shopping" }).click();
    await dialog.getByRole("switch", { name: /^Apply to past transactions/ }).click();
    await dialog.getByRole("button", { name: "Save rule" }).click();
    await expect(page.getByRole("status").filter({ hasText: "Rule saved." })).toBeVisible();
    await expect(list(page).getByRole("listitem")).toHaveCount(4);

    await page.getByRole("link", { name: /^Review/ }).click();
    const queue = page.getByRole("list", { name: "Needs review" });
    await expect(queue.getByText("Amazon", { exact: true })).toBeVisible();
    await expect(page.getByText("6 to review · newest first")).toBeVisible();

    await page.getByRole("link", { name: "Rules" }).click();
    await page.getByRole("button", { name: "Run all rules" }).click();
    await expect(page.getByRole("status").filter({ hasText: "Rules ran. 1 transaction updated." })).toBeVisible();

    await page.getByRole("link", { name: /^Review/ }).click();
    await expect(page.getByText("5 to review · newest first")).toBeVisible();
    await expect(queue.getByText("Amazon", { exact: true })).toHaveCount(0);
  });
});
