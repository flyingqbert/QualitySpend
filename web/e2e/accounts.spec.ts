import { expect, test, type Page } from "@playwright/test";
import golden from "../test/golden/accounts.json" with { type: "json" };
import fixture from "../test/fixtures/connections.json" with { type: "json" };
import errors from "../test/golden/errors.json" with { type: "json" };
import {
  CHROME_ON_MAC,
  expectAxeClean,
  expectElementScreenshot,
  expectNoHorizontalOverflow,
  expectPageScreenshot,
  logoBanks,
  mockApi,
  mockPlaid,
  MODES,
  PLAID_ERROR,
  PLAID_SCRIPT,
  plaidSessions,
  signedIn,
  storedLinkTokens,
  type Conn,
  type PlaidMode,
} from "./support";

/**
 * Accounts (P2 part a): connections with Sync now / Fix, Plaid web Link (mocked `window.Plaid`, no network to Plaid),
 * the OAuth return, Manage Plaid accounts and account settings. Light, dark and 150% text at 1280 and 390, axe-clean,
 * no overflow.
 */

test.use({ userAgent: CHROME_ON_MAC, timezoneId: "America/Chicago" });

type MockOptions = NonNullable<Parameters<typeof mockApi>[1]>;

async function open(
  page: Page,
  opts: { colorScheme?: "light" | "dark"; fontScale?: number; plaid?: PlaidMode; path?: string; banksExpanded?: boolean } & Pick<
    MockOptions,
    "override" | "connections" | "delayMs" | "me"
  > = {},
) {
  const { colorScheme = "light", fontScale = 1, plaid = "success", path = "/accounts/", banksExpanded = false, ...mock } = opts;
  await page.clock.setFixedTime(new Date("2026-11-28T21:00:00Z"));
  await page.emulateMedia({ colorScheme, reducedMotion: "reduce" });
  const sent = await mockApi(page, mock);
  const cdn = await mockPlaid(page, plaid);
  await signedIn(page);
  // 2+ banks: the summary opened on this browser before (BanksExpandedStore), so each bank's card shows.
  if (banksExpanded) await page.addInitScript(() => localStorage.setItem("banks_expanded", JSON.stringify(["accounts"])));
  await page.goto(path);
  if (path === "/accounts/") await expect(page.getByRole("heading", { level: 1, name: "Accounts" })).toBeVisible();
  if (fontScale !== 1) await page.addStyleTag({ content: `html { font-size: ${fontScale * 100}% !important; }` });
  await page.evaluate(() => document.fonts.ready);
  return { sent, cdn };
}

/** The AppError words :shared gives a server answer (null code = offline). */
function errorWords(code: string | null): { message: string; readMessage: string } {
  if (code === null) return errors.offline;
  return errors.cases.find((c) => c.code === code)!.expected;
}

const visa = golden.accounts.find((a) => a.account.id === "acc-bcu-4417")!;
const checking = golden.accounts.find((a) => a.account.id === "acc-sample-0000")!;

/** The fixture with checking's Low balance level at [cents]. */
const withLowBalance = (l: Conn[], cents: number): Conn[] =>
  l.map((c) => ({ ...c, accounts: c.accounts.map((a) => (a.id === "acc-sample-0000" ? { ...a, lowBalanceCents: cents } : a)) }));

/** The fixture with the BCU card's fields changed. */
const withCard = (l: Conn[], change: Partial<Conn["accounts"][number]>): Conn[] =>
  l.map((c) => ({ ...c, accounts: c.accounts.map((a) => (a.id === "acc-bcu-4417" ? { ...a, ...change } : a)) }));

/** Banks loaded: the summary header (2+ banks) or the one bank's card. */
async function loaded(page: Page) {
  await expect(page.getByRole("button", { name: /^\d banks connected\./ }).or(page.getByRole("heading", { level: 3, name: "BCU Visa Signature ••4417" })).first()).toBeVisible();
  await expect(page.getByText("This device · active now")).toBeVisible();
}

