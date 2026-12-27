"use client";

import { useId } from "react";
import type { TotalBudgetDisplay } from "@/display";
import { BudgetProgressBar, Card, OverByText } from "@/ui";
import { BUDGETS } from "./strings";
import styles from "./BudgetsScreen.module.css";

/**
 * Budgets › Spending, first under the month switcher: every category budget added up for the month
 * (design/total-budget/plan.md §2a; Android TotalBudgetCard.kt). Not interactive: the rows below are the drill-down.
 * The amounts and caption are read as one sentence ([TotalBudgetDisplay.accessibilityText]); every word is `totalBudget`'s.
 */
export function TotalBudgetCard({ t }: { t: TotalBudgetDisplay }) {
  const headingId = useId();
  return (
    <Card as="section" aria-labelledby={headingId} className={styles.totalCard}>
      <h2 id={headingId} className={styles.eyebrow}>
        {BUDGETS.totalTitle}
      </h2>
      <BudgetProgressBar percent={t.fill} over={t.over} size="large" label={t.barLabel} valueText={t.barState} />
      <div>
        <p className="visually-hidden">{t.accessibilityText}</p>
        <div aria-hidden="true" className={styles.totalText}>
          <p className={styles.totalLine}>
            <span className="num">
              <span className={styles.strong}>{t.spentText}</span> <span className={styles.muted}>{t.ofText}</span>
            </span>
            {t.over ? <OverByText>{t.leftText}</OverByText> : <span className={`${styles.muted} num`}>{t.leftText}</span>}
          </p>
          {/* A text node: a category name with %, $ or & shows as stored. */}
          <p className={styles.caption}>{t.caption}</p>
        </div>
      </div>
    </Card>
  );
}
