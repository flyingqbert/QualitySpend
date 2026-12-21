import type { FakeBillCard, FakeBillsStart } from "./billsServer";
import month from "../fixtures/bills-2026-11.json" with { type: "json" };
import labels from "../fixtures/labels.json" with { type: "json" };
import golden from "../golden/bills.json" with { type: "json" };

/** What `FakeBillsServer` starts with in the screen tests (vitest and Playwright). Its date is theirs: Nov 28, 2026. */

const NOV = "2026-11";
const ALL = ["electricity", "water", "gas", "internet", "tv", "phone", "trash", "insurance"];
const DATE = "2026-11-28";

/**
 * November's fixture as the server would hold it, with each card's golden 12 months: imported cards that are permanent
 * from November on, Electric's amount posted, and every suggestion hidden (`V31__bills_setup.sql`).
 */
export const NOVEMBER_BILLS: FakeBillsStart = {
  date: DATE,
  labels: [...labels, ...month.cards.flatMap((c) => (c.labelId !== null && c.labelName !== null ? [{ id: c.labelId, name: c.labelName }] : []))],
  cards: month.cards.map((c, position) => ({ id: c.typeId, name: c.name, kind: c.kind as FakeBillCard["kind"], position, labelId: c.labelId, labelFrom: null, startMonth: NOV, endMonth: null })),
  entries: month.cards.flatMap((c) =>
    golden.charts
      .find((x) => x.typeId === c.typeId)!
      .chart.points.flatMap((p) => {
        // November as the month has it (its payees; the chart's fixture leaves some out). A posted one isn't an entry.
        const now = p.month === NOV;
        if (p.amountCents === null || (now && c.source === "label")) return [];
        return [{ typeId: c.typeId, month: p.month, amountCents: p.amountCents, payee: now ? c.payee : p.payee, typed: false, paid: true }];
      }),
  ),
  labeledSums: month.cards.flatMap((c) => (c.source === "label" ? [{ labelId: c.labelId!, month: NOV, amountCents: c.amountCents, payee: c.payee }] : [])),
  balances: [{ month: NOV, balanceBeforeCents: month.balanceBeforeCents }],
  hidden: ALL,
};

/** Someone's first visit: no cards, all eight suggestions, a few labels. */
export const FIRST_VISIT: FakeBillsStart = {
  date: DATE,
  labels: [{ id: "label-car", name: "Car" }, { id: "label-kids", name: "Kids" }, { id: "label-utilities", name: "Utilities" }],
};

const card = (id: string, name: string, position: number, o: Partial<FakeBillCard> = {}): FakeBillCard => ({ id, name, kind: "bill", position, labelId: null, labelFrom: null, startMonth: "2026-10", endMonth: null, ...o });
const entries = (typeId: string, payee: string | null, typed: boolean, amounts: Record<string, number>) =>
  Object.entries(amounts).map(([m, amountCents]) => ({ typeId, month: m, amountCents, payee, typed, paid: !typed }));

/**
 * Some added ([F20], [E10]): Phone has posted, Electricity has a label, Gas has none; two withholding items; five
 * suggestions left. Cable was removed from November on, and its label is free: a TV card that takes it shows Cable's months.
 */
export const SOME_BILLS: FakeBillsStart = {
  date: DATE,
  labels: [
    ...FIRST_VISIT.labels!,
    { id: "label-phone", name: "Bill: Phone" },
    { id: "label-electricity", name: "Bill: Electricity" },
    { id: "label-cable", name: "Bill: Cable" },
  ],
  cards: [
    card("phone", "Phone", 0, { labelId: "label-phone" }),
    card("electricity", "Electricity", 1, { labelId: "label-electricity" }),
    card("gas", "Gas", 2),
    card("cable", "Cable", 3, { labelId: "label-cable", startMonth: "2025-12", endMonth: NOV }),
    card("min", "Account Min Balance", 4, { kind: "withholding" }),
    card("mortgage", "Mortgage holdout", 5, { kind: "withholding" }),
  ],
  entries: [
    ...entries("cable", "Metro Media", false, { "2025-12": 7300, "2026-01": 8900, "2026-02": 8900, "2026-03": 8900, "2026-04": 8900, "2026-05": 8900, "2026-06": 8900, "2026-07": 8900, "2026-08": 8900, "2026-09": 8900, "2026-10": 8900 }),
    ...entries("min", null, true, { [NOV]: 20000 }),
    ...entries("mortgage", null, true, { [NOV]: 85000 }),
  ],
  labeledSums: [{ labelId: "label-phone", month: NOV, amountCents: 15500, payee: "AT&T" }],
  balances: [{ month: NOV, balanceBeforeCents: 460000 }],
};

/** [SOME_BILLS] with TV on Cable's label since November (its chart goes on from Cable's), and Satellite before Cable: a chain. */
export const CHAINED_BILLS: FakeBillsStart = {
  ...SOME_BILLS,
  cards: [
    ...SOME_BILLS.cards!.map((c) => (c.id === "cable" ? { ...c, labelFrom: "2026-05" } : c)),
    card("satellite", "Satellite", 6, { labelId: "label-cable", startMonth: "2025-12", endMonth: "2026-05" }),
    card("tv", "TV", 7, { labelId: "label-cable", labelFrom: NOV, startMonth: NOV }),
  ],
  entries: [
    ...SOME_BILLS.entries!.filter((e) => e.typeId !== "cable" || e.month >= "2026-05"),
    ...entries("satellite", "Dish", false, { "2025-12": 6100, "2026-01": 6100, "2026-02": 6400, "2026-03": 6400, "2026-04": 6400 }),
  ],
  labeledSums: [...SOME_BILLS.labeledSums!, { labelId: "label-cable", month: NOV, amountCents: 8500, payee: "StreamBox" }],
};

/** Nothing added and every suggestion hidden. */
export const ALL_HIDDEN: FakeBillsStart = { ...FIRST_VISIT, hidden: ALL };

/** Nine bills and what's still suggested. */
export const NINE_BILLS: FakeBillsStart = {
  ...FIRST_VISIT,
  cards: ["Phone", "Electricity", "Gas", "Internet", "HOA", "Lawn care", "Gym", "Storage", "Piano lessons"].map((name, i) => card(`c${i}`, name, i)),
  entries: entries("c0", null, true, { [NOV]: 15500 }),
};
