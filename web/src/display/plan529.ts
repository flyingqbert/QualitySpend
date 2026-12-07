/**
 * Port of `:shared` Plan529.kt (`Plan529Math`, `Plan529Input`) and Plan529Display.kt: the 529 projection's math, limits
 * and words (design/529-projection/projection.md §3–§7). Unlike Retirement, the device does the math (it reruns on every
 * slider frame), so the simulation is ported too. It uses only + − × ÷ (no Math.pow), which are exactly rounded the same
 * in JS and on the JVM, so results match to the cent. Months are "YYYY-MM"; chart x values are month indexes
 * (year × 12 + month − 1). Tested against test/golden/plan529.json (`Plan529Golden.kt`).
 */
import { monthShort, monthTitle } from "./dates";
import { formatMoney, formatMoneyShort, parseMoney } from "./money";
import { retirementDollars } from "./overview";
import { chartValueAxis, compact as retirementCompact, parseAmount, percent, type RetirementAxis } from "./retirement";
import { maskSpoken, maskText, type AmountVisibility } from "./hiddenAmounts";

// ---------- Limits (Plan529Math) ----------

export const PLAN529 = {
  GROWTH_MAX_BP: 1200,
  GROWTH_STEP_BP: 50,
  DEFAULT_GROWTH_BP: 600,
  DRAW_YEARS_MIN: 1,
  DRAW_YEARS_MAX: 10,
  DEFAULT_DRAW_YEARS: 4,
  CONTRIBUTION_MAX_CENTS: 10_000_000,
  RANGE_MONTHS_BEFORE: 120,
  RANGE_MONTHS_AFTER: 480,
  SERVER_SLACK_MONTHS: 1,
} as const;

const EXAMPLE_YEARS_AHEAD = 10;
const EXAMPLE_MONTH = 8;

export const PLAN529_WORDS = {
  SECTION: "Projection",
  SETUP_BUTTON: "Pick when draws start",
  KEY_TODAY: "Today",
  KEY_DRAWS_START: "Draws start",
  TABLE_SHOW: "Table",
  TABLE_HIDE: "Hide table",
  TABLE_SHOW_SPOKEN: "Show as table",
  TABLE_HIDE_SPOKEN: "Hide table",
  NO_BALANCE: "The projection starts once the bank reports a balance.",
  NOTHING_TO_DRAW: "Nothing to draw yet. Add money each month to see a payout.",
  ENDED_ACTION: "Pick a new start",
  DRAW_START_LABEL: "Draws start",
  EDITOR_TITLE: "Draws start",
  YEARS_LABEL: "Years of draws",
  GROWTH_LABEL: "Growth",
  CONTRIBUTION_LABEL: "Added each month",
  CONTRIBUTION_SPOKEN: "Added each month, dollars",
  CONTRIBUTION_HELPER: "Until draws start. Leave empty if you don't add money.",
  CONTRIBUTION_PLACEHOLDER: "0",
  EMPTY_CELL: "–",
  TABLE_HEADER: ["Year", "Added", "Drawn", "End balance"],
} as const;

const PROBLEMS = {
  growthBp: "Growth must be 0% to 12% in 0.5% steps.",
  monthlyContributionCents: "Monthly amount must be $0 to $100,000.",
  drawYears: "Years of draws must be 1 to 10.",
  drawStartFormat: "Draw start must be a month like 2031-08.",
  drawStartRange: "Draw start must be within 10 years before and 40 years after this month.",
} as const;

export const CONTRIBUTION_FORMAT_PROBLEM = "Enter an amount like 250 or 250.00.";
export const CONTRIBUTION_MAX_PROBLEM = "Enter an amount up to $100,000.";

// ---------- Types ----------

export interface Plan529Like {
  growthBp: number;
  monthlyContributionCents: number;
  /** "YYYY-MM" */
  drawStartMonth: string;
  drawYears: number;
}

export type Plan529Phase = "Growing" | "Drawing" | "Ended";

