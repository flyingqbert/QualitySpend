import { expect, test, type Page } from "@playwright/test";
import { CHROME_ON_MAC, expectAxeClean, expectNoHorizontalOverflow, mockApi, MODES, signedIn } from "./support";

/**
 * Command palette and `?` help (P5b): light, dark and 150% text at 1280 and 390, axe-clean, no overflow; the palette
 * empty and with a server search, the help. Then, on desktop, what each kind of command does and where focus goes,
 * and the Keyboard shortcuts setting (`?` off, Cmd+K still on). Phones open the palette the same way (a hardware
 * keyboard; Cmd+K); it's a bottom sheet there.
 */

test.use({ userAgent: CHROME_ON_MAC, timezoneId: "America/Chicago" });

async function open(page: Page, path = "/", opts: { colorScheme?: "light" | "dark"; fontScale?: number } = {}) {
  const { colorScheme = "light", fontScale = 1 } = opts;
  await page.clock.setFixedTime(new Date("2026-11-28T21:00:00Z"));
  await page.emulateMedia({ colorScheme, reducedMotion: "reduce" });
  const sent = await mockApi(page);
  await signedIn(page);
  await page.goto(path);
  await expect(page.getByRole("heading", { level: 1 })).toBeVisible();
  if (path === "/") await expect(page.getByRole("heading", { name: "Spent in November" })).toBeVisible();
  if (fontScale !== 1) await page.addStyleTag({ content: `html { font-size: ${fontScale * 100}% !important; }` });
  await page.evaluate(() => document.fonts.ready);
  return sent;
}

const palette = (page: Page) => page.getByRole("dialog", { name: "Jump to" });
const field = (page: Page) => page.getByRole("combobox", { name: "Search screens, actions and transactions" });

async function openPalette(page: Page) {
  await page.keyboard.press("Meta+k");
  await expect(palette(page)).toBeVisible();
  await expect(field(page)).toBeFocused();
}

async function check(page: Page, name: string) {
  await expect(page).toHaveScreenshot(name);
  await expectAxeClean(page);
  await expectNoHorizontalOverflow(page);
}

for (const mode of MODES) {
  test.describe(`palette ${mode.name}`, () => {
    test("empty: screens, actions, themes", async ({ page }, info) => {
      await open(page, "/", mode);
      await openPalette(page);
      await expect(page.getByRole("option", { name: "Add money to Summer trip, $3,000 of $3,000" })).toBeAttached();
      await expect(page.getByRole("option", { name: "Overview" })).toHaveAttribute("aria-selected", "true");
      await check(page, `palette-${info.project.name}-${mode.name}.png`);
    });

    test("a transaction search", async ({ page }, info) => {
      await open(page, "/", mode);
      await openPalette(page);
      await field(page).fill("co");
      await expect(page.getByRole("option", { name: "Costco, Wed, Nov 25 · Groceries, $212.63" })).toBeVisible();
      await expect(page.getByRole("option", { name: "Caribou Coffee, Sat, Nov 21 · Dining out, $6.45" })).toBeVisible();
      await expect(page.getByRole("option", { name: "All transactions matching “co”" })).toBeAttached();
      await check(page, `palette-search-${info.project.name}-${mode.name}.png`);
    });

    test("the shortcut help", async ({ page }, info) => {
      await open(page, "/", mode);
      await page.keyboard.press("?");
      const help = page.getByRole("dialog", { name: "Keyboard shortcuts" });
      await expect(help).toBeVisible();
      await expect(help.getByRole("region", { name: "Everywhere" })).toBeVisible();
      await expect(help.getByRole("region", { name: "Rule editor" })).toBeAttached();
      // The phone project is touch-only (no hover, coarse pointer): a note says these need a keyboard.
      await expect(help.getByText("These need a keyboard.")).toHaveCount(info.project.name === "phone" ? 1 : 0);
      await check(page, `help-${info.project.name}-${mode.name}.png`);
      await page.keyboard.press("Escape");
      await expect(help).toHaveCount(0);
    });
  });
}

