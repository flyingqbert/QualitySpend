"use client";

import type { ReactNode } from "react";
import { Icon, type IconName } from "../icons/Icon";
import { Button } from "./Button";
import { Card } from "./Card";
import styles from "./States.module.css";

type HeadingLevel = "h2" | "h3";

export interface EmptyStateProps {
  title: string;
  body: string;
  icon?: IconName;
  actionLabel?: string;
  onAction?: () => void;
  /** A text button under the action ("Show suggestions"). */
  secondActionLabel?: string;
  onSecondAction?: () => void;
  headingLevel?: HeadingLevel;
}

/** Twin of EmptyState: accent-soft icon circle, title, body, optional action ("No transactions match"). */
export function EmptyState({ title, body, icon = "CheckCircle", actionLabel, onAction, secondActionLabel, onSecondAction, headingLevel: H = "h2" }: EmptyStateProps) {
  return (
    <Card className={styles.state}>
      <span className={`${styles.tile} ${styles.soft}`}>
        <Icon name={icon} size={24} />
      </span>
      <H className={styles.title}>{title}</H>
      <p className={styles.body}>{body}</p>
      {actionLabel && onAction ? (
        <Button variant="secondary" emphasis onClick={onAction} className={styles.action}>
          {actionLabel}
        </Button>
      ) : null}
      {secondActionLabel && onSecondAction ? (
        <Button variant="text" onClick={onSecondAction}>
          {secondActionLabel}
        </Button>
      ) : null}
    </Card>
  );
}

export interface ErrorStateProps {
  /** AppError.readMessage (from the API layer). */
  message: string;
  onRetry: () => void;
  title?: string;
  icon?: IconName;
  headingLevel?: HeadingLevel;
  retrying?: boolean;
}

/** Twin of ErrorState: nothing cached to show. With cached data, keep it and use InlineErrorBanner instead. */
export function ErrorState({ message, onRetry, title = "Couldn't load this", icon = "Offline", headingLevel: H = "h2", retrying }: ErrorStateProps) {
  return (
    <Card className={styles.state}>
      <span className={styles.tile}>
        <Icon name={icon} size={24} />
      </span>
      <div role="status" className={styles.announce}>
        <H className={styles.title}>{title}</H>
        <p className={styles.body}>{message}</p>
      </div>
      <Button icon="Sync" onClick={onRetry} loading={retrying} loadingText="Trying again…" className={styles.action}>
        Try again
      </Button>
    </Card>
  );
}

export interface InlineErrorBannerProps {
  message: ReactNode;
  icon?: IconName;
  onRetry?: () => void;
}

/** Twin of InlineErrorBanner: one line above cached content ("You're offline. Showing what was last synced."). */
export function InlineErrorBanner({ message, icon = "Offline", onRetry }: InlineErrorBannerProps) {
  return (
    <Card padding="none" className={styles.banner}>
      <Icon name={icon} size={18} className={styles.bannerIcon} />
      <p role="status" className={styles.bannerText}>
        {message}
      </p>
      {onRetry ? (
        <Button variant="text" onClick={onRetry}>
          Retry
        </Button>
      ) : null}
    </Card>
  );
}

/**
 * Twin of CaughtUpState: a check in an accent-soft circle and one line ("All caught up. Nothing needs review."), plus
 * an optional muted [detail] line and an [action] under it (Overview: what still waits in Review elsewhere).
 */
export function CaughtUpState({ text, detail, action }: { text: string; detail?: string; action?: ReactNode }) {
  return (
    <Card className={styles.caughtUp}>
      <div role="status" className={styles.caughtUpBody}>
        <span className={`${styles.tile} ${styles.soft}`}>
          <Icon name="Check" size={24} />
        </span>
        <div className={styles.caughtUpLines}>
          <p className={styles.caughtUpText}>{text}</p>
          {detail ? <p className={styles.caughtUpDetail}>{detail}</p> : null}
        </div>
        {action}
      </div>
    </Card>
  );
}
