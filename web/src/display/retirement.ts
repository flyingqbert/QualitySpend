/**
 * Ports of `:shared` RetirementDisplay.kt, RetirementScreenDisplay.kt and RetirementInput.kt (the words, the chart's
 * axes and stacking, the editors' limits) for the Retirement screen. Every figure is the server's (`GET
 * /v1/retirement` or `POST /v1/retirement/preview`); these only word and place them. Months are "YYYY-MM". Tested
 * against test/golden/retirement.json (`RetirementGolden.kt`).
 */
import { monthShort, monthTitle } from "./dates";
import { formatMoney, formatMoneyShort, parseMoney } from "./money";
import { retirementDollars } from "./overview";
import { HIDDEN_AMOUNTS, maskSpoken, maskText, type AmountVisibility } from "./hiddenAmounts";

// ---------- Limits (RetirementMath, RetirementInput) ----------

export const RETIREMENT = {
  MAX_PEOPLE: 2,
  NAME_MAX: 40,
  DEFAULT_ROI_BEFORE_BP: 700,
  DEFAULT_ROI_AFTER_BP: 500,
  DEFAULT_TAX_BP: 2800,
  ROI_BEFORE_MAX_BP: 1500,
  ROI_AFTER_MAX_BP: 1200,
  TAX_MAX_BP: 9900,
  ROI_STEP_BP: 50,
  DEFAULT_WITHDRAWAL_AGE: 60,
  DEFAULT_RETIREMENT_YEARS: 30,
  WITHDRAWAL_AGE_MIN: 1,
  WITHDRAWAL_AGE_MAX: 120,
  RETIREMENT_YEARS_MAX: 80,
  PERCENT_MAX_BP: 10_000,
  MATCH_MAX_BP: 20_000,
  MAX_MONTHLY_CENTS: 1_000_000_000,
  MAX_CENTS: 100_000_000_000,
  MIN_BIRTH_MONTH: "1900-01",
  MIN_AGE_YEARS: 18,
  MAX_AGE_YEARS: 100,
  BIRTH_START_AGE: 40,
  YEARS_PRESETS: [25, 30, 35, 40] as readonly number[],
  TAX_PRESETS_BP: [1500, 2000, 2200, 2500, 2800, 3200] as readonly number[],
  AMOUNT_PROBLEM: "Enter an amount.",
  MONTHLY_PROBLEM: "Enter an amount up to $10,000,000 a month.",
  BIRTH_PROBLEM: "Pick the birth month.",
} as const;

// ---------- Wire shapes these read ----------

export interface RetirementSettingsLike {
  roiBeforeBp: number;
  roiAfterBp: number;
  taxRateBp: number;
}

/** How "Puts in" is typed (`ContributionKind`): a percent of pay, or a fixed amount each month. */
export type ContributionKind = "percent" | "amount";

export interface RetirementPersonLike {
  id: string;
  position: number;
  name: string;
  birthMonth: string;
  salaryCents: number;
  contributionBp: number;
  matchBp: number;
  matchUpToBp: number;
  pensionBp: number;
  balanceCents: number;
  balanceUpdatedAt: string;
  stopWorkMonth: string;
  withdrawalAge: number;
  retirementYears: number;
  /** "percent": [contributionBp] of salary; "amount": [contributionMonthlyCents] each month. Both are kept. */
  contributionKind: ContributionKind | string;
  contributionMonthlyCents: number;
  /** "percent": [matchBp] up to [matchUpToBp]; "amount": [matchMonthlyCents] each month, no cap. Both are kept. */
  matchKind: ContributionKind | string;
  matchMonthlyCents: number;
}

/** Every answer about a person (`RetirementPersonDraft`; the create request's fields). */
export type RetirementDraftLike = Omit<RetirementPersonLike, "id" | "position" | "balanceUpdatedAt">;

export interface RetirementPartsLike {
  todayCents: number;
  addedCents: number;
  growthCents: number;
}

export interface RetirementPersonProjectionLike {
  personId: string;
  yearsWorking: number;
  yearsWaiting: number;
  retirementYears: number;
  stopMonth: string;
  withdrawalMonth: string;
  endMonth: string;
  stopAge: number;
  withdrawalStartAge: number;
  endAge: number;
  atWithdrawalCents: number;
  parts: RetirementPartsLike;
}

export interface RetirementPointLike {
  year: number;
  balanceCents: number;
}

export interface RetirementChartLike {
  series: readonly (readonly RetirementPointLike[])[];
  years: readonly number[];
  valuesCents: readonly (readonly number[])[];
  totalsCents: readonly number[];
  peakCents: number;
  peakMonth: string;
  endYear: number;
  stopYears: readonly (number | null)[];
  withdrawalYears: readonly number[];
}

export interface RetirementHouseholdLike {
  asOfMonth: string;
  people: readonly RetirementPersonProjectionLike[];
  spendDownMonthly: { beforeTaxCents: number; afterTaxCents: number };
  keepPrincipalMonthly: { beforeTaxCents: number; afterTaxCents: number };
  fullFromMonth: string | null;
  balanceTodayCents: number;
  sumAtStartsCents: number;
  parts: RetirementPartsLike;
  chart: RetirementChartLike;
}

// ---------- Months (the sheet's month math: only months count) ----------

const pad2 = (n: number) => String(n).padStart(2, "0");
const floorDiv = (a: number, b: number) => Math.floor(a / b);

function index(ym: string): number {
  const m = /^(\d{4})-(\d{2})$/.exec(ym);
  if (!m) throw new Error(`Not a YYYY-MM month: ${ym}`);
  return Number(m[1]) * 12 + Number(m[2]) - 1;
}

/** Negative, zero or positive as [a] is before, the same as or after [b]. */
export function compareMonths(a: string, b: string): number {
  return index(a) - index(b);
}

export const laterMonth = (a: string, b: string) => (compareMonths(a, b) >= 0 ? a : b);
export const earlierMonth = (a: string, b: string) => (compareMonths(a, b) <= 0 ? a : b);
export const monthYear = (ym: string) => Number(ym.slice(0, 4));
const withYear = (ym: string, year: number) => `${String(year).padStart(4, "0")}-${ym.slice(5, 7)}`;

/** Whole years old in [month]. */
export function ageAt(birth: string, month: string): number {
  return floorDiv(index(month) - index(birth), 12);
}

/** The month the person turns [age]. */
export function turns(birth: string, age: number): string {
  return withYear(birth, monthYear(birth) + age);
}

/** The youngest withdrawal age that doesn't start before [stop]: the age the person turns in or after it. */
export function earliestWithdrawalAge(birth: string, stop: string): number {
  return -floorDiv(-(index(stop) - index(birth)), 12);
}

/** This month in the browser's time zone (only before the server has said, e.g. with nobody added yet). */
export function currentMonth(now: Date = new Date()): string {
  return `${now.getFullYear()}-${pad2(now.getMonth() + 1)}`;
}

