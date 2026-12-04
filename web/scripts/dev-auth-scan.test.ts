// @vitest-environment node
import { mkdirSync, mkdtempSync, readFileSync, rmSync, writeFileSync } from "node:fs";
import { tmpdir } from "node:os";
import { join } from "node:path";
import { afterEach, describe, expect, it } from "vitest";
import { FORBIDDEN, scanForDevAuth } from "./dev-auth-scan.mjs";

/**
 * PLAN §6: the production export must hold no dev-auth code or strings. `pnpm build` runs the scan on the real export
 * (assert-no-dev-auth.mjs); this pins down what it catches, and that its strings are still the dev code's own (a
 * renamed string would otherwise make the grep pass vacuously).
 */

const dirs: string[] = [];
function exportDir(files: Record<string, string>) {
  const dir = mkdtempSync(join(tmpdir(), "qs-scan-"));
  dirs.push(dir);
  for (const [name, text] of Object.entries(files)) {
    mkdirSync(join(dir, name, ".."), { recursive: true });
    writeFileSync(join(dir, name), text);
  }
  return dir;
}
afterEach(() => {
  for (const d of dirs.splice(0)) rmSync(d, { recursive: true, force: true });
});

describe("production bundle dev-auth scan", () => {
  it("passes a clean export", () => {
    const dir = exportDir({ "index.html": "<h1>QualitySpend</h1>", "_next/static/chunks/app.js": 'fetch("/v1/me")', "img/logo.png": "dev-" });
    expect(scanForDevAuth(dir)).toEqual([]);
  });

  it.each(FORBIDDEN)("fails an export containing %j", (s) => {
    const dir = exportDir({ "_next/static/chunks/page.js": `var x=${JSON.stringify(`…${s}…`)};` });
    expect(scanForDevAuth(dir)).toEqual([`_next/static/chunks/page.js: "${s}"`]);
  });

  it("looks in html, txt, json and css too", () => {
    const dir = exportDir({ "sign-in/index.html": "Continue as dev user", "sign-in/index.txt": "qs.devUser", "a.json": "{}", "b.css": "" });
    expect(scanForDevAuth(dir).sort()).toEqual(['sign-in/index.html: "Continue as dev user"', 'sign-in/index.txt: "qs.devUser"']);
  });

  it("forbids the strings the dev-only code really contains", () => {
    const src = (p: string) => readFileSync(join(__dirname, "..", "src", p), "utf8");
    const dev = [src("auth/devAuth.ts"), src("features/signin/DevSignIn.tsx"), src("features/accounts/DevTools.tsx"), src("auth/SessionProvider.tsx")].join("\n");
    for (const s of ["dev-", "Continue as dev user", "Signs in as Bearer", "DEV_AUTH_ENABLED", "qs.devUser", "qs.devApiBase", "__qsTestIdentity", "/v1/dev/reset", "Remove all transactions", "Remove and re-sync", "local backend only"]) {
      expect(FORBIDDEN).toContain(s);
      expect(dev).toContain(s);
    }
  });
});
