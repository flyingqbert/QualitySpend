import { expect, test, type Page } from "@playwright/test";
import { CHROME_ON_MAC, expectAxeClean, expectNoHorizontalOverflow, expectPageScreenshot, mockApi, MODES, signedIn } from "./support";

/**
 * Transactions + detail (P1 part a): light, dark and 150% text at 1280 and 390, axe-clean, no overflow, against the dev
 * export with the API mocked from :shared's November 2026 fixtures; plus the URL, sort, keyboard and save behavior.
 */

test.use({ userAgent: CHROME_ON_MAC, timezoneId: "America/Chicago" });

async function open(page: Page, path: string, colorScheme: "light" | "dark" = "light", fontScale = 1, api: Parameters<typeof mockApi>[1] = {}) {
  await page.clock.setFixedTime(new Date("2026-11-28T21:00:00Z"));
  await page.emulateMedia({ colorScheme, reducedMotion: "reduce" });
  const sent = await mockApi(page, api);
  await signedIn(page);
  await page.goto(path);
  // A phone's detail sheet is modal (the page behind is aria-hidden), so look for the h1 itself.
  await expect(page.locator("h1", { hasText: "Transactions" })).toBeVisible();
  await expect(page.getByText(`${api.allCount ?? 12} transactions`)).toBeVisible();
  if (fontScale !== 1) await page.addStyleTag({ content: `html { font-size: ${fontScale * 100}% !important; }` });
  await page.evaluate(() => document.fonts.ready);
  return sent;
}

for (const mode of MODES) {
  test.describe(`transactions ${mode.name}`, () => {
    test("list (table on desktop) matches the snapshot, is axe-clean and doesn't overflow", async ({ page }, info) => {
      await open(page, "/transactions/", mode.colorScheme, mode.fontScale);
      await expect(page.getByText("Today · Sat, Nov 28").first()).toBeVisible();
      await expectPageScreenshot(page, `transactions-${info.project.name}-${mode.name}.png`);
      await expectAxeClean(page);
      await expectNoHorizontalOverflow(page);
    });

    test("detail (split pane on desktop, sheet on phone) matches the snapshot, is axe-clean and doesn't overflow", async ({ page }, info) => {
      await open(page, "/transactions/?tx=txn-chipotle", mode.colorScheme, mode.fontScale);
      await expect(page.getByRole("checkbox", { name: "Always categorize Chipotle as Dining out" })).toBeVisible();
      await expect(page.getByText("Dining out is over by $39.40 this month")).toBeVisible();
      // Mark reviewed is pinned to the bottom of the pane / sheet: reachable without scrolling.
      const details = page.getByRole("complementary", { name: "Transaction details" }).or(page.getByRole("dialog", { name: "Chipotle" }));
      await expect(details.getByRole("button", { name: "Mark reviewed" })).toBeInViewport({ ratio: 1 });
      await expect(page).toHaveScreenshot(`transaction-detail-${info.project.name}-${mode.name}.png`);
      await expectAxeClean(page);
      await expectNoHorizontalOverflow(page);
    });

    test("bulk bar with three selected matches the snapshot, is axe-clean and doesn't overflow", async ({ page }, info) => {
      await open(page, "/transactions/", mode.colorScheme, mode.fontScale);
      for (const name of ["Select Cub Foods, $86.42", "Select Holiday Station, $41.07", "Select Costco, $212.63"]) await page.getByRole("checkbox", { name }).check();
      const bar = page.getByRole("toolbar", { name: "3 selected" });
      await expect(bar).toBeVisible();
      await expect(bar.getByRole("button", { name: "Select all 12 shown" })).toBeVisible();
      // The bar stands in for the filter row.
      await expect(page.getByRole("button", { name: "Needs review (6)" })).toHaveCount(0);
      await page.evaluate(() => window.scrollTo(0, 0));
      await expect(page).toHaveScreenshot(`transactions-bulk-${info.project.name}-${mode.name}.png`);
      await expectAxeClean(page);
      await expectNoHorizontalOverflow(page);

      // Labels: add any, remove only the ones the selected rows carry.
      await bar.getByRole("button", { name: "Labels" }).click();
      const labels = page.getByRole("dialog", { name: "Labels" });
      await expect(labels.getByRole("heading", { name: "Add a label" })).toBeVisible();
      await expect(labels.getByRole("heading", { name: "Remove a label" })).toHaveCount(0);
      await expect(page).toHaveScreenshot(`transactions-bulk-labels-${info.project.name}-${mode.name}.png`);
      await expectAxeClean(page);
    });

    test("detail after filing, scrolled to the end: Undo toast, labels, Always, note, exclude and Mark reviewed", async ({ page }, info) => {
      await open(page, "/transactions/?tx=txn-chipotle", mode.colorScheme, mode.fontScale);
      const details = page.getByRole("complementary", { name: "Transaction details" }).or(page.getByRole("dialog", { name: "Chipotle" }));
      await details.getByRole("radio", { name: "Groceries" }).click();
      await expect(page.getByRole("status").getByText("Chipotle filed under Groceries.")).toBeVisible();
      // Hovered, the toast stays (its 8s would otherwise run out on a slow run, and the capture would lose it).
      await page.getByRole("status").getByText("Chipotle filed under Groceries.").hover();
      await expect(details.getByRole("checkbox", { name: "Always categorize Chipotle as Groceries" })).toBeVisible();
      // Scroll whatever scrolls the detail (the sticky pane, or the sheet body) to its end.
      await details.getByRole("switch", { name: "Leave out of budgets" }).evaluate((el) => {
        for (let n: Element | null = el; n; n = n.parentElement) if (n.scrollHeight > n.clientHeight + 1 && getComputedStyle(n).overflowY === "auto") n.scrollTop = n.scrollHeight;
      });
      await expect(details.getByRole("button", { name: "Mark reviewed" })).toBeInViewport({ ratio: 1 });
      await expect(page.getByRole("button", { name: "Undo" })).toBeInViewport({ ratio: 1 });
      // The toast sits above the pinned footer, never over Mark reviewed, and the last row scrolls clear of it.
      await expect(async () => {
        const toast = await page.getByRole("status").boundingBox();
        const action = await details.getByRole("button", { name: "Mark reviewed" }).boundingBox();
        const last = await details.getByRole("switch", { name: "Leave out of budgets" }).boundingBox();
        expect(toast!.y + toast!.height).toBeLessThanOrEqual(action!.y);
        expect(last!.y + last!.height).toBeLessThanOrEqual(toast!.y);
      }).toPass();
      await expect(page).toHaveScreenshot(`transaction-detail-end-${info.project.name}-${mode.name}.png`);
      await expectAxeClean(page);
      await expectNoHorizontalOverflow(page);
    });
  });
}

