import { useId, type ReactNode } from "react";
import styles from "./AccountsScreen.module.css";

/**
 * One titled group on Accounts: a muted label above its card(s). Every group has one, so on wide screens both columns
 * start with a label on the same line and the cards under them line up.
 */
export function Section({
  title,
  children,
}: {
  title: string;
  children: ReactNode;
}) {
  const id = useId();
  return (
    <section aria-labelledby={id} className={styles.section}>
      <h2 id={id} className={styles.sectionTitle}>
        {title}
      </h2>
      {children}
    </section>
  );
}