for (const mode of MODES) {
  test.describe(`accounts ${mode.name}`, () => {
    test("Accounts matches the snapshot, is axe-clean and doesn't overflow", async ({ page }, info) => {
      await open(page, mode);
      await loaded(page);
      // 2 banks, 1 needing re-auth, collapsed: the summary and the pinned row with its Fix.
      await expect(page.getByRole("button", { name: "2 banks connected. 1 of 2 needs attention, synced 2 min ago" })).toBeVisible();
      await expect(page.getByText("Needs re-auth · syncing paused")).toBeVisible();
      await expect(page.getByText(golden.words.active[2]!.summary)).toBeVisible();
      await expect(page.getByRole("button", { name: checking.accessibilityLabel })).toBeVisible();
      // Account group headers are h3s inside "Accounts in QualitySpend" (h2).
      await expect(page.getByRole("heading", { level: 3, name: /Cards and loans/ })).toBeVisible();
      await expectPageScreenshot(page, `accounts-${info.project.name}-${mode.name}.png`);
      await expectAxeClean(page);
      await expectNoHorizontalOverflow(page);
    });

    test("account groups: a card each, two open and one closed, then Manage; matches the snapshot, axe-clean, no overflow", async ({ page }, info) => {
      const section = await openGroups(page, mode);
      await expectElementScreenshot(page, section, `accounts-groups-${info.project.name}-${mode.name}.png`);
      await expectAxeClean(page);
      await expectNoHorizontalOverflow(page);
    });

    test("banks summary expanded: every bank's card, re-auth first; matches the snapshot, axe-clean, no overflow", async ({ page }, info) => {
      await open(page, { ...mode, banksExpanded: true });
      const toggle = page.getByRole("button", { name: /^2 banks connected\./ });
      await expect(toggle).toHaveAttribute("aria-expanded", "true");
      await expect(page.getByRole("button", { name: "Sync now: check BCU Visa Signature ••4417 for new transactions" })).toBeVisible();
      await expect(page.getByText("Needs re-auth · syncing paused")).toHaveCount(0);
      await expectElementScreenshot(page, page.getByRole("region", { name: "Banks" }), `accounts-banks-expanded-${info.project.name}-${mode.name}.png`);
      await expectAxeClean(page);
      await expectNoHorizontalOverflow(page);
    });

    test("bank logos, expanded: re-auth keeps the warning tile, a brand plate, a pale plate, no logo (today's tile)", async ({ page }, info) => {
      await open(page, { ...mode, banksExpanded: true, connections: () => logoBanks(golden.banksSummary.cases, "#FBFAF9") });
      const bodies = page.locator("#banks-list-accounts article");
      await expect(bodies).toHaveCount(4);
      await expect(bodies.nth(0).locator("[data-bank-logo]")).toHaveCount(0);
      await expect(bodies.nth(0).locator("img")).toHaveCount(0);
      await expect(page.locator('#banks-list-accounts [data-bank-logo="loaded"]')).toHaveCount(2);
      await expect(page.locator('#banks-list-accounts [data-bank-logo="none"]')).toHaveCount(1);
      await expectElementScreenshot(page, page.getByRole("region", { name: "Banks" }), `accounts-banks-logos-${info.project.name}-${mode.name}.png`);
      await expectAxeClean(page);
      await expectNoHorizontalOverflow(page);
    });

    test("banks summary, 3 banks all fine (collapsed): matches the snapshot and is axe-clean", async ({ page }, info) => {
      const fine = golden.banksSummary.cases.find((c) => c.name === "three fine")!;
      await open(page, { ...mode, connections: () => structuredClone(fine.connections) as Conn[] });
      await expect(page.getByRole("button", { name: fine.summary!.accessibilityLabel })).toHaveAttribute("aria-expanded", "false");
      await expect(page.getByRole("button", { name: /^Sync now/ })).toHaveCount(0);
      await expectElementScreenshot(page, page.getByRole("region", { name: "Banks" }), `accounts-banks-fine-${info.project.name}-${mode.name}.png`);
      await expectAxeClean(page);
      await expectNoHorizontalOverflow(page);
    });

    test("banks summary, member with 2 of 3 to fix: no Fix, the plural note; matches the snapshot", async ({ page }, info) => {
      const c = golden.banksSummary.cases.find((x) => x.name === "2 of 3 re-auth, member")!;
      await open(page, { ...mode, me: "member", connections: () => structuredClone(c.connections) as Conn[] });
      await expect(page.getByText("Matt can reconnect them in Accounts.")).toBeVisible();
      await expect(page.getByRole("button", { name: /^Fix/ })).toHaveCount(0);
      await expectElementScreenshot(page, page.getByRole("region", { name: "Banks" }), `accounts-banks-member-${info.project.name}-${mode.name}.png`);
      await expectAxeClean(page);
      await expectNoHorizontalOverflow(page);
    });

    test("account settings with Free to spend match the snapshot and are axe-clean", async ({ page }, info) => {
      await open(page, mode);
      await page.getByRole("button", { name: checking.accessibilityLabel }).click();
      const panel = page.getByRole("dialog", { name: "Checking ••0000" });
      await expect(panel.getByText(checking.breakdown!.accessibilityText)).toBeAttached();
      await expect(panel.getByRole("switch", { name: "Count in Overview & budgets" })).toBeChecked();
      // The dialog alone: where the page behind it scrolled to (to reach the opener) isn't part of it.
      await expect(panel).toHaveScreenshot(`accounts-settings-${info.project.name}-${mode.name}.png`);
      await expectAxeClean(page);
    });

    test("Hide balances: masked rows with one peeked match the snapshot, are axe-clean and don't overflow", async ({ page }, info) => {
      await page.addInitScript(() => localStorage.setItem("hide_balances", "true"));
      await open(page, mode);
      await loaded(page);
      await expect(page.getByRole("switch", { name: "Hide balances" })).toBeChecked();
      await expect(page.getByRole("button", { name: visa.hidden.accessibilityLabel })).toBeVisible();
      await page.getByRole("button", { name: "Show balance for Checking ••0000" }).click();
      await expect(page.getByRole("button", { name: checking.accessibilityLabel })).toBeVisible();
      await expect(page.getByRole("button", { name: "Hide balance for Checking ••0000" })).toBeVisible();
      await expect(page.getByRole("dialog")).toHaveCount(0);
      await page.mouse.move(0, 0);
      // The Eye can sit at the fold: whether its click scrolled moves the sticky sidebar, so shoot from the top.
      await page.evaluate(() => window.scrollTo(0, 0));
      await expectPageScreenshot(page, `accounts-hidden-${info.project.name}-${mode.name}.png`);
      await expectAxeClean(page);
      await expectNoHorizontalOverflow(page);
    });

    test("Hide balances: account settings show a masked breakdown with its Eye", async ({ page }, info) => {
      await page.addInitScript(() => localStorage.setItem("hide_balances", "true"));
      await open(page, mode);
      await page.getByRole("button", { name: checking.hidden.accessibilityLabel }).click();
      const panel = page.getByRole("dialog", { name: "Checking ••0000" });
      await expect(panel.getByText(checking.hidden.breakdown!.accessibilityText)).toBeAttached();
      await expect(panel.getByRole("button", { name: "Show amounts" })).toBeVisible();
      await expect(panel).toHaveScreenshot(`accounts-settings-hidden-${info.project.name}-${mode.name}.png`);
      await expectAxeClean(page);
    });

    test("a card's settings (credit limit) match the snapshot and are axe-clean", async ({ page }, info) => {
      await open(page, mode);
      await page.getByRole("button", { name: visa.accessibilityLabel }).click();
      const panel = page.getByRole("dialog", { name: "BCU Visa Signature ••4417" });
      await expect(panel.getByText(visa.creditLimitHelp)).toBeVisible();
      // The dialog alone: where the page behind it scrolled to (to reach the opener) isn't part of it.
      await expect(panel).toHaveScreenshot(`accounts-card-settings-${info.project.name}-${mode.name}.png`);
      await expectAxeClean(page);
    });

    test("balance alerts: checking below $500 (switch) matches the snapshot and is axe-clean", async ({ page }, info) => {
      await open(page, { ...mode, connections: (l: Conn[]) => withLowBalance(l, 50_000) });
      await page.getByRole("button", { name: checking.accessibilityLabel }).click();
      const panel = page.getByRole("dialog", { name: "Checking ••0000" });
      const sw = panel.getByRole("switch", { name: /^Low balance alert/ });
      await expect(sw).toBeChecked();
      await expect(panel.getByText("When a sync brings it below $500.")).toBeVisible();
      await sw.scrollIntoViewIfNeeded();
      await expect(panel).toHaveScreenshot(`accounts-alert-low-on-${info.project.name}-${mode.name}.png`);
      await expectAxeClean(page);
    });

    test("balance alerts: a card without a limit shows the helper line (snapshot)", async ({ page }, info) => {
      await open(page, { ...mode, connections: (l: Conn[]) => l.map((c) => ({ ...c, accounts: c.accounts.map((a) => (a.type === "credit" ? { ...a, creditLimitCents: null } : a)) })) });
      await page.getByRole("button", { name: /^BCU Visa Signature ••4417, credit card/ }).click();
      const panel = page.getByRole("dialog", { name: "BCU Visa Signature ••4417" });
      await expect(panel.getByText("Add a credit limit to get a near-limit alert.")).toBeVisible();
      await expect(panel).toHaveScreenshot(`accounts-alert-no-limit-${info.project.name}-${mode.name}.png`);
      await expectAxeClean(page);
    });

    test("balance alerts: a card's alert off (switch only) matches the snapshot and is axe-clean", async ({ page }, info) => {
      await open(page, { ...mode, connections: (l: Conn[]) => withCard(l, { creditAlertLeftCents: null }) });
      await page.getByRole("button", { name: /^BCU Visa Signature ••4417, credit card/ }).click();
      const panel = page.getByRole("dialog", { name: "BCU Visa Signature ••4417" });
      const sw = panel.getByRole("switch", { name: /^Near-limit alert/ });
      await expect(sw).not.toBeChecked();
      await expect(panel.getByRole("textbox", { name: "Credit left at or below" })).toHaveCount(0);
      await sw.scrollIntoViewIfNeeded();
      await expect(panel).toHaveScreenshot(`accounts-alert-card-off-${info.project.name}-${mode.name}.png`);
      await expectAxeClean(page);
    });

    test("balance alerts: a card's alert paused under a lowered limit matches the snapshot and is axe-clean", async ({ page }, info) => {
      await open(page, { ...mode, connections: (l: Conn[]) => withCard(l, { creditLimitCents: 40_000 }) });
      await page.getByRole("button", { name: /^BCU Visa Signature ••4417, credit card/ }).click();
      const panel = page.getByRole("dialog", { name: "BCU Visa Signature ••4417" });
      await expect(panel.getByText("Paused: the amount isn't less than the $400.00 limit.")).toBeVisible();
      const field = panel.getByRole("textbox", { name: "Credit left at or below" });
      await expect(field).not.toHaveAttribute("aria-invalid");
      await field.scrollIntoViewIfNeeded();
      await expect(panel).toHaveScreenshot(`accounts-alert-card-paused-${info.project.name}-${mode.name}.png`);
      await expectAxeClean(page);
    });

    test("balance alerts: an amount over the limit shows its field error (snapshot, axe-clean)", async ({ page }, info) => {
      await open(page, mode);
      await page.getByRole("button", { name: visa.accessibilityLabel }).click();
      const panel = page.getByRole("dialog", { name: "BCU Visa Signature ••4417" });
      const field = panel.getByRole("textbox", { name: "Credit left at or below" });
      await field.fill("6,000");
      await field.press("Enter");
      const error = panel.getByText("Enter an amount less than the $5,000.00 limit.");
      await expect(error).toBeVisible();
      await field.blur();
      await error.scrollIntoViewIfNeeded();
      await expect(panel).toHaveScreenshot(`accounts-alert-error-limit-${info.project.name}-${mode.name}.png`);
      await expectAxeClean(page);
    });

    test("balance alerts: checking's amount cleared shows its field error (snapshot)", async ({ page }, info) => {
      await open(page, { ...mode, connections: (l: Conn[]) => withLowBalance(l, 50_000) });
      await page.getByRole("button", { name: checking.accessibilityLabel }).click();
      const panel = page.getByRole("dialog", { name: "Checking ••0000" });
      const field = panel.getByRole("textbox", { name: "Balance below" });
      await field.fill("");
      await field.blur();
      const error = panel.getByText("Enter an amount, or turn the alert off.");
      await expect(error).toBeVisible();
      await error.scrollIntoViewIfNeeded();
      await expect(panel).toHaveScreenshot(`accounts-alert-error-empty-${info.project.name}-${mode.name}.png`);
      await expectAxeClean(page);
    });

    test("Manage Plaid accounts matches the snapshot and is axe-clean", async ({ page }, info) => {
      await open(page, mode);
      await page.getByRole("button", { name: golden.words.active[2]!.manageLabel }).click();
      const sheet = page.getByRole("dialog", { name: "Manage Plaid accounts" });
      await expect(sheet.getByRole("switch", { name: visa.showLabel })).toBeChecked();
      // The dialog alone: where the page behind it scrolled to (to reach the opener) isn't part of it.
      await expect(sheet).toHaveScreenshot(`accounts-manage-${info.project.name}-${mode.name}.png`);
      await expectAxeClean(page);
    });

    test("nothing linked: Link your bank matches the snapshot and is axe-clean", async ({ page }, info) => {
      await open(page, { ...mode, connections: () => [] });
      await expect(page.getByRole("heading", { name: "Link your bank" })).toBeVisible();
      await expect(page.getByRole("button", { name: "Link another account" })).toHaveCount(0);
      await expectPageScreenshot(page, `accounts-empty-${info.project.name}-${mode.name}.png`);
      await expectAxeClean(page);
      await expectNoHorizontalOverflow(page);
    });

    test("the last shown account: its locked switch says why, matches the snapshot and is axe-clean", async ({ page }, info) => {
      await open(page, { ...mode, connections: (list: Conn[]) => list.slice(1) });
      await page.getByRole("button", { name: golden.words.active[0]!.manageLabel }).click();
      const sheet = page.getByRole("dialog", { name: "Manage Plaid accounts" });
      await expect(sheet.getByText("Keep at least one account shown")).toBeVisible();
      await expect(sheet).toHaveScreenshot(`accounts-manage-locked-${info.project.name}-${mode.name}.png`);
      await expectAxeClean(page);
    });

    test("Delete account's destructive dialog matches the snapshot and is axe-clean", async ({ page }, info) => {
      await open(page, mode);
      await loaded(page);
      await page.getByRole("button", { name: "Delete account" }).click();
      const dialog = page.getByRole("alertdialog", { name: "Delete your account?" });
      await expect(dialog.getByRole("button", { name: "Cancel" })).toBeFocused();
      await expect(dialog).toHaveScreenshot(`accounts-delete-${info.project.name}-${mode.name}.png`);
      await expectAxeClean(page);
    });

    test("Signed-in devices with the Web group open matches the snapshot, is axe-clean and doesn't overflow", async ({ page }, info) => {
      await open(page, mode);
      await loaded(page);
      const section = page.getByRole("region", { name: "Signed-in devices" });
      const web = section.getByRole("button", { name: /^Web/ });
      await web.click();
      await expect(web).toHaveAttribute("aria-expanded", "true");
      await expect(section.getByRole("button", { name: "Sign out Chrome on Mac, active 12 days ago" })).toBeVisible();
      await expect(section.getByRole("button", { name: "Sign out all 3 browsers" })).toBeVisible();
      await expectNoHorizontalOverflow(page);
      await expectAxeClean(page);
      // No hover tint from the click; the phone tab bar is fixed and would sit over part of the section.
      await page.mouse.move(0, 0);
      await page.addStyleTag({ content: "nav[data-tab-bar] { display: none !important; }" });
      await expect(section).toHaveScreenshot(`accounts-devices-web-open-${info.project.name}-${mode.name}.png`);
    });

    test("signing out another device: the dialog matches the snapshot and is axe-clean", async ({ page }, info) => {
      await open(page, mode);
      await loaded(page);
      // Pixel 9 is in the Android group (collapsed until opened).
      await page.getByRole("button", { name: /^Android/ }).click();
      await page.getByRole("button", { name: /^Sign out Pixel 9,/ }).click();
      const dialog = page.getByRole("alertdialog", { name: "Sign out Pixel 9?" });
      await expect(dialog).toHaveScreenshot(`accounts-sign-out-other-${info.project.name}-${mode.name}.png`);
      await expectAxeClean(page);
    });

    test("dev tools (on Developer options): Remove all transactions matches the snapshot and is axe-clean", async ({ page }, info) => {
      await open(page, { ...mode, path: "/accounts/developer/" });
      await page.getByRole("button", { name: "Remove all transactions…" }).click();
      const sheet = page.getByRole("dialog", { name: "Remove all transactions" });
      await expect(sheet.getByRole("switch", { name: "Also remove all rules" })).not.toBeChecked();
      await expect(sheet).toHaveScreenshot(`accounts-dev-reset-${info.project.name}-${mode.name}.png`);
      await expectAxeClean(page);
    });

    test("the OAuth return while Link resumes matches the snapshot and is axe-clean", async ({ page }, info) => {
      await page.addInitScript(() => sessionStorage.setItem("qs.plaid.link", JSON.stringify({ linkToken: "link-sandbox-new", fixItemId: null })));
      await open(page, { ...mode, plaid: "hang", path: "/plaid/oauth/?oauth_state_id=e2e-state" });
      await expect(page.getByRole("status").filter({ hasText: "Back from your bank. Finishing in Plaid…" })).toBeVisible();
      await expect.poll(() => plaidSessions(page)).toHaveLength(1);
      await expectPageScreenshot(page, `oauth-resuming-${info.project.name}-${mode.name}.png`);
      await expectAxeClean(page);
      await expectNoHorizontalOverflow(page);
    });

    test("the OAuth return with nothing stored matches the snapshot and is axe-clean", async ({ page }, info) => {
      await open(page, { ...mode, path: "/plaid/oauth/?oauth_state_id=stale" });
      await expect(page.getByRole("heading", { name: "Nothing to finish" })).toBeVisible();
      await expectPageScreenshot(page, `oauth-nothing-${info.project.name}-${mode.name}.png`);
      await expectAxeClean(page);
      await expectNoHorizontalOverflow(page);
    });

    test("529 projection (owner, saved): the panel matches the snapshot, is axe-clean and doesn't overflow", async ({ page }, info) => {
      await open(page, { ...mode, connections: with529(SAVED_529) });
      const panel = await open529(page);
      await expect(panel.getByRole("button", { name: "Draws start, August 2031" })).toBeVisible();
      await expect(panel.getByRole("slider", { name: "Growth" })).toHaveValue("600");
      await expect(panel).toHaveScreenshot(`accounts-529-${info.project.name}-${mode.name}.png`);
      await expectAxeClean(page);
      await expectPanelFits(panel);
    });

    test("529 projection (owner, before setup): the example matches the snapshot and is axe-clean", async ({ page }, info) => {
      await open(page, { ...mode, connections: with529(null) });
      const panel = await open529(page);
      await expect(panel.getByText(/^Example: peaks at/)).toBeVisible();
      await expect(panel.getByRole("button", { name: "Pick when draws start" })).toBeVisible();
      await expect(panel).toHaveScreenshot(`accounts-529-example-${info.project.name}-${mode.name}.png`);
      await expectAxeClean(page);
      await expectPanelFits(panel);
    });

    test("529 draw start: the month grid in the panel matches the snapshot and is axe-clean", async ({ page }, info) => {
      await open(page, { ...mode, connections: with529(null) });
      const panel = await open529(page);
      await panel.getByRole("button", { name: "Pick when draws start" }).click();
      const grid = page.getByRole("dialog", { name: "Draws start" });
      await expect(grid.getByRole("button", { name: "August 2036, Example" })).toBeFocused();
      await expect(grid).toHaveScreenshot(`accounts-529-draw-start-${info.project.name}-${mode.name}.png`);
      await expectAxeClean(page);
    });

    test("529 projection (member): read-only with no switch, matches the snapshot and is axe-clean", async ({ page }, info) => {
      await open(page, { ...mode, me: "member", connections: with529(SAVED_529) });
      const panel = await open529(page);
      await expect(panel.getByText("Only Matt can change this plan.")).toBeVisible();
      await expect(panel.getByRole("switch")).toHaveCount(0);
      await expect(panel).toHaveScreenshot(`accounts-529-member-${info.project.name}-${mode.name}.png`);
      await expectAxeClean(page);
      await expectPanelFits(panel);
    });

    test("529 projection with Hide balances and the table open: masked, one Eye, matches the snapshot", async ({ page }, info) => {
      await page.addInitScript(() => localStorage.setItem("hide_balances", "true"));
      await open(page, { ...mode, connections: with529(SAVED_529) });
      const panel = await open529(page);
      await expect(panel.getByText("Peaks at $•••• in Aug 2031")).toBeVisible();
      await expect(panel.getByRole("button", { name: "Show amounts" })).toHaveCount(1);
      await panel.getByRole("button", { name: "Show as table" }).click();
      await expect(panel.getByRole("table")).toBeVisible();
      await page.mouse.move(0, 0);
      await expect(panel).toHaveScreenshot(`accounts-529-hidden-${info.project.name}-${mode.name}.png`);
      await expectAxeClean(page);
      await expectPanelFits(panel);
    });
  });
}

