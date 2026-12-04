import { useId, type HTMLAttributes, type ReactNode } from "react";
import styles from "./Card.module.css";

export interface CardProps extends Omit<HTMLAttributes<HTMLElement>, "title"> {
  as?: "div" | "section" | "article";
  /** A card title, rendered as an h2 (PLAN §5: card titles are h2). */
  title?: ReactNode;
  /** Trailing content on the title row (a text button, a count). */
  titleAction?: ReactNode;
  /** Placeholder / "example state" cards: dashed muted border. */
  dashed?: boolean;
  padding?: "none" | "normal";
}

/** Twin of QsCard: surface fill, 1px hairline, 12px radius, no shadow. */
export function Card({ as: Tag = "div", title, titleAction, dashed, padding = "normal", className, children, ...rest }: CardProps) {
  const titleId = useId();
  return (
    <Tag
      className={[styles.card, dashed && styles.dashed, padding === "normal" && styles.padded, className].filter(Boolean).join(" ")}
      aria-labelledby={Tag === "section" && title ? titleId : undefined}
      {...rest}
    >
      {title || titleAction ? (
        <div className={styles.titleRow}>
          {title ? (
            <h2 id={titleId} className={styles.title}>
              {title}
            </h2>
          ) : null}
          {titleAction}
        </div>
      ) : null}
      {children}
    </Tag>
  );
}

export interface ListCardProps extends HTMLAttributes<HTMLElement> {
  /** `ul` when the children are `li` rows (lists of things); `div` for settings-style groups. */
  as?: "div" | "ul";
}

/** Twin of QsListCard: a card of rows with a hairline between rows (none after the last). */
export function ListCard({ as: Tag = "div", className, children, ...rest }: ListCardProps) {
  return (
    <Tag className={[styles.card, styles.list, className].filter(Boolean).join(" ")} {...rest}>
      {children}
    </Tag>
  );
}
