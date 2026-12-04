import { readFileSync } from "node:fs";
import { join } from "node:path";
import { describe, expect, it } from "vitest";
import { parseColors, parseShapesAndSpacing } from "../../scripts/tokens-from-kotlin.mjs";

const css = readFileSync(join(__dirname, "tokens.css"), "utf8");

/** The declarations of the first rule whose selector matches, as name → value. */
function block(selector: RegExp): Record<string, string> {
  const m = selector.exec(css);
  if (!m) throw new Error(`No block for ${selector}`);
  const start = css.indexOf("{", m.index + m[0].length - 1);
  const end = css.indexOf("}", start);
  const body = css.slice(start + 1, end);
  return Object.fromEntries(
    [...body.matchAll(/--([\w-]+)\s*:\s*([^;]+);/g)].map((d) => [d[1]!, d[2]!.trim()]),
  );
}

const light = block(/^:root\s*\{/m);
const darkMedia = block(/:root:not\(\[data-theme="light"\]\)\s*\{/);
const darkAttr = block(/^:root\[data-theme="dark"\]\s*\{/m);

function rgb(hex: string): [number, number, number] {
  const h = hex.replace("#", "");
  if (h.length !== 6) throw new Error(`Expected an opaque #RRGGBB, got ${hex}`);
  return [0, 2, 4].map((i) => parseInt(h.slice(i, i + 2), 16) / 255) as [number, number, number];
}

function luminance(hex: string): number {
  const [r, g, b] = rgb(hex).map((c) => (c <= 0.04045 ? c / 12.92 : ((c + 0.055) / 1.055) ** 2.4)) as [number, number, number];
  return 0.2126 * r + 0.7152 * g + 0.0722 * b;
}

function contrast(a: string, b: string): number {
  const [hi, lo] = [luminance(a), luminance(b)].sort((x, y) => y - x) as [number, number];
  return (hi + 0.05) / (lo + 0.05);
}

/** Every text/icon color on every background it's drawn on (Android's pairs + the web's toast and selected rows). */
const PAIRS: ReadonlyArray<[text: string, background: string]> = [
  ...["ink", "muted", "accent", "success", "warning", "danger"].flatMap((t) => [
    [t, "surface"] as [string, string],
    [t, "ground"] as [string, string],
  ]),
  ["accent", "accent-soft"],
  ["ink", "accent-soft"],
  ["warning", "warning-soft"],
  ["ink", "warning-soft"],
  ["on-accent", "accent"],
  ["on-danger", "danger"],
  ["on-inverse", "inverse"],
  ["accent-soft", "inverse"],
];

describe("tokens.css", () => {
  it("defines the same names in light and dark", () => {
    const colorNames = (t: Record<string, string>) => Object.keys(t).filter((k) => t[k]!.startsWith("#")).sort();
    expect(colorNames(darkMedia)).toEqual(colorNames(light));
  });

  it("uses identical dark values for the system preference and data-theme=dark", () => {
    expect(darkAttr).toEqual(darkMedia);
  });

  describe("matches Android (Color.kt, Theme.kt)", () => {
    const android = parseColors();
    const hexes = (t: Record<string, string>) =>
      Object.fromEntries(Object.entries(t).filter(([, v]) => v.startsWith("#")).map(([k, v]) => [k, v.toUpperCase()]));

    it("light colors equal LightQsColors, token for token", () => {
      expect(hexes(light)).toEqual(android.light);
    });

    it("dark colors equal DarkQsColors, token for token", () => {
      expect(hexes(darkMedia)).toEqual(android.dark);
    });

    it("radii and spacing equal QsShapes and QsSpacing", () => {
      const expected = parseShapesAndSpacing();
      expect(Object.fromEntries(Object.keys(expected).map((k) => [k, light[k]]))).toEqual(expected);
    });
  });

  for (const [name, theme] of [["light", light], ["dark", darkMedia]] as const) {
    describe(`${name} theme`, () => {
      it.each(PAIRS)("%s on %s is ≥ 4.5:1", (text, background) => {
        const ratio = contrast(theme[text]!, theme[background]!);
        expect(ratio, `${text} ${theme[text]} on ${background} ${theme[background]}: ${ratio.toFixed(2)}:1`).toBeGreaterThanOrEqual(4.5);
      });
    });
  }
});