// The cards clip, so a ring drawn outside or square would be cut at their corners: each shot is the focused row's card.
for (const mode of MODES.filter((m) => m.fontScale === 1)) {
  test(`account groups ${mode.name}: the keyboard focus ring is whole on a header, a card's last account and a closed header`, async ({ page }, info) => {
    test.skip(info.project.name !== "desktop", "the ring doesn't depend on the width");
    const section = await openGroups(page, mode);
    const shots = [
      { name: "header", card: 0, row: section.getByRole("button", { name: /^Cards and loans/ }) },
      { name: "last-row", card: 1, row: section.getByRole("button", { name: /^Savings ••3301/ }) },
      { name: "closed", card: 2, row: section.getByRole("button", { name: /^529 plans/ }) },
    ];
    for (const { name, card, row } of shots) {
      // Away and back with the keyboard, as a person gets there.
      await row.focus();
      await page.keyboard.press("Tab");
      await page.keyboard.press("Shift+Tab");
      await expect(row).toBeFocused();
      const group = section.locator("div:has(> h3)").nth(card);
      await expectElementScreenshot(page, group, `accounts-groups-focus-${name}-${mode.name}.png`);
    }
  });
}

/** Three groups on the second bank and the card's: cards and loans (2), checking and savings (2), 529 plans (1, closed). */
const threeGroups = (list: Conn[]): Conn[] => {
  const [bcu, sample] = with529(null)(list) as [Conn, Conn];
  const card = bcu.accounts[0]!;
  const plain = { creditLimitCents: null, creditAlertLeftCents: null, availableCents: null, setAsideCents: 0, spendableCents: null, freeToSpendCents: null, breakdown: null };
  bcu.accounts.push({ ...card, ...plain, id: "acc-auto-2210", name: "Auto loan", mask: "2210", type: "loan", subtype: "auto", balanceCents: 894_000 });
  sample.accounts.splice(1, 0, { ...sample.accounts[0]!, ...plain, id: "acc-savings-3301", name: "Savings", mask: "3301", subtype: "savings", balanceCents: 1_250_000 });
  return [bcu, sample];
};

