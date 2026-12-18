import { expect, test, type Locator, type Page } from "@playwright/test";
import type { components } from "../src/api/schema";
import golden from "../test/golden/retirement-linked.json" with { type: "json" };
import { CHROME_ON_MAC, expectAxeClean, expectNoHorizontalOverflow, expectPageScreenshot, mockApi, MODES, signedIn } from "./support";

/**
 * Retirement balances from Plaid on the web (design/retirement-balances/plan.md, phase R4): the Balance editor in every
 * state (a dialog at 1280, a bottom sheet at 390), the person cards' captions, person settings' suffix, the wizard's
 * accounts-first balance step and Accounts' "Counts toward retirement", in light, dark and 150% text, axe-clean. The
 * mock links and unlinks with the shared rule (ported, golden-tested); the words are `RetirementLinkedGolden.kt`'s.
 */

test.use({ userAgent: CHROME_ON_MAC, timezoneId: "America/Chicago" });

type Options = NonNullable<Parameters<typeof mockApi>[1]>;
type Conn = components["schemas"]["ConnectionDto"];
const plan = (name: string) => golden.plans.find((p) => p.name === name)!;
const person = (name: string, id: string) => plan(name).people.find((p) => p.id === id)!;
const MATT = "person-matt";
const KELLY = "person-kelly";

/** A Vanguard bank holding Matt's Roth IRA and Kelly's IRA (the ids `eligibleAccounts` uses), for Accounts. */
const vanguard = (): Conn =>
  ({
    id: "item-vanguard",
    institutionName: "Vanguard",
    status: "connected",
    lastSyncedAt: "2026-11-28T18:00:00Z",
    historyPending: false,
    accounts: [
      ["acc-vanguard-roth", "Roth IRA", "0912", "roth", 39_530_046],
      ["acc-vanguard-ira", "IRA", "5521", "ira", 41_667_281],
    ].map(([id, name, mask, subtype, balanceCents]) => ({
      id,
      name,
      mask,
      type: "investment",
      subtype,
      shown: true,
      balanceCents,
      availableCents: null,
      creditLimitCents: null,
      manualCreditLimitCents: null,
      inOverview: false,
      pendingReversed: false,
      balanceUpdatedAt: null,
      setAsideCents: 0,
      spendableCents: null,
      freeToSpendCents: null,
      breakdown: null,
      plan529: null,
    })),
    logoUrl: null,
    brandColor: null,
  }) as unknown as Conn;

async function open(
  page: Page,
  path: string,
  opts: { colorScheme?: "light" | "dark"; fontScale?: number; retirement?: Options["retirement"]; me?: Options["me"]; connections?: Options["connections"]; ready?: (p: Page) => Promise<void> } = {},
) {
  const { colorScheme = "light", fontScale = 1, retirement, me, connections, ready } = opts;
  await page.clock.setFixedTime(new Date(golden.now));
  await page.emulateMedia({ colorScheme, reducedMotion: "reduce" });
  const sent = await mockApi(page, { retirement, me, connections });
  await signedIn(page);
  await page.goto(path);
  await expect(page.locator("h1").first()).toBeVisible();
  await (ready ? ready(page) : expect(balanceRow(page, "Matt")).toBeVisible());
  if (fontScale !== 1) await page.addStyleTag({ content: `html { font-size: ${fontScale * 100}% !important; }` });
  await page.evaluate(() => document.fonts.ready);
  return sent;
}

const balanceRow = (page: Page, name: string) => page.getByRole("button", { name: new RegExp(`^${name}'s balance today`) });

async function editor(page: Page, name: string) {
  await balanceRow(page, name).click();
  const d = page.getByRole("dialog", { name: `${name}'s balance` });
  await expect(d).toBeVisible();
  return d;
}

/** A dialog or part of the page: its snapshot, axe-clean, no sideways scroll. */
async function checkPart(page: Page, part: Locator, name: string) {
  await page.mouse.move(0, 0);
  await expect(part).toHaveScreenshot(name);
  await expectAxeClean(page);
  await expectNoHorizontalOverflow(page);
}

