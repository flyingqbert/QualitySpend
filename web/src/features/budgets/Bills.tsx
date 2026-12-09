"use client";

import { useId, useState, type CSSProperties } from "react";
import { useBillHistory, useBills, useSetBillAmount, useSetBillBalance, useSetBillLabel, type BillCard, type BillMonth } from "@/data/bills";
import { localToday } from "@/data/today";
import { useLabels } from "@/data/transactions";
import {
  billAccessibilityText,
  billAmountCents,
  billAmountDraft,
  billAmountText,
  billBalanceCents,
  billBalanceDraft,
  billBarHeights,
  billEditing,
  billMonthLetter,
  billPayeeChanges,
  billPointCaption,
  billQuiet,
  billStats,
  billSubtitle,
  billTotals,
  monthTitle,
} from "@/display";
import { Button, CaptionStepper, Card, EmptyState, ErrorState, Icon, InlineErrorBanner, ListCard, MoneyField, moveFocus, NavigationRow, OptionGroup, OptionRow, Sheet, SkeletonList, useToast } from "@/ui";
import { BILLS } from "./strings";
import styles from "./Bills.module.css";

/**
 * Budgets › Bills (`?view=bills`; Android `BillsContent`): the month's bill cards in their fixed places, then
 * withholding, each section with the server's total, and the month's math (Balance before − Bills − Withholding = Left)
 * when the month has a balance. A card opens its 12-month chart with the server's average / high / low, and (for a
 * bill) the label whose posted transactions fill it in, and the month's amount: withholding, or a bill being paid
 * until its labeled transaction posts. "Balance before" saves on Enter or on leaving the field. A past month is locked
 * (no amount fields, no "Balance before") until its lock is tapped open (for this visit), as on Android.
 */
export function Bills({ month }: { month: string }) {
  const bills = useBills(month);
  const [open, setOpen] = useState<string | null>(null);
  // Past months unlocked by hand; they lock again next time Bills opens.
  const [unlocked, setUnlocked] = useState<ReadonlySet<string>>(new Set());
  const data = bills.data;
  if (!data) {
    return bills.error ? (
      <ErrorState message={bills.error.readMessage} onRetry={() => void bills.refetch()} retrying={bills.isFetching} />
    ) : (
      <SkeletonList rows={6} label={BILLS.loading} />
    );
  }
  const billCards = data.cards.filter((c) => c.kind === "bill");
  const withholding = data.cards.filter((c) => c.kind === "withholding");
  const totals = billTotals(data);
  const openCard = data.cards.find((c) => c.typeId === open) ?? null;
  const past = data.month < localToday().slice(0, 7);
  const locked = past && !unlocked.has(data.month);
  const toggleLock = () =>
    setUnlocked((u) => {
      const next = new Set(u);
      if (!next.delete(data.month)) next.add(data.month);
      return next;
    });
  return (
    <div className={styles.bills} aria-busy={bills.isPlaceholderData || undefined}>
      {bills.error ? <InlineErrorBanner message={bills.error.readMessage} onRetry={() => void bills.refetch()} /> : null}
      {data.cards.length === 0 ? (
        <EmptyState icon="Calendar" title={BILLS.emptyTitle} body={BILLS.emptyBody} />
      ) : (
        <>
          {billCards.length ? <CardSection title={BILLS.section} total={totals.billsTotalText} cards={billCards} onOpen={setOpen} /> : null}
          {/* A past month's lock sits above Withholding, as on Android. */}
          {past ? (
            <Button variant="secondary" fullWidth icon={locked ? "Lock" : "Unlock"} onClick={toggleLock}>
              {locked ? BILLS.unlock(monthTitle(data.month)) : BILLS.lock(monthTitle(data.month))}
            </Button>
          ) : null}
          {withholding.length ? <CardSection title={BILLS.withholding} total={totals.withholdingTotalText} cards={withholding} onOpen={setOpen} /> : null}
          {locked ? null : <BalanceBefore key={data.month} month={data} />}
          {totals.balanceBeforeText !== null && totals.leftText !== null ? (
            <Card as="section" aria-label={BILLS.monthMath} className={styles.math}>
              <dl className={styles.mathList}>
                <div className={styles.mathRow}>
                  <dt>{BILLS.balanceBefore}</dt>
                  <dd className="num">{totals.balanceBeforeText}</dd>
                </div>
                <div className={styles.mathRow}>
                  <dt>{BILLS.minusBills}</dt>
                  <dd className="num">{totals.billsTotalText}</dd>
                </div>
                <div className={styles.mathRow}>
                  <dt>{BILLS.minusWithholding}</dt>
                  <dd className="num">{totals.withholdingTotalText}</dd>
                </div>
                <div className={`${styles.mathRow} ${styles.leftRow}`}>
                  <dt>{BILLS.left}</dt>
                  <dd className={`num ${totals.leftNegative ? styles.negative : ""}`}>
                    {/* Below $0: warning color with its icon (never color alone), as Android. */}
                    {totals.leftNegative ? <Icon name="Warning" size={16} /> : null}
                    {totals.leftText}
                  </dd>
                </div>
              </dl>
            </Card>
          ) : null}
        </>
      )}
      {openCard ? <BillSheet key={`${month}:${openCard.typeId}`} card={openCard} month={data.month} locked={locked} onClose={() => setOpen(null)} /> : null}
    </div>
  );
}

