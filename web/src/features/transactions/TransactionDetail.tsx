"use client";

import { useEffect, useMemo, useRef, useState, type KeyboardEvent, type RefObject } from "react";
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
  reviewConfirmLabel,
  reviewSuggestion,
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
  Kbd,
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
import { CLOSE_DETAIL_SHORTCUT, matchShortcut, reviewKey, SHORTCUT_SCOPE } from "@/ui/keys";
import { PayFromSavings } from "../goals/PayFromSavings";
import { SplitEntryRow, SplitSummary } from "../split/SplitEntry";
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
  /** Opened from the review queue: Mark reviewed auto-advances, Confirm, the single-key shortcuts. */
  review?: ReviewMode;
}

/** What Review gives the detail (PLAN §2: auto-advance, Confirm, keyboard model). */
export interface ReviewMode {
  /** "1 of 6"; null when the row isn't in the queue. */
  position: string | null;
  /** "Next: Amazon, $34.99 · 5 more to review" / "This is the last one to review". */
  nextLine: string;
  /** There's another row to Skip to. */
  canSkip: boolean;
  /**
   * Mark reviewed / Confirm on [row] (its newest cached copy) is starting: Review opens the next row now and returns the
   * sentence to announce, or null when [row] is already on its way out (nothing to do). [rule]: Always categorize is
   * on (rows it files are skipped).
   */
  onAdvance: (row: Txn, rule: boolean) => string | null;
  /** The write failed: open [id] again. */
  onReopen: (id: string) => void;
  /** Undo put [previous] back in the queue: open it again. */
  onRestored: (previous: Txn) => void;
  /** J / K (and the Skip button) from the pane. */
  onSkip: (direction: 1 | -1) => void;
  /** `?`. */
  onHelp: () => void;
  /** Move focus to the heading when this row opens (true after acting in the pane; false while moving in the list). */
  focusOnOpen: boolean;
  /** Show key hints next to their controls (wide screens). */
  showKeys: boolean;
  /** The pane registers its key handler here, so a focused list row can use it too. True = handled. */
  keys: RefObject<((e: KeyboardEvent<HTMLElement>) => boolean) | null>;
}

const NOTE_SAVE_MS = 800;

/**
 * Transaction detail (Android's TransactionDetailScreen, wireframe frame 4): category picker (a tap files it,
 * `manual`), Always categorize (a Merchant-is rule), labels incl. a new one, note, Leave out of budgets, Mark
 * reviewed. Every edit is optimistic and offers Undo; failures roll back and say `error.message`.
 */
export function TransactionDetail({ id, onClose, usage, inSheet = false, review }: TransactionDetailProps) {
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
  return <DetailBody key={t.id} t={t} onClose={onClose} usage={usage} inSheet={inSheet} review={review} />;
}

