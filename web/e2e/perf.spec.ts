import { expect, test } from "@playwright/test";
import { CHROME_ON_MAC, mockApi, signedIn } from "./support";

/**
 * PLAN §10 P5: Overview's Largest Contentful Paint is under 2 s, measured with the browser's own Performance API (no
 * Lighthouse) on the static production build (`next build`; the dev sign-in, which the e2e builds include, is the only
 * difference from `pnpm build`), with the API mocked so only the app's own work counts. The CPU runs 4× slower (a
 * mid-range phone); the network isn't throttled (the files are on localhost). `pnpm perf` runs this after the size check.
 */

test.use({ userAgent: CHROME_ON_MAC, timezoneId: "America/Chicago" });

const LCP_BUDGET_MS = 2_000;

test("Overview: LCP under 2 s", async ({ page, browserName }, info) => {
  test.skip(browserName !== "chromium", "CPU throttling and LCP entries are Chromium's");
  await page.clock.setFixedTime(new Date("2026-11-28T21:00:00Z"));
  await mockApi(page);
  await signedIn(page);
  const cdp = await page.context().newCDPSession(page);
  await cdp.send("Emulation.setCPUThrottlingRate", { rate: 4 });

  await page.goto("/");
  await expect(page.getByRole("heading", { name: "Spent in November" })).toBeVisible();
  await page.evaluate(() => document.fonts.ready);
  const lcp = await page.evaluate(
    () =>
      new Promise<{ time: number; element: string }>((resolve) => {
        // Two frames after the content is on screen: any later, larger paint has been reported.
        requestAnimationFrame(() =>
          requestAnimationFrame(() =>
            new PerformanceObserver((list) => {
              const last = list.getEntries().at(-1) as PerformanceEntry & { element?: Element | null };
              const el = last.element;
              resolve({ time: last.startTime, element: el ? `${el.tagName.toLowerCase()} “${(el.textContent ?? "").trim().slice(0, 40)}”` : "?" });
            }).observe({ type: "largest-contentful-paint", buffered: true }),
          ),
        );
      }),
  );
  await cdp.send("Emulation.setCPUThrottlingRate", { rate: 1 });
  info.annotations.push({ type: "LCP", description: `${Math.round(lcp.time)} ms (${lcp.element}), ${info.project.name}` });
  console.log(`Overview LCP (${info.project.name}, 4× CPU): ${Math.round(lcp.time)} ms on ${lcp.element}`);
  expect(lcp.time).toBeLessThan(LCP_BUDGET_MS);
});
