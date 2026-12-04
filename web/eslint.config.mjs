import { createRequire } from "node:module";
import { dirname } from "node:path";
import { fileURLToPath } from "node:url";
import { FlatCompat } from "@eslint/eslintrc";
import qs from "./eslint/no-money-math.mjs";

const here = dirname(fileURLToPath(import.meta.url));
// pnpm doesn't hoist eslint-config-next's plugins; resolve them from the config package itself.
const compat = new FlatCompat({
  baseDirectory: here,
  resolvePluginsRelativeTo: dirname(createRequire(import.meta.url).resolve("eslint-config-next/package.json")),
});

const config = [
  { ignores: ["node_modules/**", ".next/**", "out/**", "out-catalog/**", "test-results/**", "playwright-report/**", "next-env.d.ts"] },
  ...compat.extends("next/core-web-vitals", "next/typescript"),
  {
    rules: {
      // Never inject raw HTML (XSS); CSP + Trusted Types come in part b.
      "react/no-danger": "error",
      "no-restricted-syntax": [
        "error",
        { selector: "JSXAttribute[name.name='dangerouslySetInnerHTML']", message: "dangerouslySetInnerHTML is banned." },
        { selector: "Property[key.name='dangerouslySetInnerHTML']", message: "dangerouslySetInnerHTML is banned." },
      ],
    },
  },
  {
    // PLAN §10 P3: money, basis points, goal and retirement figures are the server's; the app only words them. The
    // math that stays on the client lives in src/display (formatters, bar shares, typed totals) and the split-balance
    // helper (src/display/split.ts when the split editor lands). Tests and the e2e mock server aren't app code.
    files: ["src/**/*.{ts,tsx}"],
    ignores: ["src/display/**", "src/**/*.test.{ts,tsx}"],
    plugins: { qs },
    rules: { "qs/no-money-math": "error" },
  },
];

export default config;
