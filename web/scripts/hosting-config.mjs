// Writes web/firebase.json for Firebase Hosting (deploy/PLAN.md D3): hosting/firebase.base.json plus the
// Content-Security-Policy header, with a SHA-256 hash for every inline script in the static export (PLAN §6: a static
// export can't use nonces). Run after `pnpm build`: node scripts/hosting-config.mjs [out]
// NEXT_PUBLIC_FIREBASE_AUTH_DOMAIN (env or .env*.local) is the frame Firebase's sign-in popup talks through.
import { createHash } from "node:crypto";
import { readdirSync, readFileSync, statSync, writeFileSync } from "node:fs";
import { join } from "node:path";
import { fileURLToPath } from "node:url";

export const PLAID_LINK_SCRIPT = "https://cdn.plaid.com/link/v2/stable/link-initialize.js";

/** The SHA-256 (base64) of each inline `<script>` body in one HTML file, in order. */
export function inlineScriptHashes(html) {
  const hashes = [];
  for (const m of html.matchAll(/<script\b(?![^>]*\bsrc=)[^>]*>([\s\S]*?)<\/script>/gi)) {
    if (m[1].length > 0) hashes.push(createHash("sha256").update(m[1], "utf8").digest("base64"));
  }
  return hashes;
}

/** Every inline script hash across the export's HTML files, sorted and unique. */
export function exportHashes(outDir) {
  const all = new Set();
  const walk = (dir) => {
    for (const name of readdirSync(dir)) {
      const path = join(dir, name);
      if (statSync(path).isDirectory()) walk(path);
      else if (name.endsWith(".html")) for (const h of inlineScriptHashes(readFileSync(path, "utf8"))) all.add(h);
    }
  };
  walk(outDir);
  return [...all].sort();
}

/** The policy. Style attributes (React `style={…}`) need 'unsafe-inline' for styles only; scripts never get it. */
export function contentSecurityPolicy({ hashes, authDomain }) {
  if (!authDomain) throw new Error("NEXT_PUBLIC_FIREBASE_AUTH_DOMAIN is missing: sign-in would be blocked.");
  return [
    "default-src 'self'",
    `script-src 'self' ${hashes.map((h) => `'sha256-${h}'`).join(" ")} ${PLAID_LINK_SCRIPT} https://apis.google.com`,
    "style-src 'self' 'unsafe-inline'",
    "img-src 'self' data:",
    "font-src 'self'",
    "connect-src 'self' https://*.googleapis.com https://production.plaid.com",
    `frame-src https://cdn.plaid.com https://${authDomain}`,
    "worker-src 'none'",
    "manifest-src 'self'",
    "object-src 'none'",
    "base-uri 'none'",
    "form-action 'self'",
    "frame-ancestors 'none'",
    "upgrade-insecure-requests",
  ].join("; ");
}

/** hosting/firebase.base.json with the CSP added to the `**` headers. */
export function hostingConfig(base, csp) {
  const config = structuredClone(base);
  const all = config.hosting.headers.find((h) => h.source === "**");
  all.headers = all.headers.filter((h) => h.key !== "Content-Security-Policy");
  all.headers.push({ key: "Content-Security-Policy", value: csp });
  return config;
}

if (process.argv[1] === fileURLToPath(import.meta.url)) {
  const web = join(fileURLToPath(import.meta.url), "../..");
  // The same files `next build` read (production: .env.production.local, .env.local, .env.production), env first.
  const fromFiles = (key) => {
    for (const name of [".env.production.local", ".env.local", ".env.production"]) {
      let text = "";
      try {
        text = readFileSync(join(web, name), "utf8");
      } catch {
        continue;
      }
      const line = text.split("\n").find((l) => l.startsWith(`${key}=`));
      if (line) return line.slice(key.length + 1).trim().replace(/^["']|["']$/g, "");
    }
    return undefined;
  };
  process.env.NEXT_PUBLIC_FIREBASE_AUTH_DOMAIN ||= fromFiles("NEXT_PUBLIC_FIREBASE_AUTH_DOMAIN");
  const outDir = join(web, process.argv[2] ?? "out");
  const hashes = exportHashes(outDir);
  const csp = contentSecurityPolicy({ hashes, authDomain: process.env.NEXT_PUBLIC_FIREBASE_AUTH_DOMAIN });
  const base = JSON.parse(readFileSync(join(web, "hosting/firebase.base.json"), "utf8"));
  writeFileSync(join(web, "firebase.json"), `${JSON.stringify(hostingConfig(base, csp), null, 2)}\n`);
  console.log(`firebase.json: CSP with ${hashes.length} script hashes (${csp.length} bytes)`);
}
