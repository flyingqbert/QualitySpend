/**
 * Port of `:shared` Money (shared/.../model/Money.kt): integer cents, en-US. Positive = spent, negative = refund or
 * payment. Tested word for word against test/golden/display.json.
 */

function group(n: number): string {
  const s = String(n);
  let out = "";
  for (let i = 0; i < s.length; i++) {
    if (i > 0 && (s.length - i) % 3 === 0) out += ",";
    out += s[i];
  }
  return out;
}

const sign = (cents: number) => (cents < 0 ? "-" : "");
const dollars = (cents: number) => Math.trunc(Math.abs(cents) / 100);
const centsPart = (cents: number) => String(Math.abs(cents) % 100).padStart(2, "0");

/** "$2,219.36", "-$12.00". */
export function formatMoney(cents: number): string {
  return `${sign(cents)}$${group(dollars(cents))}.${centsPart(cents)}`;
}

/** Drops ".00" on whole dollars: "$2,800", "$23.85". */
export function formatMoneyShort(cents: number): string {
  return cents % 100 === 0 ? `${sign(cents)}$${group(dollars(cents))}` : formatMoney(cents);
}

/** `Money.formatWhole`: rounded to whole dollars, "$2,219"; under 50¢ either way reads "$0". */
export function formatMoneyWhole(cents: number): string {
  const d = Math.trunc((Math.abs(cents) + 50) / 100);
  return d === 0 ? "$0" : `${sign(cents)}$${group(d)}`;
}

/** "23.85": an amount as typed into a field. */
export function moneyPlain(cents: number): string {
  return `${sign(cents)}${dollars(cents)}.${centsPart(cents)}`;
}

const AMOUNT = /^\d*(\.\d{0,2})?$/;

/**
 * What a person types into a MoneyField → integer cents: "23.85", "$1,200", "12.5", "-4". Null when it isn't an
 * amount (or is too large to hold exactly).
 */
export function parseMoney(text: string): number | null {
  const t = text.trim().replaceAll(",", "").replaceAll("$", "").replaceAll(" ", "");
  if (t === "") return null;
  const negative = t.startsWith("-");
  const body = negative ? t.slice(1) : t;
  if (!AMOUNT.test(body) || body === ".") return null;
  const [wholeText = "", fracText = ""] = body.split(".");
  const whole = Number(wholeText === "" ? "0" : wholeText);
  const frac = Number(fracText.padEnd(2, "0"));
  const cents = whole * 100 + frac;
  if (!Number.isSafeInteger(cents)) return null;
  return negative && cents !== 0 ? -cents : cents;
}