test.describe("palette (phone)", () => {
  test.beforeEach(({}, info) => test.skip(info.project.name !== "phone", "the phone layout"));

  test("is a bottom sheet; a tap runs a command", async ({ page }) => {
    await open(page);
    await openPalette(page);
    const box = await palette(page).boundingBox();
    expect(Math.round(box!.y + box!.height)).toBe(844);
    expect(box!.width).toBe(390);
    await page.getByRole("option", { name: "Rules", exact: true }).tap();
    await expect(page.getByRole("heading", { level: 1, name: "Rules" })).toBeVisible();
    await expect(palette(page)).toHaveCount(0);
  });
});

test.describe("palette (desktop)", () => {
  test.beforeEach(({}, info) => test.skip(info.project.name !== "desktop", "the keyboard paths are a desktop affordance"));

  test("Jump to… and ⌘K open it; ⌘K or Esc close it, focus back where it was", async ({ page }) => {
    await open(page);
    const jump = page.getByRole("button", { name: "Jump to…" });
    await expect(jump.locator("kbd")).toHaveText("⌘K");
    await jump.click();
    await expect(field(page)).toBeFocused();
    await expect(field(page)).toHaveAttribute("aria-expanded", "true");
    await page.keyboard.press("Escape");
    await expect(palette(page)).toHaveCount(0);
    await expect(jump).toBeFocused();

    await page.getByRole("button", { name: "Sync now" }).focus();
    await page.keyboard.press("Meta+k");
    await expect(field(page)).toBeFocused();
    await page.keyboard.press("Meta+k");
    await expect(palette(page)).toHaveCount(0);
    await expect(page.getByRole("button", { name: "Sync now" })).toBeFocused();
  });

  test("↓/↑ move the active option; Enter goes to the screen, focus on its main", async ({ page }) => {
    await open(page);
    await openPalette(page);
    await field(page).fill("ru");
    await expect(page.getByRole("option", { name: "Rules", exact: true })).toHaveAttribute("aria-selected", "true");
    await page.keyboard.press("ArrowDown");
    await expect(page.getByRole("option", { name: "Run all rules" })).toHaveAttribute("aria-selected", "true");
    const id = await page.getByRole("option", { name: "Run all rules" }).getAttribute("id");
    await expect(field(page)).toHaveAttribute("aria-activedescendant", id!);
    await page.keyboard.press("ArrowUp");
    await page.keyboard.press("Enter");
    await expect(page).toHaveURL(/\/rules\/$/);
    await expect(page.getByRole("heading", { level: 1, name: "Rules" })).toBeVisible();
    await expect(page.locator("main")).toBeFocused();
  });

  test("a searched transaction opens in Transactions", async ({ page }) => {
    const sent = await open(page);
    await openPalette(page);
    await field(page).pressSequentially("chip");
    await expect(page.getByRole("option", { name: /^Chipotle, Fri, Nov 27/ })).toHaveAttribute("aria-selected", "true");
    expect(sent.filter((r) => r.path === "/v1/transactions" && r.query.get("search")).map((r) => r.query.get("search"))).toEqual(["chip"]);
    await page.keyboard.press("Enter");
    await expect(page).toHaveURL(/\/transactions\/\?q=chip&tx=txn-chipotle$/);
    await expect(page.getByRole("complementary", { name: "Transaction details" }).getByRole("heading", { level: 2, name: "Chipotle" })).toBeVisible();
  });

  test("Add rule opens the rule editor on Rules", async ({ page }) => {
    await open(page);
    await openPalette(page);
    await field(page).fill("add rule");
    await page.keyboard.press("Enter");
    await expect(page.getByRole("dialog", { name: "New rule" })).toBeVisible();
    await expect(page).toHaveURL(/\/rules\/$/);
    // Reload doesn't open it again (it isn't URL state).
    await page.getByRole("dialog", { name: "New rule" }).getByRole("button", { name: "Close" }).click();
    await page.reload();
    await expect(page.getByRole("heading", { level: 1, name: "Rules" })).toBeVisible();
    await expect(page.getByRole("dialog")).toHaveCount(0);
  });

  test("Add money to a goal opens Add money beside that goal", async ({ page }) => {
    await open(page);
    await openPalette(page);
    await field(page).fill("couch");
    await page.keyboard.press("Enter");
    await expect(page.getByRole("dialog", { name: "Add money to Couch" })).toBeVisible();
    await expect(page).toHaveURL(/\/budgets\/\?view=saving&goal=goal-couch$/);
  });

  test("Run all rules and Sync now report in a toast; focus stays where it was", async ({ page }) => {
    const sent = await open(page);
    await page.getByRole("button", { name: "Jump to…" }).click();
    await field(page).fill("run all");
    await page.keyboard.press("Enter");
    await expect(page.getByRole("status").getByText(/^Rules ran\. \d+ transactions? updated\.$/)).toBeVisible();
    expect(sent.filter((r) => r.method === "POST" && r.path === "/v1/rules/apply")).toHaveLength(1);
    await expect(page.getByRole("button", { name: "Jump to…" })).toBeFocused();

    await openPalette(page);
    await field(page).fill("sync");
    await page.keyboard.press("Enter");
    await expect(page.getByRole("status").getByText(/new transactions?\.|up to date/i)).toBeVisible();
    expect(sent.filter((r) => r.method === "POST" && r.path.endsWith("/sync")).length).toBeGreaterThan(0);
  });

  test("a theme applies at once", async ({ page }) => {
    await open(page);
    await openPalette(page);
    await field(page).fill("dark");
    await page.keyboard.press("Enter");
    await expect(page.locator("html")).toHaveAttribute("data-theme", "dark");
    await openPalette(page);
    await expect(page.getByRole("option", { name: "Dark theme, current" })).toBeAttached();
  });

  test("Keyboard shortcuts opens the help", async ({ page }) => {
    await open(page);
    await openPalette(page);
    await field(page).fill("keyboard");
    await expect(page.getByRole("option", { name: "Keyboard shortcuts" }).locator("kbd").first()).toHaveText("?");
    await page.keyboard.press("Enter");
    await expect(page.getByRole("dialog", { name: "Keyboard shortcuts" })).toBeVisible();
  });

  test("?: not while typing or over a dialog; the sidebar's Shortcuts opens it too", async ({ page }) => {
    await open(page, "/transactions/");
    await page.getByRole("searchbox", { name: "Search transactions" }).focus();
    await page.keyboard.press("?");
    await expect(page.getByRole("dialog")).toHaveCount(0);
    await page.getByRole("button", { name: "Shortcuts" }).click();
    await expect(page.getByRole("dialog", { name: "Keyboard shortcuts" })).toBeVisible();
    await page.keyboard.press("?");
    await expect(page.getByRole("dialog")).toHaveCount(1);
    await page.keyboard.press("Escape");
    await expect(page.getByRole("button", { name: "Shortcuts" })).toBeFocused();
  });

  test("Keyboard shortcuts off: ? and the hints go, ⌘K stays", async ({ page }) => {
    await open(page, "/accounts/");
    await page.getByRole("switch", { name: "Keyboard shortcuts" }).click();
    await expect(page.getByRole("switch", { name: "Keyboard shortcuts" })).not.toBeChecked();
    await expect(page.getByRole("button", { name: "Shortcuts" })).toHaveCount(0);
    await page.locator("main").focus();
    await page.keyboard.press("?");
    await expect(page.getByRole("dialog")).toHaveCount(0);
    await openPalette(page);
    await field(page).fill("keyboard");
    await expect(page.getByRole("option", { name: "Keyboard shortcuts" }).locator("kbd")).toHaveCount(1); // only the Enter cap
    await page.keyboard.press("Enter");
    const help = page.getByRole("dialog", { name: "Keyboard shortcuts" });
    await expect(help.getByText("Single-key shortcuts are off. Turn them on in Accounts › Keyboard shortcuts.")).toBeVisible();
  });
});