/**
 * "Balance before" (Android `BalanceBeforeField`): what's typed saves on Enter or on leaving the field; blank clears it,
 * unchanged text saves nothing. The math below shows it at once and goes back if the server says no.
 */
function BalanceBefore({ month }: { month: BillMonth }) {
  const setBalance = useSetBillBalance();
  const toast = useToast();
  // null: not edited, so the field shows the month's balance.
  const [draft, setDraft] = useState<string | null>(null);
  const [error, setError] = useState(false);
  const save = async () => {
    if (draft === null) return;
    const cents = billBalanceCents(draft);
    if (cents === "invalid") return setError(true);
    if (cents === month.balanceBeforeCents) return setDraft(null);
    const r = await setBalance(month.month, cents);
    if (r.ok) setDraft(null);
    else toast.show({ message: r.error.message });
  };
  return (
    <form
      noValidate
      onSubmit={(e) => {
        e.preventDefault();
        void save();
      }}
    >
      <MoneyField
        label={BILLS.balanceBefore}
        placeholder={BILLS.balancePlaceholder}
        description={BILLS.balanceHelp}
        value={draft ?? billBalanceDraft(month)}
        onValueChange={(t) => {
          setDraft(t);
          setError(false);
        }}
        onBlur={() => void save()}
        error={error ? BILLS.amountError : undefined}
        enterKeyHint="done"
      />
    </form>
  );
}

function CardSection({ title, total, cards, onOpen }: { title: string; total: string | null; cards: readonly BillCard[]; onOpen: (typeId: string) => void }) {
  const id = useId();
  return (
    <section className={styles.section} aria-labelledby={id}>
      <h2 id={id} className={styles.sectionHead}>
        <span className={styles.sectionTitle}>{title}</span>
        {total !== null ? <span className={`${styles.sectionTotal} num`}>{total}</span> : null}
      </h2>
      <ul className={styles.grid}>
        {cards.map((c) => {
          const subtitle = billSubtitle(c);
          const paid = c.paid && c.amountCents !== null && c.kind === "bill";
          return (
            <li key={c.typeId}>
              <button type="button" className={styles.card} aria-label={billAccessibilityText(c)} aria-haspopup="dialog" title={BILLS.open(c.name)} onClick={() => onOpen(c.typeId)}>
                <span className={styles.cardName}>{c.name}</span>
                <span className={`${styles.cardAmount} num ${billQuiet(c) ? styles.quiet : ""}`}>{billAmountText(c)}</span>
                <span className={styles.cardFoot}>
                  <span className={styles.cardPayee}>{subtitle ?? ""}</span>
                  {paid ? <Icon name="Check" size={14} className={styles.paid} /> : null}
                </span>
              </button>
            </li>
          );
        })}
      </ul>
    </section>
  );
}

