import { expect, test, type Page } from "@playwright/test";
import overview from "../test/fixtures/overview-2026-11.json" with { type: "json" };
import {
  CHROME_ON_MAC,
  expectAxeClean,
  expectNoHorizontalOverflow,
  expectPageScreenshot,
  identityLog,
  mockApi,
  mockIdentity,
  mockPlaid,
  MODES,
  signedIn,
  type Conn,
} from "./support";

/**
 * Family accounts (web phase 4): Family as the owner (people, invites, the invite's code + QR) and as a member, Join
 * (a link's code at the confirm step; typed codes; the server's refusals), the member's Accounts and Overview (no bank
 * or account controls), and an invite link opened signed out coming back after sign-in. Light, dark and 150% text at
 * 1280 and 390, axe-clean, no overflow.
 */

test.use({ userAgent: CHROME_ON_MAC, timezoneId: "America/Chicago" });

type MockOptions = NonNullable<Parameters<typeof mockApi>[1]>;

async function open(
  page: Page,
  path: string,
  opts: { colorScheme?: "light" | "dark"; fontScale?: number } & Pick<MockOptions, "override" | "me" | "family" | "connections"> = {},
) {
  const { colorScheme = "light", fontScale = 1, ...mock } = opts;
  await page.clock.setFixedTime(new Date("2026-11-28T21:00:00Z"));
  await page.emulateMedia({ colorScheme, reducedMotion: "reduce" });
  const sent = await mockApi(page, mock);
  await mockPlaid(page, "success");
  await signedIn(page);
  await page.goto(path);
  if (fontScale !== 1) await page.addStyleTag({ content: `html { font-size: ${fontScale * 100}% !important; }` });
  await page.evaluate(() => document.fonts.ready);
  return sent;
}

const people = (page: Page) => page.getByRole("list", { name: "People" });

async function checks(page: Page, name: string) {
  await expectPageScreenshot(page, name);
  await expectAxeClean(page);
  await expectNoHorizontalOverflow(page);
}

for (const mode of MODES) {
  test.describe(`family ${mode.name}`, () => {
    test("Family (owner) matches the snapshot, is axe-clean and doesn't overflow", async ({ page }, info) => {
      await open(page, "/family/", mode);
      await expect(people(page).getByText("Joined Nov 20")).toBeVisible();
      await expect(page.getByText("Expires in 6 days")).toBeVisible();
      await checks(page, `family-owner-${info.project.name}-${mode.name}.png`);
    });

    test("the invite's code and QR match the snapshot and are axe-clean", async ({ page }, info) => {
      await open(page, "/family/", mode);
      await page.getByRole("button", { name: "Invite someone" }).click();
      const dialog = page.getByRole("dialog", { name: "Invite someone" });
      await dialog.getByRole("textbox", { name: "Email" }).fill("alex@example.com");
      await dialog.getByRole("button", { name: "Create invite" }).click();
      const ready = page.getByRole("dialog", { name: "Invite ready" });
      await expect(ready.getByRole("group", { name: "Invite code K 7 M P 2 Q X R" })).toBeVisible();
      await expect(ready.getByRole("img", { name: "QR code with the invite link" })).toBeVisible();
      await expect(ready.getByText("Expires in 7 days")).toBeVisible();
      await expect(page).toHaveScreenshot(`family-invite-${info.project.name}-${mode.name}.png`);
      await expectAxeClean(page);
    });

    test("Family (member) matches the snapshot and is axe-clean", async ({ page }, info) => {
      await open(page, "/family/", { ...mode, me: "member" });
      await expect(page.getByText("Matt links banks, changes account settings and invites people. Everything else you both can do.")).toBeVisible();
      await expect(page.getByRole("button", { name: "Leave family" })).toBeVisible();
      await checks(page, `family-member-${info.project.name}-${mode.name}.png`);
    });

    test("Join from a link (confirm step) matches the snapshot and is axe-clean", async ({ page }, info) => {
      await open(page, "/join/?code=K7MP2QXR", { ...mode, family: "solo", connections: () => [] });
      await expect(page.getByRole("heading", { level: 1, name: "Join this family?" })).toBeVisible();
      await expect(page.getByText("Code K7MP-2QXR")).toBeVisible();
      await checks(page, `join-confirm-${info.project.name}-${mode.name}.png`);
    });

    test("Join (typed code, didn't work) matches the snapshot and is axe-clean", async ({ page }, info) => {
      await open(page, "/join/", { ...mode, family: "solo", override: (m, p) => (m === "POST" && p === "/v1/family/join" ? { status: 404, body: { code: "invalid_code", message: "x", field: null } } : undefined) });
      await page.getByRole("textbox", { name: "Invite code" }).fill("k7mp2qxr");
      await page.getByRole("button", { name: "Continue" }).click();
      await page.getByRole("button", { name: "Join family" }).click();
      await expect(page.getByText("That code didn't work.", { exact: false })).toBeVisible();
      await expect(page.getByRole("textbox", { name: "Invite code" })).toHaveValue("K7MP-2QXR");
      await checks(page, `join-invalid-${info.project.name}-${mode.name}.png`);
    });

    test("Accounts (member) shows no bank or account controls; matches the snapshot", async ({ page }, info) => {
      await open(page, "/accounts/", {
        ...mode,
        me: "member",
        connections: (list: Conn[]) => list.map((c, i) => (i === 0 ? c : { ...c, status: "needs_reauth" })),
      });
      await expect(page.getByText("Matt manages the family's banks and account settings.")).toBeVisible();
      // 2 banks, 1 to fix: the summary's note (the closed bodies keep theirs, hidden).
      await expect(page.getByText("Matt can reconnect it in Accounts.").filter({ visible: true })).toBeVisible();
      await expect(page.getByRole("button", { name: "Manage Plaid accounts" })).toHaveCount(0);
      await expect(page.getByRole("button", { name: "Link another account" })).toHaveCount(0);
      await expect(page.getByRole("button", { name: /^Fix connection/ })).toHaveCount(0);
      await expect(page.getByRole("link", { name: "Family 2 people" })).toBeVisible();
      await checks(page, `accounts-member-${info.project.name}-${mode.name}.png`);
    });
  });
}

