import { expect, test, type Page } from "@playwright/test";
import golden from "../test/golden/upcoming.json" with { type: "json" };
import { CHROME_ON_MAC, expectAxeClean, expectElementScreenshot, expectNoHorizontalOverflow, expectPageScreenshot, mockApi, MODES, signedIn } from "./support";

/**
 * Upcoming (design/upcoming-expenses/plan.md §3, §4, §9): Overview's card, the `/upcoming/` page and the series panel
 * (a bottom sheet on phones) in light, dark and 150% text at 1280 and 390, axe-clean, no overflow. Every run is on a
 * fixed day, the fixture's Sat, Nov 28, 2026 (frozen clock + mocked API), so the goldens never move with the date.
 * Then Not recurring with Undo, Bring back, the keyboard path, and the refetch when the local date changes.
 */

test.use({ userAgent: CHROME_ON_MAC, timezoneId: "America/Chicago" });

type MockOptions = NonNullable<Parameters<typeof mockApi>[1]>;
const TODAY = "2026-11-28T21:00:00Z";
const TOMORROW = "2026-11-29T21:00:00Z";
const sample = golden.sample;
const cardRows = golden.views.cards.find((c) => c.name === "fresh")!.card!.rows;
const BOOM = { status: 500, body: { code: "internal", message: "Boom", field: null } };

async function open(
  page: Page,
  path: string,
  opts: { colorScheme?: "light" | "dark"; fontScale?: number; override?: MockOptions["override"]; upcoming?: MockOptions["upcoming"]; ready?: (page: Page) => Promise<void> } = {},
) {
  const { colorScheme = "light", fontScale = 1, override, upcoming = "sample", ready } = opts;
  await page.clock.setFixedTime(new Date(TODAY));
  await page.emulateMedia({ colorScheme, reducedMotion: "reduce" });
  const sent = await mockApi(page, { override, upcoming });
  await signedIn(page);
  await page.goto(path);
  await (ready ? ready(page) : expect(page.getByRole("heading", { level: 1, name: path === "/" ? "Overview" : "Upcoming" })).toBeVisible());
  if (fontScale !== 1) await page.addStyleTag({ content: `html { font-size: ${fontScale * 100}% !important; }` });
  await page.evaluate(() => document.fonts.ready);
  return sent;
}

const card = (page: Page) => page.getByRole("region", { name: "Upcoming" });
const sheet = (page: Page, name: string) => page.getByRole("dialog", { name });
const cardReady = (p: Page) => expect(card(p).getByRole("button", { name: cardRows[0]!.accessibilityText })).toBeVisible();
/** The local date moves to Sunday and the tab comes back (the midnight timer's and `visibilitychange`'s check). */
async function nextDay(page: Page) {
  await page.clock.setFixedTime(new Date(TOMORROW));
  await page.evaluate(() => document.dispatchEvent(new Event("visibilitychange")));
}

