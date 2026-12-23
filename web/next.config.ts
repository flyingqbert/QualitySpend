import { execSync } from "node:child_process";
import { mkdirSync, readFileSync, writeFileSync } from "node:fs";
import { join } from "node:path";
import type { NextConfig } from "next";
import { PHASE_DEVELOPMENT_SERVER } from "next/constants.js";

/**
 * Static export only (PLAN §1): no API routes, no middleware, no server-only segments.
 * QS_CATALOG=1 builds the design-system catalog (`/_catalog/`) into out-catalog/; production builds never
 * include it, because `page.catalog.tsx` is only a page extension in that mode.
 */
const catalog = process.env.QS_CATALOG === "1";

/** "0.1.0+a9060c5": X-Client-Version, and /version.json (polled on focus to offer a reload: PLAN §7). */
function appVersion(): string {
  const { version } = JSON.parse(readFileSync(join(process.cwd(), "package.json"), "utf8")) as { version: string };
  // The catalog (Playwright snapshots) shows Accounts' version line: a fixed build keeps them from changing every commit.
  if (catalog) return `${version}+catalog`;
  let sha = "nogit";
  try {
    sha = execSync("git rev-parse --short HEAD", { stdio: ["ignore", "pipe", "ignore"] }).toString().trim();
  } catch {
    // Not a git checkout (a source tarball): the version alone.
  }
  return `${version}+${sha}`;
}
const version = appVersion();
mkdirSync(join(process.cwd(), "public"), { recursive: true });
writeFileSync(join(process.cwd(), "public", "version.json"), `${JSON.stringify({ version })}\n`);

function config(phase: string): NextConfig {
  return {
    output: "export",
    trailingSlash: true,
    reactStrictMode: true,
    poweredByHeader: false,
    images: { unoptimized: true },
    pageExtensions: catalog ? ["tsx", "ts", "catalog.tsx"] : ["tsx", "ts"],
    // With `output: "export"` the distDir is where the static files land; the catalog gets its own. `next dev` gets its
    // own too, so a `pnpm build` (part of `pnpm check`) never overwrites the files a running dev server is serving.
    ...(catalog ? { distDir: "out-catalog" } : phase === PHASE_DEVELOPMENT_SERVER ? { distDir: ".next-dev" } : {}),
    // Always defined, so the bundler sees a literal and drops dev-only branches when NEXT_PUBLIC_DEV_AUTH isn't "1".
    env: {
      NEXT_PUBLIC_APP_VERSION: version,
      NEXT_PUBLIC_DEV_AUTH: process.env.NEXT_PUBLIC_DEV_AUTH ?? "",
      NEXT_PUBLIC_API_BASE_URL: process.env.NEXT_PUBLIC_API_BASE_URL ?? "",
      // Firebase web config (PLAN §6). Any one missing: no Google/Apple/email buttons; the dev user still works locally.
      NEXT_PUBLIC_FIREBASE_API_KEY: process.env.NEXT_PUBLIC_FIREBASE_API_KEY ?? "",
      NEXT_PUBLIC_FIREBASE_AUTH_DOMAIN: process.env.NEXT_PUBLIC_FIREBASE_AUTH_DOMAIN ?? "",
      NEXT_PUBLIC_FIREBASE_PROJECT_ID: process.env.NEXT_PUBLIC_FIREBASE_PROJECT_ID ?? "",
      NEXT_PUBLIC_FIREBASE_APP_ID: process.env.NEXT_PUBLIC_FIREBASE_APP_ID ?? "",
    },
    // `pnpm lint` runs ESLint on its own (part of `pnpm check`).
    eslint: { ignoreDuringBuilds: true },
  };
}

export default config;
