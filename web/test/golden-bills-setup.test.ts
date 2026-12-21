/**
 * Golden parity for Bills setup (PLAN §10 P3, design/bills-setup): the TypeScript ports say, show and allow exactly what
 * `:shared` does for the same wire data (test/golden/bills-setup.json, `pnpm golden`).
 */
import { describe, expect, it } from "vitest";
import type { components } from "@/api/schema";
import {
  BILL_LABEL_MAX,
  BILL_NAME_MAX,
  BILL_PENDING_PREFIX,
  BILLS_EDIT_TEXT,
  BILLS_GUIDE,
  BILLS_GUIDE_EXAMPLE,
  BILLS_GUIDE_TITLE,
  BILLS_HINTS,
  billAccessibilityText,
  billAddedText,
  billAmountFieldLabel,
  billAmountText,
  billCardActions,
  billCardDividers,
  billContinuesLine,
  billEarlierCardsLine,
  billHasAmounts,
  billIcon,
  billLabelChoices,
  billLabelSaved,
  billMonthWithCards,
  billNameInput,
  billNameKey,
  billPointCaption,
  billRemovedText,
  billRemoveHelp,
  billRemoveTitle,
  billRenameTitle,
  billsEditing,
  billsEditingOn,
  billsEmptyPastMonth,
  billSpokenCaption,
  billsSections,
  billSubtitle,
  billSuggestedLabelName,
  billSuggestionSpoken,
  billSuggestionsHiddenText,
  billsWalkthroughDue,
  billUntilText,
  type BillCardLike,
  type BillKind,
  type BillsEditingEvent,
} from "@/display";
import billsGolden from "./golden/bills.json";
import rules from "./golden/bills-rules.json";
import golden from "./golden/bills-setup.json";

type BillCard = components["schemas"]["BillCardDto"];
type BillMonth = components["schemas"]["BillMonthDto"];
type BillHistory = components["schemas"]["BillHistoryDto"];

const DEC = "2026-12";

it("every part of the file is checked here", () => {
  expect(Object.keys(golden).sort()).toEqual(
    ["cards", "limits", "labelNames", "nameInputs", "labelChoices", "charts", "december", "added", "guide", "sections", "editing", "editText", "hints"].sort(),
  );
});

describe("cards", () => {
  it.each(golden.cards)("$accessibilityText", (g) => {
    const c = g.card as BillCard;
    expect({
      card: c,
      subtitle: billSubtitle(c),
      accessibilityText: billAccessibilityText(c),
      until: billUntilText(c),
      open: billCardActions(c, false),
      locked: billCardActions(c, true),
      removeHelp: billRemoveHelp(c.kind, DEC),
      labelSaved: g.labelSaved.map(({ justAdded, created }) => ({ justAdded, created, text: billLabelSaved(c, { justAdded, created }) })),
    }).toEqual(g);
  });

  it("a pending card's amount waits for the server; its name, label and removal don't", () => {
    expect(billCardActions({ typeId: "pending-1", source: null, endMonth: null }, false)).toEqual({ amount: false, nameAndLabel: true, remove: true });
  });
});

describe("names", () => {
  it("the limits and the pending id's prefix", () => expect({ nameMax: BILL_NAME_MAX, labelMax: BILL_LABEL_MAX, pendingPrefix: BILL_PENDING_PREFIX }).toEqual(golden.limits));
  it.each(golden.labelNames)("the label for $cardName", (g) => expect(billSuggestedLabelName(g.cardName)).toBe(g.label));
  it.each(golden.nameInputs)("typed $text", (g) => expect(billNameInput(g.text)).toBe(g.name));
  it.each(rules.nameKeys)("the key of $name is the database's", (g) => expect(billNameKey(g.name)).toBe(g.key));
});

describe("label choices", () => {
  it.each(golden.labelChoices.cases)("$typeId called $cardName", (g) => {
    const choices = billLabelChoices(golden.labelChoices.bills as BillMonth, g.typeId, g.cardName, golden.labelChoices.labels);
    expect({ typeId: g.typeId, cardName: g.cardName, ...choices }).toEqual(g);
  });
});

describe("charts", () => {
  it.each(golden.charts)("$name", (g) => {
    const chart = g.chart as BillHistory;
    const { points } = chart;
    expect({
      name: g.name,
      cardName: g.cardName,
      chart,
      hasAmounts: billHasAmounts(points),
      captions: points.map(billPointCaption),
      spoken: points.map((_, i) => billSpokenCaption(points, i, g.cardName)),
      dividersAfter: billCardDividers(points),
      earlierCardsLine: billEarlierCardsLine(points),
      continuesLine: billContinuesLine(chart, g.cardName),
    }).toEqual(g);
  });
});

