"use client";

import { useState } from "react";
import type { Account, Category, Label } from "@/data/transactions";
import { dateFilterOf, isNarrowed, withDateFilter, type CategorySource, type TxnFilter } from "@/data/txnFilter";
import {
  accountDisplayName,
  dateFilterLabel,
  dateFilterRange,
  monthTitle,
  recentMonths,
  recentYears,
  UNCATEGORIZED_ID,
  UNCATEGORIZED_NAME,
  type DateFilter,
} from "@/display";
import { Button, CheckboxRow, FilterChip, OptionGroup, OptionRow, Sheet, TextField } from "@/ui";
import styles from "./TransactionsScreen.module.css";

type SheetName = "date" | "category" | "account" | "label" | "more";

export interface TransactionFiltersProps {
  filter: TxnFilter;
  onChange: (f: TxnFilter) => void;
  reviewCount: number | undefined;
  categories: readonly Category[];
  labels: readonly Label[];
  accounts: readonly Account[];
  today: string;
}

const SOURCES: { id: CategorySource; title: string }[] = [
  { id: "plaid", title: "From bank data" },
  { id: "rule", title: "By a rule" },
  { id: "manual", title: "By you" },
  { id: "none", title: "Not set" },
];

/**
 * Android's filter chips (All / Needs review, Date, Category, Account, Pending) plus the web's Label and More
 * (budgets, how the category was set). Each choice writes the URL; pickers open as sheets and a tap applies.
 */
export function TransactionFilters({ filter: f, onChange, reviewCount, categories, labels, accounts, today }: TransactionFiltersProps) {
  const [sheet, setSheet] = useState<SheetName | null>(null);
  const close = () => setSheet(null);
  const date = dateFilterOf(f);
  const categoryName = (id: string) => (id === UNCATEGORIZED_ID ? UNCATEGORIZED_NAME : (categories.find((c) => c.id === id)?.name ?? UNCATEGORIZED_NAME));
  const account = f.account ? accounts.find((a) => a.id === f.account) : undefined;
  const label = f.label ? labels.find((l) => l.id === f.label) : undefined;
  const moreCount = (f.excluded !== null ? 1 : 0) + f.source.length;

  const pickDate = (d: DateFilter | null) => {
    onChange(withDateFilter(f, d));
    close();
  };

  return (
    <div className={styles.filters} role="group" aria-label="Filters">
      <FilterChip label="All" selected={!f.review} onClick={() => onChange({ ...f, review: false })} />
      <FilterChip label={reviewCount ? `Needs review (${reviewCount})` : "Needs review"} selected={f.review} onClick={() => onChange({ ...f, review: !f.review })} />
      <FilterChip menu label={date ? dateFilterLabel(date) : "Date"} selected={!!date} onClick={() => setSheet("date")} />
      <FilterChip
        menu
        label={f.category.length === 0 ? "Category" : f.category.length === 1 ? categoryName(f.category[0]!) : `${f.category.length} categories`}
        selected={f.category.length > 0}
        onClick={() => setSheet("category")}
      />
      <FilterChip menu label={account ? accountDisplayName(account) : "Account"} selected={!!f.account} onClick={() => setSheet("account")} />
      <FilterChip menu label={label ? label.name : "Label"} selected={!!f.label} onClick={() => setSheet("label")} />
      <FilterChip icon="Clock" label="Pending" selected={f.pending} onClick={() => onChange({ ...f, pending: !f.pending })} />
      <FilterChip menu label={moreCount ? `More (${moreCount})` : "More"} selected={moreCount > 0} onClick={() => setSheet("more")} />
      {isNarrowed({ ...f, review: false }) ? (
        <Button variant="text" onClick={() => onChange({ ...emptyKeeping(f) })}>
          Clear filters
        </Button>
      ) : null}

      <Sheet open={sheet === "date"} onOpenChange={(o) => !o && close()} title="Filter by date">
        <DatePicker current={date} today={today} onPick={pickDate} />
      </Sheet>

      <Sheet open={sheet === "category"} onOpenChange={(o) => !o && close()} title="Filter by category" subtitle="Shows transactions in any of the categories you pick.">
        <div className={styles.sheetStack}>
          <Button variant="text" onClick={() => onChange({ ...f, category: [] })} disabled={f.category.length === 0}>
            Any category
          </Button>
          <div className={styles.checkList}>
            {[...categories.map((c) => ({ id: c.id, name: c.name })), { id: UNCATEGORIZED_ID, name: UNCATEGORIZED_NAME }].map((c) => (
              <CheckboxRow
                key={c.id}
                label={c.name}
                checked={f.category.includes(c.id)}
                onCheckedChange={(on) => onChange({ ...f, category: on ? [...f.category, c.id] : f.category.filter((x) => x !== c.id) })}
              />
            ))}
          </div>
        </div>
      </Sheet>

      <Sheet open={sheet === "account"} onOpenChange={(o) => !o && close()} title="Filter by account">
        <OptionGroup label="Account">
          <OptionRow title="Any account" selected={!f.account} onSelect={() => (onChange({ ...f, account: null }), close())} />
          {/* Hidden accounts ("Show in QualitySpend" off) have no transactions to filter to. */}
          {accounts
            .filter((a) => a.shown)
            .map((a) => (
              <OptionRow key={a.id} title={accountDisplayName(a)} selected={f.account === a.id} onSelect={() => (onChange({ ...f, account: a.id }), close())} />
            ))}
        </OptionGroup>
      </Sheet>

      <Sheet open={sheet === "label"} onOpenChange={(o) => !o && close()} title="Filter by label">
        <OptionGroup label="Label">
          <OptionRow title="Any label" selected={!f.label} onSelect={() => (onChange({ ...f, label: null }), close())} />
          {labels.map((l) => (
            <OptionRow key={l.id} title={l.name} selected={f.label === l.id} onSelect={() => (onChange({ ...f, label: l.id }), close())} />
          ))}
        </OptionGroup>
      </Sheet>

      <Sheet open={sheet === "more"} onOpenChange={(o) => !o && close()} title="More filters">
        <div className={styles.sheetStack}>
          <h3 className={styles.sheetHeading}>Budgets</h3>
          <OptionGroup label="Budgets">
            <OptionRow title="Everything" selected={f.excluded === null} onSelect={() => onChange({ ...f, excluded: null })} />
            <OptionRow title="Spending only" subtitle="Counts in budgets" selected={f.excluded === false} onSelect={() => onChange({ ...f, excluded: false })} />
            <OptionRow
              title="Left out of budgets"
              subtitle="Card payments, transfers and income"
              selected={f.excluded === true}
              onSelect={() => onChange({ ...f, excluded: true })}
            />
          </OptionGroup>
          <h3 className={styles.sheetHeading}>Category set</h3>
          <div className={styles.checkList}>
            {SOURCES.map((s) => (
              <CheckboxRow
                key={s.id}
                label={s.title}
                checked={f.source.includes(s.id)}
                onCheckedChange={(on) => onChange({ ...f, source: on ? [...f.source, s.id] : f.source.filter((x) => x !== s.id) })}
              />
            ))}
          </div>
        </div>
      </Sheet>
    </div>
  );
}

