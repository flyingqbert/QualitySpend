import type { ReactNode, TableHTMLAttributes } from "react";
import { Icon } from "../icons/Icon";
import styles from "./DataTable.module.css";

/** Web-only table (PLAN §2): a real `<table>` in a card, sticky header, 14px text, hairline rows. */
export function DataTable({ children, className, ...rest }: TableHTMLAttributes<HTMLTableElement> & { children: ReactNode }) {
  return (
    <div className={styles.wrap}>
      <table className={[styles.table, className].filter(Boolean).join(" ")} {...rest}>
        {children}
      </table>
    </div>
  );
}

export interface SortHeaderProps {
  label: string;
  /** This column is the sort. */
  active: boolean;
  direction: "asc" | "desc";
  onSort: () => void;
  align?: "start" | "end";
  className?: string;
}

/** A sortable column header: a button inside the `th`, which carries `aria-sort`. */
export function SortHeader({ label, active, direction, onSort, align = "start", className }: SortHeaderProps) {
  return (
    <th
      scope="col"
      aria-sort={active ? (direction === "asc" ? "ascending" : "descending") : "none"}
      className={[align === "end" && styles.end, className].filter(Boolean).join(" ")}
    >
      <button type="button" className={`${styles.sort} hit ${active ? styles.sortActive : ""}`} onClick={onSort}>
        {label}
        <Icon name={active && direction === "asc" ? "ChevronUp" : "ChevronDown"} size={14} className={active ? undefined : styles.sortIdle} />
      </button>
    </th>
  );
}

export const dataTableStyles = styles;