// ---------- Money and words ----------

/** "$12,751". */
export const retirementMoney = retirementDollars;

/** Compact: "$3.61M", "$416K", "$950". */
export function compact(cents: number): string {
  const c = Math.abs(cents);
  const sign = cents < 0 && c >= 50 ? "-" : "";
  if (c >= 100_000_000) {
    const hundredths = Math.round(c / 1_000_000);
    return `${sign}$${Math.trunc(hundredths / 100)}.${pad2(hundredths % 100)}M`;
  }
  if (c >= 100_000) return `${sign}$${Math.round(c / 100_000)}K`;
  return sign + retirementDollars(c);
}

/** "28%", "7.5%". */
export function percent(bp: number): string {
  const whole = Math.trunc(bp / 100);
  const frac = pad2(bp % 100).replace(/0+$/, "");
  return frac === "" ? `${whole}%` : `${whole}.${frac}%`;
}

/** "4 yrs", "1 yr", "10 yrs 7 mo", "0 mo". */
export function yearsMonths(years: number): string {
  const m = Math.floor(years * 12 + 0.5);
  const a = Math.trunc(m / 12);
  const b = m % 12;
  const parts = [a > 0 ? (a === 1 ? "1 yr" : `${a} yrs`) : null, b > 0 ? `${b} mo` : null].filter(Boolean);
  return parts.length ? parts.join(" ") : "0 mo";
}

/** "1 yr", "40 yrs" (the years chips and stepper). */
export function yearsShort(n: number): string {
  return n === 1 ? "1 yr" : `${n} yrs`;
}

// ---------- Person ----------

/** "45 today". */
export function ageTodayText(p: { birthMonth: string }, today: string): string {
  return `${ageAt(p.birthMonth, today)} today`;
}

/** "Works to Sep 2035 · waits 4 yrs · draws 40 yrs". */
export function phaseCaption(p: Pick<RetirementPersonLike, "stopWorkMonth" | "retirementYears">, r: Pick<RetirementPersonProjectionLike, "yearsWaiting">, today: string): string {
  const c = compareMonths(p.stopWorkMonth, today);
  const work = c < 0 ? `Stopped ${monthShort(p.stopWorkMonth)}` : c === 0 ? "Stops now" : `Works to ${monthShort(p.stopWorkMonth)}`;
  const wait = r.yearsWaiting > 0.04 ? `waits ${yearsMonths(r.yearsWaiting)}` : "no wait";
  return `${work} · ${wait} · draws ${p.retirementYears} yrs`;
}

/** The timeline's accessible sentence. */
export function timelineDescription(p: Pick<RetirementPersonLike, "name" | "stopWorkMonth">, r: RetirementPersonProjectionLike, today: string): string {
  const work = compareMonths(p.stopWorkMonth, today) < 0 ? "stopped working" : "works until";
  return `${p.name}: ${work} ${monthTitle(p.stopWorkMonth)}, withdrawals from ${monthTitle(r.withdrawalMonth)} at ${r.withdrawalStartAge}, money lasts until ${monthTitle(r.endMonth)}.`;
}

/** "Stops at 56 in Jul 2037 · withdrawals start Jul 2041 at 60". */
export function stopSummary(r: Pick<RetirementPersonProjectionLike, "stopAge" | "stopMonth" | "withdrawalMonth" | "withdrawalStartAge">): string {
  return `Stops at ${r.stopAge} in ${monthShort(r.stopMonth)} · withdrawals start ${monthShort(r.withdrawalMonth)} at ${r.withdrawalStartAge}`;
}

/** Step 4 of Add a person: the stop summary, plus ", 4 yrs later" when there's a wait. */
export function wizardStopSummary(r: Pick<RetirementPersonProjectionLike, "stopAge" | "stopMonth" | "withdrawalMonth" | "withdrawalStartAge" | "yearsWaiting">): string {
  return stopSummary(r) + (r.yearsWaiting > 0.04 ? `, ${yearsMonths(r.yearsWaiting)} later` : "");
}

/** The calendar date of [instant] in [timeZone]. */
function localDate(instant: string, timeZone: string): { year: number; month: number; day: number } {
  const parts = new Intl.DateTimeFormat("en-US", { timeZone, year: "numeric", month: "numeric", day: "numeric" }).formatToParts(new Date(instant));
  const get = (t: string) => Number(parts.find((p) => p.type === t)!.value);
  return { year: get("year"), month: get("month"), day: get("day") };
}

/** "Nov 3, 2026": when the balance was last saved, in the user's time zone. */
export function balanceUpdatedText(p: { balanceUpdatedAt: string }, timeZone: string): string {
  const d = localDate(p.balanceUpdatedAt, timeZone);
  return `${monthShort(`${d.year}-${pad2(d.month)}`).slice(0, 3)} ${d.day}, ${d.year}`;
}

/** "Matt's balance today $1,007,700.58, updated Nov 3, 2026. Update" (hidden: "… today hidden, …"). */
export function balanceDescription(p: { name: string; balanceCents: number; balanceUpdatedAt: string }, timeZone: string, visibility: AmountVisibility): string {
  return `${p.name}'s balance today ${maskSpoken(visibility, () => formatMoney(p.balanceCents))}, updated ${balanceUpdatedText(p, timeZone)}. Update`;
}

/** "Balance today" on the person card and the person settings row: "$1,007,700.58" or the mask. */
export const balanceText = (p: { balanceCents: number }, visibility: AmountVisibility): string => maskText(visibility, () => formatMoney(p.balanceCents));

/** What screen readers say for [balanceText]: the balance, or "hidden". */
export const balanceSpoken = (p: { balanceCents: number }, visibility: AmountVisibility): string => maskSpoken(visibility, () => formatMoney(p.balanceCents));

export type RetirementPartKind = "today" | "added" | "growth";

export interface RetirementPartDisplay {
  kind: RetirementPartKind;
  label: string;
  /** Sizes the bar only (the bar stays while hidden). */
  amountCents: number;
  text: string;
  /** "Growth $1.2M" (hidden: "Growth hidden"). */
  spoken: string;
}

function part(kind: RetirementPartKind, label: string, cents: number, v: AmountVisibility): RetirementPartDisplay {
  return { kind, label, amountCents: cents, text: maskText(v, () => compact(cents)), spoken: `${label} ${maskSpoken(v, () => compact(cents))}` };
}

/** Today / Added / Growth in compact money; parts under 50¢ are left out. Hidden masks the legend text, not the bar. */
export function retirementParts(parts: RetirementPartsLike, visibility: AmountVisibility): RetirementPartDisplay[] {
  const all: RetirementPartDisplay[] = [
    part("today", "Today", parts.todayCents, visibility),
    part("added", "Added", parts.addedCents, visibility),
    part("growth", "Growth", parts.growthCents, visibility),
  ];
  return all.filter((p) => p.amountCents >= 50);
}

