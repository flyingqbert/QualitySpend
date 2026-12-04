import AxeBuilder from "@axe-core/playwright";
import { expect, test, type Page, type Request } from "@playwright/test";
import devices from "../test/fixtures/devices.json" with { type: "json" };
import me from "../test/fixtures/me.json" with { type: "json" };

/**
 * App shell + Accounts + Sign in (PLAN §8, P0): light, dark and 150% text at 1280 and 390, axe-clean, against the dev
 * export (`pnpm build:catalog`, NEXT_PUBLIC_DEV_AUTH=1) with the API mocked from :shared's fixtures.
 */

const API = "http://localhost:8080";
const CHROME_ON_MAC = "Mozilla/5.0 (Macintosh; Intel Mac OS X 10_15_7) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/140.0.0.0 Safari/537.36";
const MODES = [
  { name: "light", colorScheme: "light" as const, fontScale: 1 },
  { name: "dark", colorScheme: "dark" as const, fontScale: 1 },
  { name: "font150", colorScheme: "light" as const, fontScale: 1.5 },
];
const CORS = {
  "access-control-allow-origin": "*",
  "access-control-allow-methods": "GET, POST, PUT, PATCH, DELETE",
  "access-control-allow-headers": "authorization, content-type, x-device-id, x-device-name, x-device-platform, x-time-zone, x-client-version, x-client-platform",
};

test.use({ userAgent: CHROME_ON_MAC });

type Handler = (req: Request) => { status: number; body?: unknown } | undefined;

/** Mocks the API; [override] answers first. Returns the requests the app made. */
async function mockApi(page: Page, override?: Handler) {
  const requests: Request[] = [];
  await page.route(`${API}/**`, async (route) => {
    const req = route.request();
    if (req.method() === "OPTIONS") return route.fulfill({ status: 204, headers: CORS });
    requests.push(req);
    const path = new URL(req.url()).pathname;
    const answer =
      override?.(req) ??
      (req.method() === "GET" && path === "/v1/me"
        ? { status: 200, body: me }
        : req.method() === "GET" && path === "/v1/devices"
          ? { status: 200, body: devices }
          : req.method() === "DELETE" && path.startsWith("/v1/devices/")
            ? { status: 204 }
            : { status: 404, body: { code: "not_found", message: "Not found", field: null } });
    return route.fulfill({
      status: answer.status,
      headers: { ...CORS, "content-type": "application/json" },
      body: answer.body === undefined ? "" : JSON.stringify(answer.body),
    });
  });
  return requests;
}

/** Signed in as the dev user without going through the form (each test gets a fresh context). */
async function signedIn(page: Page) {
  await page.addInitScript(() => {
    if (sessionStorage.getItem("qs.devUser") === null) {
      sessionStorage.setItem("qs.devUser", "matt");
      sessionStorage.setItem("qs.devApiBase", "http://localhost:8080");
    }
    localStorage.setItem("qs.deviceId", "3f1c2d9e-5b7a-4c1e-9d2f-0a1b2c3d4e5f");
  });
}

async function settle(page: Page, fontScale: number) {
  if (fontScale !== 1) await page.addStyleTag({ content: `html { font-size: ${fontScale * 100}% !important; }` });
  await page.evaluate(() => document.fonts.ready);
}

async function openAccounts(page: Page, colorScheme: "light" | "dark", fontScale: number) {
  await page.clock.setFixedTime(new Date("2026-11-28T21:00:00Z"));
  await page.emulateMedia({ colorScheme, reducedMotion: "reduce" });
  await mockApi(page);
  await signedIn(page);
  await page.goto("/accounts/");
  await expect(page.getByRole("heading", { level: 1, name: "Accounts" })).toBeVisible();
  await expect(page.getByText("This device · active now")).toBeVisible();
  await settle(page, fontScale);
}

async function openSignIn(page: Page, colorScheme: "light" | "dark", fontScale: number) {
  await page.emulateMedia({ colorScheme, reducedMotion: "reduce" });
  await page.goto("/sign-in/?reason=device_signed_out");
  await expect(page.getByRole("button", { name: "Continue" })).toBeVisible();
  await settle(page, fontScale);
}