/** A card's last 12 months: bars (dashed: no amount that month), the chosen month's caption, average / high / low, its label. */
function BillSheet({ card, month, locked, onClose }: { card: BillCard; month: string; locked: boolean; onClose: () => void }) {
  const history = useBillHistory(card.typeId, month);
  const setAmount = useSetBillAmount();
  const toast = useToast();
  const { editable, removable } = billEditing(card, locked);
  const [amountText, setAmountText] = useState(() => billAmountDraft(card));
  const [amountError, setAmountError] = useState(false);
  const [busy, setBusy] = useState<"saving" | "removing" | null>(null);
  // Saves (or with null removes) this month's amount; the card shows it at once, and the sheet closes once it's saved.
  const write = async (cents: number | null) => {
    if (busy) return;
    setBusy(cents === null ? "removing" : "saving");
    const r = await setAmount(card.typeId, month, cents);
    if (r.ok) return onClose();
    setBusy(null);
    toast.show({ message: r.error.message });
  };
  const save = () => {
    const cents = billAmountCents(amountText);
    if (cents === null) setAmountError(true);
    else void write(cents);
  };
  const [selected, setSelected] = useState<number | null>(null);
  const [picking, setPicking] = useState(false);
  const withholding = card.kind === "withholding";
  const points = history.data?.points ?? [];
  const chosen = selected ?? points.length - 1;
  const stats = history.data ? billStats(history.data) : null;
  const heights = billBarHeights(points);
  const changes = billPayeeChanges(points);
  const half = points.length / 2;
  const subtitle = card.payee !== null && card.payee.toLowerCase() !== card.name.toLowerCase() ? BILLS.now(card.payee) : undefined;
  return (
    <Sheet open onOpenChange={(o) => (o ? undefined : onClose())} title={card.name} subtitle={subtitle}>
      <div className={styles.sheet}>
        {editable ? (
          // Withholding: set by hand, and the next month starts from it. A bill: what's being paid, until its labeled
          // transaction posts and replaces it.
          <form
            className={styles.amountForm}
            noValidate
            onSubmit={(e) => {
              e.preventDefault();
              save();
            }}
          >
            <MoneyField
              label={BILLS.amountFor(monthTitle(month))}
              value={amountText}
              onValueChange={(t) => {
                setAmountText(t);
                setAmountError(false);
              }}
              error={amountError ? BILLS.amountError : undefined}
              // Nothing typed for this month yet: the amount is what the sheet is for.
              autoFocus={amountText === ""}
            />
            <Button type="submit" variant="primary" fullWidth loading={busy === "saving"} loadingText={BILLS.saving}>
              {BILLS.save}
            </Button>
            {removable ? (
              <Button variant="secondary" fullWidth disabled={busy === "saving"} loading={busy === "removing"} loadingText={BILLS.removing} onClick={() => void write(null)}>
                {BILLS.removeAmount}
              </Button>
            ) : null}
            <p className={styles.small}>{withholding ? BILLS.amountHelp : card.labelName ? BILLS.payingHelp(card.labelName) : BILLS.payingHelpNoLabel}</p>
          </form>
        ) : null}
        {card.source === "label" ? (
          <p className={styles.posted}>
            <Icon name="CheckCircle" size={16} />
            <span>{card.labelName ? BILLS.posted(card.labelName) : BILLS.postedNoLabel}</span>
          </p>
        ) : null}
        {!history.data ? (
          history.error ? (
            <p className={styles.small}>{history.error.readMessage}</p>
          ) : (
            <SkeletonList rows={2} label={BILLS.loadingHistory} />
          )
        ) : (
          <>
            {/* Touch: the bars are a twelfth of the sheet each, so the month also steps with 48px buttons. */}
            <CaptionStepper
              caption={
                <p className={`${styles.chartCaption} num`} aria-live="polite">
                  {points[chosen] ? billPointCaption(points[chosen]) : ""}
                </p>
              }
              prevLabel={BILLS.previousMonth}
              nextLabel={BILLS.nextMonth}
              prevDisabled={chosen <= 0}
              nextDisabled={chosen >= points.length - 1}
              onPrev={() => setSelected(chosen - 1)}
              onNext={() => setSelected(chosen + 1)}
            />
            <div className={styles.chart}>
              {changes.size ? (
                <div className={styles.changes} aria-hidden="true">
                  {points.map((p, i) => (
                    <span key={p.month} className={i >= half ? styles.changeEnd : styles.changeStart}>
                      {changes.get(i)?.split("→ ")[1] ?? ""}
                    </span>
                  ))}
                </div>
              ) : null}
              <div role="group" aria-label={BILLS.chart(card.name)} className={styles.bars} onKeyDown={(e) => moveFocus(e, "button", "horizontal")}>
                {points.map((p, i) => {
                  const h = heights[i];
                  const on = i === chosen;
                  return (
                    <button
                      key={p.month}
                      type="button"
                      className={styles.barSlot}
                      aria-label={billPointCaption(p)}
                      aria-pressed={on}
                      tabIndex={on ? 0 : -1}
                      onClick={() => setSelected(i)}
                      onFocus={() => setSelected(i)}
                    >
                      {h === null || h === undefined ? (
                        <span className={styles.noAmount} />
                      ) : (
                        <span className={`${styles.bar} ${on ? styles.barOn : ""}`} style={{ "--h": h } as CSSProperties} />
                      )}
                    </button>
                  );
                })}
              </div>
              <div className={styles.axis} aria-hidden="true">
                {points.map((p) => (
                  <span key={p.month}>{billMonthLetter(p.month)}</span>
                ))}
              </div>
            </div>
            {stats ? (
              <dl className={styles.stats}>
                <div className={styles.stat}>
                  <dt>{BILLS.average}</dt>
                  <dd className="num">{stats.average}</dd>
                </div>
                <div className={styles.stat}>
                  <dt>{BILLS.high}</dt>
                  <dd className="num">{stats.high}</dd>
                </div>
                <div className={styles.stat}>
                  <dt>{BILLS.low}</dt>
                  <dd className="num">{stats.low}</dd>
                </div>
              </dl>
            ) : null}
          </>
        )}
        {/* Bills fill in from their label's transactions; withholding is set by hand above. */}
        {withholding ? null : (
          <>
            <ListCard>
              <NavigationRow title={BILLS.label} icon="Tag" trailing={card.labelName ?? BILLS.noLabel} onClick={() => setPicking(true)} />
            </ListCard>
            <p className={styles.small}>{BILLS.labelHelp}</p>
            <LabelPicker card={card} open={picking} onClose={() => setPicking(false)} />
          </>
        )}
      </div>
    </Sheet>
  );
}