/** Each part's share of the bar (0–1), leaving out slivers under 0.2% (Android `RetirementPartsBar`). */
export function partShares(parts: readonly RetirementPartDisplay[]): { kind: RetirementPartKind; share: number }[] {
  const total = Math.max(1, parts.reduce((s, p) => s + p.amountCents, 0));
  return parts.filter((p) => p.amountCents / total > 0.002).map((p) => ({ kind: p.kind, share: p.amountCents / total }));
}

export interface RetirementPersonCardDisplay {
  name: string;
  age: string;
  balance: string;
  balanceDescription: string;
  phaseCaption: string;
  timelineDescription: string;
  withdrawalLabel: string;
  endLabel: string;
  atWithdrawalLabel: string;
  atWithdrawal: string;
  /** "At withdrawals, Sep 2039, $2,387,672" (hidden: "…, hidden"). */
  atWithdrawalSpoken: string;
  parts: RetirementPartDisplay[];
}

/** `RetirementDisplay.personCard`. */
export function personCard(p: RetirementPersonLike, r: RetirementPersonProjectionLike, today: string, timeZone: string, visibility: AmountVisibility): RetirementPersonCardDisplay {
  const atLabel = `At withdrawals, ${monthShort(r.withdrawalMonth)}`;
  return {
    name: p.name,
    age: String(ageAt(p.birthMonth, today)),
    balance: balanceText(p, visibility),
    balanceDescription: balanceDescription(p, timeZone, visibility),
    phaseCaption: phaseCaption(p, r, today),
    timelineDescription: timelineDescription(p, r, today),
    withdrawalLabel: monthShort(r.withdrawalMonth),
    endLabel: monthShort(r.endMonth),
    atWithdrawalLabel: atLabel,
    atWithdrawal: maskText(visibility, () => retirementDollars(r.atWithdrawalCents)),
    atWithdrawalSpoken: `${atLabel}, ${maskSpoken(visibility, () => retirementDollars(r.atWithdrawalCents))}`,
    parts: retirementParts(r.parts, visibility),
  };
}

/** A person's timeline lane: each phase as a share of the longest person's span, so both lanes line up. */
export interface RetirementLane {
  working: number;
  waiting: number;
  drawing: number;
}

export function lanes(people: readonly Pick<RetirementPersonProjectionLike, "yearsWorking" | "yearsWaiting" | "retirementYears">[]): RetirementLane[] {
  const span = (p: (typeof people)[number]) => p.yearsWorking + p.yearsWaiting + p.retirementYears;
  const domain = Math.max(1, ...people.map(span));
  return people.map((p) => ({ working: p.yearsWorking / domain, waiting: p.yearsWaiting / domain, drawing: p.retirementYears / domain }));
}

// ---------- Household ----------

export interface RetirementTogetherDisplay {
  balanceToday: string;
  sumAtStarts: string;
  starts: string;
  parts: RetirementPartDisplay[];
  /** What screen readers say for each row ("Balance today, hidden"). */
  balanceTodaySpoken: string;
  sumAtStartsSpoken: string;
}

/** The "Together" card (2 people only). */
export function together(people: readonly { name: string }[], h: RetirementHouseholdLike, visibility: AmountVisibility): RetirementTogetherDisplay | null {
  if (people.length < 2) return null;
  const v = visibility;
  const starts = people.map((p, i) => `${p.name} ${monthShort(h.people[i]!.withdrawalMonth)}`).join(" + ");
  return {
    balanceToday: maskText(v, () => formatMoney(h.balanceTodayCents)),
    sumAtStarts: maskText(v, () => retirementDollars(h.sumAtStartsCents)),
    starts,
    parts: retirementParts(h.parts, v),
    balanceTodaySpoken: `Balance today, ${maskSpoken(v, () => formatMoney(h.balanceTodayCents))}`,
    sumAtStartsSpoken: `Sum at each start, ${starts}, ${maskSpoken(v, () => retirementDollars(h.sumAtStartsCents))}`,
  };
}

export interface RetirementIncomeDisplay {
  fromPrefix: string;
  compactFromPrefix: string;
  taxLink: string;
  taxLinkDescription: string;
  spendDownAfterTax: string;
  spendDownBeforeTax: string;
  keepPrincipalAfterTax: string;
  keepPrincipalBeforeTax: string;
  /** Polite live region after a slider moves; "" while hidden (nothing to announce). */
  liveDescription: string;
  /** The four amounts as screen readers say them on focus (hidden: "Spend it down hidden a month after tax, …"). */
  amountsDescription: string;
}

/** The dock: both income views, before and after tax. Null with nobody. Hidden masks the four amounts. */
export function income(h: RetirementHouseholdLike, settings: RetirementSettingsLike, visibility: AmountVisibility): RetirementIncomeDisplay | null {
  const from = h.fullFromMonth;
  if (!from) return null;
  const v = visibility;
  const tax = percent(settings.taxRateBp);
  const d = retirementDollars;
  const sdAfter = h.spendDownMonthly.afterTaxCents;
  const sdBefore = h.spendDownMonthly.beforeTaxCents;
  const kpAfter = h.keepPrincipalMonthly.afterTaxCents;
  const kpBefore = h.keepPrincipalMonthly.beforeTaxCents;
  return {
    fromPrefix: `Per month from ${monthShort(from)}, after`,
    compactFromPrefix: `From ${monthShort(from)}, after`,
    taxLink: `${tax} tax`,
    taxLinkDescription: `${tax} tax. Change tax rate`,
    spendDownAfterTax: maskText(v, () => d(sdAfter)),
    spendDownBeforeTax: `${maskText(v, () => d(sdBefore))} before tax`,
    keepPrincipalAfterTax: maskText(v, () => d(kpAfter)),
    keepPrincipalBeforeTax: `${maskText(v, () => d(kpBefore))} before tax`,
    liveDescription: v === "hidden" ? "" : `Spend it down ${d(sdAfter)} a month after tax. Keep the principal ${d(kpAfter)}.`,
    amountsDescription:
      `Spend it down ${maskSpoken(v, () => d(sdAfter))} a month after tax, ${maskSpoken(v, () => d(sdBefore))} before tax. ` +
      `Keep the principal ${maskSpoken(v, () => d(kpAfter))} a month after tax, ${maskSpoken(v, () => d(kpBefore))} before tax.`,
  };
}

/** "7% · 5%". */
export function returnsSummary(s: RetirementSettingsLike): string {
  return `${percent(s.roiBeforeBp)} · ${percent(s.roiAfterBp)}`;
}

/** The returns aren't 7% / 5%: offer "Reset returns". */
export function returnsChanged(s: RetirementSettingsLike): boolean {
  return s.roiBeforeBp !== RETIREMENT.DEFAULT_ROI_BEFORE_BP || s.roiAfterBp !== RETIREMENT.DEFAULT_ROI_AFTER_BP;
}

