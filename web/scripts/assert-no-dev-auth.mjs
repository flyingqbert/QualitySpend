// Fails a production export that contains dev-user sign-in code or its strings (PLAN §6). The dev user is a build-time
// flag (NEXT_PUBLIC_DEV_AUTH=1), so production must not ship it at all; the server refuses `dev-` tokens anyway.
import { readdirSync, readFileSync, statSync } from "node:fs";
import { extname, join, relative } from "node:path";

const out = join(process.cwd(), process.argv[2] ?? "out");
const FORBIDDEN = [
  "dev-", // the `Bearer dev-<name>` token
  "Continue as dev user",
  "Signs in as Bearer",
  "DEV_AUTH_ENABLED",
  "qs.devUser",
  "qs.devApiBase",
];
const TEXT = new Set([".js", ".html", ".txt", ".json", ".css"]);

function* files(dir) {
  for (const name of readdirSync(dir)) {
    const path = join(dir, name);
    if (statSync(path).isDirectory()) yield* files(path);
    else if (TEXT.has(extname(name))) yield path;
  }
}

const hits = [];
for (const file of files(out)) {
  const text = readFileSync(file, "utf8");
  for (const s of FORBIDDEN) if (text.includes(s)) hits.push(`${relative(out, file)}: "${s}"`);
}
if (hits.length > 0) {
  console.error(`Production export contains dev sign-in code:\n  ${hits.join("\n  ")}`);
  process.exit(1);
}
console.log("OK: production export has no dev sign-in code");
