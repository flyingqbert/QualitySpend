import { expect, test, type Page } from "@playwright/test";
import golden from "../test/golden/accounts.json" with { type: "json" };
import fixture from "../test/fixtures/connections.json" with { type: "json" };
import errors from "../test/golden/errors.json" with { type: "json" };
import {
  CHROME_ON_MAC,
  expectAxeClean,
  expectNoHorizontalOverflow,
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
  opts: { colorScheme?: "light" | "dark"; fontScale?: number; plaid?: PlaidMode; path?: string } & Pick<MockOptions, "override" | "connections" | "delayMs"> = {},
) {
  const { colorScheme = "light", fontScale = 1, plaid = "success", path = "/accounts/", ...mock } = opts;
  await page.clock.setFixedTime(new Date("2026-11-28T21:00:00Z"));
  await page.emulateMedia({ colorScheme, reducedMotion: "reduce" });
  const sent = await mockApi(page, mock);
  const cdn = await mockPlaid(page, plaid);
  await signedIn(page);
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

async function loaded(page: Page) {
  await expect(page.getByRole("heading", { level: 3, name: "BCU Visa Signature ••4417" })).toBeVisible();
  await expect(page.getByText("This device · active now")).toBeVisible();
}

for (const mode of MODES) {
  test.describe(`accounts ${mode.name}`, () => {
    test("Accounts matches the snapshot, is axe-clean and doesn't overflow", async ({ page }, info) => {
      await open(page, mode);
      await loaded(page);
      await expect(page.getByText("Last synced 2 min ago · updates arrive automatically")).toBeVisible();
      await expect(page.getByText(golden.words.active[2]!.summary)).toBeVisible();
      await expect(page.getByRole("button", { name: checking.accessibilityLabel })).toBeVisible();
      await expect(page).toHaveScreenshot(`accounts-${info.project.name}-${mode.name}.png`, { fullPage: true });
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

    test("a card's settings (credit limit) match the snapshot and are axe-clean", async ({ page }, info) => {
      await open(page, mode);
      await page.getByRole("button", { name: visa.accessibilityLabel }).click();
      const panel = page.getByRole("dialog", { name: "BCU Visa Signature ••4417" });
      await expect(panel.getByText(visa.creditLimitHelp)).toBeVisible();
      // The dialog alone: where the page behind it scrolled to (to reach the opener) isn't part of it.
      await expect(panel).toHaveScreenshot(`accounts-card-settings-${info.project.name}-${mode.name}.png`);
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
      await expect(page).toHaveScreenshot(`accounts-empty-${info.project.name}-${mode.name}.png`, { fullPage: true });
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

    test("the OAuth return while Link resumes matches the snapshot and is axe-clean", async ({ page }, info) => {
      await page.addInitScript(() => sessionStorage.setItem("qs.plaid.link", JSON.stringify({ linkToken: "link-sandbox-new", fixItemId: null })));
      await open(page, { ...mode, plaid: "hang", path: "/plaid/oauth/?oauth_state_id=e2e-state" });
      await expect(page.getByRole("status").filter({ hasText: "Back from your bank. Finishing in Plaid…" })).toBeVisible();
      await expect.poll(() => plaidSessions(page)).toHaveLength(1);
      await expect(page).toHaveScreenshot(`oauth-resuming-${info.project.name}-${mode.name}.png`, { fullPage: true });
      await expectAxeClean(page);
      await expectNoHorizontalOverflow(page);
    });

    test("the OAuth return with nothing stored matches the snapshot and is axe-clean", async ({ page }, info) => {
      await open(page, { ...mode, path: "/plaid/oauth/?oauth_state_id=stale" });
      await expect(page.getByRole("heading", { name: "Nothing to finish" })).toBeVisible();
      await expect(page).toHaveScreenshot(`oauth-nothing-${info.project.name}-${mode.name}.png`, { fullPage: true });
      await expectAxeClean(page);
      await expectNoHorizontalOverflow(page);
    });
  });
}

test.describe("connections", () => {
  test("re-auth comes first, warning only on it; Sync now says what came in", async ({ page }) => {
    const { sent } = await open(page);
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
    const { sent } = await open(page);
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
    await panel.getByRole("button", { name: "Done" }).click();
    await expect(page.getByRole("button", { name: /credit card, \$412\.38 owed, .*not counted in Overview$/ })).toBeVisible();
    await expect(page.getByText("Credit card · Not in Overview")).toBeVisible();

    fail = true;
    await page.getByRole("button", { name: /^BCU Visa Signature ••4417, credit card/ }).click();
    await count.click();
    const failed = errorWords("internal").message;
    await expect(page.getByRole("status").filter({ hasText: failed })).toBeVisible();
    await expect(count).not.toBeChecked();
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
    await sheet.getByRole("button", { name: "Done" }).click();
    await expect(page.getByRole("button", { name: checking.accessibilityLabel })).toHaveCount(0);
  });

  test("credit limit: a bad amount says how; Save sends cents; Remove goes back to the bank's", async ({ page }) => {
    const { sent } = await open(page);
    await page.getByRole("button", { name: visa.accessibilityLabel }).click();
    const panel = page.getByRole("dialog", { name: "BCU Visa Signature ••4417" });
    const field = panel.getByRole("textbox", { name: "Credit limit" });
    await field.fill("0");
    await field.press("Enter");
    await expect(panel.getByText(golden.words.limitInvalid)).toBeVisible();
    await field.fill("4,500");
    await panel.getByRole("button", { name: "Save limit" }).click();
    await expect.poll(() => sent.find((r) => r.method === "PATCH")?.body).toEqual({ creditLimitCents: 450000 });
    await expect(field).toHaveValue("4500.00");
    const manual = golden.accounts.find((a) => a.account.id === "acc-manual")!;
    await panel.getByRole("button", { name: "Done" }).click();
    await expect(page.getByText(manual.detailText!)).toBeVisible();
    await page.getByRole("button", { name: /^BCU Visa Signature ••4417, credit card/ }).click();
    await panel.getByRole("button", { name: "Remove limit" }).click();
    await expect.poll(() => sent.filter((r) => r.method === "PATCH").at(-1)?.body).toEqual({ clearCreditLimit: true });
    await expect(field).toHaveValue("");
  });
});
