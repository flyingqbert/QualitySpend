/**
 * Bulk selection on Transactions (PLAN §2, wireframe 3), kept pure so it's unit-tested: checkboxes and X toggle a row,
 * shift-click / Shift+X select a range from the last toggled row, the header box selects every loaded row, and
 * "Select all N matching" switches to the filter itself (the server resolves the ids).
 */
export interface Selection {
  ids: ReadonlySet<string>;
  /** The last row toggled: one end of a shift range. */
  anchor: string | null;
  /** Every row the filters match, loaded or not ("All 214 matching selected"). */
  all: boolean;
}

export const NO_SELECTION: Selection = { ids: new Set(), anchor: null, all: false };

/** Checks or unchecks one row. Unchecking any row leaves "all matching" for the loaded rows minus that one. */
export function toggle(s: Selection, id: string, checked = !s.ids.has(id)): Selection {
  const ids = new Set(s.ids);
  if (checked) ids.add(id);
  else ids.delete(id);
  return { ids, anchor: id, all: s.all && checked };
}

/**
 * Shift-click / Shift+X: every row from the anchor to [id] in [order] (the rows as shown) is selected. Without an
 * anchor still shown, it's a plain toggle.
 */
export function selectRange(s: Selection, id: string, order: readonly string[]): Selection {
  const from = s.anchor === null ? -1 : order.indexOf(s.anchor);
  const to = order.indexOf(id);
  if (from < 0 || to < 0) return toggle(s, id, true);
  const [lo, hi] = from <= to ? [from, to] : [to, from];
  const ids = new Set(s.ids);
  for (const x of order.slice(lo, hi + 1)) ids.add(x);
  return { ids, anchor: id, all: s.all };
}

/** The header box: every loaded row, or none when they're all selected already. */
export function toggleShown(s: Selection, order: readonly string[]): Selection {
  return allShownSelected(s, order) ? NO_SELECTION : { ids: new Set(order), anchor: s.anchor, all: false };
}

/** "Select all N matching". */
export const selectAllMatching = (s: Selection, order: readonly string[]): Selection => ({ ids: new Set(order), anchor: s.anchor, all: true });

/** The selected rows that are loaded, in [order] (rows that left the list don't count). */
export const selectedShown = (s: Selection, order: readonly string[]): string[] => order.filter((id) => s.ids.has(id));

export const allShownSelected = (s: Selection, order: readonly string[]): boolean => order.length > 0 && order.every((id) => s.ids.has(id));

/**
 * How many the bar says are selected: the server's match count for "all matching", else the loaded selected rows.
 * Null [matching] (summary not loaded) falls back to the loaded rows.
 */
export function selectedCount(s: Selection, order: readonly string[], matching: number | null): number {
  if (s.all && matching !== null) return matching;
  return selectedShown(s, order).length;
}
