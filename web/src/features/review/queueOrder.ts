import type { Txn } from "@/data/txnFilter";

/** Review's queue order, kept pure so it's unit-tested. The keys themselves are `@/ui/keys`. */

/**
 * The shared `nextToReview`: the first row after [id] in queue order that isn't [id] and isn't skipped, else the first
 * such row from the top; null when none is left.
 */
export function nextInQueue(queue: readonly Txn[], id: string, skip: (t: Txn) => boolean = () => false): Txn | null {
  const pos = queue.findIndex((t) => t.id === id);
  const visible = queue.filter((t) => t.id !== id && !skip(t));
  if (visible.length === 0) return null;
  if (pos < 0) return visible[0]!;
  return visible.find((t) => queue.indexOf(t) > pos) ?? visible[0]!;
}

/** The row above [id] (K / Arrow up from the detail), or null at the top. */
export function previousInQueue(queue: readonly Txn[], id: string): Txn | null {
  const pos = queue.findIndex((t) => t.id === id);
  return pos > 0 ? queue[pos - 1]! : null;
}
