"use client";

import type { ButtonHTMLAttributes, MouseEvent, ReactNode } from "react";
import { Icon, type IconName } from "../icons/Icon";
import { Spinner } from "./Spinner";
import styles from "./Button.module.css";

export type ButtonVariant = "primary" | "secondary" | "text" | "destructive" | "ink";
export type ButtonSize = "large" | "medium" | "small";

export interface ButtonProps extends Omit<ButtonHTMLAttributes<HTMLButtonElement>, "children"> {
  children: ReactNode;
  /**
   * primary: the one main action (accent fill). secondary: surface + hairline. text: borderless.
   * destructive: confirms something that can't be undone (danger fill). ink: inverse fill ("Continue with Apple").
   */
  variant?: ButtonVariant;
  size?: ButtonSize;
  icon?: IconName;
  /** Secondary: accent text ("Link another account"). */
  emphasis?: boolean;
  /** Text: muted ink instead of accent ("Remove split"). */
  muted?: boolean;
  fullWidth?: boolean;
  /** Shows a spinner, ignores clicks and announces [loadingText] in place of the label. */
  loading?: boolean;
  /** Replaces the label while loading ("Syncing…"); announced politely. */
  loadingText?: string;
  /** Keyboard hint after the label (a `<Kbd>`), hidden from assistive tech by Kbd itself. */
  shortcut?: ReactNode;
}

/** Twin of Android's QsPrimaryButton / QsSecondaryButton / QsTextButton / QsInkButton. */
export function Button({
  children,
  variant = "secondary",
  size = "medium",
  icon,
  emphasis,
  muted,
  fullWidth,
  loading = false,
  loadingText,
  shortcut,
  type = "button",
  className,
  onClick,
  ...rest
}: ButtonProps) {
  const classes = [
    styles.button,
    styles[variant],
    styles[size],
    emphasis && styles.emphasis,
    muted && styles.muted,
    fullWidth && styles.fullWidth,
    variant === "text" && "hit",
    className,
  ]
    .filter(Boolean)
    .join(" ");
  const label = loading && loadingText ? loadingText : children;
  return (
    <button
      type={type}
      className={classes}
      aria-busy={loading || undefined}
      aria-disabled={loading || undefined}
      onClick={(e: MouseEvent<HTMLButtonElement>) => {
        if (loading) {
          e.preventDefault();
          return;
        }
        onClick?.(e);
      }}
      {...rest}
    >
      {loading ? <Spinner /> : icon ? <Icon name={icon} size={size === "small" ? 16 : 18} /> : null}
      <span className={styles.label} aria-live={loadingText ? "polite" : undefined}>
        {label}
      </span>
      {shortcut && !loading ? <span className={styles.shortcut}>{shortcut}</span> : null}
    </button>
  );
}