/** Accounts with [threeGroups], 529 plans closed on this browser before; the section, ready for a screenshot. */
async function openGroups(page: Page, mode: (typeof MODES)[number]) {
  await page.addInitScript(() => localStorage.setItem("accounts_collapsed_groups", JSON.stringify(["529_plans"])));
  await open(page, { ...mode, connections: threeGroups });
  await loaded(page);
  const section = page.getByRole("region", { name: "Accounts in QualitySpend" });
  await expect(section.getByRole("button", { name: /^Cards and loans/ })).toHaveAttribute("aria-expanded", "true");
  await expect(section.getByRole("button", { name: /^529 plans/ })).toHaveAttribute("aria-expanded", "false");
  return section;
}

const SAVED_529 = { growthBp: 600, monthlyContributionCents: 25_000, drawStartMonth: "2031-08", drawYears: 4 };

/** The fixture plus "Kids 529 ••5521" ($32,410) on the second bank, with [plan] (null: not set up yet). */
const with529 = (plan: Conn["accounts"][number]["plan529"]) => (list: Conn[]) => {
  const base = list[1]!.accounts[0]!;
  list[1]!.accounts.push({
    ...base,
    id: "acc-529",
    name: "Kids 529",
    mask: "5521",
    type: "investment",
    subtype: "529",
    balanceCents: 3_241_000,
    availableCents: null,
    setAsideCents: 0,
    spendableCents: null,
    freeToSpendCents: null,
    breakdown: [],
    plan529: plan,
  });
  return list;
};

async function open529(page: Page) {
  await page.getByRole("button", { name: /^Kids 529 ••5521/ }).click();
  const panel = page.getByRole("dialog", { name: "Kids 529 ••5521" });
  await expect(panel.getByRole("heading", { name: "Projection" })).toBeVisible();
  await page.evaluate(() => document.fonts.ready);
  return panel;
}

/** Nothing in the panel is wider than the panel. */
async function expectPanelFits(panel: ReturnType<Page["getByRole"]>) {
  const over = await panel.evaluate((el) => {
    const box = el.getBoundingClientRect();
    return [...el.querySelectorAll("*")].filter((c) => {
      const r = c.getBoundingClientRect();
      return r.width > 0 && (r.right > box.right + 1 || r.left < box.left - 1);
    }).length;
  });
  expect(over).toBe(0);
}

