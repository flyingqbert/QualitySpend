import { defineConfig, devices } from "@playwright/test";

const PORT = 3100;

/**
 * Catalog snapshots + axe (PLAN §8): light, dark and 150% text at 1280 and 390, against the static catalog export
 * (`pnpm build:catalog`) on a plain static server.
 */
export default defineConfig({
  testDir: "./e2e",
  fullyParallel: true,
  forbidOnly: !!process.env.CI,
  retries: 0,
  reporter: [["list"]],
  snapshotPathTemplate: "{testDir}/__screenshots__/{testFilePath}/{arg}{ext}",
  expect: { toHaveScreenshot: { maxDiffPixelRatio: 0.001, animations: "disabled", caret: "hide" } },
  use: { baseURL: `http://127.0.0.1:${PORT}`, trace: "retain-on-failure" },
  projects: [
    { name: "desktop", use: { ...devices["Desktop Chrome"], viewport: { width: 1280, height: 900 } } },
    { name: "phone", use: { ...devices["Desktop Chrome"], viewport: { width: 390, height: 844 }, hasTouch: true } },
  ],
  webServer: {
    command: `pnpm build:catalog && node scripts/serve-static.mjs out-catalog ${PORT}`,
    url: `http://127.0.0.1:${PORT}/_catalog/`,
    reuseExistingServer: !process.env.CI,
    timeout: 180_000,
  },
});