export interface Plan529Projection {
  phase: Plan529Phase;
  balanceTodayCents: number;
  peakCents: number | null;
  peakMonth: string | null;
  yearlyDrawCents: number | null;
  drawsLeft: number;
  firstDrawMonth: string | null;
  lastDrawMonth: string;
  lastDrawCents: number | null;
  /** Today, then each month to the last draw; a draw month twice (before and after its draw). */
  points: { month: number; cents: number }[];
  years: { year: number; addedCents: number; drawnCents: number; endBalanceCents: number }[];
}

export interface Plan529Problem {
  field: string;
  message: string;
}

// ---------- Months ----------

const MONTH = /^(\d{4})-(0[1-9]|1[0-2])$/;

export function monthIndex(ym: string): number {
  const m = MONTH.exec(ym);
  if (!m) throw new Error(`Not a YYYY-MM month: ${ym}`);
  return Number(m[1]) * 12 + Number(m[2]) - 1;
}

export function monthAt(index: number): string {
  return `${String(Math.floor(index / 12)).padStart(4, "0")}-${String((((index % 12) + 12) % 12) + 1).padStart(2, "0")}`;
}

// ---------- Math (Plan529Math) ----------

export function drawStartRange(today: string, slackMonths = 0): { start: string; end: string } {
  const t = monthIndex(today);
  return { start: monthAt(t - PLAN529.RANGE_MONTHS_BEFORE - slackMonths), end: monthAt(t + PLAN529.RANGE_MONTHS_AFTER + slackMonths) };
}

/** Before setup: August, 10 years after this month's year. */
export function exampleDrawStart(today: string): string {
  return monthAt((Math.floor(monthIndex(today) / 12) + EXAMPLE_YEARS_AHEAD) * 12 + EXAMPLE_MONTH - 1);
}

/** What first setup saves: the defaults with the picked month. */
export function defaultPlan(drawStartMonth: string): Plan529Like {
  return { growthBp: PLAN529.DEFAULT_GROWTH_BP, monthlyContributionCents: 0, drawStartMonth, drawYears: PLAN529.DEFAULT_DRAW_YEARS };
}

export const examplePlan = (today: string): Plan529Like => defaultPlan(exampleDrawStart(today));

/** The server's check, first problem wins (growth, monthly amount, years, draw start format, range). */
export function plan529Problem(p: Plan529Like, today: string, slackMonths = 0): Plan529Problem | null {
  const { growthBp, monthlyContributionCents: c, drawYears, drawStartMonth } = p;
  if (!Number.isInteger(growthBp) || growthBp < 0 || growthBp > PLAN529.GROWTH_MAX_BP || growthBp % PLAN529.GROWTH_STEP_BP !== 0)
    return { field: "growthBp", message: PROBLEMS.growthBp };
  if (!Number.isInteger(c) || c < 0 || c > PLAN529.CONTRIBUTION_MAX_CENTS) return { field: "monthlyContributionCents", message: PROBLEMS.monthlyContributionCents };
  if (!Number.isInteger(drawYears) || drawYears < PLAN529.DRAW_YEARS_MIN || drawYears > PLAN529.DRAW_YEARS_MAX)
    return { field: "drawYears", message: PROBLEMS.drawYears };
  if (!MONTH.test(drawStartMonth)) return { field: "drawStartMonth", message: PROBLEMS.drawStartFormat };
  const r = drawStartRange(today, slackMonths);
  const s = monthIndex(drawStartMonth);
  if (s < monthIndex(r.start) || s > monthIndex(r.end)) return { field: "drawStartMonth", message: PROBLEMS.drawStartRange };
  return null;
}

export const lastDrawMonth = (p: Plan529Like): string => monthAt(monthIndex(p.drawStartMonth) + 12 * (p.drawYears - 1));

export function plan529Phase(p: Plan529Like, today: string): Plan529Phase {
  const t = monthIndex(today);
  if (t > monthIndex(lastDrawMonth(p))) return "Ended";
  if (t >= monthIndex(p.drawStartMonth)) return "Drawing";
  return "Growing";
}

/** (1 + g)^(1/12) by Newton's method, step for step as Kotlin does it. */
function monthlyFactor(growthBp: number): number {
  if (growthBp === 0) return 1;
  const a = 1 + growthBp / 10_000;
  let q = 1 + (a - 1) / 12;
  for (let i = 0; i < 8; i++) {
    let q11 = 1;
    for (let k = 0; k < 11; k++) q11 *= q;
    q -= (q11 * q - a) / (12 * q11);
  }
  return q;
}

