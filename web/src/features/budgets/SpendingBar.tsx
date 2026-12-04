"use client";

import { useId, useState, type CSSProperties } from "react";
import type { SpendSegment } from "@/display";
import { Button, CaptionStepper, Card, CategorySwatch, Sheet } from "@/ui";
import { BUDGETS } from "./strings";
import styles from "./BudgetsScreen.module.css";

export interface SpendingBarProps {
  /** "$2,184.37": everything spent in categories this month (the bar's whole). */
  spentText: string;
  /** "November 2026". */
  monthTitle: string;
  segments: readonly SpendSegment[];
  /** The selected piece's key (a category id or "other"), or null. */
  selected: string | null;
  onSelect: (key: string | null) => void;
}

/**
 * Android's SpendingBar (wireframe 5): the month's spending as one bar, most spent first, in the server's series
 * colors (the only place besides Retirement they're used). Each piece is a button named by its sentence ("Groceries ·
 * $742.18 · 34% of spending"); selecting one keeps its rows and fades the rest, selecting it again clears. Hovering or
 * focusing a piece names it in the caption. "Show as table" is the bar as a table (the screen reader and keyboard
 * alternative); "About the colors" explains why colors stay put.
 */
export function SpendingBar({ spentText, monthTitle, segments, selected, onSelect }: SpendingBarProps) {
  const [peek, setPeek] = useState<string | null>(null);
  const [table, setTable] = useState(false);
  const [about, setAbout] = useState(false);
  const tableId = useId();
  const headingId = useId();
  const named = segments.find((s) => s.key === (peek ?? selected));
  const index = segments.findIndex((s) => s.key === selected);
  // What a step selected, for screen readers (the caption is hidden from them).
  const [stepped, setStepped] = useState("");
  const step = (by: 1 | -1) => {
    const next = segments[index + by];
    if (!next) return;
    onSelect(next.key);
    setStepped(next.text);
  };
  return (
    <Card as="section" aria-labelledby={headingId} className={styles.barCard}>
      <h2 id={headingId} className="visually-hidden">
        {BUDGETS.barLabel}
      </h2>
      <p className={styles.barHead}>
        <span className={`${styles.barTotal} num`}>{spentText}</span> <span className={styles.caption}>{BUDGETS.spentIn(monthTitle)}</span>
      </p>
      <div role="group" aria-label={BUDGETS.barLabel} className={styles.bar} onMouseLeave={() => setPeek(null)}>
        {segments.map((s, i) => (
          <button
            key={s.key}
            type="button"
            className={[styles.piece, i === 0 && styles.pieceFirst, i === segments.length - 1 && styles.pieceLast, selected !== null && selected !== s.key && styles.faded]
              .filter(Boolean)
              .join(" ")}
            style={{ flexGrow: s.share, "--piece": seriesColor(s.colorSlot) } as CSSProperties}
            aria-label={BUDGETS.barFind(s.text)}
            aria-pressed={selected === s.key}
            onClick={() => onSelect(selected === s.key ? null : s.key)}
            onMouseEnter={() => setPeek(s.key)}
            onFocus={() => setPeek(s.key)}
            onBlur={() => setPeek(null)}
          />
        ))}
      </div>
      {/*
        The buttons carry the names; the caption is for sighted mouse and keyboard users. Touch: a small category's piece
        is narrower than a finger (seven 48px targets don't fit a phone's bar), so the selection also steps with 48px
        buttons, which say what they selected.
      */}
      <CaptionStepper
        caption={
          <p className={`${styles.caption} ${named ? styles.captionOn : ""} num`} aria-hidden="true">
            {named?.text ?? BUDGETS.barHint}
          </p>
        }
        prevLabel={BUDGETS.previousPiece}
        nextLabel={BUDGETS.nextPiece}
        prevDisabled={index <= 0}
        nextDisabled={index >= segments.length - 1}
        onPrev={() => step(-1)}
        onNext={() => step(1)}
      />
      <p role="status" className="visually-hidden">
        {stepped}
      </p>
      <div className={styles.barActions}>
        <Button variant="text" size="small" aria-expanded={table} aria-controls={tableId} onClick={() => setTable((t) => !t)} className={styles.pullLeft}>
          {table ? BUDGETS.hideTable : BUDGETS.showTable}
        </Button>
        <Button variant="text" size="small" muted onClick={() => setAbout(true)}>
          {BUDGETS.colorsTitle}
        </Button>
      </div>
      <div id={tableId} hidden={!table}>
        {table ? (
          <table className={styles.shareTable}>
            <caption className="visually-hidden">{`${BUDGETS.barLabel}, ${monthTitle}`}</caption>
            <thead>
              <tr>
                <th scope="col">{BUDGETS.tableCategory}</th>
                <th scope="col" className={styles.end}>
                  {BUDGETS.tableSpent}
                </th>
                <th scope="col" className={styles.end}>
                  {BUDGETS.tableShare}
                </th>
              </tr>
            </thead>
            <tbody>
              {segments.map((s) => (
                <tr key={s.key}>
                  <th scope="row">
                    <span className={styles.nameCell}>
                      <CategorySwatch slot={s.colorSlot} />
                      <span>
                        {s.name}
                        {s.countText ? <span className={styles.caption}> · {s.countText}</span> : null}
                      </span>
                    </span>
                  </th>
                  <td className={`${styles.end} num`}>{s.amountText}</td>
                  <td className={`${styles.end} num`}>{s.percentText}</td>
                </tr>
              ))}
            </tbody>
          </table>
        ) : null}
      </div>
      <Sheet open={about} onOpenChange={setAbout} title={BUDGETS.colorsTitle}>
        <div className={styles.about}>
          <p>{BUDGETS.colorsBody}</p>
          <p className={styles.muted}>{BUDGETS.colorsOther}</p>
        </div>
      </Sheet>
    </Card>
  );
}

/** The server's `colorSlot` 0–5 → series 1–6; null (or anything else) → gray "Other". */
export const seriesColor = (slot: number | null) => (slot !== null && slot >= 0 && slot < 6 ? `var(--series-${slot + 1})` : "var(--series-other)");
