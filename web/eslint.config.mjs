import { createRequire } from "node:module";
import { dirname } from "node:path";
import { fileURLToPath } from "node:url";
import { FlatCompat } from "@eslint/eslintrc";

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
];

export default config;
