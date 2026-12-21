"use client";

import { billAccessibilityText, billAmountText, billQuiet, billSubtitle, type BillCardLike } from "@/display";
import { Button, Card, Icon, IconButton } from "@/ui";
import { BILLS } from "./strings";
import styles from "./Bills.module.css";

/** Marks where the screen may send focus (`focusPlace` in Bills.tsx). */
export type Place = "suggested" | "add-bill" | "add-withholding" | `card:${string}` | `add:${string}` | `hide:${string}`;

/** A `data-place`, checked. */
export const at = (place: Place): Place => place;

/** A card's words: its name, amount and second line, with a check once paid. */
export function BillCardFace({ card }: { card: BillCardLike }) {
  const paid = card.paid && card.amountCents !== null && card.kind === "bill";
  return (
    <>
      <span className={styles.cardName}>{card.name}</span>
      <span className={`${styles.cardAmount} num ${billQuiet(card) ? styles.quiet : ""}`}>{billAmountText(card)}</span>
      <span className={styles.cardFoot}>
        <span className={styles.cardPayee}>{billSubtitle(card) ?? ""}</span>
        {paid ? <Icon name="Check" size={14} className={styles.paid} /> : null}
      </span>
    </>
  );
}

/** A bill or withholding card; opens its sheet. */
export function BillCardButton({ card, place, onOpen }: { card: BillCardLike; place: Place; onOpen: () => void }) {
  return (
    <button type="button" data-place={place} className={`${styles.card} ${styles.cardButton}`} aria-label={billAccessibilityText(card)} aria-haspopup="dialog" title={BILLS.open(card.name)} onClick={onOpen}>
      <BillCardFace card={card} />
    </button>
  );
}

/** A suggested bill: dashed, with Add and ×. */
export function SuggestedBillCard({ suggestion, onAdd, onHide }: { suggestion: { key: string; name: string }; onAdd?: () => void; onHide?: () => void }) {
  const { key, name } = suggestion;
  return (
    <Card dashed padding="none" className={styles.suggestion}>
      <div className={styles.suggestionTop}>
        <span className={styles.cardName}>{name}</span>
        <IconButton icon="Close" tone="muted" label={BILLS.hideSuggestion(name)} data-place={at(`hide:${key}`)} onClick={onHide} />
      </div>
      <Button size="small" icon="Plus" muted aria-label={BILLS.addSuggestion(name)} data-place={at(`add:${key}`)} onClick={onAdd}>
        {BILLS.add}
      </Button>
    </Card>
  );
}

/** Balance before − Bills − Withholding = Left. [label]: its name as a region (none in the walkthrough's picture). */
export function MonthMath({ label, balanceBefore, bills, withholding, left, leftNegative = false }: { label?: string; balanceBefore: string; bills: string | null; withholding: string | null; left: string; leftNegative?: boolean }) {
  const row = (name: string, amount: string | null) => (
    <div className={styles.mathRow}>
      <dt>{name}</dt>
      <dd className="num">{amount}</dd>
    </div>
  );
  return (
    <Card as={label ? "section" : "div"} aria-label={label} className={styles.math}>
      <dl className={styles.mathList}>
        {row(BILLS.balanceBefore, balanceBefore)}
        {row(BILLS.minusBills, bills)}
        {row(BILLS.minusWithholding, withholding)}
        <div className={`${styles.mathRow} ${styles.leftRow}`}>
          <dt>{BILLS.left}</dt>
          <dd className={`num ${leftNegative ? styles.negative : ""}`}>
            {/* Below $0: warning color with its icon (never color alone), as Android. */}
            {leftNegative ? <Icon name="Warning" size={16} /> : null}
            {left}
          </dd>
        </div>
      </dl>
    </Card>
  );
}
