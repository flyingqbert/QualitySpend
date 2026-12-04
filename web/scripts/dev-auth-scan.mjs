// What a production export must not contain (PLAN §6): dev-user sign-in code, its strings, Accounts' dev tools and the
// Playwright identity stand-in. All of them sit behind inline `NEXT_PUBLIC_DEV_AUTH === "1"` checks, so a production
// build drops them; this proves it. Used by assert-no-dev-auth.mjs (the build step) and its unit test.
import { readdirSync, readFileSync, statSync } from "node:fs";
import { extname, join, relative } from "node:path";

export const FORBIDDEN = [
  "dev-", // the `Bearer dev-<name>` token
  "Continue as dev user",
  "Signs in as Bearer",
  "DEV_AUTH_ENABLED",
  "qs.devUser",
  "qs.devApiBase",
  "__qsTestIdentity",
  "/v1/dev/reset",
  "Remove all transactions",
  "Remove and re-sync",
  "local backend only",
];
const TEXT = new Set([".js", ".html", ".txt", ".json", ".css"]);

function* files(dir) {
  for (const name of readdirSync(dir)) {
    const path = join(dir, name);
    if (statSync(path).isDirectory()) yield* files(path);
    else if (TEXT.has(extname(name))) yield path;
  }
}

/** Every `file: "string"` hit under [dir]. */
export function scanForDevAuth(dir) {
  const hits = [];
  for (const file of files(dir)) {
    const text = readFileSync(file, "utf8");
    for (const s of FORBIDDEN) if (text.includes(s)) hits.push(`${relative(dir, file)}: "${s}"`);
  }
  return hits;
}
