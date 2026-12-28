/**
 * Parses Android's design tokens (the source of truth) into CSS custom-property names → values, so tokens.test.ts can
 * fail when web/src/ui/tokens.css drifts: LightQsColors / DarkQsColors from Color.kt, QsShapes radii and QsSpacing
 * from Theme.kt.
 */
import { readFileSync } from "node:fs";
import { dirname, join } from "node:path";
import { fileURLToPath } from "node:url";

const THEME_DIR = join(
  dirname(fileURLToPath(import.meta.url)),
  "../../android/app/src/main/java/com/qualityspend/app/ui/designsystem/theme",
);
export const COLOR_KT = join(THEME_DIR, "Color.kt");
export const THEME_KT = join(THEME_DIR, "Theme.kt");
/** Category chart colors: shared `CategoryColors.SLOTS`. */
export const SERIES_COLORS = 10;

const kebab = (s) => s.replace(/[A-Z]/g, (c) => `-${c.toLowerCase()}`);

/** Compose `Color(0xAARRGGBB)` → CSS `#RRGGBB`, or `#RRGGBBAA` when not opaque. */
function css(argb) {
  const hex = argb.toUpperCase().padStart(8, "0");
  const [a, rgb] = [hex.slice(0, 2), hex.slice(2)];
  return a === "FF" ? `#${rgb}` : `#${rgb}${a}`;
}

/** The arguments of `val <name> = QsColors(...)`. */
function body(source, name) {
  const start = source.indexOf(`val ${name} = QsColors(`);
  if (start < 0) throw new Error(`${name} not found in Color.kt`);
  let depth = 0;
  for (let i = source.indexOf("(", start); i < source.length; i++) {
    if (source[i] === "(") depth++;
    else if (source[i] === ")" && --depth === 0) return source.slice(source.indexOf("(", start) + 1, i).replace(/\/\/.*$/gm, "");
  }
  throw new Error(`Unbalanced ${name}`);
}

const colors = (s) => [...s.matchAll(/Color\(0x([0-9A-Fa-f]{8})\)/g)].map((m) => css(m[1]));

/** @returns {Record<string, string>} CSS token name (no `--`) → hex */
function palette(source, name) {
  const b = body(source, name);
  const out = {};
  for (const m of b.matchAll(/(\w+)\s*=\s*Color\(0x([0-9A-Fa-f]{8})\)/g)) out[kebab(m[1])] = css(m[2]);
  // `key = listOf(...)`, read to its matching ")" so the list may span lines.
  const list = (key) => {
    const m = new RegExp(`\\b${key}\\s*=\\s*listOf\\(`).exec(b);
    if (!m) return null;
    let depth = 1;
    let i = m.index + m[0].length;
    for (; i < b.length && depth > 0; i++) depth += b[i] === "(" ? 1 : b[i] === ")" ? -1 : 0;
    return colors(b.slice(m.index + m[0].length, i - 1));
  };
  const series = list("series");
  if (!series || series.length !== SERIES_COLORS) throw new Error(`${name}: expected ${SERIES_COLORS} series colors`);
  series.forEach((c, i) => (out[`series-${i + 1}`] = c));
  // People default to series[5] (violet) and series[1] (green) unless overridden.
  const people = list("people") ?? [series[5], series[1]];
  people.forEach((c, i) => (out[`person-${i + 1}`] = c));
  return out;
}

export function parseColors(source = readFileSync(COLOR_KT, "utf8")) {
  return { light: palette(source, "LightQsColors"), dark: palette(source, "DarkQsColors") };
}

/** QsShapes radii and QsSpacing steps as the CSS names tokens.css uses. */
export function parseShapesAndSpacing(source = readFileSync(THEME_KT, "utf8")) {
  const dp = (re) => {
    const m = re.exec(source);
    if (!m) throw new Error(`Not found in Theme.kt: ${re}`);
    return `${m[1]}px`;
  };
  return {
    "r-card": dp(/card: RoundedCornerShape = RoundedCornerShape\((\d+)\.dp\)/),
    "r-control": dp(/control: RoundedCornerShape = RoundedCornerShape\((\d+)\.dp\)/),
    "r-sheet": dp(/sheet: RoundedCornerShape = RoundedCornerShape\(topStart = (\d+)\.dp/),
    "s-1": dp(/val xs: Dp = (\d+)\.dp/),
    "s-2": dp(/val s: Dp = (\d+)\.dp/),
    "s-3": dp(/val m: Dp = (\d+)\.dp/),
    "s-4": dp(/val l: Dp = (\d+)\.dp/),
    "s-5": dp(/val xl: Dp = (\d+)\.dp/),
    "s-6": dp(/val xxl: Dp = (\d+)\.dp/),
  };
}
