"use client";

import { forwardRef, useImperativeHandle, useMemo } from "react";
import { effectiveOrder, type SortKey, type Txn, type TxnFilter } from "@/data/txnFilter";
import { groupByDay, shortDate } from "@/display";
import {
  CategoryChip,
  DataTable,
  LabelChip,
  ListCard,
  NeedsReviewChip,
  PaidFromChip,
  PendingChip,
  SortHeader,
  SplitChip,
  TransactionRow,
  useRovingList,
  type TransactionRowModel,
} from "@/ui";
import { toRowModel, type Lookups } from "./rowModel";
import styles from "./TransactionsScreen.module.css";

export interface TransactionViewProps {
  rows: readonly Txn[];
  filter: TxnFilter;
  lookups: Lookups;
  today: string;
  openId: string | null;
  onOpen: (id: string) => void;
}

/** The list's container, so the screen can put focus back on a row. */
export interface ViewHandle {
  container: HTMLElement | null;
}

/** Day groups when sorted by date (newest or oldest first); one plain group otherwise. */
function groups(rows: readonly Txn[], f: TxnFilter, today: string) {
  if (f.sort !== "date") return [{ date: "all", header: null as string | null, items: [...rows] }];
  const g = groupByDay(rows, today);
  return effectiveOrder(f) === "asc" ? g.reverse() : g;
}

/** Phone, tablet and the split pane: day-grouped rows in cards (Android's list), roving tabindex. */
export const TransactionList = forwardRef<ViewHandle, TransactionViewProps>(function TransactionList({ rows, filter, lookups, today, openId, onOpen }, ref) {
  const roving = useRovingList<HTMLDivElement>({ currentId: openId, onOpen });
  useImperativeHandle(ref, () => ({ get container() { return roving.ref.current; } }), [roving.ref]);
  const gs = useMemo(() => groups(rows, filter, today), [rows, filter, today]);
  return (
    <div ref={roving.ref} onKeyDown={roving.onKeyDown} onFocus={roving.onFocus} className={styles.groups}>
      {gs.map((g) => {
        const headerId = `day-${g.date}`;
        return (
          <section key={g.date} aria-labelledby={g.header ? headerId : undefined} className={styles.group}>
            {g.header ? (
              <h2 id={headerId} className={styles.dayHeader}>
                {g.header}
              </h2>
            ) : null}
            <ListCard as="ul" aria-labelledby={g.header ? headerId : undefined} aria-label={g.header ? undefined : "Transactions"}>
              {g.items.map((t) => (
                <TransactionRow key={t.id} model={toRowModel(t, lookups)} current={t.id === openId} onOpen={onOpen} />
              ))}
            </ListCard>
          </section>
        );
      })}
    </div>
  );
});

export interface TransactionTableProps extends TransactionViewProps {
  onSort: (sort: SortKey) => void;
}

/** Desktop (≥ 1024px): a real table, Date · Merchant · Category · Labels & status · Account · Amount, sortable. */
export const TransactionTable = forwardRef<ViewHandle, TransactionTableProps>(function TransactionTable({ rows, filter, lookups, today, openId, onOpen, onSort }, ref) {
  const roving = useRovingList<HTMLTableSectionElement>({ currentId: openId, onOpen });
  useImperativeHandle(ref, () => ({ get container() { return roving.ref.current; } }), [roving.ref]);
  const gs = useMemo(() => groups(rows, filter, today), [rows, filter, today]);
  const order = effectiveOrder(filter);
  const sortHeader = (key: SortKey, label: string, align?: "end") => (
    <SortHeader label={label} active={filter.sort === key} direction={filter.sort === key ? order : "desc"} onSort={() => onSort(key)} align={align} />
  );
  return (
    <DataTable aria-label="Transactions" className={styles.table}>
      <thead>
        <tr>
          {sortHeader("date", "Date")}
          {sortHeader("merchant", "Merchant")}
          <th scope="col">Category</th>
          <th scope="col" className={styles.colStatus}>
            Labels &amp; status
          </th>
          <th scope="col" className={styles.colAccount}>
            Account
          </th>
          {sortHeader("amount", "Amount", "end")}
        </tr>
      </thead>
      <tbody ref={roving.ref} onKeyDown={roving.onKeyDown} onFocus={roving.onFocus}>
        {gs.flatMap((g) => [
          g.header ? (
            <tr key={`h-${g.date}`} className={styles.groupRow}>
              <th scope="colgroup" colSpan={6}>
                {g.header}
              </th>
            </tr>
          ) : null,
          ...g.items.map((t) => <TableRow key={t.id} t={t} m={toRowModel(t, lookups)} account={lookups.accountName(t.accountId)} current={t.id === openId} onOpen={onOpen} />),
        ])}
      </tbody>
    </DataTable>
  );
});

function StatusChips({ m }: { m: TransactionRowModel }) {
  return (
    <>
      {m.pending ? <PendingChip /> : null}
      {m.needsReview ? <NeedsReviewChip /> : null}
      {m.paidFrom ? <PaidFromChip text={m.paidFrom} /> : null}
      {m.labels.map((l) => (
        <LabelChip key={l} name={l} />
      ))}
    </>
  );
}

function TableRow({ t, m, account, current, onOpen }: { t: Txn; m: TransactionRowModel; account: string | undefined; current: boolean; onOpen: (id: string) => void }) {
  return (
    <tr data-row="" data-id={t.id} tabIndex={-1} aria-current={current ? "true" : undefined} aria-label={m.accessibleName} className={styles.tableRow} onClick={() => onOpen(t.id)}>
      <td className={styles.date}>{shortDate(t.date)}</td>
      <td>
        <span className={styles.merchant}>{m.merchant}</span>
        {m.splitCategories ? <span className={styles.caption}>{m.splitCategories}</span> : null}
        {m.note ? <span className={`${styles.caption} ${styles.noteLine}`}>{m.note}</span> : null}
        {/* At 150% text the status and account columns fold in here. */}
        <span className={styles.folded}>
          <span className={styles.chipRow}>
            <StatusChips m={m} />
          </span>
          {account ? <span className={styles.caption}>{account}</span> : null}
        </span>
      </td>
      <td>{m.splitCount >= 2 ? <SplitChip parts={m.splitCount} /> : <CategoryChip name={m.category} uncategorized={m.uncategorized} />}</td>
      <td className={styles.colStatus}>
        <span className={styles.chipRow}>
          <StatusChips m={m} />
        </span>
      </td>
      <td className={`${styles.colAccount} ${styles.muted}`}>{account}</td>
      <td className={[styles.amount, "num", m.pending && styles.muted].filter(Boolean).join(" ")}>{m.amount}</td>
    </tr>
  );
}