test.describe("529 projection", () => {
  test("controls save the full plan; Enter and blur save the monthly amount; a failure rolls back and says why", async ({ page }) => {
    let fail = false;
    const { sent } = await open(page, {
      connections: with529(SAVED_529),
      override: (method, path) => (fail && method === "PATCH" && path === "/v1/accounts/acc-529" ? { status: 500, body: { code: "internal", message: "boom", field: null } } : undefined),
    });
    const panel = await open529(page);
    const patches = () => sent.filter((r) => r.method === "PATCH").map((r) => r.body);
    await panel.getByRole("button", { name: "Increase Years of draws" }).click();
    await expect.poll(patches).toEqual([{ plan529: { ...SAVED_529, drawYears: 5 } }]);
    const growth = panel.getByRole("slider", { name: "Growth" });
    await growth.focus();
    await page.keyboard.press("ArrowRight");
    await expect.poll(() => patches().at(-1)).toEqual({ plan529: { ...SAVED_529, drawYears: 5, growthBp: 650 } });
    const field = panel.getByRole("textbox", { name: "Added each month, dollars" });
    await field.fill("300");
    await field.press("Enter");
    await expect.poll(() => patches().at(-1)).toEqual({ plan529: { ...SAVED_529, drawYears: 5, growthBp: 650, monthlyContributionCents: 30_000 } });
    await field.fill("");
    await panel.getByRole("heading", { name: "Projection" }).click();
    await expect.poll(() => patches().at(-1)).toEqual({ plan529: { ...SAVED_529, drawYears: 5, growthBp: 650, monthlyContributionCents: 0 } });

    fail = true;
    await panel.getByRole("button", { name: "Increase Years of draws" }).click();
    await expect(page.getByRole("status").filter({ hasText: errorWords("internal").message })).toBeVisible();
    await expect(panel.getByRole("group", { name: "Years of draws" })).toContainText("5");
  });

  test("a member opens only 529 rows", async ({ page }) => {
    await open(page, { me: "member", connections: with529(SAVED_529) });
    await expect(page.getByRole("button", { name: checking.accessibilityLabel })).toHaveCount(0);
    await expect(page.getByRole("button", { name: /^Kids 529 ••5521/ })).toBeVisible();
  });
});

test.describe("connections", () => {
  test("re-auth comes first, warning only on it; Sync now says what came in", async ({ page }) => {
    const { sent } = await open(page, { banksExpanded: true });
    await loaded(page);
    const titles = page.getByRole("article").getByRole("heading", { level: 3 });
    await expect(titles).toHaveText(["Checking ••0000", "BCU Visa Signature ••4417"]);
    await expect(page.getByText("Syncing is paused. Fix opens Plaid to sign in again; every device resumes.")).toBeVisible();
    await page.getByRole("button", { name: "Sync now: check BCU Visa Signature ••4417 for new transactions" }).click();
    await expect(page.getByRole("status").filter({ hasText: "2 new transactions." })).toBeVisible();
    expect(sent.some((r) => r.method === "POST" && r.path === "/v1/connections/item-bcu/sync")).toBe(true);
  });

  test("Sync now answered needs re-auth: the card switches to Fix", async ({ page }) => {
    let reauth = false;
    await open(page, {
      override: (method, path) => {
        if (method === "POST" && path === "/v1/connections/item-bcu/sync") {
          reauth = true;
          return { status: 409, body: { code: "needs_reauth", message: "Item needs re-auth", field: null } };
        }
        // The server says the same on the refetch that follows.
        if (reauth && method === "GET" && path === "/v1/connections") return { status: 200, body: fixture.map((c) => ({ ...c, status: "needs_reauth" })) };
        return undefined;
      },
      banksExpanded: true,
    });
    await loaded(page);
    await page.getByRole("button", { name: "Sync now: check BCU Visa Signature ••4417 for new transactions" }).click();
    await expect(page.getByRole("status").filter({ hasText: golden.words.syncFix })).toBeVisible();
    await expect(page.getByRole("button", { name: "Fix connection for BCU Visa Signature ••4417" })).toBeVisible();
  });
});

