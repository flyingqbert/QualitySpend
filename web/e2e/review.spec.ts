import { expect, test, type Locator, type Page } from "@playwright/test";
import golden from "../test/golden/review.json" with { type: "json" };
import { CHROME_ON_MAC, expectAxeClean, expectNoHorizontalOverflow, mockApi, MODES, signedIn, type Txn } from "./support";

/**
 * Review (P1 part b): light, dark and 150% text at 1280 and 390, axe-clean, no overflow; the tap-count guarantee
 * (categorize = 2 clicks or a digit + Enter, counted from real input events), and clearing the 6-item fixture queue
 * with the keyboard alone, the announced sentence checked after each item (PLAN §10 P1).
 */

test.use({ userAgent: CHROME_ON_MAC, timezoneId: "America/Chicago" });

async function open(
  page: Page,
  path: string,
  opts: { colorScheme?: "light" | "dark"; fontScale?: number; rows?: (rows: Txn[]) => Txn[]; count?: string; delayMs?: (method: string, path: string, body: unknown) => number } = {},
) {
  const { colorScheme = "light", fontScale = 1, rows, count = "6 to review · newest first", delayMs } = opts;
  await page.clock.setFixedTime(new Date("2026-11-28T21:00:00Z"));
  await page.emulateMedia({ colorScheme, reducedMotion: "reduce" });
  const sent = await mockApi(page, { rows, delayMs });
  await signedIn(page);
  // Every pointer press and key press the person makes, from here on (the tap-count guarantee).
  await page.addInitScript(() => {
    const w = window as unknown as { inputs: { pointer: number; keys: number } };
    w.inputs = { pointer: 0, keys: 0 };
    window.addEventListener("pointerdown", () => w.inputs.pointer++, true);
    window.addEventListener("keydown", () => w.inputs.keys++, true);
  });
  await page.goto(path);
  // A phone's sheet is modal (the page behind is aria-hidden), so look for the h1 itself.
  await expect(page.locator("h1", { hasText: "Review" })).toBeVisible();
  await expect(page.getByText(count)).toBeVisible();
  if (fontScale !== 1) await page.addStyleTag({ content: `html { font-size: ${fontScale * 100}% !important; }` });
  await page.evaluate(() => document.fonts.ready);
  return sent;
}

const inputs = (page: Page) => page.evaluate(() => (window as unknown as { inputs: { pointer: number; keys: number } }).inputs);
const resetInputs = (page: Page) => page.evaluate(() => Object.assign((window as unknown as { inputs: object }).inputs, { pointer: 0, keys: 0 }));
const pane = (page: Page): Locator => page.getByRole("complementary", { name: "Transaction details" });
const announced = (page: Page, text: string) => expect(page.getByRole("status").filter({ hasText: text })).toBeVisible();
const allReviewed = (rows: Txn[]) => rows.map((t) => ({ ...t, needsReview: false }));

for (const mode of MODES) {
  test.describe(`review ${mode.name}`, () => {
    test("queue (split pane with the first row open on desktop) matches the snapshot, is axe-clean, doesn't overflow", async ({ page }, info) => {
      await open(page, "/review/", mode);
      if (info.project.name === "desktop") {
        await expect(pane(page).getByRole("button", { name: "Confirm Dining out" })).toBeVisible();
        await expect(pane(page).getByText("Next: Amazon, $34.99 · 5 more to review")).toBeVisible();
        await expect(pane(page).getByRole("button", { name: "Mark reviewed" })).toBeInViewport({ ratio: 1 });
      }
      await expect(page).toHaveScreenshot(`review-${info.project.name}-${mode.name}.png`);
      await expectAxeClean(page);
      await expectNoHorizontalOverflow(page);
    });

    test("an uncategorized row (sheet on phone) matches the snapshot, is axe-clean, doesn't overflow", async ({ page }, info) => {
      await open(page, "/review/?id=txn-amazon", mode);
      const details = pane(page).or(page.getByRole("dialog", { name: "Amazon" }));
      await expect(details.getByText("Next: Caribou Coffee, $6.45 · 5 more to review")).toBeVisible();
      await expect(details.getByRole("button", { name: /^Confirm/ })).toHaveCount(0);
      await expect(details.getByRole("button", { name: "Mark reviewed" })).toBeInViewport({ ratio: 1 });
      await expect(page).toHaveScreenshot(`review-open-${info.project.name}-${mode.name}.png`);
      await expectAxeClean(page);
      await expectNoHorizontalOverflow(page);
    });

    test("all caught up matches the snapshot and is axe-clean", async ({ page }, info) => {
      await open(page, "/review/", { ...mode, rows: allReviewed, count: "Nothing to review" });
      await expect(page.getByRole("heading", { name: golden.caughtUpTitle })).toBeVisible();
      await expect(page.getByText(golden.caughtUpBody)).toBeVisible();
      await expect(page).toHaveScreenshot(`review-caught-up-${info.project.name}-${mode.name}.png`);
      await expectAxeClean(page);
      await expectNoHorizontalOverflow(page);
    });

    test("keyboard shortcuts help matches the snapshot and is axe-clean", async ({ page }, info) => {
      test.skip(info.project.name !== "desktop", "shortcuts are a desktop affordance");
      await open(page, "/review/", mode);
      await page.keyboard.press("?");
      const help = page.getByRole("dialog", { name: "Keyboard shortcuts" });
      await expect(help).toBeVisible();
      await expect(page).toHaveScreenshot(`review-shortcuts-${info.project.name}-${mode.name}.png`);
      await expectAxeClean(page);
      await page.keyboard.press("Escape");
      await expect(help).toHaveCount(0);
    });
  });
}

