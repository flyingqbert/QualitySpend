import { readFileSync, readdirSync } from "node:fs";
import { join } from "node:path";
import { describe, expect, it } from "vitest";
import { parseQsIcons, renderIconsModule, renderSvg } from "../../../scripts/icons-from-kotlin.mjs";

describe("icons exported from QsIcons.kt", () => {
  const icons = parseQsIcons();

  it("parses every icon with at least one path", () => {
    expect(Object.keys(icons).length).toBeGreaterThan(30);
    expect(icons.Check).toEqual(["m5 12.5 4.5 4.5L19 7"]);
    expect(icons.Clock?.[0]).toBe("M3 12a9 9 0 1 0 18 0a9 9 0 1 0 -18 0z");
  });

  it("paths.ts is up to date (run `pnpm icons`)", () => {
    expect(readFileSync(join(__dirname, "paths.ts"), "utf8")).toBe(renderIconsModule(icons));
  });

  it("svg/ holds one currentColor file per icon", () => {
    const files = readdirSync(join(__dirname, "svg")).sort();
    expect(files).toEqual(Object.keys(icons).map((n) => `${n}.svg`).sort());
    for (const [name, paths] of Object.entries(icons)) {
      expect(readFileSync(join(__dirname, "svg", `${name}.svg`), "utf8")).toBe(renderSvg(paths));
    }
  });
});
