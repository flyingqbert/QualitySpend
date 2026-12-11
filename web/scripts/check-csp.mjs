// Opens every page of the site in Chromium and fails on any Content-Security-Policy violation or blocked script
// (deploy/PLAN.md D3). Signed out, each page lands on Sign in, which loads Firebase's sign-in code.
// Usage: node scripts/check-csp.mjs <base-url>   e.g. https://qualityspend.web.app or a local serve-static with headers
import { chromium } from "@playwright/test";

const base = (process.argv[2] ?? "http://127.0.0.1:3200").replace(/\/$/, "");
const PAGES = ["/", "/sign-in/", "/transactions/", "/review/", "/budgets/", "/budgets/edit/", "/budgets/category/", "/year/", "/categories/", "/rules/",
  "/accounts/", "/retirement/", "/retirement/add/", "/transaction/split/", "/plaid/oauth/", "/no-such-page/"];

const browser = await chromium.launch();
const problems = [];
try {
  const page = await browser.newPage();
  await page.exposeFunction("__cspViolation", (v) => problems.push(`${page.url()}: ${v}`));
  await page.addInitScript(() => {
    document.addEventListener("securitypolicyviolation", (e) =>
      window.__cspViolation(`${e.violatedDirective} blocked ${e.blockedURI || "inline"} (${e.sourceFile}:${e.lineNumber})`),
    );
  });
  page.on("console", (m) => {
    if (m.type() === "error" && /Content.Security.Policy|Refused to/i.test(m.text())) problems.push(`${page.url()}: ${m.text()}`);
  });
  for (const path of PAGES) {
    const response = await page.goto(base + path, { waitUntil: "networkidle" });
    const csp = response?.headers()["content-security-policy"];
    if (!csp) problems.push(`${path}: no Content-Security-Policy header`);
    await page.waitForTimeout(300);
  }
  // Sign in's buttons must have rendered, so Firebase loaded and ran under the policy.
  await page.goto(`${base}/sign-in/`, { waitUntil: "networkidle" });
  if (!(await page.getByRole("button", { name: "Continue with Google" }).isVisible())) problems.push("Sign in: no Google button");
} finally {
  await browser.close();
}
if (problems.length) {
  console.error(`CSP check failed (${problems.length}):\n${problems.join("\n")}`);
  process.exit(1);
}
console.log(`CSP check: ${PAGES.length} pages on ${base}, no violations`);
