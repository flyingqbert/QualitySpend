// Fails a production build whose Overview first-load JS is over budget or holds code that should load on use
// (PLAN §10 P5); with --table, prints every route's first-load JS (gzipped) so `pnpm perf` shows where the bytes are.
import { join } from "node:path";
import { checkOverview, eagerLazyCode, kb, measureRoutes, OVERVIEW_PAGE } from "./bundle-size.mjs";

const dist = join(process.cwd(), ".next");
const routes = measureRoutes(dist);
if (process.argv.includes("--table")) {
  const width = Math.max(...routes.map((r) => r.route.length));
  console.log(`${"Route".padEnd(width)}  First-load JS (gz)`);
  for (const r of routes) console.log(`${r.route.padEnd(width)}  ${kb(r.bytes).padStart(9)}`);
}
const result = checkOverview(routes);
if (!result.ok) {
  console.error(result.message);
  process.exit(1);
}
console.log(result.message);
const overview = routes.find((r) => r.page === OVERVIEW_PAGE);
const eager = eagerLazyCode(dist, overview);
if (eager.length) {
  console.error(`Overview's first load includes code that should load on use: ${eager.join(", ")}`);
  process.exit(1);
}
console.log("OK: Overview's first load has no Plaid, Firebase, Retirement chart, palette or help code");