export interface RetirementTaxChoices {
  presets: { bp: number; text: string; selected: boolean }[];
  otherText: string;
  otherSelected: boolean;
}

export function taxChoices(s: RetirementSettingsLike): RetirementTaxChoices {
  const presets = RETIREMENT.TAX_PRESETS_BP.map((bp) => ({ bp, text: percent(bp), selected: bp === s.taxRateBp }));
  const other = !presets.some((p) => p.selected);
  return { presets, otherText: other ? percent(s.taxRateBp) : "", otherSelected: other };
}

// ---------- Chart ----------

/** "Together, peaks at $3.61M in Jul 2041" (one person: "Peaks at …"). */
export function chartReadout(c: RetirementChartLike, people: readonly { name: string }[], visibility: AmountVisibility): string {
  return `${people.length > 1 ? "Together, peaks" : "Peaks"} at ${maskText(visibility, () => compact(c.peakCents))} in ${monthShort(c.peakMonth)}`;
}

/** What screen readers say for [chartReadout] (hidden: "Together, peaks at hidden in Jul 2041"). */
export function chartReadoutSpoken(c: RetirementChartLike, people: readonly { name: string }[], visibility: AmountVisibility): string {
  return `${people.length > 1 ? "Together, peaks" : "Peaks"} at ${maskSpoken(visibility, () => compact(c.peakCents))} in ${monthShort(c.peakMonth)}`;
}

function scrub(c: RetirementChartLike, people: readonly { name: string }[], year: number, sep: string, amount: (real: () => string) => string): string {
  const k = c.years.indexOf(year);
  if (k < 0) return String(year);
  const each = people.map((p, i) => `${p.name} ${amount(() => compact(c.valuesCents[i]![k]!))}`);
  const all = people.length > 1 ? [`together ${amount(() => compact(c.totalsCents[k]!))}`] : [];
  return [String(year), ...each, ...all].join(sep);
}

/** While reading a year: "2041 · Matt $2.39M · Kelly $1.26M · together $3.65M". */
export function chartScrubReadout(c: RetirementChartLike, people: readonly { name: string }[], year: number, visibility: AmountVisibility): string {
  return scrub(c, people, year, " · ", (real) => maskText(visibility, real));
}

/** What screen readers say for [chartScrubReadout]: "2041, Matt $2.39M, …" (hidden: "2041, Matt hidden, …"). */
export function chartScrubSpoken(c: RetirementChartLike, people: readonly { name: string }[], year: number, visibility: AmountVisibility): string {
  return scrub(c, people, year, ", ", (real) => maskSpoken(visibility, real));
}

/** The chart's accessible summary. Hidden: "Peaks at hidden in Jul 2041, runs out by 2080." */
export function chartDescription(c: RetirementChartLike, people: readonly { name: string }[], visibility: AmountVisibility): string {
  const names = people.map((p) => p.name).join(" and ");
  if (visibility === "hidden") return `Stacked balance over time for ${names}. Peaks at ${HIDDEN_AMOUNTS.SPOKEN} in ${monthShort(c.peakMonth)}, runs out by ${c.endYear}.`;
  return `Stacked balance over time for ${names}. Peaks at ${compact(c.peakCents)} in ${monthShort(c.peakMonth)}, reaches $0 by ${c.endYear}.`;
}

/** A person's balance at fractional [year]: straight lines between the series' points; $0 after the last. */
function interp(series: readonly RetirementPointLike[], year: number): number {
  if (series.length === 0) return 0;
  if (year <= series[0]!.year) return series[0]!.balanceCents;
  for (let i = 1; i < series.length; i++) {
    const a = series[i - 1]!;
    const b = series[i]!;
    if (year <= b.year) {
      const ac = a.balanceCents;
      return ac + ((b.balanceCents - ac) * (year - a.year)) / (b.year - a.year);
    }
  }
  return 0;
}

/** The top of person [i]'s band at fractional [year] (everyone up to and including them). */
function stackedAt(c: RetirementChartLike, i: number, year: number): number {
  let sum = 0;
  for (let j = 0; j <= i; j++) sum += interp(c.series[j]!, year);
  return Math.round(sum);
}

export interface RetirementChartMarker {
  year: number;
  valueCents: number;
  position: number;
  /** Stops working (hollow); else withdrawals start (filled). */
  stop: boolean;
}

export interface RetirementChartSeries {
  /** [person][yearIndex]: the top of each band, in cents. */
  tops: number[][];
  markers: RetirementChartMarker[];
  /** By year index. */
  scrubReadouts: string[];
  /** [scrubReadouts] as screen readers say them. */
  scrubSpoken: string[];
}

/** `RetirementDisplay.chartSeries`: stacked band tops, the stop / withdrawal markers on each band, and each year's readout. */
export function chartSeries(c: RetirementChartLike, people: readonly { name: string; position: number }[], visibility: AmountVisibility): RetirementChartSeries {
  return {
    tops: people.map((_, i) => c.years.map((_, k) => c.valuesCents.slice(0, i + 1).reduce((s, v) => s + v[k]!, 0))),
    markers: people.flatMap((p, i) => {
      const out: RetirementChartMarker[] = [];
      const stop = c.stopYears[i];
      if (stop !== null && stop !== undefined) out.push({ year: stop, valueCents: stackedAt(c, i, stop), position: p.position, stop: true });
      const w = c.withdrawalYears[i]!;
      out.push({ year: w, valueCents: stackedAt(c, i, w), position: p.position, stop: false });
      return out;
    }),
    scrubReadouts: c.years.map((y) => chartScrubReadout(c, people, y, visibility)),
    scrubSpoken: c.years.map((y) => chartScrubSpoken(c, people, y, visibility)),
  };
}

export interface RetirementAxis {
  maxCents: number;
  ticks: { valueCents: number; label: string }[];
}

const AXIS_STEPS = [10_000, 25_000, 50_000, 100_000, 250_000, 500_000, 1_000_000, 2_000_000, 5_000_000];

function axisLabel(dollars: number): string {
  if (dollars === 0) return "$0";
  if (dollars >= 250_000) return `$${percent(Math.trunc(dollars / 10_000)).replace(/%$/, "")}M`;
  return `$${Math.trunc(dollars / 1000)}K`;
}

/**
 * The value axis: a round step that fits the peak in about 3 gridlines, the top a step above the peak (+5%). Hidden: the
 * same ticks (gridlines don't move) with "" labels.
 */
export function chartValueAxis(c: Pick<RetirementChartLike, "peakCents">, visibility: AmountVisibility): RetirementAxis {
  const peakDollars = c.peakCents / 100;
  const step = AXIS_STEPS.find((s) => peakDollars / s <= 3.2) ?? Math.ceil(peakDollars / 3.2 / 10_000_000) * 10_000_000;
  const top = Math.max(step, Math.ceil((peakDollars * 1.05) / step) * step);
  const ticks = Array.from({ length: Math.trunc(top / step) + 1 }, (_, k) => ({ valueCents: k * step * 100, label: visibility === "hidden" ? "" : axisLabel(k * step) }));
  return { maxCents: top * 100, ticks };
}

