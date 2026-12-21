import type { BillKind } from "./bills";

/**
 * Ports of `:shared` BillsEditing.kt, Bills' edit mode (design/bills-setup/edit-mode.md): what each section shows (§3),
 * and what turns editing on and off (§4). Tested against `sections`, `editing` and `editText` in
 * test/golden/bills-setup.json.
 */

/** The button at the end of a section's header; its words are in [BILLS_EDIT_TEXT]. */
export type BillsEditButton = "edit" | "done";

/** What the Bills section shows besides its header and its cards. All false or null: only those. */
export interface BillCardsSection {
  button: BillsEditButton | null;
  /** "Suggested" with Hide all, and the suggestions. */
  suggestions: boolean;
  /** "Add a bill", outside the empty state. */
  addBill: boolean;
  /** "Show suggestions", outside the empty state. */
  showSuggestions: boolean;
  /** "No bills yet" in place of the cards, and the buttons inside it. */
  empty: { addBill: boolean; showSuggestions: boolean } | null;
  /** [BILLS_EDIT_TEXT].tapACard, above the cards. */
  tapACard: boolean;
}

/** What the Withholding section shows besides its cards. */
export interface WithholdingSection {
  /** False: not even its header. */
  shown: boolean;
  button: BillsEditButton | null;
  /** "Money you set aside, …" */
  whatItIs: boolean;
  add: boolean;
  tapACard: boolean;
}

export interface BillsSections {
  bills: BillCardsSection;
  withholding: WithholdingSection;
  /** "Show suggestions" in the Bill cards hint, which doesn't depend on editing. */
  hintShowSuggestions: boolean;
}

const NO_BILL_TOOLS: BillCardsSection = { button: null, suggestions: false, addBill: false, showSuggestions: false, empty: null, tapACard: false };
const NO_WITHHOLDING: WithholdingSection = { shown: false, button: null, whatItIs: false, add: false, tapACard: false };

/** Whether a month shows its add buttons and suggestions. */
export const billsCanAdd = (locked: boolean): boolean => !locked;

/**
 * What Bills shows. [month] undefined: not loaded (the skeleton or the error, and nothing here). [locked]: a past month
 * that hasn't been unlocked. Pending cards count.
 */
export function billsSections(
  month: { month: string; cards: readonly { kind: BillKind }[]; suggestions: readonly unknown[]; canRestoreSuggestions: boolean } | undefined,
  locked: boolean,
  editing: BillsEditing,
): BillsSections {
  if (!month) return { bills: NO_BILL_TOOLS, withholding: NO_WITHHOLDING, hintShowSuggestions: false };
  const canAdd = billsCanAdd(locked);
  const canRestore = canAdd && month.canRestoreSuggestions;
  const some = month.suggestions.length > 0;
  const has = (kind: BillKind) => month.cards.some((c) => c.kind === kind);
  const isOn = (kind: BillKind) => editing.month === month.month && isEditingBills(editing, kind);

  let bills = NO_BILL_TOOLS;
  if (!has("bill")) {
    bills = canAdd && some ? { ...NO_BILL_TOOLS, suggestions: true, addBill: true } : { ...NO_BILL_TOOLS, empty: { addBill: canAdd, showSuggestions: canRestore } };
  } else if (canAdd) {
    const on = isOn("bill");
    bills = { button: on ? "done" : "edit", suggestions: on && some, addBill: on, showSuggestions: on && !some && canRestore, empty: null, tapACard: on };
  }

  let withholding: WithholdingSection = { ...NO_WITHHOLDING, shown: true };
  if (!has("withholding")) withholding = { ...NO_WITHHOLDING, shown: canAdd, whatItIs: canAdd, add: canAdd };
  else if (canAdd) {
    const on = isOn("withholding");
    withholding = { shown: true, button: on ? "done" : "edit", whatItIs: false, add: on, tapACard: on };
  }
  return { bills, withholding, hintShowSuggestions: canRestore };
}

/** The sections being edited in [month]. The screen holds the value; nothing saves it. */
export interface BillsEditing {
  readonly month: string;
  readonly sections: readonly BillKind[];
}

/** What changes [BillsEditing]. Each comes from a tap or from navigation, never from a server answer. */
export type BillsEditingEvent =
  /** Edit or Done. */
  | { type: "toggled"; kind: BillKind }
  /** A suggestion's Add, before its pending card is listed; or Save on a valid form, before the request. */
  | { type: "addStarted"; kind: BillKind; month: string }
  /** Show suggestions, wherever it was tapped. */
  | { type: "suggestionsShown"; month: string }
  /** Undo of × or Hide all. [month]: the one on screen when they were hidden (`HiddenBillSuggestions.month`). */
  | { type: "hideUndone"; month: string }
  /** The month switcher. */
  | { type: "monthChanged"; month: string }
  /** A past month was locked (not when it was unlocked). */
  | { type: "locked" }
  /** Bills was left: Spending, Saving or another page. */
  | { type: "leftBills" };

/** Nothing being edited in [month]. */
export const billsEditing = (month: string): BillsEditing => ({ month, sections: [] });
export const isEditingBills = (e: BillsEditing, kind: BillKind): boolean => e.sections.includes(kind);

/** `BillsEditing.on`: the value after [event] (a reducer for `useReducer`). One for another month changes nothing. */
export function billsEditingOn(e: BillsEditing, event: BillsEditingEvent): BillsEditing {
  const off = (kind: BillKind): BillsEditing => ({ ...e, sections: e.sections.filter((k) => k !== kind) });
  const on = (kind: BillKind, month: string): BillsEditing => (month !== e.month || isEditingBills(e, kind) ? e : { ...e, sections: [...e.sections, kind] });
  switch (event.type) {
    case "toggled":
      return isEditingBills(e, event.kind) ? off(event.kind) : on(event.kind, e.month);
    case "addStarted":
      return on(event.kind, event.month);
    case "suggestionsShown":
    case "hideUndone":
      return on("bill", event.month);
    case "monthChanged":
      return event.month === e.month ? e : billsEditing(event.month);
    case "locked":
    case "leftBills":
      return billsEditing(e.month);
  }
}

const SECTION: Record<BillKind, string> = { bill: "bills", withholding: "withholding" };

/** Edit mode's words (`BillsText`). */
export const BILLS_EDIT_TEXT = {
  /** Above the cards of a section being edited. */
  tapACard: "Tap a card to rename or remove it.",
  /** The button. */
  button: (b: BillsEditButton): string => (b === "edit" ? "Edit" : "Done"),
  /** Its spoken name: "Edit bills", "Done editing withholding". */
  spoken: (kind: BillKind, b: BillsEditButton): string => (b === "edit" ? `Edit ${SECTION[kind]}` : `Done editing ${SECTION[kind]}`),
  /** Announced after a tap on it. [editing]: as it is now. */
  announced: (kind: BillKind, editing: boolean): string => (editing ? `Editing ${SECTION[kind]}` : `Finished editing ${SECTION[kind]}`),
};
