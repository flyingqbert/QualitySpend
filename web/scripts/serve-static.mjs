// A plain static file server for an export folder (no rewrites beyond `dir/` → `dir/index.html` and a 404.html
// fallback), like the static hosts in PLAN §11. Usage: node scripts/serve-static.mjs <folder> <port> [firebase.json]
// With a firebase.json, every response gets its site-wide (`**`) headers, CSP included, as Firebase Hosting sends them.
import { createReadStream, existsSync, readFileSync, statSync } from "node:fs";
import { createServer } from "node:http";
import { extname, join, normalize, resolve } from "node:path";

const root = resolve(process.argv[2] ?? "out");
const port = Number(process.argv[3] ?? 3100);
const siteHeaders = process.argv[4]
  ? Object.fromEntries(
      JSON.parse(readFileSync(process.argv[4], "utf8"))
        .hosting.headers.filter((rule) => rule.source === "**")
        .flatMap((rule) => rule.headers.map((h) => [h.key, h.value])),
    )
  : {};
const TYPES = {
  ".html": "text/html; charset=utf-8",
  ".js": "text/javascript; charset=utf-8",
  ".css": "text/css; charset=utf-8",
  ".json": "application/json",
  ".txt": "text/plain; charset=utf-8",
  ".svg": "image/svg+xml",
  ".png": "image/png",
  ".ico": "image/x-icon",
  ".ttf": "font/ttf",
  ".woff2": "font/woff2",
};

createServer((req, res) => {
  const path = decodeURIComponent(new URL(req.url ?? "/", "http://localhost").pathname);
  let file = normalize(join(root, path));
  if (!file.startsWith(root)) {
    res.writeHead(400).end();
    return;
  }
  if (existsSync(file) && statSync(file).isDirectory()) file = join(file, "index.html");
  let status = 200;
  if (!existsSync(file)) {
    file = join(root, "404.html");
    status = 404;
  }
  res.writeHead(status, { ...siteHeaders, "content-type": TYPES[extname(file)] ?? "application/octet-stream" });
  createReadStream(file).pipe(res);
}).listen(port, "127.0.0.1", () => console.log(`Serving ${root} on http://127.0.0.1:${port}`));
