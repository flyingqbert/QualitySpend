import Link from "next/link";
import { Icon } from "../icons/Icon";
import { OverByText } from "./Status";
import { RollsOverChip } from "./Chips";
import styles from "./Progress.module.css";

export interface BudgetProgressBarProps {
  /** The server's percent, uncapped (111 draws full). */
  percent: number;
  over?: boolean;
  /** A paused savings goal: muted fill (always with "Paused" and its icon, never color alone). */
  muted?: boolean;
  /** "November budget", "Couch goal". Omit (with [hidden]) when the row already says it all. */
  label?: string;
  /** "78% of budget used, $615.63 left": what a screen reader hears (Android's stateDescription). */
  valueText?: string;
  /** Decorative: the surrounding row is read as one sentence. */
  hidden?: boolean;
  /** "large" = the Spent card's 10px bar; rows are 6px. */
  size?: "row" | "large";
}

/**
 * Twin of BudgetProgressBar: accent fill when under, warning fill (full) when over, muted when paused. A `meter`
 * whose value is capped at 100, with [valueText] carrying the real meaning ("Over by $39.40, 111% of budget").
 */
export function BudgetProgressBar({ percent, over = false, muted = false, label, valueText, hidden = false, size = "row" }: BudgetProgressBarProps) {
  const fill = over ? 100 : Math.min(100, Math.max(0, percent));
  const tone = over ? styles.over : muted ? styles.muted : styles.under;
  return (
    <span
      className={`${styles.track} ${size === "large" ? styles.large : ""}`}
      role={hidden ? undefined : "meter"}
      aria-hidden={hidden || undefined}
      aria-label={hidden ? undefined : label}
      aria-valuemin={hidden ? undefined : 0}
      aria-valuemax={hidden ? undefined : 100}
      aria-valuenow={hidden ? undefined : fill}
      aria-valuetext={hidden ? undefined : valueText}
    >
      {fill > 0 ? <span className={`${styles.fill} ${tone}`} style={{ width: `${fill}%` }} /> : null}
    </span>
  );
}

/** Already-worded text for one budget or goal row (from `src/display`: `budgetLineDisplay`, `goalRowDisplay`). */
export interface BudgetRowModel {
  name: string;
  /** "$389.40". */
  spentText: string;
  /** "of $350"; null for a category without a budget (the row is the name and amount, no bar). */
  ofText: string | null;
  /** "$157.82 left", "Over by $39.40", "Goal reached". */
  statusText: string;
  over: boolean;
  /** Uncapped, e.g. 111; null without a budget. */
  percent: number | null;
  /** The row's one accessible sentence: "Dining out, $389.40 of $350, over by $39.40, 111% of budget". */
  accessibilityText: string;
  rollsOver?: boolean;
  /** A savings goal that's reached: the status shows with a check, in accent. */
  done?: boolean;
  /** A savings goal with "Pause saving" on: a pause icon, the bar muted. */
  paused?: boolean;
  /**
   * Budgets: the square tying the row to its spending bar piece (the server's `colorSlot`; null = gray "Other").
   * Undefined = no square (Overview, goals).
   */
  swatchSlot?: number | null;
  /** A row without a budget: the line under its name ("Track only · no budget"). */
  caption?: string;
}

/**
 * Twin of CategorySwatch: the 10px square tying a Budgets row (or a table row) to its piece of the spending bar,
 * series color 1–10 for the server's `colorSlot` 0–9, gray for "Other". Decorative: the row says the name.
 */
export function CategorySwatch({ slot }: { slot: number | null }) {
  const color = slot !== null && slot >= 0 && slot < 10 ? `var(--series-${slot + 1})` : "var(--series-other)";
  return <span className={styles.swatch} style={{ background: color }} aria-hidden="true" />;
}

export interface BudgetProgressRowProps {
  model: BudgetRowModel;
  /** Where the row goes (that category's transactions, the goal): the whole row is one link with a chevron. */
  href?: string;
  /** Opens something on this screen (a goal's panel): the whole row is one button with a chevron. */
  onClick?: () => void;
  /** The row whose panel is open (`aria-current`). */
  current?: boolean;
  showRollover?: boolean;
}

/**
 * Twin of BudgetProgressRow: name (+ "Rolls over"), "$742.18 of $900", the bar and "$157.82 left" / "Over by $39.40".
 * One accessible name per row. Stacks name / amounts / bar / status when its container is narrow (a phone at 150% text,
 * a desktop column), so nothing clips. A category without a budget is just the name and the amount.
 */
export function BudgetProgressRow({ model: m, href, onClick, current, showRollover = true }: BudgetProgressRowProps) {
  const swatch = m.swatchSlot !== undefined ? <CategorySwatch slot={m.swatchSlot} /> : null;
  const body =
    m.ofText === null || m.percent === null ? (
      <span className={styles.spentOnly}>
        {swatch}
        {m.caption ? (
          <span className={styles.nameStack}>
            <span className={styles.name}>{m.name}</span>
            <span className={styles.caption}>{m.caption}</span>
          </span>
        ) : (
          <span className={styles.name}>{m.name}</span>
        )}
        <span className={`${styles.spentOnlyAmount} num`}>{m.spentText}</span>
      </span>
    ) : (
      <span className={styles.body}>
        <span className={styles.top}>
          <span className={styles.nameWrap}>
            {swatch}
            <span className={styles.name}>{m.name}</span>
            {showRollover && m.rollsOver ? <RollsOverChip /> : null}
          </span>
          <span className={`${styles.amounts} num`}>
            <strong>{m.spentText}</strong> <span className={styles.of}>{m.ofText}</span>
          </span>
        </span>
        <span className={styles.bottom}>
          <BudgetProgressBar percent={m.percent} over={m.over} muted={m.paused} hidden />
          <span className={styles.status}>
            {m.over ? (
              <OverByText>{m.statusText}</OverByText>
            ) : m.paused ? (
              <span className={styles.statusIcon}>
                <Icon name="Pause" size={14} />
                {m.statusText}
              </span>
            ) : m.done ? (
              <span className={`${styles.statusIcon} ${styles.done}`}>
                <Icon name="Check" size={14} />
                {m.statusText}
              </span>
            ) : (
              <span className="num">{m.statusText}</span>
            )}
          </span>
        </span>
      </span>
    );
  if (href) {
    return (
      <div className={styles.container}>
        <Link href={href} className={`${styles.row} ${styles.link}`} aria-label={m.accessibilityText}>
          {body}
          <Icon name="ChevronRight" size={16} className={styles.chevron} />
        </Link>
      </div>
    );
  }
  if (onClick) {
    return (
      <div className={styles.container}>
        <button type="button" onClick={onClick} className={`${styles.row} ${styles.link} ${styles.button}`} aria-label={m.accessibilityText} aria-current={current || undefined}>
          {body}
          <Icon name="ChevronRight" size={16} className={styles.chevron} />
        </button>
      </div>
    );
  }
  return (
    <div className={styles.container}>
      <div className={styles.row} role="group" aria-label={m.accessibilityText}>
        {body}
      </div>
    </div>
  );
}