function evenDraw(balance: number, growthBp: number, n: number): number {
  const rate = growthBp / 10_000;
  if (rate === 0) return Math.round(balance / n);
  let grown = 1;
  for (let k = 0; k < n; k++) grown *= 1 + rate;
  return Math.round((balance * rate) / ((1 - 1 / grown) * (1 + rate)));
}

/** Null without a balance. */
export function projectPlan529(p: Plan529Like, balanceCents: number | null, today: string): Plan529Projection | null {
  if (balanceCents === null) return null;
  const t = monthIndex(today);
  const s = monthIndex(p.drawStartMonth);
  const l = monthIndex(lastDrawMonth(p));
  const start = Math.max(0, balanceCents);
  const phase = plan529Phase(p, today);
  if (phase === "Ended")
    return {
      phase, balanceTodayCents: start, peakCents: null, peakMonth: null, yearlyDrawCents: null, drawsLeft: 0,
      firstDrawMonth: null, lastDrawMonth: monthAt(l), lastDrawCents: null, points: [], years: [],
    };
  const q = monthlyFactor(p.growthBp);
  const c = p.monthlyContributionCents;
  const first = t <= s ? s : s + 12 * Math.trunc((t - s + 11) / 12);
  const n = (l - first) / 12 + 1;

  let b = start;
  let draw = 0;
  let peak: number | null = null;
  let lastDraw = 0;
  const points: Plan529Projection["points"] = [];
  const years: Plan529Projection["years"] = [];
  let yearAdded = 0;
  let yearDrawn = 0;
  for (let m = t; m <= l; m++) {
    points.push({ month: m, cents: Math.round(b) });
    if (m === first) {
      if (phase === "Growing") peak = b;
      draw = evenDraw(b, p.growthBp, n);
    }
    if (m >= first && (m - first) % 12 === 0) {
      let d: number;
      if (m === l) {
        d = Math.round(b);
        b = 0;
        lastDraw = d;
      } else {
        d = draw;
        b -= d;
      }
      yearDrawn += d;
      points.push({ month: m, cents: Math.round(b) });
    }
    b *= q;
    if (m < s) {
      b += c;
      yearAdded += c;
    }
    if (m === l || m % 12 === 11) {
      years.push({ year: Math.floor(m / 12), addedCents: yearAdded, drawnCents: yearDrawn, endBalanceCents: m === l ? 0 : Math.round(b) });
      yearAdded = 0;
      yearDrawn = 0;
    }
  }
  return {
    phase,
    balanceTodayCents: start,
    peakCents: peak === null ? null : Math.round(peak),
    peakMonth: peak === null ? null : p.drawStartMonth,
    yearlyDrawCents: n === 1 ? lastDraw : draw,
    drawsLeft: n,
    firstDrawMonth: monthAt(first),
    lastDrawMonth: monthAt(l),
    lastDrawCents: lastDraw,
    points,
    years,
  };
}

// ---------- Input (Plan529Input) ----------

/** "1,250.50" → 125050; blank is $0; negative, letters or 3 decimals are the format error; over $100,000 the max one. */
export function parseContribution(text: string): { cents: number | null; error: string | null } {
  if (text.trim() === "") return { cents: 0, error: null };
  const c = parseAmount(text);
  if (c === null) {
    const raw = parseMoney(text);
    return { cents: null, error: raw !== null && raw > 0 ? CONTRIBUTION_MAX_PROBLEM : CONTRIBUTION_FORMAT_PROBLEM };
  }
  return c > PLAN529.CONTRIBUTION_MAX_CENTS ? { cents: null, error: CONTRIBUTION_MAX_PROBLEM } : { cents: c, error: null };
}

/** The field's text for a saved amount: "" for $0, "250", "1,250.50". */
export function contributionText(cents: number): string {
  return cents === 0 ? "" : formatMoneyShort(cents).replace(/^\$/, "");
}

// ---------- Display (Plan529Display) ----------

