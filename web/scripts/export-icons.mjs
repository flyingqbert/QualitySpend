// Exports Android's QsIcons to web/src/ui/icons/paths.ts and web/src/ui/icons/svg/<Name>.svg (stroke currentColor).
import { mkdirSync, readdirSync, rmSync, writeFileSync } from "node:fs";
import { dirname, join } from "node:path";
import { fileURLToPath } from "node:url";
import { parseQsIcons, renderIconsModule, renderSvg } from "./icons-from-kotlin.mjs";

const out = join(dirname(fileURLToPath(import.meta.url)), "../src/ui/icons");
const icons = parseQsIcons();
writeFileSync(join(out, "paths.ts"), renderIconsModule(icons));
const svgDir = join(out, "svg");
mkdirSync(svgDir, { recursive: true });
for (const f of readdirSync(svgDir)) rmSync(join(svgDir, f));
for (const [name, paths] of Object.entries(icons)) writeFileSync(join(svgDir, `${name}.svg`), renderSvg(paths));
console.log(`Exported ${Object.keys(icons).length} icons`);