test.describe("Plaid Link", () => {
  test("loads Plaid only when needed, links a bank, and keeps no link token", async ({ page }) => {
    const { sent, cdn } = await open(page);
    await loaded(page);
    expect(cdn.scripts).toEqual([]);
    expect(await page.evaluate(() => !!document.querySelector('script[src*="cdn.plaid.com"]'))).toBe(false);

    await page.getByRole("button", { name: "Link another account" }).click();
    await expect(page.getByRole("status").filter({ hasText: golden.words.linked[0]!.text })).toBeVisible();
    expect(cdn.scripts).toEqual([PLAID_SCRIPT]);
    expect(sent.find((r) => r.path === "/v1/plaid/link-token")!.body).toEqual({ itemId: null, platform: "web" });
    expect(sent.find((r) => r.path === "/v1/plaid/exchange")!.body).toEqual({
      publicToken: "public-sandbox-e2e",
      institutionId: "ins_e2e",
      institutionName: "Baxter Credit Union",
      accounts: [{ mask: "4417", type: "credit", subtype: "credit card" }],
    });
    expect((await plaidSessions(page)).map((s) => s.token)).toEqual(["link-sandbox-new"]);
    expect(await storedLinkTokens(page)).toEqual([]);
  });

  test("Fix runs update mode, then reauth-complete", async ({ page }) => {
    const { sent } = await open(page, { banksExpanded: true });
    await loaded(page);
    await page.getByRole("button", { name: "Fix connection for Checking ••0000" }).click();
    await expect(page.getByRole("status").filter({ hasText: golden.words.fixed })).toBeVisible();
    expect(sent.find((r) => r.path === "/v1/plaid/link-token")!.body).toEqual({ itemId: "item-sample", platform: "web" });
    expect(sent.some((r) => r.method === "POST" && r.path === "/v1/connections/item-sample/reauth-complete")).toBe(true);
    expect(sent.some((r) => r.path === "/v1/plaid/exchange")).toBe(false);
    await expect(page.getByRole("button", { name: "Sync now: check Checking ••0000 for new transactions" })).toBeVisible();
    expect(await storedLinkTokens(page)).toEqual([]);
  });

  test("closing Link says nothing and removes the link token", async ({ page }) => {
    const { sent } = await open(page, { plaid: "exit" });
    await loaded(page);
    await page.getByRole("button", { name: "Link another account" }).click();
    await expect.poll(() => plaidSessions(page)).toHaveLength(1);
    await expect(page.getByRole("button", { name: "Link another account" })).toBeEnabled();
    await expect(page.getByRole("button", { name: "Link another account" })).not.toHaveAttribute("aria-busy", "true");
    expect(await storedLinkTokens(page)).toEqual([]);
    expect(sent.some((r) => r.path === "/v1/plaid/exchange")).toBe(false);
  });

  test("Link failing shows Plaid's message and removes the link token", async ({ page }) => {
    await open(page, { plaid: "exit-error" });
    await loaded(page);
    await page.getByRole("button", { name: "Link another account" }).click();
    await expect(page.getByRole("status").filter({ hasText: PLAID_ERROR })).toBeVisible();
    expect(await storedLinkTokens(page)).toEqual([]);
  });

  test("a failed link token says why and doesn't load Plaid", async ({ page }) => {
    const { cdn } = await open(page, {
      override: (method, path) => (method === "POST" && path === "/v1/plaid/link-token" ? { status: 502, body: { code: "plaid_error", message: "ITEM_LOGIN_REQUIRED", field: null } } : undefined),
    });
    await loaded(page);
    await page.getByRole("button", { name: "Link another account" }).click();
    const expected = errorWords("plaid_error").message;
    await expect(page.getByRole("status").filter({ hasText: expected })).toBeVisible();
    expect(cdn.scripts).toEqual([]);
  });

  test("an OAuth bank: the return resumes Link with the stored token, removed on use", async ({ page }) => {
    const { sent } = await open(page, { plaid: "oauth" });
    await loaded(page);
    await page.getByRole("button", { name: "Link another account" }).click();
    // Plaid sends the browser to the bank, which returns to the server's redirect URI…
    await page.waitForURL(/\/plaid\/oauth\/\?oauth_state_id=e2e-state$/);
    // …which resumes Link and lands on Accounts with the result.
    await page.waitForURL(/\/accounts\/$/);
    await expect(page.getByRole("status").filter({ hasText: golden.words.linked[0]!.text })).toBeVisible();
    const sessions = await plaidSessions(page);
    expect(sessions).toHaveLength(2);
    // The first session kept the token for the round trip; the resumed one got it back, with the return URL…
    expect(sessions[0]).toMatchObject({ token: "link-sandbox-new", receivedRedirectUri: null });
    expect(JSON.parse(sessions[0]!.stored!)).toEqual({ linkToken: "link-sandbox-new", fixItemId: null });
    expect(sessions[1]!.token).toBe("link-sandbox-new");
    expect(sessions[1]!.receivedRedirectUri).toMatch(/\/plaid\/oauth\/\?oauth_state_id=e2e-state$/);
    // …and it was already gone from sessionStorage when Link resumed, and still is.
    expect(sessions[1]!.stored).toBeNull();
    expect(await storedLinkTokens(page)).toEqual([]);
    expect(sent.filter((r) => r.path === "/v1/plaid/exchange")).toHaveLength(1);
  });

  /** Link ended badly: the error toast, no success toast, no link token kept, and Link can start again. */
  async function expectFailedCleanly(page: Page, message: string, success: string) {
    await expect(page.getByRole("status").filter({ hasText: message })).toBeVisible();
    await expect(page.getByRole("status").filter({ hasText: success })).toHaveCount(0);
    expect(await storedLinkTokens(page)).toEqual([]);
    const again = page.getByRole("button", { name: "Link another account" });
    await expect(again).not.toHaveAttribute("aria-busy", "true");
  }

  test("the exchange failing says why, isn't a success, and Link works again", async ({ page }) => {
    let failures = 1;
    const { sent } = await open(page, {
      override: (method, path) => (method === "POST" && path === "/v1/plaid/exchange" && failures-- > 0 ? { status: 409, body: { code: "already_linked", message: null, field: null } } : undefined),
    });
    await loaded(page);
    await page.getByRole("button", { name: "Link another account" }).click();
    await expectFailedCleanly(page, errorWords("already_linked").message, golden.words.linked[0]!.text);
    await page.getByRole("button", { name: "Link another account" }).click();
    await expect(page.getByRole("status").filter({ hasText: golden.words.linked[0]!.text })).toBeVisible();
    expect(sent.filter((r) => r.path === "/v1/plaid/exchange")).toHaveLength(2);
  });

  test("reauth-complete failing says why and the card stays on Fix", async ({ page }) => {
    await open(page, {
      override: (method, path) => (method === "POST" && path.endsWith("/reauth-complete") ? { status: 500, body: { code: "internal", message: "boom", field: null } } : undefined),
    });
    await loaded(page);
    await page.getByRole("button", { name: "Fix connection for Checking ••0000" }).click();
    await expectFailedCleanly(page, errorWords("internal").message, golden.words.fixed);
    await expect(page.getByRole("button", { name: "Fix connection for Checking ••0000" })).toBeVisible();
    await expect(page.getByRole("button", { name: "Fix connection for Checking ••0000" })).not.toHaveAttribute("aria-busy", "true");
    await expect(page.getByRole("button", { name: "Sync now: check Checking ••0000 for new transactions" })).toHaveCount(0);
  });

  test("Plaid's script failing to load says so, keeps nothing, and the next try loads it again", async ({ page }) => {
    const { sent, cdn } = await open(page, { plaid: "script-error" });
    await loaded(page);
    await page.getByRole("button", { name: "Link another account" }).click();
    await expectFailedCleanly(page, errorWords(null).readMessage, golden.words.linked[0]!.text);
    expect(await page.evaluate(() => document.querySelectorAll('script[src*="cdn.plaid.com"]').length)).toBe(0);
    await page.getByRole("button", { name: "Link another account" }).click();
    await expect.poll(() => cdn.scripts.length).toBe(2);
    expect(sent.some((r) => r.path === "/v1/plaid/exchange")).toBe(false);
  });

  test("Plaid.create throwing doesn't block the next Link", async ({ page }) => {
    await open(page, { plaid: "throw-once" });
    await loaded(page);
    await page.getByRole("button", { name: "Link another account" }).click();
    await expectFailedCleanly(page, errorWords("internal").message, golden.words.linked[0]!.text);
    await page.getByRole("button", { name: "Link another account" }).click();
    await expect(page.getByRole("status").filter({ hasText: golden.words.linked[0]!.text })).toBeVisible();
    expect(await plaidSessions(page)).toHaveLength(2);
    expect(await storedLinkTokens(page)).toEqual([]);
  });

  test("the OAuth return with nothing stored says so", async ({ page }) => {
    await open(page, { path: "/plaid/oauth/?oauth_state_id=stale" });
    await expect(page.getByRole("heading", { name: "Nothing to finish" })).toBeVisible();
    expect(await plaidSessions(page)).toEqual([]);
    await expectAxeClean(page);
  });
});

