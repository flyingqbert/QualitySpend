"use client";

import { useEffect, useMemo, useRef, useState, type KeyboardEvent } from "react";
import type { ApiResult } from "@/api/client";
import {
  useAccounts,
  useBudgetMonth,
  useCategories,
  useLabels,
  useTransaction,
  useTxnWriter,
  type TxnWriter,
} from "@/data/transactions";
import type { Txn } from "@/data/txnFilter";
import {
  accountDisplayName,
  formatMoney,
  isSplit,
  overBudgetNote,
  paidFromAccessibilityText,
  paidFromText,
  suggestedCategoryId,
  UNCATEGORIZED_NAME,
  weekdayDate,
} from "@/display";
import {
  Button,
  Card,
  CheckboxRow,
  ErrorState,
  Icon,
  IconButton,
  LabeledSwitch,
  ListCard,
  NavigationRow,
  NeedsReviewChip,
  OptionGroup,
  OptionRow,
  PaidFromChip,
  Sheet,
  SkeletonList,
  TextAreaField,
  TextField,
  useToast,
  useToastClearance,
} from "@/ui";
import { alwaysRuleText, capInline, categoryOptions, categorySourceText, metaLine, type CategoryOption } from "./rowModel";
import styles from "./TransactionDetail.module.css";

export interface TransactionDetailProps {
  id: string;
  /** Close the pane (Esc, Close); the screen returns focus to the row. */
  onClose: () => void;
  /** Category id → how often it's used, from the loaded rows (ranks the inline categories). */
  usage: ReadonlyMap<string, number>;
  /** In a Sheet: the sheet draws the title (merchant) and Close itself. */
  inSheet?: boolean;
}

const NOTE_SAVE_MS = 800;

/**
 * Transaction detail (Android's TransactionDetailScreen, wireframe frame 4): category picker (a tap files it,
 * `manual`), Always categorize (a Merchant-is rule), labels incl. a new one, note, Leave out of budgets, Mark
 * reviewed. Every edit is optimistic and offers Undo; failures roll back and say `error.message`.
 */
export function TransactionDetail({ id, onClose, usage, inSheet = false }: TransactionDetailProps) {
  const txn = useTransaction(id);
  const t = txn.data;
  if (!t) {
    return txn.error ? (
      <ErrorState message={txn.error.readMessage} onRetry={() => void txn.refetch()} retrying={txn.isFetching} headingLevel={inSheet ? "h3" : "h2"} />
    ) : (
      <SkeletonList rows={3} label="Loading transaction" />
    );
  }
  // Per-row state (Always checkbox, note draft) starts fresh for each transaction.
  return <DetailBody key={t.id} t={t} onClose={onClose} usage={usage} inSheet={inSheet} />;
}

