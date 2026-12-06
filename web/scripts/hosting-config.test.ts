import { readFileSync } from "node:fs";
import { join } from "node:path";
import { describe, expect, it } from "vitest";
import { PLAID_LINK_SCRIPT as APP_PLAID_SCRIPT } from "../src/features/plaid/plaidScript";
import { contentSecurityPolicy, hostingConfig, inlineScriptHashes, PLAID_LINK_SCRIPT } from "./hosting-config.mjs";

describe("hosting config", () => {
  it("hashes inline scripts only, as browsers do (the exact body)", () => {
    const html = `<script src="/_next/a.js"></script><script>self.__next_f.push([1])</script><script async=""></script>`;
    // sha256("self.__next_f.push([1])")
    expect(inlineScriptHashes(html)).toEqual(["F8A7wEM/CBx+3vieKcubbMfWdgsy54B5PdWeRfp3zYU="]);
  });

  it("never lets inline scripts or eval run, and frames only Plaid and the sign-in domain", () => {
    const csp = contentSecurityPolicy({ hashes: ["abc="], authDomain: "qualityspend.firebaseapp.com" });
    const script = csp.split("; ").find((d) => d.startsWith("script-src "))!;
    expect(script).toContain("'sha256-abc='");
    expect(script).not.toMatch(/unsafe-inline|unsafe-eval|\*/);
    expect(csp).toContain("frame-src https://cdn.plaid.com https://qualityspend.firebaseapp.com");
    expect(csp).toContain("frame-ancestors 'none'");
    expect(csp).toContain("object-src 'none'");
    expect(script).toContain(APP_PLAID_SCRIPT);
    expect(PLAID_LINK_SCRIPT).toBe(APP_PLAID_SCRIPT);
    expect(() => contentSecurityPolicy({ hashes: [], authDomain: "" })).toThrow();
  });

  it("adds the CSP to the site-wide headers, once", () => {
    const base = { hosting: { headers: [{ source: "**", headers: [{ key: "X-Content-Type-Options", value: "nosniff" }] }] } };
    const once = hostingConfig(base, "a");
    const twice = hostingConfig(once, "b");
    expect(twice.hosting.headers[0]!.headers).toEqual([
      { key: "X-Content-Type-Options", value: "nosniff" },
      { key: "Content-Security-Policy", value: "b" },
    ]);
    expect(base.hosting.headers[0]!.headers).toHaveLength(1);
  });

  it("deploys /.well-known/assetlinks.json (dot folders aren't ignored) as JSON, for com.qualityspend.app's /join links", () => {
    const web = join(__dirname, "..");
    for (const file of ["hosting/firebase.base.json", "firebase.json"]) {
      const hosting = JSON.parse(readFileSync(join(web, file), "utf8")).hosting as { ignore: string[]; headers: { source: string; headers: { key: string; value: string }[] }[] };
      expect(hosting.ignore.some((g) => g.includes("/.*") || g.includes(".well-known"))).toBe(false);
      const rule = hosting.headers.find((h) => h.source === "/.well-known/assetlinks.json");
      expect(rule?.headers).toContainEqual({ key: "Content-Type", value: "application/json" });
    }
    const links = JSON.parse(readFileSync(join(web, "public/.well-known/assetlinks.json"), "utf8")) as { target: { package_name: string; sha256_cert_fingerprints: string[] } }[];
    expect(links[0]!.target.package_name).toBe("com.qualityspend.app");
    for (const f of links[0]!.target.sha256_cert_fingerprints) expect(f).toMatch(/^([0-9A-F]{2}:){31}[0-9A-F]{2}$/);
  });
});