test.describe("account settings", () => {
  test("Count in Overview saves at once; a failure puts the switch back and says why", async ({ page }) => {
    let fail = false;
    const { sent } = await open(page, {
      override: (method, path) => (fail && method === "PATCH" && path.startsWith("/v1/accounts/") ? { status: 500, body: { code: "internal", message: "boom", field: null } } : undefined),
    });
    await page.getByRole("button", { name: visa.accessibilityLabel }).click();
    const panel = page.getByRole("dialog", { name: "BCU Visa Signature ••4417" });
    const count = panel.getByRole("switch", { name: "Count in Overview & budgets" });
    await count.click();
    await expect(count).not.toBeChecked();
    await expect.poll(() => sent.find((r) => r.method === "PATCH")?.body).toEqual({ inOverview: false });
    // Switches save at once: no Done, only the header's Close.
    await expect(panel.getByRole("button", { name: "Done" })).toHaveCount(0);
    await panel.getByRole("button", { name: "Close" }).click();
    await expect(page.getByRole("button", { name: /credit card, \$412\.38 owed, .*not counted in Overview$/ })).toBeVisible();
    await expect(page.getByText("Credit card · Not in Overview")).toBeVisible();

    fail = true;
    await page.getByRole("button", { name: /^BCU Visa Signature ••4417, credit card/ }).click();
    await count.click();
    const failed = errorWords("internal").message;
    await expect(page.getByRole("status").filter({ hasText: failed })).toBeVisible();
    await expect(count).not.toBeChecked();
  });

  test("a card offers Pending charges come in reversed; it saves at once", async ({ page }) => {
    const { sent } = await open(page);
    await page.getByRole("button", { name: visa.accessibilityLabel }).click();
    const panel = page.getByRole("dialog", { name: "BCU Visa Signature ••4417" });
    const reversed = panel.getByRole("switch", { name: "Pending charges come in reversed" });
    await expect(reversed).not.toBeChecked();
    await reversed.click();
    await expect(reversed).toBeChecked();
    await expect.poll(() => sent.find((r) => r.method === "PATCH")?.body).toEqual({ pendingReversed: true });
  });

  test("the last shown account can't be hidden", async ({ page }) => {
    await open(page, { connections: (list: Conn[]) => list.slice(0, 1) });
    await page.getByRole("button", { name: golden.words.active[0]!.manageLabel }).click();
    const sw = page.getByRole("dialog", { name: "Manage Plaid accounts" }).getByRole("switch", { name: visa.showLabel });
    await expect(sw).toBeDisabled();
    await expect(sw).toHaveAccessibleDescription("Credit card Keep at least one account shown");
    await page.keyboard.press("Escape");
    await page.getByRole("button", { name: visa.accessibilityLabel }).click();
    const show = page.getByRole("dialog", { name: "BCU Visa Signature ••4417" }).getByRole("switch", { name: "Show in QualitySpend" });
    await expect(show).toBeDisabled();
    await expect(show).toHaveAccessibleDescription(/Keep at least one account shown$/);
  });

  test("hiding an account in Manage takes its row out", async ({ page }) => {
    const { sent } = await open(page);
    await page.getByRole("button", { name: golden.words.active[2]!.manageLabel }).click();
    const sheet = page.getByRole("dialog", { name: "Manage Plaid accounts" });
    await sheet.getByRole("switch", { name: checking.showLabel }).click();
    await expect(sheet.getByText(golden.words.active[1]!.summary)).toBeVisible();
    await expect.poll(() => sent.find((r) => r.method === "PATCH")?.body).toEqual({ shown: false });
    await sheet.getByRole("button", { name: "Close" }).click();
    await expect(page.getByRole("button", { name: checking.accessibilityLabel })).toHaveCount(0);
  });

  test("balance alerts: the switch saves at once (off clears, on sends 10% of the limit); a failure rolls back and says why", async ({ page }) => {
    let fail = false;
    const { sent } = await open(page, {
      override: (method, path) => (fail && method === "PATCH" && path.startsWith("/v1/accounts/") ? { status: 500, body: { code: "internal", message: "boom", field: null } } : undefined),
    });
    await page.getByRole("button", { name: visa.accessibilityLabel }).click();
    const panel = page.getByRole("dialog", { name: "BCU Visa Signature ••4417" });
    const sw = panel.getByRole("switch", { name: /^Near-limit alert/ });
    await expect(sw).toBeChecked();
    await sw.click();
    await expect(sw).not.toBeChecked();
    await expect.poll(() => sent.filter((r) => r.method === "PATCH").at(-1)?.body).toEqual({ clearCreditAlert: true });

    // Keyboard: Space turns it back on at the default.
    await sw.focus();
    await page.keyboard.press("Space");
    await expect(sw).toBeChecked();
    await expect.poll(() => sent.filter((r) => r.method === "PATCH").at(-1)?.body).toEqual({ creditAlertLeftCents: 50_000 });

    fail = true;
    await sw.click();
    await expect(page.getByRole("status").filter({ hasText: `Couldn't save the alert. ${errorWords("internal").message}` })).toBeVisible();
    await expect(sw).toBeChecked();
    await expect.poll(() => sent.filter((r) => r.method === "PATCH").at(-1)?.body).toEqual({ clearCreditAlert: true });
  });

  test("credit limit: a bad amount says how; Enter sends cents (no Save button); Remove goes back to the bank's", async ({ page }) => {
    const { sent } = await open(page);
    await page.getByRole("button", { name: visa.accessibilityLabel }).click();
    const panel = page.getByRole("dialog", { name: "BCU Visa Signature ••4417" });
    await expect(panel.getByRole("button", { name: "Save limit" })).toHaveCount(0);
    const field = panel.getByRole("textbox", { name: "Credit limit" });
    await field.fill("0");
    await field.press("Enter");
    await expect(panel.getByText(golden.words.limitInvalid)).toBeVisible();
    await field.fill("4,500");
    await field.press("Enter");
    await expect.poll(() => sent.find((r) => r.method === "PATCH")?.body).toEqual({ creditLimitCents: 450000 });
    await expect(field).toHaveValue("4500.00");
    const manual = golden.accounts.find((a) => a.account.id === "acc-manual")!;
    await panel.getByRole("button", { name: "Close" }).click();
    await expect(page.getByText(manual.detailText!)).toBeVisible();
    await page.getByRole("button", { name: /^BCU Visa Signature ••4417, credit card/ }).click();
    await panel.getByRole("button", { name: "Remove limit" }).click();
    await expect.poll(() => sent.filter((r) => r.method === "PATCH").at(-1)?.body).toEqual({ clearCreditLimit: true });
    await expect(field).toHaveValue("");
  });

  test("alert amount: Enter and blur save once; closing saves typed text (limit first); bad text on close says so", async ({ page }) => {
    const { sent } = await open(page);
    const patches = () => sent.filter((r) => r.method === "PATCH").map((r) => r.body);
    await page.getByRole("button", { name: visa.accessibilityLabel }).click();
    const panel = page.getByRole("dialog", { name: "BCU Visa Signature ••4417" });
    const field = panel.getByRole("textbox", { name: "Credit left at or below" });
    await expect(field).toHaveValue("500");
    await expect(field).toHaveAttribute("inputmode", "decimal");
    await field.fill("412.50");
    await field.press("Enter");
    await field.blur();
    await expect(panel.getByText("When $412.50 or less of credit is left.")).toBeVisible();
    await expect.poll(patches).toEqual([{ creditAlertLeftCents: 41250 }]);

    // Both fields typed, then Escape: the limit is saved first, so the amount is checked against it.
    await panel.getByRole("textbox", { name: "Credit limit" }).fill("8000");
    await field.fill("6000");
    await page.keyboard.press("Escape");
    await expect(panel).toHaveCount(0);
    await expect.poll(patches).toEqual([{ creditAlertLeftCents: 41250 }, { creditLimitCents: 800000 }, { creditAlertLeftCents: 600000 }]);

    await page.getByRole("button", { name: /^BCU Visa Signature ••4417, credit card/ }).click();
    await panel.getByRole("textbox", { name: "Credit left at or below" }).fill("abc");
    await page.keyboard.press("Escape");
    await expect(page.getByRole("status").filter({ hasText: "Alert amount not saved. Enter an amount like 500 or 500.50." })).toBeVisible();
    expect(patches()).toHaveLength(3);
  });

  test("alert amount: a failed save keeps the typed text with the error under the field", async ({ page }) => {
    await open(page, {
      connections: (l: Conn[]) => withLowBalance(l, 50_000),
      override: (method, path) => (method === "PATCH" && path.startsWith("/v1/accounts/") ? { status: 500, body: { code: "internal", message: "boom", field: null } } : undefined),
    });
    await page.getByRole("button", { name: checking.accessibilityLabel }).click();
    const panel = page.getByRole("dialog", { name: "Checking ••0000" });
    const field = panel.getByRole("textbox", { name: "Balance below" });
    await field.fill("300");
    await field.press("Enter");
    await expect(panel.getByText(errorWords("internal").message)).toBeVisible();
    await expect(field).toHaveValue("300");
    await expect(panel.getByText("When a sync brings it below $500.")).toBeVisible();
  });
});

