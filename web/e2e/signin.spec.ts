import { expect, test, type Page } from "@playwright/test";
import errors from "../test/golden/errors.json" with { type: "json" };
import { CHROME_ON_MAC, expectAxeClean, expectNoHorizontalOverflow, identityLog, mockApi, mockIdentity, MODES, type IdentityMode } from "./support";

/**
 * Sign in with Google, Apple and email (P2 part b) against a stand-in identity provider (`window.__qsTestIdentity`,
 * dev builds only: the Firebase web app isn't registered yet, and nothing here talks to Google). Light, dark and 150%
 * text at 1280 and 390, axe-clean, no overflow; then the flows, and the terminal sign-outs that come back here.
 */

test.use({ userAgent: CHROME_ON_MAC, timezoneId: "America/Chicago" });

const LINK = "/sign-in/?apiKey=k&oobCode=abc&mode=signIn&lang=en";
const deleted = errors.cases.find((c) => c.code === "account_deleted")!.expected;
const signedOut = errors.cases.find((c) => c.code === "device_signed_out")!.expected;

async function open(page: Page, opts: { colorScheme?: "light" | "dark"; fontScale?: number; identity?: IdentityMode; path?: string; email?: string } = {}) {
  const { colorScheme = "light", fontScale = 1, identity = "ok", path = "/sign-in/", email } = opts;
  await page.clock.setFixedTime(new Date("2026-11-28T21:00:00Z"));
  await page.emulateMedia({ colorScheme, reducedMotion: "reduce" });
  const sent = await mockApi(page);
  await mockIdentity(page, identity);
  if (email) await page.addInitScript((e) => localStorage.setItem("qs.emailForSignIn", e), email);
  await page.goto(path);
  await expect(page.getByRole("heading", { level: 1, name: "QualitySpend" })).toBeVisible();
  if (fontScale !== 1) await page.addStyleTag({ content: `html { font-size: ${fontScale * 100}% !important; }` });
  await page.evaluate(() => document.fonts.ready);
  return sent;
}

const buttons = (page: Page) => page.getByRole("region", { name: "Sign in" });

async function openEmail(page: Page) {
  await page.getByRole("button", { name: "Continue with email" }).click();
  return page.getByRole("dialog", { name: "Continue with email" });
}

for (const mode of MODES) {
  test.describe(`sign in ${mode.name}`, () => {
    test("Google, Apple and email match the snapshot, are axe-clean and don't overflow", async ({ page }, info) => {
      await open(page, mode);
      await expect(buttons(page).getByRole("button")).toHaveText(["Continue with Apple", "Continue with Google", "Continue with email"]);
      await expect(page).toHaveScreenshot(`signin-providers-${info.project.name}-${mode.name}.png`, { fullPage: true });
      await expectAxeClean(page);
      await expectNoHorizontalOverflow(page);
    });

    test("a failed sign-in's message matches the snapshot and is axe-clean", async ({ page }, info) => {
      await open(page, { ...mode, identity: "fail" });
      await page.getByRole("button", { name: "Continue with Google" }).click();
      await expect(buttons(page).getByRole("alert")).toHaveText("Couldn't sign in with Google. Try again.");
      await expect(buttons(page)).toHaveScreenshot(`signin-failed-${info.project.name}-${mode.name}.png`);
      await expectAxeClean(page);
    });

    test("the email sheet matches the snapshot and is axe-clean", async ({ page }, info) => {
      await open(page, mode);
      const sheet = await openEmail(page);
      await sheet.getByRole("textbox", { name: "Email address" }).fill("matt@example");
      await sheet.getByRole("button", { name: "Send sign-in link" }).click();
      await expect(sheet.getByText("Enter a valid email address.")).toBeVisible();
      await expect(sheet).toHaveScreenshot(`signin-email-${info.project.name}-${mode.name}.png`);
      await expectAxeClean(page);
    });

    test("Check your email matches the snapshot and is axe-clean", async ({ page }, info) => {
      await open(page, mode);
      const sheet = await openEmail(page);
      await sheet.getByRole("textbox", { name: "Email address" }).fill("matt@example.com");
      await sheet.getByRole("button", { name: "Send sign-in link" }).click();
      const sent = page.getByRole("dialog", { name: "Check your email" });
      await expect(sent.getByText("Resend in 0:30")).toBeVisible();
      await expect(sent).toHaveScreenshot(`signin-email-sent-${info.project.name}-${mode.name}.png`);
      await expectAxeClean(page);
    });

    test("an email link opened in another browser asks for the address; matches the snapshot and is axe-clean", async ({ page }, info) => {
      await open(page, { ...mode, path: LINK });
      await expect(page.getByRole("heading", { name: "Finish signing in" })).toBeVisible();
      await expect(page).toHaveScreenshot(`signin-confirm-email-${info.project.name}-${mode.name}.png`, { fullPage: true });
      await expectAxeClean(page);
      await expectNoHorizontalOverflow(page);
    });

    test("finishing an email link matches the snapshot and is axe-clean", async ({ page }, info) => {
      await open(page, { ...mode, identity: "hang", path: LINK, email: "matt@example.com" });
      await expect(page.getByRole("status").filter({ hasText: "Finishing sign-in…" })).toBeVisible();
      await expect(page).toHaveScreenshot(`signin-finishing-${info.project.name}-${mode.name}.png`, { fullPage: true });
      await expectAxeClean(page);
    });

    test("Your account was deleted (after Delete account) matches the snapshot and is axe-clean", async ({ page }, info) => {
      await open(page, { ...mode, path: "/sign-in/?reason=account_deleted" });
      await expect(page.getByText(deleted.message)).toBeVisible();
      await expect(page).toHaveScreenshot(`signin-account-deleted-${info.project.name}-${mode.name}.png`, { fullPage: true });
      await expectAxeClean(page);
      await expectNoHorizontalOverflow(page);
    });
  });
}