/** The year axis: today's year, then every 20th year up to the end, none closer than [minGapYears] to today's. */
export function chartYearTicks(c: Pick<RetirementChartLike, "years" | "endYear">, minGapYears = 10): number[] {
  const start = c.years[0]!;
  const out = [start];
  for (let y = (Math.trunc(start / 20) + 1) * 20; y <= c.endYear; y += 20) if (y - start >= minGapYears) out.push(y);
  return out;
}

export interface RetirementTable {
  header: string[];
  rows: string[][];
  /** Each row as screen readers say it: "2041, Matt $2.39M, Kelly $1.26M, Together $3.65M" (hidden: "… Matt hidden, …"). */
  spokenRows: string[];
}

/** "Show as table": Year, each person, Together (2 people); hidden masks every cell but the year. Rows: today's year, then every 5th year, then the last. */
export function chartTable(c: RetirementChartLike, people: readonly { name: string }[], visibility: AmountVisibility): RetirementTable {
  const start = c.years[0]!;
  const rows: number[] = [];
  let y = start;
  while (y <= c.endYear) {
    rows.push(y);
    y = y === start ? (Math.trunc(y / 5) + 1) * 5 : y + 5;
  }
  if (rows.at(-1) !== c.endYear) rows.push(c.endYear);
  const two = people.length > 1;
  const header = ["Year", ...people.map((p) => p.name), ...(two ? ["Together"] : [])];
  const cells = (yr: number, amount: (real: () => string) => string): string[] => {
    const k = c.years.indexOf(yr);
    return [String(yr), ...people.map((_, i) => amount(() => compact(c.valuesCents[i]![k]!))), ...(two ? [amount(() => compact(c.totalsCents[k]!))] : [])];
  };
  return {
    header,
    rows: rows.map((yr) => cells(yr, (real) => maskText(visibility, real))),
    spokenRows: rows.map((yr) => {
      const [year, ...amounts] = cells(yr, (real) => maskSpoken(visibility, real));
      return [year, ...amounts.map((a, i) => `${header[i + 1]} ${a}`)].join(", ");
    }),
  };
}

// ---------- Editors ----------

type PayLike = Pick<RetirementDraftLike, "salaryCents" | "contributionBp" | "matchBp" | "matchUpToBp" | "pensionBp" | "contributionKind" | "contributionMonthlyCents" | "matchKind" | "matchMonthlyCents">;

/** "4%" / "$500 a month" ([money] masks the amount when hidden), then the match and pension. */
function contributionsText(d: PayLike, money: (real: () => string) => string): string {
  const monthly = (c: number) => (c > 0 ? `${money(() => formatMoneyShort(c))} a month` : null);
  const putsIn = d.contributionKind === "amount" ? monthly(d.contributionMonthlyCents) : d.contributionBp > 0 ? percent(d.contributionBp) : null;
  const employerAmount = monthly(d.matchMonthlyCents);
  const employer =
    d.matchKind === "amount"
      ? employerAmount && `employer ${employerAmount}`
      : putsIn && `employer ${percent(d.matchBp)} up to ${percent(d.matchUpToBp)}`;
  const pension = d.pensionBp > 0 ? `pension ${percent(d.pensionBp)}` : null;
  return [putsIn, employer, pension].filter(Boolean).join(", ") || "no contributions";
}

/**
 * "$102,948 · 4%, employer 75% up to 4%" (", pension 3%"); "$182,199 · no contributions". Hidden (the settings row only;
 * the wizard's review is an editor and stays shown): "$•••• · 4%, …".
 */
export function payText(d: PayLike, visibility: AmountVisibility): string {
  return `${maskText(visibility, () => retirementDollars(d.salaryCents))} · ${contributionsText(d, (real) => maskText(visibility, real))}`;
}

/** What screen readers say for [payText]: "$102,948, 4%, employer 75% up to 4%" (hidden: "hidden, 4%, …"). */
export function paySpoken(d: PayLike, visibility: AmountVisibility): string {
  return `${maskSpoken(visibility, () => retirementDollars(d.salaryCents))}, ${contributionsText(d, (real) => maskSpoken(visibility, real))}`;
}

/** `RetirementMath.yearlyContribution` for typed answers (the pay editor's live sum): what goes in each year, in cents. */
function yearlyContribution(v: RetirementPayValues): { you: number; match: number; pension: number; total: number } {
  const s = v.salaryCents;
  const amount = v.contributionKind === "amount";
  // A monthly amount puts in 12 × it, matched up to matchUpTo of salary; a percent exactly as the sheet computes it.
  const r0 = amount ? v.contributionMonthlyCents * 12 : s * (v.contributionBp / 10_000);
  // An employer's monthly amount adds 12 × it, whatever goes in (no cap).
  const r1 =
    v.matchKind === "amount"
      ? v.matchMonthlyCents * 12
      : amount ? Math.min(r0, s * (v.matchUpToBp / 10_000)) * (v.matchBp / 10_000) : s * (Math.min(v.contributionBp, v.matchUpToBp) / 10_000) * (v.matchBp / 10_000);
  const r2 = s * (v.pensionBp / 10_000);
  return { you: Math.round(r0), match: Math.round(r1), pension: Math.round(r2), total: Math.round(r0 + r1 + r2) };
}

/** The live sum under the pay fields; null while a field is wrong. */
export function paySummary(form: RetirementPayForm): string | null {
  const v = payValues(form);
  if (!v) return null;
  const c = yearlyContribution(v);
  const $ = retirementDollars;
  if (c.total < 50) return "Nothing goes in while working.";
  if (c.pension >= 50) return `${$(c.total)} a year goes in: ${$(c.you)} contribution + ${$(c.match)} match + ${$(c.pension)} pension.`;
  return `${$(c.total)} a year goes in: ${$(c.you)} contribution + ${$(c.match)} match.`;
}

/** "Turns 60 in Jul 2041, before stopping work in Jul 2043. Move the stop date or start withdrawals at 62." */
export function withdrawalFixText(p: Pick<RetirementDraftLike, "birthMonth" | "withdrawalAge" | "stopWorkMonth">, fixAge: number): string {
  return `Turns ${p.withdrawalAge} in ${monthShort(turns(p.birthMonth, p.withdrawalAge))}, before stopping work in ${monthShort(p.stopWorkMonth)}. Move the stop date or start withdrawals at ${fixAge}.`;
}