for (const mode of MODES) {
  test.describe(`upcoming ${mode.name}`, () => {
    test("Overview's card: the total, Late first, 4 rows, between Top categories and Saving; matches the snapshots, axe-clean", async ({ page }, info) => {
      await open(page, "/", { ...mode, ready: cardReady });
      const c = card(page);
      await expect(c.getByText(sample.totalText!)).toBeVisible();
      await expect(c.getByRole("listitem")).toHaveCount(4);
      for (const [i, r] of cardRows.entries()) await expect(c.getByRole("listitem").nth(i).getByRole("button")).toHaveAccessibleName(r.accessibilityText);
      await expect(c.getByText(cardRows[0]!.subtitle)).toBeVisible();
      await expect(c.getByRole("link", { name: "See all upcoming charges" })).toHaveAttribute("href", "/upcoming/");
      // Card order (the DOM's, which is also the reading order): Top categories → Upcoming → Saving; Retirement stays on the account card.
      const order = await page.locator("main h2, main [role='group'][aria-label='Bank sync status'], main a[href='/retirement/']").evaluateAll((els) =>
        els.map((e) => (e.getAttribute("aria-label") === "Bank sync status" ? "account" : e.tagName === "A" ? "retirement" : e.textContent)),
      );
      const at = (name: string) => order.findIndex((o) => o === name);
      expect(at("Top categories")).toBeLessThan(at("Upcoming"));
      expect(at("Upcoming")).toBeLessThan(at("Saving"));
      expect(at("retirement") + 1).toBe(at("account"));
      await expectElementScreenshot(page, c, `upcoming-card-${info.project.name}-${mode.name}.png`);
      await expectPageScreenshot(page, `upcoming-overview-${info.project.name}-${mode.name}.png`);
      await expectAxeClean(page);
      await expectNoHorizontalOverflow(page);
    });

    test("card, nothing due in 30 days: the Late row and the empty line; matches the snapshot", async ({ page }, info) => {
      const list = golden.views.lists.nothingDue;
      await open(page, "/", {
        ...mode,
        override: (method, path) => (method === "GET" && path === "/v1/upcoming" ? { status: 200, body: list } : undefined),
        ready: (p) => expect(card(p).getByText("Nothing due in the next 30 days.")).toBeVisible(),
      });
      await expect(card(page).getByRole("listitem")).toHaveCount(1);
      await expectElementScreenshot(page, card(page), `upcoming-card-nothing-due-${info.project.name}-${mode.name}.png`);
      await expectAxeClean(page);
      await expectNoHorizontalOverflow(page);
    });

    test("card, load error: the header, the read message and Try again; matches the snapshot", async ({ page }, info) => {
      await open(page, "/", {
        ...mode,
        override: (method, path) => (method === "GET" && path === "/v1/upcoming" ? BOOM : undefined),
        ready: (p) => expect(card(p).getByRole("button", { name: "Try loading upcoming charges again" })).toBeVisible(),
      });
      await expect(card(page).getByRole("listitem")).toHaveCount(0);
      await expectElementScreenshot(page, card(page), `upcoming-card-error-${info.project.name}-${mode.name}.png`);
      await expectAxeClean(page);
    });

    test("the Upcoming page: Late, Next 30 days with its total, Later, Date unknown, the hidden merchants; matches the snapshot", async ({ page }, info) => {
      await open(page, "/upcoming/", { ...mode, ready: (p) => expect(p.getByRole("heading", { level: 2, name: sample.sections[1]!.title })).toBeVisible() });
      await expect(page.getByRole("heading", { level: 2 })).toHaveText([...sample.sections.map((s) => s.title)]);
      const hidden = page.getByRole("button", { name: "Not recurring, 2 merchants hidden" });
      await hidden.click();
      await expect(hidden).toHaveAttribute("aria-expanded", "true");
      await expect(page.getByRole("button", { name: "Bring back Venmo" })).toBeVisible();
      await expect(page.getByText(golden.constants.INFO_NOTE)).toBeVisible();
      // Back and Sync now share one line (phones: Sync now is an icon button).
      const back = await page.getByRole("link", { name: "Back to Overview" }).boundingBox();
      const syncNow = await page.getByRole("button", { name: "Sync now" }).boundingBox();
      expect(Math.abs(back!.y + back!.height / 2 - (syncNow!.y + syncNow!.height / 2))).toBeLessThan(4);
      // No hover, and the page at its top (the sticky sidebar draws where the page was scrolled).
      await page.mouse.move(0, 0);
      await page.evaluate(() => window.scrollTo(0, 0));
      await expectPageScreenshot(page, `upcoming-page-${info.project.name}-${mode.name}.png`);
      await expectAxeClean(page);
      await expectNoHorizontalOverflow(page);
    });

    test("the page with nothing recurring: the empty state; matches the snapshot", async ({ page }, info) => {
      await open(page, "/upcoming/", { ...mode, upcoming: "empty", ready: (p) => expect(p.getByRole("heading", { name: golden.constants.EMPTY_TITLE })).toBeVisible() });
      await expect(page.getByText(golden.constants.INFO_NOTE)).toHaveCount(0);
      await expectPageScreenshot(page, `upcoming-page-empty-${info.project.name}-${mode.name}.png`);
      await expectAxeClean(page);
      await expectNoHorizontalOverflow(page);
    });

    test("the page, load error: the error state with Try again; matches the snapshot", async ({ page }, info) => {
      await open(page, "/upcoming/", {
        ...mode,
        override: (method, path) => (method === "GET" && path === "/v1/upcoming" ? BOOM : undefined),
        ready: (p) => expect(p.getByRole("button", { name: "Try again" })).toBeVisible(),
      });
      await expectPageScreenshot(page, `upcoming-page-error-${info.project.name}-${mode.name}.png`);
      await expectAxeClean(page);
      await expectNoHorizontalOverflow(page);
    });

    test("the page after midnight with the refetch failing: banner, absolute dates, no total; matches the snapshot", async ({ page }, info) => {
      let fail = false;
      await open(page, "/upcoming/", {
        ...mode,
        override: (method, path) => (fail && method === "GET" && path === "/v1/upcoming" ? BOOM : undefined),
        ready: (p) => expect(p.getByRole("heading", { level: 2, name: sample.sections[1]!.title })).toBeVisible(),
      });
      fail = true;
      await nextDay(page);
      const stale = golden.views.screens.find((s) => s.name === "stale, refetch failed")!.screen;
      await expect(page.getByText("Couldn't load. Try again.")).toBeVisible();
      await expect(page.getByRole("heading", { level: 2, name: "Next 30 days", exact: true })).toBeVisible();
      await expect(page.getByRole("button", { name: stale.sections[1]!.rows[0]!.accessibilityText })).toBeVisible();
      await expect(page.getByText("Tomorrow · Weekly")).toHaveCount(0);
      await expectPageScreenshot(page, `upcoming-page-stale-${info.project.name}-${mode.name}.png`);
      await expectAxeClean(page);
      await expectNoHorizontalOverflow(page);
    });

    test("the series panel, amount varies (Xcel Energy): summary, range note, recent charges, Not recurring; matches the snapshot", async ({ page }, info) => {
      await open(page, "/", { ...mode, ready: cardReady });
      const xcel = sample.items.find((i) => i.item.merchant === "Xcel Energy")!;
      await card(page).getByRole("button", { name: xcel.accessibilityText }).click();
      const s = sheet(page, "Xcel Energy");
      await expect(s.getByText(xcel.sheet.rangeNote!, { exact: true })).toBeVisible();
      await expect(s.getByText(xcel.sheet.accessibilityText)).toBeAttached();
      // Phones show the newest 4, so Not recurring is in reach without scrolling (at normal text size).
      await expect(s.getByRole("list", { name: "Recent charges" }).getByRole("listitem")).toHaveCount(info.project.name === "phone" ? 4 : 6);
      await expect(s.getByRole("button", { name: /^Mark not recurring/ })).toBeVisible();
      if (mode.fontScale === 1) await expect(s.getByRole("button", { name: /^Mark not recurring/ })).toBeInViewport({ ratio: 1 });
      await expectElementScreenshot(page, s, `upcoming-sheet-varies-${info.project.name}-${mode.name}.png`);
      await expectAxeClean(page);
    });

    test("the series panel, late (Spotify): Late, the note on when it leaves the list; matches the snapshot", async ({ page }, info) => {
      await open(page, "/upcoming/", { ...mode, ready: (p) => expect(p.getByRole("heading", { level: 2, name: "Late", exact: true })).toBeVisible() });
      const spotify = sample.items.find((i) => i.item.merchant === "Spotify")!;
      await page.getByRole("button", { name: golden.views.screens[0]!.screen.sections[0]!.rows[0]!.accessibilityText }).click();
      const s = sheet(page, "Spotify");
      await expect(s.getByText(spotify.sheet.lateNote!, { exact: true })).toBeVisible();
      await expect(s.getByRole("list", { name: "Recent charges" }).getByRole("listitem")).toHaveCount(info.project.name === "phone" ? 4 : 6);
      await expectElementScreenshot(page, s, `upcoming-sheet-late-${info.project.name}-${mode.name}.png`);
      await expectAxeClean(page);
    });
  });
}

