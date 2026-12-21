"use client";

import { Icon } from "../icons/Icon";
import { Checkbox } from "./Checkbox";
import { CategoryChip, LabelChip, NeedsReviewChip, PaidFromChip, PendingChip, SplitChip, SuggestedChip } from "./Chips";
import styles from "./TransactionRow.module.css";

/** Everything a transaction row shows, already formatted (keeps the design system free of API types). */
export interface TransactionRowModel {
  id: string;
  merchant: string;
  /** "$23.85". */
  amount: string;
  /** Category name or "Uncategorized"; ignored when split. */
  category: string;
  /** A rule's or the bank's pick not yet confirmed ("Suggested: Dining out"): shown instead of the category chip. */
  suggestion?: string | null;
  uncategorized: boolean;
  pending: boolean;
  needsReview: boolean;
  /** Split: "Household · Kids & school" as a muted line; [splitCount] ≥ 2. */
  splitCategories: string | null;
  splitCount: number;
  labels: string[];
  /** "Paid from Couch". */
  paidFrom: string | null;
  note: string | null;
  /** The row's one accessible name ("Chipotle, Dining out, Needs review, $23.85"). */
  accessibleName: string;
}

export interface TransactionRowProps {
  model: TransactionRowModel;
  /** The open row (`aria-current`, accent-soft with an accent edge). */
  current?: boolean;
  /** Omit for a row that's only shown (a picture in a guide): no chevron, nothing to select. */
  onOpen?: (id: string) => void;
  /** Bulk selection: a checkbox before the merchant ("Select Chipotle, $23.85"). */
  selection?: RowSelection;
}

/** A row's bulk-selection checkbox. */
export interface RowSelection {
  checked: boolean;
  label: string;
  /** [shift]: shift-click (extend the range). */
  onChange: (checked: boolean, shift: boolean) => void;
}

/**
 * Twin of Android's TransactionRow, as an `li` in a roving-tabindex list (use with `useRovingList`): merchant, the
 * split line, chips (category or Split · n, Pending, Needs review, Paid from, labels), the note, amount on the right
 * (muted while pending). One accessible name for the whole row.
 */
export function TransactionRow({ model: m, current = false, onOpen, selection }: TransactionRowProps) {
  const note = m.note?.split("\n").map((l) => l.trim()).filter(Boolean).join(" ") || null;
  return (
    <li
      data-row=""
      data-id={m.id}
      tabIndex={onOpen ? -1 : undefined}
      aria-current={current ? "true" : undefined}
      aria-label={m.accessibleName}
      data-selected={selection?.checked ? "" : undefined}
      data-selectable={selection ? "" : undefined}
      className={styles.row}
      onClick={onOpen && (() => onOpen(m.id))}
    >
      {selection ? <Checkbox label={selection.label} checked={selection.checked} onCheckedChange={selection.onChange} className={styles.select} /> : null}
      <div className={styles.main} aria-hidden="true">
        <span className={styles.merchant}>{m.merchant}</span>
        {m.splitCategories ? <span className={styles.caption}>{m.splitCategories}</span> : null}
        <span className={styles.chips}>
          {m.splitCount >= 2 ? (
            <SplitChip parts={m.splitCount} />
          ) : m.suggestion ? (
            <SuggestedChip text={m.suggestion} />
          ) : (
            <CategoryChip name={m.category} uncategorized={m.uncategorized} />
          )}
          {m.pending ? <PendingChip /> : null}
          {m.needsReview ? <NeedsReviewChip /> : null}
          {m.paidFrom ? <PaidFromChip text={m.paidFrom} /> : null}
          {m.labels.map((l) => (
            <LabelChip key={l} name={l} />
          ))}
        </span>
        {note ? <span className={`${styles.caption} ${styles.note}`}>{note}</span> : null}
      </div>
      <span className={[styles.amount, "num", m.pending && styles.muted].filter(Boolean).join(" ")} aria-hidden="true">
        {m.amount}
      </span>
      {onOpen ? <Icon name="ChevronRight" size={18} className={styles.chevron} /> : null}
    </li>
  );
}