test.describe("sign in flows", () => {
  test("Continue with Google signs in, lands on Overview, and requests carry the identity token", async ({ page }) => {
    const sent = await open(page);
    await page.getByRole("button", { name: "Continue with Google" }).click();
    await expect(page.getByRole("heading", { level: 1, name: "Overview" })).toBeVisible();
    expect(await identityLog(page)).toEqual(["signIn:google"]);
    expect(sent.some((r) => r.path === "/v1/me")).toBe(true);
    // Firebase keeps the user (local persistence): a reload stays signed in.
    await page.reload();
    await expect(page.getByRole("heading", { level: 1, name: "Overview" })).toBeVisible();
  });

  test("the request headers carry Bearer <ID token>, never a dev token", async ({ page }) => {
    await open(page);
    const request = page.waitForRequest((r) => r.url().endsWith("/v1/me") && r.method() === "GET");
    await page.getByRole("button", { name: "Continue with Apple" }).click();
    expect((await request).headers().authorization).toBe("Bearer firebase-id-token");
  });

  test("email: send, then the link opened here finishes sign-in without asking again", async ({ page }) => {
    await open(page);
    const sheet = await openEmail(page);
    await sheet.getByRole("textbox", { name: "Email address" }).fill("matt@example.com");
    await sheet.getByRole("textbox", { name: "Email address" }).press("Enter");
    await expect(page.getByRole("dialog", { name: "Check your email" }).getByRole("status")).toHaveText(
      "We sent a link to matt@example.com. Open it in this browser to finish signing in.",
    );
    expect(await identityLog(page)).toEqual([`sendEmailLink:matt@example.com ${new URL(page.url()).origin}/sign-in/`]);
    await page.goto(LINK);
    await expect(page.getByRole("heading", { level: 1, name: "Overview" })).toBeVisible();
    expect((await identityLog(page)).at(-1)).toBe("completeEmailLink:matt@example.com");
    expect(await page.evaluate(() => localStorage.getItem("qs.emailForSignIn"))).toBeNull();
  });

  test("a spent email link says so and offers the buttons again", async ({ page }) => {
    await open(page, { identity: "fail", path: LINK, email: "matt@example.com" });
    await expect(buttons(page).getByRole("alert")).toHaveText("That link has expired or was already used. Send a new one.");
    await expect(page).toHaveURL(/\/sign-in\/$/);
  });

  test("account_deleted from the API: one trip to Sign in with the reason, signed out of the identity provider", async ({ page }) => {
    await page.clock.setFixedTime(new Date("2026-11-28T21:00:00Z"));
    await mockApi(page, { override: () => ({ status: 401, body: { code: "account_deleted", message: "Deleted", field: null } }) });
    await mockIdentity(page, "ok", { user: true });
    await page.goto("/accounts/");
    await expect(page).toHaveURL(/\/sign-in\/\?reason=account_deleted$/);
    await expect(page.getByText(deleted.message)).toBeVisible();
    expect(await identityLog(page)).toEqual(["signOut"]);
    await expect(buttons(page).getByRole("button", { name: "Continue with Google" })).toBeVisible();
  });

  test("not_invited from the API (a new sign-in that isn't on the invite list): Sign in says so, signed out of the identity provider", async ({ page }) => {
    const notInvited = errors.cases.find((c) => c.code === "not_invited")!.expected;
    await mockApi(page, { override: () => ({ status: 403, body: { code: "not_invited", message: "Not invited", field: null } }) });
    await mockIdentity(page, "ok", { user: true });
    await page.goto("/");
    await expect(page).toHaveURL(/\/sign-in\/\?reason=not_invited$/);
    await expect(page.getByText(notInvited.message)).toBeVisible();
    expect(await identityLog(page)).toEqual(["signOut"]);
  });

  test("device_signed_out from the API: Sign in says this device was signed out", async ({ page }) => {
    await mockApi(page, { override: () => ({ status: 401, body: { code: "device_signed_out", message: "Signed out", field: null } }) });
    await mockIdentity(page, "ok", { user: true });
    await page.goto("/review/");
    await expect(page).toHaveURL(/\/sign-in\/\?reason=device_signed_out$/);
    await expect(page.getByText(signedOut.message)).toBeVisible();
    expect(await identityLog(page)).toEqual(["signOut"]);
  });
});