test.describe("review behavior (desktop)", () => {
  test.beforeEach(({}, info) => test.skip(info.project.name !== "desktop", "the split pane and keyboard model are desktop layouts"));

  test("tap count: Confirm = 1 click; another category = 2 clicks; digit + Enter = 2 keys", async ({ page }) => {
    const sent = await open(page, "/review/");
    const patches = () => sent.filter((r) => r.method === "PATCH").map((r) => ({ path: r.path, body: r.body }));
    await expect(pane(page).getByRole("heading", { level: 2, name: "Chipotle" })).toBeFocused();
    await resetInputs(page);

    // Confirm a suggestion: 1 click files it, marks it reviewed and opens the next.
    await pane(page).getByRole("button", { name: "Confirm Dining out" }).click();
    await expect(pane(page).getByRole("heading", { level: 2, name: "Amazon" })).toBeFocused();
    expect(await inputs(page)).toEqual({ pointer: 1, keys: 0 });

    // Categorize: category, Mark reviewed (the open row is already there).
    await resetInputs(page);
    await pane(page).getByRole("radio", { name: "Household" }).click();
    await pane(page).getByRole("button", { name: "Mark reviewed" }).click();
    await expect(pane(page).getByRole("heading", { level: 2, name: "Caribou Coffee" })).toBeFocused();
    expect(await inputs(page)).toEqual({ pointer: 2, keys: 0 });

    // Keyboard: a digit (the picker's visible order), then Enter.
    const digit = (await pane(page).getByRole("radio", { name: "Groceries" }).locator("kbd").textContent())!;
    await resetInputs(page);
    await page.keyboard.press(digit);
    await expect(pane(page).getByRole("radio", { name: "Groceries" })).toHaveAttribute("aria-checked", "true");
    await page.keyboard.press("Enter");
    await expect(pane(page).getByRole("heading", { level: 2, name: "Walgreens" })).toBeFocused();
    expect(await inputs(page)).toEqual({ pointer: 0, keys: 2 });

    await expect.poll(patches).toEqual([
      { path: "/v1/transactions/txn-chipotle", body: { reviewed: true } },
      { path: "/v1/transactions/txn-amazon", body: { categoryId: "cat-household" } },
      { path: "/v1/transactions/txn-amazon", body: { reviewed: true } },
      { path: "/v1/transactions/txn-caribou", body: { categoryId: "cat-groceries" } },
      { path: "/v1/transactions/txn-caribou", body: { reviewed: true } },
    ]);
    await expect(page.getByRole("list", { name: "Needs review" }).getByRole("listitem")).toHaveCount(3);
  });

  test("clears the 6-item queue with the keyboard alone, announcing each step", async ({ page }) => {
    await open(page, "/review/");
    const heading = (name: string) => pane(page).getByRole("heading", { level: 2, name });
    await expect(heading("Chipotle")).toBeFocused();

    // Chipotle: C confirms the bank's suggestion.
    await page.keyboard.press("c");
    await announced(page, golden.steps[0]!.announcement);
    await expect(heading("Amazon")).toBeFocused();
    await expect(pane(page).getByText("2 of 6")).toHaveCount(0); // the reviewed row left: Amazon is 1 of 5
    await expect(pane(page).getByText("1 of 5")).toBeVisible();

    // Amazon (uncategorized): a digit files it, Enter reviews it.
    const household = (await pane(page).getByRole("radio", { name: "Household" }).locator("kbd").textContent())!;
    await page.keyboard.press(household);
    await expect(pane(page).getByRole("radio", { name: "Household" })).toHaveAttribute("aria-checked", "true");
    await page.keyboard.press("Enter");
    await announced(page, golden.steps[1]!.announcement.replace("Marked Amazon reviewed.", "Filed Amazon as Household."));
    await expect(heading("Caribou Coffee")).toBeFocused();

    // The rest: Enter on a suggested row reviews it as suggested; C does the same.
    for (const [i, key] of [
      [2, "Enter"],
      [3, "c"],
      [4, "c"],
      [5, "Enter"],
    ] as const) {
      const step = golden.steps[i]!;
      await expect(heading(step.merchant)).toBeFocused();
      await page.keyboard.press(key);
      await announced(page, step.announcement);
      if (step.nextMerchant) await expect(heading(step.nextMerchant)).toBeFocused();
    }

    await expect(page.getByRole("heading", { name: golden.caughtUpTitle })).toBeVisible();
    // Focus follows to "All caught up" (no detail heading is left to land on).
    await expect(page.getByRole("heading", { name: golden.caughtUpTitle }).locator("xpath=ancestor::div[@tabindex='-1'][1]")).toBeFocused();
    await expect(page.getByText("Nothing to review")).toBeVisible();
    await expect(page.getByRole("link", { name: /^Review/ })).toHaveAccessibleName("Review");
  });

  test("a held Enter (auto-repeat) reviews one row, not every row it advances to", async ({ page }) => {
    const sent = await open(page, "/review/");
    const reviewed = () => sent.filter((r) => r.method === "PATCH" && (r.body as { reviewed?: boolean }).reviewed === true).map((r) => r.path);
    await expect(pane(page).getByRole("heading", { level: 2, name: "Chipotle" })).toBeFocused();
    await page.keyboard.down("Enter");
    await expect(pane(page).getByRole("heading", { level: 2, name: "Amazon" })).toBeFocused();
    // Still held: these are repeats (KeyboardEvent.repeat).
    await page.keyboard.down("Enter");
    await page.keyboard.down("Enter");
    await page.keyboard.up("Enter");
    await expect.poll(reviewed).toEqual(["/v1/transactions/txn-chipotle"]);
    await expect(pane(page).getByRole("heading", { level: 2, name: "Amazon" })).toBeFocused();
    await expect(pane(page).getByText("1 of 5")).toBeVisible();
  });

  test("two quick Enters land on the third row with the right position, one write each", async ({ page }) => {
    const sent = await open(page, "/review/");
    const reviewed = () => sent.filter((r) => r.method === "PATCH" && (r.body as { reviewed?: boolean }).reviewed === true).map((r) => r.path);
    await expect(pane(page).getByRole("heading", { level: 2, name: "Chipotle" })).toBeFocused();
    await page.keyboard.press("Enter");
    await page.keyboard.press("Enter");
    await expect(pane(page).getByRole("heading", { level: 2, name: "Caribou Coffee" })).toBeFocused();
    await expect(pane(page).getByText("1 of 4")).toBeVisible();
    await expect(pane(page).getByText("Next: Walgreens, $18.37 · 3 more to review")).toBeVisible();
    await expect(page).toHaveURL(/\/review\/\?id=txn-caribou$/);
    // The URL's late echoes of the earlier ids don't reopen them.
    await page.waitForTimeout(300);
    await expect(pane(page).getByRole("heading", { level: 2, name: "Caribou Coffee" })).toBeVisible();
    await expect.poll(reviewed).toEqual(["/v1/transactions/txn-chipotle", "/v1/transactions/txn-amazon"]);
    expect(sent.filter((r) => r.method === "PATCH")).toHaveLength(2);
  });

  test("a slow category save doesn't replace the sentence announced after digit + Enter", async ({ page }) => {
    // The category PATCH answers after Mark reviewed has advanced and announced (the race a fast digit + Enter hits).
    const slowFile = (method: string, _path: string, body: unknown) => (method === "PATCH" && !!body && typeof body === "object" && "categoryId" in body ? 800 : 0);
    const sent = await open(page, "/review/?id=txn-amazon", { delayMs: slowFile });
    await expect(pane(page).getByRole("heading", { level: 2, name: "Amazon" })).toBeFocused();
    const household = (await pane(page).getByRole("radio", { name: "Household" }).locator("kbd").textContent())!;
    await page.keyboard.press(household);
    await page.keyboard.press("Enter");
    const sentence = "Filed Amazon as Household. Next: Caribou Coffee, $6.45. 4 left."; // Chipotle is still in the queue
    await announced(page, sentence);
    // After the slow save lands, the announcement is still the one shown.
    await expect.poll(() => sent.filter((r) => r.method === "PATCH").length).toBe(2);
    await page.waitForTimeout(300);
    await expect(page.getByRole("status").filter({ hasText: "filed under" })).toHaveCount(0);
    await announced(page, sentence);
  });

  test("J/K and arrows move in the list and open the row; Esc returns to the list; Skip moves on", async ({ page }) => {
    await open(page, "/review/");
    await expect(page.getByRole("link", { name: "Review, 6 to review" })).toBeVisible();
    await page.locator('[data-id="txn-chipotle"]').focus();
    await page.keyboard.press("j");
    await expect(page.locator('[data-id="txn-amazon"]')).toBeFocused();
    await expect(page.locator('[data-id="txn-amazon"]')).toHaveAttribute("aria-current", "true");
    await expect(page).toHaveURL(/\/review\/\?id=txn-amazon$/);
    await page.keyboard.press("ArrowDown");
    await expect(page.locator('[data-id="txn-caribou"]')).toBeFocused();
    await expect(pane(page).getByRole("heading", { level: 2, name: "Caribou Coffee" })).toBeVisible();
    await page.keyboard.press("k");
    await expect(page.locator('[data-id="txn-amazon"]')).toBeFocused();

    // From the pane: J skips to the next row; Esc puts focus back on its row.
    await pane(page).getByRole("heading", { level: 2, name: "Amazon" }).focus();
    await page.keyboard.press("j");
    await expect(pane(page).getByRole("heading", { level: 2, name: "Caribou Coffee" })).toBeFocused();
    await page.keyboard.press("Escape");
    await expect(page.locator('[data-id="txn-caribou"]')).toBeFocused();
    await pane(page).getByRole("button", { name: "Skip" }).click();
    await expect(pane(page).getByRole("heading", { level: 2, name: "Walgreens" })).toBeFocused();
  });

  test("shortcuts never fire while typing or on a control", async ({ page }) => {
    const sent = await open(page, "/review/");
    const note = pane(page).getByRole("textbox", { name: "Note" });
    await note.fill("");
    await note.pressSequentially("c1a");
    await expect(note).toHaveValue("c1a");
    // Enter on a focused option picks it (as a click would) and doesn't mark anything reviewed.
    await pane(page).getByRole("radio", { name: "Groceries" }).focus();
    await page.keyboard.press("Enter");
    await expect(pane(page).getByRole("radio", { name: "Groceries" })).toHaveAttribute("aria-checked", "true");
    await expect(pane(page).getByRole("heading", { level: 2, name: "Chipotle" })).toBeVisible();
    // (The note itself saves on its own; only category and review writes count here.)
    await expect
      .poll(() => sent.filter((r) => r.method === "PATCH").map((r) => r.body as Record<string, unknown>).filter((b) => !("note" in b)))
      .toEqual([{ categoryId: "cat-groceries" }]);
  });

  test("Undo puts the row back and opens it", async ({ page }) => {
    await open(page, "/review/");
    await pane(page).getByRole("button", { name: "Confirm Dining out" }).click();
    await expect(pane(page).getByRole("heading", { level: 2, name: "Amazon" })).toBeVisible();
    await page.getByRole("button", { name: "Undo" }).click();
    await expect(pane(page).getByRole("heading", { level: 2, name: "Chipotle" })).toBeFocused();
    await expect(page.getByRole("list", { name: "Needs review" }).getByRole("listitem")).toHaveCount(6);
    await expect(pane(page).getByRole("button", { name: "Confirm Dining out" })).toBeVisible();
  });
});

test.describe("review behavior (phone)", () => {
  test.beforeEach(({}, info) => test.skip(info.project.name !== "phone", "phone layout"));

  test("a row opens in a sheet; Mark reviewed advances in place; the last one closes it", async ({ page }) => {
    await open(page, "/review/", { rows: (rows) => rows.map((t) => ({ ...t, needsReview: t.id === "txn-chipotle" || t.id === "txn-amazon" })), count: "2 to review · newest first" });
    await page.getByRole("listitem", { name: /^Chipotle/ }).click();
    const sheet = page.getByRole("dialog", { name: "Chipotle" });
    await sheet.getByRole("button", { name: "Confirm Dining out" }).click();
    await announced(page, "Filed Chipotle as Dining out. Next: Amazon, $34.99. Last one.");
    const amazon = page.getByRole("dialog", { name: "Amazon" });
    await expect(amazon.getByText(golden.lastOne)).toBeVisible();
    await amazon.getByRole("button", { name: "Mark reviewed" }).click();
    await announced(page, "Marked Amazon reviewed. All caught up.");
    await expect(page.getByRole("dialog")).toHaveCount(0);
    await expect(page.getByRole("heading", { name: golden.caughtUpTitle })).toBeVisible();
  });
});
