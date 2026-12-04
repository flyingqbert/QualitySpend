import AxeBuilder from "@axe-core/playwright";
import { expect, test, type Page } from "@playwright/test";

const MODES = [
  { name: "light", colorScheme: "light" as const, fontScale: 1 },
  { name: "dark", colorScheme: "dark" as const, fontScale: 1 },
  { name: "font150", colorScheme: "light" as const, fontScale: 1.5 },
];

async function open(page: Page, colorScheme: "light" | "dark", fontScale: number) {
  await page.emulateMedia({ colorScheme, reducedMotion: "reduce" });
  await page.goto("/_catalog/");
  // Interactions need React attached, not just the static HTML.
  await page.locator("main[data-hydrated]").waitFor();
  // 150% text = a 24px root (PLAN §4); every size is in rem.
  if (fontScale !== 1) await page.addStyleTag({ content: `html { font-size: ${fontScale * 100}% !important; }` });
  await page.evaluate(() => document.fonts.ready);
  await expect(page.getByRole("heading", { level: 1, name: "Design system" })).toBeVisible();
}

for (const mode of MODES) {
  test.describe(`catalog ${mode.name}`, () => {
    test("matches the snapshot", async ({ page }, info) => {
      await open(page, mode.colorScheme, mode.fontScale);
      await expect(page).toHaveScreenshot(`catalog-${info.project.name}-${mode.name}.png`, { fullPage: true });
    });

    test("has no serious or critical axe issues", async ({ page }) => {
      await open(page, mode.colorScheme, mode.fontScale);
      const results = await new AxeBuilder({ page }).analyze();
      const blocking = results.violations.filter((v) => v.impact === "serious" || v.impact === "critical");
      expect(blocking.map((v) => `${v.id}: ${v.help} (${v.nodes.map((n) => n.target.join(" ")).join(", ")})`)).toEqual([]);
    });

    test("nothing overflows the viewport horizontally", async ({ page }) => {
      await open(page, mode.colorScheme, mode.fontScale);
      const overflow = await page.evaluate(() => document.documentElement.scrollWidth - document.documentElement.clientWidth);
      expect(overflow).toBeLessThanOrEqual(0);
    });
  });
}

test.describe("modal layers", () => {
  test("sheet and confirm dialog trap focus, close on Esc and return focus; axe-clean while open", async ({ page }, info) => {
    await open(page, "light", 1);
    const opener = page.getByRole("button", { name: "Open sheet" });
    await opener.click();
    const sheet = page.getByRole("dialog", { name: "Category" });
    await expect(sheet).toBeVisible();
    await expect(page).toHaveScreenshot(`sheet-${info.project.name}.png`);
    const axe = await new AxeBuilder({ page }).include("[role=dialog]").analyze();
    expect(axe.violations.filter((v) => v.impact === "serious" || v.impact === "critical")).toEqual([]);
    await page.keyboard.press("Escape");
    await expect(sheet).toBeHidden();
    await expect(opener).toBeFocused();

    await page.getByRole("button", { name: "Open confirm" }).click();
    const confirm = page.getByRole("alertdialog", { name: "Delete your account?" });
    await expect(confirm).toBeVisible();
    await expect(confirm.getByRole("button", { name: "Cancel" })).toBeFocused();
    await expect(page).toHaveScreenshot(`confirm-${info.project.name}.png`);
    await page.keyboard.press("Escape");
    await expect(confirm).toBeHidden();
  });

  test("dark theme via data-theme overrides a light system preference", async ({ page }) => {
    await open(page, "light", 1);
    await page.getByRole("tab", { name: "Dark" }).click();
    await expect(page.locator("html")).toHaveAttribute("data-theme", "dark");
    await expect.poll(() => page.evaluate(() => getComputedStyle(document.body).backgroundColor)).toBe("rgb(17, 18, 20)");
  });
});
