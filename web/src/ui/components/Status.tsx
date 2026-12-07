import type { ReactNode } from "react";
import { Icon } from "../icons/Icon";
import styles from "./Status.module.css";

/** Twin of OverByText: "Over by $39.40" with the warning icon, in warning color. Never color alone. */
export function OverByText({ children, strong = true }: { children: ReactNode; strong?: boolean }) {
  return (
    <span className={`${styles.over} ${strong ? styles.strong : ""}`}>
      <Icon name="Warning" size={14} className={styles.icon} />
      <span className="num">{children}</span>
    </span>
  );
}

export type ConnectionState = "connected" | "needs_reauth";

/**
 * Twin of ConnectionStatusText: "Connected · synced 2 min ago" (success, check) or "Needs re-auth" (warning, warning
 * icon). Icon + words, never color alone. [compact] is the caption size used in rows. [label] replaces the state's
 * words, keeping its icon and color (the banks summary's "1 of 3 needs attention").
 */
export function ConnectionStatusText({
  state,
  detail,
  compact = false,
  label: words,
}: {
  state: ConnectionState;
  detail?: string | null;
  compact?: boolean;
  label?: string;
}) {
  const reauth = state === "needs_reauth";
  const label = words ?? (reauth ? "Needs re-auth" : "Connected");
  return (
    <span className={[styles.connection, reauth ? styles.reauth : styles.connected, compact ? styles.compact : styles.strong].join(" ")}>
      <Icon name={reauth ? "Warning" : "CheckCircle"} size={16} className={styles.icon} />
      <span>{detail ? `${label} · ${detail}` : label}</span>
    </span>
  );
}
