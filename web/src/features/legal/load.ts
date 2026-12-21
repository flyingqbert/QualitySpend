import { readFileSync } from "node:fs";
import path from "node:path";

/** Build time only (the routes are static): the policy text lives in src/content/legal/<name>.md. */
export const loadLegal = (name: "terms" | "privacy"): string =>
  readFileSync(path.join(process.cwd(), "src", "content", "legal", `${name}.md`), "utf8");
