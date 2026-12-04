import { expect, test, type Page } from "@playwright/test";
import { CHROME_ON_MAC, expectAxeClean, expectNoHorizontalOverflow, mockApi, MODES, pinTabBarToPageEnd, signedIn } from "./support";

/**
 * Manage categories (P3b): light, dark and 150% text at 1280 and 390, axe-clean, no overflow, for the list, Reorder,
 * New category (with a name that's taken), Edit category, loading, error and no categories. Reorder works by keyboard
 * (Move up / Move down, focus follows the row) and by dragging; Enter creates; duplicate_name and Archive / Undo.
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
  await page.goto("/categories/");
  await expect(page.getByRole("heading", { level: 1, name: "Categories" })).toBeVisible();
  await (ready ? ready(page) : expect(page.getByRole("button", { name: "Restore Pets" })).toBeVisible());
  if (fontScale !== 1) await page.addStyleTag({ content: `html { font-size: ${fontScale * 100}% !important; }` });
  await page.evaluate(() => document.fonts.ready);
  return sent;
}

/** Pages: full height (the tab bar is kept off content by the main area's padding). Dialogs: the viewport. */
async function check(page: Page, name: string, fullPage = true) {
  if (fullPage) await pinTabBarToPageEnd(page);
  await expect(page).toHaveScreenshot(name, { fullPage });
  await expectAxeClean(page);
  await expectNoHorizontalOverflow(page);
}

const active = (page: Page) => page.getByRole("list", { name: "Active" });
/** The active order, read off the Move up buttons (Reorder on). */
const names = (page: Page) =>
  active(page)
    .getByRole("button", { name: /^Move .* up$/ })
    .evaluateAll((bs) => bs.map((b) => b.getAttribute("aria-label")!.replace(/^Move (.*) up$/, "$1")));
const ORDER = ["Groceries", "Dining out", "Gas & transit", "Household", "Kids & school", "Entertainment", "Shopping"];

for (const mode of MODES) {
  test.describe(`categories ${mode.name}`, () => {
    test("the list matches the snapshot, is axe-clean, doesn't overflow", async ({ page }, info) => {
      await open(page, mode);
      await expect(active(page).getByRole("listitem")).toHaveCount(ORDER.length);
      await check(page, `categories-${info.project.name}-${mode.name}.png`);
    });

    test("Reorder", async ({ page }, info) => {
      await open(page, mode);
      await page.getByRole("button", { name: "Reorder" }).click();
      await expect(page.getByRole("button", { name: "Move Groceries up" })).toBeDisabled();
      await check(page, `categories-reorder-${info.project.name}-${mode.name}.png`);
    });

    test("New category with a name that's taken", async ({ page }, info) => {
      await open(page, mode);
      await page.getByRole("button", { name: "New category" }).click();
      const dialog = page.getByRole("dialog", { name: "New category" });
      await dialog.getByRole("textbox", { name: "Name" }).fill("groceries");
      await dialog.getByRole("button", { name: "Create category" }).click();
      await expect(dialog.getByText("You already have a category called Groceries.")).toBeVisible();
      await expect(dialog.getByRole("button", { name: "Use Groceries" })).toBeVisible();
      await check(page, `categories-new-${info.project.name}-${mode.name}.png`, false);
    });

    test("Edit category", async ({ page }, info) => {
      await open(page, mode);
      await active(page).getByRole("button", { name: /^Dining out/ }).click();
      const dialog = page.getByRole("dialog", { name: "Edit category" });
      await expect(dialog.getByRole("textbox", { name: "Name" })).toHaveValue("Dining out");
      await dialog.getByRole("textbox", { name: "Name" }).blur();
      await check(page, `categories-edit-${info.project.name}-${mode.name}.png`, false);
    });

    test("loading", async ({ page }, info) => {
      await open(page, {
        ...mode,
        override: (method, p) => (method === "GET" && p === "/v1/categories" ? "hang" : undefined),
        ready: (p) => expect(p.getByRole("status", { name: "Loading categories" })).toBeVisible(),
      });
      await check(page, `categories-loading-${info.project.name}-${mode.name}.png`);
    });

    test("an error", async ({ page }, info) => {
      await open(page, {
        ...mode,
        override: (method, p) => (method === "GET" && p === "/v1/categories" ? { status: 500, body: { code: "internal", message: "Boom", field: null } } : undefined),
        ready: (p) => expect(p.getByRole("button", { name: "Try again" })).toBeVisible(),
      });
      await check(page, `categories-error-${info.project.name}-${mode.name}.png`);
    });

    test("no categories yet", async ({ page }, info) => {
      await open(page, {
        ...mode,
        override: (method, p) => (method === "GET" && p === "/v1/categories" ? { status: 200, body: [] } : undefined),
        ready: (p) => expect(p.getByRole("heading", { name: "No categories yet" })).toBeVisible(),
      });
      await check(page, `categories-empty-${info.project.name}-${mode.name}.png`);
    });
  });
}

