// @vitest-environment node
import { mkdirSync, mkdtempSync, readFileSync, rmSync, writeFileSync } from "node:fs";
import { tmpdir } from "node:os";
import { join } from "node:path";
import { afterEach, describe, expect, it } from "vitest";
import { checkOverview, eagerLazyCode, firstLoadFiles, gzipBytes, kb, LAZY_MARKERS, layoutsOf, measureRoutes, OVERVIEW_BUDGET_BYTES, OVERVIEW_PAGE } from "./bundle-size.mjs";

/**
 * PLAN §10 P5: Overview's first-load JS stays under 250 KB gzipped. `pnpm build` runs the check on the real build
 * (assert-bundle-budget.mjs); this pins down what counts: the root files, every layout above the page and the page,
 * each once; not lazy chunks, CSS or the nomodule polyfills.
 */

const dirs: string[] = [];
afterEach(() => {
  for (const d of dirs.splice(0)) rmSync(d, { recursive: true, force: true });
});

function build(files: Record<string, string>, pages: Record<string, string[]>, rootMainFiles: string[]) {
  const dir = mkdtempSync(join(tmpdir(), "qs-bundle-"));
  dirs.push(dir);
  for (const [name, text] of Object.entries(files)) {
    mkdirSync(join(dir, name, ".."), { recursive: true });
    writeFileSync(join(dir, name), text);
  }
  writeFileSync(join(dir, "app-build-manifest.json"), JSON.stringify({ pages }));
  writeFileSync(join(dir, "build-manifest.json"), JSON.stringify({ rootMainFiles, polyfillFiles: ["static/chunks/polyfills.js"] }));
  return dir;
}

describe("first-load JS", () => {
  it("finds the layouts above a page", () => {
    expect(layoutsOf("/(app)/budgets/edit/page")).toEqual(["/layout", "/(app)/layout", "/(app)/budgets/layout", "/(app)/budgets/edit/layout"]);
    expect(layoutsOf("/sign-in/page")).toEqual(["/layout", "/sign-in/layout"]);
  });

  it("counts the root files, the layouts and the page, each once, JS only", () => {
    const pages = {
      "/layout": ["static/chunks/webpack.js", "static/chunks/react.js", "static/chunks/root.js", "static/css/app.css"],
      "/(app)/layout": ["static/chunks/webpack.js", "static/chunks/shell.js"],
      [OVERVIEW_PAGE]: ["static/chunks/react.js", "static/chunks/overview.js"],
      "/(app)/retirement/page": ["static/chunks/retirement.js"],
    };
    expect(firstLoadFiles({ pages }, ["static/chunks/webpack.js", "static/chunks/react.js"], OVERVIEW_PAGE)).toEqual([
      "static/chunks/webpack.js",
      "static/chunks/react.js",
      "static/chunks/root.js",
      "static/chunks/shell.js",
      "static/chunks/overview.js",
    ]);
    expect(() => firstLoadFiles({ pages }, [], "/(app)/nope/page")).toThrow("No /(app)/nope/page");
  });

  it("measures gzipped bytes per route, and the budget passes or fails", () => {
    const big = "x".repeat(10_000) + Math.random().toString(36).repeat(2_000);
    const dir = build(
      {
        "static/chunks/webpack.js": "w",
        "static/chunks/overview.js": "o",
        "static/chunks/retirement.js": big,
        "static/chunks/lazy-chart.js": big,
      },
      { "/layout": ["static/chunks/webpack.js"], [OVERVIEW_PAGE]: ["static/chunks/overview.js"], "/(app)/retirement/page": ["static/chunks/retirement.js"] },
      ["static/chunks/webpack.js"],
    );
    const routes = measureRoutes(dir);
    expect(routes.map((r) => r.route)).toEqual(["/", "/retirement"]);
    const overview = routes.find((r) => r.route === "/")!;
    expect(overview.bytes).toBe(gzipBytes("w") + gzipBytes("o"));
    expect(routes.find((r) => r.route === "/retirement")!.bytes).toBe(gzipBytes("w") + gzipBytes(big));
    expect(checkOverview(routes)).toEqual({ ok: true, message: `OK: Overview first-load JS ${kb(overview.bytes)} gz (budget 250.0 KB)` });
    expect(checkOverview(routes, 10)).toMatchObject({ ok: false });
    expect(checkOverview(routes, 10).message).toMatch(/^Overview first-load JS is .* gz, over the 0\.0 KB budget by /);
    expect(OVERVIEW_BUDGET_BYTES).toBe(250_000);
  });

  it("fails without a build", () => {
    expect(() => measureRoutes(join(tmpdir(), "qs-no-build"))).toThrow("run `next build` first");
    expect(checkOverview([])).toEqual({ ok: false, message: "No Overview page (/(app)/page) in the build." });
  });
});

describe("code that loads on use", () => {
  it("flags a marker found in a route's first load, by name", () => {
    const dir = build(
      { "static/chunks/a.js": 'x="https://cdn.plaid.com/link/v2/stable/link-initialize.js"', "static/chunks/b.js": "Balance over time" },
      { "/layout": ["static/chunks/a.js"], [OVERVIEW_PAGE]: ["static/chunks/b.js"] },
      [],
    );
    const route = measureRoutes(dir)[0]!;
    expect(eagerLazyCode(dir, route)).toEqual(["Plaid Link loader", "Retirement chart"]);
    expect(eagerLazyCode(dir, { ...route, files: [] })).toEqual([]);
  });

  it("each marker is still in the code it stands for", () => {
    for (const m of LAZY_MARKERS) {
      if (!m.source) continue;
      expect(readFileSync(join(__dirname, "..", m.source), "utf8"), m.name).toContain(m.marker);
    }
  });
});