for (const mode of MODES) {
  test.describe(`retirement balances ${mode.name}`, () => {
    test("cards: Matt synced from 2 accounts, Kelly paused on re-auth", async ({ page }, info) => {
      await open(page, "/retirement/", { ...mode, retirement: "linked" });
      await expect(page.getByText(person("Linked", MATT).caption!.text)).toBeVisible();
      await expect(page.getByText(person("Linked", KELLY).caption!.text)).toBeVisible();
      await page.mouse.move(0, 0);
      await expectPageScreenshot(page, `retirement-linked-${info.project.name}-${mode.name}.png`);
      await expectAxeClean(page);
      await expectNoHorizontalOverflow(page);
    });

    const states: { name: string; base: Options["retirement"]; me?: Options["me"]; who: string; expectText: string }[] = [
      { name: "typed", base: "accounts", who: "Matt", expectText: golden.words.TICK_HELPER },
      { name: "linked", base: "linked", who: "Matt", expectText: golden.words.LINKED_HELPER },
      { name: "paused-reauth", base: "linked", who: "Kelly", expectText: "Fix Vanguard" },
      { name: "paused-reauth-member", base: "linked", me: "member", who: "Kelly", expectText: person("Linked", KELLY).member!.paused!.body! },
      { name: "member-linked", base: "linked", me: "member", who: "Matt", expectText: "Only Matt can change synced accounts." },
      { name: "released", base: "released", who: "Matt", expectText: person("Released unlinked", MATT).owner!.note! },
      { name: "no-accounts", base: "full", who: "Matt", expectText: golden.words.NO_ACCOUNTS_HELPER },
    ];
    for (const s of states) {
      test(`the Balance editor: ${s.name}`, async ({ page }, info) => {
        await open(page, "/retirement/", { ...mode, retirement: s.base, me: s.me });
        const d = await editor(page, s.who);
        await expect(d.getByText(s.expectText, { exact: false }).first()).toBeVisible();
        await checkPart(page, d, `retirement-balance-${s.name}-${info.project.name}-${mode.name}.png`);
      });
    }

    test("the Balance editor: a move that types Kelly's balance in again, her note", async ({ page }, info) => {
      await open(page, "/retirement/", { ...mode, retirement: "linked" });
      const d = await editor(page, "Matt");
      await d.getByRole("checkbox", { name: /^IRA ••5521, Vanguard, .*counted for Kelly$/ }).click();
      await expect(page.getByRole("status").getByText("IRA ••5521 moved to Matt. Kelly's balance is typed in again.")).toBeVisible();
      await page.keyboard.press("Escape");
      await expect(d).toHaveCount(0);
      const k = await editor(page, "Kelly");
      await expect(k.getByText(/^IRA ••5521 moved to Matt, so this balance is typed in again\./)).toBeVisible();
      await checkPart(page, k, `retirement-balance-moved-release-${info.project.name}-${mode.name}.png`);
    });

    test("Matt's settings: Balance today says it syncs", async ({ page }, info) => {
      await open(page, "/retirement/", { ...mode, retirement: "linked" });
      await page.getByRole("button", { name: "Matt's settings" }).click();
      const d = page.getByRole("dialog", { name: "Matt's settings" });
      await expect(d.getByRole("button", { name: /^Balance today/ })).toContainText(/· synced /);
      await checkPart(page, d, `retirement-settings-linked-${info.project.name}-${mode.name}.png`);
    });

    test("Add a person: the balance step offers the accounts first", async ({ page }, info) => {
      await open(page, "/retirement/add/", { ...mode, retirement: "mattAccounts", ready: (p) => expect(p.getByRole("heading", { level: 2, name: "Who are you adding?" })).toBeVisible() });
      await page.getByRole("textbox", { name: "Name" }).fill("Kelly");
      const year = page.getByRole("group", { name: "Birth month and year" });
      while (Number(await year.locator("[aria-live]").first().textContent()) > 1981) await year.getByRole("button", { name: "Previous year" }).click();
      await year.getByRole("button", { name: /^Jul/ }).click();
      await page.getByRole("button", { name: "Next", exact: true }).click();
      await page.getByRole("textbox", { name: "Salary, per year" }).fill("102,948");
      await page.getByRole("button", { name: "Next", exact: true }).click();
      await expect(page.getByText(golden.words.WIZARD_BODY)).toBeVisible();
      await page.getByRole("checkbox", { name: /^IRA ••5521/ }).click();
      await expect(page.getByText("From IRA ••5521", { exact: true })).toBeVisible();
      await page.mouse.move(0, 0);
      await expectPageScreenshot(page, `retirement-add-accounts-${info.project.name}-${mode.name}.png`);
      await expectAxeClean(page);
      await expectNoHorizontalOverflow(page);
    });

    test("Accounts: Counts toward retirement, its row and its picker", async ({ page }, info) => {
      await open(page, "/accounts/", {
        ...mode,
        retirement: "linked",
        connections: (list) => [...list, vanguard()],
        ready: (p) => expect(p.getByRole("button", { name: /^Roth IRA ••0912/ })).toBeVisible(),
      });
      await page.getByRole("button", { name: /^Roth IRA ••0912/ }).click();
      const panel = page.getByRole("dialog", { name: "Roth IRA ••0912" });
      const row = panel.getByRole("button", { name: /^Counts toward retirement/ });
      await expect(row).toContainText("Matt");
      await checkPart(page, panel, `accounts-counts-toward-${info.project.name}-${mode.name}.png`);
      await row.click();
      const picker = page.getByRole("dialog", { name: "Counts toward retirement" });
      await expect(picker.getByRole("radio", { name: "Matt" })).toHaveAttribute("aria-checked", "true");
      await checkPart(page, picker, `accounts-counts-toward-picker-${info.project.name}-${mode.name}.png`);
    });
  });
}