test.describe("family flows", () => {
  test("Remove asks first, then the member leaves the list", async ({ page }) => {
    const sent = await open(page, "/family/");
    await page.getByRole("button", { name: "Remove Kelly from the family" }).click();
    await page.getByRole("alertdialog", { name: "Remove Kelly?" }).getByRole("button", { name: "Remove" }).click();
    await expect(page.getByRole("status").getByText("Kelly was removed from the family.")).toBeVisible();
    await expect(people(page).getByText("Kelly")).toHaveCount(0);
    expect(sent.some((r) => r.method === "DELETE" && r.path === "/v1/family/members/user-kelly")).toBe(true);
  });

  test("join from a link: the whole data set reloads and Overview opens on the family's data", async ({ page }) => {
    const sent = await open(page, "/join/?code=k7mp-2qxr", { family: "solo" });
    await page.getByRole("button", { name: "Join family" }).click();
    await expect(page.getByRole("heading", { level: 1, name: "Overview" })).toBeVisible();
    await expect(page.getByRole("status").getByText("You joined Matt's family.")).toBeVisible();
    expect(sent.find((r) => r.path === "/v1/family/join")!.body).toEqual({ code: "K7MP2QXR" });
    // /me reloaded after the join: the member's role.
    const join = sent.findIndex((r) => r.path === "/v1/family/join");
    expect(sent.slice(join).some((r) => r.method === "GET" && r.path === "/v1/me")).toBe(true);
    await page.getByRole("link", { name: "Accounts" }).first().click();
    await expect(page.getByText("Matt manages the family's banks and account settings.")).toBeVisible();
  });

  test("has_banks keeps you on the confirm step and says why", async ({ page }) => {
    await open(page, "/join/?code=K7MP2QXR", {
      family: "solo",
      override: (m, p) => (m === "POST" && p === "/v1/family/join" ? { status: 409, body: { code: "has_banks", message: "Remove your linked banks before joining a family.", field: null } } : undefined),
    });
    await page.getByRole("button", { name: "Join family" }).click();
    await expect(page.getByRole("alert").getByText("Unlink your banks first (Accounts).", { exact: false })).toBeVisible();
    await expect(page.getByRole("heading", { level: 1, name: "Join this family?" })).toBeVisible();
  });

  test("a member leaves and lands on Overview", async ({ page }) => {
    await open(page, "/family/", { me: "member" });
    await page.getByRole("button", { name: "Leave family" }).click();
    await page.getByRole("alertdialog", { name: "Leave Matt's family?" }).getByRole("button", { name: "Leave" }).click();
    await expect(page.getByRole("heading", { level: 1, name: "Overview" })).toBeVisible();
    await expect(page.getByRole("status").getByText("You left the family. This is a fresh, empty account.")).toBeVisible();
  });

  test("Overview with no bank: an owner can link or enter a code; a member is told the owner links banks", async ({ page }) => {
    const noBank = (m: string, p: string) => (m === "GET" && p === "/v1/overview" ? { status: 200, body: { ...overview, connections: [] } } : undefined);
    await open(page, "/", { connections: () => [], override: noBank });
    await expect(page.getByRole("button", { name: "Link your bank" })).toBeVisible();
    await page.getByRole("link", { name: "Have an invite code?" }).click();
    await expect(page.getByRole("heading", { level: 1, name: "Join a family" })).toBeVisible();

    await page.unrouteAll({ behavior: "ignoreErrors" });
    await mockApi(page, { me: "member", connections: () => [], override: noBank });
    await page.goto("/");
    await expect(page.getByRole("heading", { name: "No bank linked yet" })).toBeVisible();
    await expect(page.getByText("Matt links banks for the family. Purchases show here once they do.")).toBeVisible();
    await expect(page.getByRole("button", { name: "Link your bank" })).toHaveCount(0);
  });

  test("an invite link opened signed out goes through sign-in and comes back to the code", async ({ page }) => {
    await page.clock.setFixedTime(new Date("2026-11-28T21:00:00Z"));
    await mockApi(page, { family: "solo" });
    await mockIdentity(page, "ok");
    await page.goto("/join/?code=K7MP2QXR");
    await expect(page.getByRole("heading", { level: 1, name: "QualitySpend" })).toBeVisible();
    await expect(page.getByText("Sign in with the email your invite was sent to.", { exact: false })).toBeVisible();
    await page.getByRole("button", { name: "Continue with Google" }).click();
    await expect(page.getByRole("heading", { level: 1, name: "Join this family?" })).toBeVisible();
    await expect(page).toHaveURL(/\/join\/?\?code=K7MP2QXR$/);
    expect(await identityLog(page)).toEqual(["signIn:google"]);
  });
});