test.describe("transactions behavior", () => {
  test("the total stays in view at the bottom of the screen, above a phone's tab bar", async ({ page }, info) => {
    await page.setViewportSize({ width: page.viewportSize()!.width, height: 600 });
    await open(page, "/transactions/");
    const total = page.getByText("12 transactions");
    await expect(total).toBeInViewport({ ratio: 1 });
    const footer = (await total.boundingBox())!;
    const bar = await page.locator("[data-tab-bar]").boundingBox();
    const limit = bar && bar.height > 0 ? bar.y : 600;
    expect(footer.y + footer.height).toBeLessThanOrEqual(limit);
    await page.screenshot({ path: info.outputPath(`sticky-total-${info.project.name}.png`) });
    if (process.env.QS_SHOT_DIR) await page.screenshot({ path: `${process.env.QS_SHOT_DIR}/sticky-total-${info.project.name}.png` });
  });

  test("filters and sort live in the URL and in the request", async ({ page }, info) => {
    const sent = await open(page, "/transactions/");
    await page.getByRole("button", { name: "Needs review (6)" }).click();
    await expect(page).toHaveURL(/\/transactions\/\?review=1$/);
    await expect(page.getByText("6 transactions")).toBeVisible();
    expect(sent.some((r) => r.path === "/v1/transactions" && r.query.get("needsReview") === "true")).toBe(true);

    await page.getByRole("button", { name: "Category", exact: true }).click();
    const dialog = page.getByRole("dialog", { name: "Filter by category" });
    // A tap applies (the URL updates, then the box): click, then wait for it.
    await dialog.getByRole("checkbox", { name: "Dining out" }).click();
    await expect(dialog.getByRole("checkbox", { name: "Dining out" })).toBeChecked();
    await dialog.getByRole("checkbox", { name: "Uncategorized" }).click();
    await expect(dialog.getByRole("checkbox", { name: "Uncategorized" })).toBeChecked();
    await dialog.getByRole("button", { name: "Close" }).click();
    await expect(page).toHaveURL(/category=cat-dining&category=uncategorized&review=1$/);
    await expect(page.getByText("3 transactions")).toBeVisible();

    await page.getByRole("button", { name: "Clear filters" }).click();
    await expect(page).toHaveURL(/\?review=1$/);

    if (info.project.name === "desktop") {
      await page.getByRole("button", { name: "All", exact: true }).click();
      const amount = page.getByRole("columnheader", { name: "Amount" });
      await amount.getByRole("button").click();
      await expect(page).toHaveURL(/\?sort=amount$/);
      await expect(amount).toHaveAttribute("aria-sort", "descending");
      await expect(page.locator("[data-row]").first()).toHaveAttribute("data-id", "txn-costco");
      await amount.getByRole("button").click();
      await expect(page).toHaveURL(/\?sort=amount&order=asc$/);
      await expect(amount).toHaveAttribute("aria-sort", "ascending");
      expect(sent.some((r) => r.path === "/v1/transactions" && r.query.get("sort") === "amount" && r.query.get("order") === "asc")).toBe(true);
    }

    await page.reload();
    await expect(page.getByRole("heading", { level: 1, name: "Transactions" })).toBeVisible();
  });

  test("search: / focuses it and the query reaches the URL", async ({ page }) => {
    await open(page, "/transactions/");
    await page.locator("body").press("/");
    const search = page.getByRole("searchbox", { name: "Search transactions" });
    await expect(search).toBeFocused();
    await search.fill("cost");
    await expect(page).toHaveURL(/\?q=cost$/);
    await expect(page.getByText("1 transaction", { exact: true })).toBeVisible();
  });

  test("keyboard: arrows move, Enter opens, Esc closes and returns focus to the row", async ({ page }, info) => {
    test.skip(info.project.name !== "desktop", "split pane is a desktop layout");
    await open(page, "/transactions/");
    await page.locator("[data-row]").first().focus();
    await page.keyboard.press("ArrowDown");
    await page.keyboard.press("j");
    await expect(page.locator('[data-id="txn-chipotle"]')).toBeFocused();
    await page.keyboard.press("Enter");
    await expect(page).toHaveURL(/\?tx=txn-chipotle$/);
    const pane = page.getByRole("complementary", { name: "Transaction details" });
    await expect(pane.getByRole("heading", { level: 2, name: "Chipotle" })).toBeFocused();
    await expect(page.locator('[data-id="txn-chipotle"]')).toHaveAttribute("aria-current", "true");
    await page.keyboard.press("Escape");
    await expect(page).toHaveURL(/\/transactions\/$/);
    await expect(page.locator('[data-id="txn-chipotle"]')).toBeFocused();
  });

  test("bulk: shift-click selects a range, Set category files and reviews them (not the split one), one Undo puts every row back", async ({ page }) => {
    const sent = await open(page, "/transactions/");
    await page.getByRole("checkbox", { name: "Select Cub Foods, $86.42" }).click();
    await page.getByRole("checkbox", { name: "Select Costco, $212.63" }).click({ modifiers: ["Shift"] });
    const bar = page.getByRole("toolbar", { name: "5 selected" });
    await expect(bar).toBeVisible();
    // From four on, the total stands in for the list of amounts (the amounts line is a desktop affordance, like the key hints).
    if (test.info().project.name === "desktop") await expect(bar).toContainText("5 selected · $428.16");
    // A checkbox click selects; it never opens the row.
    await expect(page).toHaveURL(/\/transactions\/$/);

    await bar.getByRole("button", { name: "Set category" }).click();
    const sheet = page.getByRole("dialog", { name: "Set category" });
    await expect(sheet).toContainText("5 selected. Marks 1 reviewed. 1 split purchase keeps its split.");
    await sheet.getByRole("radio", { name: "Household" }).click();
    await expect(page.getByRole("status").filter({ hasText: "Filed 4 as Household. 1 marked reviewed. 1 split purchase kept its split." })).toBeVisible();
    await expect(page.getByRole("button", { name: "Needs review (5)" })).toBeVisible();
    const bulk = sent.find((r) => r.path === "/v1/transactions/bulk")!;
    expect(bulk.body).toEqual({ ids: ["txn-cub", "txn-holiday", "txn-chipotle", "txn-target", "txn-costco"], categoryId: "cat-household", markReviewed: true });
    await expect(page.locator('[data-id="txn-holiday"]')).toContainText("Household");

    await page.getByRole("button", { name: "Undo" }).click();
    await expect(page.getByRole("status").filter({ hasText: "Put 4 back." })).toBeVisible();
    await expect(page.getByRole("button", { name: "Needs review (6)" })).toBeVisible();
    const restore = sent.find((r) => r.path === "/v1/transactions/restore")!;
    const items = (restore.body as { items: { id: string; categorySource: string; ruleId: string | null }[] }).items;
    expect(items.map((i) => i.id)).toEqual(["txn-cub", "txn-holiday", "txn-chipotle", "txn-costco"]);
    // The rule-filed row goes back to its rule, not to "manual".
    expect(items.find((i) => i.id === "txn-holiday")).toMatchObject({ categorySource: "rule", ruleId: "rule-holiday" });
    await expect(page.locator('[data-id="txn-holiday"]')).toContainText("Gas & transit");
  });

  test("bulk: only a split purchase selected: Set category says it keeps its split, without Undo", async ({ page }) => {
    await open(page, "/transactions/");
    await page.getByRole("checkbox", { name: /^Select Target, / }).click();
    await page.getByRole("toolbar", { name: "1 selected" }).getByRole("button", { name: "Set category" }).click();
    await page.getByRole("dialog", { name: "Set category" }).getByRole("radio", { name: "Groceries" }).click();
    await expect(page.getByRole("status").filter({ hasText: "Split purchases keep their splits. Open one to change it." })).toBeVisible();
    await expect(page.getByRole("button", { name: "Undo" })).toHaveCount(0);
  });

  test("bulk keyboard: X selects, Shift+X extends, B opens Set category, Esc clears", async ({ page }, info) => {
    test.skip(info.project.name !== "desktop", "keyboard shortcuts are a desktop path");
    const sent = await open(page, "/transactions/");
    await page.locator('[data-id="txn-cub"]').focus();
    await page.keyboard.press("x");
    await expect(page.getByRole("toolbar", { name: "1 selected" })).toBeVisible();
    await page.keyboard.press("j");
    await page.keyboard.press("j");
    await page.keyboard.press("Shift+X");
    await expect(page.getByRole("toolbar", { name: "3 selected" })).toBeVisible();
    await expect(page.getByRole("checkbox", { name: "Select Chipotle, $23.85" })).toBeChecked();
    await page.keyboard.press("b");
    const dialog = page.getByRole("dialog", { name: "Set category" });
    await expect(dialog).toBeVisible();
    await page.keyboard.press("Escape");
    await expect(dialog).toHaveCount(0);
    await expect(page.locator('[data-id="txn-chipotle"]')).toBeFocused();
    await page.keyboard.press("Escape");
    await expect(page.getByRole("toolbar")).toHaveCount(0);
    await expect(page.getByRole("button", { name: "Needs review (6)" })).toBeVisible();
    expect(sent.some((r) => r.path === "/v1/transactions/bulk")).toBe(false);
  });

  test("bulk: select all shown, then all matching sends the filter and the count shown", async ({ page }) => {
    const sent = await open(page, "/transactions/", "light", 1, { allCount: 214 });
    await page.getByRole("checkbox", { name: "Select Cub Foods, $86.42" }).click();
    await page.getByRole("toolbar").getByRole("button", { name: "Select all 12 shown" }).click();
    await expect(page.getByRole("toolbar", { name: "12 selected" })).toBeVisible();
    await page.getByRole("button", { name: "Select all 214 matching" }).click();
    const bar = page.getByRole("toolbar", { name: "All 214 matching selected" });
    await expect(bar).toBeVisible();
    await bar.getByRole("button", { name: "Mark reviewed" }).click();
    await expect(page.getByRole("status").filter({ hasText: "Marked 12 reviewed." })).toBeVisible();
    const bulk = sent.find((r) => r.path === "/v1/transactions/bulk")!;
    expect(bulk.body).toMatchObject({ filter: { search: null, needsReview: null, category: [] }, expectedCount: 214, reviewed: true });
    expect(bulk.body).not.toHaveProperty("ids");
  });

  test("bulk: more than 1,000 matching asks to narrow the filters", async ({ page }) => {
    await open(page, "/transactions/", "light", 1, { allCount: 1214 });
    await page.getByRole("checkbox", { name: "Select Cub Foods, $86.42" }).click();
    await page.getByRole("toolbar").getByRole("button", { name: "Select all 12 shown" }).click();
    await expect(page.getByText("1,214 match. Narrow the filters to change up to 1,000 at once.")).toBeVisible();
    await expect(page.getByRole("button", { name: /matching/ })).toHaveCount(0);
  });

  test("a reviewed transaction: ticking Always saves the rule at once", async ({ page }) => {
    const sent = await open(page, "/transactions/?tx=txn-costco");
    const details = page.getByRole("complementary", { name: "Transaction details" }).or(page.getByRole("dialog", { name: "Costco" }));
    await expect(details.getByRole("button", { name: "Mark reviewed" })).toHaveCount(0); // already reviewed
    await details.getByRole("checkbox", { name: "Always categorize Costco as Groceries" }).click();
    await expect(page.getByRole("status").filter({ hasText: "Rule added: Costco is always Groceries." })).toBeVisible();
    expect(sent.find((r) => r.method === "POST" && r.path === "/v1/rules")?.body).toMatchObject({ field: "merchant", op: "is", value: "Costco", categoryId: "cat-groceries", applyToPast: true });
    await expect(details.getByRole("checkbox", { name: "Always categorize Costco as Groceries" })).not.toBeChecked();
  });

  test("More categories: a list taller than the sheet scrolls to its last row", async ({ page }) => {
    await page.setViewportSize({ width: page.viewportSize()!.width, height: 420 });
    await open(page, "/transactions/?tx=txn-amazon");
    await page.getByRole("button", { name: "More categories…" }).click();
    const sheet = page.getByRole("dialog", { name: "All categories" });
    const last = sheet.getByRole("radio", { name: "Uncategorized" });
    // The rows overflow the sheet's body (not clipped by a shrunken group), so a wheel scroll reaches the last one.
    // (scrollIntoView would scroll a clipped group directly, which a pointer can't.)
    await sheet.getByRole("radio", { name: "Dining out" }).hover();
    await page.mouse.wheel(0, 2000);
    await expect(last).toBeInViewport({ ratio: 1 });
  });

  test("categorize from the detail: one click saves (manual), the toast offers Undo", async ({ page }) => {
    const sent = await open(page, "/transactions/?tx=txn-amazon");
    const details = page.getByRole("complementary", { name: "Transaction details" }).or(page.getByRole("dialog", { name: "Amazon" }));
    await details.getByRole("radio", { name: "Household" }).click();
    await expect(page.getByRole("status").filter({ hasText: "Amazon filed under Household." })).toBeVisible();
    await expect(details.getByRole("radio", { name: "Household" })).toHaveAttribute("aria-checked", "true");
    expect(sent.find((r) => r.method === "PATCH")?.body).toEqual({ categoryId: "cat-household" });
    await details.getByRole("button", { name: "Mark reviewed" }).click();
    await expect(page.getByRole("status").filter({ hasText: "Amazon marked reviewed." })).toBeVisible();
    await expect(details.getByRole("button", { name: "Mark reviewed" })).toHaveCount(0);

    // Reviewed (no pinned footer), scrolled to the end: the Undo toast for Leave out of budgets lands clear of the
    // switch, and Undo keeps a phone's sheet open.
    const exclude = details.getByRole("switch", { name: "Leave out of budgets" });
    await exclude.evaluate((el) => {
      for (let n: Element | null = el; n; n = n.parentElement) if (n.scrollHeight > n.clientHeight + 1 && getComputedStyle(n).overflowY === "auto") n.scrollTop = n.scrollHeight;
    });
    await exclude.click();
    await expect(page.getByRole("status").filter({ hasText: "Amazon left out of budgets." })).toBeVisible();
    await expect(async () => {
      const toast = await page.getByRole("status").boundingBox();
      const row = await exclude.boundingBox();
      expect(row!.y + row!.height).toBeLessThanOrEqual(toast!.y);
    }).toPass();
    await page.getByRole("status").getByRole("button", { name: "Undo" }).click();
    await expect(exclude).toHaveAttribute("aria-checked", "false");
    await expect(details).toBeVisible();
  });
});
