import { autoLineText, lineAmountCents, moneyPlain } from "@/display";

/**
 * The split editor's lines as typed (Android `SplitDraft` / `SplitViewModel`), pure so it's tested on its own. The money
 * it adds up goes through src/display/split.ts (the lint rule's one exception).
 */

/** One line. [key] stays the same across edits (list keys, focus). */
export interface SplitLine {
  key: number;
  categoryId: string | null;
  amountText: string;
  categoryError: boolean;
  amountError: boolean;
}

export interface SplitDraft {
  lines: SplitLine[];
  /** The line that takes whatever is left until someone types in it (the last line of a new split). */
  autoKey: number | null;
  nextKey: number;
}

const line = (key: number, categoryId: string | null, amountText: string): SplitLine => ({ key, categoryId, amountText, categoryError: false, amountError: false });

/** `SplitDraft.from`: an existing split's lines; otherwise the current category with the whole amount, plus an empty line that fills in the rest. */
export function draftFrom(t: { amountCents: number; categoryId: string | null; splits: readonly { categoryId: string; amountCents: number }[] }): SplitDraft {
  if (t.splits.length) return { lines: t.splits.map((s, i) => line(i, s.categoryId, moneyPlain(s.amountCents))), autoKey: null, nextKey: t.splits.length };
  return { lines: [line(0, t.categoryId, moneyPlain(t.amountCents)), line(1, null, "0.00")], autoKey: 1, nextKey: 2 };
}

/** The auto line takes whatever the other lines leave (never below $0). */
export function rebalance(d: SplitDraft, totalCents: number): SplitDraft {
  if (d.autoKey === null) return d;
  if (!d.lines.some((l) => l.key === d.autoKey)) return { ...d, autoKey: null };
  const text = autoLineText(totalCents, d.lines.filter((l) => l.key !== d.autoKey).map((l) => l.amountText));
  return { ...d, lines: d.lines.map((l) => (l.key === d.autoKey ? { ...l, amountText: text } : l)) };
}

/** Typing in a line; typing in the auto line makes it a line like the others. */
export function editAmount(d: SplitDraft, index: number, text: string, totalCents: number): SplitDraft {
  const key = d.lines[index]?.key;
  if (key === undefined) return d;
  const lines = d.lines.map((l, i) => (i === index ? { ...l, amountText: text, amountError: false } : l));
  return rebalance({ ...d, lines, autoKey: d.autoKey === key ? null : d.autoKey }, totalCents);
}

export function pickCategory(d: SplitDraft, index: number, categoryId: string): SplitDraft {
  return { ...d, lines: d.lines.map((l, i) => (i === index ? { ...l, categoryId, categoryError: false } : l)) };
}

/** A new line with what's left of the total; it becomes the auto line. */
export function addLine(d: SplitDraft, totalCents: number): SplitDraft {
  const added = line(d.nextKey, null, autoLineText(totalCents, d.lines.map((l) => l.amountText)));
  return { lines: [...d.lines, added], autoKey: added.key, nextKey: d.nextKey + 1 };
}

/**
 * Removing a line. With two lines left there'd be nothing to split: "remove split" for a saved split, "close" for a new
 * one (nothing was saved), as Android.
 */
export function removeLine(d: SplitDraft, index: number, totalCents: number, wasSplit: boolean): SplitDraft | "remove split" | "close" {
  if (d.lines.length > 2) return rebalance({ ...d, lines: d.lines.filter((_, i) => i !== index) }, totalCents);
  return wasSplit ? "remove split" : "close";
}

/** Save's checks: every line has a category and an amount of $0 or more. Returns the lines marked, and what to send. */
export function checkDraft(d: SplitDraft): { draft: SplitDraft; problem: "category" | "amount" | null; splits: { categoryId: string; amountCents: number }[] | null } {
  const lines = d.lines.map((l) => ({ ...l, categoryError: l.categoryId === null, amountError: lineAmountCents(l.amountText) === null }));
  const problem = lines.some((l) => l.categoryError) ? "category" : lines.some((l) => l.amountError) ? "amount" : null;
  if (problem) return { draft: { ...d, lines }, problem, splits: null };
  return { draft: { ...d, lines }, problem: null, splits: lines.map((l) => ({ categoryId: l.categoryId!, amountCents: lineAmountCents(l.amountText)! })) };
}
