import { useId, type ReactNode } from "react";
import styles from "./AccountsScreen.module.css";

/**
 * One titled group on Accounts: a muted label above its card(s). Every group has one, so on wide screens both columns
 * start with a label on the same line and the cards under them line up. [description]: a caption right under the title,
 * on the ground ("5 of 5 accounts active").
 */
export function Section({
  title,
  description,
  children,
}: {
  title: string;
  description?: string;
  children: ReactNode;
}) {
  const id = useId();
  const heading = (
    <h2 id={id} className={styles.sectionTitle}>
      {title}
    </h2>
  );
  return (
    <section aria-labelledby={id} className={styles.section}>
      {description === undefined ? (
        heading
      ) : (
        <div className={styles.sectionHeader}>
          {heading}
          <p className={styles.caption}>{description}</p>
        </div>
      )}
      {children}
    </section>
  );
}
