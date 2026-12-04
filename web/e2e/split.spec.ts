import { expect, test, type Locator, type Page } from "@playwright/test";
import { CHROME_ON_MAC, expectAxeClean, expectNoHorizontalOverflow, mockApi, MODES, pinTabBarToPageEnd, signedIn } from "./support";

/**
 * The split editor (P3b): its own page on a phone (`/transaction/split/?id=`), a dialog from 640px. Light, dark and
 * 150% text at 1280 and 390, axe-clean, no overflow, for a new split, a saved one, lines over the total, the server's
 * split_mismatch, loading, a failed load and no transaction; plus the dialog (desktop). Saving goes back to the detail.
 */

test.use({ userAgent: CHROME_ON_MAC, timezoneId: "America/Chicago" });

type Options = NonNullable<Parameters<typeof mockApi>[1]>;

async function open(
  page: Page,
  path: string,
  opts: { colorScheme?: "light" | "dark"; fontScale?: number; override?: Options["override"]; ready?: (page: Page) => Promise<void> } = {},
) {
  const { colorScheme = "light", fontScale = 1, override, ready } = opts;
  await page.clock.setFixedTime(new Date("2026-11-28T21:00:00Z"));
  await page.emulateMedia({ colorScheme, reducedMotion: "reduce" });
  const sent = await mockApi(page, { override });
  await signedIn(page);
  await page.goto(path);
  await (ready ? ready(page) : expect(page.getByRole("status", { name: "Split balance" })).toBeVisible());
  if (fontScale !== 1) await page.addStyleTag({ content: `html { font-size: ${fontScale * 100}% !important; }` });
  await page.evaluate(() => document.fonts.ready);
  return sent;
}

async function check(page: Page, name: string, fullPage = true) {
  // No caret or focus ring position in the picture.
  await page.evaluate(() => (document.activeElement as HTMLElement | null)?.blur());
  if (fullPage) await pinTabBarToPageEnd(page);
  await expect(page).toHaveScreenshot(name, { fullPage });
  await expectAxeClean(page);
  await expectNoHorizontalOverflow(page);
}

const amount = (scope: Page | Locator, n: number) => scope.getByRole("textbox", { name: `Amount for line ${n}` });
const balance = (scope: Page | Locator) => scope.getByRole("status", { name: "Split balance" });
async function pickLine(page: Page, scope: Page | Locator, n: number, category: string) {
  const opener = scope.getByRole("button", { name: new RegExp(`^Category ${n} `) });
  await opener.click();
  const picker = page.getByRole("dialog", { name: `Category for line ${n}` });
  await picker.getByRole("radio", { name: category }).click();
  // The sheet hands focus back to its opener as it finishes closing; wait for that so a later step's focus sticks.
  await expect(picker).toBeHidden();
  await expect(opener).toBeFocused();
}
const MISMATCH = "Split lines add up to $86.42 but the transaction is $90.00";
const failing = (status: number, body: unknown): Options["override"] => (method, p) => (method === "GET" && p === "/v1/transactions/txn-cub" ? { status, body } : undefined);

for (const mode of MODES) {
  test.describe(`split ${mode.name}`, () => {
    test("a new split: the current category holds the whole amount, the next line takes the rest", async ({ page }, info) => {
      await open(page, "/transaction/split/?id=txn-cub", mode);
      await expect(amount(page, 1)).toHaveValue("86.42");
      await expect(balance(page)).toContainText("Choose a category for line 2");
      await check(page, `split-new-${info.project.name}-${mode.name}.png`);
    });

    test("a saved split with Remove split", async ({ page }, info) => {
      await open(page, "/transaction/split/?id=txn-target", mode);
      await expect(balance(page)).toContainText("Fully allocated");
      await expect(page.getByRole("button", { name: "Remove split" })).toBeVisible();
      await check(page, `split-saved-${info.project.name}-${mode.name}.png`);
    });

    test("lines over the total", async ({ page }, info) => {
      await open(page, "/transaction/split/?id=txn-cub", mode);
      await pickLine(page, page, 2, "Household");
      await amount(page, 2).fill("1");
      await expect(balance(page)).toContainText("$1.00 over · lines add up to $87.42");
      // Focus can land back on the category select after the pick, or not; its ring made this capture flaky.
      await page.evaluate(() => (document.activeElement as HTMLElement | null)?.blur());
      // The full page's height varied by ~35px on phone under load; the viewport holds everything this state shows.
      await check(page, `split-over-${info.project.name}-${mode.name}.png`, false);
    });

    test("the server's split_mismatch, said by the balance", async ({ page }, info) => {
      await open(page, "/transaction/split/?id=txn-cub", {
        ...mode,
        override: (method) => (method === "PUT" ? { status: 400, body: { code: "split_mismatch", message: MISMATCH, field: null } } : undefined),
      });
      await pickLine(page, page, 2, "Household");
      await page.getByRole("button", { name: "Save split" }).click();
      await expect(balance(page)).toContainText(MISMATCH);
      await expect(page.getByRole("status").filter({ hasText: MISMATCH })).toHaveCount(1);
      await check(page, `split-mismatch-${info.project.name}-${mode.name}.png`);
    });

    test("loading", async ({ page }, info) => {
      await open(page, "/transaction/split/?id=txn-cub", {
        ...mode,
        override: (method, p) => (method === "GET" && p === "/v1/transactions/txn-cub" ? "hang" : undefined),
        ready: (p) => expect(p.getByRole("status", { name: "Loading transaction" })).toBeVisible(),
      });
      await check(page, `split-loading-${info.project.name}-${mode.name}.png`);
    });

    test("a failed load", async ({ page }, info) => {
      await open(page, "/transaction/split/?id=txn-cub", {
        ...mode,
        override: failing(500, { code: "internal", message: "Boom", field: null }),
        ready: (p) => expect(p.getByRole("button", { name: "Try again" })).toBeVisible(),
      });
      await check(page, `split-error-${info.project.name}-${mode.name}.png`);
    });

    test("no transaction to split", async ({ page }, info) => {
      await open(page, "/transaction/split/", { ...mode, ready: (p) => expect(p.getByRole("heading", { name: "Nothing to split" })).toBeVisible() });
      await check(page, `split-none-${info.project.name}-${mode.name}.png`);
    });

    test("the dialog (desktop)", async ({ page }, info) => {
      test.skip(info.project.name === "phone", "Below 640px the editor is its own page.");
      await open(page, "/transactions/?tx=txn-cub", { ...mode, ready: (p) => expect(p.getByRole("button", { name: /^Split transaction/ })).toBeVisible() });
      await page.getByRole("button", { name: /^Split transaction/ }).click();
      const dialog = page.getByRole("dialog", { name: "Split" });
      await expect(balance(dialog)).toContainText("Choose a category for line 2");
      // The list behind the dialog settles at slightly different scroll positions run to run; frame the dialog only.
      await expect(dialog).toHaveScreenshot(`split-dialog-${info.project.name}-${mode.name}.png`);
      await expectAxeClean(page);
    });
  });
}