function DetailBody({ t, onClose, usage, inSheet }: { t: Txn; onClose: () => void; usage: ReadonlyMap<string, number>; inSheet: boolean }) {
  const writer = useTxnWriter();
  const toast = useToast();
  const categoryData = useCategories().data;
  const categories = useMemo(() => categoryData ?? [], [categoryData]);
  const accounts = useAccounts().data;
  const budget = useBudgetMonth(t.date.slice(0, 7)).data;
  const [always, setAlways] = useState(false);
  const [allOpen, setAllOpen] = useState(false);
  const heading = useRef<HTMLHeadingElement>(null);
  const footer = useRef<HTMLDivElement>(null);
  useToastClearance(footer, t.needsReview);

  // Opening a row moves focus to its heading (PLAN §5), so the pane is read from the top.
  useEffect(() => {
    if (!inSheet) heading.current?.focus();
  }, [inSheet]);

  const categoryName = (cid: string | null) => (cid ? (categories.find((c) => c.id === cid)?.name ?? UNCATEGORIZED_NAME) : UNCATEGORIZED_NAME);
  const currentName = t.categoryId ? (categories.find((c) => c.id === t.categoryId)?.name ?? null) : null;
  const suggested = suggestedCategoryId(t);
  const all = useMemo(() => categoryOptions(categories, t.categoryId, suggested), [categories, t.categoryId, suggested]);
  const inline = useMemo(() => capInline(all, usage, categories), [all, usage, categories]);
  const account = accounts?.find((a) => a.id === t.accountId);
  const line = budget?.lines.find((l) => l.categoryId === t.categoryId);
  const overNote = line && !isSplit(t) ? overBudgetNote(line) : null;
  const ruleText = alwaysRuleText(t, currentName);

  const undoable = (message: string, previous: Txn) =>
    toast.show({ message, actionLabel: "Undo", onAction: () => void writer.restore(previous).then((r) => failed(r)) });
  const failed = (r: ApiResult<unknown>) => {
    if (!r.ok) toast.show({ message: r.error.message });
    return !r.ok;
  };

  const pick = async (o: CategoryOption) => {
    setAllOpen(false);
    const previous = t;
    const rule = always && o.id !== null;
    if (o.id === t.categoryId && !rule) return;
    if (o.id !== t.categoryId && failed(await writer.categorize(t, o.id))) return;
    const ruleOk = rule ? await addRule(writer, t.merchant, o.id!, toast.show) : false;
    setAlways(false);
    undoable(`${t.merchant} filed under ${categoryName(o.id)}.${ruleOk ? " Rule added." : ""}`, previous);
  };

  const markReviewed = async () => {
    const previous = t;
    const rule = always && t.categoryId !== null;
    if (failed(await writer.markReviewed(t))) return;
    const ruleOk = rule ? await addRule(writer, t.merchant, t.categoryId!, toast.show) : false;
    setAlways(false);
    undoable(`${t.merchant} marked reviewed.${ruleOk ? " Rule added." : ""}`, previous);
  };

  const setExcluded = async (excluded: boolean) => {
    const previous = t;
    if (failed(await writer.setExcluded(t, excluded))) return;
    undoable(excluded ? `${t.merchant} left out of budgets.` : `${t.merchant} counts in budgets again.`, previous);
  };

  const onKeyDown = (e: KeyboardEvent<HTMLElement>) => {
    // Esc closes the pane. Keys from a sheet opened here (portaled, but React bubbles them) belong to that sheet.
    if (e.key === "Escape" && !e.defaultPrevented && e.currentTarget.contains(e.target as Node)) {
      e.preventDefault();
      onClose();
    }
  };

  const meta = metaLine(weekdayDate(t.date), account ? accountDisplayName(account) : undefined, t.pending);

  return (
    <div className={styles.detail} onKeyDown={inSheet ? undefined : onKeyDown}>
      {!inSheet ? (
        <div className={styles.topRow}>
          {t.needsReview ? <NeedsReviewChip large /> : <span className={styles.muted}>Reviewed</span>}
          <IconButton icon="Close" label="Close details" tone="muted" onClick={onClose} />
        </div>
      ) : t.needsReview ? (
        <div className={styles.topRow}>
          <NeedsReviewChip large />
        </div>
      ) : null}

      <Card className={styles.hero}>
        <div className={styles.heroRow}>
          {/* In a sheet the merchant is the sheet's title; the pane names it here (focus lands on it). */}
          {inSheet ? null : (
            <h2 ref={heading} tabIndex={-1} className={styles.heroTitle}>
              {t.merchant}
            </h2>
          )}
          <span className={`${styles.heroAmount} num`}>{formatMoney(t.amountCents)}</span>
        </div>
        <p className={styles.meta}>{meta}</p>
        {t.paidFromGoal ? (
          <span className={styles.paid} aria-label={paidFromAccessibilityText(t.paidFromGoal)}>
            <PaidFromChip text={paidFromText(t.paidFromGoal)} />
          </span>
        ) : null}
      </Card>

      {isSplit(t) ? (
        <section className={styles.section} aria-labelledby={`split-${t.id}`}>
          <h3 id={`split-${t.id}`} className={styles.sectionTitle}>
            Split across categories
          </h3>
          <ListCard as="ul" aria-labelledby={`split-${t.id}`}>
            {t.splits.map((s) => (
              <li key={s.categoryId} className={styles.splitLine}>
                <span>{categoryName(s.categoryId)}</span>
                <span className="num">{formatMoney(s.amountCents)}</span>
              </li>
            ))}
          </ListCard>
        </section>
      ) : (
        <section className={styles.section} aria-labelledby={`cat-${t.id}`}>
          <div className={styles.sectionHead}>
            <h3 id={`cat-${t.id}`} className={styles.sectionTitle}>
              Category
            </h3>
            {categorySourceText(t) ? <span className={styles.caption}>{categorySourceText(t)}</span> : null}
          </div>
          <OptionGroup label="Category">
            {inline.map((o) => (
              <OptionRow key={o.id} title={o.name} selected={o.selected} suggested={o.suggested} onSelect={() => void pick(o)} />
            ))}
          </OptionGroup>
          {all.length > inline.length || t.categoryId !== null ? (
            <ListCard>
              <NavigationRow title="More categories…" onClick={() => setAllOpen(true)} />
            </ListCard>
          ) : null}
          {overNote ? (
            <p className={styles.over}>
              <Icon name="Warning" size={16} />
              {overNote}
            </p>
          ) : null}
          {ruleText ? (
            <CheckboxRow label={ruleText} description="Creates a rule for future purchases. Manage it in Rules." checked={always} onCheckedChange={setAlways} />
          ) : null}
        </section>
      )}

      <Labels t={t} writer={writer} onError={(m) => toast.show({ message: m })} />
      <Note t={t} writer={writer} onError={(m) => toast.show({ message: m })} />

      <ListCard className={styles.switchCard}>
        <div className={styles.switchRow}>
          <LabeledSwitch
            label="Leave out of budgets"
            description={t.paidFromGoal ? "Paid from savings, so it's already left out." : "For transfers and payments that aren't spending"}
            checked={t.excluded}
            onCheckedChange={(on) => void setExcluded(on)}
            disabled={!!t.paidFromGoal}
          />
        </div>
      </ListCard>

      {t.needsReview ? (
        <div ref={footer} className={styles.footer}>
          <Button variant="primary" size="large" icon="Check" fullWidth onClick={() => void markReviewed()}>
            Mark reviewed
          </Button>
        </div>
      ) : null}

      <Sheet open={allOpen} onOpenChange={setAllOpen} title="All categories">
        <OptionGroup label="All categories">
          {[...all, { id: null, name: UNCATEGORIZED_NAME, selected: t.categoryId === null, suggested: false }].map((o) => (
            <OptionRow key={o.id ?? "none"} title={o.name} selected={o.selected} suggested={o.suggested} onSelect={() => void pick(o)} />
          ))}
        </OptionGroup>
      </Sheet>
    </div>
  );
}