const dollars = retirementDollars;

/** Compact to a tenth of a thousand: "$84.2K", "$950"; "$1.23M" from a million. */
export function plan529Compact(cents: number): string {
  const c = Math.abs(cents);
  if (c < 99_950) return retirementCompact(cents);
  const sign = cents < 0 ? "-" : "";
  const hundreds = Math.round(c / 10_000);
  if (hundreds < 10_000) return `${sign}$${Math.trunc(hundreds / 10)}.${hundreds % 10}K`;
  const hundredths = Math.round(c / 1_000_000);
  return `${sign}$${Math.trunc(hundredths / 100)}.${String(hundredths % 100).padStart(2, "0")}M`;
}

export type Plan529ViewKind = "Projection" | "NoBalance" | "Ended";

export interface Plan529Chart {
  x: number[];
  valuesCents: number[];
  axis: RetirementAxis;
  xTicks: { x: number; label: string }[];
  xTicksLarge: { x: number; label: string }[];
  markers: { x: number; valueCents: number; filled: boolean }[];
  keys: string[];
  scrubReadouts: string[];
  scrubSpoken: string[];
  description: string;
}

export interface Plan529Summary {
  headline: string;
  detail: string | null;
  basis: string;
  spoken: string;
}

export interface Plan529TableRow {
  year: string;
  added: string;
  drawn: string;
  endBalance: string;
  addedCompact: string;
  drawnCompact: string;
  endBalanceCompact: string;
  spoken: string;
}

export interface Plan529View {
  kind: Plan529ViewKind;
  example: boolean;
  message: string | null;
  readout: string | null;
  readoutSpoken: string | null;
  chart: Plan529Chart | null;
  summary: Plan529Summary | null;
  table: { header: string[]; rows: Plan529TableRow[] } | null;
}

const years = (n: number) => (n === 1 ? "1 year" : `${n} years`);
const nothingToDraw = (r: Plan529Projection) => (r.yearlyDrawCents ?? 0) < 50;

function readout(r: Plan529Projection, example: boolean, spoken: boolean, amount: (cents: number) => string): string {
  const month = spoken ? monthTitle : monthShort;
  return r.peakCents !== null ? `${example ? "Example: peaks" : "Peaks"} at ${amount(r.peakCents)} in ${month(r.peakMonth!)}` : `${amount(r.balanceTodayCents)} today`;
}

function chart(r: Plan529Projection, example: boolean, v: AmountVisibility): Plan529Chart {
  const pts = r.points;
  const t = pts[0]!.month;
  const l = pts[pts.length - 1]!.month;
  const span = Math.max(1, l - t);
  const tick = (x: number) => ({ x, label: String(Math.floor(x / 12)) });
  const ends = [tick(t), ...(l !== t ? [tick(l)] : [])].filter((e, i, all) => all.findIndex((o) => o.label === e.label) === i);
  let middle: { x: number; label: string } | null = null;
  if (r.peakMonth !== null) {
    const x = monthIndex(r.peakMonth);
    const m = tick(x);
    if (x - t >= span * 0.15 && l - x >= span * 0.15 && !ends.some((e) => e.label === m.label)) middle = m;
  }
  const start = example ? "Example projection." : "Projected balance.";
  const today = maskSpoken(v, () => dollars(r.balanceTodayCents));
  const reach = `${v === "hidden" ? "running out" : "reaching $0"} in ${monthTitle(r.lastDrawMonth)}.`;
  let description: string;
  if (nothingToDraw(r) && r.peakCents !== null)
    description = `${start} ${today} today, ${maskSpoken(v, () => dollars(r.peakCents!))} by ${monthTitle(r.peakMonth!)}. Nothing to draw yet.`;
  else if (nothingToDraw(r)) description = `${start} ${today} today. Nothing to draw yet.`;
  else if (r.peakCents !== null)
    description =
      `${start} ${today} today, grows to ${maskSpoken(v, () => dollars(r.peakCents!))} by ${monthTitle(r.peakMonth!)}, ` +
      `then pays ${maskSpoken(v, () => dollars(r.yearlyDrawCents!))} a year for ${years(r.drawsLeft)}, ${reach}`;
  else if (r.drawsLeft === 1) description = `${start} ${today} today, pays ${maskSpoken(v, () => dollars(r.lastDrawCents!))} in its last draw, ${reach}`;
  else description = `${start} ${today} today, pays ${maskSpoken(v, () => dollars(r.yearlyDrawCents!))} a year for the ${r.drawsLeft} draws left, ${reach}`;
  return {
    x: pts.map((p) => p.month),
    valuesCents: pts.map((p) => p.cents),
    axis: chartValueAxis({ peakCents: Math.max(...pts.map((p) => p.cents)) }, v),
    xTicks: [ends[0]!, ...(middle ? [middle] : []), ...ends.slice(1)],
    xTicksLarge: ends,
    markers: [
      { x: t, valueCents: r.balanceTodayCents, filled: false },
      ...(r.peakCents !== null ? [{ x: monthIndex(r.peakMonth!), valueCents: r.peakCents, filled: true }] : []),
    ],
    keys: r.peakCents !== null ? [PLAN529_WORDS.KEY_TODAY, PLAN529_WORDS.KEY_DRAWS_START] : [PLAN529_WORDS.KEY_TODAY],
    scrubReadouts: pts.map((p) => `${monthShort(monthAt(p.month))} · ${maskText(v, () => plan529Compact(p.cents))}`),
    scrubSpoken: pts.map((p) => `${monthTitle(monthAt(p.month))}, ${maskSpoken(v, () => dollars(p.cents))}`),
    description,
  };
}

