"use client";

import type { ReactNode } from "react";
import { BILLS_GUIDE, BILLS_GUIDE_EXAMPLE as EXAMPLE, BILLS_GUIDE_TITLE, type BillCardLike } from "@/display";
import { Icon, ListCard, TransactionRow } from "@/ui";
import { GuideSheet } from "@/ui/components/GuideSheet";
import { BillCardFace, MonthMath, SuggestedBillCard } from "./BillCards";
import styles from "./Bills.module.css";

/** "How to use Bills": add a card, a label fills it in, type an amount meanwhile, see what's left. */
export function BillsGuide({ onClose, onCloseAutoFocus }: { onClose: () => void; onCloseAutoFocus?: (event: Event) => void }) {
  return <GuideSheet title={BILLS_GUIDE_TITLE} pages={BILLS_GUIDE.map((p, i) => ({ ...p, picture: PICTURES[i]! }))} onClose={onClose} onCloseAutoFocus={onCloseAutoFocus} />;
}

/** One per page of [BILLS_GUIDE]. */
const PICTURES: readonly ((large: boolean) => ReactNode)[] = [
  (large) => <BeforeAfter large={large} before={<SuggestedBillCard suggestion={EXAMPLE.suggestion} />} after={<ExampleCard card={EXAMPLE.added} />} />,
  (large) => (
    <div className={styles.pictureStack}>
      <ListCard as="ul" className={styles.pictureRow}>
        <TransactionRow
          model={{
            id: "example", merchant: EXAMPLE.payee, amount: EXAMPLE.amount, category: EXAMPLE.category, uncategorized: false, pending: false, needsReview: false,
            splitCategories: null, splitCount: 0, labels: [EXAMPLE.label], paidFrom: null, note: null, accessibleName: EXAMPLE.payee,
          }}
        />
      </ListCard>
      <Arrow down />
      <div className={large ? styles.pictureWide : styles.pictureNarrow}>
        <ExampleCard card={EXAMPLE.filledIn} />
      </div>
    </div>
  ),
  (large) => <BeforeAfter large={large} before={<ExampleCard caption={EXAMPLE.typedCaption} card={EXAMPLE.typed} />} after={<ExampleCard caption={EXAMPLE.postedCaption} card={EXAMPLE.posted} />} />,
  () => <MonthMath balanceBefore={EXAMPLE.balanceBefore} bills={EXAMPLE.bills} withholding={EXAMPLE.withholding} left={EXAMPLE.left} />,
];

/** A bill card as a picture (also Getting started's page 4). */
export function ExampleCard({ card, caption }: { card: BillCardLike; caption?: string }) {
  return (
    <div className={styles.example}>
      {caption ? <span className={styles.exampleCaption}>{caption}</span> : null}
      <div className={styles.card}>
        <BillCardFace card={card} />
      </div>
    </div>
  );
}

/** The pictures' arrow, pointing down at large text. */
export const Arrow = ({ down }: { down: boolean }) => <Icon name="ArrowRight" size={20} className={`${styles.arrow} ${down ? styles.arrowDown : ""}`} />;

/** Two things with an arrow from one to the other: side by side, or stacked at large text (also Getting started). */
export function BeforeAfter({ large, before, after }: { large: boolean; before: ReactNode; after: ReactNode }) {
  return (
    <div className={large ? styles.pictureStack : styles.pictureSides}>
      <div>{before}</div>
      <Arrow down={large} />
      <div>{after}</div>
    </div>
  );
}
