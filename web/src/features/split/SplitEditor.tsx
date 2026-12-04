"use client";

import { useState, type ReactNode } from "react";
import { useAccounts, useCategories, useTransaction, useTxnWriter } from "@/data/transactions";
import type { Txn } from "@/data/txnFilter";
import { accountDisplayName, formatMoney, splitOfTotal, splitSummary, typedSplitBalance, UNCATEGORIZED_NAME, weekdayDate } from "@/display";
import { Button, Card, ErrorState, Icon, IconButton, ListCard, MoneyField, OptionGroup, OptionRow, SelectField, Sheet, SkeletonList, useToast } from "@/ui";
import { metaLine } from "../transactions/rowModel";
import { addLine, checkDraft, draftFrom, editAmount, pickCategory, removeLine, type SplitDraft } from "./splitDraft";
import { SPLIT } from "./strings";
import styles from "./Split.module.css";

/** What the editor hands its frame (the phone page or the desktop dialog): the form, and its Save button. */
export interface SplitParts {
  body: ReactNode;
  footer: ReactNode | null;
}

export interface SplitEditorProps {
  id: string;
  /** Saved, split removed, or a new split's last line removed: go back to the transaction. */
  onDone: () => void;
  frame: (parts: SplitParts) => ReactNode;
  /** Heading level of the merchant and "Split across categories" (h2 on the page, h3 in the dialog). */
  headingLevel?: "h2" | "h3";
}

/**
 * The split editor (Android `SplitScreen`, wireframe m-split): the transaction, its lines (category + amount, remove),
 * the live balance, Add split line, Remove split, Save split. A new split starts with the current category holding the
 * whole amount and an empty line that takes whatever is left. Saving is optimistic; lines that don't add up are refused
 * here and by the server (`split_mismatch`, said by the balance).
 */
export function SplitEditor({ id, onDone, frame, headingLevel = "h2" }: SplitEditorProps) {
  const txn = useTransaction(id);
  const t = txn.data;
  if (!t) {
    return frame({
      body: txn.error ? (
        <ErrorState message={txn.error.readMessage} onRetry={() => void txn.refetch()} retrying={txn.isFetching} headingLevel={headingLevel} />
      ) : (
        <SkeletonList rows={3} label={SPLIT.loading} />
      ),
      footer: null,
    });
  }
  return <SplitForm key={t.id} t={t} onDone={onDone} frame={frame} headingLevel={headingLevel} />;
}

