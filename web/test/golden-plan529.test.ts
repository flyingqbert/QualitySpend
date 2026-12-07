/**
 * Golden parity for the 529 projection: src/display/plan529.ts equals `:shared` `Plan529Math`, `Plan529Input` and
 * `Plan529Display` to the cent and word for word (test/golden/plan529.json, from Plan529Golden.kt; vectors G1–G16 of
 * design/529-projection/projection.md §7.1 plus edges, each Shown and Hidden).
 */
import { describe, expect, it } from "vitest";
import {
  PLAN529,
  contributionText,
  drawStartRange,
  exampleDrawStart,
  examplePlan,
  parseContribution,
  plan529Compact,
  plan529Inputs,
  plan529MemberNote,
  plan529MemberValues,
  plan529NotSavedMember,
  plan529Phase,
  plan529Problem,
  plan529Section,
  plan529View,
  projectPlan529,
  type Plan529TableRow,
  type Plan529View,
} from "@/display";
import golden from "./golden/plan529.json";

// ---------- The golden's compact encoding of long lists (Plan529Golden.kt): a sample plus a digest of every element ----------

const P = 1_000_000_007;
const mod = (a: number) => ((a % P) + P) % P;
const digest = (values: number[]) => values.reduce((h, v) => mod(h * 31 + mod(v)), 0);

function sampleIndexes(n: number): number[] {
  if (n === 0) return [];
  const step = Math.trunc((n + 5) / 6);
  const out: number[] = [];
  for (let i = 0; i < n; i += step) out.push(i);
  if (out[out.length - 1] !== n - 1) out.push(n - 1);
  return out;
}

const numberSeries = (values: number[]) => ({ count: values.length, sample: sampleIndexes(values.length).map((i) => [i, values[i]]), digest: digest(values) });

const stringSeries = (values: string[]) => ({
  count: values.length,
  sample: sampleIndexes(values.length).map((i) => [i, values[i]]),
  digest: digest(values.flatMap((s) => [...Array.from({ length: s.length }, (_, i) => s.charCodeAt(i)), 10])),
});

const rowLine = (r: Plan529TableRow) => [r.year, r.added, r.drawn, r.endBalance, r.addedCompact, r.drawnCompact, r.endBalanceCompact, r.spoken].join("|");

function encodeShown(v: Plan529View) {
  return {
    ...v,
    chart: v.chart && {
      ...v.chart,
      x: numberSeries(v.chart.x),
      valuesCents: numberSeries(v.chart.valuesCents),
      scrubReadouts: stringSeries(v.chart.scrubReadouts),
      scrubSpoken: stringSeries(v.chart.scrubSpoken),
    },
    table: v.table && { header: v.table.header, rows: stringSeries(v.table.rows.map(rowLine)) },
  };
}

function encodeHidden(v: Plan529View) {
  return {
    kind: v.kind,
    message: v.message,
    readout: v.readout,
    readoutSpoken: v.readoutSpoken,
    summary: v.summary,
    ...(v.chart && {
      description: v.chart.description,
      axisLabels: v.chart.axis.ticks.map((t) => t.label),
      scrubReadouts: stringSeries(v.chart.scrubReadouts),
      scrubSpoken: stringSeries(v.chart.scrubSpoken),
    }),
    ...(v.table && { tableRows: stringSeries(v.table.rows.map(rowLine)) }),
  };
}

describe("limits", () => {
  it("PLAN529 equals the Kotlin constants", () => {
    expect(PLAN529).toEqual(golden.limits);
  });
});

describe.each(golden.vectors)("vector $id", (v) => {
  const plan = v.plan;
  const projected = plan ?? examplePlan(v.today);

  it("phase and projection, to the cent", () => {
    expect(plan529Phase(projected, v.today)).toBe(v.phase);
    const r = projectPlan529(projected, v.balanceCents, v.today);
    if (v.projection === null) {
      expect(r).toBeNull();
      return;
    }
    const { points, ...rest } = r!;
    const { pointCount, ...expected } = v.projection;
    expect(rest).toEqual(expected);
    expect(points.length).toBe(pointCount);
  });

  const shown = plan529View(plan, v.balanceCents, v.today, "shown");
  const hidden = plan529View(plan, v.balanceCents, v.today, "hidden");

  it("the card, shown", () => {
    expect(encodeShown(shown)).toEqual(v.shown);
  });

  it("the card, hidden: masked fields match, everything else is the shown card's", () => {
    expect(encodeHidden(hidden)).toEqual(v.hidden);
    expect(hidden.example).toBe(shown.example);
    if (shown.chart && hidden.chart) {
      const shape = (c: NonNullable<Plan529View["chart"]>) => ({
        x: c.x, valuesCents: c.valuesCents, xTicks: c.xTicks, xTicksLarge: c.xTicksLarge, markers: c.markers, keys: c.keys,
        axisMax: c.axis.maxCents, axisTicks: c.axis.ticks.map((t) => t.valueCents),
      });
      expect(shape(hidden.chart)).toEqual(shape(shown.chart));
    }
    expect(hidden.table?.rows.map((r) => r.year)).toEqual(shown.table?.rows.map((r) => r.year));
  });

  it("chart points are the projection's", () => {
    const r = projectPlan529(projected, v.balanceCents, v.today);
    if (r && shown.chart) {
      expect(r.points.map((p) => p.month)).toEqual(shown.chart.x);
      expect(r.points.map((p) => p.cents)).toEqual(shown.chart.valuesCents);
    }
  });

  it("inputs and member rows", () => {
    expect(plan529Inputs(projected)).toEqual(v.inputs);
    expect(plan529MemberValues(projected, "shown")).toEqual(v.memberShown);
    expect(plan529MemberValues(projected, "hidden")).toEqual(v.memberHidden);
  });
});

describe("validation", () => {
  it.each(golden.problems)("$growthBp / $monthlyContributionCents / $drawStartMonth / $drawYears (slack $slackMonths)", (c) => {
    const { today, slackMonths, problem, ...p } = c;
    expect(plan529Problem(p, today, slackMonths)).toEqual(problem);
  });

  it.each(golden.ranges)("ranges from $today", (c) => {
    expect(drawStartRange(c.today)).toEqual({ start: c.start, end: c.end });
    expect(drawStartRange(c.today, PLAN529.SERVER_SLACK_MONTHS)).toEqual({ start: c.serverStart, end: c.serverEnd });
    expect(exampleDrawStart(c.today)).toBe(c.example);
  });
});

describe("words", () => {
  it.each(golden.contributions)("parses \"$text\"", (c) => {
    expect(parseContribution(c.text)).toEqual({ cents: c.cents, error: c.error });
  });
  it.each(golden.contributionTexts)("field text for $cents", (c) => {
    expect(contributionText(c.cents)).toBe(c.text);
  });
  it.each(golden.compact)("compact $cents", (c) => {
    expect(plan529Compact(c.cents)).toBe(c.text);
  });
  it("sections: which parts show, limits and the draw start editor", () => {
    expect(golden.sections.length).toBeGreaterThan(10);
    for (const c of golden.sections) {
      expect(plan529Section(c.isPlan529, c.plan, c.editable, c.ownerName, c.today, c.edits), c.id).toEqual(c.section);
    }
  });

  it("member notes", () => {
    expect(plan529NotSavedMember("Matt")).toBe(golden.notes.notSavedMatt);
    expect(plan529NotSavedMember(null)).toBe(golden.notes.notSavedUnknown);
    expect(plan529MemberNote("Matt")).toBe(golden.notes.memberNoteMatt);
    expect(plan529MemberNote(null)).toBe(golden.notes.memberNoteUnknown);
  });
});