/** The one-tap fix's age when withdrawals would start before a future stop month; null when nothing needs fixing. */
export function withdrawalFixAge(p: Pick<RetirementDraftLike, "birthMonth" | "withdrawalAge" | "stopWorkMonth">, today: string): number | null {
  if (compareMonths(turns(p.birthMonth, p.withdrawalAge), p.stopWorkMonth) >= 0 || compareMonths(p.stopWorkMonth, today) <= 0) return null;
  return earliestWithdrawalAge(p.birthMonth, p.stopWorkMonth);
}

export interface RetirementWithdrawalFix {
  text: string;
  /** "Start at 62". */
  button: string;
  age: number;
}

export function withdrawalFix(p: Pick<RetirementDraftLike, "birthMonth" | "withdrawalAge" | "stopWorkMonth">, today: string): RetirementWithdrawalFix | null {
  const age = withdrawalFixAge(p, today);
  return age === null ? null : { text: withdrawalFixText(p, age), button: `Start at ${age}`, age };
}

/** The toast after a tap-save editor visit: what changed, newest field first. */
export function visitMessage(name: string, before: RetirementTapFields, now: RetirementTapFields): string {
  if (now.withdrawalAge !== before.withdrawalAge) return `${name}'s withdrawals now start at ${now.withdrawalAge}`;
  if (now.stopWorkMonth !== before.stopWorkMonth) return `${name} stops working ${monthShort(now.stopWorkMonth)}`;
  if (now.birthMonth !== before.birthMonth) return `${name}'s birth date is now ${monthShort(now.birthMonth)}`;
  return `${name}'s money now lasts ${now.retirementYears} years`;
}

/** The fields the tap-save editors change (birth, stop, withdrawal age, years). */
export type RetirementTapFields = Pick<RetirementDraftLike, "birthMonth" | "stopWorkMonth" | "withdrawalAge" | "retirementYears">;

export function tapFields(p: RetirementTapFields): RetirementTapFields {
  return { birthMonth: p.birthMonth, stopWorkMonth: p.stopWorkMonth, withdrawalAge: p.withdrawalAge, retirementYears: p.retirementYears };
}

export interface RetirementStepper {
  canDecrease: boolean;
  canIncrease: boolean;
}

/** Withdrawals can't start before the person stops working (or before today). */
export function withdrawalAgeStepper(p: Pick<RetirementPersonLike, "birthMonth" | "withdrawalAge">, proj: Pick<RetirementPersonProjectionLike, "stopAge">, today: string): RetirementStepper {
  const minAge = Math.max(proj.stopAge, ageAt(p.birthMonth, today));
  return { canDecrease: p.withdrawalAge > Math.max(minAge, RETIREMENT.WITHDRAWAL_AGE_MIN), canIncrease: p.withdrawalAge < RETIREMENT.WITHDRAWAL_AGE_MAX };
}

export function yearsStepper(p: Pick<RetirementPersonLike, "retirementYears">): RetirementStepper {
  return { canDecrease: p.retirementYears > 1, canIncrease: p.retirementYears < RETIREMENT.RETIREMENT_YEARS_MAX };
}

/** Withdrawals start the month the person turns the withdrawal age (false: the stop month pushes them later). */
export function withdrawalStartsAtAge(birthMonth: string, withdrawalAge: number, r: Pick<RetirementPersonProjectionLike, "withdrawalMonth">): boolean {
  return r.withdrawalMonth === turns(birthMonth, withdrawalAge);
}

/** The latest stop month: when withdrawals start, or today if that's past. */
export function latestStopMonth(p: Pick<RetirementPersonLike, "birthMonth" | "withdrawalAge">, today: string): string {
  return laterMonth(turns(p.birthMonth, p.withdrawalAge), today);
}

/** The year the stop-month grid opens on: [year] once picked, else the stop month's year within [range]. */
export function stopShownYear(p: Pick<RetirementPersonLike, "stopWorkMonth">, year: number | null, range: MonthRange): number {
  if (year !== null) return year;
  return Math.min(Math.max(monthYear(p.stopWorkMonth), monthYear(range.start)), monthYear(range.end));
}

/** "Work longer" is offered below the oldest withdrawal age. */
export function canWorkLonger(p: Pick<RetirementPersonLike, "withdrawalAge">): boolean {
  return p.withdrawalAge < RETIREMENT.WITHDRAWAL_AGE_MAX;
}

export interface MonthRange {
  start: string;
  end: string;
}

export const inRange = (m: string, r: MonthRange) => compareMonths(m, r.start) >= 0 && compareMonths(m, r.end) <= 0;

/** Birth months the Add person wizard offers: 18 to 100 years old today, never before 1900. */
export function wizardBirthRange(today: string): MonthRange {
  return { start: laterMonth(withYear(today, monthYear(today) - RETIREMENT.MAX_AGE_YEARS), RETIREMENT.MIN_BIRTH_MONTH), end: withYear(today, monthYear(today) - RETIREMENT.MIN_AGE_YEARS) };
}

/** Birth months the editor offers: the wizard's, and not after the stop month. */
export function birthRange(p: Pick<RetirementPersonLike, "stopWorkMonth">, today: string): MonthRange {
  const all = wizardBirthRange(today);
  return { start: all.start, end: earlierMonth(all.end, p.stopWorkMonth) };
}

/** Stop months the editor offers: from this month to when withdrawals start (this month at least). */
export function stopRange(p: Pick<RetirementPersonLike, "birthMonth" | "withdrawalAge">, today: string): MonthRange {
  return { start: today, end: laterMonth(turns(p.birthMonth, p.withdrawalAge), today) };
}

/** The year the wizard's birth grid opens on before a month is picked. */
export function birthStartYear(today: string): number {
  return monthYear(today) - RETIREMENT.BIRTH_START_AGE;
}

/** The wizard's stop month before one is picked: when withdrawals start, or this month when that's past. */
export function defaultStopMonth(birth: string, withdrawalAge: number, today: string): string {
  return laterMonth(turns(birth, withdrawalAge), today);
}

/** Stop months the wizard offers: from this month to the latest the server accepts. */
export function wizardStopRange(birth: string, today: string): MonthRange {
  return { start: today, end: laterMonth(turns(birth, RETIREMENT.WITHDRAWAL_AGE_MAX), today) };
}

/** The wizard's withdrawal-age stepper: from today's age (at least 1) to 120. */
export function wizardAgeRange(birth: string, today: string): { first: number; last: number } {
  return { first: Math.max(ageAt(birth, today), RETIREMENT.WITHDRAWAL_AGE_MIN), last: RETIREMENT.WITHDRAWAL_AGE_MAX };
}

/** Withdrawal age + [delta], within 1–120 (the person-settings stepper). */
export function steppedAge(age: number, delta: number, range = { first: RETIREMENT.WITHDRAWAL_AGE_MIN, last: RETIREMENT.WITHDRAWAL_AGE_MAX }): number {
  return Math.min(Math.max(age + delta, range.first), range.last);
}

/** Years + [delta] (or a chip), within 1–80. */
export function clampYears(years: number): number {
  return Math.min(Math.max(years, 1), RETIREMENT.RETIREMENT_YEARS_MAX);
}

