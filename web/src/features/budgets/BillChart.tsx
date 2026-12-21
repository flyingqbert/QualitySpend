"use client";

import { useState, type CSSProperties } from "react";
import type { BillHistory } from "@/data/bills";
import { billBarHeights, billCardDividers, billContinuesLine, billEarlierCardsLine, billHasAmounts, billMonthLetter, billPayeeChanges, billPointCaption, billSpokenCaption, billStats } from "@/display";
import { CaptionStepper, moveFocus } from "@/ui";
import { BILLS } from "./strings";
import styles from "./Bills.module.css";

/**
 * A card's last 12 months: bars (dashed: no amount that month), the chosen month's caption, average / high / low, and
 * where an older card's months come from. A hairline marks where an older card's months end; the caption says it in words.
 */
export function BillChart({ history, cardName }: { history: BillHistory; cardName: string }) {
  const [selected, setSelected] = useState<number | null>(null);
  const { points } = history;
  const lines = [billEarlierCardsLine(points), billContinuesLine(history, cardName)].filter((l) => l !== null);
  const notes = lines.map((l) => (
    <p key={l} className={styles.small}>
      {l}
    </p>
  ));
  if (!billHasAmounts(points)) {
    return (
      <>
        <p className={styles.small}>{BILLS.noAmounts}</p>
        {notes}
      </>
    );
  }
  const chosen = selected ?? points.length - 1;
  const stats = billStats(history);
  const heights = billBarHeights(points);
  const changes = billPayeeChanges(points);
  const dividers = billCardDividers(points);
  const half = points.length / 2;
  // A track for each month and one for the space after it, which is wider where a line goes.
  const columns = points.map((_, i) => (i === points.length - 1 ? "minmax(0, 1fr)" : `minmax(0, 1fr) ${dividers.includes(i) ? "9px" : "4px"}`)).join(" ");
  const at = (i: number): CSSProperties => ({ gridColumn: 2 * i + 1 });
  return (
    <>
      {/* Touch: the bars are a twelfth of the sheet each, so the month also steps with 48px buttons. */}
      <CaptionStepper
        caption={
          <p className={`${styles.chartCaption} num`} aria-live="polite">
            {points[chosen] ? (
              <>
                <span aria-hidden="true">{billPointCaption(points[chosen])}</span>
                <span className="visually-hidden">{billSpokenCaption(points, chosen, cardName)}</span>
              </>
            ) : null}
          </p>
        }
        prevLabel={BILLS.previousMonth}
        nextLabel={BILLS.nextMonth}
        prevDisabled={chosen <= 0}
        nextDisabled={chosen >= points.length - 1}
        onPrev={() => setSelected(chosen - 1)}
        onNext={() => setSelected(chosen + 1)}
      />
      <div className={styles.chart} style={{ "--months": columns } as CSSProperties}>
        {changes.size ? (
          <div className={styles.changes} aria-hidden="true">
            {points.map((p, i) => (
              <span key={p.month} style={at(i)} className={i >= half ? styles.changeEnd : styles.changeStart}>
                {changes.get(i)?.split("→ ")[1] ?? ""}
              </span>
            ))}
          </div>
        ) : null}
        <div className={styles.plot}>
          <div role="group" aria-label={BILLS.chart(cardName)} className={styles.bars} onKeyDown={(e) => moveFocus(e, "button", "horizontal")}>
            {points.map((p, i) => {
              const h = heights[i];
              const on = i === chosen;
              return (
                <button
                  key={p.month}
                  type="button"
                  style={at(i)}
                  className={styles.barSlot}
                  aria-label={billSpokenCaption(points, i, cardName)}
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
            {points.map((p, i) => (
              <span key={p.month} style={at(i)}>
                {billMonthLetter(p.month)}
              </span>
            ))}
          </div>
          {dividers.length ? (
            <div className={styles.dividers} aria-hidden="true" data-testid="card-dividers">
              {dividers.map((i) => (
                <span key={i} style={{ gridColumn: 2 * i + 2 }} />
              ))}
            </div>
          ) : null}
        </div>
      </div>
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
      {notes}
    </>
  );
}
