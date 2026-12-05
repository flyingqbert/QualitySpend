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
});
