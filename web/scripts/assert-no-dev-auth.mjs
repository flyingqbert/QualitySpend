// Fails a production export that contains dev-user sign-in code or its strings (PLAN §6). The dev user is a build-time
// flag (NEXT_PUBLIC_DEV_AUTH=1), so production must not ship it at all; the server refuses `dev-` tokens anyway.
import { existsSync } from "node:fs";
import { join } from "node:path";
import { scanForDevAuth } from "./dev-auth-scan.mjs";

const out = join(process.cwd(), process.argv[2] ?? "out");
if (!existsSync(out)) throw new Error(`No ${out} folder: run after \`next build\`.`);
const hits = scanForDevAuth(out);
if (hits.length > 0) {
  console.error(`Production export contains dev sign-in code:\n  ${hits.join("\n  ")}`);
  process.exit(1);
}
console.log("OK: production export has no dev sign-in code");