/** One more year of work: the withdrawal age a year later, and the year its month is in (the stop grid jumps there). */
export function workLonger(p: Pick<RetirementPersonLike, "birthMonth" | "withdrawalAge">): { withdrawalAge: number; year: number } | null {
  if (!canWorkLonger(p)) return null;
  const age = p.withdrawalAge + 1;
  return { withdrawalAge: age, year: monthYear(turns(p.birthMonth, age)) };
}

// ---------- Typed input (RetirementInput) ----------

/** "Enter a name." / "Names can be up to 40 characters."; null when fine. */
export function nameProblem(name: string): string | null {
  if (name.trim() === "") return "Enter a name.";
  if (name.trim().length > RETIREMENT.NAME_MAX) return `Names can be up to ${RETIREMENT.NAME_MAX} characters.`;
  return null;
}

/** "Enter a percent from 0 to 100%." */
export function percentProblem(maxBp: number): string {
  return `Enter a percent from 0 to ${percent(maxBp)}.`;
}

/** A typed amount (salary, balance) → cents, within 0..$1B; null when it isn't one (or is blank). */
export function parseAmount(text: string): number | null {
  if (text.trim() === "") return null;
  const c = parseMoney(text);
  return c !== null && c >= 0 && c <= RETIREMENT.MAX_CENTS ? c : null;
}

/** A typed percent in basis points ("2.5" → 250) within 0..[maxBp]; blank is 0 when [blankIsZero]. */
export function parsePercent(text: string, maxBp: number, blankIsZero = true): number | null {
  if (text.trim() === "") return blankIsZero ? 0 : null;
  const v = parseMoney(text.replaceAll("%", ""));
  return v !== null && v >= 0 && v <= maxBp ? v : null;
}

/** A typed monthly contribution ("$412.50") within 0..$10M; blank is $0 (`RetirementInput.parseMonthly`). */
export function parseMonthly(text: string): number | null {
  if (text.trim() === "") return 0;
  const c = parseMoney(text);
  return c !== null && c >= 0 && c <= RETIREMENT.MAX_MONTHLY_CENTS ? c : null;
}

/** "102,948" / "416,672.81": an amount to edit (the field shows the "$"). */
export function amountText(cents: number): string {
  return formatMoneyShort(cents).replace(/^\$/, "");
}

/** "4", "2.5": basis points to edit as a percent (the field shows the "%"). */
export function percentText(bp: number): string {
  return percent(bp).replace(/%$/, "");
}

// ---------- The pay form (RetirementPayForm) ----------

/**
 * "Puts in" is a percent of pay ([contributionText]) or a monthly amount ([contributionAmountText]), per
 * [contributionKind]; the other keeps what it had. [contributionError] is the shown one's.
 */
export interface RetirementPayForm {
  salaryText: string;
  contributionText: string;
  contributionKind: ContributionKind;
  contributionAmountText: string;
  /** "Employer adds" likewise; with "amount", "Match stops at" is hidden and neither checked nor saved. */
  matchKind: ContributionKind;
  matchAmountText: string;
  matchText: string;
  matchUpToText: string;
  pensionText: string;
  salaryError: string | null;
  contributionError: string | null;
  matchError: string | null;
  matchUpToError: string | null;
  pensionError: string | null;
}

/** Valid pay answers; only the [contributionKind] value counts (the other is what its field had, 0 when not valid). */
export interface RetirementPayValues {
  salaryCents: number;
  contributionKind: ContributionKind;
  contributionBp: number;
  contributionMonthlyCents: number;
  matchKind: ContributionKind;
  matchMonthlyCents: number;
  matchBp: number;
  matchUpToBp: number;
  pensionBp: number;
}

export function payForm(texts: Partial<RetirementPayForm> = {}): RetirementPayForm {
  return {
    salaryText: "",
    contributionText: "",
    contributionKind: "percent",
    contributionAmountText: "",
    matchKind: "percent",
    matchAmountText: "",
    matchText: "",
    matchUpToText: "",
    pensionText: "",
    salaryError: null,
    contributionError: null,
    matchError: null,
    matchUpToError: null,
    pensionError: null,
    ...texts,
  };
}

/** The form for a saved person (`RetirementPayForm.from`). */
export function payFormFrom(
  d: Omit<RetirementPayValues, "contributionKind" | "matchKind"> & { contributionKind: ContributionKind | string; matchKind: ContributionKind | string },
): RetirementPayForm {
  return payForm({
    salaryText: amountText(d.salaryCents),
    contributionText: percentText(d.contributionBp),
    contributionKind: d.contributionKind === "amount" ? "amount" : "percent",
    contributionAmountText: amountText(d.contributionMonthlyCents),
    matchKind: d.matchKind === "amount" ? "amount" : "percent",
    matchAmountText: amountText(d.matchMonthlyCents),
    matchText: percentText(d.matchBp),
    matchUpToText: percentText(d.matchUpToBp),
    pensionText: percentText(d.pensionBp),
  });
}

/** The typed values, or null while one of them isn't valid. */
export function payValues(f: RetirementPayForm): RetirementPayValues | null {
  const salaryCents = parseAmount(f.salaryText);
  const percentBp = parsePercent(f.contributionText, RETIREMENT.PERCENT_MAX_BP);
  const monthly = parseMonthly(f.contributionAmountText);
  const amount = f.contributionKind === "amount";
  const contributionBp = amount ? (percentBp ?? 0) : percentBp;
  const contributionMonthlyCents = amount ? monthly : (monthly ?? 0);
  const matchAmount = f.matchKind === "amount";
  const matchBp = parsePercent(f.matchText, RETIREMENT.MATCH_MAX_BP) ?? (matchAmount ? 0 : null);
  const matchUpToBp = parsePercent(f.matchUpToText, RETIREMENT.PERCENT_MAX_BP) ?? (matchAmount ? 0 : null);
  const matchMonthly = parseMonthly(f.matchAmountText);
  const matchMonthlyCents = matchAmount ? matchMonthly : (matchMonthly ?? 0);
  const pensionBp = parsePercent(f.pensionText, RETIREMENT.PERCENT_MAX_BP);
  if (salaryCents === null || contributionBp === null || contributionMonthlyCents === null || matchBp === null || matchUpToBp === null || matchMonthlyCents === null || pensionBp === null) return null;
  return { salaryCents, contributionKind: f.contributionKind, contributionBp, contributionMonthlyCents, matchKind: f.matchKind, matchMonthlyCents, matchBp, matchUpToBp, pensionBp };
}

