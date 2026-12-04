// First-load JS per route, gzipped, from a `next build`'s manifests (PLAN §10 P5: Overview < 250 KB gz).
//
// A route's first load is the JS its HTML asks for: the root files (webpack runtime, React, Next's app runtime) plus
// every chunk of each layout above the page and of the page itself, counted once. Chunks loaded later with
// `import()` / `next/dynamic` aren't in these lists, so they don't count. Polyfills are `nomodule` (never loaded by
// the browsers we support) and CSS isn't JS: neither counts. Sizes are gzip level 9 of the files on disk.
import { existsSync, readFileSync } from "node:fs";
import { join } from "node:path";
import { gzipSync } from "node:zlib";

/** PLAN §10 P5: Overview's first-load JS budget, in bytes gzipped (250 KB, 1 KB = 1000 bytes like `next build`). */
export const OVERVIEW_BUDGET_BYTES = 250_000;
/** Overview's app-router page key in app-build-manifest.json. */
export const OVERVIEW_PAGE = "/(app)/page";

/**
 * The layout keys above [page]: "/(app)/budgets/edit/page" → "/layout", "/(app)/layout", "/(app)/budgets/layout",
 * "/(app)/budgets/edit/layout" (only the ones the manifest has count).
 */
export function layoutsOf(page) {
  const parts = page.replace(/\/page$/, "").split("/").filter(Boolean);
  const out = ["/layout"];
  for (let i = 1; i <= parts.length; i++) out.push(`/${parts.slice(0, i).join("/")}/layout`);
  return out;
}

/** The JS files a route's first load fetches, in order, each once. */
export function firstLoadFiles(appManifest, rootMainFiles, page) {
  const pages = appManifest.pages ?? {};
  if (!pages[page]) throw new Error(`No ${page} in app-build-manifest.json`);
  const files = [...rootMainFiles, ...layoutsOf(page).flatMap((l) => pages[l] ?? []), ...pages[page]];
  return [...new Set(files)].filter((f) => f.endsWith(".js"));
}

/** Gzipped bytes of [text] (a Buffer or string). */
export function gzipBytes(text) {
  return gzipSync(text, { level: 9 }).length;
}

/** "203.4 KB" (1 KB = 1000 bytes, as `next build` prints). */
export function kb(bytes) {
  return `${(bytes / 1000).toFixed(1)} KB`;
}

/**
 * Every app page's first-load JS in [distDir] (`.next`): [{ page, route, files, bytes }], sorted by route. [read]
 * returns a file's contents (tests pass a fake).
 */
export function measureRoutes(distDir, read = (p) => readFileSync(p)) {
  const appPath = join(distDir, "app-build-manifest.json");
  const buildPath = join(distDir, "build-manifest.json");
  if (!existsSync(appPath) || !existsSync(buildPath)) throw new Error(`No build manifests in ${distDir}: run \`next build\` first.`);
  const appManifest = JSON.parse(readFileSync(appPath, "utf8"));
  const { rootMainFiles = [] } = JSON.parse(readFileSync(buildPath, "utf8"));
  const sizes = new Map();
  const size = (f) => {
    if (!sizes.has(f)) sizes.set(f, gzipBytes(read(join(distDir, f))));
    return sizes.get(f);
  };
  return Object.keys(appManifest.pages ?? {})
    .filter((p) => p.endsWith("/page"))
    .map((page) => {
      const files = firstLoadFiles(appManifest, rootMainFiles, page);
      const route = page.replace(/\/page$/, "").replace(/\/\([^)]*\)/g, "") || "/";
      return { page, route, files, bytes: files.reduce((s, f) => s + size(f), 0) };
    })
    .sort((a, b) => a.route.localeCompare(b.route));
}

/**
 * Code that must load only when it's used, never with Overview (PLAN §10 P5): a string each one's bundle is sure to
 * hold. Their tests (bundle-size.test.ts) check each string is still in its source, so a rename can't pass silently.
 */
export const LAZY_MARKERS = [
  { name: "Plaid Link loader", marker: "link-initialize.js", source: "src/features/plaid/plaidScript.ts" },
  { name: "Firebase Auth SDK", marker: "identitytoolkit.googleapis.com", source: null },
  { name: "Retirement chart", marker: "Balance over time", source: "src/features/retirement/strings.ts" },
  { name: "Command palette", marker: "Search screens, actions and transactions", source: "src/features/palette/Palette.tsx" },
  { name: "Shortcut help", marker: "Single keys work when a row", source: "src/ui/components/ShortcutHelp.tsx" },
];

/** The [LAZY_MARKERS] found in [route]'s first-load files (none is the pass). */
export function eagerLazyCode(distDir, route, read = (p) => readFileSync(p, "utf8"), markers = LAZY_MARKERS) {
  const text = route.files.map((f) => String(read(join(distDir, f)))).join("\n");
  return markers.filter((m) => text.includes(m.marker)).map((m) => m.name);
}

/** "Overview first-load JS 203.4 KB gz (budget 250.0 KB)" or a failure naming the excess. */
export function checkOverview(routes, budget = OVERVIEW_BUDGET_BYTES) {
  const overview = routes.find((r) => r.page === OVERVIEW_PAGE);
  if (!overview) return { ok: false, message: `No Overview page (${OVERVIEW_PAGE}) in the build.` };
  const ok = overview.bytes <= budget;
  return {
    ok,
    message: ok
      ? `OK: Overview first-load JS ${kb(overview.bytes)} gz (budget ${kb(budget)})`
      : `Overview first-load JS is ${kb(overview.bytes)} gz, over the ${kb(budget)} budget by ${kb(overview.bytes - budget)}`,
  };
}