function summary(p: Plan529Like, r: Plan529Projection, example: boolean, v: AmountVisibility): Plan529Summary {
  const basis = example ? `Example with ${percent(p.growthBp)} growth` : `Based on today's balance of ${maskText(v, () => dollars(r.balanceTodayCents))}`;
  const basisSpoken = example ? basis.charAt(0).toLowerCase() + basis.slice(1) : `based on today's balance of ${maskSpoken(v, () => dollars(r.balanceTodayCents))}`;
  if (nothingToDraw(r))
    return { headline: PLAN529_WORDS.NOTHING_TO_DRAW, detail: null, basis, spoken: `${PLAN529_WORDS.NOTHING_TO_DRAW} ${basisSpoken.charAt(0).toUpperCase() + basisSpoken.slice(1)}.` };
  const first = r.firstDrawMonth!;
  let detail: string;
  let detailSpoken: string;
  if (r.phase === "Growing") {
    const end = monthAt(monthIndex(first) + 12 * r.drawsLeft - 1);
    detail = `for ${years(r.drawsLeft)}, ${monthShort(first)} – ${monthShort(end)}`;
    detailSpoken = `for ${years(r.drawsLeft)}, ${monthTitle(first)} to ${monthTitle(end)}`;
  } else if (r.drawsLeft === 1) {
    detail = `for the last draw, in ${monthShort(r.lastDrawMonth)}`;
    detailSpoken = `for the last draw, in ${monthTitle(r.lastDrawMonth)}`;
  } else {
    detail = `for the ${r.drawsLeft} draws left, last in ${monthShort(r.lastDrawMonth)}`;
    detailSpoken = `for the ${r.drawsLeft} draws left, last in ${monthTitle(r.lastDrawMonth)}`;
  }
  return {
    headline: `${maskText(v, () => dollars(r.yearlyDrawCents!))} a year`,
    detail,
    basis,
    spoken: `${maskSpoken(v, () => dollars(r.yearlyDrawCents!))} a year ${detailSpoken}, ${basisSpoken}`,
  };
}

