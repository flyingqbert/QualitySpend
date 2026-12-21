"use client";

import Link from "next/link";
import type { AnchorHTMLAttributes, ButtonHTMLAttributes, MouseEvent, ReactNode } from "react";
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
  /** A brand mark in place of [icon] ("Continue with Google"'s G); decorative, the label names the button. */
  logo?: ReactNode;
  /** Secondary: accent text ("Link another account"). */
  emphasis?: boolean;
  /** Text and secondary: muted words ("Remove split", a suggested bill's "Add"). */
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
  logo,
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
      {loading ? <Spinner /> : logo ? <span className={styles.logo}>{logo}</span> : icon ? <Icon name={icon} size={size === "small" ? 16 : 18} /> : null}
      <span className={styles.label} aria-live={loadingText ? "polite" : undefined}>
        {label}
      </span>
      {shortcut && !loading ? <span className={styles.shortcut}>{shortcut}</span> : null}
    </button>
  );
}

export interface ButtonLinkProps extends Omit<AnchorHTMLAttributes<HTMLAnchorElement>, "children" | "href"> {
  href: string;
  children: ReactNode;
  variant?: Exclude<ButtonVariant, "destructive">;
  size?: ButtonSize;
  icon?: IconName;
  /** An icon after the label ("Review all ›"). */
  trailingIcon?: IconName;
  emphasis?: boolean;
  fullWidth?: boolean;
}

/** A [Button] that navigates (a client-side link): "See all budgets", "Choose", "Fix connection". */
export function ButtonLink({ href, children, variant = "secondary", size = "medium", icon, trailingIcon, emphasis, fullWidth, className, ...rest }: ButtonLinkProps) {
  const classes = [styles.button, styles.link, styles[variant], styles[size], emphasis && styles.emphasis, fullWidth && styles.fullWidth, variant === "text" && "hit", className]
    .filter(Boolean)
    .join(" ");
  const iconSize = size === "small" ? 16 : 18;
  return (
    <Link href={href} className={classes} {...rest}>
      {icon ? <Icon name={icon} size={iconSize} /> : null}
      <span className={styles.label}>{children}</span>
      {trailingIcon ? <Icon name={trailingIcon} size={16} /> : null}
    </Link>
  );
}
