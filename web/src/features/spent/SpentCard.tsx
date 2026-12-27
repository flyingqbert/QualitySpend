"use client";

import type { ReactNode } from "react";
import type { SpendingChartDisplay } from "@/display";
import { BudgetProgressBar, Card, OverByText } from "@/ui";
import { GraphPicker, SpentGraph } from "./SpentGraph";
import { useSpendingGraph } from "./spendingGraph";
import styles from "./Spent.module.css";

export interface SpentCardProps {
  /** The heading's id (the card's name). */
  id: string;
  /** "Spent in November". */
  heading: string;
  /** "2 days left". */
  daysLeft?: string | null;
  /** "$2,219.36". */
  amount: string;
  /** Beside the amount: "total, incl. $34.99 uncategorized", "of $350". */
  caption?: string | null;
  /** The month's graph; null = nothing to draw, so no gear either. */
  chart?: SpendingChartDisplay | null;
  /** What the graph is of: another one starts without the last one's scrubbed day. */
  chartKey?: string;
  /** The budget's bar, what's under it on the left, and its status on the right; null = none set. Only a category's month passes it (Overview's total budget moved to Budgets › Spending). */
  budget?: { percent: number; over: boolean; barLabel: string; barState: string; line: ReactNode; status: string } | null;
  children?: ReactNode;
}

/** The Spent card (Overview; a category's month; the year's total): the amount, its graph and gear, and on a category's month how its budget stands. */
export function SpentCard({ id, heading, daysLeft, amount, caption, chart, chartKey, budget, children }: SpentCardProps) {
  const graph = useSpendingGraph();
  return (
    <Card as="section" className={styles.spent} aria-labelledby={id}>
      <div className={styles.spentTop}>
        <div className={styles.spentHead}>
          <h2 id={id} className={styles.eyebrow}>
            {heading}
          </h2>
          {daysLeft ? <span className={styles.caption}>{daysLeft}</span> : null}
        </div>
        {/* "No graph" keeps the gear, so a graph can come back. */}
        {chart ? <GraphPicker graph={graph} /> : null}
      </div>
      <p className={styles.hero}>
        <span className={`${styles.heroAmount} num`}>{amount}</span> {caption ? <span className={styles.caption}>{caption}</span> : null}
      </p>
      {chart && graph !== "none" ? <SpentGraph key={`${chartKey}-${graph}`} chart={chart} graph={graph} /> : null}
      {budget ? (
        <>
          <BudgetProgressBar percent={budget.percent} over={budget.over} size="large" label={budget.barLabel} valueText={budget.barState} />
          <p className={styles.budgetLine}>
            <span className="num">{budget.line}</span>
            {budget.over ? <OverByText>{budget.status}</OverByText> : <span className={`${styles.muted} num`}>{budget.status}</span>}
          </p>
        </>
      ) : null}
      {children}
    </Card>
  );
}
