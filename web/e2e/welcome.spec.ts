import { expect, test, type Page } from "@playwright/test";
import golden from "../test/golden/welcome.json" with { type: "json" };
import { CHROME_ON_MAC, expectAxeClean, expectNoHorizontalOverflow, expectPageScreenshot, mockApi, MODES, signedIn } from "./support";

/**
 * Getting started (web, `welcome_web`) and Accounts › Developer options (design/onboarding/plan.md §2, §6, §9): the four
 * pages (owner, member) over Overview and the Developer options screen, light, dark and 150% text at 1280 and 390,
 * axe-clean, no overflow; the words equal :shared's golden; Skip and Esc write `welcome_web` once, a phone's `welcome`
 * keeps it shut, and replays (Accounts › Getting started, Developer options' Show rows) never PUT. The catalog build is
 * a dev build, so Developer options is always on here (the production opt-in is covered in vitest).
 */

test.use({ userAgent: CHROME_ON_MAC, timezoneId: "America/Chicago" });

type MockOptions = NonNullable<Parameters<typeof mockApi>[1]>;
const OWNER = golden.pages.find((c) => c.platform === "web" && c.role === "owner who may join")!.pages;
const MEMBER = golden.pages.find((c) => c.platform === "web" && c.role === "member")!.pages;
const T = golden.text;
const D = golden.devOptions;

async function open(page: Page, path: string, opts: { colorScheme?: "light" | "dark"; fontScale?: number } & Pick<MockOptions, "seenGuides" | "me"> = {}) {
  const { colorScheme = "light", fontScale = 1, ...mock } = opts;
  await page.clock.setFixedTime(new Date("2026-11-28T21:00:00Z"));
  await page.emulateMedia({ colorScheme, reducedMotion: "reduce" });
  const sent = await mockApi(page, mock);
  await signedIn(page);
  if (fontScale !== 1) {
    // From the first paint, so the sheet sizes itself at 150% once.
    await page.addInitScript((css) => {
      const sheet = new CSSStyleSheet();
      sheet.replaceSync(css);
      document.adoptedStyleSheets = [sheet];
    }, `html { font-size: ${fontScale * 100}% !important; }`);
  }
  await page.goto(path);
  await page.evaluate(() => document.fonts.ready);
  return sent;
}

const dialog = (page: Page) => page.getByRole("dialog", { name: T.title });
const puts = (sent: Awaited<ReturnType<typeof mockApi>>) => sent.filter((s) => s.method === "PUT" && s.path.startsWith("/v1/me/guides/")).map((s) => s.path);

/** Next to page [to] (1-based), past Next's 300 ms rest after each page change. */
async function goTo(page: Page, to: number) {
  for (let n = 1; n < to; n++) {
    await expect(page.getByText(`${n} of 4`, { exact: true })).toBeVisible();
    await expect(async () => {
      await page.getByRole("button", { name: T.next }).click();
      await expect(page.getByText(`${n + 1} of 4`, { exact: true })).toBeVisible({ timeout: 100 });
    }).toPass();
  }
}

async function settled(page: Page) {
  await page.mouse.move(0, 0);
  await page.waitForFunction(() => document.getAnimations().every((a) => a.playState !== "running"));
}

for (const mode of MODES) {
  test.describe(`getting started ${mode.name}`, () => {
    for (const [i, p] of OWNER.entries()) {
      test(`page ${i + 1} (owner) matches the snapshot, is axe-clean and doesn't overflow`, async ({ page }, info) => {
        await open(page, "/", { ...mode, seenGuides: [] });
        await expect(dialog(page)).toBeVisible();
        await goTo(page, i + 1);
        await expect(dialog(page).getByRole("heading", { name: p.title })).toBeVisible();
        await expect(dialog(page).getByText(p.text)).toBeVisible();
        if (p.helper) await expect(dialog(page).getByText(p.helper)).toBeVisible();
        if (i < OWNER.length - 1) await expect(dialog(page).getByRole("button", { name: T.skipSpoken })).toHaveText(T.skip);
        else {
          await expect(dialog(page).getByRole("button", { name: T.closeSpoken })).toBeVisible();
          await expect(dialog(page).getByRole("button", { name: T.gotIt })).toBeVisible();
        }
        await settled(page);
        await expectPageScreenshot(page, `welcome-${i + 1}-${info.project.name}-${mode.name}.png`, { fullPage: false });
        await expectAxeClean(page);
        await expectNoHorizontalOverflow(page);
      });
    }

    test("page 1 (member) names the owner and matches the snapshot", async ({ page }, info) => {
      await open(page, "/", { ...mode, seenGuides: [], me: "member" });
      await expect(dialog(page).getByRole("heading", { name: MEMBER[0]!.title })).toBeVisible();
      await settled(page);
      await expectPageScreenshot(page, `welcome-member-${info.project.name}-${mode.name}.png`, { fullPage: false });
      await expectAxeClean(page);
    });

    test("Developer options (dev build) matches the snapshot, is axe-clean and doesn't overflow", async ({ page }, info) => {
      await open(page, "/accounts/developer/", { ...mode });
      await expect(page.getByRole("heading", { level: 1, name: D.title })).toBeVisible();
      await expect(page.getByRole("button", { name: D.showWelcome })).toBeVisible();
      await expect(page.getByRole("button", { name: "Remove all transactions…" })).toBeVisible();
      // Dev builds have no Show developer options switch.
      await expect(page.getByRole("switch", { name: D.showSwitch })).toHaveCount(0);
      await expectPageScreenshot(page, `developer-options-${info.project.name}-${mode.name}.png`);
      await expectAxeClean(page);
      await expectNoHorizontalOverflow(page);
    });
  });
}