/** Creates the "Always categorize" rule; true when it saved (a failure is said in a toast). */
async function addRule(writer: TxnWriter, merchant: string, categoryId: string, show: (o: { message: string }) => unknown): Promise<boolean> {
  const r = await writer.alwaysCategorize(merchant, categoryId);
  if (!r.ok) show({ message: r.error.message });
  return r.ok;
}

function Labels({ t, writer, onError }: { t: Txn; writer: TxnWriter; onError: (message: string) => void }) {
  const labels = useLabels().data ?? [];
  const [open, setOpen] = useState(false);
  const [name, setName] = useState("");
  const [saving, setSaving] = useState(false);
  const nameOf = (id: string) => labels.find((l) => l.id === id)?.name;
  const set = async (ids: string[]) => {
    const r = await writer.setLabels(t, ids);
    if (!r.ok) onError(r.error.message);
  };
  const create = async () => {
    const trimmed = name.trim();
    if (!trimmed || saving) return;
    setSaving(true);
    const r = await writer.createLabel(trimmed);
    setSaving(false);
    if (!r.ok) return onError(r.error.message);
    setName("");
    await set([...t.labelIds.filter((x) => x !== r.value.id), r.value.id]);
  };
  const applied = t.labelIds.flatMap((id) => {
    const n = nameOf(id);
    return n ? [{ id, name: n }] : [];
  });
  return (
    <section className={styles.section} aria-labelledby={`labels-${t.id}`}>
      <h3 id={`labels-${t.id}`} className={styles.sectionTitle}>
        Labels
      </h3>
      <div className={styles.labelRow}>
        {applied.map((l) => (
          <span key={l.id} className={styles.labelChip}>
            <Icon name="Tag" size={14} />
            {l.name}
            <button type="button" className={`${styles.removeLabel} hit`} aria-label={`Remove label ${l.name}`} onClick={() => void set(t.labelIds.filter((x) => x !== l.id))}>
              <Icon name="Close" size={14} />
            </button>
          </span>
        ))}
        <Button size="small" icon="Plus" onClick={() => setOpen(true)}>
          Add label
        </Button>
      </div>
      <Sheet open={open} onOpenChange={setOpen} title="Labels">
        <div className={styles.sheetStack}>
          {labels.length ? (
            <div className={styles.checkList}>
              {labels.map((l) => (
                <CheckboxRow
                  key={l.id}
                  label={l.name}
                  checked={t.labelIds.includes(l.id)}
                  onCheckedChange={(on) => void set(on ? [...t.labelIds, l.id] : t.labelIds.filter((x) => x !== l.id))}
                />
              ))}
            </div>
          ) : null}
          <form
            className={styles.newLabel}
            onSubmit={(e) => {
              e.preventDefault();
              void create();
            }}
          >
            <TextField label="New label" placeholder="e.g. Reimbursable" value={name} onValueChange={setName} maxLength={40} />
            <Button type="submit" variant="secondary" emphasis icon="Plus" loading={saving} loadingText="Adding…" disabled={!name.trim()}>
              Add label
            </Button>
          </form>
        </div>
      </Sheet>
    </section>
  );
}

/** The note saves 800ms after typing stops, on blur, and when the pane closes (Android: on Done / moving on). */
function Note({ t, writer, onError }: { t: Txn; writer: TxnWriter; onError: (message: string) => void }) {
  const [draft, setDraft] = useState(t.note ?? "");
  const timer = useRef<number | null>(null);
  const latest = useRef({ draft, t });
  latest.current = { draft, t };

  const save = useRef(() => {
    if (timer.current !== null) window.clearTimeout(timer.current);
    timer.current = null;
    const { draft: d, t: row } = latest.current;
    if (d.trim() === (row.note ?? "")) return;
    void writer.setNote(row, d).then((r) => {
      if (!r.ok) onError(r.error.message);
    });
  }).current;

  // Unsaved text is saved when the pane closes or moves to another row.
  useEffect(() => save, [save]);

  return (
    <section className={styles.section}>
      <TextAreaField
        label="Note"
        placeholder="Add a note (optional)"
        value={draft}
        rows={2}
        maxLength={500}
        onValueChange={(v) => {
          setDraft(v);
          if (timer.current !== null) window.clearTimeout(timer.current);
          timer.current = window.setTimeout(save, NOTE_SAVE_MS);
        }}
        onBlur={save}
      />
    </section>
  );
}
