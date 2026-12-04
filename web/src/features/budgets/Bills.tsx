"use client";

import { useId, useState, type CSSProperties } from "react";
import { useBillHistory, useBills, useSetBillLabel, type BillCard } from "@/data/bills";
import { useLabels } from "@/data/transactions";
import {
  billAccessibilityText,
  billAmountText,
  billBarHeights,
  billMonthLetter,
  billPayeeChanges,
  billPointCaption,
  billQuiet,
  billStats,
  billSubtitle,
  billTotals,
} from "@/display";
import { CaptionStepper, Card, EmptyState, ErrorState, Icon, InlineErrorBanner, ListCard, moveFocus, NavigationRow, OptionGroup, OptionRow, Sheet, SkeletonList, useToast } from "@/ui";
import { BILLS } from "./strings";
import styles from "./Bills.module.css";

/**
 * Budgets › Bills (`?view=bills`; Android `BillsContent`): the month's bill cards in their fixed places, then
 * withholding, each section with the server's total, and the month's math (Balance before − Bills − Withholding = Left)
 * when the month has a balance. A card opens its 12-month chart with the server's average / high / low, and (for a
 * bill) the label whose posted transactions fill it in. Typing amounts and the balance stay on Android for now.
 */
export function Bills({ month }: { month: string }) {
  const bills = useBills(month);
  const [open, setOpen] = useState<string | null>(null);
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
  return (
    <div className={styles.bills} aria-busy={bills.isPlaceholderData || undefined}>
      {bills.error ? <InlineErrorBanner message={bills.error.readMessage} onRetry={() => void bills.refetch()} /> : null}
      <p className={styles.small}>{BILLS.appNote}</p>
      {data.cards.length === 0 ? (
        <EmptyState icon="Calendar" title={BILLS.emptyTitle} body={BILLS.emptyBody} />
      ) : (
        <>
          {billCards.length ? <CardSection title={BILLS.section} total={totals.billsTotalText} cards={billCards} onOpen={setOpen} /> : null}
          {withholding.length ? <CardSection title={BILLS.withholding} total={totals.withholdingTotalText} cards={withholding} onOpen={setOpen} /> : null}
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
      {openCard ? <BillSheet key={`${month}:${openCard.typeId}`} card={openCard} month={data.month} onClose={() => setOpen(null)} /> : null}
    </div>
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
function BillSheet({ card, month, onClose }: { card: BillCard; month: string; onClose: () => void }) {
  const history = useBillHistory(card.typeId, month);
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
        {/* Bills fill in from their label's transactions; withholding is set by hand (on Android for now). */}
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
