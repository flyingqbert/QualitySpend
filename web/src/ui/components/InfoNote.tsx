import type { ReactNode } from "react";
import { Icon, type IconName } from "../icons/Icon";
import styles from "./InfoNote.module.css";

/** Twin of InfoNote: a muted caption with a leading icon, under the thing it explains ("Linked once for your whole account…"). */
export function InfoNote({ icon, children }: { icon: IconName; children: ReactNode }) {
  return (
    <p className={styles.note}>
      <Icon name={icon} size={16} className={styles.icon} />
      <span>{children}</span>
    </p>
  );
}
