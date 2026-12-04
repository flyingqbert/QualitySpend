import type { CSSProperties } from "react";
import { ListCard } from "./Card";
import styles from "./Skeleton.module.css";

export interface SkeletonBlockProps {
  /** CSS width; omit to fill the row. */
  width?: CSSProperties["width"];
  height: CSSProperties["height"];
  /** Hairline-toned (true) or ground-toned. */
  strong?: boolean;
  shape?: "pill" | "control";
}

/** One placeholder bar or block (decorative). Put it inside something labelled "Loading". */
export function SkeletonBlock({ width, height, strong = true, shape = "pill" }: SkeletonBlockProps) {
  return (
    <span
      aria-hidden="true"
      className={[styles.block, strong ? styles.strong : styles.soft, shape === "control" && styles.control].filter(Boolean).join(" ")}
      style={{ width: width ?? "100%", height }}
    />
  );
}

/** Twin of SkeletonList: rows shaped like transaction rows, for a list's first load. */
export function SkeletonList({ rows = 5, label = "Loading" }: { rows?: number; label?: string }) {
  return (
    <div role="status" aria-label={label} className={styles.pulse}>
      <ListCard>
        {Array.from({ length: rows }, (_, i) => (
          <div key={i} className={styles.row}>
            <div className={styles.lines}>
              <SkeletonBlock width={i % 2 === 0 ? "8.75rem" : "6.5rem"} height="0.75rem" />
              <SkeletonBlock width="5rem" height="1.125rem" strong={false} />
            </div>
            <SkeletonBlock width="3.5rem" height="0.75rem" />
          </div>
        ))}
      </ListCard>
    </div>
  );
}
