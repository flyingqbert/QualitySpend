// Fails when src/api/schema.d.ts isn't what openapi-typescript makes from api/openapi.yaml right now (PLAN §8:
// contract CI). Fix: `pnpm api:types` (after `./gradlew :backend:openApi` when the API changed).
import { execFileSync } from "node:child_process";
import { mkdtempSync, readFileSync, rmSync } from "node:fs";
import { tmpdir } from "node:os";
import { join } from "node:path";

const dir = mkdtempSync(join(tmpdir(), "qs-api-types-"));
try {
  const fresh = join(dir, "schema.d.ts");
  execFileSync(join("node_modules", ".bin", "openapi-typescript"), [join("..", "api", "openapi.yaml"), "-o", fresh], { stdio: "ignore" });
  if (readFileSync(fresh, "utf8") !== readFileSync(join("src", "api", "schema.d.ts"), "utf8")) {
    console.error("src/api/schema.d.ts is out of date with api/openapi.yaml. Run `pnpm api:types` and commit it.");
    process.exit(1);
  }
  console.log("OK: src/api/schema.d.ts matches api/openapi.yaml");
} finally {
  rmSync(dir, { recursive: true, force: true });
}