async function expectAxeClean(page: Page) {
  const results = await new AxeBuilder({ page }).analyze();
  const blocking = results.violations.filter((v) => v.impact === "serious" || v.impact === "critical");
  expect(blocking.map((v) => `${v.id}: ${v.help} (${v.nodes.map((n) => n.target.join(" ")).join(", ")})`)).toEqual([]);
}

async function expectNoHorizontalOverflow(page: Page) {
  const overflow = await page.evaluate(() => document.documentElement.scrollWidth - document.documentElement.clientWidth);
  expect(overflow).toBeLessThanOrEqual(0);
}

for (const mode of MODES) {
  test.describe(`shell ${mode.name}`, () => {
    test("Accounts matches the snapshot, is axe-clean and doesn't overflow", async ({ page }, info) => {
      await openAccounts(page, mode.colorScheme, mode.fontScale);
      await expect(page).toHaveScreenshot(`accounts-${info.project.name}-${mode.name}.png`, { fullPage: true });
      await expectAxeClean(page);
      await expectNoHorizontalOverflow(page);
    });

    test("Sign in matches the snapshot, is axe-clean and doesn't overflow", async ({ page }, info) => {
      await openSignIn(page, mode.colorScheme, mode.fontScale);
      await expect(page).toHaveScreenshot(`sign-in-${info.project.name}-${mode.name}.png`, { fullPage: true });
      await expectAxeClean(page);
      await expectNoHorizontalOverflow(page);
    });
  });
}

for (const mode of MODES) {
  test.describe(`shell states ${mode.name}`, () => {
    test("a placeholder route (Rules) matches the snapshot, is axe-clean and doesn't overflow", async ({ page }, info) => {
      await page.emulateMedia({ colorScheme: mode.colorScheme, reducedMotion: "reduce" });
      await mockApi(page);
      await signedIn(page);
      await page.goto("/rules/");
      await expect(page.getByRole("heading", { level: 2, name: "Not on the web yet" })).toBeVisible();
      await settle(page, mode.fontScale);
      await expect(page).toHaveScreenshot(`placeholder-rules-${info.project.name}-${mode.name}.png`, { fullPage: true });
      await expectAxeClean(page);
      await expectNoHorizontalOverflow(page);
    });

    test("the 426 banner above a page matches the snapshot, is axe-clean and doesn't overflow", async ({ page }, info) => {
      await page.emulateMedia({ colorScheme: mode.colorScheme, reducedMotion: "reduce" });
      await mockApi(page, (req) =>
        new URL(req.url()).pathname === "/v1/me" ? { status: 426, body: { code: "upgrade_required", message: "Too old", field: null } } : undefined,
      );
      await signedIn(page);
      await page.goto("/rules/");
      await expect(page.getByRole("alert").filter({ hasText: "This version of QualitySpend is out of date." })).toBeVisible();
      await settle(page, mode.fontScale);
      await expect(page).toHaveScreenshot(`upgrade-banner-${info.project.name}-${mode.name}.png`, { fullPage: true });
      await expectAxeClean(page);
      await expectNoHorizontalOverflow(page);
    });

    test("Sign in without a notice matches the snapshot, is axe-clean and doesn't overflow", async ({ page }, info) => {
      await page.emulateMedia({ colorScheme: mode.colorScheme, reducedMotion: "reduce" });
      await page.goto("/sign-in/");
      await expect(page.getByRole("button", { name: "Continue" })).toBeVisible();
      await expect(page.getByText("This device was signed out. Sign in again.")).toHaveCount(0);
      await settle(page, mode.fontScale);
      await expect(page).toHaveScreenshot(`sign-in-plain-${info.project.name}-${mode.name}.png`, { fullPage: true });
      await expectAxeClean(page);
      await expectNoHorizontalOverflow(page);
    });
  });
}

