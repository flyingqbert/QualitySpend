import type { NextConfig } from "next";

/**
 * Static export only (PLAN §1): no API routes, no middleware, no server-only segments.
 * QS_CATALOG=1 builds the design-system catalog (`/_catalog/`) into out-catalog/; production builds never
 * include it, because `page.catalog.tsx` is only a page extension in that mode.
 */
const catalog = process.env.QS_CATALOG === "1";

const config: NextConfig = {
  output: "export",
  trailingSlash: true,
  reactStrictMode: true,
  poweredByHeader: false,
  images: { unoptimized: true },
  pageExtensions: catalog ? ["tsx", "ts", "catalog.tsx"] : ["tsx", "ts"],
  // With `output: "export"` the distDir is where the static files land; the catalog gets its own.
  ...(catalog ? { distDir: "out-catalog" } : {}),
  // `pnpm lint` runs ESLint on its own (part of `pnpm check`).
  eslint: { ignoreDuringBuilds: true },
};

export default config;
