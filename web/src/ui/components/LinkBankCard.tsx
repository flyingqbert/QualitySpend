"use client";

import { Icon, type IconName } from "../icons/Icon";
import { Button } from "./Button";
import { Card } from "./Card";
import styles from "./States.module.css";

export interface LinkBankCardProps {
  onLink: () => void;
  /** "Opening Plaid…" while the link token is created and Link loads. */
  preparing?: boolean;
  title?: string;
  body?: string;
  headingLevel?: "h2" | "h3";
}

/**
 * Twin of LinkBankCard: the first-run "nothing linked yet" card with the primary Link-your-bank action (Accounts with no
 * connections; Overview with no data), so linking is one click from either.
 */
export function LinkBankCard({
  onLink,
  preparing = false,
  title = "Link your bank",
  body = "Connect BCU Visa (or any bank) through Plaid. Do it once; every device sees it.",
  headingLevel: H = "h2",
}: LinkBankCardProps) {
  const icon: IconName = "Bank";
  return (
    <Card className={styles.state}>
      <span className={`${styles.tile} ${styles.soft}`}>
        <Icon name={icon} size={24} />
      </span>
      <H className={styles.title}>{title}</H>
      <p className={styles.body}>{body}</p>
      <Button variant="primary" icon="Plus" fullWidth onClick={onLink} loading={preparing} loadingText="Opening Plaid…" className={styles.action}>
        {title}
      </Button>
    </Card>
  );
}