function LabelPicker({ card, open, onClose }: { card: BillCard; open: boolean; onClose: () => void }) {
  const labels = useLabels();
  const setLabel = useSetBillLabel();
  const toast = useToast();
  const sorted = [...(labels.data ?? [])].sort((a, b) => a.name.toLowerCase().localeCompare(b.name.toLowerCase()));
  // The card's label shows even before the label list has it.
  const options = card.labelId && card.labelName && !sorted.some((l) => l.id === card.labelId) ? [{ id: card.labelId, name: card.labelName }, ...sorted] : sorted;
  const pick = async (label: { id: string; name: string } | null) => {
    onClose();
    if ((label?.id ?? null) === card.labelId) return;
    const r = await setLabel(card.typeId, label);
    if (!r.ok) toast.show({ message: r.error.message });
  };
  return (
    <Sheet open={open} onOpenChange={(o) => (o ? undefined : onClose())} title={BILLS.labelFor(card.name)}>
      {labels.error && !labels.data ? <p className={styles.small}>{labels.error.readMessage}</p> : null}
      <OptionGroup label={BILLS.labelFor(card.name)}>
        <OptionRow title={BILLS.noLabel} selected={card.labelId === null} onSelect={() => void pick(null)} />
        {options.map((l) => (
          <OptionRow key={l.id} title={l.name} selected={l.id === card.labelId} onSelect={() => void pick(l)} />
        ))}
      </OptionGroup>
    </Sheet>
  );
}