function table(r: Plan529Projection, v: AmountVisibility): NonNullable<Plan529View["table"]> {
  const cell = (cents: number, f: (c: number) => string) => (cents === 0 ? PLAN529_WORDS.EMPTY_CELL : maskText(v, () => f(cents)));
  const spoken = (cents: number) => (cents === 0 ? "none" : maskSpoken(v, () => formatMoney(cents)));
  return {
    header: [...PLAN529_WORDS.TABLE_HEADER],
    rows: r.years.map((y) => ({
      year: String(y.year),
      added: cell(y.addedCents, formatMoney),
      drawn: cell(y.drawnCents, formatMoney),
      endBalance: maskText(v, () => formatMoney(y.endBalanceCents)),
      addedCompact: cell(y.addedCents, plan529Compact),
      drawnCompact: cell(y.drawnCents, plan529Compact),
      endBalanceCompact: maskText(v, () => plan529Compact(y.endBalanceCents)),
      spoken: `${y.year}, added ${spoken(y.addedCents)}, drawn ${spoken(y.drawnCents)}, end balance ${maskSpoken(v, () => formatMoney(y.endBalanceCents))}`,
    })),
  };
}

/** The card for [plan] (null: the example before setup). Ended first (needs no balance), then no balance. */
export function plan529View(plan: Plan529Like | null, balanceCents: number | null, today: string, v: AmountVisibility): Plan529View {
  const example = plan === null;
  const p = plan ?? examplePlan(today);
  const empty = { readout: null, readoutSpoken: null, chart: null, summary: null, table: null };
  if (plan529Phase(p, today) === "Ended") return { kind: "Ended", example, message: `The last draw was in ${monthShort(lastDrawMonth(p))}.`, ...empty };
  const r = projectPlan529(p, balanceCents, today);
  if (r === null) return { kind: "NoBalance", example, message: PLAN529_WORDS.NO_BALANCE, ...empty };
  return {
    kind: "Projection",
    example,
    message: null,
    readout: readout(r, example, false, (c) => maskText(v, () => plan529Compact(c))),
    readoutSpoken: readout(r, example, true, (c) => maskSpoken(v, () => dollars(c))),
    chart: chart(r, example, v),
    summary: summary(p, r, example, v),
    table: table(r, v),
  };
}

export interface Plan529Inputs {
  drawStart: string;
  drawStartSpoken: string;
  years: string;
  yearsSpoken: string;
  growth: string;
  growthSpoken: string;
  growthMin: string;
  growthMax: string;
  growthNote: string;
  contribution: string;
}

/** The owner's controls' values and what screen readers say for them. */
export function plan529Inputs(p: Plan529Like): Plan529Inputs {
  return {
    drawStart: monthShort(p.drawStartMonth),
    drawStartSpoken: `${PLAN529_WORDS.DRAW_START_LABEL}, ${monthTitle(p.drawStartMonth)}`,
    years: String(p.drawYears),
    yearsSpoken: years(p.drawYears),
    growth: percent(p.growthBp),
    growthSpoken: `${percent(p.growthBp)} a year growth`,
    growthMin: percent(0),
    growthMax: percent(PLAN529.GROWTH_MAX_BP),
    growthNote: `of ${percent(PLAN529.GROWTH_MAX_BP)}`,
    contribution: contributionText(p.monthlyContributionCents),
  };
}

/** The member's read-only rows; the monthly amount is masked while hidden. */
export function plan529MemberValues(p: Plan529Like, v: AmountVisibility): { label: string; value: string; spoken: string }[] {
  const added = () => formatMoneyShort(p.monthlyContributionCents);
  const W = PLAN529_WORDS;
  return [
    { label: W.DRAW_START_LABEL, value: monthShort(p.drawStartMonth), spoken: `${W.DRAW_START_LABEL}, ${monthTitle(p.drawStartMonth)}` },
    { label: W.YEARS_LABEL, value: String(p.drawYears), spoken: `${W.YEARS_LABEL}, ${years(p.drawYears)}` },
    { label: W.GROWTH_LABEL, value: `${percent(p.growthBp)} a year`, spoken: `${W.GROWTH_LABEL}, ${percent(p.growthBp)} a year` },
    { label: W.CONTRIBUTION_LABEL, value: maskText(v, added), spoken: `${W.CONTRIBUTION_LABEL}, ${maskSpoken(v, added)}` },
  ];
}

/** "No projection yet. Matt can set one up on this account." */
export const plan529NotSavedMember = (ownerName: string | null) => `No projection yet. ${ownerName ?? "The family owner"} can set one up on this account.`;

/** "Only Matt can change this plan." */
export const plan529MemberNote = (ownerName: string | null) => `Only ${ownerName ?? "the family owner"} can change this plan.`;