test.describe("split", () => {
  test("phone: Split transaction opens the page; Save goes back to the detail, which shows the lines", async ({ page }, info) => {
    test.skip(info.project.name !== "phone", "From 640px it's a dialog.");
    const sent = await open(page, "/transactions/?tx=txn-cub", { ready: (p) => expect(p.getByRole("button", { name: /^Split transaction/ })).toBeVisible() });
    await page.getByRole("button", { name: "Split transaction Divide $86.42 across categories" }).click();
    await expect(page).toHaveURL(/\/transaction\/split\/\?id=txn-cub$/);
    await expect(amount(page, 1)).toBeFocused();
    await page.keyboard.type("50");
    await expect(amount(page, 2)).toHaveValue("36.42");
    await pickLine(page, page, 2, "Household");
    await expect(balance(page)).toContainText("Fully allocated");
    await amount(page, 2).press("Enter");
    await expect(page.getByRole("status").filter({ hasText: "Split saved: Groceries $50.00 / Household $36.42." })).toBeVisible();
    await expect(page).toHaveURL(/\/transactions\/\?tx=txn-cub$/);
    expect(sent.find((s) => s.method === "PUT")).toMatchObject({
      path: "/v1/transactions/txn-cub/splits",
      body: { splits: [{ categoryId: "cat-groceries", amountCents: 5000 }, { categoryId: "cat-household", amountCents: 3642 }] },
    });
    await expect(page.getByRole("dialog", { name: "Cub Foods" }).getByRole("button", { name: /^Edit split/ })).toBeVisible();
  });

  test("desktop: the dialog saves, closes and the detail shows the lines", async ({ page }, info) => {
    test.skip(info.project.name === "phone", "Below 640px it's a page.");
    await open(page, "/transactions/?tx=txn-cub", { ready: (p) => expect(p.getByRole("button", { name: /^Split transaction/ })).toBeVisible() });
    const opener = page.getByRole("button", { name: /^Split transaction/ });
    await opener.click();
    const dialog = page.getByRole("dialog", { name: "Split" });
    await amount(dialog, 1).fill("60");
    await pickLine(page, dialog, 2, "Household");
    await dialog.getByRole("button", { name: "Save split" }).click();
    await expect(dialog).toHaveCount(0);
    const details = page.getByRole("complementary", { name: "Transaction details" });
    await expect(details.getByText("Household")).toBeVisible();
    await expect(details.getByRole("button", { name: /^Edit split/ })).toBeVisible();
  });

  test("loaded directly: Remove split goes to the transaction, and Undo puts the lines back", async ({ page }) => {
    const sent = await open(page, "/transaction/split/?id=txn-target");
    await page.getByRole("button", { name: "Remove split" }).click();
    await expect(page.getByRole("status").filter({ hasText: "Split removed." })).toBeVisible();
    await expect(page).toHaveURL(/\/transactions\/\?tx=txn-target$/);
    expect(sent.find((s) => s.method === "PUT")?.body).toEqual({ splits: [] });
    await page.getByRole("button", { name: "Undo" }).click();
    await expect.poll(() => sent.filter((s) => s.method === "PUT" || s.path === "/v1/transactions/restore").length).toBeGreaterThan(1);
  });
});