test.describe("upcoming", () => {
  test("sends the browser's date, and refetches when the local date moves on", async ({ page }) => {
    const sent = await open(page, "/", { ready: cardReady });
    const gets = () => sent.filter((s) => s.method === "GET" && s.path === "/v1/upcoming").map((s) => s.query.get("today"));
    expect(gets()).toEqual(["2026-11-28"]);
    await nextDay(page);
    await expect.poll(() => gets().includes("2026-11-29")).toBe(true);
    // The mock still answers for Saturday: the list stays stale, so no rows and no total, one placeholder row instead.
    await expect(card(page).getByRole("status", { name: "Loading upcoming charges" })).toBeVisible();
    await expect(card(page).getByText(sample.totalText!)).toHaveCount(0);
  });

  test("Not recurring hides the row with an Undo toast; Undo puts it back", async ({ page }) => {
    const sent = await open(page, "/", { ready: cardReady });
    const xcel = cardRows.find((r) => r.merchant === "Xcel Energy")!;
    await card(page).getByRole("button", { name: xcel.accessibilityText }).click();
    await sheet(page, "Xcel Energy").getByRole("button", { name: /^Mark not recurring/ }).click();
    await expect(page.getByRole("dialog")).toHaveCount(0);
    await expect(page.getByText(golden.dismissedMessage)).toBeVisible();
    await expect(card(page).getByRole("button", { name: xcel.accessibilityText })).toHaveCount(0);
    await expect.poll(() => sent.some((s) => s.method === "POST" && s.path === `/v1/upcoming/${xcel.id}/dismiss`)).toBe(true);
    // The server picks the card's rows again: AT&T moves up.
    await expect(card(page).getByRole("listitem")).toHaveCount(4);
    await page.getByRole("button", { name: "Undo" }).click();
    await expect(card(page).getByRole("button", { name: xcel.accessibilityText })).toBeVisible();
    await expect.poll(() => sent.some((s) => s.method === "POST" && s.path === `/v1/upcoming/${xcel.id}/restore`)).toBe(true);
  });

  test("a failed Not recurring puts the row back and says why", async ({ page }) => {
    await open(page, "/upcoming/", {
      override: (method, path) => (method === "POST" && path.endsWith("/dismiss") ? { status: 500, body: { code: "internal", message: "Boom", field: null } } : undefined),
    });
    const netflix = golden.views.screens[0]!.screen.sections[1]!.rows.find((r) => r.merchant === "Netflix")!;
    await page.getByRole("button", { name: netflix.accessibilityText }).click();
    await sheet(page, "Netflix").getByRole("button", { name: /^Mark not recurring/ }).click();
    await expect(page.getByText("Something went wrong. Try again.")).toBeVisible();
    await expect(page.getByRole("button", { name: netflix.accessibilityText })).toBeVisible();
  });

  test("Bring back: the merchant leaves the hidden list, with a toast", async ({ page }) => {
    const sent = await open(page, "/upcoming/");
    await page.getByRole("button", { name: "Not recurring, 2 merchants hidden" }).click();
    await page.getByRole("button", { name: "Bring back Venmo" }).click();
    await expect(page.getByText("Venmo is back in Upcoming.")).toBeVisible();
    await expect(page.getByRole("button", { name: "Not recurring, 1 merchant hidden" })).toBeVisible();
    expect(sent.some((s) => s.method === "POST" && s.path === "/v1/upcoming/s_sampleVenmo0000/restore")).toBe(true);
  });

  test("keyboard: a row opens the panel with Enter, Escape closes it and focus goes back; a charge opens its purchase", async ({ page }) => {
    await open(page, "/upcoming/");
    const netflix = page.getByRole("button", { name: golden.views.screens[0]!.screen.sections[1]!.rows.find((r) => r.merchant === "Netflix")!.accessibilityText });
    await netflix.focus();
    await page.keyboard.press("Enter");
    const s = sheet(page, "Netflix");
    await expect(s).toBeVisible();
    await page.keyboard.press("Escape");
    await expect(s).toHaveCount(0);
    await expect(netflix).toBeFocused();
    await netflix.click();
    await s.getByRole("list", { name: "Recent charges" }).getByRole("listitem").first().click();
    await expect(page).toHaveURL(/\/transactions\/\?tx=txn-s_sampleNetflix00-0$/);
  });

  test("past months show no Upcoming card and don't ask for it", async ({ page }) => {
    const sent = await open(page, "/?month=2026-10", { ready: (p) => expect(p.getByRole("heading", { name: "Spent in October" })).toBeVisible() });
    await expect(card(page)).toHaveCount(0);
    expect(sent.some((s) => s.path === "/v1/upcoming")).toBe(false);
  });
});