function SplitForm({ t, onDone, frame, headingLevel: H }: { t: Txn; onDone: () => void; frame: (parts: SplitParts) => ReactNode; headingLevel: "h2" | "h3" }) {
  const writer = useTxnWriter();
  const toast = useToast();
  const categories = useCategories().data ?? [];
  const account = useAccounts().data?.find((a) => a.id === t.accountId);
  const total = t.amountCents;
  // A split that was saved before this editor opened (Remove split; removing a line down to one removes it).
  const [wasSplit] = useState(() => t.splits.length > 0);
  const [draft, setDraft] = useState<SplitDraft>(() => draftFrom(t));
  const [error, setError] = useState<string | null>(null);
  const [saving, setSaving] = useState(false);
  const [pickerFor, setPickerFor] = useState<number | null>(null);

  const nameOf = (cid: string | null) => (cid ? (categories.find((c) => c.id === cid)?.name ?? UNCATEGORIZED_NAME) : null);
  const balance = typedSplitBalance(total, draft.lines.map((l) => l.amountText));
  const firstWithout = draft.lines.findIndex((l) => l.categoryId === null);
  const missingCategory = firstWithout >= 0 && balance.fullyAllocated;
  const over = balance.remainingCents < 0;
  const of = splitOfTotal(balance.allocatedCents, total);

  const update = (d: SplitDraft) => {
    setDraft(d);
    setError(null);
  };

  const removeSplit = async () => {
    if (saving) return;
    const previous = writer.latest(t.id) ?? t;
    setSaving(true);
    const r = await writer.setSplits(previous, []);
    setSaving(false);
    if (!r.ok) {
      toast.show({ message: r.error.message });
      return;
    }
    toast.show({
      message: SPLIT.removed,
      actionLabel: SPLIT.undo,
      onAction: () =>
        void writer.restore(previous).then((res) => {
          if (!res.ok) toast.show({ message: res.error.message });
        }),
    });
    onDone();
  };

  const save = async () => {
    if (saving) return;
    const checked = checkDraft(draft);
    setDraft(checked.draft);
    if (!checked.splits) {
      setError(checked.problem === "category" ? SPLIT.errorCategory : SPLIT.errorAmount);
      return;
    }
    setSaving(true);
    const r = await writer.setSplits(writer.latest(t.id) ?? t, checked.splits);
    setSaving(false);
    if (r.ok) {
      toast.show({ message: SPLIT.saved(splitSummary(checked.splits.map((s) => ({ name: nameOf(s.categoryId) ?? UNCATEGORIZED_NAME, amountCents: s.amountCents })))) });
      onDone();
    } else if (r.error.kind === "split_mismatch") {
      // A problem with the lines: said by the balance, not only in a toast.
      setError(r.error.message);
    } else {
      toast.show({ message: r.error.message });
    }
  };

  const balanceIcon = missingCategory ? "Clock" : balance.fullyAllocated ? "CheckCircle" : over ? "Warning" : "Clock";
  const balanceText = missingCategory
    ? SPLIT.balanceChooseCategory(firstWithout + 1)
    : over
      ? SPLIT.balanceOver(balance.text, of.allocated)
      : balance.text;
  const balanceTone = missingCategory || over ? styles.ink : balance.fullyAllocated ? styles.success : styles.muted;
  // The category problem is already said by the status line; the over problem is folded into it.
  const extraError = missingCategory || over ? null : error;
  const picking = pickerFor !== null ? draft.lines[pickerFor] : undefined;

  const body = (
    <form
      id={`split-${t.id}`}
      className={styles.form}
      noValidate
      onSubmit={(e) => {
        e.preventDefault();
        void save();
      }}
    >
      <Card className={styles.hero}>
        <div className={styles.heroRow}>
          <H className={styles.heroTitle}>{t.merchant}</H>
          <span className={`${styles.heroAmount} num`}>{formatMoney(total)}</span>
        </div>
        <p className={styles.meta}>{metaLine(weekdayDate(t.date), account ? accountDisplayName(account) : undefined, t.pending)}</p>
      </Card>

      <section className={styles.section} aria-labelledby={`split-lines-${t.id}`}>
        <H id={`split-lines-${t.id}`} className={styles.sectionTitle}>
          {SPLIT.heading}
        </H>
        <ListCard as="ul" aria-labelledby={`split-lines-${t.id}`} className={styles.lines}>
          {draft.lines.map((l, i) => {
            const n = i + 1;
            const chosen = nameOf(l.categoryId);
            return (
              <li key={l.key} className={styles.line}>
                <SelectField
                  label={SPLIT.categoryN(n)}
                  value={chosen ?? SPLIT.chooseCategory}
                  placeholder={chosen === null}
                  onClick={() => setPickerFor(i)}
                  error={l.categoryError ? SPLIT.lineCategoryError : undefined}
                  className={styles.lineCategory}
                />
                <div className={styles.lineAmount}>
                  <MoneyField
                    label={SPLIT.amount}
                    aria-label={SPLIT.amountN(n)}
                    value={l.amountText}
                    onValueChange={(v) => update(editAmount(draft, i, v, total))}
                    error={l.amountError ? SPLIT.errorAmount : undefined}
                    autoFocus={i === 0 && !wasSplit}
                    onFocus={i === 0 && !wasSplit ? (e) => e.currentTarget.select() : undefined}
                    className={styles.amountField}
                  />
                  <IconButton
                    icon="Trash"
                    tone="muted"
                    label={SPLIT.removeLine(n, chosen ?? SPLIT.chooseCategory)}
                    className={styles.trash}
                    onClick={() => {
                      const next = removeLine(draft, i, total, wasSplit);
                      if (next === "remove split") void removeSplit();
                      else if (next === "close") onDone();
                      else update(next);
                    }}
                  />
                </div>
              </li>
            );
          })}
        </ListCard>
        <div role="status" aria-label={SPLIT.balance} className={styles.balance}>
          <div className={styles.balanceRow}>
            <span className={`${styles.balanceText} ${balanceTone}`}>
              <Icon name={balanceIcon} size={18} />
              {balanceText}
            </span>
            <span className={`${styles.ofTotal} num`}>
              <span className={styles.strong}>{of.allocated}</span>
              <span className={styles.mutedText}>{of.rest}</span>
            </span>
          </div>
          {extraError ? (
            <p className={styles.balanceError}>
              <Icon name="Warning" size={16} />
              {extraError}
            </p>
          ) : null}
        </div>
        <div className={styles.lineActions}>
          <Button variant="text" icon="Plus" className={styles.pullLeft} onClick={() => update(addLine(draft, total))}>
            {SPLIT.addLine}
          </Button>
          {wasSplit ? (
            <Button variant="text" muted onClick={() => void removeSplit()}>
              {SPLIT.removeSplit}
            </Button>
          ) : null}
        </div>
      </section>

      <Sheet open={pickerFor !== null} onOpenChange={(o) => (o ? undefined : setPickerFor(null))} title={SPLIT.pickTitle((pickerFor ?? 0) + 1)}>
        <OptionGroup label={SPLIT.pickTitle((pickerFor ?? 0) + 1)}>
          {categories.map((c) => (
            <OptionRow
              key={c.id}
              title={c.name}
              selected={picking?.categoryId === c.id}
              onSelect={() => {
                if (pickerFor !== null) update(pickCategory(draft, pickerFor, c.id));
                setPickerFor(null);
              }}
            />
          ))}
        </OptionGroup>
      </Sheet>
    </form>
  );

  const footer = (
    <Button type="submit" form={`split-${t.id}`} variant="primary" size="large" icon="Check" fullWidth loading={saving} loadingText={SPLIT.saving}>
      {SPLIT.save}
    </Button>
  );
  return frame({ body, footer });
}