/** The pay values applied to a saved person's answers (`RetirementPay.applyTo`): the hidden "Puts in" value stays theirs. */
export function payChanges(
  v: RetirementPayValues,
  saved: Pick<RetirementPayValues, "contributionBp" | "contributionMonthlyCents" | "matchBp" | "matchUpToBp" | "matchMonthlyCents">,
): RetirementPayValues {
  const matchPercent = v.matchKind === "percent";
  return {
    ...v,
    contributionBp: v.contributionKind === "percent" ? v.contributionBp : saved.contributionBp,
    contributionMonthlyCents: v.contributionKind === "amount" ? v.contributionMonthlyCents : saved.contributionMonthlyCents,
    matchBp: matchPercent ? v.matchBp : saved.matchBp,
    matchUpToBp: matchPercent ? v.matchUpToBp : saved.matchUpToBp,
    matchMonthlyCents: matchPercent ? saved.matchMonthlyCents : v.matchMonthlyCents,
  };
}

/**
 * Port of `RetirementDisplay.payMatchApplies` (golden `matchApplies`): the employer match fields take input except
 * while "Puts in" is 0% or $0 (blank counts as 0); while the contribution isn't valid yet they stay on.
 */
export function payMatchApplies(f: Pick<RetirementPayForm, "contributionKind" | "contributionText" | "contributionAmountText" | "matchKind">): boolean {
  // An employer's monthly amount counts whatever goes in.
  if (f.matchKind === "amount") return true;
  return f.contributionKind === "amount"
    ? parseMonthly(f.contributionAmountText) !== 0
    : parsePercent(f.contributionText, RETIREMENT.PERCENT_MAX_BP) !== 0;
}

/** The form with an error on every wrong field, and the values when there are none. */
export function validatePay(f: RetirementPayForm): { form: RetirementPayForm; values: RetirementPayValues | null } {
  const pct = (text: string, max: number) => (parsePercent(text, max) === null ? percentProblem(max) : null);
  const form: RetirementPayForm = {
    ...f,
    salaryError: parseAmount(f.salaryText) === null ? RETIREMENT.AMOUNT_PROBLEM : null,
    contributionError:
      f.contributionKind === "amount"
        ? parseMonthly(f.contributionAmountText) === null ? RETIREMENT.MONTHLY_PROBLEM : null
        : pct(f.contributionText, RETIREMENT.PERCENT_MAX_BP),
    matchError:
      f.matchKind === "amount"
        ? parseMonthly(f.matchAmountText) === null ? RETIREMENT.MONTHLY_PROBLEM : null
        : pct(f.matchText, RETIREMENT.MATCH_MAX_BP),
    matchUpToError: f.matchKind === "amount" ? null : pct(f.matchUpToText, RETIREMENT.PERCENT_MAX_BP),
    pensionError: pct(f.pensionText, RETIREMENT.PERCENT_MAX_BP),
  };
  return { form, values: payValues(form) };
}

/** Why [d] can't be saved (`RetirementMath.problem`); null when it can. */
export function draftProblem(d: RetirementDraftLike, today: string): string | null {
  const name = nameProblem(d.name);
  if (name) return name;
  if (compareMonths(d.birthMonth, RETIREMENT.MIN_BIRTH_MONTH) < 0 || compareMonths(d.birthMonth, today) > 0) return "Check the birth date.";
  const money = (c: number) => c >= 0 && c <= RETIREMENT.MAX_CENTS;
  if (!money(d.salaryCents)) return "Check the salary.";
  if (!money(d.balanceCents)) return "Check the balance.";
  const pct = (bp: number, max: number) => bp >= 0 && bp <= max;
  if (!pct(d.contributionBp, RETIREMENT.PERCENT_MAX_BP) || !pct(d.matchUpToBp, RETIREMENT.PERCENT_MAX_BP) || !pct(d.pensionBp, RETIREMENT.PERCENT_MAX_BP) || !pct(d.matchBp, RETIREMENT.MATCH_MAX_BP)) {
    return "Check the contribution percentages.";
  }
  if (d.contributionMonthlyCents < 0 || d.contributionMonthlyCents > RETIREMENT.MAX_MONTHLY_CENTS) return "Check the monthly contribution.";
  if (d.matchMonthlyCents < 0 || d.matchMonthlyCents > RETIREMENT.MAX_MONTHLY_CENTS) return "Check the employer's monthly amount.";
  if (compareMonths(d.stopWorkMonth, d.birthMonth) < 0 || compareMonths(d.stopWorkMonth, turns(d.birthMonth, RETIREMENT.WITHDRAWAL_AGE_MAX)) > 0) return "Check the stop date.";
  if (d.withdrawalAge < RETIREMENT.WITHDRAWAL_AGE_MIN || d.withdrawalAge > RETIREMENT.WITHDRAWAL_AGE_MAX) return `Withdrawals can start at ages ${RETIREMENT.WITHDRAWAL_AGE_MIN} to ${RETIREMENT.WITHDRAWAL_AGE_MAX}.`;
  if (d.retirementYears < 1 || d.retirementYears > RETIREMENT.RETIREMENT_YEARS_MAX) return `The money can last 1 to ${RETIREMENT.RETIREMENT_YEARS_MAX} years.`;
  return null;
}

// ---------- The Add person wizard's review ----------

export interface RetirementReview {
  nameAndBirth: string;
  pay: string;
  balance: string;
  stop: string;
  years: string;
  projection: string;
  projectionEmphasis: string[];
}

/** The review rows that are only the answers (no projection needed): shown while the figures load. */
export function reviewAnswers(d: RetirementDraftLike, today: string): Pick<RetirementReview, "nameAndBirth" | "pay" | "balance" | "stop" | "years"> {
  return {
    nameAndBirth: `${d.name.trim()}, ${monthShort(d.birthMonth)} (${ageAt(d.birthMonth, today)})`,
    pay: payText(d, "shown"),
    balance: formatMoney(d.balanceCents),
    stop: monthShort(d.stopWorkMonth),
    years: d.retirementYears === 1 ? "1 year" : `${d.retirementYears} years`,
  };
}

/** `RetirementDisplay.review` from the draft's own projection and its "spend it down" after tax (a preview's). */
export function retirementReview(
  d: RetirementDraftLike,
  settings: RetirementSettingsLike,
  r: Pick<RetirementPersonProjectionLike, "withdrawalMonth" | "withdrawalStartAge" | "atWithdrawalCents">,
  monthlyAfterTaxCents: number,
  today: string,
): RetirementReview {
  const atWithdrawal = retirementDollars(r.atWithdrawalCents);
  const perMonth = `${retirementDollars(monthlyAfterTaxCents)}/mo`;
  return {
    ...reviewAnswers(d, today),
    stop: `${monthShort(d.stopWorkMonth)} · withdrawals ${monthShort(r.withdrawalMonth)} at ${r.withdrawalStartAge}`,
    projection: `At ${percent(settings.roiBeforeBp)} / ${percent(settings.roiAfterBp)}: ${atWithdrawal} in ${monthShort(r.withdrawalMonth)}, ${perMonth} after tax if spent down.`,
    projectionEmphasis: [atWithdrawal, perMonth],
  };
}