test.describe("session", () => {
  test("dev user signs in, sees this browser as Chrome on Mac (web), and signs out of this device", async ({ page }, info) => {
    await page.clock.setFixedTime(new Date("2026-11-28T21:00:00Z"));
    const requests = await mockApi(page);
    await page.goto("/accounts/");
    await expect(page).toHaveURL(/\/sign-in\/$/);

    await page.getByRole("textbox", { name: "User name" }).fill("Matt");
    await expect(page.getByText("Signs in as Bearer dev-matt.")).toBeVisible();
    await page.getByRole("button", { name: "Continue" }).click();
    await expect(page.getByRole("heading", { level: 1, name: "Overview" })).toBeVisible();
    // The sidebar's "who's signed in" line (phones have bottom tabs instead).
    if (info.project.name === "desktop") await expect(page.getByText("Matt · Chrome on Mac")).toBeVisible();

    await page.getByRole("navigation", { name: "Main" }).getByRole("link", { name: "Accounts" }).click();
    const list = page.getByRole("list", { name: "Signed-in devices" });
    await expect(list.getByRole("listitem").first()).toHaveText(/Chrome on Mac\s*This device · active now/);
    await expect(list.getByRole("listitem")).toHaveCount(3);

    const call = requests.find((r) => new URL(r.url()).pathname === "/v1/devices")!;
    const h = call.headers();
    expect(h.authorization).toBe("Bearer dev-matt");
    expect(h["x-device-name"]).toBe("Chrome on Mac");
    expect(h["x-device-platform"]).toBe("web");
    expect(h["x-client-platform"]).toBe("web");
    expect(h["x-client-version"]).toMatch(/^0\.1\.0\+/);
    expect(h["x-device-id"]).toMatch(/^[0-9a-f-]{36}$/);
    expect(h["x-time-zone"]).toBeTruthy();

    const opener = page.getByRole("button", { name: "Sign out of this device" });
    await opener.click();
    const dialog = page.getByRole("alertdialog", { name: "Sign out of this device?" });
    await expect(dialog).toBeVisible();
    await dialog.getByRole("button", { name: "Sign out" }).click();
    await expect(page).toHaveURL(/\/sign-in\/$/);
    expect(requests.some((r) => r.method() === "DELETE" && new URL(r.url()).pathname === `/v1/devices/${me.deviceId}`)).toBe(true);
    expect(await page.evaluate(() => sessionStorage.getItem("qs.devUser"))).toBeNull();
  });

  test("signed out from another device: one trip to Sign in with the reason", async ({ page }) => {
    await mockApi(page, () => ({ status: 401, body: { code: "device_signed_out", message: "Signed out", field: null } }));
    await page.addInitScript(() => {
      // Sign in only on the first load of this test, not after the app signs out.
      if (!window.name) {
        window.name = "started";
        sessionStorage.setItem("qs.devUser", "matt");
        sessionStorage.setItem("qs.devApiBase", "http://localhost:8080");
      }
    });
    await page.goto("/accounts/");
    await expect(page).toHaveURL(/\/sign-in\/\?reason=device_signed_out$/);
    await expect(page.getByText("This device was signed out. Sign in again.")).toBeVisible();
  });

  test("426 shows the blocking upgrade banner with Reload", async ({ page }) => {
    await mockApi(page, (req) =>
      new URL(req.url()).pathname === "/v1/devices" ? { status: 426, body: { code: "upgrade_required", message: "Too old", field: null } } : undefined,
    );
    await signedIn(page);
    await page.goto("/accounts/");
    const banner = page.getByRole("alert").filter({ hasText: "This version of QualitySpend is out of date. Update the app to keep going." });
    await expect(banner).toBeVisible();
    await expect(banner.getByRole("button", { name: "Reload" })).toBeVisible();
    await expect(page.locator("main#main")).toHaveAttribute("inert", "");
  });

  test("Appearance: Dark sticks across a reload", async ({ page }) => {
    await openAccounts(page, "light", 1);
    await page.getByRole("tab", { name: "Dark" }).click();
    await expect(page.locator("html")).toHaveAttribute("data-theme", "dark");
    await page.reload();
    await expect(page.locator("html")).toHaveAttribute("data-theme", "dark");
    await expect(page.getByRole("tab", { name: "Dark" })).toHaveAttribute("aria-selected", "true");
    await page.getByRole("tab", { name: "System" }).click();
    await expect(page.locator("html")).not.toHaveAttribute("data-theme", /.+/);
  });
});

test.describe("static export", () => {
  for (const path of ["/plaid/oauth/?oauth_state_id=x", "/sign-in/?apiKey=x"]) {
    test(`${path} loads from a plain static server`, async ({ page }) => {
      const res = await page.goto(path);
      expect(res?.status()).toBe(200);
      await expect(page.getByRole("heading", { level: 1 })).toBeVisible();
    });
  }
});
