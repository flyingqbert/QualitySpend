import type { ReactNode } from "react";
import { Icon, type IconName } from "../icons/Icon";
import styles from "./InfoNote.module.css";

/**
 * Twin of InfoNote: a muted caption with a leading icon, under the thing it explains ("Linked once for your whole
 * account…"). `tone="error"` is a failure line: ink, medium weight (TextField's error line; never warning orange).
 * Put it in a live region (`role="alert"`) that stays mounted, so a new error is read out.
 */
export function InfoNote({ icon, tone = "info", children }: { icon: IconName; tone?: "info" | "error"; children: ReactNode }) {
  return (
    <p className={tone === "error" ? `${styles.note} ${styles.error}` : styles.note}>
      <Icon name={icon} size={16} className={styles.icon} />
      <span>{children}</span>
    </p>
  );
}