test.describe("delete account, devices, dev tools", () => {
  test("Delete account: DELETE /v1/me, then Sign in says the account was deleted and the dev session is gone", async ({ page }) => {
    const { sent } = await open(page);
    await loaded(page);
    await page.getByRole("button", { name: "Delete account" }).click();
    await page.getByRole("alertdialog", { name: "Delete your account?" }).getByRole("button", { name: "Delete my account" }).click();
    await expect(page).toHaveURL(/\/sign-in\/\?reason=account_deleted$/);
    await expect(page.getByText(errorWords("account_deleted").message)).toBeVisible();
    expect(sent.filter((r) => r.method === "DELETE" && r.path === "/v1/me")).toHaveLength(1);
    expect(await page.evaluate(() => sessionStorage.getItem("qs.devUser"))).toBeNull();
  });

  test("Delete account failing says why and keeps the dialog open", async ({ page }) => {
    await open(page, {
      override: (method, path) => (method === "DELETE" && path === "/v1/me" ? { status: 500, body: { code: "internal", message: "boom", field: null } } : undefined),
    });
    await loaded(page);
    await page.getByRole("button", { name: "Delete account" }).click();
    const dialog = page.getByRole("alertdialog", { name: "Delete your account?" });
    await dialog.getByRole("button", { name: "Delete my account" }).click();
    await expect(page.getByRole("status").filter({ hasText: errorWords("internal").message })).toBeVisible();
    await expect(dialog.getByRole("button", { name: "Delete my account" })).not.toHaveAttribute("aria-busy", "true");
    await expect(page).toHaveURL(/\/accounts\/$/);
  });

  test("Sign out another device: the row leaves, the toast says so; a failure puts it back", async ({ page }) => {
    let fail = false;
    const { sent } = await open(page, {
      override: (method, path) =>
        fail && method === "DELETE" && path === "/v1/devices/device-iphone" ? { status: 500, body: { code: "internal", message: "boom", field: null } } : undefined,
    });
    await loaded(page);
    const list = page.getByRole("list", { name: "Signed-in devices" });
    // This device, the Android group (2), iPhone alone, the Web group (browsers); groups start collapsed.
    await expect(list.getByRole("listitem")).toHaveCount(4);
    await expect(list.getByRole("button", { name: /^Sign out/ })).toHaveText(["Sign out"]);
    const android = list.getByRole("button", { name: /^Android/ });
    await expect(android).toHaveAttribute("aria-expanded", "false");
    await android.click();
    await expect(android).toHaveAttribute("aria-expanded", "true");
    await expect(list.getByRole("button", { name: "Sign out all 2 Android devices" })).toBeVisible();
    await page.getByRole("button", { name: /^Sign out Pixel 9,/ }).click();
    await page.getByRole("alertdialog", { name: "Sign out Pixel 9?" }).getByRole("button", { name: "Sign out" }).click();
    await expect(page.getByRole("status").filter({ hasText: "Pixel 9 is signed out." })).toBeVisible();
    expect(sent.some((r) => r.method === "DELETE" && r.path === "/v1/devices/device-pixel")).toBe(true);
    // The Android group is down to one: Pixel Tablet is a plain row now.
    await expect(list.getByText("Pixel 9")).toHaveCount(0);
    await expect(list.getByRole("button", { name: "Sign out Pixel Tablet" })).toBeVisible();
    await expect(list.getByRole("listitem")).toHaveCount(4);

    fail = true;
    await page.getByRole("button", { name: "Sign out iPhone" }).click();
    await page.getByRole("alertdialog", { name: "Sign out iPhone?" }).getByRole("button", { name: "Sign out" }).click();
    await expect(page.getByRole("status").filter({ hasText: errorWords("internal").message })).toBeVisible();
    await expect(list.getByText("iPhone", { exact: true })).toBeVisible();
    await expect(list.getByRole("listitem")).toHaveCount(4);
    // This device has no Sign out of its own in the list (that's "Sign out of this device").
    await expect(page.getByRole("button", { name: "Sign out Chrome on Mac" })).toHaveCount(0);
  });

  test("dev tools: Remove and re-sync sends the switches and says what happened", async ({ page }) => {
    const { sent } = await open(page, { path: "/accounts/developer/" });
    await page.getByRole("button", { name: "Remove all transactions…" }).click();
    const sheet = page.getByRole("dialog", { name: "Remove all transactions" });
    await sheet.getByRole("switch", { name: "Also remove all rules" }).click();
    await sheet.getByRole("button", { name: "Remove and re-sync" }).click();
    await expect(page.getByRole("status").filter({ hasText: "Removed 12 transactions, synced 12." })).toBeVisible();
    await expect(sheet).toHaveCount(0);
    expect(sent.find((r) => r.path === "/v1/dev/reset")!.body).toEqual({ removeRules: true, removeLabels: false });
  });

  test("dev tools: a failure says why and keeps the sheet", async ({ page }) => {
    await open(page, {
      path: "/accounts/developer/",
      override: (method, path) => (method === "POST" && path === "/v1/dev/reset" ? { status: 404, body: { code: "not_found", message: null, field: null } } : undefined),
    });
    await page.getByRole("button", { name: "Remove all transactions…" }).click();
    const sheet = page.getByRole("dialog", { name: "Remove all transactions" });
    await sheet.getByRole("button", { name: "Remove and re-sync" }).click();
    await expect(page.getByRole("status").filter({ hasText: errorWords("not_found").message })).toBeVisible();
    await expect(sheet).toBeVisible();
  });
});

test.describe("keyboard shortcuts setting (WCAG 2.1.4)", () => {
  test.beforeEach(({}, info) => test.skip(info.project.name !== "desktop", "the single-key shortcuts are a desktop path"));

  async function turnOff(page: Page) {
    const sw = page.getByRole("switch", { name: "Keyboard shortcuts" });
    await expect(sw).toBeChecked();
    await sw.click();
    await expect(sw).not.toBeChecked();
    await page.reload();
    await expect(page.getByRole("switch", { name: "Keyboard shortcuts" })).not.toBeChecked();
  }

  test("off: Review's digits, C, J and Enter do nothing and their key hints go", async ({ page }) => {
    const { sent } = await open(page);
    await turnOff(page);
    await page.goto("/review/");
    const pane = page.getByRole("complementary", { name: "Transaction details" });
    await expect(pane.getByRole("heading", { level: 2, name: "Chipotle" })).toBeFocused();
    await expect(pane.locator("kbd")).toHaveCount(0);
    await expect(page.getByRole("button", { name: "Keyboard shortcuts" })).toHaveCount(0);
    for (const key of ["1", "c", "Enter", "a", "m", "?"]) await page.keyboard.press(key);
    await expect(page.getByRole("dialog")).toHaveCount(0);
    await expect(pane.getByRole("heading", { level: 2, name: "Chipotle" })).toBeVisible();
    await page.getByRole("list", { name: "Needs review" }).getByRole("listitem").first().focus();
    await page.keyboard.press("j");
    await expect(page.getByRole("list", { name: "Needs review" }).getByRole("listitem").first()).toBeFocused();
    // Arrows aren't character keys: they still move.
    await page.keyboard.press("ArrowDown");
    await expect(page.getByRole("list", { name: "Needs review" }).getByRole("listitem").nth(1)).toBeFocused();
    expect(sent.filter((r) => r.method === "PATCH")).toEqual([]);
  });

  test("off: Transactions' X and / do nothing; turning it back on restores them", async ({ page }) => {
    await open(page);
    await turnOff(page);
    await page.goto("/transactions/");
    await expect(page.getByText("12 transactions")).toBeVisible();
    await page.locator('[data-id="txn-cub"]').focus();
    await page.keyboard.press("x");
    await expect(page.getByRole("toolbar")).toHaveCount(0);
    await page.keyboard.press("/");
    await expect(page.getByRole("searchbox", { name: "Search transactions" })).not.toBeFocused();

    await page.goto("/accounts/");
    await page.getByRole("switch", { name: "Keyboard shortcuts" }).click();
    await expect(page.getByRole("switch", { name: "Keyboard shortcuts" })).toBeChecked();
    await page.goto("/transactions/");
    await page.locator('[data-id="txn-cub"]').focus();
    await page.keyboard.press("x");
    await expect(page.getByRole("toolbar", { name: "1 selected" })).toBeVisible();
  });
});
