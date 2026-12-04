// Fails a production build that contains the dev-only design-system catalog.
import { existsSync, readdirSync } from "node:fs";
import { join } from "node:path";

const out = join(process.cwd(), "out");
if (!existsSync(out)) throw new Error("No out/ folder: run after `next build`.");
const leaks = readdirSync(out).filter((f) => f.includes("catalog"));
if (leaks.length > 0) {
  console.error(`Production export contains the catalog: ${leaks.join(", ")}`);
  process.exit(1);
}
console.log("OK: production export has no /_catalog/");