/** Clear filters keeps the view (All / Needs review) and the sort, like Android. */
function emptyKeeping(f: TxnFilter): TxnFilter {
  return { q: "", month: null, from: null, to: null, category: [], account: null, label: null, review: f.review, pending: false, excluded: null, source: [], sort: f.sort, order: f.order };
}

function DatePicker({ current, today, onPick }: { current: DateFilter | null; today: string; onPick: (d: DateFilter | null) => void }) {
  const [from, setFrom] = useState(current?.kind === "range" ? current.from : "");
  const [to, setTo] = useState(current?.kind === "range" ? current.to : "");
  return (
    <div className={styles.sheetStack}>
      <OptionGroup label="Date">
        <OptionRow title="Any time" selected={current === null} onSelect={() => onPick(null)} />
      </OptionGroup>
      <h3 className={styles.sheetHeading}>Month</h3>
      <OptionGroup label="Month">
        {recentMonths(today, 12).map((m) => (
          <OptionRow key={m} title={monthTitle(m)} selected={current?.kind === "month" && current.month === m} onSelect={() => onPick({ kind: "month", month: m })} />
        ))}
      </OptionGroup>
      <h3 className={styles.sheetHeading}>Year</h3>
      <OptionGroup label="Year">
        {recentYears(today).map((y) => (
          <OptionRow key={y} title={String(y)} selected={current?.kind === "year" && current.year === y} onSelect={() => onPick({ kind: "year", year: y })} />
        ))}
      </OptionGroup>
      <h3 className={styles.sheetHeading}>Custom range</h3>
      <form
        className={styles.range}
        onSubmit={(e) => {
          e.preventDefault();
          if (from && to) onPick(dateFilterRange(from, to));
        }}
      >
        <TextField label="From" type="date" value={from} onValueChange={setFrom} max={today} />
        <TextField label="To" type="date" value={to} onValueChange={setTo} max={today} />
        <Button type="submit" variant="secondary" emphasis disabled={!from || !to}>
          Show transactions
        </Button>
      </form>
    </div>
  );
}