function DetailBody({ t, onClose, usage, inSheet, review }: { t: Txn; onClose: () => void; usage: ReadonlyMap<string, number>; inSheet: boolean; review?: ReviewMode }) {
  const writer = useTxnWriter();
  const toast = useToast();
  const categoryData = useCategories().data;
  const categories = useMemo(() => categoryData ?? [], [categoryData]);
  const accounts = useAccounts().data;
  const budget = useBudgetMonth(t.date.slice(0, 7)).data;
  const [always, setAlways] = useState(false);
  const [allOpen, setAllOpen] = useState(false);
  const heading = useRef<HTMLHeadingElement>(null);
  const root = useRef<HTMLDivElement>(null);
  const footer = useRef<HTMLDivElement>(null);
  useToastClearance(footer, t.needsReview);

  // Opening a row moves focus to its heading (PLAN §5), so the pane is read from the top. In a review sheet (no
  // heading of its own) the detail itself takes focus, so the shortcuts keep working after auto-advance.
  const focusOnOpen = review ? review.focusOnOpen : true;
  useEffect(() => {
    if (!focusOnOpen) return;
    if (!inSheet) {
      heading.current?.focus();
      return;
    }
    if (!review) return;
    // After the sheet's own open focus (Radix focuses its first control in an effect of its own), without scrolling.
    const frame = requestAnimationFrame(() => root.current?.focus({ preventScroll: true }));
    return () => cancelAnimationFrame(frame);
    // Only when this row opens.
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, []);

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

  /**
   * Each edit's confirmation toast shows only if no newer edit started meanwhile. A toast waits for the server, so
   * without this a slow "filed under" answer would land after (and replace) the next action's toast, e.g. the sentence
   * announced after digit + Enter in Review. Failures are always said.
   */
  const latestAction = useRef(0);
  const startAction = () => ++latestAction.current;

  const pick = async (o: CategoryOption) => {
    setAllOpen(false);
    const previous = t;
    const rule = always && o.id !== null;
    if (o.id === t.categoryId && !rule) return;
    const action = startAction();
    if (o.id !== t.categoryId && failed(await writer.categorize(t, o.id))) return;
    const ruleOk = rule ? await addRule(writer, t.merchant, o.id!, toast.show) : false;
    setAlways(false);
    if (action !== latestAction.current) return;
    undoable(`${t.merchant} filed under ${categoryName(o.id)}.${ruleOk ? " Rule added." : ""}`, previous);
  };

  /**
   * On a row still in Needs review the box only marks the next category pick or Mark reviewed to add the rule. On a
   * reviewed row with a category there's no such next step, so ticking it saves the rule at once (applied to past
   * purchases, as always) and clears again; a failure is said in a toast and unticks it (Android does the same).
   */
  const savingRule = useRef(false);
  const setAlwaysChecked = (on: boolean) => {
    if (!on || t.needsReview || t.categoryId === null || isSplit(t)) return setAlways(on);
    if (savingRule.current) return;
    savingRule.current = true;
    setAlways(true);
    const categoryId = t.categoryId;
    void addRule(writer, t.merchant, categoryId, toast.show).then((ok) => {
      savingRule.current = false;
      setAlways(false);
      if (ok) toast.show({ message: `Rule added: ${t.merchant} is always ${categoryName(categoryId)}.` });
    });
  };

  const markReviewed = async () => {
    if (review) return reviewAndAdvance(review);
    const previous = t;
    const rule = always && t.categoryId !== null;
    const action = startAction();
    if (failed(await writer.markReviewed(t))) return;
    const ruleOk = rule ? await addRule(writer, t.merchant, t.categoryId!, toast.show) : false;
    setAlways(false);
    if (action !== latestAction.current) return;
    undoable(`${t.merchant} marked reviewed.${ruleOk ? " Rule added." : ""}`, previous);
  };

  /**
   * Review: the next row opens at once (Android's auto-advance) and the toast says the one sentence ("Filed Chipotle
   * as Dining out. Next: Amazon, $34.99. 4 left.") with Undo. A failed write reopens this row; Undo reopens it too.
   */
  const reviewAndAdvance = async (r: ReviewMode) => {
    // The newest copy: a digit pressed just before Enter has already filed it.
    const row = writer.latest(t.id) ?? t;
    if (!row.needsReview) return;
    const rule = always && row.categoryId !== null && !isSplit(row);
    const sentence = r.onAdvance(row, rule);
    if (sentence === null) return;
    startAction();
    const undo = () =>
      void writer.restore(row).then((res) => {
        if (!failed(res)) r.onRestored(row);
      });
    toast.show({ message: sentence, actionLabel: "Undo", onAction: undo });
    const res = await writer.markReviewed(row);
    if (!res.ok) {
      toast.show({ message: res.error.message });
      r.onReopen(row.id);
      return;
    }
    if (rule && (await addRule(writer, row.merchant, row.categoryId!, toast.show))) {
      toast.show({ message: `${sentence} Rule added.`, actionLabel: "Undo", onAction: undo });
    }
  };

  const setExcluded = async (excluded: boolean) => {
    const previous = t;
    const action = startAction();
    if (failed(await writer.setExcluded(t, excluded))) return;
    if (action !== latestAction.current) return;
    undoable(excluded ? `${t.merchant} left out of budgets.` : `${t.merchant} counts in budgets again.`, previous);
  };

  const uncategorizedOption: CategoryOption = { id: null, name: UNCATEGORIZED_NAME, selected: t.categoryId === null, suggested: false };
  const confirmable = !!review && t.needsReview && suggested !== null && !isSplit(t);

  /** The single-key shortcuts that act on this row (Review). The caller has checked focus is in scope. */
  const onShortcut = (e: KeyboardEvent<HTMLElement>): boolean => {
    if (!review) return false;
    const k = reviewKey(e);
    if (!k) return false;
    switch (k.kind) {
      case "markReviewed":
        if (!t.needsReview) return false;
        void markReviewed();
        return true;
      case "confirm":
        if (!confirmable) return false;
        void markReviewed();
        return true;
      case "always":
        if (!ruleText) return false;
        setAlwaysChecked(!always);
        return true;
      case "more":
        if (isSplit(t)) return false;
        setAllOpen(true);
        return true;
      case "digit": {
        if (isSplit(t)) return false;
        const o = k.n === 0 ? uncategorizedOption : inline[k.n - 1];
        if (!o) return false;
        void pick(o);
        return true;
      }
      case "next":
      case "previous":
        review.onSkip(k.kind === "next" ? 1 : -1);
        return true;
      case "help":
        review.onHelp();
        return true;
    }
  };
  const latestShortcut = useRef(onShortcut);
  latestShortcut.current = onShortcut;
  const reviewKeys = review?.keys;
  useEffect(() => {
    if (!reviewKeys) return;
    const handler = (e: KeyboardEvent<HTMLElement>) => latestShortcut.current(e);
    reviewKeys.current = handler;
    return () => {
      if (reviewKeys.current === handler) reviewKeys.current = null;
    };
  }, [reviewKeys]);

  const onKeyDown = (e: KeyboardEvent<HTMLElement>) => {
    // Esc closes the pane. Keys from a sheet opened here (portaled, but React bubbles them) belong to that sheet.
    if (matchShortcut([CLOSE_DETAIL_SHORTCUT], e) && !e.defaultPrevented && e.currentTarget.contains(e.target as Node)) {
      e.preventDefault();
      onClose();
    }
  };

  const showKeys = !!review?.showKeys;
  const scope = review ? { [SHORTCUT_SCOPE]: "" } : {};
  const meta = metaLine(weekdayDate(t.date), account ? accountDisplayName(account) : undefined, t.pending);

  return (
    <div ref={root} className={styles.detail} onKeyDown={inSheet ? undefined : onKeyDown} tabIndex={review ? -1 : undefined} {...scope}>
      {review && !inSheet ? (
        <div className={styles.topRow}>
          {t.needsReview ? <NeedsReviewChip large /> : <span className={styles.muted}>Reviewed</span>}
          {review.position ? <span className={styles.muted}>{review.position}</span> : null}
        </div>
      ) : !inSheet ? (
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
            <h2 ref={heading} tabIndex={-1} className={styles.heroTitle} {...scope}>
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

      {confirmable && suggested ? (
        <Card className={styles.confirm}>
          <p className={styles.confirmText}>{reviewSuggestion(categoryName(suggested))}</p>
          <Button variant="primary" icon="Check" onClick={() => void markReviewed()} shortcut={showKeys ? <Kbd>C</Kbd> : undefined}>
            {reviewConfirmLabel(categoryName(suggested))}
          </Button>
        </Card>
      ) : null}

      {isSplit(t) ? (
        <section className={styles.section} aria-labelledby={`split-${t.id}`}>
          <h3 id={`split-${t.id}`} className={styles.sectionTitle}>
            Split across categories
          </h3>
          <SplitSummary t={t} nameOf={(id) => categories.find((c) => c.id === id)?.name} headingId={`split-${t.id}`} />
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
            {inline.map((o, i) => (
              <OptionRow
                key={o.id}
                title={o.name}
                selected={o.selected}
                suggested={o.suggested}
                onSelect={() => void pick(o)}
                shortcut={showKeys && i < 9 ? String(i + 1) : undefined}
              />
            ))}
          </OptionGroup>
          {all.length > inline.length || t.categoryId !== null ? (
            <ListCard>
              <NavigationRow title="More categories…" onClick={() => setAllOpen(true)} shortcut={showKeys ? "M" : undefined} />
            </ListCard>
          ) : null}
          {overNote ? (
            <p className={styles.over}>
              <Icon name="Warning" size={16} />
              {overNote}
            </p>
          ) : null}
          {ruleText ? (
            <CheckboxRow
              label={ruleText}
              description="Creates a rule for future purchases. Manage it in Rules."
              checked={always}
              onCheckedChange={setAlwaysChecked}
              shortcut={showKeys ? "A" : undefined}
            />
          ) : null}
        </section>
      )}

      <Labels t={t} writer={writer} onError={(m) => toast.show({ message: m })} />
      {/* Android's order: the Split entry sits under the labels (a split row has Edit split in its summary instead). */}
      {isSplit(t) ? null : <SplitEntryRow t={t} />}
      <Note t={t} writer={writer} onError={(m) => toast.show({ message: m })} />

      <ListCard className={styles.switchCard}>
        <PayFromSavings t={t} writer={writer} />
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
        // data-pinned-footer: the scroller's fade moves above this footer, and sheet bodies drop their toast room.
        <div ref={footer} className={styles.footer} data-pinned-footer="">
          {review ? (
            <>
              <div className={styles.footerActions}>
                {/* With a suggestion, Confirm is the primary action; once another category is picked, this is. */}
                <Button
                  variant={confirmable ? "secondary" : "primary"}
                  emphasis={confirmable}
                  size="large"
                  icon="Check"
                  fullWidth
                  onClick={() => void markReviewed()}
                  shortcut={showKeys ? <Kbd>↵</Kbd> : undefined}
                >
                  Mark reviewed
                </Button>
                {/* Skip is the keyboard's J, for wide screens; on phones (like Android) the list is a tap away. */}
                {review.canSkip && showKeys ? (
                  <Button size="large" onClick={() => review.onSkip(1)} shortcut={showKeys ? <Kbd>J</Kbd> : undefined}>
                    Skip
                  </Button>
                ) : null}
              </div>
              <p className={styles.nextLine}>{review.nextLine}</p>
            </>
          ) : (
            <Button variant="primary" size="large" icon="Check" fullWidth onClick={() => void markReviewed()}>
              Mark reviewed
            </Button>
          )}
        </div>
      ) : null}

      <Sheet open={allOpen} onOpenChange={setAllOpen} title="All categories">
        <OptionGroup label="All categories">
          {[...all, uncategorizedOption].map((o) => (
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