describe("words", () => {
  it("December's sentences", () => {
    const tv = [{ name: "TV" }];
    expect({
      emptyPastMonth: billsEmptyPastMonth(DEC),
      amountField: billAmountFieldLabel(DEC),
      removeTitle: billRemoveTitle(DEC),
      removed: billRemovedText({ cardName: "Electricity", month: DEC }),
      renameTitle: billRenameTitle("Electricity"),
      suggestionSpoken: billSuggestionSpoken("Electricity"),
      suggestionHidden: billSuggestionsHiddenText({ suggestions: tv, all: false }),
      allHidden: billSuggestionsHiddenText({ suggestions: tv, all: true }),
    }).toEqual(golden.december);
  });

  it("the setup sheet's subtitle, also for a result this version doesn't know", () => {
    expect(Object.fromEntries(Object.keys(golden.added).map((result) => [result, billAddedText(result)]))).toEqual(golden.added);
  });

  it("the walkthrough and its pictures", () => {
    const e = BILLS_GUIDE_EXAMPLE;
    const card = (c: BillCardLike) => ({ name: c.name, amount: billAmountText(c), subtitle: billSubtitle(c), paid: c.paid });
    expect({
      title: BILLS_GUIDE_TITLE,
      pages: BILLS_GUIDE,
      example: {
        suggestionKey: e.suggestion.key,
        suggestionName: e.suggestion.name,
        added: card(e.added),
        payee: e.payee,
        category: e.category,
        label: e.label,
        amount: e.amount,
        filledIn: card(e.filledIn),
        typedCaption: e.typedCaption,
        typed: card(e.typed),
        postedCaption: e.postedCaption,
        posted: card(e.posted),
        balanceBefore: e.balanceBefore,
        bills: e.bills,
        withholding: e.withholding,
        left: e.left,
      },
    }).toEqual(golden.guide);
  });

  it("the hints", () => expect(BILLS_HINTS).toEqual(golden.hints));

  it("edit mode's words", () => {
    const kind = (k: BillKind) => ({
      edit: BILLS_EDIT_TEXT.spoken(k, "edit"),
      done: BILLS_EDIT_TEXT.spoken(k, "done"),
      editing: BILLS_EDIT_TEXT.announced(k, true),
      finished: BILLS_EDIT_TEXT.announced(k, false),
    });
    expect({
      tapACard: BILLS_EDIT_TEXT.tapACard,
      edit: BILLS_EDIT_TEXT.button("edit"),
      done: BILLS_EDIT_TEXT.button("done"),
      bill: kind("bill"),
      withholding: kind("withholding"),
    }).toEqual(golden.editText);
  });
});

describe("what each section shows (edit-mode.md §3)", () => {
  it.each(golden.sections)("$row", (g) => {
    const kind: BillKind = g.row.startsWith("B") ? "bill" : "withholding";
    for (const c of g.cases) {
      const month = c.loaded
        ? { month: DEC, cards: c.cards ? [{ kind }] : [], suggestions: c.suggestions ? [{ key: "tv", name: "TV" }] : [], canRestoreSuggestions: c.canRestore! }
        : undefined;
      const shown = billsSections(month, c.locked, { month: DEC, sections: c.editing ? [kind] : [] });
      expect(kind === "bill" ? { ...shown.bills, hintShowSuggestions: shown.hintShowSuggestions } : shown.withholding, JSON.stringify(c)).toEqual(c.shows);
    }
  });

  it("editing another month, or the other section, turns nothing on", () => {
    const month = { month: DEC, cards: [{ kind: "bill" as const }], suggestions: [], canRestoreSuggestions: false };
    expect(billsSections(month, false, { month: "2026-11", sections: ["bill"] }).bills.button).toBe("edit");
    expect(billsSections(month, false, { month: DEC, sections: ["withholding"] }).bills.button).toBe("edit");
  });
});

describe("what turns editing on and off (edit-mode.md §4)", () => {
  it.each(golden.editing)("$name", (g) => {
    let mode = billsEditing(g.month);
    for (const s of g.steps as { event: string; kind?: BillKind; eventMonth?: string; month: string; sections: string[] }[]) {
      mode = billsEditingOn(mode, { type: s.event, kind: s.kind, month: s.eventMonth } as BillsEditingEvent);
      expect({ month: mode.month, sections: [...mode.sections].sort() }, s.event).toEqual({ month: s.month, sections: s.sections });
    }
  });

  it("a value that doesn't change is the same one", () => {
    const on = billsEditingOn(billsEditing(DEC), { type: "toggled", kind: "bill" });
    expect(billsEditingOn(on, { type: "addStarted", kind: "bill", month: DEC })).toBe(on);
    expect(billsEditingOn(on, { type: "hideUndone", month: "2026-11" })).toBe(on);
    expect(billsEditingOn(on, { type: "monthChanged", month: DEC })).toBe(on);
  });
});

describe("the rest", () => {
  it("the walkthrough is due once the month and `me` are here, unless it was seen, a sheet is open, or the server is older", () => {
    const month = {};
    expect(billsWalkthroughDue(month, { seenGuides: [] }, false)).toBe(true);
    expect(billsWalkthroughDue(month, { seenGuides: ["other"] }, false)).toBe(true);
    expect(billsWalkthroughDue(month, { seenGuides: ["bills"] }, false)).toBe(false);
    expect(billsWalkthroughDue(month, { seenGuides: null }, false)).toBe(false);
    expect(billsWalkthroughDue(month, undefined, false)).toBe(false);
    expect(billsWalkthroughDue(undefined, { seenGuides: [] }, false)).toBe(false);
    expect(billsWalkthroughDue(month, { seenGuides: [] }, true)).toBe(false);
  });

  it("each suggestion has its own icon; one this version doesn't know has none", () => {
    const keys = ["electricity", "water", "gas", "internet", "tv", "phone", "trash", "insurance"];
    expect(new Set(keys.map(billIcon)).size).toBe(8);
    expect(keys.map(billIcon)).not.toContain(null);
    expect(billIcon("rent")).toBeNull();
  });

  it.each(billsGolden.months)("totals from the cards are the server's: $name", (g) => {
    const m = g.bills as BillMonth;
    expect(billMonthWithCards({ ...m, billsTotalCents: null, withholdingTotalCents: null, leftCents: null }, m.cards)).toEqual(m);
  });
});