test.describe("categories", () => {
  test("keyboard reorder: Move down twice, focus follows the row, the server gets every id (archived last)", async ({ page }) => {
    const sent = await open(page);
    await page.getByRole("button", { name: "Reorder" }).click();
    await page.getByRole("button", { name: "Move Groceries down" }).focus();
    await page.keyboard.press("Enter");
    await expect(page.getByRole("button", { name: "Move Groceries down" })).toBeFocused();
    await page.keyboard.press("Enter");
    await expect(page.getByRole("button", { name: "Move Groceries down" })).toBeFocused();
    await expect(page.getByRole("status").filter({ hasText: "Groceries moved to position 3 of 7." })).toHaveCount(1);
    await expect.poll(() => names(page)).toEqual(["Dining out", "Gas & transit", "Groceries", ...ORDER.slice(3)]);
    await expect.poll(() => sent.filter((s) => s.path === "/v1/categories/reorder").length).toBe(2);
    expect(sent.filter((s) => s.path === "/v1/categories/reorder").at(-1)!.body).toEqual({
      ids: ["cat-dining", "cat-gas", "cat-groceries", "cat-household", "cat-kids", "cat-entertainment", "cat-shopping", "cat-pets"],
    });
    // At the end, focus moves to the other arrow.
    for (let i = 0; i < 4; i++) {
      await page.getByRole("button", { name: "Move Groceries down" }).focus();
      await page.keyboard.press("Enter");
    }
    await expect(page.getByRole("button", { name: "Move Groceries up" })).toBeFocused();
    await page.getByRole("button", { name: "Finish reordering" }).click();
    await page.reload();
    await page.getByRole("button", { name: "Reorder" }).click();
    await expect.poll(() => names(page)).toEqual([...ORDER.filter((n) => n !== "Groceries"), "Groceries"]);
  });

  test("drag reorder: Shopping dragged to the top", async ({ page }) => {
    const sent = await open(page);
    await page.getByRole("button", { name: "Reorder" }).click();
    const from = await active(page).getByText("Shopping", { exact: true }).boundingBox();
    const to = await active(page).getByText("Groceries", { exact: true }).boundingBox();
    await page.mouse.move(from!.x + 10, from!.y + from!.height / 2);
    await page.mouse.down();
    await page.mouse.move(to!.x + 10, to!.y - 4, { steps: 8 });
    await page.mouse.up();
    await expect.poll(() => names(page)).toEqual(["Shopping", ...ORDER.slice(0, -1)]);
    await expect.poll(() => sent.find((s) => s.path === "/v1/categories/reorder")?.body).toEqual({
      ids: ["cat-shopping", "cat-groceries", "cat-dining", "cat-gas", "cat-household", "cat-kids", "cat-entertainment", "cat-pets"],
    });
  });

  test("New category: Enter creates it with a budget and rollover", async ({ page }) => {
    const sent = await open(page);
    await page.getByRole("button", { name: "New category" }).click();
    const dialog = page.getByRole("dialog", { name: "New category" });
    await dialog.getByRole("textbox", { name: "Name" }).fill("Gifts");
    await dialog.getByRole("radio", { name: /^Monthly budget/ }).click();
    await dialog.getByRole("textbox", { name: "Monthly budget amount" }).fill("75");
    await dialog.getByRole("switch", { name: /^Roll over/ }).click();
    await dialog.getByRole("textbox", { name: "Monthly budget amount" }).press("Enter");
    await expect(page.getByRole("status").filter({ hasText: "Created Gifts." })).toBeVisible();
    await expect(dialog).toHaveCount(0);
    expect(sent.find((s) => s.method === "POST" && s.path === "/v1/categories")!.body).toEqual({ name: "Gifts", monthlyBudgetCents: 7500, rollover: true });
    await expect(active(page).getByRole("button", { name: /^Gifts/ })).toContainText("$75 a month · Rolls over");
  });

  test("the server's duplicate_name is said on the name field; nothing is added", async ({ page }) => {
    await open(page, {
      override: (method, p) =>
        method === "POST" && p === "/v1/categories" ? { status: 409, body: { code: "duplicate_name", message: "You already have a category called Gifts.", field: "name" } } : undefined,
    });
    await page.getByRole("button", { name: "New category" }).click();
    const dialog = page.getByRole("dialog", { name: "New category" });
    await dialog.getByRole("textbox", { name: "Name" }).fill("Gifts");
    await dialog.getByRole("button", { name: "Create category" }).click();
    await expect(dialog.getByText("You already have a category called Gifts.")).toBeVisible();
    await expect(dialog.getByRole("textbox", { name: "Name" })).toHaveAttribute("aria-invalid", "true");
    await page.keyboard.press("Escape");
    await expect(active(page).getByRole("listitem")).toHaveCount(ORDER.length);
  });

  test("Edit: rename and clear the budget in one PATCH", async ({ page }) => {
    const sent = await open(page);
    await active(page).getByRole("button", { name: /^Dining out/ }).click();
    const dialog = page.getByRole("dialog", { name: "Edit category" });
    await dialog.getByRole("textbox", { name: "Name" }).fill("Restaurants");
    await dialog.getByRole("radio", { name: /^No budget/ }).click();
    await dialog.getByRole("button", { name: "Save changes" }).click();
    await expect(page.getByRole("status").filter({ hasText: "Saved Restaurants." })).toBeVisible();
    expect(sent.filter((s) => s.method === "PATCH").map((s) => [s.path, s.body])).toEqual([["/v1/categories/cat-dining", { name: "Restaurants", clearBudget: true }]]);
    await expect(active(page).getByRole("button", { name: /^Restaurants/ })).toContainText("No budget · track only");
  });

  test("Archive moves it to Archived with Undo; Restore brings one back", async ({ page }) => {
    await open(page);
    await active(page).getByRole("button", { name: /^Shopping/ }).click();
    await page.getByRole("dialog", { name: "Edit category" }).getByRole("button", { name: "Archive category" }).click();
    const archived = page.getByRole("list", { name: "Archived" });
    await expect(archived.getByRole("button", { name: "Restore Shopping" })).toBeVisible();
    await page.getByRole("button", { name: "Undo" }).click();
    await expect(active(page).getByRole("button", { name: /^Shopping/ })).toBeVisible();
    await archived.getByRole("button", { name: "Restore Pets" }).click();
    await expect(page.getByRole("status").filter({ hasText: "Restored Pets." })).toBeVisible();
    await expect(page.getByRole("list", { name: "Archived" })).toHaveCount(0);
    await expectAxeClean(page);
  });

  test("Manage categories opens from Budgets and from Accounts", async ({ page }) => {
    await open(page);
    await page.goto("/budgets/");
    await page.getByRole("link", { name: /^Manage categories/ }).click();
    await expect(page).toHaveURL(/\/categories\/$/);
    await page.goto("/accounts/");
    await page.getByRole("link", { name: /^Manage categories/ }).click();
    await expect(page).toHaveURL(/\/categories\/$/);
  });
});