// ---------- The section (Plan529Display.section) ----------

/** The section's unsaved, on-screen state: the slider being dragged, the amount as typed (null = saved), its error, the month grid open. */
export interface Plan529Edits {
  growthDragBp: number | null;
  contributionText: string | null;
  contributionError: string | null;
  drawStartOpen: boolean;
}

export const NO_PLAN529_EDITS: Plan529Edits = { growthDragBp: null, contributionText: null, contributionError: null, drawStartOpen: false };

/** The draw start grid: `selected` the saved month; before setup `hint` outlines the example month (not selected). */
export interface Plan529Editor {
  selected: string | null;
  initialYear: number;
  hint: string | null;
  rangeStart: string;
  rangeEnd: string;
}

/**
 * Which parts of the Projection section show and the controls' values. `showView`: the chart card (or its message) and
 * summary, from `chartPlan` (null = the example); false for a member before setup, who reads `notSavedText`.
 */
export interface Plan529Section {
  editable: boolean;
  saved: boolean;
  showView: boolean;
  chartPlan: Plan529Like | null;
  notSavedText: string | null;
  showSetupButton: boolean;
  showMemberValues: boolean;
  memberNote: string | null;
  inputs: Plan529Inputs | null;
  growthBp: number;
  canFewerYears: boolean;
  canMoreYears: boolean;
  contributionText: string;
  contributionError: string | null;
  editor: Plan529Editor | null;
}

/**
 * The section for an account (null unless `isPlan529`: its group is "529_plans"). `plan`: the saved one; `editable`: the
 * family owner. Draw the chart with `plan529View(section.chartPlan, …)`, a member's rows with `plan529MemberValues(plan, …)`.
 */
export function plan529Section(
  isPlan529: boolean,
  plan: Plan529Like | null,
  editable: boolean,
  ownerName: string | null,
  today: string,
  edits: Plan529Edits = NO_PLAN529_EDITS,
): Plan529Section | null {
  if (!isPlan529) return null;
  const base = {
    notSavedText: null, showSetupButton: false, showMemberValues: false, memberNote: null, inputs: null,
    growthBp: PLAN529.DEFAULT_GROWTH_BP, canFewerYears: false, canMoreYears: false, contributionText: "", contributionError: null, editor: null,
  };
  if (!editable && plan === null) {
    return { ...base, editable: false, saved: false, showView: false, chartPlan: null, notSavedText: plan529NotSavedMember(ownerName) };
  }
  let chartPlan: Plan529Like | null = null;
  if (plan !== null) {
    // While an error shows, the chart shows the saved amount.
    const typed = edits.contributionText !== null && edits.contributionError === null ? parseContribution(edits.contributionText).cents : null;
    chartPlan = { ...plan, growthBp: edits.growthDragBp ?? plan.growthBp, monthlyContributionCents: typed ?? plan.monthlyContributionCents };
  }
  const inputs = editable && chartPlan !== null ? plan529Inputs(chartPlan) : null;
  const example = exampleDrawStart(today);
  const range = drawStartRange(today);
  return {
    editable,
    saved: plan !== null,
    showView: true,
    chartPlan,
    notSavedText: null,
    showSetupButton: editable && plan === null,
    showMemberValues: !editable,
    memberNote: editable ? null : plan529MemberNote(ownerName),
    inputs,
    growthBp: chartPlan?.growthBp ?? PLAN529.DEFAULT_GROWTH_BP,
    canFewerYears: chartPlan !== null && chartPlan.drawYears > PLAN529.DRAW_YEARS_MIN,
    canMoreYears: chartPlan !== null && chartPlan.drawYears < PLAN529.DRAW_YEARS_MAX,
    contributionText: edits.contributionText ?? inputs?.contribution ?? "",
    contributionError: edits.contributionError,
    editor:
      editable && edits.drawStartOpen
        ? {
            selected: plan?.drawStartMonth ?? null,
            initialYear: Number((plan?.drawStartMonth ?? example).slice(0, 4)),
            hint: plan === null ? example : null,
            rangeStart: range.start,
            rangeEnd: range.end,
          }
        : null,
  };
}