test.describe("retirement balances behavior", () => {
  test("tick → the total; untick → the field, prefilled, and Undo links it again", async ({ page }) => {
    const sent = await open(page, "/retirement/", { retirement: "accounts" });
    const d = await editor(page, "Matt");
    // Typed: the field first and focused, the accounts below it.
    await expect(d.getByRole("textbox", { name: "Balance in dollars" })).toBeFocused();
    await d.getByRole("checkbox", { name: /^401\(k\) ••3318, Fidelity, \$612,400\.12$/ }).click();
    await expect(d.getByRole("checkbox", { name: /^401\(k\) ••3318/ })).toBeChecked();
    await expect(d.getByText("From 401(k) ••3318", { exact: true })).toBeVisible();
    await expect(d.getByText("$612,400.12", { exact: true }).first()).toBeVisible();
    await expect(d.getByRole("textbox", { name: "Balance in dollars" })).toHaveCount(0);
    await expect(page.getByRole("button", { name: "Save" })).toHaveCount(0);
    await expect.poll(() => sent.filter((s) => s.method === "PUT").map((s) => s.path)).toEqual(["/v1/retirement/people/person-matt/accounts/acc-fidelity-401k"]);

    await d.getByRole("checkbox", { name: /^401\(k\) ••3318/ }).click();
    const toast = page.getByRole("status").getByText("Matt's balance is typed in again.");
    await expect(toast).toBeVisible();
    await expect(d.getByRole("textbox", { name: "Balance in dollars" })).toHaveValue("612,400.12");
    await expect.poll(() => sent.filter((s) => s.method === "DELETE").map((s) => s.path)).toEqual(["/v1/retirement/people/person-matt/accounts/acc-fidelity-401k"]);
    await page.getByRole("button", { name: "Undo" }).click();
    await expect.poll(() => sent.filter((s) => s.method === "PUT")).toHaveLength(2);
    await expect(d.getByRole("checkbox", { name: /^401\(k\) ••3318/ })).toBeChecked();
    await page.keyboard.press("Escape");
    // The card behind the dialog follows: synced, from the one account.
    await expect(balanceRow(page, "Matt")).toHaveAccessibleName(/^Matt's balance today \$612,400\.12, synced .* from 401\(k\) ••3318\. Open$/);
  });

  test("a move names both people, and Undo gives the account back", async ({ page }) => {
    const sent = await open(page, "/retirement/", { retirement: "linked" });
    const d = await editor(page, "Matt");
    await d.getByRole("checkbox", { name: /counted for Kelly$/ }).click();
    await expect(page.getByRole("status").getByText("IRA ••5521 moved to Matt. Kelly's balance is typed in again.")).toBeVisible();
    await page.getByRole("button", { name: "Undo" }).click();
    await expect.poll(() => sent.filter((s) => s.method === "PUT").map((s) => s.path)).toEqual([
      "/v1/retirement/people/person-matt/accounts/acc-vanguard-ira",
      "/v1/retirement/people/person-kelly/accounts/acc-vanguard-ira",
    ]);
    await page.keyboard.press("Escape");
    await expect(page.getByText("Vanguard needs re-auth")).toBeVisible();
  });

  test("paused: the field is prefilled, not focused; Save types a balance; Fix is the owner's", async ({ page }) => {
    const sent = await open(page, "/retirement/", { retirement: "linked" });
    const d = await editor(page, "Kelly");
    const field = d.getByRole("textbox", { name: "Balance in dollars" });
    await expect(field).toHaveValue("416,672.81");
    await expect(field).not.toBeFocused();
    await expect(d.getByRole("button", { name: "Fix Vanguard" })).toBeVisible();
    await field.fill("420,000");
    await page.getByRole("button", { name: "Save" }).click();
    await expect.poll(() => sent.filter((s) => s.method === "PATCH").map((s) => s.body)).toEqual([{ balanceCents: 42_000_000 }]);
  });

  test("a member reads the links: no ticks, no Fix", async ({ page }) => {
    await open(page, "/retirement/", { retirement: "linked", me: "member" });
    const k = await editor(page, "Kelly");
    await expect(k.getByRole("checkbox")).toHaveCount(0);
    await expect(k.getByRole("button", { name: /^Fix/ })).toHaveCount(0);
    await expect(k.getByText(/Ask Matt to fix it in Accounts\.$/)).toBeVisible();
  });

  test("Hide balances: the caption stays, the card's amount is masked, the editor shows real amounts", async ({ page }) => {
    await page.addInitScript(() => localStorage.setItem("hide_balances", "true"));
    await open(page, "/retirement/", { retirement: "linked" });
    await expect(balanceRow(page, "Matt")).toHaveAccessibleName(/^Matt's balance today hidden, synced .* from 2 accounts\. Open$/);
    await expect(page.getByText(person("Linked", MATT).caption!.text)).toBeVisible();
    const d = await editor(page, "Matt");
    await expect(d.getByText("$1,007,700.58", { exact: true })).toBeVisible();
  });

  test("Add a person with a tick: created at the ticked sum, then linked", async ({ page }) => {
    const sent = await open(page, "/retirement/add/", { retirement: "mattAccounts", ready: (p) => expect(p.getByRole("heading", { level: 2, name: "Who are you adding?" })).toBeVisible() });
    await page.getByRole("textbox", { name: "Name" }).fill("Kelly");
    const year = page.getByRole("group", { name: "Birth month and year" });
    while (Number(await year.locator("[aria-live]").first().textContent()) > 1981) await year.getByRole("button", { name: "Previous year" }).click();
    await year.getByRole("button", { name: /^Jul/ }).click();
    await page.getByRole("button", { name: "Next", exact: true }).click();
    await page.getByRole("textbox", { name: "Salary, per year" }).fill("102,948");
    await page.getByRole("button", { name: "Next", exact: true }).click();
    await page.getByRole("checkbox", { name: /^IRA ••5521/ }).click();
    await page.getByRole("button", { name: "Next", exact: true }).click();
    await page.getByRole("button", { name: "Next", exact: true }).click();
    await page.getByRole("button", { name: "Next", exact: true }).click();
    await expect(page.getByText("$416,672.81 · synced from IRA ••5521")).toBeVisible();
    await page.getByRole("button", { name: "Save" }).click();
    await expect(page).toHaveURL(/\/retirement\/$/);
    const created = sent.filter((s) => s.method === "POST" && s.path === "/v1/retirement/people");
    expect(created).toHaveLength(1);
    expect((created[0]!.body as { balanceCents: number }).balanceCents).toBe(41_667_281);
    await expect.poll(() => sent.filter((s) => s.method === "PUT").map((s) => s.path)).toEqual(["/v1/retirement/people/person-kelly/accounts/acc-vanguard-ira"]);
  });

  test("Accounts: picking Kelly moves the Roth IRA, with Undo", async ({ page }) => {
    const sent = await open(page, "/accounts/", {
      retirement: "linked",
      connections: (list) => [...list, vanguard()],
      ready: (p) => expect(p.getByRole("button", { name: /^Roth IRA ••0912/ })).toBeVisible(),
    });
    await page.getByRole("button", { name: /^Roth IRA ••0912/ }).click();
    await page.getByRole("dialog", { name: "Roth IRA ••0912" }).getByRole("button", { name: /^Counts toward retirement/ }).click();
    await page.getByRole("dialog", { name: "Counts toward retirement" }).getByRole("radio", { name: "Kelly" }).click();
    const panel = page.getByRole("dialog", { name: "Roth IRA ••0912" });
    await expect(panel.getByRole("button", { name: /^Counts toward retirement/ })).toContainText("Kelly");
    await expect(page.getByRole("status").getByText("Roth IRA ••0912 moved to Kelly.")).toBeVisible();
    await page.getByRole("button", { name: "Undo" }).click();
    await expect.poll(() => sent.filter((s) => s.method === "PUT").map((s) => s.path)).toEqual([
      "/v1/retirement/people/person-kelly/accounts/acc-vanguard-roth",
      "/v1/retirement/people/person-matt/accounts/acc-vanguard-roth",
    ]);
    await expect(panel.getByRole("button", { name: /^Counts toward retirement/ })).toContainText("Matt");
  });
});