test.describe("getting started", () => {
  test("opens by itself; Skip closes it and writes welcome_web once; it doesn't open again", async ({ page }) => {
    const sent = await open(page, "/", { seenGuides: [] });
    await expect(dialog(page)).toBeVisible();
    await expect(page.getByText("1 of 4", { exact: true })).toBeVisible();
    await page.getByRole("button", { name: T.skipSpoken }).click();
    await expect(dialog(page)).toHaveCount(0);
    await expect.poll(() => puts(sent)).toEqual(["/v1/me/guides/welcome_web"]);
    // Pending until the server said yes.
    await expect.poll(() => page.evaluate(() => localStorage.getItem("pending_guides_user-matt"))).toBe("[]");
    await page.reload();
    await expect(page.getByRole("heading", { level: 1 })).toBeVisible();
    await expect(dialog(page)).toHaveCount(0);
    expect(puts(sent)).toHaveLength(1);
  });

  test("page 4 opening writes it; Esc there doesn't write again", async ({ page }) => {
    const sent = await open(page, "/", { seenGuides: [] });
    await goTo(page, 4);
    await expect.poll(() => puts(sent)).toEqual(["/v1/me/guides/welcome_web"]);
    await page.keyboard.press("Escape");
    await expect(dialog(page)).toHaveCount(0);
    expect(puts(sent)).toHaveLength(1);
  });

  test("a phone's welcome keeps it shut on the web", async ({ page }) => {
    const sent = await open(page, "/", { seenGuides: ["welcome"] });
    await expect(page.getByRole("heading", { level: 1 })).toBeVisible();
    await expect(dialog(page)).toHaveCount(0);
    expect(puts(sent)).toEqual([]);
  });

  test("Accounts › Getting started replays it from page 1 without a PUT", async ({ page }) => {
    const sent = await open(page, "/accounts/", { seenGuides: ["welcome_web"] });
    await page.getByRole("button", { name: T.title }).click();
    await expect(page.getByText("1 of 4", { exact: true })).toBeVisible();
    await goTo(page, 4);
    // Got it rests for 300ms after the page change, as Next.
    await expect(async () => {
      await page.getByRole("button", { name: T.gotIt }).click({ timeout: 100 });
      await expect(dialog(page)).toHaveCount(0, { timeout: 100 });
    }).toPass();
    expect(puts(sent)).toEqual([]);
  });

  test("Developer options: Accounts' row opens it; both Show rows replay without a PUT", async ({ page }) => {
    const sent = await open(page, "/accounts/", { seenGuides: ["bills", "welcome_web"] });
    await page.getByRole("link", { name: D.title }).click();
    await expect(page.getByRole("heading", { level: 1, name: D.title })).toBeVisible();
    await page.getByRole("button", { name: D.showWelcome }).click();
    await expect(dialog(page)).toBeVisible();
    await page.keyboard.press("Escape");
    await expect(dialog(page)).toHaveCount(0);
    await page.getByRole("button", { name: D.showBillsGuide }).click();
    await expect(page.getByRole("dialog", { name: "How to use Bills" })).toBeVisible();
    await page.keyboard.press("Escape");
    await expect(page.getByRole("dialog")).toHaveCount(0);
    expect(puts(sent)).toEqual([]);
  });
});
