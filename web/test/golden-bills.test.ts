/**
 * Golden parity for Budgets › Bills (PLAN §8, §10 P3): the TypeScript ports word November 2026 and the extra shapes
 * exactly as `:shared` does (test/golden/bills.json, `pnpm golden`), from the server's figures as sent.
 */
import { describe, expect, it } from "vitest";
import { billAccessibilityText, billAmountText, billPayeeChanges, billPointCaption, billStats, billSubtitle, billTotals } from "@/display";
import golden from "./golden/bills.json";
import fixture from "./fixtures/bills-2026-11.json";
import type { components } from "@/api/schema";

type BillMonth = components["schemas"]["BillMonthDto"];
type BillHistory = components["schemas"]["BillHistoryDto"];

describe.each(golden.months)("$name", (m) => {
  const month = m.bills as BillMonth;
  it("totals, balance before and Left are the server's, worded", () => {
    const t = billTotals(month);
    expect([t.billsTotalText, t.withholdingTotalText, t.balanceBeforeText, t.leftText]).toEqual([m.billsTotalText, m.withholdingTotalText, m.balanceBeforeText, m.leftText]);
    expect(t.leftNegative).toBe(m.leftText?.startsWith("−") ?? false);
  });
  it("bills, then withholding, in the server's order", () => {
    expect(month.cards.filter((c) => c.kind === "bill").map((c) => c.typeId)).toEqual(m.billIds);
    expect(month.cards.filter((c) => c.kind === "withholding").map((c) => c.typeId)).toEqual(m.withholdingIds);
  });
  it.each(m.cards)("card $typeId", (g) => {
    const c = month.cards.find((x) => x.typeId === g.typeId)!;
    expect({ amountText: billAmountText(c), subtitle: billSubtitle(c), accessibilityText: billAccessibilityText(c) }).toEqual({
      amountText: g.amountText,
      subtitle: g.subtitle,
      accessibilityText: g.accessibilityText,
    });
  });
});

describe("November 2026", () => {
  it("the fixture is what the server sends (with its totals)", () => expect(fixture).toEqual(golden.months[0]!.bills));
});

describe.each(golden.charts)("chart $typeId", (g) => {
  const chart = g.chart as BillHistory;
  it("average, high and low are the server's", () => expect(billStats(chart)).toEqual({ average: g.average, high: g.high, low: g.low }));
  it("each bar's caption", () => expect(chart.points.map(billPointCaption)).toEqual(g.captions));
  it("payee changes", () => expect([...billPayeeChanges(chart.points)].map(([index, text]) => ({ index, text }))).toEqual(g.payeeChanges));
});
